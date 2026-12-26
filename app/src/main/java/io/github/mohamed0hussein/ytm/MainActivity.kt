package io.github.mohamed0hussein.ytm

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

sealed interface Screen {
    data object Home : Screen
    data object Search : Screen
    data object Library : Screen
    data class Album(val id: String) : Screen
    data class Playlist(val id: String) : Screen
    data class Artist(val id: String) : Screen
    data object Downloads : Screen
    data object History : Screen
    data object About : Screen
    data object Import : Screen
    data object Themes : Screen
}

/** Navigation: a tab, and the pages opened on top of it. */
class Nav {
    var tab by mutableStateOf<Screen>(Screen.Home)
    val stack = mutableStateListOf<Screen>()
    val top get() = stack.lastOrNull() ?: tab
    fun open(s: Screen) { stack.add(s) }
    fun back() = stack.removeLastOrNull() != null
    fun open(t: Target) = when (t) {
        is Target.Song -> Playback.play(listOf(t.track))
        is Target.Album -> open(Screen.Album(t.id))
        is Target.Playlist -> open(Screen.Playlist(t.id))
        is Target.Artist -> open(Screen.Artist(t.id))
    }
}

class MainActivity : ComponentActivity() {
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Core.init(this)
        Playback.init(this)
        Downloads.init(this)
        Themes.init(this)
        Updater.check(this)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        // Light status and navigation bar icons always: Aeri is dark whatever the phone's theme.
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val nav = Nav()
        setContent {
            YtmTheme {
                App(nav, signIn = { startActivity(Intent(this, LoginActivity::class.java)) },
                    signInSpotify = { startActivity(Intent(this, LoginActivity::class.java).putExtra(LoginActivity.SPOTIFY, true)) })
            }
        }
    }

    // A controller connected to the session is what starts the service and its notification.
    override fun onStart() {
        super.onStart()
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    override fun onStop() {
        controller?.let(MediaController::releaseFuture)
        controller = null
        super.onStop()
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun App(nav: Nav, signIn: () -> Unit, signInSpotify: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val current by Playback.current.collectAsState()
    // Themes whose accent is the cover's take it from each song's artwork.
    val theme by Themes.current.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(current?.thumb, theme) { Themes.coverAccent(current?.thumb?.let { artAccent(ctx, it) }) }
    BackHandler(enabled = expanded || nav.stack.isNotEmpty()) { if (expanded) expanded = false else nav.back() }
    SharedTransitionLayout(Modifier.fillMaxSize().background(Ink.bg)) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                // Pages slide in from the side; tabs cross-fade.
                var depth by remember { mutableIntStateOf(0) }
                AnimatedContent(
                    targetState = nav.top,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        val d = nav.stack.size
                        val forward = d > depth
                        val same = d == depth
                        depth = d
                        when {
                            same -> fadeIn(tween(220)) togetherWith fadeOut(tween(160))
                            forward -> (slideInHorizontally(tween(380, easing = FastOutSlowInEasing)) { it / 3 } + fadeIn(tween(300))) togetherWith
                                (slideOutHorizontally(tween(380, easing = FastOutSlowInEasing)) { -it / 8 } + fadeOut(tween(250)))
                            else -> (slideInHorizontally(tween(380, easing = FastOutSlowInEasing)) { -it / 8 } + fadeIn(tween(300))) togetherWith
                                (slideOutHorizontally(tween(380, easing = FastOutSlowInEasing)) { it / 3 } + fadeOut(tween(250)))
                        }
                    },
                    label = "nav",
                ) { s ->
                    val m = Modifier.fillMaxSize().background(Ink.bg)
                    when (s) {
                        Screen.Home -> HomeScreen(nav, m)
                        Screen.Search -> SearchScreen(nav, m)
                        Screen.Library -> LibraryScreen(nav, signIn, m)
                        Screen.Downloads -> DownloadsScreen(nav, m)
                        Screen.History -> HistoryScreen(nav, m)
                        Screen.About -> AboutScreen(nav, m)
                        Screen.Import -> ImportScreen(nav, signIn, signInSpotify, m)
                        Screen.Themes -> ThemesScreen(nav, m)
                        is Screen.Album -> CollectionScreen(nav, "album", s.id, m)
                        is Screen.Playlist -> CollectionScreen(nav, "playlist", s.id, m)
                        is Screen.Artist -> ArtistScreen(nav, s.id, m)
                    }
                }
                Column(Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, Ink.bg.copy(alpha = 0.96f), Ink.bg)))) {
                    AnimatedVisibility(!expanded && current != null, enter = slideInVertically { it } + fadeIn(), exit = fadeOut(tween(150))) {
                        MiniPlayer(this@SharedTransitionLayout, this) { expanded = true }
                    }
                    TabBar(nav)
                }
            }
            AnimatedVisibility(expanded, enter = fadeIn(tween(250)), exit = fadeOut(tween(250))) {
                NowPlaying(this@SharedTransitionLayout, this, nav) { expanded = false }
            }
            UpdatePrompt()
        }
    }
}

@Composable
fun TabBar(nav: Nav) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceAround) {
        listOf(Triple(Screen.Home, "Home", Icons.Rounded.Home), Triple(Screen.Search, "Search", Icons.Rounded.Search), Triple(Screen.Library, "Library", Icons.Rounded.LibraryMusic))
            .forEach { (s, label, icon) ->
                val on = nav.tab == s
                val c by animateColorAsState(if (on) Ink.text else Ink.faint, label = "tab")
                val w by animateDpAsState(if (on) 20.dp else 0.dp, spring(dampingRatio = 0.6f), label = "dot")
                Column(Modifier.clip(RoundedCornerShape(14.dp)).bouncy(0.88f) { if (nav.tab == s) nav.stack.clear() else { nav.tab = s; nav.stack.clear() } }.padding(horizontal = 18.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(icon, label, tint = c, modifier = Modifier.size(26.dp))
                    Text(label, color = c, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 2.dp))
                    Box(Modifier.padding(top = 4.dp).width(w).height(3.dp).clip(RoundedCornerShape(50)).background(Ink.accent))
                }
            }
    }
}
