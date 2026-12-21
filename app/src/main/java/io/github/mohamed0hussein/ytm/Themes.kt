package io.github.mohamed0hussein.ytm

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/**
 * One of Aeri's theme presets (Aeri's `assets/themes/presets/<id>.json`, copied in at build
 * time), read for what a phone can show: the accent, page and Now Playing backgrounds, dim
 * text, and how round covers and thumbnails are. A field a preset leaves out takes the
 * value Aeri's `preset.rs` gives it (stock YouTube Music), as on the desktop.
 */
data class AeriTheme(
    val id: String,
    val name: String,
    val creators: List<String>,
    val blurb: String,
    /** "cover" (from the song's artwork), "system" (Android's own accent), or "#rrggbb". */
    val accent: String,
    /** Now Playing's backdrop: kawarp / cover_static (blurred cover), cover_fullbleed, accent_gradient, solid. */
    val background: String,
    val solid: Color,
    /** How bright Now Playing's backdrop is kept (Aeri's `np_dim`: 0.25 is a quarter). */
    val npDim: Float,
    /** Pages: solid, accent (a wash of the accent), or same/static (the solid colour here). */
    val pageBg: String,
    val textDim: Color,
    val cardRadius: Float,
    val thumbRadius: Float,
    val coverRadius: Float,
    /** rounded, circle or record (a disc that turns while playing). */
    val coverShape: String,
    /** How it draws synced lyrics (Aeri's `LyricStyle`, see [LyricLook]). */
    val lyrics: LyricLook = LyricLook(),
)

object Themes {
    const val DEFAULT = "aeri"
    private const val PREF = "theme"

    val all = MutableStateFlow<List<AeriTheme>>(emptyList())
    val current = MutableStateFlow<AeriTheme?>(null)
    private lateinit var appCtx: Context
    private val covers = HashMap<String, ImageBitmap?>()

    fun init(ctx: Context) {
        if (::appCtx.isInitialized && appCtx === ctx.applicationContext) return
        covers.clear()
        appCtx = ctx.applicationContext
        val am = appCtx.assets
        val list = (am.list("themes/presets") ?: emptyArray()).filter { it.endsWith(".json") }.mapNotNull { f ->
            runCatching { parse(JSONObject(am.open("themes/presets/$f").bufferedReader().use { it.readText() })) }.getOrNull()
        }
        // Aeri's own look first, then by name.
        all.value = list.sortedWith(compareBy({ it.id != DEFAULT }, { it.name.lowercase() }))
        val saved = appCtx.getSharedPreferences("ytm", Context.MODE_PRIVATE).getString(PREF, DEFAULT)
        apply(list.firstOrNull { it.id == saved } ?: list.firstOrNull { it.id == DEFAULT })
    }

    fun pick(t: AeriTheme) {
        appCtx.getSharedPreferences("ytm", Context.MODE_PRIVATE).edit().putString(PREF, t.id).apply()
        apply(t)
    }

    /** The picture of a theme in Aeri's marketplace. */
    fun cover(id: String): ImageBitmap? = covers.getOrPut(id) {
        runCatching { appCtx.assets.open("themes/covers/$id.jpg").use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
    }

    private fun apply(t: AeriTheme?) {
        t ?: return
        current.value = t
        Ink.applyTheme(t, fixedAccent(t))
    }

    /** The accent a theme sets itself; null when it follows the artwork. */
    fun fixedAccent(t: AeriTheme): Color? = when (t.accent) {
        "cover" -> null
        "system" -> if (Build.VERSION.SDK_INT >= 31) Color(appCtx.getColor(android.R.color.system_accent1_200)) else null
        else -> hex(t.accent)
    }

    /** The song's artwork colour, for themes whose accent follows it. */
    fun coverAccent(c: Color?) {
        val t = current.value ?: return
        if (fixedAccent(t) != null) return
        Ink.accent = c?.let(::bright) ?: Ink.DEFAULT_ACCENT
    }

    /** An artwork colour lifted so it reads as an accent on a dark page. */
    private fun bright(c: Color): Color = if (c.luminance() < 0.18f) lerp(c, Color.White, 0.45f) else c

    fun parse(o: JSONObject): AeriTheme {
        val bg = o.optJSONObject("background") ?: JSONObject()
        val app = o.optJSONObject("app") ?: JSONObject()
        val cover = o.optJSONObject("cover") ?: JSONObject()
        return AeriTheme(
            id = o.getString("id"),
            name = o.optString("name", o.getString("id")),
            creators = o.optJSONArray("creators")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            blurb = o.optString("blurb"),
            accent = o.optString("accent", "#ff0033"),
            background = bg.optString("mode", "cover_static"),
            solid = hex(bg.optString("solid", "#030303")) ?: Color(0xFF030303),
            npDim = bg.optDouble("np_dim", 0.25).toFloat(),
            pageBg = app.optString("page_bg", "solid"),
            textDim = hex(app.optString("text_dim", "#aaaaaa")) ?: Color(0xFFAAAAAA),
            cardRadius = app.optDouble("card_radius", 3.0).toFloat(),
            thumbRadius = app.optDouble("thumb_radius", 2.0).toFloat(),
            coverRadius = cover.optDouble("radius", 3.0).toFloat(),
            coverShape = cover.optString("shape", "rounded"),
            lyrics = LyricLook.parse(o.optJSONObject("lyrics")),
        )
    }

    fun hex(s: String): Color? = runCatching {
        val h = s.trim().removePrefix("#")
        when (h.length) {
            6 -> Color(0xFF000000 or h.toLong(16))
            8 -> Color(h.substring(6, 8).toLong(16).toInt() shl 24 or h.substring(0, 6).toLong(16).toInt())
            else -> null
        }
    }.getOrNull()
}
