package io.github.mohamed0hussein.ytm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread
import kotlin.random.Random

/** Updates that fetch only what changed. */
class ApkDeltaTest {
    @get:Rule val dir = TemporaryFolder()

    private fun bytes(seed: Int, n: Int) = Random(seed).nextBytes(n)

    /** Stored files, their data aligned to 4 bytes by padding the header, as APKs are. */
    private fun zip(name: String, vararg files: Pair<String, ByteArray>): File {
        val f = File(dir.root, name)
        var at = 0
        ZipOutputStream(f.outputStream()).use { z ->
            for ((n, b) in files) {
                val e = ZipEntry(n).apply { method = ZipEntry.STORED; size = b.size.toLong(); compressedSize = size; crc = CRC32().apply { update(b) }.value; time = 0 }
                val head = 30 + n.length
                val pad = 4 + (4 - (at + head + 4) % 4) % 4
                e.extra = ByteArray(pad).also { it[0] = 0x35; it[1] = 0xd9.toByte(); it[2] = (pad - 4).toByte() }
                z.putNextEntry(e); z.write(b); z.closeEntry()
                at += head + pad + b.size
            }
        }
        return f
    }

    private fun sha(f: File) = ApkDelta.hex(MessageDigest.getInstance("SHA-256").apply { update(f.readBytes()) })

    /** Updates `old` to `new`; how many bytes the pieces fetched. */
    private fun update(old: File, new: File, sum: String = sha(new)): Long {
        val b = new.readBytes()
        val remote = ApkDelta.Remote { from, len, to -> to(b.copyOfRange(from.toInt(), (from + len).toInt()), len.toInt()) }
        val out = File(dir.root, "out.apk")
        var got = 0L
        ApkDelta.build(old, ApkDelta.plan(old, new.length(), remote), remote, out, sum) { got = it }
        assertArrayEquals(b, out.readBytes())
        return got
    }

    private val lib = "lib/core.so" to bytes(1, 900_000)
    private val art = "assets/art.jpg" to bytes(2, 200_000)

    @Test fun onlyWhatChangedIsFetched() {
        val old = zip("old.apk", "classes.dex" to bytes(3, 50_000), lib, "small" to bytes(4, 10), art)
        // The first file grows by an odd size, so all the rest move and are padded differently.
        val new = zip("new.apk", "classes.dex" to bytes(5, 50_003), lib, "small" to bytes(4, 10), art, "added" to bytes(6, 5_000))
        assertTrue("fetched ${update(old, new)}", update(old, new) < 60_000)
    }

    @Test fun reorderedAndRemovedFilesWork() {
        val old = zip("old.apk", "gone" to bytes(3, 70_000), lib, art)
        assertTrue(update(old, zip("new.apk", art, lib)) < 5_000)
    }

    @Test fun nothingInCommonFetchesItAll() {
        val new = zip("new.apk", "b" to bytes(8, 100_000))
        assertEquals(new.length(), update(zip("old.apk", "a" to bytes(7, 1000)), new))
    }

    @Test fun aWrongResultIsRefused() {
        val old = zip("old.apk", lib)
        assertThrows(IllegalStateException::class.java) { update(old, zip("new.apk", lib, art), sum = "00".repeat(32)) }
        assertThrows(IllegalStateException::class.java) { update(File(dir.root, "no.apk").apply { writeText("not a zip") }, zip("new.apk", lib)) }
    }

    @Test fun rangesAreAskedOfWhereItRedirects() {
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val s = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            while (true) runCatching { s.accept() }.getOrNull()?.use { c ->
                val head = c.getInputStream().bufferedReader().let { r -> generateSequence { r.readLine()?.takeIf(String::isNotEmpty) }.toList() }
                val path = head[0].split(" ")[1]
                asked += "$path ${head.first { it.startsWith("Range:") }.substringAfter(": ")}"
                c.getOutputStream().write(when (path) {
                    "/release" -> "HTTP/1.1 302 Found\r\nLocation: /kept\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    "/kept" -> "HTTP/1.1 206 Partial Content\r\nContent-Length: 3\r\nConnection: close\r\n\r\nabc"
                    else -> "HTTP/1.1 200 OK\r\nContent-Length: 3\r\nConnection: close\r\n\r\nabc"
                }.toByteArray())
            } ?: break
        }
        try {
            val r = Ranges("http://127.0.0.1:${s.localPort}/release")
            repeat(2) { var got = ""; r.read(5, 3) { b, n -> got += String(b, 0, n) }; assertEquals("abc", got) }
            assertEquals(listOf("/release bytes=5-7", "/kept bytes=5-7", "/kept bytes=5-7"), asked)
            assertThrows(IllegalStateException::class.java) { Ranges("http://127.0.0.1:${s.localPort}/whole").read(0, 3) { _, _ -> } }
        } finally { s.close() }
    }

    /** A real update: APK_OLD=a.apk APK_URL=... APK_SIZE=... APK_SHA256=... ./gradlew :app:testDebugUnitTest --tests '*ApkDeltaTest' */
    @Test fun realUpdate() {
        val old = System.getenv("APK_OLD")
        assumeTrue(old != null)
        val remote = Ranges(System.getenv("APK_URL")!!)
        val size = System.getenv("APK_SIZE")!!.toLong()
        val pieces = ApkDelta.plan(File(old!!), size, remote)
        val out = File(dir.root, "out.apk")
        var got = 0L
        ApkDelta.build(File(old), pieces, remote, out, System.getenv("APK_SHA256")!!) { got = it }
        assertEquals(size, out.length())
        println("DELTA fetched $got of $size in ${pieces.count { it.old == null }} requests")
    }
}
