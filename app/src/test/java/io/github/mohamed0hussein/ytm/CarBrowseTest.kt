package io.github.mohamed0hussein.ytm

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.media3.session.legacy.MediaBrowserCompat
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The browse tree as Android Auto asks for it: through the support library's browser. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CarBrowseTest {
    private fun song(n: Int) = JSONObject().put("id", "song$n").put("title", "Song $n").put("artists", JSONArray())
        .put("thumbs", JSONArray().put(JSONObject().put("url", "https://lh3.googleusercontent.com/a$n=w60-h60").put("width", 60).put("height", 60)))
    private var running: org.robolectric.android.controller.ServiceController<PlaybackService>? = null

    @After fun tearDown() { if (::browser.isInitialized) browser.disconnect(); running?.destroy(); shadowOf(Looper.getMainLooper()).idle() }

    private fun until(ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!ok() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
    }

    private var home: () -> String = { "{}" }
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    private lateinit var browser: MediaBrowserCompat
    private val got = HashMap<String, List<String>>()

    private fun songsShelf(n: IntRange) = JSONObject().put("title", "Quick picks").put("kind", JSONObject().put("Songs", JSONObject().put("tracks", JSONArray(n.map(::song)))))
    private fun page(shelf: JSONObject, more: String? = null) = JSONObject().put("shelves", JSONArray().put(shelf)).put("continuation", more ?: JSONObject.NULL).toString()

    private fun connect() {
        Core.answer = { method, _ ->
            asked += method
            when (method) {
                "home" -> home()
                "homeMore" -> page(songsShelf(0 until 5))
                "radio" -> { Thread.sleep(300); JSONArray((20 until 70).map(::song)).toString() }
                "history" -> "[]"
                else -> "{}"
            }
        }
        val app = RuntimeEnvironment.getApplication()
        val name = ComponentName(app, PlaybackService::class.java)
        val bind = Intent("android.media.browse.MediaBrowserService").setComponent(name)
        val sc = Robolectric.buildService(PlaybackService::class.java, bind).create().also { running = it }
        shadowOf(app).setComponentNameAndServiceForBindService(name, sc.get().onBind(bind))
        browser = MediaBrowserCompat(app, name, object : MediaBrowserCompat.ConnectionCallback() {}, null)
        browser.connect()
        until { browser.isConnected }
    }

    /** Opens a tab as Auto does, once; reloads land in [got] by themselves. */
    private fun open(id: String, options: Bundle? = null) {
        val cb = object : MediaBrowserCompat.SubscriptionCallback() {
            override fun onChildrenLoaded(p: String?, c: MutableList<MediaBrowserCompat.MediaItem>?) { got[id] = c!!.map { it!!.description.title.toString() } }
            override fun onChildrenLoaded(p: String?, c: MutableList<MediaBrowserCompat.MediaItem>?, o: Bundle?) { got[id] = c!!.map { it!!.description.title.toString() } }
        }
        browser.subscribe(id, options ?: Bundle(), cb)
        until { id in got }
    }

    private fun lookBlank() = got.filterValues { it.isEmpty() }.keys

    @Test fun quickPicksComeAtOnceThenGrowAndAreThereNextTime() {
        home = { page(songsShelf(0 until 20)) }
        connect()
        open("home")
        assertEquals(20, got["home"]?.size) // the feed's songs, before the radios
        until { got["home"]?.size == 70 }
        assertEquals(70, got["home"]?.size)
        assertEquals(1, asked.count { it == "home" }) // the reload didn't start another

        // The next drive, with no network: the last list, not a blank.
        browser.disconnect(); running?.destroy(); shadowOf(Looper.getMainLooper()).idle(); got.clear()
        home = { """{"error":"no network"}""" }
        connect()
        open("home")
        assertEquals(70, got["home"]?.size)
    }

    @Test fun songsFurtherDownTheHomeFeedCount() {
        home = { page(JSONObject().put("title", "Albums").put("kind", JSONObject().put("Cards", JSONArray())), more = "next") }
        connect()
        open("home")
        assertEquals("Song 0", got["home"]?.first())
    }

    @Test fun anErrorOrEmptyTabSaysSoAndATapTriesAgain() {
        home = { """{"error":"no network"}""" }
        connect()
        Downloads.saved.value = emptyList()
        open("home")
        assertEquals(listOf("Couldn't load songs: no network. Tap to try again."), got["home"])
        open("downloads")
        assertEquals(1, got["downloads"]?.size)
        assertEquals(emptySet<String>(), lookBlank())
        until { false.also { Thread.sleep(20) } || asked.count { it == "home" } > 1 || asked.size > 50 || waited++ > 30 }
        assertEquals(1, asked.count { it == "home" }) // it doesn't go round failing

        home = { page(songsShelf(0 until 20)) }
        Playback.playItems(listOf(Playback.note("", retry = true)), 0)
        until { got["home"]!!.size > 1 }
        assertEquals("Song 0", got["home"]?.first())

        Downloads.saved.value = listOf(track(song(7))) // downloaded while the car is connected
        until { got["downloads"] == listOf("Song 7") }
        assertEquals(listOf("Song 7"), got["downloads"])
        Downloads.saved.value = emptyList()
    }
    private var waited = 0

    @Test fun aPageIsNoLongerThanAsked() {
        connect()
        Downloads.saved.value = (0 until 30).map { track(song(it)) }
        open("downloads", Bundle().apply { putInt(MediaBrowserCompat.EXTRA_PAGE, 1); putInt(MediaBrowserCompat.EXTRA_PAGE_SIZE, 20) })
        assertEquals((20 until 30).map { "Song $it" }, got["downloads"])
        Downloads.saved.value = emptyList()
    }
}
