package io.github.mohamed0hussein.ytm

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Aeri's theme presets, as the phone reads them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemesTest {
    @Test fun everyPresetLoadsWithItsPicture() {
        Themes.init(RuntimeEnvironment.getApplication())
        val all = Themes.all.value
        assertEquals(30, all.size)
        assertEquals("aeri", all.first().id) // Aeri's own look first
        // Every community theme has its marketplace picture; Aeri's own two (Aeri, Classic) draw the ghost instead.
        all.filter { it.creators != listOf("Aeri") }.forEach { assertNotNull("${it.id}'s picture", Themes.cover(it.id)) }
    }

    @Test fun aFieldLeftOutTakesAerisDefault() {
        val t = Themes.parse(JSONObject("""{"id":"x","name":"X"}"""))
        assertEquals("#ff0033", t.accent)
        assertEquals("cover_static", t.background)
        assertEquals(Color(0xFF030303), t.solid)
        assertEquals(Color(0xFFAAAAAA), t.textDim)
        assertEquals(3f, t.cardRadius)
    }

    @Test fun pickingAThemeRecoloursTheAppAndIsKept() {
        Themes.init(RuntimeEnvironment.getApplication())
        Themes.pick(Themes.all.value.first { it.id == "apple-music" })
        assertEquals(Color(0xFFFA586A), Ink.accent)
        assertEquals(Color.Black, Ink.bg)
        Themes.pick(Themes.all.value.first { it.id == "burn" })
        assertEquals(Color.White, Ink.accent)
        assertEquals(Color.Black, Ink.onAccent) // dark icons on a white accent
        assertEquals("burn", RuntimeEnvironment.getApplication().getSharedPreferences("ytm", 0).getString("theme", null))
        // A theme whose accent follows the artwork takes the song's colour.
        Themes.pick(Themes.all.value.first { it.id == "aeri" })
        Themes.coverAccent(Color(0xFF2ECC71))
        assertEquals(Color(0xFF2ECC71), Ink.accent)
        assertTrue(Ink.card > 0.dp)
    }
}
