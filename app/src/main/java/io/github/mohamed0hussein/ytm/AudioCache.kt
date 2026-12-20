package io.github.mohamed0hussein.ytm

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TreeSet

/**
 * Played songs kept on the phone, as Spotify and ytm-rs's "Keep played songs on disk" do:
 * a song played (or loaded ahead, see [Playback]) is kept as YouTube sent it, so playing it
 * again starts at once, with no network. Kept to the size picked in About › Storage, the
 * least recently played going first.
 *
 * Keyed by `<video id>:<byte size>`: the size names the exact file, so a later stream in
 * another format never mixes with a half-kept one. Only whole single-file streams of up
 * to [MAX_SONG] are kept (not HLS, not hour-long mixes); a downloaded song plays from
 * Downloads and isn't kept here.
 */
@UnstableApi
object AudioCache {
    val SIZES_GB = listOf(1, 2, 5, 10)
    private const val DEFAULT_GB = 2
    private const val MAX_SONG = 40L shl 20
    private const val SCHEME = "ytm-cache"

    private lateinit var prefs: SharedPreferences
    lateinit var cache: SimpleCache; private set
    private val evictor = LruEvictor()
    /** Bytes kept, for About › Storage. */
    val used = MutableStateFlow(0L)

    fun init(ctx: Context) {
        if (::cache.isInitialized) return
        prefs = ctx.getSharedPreferences("ytm", Context.MODE_PRIVATE)
        evictor.max = gb.toLong() shl 30
        cache = SimpleCache(File(ctx.filesDir, "audio_cache"), evictor, StandaloneDatabaseProvider(ctx))
        used.value = cache.cacheSpace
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
        used.value = cache.cacheSpace
    }

    fun clear() {
        cache.keys.toList().forEach { cache.removeResource(it) }
        used.value = cache.cacheSpace
    }

    /** The key for a stream of `size` bytes, or null when it isn't one to keep. */
    fun key(videoId: String, size: Long?): String? = size?.takeIf { it in 1..MAX_SONG }?.let { "$videoId:$it" }

    /** The song, when every byte of it is kept: an item that plays from the phone alone. */
    fun whole(videoId: String, b: MediaItem.Builder): MediaItem? {
        val key = cache.keys.firstOrNull { it.startsWith("$videoId:") && complete(it) } ?: return null
        return b.setUri(Uri.parse("$SCHEME://$videoId")).setCustomCacheKey(key).build()
    }

    internal fun complete(key: String): Boolean {
        val len = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return len > 0 && cache.isCached(key, 0, len)
    }

    /** Reads through the cache, keeping what comes from the network. */
    fun dataSource(ctx: Context, ua: String?): CacheDataSource.Factory {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).apply { if (ua != null) setUserAgent(ua) }
        return CacheDataSource.Factory().setCache(cache)
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(ctx, http) as DataSource.Factory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setEventListener(object : CacheDataSource.EventListener {
                override fun onCachedBytesRead(cacheSizeBytes: Long, cachedBytesRead: Long) { used.value = cacheSizeBytes }
                override fun onCacheIgnored(reason: Int) {}
            })
    }

    /** Downloads `item` into the cache ahead of time; stops when the coroutine is cancelled. */
    suspend fun fill(ctx: Context, item: MediaItem) = withContext(Dispatchers.IO) {
        val key = item.localConfiguration?.customCacheKey ?: return@withContext
        val uri = item.localConfiguration?.uri ?: return@withContext
        if (uri.scheme == SCHEME || complete(key)) return@withContext
        val ua = item.requestMetadata.extras?.getString("ua")
        val writer = CacheWriter(dataSource(ctx, ua).createDataSource(), DataSpec.Builder().setUri(uri).setKey(key).build(), null, null)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { writer.cancel() }
            runCatching { writer.cache() }
            if (cont.isActive) cont.resumeWith(Result.success(Unit))
        }
        used.value = cache.cacheSpace
    }
}

/** Least recently used first, like Media3's own, but with a size that can change. */
@UnstableApi
private class LruEvictor : CacheEvictor {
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
    override fun onSpanAdded(cache: Cache, span: CacheSpan) { spans.add(span); size += span.length; evict(cache, 0) }
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) { spans.remove(span); size -= span.length }
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) { onSpanRemoved(cache, oldSpan); onSpanAdded(cache, newSpan) }

    /** Called with the cache's lock held, as its own callbacks are. */
    fun trim(cache: Cache) = evict(cache, 0)

    private fun evict(cache: Cache, needed: Long) {
        while (size + needed > max && spans.isNotEmpty()) cache.removeSpan(spans.first())
    }
}
