package io.github.mohamed0hussein.ytm

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.io.File

/**
 * Quick picks for the car: the home feed's songs, then suggestions from their radios, up
 * to [MOST] songs (Android Auto loads a folder whole, so the list comes long).
 *
 * Auto asks for a tab once, when it connects, and shows nothing until it's answered. So the
 * last list comes back at once, the home feed's songs as soon as they're in, and
 * `changed` has Auto ask again when there's more. A failure is told, not left blank.
 */
class CarPicks(ctx: Context, private val scope: CoroutineScope, private val changed: () -> Unit) {
    private val file = File(ctx.filesDir, "car_picks.json")
    private var songs: List<Track>? = null
    private var job: Job? = null
    /** Done once a load has its first songs, or has failed. */
    private var answered = CompletableDeferred(Unit)
    private var error: String? = null
    private var nextLoad = 0L

    /** The songs to list now; empty when none could be had, with the reason in [problem]. */
    suspend fun list(): List<Track> {
        val had = songs ?: withContext(Dispatchers.IO) { runCatching { tracks(JSONArray(file.readText())) }.getOrDefault(emptyList()) }.also { if (songs == null) songs = it }
        if (job?.isActive != true && now() >= nextLoad) { answered = CompletableDeferred(); job = scope.launch { load() } }
        if (had.isEmpty()) withTimeoutOrNull(WAIT_MS) { answered.await() }
        return songs.orEmpty()
    }

    val problem get() = if (job?.isActive == true) "Still loading. Songs show here in a moment." else "Couldn't load songs: ${error ?: "nothing suggested"}. Tap to try again."

    fun retry() { if (job?.isActive != true) { nextLoad = 0; changed() } }

    private suspend fun load() {
        try {
            val home = homeSongs()
            if (home.isEmpty()) return fail(null)
            // A first or failed list shows these now; a full one stays until the new one is.
            if (songs.isNullOrEmpty()) { songs = home; answered.complete(Unit); changed() }
            val radios = home.take(SEEDS).map { seed -> scope.async { runCatching { tracks(Core.arr("radio", "videoId" to seed.id)) }.getOrDefault(emptyList()) } }.awaitAll()
            // Seeds' radios taken in turns, so the suggestions mix rather than run one artist long.
            val more = (0 until (radios.maxOfOrNull { it.size } ?: 0)).flatMap { i -> radios.mapNotNull { it.getOrNull(i) } }
            val all = (home + more).distinctBy { it.id }.take(MOST)
            songs = all
            error = null
            nextLoad = now() + FRESH_MS
            withContext(Dispatchers.IO) { runCatching { file.writeText(JSONArray(all.map { it.json }).toString()) } }
            changed()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            fail(e.message)
        }
    }

    private fun fail(why: String?) {
        error = why
        // Auto asks again on `changed`: without the pause that would load and fail for ever.
        nextLoad = now() + RETRY_MS
        if (songs.isNullOrEmpty()) { job = null; answered.complete(Unit); changed() }
    }

    /** Songs from the home feed: its first page can be albums and playlists only, so further ones too. */
    private suspend fun homeSongs(): List<Track> {
        val found = LinkedHashMap<String, Track>()
        var page = Core.obj("home")
        for (n in 1..PAGES) {
            shelves(page.optJSONArray("shelves")).forEach { s ->
                when (s) {
                    is Shelf.Songs -> s.tracks
                    is Shelf.Cards -> s.cards.mapNotNull { (it.target as? Target.Song)?.track }
                }.forEach { found.putIfAbsent(it.id, it) }
            }
            if (found.size >= SEEDS || n == PAGES) break
            val token = page.str("continuation") ?: break
            page = runCatching { Core.obj("homeMore", "token" to token) }.getOrNull() ?: break
        }
        // Nothing there: what was played lately, for an account that has a history.
        return found.values.toList().ifEmpty { runCatching { tracks(Core.arr("history")).distinctBy { it.id } }.getOrDefault(emptyList()) }
    }

    private fun now() = System.nanoTime() / 1_000_000 - START

    private companion object {
        val START = System.nanoTime() / 1_000_000
        const val MOST = 100
        const val SEEDS = 3
        const val PAGES = 4
        const val WAIT_MS = 8_000L
        const val FRESH_MS = 5 * 60_000L
        const val RETRY_MS = 15_000L
    }
}
