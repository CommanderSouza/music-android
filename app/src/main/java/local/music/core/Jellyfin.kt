// SPDX-License-Identifier: GPL-3.0-or-later
// Which questions to ask, and how to log in, after LineageOS's Twelve (Apache-2.0).
package local.music.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.Instant

/** A Jellyfin server, 10.9 or newer. [device] tells this phone from the user's others; [http] throws [Refused] when it is not let in. */
class Jellyfin(private val source: String, private val url: String, private val user: String, private val password: String, private val device: String, private val http: Asker) : Remote {
    /** The server wants a login first, or another one. */
    class Refused : java.io.IOException("Not let in")

    override val canMove = true
    private val login = Mutex()

    /** What the server gave us for the password. */
    @Volatile private var pass: String? = null

    private fun headers(pass: String?) = mapOf(
        "Authorization" to "MediaBrowser Client=\"Music\", Device=\"Android\", DeviceId=\"$device\", Version=\"1\"" + if (pass == null) "" else ", Token=\"$pass\"",
    )

    private suspend fun pass(old: String? = null): String = login.withLock {
        // Another question may have got a new one meanwhile
        pass?.takeIf { it != old }?.let { return it }
        val body = json.encodeToString(Login.serializer(), Login(user, password))
        val answer = try {
            http.ask(Question("$url/Users/AuthenticateByName", headers(null), "POST", body))
        } catch (e: Refused) {
            throw ServerException(ServerException.Why.Login, "")
        }
        read(LoggedIn.serializer(), answer).token.ifEmpty { throw ServerException(ServerException.Why.Login, "") }.also { pass = it }
    }

    private fun <T> read(type: KSerializer<T>, text: String): T = try {
        json.decodeFromString(type, text)
    } catch (e: SerializationException) {
        throw ServerException(ServerException.Why.NoServer, "No Jellyfin answer")
    } catch (e: IllegalArgumentException) {
        throw ServerException(ServerException.Why.NoServer, "No Jellyfin answer")
    }

    private suspend fun ask(path: String, vararg values: Pair<String, Any?>, method: String = "GET", body: String? = null): String {
        val address = "$url/$path" + if (values.isEmpty()) "" else "?" + query(values.toList())
        val first = pass()
        return try {
            http.ask(Question(address, headers(first), method, body))
        } catch (e: Refused) {
            try {
                http.ask(Question(address, headers(pass(first)), method, body))
            } catch (e: Refused) {
                throw ServerException(ServerException.Why.Login, "")
            }
        }
    }

    private suspend fun items(path: String, vararg values: Pair<String, Any?>) = read(Items.serializer(), ask(path, *values, "Fields" to FIELDS)).items

    private suspend fun all(path: String, vararg values: Pair<String, Any?>): List<ItemJson> {
        val all = mutableListOf<ItemJson>()
        while (true) {
            val some = items(path, *values, "SortBy" to "SortName", "StartIndex" to all.size, "Limit" to PAGE)
            all += some
            if (some.size < PAGE || all.size >= MOST) return all
        }
    }

    private suspend fun one(id: String) = read(ItemJson.serializer(), ask("Items/${encode(id)}", "Fields" to FIELDS))

    override suspend fun greet(): String {
        val info = read(Info.serializer(), http.ask(Question("$url/System/Info/Public")))
        if (info.version.isEmpty()) throw ServerException(ServerException.Why.NoServer, "No Jellyfin answer")
        pass()
        return "Jellyfin ${info.version}"
    }

    override suspend fun albums() = all("Items", "IncludeItemTypes" to "MusicAlbum", "Recursive" to true).map(::album)
    override suspend fun artists() = all("Artists", "Recursive" to true).map(::artist)
    override suspend fun genres() = all("MusicGenres", "Recursive" to true).map { Genre(source, it.id, it.name) }
    override suspend fun playlists() = listOf(Playlist(source, Playlist.FAVORITES, "")) + all("Items", "IncludeItemTypes" to "Playlist", "Recursive" to true).map(::playlist)
    override suspend fun songs() = all("Items", "IncludeItemTypes" to "Audio", "Recursive" to true).map(::song)

    override suspend fun shelves(): List<Shelf> {
        suspend fun some(type: String, by: String, vararg more: Pair<String, Any?>) =
            items("Items", "IncludeItemTypes" to type, "Recursive" to true, "SortBy" to by, "SortOrder" to "Descending", "Limit" to 12, *more)
        return listOf(
            Shelf(Shelf.About.PlayedLately, some("Audio", "DatePlayed", "Filters" to "IsPlayed").filter { it.albumId.isNotEmpty() }.distinctBy { it.albumId }.map { Album(source, it.albumId, it.album, it.albumArtist, picture = it.albumId) }),
            Shelf(Shelf.About.AddedLately, some("MusicAlbum", "DateCreated").map(::album)),
            Shelf(Shelf.About.RandomAlbums, some("MusicAlbum", "Random").map(::album)),
            Shelf(Shelf.About.RandomArtists, some("MusicArtist", "Random").map(::artist)),
            Shelf(Shelf.About.RandomSongs, some("Audio", "Random").map(::song)),
        ).filter { it.items.isNotEmpty() }
    }

    override suspend fun album(id: String) = AlbumPage(album(one(id)), all("Items", "ParentId" to id, "IncludeItemTypes" to "Audio", "Recursive" to true).map(::song).inAlbumOrder())

    override suspend fun artist(id: String): ArtistPage {
        val own = all("Items", "AlbumArtistIds" to id, "IncludeItemTypes" to "MusicAlbum", "Recursive" to true).map(::album).sortedByDescending { it.year }
        val every = all("Items", "ArtistIds" to id, "IncludeItemTypes" to "MusicAlbum", "Recursive" to true).map(::album).sortedByDescending { it.year }
        val songs = all("Items", "ArtistIds" to id, "IncludeItemTypes" to "Audio", "Recursive" to true).map(::song)
        return ArtistPage(artist(one(id)), own, every.filterNot { album -> own.any { it.id == album.id } }, songs)
    }

    override suspend fun genre(id: String): GenrePage {
        val songs = all("Items", "GenreIds" to id, "IncludeItemTypes" to "Audio", "Recursive" to true).map(::song)
        return GenrePage(Genre(source, id, one(id).name, songs.size), all("Items", "GenreIds" to id, "IncludeItemTypes" to "MusicAlbum", "Recursive" to true).map(::album), songs)
    }

    /** A playlist keeps its order, so it is asked for as it is. */
    override suspend fun playlist(id: String): PlaylistPage {
        if (id == Playlist.FAVORITES) {
            val songs = all("Items", "Filters" to "IsFavorite", "IncludeItemTypes" to "Audio", "Recursive" to true).map(::song)
            return PlaylistPage(Playlist(source, id, "", songs.size), songs.mapIndexed(::Entry))
        }
        val songs = entries(id).mapIndexed { i, it -> Entry(i, song(it)) }
        return PlaylistPage(playlist(one(id)).copy(songs = songs.size), songs)
    }

    private suspend fun entries(playlist: String) = items("Playlists/${encode(playlist)}/Items").filter { it.type == "Audio" || it.type.isEmpty() }

    override suspend fun song(id: String) = song(one(id))

    override suspend fun search(query: String): Found {
        val found = items("Items", "SearchTerm" to query, "IncludeItemTypes" to "Playlist,MusicAlbum,MusicArtist,MusicGenre,Audio", "Recursive" to true, "Limit" to 150).groupBy { it.type }
        // Artists and genres are no items of a folder, so the server leaves them out of the first answer
        val artists = items("Artists", "SearchTerm" to query, "Limit" to 30)
        return Found(
            found["Audio"].orEmpty().map(::song), found["MusicAlbum"].orEmpty().map(::album), (artists + found["MusicArtist"].orEmpty()).distinctBy { it.id }.map(::artist),
            items("MusicGenres", "SearchTerm" to query, "Limit" to 30).map { Genre(source, it.id, it.name) }, found["Playlist"].orEmpty().map(::playlist),
        )
    }

    override suspend fun lyrics(song: Song): Lyrics? {
        val lines = try {
            read(LyricsJson.serializer(), ask("Audio/${encode(song.id)}/Lyrics")).lyrics
        } catch (e: ServerException) {
            if (e.why == ServerException.Why.Gone) return null else throw e
        }
        return Lyrics(lines.map { Lyrics.Line(it.start?.div(TICKS), it.text) }).takeIf { it.lines.isNotEmpty() }
    }

    override suspend fun favorite(song: Song, on: Boolean) {
        ask("UserFavoriteItems/${encode(song.id)}", method = if (on) "POST" else "DELETE")
    }

    override suspend fun create(name: String, songs: List<Song>) {
        ask("Playlists", method = "POST", body = json.encodeToString(NewPlaylist.serializer(), NewPlaylist(name, songs.map { it.id })))
    }

    override suspend fun rename(playlist: String, name: String) {
        ask("Playlists/${encode(playlist)}", method = "POST", body = json.encodeToString(Name.serializer(), Name(name)))
    }

    override suspend fun delete(playlist: String) {
        ask("Items/${encode(playlist)}", method = "DELETE")
    }

    override suspend fun add(playlist: String, songs: List<Song>) {
        for (some in songs.chunked(50)) ask("Playlists/${encode(playlist)}/Items", "Ids" to some.joinToString(",") { it.id }, method = "POST")
    }

    override suspend fun take(playlist: String, entries: List<Entry>) {
        val there = entries(playlist)
        // Only what is still where it was seen
        val ids = entries.mapNotNull { entry -> there.getOrNull(entry.place)?.takeIf { it.id == entry.song.id }?.playlistItemId }
        if (ids.isEmpty()) throw ServerException(ServerException.Why.Gone, "")
        ask("Playlists/${encode(playlist)}/Items", "EntryIds" to ids.joinToString(","), method = "DELETE")
    }

    override suspend fun move(playlist: String, from: Int, to: Int) {
        val entry = entries(playlist).getOrNull(from)?.playlistItemId ?: throw ServerException(ServerException.Why.Gone, "")
        ask("Playlists/${encode(playlist)}/Items/${encode(entry)}/Move/$to", method = "POST")
    }

    /** The server counts a play when it hears of a start. */
    override suspend fun listened(song: Song, at: Long) {
        ask("Sessions/Playing", method = "POST", body = json.encodeToString(Started.serializer(), Started(song.id, 0)))
        ask("Sessions/Playing/Stopped", method = "POST", body = json.encodeToString(Started.serializer(), Started(song.id, song.duration * TICKS)))
    }

    override suspend fun stream(id: String) = Question("$url/Audio/${encode(id)}/stream?static=true", headers(pass()))
    override suspend fun picture(id: String, size: Int) = Question("$url/Items/${encode(id)}/Images/Primary?fillHeight=$size&fillWidth=$size&quality=90", headers(pass()))

    private fun album(it: ItemJson) = Album(source, it.id, it.name, it.albumArtist, it.albumArtists.firstOrNull()?.id.orEmpty(), it.year, it.childCount, time(it.created), it.userData.playCount, it.id)
    private fun artist(it: ItemJson) = Artist(source, it.id, it.name, picture = it.id)
    private fun playlist(it: ItemJson) = Playlist(source, it.id, it.name, it.childCount, it.id)
    private fun song(it: ItemJson) = Song(
        source, it.id, it.name, it.artistItems.joinToString(", ") { artist -> artist.name }.ifEmpty { it.albumArtist }, it.artistItems.firstOrNull()?.id.orEmpty(), it.album, it.albumId, it.albumArtist,
        it.genreItems.firstOrNull()?.name.orEmpty(), it.genreItems.firstOrNull()?.id.orEmpty(), it.disc, it.index, it.year, it.ticks / TICKS,
        added = time(it.created), picture = it.albumId.ifEmpty { it.id }, favorite = it.userData.favorite,
    )

    private fun time(text: String?): Long = if (text.isNullOrEmpty()) 0 else runCatching { Instant.parse(text).toEpochMilli() }.getOrDefault(0)

    @Serializable private class Login(@SerialName("Username") val user: String, @SerialName("Pw") val password: String)
    @Serializable private class LoggedIn(@SerialName("AccessToken") val token: String = "")
    @Serializable private class Info(@SerialName("Version") val version: String = "")
    @Serializable private class Items(@SerialName("Items") val items: List<ItemJson> = emptyList())
    @Serializable private class Named(@SerialName("Name") val name: String = "", @SerialName("Id") val id: String = "")
    @Serializable private class UserData(@SerialName("IsFavorite") val favorite: Boolean = false, @SerialName("PlayCount") val playCount: Int = 0)
    @Serializable private class LyricsJson(@SerialName("Lyrics") val lyrics: List<LineJson> = emptyList())
    @Serializable private class LineJson(@SerialName("Start") val start: Long? = null, @SerialName("Text") val text: String = "")
    @Serializable private class NewPlaylist(@SerialName("Name") val name: String, @SerialName("Ids") val ids: List<String>, @SerialName("MediaType") val type: String = "Audio", @SerialName("IsPublic") val open: Boolean = false)
    @Serializable private class Name(@SerialName("Name") val name: String)
    @Serializable private class Started(@SerialName("ItemId") val id: String, @SerialName("PositionTicks") val position: Long)

    @Serializable
    private class ItemJson(
        @SerialName("Id") val id: String = "", @SerialName("Name") val name: String = "", @SerialName("Type") val type: String = "", @SerialName("Album") val album: String = "", @SerialName("AlbumId") val albumId: String = "",
        @SerialName("AlbumArtist") val albumArtist: String = "", @SerialName("AlbumArtists") val albumArtists: List<Named> = emptyList(), @SerialName("ArtistItems") val artistItems: List<Named> = emptyList(),
        @SerialName("GenreItems") val genreItems: List<Named> = emptyList(), @SerialName("ProductionYear") val year: Int = 0, @SerialName("ParentIndexNumber") val disc: Int = 0, @SerialName("IndexNumber") val index: Int = 0,
        @SerialName("RunTimeTicks") val ticks: Long = 0, @SerialName("ChildCount") val childCount: Int = 0, @SerialName("DateCreated") val created: String? = null, @SerialName("PlaylistItemId") val playlistItemId: String? = null,
        @SerialName("UserData") val userData: UserData = UserData(),
    )

    companion object {
        private const val PAGE = 500
        private const val MOST = 100_000
        private const val FIELDS = "GenreItems,DateCreated,ChildCount"

        /** Jellyfin counts ten thousand to a millisecond. */
        private const val TICKS = 10_000L
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true }
    }
}
