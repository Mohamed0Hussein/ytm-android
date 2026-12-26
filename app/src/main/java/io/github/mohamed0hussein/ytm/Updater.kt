package io.github.mohamed0hussein.ytm

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val LATEST = "https://api.github.com/repos/Mohamed0Hussein/ytm-android/releases/latest"

/**
 * Updates from GitHub: the latest release (built from main) is tagged build-<n>, and n is
 * the versionCode it was built with. Only the parts that changed are downloaded (see
 * [ApkDelta]), or the whole APK if that fails; a PackageInstaller session installs it, so
 * the app updates in place and keeps its data.
 */
object Updater {
    data class Release(val build: Int, val title: String, val apk: String, val size: Long, val sha256: String?)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float, val bytes: Long = 0) : State
        data class Installing(val release: Release) : State
        data class Failed(val message: String, val release: Release?) : State
    }

    val state = MutableStateFlow<State>(State.Idle)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun check() {
        if (state.value is State.Checking || state.value is State.Downloading || state.value is State.Installing) return
        state.value = State.Checking
        scope.launch {
            state.value = runCatching { latest() }.fold(
                { r -> if (r != null && r.build > BuildConfig.VERSION_CODE) State.Available(r) else State.UpToDate },
                { State.Failed("Couldn't check for updates", null) },
            )
        }
    }

    private fun latest(): Release? {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 15_000
        c.readTimeout = 15_000
        val o = c.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        val build = o.optString("tag_name").removePrefix("build-").toIntOrNull() ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
        return Release(build, o.optString("name"), apk.optString("browser_download_url"), apk.optLong("size"),
            apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"))
    }

    /** Downloads [r] into an install session; Android asks the user to confirm unless Aeri installed itself last time. */
    fun install(context: Context, r: Release) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            // First time only: let Aeri install apps, then tap Update again.
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")))
            return
        }
        state.value = State.Downloading(r, 0f)
        scope.launch {
            runCatching {
                val apk = java.io.File(app.cacheDir, "update.apk")
                try {
                    if (!changesOnly(app, r, apk)) whole(r, apk)
                    commit(app, r, apk)
                } finally { apk.delete() }
            }.onFailure { state.value = State.Failed("The update didn't download", r) }
        }
    }

    /** Makes the new APK from the installed one and what changed; false when that can't be done. */
    private fun changesOnly(app: Context, r: Release, to: java.io.File): Boolean = runCatching {
        val sum = r.sha256 ?: return false
        val installed = java.io.File(app.applicationInfo.sourceDir)
        val remote = Ranges(r.apk)
        val pieces = ApkDelta.plan(installed, r.size, remote)
        val bytes = pieces.filter { it.old == null }.sumOf { it.len }
        state.value = State.Downloading(r, 0f, bytes)
        ApkDelta.build(installed, pieces, remote, to, sum) { state.value = State.Downloading(r, it.toFloat() / bytes, bytes) }
    }.onFailure { android.util.Log.w("Updater", "changes only failed, downloading it all", it) }.isSuccess

    private fun whole(r: Release, to: java.io.File) {
        val c = URL(r.apk).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        val total = c.contentLengthLong.takeIf { it > 0 } ?: r.size
        val sum = java.security.MessageDigest.getInstance("SHA-256")
        state.value = State.Downloading(r, 0f, total)
        c.inputStream.use { input ->
            to.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    sum.update(buf, 0, n)
                    done += n
                    if (total > 0) state.value = State.Downloading(r, done.toFloat() / total, total)
                }
            }
        }
        check(r.sha256 == null || ApkDelta.hex(sum) == r.sha256) { "the download is damaged" }
    }

    private fun commit(app: Context, r: Release, apk: java.io.File) {
        val pi = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { session ->
            session.openWrite("aeri.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            state.value = State.Installing(r)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val done = PendingIntent.getBroadcast(app, id, Intent(app, UpdateReceiver::class.java), flags)
            session.commit(done.intentSender)
        }
    }
}

/** Range requests to one file. GitHub redirects to where it's kept: that's asked once. */
internal class Ranges(private var url: String) : ApkDelta.Remote {
    override fun read(from: Long, len: Long, to: (ByteArray, Int) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("Range", "bytes=$from-${from + len - 1}")
        c.setRequestProperty("Accept-Encoding", "identity")
        // Without ranges the whole file would come each time: give up instead.
        if (c.responseCode != 206) { c.disconnect(); error("HTTP ${c.responseCode}") }
        url = c.url.toString()
        c.inputStream.use { i ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = i.read(buf); if (n < 0) break; to(buf, n) }
        }
    }
}

/** " (0.6 MB)", once the size to download is known. */
@Composable
private fun sizeOf(d: Updater.State.Downloading) =
    if (d.bytes > 0) " (${android.text.format.Formatter.formatShortFileSize(LocalContext.current, d.bytes)})" else ""

/** Hears back from the install session: shows Android's confirmation, or reports a failure. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val release = (Updater.state.value as? Updater.State.Installing)?.release
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm: Intent? = intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // Android restarts Aeri as the new version.
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.state.value = release?.let { Updater.State.Available(it) } ?: Updater.State.Idle
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                Updater.state.value = Updater.State.Failed("This copy of Aeri was signed with an older key. Uninstall it once and install the update from GitHub; after that, updates install in place.", release)
            else -> Updater.state.value = Updater.State.Failed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "The update didn't install", release)
        }
    }
}

/** The update line on Home and in About; shows nothing while there's nothing to say. */
@Composable
fun UpdateCard(modifier: Modifier = Modifier, quiet: Boolean = true) {
    val s by Updater.state.collectAsState()
    val context = LocalContext.current
    val text: String
    var action: Pair<String, () -> Unit>? = null
    var progress: Float? = null
    when (val st = s) {
        is Updater.State.Available -> {
            text = "Aeri build ${st.release.build} is ready"
            action = "Update" to { Updater.install(context, st.release) }
        }
        is Updater.State.Downloading -> { text = "Downloading build ${st.release.build}${sizeOf(st)}…"; progress = st.progress }
        is Updater.State.Installing -> text = "Installing build ${st.release.build}…"
        is Updater.State.Failed -> {
            text = st.message
            action = "Try again" to { st.release?.let { Updater.install(context, it) } ?: Updater.check() }
        }
        Updater.State.Checking -> if (quiet) return else text = "Checking for updates…"
        Updater.State.UpToDate -> if (quiet) return else { text = "Aeri is up to date"; action = "Check again" to Updater::check }
        Updater.State.Idle -> if (quiet) return else { text = "Updates come from GitHub releases"; action = "Check for updates" to Updater::check }
    }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Ink.raised).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 12.dp))
            action?.let { (label, go) -> Pill(label, on = true, onClick = go) }
        }
        progress?.let { LinearProgressIndicator(progress = { it }, color = Ink.accent, trackColor = Ink.bg, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) }
    }
}

/**
 * Asks once per launch when a newer build is out, and stays up to show the download.
 * "Later" hides it until Aeri is next opened; the card on Home still offers the update.
 */
@Composable
fun UpdatePrompt() {
    val s by Updater.state.collectAsState()
    var later by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    // Only once there's been an update to offer this launch: not for a check the user ran in About.
    if (s is Updater.State.Available) asked = true
    if (later || !asked) return
    val close = { later = true }
    when (val st = s) {
        is Updater.State.Available -> PromptDialog(
            "Update available",
            "Aeri build ${st.release.build} is ready. It installs over this one and keeps your sign-in and downloads.",
            "Update" to { Updater.install(context, st.release) }, "Later" to close,
        )
        is Updater.State.Downloading -> PromptDialog("Downloading build ${st.release.build}${sizeOf(st)}", null, null, "Hide" to close) {
            LinearProgressIndicator(progress = { st.progress }, color = Ink.accent, trackColor = Ink.raised, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        is Updater.State.Installing -> PromptDialog("Installing build ${st.release.build}", "Android will ask you to confirm.", null, "Hide" to close)
        is Updater.State.Failed -> PromptDialog(
            "Update didn't finish", st.message,
            "Try again" to { st.release?.let { Updater.install(context, it) } ?: Updater.check() }, "Close" to close,
        )
        else -> Unit
    }
}

@Composable
private fun PromptDialog(title: String, text: String?, confirm: Pair<String, () -> Unit>?, dismiss: Pair<String, () -> Unit>, extra: (@Composable () -> Unit)? = null) {
    AlertDialog(
        onDismissRequest = dismiss.second,
        containerColor = Ink.surface, titleContentColor = Ink.text, textContentColor = Ink.dim,
        shape = RoundedCornerShape(24.dp),
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = (if (text != null || extra != null) ({ Column { text?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }; extra?.invoke() } }) else null),
        confirmButton = { confirm?.let { (label, go) -> TextButton(onClick = go) { Text(label, color = Ink.accent) } } },
        dismissButton = { TextButton(onClick = dismiss.second) { Text(dismiss.first, color = Ink.dim) } },
    )
}
