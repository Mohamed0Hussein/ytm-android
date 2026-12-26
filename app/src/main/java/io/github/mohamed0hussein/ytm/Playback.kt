package io.github.mohamed0hussein.ytm

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.net.toFile
import kotlinx.coroutines.withContext
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsDataSourceFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * The queue and the player. ExoPlayer holds only the song playing and, once resolved,
 * the next one (stream URLs expire, and resolving a whole radio up front is slow);
 * the rest of the queue lives here. In-process singleton: the UI reads these flows,
 * the media session (notification, Android Auto) drives it through [sessionPlayer].
 */
@OptIn(UnstableApi::class)
object Playback {
    lateinit var player: ExoPlayer; private set
    lateinit var sessionPlayer: Player; private set
    private lateinit var appCtx: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val queue = MutableStateFlow<List<Track>>(emptyList())
    val index = MutableStateFlow(-1)
    val current = MutableStateFlow<Track?>(null)
    val playing = MutableStateFlow(false)
    val loading = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    private var startJob: Job? = null
    /** The next song's resolved item, by its queue index. */
    private var prefetch: Pair<Int, Deferred<MediaItem>>? = null

    fun init(ctx: Context) {
        if (::player.isInitialized) return
        appCtx = ctx.applicationContext
        AudioCache.init(appCtx)
        player = ExoPlayer.Builder(appCtx)
            .setMediaSourceFactory(UaSourceFactory(appCtx))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing.value = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                loading.value = state == Player.STATE_BUFFERING
                // ENDED with nothing loaded is a controller's prepare() racing a resolve, not a song's end.
                if (state == Player.STATE_ENDED && player.mediaItemCount > 0) next()
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
                // The prefetched next song took over: drop the finished one.
                while (player.mediaItemCount > 1 && player.currentMediaItemIndex > 0) player.removeMediaItem(0)
                setIndex(index.value + 1)
                prefetchNext()
            }
            override fun onPlayerError(e: PlaybackException) {
                error.value = "Playback failed: ${e.errorCodeName}"
            }
        })
        sessionPlayer = QueuePlayer(player).also { q ->
            // Controllers see the queue change as it does.
            scope.launch { combine(queue, index, repeat) { _, _, _ -> }.collect { q.refresh() } }
        }
        scope.launch { carLyricsLoop() }
        scope.launch { loadAheadLoop() }
    }

    // ---- Loading the next song ahead ----

    /** From halfway through a song, the next one is downloaded into [AudioCache], so it starts at once. */
    private const val LOAD_AHEAD_AT = 0.5
    private var loadAhead: Pair<String, Job>? = null
    private var filling: Pair<String, Job>? = null

    private suspend fun loadAheadLoop() {
        while (true) {
            delay(1000)
            val dur = player.duration
            if (switching || !player.isPlaying || dur == C.TIME_UNSET || dur <= 0) continue
            if (player.currentPosition < dur * LOAD_AHEAD_AT) continue
            // This song's rest too (and what a seek jumped over), so it's kept whole even if skipped.
            val item = player.currentMediaItem
            if (item != null && item.mediaId != filling?.first) {
                filling?.second?.cancel()
                filling = item.mediaId to scope.launch { runCatching { AudioCache.fill(appCtx, item) } }
            }
            val n = index.value + 1
            val next = queue.value.getOrNull(n) ?: continue
            if (loadAhead?.first == next.id) continue
            loadAhead?.second?.cancel()
            prefetchNext()
            val d = prefetch?.takeIf { it.first == n }?.second ?: continue
            loadAhead = next.id to scope.launch {
                runCatching { AudioCache.fill(appCtx, d.await()) }
            }
        }
    }

    // ---- Songs controllers may ask for by id ----

    private val knownTracks = HashMap<String, Pair<List<Track>, Int>>()

    /** Songs a browse list or search showed: by id, with the list each came in. */
    fun remember(list: List<Track>) = list.forEachIndexed { i, t -> knownTracks[t.id] = list to i }

    fun known(id: String): Track? = knownTracks[id]?.let { (l, i) -> l[i] } ?: queue.value.firstOrNull { it.id == id }

    internal fun playItems(items: List<MediaItem>, start: Int) {
        if (items.size == 1 && items[0].mediaId == RETRY_ID) { retryPicks?.invoke(); return }
        if (items.size == 1 && items[0].mediaId.startsWith(LYRIC_ID)) { seekToLyric(items[0].mediaId); return }
        if (items.size == 1) knownTracks[items[0].mediaId]?.let { (list, i) -> play(list, i, radio = false); return }
        val tracks = items.mapNotNull { known(it.mediaId) }
        if (tracks.isNotEmpty()) play(tracks, start.coerceIn(0, tracks.size - 1))
    }

    private const val RETRY_ID = "retry"
    /** Loads the car's Quick picks again (see [CarPicks]). */
    var retryPicks: (() -> Unit)? = null

    /** A row of a car list that says something: a tap does nothing, or tries Quick picks again. */
    fun note(text: String, retry: Boolean = false) = lyricItem("", -1, text).let { if (retry) it.buildUpon().setMediaId(RETRY_ID).build() else it }

    // ---- Lyrics on the car screen ----

    private val cars = MutableStateFlow(0)
    fun carConnected(delta: Int) { cars.value = (cars.value + delta).coerceAtLeast(0) }

    /** One line of a song's lyrics in the car's Lyrics list: "lyric:<start ms>:<song id>". */
    private const val LYRIC_ID = "lyric:"
    private var carLyrics: Pair<String, Deferred<Lyrics?>>? = null

    /** The song and line the car is at (-1 before the first): its Lyrics list marks it. */
    val carLine = MutableStateFlow<Pair<String?, Int>>(null to -1)

    /** The song's lyrics, loaded once for the title line and the Lyrics list alike. */
    private suspend fun lyricsOf(t: Track): Lyrics? {
        val d = carLyrics?.takeIf { it.first == t.id }?.second
            ?: scope.async { lyrics(Core.any("lyrics", "track" to t.json) as? JSONObject) }.also { carLyrics = t.id to it }
        return try { d.await() } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (carLyrics?.second === d) carLyrics = null // try again when next asked
            null
        }
    }

    /**
     * The playing song's lines for the car's browse list, the one being sung marked. A tap
     * comes back through [playItems] and jumps to the line.
     */
    suspend fun lyricItems(): List<MediaItem> {
        val t = current.value ?: return listOf(lyricItem("", -1, "Play a song to see its lyrics"))
        val ly = lyricsOf(t) ?: return listOf(lyricItem(t.id, -1, "No lyrics for this song"))
        val at = if (ly.synced) ly.lines.indexOfLast { it.start <= player.currentPosition + CAR_LEAD } else -1
        return ly.lines.mapIndexed { i, l ->
            val text = l.text.ifBlank { "♪" }
            lyricItem(t.id, if (ly.synced) l.start else -1, if (i == at) "▶ $text" else text)
        }
    }

    // Auto leaves out rows that neither open nor play, so every row is playable.
    private fun lyricItem(song: String, start: Int, text: String) = MediaItem.Builder().setMediaId("$LYRIC_ID$start:$song").setMediaMetadata(
        MediaMetadata.Builder().setTitle(text).setIsBrowsable(false).setIsPlayable(true).build(),
    ).build()

    private fun seekToLyric(id: String) {
        val (start, song) = id.removePrefix(LYRIC_ID).split(":", limit = 2)
        // An unsynced line, or a list left from an earlier song: the music just plays on.
        if (start.toInt() >= 0 && song == current.value?.id && player.currentMediaItem?.mediaId == song) player.seekTo(start.toLong())
    }

    /** Lines show this much early on the car's screen. */
    private const val CAR_LEAD = 200

    /**
     * While Android Auto is connected, the line being sung goes in the song's title, and
     * the song's name and artist in the subtitle. Auto's media screen shows only those
     * fields (it draws no custom views), so the lyrics follow along there line by line.
     */
    internal suspend fun carLyricsLoop() {
        var shownFor: String? = null
        var lines: List<LyricLine> = emptyList()
        var last = -2
        while (true) {
            delay(250)
            val t = current.value
            val on = cars.value > 0 && t != null
            if (!on || t?.id != shownFor) {
                // Leaving the car, or a new song: put the song's own title back.
                if (last != -2) restoreTitle()
                last = -2
                lines = emptyList()
                shownFor = null
                carLine.value = t?.id to -1
                if (!on) continue
                shownFor = t!!.id
                lines = lyricsOf(t)?.takeIf { it.synced }?.lines.orEmpty()
                continue
            }
            if (lines.isEmpty() || player.mediaItemCount == 0 || player.currentMediaItem?.mediaId != t.id) continue
            val pos = player.currentPosition
            val i = lines.indexOfLast { it.start <= pos + CAR_LEAD }
            if (i == last) continue
            last = i
            carLine.value = t.id to i
            val line = lines.getOrNull(i)?.text?.takeIf { it.isNotBlank() } ?: "♪"
            if (i < 0) setTitle(t.title, t.artistLine) else setTitle(line, "${t.title} · ${t.artistLine}")
        }
    }

    private fun setTitle(title: String, subtitle: String) {
        val idx = player.currentMediaItemIndex
        val item = player.currentMediaItem ?: return
        val meta = item.mediaMetadata.buildUpon().setTitle(title).setArtist(subtitle).setDisplayTitle(title).setSubtitle(subtitle).build()
        // Same stream, new metadata: Media3 swaps it in without interrupting playback.
        player.replaceMediaItem(idx, item.buildUpon().setMediaMetadata(meta).build())
    }

    private fun restoreTitle() {
        val t = current.value ?: return
        if (player.currentMediaItem?.mediaId == t.id) setTitle(t.title, t.artistLine)
    }

    // ---- Car and headset buttons: a tap skips, a hold scrubs through the song ----

    // Media3 hands the session only key-downs (it drops every key-up before the callback),
    // so a hold is told apart by the repeats a held button sends (repeatCount > 0).
    private const val HOLD_MS = 600L          // a tap's skip waits this long for a repeat
    private const val SCRUB_SPEED = 10        // a hold moves through the song at 10× speed
    private const val FIRST_STEP_MS = 10_000L // fast-forward/rewind keys: first press jumps this far
    private var pendingSkip: Job? = null
    private var pendingDir = 0
    private var lastKeyAt = 0L

    /** A media key from a car or headset; true when handled here. */
    fun mediaKey(e: KeyEvent): Boolean {
        val dir = when (e.keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> 1
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> -1
            else -> return false
        }
        val skipKey = e.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT || e.keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS
        val now = SystemClock.uptimeMillis()
        if (e.repeatCount == 0) {
            // A new press: an earlier tap still waiting skips now.
            pendingSkip?.let { if (it.isActive) { it.cancel(); skip(pendingDir) } }
            pendingSkip = null
            lastKeyAt = now
            if (!skipKey) { seekBy(dir * FIRST_STEP_MS); return true }
            pendingDir = dir
            pendingSkip = scope.launch { delay(HOLD_MS); skip(dir) }
            return true
        }
        // Held: no skip; move by the time since the last repeat, sped up.
        pendingSkip?.cancel()
        pendingSkip = null
        val elapsed = (now - lastKeyAt).coerceIn(0, 300)
        lastKeyAt = now
        seekBy(dir * elapsed * SCRUB_SPEED)
        return true
    }

    private fun skip(dir: Int) = if (dir > 0) next() else previous()

    private fun seekBy(ms: Long) {
        if (player.mediaItemCount == 0 || switching) return
        val dur = player.duration
        val end = if (dur == C.TIME_UNSET) Long.MAX_VALUE else (dur - 1000).coerceAtLeast(0)
        player.seekTo((player.currentPosition + ms).coerceIn(0, end))
    }

    // ---- Queue ----

    /** Play `tracks` from `at`. One song alone gets its radio queued after it. */
    fun play(tracks: List<Track>, at: Int = 0, radio: Boolean = tracks.size == 1) {
        queue.value = tracks
        unshuffled = null
        shuffled.value = false
        start(at)
        if (radio) scope.launch {
            val first = tracks[at]
            runCatching { tracks(Core.arr("radio", "videoId" to first.id)) }.onSuccess { more ->
                if (queue.value.firstOrNull()?.id == first.id) {
                    queue.value = queue.value + more.filter { it.id != first.id }
                    prefetchNext()
                }
            }
        }
    }

    fun playNext(t: Track) {
        val q = queue.value.toMutableList()
        q.add((index.value + 1).coerceAtMost(q.size), t)
        queue.value = q
        dropPrefetch(); prefetchNext()
    }

    fun next() {
        when {
            index.value + 1 < queue.value.size -> start(index.value + 1)
            repeat.value == Player.REPEAT_MODE_ALL && queue.value.isNotEmpty() -> start(0)
        }
    }

    // ---- Like, radio, shuffle and repeat (the car's and notification's extra buttons) ----

    /** Whether the song playing is liked; null while unknown, or when signed out. */
    val liked = MutableStateFlow<Boolean?>(null)
    val shuffled = MutableStateFlow(false)
    /** [Player.REPEAT_MODE_OFF], [Player.REPEAT_MODE_ALL] (the queue) or [Player.REPEAT_MODE_ONE] (the song). */
    val repeat = MutableStateFlow(Player.REPEAT_MODE_OFF)
    /** The songs after the current one as they were before shuffling, to put back. */
    private var unshuffled: List<Track>? = null
    private var likeJob: Job? = null

    private fun loadLiked(t: Track?) {
        likeJob?.cancel()
        liked.value = null
        if (t == null) return
        likeJob = scope.launch {
            liked.value = runCatching { Core.any("rating", "videoId" to t.id).toString() == "Like" }.getOrNull()
        }
    }

    fun toggleLike() {
        val t = current.value ?: return
        val to = liked.value != true
        liked.value = to
        scope.launch {
            runCatching { Core.any("setLike", "videoId" to t.id, "like" to to) }
                .onFailure { if (current.value?.id == t.id) liked.value = !to }
        }
    }

    /** Replace what's coming up with the playing song's radio; the song itself plays on. */
    fun startRadio() {
        val t = current.value ?: return
        scope.launch {
            val more = runCatching { tracks(Core.arr("radio", "videoId" to t.id)) }.getOrNull() ?: return@launch
            if (current.value?.id != t.id) return@launch
            setUpcoming(more.filter { it.id != t.id })
            unshuffled = null
            shuffled.value = false
        }
    }

    /** Shuffle the songs after the current one; off puts them back in order. */
    fun toggleShuffle() {
        if (!shuffled.value) {
            val rest = queue.value.drop(index.value + 1)
            unshuffled = rest
            setUpcoming(rest.shuffled())
            shuffled.value = true
        } else {
            unshuffled?.let { before ->
                // Songs added while shuffled stay; the rest go back to their order.
                val now = queue.value.drop(index.value + 1)
                setUpcoming(before.filter { b -> now.any { it.id == b.id } } + now.filter { n -> before.none { it.id == n.id } })
            }
            unshuffled = null
            shuffled.value = false
        }
    }

    /** Off → the whole queue → this song → off. */
    fun cycleRepeat() = setRepeat(when (repeat.value) {
        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
        else -> Player.REPEAT_MODE_OFF
    })

    fun setRepeat(mode: Int) {
        repeat.value = mode
        // ExoPlayer loops a single song itself; the queue's wrap-around is [next]'s.
        player.repeatMode = if (repeat.value == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    /** Take a song that hasn't played yet out of the queue. */
    fun remove(i: Int) {
        if (i <= index.value || i !in queue.value.indices) return
        val gone = queue.value[i]
        queue.value = queue.value.toMutableList().apply { removeAt(i) }
        unshuffled = unshuffled?.let { l -> l.indexOfFirst { it.id == gone.id }.let { k -> if (k < 0) l else l.toMutableList().apply { removeAt(k) } } }
        if (i == index.value + 1) nextChanged()
    }

    /** Move a song still to come to another place among those to come. */
    fun move(from: Int, to: Int) {
        val q = queue.value
        if (from <= index.value || to <= index.value || from !in q.indices || to !in q.indices || from == to) return
        queue.value = q.toMutableList().apply { add(to, removeAt(from)) }
        if (minOf(from, to) == index.value + 1) nextChanged()
    }

    /** The song after the current one changed: stop loading the old one, load the new. */
    private fun nextChanged() {
        loadAhead?.second?.cancel(); loadAhead = null
        dropPrefetch(); prefetchNext()
    }

    private fun setUpcoming(rest: List<Track>) {
        queue.value = queue.value.take(index.value + 1) + rest
        loadAhead?.second?.cancel(); loadAhead = null
        dropPrefetch(); prefetchNext()
    }

    /** Whether the player still holds the song before the one being loaded (see [start]). */
    private val switching get() = startJob?.isActive == true

    fun previous() {
        // While a skip loads, the player's position is the old song's: count it as the start.
        val pos = if (switching) 0L else player.currentPosition
        if (pos > 3000 || index.value <= 0) { if (!switching) player.seekTo(0) } else start(index.value - 1)
    }

    fun toggle() { if (player.isPlaying) player.pause() else player.play() }

    fun jump(i: Int) = start(i)

    private fun setIndex(i: Int) {
        index.value = i
        val t = queue.value.getOrNull(i)
        if (t?.id != current.value?.id) loadLiked(t)
        current.value = t
    }

    private fun start(i: Int) {
        val t = queue.value.getOrNull(i) ?: return
        setIndex(i)
        error.value = null
        startJob?.cancel()
        // A song loading ahead that isn't the one now wanted next stops; the player reads what it got.
        loadAhead?.let { (id, job) -> if (queue.value.getOrNull(i + 1)?.id != id) { job.cancel(); loadAhead = null } }
        // The next song may still be resolving: take it over rather than cancel it with the rest.
        val ready = prefetch?.takeIf { it.first == i }?.second
        if (ready != null) prefetch = null
        dropPrefetch()
        // Keep the old item, paused, until the new one is ready, showing the new song's
        // details meanwhile. An empty player reads as "stopped" to Android Auto, which then
        // leaves its Now Playing screen on every skip.
        if (player.mediaItemCount > 0) {
            player.pause()
            player.currentMediaItem?.let { old ->
                player.replaceMediaItem(player.currentMediaItemIndex, old.buildUpon().setMediaMetadata(metadata(t)).build())
            }
        }
        loading.value = true
        startJob = scope.launch {
            try {
                val item = ready?.await() ?: resolve(t)
                player.setMediaItem(item)
                player.prepare()
                player.play()
                prefetchNext()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                loading.value = false
                error.value = "Can't play ${t.title}: ${e.message}"
            }
        }
    }

    private fun dropPrefetch() {
        prefetch?.second?.cancel()
        prefetch = null
        while (player.mediaItemCount > 1) player.removeMediaItem(player.mediaItemCount - 1)
    }

    private fun prefetchNext() {
        val n = index.value + 1
        val t = queue.value.getOrNull(n) ?: return
        if (prefetch?.first == n) return
        val d = scope.async { resolve(t) }
        prefetch = n to d
        scope.launch {
            val item = runCatching { d.await() }.getOrNull() ?: return@launch
            // Still the next song, and nothing queued after the current one yet.
            if (prefetch?.second === d && player.mediaItemCount == 1) player.addMediaItem(item)
        }
    }

    /** Where `t` plays from: its download, else the stream the core picks. */
    private fun metadata(t: Track): MediaMetadata = MediaMetadata.Builder().setTitle(t.title).setArtist(t.artistLine)
        .setAlbumTitle(t.album?.name).setArtworkUri(hiRes(t.thumb)?.let(Uri::parse)).build()

    private suspend fun resolve(t: Track): MediaItem {
        val b = MediaItem.Builder().setMediaId(t.id).setMediaMetadata(metadata(t))
        Downloads.file(t.id)?.let { return b.setUri(Uri.fromFile(it)).build() }
        // Kept whole from an earlier play: no stream to look up, and no network needed.
        withContext(Dispatchers.IO) { AudioCache.whole(t.id, b) }?.let { return it }
        val s = Core.obj("stream", "videoId" to t.id)
        val extras = Bundle().apply { putString("ua", s.optString("userAgent")) }
        b.setRequestMetadata(MediaItem.RequestMetadata.Builder().setExtras(extras).build())
        return when (s.getString("kind")) {
            "hls" -> b.setUri(Uri.fromFile(File(s.getString("path")))).setMimeType(MimeTypes.APPLICATION_M3U8).build()
            else -> {
                val size = if (s.isNull("size")) null else s.optLong("size").takeIf { it > 0 }
                AudioCache.key(t.id, size)?.let { b.setCustomCacheKey(it) }
                b.setUri(s.getString("url")).build()
            }
        }
    }
}

/** Each item's requests go out with the user agent its stream was resolved for. */
@OptIn(UnstableApi::class)
private class UaSourceFactory(private val ctx: Context) : MediaSource.Factory {
    override fun setDrmSessionManagerProvider(p: DrmSessionManagerProvider) = this
    override fun setLoadErrorHandlingPolicy(p: LoadErrorHandlingPolicy) = this
    override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_HLS, C.CONTENT_TYPE_OTHER)
    override fun createMediaSource(item: MediaItem): MediaSource {
        val conf = item.localConfiguration
        val ua = item.requestMetadata.extras?.getString("ua")
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).apply { if (ua != null) setUserAgent(ua) }
        val plain = DefaultDataSource.Factory(ctx, http)
        // Songs are read through the cache and kept as they stream: an HLS one's segments
        // (its playlist is a file here already), or a file with a cache key.
        if (conf?.mimeType == MimeTypes.APPLICATION_M3U8) {
            val segments = AudioCache.Segments(item.mediaId, conf.uri.toFile())
            val data: DataSource.Factory = if (segments.keys.isEmpty()) plain else AudioCache.dataSource(ctx, ua, segments)
            return HlsMediaSource.Factory(HlsDataSourceFactory { type -> (if (type == C.DATA_TYPE_MEDIA) data else plain).createDataSource() }).createMediaSource(item)
        }
        val data: DataSource.Factory = if (conf?.customCacheKey != null) AudioCache.dataSource(ctx, ua) else plain
        return ProgressiveMediaSource.Factory(data).createMediaSource(item)
    }
}

/** Songs saved for offline play: files under filesDir/downloads, and an index of their tracks. */
object Downloads {
    private lateinit var dir: File
    private val indexFile get() = File(dir, "index.json")
    val saved = MutableStateFlow<List<Track>>(emptyList())
    val busy = MutableStateFlow<Set<String>>(emptySet())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun init(ctx: Context) {
        if (::dir.isInitialized) return
        dir = File(ctx.filesDir, "downloads").apply { mkdirs() }
        val idx = runCatching { JSONObject(indexFile.readText()) }.getOrNull() ?: JSONObject()
        saved.value = idx.keys().asSequence().mapNotNull { k -> runCatching { track(idx.getJSONObject(k)) }.getOrNull() }
            .filter { file(it.id) != null }.toList()
    }

    fun file(id: String): File? =
        listOf("m4a", "aac").map { File(dir, "$id.$it") }.firstOrNull { it.exists() }

    fun download(t: Track, done: (String?) -> Unit = {}) {
        if (t.id in busy.value || file(t.id) != null) return
        busy.value = busy.value + t.id
        scope.launch {
            val err = runCatching { Core.obj("download", "videoId" to t.id, "dir" to dir.absolutePath) }.exceptionOrNull()
            busy.value = busy.value - t.id
            if (err == null) {
                saved.value = saved.value.filter { it.id != t.id } + t
                save()
            }
            done(err?.message)
        }
    }

    fun delete(t: Track) {
        file(t.id)?.delete()
        saved.value = saved.value.filter { it.id != t.id }
        save()
    }

    private fun save() {
        val o = JSONObject()
        saved.value.forEach { o.put(it.id, it.json) }
        indexFile.writeText(o.toString())
    }
}

/**
 * The player as the media session (notification, Android Auto) sees it: ExoPlayer's
 * playback, but with ytm's whole queue as the playlist, so Auto's queue button lists it.
 * ExoPlayer itself holds only the song playing and the next one (see [Playback]); the
 * session's skips and queue taps come back here and go through [Playback]'s queue.
 */
@OptIn(UnstableApi::class)
internal class QueuePlayer(private val exo: Player) : ForwardingSimpleBasePlayer(exo) {
    fun refresh() = invalidateState()

    override fun getState(): State {
        val s = super.getState()
        val q = Playback.queue.value
        val i = Playback.index.value
        val commands = s.availableCommands.buildUpon().addAll(
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS,
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, COMMAND_SEEK_TO_MEDIA_ITEM, COMMAND_GET_TIMELINE,
        ).build()
        val playing = s.playlist.getOrNull(s.currentMediaItemIndex)
        if (i !in q.indices || playing == null) return s.buildUpon().setAvailableCommands(commands).build()
        val list = q.mapIndexed { n, t ->
            // The song playing keeps ExoPlayer's details (length, seekable, the car's lyric line).
            if (n == i) playing.buildUpon().setUid(uid(n, t)).build()
            else MediaItemData.Builder(uid(n, t)).setMediaItem(t.toItem()).build()
        }
        return s.buildUpon().setAvailableCommands(commands).setPlaylist(list).setCurrentMediaItemIndex(i)
            .setRepeatMode(Playback.repeat.value).build()
    }

    private fun uid(n: Int, t: Track) = "$n/${t.id}"

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when {
            seekCommand == COMMAND_SEEK_TO_NEXT || seekCommand == COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> Playback.next()
            seekCommand == COMMAND_SEEK_TO_PREVIOUS || seekCommand == COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> Playback.previous()
            // A song picked from the queue.
            mediaItemIndex != Playback.index.value && mediaItemIndex in Playback.queue.value.indices -> Playback.jump(mediaItemIndex)
            else -> exo.seekTo(if (positionMs == C.TIME_UNSET) 0 else positionMs)
        }
        return Futures.immediateVoidFuture()
    }

    // Controllers (Android Auto, Assistant) hand over items by id: they play through the queue.
    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        Playback.playItems(mediaItems, if (startIndex == C.INDEX_UNSET) 0 else startIndex)
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        if (exo.mediaItemCount > 0) exo.prepare()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        Playback.setRepeat(repeatMode)
        return Futures.immediateVoidFuture()
    }
}
