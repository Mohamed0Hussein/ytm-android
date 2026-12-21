package io.github.mohamed0hussein.ytm

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---- Palette and type ---------------------------------------------------------------

/**
 * The app's colours and roundness, set by the theme picked (see [Themes]); Compose redraws
 * what reads them when they change.
 */
object Ink {
    val DEFAULT_ACCENT = Color(0xFFFF4E45)
    var bg by mutableStateOf(Color(0xFF0C0A0E))
    var surface by mutableStateOf(Color(0xFF17151A))
    var raised by mutableStateOf(Color(0xFF211E25))
    var line by mutableStateOf(Color(0xFF2C2930))
    var text by mutableStateOf(Color(0xFFF4F4F5))
    var dim by mutableStateOf(Color(0xFFB2ACBA))
    var faint by mutableStateOf(Color(0xFF6A6570))
    var accent by mutableStateOf(DEFAULT_ACCENT)
    /** For icons and text on the accent: dark on light accents (several themes use white). */
    val onAccent: Color get() = if (accent.luminance() > 0.6f) Color.Black else Color.White
    /** Roundness of cards, song thumbnails and the Now Playing cover. */
    var card by mutableStateOf(14.dp)
    var thumb by mutableStateOf(8.dp)
    var cover by mutableStateOf(14.dp)
    var coverShape by mutableStateOf("rounded")
    /** Now Playing's backdrop (see [AeriTheme.background]) and its brightness. */
    var backdrop by mutableStateOf("kawarp")
    var backdropBright by mutableStateOf(0.85f)

    fun applyTheme(t: AeriTheme, fixedAccent: Color?) {
        accent = fixedAccent ?: accent.takeIf { t.accent == "cover" || t.accent == "system" } ?: DEFAULT_ACCENT
        val base = t.solid
        // A page washed with the accent, as Aeri's "accent" page background is.
        bg = if (t.pageBg == "accent") lerp(base, accent, 0.06f) else base
        surface = lerp(bg, Color.White, 0.055f)
        raised = lerp(bg, Color.White, 0.10f)
        line = lerp(bg, Color.White, 0.15f)
        dim = t.textDim
        faint = lerp(t.textDim, bg, 0.45f)
        // Desktop pixels on a phone: a touch rounder, so the shapes read the same at arm's length.
        card = (t.cardRadius * 1.5f).coerceIn(2f, 28f).dp
        thumb = (t.thumbRadius * 1.5f).coerceIn(2f, 20f).dp
        cover = (t.coverRadius * 1.5f).coerceIn(2f, 32f).dp
        coverShape = t.coverShape
        backdrop = t.background
        backdropBright = t.npDim.coerceIn(0.1f, 1f)
    }
}

private val typography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.2).sp, lineHeight = 38.sp),
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    bodyMedium = TextStyle(fontSize = 14.sp, letterSpacing = 0.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
)

@Composable
fun YtmTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Ink.accent, onPrimary = Ink.onAccent, background = Ink.bg, onBackground = Ink.text,
        surface = Ink.bg, onSurface = Ink.text, surfaceVariant = Ink.surface, onSurfaceVariant = Ink.dim,
        outline = Ink.line, surfaceContainer = Ink.surface, secondaryContainer = Ink.raised, onSecondaryContainer = Ink.text,
    ),
    typography = typography,
) {
    // Text and icons with no colour of their own take this one; Compose's default is black.
    CompositionLocalProvider(LocalContentColor provides Ink.text, content = content)
}

// ---- Artwork ------------------------------------------------------------------------

/** YouTube's googleusercontent thumbnails take their size in the URL: ask for a sharp one. */
fun hiRes(url: String?, px: Int = 544): String? =
    url?.replace(Regex("=w\\d+-h\\d+"), "=w$px-h$px")?.replace(Regex("=s\\d+"), "=s$px")

@Composable
fun Art(url: String?, modifier: Modifier, px: Int = 544, contentScale: ContentScale = ContentScale.Crop) {
    val ctx = LocalContext.current
    AsyncImage(
        model = remember(url, px) { ImageRequest.Builder(ctx).data(hiRes(url, px)).crossfade(350).build() },
        contentDescription = null,
        modifier = modifier.background(Ink.raised),
        contentScale = contentScale,
    )
}

/** The artwork's liveliest colour, for themes whose accent follows the cover. */
suspend fun artAccent(ctx: android.content.Context, url: String): Color? {
    val req = ImageRequest.Builder(ctx).data(url).allowHardware(false).size(96).build()
    val bmp = (ctx.imageLoader.execute(req).drawable as? BitmapDrawable)?.bitmap ?: return null
    val p = withContext(Dispatchers.Default) { Palette.from(bmp).generate() }
    val sw = p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.mutedSwatch ?: p.dominantSwatch ?: return null
    return Color(sw.rgb)
}

private val colorCache = HashMap<String, Color>()

/** The artwork's own color (dark vibrant first), eased in as it changes. */
@Composable
fun rememberArtColor(url: String?, fallback: Color = Color(0xFF2A2A30)): Color {
    val ctx = LocalContext.current
    var c by remember { mutableStateOf(url?.let { colorCache[it] } ?: fallback) }
    LaunchedEffect(url) {
        url ?: return@LaunchedEffect
        colorCache[url]?.let { c = it; return@LaunchedEffect }
        val req = ImageRequest.Builder(ctx).data(url).allowHardware(false).size(96).build()
        val bmp = (ctx.imageLoader.execute(req).drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        val p = withContext(Dispatchers.Default) { Palette.from(bmp).generate() }
        val sw = p.darkVibrantSwatch ?: p.vibrantSwatch ?: p.darkMutedSwatch ?: p.dominantSwatch ?: return@LaunchedEffect
        // Keep it dark enough for white text on top.
        val col = lerp(Color(sw.rgb), Color.Black, 0.25f)
        colorCache[url] = col
        c = col
    }
    return animateColorAsState(c, tween(900), label = "art").value
}

// ---- Motion -------------------------------------------------------------------------

/** Click with a soft press-in, and an optional long press with a haptic tick. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.bouncy(scale: Float = 0.96f, onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val s by animateFloatAsState(if (pressed) scale else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "press")
    this.graphicsLayer { scaleX = s; scaleY = s }
        .combinedClickable(src, indication = null, onLongClick = onLongClick?.let { l -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); l() } }, onClick = onClick)
}

/** Fades and rises its content in once, `index` steps after the first (staggered lists). */
@Composable
fun Rise(index: Int = 0, content: @Composable () -> Unit) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    val delay = (index.coerceAtMost(8)) * 45
    AnimatedVisibility(state, enter = fadeIn(tween(420, delay)) + slideInVertically(tween(480, delay)) { it / 5 }) { content() }
}

// ---- Skeletons ----------------------------------------------------------------------

@Composable
fun shimmer(): Brush {
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(-400f, 1400f, infiniteRepeatable(tween(1300), RepeatMode.Restart), label = "x")
    return Brush.linearGradient(listOf(Ink.surface, Ink.raised, Ink.surface), start = Offset(x, 0f), end = Offset(x + 400f, 200f))
}

@Composable
fun Bone(w: Dp, h: Dp, brush: Brush, r: Dp = 6.dp) = Box(Modifier.size(w, h).clip(RoundedCornerShape(r)).background(brush))

/** A loading page: a row of cards, then song rows. */
@Composable
fun Skeleton(modifier: Modifier = Modifier) {
    val b = shimmer()
    Column(modifier.padding(20.dp)) {
        Bone(180.dp, 28.dp, b)
        Spacer(Modifier.height(20.dp))
        Row { repeat(3) { Column(Modifier.padding(end = 14.dp)) { Bone(140.dp, 140.dp, b, 12.dp); Spacer(Modifier.height(8.dp)); Bone(100.dp, 12.dp, b) } } }
        Spacer(Modifier.height(28.dp))
        repeat(7) {
            Row(Modifier.padding(vertical = 8.dp)) {
                Bone(52.dp, 52.dp, b, 8.dp)
                Column(Modifier.padding(start = 14.dp, top = 6.dp)) { Bone(200.dp, 14.dp, b); Spacer(Modifier.height(8.dp)); Bone(130.dp, 11.dp, b) }
            }
        }
    }
}

/** A vertical wash from `color` into the page background. */
fun Modifier.wash(color: Color, to: Color = Ink.bg, endY: Float = 1400f) =
    background(Brush.verticalGradient(listOf(color, to), endY = endY))

@Composable
fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (on) Ink.text else Ink.raised, tween(250), label = "pill")
    val fg by animateColorAsState(if (on) Ink.bg else Ink.text, tween(250), label = "pillText")
    androidx.compose.material3.Text(text, color = fg, style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).bouncy(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp))
}

@Composable
fun Gap(w: Dp = 0.dp, h: Dp = 0.dp) = Spacer(Modifier.width(w).height(h))

fun Modifier.fillW() = fillMaxWidth()
