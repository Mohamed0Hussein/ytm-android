package io.github.mohamed0hussein.ytm

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Small updates: a new APK put together from the installed one and only the parts that
 * changed, read out of the release's APK with range requests.
 *
 * An APK is a zip, and most of its files (the libraries' code, the Rust core, pictures) are
 * the same bytes from one build to the next. The new APK's directory, at its end, lists
 * every file with its checksum and size: the ones the installed APK has too are copied from
 * it, the rest fetched. No patches are published, so it works from any older build.
 *
 * Matching is only a guess until the whole result's SHA-256 is the release's own: [build]
 * throws when it isn't, and the caller downloads the full APK. (Android checks the APK's
 * signature after that, as for any install.)
 */
object ApkDelta {
    /** Reads bytes [from, from + len) of the new APK, handing them over as they come. */
    fun interface Remote { fun read(from: Long, len: Long, to: (ByteArray, Int) -> Unit) }

    /** A stretch of the new APK: at `old` in the installed one, or to fetch when that's null. */
    data class Piece(val at: Long, val len: Long, val old: Long?)

    /** A file in a zip. `same`: everything the directory says of it but its place. `size`: from its header to the next file's. */
    private class Entry(val name: String, val at: Long, val data: Long, val plain: Boolean, val same: List<Long>) { var size = 0L }
    private class Zip(val entries: List<Entry>, val end: Long)

    /** Fetching a little more beats another request. */
    private const val SMALL = 32L * 1024
    private const val TAIL = 128L * 1024

    /** What to copy and what to fetch, in order, covering the new APK exactly. */
    fun plan(installed: File, size: Long, remote: Remote): List<Piece> {
        val old = RandomAccessFile(installed, "r").use { f ->
            zip(f.length()) { at, len -> ByteArray(len.toInt()).also { b -> f.seek(at); f.readFully(b) } }
        }.entries.associateBy { it.name }
        val new = zip(size) { at, len ->
            val b = ByteBuffer.allocate(len.toInt())
            remote.read(at, len) { bytes, n -> b.put(bytes, 0, n) }
            check(!b.hasRemaining()) { "short read" }
            b.array()
        }
        val out = ArrayList<Piece>()
        fun add(at: Long, len: Long, from: Long?) { if (len > 0) out += Piece(at, len, from) }
        add(0, new.entries.firstOrNull()?.at ?: new.end, null)
        for (e in new.entries) {
            val o = old[e.name]?.takeIf { it.same == e.same }
            val head = e.size - e.data
            when {
                o == null -> add(e.at, e.size, null)
                o.size == e.size -> add(e.at, e.size, o.at)
                // Moved, so its header is padded differently: the header anew, the data from here.
                e.plain && head >= 30 && o.size - o.data >= 30 -> { add(e.at, head, null); add(e.at + head, e.data, o.at + o.size - o.data) }
                else -> add(e.at, e.size, null)
            }
        }
        add(new.end, size - new.end, null) // the signature and the directory
        return merge(out)
    }

    /** Puts the new APK together in `to`; throws unless its SHA-256 is `sha256`. */
    fun build(installed: File, pieces: List<Piece>, remote: Remote, to: File, sha256: String, fetched: (Long) -> Unit) {
        val sum = MessageDigest.getInstance("SHA-256")
        var got = 0L
        RandomAccessFile(installed, "r").use { old ->
            to.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                for (p in pieces) {
                    var left = p.len
                    fun put(b: ByteArray, n: Int) { check(n <= left) { "too much" }; out.write(b, 0, n); sum.update(b, 0, n); left -= n }
                    if (p.old == null) remote.read(p.at, p.len) { b, n -> put(b, n); got += n; fetched(got) }
                    else {
                        old.seek(p.old)
                        while (left > 0) { val n = old.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); check(n > 0) { "short file" }; put(buf, n) }
                    }
                    check(left == 0L) { "short read" }
                }
            }
        }
        check(hex(sum) == sha256.lowercase()) { "not the release's APK" }
    }

    fun hex(d: MessageDigest) = d.digest().joinToString("") { "%02x".format(it) }

    private fun merge(pieces: List<Piece>): List<Piece> {
        val out = ArrayList<Piece>()
        pieces.forEachIndexed { i, p ->
            // A small copy between two fetches is fetched along with them.
            val fetch = p.old == null || (p.len < SMALL && out.lastOrNull()?.let { it.old == null } == true && pieces.getOrNull(i + 1)?.let { it.old == null } == true)
            val q = if (fetch) p.copy(old = null) else p
            val last = out.lastOrNull()
            when {
                last == null -> out += q
                last.old == null && q.old == null -> out[out.size - 1] = last.copy(len = last.len + q.len)
                last.old != null && q.old == last.old + last.len -> out[out.size - 1] = last.copy(len = last.len + q.len)
                else -> out += q
            }
        }
        return out
    }

    private fun zip(size: Long, read: (Long, Long) -> ByteArray): Zip {
        var from = maxOf(0, size - TAIL)
        var tail = le(read(from, size - from))
        val eocd = (tail.capacity() - 22 downTo 0).firstOrNull { tail.getInt(it) == 0x06054b50 } ?: error("not a zip")
        val count = tail.getShort(eocd + 10).toInt() and 0xffff
        val dirSize = tail.u32(eocd + 12)
        val dir = tail.u32(eocd + 16)
        check(count != 0xffff && dir + dirSize <= size) { "zip64 or broken" }
        // The directory, and the signature's own size just before it, may start further back.
        if (dir - 24 < from) { from = maxOf(0, dir - 24); tail = le(read(from, size - from)) }
        val at = (dir - from).toInt()
        val signed = at >= 24 && tail.getLong(at - 16) == 0x20676953204b5041L && tail.getLong(at - 8) == 0x3234206b636f6c42L
        val end = if (signed) dir - tail.getLong(at - 24) - 8 else dir
        var p = at
        val entries = ArrayList<Entry>(count)
        repeat(count) {
            check(tail.getInt(p) == 0x02014b50) { "broken directory" }
            fun u16(o: Int) = tail.getShort(p + o).toLong() and 0xffff
            val name = u16(28).toInt()
            entries += Entry(
                String(tail.array(), p + 46, name), at = tail.u32(p + 42), data = tail.u32(p + 20),
                plain = u16(8) and 8L == 0L, // no sizes after the data
                same = listOf(u16(6), u16(8), u16(10), u16(12), u16(14), tail.u32(p + 16), tail.u32(p + 20), tail.u32(p + 24)),
            )
            p += 46 + name + (u16(30) + u16(32)).toInt()
        }
        entries.sortBy { it.at }
        entries.forEachIndexed { i, e -> e.size = (entries.getOrNull(i + 1)?.at ?: end) - e.at; check(e.size > 0) { "broken directory" } }
        return Zip(entries, end)
    }

    private fun le(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    private fun ByteBuffer.u32(at: Int) = getInt(at).toLong() and 0xffffffffL
}
