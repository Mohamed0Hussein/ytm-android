package io.github.mohamed0hussein.ytm

import org.json.JSONArray
import org.json.JSONObject

// The core's JSON (ytm-rs's model.rs types, serde's default shapes) read into Kotlin.
// Each keeps its JSON so it can go back to the core unchanged (lyrics, downloads).

data class Link(val name: String, val id: String?)

data class Track(val id: String, val title: String, val artists: List<Link>, val album: Link?, val duration: Int?, val thumb: String?, val json: JSONObject) {
    val artistLine get() = artists.joinToString(", ") { it.name }
}

sealed interface Target {
    data class Song(val track: Track) : Target
    data class Album(val id: String) : Target
    data class Playlist(val id: String) : Target
    data class Artist(val id: String) : Target
}

data class Card(val title: String, val subtitle: String, val thumb: String?, val round: Boolean, val target: Target)

sealed interface Shelf {
    val title: String
    data class Cards(override val title: String, val cards: List<Card>) : Shelf
    data class Songs(override val title: String, val tracks: List<Track>) : Shelf
}

data class Collection(val id: String, val title: String, val subtitle: String, val thumb: String?, val tracks: List<Track>, val isAlbum: Boolean)

data class ArtistPage(val name: String, val thumb: String?, val description: String?, val top: List<Track>, val shelves: List<Shelf>)

data class LyricPart(val start: Int, val dur: Int, val text: String)
/**
 * A line of lyrics. `parts`: its timed words or syllables (empty when only the line is
 * timed); `bg`: background vocals, shown on their own row under it; `agent`: who sings
 * it (`v1`, `v2`, … or `v1000` for everyone); `instrumental`: a long gap nobody sings over.
 */
data class LyricLine(
    val start: Int, val dur: Int, val text: String, val parts: List<LyricPart>,
    val bg: List<LyricPart> = emptyList(), val agent: String? = null, val instrumental: Boolean = false,
) {
    val end get() = start + dur
}
/** `wordSynced`: timed word by word (the karaoke sweep), not only line by line. */
data class Lyrics(
    val lines: List<LyricLine>, val synced: Boolean, val provider: String,
    val wordSynced: Boolean = false, val songwriters: List<String> = emptyList(),
)

internal fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k)
private inline fun <T> JSONArray?.list(f: (JSONObject) -> T?): List<T> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { f(getJSONObject(it)) }

/** The largest thumbnail, for display. */
fun thumbOf(a: JSONArray?): String? = a.list { it }.maxByOrNull { it.optInt("width") }?.optString("url")

fun link(o: JSONObject) = Link(o.optString("name"), o.str("id"))

fun track(o: JSONObject) = Track(
    id = o.getString("id"),
    title = o.optString("title"),
    artists = o.optJSONArray("artists").list(::link),
    album = o.optJSONObject("album")?.let(::link),
    duration = if (o.isNull("duration")) null else o.optInt("duration"),
    thumb = thumbOf(o.optJSONArray("thumbs")),
    json = o,
)

fun tracks(a: JSONArray?) = a.list(::track)

fun card(o: JSONObject): Card? {
    val t = o.optJSONObject("target") ?: return null
    val target = when {
        t.has("Song") -> Target.Song(track(t.getJSONObject("Song")))
        t.has("Album") -> Target.Album(t.getString("Album"))
        t.has("Playlist") -> Target.Playlist(t.getString("Playlist"))
        t.has("Artist") -> Target.Artist(t.getString("Artist"))
        else -> return null
    }
    return Card(o.optString("title"), o.optString("subtitle"), thumbOf(o.optJSONArray("thumbs")), o.optBoolean("round"), target)
}

fun cards(a: JSONArray?) = a.list(::card)

fun shelf(o: JSONObject): Shelf? {
    val kind = o.optJSONObject("kind") ?: return null
    val title = o.optString("title")
    return when {
        kind.has("Cards") -> Shelf.Cards(title, cards(kind.getJSONArray("Cards")))
        kind.has("Songs") -> Shelf.Songs(title, tracks(kind.getJSONObject("Songs").optJSONArray("tracks")))
        else -> null
    }
}

fun shelves(a: JSONArray?) = a.list(::shelf)

fun collection(o: JSONObject) = Collection(
    o.optString("id"), o.optString("title"), o.optString("subtitle"),
    thumbOf(o.optJSONArray("thumbs")), tracks(o.optJSONArray("tracks")), o.optBoolean("isAlbum"),
)

fun artistPage(o: JSONObject): ArtistPage {
    val shelves = buildList {
        o.optJSONArray("releases").list { add(Shelf.Cards(it.optString("title"), cards(it.optJSONArray("cards")))) }
        add(Shelf.Cards("Videos", cards(o.optJSONArray("videos"))))
        add(Shelf.Cards("Playlists", cards(o.optJSONArray("playlists"))))
        add(Shelf.Cards("Fans might also like", cards(o.optJSONArray("similar"))))
    }.filter { it !is Shelf.Cards || it.cards.isNotEmpty() }
    return ArtistPage(o.optString("name"), thumbOf(o.optJSONArray("banner")), o.str("description"), tracks(o.optJSONArray("top")), shelves)
}

fun lyrics(o: JSONObject?): Lyrics? {
    o ?: return null
    val lines = o.optJSONArray("lines").list { l ->
        val all = l.optJSONArray("parts").list { p -> LyricPart(p.optInt("start"), p.optInt("dur"), p.optString("text")) to p.optBoolean("bg") }
        LyricLine(l.optInt("start"), l.optInt("dur"), l.optString("text"), all.filter { !it.second }.map { it.first },
            bg = all.filter { it.second }.map { it.first }, agent = l.str("agent"), instrumental = l.optBoolean("instrumental"))
    }
    if (lines.isEmpty()) return null
    val sync = o.optString("sync")
    val writers = o.optJSONArray("songwriters")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
    return Lyrics(lines, sync != "None", o.optString("provider"), wordSynced = sync == "Word", songwriters = writers)
}
