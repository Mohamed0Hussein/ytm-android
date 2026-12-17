@file:OptIn(ExperimentalSharedTransitionApi::class)

package io.github.mohamed0hussein.ytm

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** The player's position, ticking while it shows. */
@Composable
fun rememberPosition(): Pair<Long, Long> {
    var pos by remember { mutableLongStateOf(Playback.player.currentPosition) }
    var dur by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            pos = Playback.player.currentPosition
            dur = Playback.player.duration.coerceAtLeast(0)
            delay(100)
        }
    }
    return pos to dur
}

// ---- Mini player ------------------------------------------------------------------

/** A floating card above the tabs: tap to open, swipe sideways to skip. */
@Composable
fun MiniPlayer(shared: SharedTransitionScope, scope: AnimatedVisibilityScope, onOpen: () -> Unit) {
    val t by Playback.current.collectAsState()
    val playing by Playback.playing.collectAsState()
    val loading by Playback.loading.collectAsState()
    val err by Playback.error.collectAsState()
    val track = t ?: return
    val tint = rememberArtColor(track.thumb)
    val (pos, dur) = rememberPosition()
    val drag = remember { Animatable(0f) }
    val cs = rememberCoroutineScope()
    with(shared) {
        Column(
            Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                .sharedBounds(rememberSharedContentState("player"), scope)
                .shadow(18.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.horizontalGradient(listOf(tint, Color(0xFF1A1A1F))))
                .offset { IntOffset(drag.value.roundToInt(), 0) }
                .pointerInput(track.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            cs.launch {
                                when {
                                    drag.value < -160 -> Playback.next()
                                    drag.value > 160 -> Playback.previous()
                                }
                                drag.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
                            }
                        },
                    ) { _, dx -> cs.launch { drag.snapTo(drag.value + dx * 0.6f) } }
                }
                .clickable(onClick = onOpen),
        ) {
            err?.let { Text(it, color = Color(0xFFFFB4AB), style = MaterialTheme.typography.labelMedium, maxLines = 2, modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(track.thumb, Modifier.size(46.dp).sharedElement(rememberSharedContentState("art"), scope).clip(RoundedCornerShape(10.dp)), px = 226)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    AnimatedContent(track, transitionSpec = { (fadeIn(tween(300)) togetherWith fadeOut(tween(200))) }, label = "miniTitle") { tr ->
                        Column {
                            Text(tr.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(tr.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                        }
                    }
                }
                PlayIcon(playing, loading, size = 40, onDark = true)
                Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(40.dp).clip(CircleShape).bouncy(0.85f) { Playback.next() }.padding(8.dp))
            }
            // Progress, a hairline along the bottom.
            Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.15f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f).background(Color.White))
            }
        }
    }
}

/** Play/pause that morphs between its two icons; a spinner while buffering. */
@Composable
fun PlayIcon(playing: Boolean, loading: Boolean, size: Int, onDark: Boolean) {
    val fg = if (onDark) Color.White else Color.Black
    Box(Modifier.size(size.dp).clip(CircleShape).bouncy(0.85f) { Playback.toggle() }, Alignment.Center) {
        if (loading) CircularProgressIndicator(Modifier.size((size * 0.55f).dp), color = fg, strokeWidth = 2.dp)
        else AnimatedContent(playing, transitionSpec = { (scaleIn(spring(dampingRatio = 0.5f)) + fadeIn()) togetherWith (scaleOut() + fadeOut()) }, label = "play") { p ->
            Icon(if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (p) "Pause" else "Play", tint = fg, modifier = Modifier.size((size * 0.6f).dp))
        }
    }
}

// ---- Full player ------------------------------------------------------------------

@Composable
fun NowPlaying(shared: SharedTransitionScope, scope: AnimatedVisibilityScope, nav: Nav, onClose: () -> Unit) {
    val t by Playback.current.collectAsState()
    val playing by Playback.playing.collectAsState()
    val loading by Playback.loading.collectAsState()
    val track = t ?: return
    val tint = rememberArtColor(track.thumb)
    val (pos, dur) = rememberPosition()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val pull = remember { Animatable(0f) }
    val cs = rememberCoroutineScope()

    with(shared) {
        Box(
            Modifier.fillMaxSize()
                .sharedBounds(rememberSharedContentState("player"), scope)
                .offset { IntOffset(0, pull.value.roundToInt()) }
                .graphicsLayer { val k = 1f - (pull.value / 3000f).coerceIn(0f, 0.08f); scaleX = k; scaleY = k }
                .clip(RoundedCornerShape(((pull.value / 12f).coerceIn(0f, 32f)).dp))
                .background(Ink.bg)
                // Pull down to close.
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = { cs.launch { if (pull.value > with(density) { 140.dp.toPx() }) onClose() else pull.animateTo(0f, spring(dampingRatio = 0.7f)) } },
                    ) { _, dy -> cs.launch { pull.snapTo((pull.value + dy).coerceAtLeast(0f)) } }
                },
        ) {
            // Backdrop: the artwork, blurred and dimmed, over its own color.
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint, Color.Black))))
            Art(track.thumb, Modifier.fillMaxSize().graphicsLayer { alpha = 0.45f }.blur(90.dp), px = 226)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.15f), Color.Black.copy(alpha = 0.75f)))))

            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Icon(Icons.Rounded.KeyboardArrowDown, "Close", tint = Color.White, modifier = Modifier.size(40.dp).clip(CircleShape).bouncy(0.85f, onClick = onClose).padding(6.dp))
                    Box(Modifier.weight(1f))
                    Row(Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f)).padding(3.dp)) {
                        listOf("Song", "Lyrics", "Queue").forEachIndexed { i, s ->
                            val bg by animateColorAsState(if (tab == i) Color.White.copy(alpha = 0.22f) else Color.Transparent, label = "tab")
                            Text(s, style = MaterialTheme.typography.labelMedium, color = if (tab == i) Color.White else Color.White.copy(alpha = 0.6f),
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).clickable { tab = i }.padding(horizontal = 14.dp, vertical = 7.dp))
                        }
                    }
                }

                Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 16.dp), Alignment.Center) {
                    AnimatedContent(tab, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "tab") { which ->
                        when (which) {
                            0 -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                                // The cover breathes: full size playing, eased back when paused.
                                val s by animateFloatAsState(if (playing) 1f else 0.86f, spring(dampingRatio = 0.55f, stiffness = 300f), label = "cover")
                                AnimatedContent(track, transitionSpec = { (fadeIn(tween(400)) + scaleIn(initialScale = 0.92f)) togetherWith fadeOut(tween(250)) }, label = "cover") { tr ->
                                    Art(tr.thumb, Modifier.fillMaxWidth().aspectRatio(1f)
                                        .sharedElement(rememberSharedContentState("art"), scope)
                                        .graphicsLayer { scaleX = s; scaleY = s }
                                        .shadow(32.dp, RoundedCornerShape(14.dp), ambientColor = tint, spotColor = tint)
                                        .clip(RoundedCornerShape(14.dp)), px = 1080)
                                }
                            }
                            1 -> LyricsView(track, pos)
                            else -> QueueView()
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        AnimatedContent(track, transitionSpec = { (fadeIn(tween(350)) + androidx.compose.animation.slideInHorizontally { it / 6 }) togetherWith fadeOut(tween(200)) }, label = "title") { tr ->
                            Column {
                                Text(tr.title, style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2500))
                                Text(tr.artistLine, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal), color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable { tr.artists.firstOrNull { it.id != null }?.let { onClose(); nav.open(Screen.Artist(it.id!!)) } })
                            }
                        }
                    }
                    LikeButton(track)
                    DownloadButton(track)
                }
                Gap(h = 18.dp)
                SeekBar(pos, dur)
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(56.dp).clip(CircleShape).bouncy(0.8f) { Playback.previous() }.padding(8.dp))
                    Box(Modifier.size(78.dp).shadow(20.dp, CircleShape).clip(CircleShape).background(Color.White), Alignment.Center) {
                        PlayIcon(playing, loading, size = 78, onDark = false)
                    }
                    Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(56.dp).clip(CircleShape).bouncy(0.8f) { Playback.next() }.padding(8.dp))
                }
            }
        }
    }
}

@Composable
fun LikeButton(t: Track) {
    val cs = rememberCoroutineScope()
    val rated = load("rating:${t.id}", cache = false) { Core.any("rating", "videoId" to t.id).toString() == "Like" }
    var like by remember(t.id) { mutableStateOf<Boolean?>(null) }
    val on = like ?: ((rated.first as? Load.Ok)?.v == true)
    val s by animateFloatAsState(if (on) 1f else 0.9f, spring(dampingRatio = 0.35f, stiffness = 500f), label = "like")
    val c by animateColorAsState(if (on) Ink.accent else Color.White, label = "likeColor")
    Icon(if (on) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like", tint = c,
        modifier = Modifier.size(44.dp).clip(CircleShape).bouncy(0.75f) {
            val to = !on
            like = to
            cs.launch { runCatching { Core.any("setLike", "videoId" to t.id, "like" to to) }.onFailure { like = !to } }
        }.padding(9.dp).graphicsLayer { scaleX = s; scaleY = s })
}

@Composable
fun DownloadButton(t: Track) {
    val busy by Downloads.busy.collectAsState()
    val saved by Downloads.saved.collectAsState()
    val done = saved.any { it.id == t.id }
    Box(Modifier.size(44.dp).clip(CircleShape).bouncy(0.75f) { if (!done) Downloads.download(t) }, Alignment.Center) {
        when {
            t.id in busy -> CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
            else -> AnimatedContent(done, transitionSpec = { scaleIn(spring(dampingRatio = 0.5f)) togetherWith scaleOut() }, label = "dl") { d ->
                Icon(if (d) Icons.Rounded.DownloadDone else Icons.Rounded.Download, "Download", tint = if (d) Ink.accent else Color.White, modifier = Modifier.size(26.dp))
            }
        }
    }
}

/** A thin track that thickens under the finger; drag or tap to seek. */
@Composable
fun SeekBar(pos: Long, dur: Long) {
    var dragging by remember { mutableStateOf(false) }
    var frac by remember { mutableFloatStateOf(0f) }
    val shown = if (dragging) frac else if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val h by animateDpAsState(if (dragging) 10.dp else 4.dp, spring(dampingRatio = 0.6f), label = "seek")
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth().height(28.dp)
            .pointerInput(dur) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true; frac = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { Playback.player.seekTo((frac * dur).toLong()); dragging = false },
                    onDragCancel = { dragging = false },
                ) { ch, _ -> frac = (ch.position.x / size.width).coerceIn(0f, 1f) }
            }
            .pointerInput(dur) { detectTapGestures { Playback.player.seekTo(((it.x / size.width).coerceIn(0f, 1f) * dur).toLong()) } },
            contentAlignment = Alignment.CenterStart) {
            Box(Modifier.fillMaxWidth().height(h).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.2f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(shown).background(Color.White))
            }
        }
        val at = if (dragging) (frac * dur).toLong() else pos
        Row {
            Text(fmt((at / 1000).toInt()), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.6f))
            Box(Modifier.weight(1f))
            Text("-" + fmt(((dur - at).coerceAtLeast(0) / 1000).toInt()), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.6f))
        }
    }
}

@Composable
fun QueueView() {
    val queue by Playback.queue.collectAsState()
    val idx by Playback.index.collectAsState()
    val state = rememberLazyListState(idx.coerceAtLeast(0))
    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(queue, key = { i, q -> "$i-${q.id}" }) { i, q ->
            val past = i < idx
            Row(Modifier.fillMaxWidth().animateItem().clip(RoundedCornerShape(10.dp))
                .background(if (i == idx) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                .bouncy(0.98f) { Playback.jump(i) }.padding(8.dp).graphicsLayer { alpha = if (past) 0.45f else 1f },
                verticalAlignment = Alignment.CenterVertically) {
                Art(q.thumb, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)), px = 120)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(q.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text(q.artistLine, maxLines = 1, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.6f))
                }
            }
        }
    }
}

// ---- Lyrics -----------------------------------------------------------------------

/**
 * Synced lyrics, Apple-Music style: the line being sung is bright and full size, the
 * rest smaller, dimmer and softly blurred by distance; word-timed lines fill word by word.
 */
@Composable
fun LyricsView(t: Track, posMs: Long) {
    val l = load("lyrics:${t.id}") { lyrics(Core.any("lyrics", "track" to t.json) as? JSONObject) }
    Loaded(l, Modifier.fillMaxSize(), skeleton = { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Color.White) } }) { ly ->
        if (ly == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No lyrics for this song", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.titleMedium) }
            return@Loaded
        }
        val now = if (ly.synced) ly.lines.indexOfLast { it.start <= posMs + 150 } else -1
        val state = rememberLazyListState()
        LaunchedEffect(now) { if (now >= 0) state.animateScrollToItem(now, scrollOffset = -220) }
        LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxSize()) {
            itemsIndexed(ly.lines) { i, line ->
                val dist = if (now < 0) 0 else abs(i - now)
                val active = i == now
                val scale by animateFloatAsState(if (active || !ly.synced) 1f else 0.94f, spring(stiffness = 220f), label = "ls")
                val alpha by animateFloatAsState(when { !ly.synced -> 0.95f; active -> 1f; i < now -> 0.35f; else -> 0.5f }, tween(350), label = "la")
                val blur by animateDpAsState(if (!ly.synced || dist <= 1) 0.dp else (dist.coerceAtMost(4) * 1.2f).dp, tween(400), label = "lb")
                val text = if (active && line.parts.isNotEmpty()) karaoke(line, posMs) else buildAnnotatedString { append(line.text.ifBlank { "♪" }) }
                Text(text, fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, color = Color.White,
                    modifier = Modifier.fillMaxWidth()
                        .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) }
                        .blur(blur)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = ly.synced) { Playback.player.seekTo(line.start.toLong()) })
            }
            item { Text("Lyrics from ${ly.provider}", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.5f), modifier = Modifier.padding(vertical = 40.dp)) }
        }
    }
}

/** A word-timed line: words already sung in full white, the rest dimmed. */
private fun karaoke(line: LyricLine, posMs: Long) = buildAnnotatedString {
    val glued = line.parts.joinToString("") { it.text }.trim() == line.text.trim()
    line.parts.forEachIndexed { i, p ->
        val sung = p.start <= posMs
        withStyle(SpanStyle(color = if (sung) Color.White else Color.White.copy(alpha = 0.4f))) { append(p.text) }
        if (!glued && i < line.parts.size - 1) append(" ")
    }
}
