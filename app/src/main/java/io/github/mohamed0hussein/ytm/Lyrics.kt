package io.github.mohamed0hussein.ytm

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.text.Bidi
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Synced lyrics as Aeri draws them: its port of the Better Lyrics renderer (Aeri's
 * src/ui/karaoke.rs), in Compose, styled by the theme's `lyrics` settings.
 *
 * Kept from Aeri:
 * - Timing: the clock runs 150 ms ahead for word-timed lyrics and 115 ms for line-timed
 *   ones, and the view scrolls half a second ahead of that.
 * - Words: timed parts are split on spaces, each letter's time pro-rated, into words.
 * - Karaoke sweep: a lit copy over the dim one, revealed by a soft-edged gradient (a tenth
 *   of the word wide) running from -0.2..-0.1 to 1.4..1.5 over 1.6× the word's length,
 *   starting a tenth of it early. "word" themes light each word whole; "line" ones the line.
 * - Glow round lit words, fading over max(1.2× the word, 1.2 s); held words glow brighter.
 * - Lit words float up a little and settle (the letter wave, word by word here), or rise
 *   from below on themes that set `word_rise_px`.
 * - Lines: 0.95 → 1 when sung; past and coming lines take the theme's opacity and blur
 *   by distance; sung words fade back to dim over half a second once the line ends.
 * - Scrolling to the theme's anchor with its ease (cubic-bezier(0.86, 0, 0.2, 1) over
 *   0.75 s by default); a scroll by hand holds it for a few seconds.
 * - Duets: other singers on the right, everyone together centred. Background vocals on
 *   their own smaller row. Instrumental breaks: the filling note, Apple's three dots, a
 *   closing ring or a pulsing ♪, as the theme says.
 *
 * Left out: Aeri's per-letter waves and fonts, translation and romanization, lyric
 * source picking, and the effects themes add on top (auras, markers, column overlays).
 */

private const val RICHSYNC_OFFSET = 150L
private const val LINE_OFFSET = 115L
private const val SCROLL_AHEAD = 500L
private const val SWIPE_LEAD = 0.1f
private const val FADE_OUT = 500f
private const val LONG_WORD = 1500
private const val USER_SCROLL_HOLD = 4000L
private val EASE = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val EASE_IN = CubicBezierEasing(0.42f, 0f, 1f, 1f)

/** A theme's lyric settings (its `lyrics` object), with Aeri's defaults for what it leaves out. */
data class LyricLook(
    val weight: FontWeight = FontWeight.Bold,
    /** Line text size on the desktop, px: `font_rem`'s narrowest step × `rem`. */
    val desktopPx: Float = 30f,
    val lineHeight: Float = 1.333f,
    val paddingRem: Float = 2f,
    val rem: Float = 10f,
    val anchor: Float = 0.37f,
    val fill: String = "sweep",
    val dimAlpha: Float = 0.3f,
    val sung: String = "white",
    val agentColors: List<String> = emptyList(),
    val past: List<Pair<Float, Float>> = emptyList(),
    val upcoming: List<Pair<Float, Float>> = emptyList(),
    val opacitySecs: Float = 0.2f,
    val blurSecs: Float = 0.2f,
    val restScale: Float = 0.95f,
    val activeScale: Float = 1f,
    val scaleSecs: Float = 0.166f,
    val letterWave: Boolean = true,
    val crest: Float = 0.05f,
    val settle: Float = 0.02f,
    val waveSecs: Float = 0.9f,
    val wordRisePx: Float = 0f,
    val wordRiseSecs: Float = 0.4f,
    val sweepLead: Float = SWIPE_LEAD,
    val sweepRatio: Float = 1.6f,
    val glowRatio: Float = 1.2f,
    val glowMinSecs: Float = 1.2f,
    val glowColor: String = "white",
    val glowAlpha: Float = 0.5f,
    val longGlowAlpha: Float = 0.5f,
    val glowRem: Float = 0.8f,
    val backgroundEm: Float = 0.75f,
    val backgroundAlpha: Float = 0.78f,
    val instrumental: String = "note",
    val agentAlign: String = "stock",
    val scrollSecs: Float = 0.75f,
    val scrollEase: List<Float> = listOf(0.86f, 0f, 0.2f, 1f),
    val lineFadeSecs: Float = 0.33f,
    val edgeFade: Pair<Float, Float> = 0f to 0f,
) {
    /** The line size on a phone: Aeri's stock 30 px is 27 sp, bigger and smaller themes keep their difference, softened. */
    val sizeSp get() = (27f * sqrt(desktopPx / 30f)).coerceIn(22f, 34f)

    companion object {
        fun parse(o: JSONObject?): LyricLook {
            o ?: return LyricLook()
            val d = LyricLook()
            fun f(k: String, def: Float) = if (o.has(k) && !o.isNull(k)) o.optDouble(k, def.toDouble()).toFloat() else def
            fun pairs(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { it.optDouble(0).toFloat() to it.optDouble(1).toFloat() } } } ?: emptyList()
            fun secs(k: String, def: Float) = o.optJSONObject(k)?.optDouble("secs", def.toDouble())?.toFloat() ?: def
            fun floats(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> it.optDouble(i).toFloat() } }
            val rem = f("rem", d.rem)
            val fontRem = o.optJSONArray("font_rem")?.optJSONArray(0)?.optDouble(1)?.toFloat() ?: 3f
            val wave = o.optJSONObject("letter_wave")
            return LyricLook(
                weight = when (o.optString("weight", "bold")) {
                    "regular" -> FontWeight.Normal; "light" -> FontWeight.Light; "medium" -> FontWeight.Medium
                    "semibold" -> FontWeight.SemiBold; "extra_bold" -> FontWeight.ExtraBold; else -> FontWeight.Bold
                },
                desktopPx = fontRem * rem,
                lineHeight = f("line_height", d.lineHeight),
                paddingRem = f("line_padding_rem", d.paddingRem),
                rem = rem,
                anchor = f("anchor", d.anchor),
                fill = o.optString("fill", d.fill),
                dimAlpha = f("dim_alpha", d.dimAlpha),
                sung = o.optString("sung_color", d.sung),
                agentColors = o.optJSONArray("agent_colors")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
                past = pairs("past"),
                upcoming = pairs("upcoming"),
                opacitySecs = secs("opacity_transition", d.opacitySecs),
                blurSecs = secs("blur_transition", d.blurSecs),
                restScale = f("rest_scale", d.restScale),
                activeScale = f("active_scale", d.activeScale),
                scaleSecs = f("scale_secs", d.scaleSecs),
                letterWave = wave?.optBoolean("on", true) ?: true,
                crest = wave?.optDouble("crest", 0.05)?.toFloat() ?: d.crest,
                settle = wave?.optDouble("settle", 0.02)?.toFloat() ?: d.settle,
                waveSecs = wave?.optDouble("secs", 0.9)?.toFloat() ?: d.waveSecs,
                wordRisePx = f("word_rise_px", d.wordRisePx),
                wordRiseSecs = f("word_rise_secs", d.wordRiseSecs),
                sweepLead = f("sweep_lead", d.sweepLead),
                sweepRatio = f("sweep_ratio", d.sweepRatio),
                glowRatio = f("glow_ratio", d.glowRatio),
                glowMinSecs = f("glow_min_secs", d.glowMinSecs),
                glowColor = o.optString("glow_color", d.glowColor),
                glowAlpha = f("glow_alpha", d.glowAlpha),
                longGlowAlpha = f("long_glow_alpha", d.longGlowAlpha),
                glowRem = f("glow_rem", d.glowRem),
                backgroundEm = f("background_em", d.backgroundEm),
                backgroundAlpha = f("background_alpha", d.backgroundAlpha),
                instrumental = o.optString("instrumental", d.instrumental),
                agentAlign = o.optString("agent_align", d.agentAlign),
                scrollSecs = f("scroll_secs", d.scrollSecs),
                scrollEase = floats(o.optJSONArray("scroll_ease"))?.takeIf { it.size == 4 } ?: d.scrollEase,
                lineFadeSecs = f("line_fade_secs", d.lineFadeSecs),
                edgeFade = floats(o.optJSONArray("edge_fade"))?.takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: d.edgeFade,
            )
        }
    }
}

/** A word to sing: its text (with the space after it, if any) and when, in ms. */
data class LyricWord(val text: String, val start: Int, val end: Int)

/**
 * A line's words: timed parts split on spaces, each letter's time pro-rated across its
 * part (Aeri's word groups); a line timed only as a whole gets the line's time for every word.
 */
fun lyricWords(line: LyricLine, parts: List<LyricPart> = line.parts): List<LyricWord> {
    if (parts.isEmpty()) {
        val words = line.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.mapIndexed { i, w -> LyricWord(if (i < words.size - 1) "$w " else w, line.start, line.end) }
    }
    val out = ArrayList<LyricWord>()
    val sb = StringBuilder()
    var start = -1
    var end = 0
    fun flush(space: Boolean) {
        if (sb.isEmpty()) return
        out += LyricWord(if (space) "$sb " else sb.toString(), start, end)
        sb.clear(); start = -1
    }
    // Parts joined with nothing between them are syllables of one word; a space ends a word.
    val glued = parts.joinToString("") { it.text }.trim() == line.text.trim()
    parts.forEachIndexed { pi, p ->
        // Spaces take no time: the part's time goes to its letters.
        val n = p.text.count { !it.isWhitespace() }.coerceAtLeast(1)
        var ci = 0
        p.text.forEach { c ->
            if (c.isWhitespace()) flush(true) else {
                val t0 = p.start + p.dur * ci / n
                if (start < 0) start = t0
                sb.append(c)
                ci++
                end = p.start + p.dur * ci / n
            }
        }
        if (!glued && pi < parts.size - 1) flush(true)
    }
    flush(false)
    return out
}

/** Whether `text` reads right to left (Arabic, Hebrew, Persian, Urdu…): its first letter with a direction does. */
fun rtl(text: String): Boolean = text.isNotBlank() && !Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight()

/** Each word's level in the line, by Unicode's bidi rules: odd ones read right to left. */
internal fun wordLevels(words: List<LyricWord>): ByteArray {
    val text = words.joinToString("") { it.text }
    if (text.isEmpty()) return ByteArray(words.size)
    val bidi = Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
    var at = 0
    return ByteArray(words.size) { i ->
        val w = words[i].text
        // The word goes where its letters do, whatever brackets it opens with.
        val letter = w.indexOfFirst { it.isLetterOrDigit() }.coerceAtLeast(0)
        bidi.getLevelAt(at + letter).toByte().also { at += w.length }
    }
}

/** The words `from` until `to`, a row of the line, from left to right as they show. */
internal fun rowOrder(levels: ByteArray, from: Int, to: Int): List<Int> {
    val order = Array<Any>(to - from) { from + it }
    Bidi.reorderVisually(levels, from, order, 0, order.size)
    return order.map { it as Int }
}

/** The playback position, read every frame: only drawing reads it, so nothing recomposes for it. */
@Composable
private fun rememberClock(): State<Long> {
    val t = remember { mutableLongStateOf(Playback.player.currentPosition) }
    LaunchedEffect(Unit) { while (true) withFrameMillis { t.longValue = Playback.player.currentPosition } }
    return t
}

private fun color(name: String, fallback: Color = Color.White): Color = when (name) {
    "accent", "cover" -> Ink.accent
    "white", "" -> Color.White
    "black" -> Color.Black
    else -> Themes.hex(name) ?: fallback
}

private fun Float.ease() = EASE.transform(coerceIn(0f, 1f))

private val notePath: Path by lazy {
    PathParser().parsePathString("M10 21q-1.65 0-2.825-1.175T6 17t1.175-2.825T10 13q.575 0 1.063.138t.937.412V4q0-.425.288-.712T13 3h4q.425 0 .713.288T18 4v2q0 .425-.288.713T17 7h-3v10q0 1.65-1.175 2.825T10 21").toPath()
}

/**
 * The lyrics tab of Now Playing, as Aeri shows synced lyrics. `look` is the theme's lyric
 * settings; tap a line to play from it.
 */
@Composable
fun LyricsView(t: Track, look: LyricLook = Themes.current.value?.lyrics ?: LyricLook()) {
    val l = load("lyrics:${t.id}") { lyrics(Core.any("lyrics", "track" to t.json) as? JSONObject) }
    Loaded(l, Modifier.fillMaxSize(), skeleton = { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Color.White) } }) { ly ->
        when {
            ly == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("No lyrics for this song", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.titleMedium)
            }
            !ly.synced -> PlainLyrics(ly, look)
            else -> SyncedLyrics(ly, look)
        }
    }
}

/** Lyrics with no timing: the words, plainly, at the theme's size. */
@Composable
private fun PlainLyrics(ly: Lyrics, look: LyricLook) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 24.dp)) {
        itemsIndexed(ly.lines) { _, line ->
            Text(line.text, fontSize = (look.sizeSp * 0.82f).sp, lineHeight = (look.sizeSp * 0.82f * look.lineHeight).sp, fontWeight = look.weight,
                color = Color.White.copy(alpha = 0.92f), textAlign = if (rtl(line.text)) TextAlign.Right else TextAlign.Left, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }
        item { Credits(ly, active = true) }
    }
}

@Composable
private fun SyncedLyrics(ly: Lyrics, look: LyricLook) {
    val clock = rememberClock()
    val offset = if (ly.wordSynced) RICHSYNC_OFFSET else LINE_OFFSET
    // The line the view follows: the last one started, half a second ahead.
    val anchor by remember(ly) { derivedStateOf { ly.lines.indexOfLast { it.start <= clock.value + offset + SCROLL_AHEAD } } }
    val songRtl = remember(ly) { ly.lines.filter { it.text.isNotBlank() }.let { l -> l.count { rtl(it.text) } * 2 > l.size } }
    val state = rememberLazyListState()
    val density = LocalDensity.current
    var userUntil by remember { mutableLongStateOf(0L) }
    val byHand = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) userUntil = System.currentTimeMillis() + USER_SCROLL_HOLD
                return Offset.Zero
            }
        }
    }
    val easing = remember(look.scrollEase) { look.scrollEase.let { CubicBezierEasing(it[0], it[1], it[2], it[3]) } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewH = with(density) { maxHeight.toPx() }
        // The top padding puts a line scrolled to the start at the theme's anchor.
        // Follow the sung line to the theme's anchor, unless the reader is scrolling.
        LaunchedEffect(anchor, userUntil) {
            val wait = userUntil - System.currentTimeMillis()
            if (wait > 0) kotlinx.coroutines.delay(wait)
            val i = anchor.coerceAtLeast(0)
            val seen = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }
            if (seen != null) state.animateScrollBy(seen.offset.toFloat(), tween((look.scrollSecs * 1000).toInt(), easing = easing))
            else state.scrollToItem(i)
        }
        val fade = look.edgeFade
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(top = with(density) { (viewH * look.anchor).toDp() }, bottom = with(density) { (viewH * (1 - look.anchor)).toDp() }),
            modifier = Modifier.fillMaxSize().nestedScroll(byHand)
                .graphicsLayer { compositingStrategy = if (fade.first > 0 || fade.second > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
                .drawWithContent {
                    drawContent()
                    if (fade.first > 0 || fade.second > 0) drawRect(Brush.verticalGradient(
                        0f to Color.Transparent, fade.first to Color.Black, (1 - fade.second) to Color.Black, 1f to Color.Transparent,
                    ), blendMode = BlendMode.DstIn)
                },
        ) {
            itemsIndexed(ly.lines) { i, line ->
                // A line without words (a break) goes on the side the song's lines start.
                val right = if (line.text.isBlank()) songRtl else rtl(line.text)
                val dist = i - anchor
                // Right-to-left lines are mirrored: they start on the right, and so do their duets.
                CompositionLocalProvider(LocalLayoutDirection provides if (right) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    LyricLineView(line, ly.wordSynced, look, clock, offset, dist, multiSinger = ly.lines.any { it.agent != null && it.agent != "v1" }, right)
                }
            }
            item { Credits(ly, active = anchor >= ly.lines.size - 1) }
        }
    }
}

@Composable
private fun LyricLineView(line: LyricLine, wordSynced: Boolean, look: LyricLook, clock: State<Long>, offset: Long, dist: Int, multiSinger: Boolean, right: Boolean) {
    // Past and coming lines: the theme's opacity and blur by distance (its last step goes on).
    val (opacity, blurPx) = when {
        dist < 0 -> look.past.getOrNull(-dist - 1) ?: look.past.lastOrNull() ?: (1f to 0f)
        dist > 0 -> look.upcoming.getOrNull(dist - 1) ?: look.upcoming.lastOrNull() ?: (1f to 0f)
        else -> 1f to 0f
    }
    val alpha by animateFloatAsState(opacity, tween((look.opacitySecs * 1000).toInt()), label = "lineAlpha")
    val blur by animateDpAsState((blurPx * 0.6f).dp, tween((look.blurSecs * 1000).toInt()), label = "lineBlur")
    val scale by animateFloatAsState(if (dist == 0) look.activeScale else look.restScale, tween((look.scaleSecs * 1000).toInt()), label = "lineScale")
    // Duets: other singers on the right, everyone together in the middle.
    val align = when {
        !multiSinger || line.agent == null -> Alignment.Start
        line.agent == "v1000" && look.agentAlign == "stock" -> Alignment.CenterHorizontally
        look.agentAlign == "same" -> Alignment.Start
        line.agent == "v1" -> Alignment.Start
        else -> Alignment.End
    }
    val origin = when (align) { Alignment.End -> TransformOrigin(if (right) 0f else 1f, 0.5f); Alignment.CenterHorizontally -> TransformOrigin(0.5f, 0.5f); else -> TransformOrigin(if (right) 1f else 0f, 0.5f) }
    val agentIndex = line.agent?.removePrefix("v")?.toIntOrNull()?.minus(1) ?: 0
    val sung = look.agentColors.getOrNull(agentIndex)?.let { color(it) } ?: color(look.sung)
    val pad = (look.paddingRem * look.rem * 0.3f).dp
    Column(
        Modifier.fillMaxWidth()
            .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale; transformOrigin = origin }
            .blur(blur, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded)
            .clickable(remember { MutableInteractionSource() }, indication = null) { Playback.player.seekTo(line.start.toLong()) }
            .padding(vertical = pad),
        horizontalAlignment = align,
    ) {
        if (line.instrumental || (line.text.isBlank() && line.parts.isEmpty())) {
            Instrumental(line, look, clock, offset, sung)
            return@Column
        }
        val fill = if (!wordSynced) "line" else look.fill
        val words = remember(line) { lyricWords(line) }
        // Left, middle or right of the row, wherever the line starts.
        val side = when (align) { Alignment.CenterHorizontally -> 0.5f; Alignment.End -> if (right) 0f else 1f; else -> if (right) 1f else 0f }
        Words(words, side, look.sizeSp, look.weight) { w, r -> Word(w, r, line, look, look.sizeSp, look.weight, sung, fill, clock, offset) }
        if (line.bg.isNotEmpty()) {
            val bgWords = remember(line) { lyricWords(line, line.bg) }
            Words(bgWords, side, look.sizeSp * look.backgroundEm, FontWeight.SemiBold, Modifier.graphicsLayer { this.alpha = look.backgroundAlpha }) { w, r ->
                Word(w, r, line, look, look.sizeSp * look.backgroundEm, FontWeight.SemiBold, sung, fill, clock, offset)
            }
        }
    }
}

/**
 * A line's words in rows, each row in the order it's read: right to left for Arabic and the
 * like, and the right way round where the two directions mix. `side` is where rows
 * narrower than the line go: 0 left, 1 right. `word` draws one, told if it reads right to left.
 */
@Composable
private fun Words(words: List<LyricWord>, side: Float, sizeSp: Float, weight: FontWeight, modifier: Modifier = Modifier, word: @Composable (LyricWord, Boolean) -> Unit) {
    val levels = remember(words) { wordLevels(words) }
    // The space between words is the row's, not a word's: at which end of a word it goes depends on its neighbour.
    val measurer = rememberTextMeasurer()
    val gap = remember(sizeSp, weight, LocalDensity.current) { measurer.measure(" ", TextStyle(fontSize = sizeSp.sp, fontWeight = weight)).size.width }
    Layout({ words.forEachIndexed { i, w -> word(w, levels[i] % 2 != 0) } }, modifier) { measurables, c ->
        val p = measurables.map { it.measure(Constraints(maxWidth = c.maxWidth)) }
        // Rows of [from, to), as many words as fit.
        val rows = ArrayList<Pair<Int, Int>>()
        var from = 0
        var w = 0
        p.forEachIndexed { i, it ->
            if (i > from && w + it.width > c.maxWidth) { rows += from to i; from = i; w = 0 }
            w += it.width + gap
        }
        if (p.isNotEmpty()) rows += from to p.size
        val widths = rows.map { (a, b) -> (a until b).sumOf { p[it].width } + gap * (b - a - 1) }
        // Scripts' fonts differ in height: a row's words share a baseline.
        fun base(i: Int) = p[i][FirstBaseline].let { if (it == AlignmentLine.Unspecified) 0 else it }
        val bases = rows.map { (a, b) -> (a until b).maxOf(::base) }
        val heights = rows.mapIndexed { r, (a, b) -> (a until b).maxOf { bases[r] - base(it) + p[it].height } }
        val width = (widths.maxOrNull() ?: 0).coerceIn(c.minWidth, c.maxWidth)
        layout(width, heights.sum()) {
            var y = 0
            rows.forEachIndexed { r, (a, b) ->
                var x = ((width - widths[r]) * side).toInt()
                rowOrder(levels, a, b).forEach { i -> p[i].place(x, y + bases[r] - base(i)); x += p[i].width + gap }
                y += heights[r]
            }
        }
    }
}

/**
 * One word: a dim copy, and over it a lit copy revealed by the sweep, with its glow. Its
 * movement and light are worked out while drawing, from the clock.
 */
@Composable
private fun Word(w: LyricWord, right: Boolean, line: LyricLine, look: LyricLook, sizeSp: Float, weight: FontWeight, sung: Color, fill: String, clock: State<Long>, offset: Long) {
    val style = TextStyle(fontSize = sizeSp.sp, lineHeight = (sizeSp * look.lineHeight).sp, fontWeight = weight,
        textDirection = if (right) TextDirection.Rtl else TextDirection.Ltr)
    val density = LocalDensity.current
    val em = with(density) { sizeSp.sp.toPx() }
    val text = w.text.trimEnd()
    val d = (w.end - w.start).coerceAtLeast(1).toFloat()
    val glowAlpha = if (w.end - w.start >= LONG_WORD) look.longGlowAlpha else look.glowAlpha
    val glowColor = color(look.glowColor)
    val glow = Shadow(glowColor.copy(alpha = glowAlpha.coerceIn(0f, 1f)), Offset.Zero, look.glowRem * em * 0.5f)
    // How lit it is (0..1) and where the sweep's edge is (fraction of its width), now.
    fun lit(t: Float): Float {
        if (t >= line.end) return 1f - ((t - line.end) / FADE_OUT).coerceIn(0f, 1f) // sung words fade back
        return when (fill) {
            "line" -> ((t - line.start) / (look.lineFadeSecs * 1000f)).coerceIn(0f, 1f)
            "word" -> ((t - w.start) / 150f).coerceIn(0f, 1f)
            else -> if (t >= w.start - look.sweepLead * d) 1f else 0f
        }
    }
    fun edge(t: Float): Float {
        if (fill != "sweep" || t >= line.end) return 2f
        val u = (t - (w.start - look.sweepLead * d)) / (look.sweepRatio * d)
        return -0.15f + 1.6f * u.coerceIn(0f, 1f)
    }
    Box(Modifier.graphicsLayer {
        val t = (clock.value + offset).toFloat()
        val e = t - w.start
        // Lit words float up a little and settle (the letter wave), or rise into place.
        translationY = when {
            look.wordRisePx > 0 -> look.wordRisePx * 2f * (1f - (e / (look.wordRiseSecs * 1000f)).ease())
            look.letterWave && e >= 0 && t < line.end + FADE_OUT -> {
                val p = (e / (look.waveSecs * 1000f)).coerceIn(0f, 1f)
                -em * (if (p < 0.4f) look.crest * (p / 0.4f).ease() else look.settle + (look.crest - look.settle) * (1f - ((p - 0.4f) / 0.6f).ease()))
            }
            else -> 0f
        }
    }) {
        // Dimmed as a whole: joined Arabic letters overlap, and would show brighter where they do.
        Text(text, style = style, color = sung, modifier = Modifier.graphicsLayer { alpha = look.dimAlpha; compositingStrategy = CompositingStrategy.Offscreen })
        // The glow: bright as the word is sung, gone over max(1.2×, 1.2 s).
        // Its layer reaches past the word by the blur, so the glow isn't cut off square.
        val room = glow.blurRadius.toInt() + 1
        Text(text, style = style.copy(shadow = glow), color = sung, modifier = Modifier.bleed(room).sweep(clock, offset, ::lit, ::edge, right, room.toFloat()) { t ->
            val g = max(look.glowRatio * d, look.glowMinSecs * 1000f)
            val since = t - w.start
            if (since < 0 || glowAlpha <= 0.001f) 0f else 1f - (since / g).coerceIn(0f, 1f)
        }.padding(with(density) { room.toDp() }))
        Text(text, style = style, color = sung, modifier = Modifier.sweep(clock, offset, ::lit, ::edge, right) { 1f })
    }
}

/** Takes `px` less on every side in the layout than what follows it, which pads itself by `px`. */
private fun Modifier.bleed(px: Int) = layout { m, c ->
    val p = m.measure(c.copy(maxWidth = if (c.hasBoundedWidth) c.maxWidth + 2 * px else c.maxWidth, maxHeight = if (c.hasBoundedHeight) c.maxHeight + 2 * px else c.maxHeight, minWidth = 0, minHeight = 0))
    layout(p.width - 2 * px, p.height - 2 * px) { p.place(-px, -px) }
}

/** Shows a lit copy through the karaoke sweep: everything before the soft edge, `alpha` of it. It comes from the right for `right`-to-left words. */
private fun Modifier.sweep(clock: State<Long>, offset: Long, lit: (Float) -> Float, edge: (Float) -> Float, right: Boolean, inset: Float = 0f, alpha: (Float) -> Float) =
    graphicsLayer {
        val t = (clock.value + offset).toFloat()
        this.alpha = lit(t) * alpha(t)
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithContent {
        val t = (clock.value + offset).toFloat()
        if (lit(t) * alpha(t) <= 0f) return@drawWithContent
        drawContent()
        val e = edge(t)
        if (e < 1.6f) {
            val soft = 0.1f
            drawRect(Brush.horizontalGradient(
                0f to Color.Black, (e - soft / 2).coerceIn(0f, 1f) to Color.Black, (e + soft / 2).coerceIn(0f, 1f) to Color.Transparent, 1f to Color.Transparent,
                startX = if (right) size.width - inset else inset, endX = if (right) inset else size.width - inset,
            ), blendMode = BlendMode.DstIn)
        }
    }

/** An instrumental break, as the theme draws it: Better Lyrics' filling note, Apple's dots, a ring or a ♪. */
@Composable
private fun Instrumental(line: LyricLine, look: LyricLook, clock: State<Long>, offset: Long, sung: Color) {
    if (look.instrumental == "hidden") { Box(Modifier.height(4.dp)); return }
    val em: Dp = look.sizeSp.dp
    val dim = look.dimAlpha
    Canvas(Modifier.size(width = em * 1.6f, height = em * 1.1f)) {
        val t = (clock.value + offset).toFloat()
        val e = t - line.start
        val p = (e / line.dur.coerceAtLeast(1)).coerceIn(0f, 1f)
        // Lit while it's the break being heard; fades out over half a second after.
        val on = when {
            e < 0 -> 0f
            t >= line.end -> 1f - ((t - line.end) / FADE_OUT).coerceIn(0f, 1f)
            else -> (e / 150f).ease()
        }
        val h = size.height
        when (look.instrumental) {
            "dots" -> {
                val r = h * 0.14f
                for (k in 0 until 3) {
                    val f = ((p * 3 - k).coerceIn(0f, 1f) * on)
                    val breathe = 1f + 0.12f * sin(e / 600f * PI.toFloat()).let { if (on > 0) it else 0f }
                    drawCircle(sung.copy(alpha = dim + (1 - dim) * f), r * breathe, Offset(r * 1.2f + k * r * 3f, h / 2))
                }
            }
            "ring" -> {
                val r = h * 0.32f
                val c = Offset(r + 4f, h / 2)
                drawCircle(sung.copy(alpha = dim), r, c, style = Stroke(h * 0.07f))
                drawArc(sung.copy(alpha = on), -90f, 360f * p, false, Offset(c.x - r, c.y - r), Size(r * 2, r * 2), style = Stroke(h * 0.07f))
            }
            "glyph" -> {
                val pulse = 0.85f + 0.15f * sin(e / 500f * PI.toFloat())
                scale(if (on > 0) pulse else 1f, Offset(h / 2, h / 2)) {
                    translate(0f, 0f) { scale(h / 24f, Offset.Zero) { drawPath(notePath, sung.copy(alpha = dim + (1 - dim) * on)) } }
                }
            }
            else -> {
                // The note fills from below with a wave that flattens as the break ends.
                scale(h / 24f, Offset.Zero) {
                    drawPath(notePath, sung.copy(alpha = dim))
                    if (on > 0f) clipPath(notePath) {
                        val top = (0.78f + (-0.04f - 0.78f) * p) * 24f
                        val flatten = 1.2f * (1f - EASE_IN.transform(p))
                        val phase = e / 1250f * 2 * PI.toFloat()
                        val wave = Path().apply {
                            moveTo(0f, 24f)
                            var x = 0f
                            while (x <= 24f) { lineTo(x, top + flatten * sin(x / 24f * 2 * PI.toFloat() + phase)); x += 1f }
                            lineTo(24f, 24f); close()
                        }
                        drawPath(wave, sung.copy(alpha = on))
                    }
                }
            }
        }
    }
}

/** Who wrote it and where the lyrics come from, as Aeri credits them; brighter at the end of the song. */
@Composable
private fun Credits(ly: Lyrics, active: Boolean) {
    val a by animateFloatAsState(if (active) 0.85f else 0.3f, tween(400), label = "credits")
    Column(Modifier.padding(top = 28.dp, bottom = 40.dp).graphicsLayer { alpha = a }) {
        if (ly.songwriters.isNotEmpty()) Text("Written by ${ly.songwriters.joinToString(", ")}", style = MaterialTheme.typography.labelMedium, color = Color.White, textAlign = TextAlign.Start)
        Text("Lyrics from ${providerName(ly.provider)}", style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.padding(top = 4.dp))
    }
}

/** A lyrics source's name as Aeri shows it. */
fun providerName(p: String) = when {
    p.startsWith("BLyrics") -> "Better Lyrics"
    p.startsWith("Unison") -> "Unison"
    p.startsWith("Binimum") -> "BiniLyrics"
    p.startsWith("Portato") -> "QQ Music (Portato)"
    p.startsWith("Lrclib") -> "LRCLib"
    p.startsWith("Legato") -> "KuGou (Legato)"
    p.startsWith("Netease") -> "NetEase Cloud Music"
    p == "OriginalRetimed" -> "YouTube Music, retimed"
    p.startsWith("Youtube") -> "YouTube Music"
    p.startsWith("Musixmatch") -> "Musixmatch"
    else -> p
}
