// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.core

import kotlin.random.Random

/**
 * Everything that is on the phone, put together from its [songs] alone: albums, artists and genres are what the songs say.
 * [plays] tells how often a song was listened to, and [last] when, in milliseconds.
 */
class Catalogue(val songs: List<Song>, val plays: (Song) -> Int = { 0 }, private val last: (Song) -> Long = { 0 }) {
    private val source = PHONE
    private val byId = songs.associateBy { it.id }
    private val byPath = songs.filter { it.path.isNotEmpty() }.associateBy { it.path }
    private val byAlbum = songs.filter { it.albumId.isNotEmpty() }.groupBy { it.albumId }
    private val byArtist = songs.filter { it.artistId.isNotEmpty() }.groupBy { it.artistId }
    private val byGenre = songs.groupBy { it.genreId }

    val albums: List<Album> = byAlbum.map { (id, all) -> album(id, all) }
    private val albumsById = albums.associateBy { it.id }
    val artists: List<Artist> = byArtist.map { (id, all) ->
        Artist(source, id, all.first().artist, all.distinctBy { it.albumId }.size, all.size, all.sumOf(plays), all.firstOrNull { it.picture.isNotEmpty() }?.picture.orEmpty())
    }
    val genres: List<Genre> = byGenre.map { (id, all) -> Genre(source, id.ifEmpty { NO_GENRE }, all.first().genre, all.size, all.sumOf(plays)) }

    private fun album(id: String, all: List<Song>): Album {
        // Whoever the album is by; without a word on that, the artist of most songs, unless they are too many
        val artists = all.groupingBy { it.artist }.eachCount()
        val most = artists.maxByOrNull { it.value }!!
        val named = all.firstOrNull { it.albumArtist.isNotEmpty() }?.albumArtist
        val artist = named ?: most.key.takeIf { most.value * 2 > all.size }.orEmpty()
        val by = all.firstOrNull { it.artist == artist }?.artistId.orEmpty()
        return Album(source, id, all.first().album, artist, by, all.maxOf { it.year }, all.size, all.maxOf { it.added }, all.sumOf(plays), all.firstOrNull { it.picture.isNotEmpty() }?.picture.orEmpty())
    }

    fun song(id: String): Song? = byId[id]
    fun at(path: String): Song? = byPath[path]

    /**
     * Finds a song again that was written down earlier. Android numbers the songs anew when it reads the storage afresh, so
     * the number counts only together with the place or the title; else the file in the same place is it.
     */
    fun find(ref: Ref): Song? {
        val same = byId[ref.id]
        if (same != null && same.path == ref.path) return same
        return byPath[ref.path] ?: same?.takeIf { it.title == ref.title }
    }

    fun album(id: String): AlbumPage? = albumsById[id]?.let { AlbumPage(it, byAlbum.getValue(id).inAlbumOrder()) }

    fun artist(id: String): ArtistPage? {
        val songs = byArtist[id] ?: return null
        val all = songs.map { it.albumId }.distinct().mapNotNull(albumsById::get).sortedByDescending { it.year }
        val (own, also) = all.partition { it.artistId == id }
        return ArtistPage(artists.first { it.id == id }, own, also, songs.sorted(Order(Sort.Name)))
    }

    fun genre(id: String): GenrePage? {
        val songs = byGenre[if (id == NO_GENRE) "" else id] ?: return null
        return GenrePage(genres.first { it.id == id }, songs.map { it.albumId }.distinct().mapNotNull(albumsById::get).sorted(Order()), songs.sorted(Order()))
    }

    /** Everything whose texts hold all the words; what starts with the question comes first. */
    fun search(query: String, limit: Int = 200): Found {
        val words = words(query)
        if (words.isEmpty()) return Found()
        fun <T> Iterable<T>.holding(name: (T) -> String, more: (T) -> String = { "" }) = mapNotNull { item ->
            val folded = fold(name(item))
            val all = folded + " " + fold(more(item))
            if (words.all { it in all }) item to rank(folded, words) else null
        }.sortedBy { it.second }.take(limit).map { it.first }
        return Found(
            songs.holding({ it.title }) { "${it.artist} ${it.album}" }, albums.holding({ it.name }) { it.artist }, artists.holding({ it.name }), genres.holding({ it.name }),
        )
    }

    private fun rank(name: String, words: List<String>) = when {
        name.startsWith(words.joinToString(" ")) -> 0
        words.all { it in name } -> 1
        else -> 2
    }

    /** The start page. The same [seed] always draws the same lots. */
    fun shelves(seed: Long, size: Int = 12): List<Shelf> = listOf(
        Shelf(Shelf.About.PlayedLately, songs.map { it to last(it) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first.albumId }.distinct().mapNotNull(albumsById::get).take(size)),
        Shelf(Shelf.About.MostPlayedAlbums, albums.filter { it.plays > 0 }.sortedByDescending { it.plays }.take(size)),
        Shelf(Shelf.About.MostPlayedArtists, artists.filter { it.plays > 0 }.sortedByDescending { it.plays }.take(size)),
        Shelf(Shelf.About.MostPlayedGenres, genres.filter { it.plays > 0 && it.name.isNotEmpty() }.sortedByDescending { it.plays }.take(size)),
        Shelf(Shelf.About.AddedLately, albums.sortedByDescending { it.added }.take(size)),
        Shelf(Shelf.About.RandomAlbums, albums.shuffled(Random(seed)).take(size)),
        Shelf(Shelf.About.RandomArtists, artists.filter { it.name.isNotEmpty() }.shuffled(Random(seed + 1)).take(size)),
        Shelf(Shelf.About.RandomGenres, genres.filter { it.name.isNotEmpty() }.shuffled(Random(seed + 2)).take(size)),
    ).filter { it.items.isNotEmpty() }

    companion object {
        /** What stands for the songs that name no genre. */
        const val NO_GENRE = "none"
    }
}

fun List<Song>.inAlbumOrder(): List<Song> = sortedWith(compareBy({ it.disc }, { it.track }, { fold(it.title) }))
