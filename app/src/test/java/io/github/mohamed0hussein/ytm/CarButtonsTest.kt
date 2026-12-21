package io.github.mohamed0hussein.ytm

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Like, radio, shuffle and repeat: the extra buttons Android Auto shows in its player. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CarButtonsTest {
    private fun song(n: Int) = track(JSONObject().put("id", "song$n").put("title", "Song $n").put("artists", JSONArray()).put("thumbs", JSONArray()))
    private val songs = (0 until 6).map(::song)
    private val likes = mutableListOf<Boolean>()

    @Before fun setUp() {
        likes.clear()
        Core.answer = { method, args ->
            when (method) {
                "stream" -> JSONObject().put("kind", "url").put("url", "file:///nonexistent/a.m4a").put("userAgent", "test").toString()
                "rating" -> "\"Indifferent\""
                "setLike" -> { likes += JSONObject(args).getBoolean("like"); "true" }
                "radio" -> JSONArray((10 until 14).map { song(it).json }).toString()
                "lyrics" -> """{"sync":"Line","provider":"LrcLib","lines":[{"start":0,"dur":5000,"text":"one"},{"start":5000,"dur":5000,"text":""},{"start":10000,"dur":5000,"text":"three"}]}"""
                "account" -> """{"signedIn":true}"""
                else -> "{}"
            }
        }
        Downloads.init(RuntimeEnvironment.getApplication())
        Playback.init(RuntimeEnvironment.getApplication())
        Playback.play(songs, 0, radio = false)
        if (Playback.repeat.value != Player.REPEAT_MODE_OFF) repeat(3) { if (Playback.repeat.value != Player.REPEAT_MODE_OFF) Playback.cycleRepeat() }
        until { Playback.player.currentMediaItem?.mediaId == "song0" && Playback.liked.value != null }
    }

    private fun until(ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!ok() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
    }

    private fun upcoming() = Playback.queue.value.drop(Playback.index.value + 1).map { it.id }

    @Test fun shuffleMixesWhatsComingAndOffPutsItBack() {
        val before = upcoming()
        Playback.toggleShuffle()
        assertEquals(before.toSet(), upcoming().toSet())
        assertEquals("song0", Playback.current.value?.id) // the song playing stays
        Playback.toggleShuffle()
        assertEquals(before, upcoming())
    }

    @Test fun radioReplacesWhatsComingAndTheSongPlaysOn() {
        Playback.startRadio()
        until { upcoming().firstOrNull() == "song10" }
        assertEquals(listOf("song10", "song11", "song12", "song13"), upcoming())
        assertEquals("song0", Playback.current.value?.id)
    }

    @Test fun aSongTakenOutOrMovedChangesWhatsNext() {
        Playback.remove(1) // the next song: song2 is next now
        assertEquals(listOf("song2", "song3", "song4", "song5"), upcoming())
        Playback.move(4, 1) // song5 to the front of what's next
        assertEquals(listOf("song5", "song2", "song3", "song4"), upcoming())
        Playback.remove(0) // the song playing can't be taken out
        assertEquals("song0", Playback.current.value?.id)
        // The player loads the new next song ahead.
        until { Playback.player.mediaItemCount == 2 && Playback.player.getMediaItemAt(1).mediaId == "song5" }
        assertEquals("song5", Playback.player.getMediaItemAt(1).mediaId)
    }

    @Test fun repeatAllWrapsToTheFirstSong() {
        Playback.jump(5)
        until { Playback.player.currentMediaItem?.mediaId == "song5" }
        Playback.next() // the end: nothing more
        assertEquals(5, Playback.index.value)
        Playback.cycleRepeat() // the whole queue
        Playback.next()
        assertEquals(0, Playback.index.value)
        Playback.cycleRepeat() // this song
        assertEquals(Player.REPEAT_MODE_ONE, Playback.player.repeatMode)
        Playback.cycleRepeat() // off
        assertEquals(Player.REPEAT_MODE_OFF, Playback.player.repeatMode)
    }

    private var running: org.robolectric.android.controller.ServiceController<PlaybackService>? = null

    @After fun tearDown() {
        running?.destroy()
        running = null
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun connect(): MediaController {
        val app = RuntimeEnvironment.getApplication()
        val name = ComponentName(app, PlaybackService::class.java)
        val bind = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(name)
        val sc = Robolectric.buildService(PlaybackService::class.java, bind).create().also { running = it }
        val service = sc.get()
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(bind, name, service.onBind(bind))
        val f = MediaController.Builder(app, SessionToken(app, name)).buildAsync()
        until { f.isDone }
        return f.get()
    }

    @Test fun theWholeQueueShowsAndASongPickedFromItPlays() {
        val c = connect()
        until { c.currentTimeline.windowCount == 6 }
        assertEquals(6, c.currentTimeline.windowCount)
        assertEquals(0, c.currentMediaItemIndex)
        assertEquals("Song 4", c.getMediaItemAt(4).mediaMetadata.title.toString())

        c.seekToDefaultPosition(3) // a tap on the fourth song in Auto's queue
        until { Playback.player.currentMediaItem?.mediaId == "song3" }
        assertEquals(3, Playback.index.value)
        assertEquals("song3", Playback.player.currentMediaItem?.mediaId)
        until { c.currentMediaItemIndex == 3 }
        assertEquals(3, c.currentMediaItemIndex)

        c.seekToNext() // the car's next button
        until { Playback.player.currentMediaItem?.mediaId == "song4" }
        assertEquals("song4", Playback.player.currentMediaItem?.mediaId)

        Playback.toggleShuffle() // the queue the car shows follows
        until { (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId } == Playback.queue.value.map { it.id } }
        assertEquals(Playback.queue.value.map { it.id }, (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId })
        c.release()
    }

    @Test fun theLyricsTabFollowsTheSongAndATapJumpsToTheLine() {
        connect().release()
        val app = RuntimeEnvironment.getApplication()
        val reloads = mutableListOf<String>()
        val f = MediaBrowser.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
            .setListener(object : MediaBrowser.Listener {
                override fun onChildrenChanged(browser: MediaBrowser, parentId: String, itemCount: Int, params: MediaLibraryService.LibraryParams?) { reloads += parentId }
            }).buildAsync()
        until { f.isDone }
        val b = f.get()
        fun children(id: String) = b.getChildren(id, 0, 100, null).let { r -> until { r.isDone }; r.get().value!! }
        fun titles(id: String) = children(id).map { it.mediaMetadata.title.toString() }
        assertEquals(listOf("Quick picks", "Lyrics", "Liked songs", "Downloads"), titles("root"))
        assertEquals("History", titles("liked").first())
        assertEquals(listOf("▶ one", "♪", "three"), titles("lyrics"))

        val sub = b.subscribe("lyrics", null)
        until { sub.isDone }
        assertEquals(0, sub.get().resultCode)
        shadowOf(Looper.getMainLooper()).idle()
        // Robolectric clears the main looper between tests, and the app's own loop with it.
        val main = MainScope()
        main.launch { Playback.carLyricsLoop() }
        Playback.carConnected(+1)
        try {
            fun tick() = repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); Thread.sleep(50) }
            tick()
            reloads.clear()
            b.setMediaItem(children("lyrics")[2])
            until { Playback.player.currentPosition >= 10000 }
            assertEquals(10000L, Playback.player.currentPosition)
            assertEquals("song0", Playback.current.value?.id) // the song and its queue stay
            assertEquals(6, Playback.queue.value.size)
            tick()
            assertEquals("song0" to 2, Playback.carLine.value)
            until { reloads.isNotEmpty() }
            assertEquals("lyrics", reloads.firstOrNull())
            assertEquals(listOf("one", "♪", "▶ three"), titles("lyrics"))
            assertEquals("three", Playback.player.currentMediaItem?.mediaMetadata?.title.toString()) // the player's title line
        } finally { main.cancel(); Playback.carConnected(-1); b.release() }
    }

    @Test fun aConnectedControllerGetsTheButtonsAndCanPressThem() {
        val c = connect()
        until { c.mediaButtonPreferences.size == 4 }
        fun icons() = c.mediaButtonPreferences.map { it.icon }
        assertEquals(listOf(CommandButton.ICON_HEART_UNFILLED, CommandButton.ICON_RADIO, CommandButton.ICON_SHUFFLE_OFF, CommandButton.ICON_REPEAT_OFF), icons())

        c.sendCustomCommand(SessionCommand("ytm.like", Bundle.EMPTY), Bundle.EMPTY)
        c.sendCustomCommand(SessionCommand("ytm.shuffle", Bundle.EMPTY), Bundle.EMPTY)
        c.sendCustomCommand(SessionCommand("ytm.repeat", Bundle.EMPTY), Bundle.EMPTY)
        until { icons() == listOf(CommandButton.ICON_HEART_FILLED, CommandButton.ICON_RADIO, CommandButton.ICON_SHUFFLE_ON, CommandButton.ICON_REPEAT_ALL) }
        assertEquals(listOf(CommandButton.ICON_HEART_FILLED, CommandButton.ICON_RADIO, CommandButton.ICON_SHUFFLE_ON, CommandButton.ICON_REPEAT_ALL), icons())
        assertEquals(listOf(true), likes)

        c.release()
    }
}
