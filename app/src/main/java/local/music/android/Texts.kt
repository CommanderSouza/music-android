// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import local.music.core.Album
import local.music.core.Artist
import local.music.core.Genre
import local.music.core.Item
import local.music.core.Jellyfin
import local.music.core.Playlist
import local.music.core.ServerException
import local.music.core.Shelf
import local.music.core.Song
import local.music.core.Sort
import java.util.Locale

/** What to call something, also when nobody named it. */
fun title(context: Context, item: Item): String = item.name.ifEmpty {
    context.getString(
        when (item) {
            is Artist -> R.string.unknown_artist
            is Album -> R.string.unknown_album
            is Genre -> R.string.unknown_genre
            is Playlist, is Song -> R.string.favorites
        }
    )
}

/** What else to say about something, in one line. */
fun subtitle(context: Context, item: Item): String {
    val resources = context.resources
    fun songs(count: Int) = if (count == 0) null else resources.getQuantityString(R.plurals.songs_count, count, count)
    return when (item) {
        is Song -> joined(item.artist.ifEmpty { context.getString(R.string.unknown_artist) }, item.album)
        is Album -> joined(item.artist, item.year.takeIf { it > 0 }?.toString())
        is Artist -> joined(item.albums.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.albums_count, it, it) }, songs(item.songs))
        is Genre -> songs(item.songs).orEmpty()
        is Playlist -> songs(item.songs).orEmpty()
    }
}

@Composable
fun title(item: Item): String = title(LocalContext.current, item)

@Composable
fun subtitle(item: Item): String = subtitle(LocalContext.current, item)

/** `3:07`, or `1:02:03`. */
fun clock(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60) else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

val Shelf.About.title: Int
    @StringRes get() = when (this) {
        Shelf.About.PlayedLately -> R.string.shelf_played_lately
        Shelf.About.MostPlayedAlbums -> R.string.shelf_most_albums
        Shelf.About.MostPlayedArtists -> R.string.shelf_most_artists
        Shelf.About.MostPlayedGenres -> R.string.shelf_most_genres
        Shelf.About.AddedLately -> R.string.shelf_added
        Shelf.About.RandomAlbums -> R.string.shelf_random_albums
        Shelf.About.RandomArtists -> R.string.shelf_random_artists
        Shelf.About.RandomGenres -> R.string.shelf_random_genres
        Shelf.About.RandomSongs -> R.string.shelf_random_songs
    }

val Sort.title: Int
    @StringRes get() = when (this) {
        Sort.Name -> R.string.sort_name
        Sort.Artist -> R.string.sort_artist
        Sort.Year -> R.string.sort_year
        Sort.Added -> R.string.sort_added
        Sort.Plays -> R.string.sort_plays
    }

/** What to tell when something failed. */
fun reason(context: Context, e: Throwable): String = context.getString(
    when (e) {
        is ServerException -> when (e.why) {
            ServerException.Why.Login -> R.string.wrong_login
            ServerException.Why.Gone -> R.string.wrong_gone
            ServerException.Why.NoServer -> R.string.wrong_no_server
            ServerException.Why.Other -> R.string.wrong_server
        }
        is Jellyfin.Refused -> R.string.wrong_login
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException -> R.string.wrong_unreachable
        is javax.net.ssl.SSLException -> R.string.wrong_insecure
        else -> R.string.wrong_cut
    }
)
