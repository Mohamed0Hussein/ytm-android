package io.github.mohamed0hussein.ytm

import android.net.Uri
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Played songs kept on the phone: replayed with no network, least recently played dropped first. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioCacheTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        AudioCache.init(ctx)
        AudioCache.setMaxBytes(1L shl 30)
        AudioCache.clear()
    }

    /** A "stream" of `kb` KB on disk, as the core would hand over with its size. */
    private fun song(id: String, kb: Int): MediaItem {
        val f = File(ctx.cacheDir, "$id.m4a").apply { writeBytes(ByteArray(kb * 1024) { (it % 251).toByte() }) }
        return MediaItem.Builder().setMediaId(id).setUri(Uri.fromFile(f)).setCustomCacheKey(AudioCache.key(id, f.length())).build()
    }

    @Test fun aSongKeptWholePlaysFromThePhone() = runBlocking {
        assertNull(AudioCache.whole("a", MediaItem.Builder()))
        AudioCache.fill(ctx, song("a", 300))
        val item = AudioCache.whole("a", MediaItem.Builder().setMediaId("a"))
        assertNotNull(item)
        assertEquals("ytm-cache", item!!.localConfiguration!!.uri.scheme)
        assertEquals("a:${300 * 1024}", item.localConfiguration!!.customCacheKey)
        assertTrue(AudioCache.used.value >= 300 * 1024)
    }

    @Test fun theLeastRecentlyPlayedGoesFirst() = runBlocking {
        AudioCache.setMaxBytes(700L * 1024)
        AudioCache.fill(ctx, song("old", 300))
        Thread.sleep(5)
        AudioCache.fill(ctx, song("mid", 300))
        Thread.sleep(5)
        AudioCache.fill(ctx, song("new", 300)) // 900 KB > 700 KB: "old" has to go
        assertNull(AudioCache.whole("old", MediaItem.Builder()))
        assertNotNull(AudioCache.whole("mid", MediaItem.Builder()))
        assertNotNull(AudioCache.whole("new", MediaItem.Builder()))
    }

    @Test fun aSmallerSizeTrimsAtOnce() = runBlocking {
        AudioCache.fill(ctx, song("x", 300))
        AudioCache.fill(ctx, song("y", 300))
        AudioCache.setMaxBytes(400L * 1024)
        assertTrue(AudioCache.used.value <= 400L * 1024)
        assertFalse(AudioCache.whole("x", MediaItem.Builder()) != null && AudioCache.whole("y", MediaItem.Builder()) != null)
    }

    /** An HLS song as the core leaves it: a playlist in files/hls; `look` makes its URLs new, as each look-up does. */
    private fun hls(id: String, look: Int, segments: Int = 4, secs: Double = 5.0): MediaItem {
        val playlist = File(AudioCache.playlists, "$id.m3u8").apply { parentFile!!.mkdirs() }
        playlist.writeText("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-PLAYLIST-TYPE:VOD\n" + (0 until segments).joinToString("") { n ->
            val f = File(ctx.cacheDir, "$id-$look-$n.aac").apply { writeBytes(ByteArray(50 * 1024) { (n + it % 100).toByte() }) }
            "#EXTINF:$secs,\n${Uri.fromFile(f)}\n"
        } + "#EXT-X-ENDLIST\n")
        return MediaItem.Builder().setMediaId(id).setUri(Uri.fromFile(playlist)).setMimeType(MimeTypes.APPLICATION_M3U8).build()
    }

    @Test fun anHlsSongIsKeptAndPlaysWithItsUrlsGone() = runBlocking {
        val item = hls("h", look = 1)
        assertNull(AudioCache.whole("h", MediaItem.Builder()))
        AudioCache.fill(ctx, item)
        assertEquals(200L * 1024, AudioCache.used.value)
        ctx.cacheDir.listFiles()!!.filter { it.name.startsWith("h-") }.forEach { it.delete() } // the URLs expire

        val list = File(AudioCache.playlists, "h.m3u8")
        val text = list.readText()
        list.delete()
        assertNull(AudioCache.whole("h", MediaItem.Builder())) // a lone segment isn't the song
        list.writeText(text)

        val kept = AudioCache.whole("h", MediaItem.Builder().setMediaId("h"))
        assertEquals(MimeTypes.APPLICATION_M3U8, kept!!.localConfiguration!!.mimeType)
        val segments = AudioCache.Segments("h", File(AudioCache.playlists, "h.m3u8"))
        assertEquals(4, segments.keys.size)
        segments.keys.keys.forEachIndexed { n, url ->
            val src = AudioCache.dataSource(ctx, null, segments).createDataSource()
            src.open(DataSpec(Uri.parse(url)))
            assertEquals(n.toByte(), DataSourceUtil.readToEnd(src).also { assertEquals(50 * 1024, it.size) }[0])
            src.close()
        }
    }

    @Test fun anHlsSongLookedUpAgainFindsItsSegments() = runBlocking {
        AudioCache.fill(ctx, hls("h", look = 1))
        AudioCache.fill(ctx, hls("h", look = 2)) // new URLs, the same song
        assertEquals(200L * 1024, AudioCache.used.value)
        hls("h", look = 3, segments = 5) // cut another way: not the same segments
        assertNull(AudioCache.whole("h", MediaItem.Builder()))
        assertTrue(AudioCache.Segments("mix", File(AudioCache.playlists, "mix.m3u8").also { hls("mix", 1, secs = 1000.0) }).keys.isEmpty())
    }

    @Test fun playingAnHlsSongKeepsIt() {
        val dir = AudioCache.playlists.apply { mkdirs() }
        // Real AAC segments, three seconds in all.
        val segs = (0..2).map { n -> File(ctx.cacheDir, "real-$n.aac").apply { writeBytes(AudioCacheTest::class.java.getResourceAsStream("/tone.aac")!!.readBytes()) } }
        File(dir, "real.m3u8").writeText("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:1\n#EXT-X-PLAYLIST-TYPE:VOD\n" +
            segs.joinToString("") { "#EXTINF:1.000,\n${Uri.fromFile(it)}\n" } + "#EXT-X-ENDLIST\n")
        Core.answer = { method, _ -> if (method == "stream") JSONObject().put("kind", "hls").put("path", File(dir, "real.m3u8").path).put("userAgent", "t").toString() else "{}" }
        Downloads.init(ctx)
        Playback.init(ctx)
        Playback.play(listOf(track(JSONObject().put("id", "real").put("title", "t").put("artists", JSONArray()).put("thumbs", JSONArray()))), 0, radio = false)
        val end = System.currentTimeMillis() + 8000
        while (AudioCache.whole("real", MediaItem.Builder()) == null && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertNotNull(AudioCache.whole("real", MediaItem.Builder()))
        assertEquals(segs.sumOf { it.length() }, AudioCache.used.value)
        assertEquals(setOf("real:hls-3-3:0", "real:hls-3-3:1", "real:hls-3-3:2"), AudioCache.cache.keys.toSet()) // the playlist itself isn't
    }

    @Test fun longMixesAndUnknownSizesAreNotKept() {
        assertNull(AudioCache.key("mix", 41L shl 20))
        assertNull(AudioCache.key("feed", null))
        assertEquals("s:123", AudioCache.key("s", 123))
    }
}
