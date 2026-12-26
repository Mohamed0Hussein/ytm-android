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
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Background playback, the notification and lock screen, and Android Auto: a browse
 * tree (Quick picks, Liked songs, Downloads, History), search, and voice "play X".
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val scope = MainScope()
    private lateinit var picks: CarPicks
    private val searches = HashMap<String, List<Track>>()

    override fun onCreate() {
        super.onCreate()
        Core.init(this)
        Playback.init(this)
        Downloads.init(this)
        picks = CarPicks(this, scope) { session?.notifyChildrenChanged("home", Int.MAX_VALUE, null) }
        Playback.retryPicks = picks::retry
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaLibrarySession.Builder(this, Playback.sessionPlayer, Tree()).setSessionActivity(open).build()
        // The extra buttons follow the song: its like and pins, and the shuffle and repeat settings.
        scope.launch {
            combine(Playback.current, Playback.liked, Playback.shuffled, Playback.repeat, Pins.all) { t, l, sh, r, pins -> buttons(t != null, l, sh, r, t?.id in pins) }
                .collect { session?.setMediaButtonPreferences(it) }
        }
        // Auto asks for a tab once: a song downloaded or deleted since has it ask again.
        scope.launch { Downloads.saved.drop(1).collect { session?.notifyChildrenChanged("downloads", Int.MAX_VALUE, null) } }
    }

    /**
     * Like, next pin, radio, shuffle, repeat and pin, as Android Auto draws them in its player's row
     * (and the notification in its own). Like shows once the song's rating is known,
     * which needs a signed-in account; next pin once the song has one.
     */
    private fun buttons(playing: Boolean, liked: Boolean?, shuffled: Boolean, repeat: Int, pinned: Boolean): List<CommandButton> {
        if (!playing) return emptyList()
        fun button(icon: Int, name: String, action: String, own: Int = 0) = CommandButton.Builder(icon).setDisplayName(name)
            .apply { if (own != 0) setCustomIconResId(own) }
            .setSessionCommand(SessionCommand(action, Bundle.EMPTY)).setSlots(CommandButton.SLOT_OVERFLOW).build()
        return listOfNotNull(
            liked?.let { if (it) button(CommandButton.ICON_HEART_FILLED, "Unlike", LIKE) else button(CommandButton.ICON_HEART_UNFILLED, "Like", LIKE) },
            if (pinned) button(CommandButton.ICON_UNDEFINED, "Next pin", NEXT_PIN, R.drawable.ic_pin_next) else null,
            button(CommandButton.ICON_RADIO, "Start radio", RADIO),
            if (shuffled) button(CommandButton.ICON_SHUFFLE_ON, "Shuffle off", SHUFFLE) else button(CommandButton.ICON_SHUFFLE_OFF, "Shuffle", SHUFFLE),
            when (repeat) {
                Player.REPEAT_MODE_ALL -> button(CommandButton.ICON_REPEAT_ALL, "Repeat this song", REPEAT)
                Player.REPEAT_MODE_ONE -> button(CommandButton.ICON_REPEAT_ONE, "Repeat off", REPEAT)
                else -> button(CommandButton.ICON_REPEAT_OFF, "Repeat", REPEAT)
            },
            button(CommandButton.ICON_UNDEFINED, "Pin this part", PIN, R.drawable.ic_pin_add),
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

    /** The browse tree's folders, by id. */
    private val folders = mapOf(
        "root" to "Aeri", "home" to "Quick picks", "liked" to "Liked songs",
        "downloads" to "Downloads", "history" to "History",
    ).mapValues { (id, title) -> folder(id, title) }.let { f ->
        // Quick picks draws its songs as rows and its playlists as covers.
        f + ("home" to f.getValue("home").with(Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
        }))
    }

    private fun MediaItem.with(extras: Bundle) = buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
    /** Under a heading, in the car's list. */
    private fun MediaItem.under(title: String) = with(Bundle().apply { putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, title) })

    /** A song's row in the car, its cover where Auto can open it. */
    private fun Track.row() = toItem().let { it.buildUpon().setMediaMetadata(it.mediaMetadata.buildUpon().setArtworkUri(CarArt.uri(thumb)).build()).build() }

    /** A playlist or album: opens to its songs. */
    private fun Card.row(): MediaItem? {
        val id = when (val t = target) { is Target.Playlist -> PLAYLIST + t.id; is Target.Album -> ALBUM + t.id; else -> return null }
        val f = folder(id, title)
        return f.buildUpon().setMediaMetadata(f.mediaMetadata.buildUpon().setSubtitle(subtitle).setArtworkUri(CarArt.uri(thumb))
            .setMediaType(if (target is Target.Album) MediaMetadata.MEDIA_TYPE_ALBUM else MediaMetadata.MEDIA_TYPE_PLAYLIST).build()).build()
    }

    private suspend fun quickPicks(): List<MediaItem> {
        val feed = picks.list()
        Playback.remember(feed.songs)
        return feed.picks.map { it.row().under("Quick picks") } +
            feed.shelves.flatMap { s -> s.cards.mapNotNull { c -> c.row()?.under(s.title) } } +
            feed.more.map { it.row().under("More songs for you") }
    }

    /** The songs under a folder of the browse tree. */
    private suspend fun songs(folder: String): List<Track> = when (folder) {
        "liked" -> collection(Core.obj("playlist", "id" to "LM")).tracks
        "history" -> tracks(Core.arr("history")).distinctBy { it.id }
        "downloads" -> Downloads.saved.value
        else -> when {
            folder.startsWith(PLAYLIST) -> collection(Core.obj("playlist", "id" to folder.removePrefix(PLAYLIST))).tracks
            folder.startsWith(ALBUM) -> collection(Core.obj("album", "id" to folder.removePrefix(ALBUM))).tracks
            else -> emptyList()
        }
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
                PIN -> Playback.pinHere()
                NEXT_PIN -> Playback.nextPin()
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
            Futures.immediateFuture(LibraryResult.ofItem(folders.getValue("root"), params))

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?) = future {
            val items = if (parentId == "home") quickPicks().ifEmpty { listOf(Playback.note(picks.problem, retry = true)) }
            else if (parentId == "root") {
                val signedIn = runCatching { Core.obj("account").optBoolean("signedIn") }.getOrDefault(false)
                // Auto shows four tabs at most.
                listOfNotNull("home", if (signedIn) "liked" else null, "downloads", if (signedIn) "history" else null).map(folders::getValue)
            } else {
                // An error or an empty list is told in a row: Auto would show a blank tab.
                val got = runCatching { songs(parentId) }
                val list = got.getOrDefault(emptyList())
                Playback.remember(list)
                list.map { it.row() }.ifEmpty { listOf(when {
                    got.isFailure -> Playback.note("Couldn't load: ${got.exceptionOrNull()?.message ?: "no connection"}")
                    parentId == "downloads" -> Playback.note("Nothing downloaded yet. On your phone, long-press a song and pick Download.")
                    else -> Playback.note("Nothing here yet")
                }) }
            }
            // Never more than was asked for: Media3 takes a longer page as an error.
            LibraryResult.ofItemList(ImmutableList.copyOf(items.asSequence().drop((page.toLong() * pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).take(pageSize).toList()), params)
        }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String) =
            // Folders too: Media3 looks one up before it lets a car subscribe to its changes.
            Futures.immediateFuture((folders[mediaId] ?: (if (mediaId.startsWith(PLAYLIST) || mediaId.startsWith(ALBUM)) folder(mediaId, "") else null) ?: Playback.known(mediaId)?.toItem())?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))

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

/** A playlist or album in the browse tree: this and its id. */
private const val PLAYLIST = "playlist:"
private const val ALBUM = "album:"

/** The extra buttons' commands. */
private const val LIKE = "ytm.like"
private const val RADIO = "ytm.radio"
private const val SHUFFLE = "ytm.shuffle"
private const val REPEAT = "ytm.repeat"
private const val PIN = "ytm.pin"
private const val NEXT_PIN = "ytm.nextpin"
private val ACTIONS = listOf(LIKE, RADIO, SHUFFLE, REPEAT, PIN, NEXT_PIN)

/** A song as the media session and Android Auto list it. */
fun Track.toItem(): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
    MediaMetadata.Builder().setTitle(title).setArtist(artistLine).setAlbumTitle(album?.name)
        .setArtworkUri(hiRes(thumb)?.let(Uri::parse)).setIsBrowsable(false).setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setExtras(Bundle()).build(),
).build()
