package io.github.mohamed0hussein.ytm

import androidx.compose.ui.text.font.FontWeight
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LyricsTest {
    private fun line(text: String, vararg parts: LyricPart) = LyricLine(parts.first().start, parts.sumOf { it.dur }, text, parts.toList())

    @Test fun syllablesJoinIntoOneWord() {
        val l = line("Hello world", LyricPart(0, 200, "Hel"), LyricPart(200, 200, "lo"), LyricPart(400, 400, " world"))
        assertEquals(listOf(LyricWord("Hello ", 0, 400), LyricWord("world", 400, 800)), lyricWords(l))
    }

    @Test fun separatePartsAreSeparateWords() {
        val l = line("Hello world", LyricPart(0, 300, "Hello"), LyricPart(300, 300, "world"))
        assertEquals(listOf("Hello ", "world"), lyricWords(l).map { it.text })
    }

    @Test fun twoWordsInOnePartShareItsTimeByLetter() {
        val l = line("ab cd", LyricPart(0, 500, "ab cd"))
        assertEquals(listOf(LyricWord("ab ", 0, 250), LyricWord("cd", 250, 500)), lyricWords(l))
    }

    @Test fun lineTimedLyricsGiveEveryWordTheLine() {
        val l = LyricLine(1000, 2000, "one two", emptyList())
        assertEquals(listOf(LyricWord("one ", 1000, 3000), LyricWord("two", 1000, 3000)), lyricWords(l))
    }

    @Test fun parsesDuetsBackgroundsAndInstrumentals() {
        val ly = lyrics(JSONObject("""{"sync":"Word","provider":"BLyricsRich","songwriters":["A"],"lines":[
            {"start":0,"dur":800,"text":"hi","agent":"v2","parts":[{"start":0,"dur":400,"text":"hi","bg":false},{"start":400,"dur":400,"text":"(oh)","bg":true}]},
            {"start":800,"dur":3000,"text":"","instrumental":true,"parts":[]}]}"""))!!
        assertTrue(ly.wordSynced)
        assertEquals("v2", ly.lines[0].agent)
        assertEquals(listOf("hi"), ly.lines[0].parts.map { it.text })
        assertEquals(listOf("(oh)"), ly.lines[0].bg.map { it.text })
        assertTrue(ly.lines[1].instrumental)
        assertEquals(listOf("A"), ly.songwriters)
    }

    private fun words(text: String) = lyricWords(LyricLine(0, 1000, text, emptyList()))
    /** The line's words as they show, left to right. */
    private fun shown(text: String) = words(text).let { w -> rowOrder(wordLevels(w), 0, w.size).map { w[it].text.trim() } }

    @Test fun rightToLeftLinesAreTold() {
        assertTrue(rtl("حبيبي يا نور العين"))
        assertTrue(rtl("(يا ليل) oh")) // a bracket has no direction
        assertTrue(rtl("שלום עולם"))
        assertTrue(rtl("دوستت دارم"))
        assertTrue(!rtl("Habibi يا نور"))
        assertTrue(!rtl("123") && !rtl("♪") && !rtl(""))
    }

    @Test fun wordsShowInTheOrderTheyreRead() {
        assertEquals(listOf("العين", "نور", "يا", "حبيبي"), shown("حبيبي يا نور العين"))
        assertEquals(listOf("one", "two", "three"), shown("one two three"))
        // English inside Arabic, and Arabic inside English, keep their own order.
        assertEquals(listOf("جدا", "love", "you", "انا"), shown("انا love you جدا"))
        assertEquals(listOf("oh", "نور", "يا", "baby"), shown("oh يا نور baby"))
        // A row of its own is ordered on its own.
        val w = words("حبيبي يا نور العين")
        assertEquals(listOf(3, 2), rowOrder(wordLevels(w), 2, 4))
        assertEquals(emptyList<Int>(), wordLevels(emptyList()).toList().map { it.toInt() })
    }

    @Test fun everyPresetsLyricStyleParses() {
        Themes.init(org.robolectric.RuntimeEnvironment.getApplication())
        val all = Themes.all.value
        assertTrue(all.size >= 30)
        all.forEach { t ->
            val l = t.lyrics
            assertTrue("${t.id} size ${l.sizeSp}", l.sizeSp in 22f..34f)
            assertTrue("${t.id} anchor ${l.anchor}", l.anchor in 0f..1f)
            assertEquals("${t.id} ease", 4, l.scrollEase.size)
        }
        assertEquals(LyricLook(), LyricLook.parse(null))
        assertEquals(FontWeight.Bold, LyricLook().weight)
    }
}
