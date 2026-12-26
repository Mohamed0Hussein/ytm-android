package io.github.mohamed0hussein.ytm

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class UpdateNotesTest {
    private val notes = "## What's new\r\n\r\n### Build 41\r\n- One\r\n- Two\r\n\r\n### Build 39\r\n- Three\r\n\r\n### Build 37\r\n- Old\r\n\r\n---\r\n- not a change"

    @Test fun onlyBuildsNewerThanThisOneAreNew() {
        assertEquals(listOf("One", "Two", "Three"), Updater.whatsNew(notes, 37))
        assertEquals(listOf("One", "Two"), Updater.whatsNew(notes, 40))
        assertEquals(emptyList<String>(), Updater.whatsNew("Build of 600b94c on main", 1))
    }

    @Test fun theScriptsNotesAreWhatTheAppReads() {
        val before = File.createTempFile("notes", ".md").apply { writeText(notes.replace("\r", "")); deleteOnExit() }
        val p = ProcessBuilder("scripts/release-notes.sh", "42", "0.3.0", "", before.path).directory(File("..")).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0) { out }
        assertEquals(1, Updater.whatsNew(out, 41).size)
        assertEquals(listOf("One", "Two", "Three", "Old"), Updater.whatsNew(out, 1).drop(1))
    }

    @Test fun theMeterShowsRecentSpeedAndTheAverage() {
        var t = 0L
        val m = Meter { t }
        t = 1000; assertEquals(1_000_000, m.at(1_000_000))
        t = 2000; m.at(2_000_000)
        t = 3000; m.at(2_100_000)
        t = 4000; assertEquals(100_000, m.at(2_200_000))
        assertEquals(550_000, m.average)
    }
}
