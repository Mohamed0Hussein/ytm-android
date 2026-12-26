package io.github.mohamed0hussein.ytm

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Favourite parts of songs: the places marked in each, in ms, kept in filesDir/pins.json. */
object Pins {
    private lateinit var file: File
    /** By song id, in the song's order. */
    val all = MutableStateFlow<Map<String, List<Long>>>(emptyMap())

    /** Pins closer than this are the same one. */
    private const val APART = 2000L
    /** A pin this close ahead is the one just jumped to. */
    private const val HERE = 500L

    fun init(ctx: Context) {
        if (::file.isInitialized) return
        file = File(ctx.filesDir, "pins.json")
        load()
    }

    internal fun load() {
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()
        all.value = o.keys().asSequence().associateWith { id ->
            o.optJSONArray(id)?.let { a -> (0 until a.length()).map(a::optLong) }.orEmpty().sorted()
        }.filterValues { it.isNotEmpty() }
    }

    fun of(id: String?): List<Long> = all.value[id].orEmpty()

    /** False when there's a pin there already. */
    fun add(id: String, ms: Long): Boolean {
        val had = of(id)
        if (had.any { kotlin.math.abs(it - ms) < APART }) return false
        set(id, (had + ms).sorted())
        return true
    }

    fun remove(id: String, ms: Long) = set(id, of(id) - ms)

    /** The first pin after `pos`; past the last one, the song's first again. */
    fun next(id: String, pos: Long): Long? = of(id).let { l -> l.firstOrNull { it > pos + HERE } ?: l.firstOrNull() }

    private fun set(id: String, pins: List<Long>) {
        all.value = if (pins.isEmpty()) all.value - id else all.value + (id to pins)
        // Written aside, then moved over: a crash midway leaves the old file whole.
        val o = JSONObject().apply { all.value.forEach { (k, v) -> put(k, JSONArray(v)) } }
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(o.toString())
            check(tmp.renameTo(file))
        }.onFailure { android.util.Log.w("Pins", "couldn't save", it) }
    }
}
