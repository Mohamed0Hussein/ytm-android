package io.github.mohamed0hussein.ytm

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import org.robolectric.RuntimeEnvironment
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every screen, drawn with sample data in place of the Rust core, to check colours and
 * spacing without a phone. Run ./gradlew :app:testDebugUnitTest; the pictures land in
 * app/build/screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class Screenshots {
    @get:Rule val compose = createComposeRule()

    private fun song(n: Int) = JSONObject()
        .put("id", "song$n").put("title", listOf("Midnight City", "Weightless", "Retrograde", "Holocene", "Breathe Me", "Nightcall", "Teardrop", "Motion Sickness")[n % 8])
        .put("artists", JSONArray().put(JSONObject().put("name", listOf("M83", "Marconi Union", "James Blake", "Bon Iver")[n % 4]).put("id", "artist$n")))
        .put("album", JSONObject().put("name", "An album").put("id", "album$n"))
        .put("duration", 180 + n * 17).put("thumbs", JSONArray())

    private fun songs(k: Int) = JSONArray().apply { repeat(k) { put(song(it)) } }

    private fun card(n: Int, kind: String, round: Boolean = false) = JSONObject()
        .put("title", listOf("Late Night Drive", "Focus Flow", "Hurry Up, We're Dreaming", "Discovery Mix", "Chill Hits")[n % 5])
        .put("subtitle", "Playlist · YouTube Music").put("thumbs", JSONArray()).put("round", round)
        .put("target", JSONObject().put(kind, "$kind$n"))

    private fun cards(k: Int, kind: String, round: Boolean = false) = JSONArray().apply { repeat(k) { put(card(it, kind, round)) } }

    private fun answer(method: String): Any = when (method) {
        "home" -> JSONObject()
            .put("chips", JSONArray().apply { listOf("Relax", "Energize", "Focus", "Workout").forEach { put(JSONObject().put("title", it).put("params", it)) } })
            .put("shelves", JSONArray()
                .put(JSONObject().put("title", "Quick picks").put("kind", JSONObject().put("Songs", JSONObject().put("tracks", songs(6)))))
                .put(JSONObject().put("title", "Mixed for you").put("kind", JSONObject().put("Cards", cards(5, "Playlist")))))
            .put("continuation", JSONObject.NULL)
        "account" -> JSONObject().put("signedIn", true).put("name", "Sam").put("photo", "")
        "library" -> JSONObject().put("playlists", cards(4, "Playlist")).put("albums", cards(4, "Album")).put("artists", cards(4, "Artist", true))
        "search" -> JSONObject().put("tracks", songs(5)).put("artists", cards(3, "Artist", true)).put("albums", cards(4, "Album")).put("playlists", cards(3, "Playlist"))
        "playlist", "album" -> JSONObject().put("id", "x").put("title", "Late Night Drive").put("subtitle", "Playlist · 42 songs · 2 hours")
            .put("thumbs", JSONArray()).put("tracks", songs(10)).put("isAlbum", method == "album")
        "artist" -> JSONObject().put("name", "M83").put("banner", JSONArray()).put("description", "M83 is a French electronic music project formed in Antibes in 2001.")
            .put("top", songs(5)).put("releases", JSONArray().put(JSONObject().put("title", "Albums").put("cards", cards(4, "Album"))))
            .put("similar", cards(4, "Artist", true))
        "history" -> songs(8)
        "transferState" -> JSONObject().put("youtubeSignedIn", true).put("account", JSONObject().put("state", "signedIn").put("name", "Sam")
            .put("library", JSONArray().put(JSONObject().put("key", "liked").put("name", "Liked Songs").put("count", 812))
                .put(JSONObject().put("key", "p1").put("name", "Road trip").put("owner", "Sam").put("count", 64))))
        "lyrics" -> JSONObject().put("sync", "Word").put("provider", "BLyricsRich")
            .put("songwriters", JSONArray().put("Anthony Gonzalez").put("Yann Gonzalez"))
            .put("lines", JSONArray()
                .put(lyricLine(0, "Waiting in a car", "v1"))
                .put(lyricLine(2600, "Waiting for a ride in the dark", "v1", bg = "(in the dark)"))
                .put(JSONObject().put("start", 6000).put("dur", 4000).put("text", "").put("instrumental", true).put("parts", JSONArray()))
                .put(lyricLine(10000, "The night city grows", "v2"))
                .put(lyricLine(12800, "Look and see her eyes, they glow", "v2"))
                .put(lyricLine(15600, "Midnight city", "v1000"))
                .put(lyricLine(18000, "Waiting in a car", "v1")))
        else -> JSONObject()
    }

    /** A word-timed line: each word 400 ms, the background vocal after them. */
    private fun lyricLine(start: Int, text: String, agent: String, bg: String? = null): JSONObject {
        val parts = JSONArray()
        var t = start
        text.split(" ").forEachIndexed { i, w -> parts.put(JSONObject().put("start", t).put("dur", 400).put("text", if (i == 0) w else " $w").put("bg", false)); t += 400 }
        bg?.let { parts.put(JSONObject().put("start", t).put("dur", 800).put("text", it).put("bg", true)) }
        return JSONObject().put("start", start).put("dur", t - start + 400).put("text", text).put("agent", agent).put("parts", parts)
    }

    @Before fun fakeCore() {
        Core.answer = { method, _ -> answer(method).toString() }
        pageCache.clear()
        AudioCache.init(RuntimeEnvironment.getApplication())
        Pins.init(RuntimeEnvironment.getApplication())
        Pins.all.value = emptyMap()
        Themes.init(RuntimeEnvironment.getApplication())
        Themes.pick(Themes.all.value.first { it.id == Themes.DEFAULT })
        Playback.current.value = null
        Updater.state.value = Updater.State.Idle
    }

    private fun shoot(name: String, screen: Screen, playing: Boolean = false, open: String? = null, then: String? = null, theme: String? = null, later: (() -> Unit)? = null) {
        theme?.let { id -> Themes.pick(Themes.all.value.first { it.id == id }) }
        if (playing) {
            Playback.init(RuntimeEnvironment.getApplication())
            Playback.queue.value = tracks(songs(if (then != null) 8 else 3))
            Playback.index.value = 0
            Playback.current.value = track(song(0))
        }
        val nav = Nav().apply { if (screen in listOf(Screen.Home, Screen.Search, Screen.Library)) tab = screen else { tab = Screen.Library; open(screen) } }
        compose.mainClock.autoAdvance = false
        compose.setContent { YtmTheme { App(nav, signIn = {}, signInSpotify = {}) } }
        repeat(30) { compose.mainClock.advanceTimeBy(100); Thread.sleep(20) }
        open?.let {
            compose.onNodeWithText(it).performClick()
            repeat(30) { compose.mainClock.advanceTimeBy(100); Thread.sleep(20) }
        }
        then?.let {
            compose.onNodeWithText(it).performClick()
            repeat(30) { compose.mainClock.advanceTimeBy(100); Thread.sleep(20) }
        }
        later?.let {
            it()
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() // the clock is stopped
            repeat(10) { compose.mainClock.advanceTimeBy(100); Thread.sleep(20) }
        }
        // A dialog is a root of its own, on top.
        compose.onAllNodes(isRoot()).let { r -> r[r.fetchSemanticsNodes().size - 1] }.captureRoboImage("build/screenshots/$name.png")
    }

    @Test fun home() = shoot("home", Screen.Home)
    @Test fun search() = shoot("search", Screen.Search)
    @Test fun library() = shoot("library", Screen.Library)
    @Test fun playlist() = shoot("playlist", Screen.Playlist("x"))
    @Test fun album() = shoot("album", Screen.Album("x"))
    @Test fun artist() = shoot("artist", Screen.Artist("x"))
    @Test fun history() = shoot("history", Screen.History)
    @Test fun downloads() = shoot("downloads", Screen.Downloads)
    @Test fun about() = shoot("about", Screen.About)
    @Test fun import() = shoot("import", Screen.Import)
    private val release = Updater.Release(40, "Aeri 0.3.0 (build 40)", "", 28_989_656, null, listOf(
        "The update prompt says what's new, how big the update is, and how fast it's downloading.",
        "Smaller updates: only the parts that changed are downloaded, usually under 1 MB instead of 29 MB.",
        "Android Auto: Quick picks has playlists and albums as well as songs, and the Lyrics tab is gone.",
    ))
    @Test fun updatePrompt() {
        Updater.state.value = Updater.State.Available(release, 554_476)
        shoot("update-prompt", Screen.Home)
    }
    // The prompt stays up from the offer through the download, so start there and move on.
    @Test fun updateDownloading() {
        Updater.state.value = Updater.State.Available(release, 554_476)
        shoot("update-downloading", Screen.Home, later = { Updater.state.value = Updater.State.Downloading(release, 310_000, 554_476, 1_830_000) })
    }
    @Test fun updateInAbout() {
        Updater.state.value = Updater.State.Available(release, 554_476)
        shoot("update-about", Screen.About, later = {
            compose.onNodeWithText("Later").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        })
        compose.onNodeWithText("Later").assertDoesNotExist()
    }
    @Test fun miniPlayer() = shoot("mini-player", Screen.Home, playing = true)
    @Test fun nowPlaying() = shoot("now-playing", Screen.Search, playing = true, open = "Midnight City")
    @Test fun themes() = shoot("themes", Screen.Themes)
    @Test fun nowPlayingAppleMusic() = shoot("now-playing-apple-music", Screen.Search, playing = true, open = "Midnight City", theme = "apple-music")
    @Test fun nowPlayingBurn() = shoot("now-playing-burn", Screen.Search, playing = true, open = "Midnight City", theme = "burn")
    @Test fun nowPlayingSpinningRecord() = shoot("now-playing-spinning-record", Screen.Search, playing = true, open = "Midnight City", theme = "spinning-record")
    @Test fun homeMaterial3() = shoot("home-material3", Screen.Home, theme = "material3")
    @Test fun albumClassic() = shoot("album-classic", Screen.Album("x"), theme = "classic")
    @Test fun lyrics() = shoot("lyrics", Screen.Search, playing = true, open = "Midnight City", then = "Lyrics")
    @Test fun lyricsAppleMusic() = shoot("lyrics-apple-music", Screen.Search, playing = true, open = "Midnight City", then = "Lyrics", theme = "apple-music")
    @Test fun lyricsArabic() {
        Core.answer = { method, _ -> (if (method != "lyrics") answer(method) else JSONObject().put("sync", "Word").put("provider", "BLyricsRich").put("songwriters", JSONArray())
            .put("lines", JSONArray()
                .put(lyricLine(-600, "حبيبي يا نور العين يا ساكن خيالي", "v1", bg = "(يا نور العين)"))
                .put(lyricLine(4000, "انا love you جدا", "v1"))
                .put(JSONObject().put("start", 8000).put("dur", 4000).put("text", "").put("instrumental", true).put("parts", JSONArray()))
                .put(lyricLine(14000, "Habibi come back to me", "v1")))).toString() }
        shoot("lyrics-arabic", Screen.Search, playing = true, open = "Midnight City", then = "Lyrics")
    }
    @Test fun pins() {
        listOf(42_000L, 97_000L, 171_000L).forEach { Pins.add(track(song(0)).id, it) }
        shoot("pins", Screen.Search, playing = true, open = "Midnight City")
    }
    @Test fun pinsOnTheBar() {
        compose.setContent { YtmTheme { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(24.dp)) { SeekBar(110_000, 244_000, listOf(42_000L, 97_000L, 171_000L)) } } }
        compose.onRoot().captureRoboImage("build/screenshots/pins-bar.png")
    }
    @Test fun queue() = shoot("queue", Screen.Search, playing = true, open = "Midnight City", then = "Queue")
}
