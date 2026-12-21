package io.github.mohamed0hussein.ytm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** How often the screen reads the transfer's state while it's open. */
private const val POLL_MS = 700L

/** Spotify's green, for its sign-in and badges. */
private val SpotifyGreen = Color(0xFF1ED760)

/**
 * Import from Spotify: ytm-rs's transfer, run by the core. Pick a playlist (your Spotify
 * library once signed in, or a pasted link), watch it matched on YouTube Music, review the
 * doubtful songs, and it's saved as a new playlist or as likes.
 */
@Composable
fun ImportScreen(nav: Nav, signIn: () -> Unit, signInSpotify: () -> Unit, modifier: Modifier) {
    var state by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // Every call answers with the new state.
    val send: (String, Array<Pair<String, Any?>>) -> Unit = { method, args ->
        scope.launch { runCatching { Core.obj(method, *args) }.onSuccess { state = it; error = null }.onFailure { error = it.message } }
    }
    LaunchedEffect(Unit) {
        while (true) {
            runCatching { Core.obj("transferState") }.onSuccess { state = it; error = null }.onFailure { error = it.message }
            delay(POLL_MS)
        }
    }
    val list = rememberLazyListState()
    Box(modifier) {
        LazyColumn(state = list, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            item {
                Text("Import from Spotify", style = MaterialTheme.typography.displaySmall, modifier = Modifier.statusBarsPadding().padding(top = 64.dp, bottom = 8.dp))
                Text("Copies a Spotify playlist or your Liked Songs into YouTube Music.", color = Ink.dim, modifier = Modifier.padding(bottom = 12.dp))
            }
            error?.let { e -> item { Text(e, color = Color(0xFFFFB4AB), modifier = Modifier.padding(vertical = 8.dp)) } }
            val s = state
            if (s == null) item { Text("Loading…", color = Ink.dim) }
            else {
                val job = s.optJSONObject("job")
                when {
                    !s.optBoolean("youtubeSignedIn") && job == null -> item {
                        Panel {
                            Text("Sign in to YouTube Music first", style = MaterialTheme.typography.titleMedium)
                            Text("The songs go into your YouTube Music account.", color = Ink.dim, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                            Pill("Sign in with Google", on = true, onClick = signIn)
                        }
                    }
                    job != null -> jobItems(job, nav, send)
                    else -> pickItems(s, send, signInSpotify)
                }
            }
        }
        BackBar("Import from Spotify", nav, list)
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(18.dp)).background(Ink.surface).padding(18.dp)) { content() }

// ---- Choosing what to import ----------------------------------------------------------

private fun LazyListScope.pickItems(s: JSONObject, send: (String, Array<Pair<String, Any?>>) -> Unit, signInSpotify: () -> Unit) {
    item {
        var toLiked by rememberSaveable { mutableStateOf(false) }
        ToLikedSwitch(toLiked) { toLiked = it }
        LikedChoice.value = toLiked
    }
    s.optJSONObject("resumable")?.let { r ->
        item {
            Panel {
                Text("Pick up where it stopped", style = MaterialTheme.typography.titleMedium)
                Text("${r.optString("name")}: ${r.optInt("searched")} of ${r.optInt("total")} songs searched", color = Ink.dim, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                Pill("Resume", on = true) {
                    send("transferStart", arrayOf("source" to r.optString("key"), "name" to r.optString("name"), "toLiked" to r.optBoolean("toLiked"), "resume" to true))
                }
            }
        }
    }
    item { LinkCard(s.optJSONObject("lookup"), send) }
    val account = s.optJSONObject("account") ?: JSONObject()
    item {
        Panel {
            when (account.optString("state")) {
                "signedIn" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Your Spotify library", style = MaterialTheme.typography.titleMedium)
                        Text("Signed in as ${account.optString("name")}", color = Ink.dim)
                    }
                    Pill("Sign out", on = false) { send("spotifySignOut", emptyArray()) }
                }
                "loading" -> Text("Reading your Spotify library…", color = Ink.dim)
                else -> {
                    Text("Your Spotify library", style = MaterialTheme.typography.titleMedium)
                    val failed = account.optString("error").takeIf { account.optString("state") == "failed" }
                    Text(failed ?: "Sign in to Spotify to import your Liked Songs and private playlists.", color = if (failed != null) Color(0xFFFFB4AB) else Ink.dim,
                        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                    Pill("Sign in to Spotify", on = true, onClick = signInSpotify)
                }
            }
        }
    }
    val library = account.optJSONArray("library") ?: JSONArray()
    itemsIndexed((0 until library.length()).map { library.getJSONObject(it) }) { _, e ->
        EntryRow(e) { send("transferStart", arrayOf("source" to e.optString("key"), "name" to e.optString("name"), "toLiked" to LikedChoice.value, "resume" to false)) }
    }
}

/** The "like instead" switch's value, read when a playlist is picked. */
private object LikedChoice { var value = false }

@Composable
private fun ToLikedSwitch(on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Like the songs instead", style = MaterialTheme.typography.titleMedium)
            Text("Off: a new private playlist with the same name.", color = Ink.dim, style = MaterialTheme.typography.labelMedium)
        }
        Switch(on, set, modifier = Modifier.padding(start = 12.dp), colors = SwitchDefaults.colors(
            checkedTrackColor = Ink.accent, checkedThumbColor = Color.White,
            uncheckedTrackColor = Ink.raised, uncheckedThumbColor = Ink.dim, uncheckedBorderColor = Ink.faint,
        ))
    }
}

@Composable
private fun LinkCard(lookup: JSONObject?, send: (String, Array<Pair<String, Any?>>) -> Unit) {
    var link by rememberSaveable { mutableStateOf("") }
    Panel {
        Text("From a link", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(12.dp)).background(Ink.raised).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Box(Modifier.weight(1f)) {
                if (link.isEmpty()) Text("open.spotify.com/playlist/…", color = Ink.faint)
                BasicTextField(link, { link = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = Ink.text), cursorBrush = SolidColor(Ink.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (link.isNotBlank()) send("spotifyLookUp", arrayOf("link" to link.trim())) }), modifier = Modifier.fillMaxWidth())
            }
        }
        Row(Modifier.padding(top = 12.dp)) { Pill("Look up", on = link.isNotBlank()) { if (link.isNotBlank()) send("spotifyLookUp", arrayOf("link" to link.trim())) } }
        if (lookup != null && lookup.optString("link") == link.trim()) {
            when {
                lookup.optBoolean("loading") -> Text("Looking it up…", color = Ink.dim, modifier = Modifier.padding(top = 12.dp))
                lookup.has("error") -> Text(lookup.optString("error"), color = Color(0xFFFFB4AB), modifier = Modifier.padding(top = 12.dp))
                else -> lookup.optJSONObject("entry")?.let { e ->
                    Box(Modifier.padding(top = 8.dp)) {
                        EntryRow(e) { send("transferStart", arrayOf("source" to e.optString("key"), "name" to e.optString("name"), "toLiked" to LikedChoice.value, "resume" to false)) }
                    }
                }
            }
        }
    }
}

/** A Spotify playlist (or Liked Songs): tap to import it. */
@Composable
private fun EntryRow(e: JSONObject, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncy(0.98f, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Ink.raised)) {
            e.optString("art").takeIf { it.isNotEmpty() && !e.isNull("art") }?.let { Art(it, Modifier.fillMaxSize(), px = 120) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(e.optString("name"), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val count = if (e.isNull("count")) null else "${e.optInt("count")} songs"
            Text(listOfNotNull(e.optString("owner").takeIf { it.isNotEmpty() && !e.isNull("owner") }, count).joinToString(" · "), color = Ink.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("Import", color = SpotifyGreen, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp, end = 4.dp))
    }
}

// ---- A running transfer ---------------------------------------------------------------

private fun LazyListScope.jobItems(j: JSONObject, nav: Nav, send: (String, Array<Pair<String, Any?>>) -> Unit) {
    val phase = j.optString("phase")
    item {
        Panel {
            Text(j.optString("name"), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (j.optBoolean("toLiked")) "Into your liked songs" else "Into a new playlist", color = Ink.dim, modifier = Modifier.padding(bottom = 12.dp))
            val (label, done, total) = progress(j)
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (total > 0 && phase != "done" && phase != "failed") {
                LinearProgressIndicator(progress = { done.toFloat() / total }, color = Ink.accent, trackColor = Ink.raised, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp))
            }
            if (j.optInt("total") > 0) {
                Text("${j.optInt("found")} found · ${j.optInt("unsure")} to check · ${j.optInt("missing")} not on YouTube Music", color = Ink.dim, style = MaterialTheme.typography.labelMedium)
            }
            if (j.optBoolean("waiting")) Text("Waiting for likes the app is still sending…", color = Ink.dim, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (phase) {
                    "done" -> {
                        if (!j.optBoolean("toLiked")) j.optJSONObject("summary")?.optJSONArray("playlists")?.let { ids ->
                            (0 until ids.length()).forEach { i -> Pill(if (ids.length() > 1) "Open part ${i + 1}" else "Open playlist", on = true) { nav.open(Screen.Playlist(ids.getString(i))) } }
                        }
                        Pill("Done", on = false) { send("transferDismiss", emptyArray()) }
                    }
                    "failed" -> Pill("Close", on = false) { send("transferDismiss", emptyArray()) }
                    else -> {
                        val paused = j.optBoolean("paused")
                        if (phase != "review") Pill(if (paused) "Continue" else "Pause", on = false) { send("transferPause", arrayOf("paused" to !paused)) }
                        Pill("Cancel", on = false) { send("transferCancel", emptyArray()) }
                    }
                }
            }
        }
    }
    if (phase == "review") j.optJSONObject("doubt")?.let { d -> reviewItems(j, d, send) }
}

/** The phase as a line, with its progress (done of total). */
private fun progress(j: JSONObject): Triple<String, Int, Int> {
    val read = j.optJSONArray("read"); val saving = j.optJSONArray("saving")
    val searched = j.optInt("searched"); val total = j.optInt("total")
    val eta = if (j.isNull("eta")) "" else " · about ${fmt(j.optInt("eta"))} left"
    return when (j.optString("phase")) {
        "reading" -> Triple("Reading from Spotify… ${read?.optInt(0) ?: 0} of ${read?.optInt(1) ?: 0}", read?.optInt(0) ?: 0, read?.optInt(1) ?: 0)
        "searching" -> Triple("Finding songs on YouTube Music… $searched of $total$eta", searched, total)
        "checking" -> Triple("Checking the doubtful songs again…", searched, total)
        "review" -> Triple("Check ${j.optInt("decided") + 1} of ${j.optInt("doubts")} doubtful songs", j.optInt("decided"), j.optInt("doubts"))
        "saving" -> Triple((if (j.optBoolean("toLiked")) "Liking songs… " else "Adding to the playlist… ") + "${saving?.optInt(0) ?: 0} of ${saving?.optInt(1) ?: 0}", saving?.optInt(0) ?: 0, saving?.optInt(1) ?: 0)
        "done" -> {
            val s = j.optJSONObject("summary") ?: JSONObject()
            val extra = listOfNotNull(
                s.optInt("duplicates").takeIf { it > 0 }?.let { "$it duplicates left out" },
                s.optInt("already").takeIf { it > 0 }?.let { "$it already liked" },
            ).joinToString(" · ").let { if (it.isEmpty()) "" else " ($it)" }
            Triple("Done: ${s.optInt("added")} songs added$extra", 1, 1)
        }
        "failed" -> Triple(j.optString("error").ifEmpty { "The import failed" }, 0, 0)
        else -> Triple("", 0, 0)
    }
}

private fun LazyListScope.reviewItems(j: JSONObject, d: JSONObject, send: (String, Array<Pair<String, Any?>>) -> Unit) {
    val doubt = d.optInt("doubt")
    val song = d.optJSONObject("song") ?: JSONObject()
    item {
        Panel {
            Text("On Spotify", color = SpotifyGreen, style = MaterialTheme.typography.labelMedium)
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(Ink.raised)) {
                    song.optString("art").takeIf { it.isNotEmpty() && !song.isNull("art") }?.let { Art(it, Modifier.fillMaxSize(), px = 120) }
                }
                Column(Modifier.padding(start = 12.dp)) {
                    Text(song.optString("name"), style = MaterialTheme.typography.titleMedium)
                    val artists = song.optJSONArray("artists")
                    Text((0 until (artists?.length() ?: 0)).joinToString(", ") { artists!!.getString(it) }, color = Ink.dim)
                }
            }
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!d.isNull("match")) Pill("Keep the match", on = true) { send("transferDecide", arrayOf("doubt" to doubt, "decision" to "keep")) }
                Pill("Skip this song", on = false) { send("transferDecide", arrayOf("doubt" to doubt, "decision" to "skip")) }
            }
            Text("Keep the rest as matched", color = Ink.dim, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 12.dp).clip(RoundedCornerShape(8.dp)).bouncy { send("transferFinishReview", emptyArray()) }.padding(vertical = 4.dp))
        }
    }
    if (!d.isNull("match")) item {
        Text("Matched with", style = MaterialTheme.typography.labelMedium, color = Ink.dim, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        CandidateRow(track(d.getJSONObject("match")), video = false, picked = true) { send("transferDecide", arrayOf("doubt" to doubt, "decision" to "keep")) }
    }
    val candidates = d.optJSONArray("candidates") ?: JSONArray()
    val videos = d.optJSONArray("videos") ?: JSONArray()
    item {
        Text(if (d.optBoolean("loading")) "Looking for other versions…" else "Or pick another", style = MaterialTheme.typography.labelMedium, color = Ink.dim,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    }
    itemsIndexed((0 until candidates.length()).map { track(candidates.getJSONObject(it)) }) { i, t ->
        CandidateRow(t, video = videos.optBoolean(i), picked = false) { send("transferDecide", arrayOf("doubt" to doubt, "decision" to "pick", "pick" to i)) }
    }
}

/** A YouTube Music song offered as the match: tap to choose it. */
@Composable
private fun CandidateRow(t: Track, video: Boolean, picked: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (picked) Ink.raised else Color.Transparent).bouncy(0.98f, onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Art(t.thumb, Modifier.size(48.dp).clip(RoundedCornerShape(Ink.thumb)), px = 120)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(t.artistLine, t.album?.name, fmt(t.duration).ifEmpty { null }, if (video) "video" else null).joinToString(" · "),
                color = Ink.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
