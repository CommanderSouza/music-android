// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.core

/** A question to a server: where, with which headers, and what goes along. */
data class Question(val url: String, val headers: Map<String, String> = emptyMap(), val method: String = "GET", val body: String? = null)

/** Asks, and hands back the text of the answer. Throws an IOException when there is none. */
fun interface Asker {
    suspend fun ask(question: Question): String
}

/** The server understood, and said no. */
class ServerException(val why: Why, message: String) : java.io.IOException(message) {
    enum class Why { Login, Gone, NoServer, Other }
}

/** A library that is somewhere else. Every function throws an IOException when the server cannot be reached or refuses. */
interface Remote {
    /** Whether the order of its playlists can be changed. */
    val canMove: Boolean

    /** Tries the login, and tells what kind of server answered. */
    suspend fun greet(): String

    suspend fun albums(): List<Album>
    suspend fun artists(): List<Artist>
    suspend fun genres(): List<Genre>
    suspend fun playlists(): List<Playlist>
    suspend fun songs(): List<Song>
    suspend fun shelves(): List<Shelf>
    suspend fun album(id: String): AlbumPage
    suspend fun artist(id: String): ArtistPage
    suspend fun genre(id: String): GenrePage
    suspend fun playlist(id: String): PlaylistPage
    suspend fun song(id: String): Song
    suspend fun search(query: String): Found
    suspend fun lyrics(song: Song): Lyrics?
    suspend fun favorite(song: Song, on: Boolean)
    suspend fun create(name: String, songs: List<Song>)
    suspend fun rename(playlist: String, name: String)
    suspend fun delete(playlist: String)
    suspend fun add(playlist: String, songs: List<Song>)

    /** Takes [entries] out. */
    suspend fun take(playlist: String, entries: List<Entry>)
    suspend fun move(playlist: String, from: Int, to: Int)

    /** The user has listened to [song], which started [at] a time in milliseconds. */
    suspend fun listened(song: Song, at: Long)

    /** Where the sound of a song is. */
    suspend fun stream(id: String): Question
    suspend fun picture(id: String, size: Int): Question
}

/** `https://host/path`, without what people paste along with it. Null when it is no address. */
fun serverAddress(text: String): String? {
    val typed = text.trim().trimEnd('/')
    val full = if ("://" in typed) typed else "https://$typed"
    if (!Regex("https?://[^\\s/?#@]+(/[^\\s?#]*)?", RegexOption.IGNORE_CASE).matches(full)) return null
    return full.removeSuffix("/web").removeSuffix("/web/index.html").removeSuffix("/rest").trimEnd('/')
}

internal fun encode(text: String): String = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")

internal fun query(values: List<Pair<String, Any?>>): String = values.filter { it.second != null }.joinToString("&") { "${it.first}=${encode(it.second.toString())}" }
