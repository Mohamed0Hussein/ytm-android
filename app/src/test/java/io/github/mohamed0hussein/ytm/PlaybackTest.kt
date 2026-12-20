package io.github.mohamed0hussein.ytm

import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Skipping (from the car, the notification or the app) while songs are still resolving. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackTest {
    private val songs = (0 until 4).map { n ->
        track(JSONObject().put("id", "song$n").put("title", "Song $n").put("artists", JSONArray()).put("thumbs", JSONArray()))
    }

    @Before fun setUp() {
        // Each stream takes a moment to resolve, as on a phone.
        Core.answer = { method, _ ->
            if (method == "stream") { Thread.sleep(400); JSONObject().put("kind", "url").put("url", "file:///nonexistent/a.m4a").put("userAgent", "test").toString() }
            else "{}"
        }
        Downloads.init(RuntimeEnvironment.getApplication())
        Playback.init(RuntimeEnvironment.getApplication())
    }

    private fun playingId() = Playback.player.currentMediaItem?.mediaId

    /** Runs the main thread until `ok`, for up to five seconds. */
    private fun until(ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!ok() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
    }

    @Test fun skipWhileTheNextSongIsStillLoading() {
        Playback.play(songs, 0, radio = false)
        until { playingId() == "song0" }
        assertEquals("song0", playingId())
        // The next song is resolving in the background now: skip before it's ready.
        Playback.next()
        until { playingId() == "song1" }
        assertEquals("song1", playingId())
    }

    @Test fun previousWhileASkipIsLoadingGoesBackASong() {
        Playback.play(songs, 1, radio = false)
        until { playingId() == "song1" }
        Playback.player.seekTo(30_000)
        Playback.next() // to song2, still resolving
        Playback.previous() // back to song1, not the start of the old song
        until { playingId() == "song1" && Playback.index.value == 1 && Playback.player.currentPosition < 3000 }
        assertEquals(1, Playback.index.value)
        assertEquals("song1", playingId())
    }
}
