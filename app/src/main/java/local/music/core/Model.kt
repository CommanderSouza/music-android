// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.core

import kotlinx.serialization.Serializable

/** What the library is made of. The order is the one Escale is told in (docs/integrations.md there). */
enum class Kind { Song, Album, Artist, Genre, Playlist }

/** Names one thing in one source, everywhere in the app: `phone/song/12`. */
data class Key(val source: String, val kind: Kind, val id: String) {
    override fun toString() = "$source/${kind.name.lowercase()}/$id"

    companion object {
        /** An [id] may hold slashes, as a genre's name does; the other two never. */
        fun parse(text: String): Key? {
            val parts = text.split('/', limit = 3)
            if (parts.size < 3 || parts.any { it.isEmpty() }) return null
            return Key(parts[0], Kind.entries.firstOrNull { it.name.lowercase() == parts[1] } ?: return null, parts[2])
        }
    }
}

/** A picture of a source, by the name it has there. */
data class Cover(val source: String, val id: String)

sealed interface Item {
    val source: String
    val id: String
    val kind: Kind

    /** Its title or name, or empty when nobody wrote one down. */
    val name: String
    val cover: Cover?
    val key get() = Key(source, kind, id)
}

private fun picture(source: String, id: String) = if (id.isEmpty()) null else Cover(source, id)

/** A song. Texts are empty and numbers 0 where nothing is known. */
@Serializable
data class Song(
    override val source: String,
    override val id: String,
    val title: String,
    val artist: String = "",
    val artistId: String = "",
    val album: String = "",
    val albumId: String = "",
    val albumArtist: String = "",
    val genre: String = "",
    val genreId: String = "",
    val disc: Int = 0,
    val track: Int = 0,
    val year: Int = 0,
    /** In milliseconds. */
    val duration: Long = 0,
    val mime: String = "",
    /** In bits per second. */
    val bitrate: Int = 0,
    val size: Long = 0,
    /** Where the file is, for songs on the phone. */
    val path: String = "",
    /** When it came, in milliseconds. */
    val added: Long = 0,
    val picture: String = "",
    val favorite: Boolean = false,
) : Item {
    override val kind get() = Kind.Song
    override val name get() = title
    override val cover get() = picture(source, picture)
}

data class Album(
    override val source: String,
    override val id: String,
    override val name: String,
    val artist: String = "",
    val artistId: String = "",
    val year: Int = 0,
    val songs: Int = 0,
    val added: Long = 0,
    val plays: Int = 0,
    val picture: String = "",
) : Item {
    override val kind get() = Kind.Album
    override val cover get() = picture(source, picture)
}

data class Artist(
    override val source: String,
    override val id: String,
    override val name: String,
    val albums: Int = 0,
    val songs: Int = 0,
    val plays: Int = 0,
    val picture: String = "",
) : Item {
    override val kind get() = Kind.Artist
    override val cover get() = picture(source, picture)
}

data class Genre(
    override val source: String,
    override val id: String,
    override val name: String,
    val songs: Int = 0,
    val plays: Int = 0,
) : Item {
    override val kind get() = Kind.Genre
    override val cover get() = null
}

data class Playlist(
    override val source: String,
    override val id: String,
    override val name: String,
    val songs: Int = 0,
    val picture: String = "",
) : Item {
    override val kind get() = Kind.Playlist
    override val cover get() = picture(source, picture)

    /** The list of everything with a heart, which each source has and nobody can rename. */
    val favorites get() = id == FAVORITES

    companion object {
        const val FAVORITES = "favorites"
    }
}

/** A song in a playlist. A song can be in it twice, so [place] says which one is meant. */
data class Entry(val place: Int, val song: Song)

class AlbumPage(val album: Album, val songs: List<Song>)
class ArtistPage(val artist: Artist, val albums: List<Album>, val also: List<Album>, val songs: List<Song>)
class GenrePage(val genre: Genre, val albums: List<Album>, val songs: List<Song>)
class PlaylistPage(val playlist: Playlist, val entries: List<Entry>)

/** What a search found. */
data class Found(
    val songs: List<Song> = emptyList(), val albums: List<Album> = emptyList(), val artists: List<Artist> = emptyList(),
    val genres: List<Genre> = emptyList(), val playlists: List<Playlist> = emptyList(),
) {
    val none get() = songs.isEmpty() && albums.isEmpty() && artists.isEmpty() && genres.isEmpty() && playlists.isEmpty()
}

/** A row of the start page. */
class Shelf(val about: About, val items: List<Item>) {
    enum class About { PlayedLately, MostPlayedAlbums, MostPlayedArtists, MostPlayedGenres, AddedLately, RandomAlbums, RandomArtists, RandomGenres, RandomSongs }
}

enum class Sort { Name, Artist, Year, Added, Plays }

@Serializable
data class Order(val by: Sort = Sort.Name, val down: Boolean = false)
