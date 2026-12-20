package io.github.mohamed0hussein.ytm

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.util.Calendar

// ---- Loading ----------------------------------------------------------------------

sealed interface Load<out T> {
    data object Busy : Load<Nothing>
    data class Ok<T>(val v: T) : Load<T>
    data class Err(val msg: String) : Load<Nothing>
}

/** Pages already loaded, so going back shows them at once. ponytail: unbounded; an LRU if memory matters. */
private val pageCache = HashMap<String, Any?>()

/** Runs `fetch` for `key` (again on retry). String keys are cached unless `cache` is off. */
@Suppress("UNCHECKED_CAST")
@Composable
fun <T> load(key: Any?, cache: Boolean = true, fetch: suspend () -> T): Pair<Load<T>, () -> Unit> {
    val k = (key as? String)?.takeIf { cache }
    var state by remember(key) { mutableStateOf<Load<T>>(if (k != null && pageCache.containsKey(k)) Load.Ok(pageCache[k] as T) else Load.Busy) }
    var tries by remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(key, tries) {
        if (tries == 0 && state is Load.Ok) return@LaunchedEffect
        state = Load.Busy
        state = try { Load.Ok(fetch().also { v -> k?.let { pageCache[it] = v } }) } catch (e: Exception) { Load.Err(e.message ?: e.toString()) }
    }
    return state to { tries++ }
}

@Composable
fun <T> Loaded(l: Pair<Load<T>, () -> Unit>, modifier: Modifier, skeleton: @Composable () -> Unit = { Skeleton(modifier) }, content: @Composable (T) -> Unit) {
    when (val s = l.first) {
        Load.Busy -> skeleton()
        is Load.Err -> Column(modifier.padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Couldn't load this", style = MaterialTheme.typography.titleLarge)
            Gap(h = 8.dp)
            Text(s.msg, color = Ink.dim, style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
            Gap(h = 20.dp)
            Pill("Try again", on = true, onClick = l.second)
        }
        is Load.Ok -> content(s.v)
    }
}

// ---- Rows and cards ---------------------------------------------------------------

fun fmt(secs: Int?) = secs?.let { "%d:%02d".format(it / 60, it % 60) } ?: ""

@Composable
fun TrackRow(list: List<Track>, i: Int, nav: Nav, showThumb: Boolean = true, number: Int? = null) {
    val t = list[i]
    val cur by Playback.current.collectAsState()
    val saved by Downloads.saved.collectAsState()
    val playing = cur?.id == t.id
    var menu by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (playing) Color.White.copy(alpha = 0.06f) else Color.Transparent, label = "row")
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(12.dp)).background(bg)
        .bouncy(0.98f, onLongClick = { menu = true }) { Playback.play(list, i, radio = list.size == 1) }
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            number != null -> Text("$number", style = MaterialTheme.typography.titleMedium, color = if (playing) Ink.accent else Ink.faint, modifier = Modifier.width(32.dp))
            showThumb -> Box {
                Art(t.thumb, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), px = 160)
                if (playing) Equalizer(Modifier.align(Alignment.Center))
            }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, color = if (playing) Ink.accent else Ink.text)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (saved.any { it.id == t.id }) Icon(Icons.Rounded.DownloadDone, null, tint = Ink.accent, modifier = Modifier.size(14.dp).padding(end = 2.dp))
                Text(listOfNotNull(t.artistLine, fmt(t.duration).ifEmpty { null }).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = Ink.dim)
            }
        }
        Box {
            Icon(Icons.Rounded.MoreVert, "More", tint = Ink.dim, modifier = Modifier.size(36.dp).clip(CircleShape).clickable { menu = true }.padding(6.dp))
            TrackMenu(t, nav, menu) { menu = false }
        }
    }
}

/** Three bars bouncing over the song that's playing. */
@Composable
fun Equalizer(modifier: Modifier) {
    val playing by Playback.playing.collectAsState()
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "eq")
    Row(modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.55f)), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        listOf(380, 520, 300).forEach { ms ->
            val h by t.animateFloat(0.25f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(ms), androidx.compose.animation.core.RepeatMode.Reverse), label = "bar")
            Box(Modifier.padding(horizontal = 1.5.dp).width(3.dp).height((18 * if (playing) h else 0.25f).dp).clip(RoundedCornerShape(2.dp)).background(Ink.accent))
        }
    }
}

@Composable
fun TrackMenu(t: Track, nav: Nav, open: Boolean, close: () -> Unit) {
    val ctx = LocalContext.current
    val saved by Downloads.saved.collectAsState()
    DropdownMenu(open, close, shape = RoundedCornerShape(14.dp), containerColor = Ink.raised) {
        DropdownMenuItem({ Text("Play next") }, { Playback.playNext(t); close() })
        DropdownMenuItem({ Text("Start radio") }, { Playback.play(listOf(t), radio = true); close() })
        if (saved.any { it.id == t.id }) DropdownMenuItem({ Text("Remove download") }, { Downloads.delete(t); close() })
        else DropdownMenuItem({ Text("Download") }, {
            Downloads.download(t) { err -> android.widget.Toast.makeText(ctx, err?.let { "Download failed: $it" } ?: "Downloaded ${t.title}", android.widget.Toast.LENGTH_SHORT).show() }
            close()
        })
        t.artists.firstOrNull { it.id != null }?.let { a -> DropdownMenuItem({ Text("Go to ${a.name}") }, { nav.open(Screen.Artist(a.id!!)); close() }) }
        t.album?.id?.let { id -> DropdownMenuItem({ Text("Go to album") }, { nav.open(Screen.Album(id)); close() }) }
    }
}

@Composable
fun CardItem(c: Card, nav: Nav, size: Int = 150) {
    Column(Modifier.width(size.dp).bouncy { nav.open(c.target) }) {
        Art(c.thumb, Modifier.size(size.dp).clip(if (c.round) CircleShape else RoundedCornerShape(14.dp)), px = 400)
        Text(c.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
            modifier = Modifier.padding(top = 8.dp).fillMaxWidth(), textAlign = if (c.round) androidx.compose.ui.text.style.TextAlign.Center else null)
        if (!c.round) Text(c.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = Ink.dim)
    }
}

@Composable
fun Header(text: String) = Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 12.dp))

fun LazyListScope.shelf(s: Shelf, nav: Nav, order: Int = 0) {
    when (s) {
        is Shelf.Cards -> if (s.cards.isNotEmpty()) item(contentType = "cards") {
            Rise(order) {
                Column {
                    Header(s.title)
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(s.cards) { _, c -> CardItem(c, nav) }
                    }
                }
            }
        }
        is Shelf.Songs -> if (s.tracks.isNotEmpty()) {
            item { Rise(order) { Header(s.title) } }
            itemsIndexed(s.tracks.take(12), contentType = { _, _ -> "song" }) { i, _ -> Rise(order + i / 3) { TrackRow(s.tracks, i, nav) } }
        }
    }
}

/** A floating back button over a page, solid once the header scrolls away. */
@Composable
fun BackBar(title: String, nav: Nav, list: LazyListState, tint: Color = Ink.bg) {
    val solid by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 600 } }
    val bg by animateColorAsState(if (solid) tint else Color.Transparent, label = "bar")
    Row(Modifier.fillMaxWidth().background(bg).statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.ArrowBack, "Back", tint = Color.White,
            modifier = Modifier.size(42.dp).clip(CircleShape).background(Color.Black.copy(alpha = if (solid) 0f else 0.35f)).bouncy(0.85f) { nav.back() }.padding(9.dp))
        androidx.compose.animation.AnimatedVisibility(solid, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Parallax: the header drifts at half speed and fades as the page scrolls over it. */
fun Modifier.parallax(list: LazyListState) = graphicsLayer {
    if (list.firstVisibleItemIndex == 0) {
        val off = list.firstVisibleItemScrollOffset.toFloat()
        translationY = off * 0.5f
        alpha = (1f - off / 900f).coerceIn(0f, 1f)
    }
}

// ---- Screens ----------------------------------------------------------------------

private fun greeting() = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    else -> "Good evening"
}

@Composable
fun HomeScreen(nav: Nav, modifier: Modifier) {
    var params by rememberSaveable { mutableStateOf<String?>(null) }
    val home = load("home:$params") { Core.obj("home", "params" to params) }
    val cur by Playback.current.collectAsState()
    val tint = rememberArtColor(cur?.thumb, Color(0xFF221A40))
    Box(modifier.wash(tint.copy(alpha = 0.55f), endY = 1100f)) {
        Loaded(home, Modifier.fillMaxSize().statusBarsPadding()) { o ->
            var list by remember(o) { mutableStateOf(shelves(o.optJSONArray("shelves"))) }
            var token by remember(o) { mutableStateOf(o.optString("continuation").takeIf { !o.isNull("continuation") }) }
            val chips = remember(o) { o.optJSONArray("chips")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList() }
            val state = rememberLazyListState()
            val nearEnd by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 4 } }
            LaunchedEffect(nearEnd, token) {
                val t = token ?: return@LaunchedEffect
                if (nearEnd) runCatching { Core.obj("homeMore", "token" to t) }.onSuccess {
                    list = list + shelves(it.optJSONArray("shelves"))
                    token = it.optString("continuation").takeIf { _ -> !it.isNull("continuation") }
                }.onFailure { token = null }
            }
            LazyColumn(state = state, contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.statusBarsPadding()) {
                item {
                    Rise {
                        Column(Modifier.padding(start = 20.dp, top = 24.dp, end = 20.dp)) {
                            Wordmark(Modifier.padding(bottom = 10.dp).height(26.dp))
                            Text(greeting(), style = MaterialTheme.typography.displaySmall)
                            UpdateCard(Modifier.padding(top = 16.dp))
                        }
                    }
                }
                if (chips.isNotEmpty()) item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(chips) { _, c ->
                            val p = c.optString("params").takeIf { !c.isNull("params") }
                            Pill(c.optString("title"), on = p != null && p == params) { params = if (p == params) null else p }
                        }
                    }
                }
                list.forEachIndexed { i, s -> shelf(s, nav, i) }
            }
        }
    }
}

@Composable
fun SearchScreen(nav: Nav, modifier: Modifier) {
    var input by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    Column(modifier.statusBarsPadding()) {
        Text("Search", style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 16.dp))
        Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Ink.raised).padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Search, null, tint = Ink.dim)
            Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                if (input.isEmpty()) Text("Songs, albums, artists", color = Ink.faint, style = MaterialTheme.typography.titleMedium)
                BasicTextField(input, { input = it }, singleLine = true, textStyle = MaterialTheme.typography.titleMedium.copy(color = Ink.text), cursorBrush = SolidColor(Ink.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { query = input.trim() }), modifier = Modifier.fillMaxWidth())
            }
            if (input.isNotEmpty()) Icon(Icons.Rounded.Close, "Clear", tint = Ink.dim, modifier = Modifier.clip(CircleShape).clickable { input = ""; query = "" })
        }
        if (query.isNotEmpty()) Loaded(load("search:$query") { Core.obj("search", "q" to query) }, Modifier.fillMaxSize()) { o ->
            val songs = tracks(o.optJSONArray("tracks"))
            val artists = cards(o.optJSONArray("artists"))
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                // The top artist, large, as YouTube Music leads with it.
                artists.firstOrNull()?.let { a ->
                    item {
                        Rise {
                            Row(Modifier.padding(20.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Ink.surface).bouncy { nav.open(a.target) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Art(a.thumb, Modifier.size(76.dp).clip(CircleShape), px = 300)
                                Column(Modifier.padding(start = 16.dp)) {
                                    Text(a.title, style = MaterialTheme.typography.headlineSmall)
                                    Text("Artist", style = MaterialTheme.typography.labelMedium, color = Ink.dim)
                                }
                            }
                        }
                    }
                }
                item { Header("Songs") }
                itemsIndexed(songs) { i, _ -> Rise(i) { TrackRow(songs, i, nav) } }
                shelf(Shelf.Cards("Albums", cards(o.optJSONArray("albums"))), nav, 2)
                shelf(Shelf.Cards("Artists", artists.drop(1)), nav, 3)
                shelf(Shelf.Cards("Playlists", cards(o.optJSONArray("playlists"))), nav, 4)
            }
        } else Text("Find any song, album or artist on YouTube Music.", color = Ink.dim, modifier = Modifier.padding(20.dp))
    }
}

@Composable
fun CollectionScreen(nav: Nav, kind: String, id: String, modifier: Modifier) {
    Loaded(load("$kind:$id") { collection(Core.obj(kind, "id" to id)) }, modifier) { c ->
        val tint = rememberArtColor(c.thumb)
        val list = rememberLazyListState()
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.wash(tint, endY = 1800f)) {
                item {
                    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 56.dp).parallax(list), horizontalAlignment = Alignment.CenterHorizontally) {
                        Art(c.thumb, Modifier.size(240.dp).shadow(28.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)), px = 720)
                        Text(c.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 20.dp, start = 24.dp, end = 24.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Text(c.subtitle, color = Ink.dim, style = MaterialTheme.typography.bodyMedium, maxLines = 2, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        RoundAction(Icons.Rounded.Shuffle, "Shuffle") { if (c.tracks.isNotEmpty()) Playback.play(c.tracks.shuffled(), radio = false) }
                        Box(Modifier.weight(1f))
                        Text("Download all", style = MaterialTheme.typography.labelMedium, color = Ink.dim, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { c.tracks.forEach { Downloads.download(it) } }.padding(10.dp))
                        Box(Modifier.size(60.dp).clip(CircleShape).background(Ink.accent).bouncy(0.88f) { if (c.tracks.isNotEmpty()) Playback.play(c.tracks, radio = false) }, Alignment.Center) {
                            Icon(Icons.Rounded.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(34.dp))
                        }
                    }
                }
                itemsIndexed(c.tracks) { i, _ -> Rise(i) { TrackRow(c.tracks, i, nav, showThumb = !c.isAlbum, number = if (c.isAlbum) i + 1 else null) } }
            }
            BackBar(c.title, nav, list, tint)
        }
    }
}

@Composable
fun RoundAction(icon: ImageVector, label: String, onClick: () -> Unit) =
    Icon(icon, label, tint = Ink.text, modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).bouncy(0.85f, onClick = onClick).padding(12.dp))

@Composable
fun ArtistScreen(nav: Nav, id: String, modifier: Modifier) {
    Loaded(load("artist:$id") { artistPage(Core.obj("artist", "id" to id)) }, modifier) { a ->
        val list = rememberLazyListState()
        val tint = rememberArtColor(a.thumb)
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.95f).parallax(list)) {
                        Art(a.thumb, Modifier.fillMaxSize(), px = 1080)
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Ink.bg)))
                        Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                            Text(a.name, style = MaterialTheme.typography.displaySmall.copy(fontSize = 44.sp, lineHeight = 46.sp))
                            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(56.dp).clip(CircleShape).background(Ink.accent).bouncy(0.88f) { if (a.top.isNotEmpty()) Playback.play(a.top, radio = false) }, Alignment.Center) {
                                    Icon(Icons.Rounded.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(32.dp))
                                }
                                RoundAction(Icons.Rounded.Shuffle, "Shuffle") { if (a.top.isNotEmpty()) Playback.play(a.top.shuffled(), radio = false) }
                            }
                        }
                    }
                }
                if (a.top.isNotEmpty()) {
                    item { Header("Popular") }
                    itemsIndexed(a.top.take(5)) { i, _ -> Rise(i) { TrackRow(a.top, i, nav) } }
                }
                a.shelves.forEachIndexed { i, s -> shelf(s, nav, i) }
                a.description?.let { d -> item { Column(Modifier.padding(20.dp).clip(RoundedCornerShape(18.dp)).background(tint.copy(alpha = 0.5f)).padding(18.dp)) {
                    Text("About", style = MaterialTheme.typography.titleLarge)
                    Text(d, color = Ink.text.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium, maxLines = 8, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                } } }
            }
            BackBar(a.name, nav, list, tint)
        }
    }
}

@Composable
fun LibraryScreen(nav: Nav, signIn: () -> Unit, modifier: Modifier) {
    var epoch by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val account = load(epoch) { Core.obj("account") }
    val saved by Downloads.saved.collectAsState()
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { epoch++; onPauseOrDispose { } }
    var askSignOut by remember { mutableStateOf(false) }
    Loaded(account, modifier.statusBarsPadding()) { acc ->
        val signedIn = acc.optBoolean("signedIn")
        // You stay signed in until you choose to sign out here.
        if (askSignOut) androidx.compose.material3.AlertDialog(
            onDismissRequest = { askSignOut = false },
            containerColor = Ink.surface, titleContentColor = Ink.text, textContentColor = Ink.dim, shape = RoundedCornerShape(24.dp),
            title = { Text("Sign out?", style = MaterialTheme.typography.titleLarge) },
            text = { Text("Signed in as ${acc.optString("name")}. Your library, likes and history leave ytm until you sign in again.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { androidx.compose.material3.TextButton({ askSignOut = false; scope.launch { runCatching { Core.any("signOut") }; epoch++ } }) { Text("Sign out", color = Color(0xFFFFB4AB)) } },
            dismissButton = { androidx.compose.material3.TextButton({ askSignOut = false }) { Text("Cancel", color = Ink.dim) } },
        )
        LazyColumn(modifier.statusBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Library", style = MaterialTheme.typography.displaySmall, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.Info, "About ytm", tint = Ink.dim,
                        modifier = Modifier.padding(end = 8.dp).size(40.dp).clip(CircleShape).bouncy(0.85f) { nav.open(Screen.About) }.padding(8.dp))
                    if (signedIn) Art(acc.optString("photo"), Modifier.size(40.dp).clip(CircleShape).bouncy { askSignOut = true }, px = 120)
                }
            }
            if (!signedIn) item {
                Rise {
                    Column(Modifier.padding(20.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF3A2A7A), Color(0xFF1B1B22)))).padding(22.dp)) {
                        Text("Your music, everywhere", style = MaterialTheme.typography.headlineSmall)
                        Text("Sign in for your library, likes, history and home feed.", color = Ink.dim, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
                        Pill("Sign in with Google", on = true, onClick = signIn)
                    }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (signedIn) Tile(Icons.Rounded.Favorite, "Liked", Color(0xFF6D1B4B), Modifier.weight(1f)) { nav.open(Screen.Playlist("LM")) }
                    Tile(Icons.Rounded.DownloadDone, "Downloads · ${saved.size}", Color(0xFF14465A), Modifier.weight(1f)) { nav.open(Screen.Downloads) }
                    if (signedIn) Tile(Icons.Rounded.History, "History", Color(0xFF4A3A12), Modifier.weight(1f)) { nav.open(Screen.History) }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                    Tile(Icons.Rounded.LibraryAdd, "Import from Spotify", Color(0xFF14532D), Modifier.weight(1f)) { nav.open(Screen.Import) }
                }
            }
            if (signedIn) item {
                Loaded(load("library:$epoch", cache = false) { Core.obj("library") }, Modifier.fillMaxWidth().height(200.dp)) { lib ->
                    Column {
                        listOf("playlists" to "Playlists", "albums" to "Albums", "artists" to "Artists").forEachIndexed { i, (k, title) ->
                            val cs = cards(lib.optJSONArray(k))
                            if (cs.isNotEmpty()) Rise(i) {
                                Column {
                                    Header(title)
                                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { itemsIndexed(cs) { _, c -> CardItem(c, nav, 136) } }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Tile(icon: ImageVector, label: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(96.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(color, Ink.raised))).bouncy(onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween) {
        Icon(icon, null, tint = Color.White)
        Text(label, style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SimpleList(title: String, nav: Nav, tracks: List<Track>, empty: String) {
    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text(title, style = MaterialTheme.typography.displaySmall, modifier = Modifier.statusBarsPadding().padding(start = 20.dp, top = 64.dp, bottom = 12.dp)) }
            if (tracks.isEmpty()) item { Text(empty, color = Ink.dim, modifier = Modifier.padding(20.dp)) }
            itemsIndexed(tracks, key = { _, t -> t.id }) { i, _ -> Box(Modifier.animateItem()) { Rise(i) { TrackRow(tracks, i, nav) } } }
        }
        BackBar(title, nav, list)
    }
}

@Composable
fun HistoryScreen(nav: Nav, modifier: Modifier) {
    Loaded(load("history", cache = false) { tracks(Core.arr("history")) }, modifier) { h -> SimpleList("History", nav, h.distinctBy { it.id }, "Nothing played yet.") }
}

/** The ytm wordmark (res/drawable/wordmark.xml) in the accent colour, at the height given. */
@Composable
fun Wordmark(modifier: Modifier) =
    Icon(painterResource(R.drawable.wordmark), "ytm", tint = Ink.accent, modifier = modifier.aspectRatio(72f / 46f))

private const val SOURCE_URL = "https://github.com/Mohamed0Hussein/ytm-android"
private const val YTM_RS_URL = "https://github.com/grapedjuice/ytm-rs"

@Composable
fun AboutScreen(nav: Nav, modifier: Modifier) {
    val list = rememberLazyListState()
    val open = LocalUriHandler.current
    Box(modifier) {
        LazyColumn(state = list, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            item {
                Column(Modifier.statusBarsPadding().padding(top = 64.dp, bottom = 8.dp)) {
                    Wordmark(Modifier.height(56.dp))
                    Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = Ink.dim, modifier = Modifier.padding(top = 16.dp))
                }
            }
            item {
                Text("Updates", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 28.dp, bottom = 12.dp))
                UpdateCard(quiet = false)
            }
            item { StorageSection() }
            item {
                Text("Built on ytm-rs", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 28.dp))
                Text("ytm runs ytm-rs's YouTube Music, stream and lyrics code on Android.", color = Ink.dim, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                Pill("ytm-rs on GitHub", on = false) { open.openUri(YTM_RS_URL) }
            }
            item {
                Text("Free software", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 28.dp))
                Text("ytm is licensed under the GNU General Public License v3. You can read, change and share its source.", color = Ink.dim, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                Pill("Source code", on = false) { open.openUri(SOURCE_URL) }
            }
            item {
                Text("ytm isn't made by or affiliated with YouTube or Google.", color = Ink.faint, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 32.dp))
            }
        }
        BackBar("About", nav, list)
    }
}

@Composable
fun DownloadsScreen(nav: Nav, modifier: Modifier) {
    val saved by Downloads.saved.collectAsState()
    Box(modifier) { SimpleList("Downloads", nav, saved, "Nothing downloaded yet. Long-press a song › Download.") }
}

/** About › Storage: how much of the phone played songs may use, and clearing them. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun StorageSection() {
    val used by AudioCache.used.collectAsState()
    var gb by remember { mutableIntStateOf(AudioCache.gb) }
    Text("Storage", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 28.dp))
    Text("Songs you play are kept on your phone, so playing one again starts at once and works offline. The least recently played go first.",
        color = Ink.dim, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AudioCache.SIZES_GB.forEach { g -> Pill("$g GB", on = g == gb) { gb = g; AudioCache.gb = g } }
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Using ${android.text.format.Formatter.formatShortFileSize(LocalContext.current, used)}", color = Ink.dim, modifier = Modifier.weight(1f))
        Pill("Clear", on = false) { AudioCache.clear() }
    }
}
