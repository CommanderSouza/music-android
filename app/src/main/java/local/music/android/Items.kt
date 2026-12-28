// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import local.music.core.Item
import local.music.core.Key
import local.music.core.Kind
import local.music.core.PHONE
import local.music.core.Song
import local.music.core.sorted

// How the player and other apps' controllers see the library.

/** Where the player finds a song. Those of a server get their real address, which holds the login, only when they are opened. */
fun Song.playable(): Uri = if (source == PHONE) Phone.uri(id) else Uri.Builder().scheme(Covers.SCHEME).authority("song").appendPath(source).appendPath(id).build()

@OptIn(UnstableApi::class)
fun Song.toMediaItem(context: Context): MediaItem = MediaItem.Builder().setMediaId(key.toString()).setUri(playable()).setMediaMetadata(
    MediaMetadata.Builder().setTitle(title).setArtist(artist.ifEmpty { context.getString(R.string.unknown_artist) }).setAlbumTitle(album.ifEmpty { null }).setAlbumArtist(albumArtist.ifEmpty { null })
        .setGenre(genre.ifEmpty { null }).setTrackNumber(track.takeIf { it > 0 }).setDiscNumber(disc.takeIf { it > 0 }).setReleaseYear(year.takeIf { it > 0 }).setDurationMs(duration.takeIf { it > 0 })
        .setArtworkUri(cover?.let(Covers::uri)).setUserRating(HeartRating(favorite)).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setIsPlayable(true).setIsBrowsable(false).build()
).build()

/** An album, an artist or a playlist, for cars and other browsers. */
fun Item.toBrowsable(context: Context): MediaItem = if (this is Song) toMediaItem(context) else folder(
    key.toString(), title(context, this), subtitle(context, this), cover?.let(Covers::uri),
    when (kind) {
        Kind.Album -> MediaMetadata.MEDIA_TYPE_ALBUM
        Kind.Artist -> MediaMetadata.MEDIA_TYPE_ARTIST
        Kind.Genre -> MediaMetadata.MEDIA_TYPE_GENRE
        else -> MediaMetadata.MEDIA_TYPE_PLAYLIST
    },
    playable = true,
)

fun folder(id: String, title: String, detail: String?, cover: Uri?, type: Int, playable: Boolean = false): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
    MediaMetadata.Builder().setTitle(title).setSubtitle(detail).setArtworkUri(cover).setMediaType(type).setIsBrowsable(true).setIsPlayable(playable).build()
).build()

/** What other apps can walk through: lists, what is in them, and songs. */
internal class Tree(private val context: Context) {
    val root = folder(ROOT, context.getString(R.string.music), null, null, MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)

    private val lists = listOf(
        Triple("playlists", R.string.playlists, MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS), Triple("albums", R.string.albums, MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
        Triple("artists", R.string.artists, MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS), Triple("genres", R.string.genres, MediaMetadata.MEDIA_TYPE_FOLDER_GENRES),
    )

    private fun list(name: String) = lists.firstOrNull { it.first == name }?.let { folder("$LIST${it.first}", context.getString(it.second), null, null, it.third) }

    suspend fun children(id: String): List<MediaItem>? {
        val settings = Library.settings
        val source = settings.source
        if (id == ROOT) return lists.mapNotNull { list(it.first) }
        if (id.startsWith(LIST)) return when (id.removePrefix(LIST)) {
            "playlists" -> Library.playlists(source)
            "albums" -> Library.albums(source).sorted(settings.albums)
            "artists" -> Library.artists(source).sorted(settings.artists)
            "genres" -> Library.genres(source).sorted(settings.genres)
            else -> return null
        }.map { it.toBrowsable(context) }
        val key = Key.parse(id) ?: return null
        return Library.songsOf(key).map { it.toMediaItem(context) }
    }

    suspend fun item(id: String): MediaItem? {
        if (id == ROOT) return root
        if (id.startsWith(LIST)) return list(id.removePrefix(LIST))
        val key = Key.parse(id) ?: return null
        return when (key.kind) {
            Kind.Song -> Library.song(id)
            Kind.Album -> Library.album(key).album
            Kind.Artist -> Library.artist(key).artist
            Kind.Genre -> Library.genre(key).genre
            Kind.Playlist -> Library.playlist(key).playlist
        }?.toBrowsable(context)
    }

    suspend fun search(query: String): List<Item> = Library.search(Library.settings.source, query).let { it.songs.take(50) + it.albums.take(20) + it.artists.take(20) + it.playlists }

    /** The songs behind what a controller wants played, which may be a whole album or just some words. */
    suspend fun resolve(items: List<MediaItem>): List<Song> = items.flatMap { item ->
        val spoken = item.requestMetadata.searchQuery
        val key = Key.parse(item.mediaId)
        when {
            key != null -> Library.songsOf(key)
            spoken != null -> spoken(spoken)
            else -> emptyList()
        }
    }

    companion object {
        const val ROOT = "root"
        const val LIST = "list/"

        /** What somebody means who says [query]: a whole artist, album or playlist of that name, else songs; anything when it is empty. */
        suspend fun spoken(query: String): List<Song> {
            val source = Library.settings.source
            if (query.isBlank()) return Library.songs(source).shuffled()
            val found = Library.search(source, query)
            val wanted = local.music.core.fold(query.trim())
            val exact = (found.artists + found.albums + found.playlists + found.genres).firstOrNull { local.music.core.fold(it.name) == wanted }
            if (exact != null) return Library.songsOf(exact.key)
            return found.songs.ifEmpty { (found.artists + found.albums).firstOrNull()?.let { Library.songsOf(it.key) }.orEmpty() }
        }
    }
}
