package io.github.mohamed0hussein.ytm

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Background playback, the notification and lock screen, and Android Auto: a browse
 * tree (Quick picks, Liked songs, Downloads, History), search, and voice "play X".
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val scope = MainScope()
    private val searches = HashMap<String, List<Track>>()

    override fun onCreate() {
        super.onCreate()
        Core.init(this)
        Playback.init(this)
        Downloads.init(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaLibrarySession.Builder(this, Playback.sessionPlayer, Tree()).setSessionActivity(open).build()
        // The extra buttons follow the song: its like, and the shuffle and repeat settings.
        scope.launch {
            combine(Playback.current, Playback.liked, Playback.shuffled, Playback.repeat) { t, l, sh, r -> buttons(t != null, l, sh, r) }
                .collect { session?.setMediaButtonPreferences(it) }
        }
    }

    /**
     * Like, radio, shuffle and repeat, as Android Auto draws them in its player's row
     * (and the notification in its own). Like shows once the song's rating is known,
     * which needs a signed-in account.
     */
    private fun buttons(playing: Boolean, liked: Boolean?, shuffled: Boolean, repeat: Int): List<CommandButton> {
        if (!playing) return emptyList()
        fun button(icon: Int, name: String, action: String) = CommandButton.Builder(icon).setDisplayName(name)
            .setSessionCommand(SessionCommand(action, Bundle.EMPTY)).setSlots(CommandButton.SLOT_OVERFLOW).build()
        return listOfNotNull(
            liked?.let { if (it) button(CommandButton.ICON_HEART_FILLED, "Unlike", LIKE) else button(CommandButton.ICON_HEART_UNFILLED, "Like", LIKE) },
            button(CommandButton.ICON_RADIO, "Start radio", RADIO),
            if (shuffled) button(CommandButton.ICON_SHUFFLE_ON, "Shuffle off", SHUFFLE) else button(CommandButton.ICON_SHUFFLE_OFF, "Shuffle", SHUFFLE),
            when (repeat) {
                Player.REPEAT_MODE_ALL -> button(CommandButton.ICON_REPEAT_ALL, "Repeat this song", REPEAT)
                Player.REPEAT_MODE_ONE -> button(CommandButton.ICON_REPEAT_ONE, "Repeat off", REPEAT)
                else -> button(CommandButton.ICON_REPEAT_OFF, "Repeat", REPEAT)
            },
        )
    }

    override fun onGetSession(info: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!Playback.player.isPlaying) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        session?.release()
        session = null
        super.onDestroy()
    }

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val f = SettableFuture.create<T>()
        scope.launch { try { f.set(block()) } catch (e: Exception) { f.setException(e) } }
        return f
    }

    private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS).build()).build()

    /** The songs under a folder of the browse tree. */
    private suspend fun songs(folder: String): List<Track> = when (folder) {
        "home" -> quickPicks()
        "liked" -> collection(Core.obj("playlist", "id" to "LM")).tracks
        "history" -> tracks(Core.arr("history")).distinctBy { it.id }
        "downloads" -> Downloads.saved.value
        else -> emptyList()
    }

    /**
     * Quick picks for the car: the home feed's songs, then suggestions from their radios,
     * up to [QUICK_PICKS] songs. Android Auto loads a folder whole (it asks for no more as
     * it scrolls), so the list comes long instead, and fresh each time it's opened.
     */
    private suspend fun quickPicks(): List<Track> = coroutineScope {
        val home = shelves(Core.obj("home").optJSONArray("shelves")).filterIsInstance<Shelf.Songs>().flatMap { it.tracks }.distinctBy { it.id }
        val radios = home.take(RADIO_SEEDS).map { seed -> async { runCatching { tracks(Core.arr("radio", "videoId" to seed.id)) }.getOrDefault(emptyList()) } }.awaitAll()
        // Seeds' radios taken in turns, so the suggestions mix rather than run one artist long.
        val more = (0 until (radios.maxOfOrNull { it.size } ?: 0)).flatMap { i -> radios.mapNotNull { it.getOrNull(i) } }
        (home + more).distinctBy { it.id }.take(QUICK_PICKS)
    }

    private inner class Tree : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (isCar(controller)) Playback.carConnected(+1)
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .apply { ACTIONS.forEach { add(SessionCommand(it, Bundle.EMPTY)) } }.build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                LIKE -> Playback.toggleLike()
                RADIO -> Playback.startRadio()
                SHUFFLE -> Playback.toggleShuffle()
                REPEAT -> Playback.cycleRepeat()
                else -> return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
            if (isCar(controller)) Playback.carConnected(-1)
        }

        /** Car, Bluetooth and headset buttons: hold next/previous to scrub (see [Playback.mediaKey]). */
        override fun onMediaButtonEvent(session: MediaSession, controller: MediaSession.ControllerInfo, intent: Intent): Boolean {
            // The notification's own buttons keep their plain, immediate behaviour.
            if (session.isMediaNotificationController(controller)) return false
            val e: KeyEvent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
            return e != null && Playback.mediaKey(e)
        }

        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?) =
            Futures.immediateFuture(LibraryResult.ofItem(folder("root", "Aeri"), params))

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?) = future {
            val items = if (parentId == "root") {
                val signedIn = runCatching { Core.obj("account").optBoolean("signedIn") }.getOrDefault(false)
                listOfNotNull(
                    folder("home", "Quick picks"),
                    if (signedIn) folder("liked", "Liked songs") else null,
                    folder("downloads", "Downloads"),
                    if (signedIn) folder("history", "History") else null,
                )
            } else {
                val list = songs(parentId)
                Playback.remember(list)
                list.map { it.toItem() }
            }
            LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
        }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String) =
            Futures.immediateFuture(Playback.known(mediaId)?.let { LibraryResult.ofItem(it.toItem(), null) } ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> {
            scope.launch {
                val found = runCatching { tracks(Core.obj("search", "q" to query).optJSONArray("tracks")) }.getOrDefault(emptyList())
                searches[query] = found
                Playback.remember(found)
                session.notifySearchResultChanged(browser, query, found.size, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?) =
            Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(searches[query].orEmpty().map { it.toItem() }), params))

        /**
         * What a controller asks to play. A song from the tree plays with the rest of its
         * list after it; a voice request ("play X") plays the first search result. The
         * items get a placeholder URI: [Playback.sessionPlayer] resolves the stream itself.
         */
        override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>) = future {
            items.flatMap { item ->
                val q = item.requestMetadata.searchQuery
                if (!q.isNullOrBlank() && item.mediaId.isEmpty()) {
                    val found = tracks(Core.obj("search", "q" to q).optJSONArray("tracks")).take(1)
                    Playback.remember(found)
                    found.map { it.toItem() }
                } else listOf(item)
            }.map { it.buildUpon().setUri(Uri.parse("ytm://${it.mediaId}")).build() }.toMutableList()
        }
    }

    /** Android Auto (phone projection) and Android Automotive's media centre. */
    private fun isCar(c: MediaSession.ControllerInfo) = c.packageName in setOf(
        "com.google.android.projection.gearhead",
        "com.google.android.carassistant",
        "com.android.car.media",
    )
}

/** The extra buttons' commands. */
private const val LIKE = "ytm.like"
private const val RADIO = "ytm.radio"
private const val SHUFFLE = "ytm.shuffle"
private const val REPEAT = "ytm.repeat"
private val ACTIONS = listOf(LIKE, RADIO, SHUFFLE, REPEAT)

/** How many songs the car's Quick picks lists, and how many of them seed its suggestions. */
private const val QUICK_PICKS = 100
private const val RADIO_SEEDS = 3

/** A song as the media session and Android Auto list it. */
fun Track.toItem(): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
    MediaMetadata.Builder().setTitle(title).setArtist(artistLine).setAlbumTitle(album?.name)
        .setArtworkUri(hiRes(thumb)?.let(Uri::parse)).setIsBrowsable(false).setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setExtras(Bundle()).build(),
).build()
