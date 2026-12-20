package io.github.mohamed0hussein.ytm

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.runBlocking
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

    @Test fun longMixesAndUnknownSizesAreNotKept() {
        assertNull(AudioCache.key("mix", 41L shl 20))
        assertNull(AudioCache.key("feed", null))
        assertEquals("s:123", AudioCache.key("s", 123))
    }
}
