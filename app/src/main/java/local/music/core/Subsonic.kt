// SPDX-License-Identifier: GPL-3.0-or-later
// Which questions to ask, and how to log in, after LineageOS's Twelve (Apache-2.0).
package local.music.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.time.Instant

/** A server that speaks Subsonic: Navidrome, Gonic, Airsonic, Ampache, Nextcloud Music and others. */
class Subsonic(private val source: String, private val url: String, private val user: String, private val password: String, private val plain: Boolean, private val http: Asker) : Remote {
    override val canMove = true
    private val salt = (1..16).map { ("abcdefghijklmnopqrstuvwxyz0123456789").random() }.joinToString("")

    private fun question(what: String, values: List<Pair<String, Any?>>): Question {
        val login = if (plain) listOf("p" to "enc:" + hex(password.toByteArray()))
        else listOf("t" to hex(MessageDigest.getInstance("MD5").digest((password + salt).toByteArray())), "s" to salt)
        return Question("$url/rest/$what?" + query(listOf<Pair<String, Any?>>("u" to user) + login + listOf("v" to "1.16.1", "c" to "Music", "f" to "json") + values))
    }

    private suspend fun ask(what: String, vararg values: Pair<String, Any?>): Answer {
        val text = http.ask(question(what, values.toList()))
        val answer = try {
            json.decodeFromString(Root.serializer(), text).answer
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } ?: throw ServerException(ServerException.Why.NoServer, "No Subsonic answer")
        val error = answer.error
        if (answer.status != "ok" || error != null) throw ServerException(
            when (error?.code) {
                40, 41, 44, 50 -> ServerException.Why.Login
                70 -> ServerException.Why.Gone
                else -> ServerException.Why.Other
            }, error?.message.orEmpty(),
        )
        return answer
    }

    override suspend fun greet(): String = ask("ping").let { listOfNotNull(it.type ?: "Subsonic", it.serverVersion ?: it.version).joinToString(" ") }

    /** The server hands out 500 at a time. */
    private suspend fun <T> all(page: suspend (offset: Int) -> List<T>): List<T> {
        val all = mutableListOf<T>()
        while (true) {
            val some = page(all.size)
            all += some
            if (some.size < PAGE || all.size >= MOST) return all
        }
    }

    override suspend fun albums() = all { offset -> list("alphabeticalByName", PAGE, offset) }

    private suspend fun list(type: String, size: Int, offset: Int = 0) =
        ask("getAlbumList2", "type" to type, "size" to size, "offset" to offset).albumList2?.album.orEmpty().map(::album)

    override suspend fun artists() = ask("getArtists").artists?.index.orEmpty().flatMap { it.artist }.map(::artist)
    override suspend fun genres() = ask("getGenres").genres?.genre.orEmpty().filter { it.value.isNotEmpty() }.map { Genre(source, it.value, it.value, it.songCount) }

    override suspend fun playlists(): List<Playlist> =
        listOf(Playlist(source, Playlist.FAVORITES, "")) + ask("getPlaylists").playlists?.playlist.orEmpty().map(::playlist)

    /** Newer servers list everything when asked for nothing; the others only have a mixture to offer. */
    override suspend fun songs(): List<Song> = all { offset -> ask("search3", "query" to "", "songCount" to PAGE, "songOffset" to offset, "albumCount" to 0, "artistCount" to 0).searchResult3?.song.orEmpty() }
        .ifEmpty { ask("getRandomSongs", "size" to PAGE).randomSongs?.song.orEmpty() }.map(::song)

    override suspend fun shelves(): List<Shelf> = listOf(
        Shelf(Shelf.About.PlayedLately, list("recent", 12)), Shelf(Shelf.About.MostPlayedAlbums, list("frequent", 12)), Shelf(Shelf.About.AddedLately, list("newest", 12)),
        Shelf(Shelf.About.RandomAlbums, list("random", 12)), Shelf(Shelf.About.RandomSongs, ask("getRandomSongs", "size" to 12).randomSongs?.song.orEmpty().map(::song)),
    ).filter { it.items.isNotEmpty() }

    private fun gone(): Nothing = throw ServerException(ServerException.Why.Gone, "")

    override suspend fun album(id: String): AlbumPage {
        val found = ask("getAlbum", "id" to id).album ?: gone()
        return AlbumPage(album(found), found.song.map(::song).inAlbumOrder())
    }

    override suspend fun artist(id: String): ArtistPage {
        val found = ask("getArtist", "id" to id).artist ?: gone()
        val albums = found.album.map(::album).sortedByDescending { it.year }
        val (own, also) = albums.partition { it.artistId == id || it.artistId.isEmpty() }
        val songs = ask("search3", "query" to found.name, "songCount" to 200, "albumCount" to 0, "artistCount" to 0).searchResult3?.song.orEmpty()
        return ArtistPage(artist(found), own, also, songs.map(::song).filter { it.artistId == id }.sorted(Order()))
    }

    override suspend fun genre(id: String): GenrePage {
        val songs = all { offset -> ask("getSongsByGenre", "genre" to id, "count" to PAGE, "offset" to offset).songsByGenre?.song.orEmpty() }.map(::song)
        val albums = ask("getAlbumList2", "type" to "byGenre", "genre" to id, "size" to PAGE).albumList2?.album.orEmpty().map(::album)
        return GenrePage(Genre(source, id, id, songs.size), albums.sorted(Order()), songs.sorted(Order()))
    }

    override suspend fun playlist(id: String): PlaylistPage {
        if (id == Playlist.FAVORITES) {
            val songs = ask("getStarred2").starred2?.song.orEmpty().map(::song)
            return PlaylistPage(Playlist(source, id, "", songs.size), songs.mapIndexed(::Entry))
        }
        val found = ask("getPlaylist", "id" to id).playlist ?: gone()
        return PlaylistPage(playlist(found), found.entry.mapIndexed { i, child -> Entry(i, song(child)) })
    }

    override suspend fun song(id: String) = song(ask("getSong", "id" to id).song ?: gone())

    override suspend fun search(query: String): Found {
        val found = ask("search3", "query" to query, "songCount" to 50, "albumCount" to 30, "artistCount" to 30).searchResult3 ?: return Found()
        val words = words(query)
        return Found(
            found.song.map(::song), found.album.map(::album), found.artist.map(::artist),
            genres().filter { genre -> words.all { it in fold(genre.name) } }, playlists().filter { list -> !list.favorites && words.all { it in fold(list.name) } },
        )
    }

    override suspend fun lyrics(song: Song): Lyrics? {
        try {
            val all = ask("getLyricsBySongId", "id" to song.id).lyricsList?.structuredLyrics.orEmpty()
            (all.firstOrNull { it.synced } ?: all.firstOrNull())?.let { found ->
                // A positive offset shows the words earlier
                return Lyrics(found.line.map { Lyrics.Line(it.start?.takeIf { found.synced }?.let { at -> (at - found.offset).coerceAtLeast(0) }, it.value) }).takeIf { it.lines.isNotEmpty() }
            }
        } catch (_: java.io.IOException) {
            // An older server, which only knows the next question
        }
        return ask("getLyrics", "artist" to song.artist, "title" to song.title).lyrics?.value?.let(Lyrics::parse)
    }

    override suspend fun favorite(song: Song, on: Boolean) {
        ask(if (on) "star" else "unstar", "id" to song.id)
    }

    override suspend fun create(name: String, songs: List<Song>) {
        ask("createPlaylist", "name" to name, *songs.map { "songId" to it.id }.toTypedArray())
    }

    override suspend fun rename(playlist: String, name: String) {
        ask("updatePlaylist", "playlistId" to playlist, "name" to name)
    }

    override suspend fun delete(playlist: String) {
        ask("deletePlaylist", "id" to playlist)
    }

    override suspend fun add(playlist: String, songs: List<Song>) {
        // An address must not get too long
        for (some in songs.chunked(100)) ask("updatePlaylist", "playlistId" to playlist, *some.map { "songIdToAdd" to it.id }.toTypedArray())
    }

    override suspend fun take(playlist: String, entries: List<Entry>) {
        ask("updatePlaylist", "playlistId" to playlist, *entries.map { "songIndexToRemove" to it.place }.toTypedArray())
    }

    /** There is no question for this, so the playlist is written anew. */
    override suspend fun move(playlist: String, from: Int, to: Int) {
        val songs = playlist(playlist).entries.map { it.song }.moved(from, to)
        ask("createPlaylist", "playlistId" to playlist, *songs.map { "songId" to it.id }.toTypedArray())
    }

    override suspend fun listened(song: Song, at: Long) {
        ask("scrobble", "id" to song.id, "time" to at, "submission" to true)
    }

    override suspend fun stream(id: String) = question("stream", listOf("id" to id))
    override suspend fun picture(id: String, size: Int) = question("getCoverArt", listOf("id" to id, "size" to size))

    private fun album(it: AlbumId3) = Album(source, it.id, it.name, it.artist, it.artistId, it.year, it.songCount, time(it.created), it.playCount, it.coverArt)
    private fun artist(it: ArtistId3) = Artist(source, it.id, it.name, it.albumCount, picture = it.coverArt)
    private fun playlist(it: PlaylistJson) = Playlist(source, it.id, it.name, it.songCount, it.coverArt)
    private fun song(it: Child) = Song(
        source, it.id, it.title, it.artist, it.artistId, it.album, it.albumId, "", it.genre, it.genre, it.discNumber, it.track, it.year, it.duration * 1000L,
        it.contentType, it.bitRate * 1000, it.size, "", time(it.created), it.coverArt, it.starred != null,
    )

    private fun time(text: String?): Long = if (text.isNullOrEmpty()) 0 else runCatching { Instant.parse(text).toEpochMilli() }.getOrDefault(0)
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    @Serializable
    private class Root(@SerialName("subsonic-response") val answer: Answer? = null)

    @Serializable
    private class Answer(
        val status: String = "", val version: String = "", val type: String? = null, val serverVersion: String? = null, val error: ErrorJson? = null,
        val albumList2: AlbumList? = null, val artists: Artists? = null, val genres: Genres? = null, val playlists: Playlists? = null, val searchResult3: Search? = null,
        val randomSongs: Children? = null, val songsByGenre: Children? = null, val starred2: Children? = null,
        val album: AlbumId3? = null, val artist: ArtistId3? = null, val playlist: PlaylistJson? = null, val song: Child? = null, val lyricsList: LyricsList? = null, val lyrics: LyricsJson? = null,
    )

    @Serializable private class ErrorJson(val code: Int = 0, val message: String? = null)
    @Serializable private class AlbumList(val album: List<AlbumId3> = emptyList())
    @Serializable private class Artists(val index: List<Index> = emptyList())
    @Serializable private class Index(val artist: List<ArtistId3> = emptyList())
    @Serializable private class Genres(val genre: List<GenreJson> = emptyList())
    @Serializable private class GenreJson(val value: String = "", val songCount: Int = 0)
    @Serializable private class Playlists(val playlist: List<PlaylistJson> = emptyList())
    @Serializable private class PlaylistJson(val id: String, val name: String = "", val songCount: Int = 0, val coverArt: String = "", val entry: List<Child> = emptyList())
    @Serializable private class Search(val song: List<Child> = emptyList(), val album: List<AlbumId3> = emptyList(), val artist: List<ArtistId3> = emptyList())
    @Serializable private class Children(val song: List<Child> = emptyList())
    @Serializable private class LyricsList(val structuredLyrics: List<Structured> = emptyList())
    @Serializable private class Structured(val synced: Boolean = false, val offset: Long = 0, val line: List<LineJson> = emptyList())
    @Serializable private class LineJson(val start: Long? = null, val value: String = "")
    @Serializable private class LyricsJson(val value: String = "")

    @Serializable
    private class AlbumId3(
        val id: String, val name: String = "", val artist: String = "", val artistId: String = "", val year: Int = 0, val songCount: Int = 0, val created: String? = null,
        val playCount: Int = 0, val coverArt: String = "", val song: List<Child> = emptyList(),
    )

    @Serializable
    private class ArtistId3(val id: String, val name: String = "", val albumCount: Int = 0, val coverArt: String = "", val album: List<AlbumId3> = emptyList())

    @Serializable
    private class Child(
        val id: String, val title: String = "", val artist: String = "", val artistId: String = "", val album: String = "", val albumId: String = "", val genre: String = "",
        val discNumber: Int = 0, val track: Int = 0, val year: Int = 0, val duration: Int = 0, val contentType: String = "", val bitRate: Int = 0, val size: Long = 0,
        val created: String? = null, val coverArt: String = "", val starred: String? = null,
    )

    companion object {
        private const val PAGE = 500

        /** No endless asking, should a server always answer the same. */
        private const val MOST = 100_000

        // Some servers write numbers as ids, or null where nothing is
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }
    }
}
