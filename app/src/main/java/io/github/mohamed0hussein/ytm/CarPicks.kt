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
import org.json.JSONObject
import java.io.File

/**
 * What the car's Quick picks lists: a few songs, the home feed's shelves of playlists and
 * albums, then `more` songs.
 */
data class CarFeed(val picks: List<Track>, val shelves: List<Shelf.Cards>, val more: List<Track>) {
    val isEmpty get() = picks.isEmpty() && shelves.isEmpty()
    /** All its songs, in order: a tapped one plays on into the next. */
    val songs get() = picks + more
}

/**
 * Quick picks for the car, laid out like the home feed: its songs, its playlists and
 * albums, then suggestions from its songs' radios, up to [MOST] songs (Android Auto loads
 * a folder whole, so the list comes long).
 *
 * Auto asks for a tab once, when it connects, and shows nothing until it's answered. So the
 * last list comes back at once, the home feed's songs as soon as they're in, and
 * `changed` has Auto ask again when there's more. A failure is told, not left blank.
 */
class CarPicks(ctx: Context, private val scope: CoroutineScope, private val changed: () -> Unit) {
    private val file = File(ctx.filesDir, "car_feed.json")
    private var feed: CarFeed? = null
    private var job: Job? = null
    /** Done once a load has its first songs, or has failed. */
    private var answered = CompletableDeferred(Unit)
    private var error: String? = null
    private var nextLoad = 0L

    /** What to list now; empty when nothing could be had, with the reason in [problem]. */
    suspend fun list(): CarFeed {
        val had = feed ?: withContext(Dispatchers.IO) { runCatching { JSONObject(file.readText()).let { feedOf(it.getJSONArray("shelves"), tracks(it.getJSONArray("songs"))) } }.getOrDefault(NONE) }.also { if (feed == null) feed = it }
        if (job?.isActive != true && now() >= nextLoad) { answered = CompletableDeferred(); job = scope.launch { load() } }
        if (had.isEmpty) withTimeoutOrNull(WAIT_MS) { answered.await() }
        return feed ?: NONE
    }

    val problem get() = if (job?.isActive == true) "Still loading. Suggestions show here in a moment." else "Couldn't load Quick picks: ${error ?: "nothing suggested"}. Tap to try again."

    fun retry() { if (job?.isActive != true) { nextLoad = 0; changed() } }

    private suspend fun load() {
        try {
            var page = Core.obj("home")
            val raw = JSONArray()
            for (n in 1..PAGES) {
                page.optJSONArray("shelves")?.let { a -> for (i in 0 until a.length()) raw.put(a.get(i)) }
                // With nothing listed yet, each page shows as it comes.
                feedOf(raw, emptyList()).let { if (!it.isEmpty && (feed ?: NONE).isEmpty || partial) show(it) }
                val token = page.str("continuation") ?: break
                page = if (n < PAGES) runCatching { Core.obj("homeMore", "token" to token) }.getOrNull() ?: break else break
            }
            // No songs there: what was played lately, for an account that has a history.
            val home = homeSongs(raw).ifEmpty { runCatching { tracks(Core.arr("history")).distinctBy { it.id } }.getOrDefault(emptyList()) }
            if (home.isEmpty() && feedOf(raw, home).isEmpty) return fail(null)
            val radios = home.take(SEEDS).map { seed -> scope.async { runCatching { tracks(Core.arr("radio", "videoId" to seed.id)) }.getOrDefault(emptyList()) } }.awaitAll()
            // Seeds' radios taken in turns, so the suggestions mix rather than run one artist long.
            val more = (0 until (radios.maxOfOrNull { it.size } ?: 0)).flatMap { i -> radios.mapNotNull { it.getOrNull(i) } }
            val all = (home + more).distinctBy { it.id }.take(MOST)
            partial = false
            error = null
            nextLoad = now() + FRESH_MS
            withContext(Dispatchers.IO) { runCatching { file.writeText(JSONObject().put("shelves", raw).put("songs", JSONArray(all.map { it.json })).toString()) } }
            show(feedOf(raw, all))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            fail(e.message)
        }
    }

    /** Whether what's listed is a first load's, still coming in. */
    private var partial = false

    private fun show(f: CarFeed) {
        if ((feed ?: NONE).isEmpty) partial = true
        if (f == feed) return
        feed = f
        answered.complete(Unit)
        changed()
    }

    private fun fail(why: String?) {
        error = why
        // Auto asks again on `changed`: without the pause that would load and fail for ever.
        nextLoad = now() + RETRY_MS
        if ((feed ?: NONE).isEmpty) { job = null; answered.complete(Unit); changed() }
    }

    private fun homeSongs(raw: JSONArray): List<Track> = shelves(raw).flatMap { s ->
        when (s) {
            is Shelf.Songs -> s.tracks
            is Shelf.Cards -> s.cards.mapNotNull { (it.target as? Target.Song)?.track }
        }
    }.distinctBy { it.id }

    /** `songs`: the full list when it's in, the home feed's own until then. */
    private fun feedOf(raw: JSONArray, songs: List<Track>): CarFeed {
        val all = songs.ifEmpty { homeSongs(raw) }
        val seen = HashSet<Target>()
        val cards = shelves(raw).filterIsInstance<Shelf.Cards>().map { s ->
            Shelf.Cards(s.title, s.cards.filter { (it.target is Target.Playlist || it.target is Target.Album) && seen.add(it.target) }.take(PER_SHELF))
        }.filter { it.cards.isNotEmpty() }.take(SHELVES)
        return if (cards.isEmpty()) CarFeed(all, cards, emptyList()) else CarFeed(all.take(TOP), cards, all.drop(TOP))
    }

    private fun now() = System.nanoTime() / 1_000_000 - START

    private companion object {
        val START = System.nanoTime() / 1_000_000
        val NONE = CarFeed(emptyList(), emptyList(), emptyList())
        const val MOST = 100
        /** Songs before the playlists, so those aren't far down. */
        const val TOP = 8
        const val SHELVES = 6
        const val PER_SHELF = 10
        const val SEEDS = 3
        const val PAGES = 4
        const val WAIT_MS = 8_000L
        const val FRESH_MS = 5 * 60_000L
        const val RETRY_MS = 15_000L
    }
}
