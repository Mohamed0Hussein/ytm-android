package io.github.mohamed0hussein.ytm

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.core.net.toFile
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TreeSet
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Played songs kept on the phone, as Spotify and ytm-rs's "Keep played songs on disk" do:
 * a song played (or loaded ahead, see [Playback]) is kept as YouTube sent it, so playing it
 * again starts at once, with no network. Kept to the size picked in About › Storage, the
 * least recently played going first.
 *
 * A song comes in one of two ways. As one file (Premium), keyed `<video id>:<byte size>`:
 * the size names the exact file, so a later stream in another format never mixes with a
 * half-kept one. Or as HLS (everyone else), a playlist of short segments, each keyed by its
 * place in the song (see [Segments]): their URLs are new each time a song is looked up, so
 * they can't be the key. The core leaves the playlist in files/hls, to play it from again.
 *
 * Hour-long mixes ([MAX_SONG], [MAX_SECS]) aren't kept; a downloaded song plays from
 * Downloads and isn't kept here.
 */
@UnstableApi
object AudioCache {
    val SIZES_GB = listOf(1, 2, 5, 10)
    private const val DEFAULT_GB = 2
    private const val MAX_SONG = 40L shl 20
    private const val MAX_SECS = 45 * 60
    private const val SCHEME = "ytm-cache"

    private lateinit var prefs: SharedPreferences
    lateinit var cache: SimpleCache; private set
    /** The core's HLS playlists, `<video id>.m3u8`. */
    internal lateinit var playlists: File; private set
    /** Bytes kept, for About › Storage. */
    val used = MutableStateFlow(0L)
    private val evictor = LruEvictor { used.value = it }

    fun init(ctx: Context) {
        if (::cache.isInitialized) return
        prefs = ctx.getSharedPreferences("ytm", Context.MODE_PRIVATE)
        evictor.max = gb.toLong() shl 30
        cache = SimpleCache(File(ctx.filesDir, "audio_cache"), evictor, StandaloneDatabaseProvider(ctx))
        playlists = File(ctx.filesDir, "hls")
        thread(name = "hls-prune") { prune() }
    }

    /** Playlists of songs no longer kept go; a fresh one may be for a song just starting. */
    private fun prune() {
        val kept = cache.keys.mapTo(HashSet()) { it.substringBefore(':') }
        val dayAgo = System.currentTimeMillis() - 24 * 3600_000L
        playlists.listFiles()?.forEach { if (it.lastModified() < dayAgo && it.name.removeSuffix(".m3u8") !in kept) it.delete() }
    }

    /** The size kept to, in GB; a smaller one drops the least recently played at once. */
    var gb: Int
        get() = prefs.getInt("audioCacheGb", DEFAULT_GB).takeIf { it in SIZES_GB } ?: DEFAULT_GB
        set(v) {
            prefs.edit().putInt("audioCacheGb", v).apply()
            setMaxBytes(v.toLong() shl 30)
        }

    internal fun setMaxBytes(bytes: Long) {
        evictor.max = bytes
        synchronized(cache) { evictor.trim(cache) }
    }

    fun clear() {
        cache.keys.toList().forEach { cache.removeResource(it) }
    }

    /** The key for a stream of `size` bytes, or null when it isn't one to keep. */
    fun key(videoId: String, size: Long?): String? = size?.takeIf { it in 1..MAX_SONG }?.let { "$videoId:$it" }

    /** An HLS song's segments, from its playlist: each one's cache key, by its URL. */
    class Segments(videoId: String, playlist: File) {
        val keys: Map<String, String>
        init {
            val lines = runCatching { playlist.readLines() }.getOrDefault(emptyList())
            val urls = lines.filter { it.isNotBlank() && !it.startsWith("#") }
            val secs = lines.filter { it.startsWith("#EXTINF:") }.sumOf { it.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: 0.0 }
            // The count and length tell apart two cuts of a song, so their segments never mix.
            keys = if (secs > MAX_SECS) emptyMap()
                // Resolved as ExoPlayer does, to be found by the URL it asks for.
                else urls.withIndex().associate { (n, u) -> UriUtil.resolve(playlist.toURI().toString(), u) to "$videoId:hls-${urls.size}-${secs.roundToInt()}:$n" }
        }
    }

    /** The song, when every byte of it is kept: an item that plays from the phone alone. */
    fun whole(videoId: String, b: MediaItem.Builder): MediaItem? {
        val playlist = File(playlists, "$videoId.m3u8")
        if (playlist.exists()) {
            val keys = Segments(videoId, playlist).keys.values
            if (keys.isNotEmpty() && keys.all(::complete)) return b.setUri(Uri.fromFile(playlist)).setMimeType(MimeTypes.APPLICATION_M3U8).build()
        }
        val key = cache.keys.firstOrNull { it.startsWith("$videoId:") && !it.startsWith("$videoId:hls-") && complete(it) } ?: return null
        return b.setUri(Uri.parse("$SCHEME://$videoId")).setCustomCacheKey(key).build()
    }

    internal fun complete(key: String): Boolean {
        val len = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return len > 0 && cache.isCached(key, 0, len)
    }

    /** Reads through the cache, keeping what comes from the network; `segments` for an HLS song. */
    fun dataSource(ctx: Context, ua: String?, segments: Segments? = null): CacheDataSource.Factory {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).apply { if (ua != null) setUserAgent(ua) }
        return CacheDataSource.Factory().setCache(cache)
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(ctx, http) as DataSource.Factory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setCacheKeyFactory { spec -> spec.key ?: segments?.keys?.get(spec.uri.toString()) ?: spec.uri.toString() }
    }

    /** Downloads `item` into the cache ahead of time; stops when the coroutine is cancelled. */
    suspend fun fill(ctx: Context, item: MediaItem) = withContext(Dispatchers.IO) {
        val conf = item.localConfiguration ?: return@withContext
        val ua = item.requestMetadata.extras?.getString("ua")
        val parts = if (conf.mimeType == MimeTypes.APPLICATION_M3U8) Segments(item.mediaId, conf.uri.toFile()).keys.map { (url, key) -> Uri.parse(url) to key }
            else listOf(conf.uri to (conf.customCacheKey ?: return@withContext))
        for ((uri, key) in parts) {
            ensureActive()
            if (uri.scheme != SCHEME && !complete(key)) write(ctx, ua, uri, key)
        }
    }

    private suspend fun write(ctx: Context, ua: String?, uri: Uri, key: String) {
        val writer = CacheWriter(dataSource(ctx, ua).createDataSource(), DataSpec.Builder().setUri(uri).setKey(key).build(), null, null)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { writer.cancel() }
            runCatching { writer.cache() }
            if (cont.isActive) cont.resumeWith(Result.success(Unit))
        }
    }
}

/** Least recently used first, like Media3's own, but with a size that can change. */
@UnstableApi
private class LruEvictor(private val onSize: (Long) -> Unit) : CacheEvictor {
    @Volatile var max = 2L shl 30
    private var size = 0L
    private val spans = TreeSet<CacheSpan> { a, b ->
        if (a.lastTouchTimestamp != b.lastTouchTimestamp) a.lastTouchTimestamp.compareTo(b.lastTouchTimestamp) else a.compareTo(b)
    }

    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() {}
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != C.LENGTH_UNSET.toLong()) evict(cache, length)
    }
    override fun onSpanAdded(cache: Cache, span: CacheSpan) { spans.add(span); size += span.length; onSize(size); evict(cache, 0) }
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) { spans.remove(span); size -= span.length; onSize(size) }
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) { onSpanRemoved(cache, oldSpan); onSpanAdded(cache, newSpan) }

    /** Called with the cache's lock held, as its own callbacks are. */
    fun trim(cache: Cache) = evict(cache, 0)

    private fun evict(cache: Cache, needed: Long) {
        while (size + needed > max && spans.isNotEmpty()) cache.removeSpan(spans.first())
    }
}
