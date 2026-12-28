// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A song on the phone as it is written down, with enough to find it again (see [Catalogue.find]). */
@Serializable
data class Ref(val id: String, val path: String, val title: String) {
    /** What stays the same when Android numbers its songs anew. */
    val lasting get() = path.ifEmpty { id }
}

val Song.ref get() = Ref(id, path, title)

@Serializable
data class SavedPlaylist(val id: String, val name: String, val songs: List<Ref> = emptyList())

@Serializable
data class Plays(val count: Int = 0, val last: Long = 0)

/** A server with music on it. [secret] is the password, encrypted with a key of the phone. */
@Serializable
data class Server(
    val id: String, val name: String, val type: Type, val url: String, val user: String, val secret: String,
    /** Subsonic only: sends the password itself, for servers that keep it where they cannot read it. */
    val plain: Boolean = false,
) {
    enum class Type { Subsonic, Jellyfin }
}

@Serializable
data class Settings(
    /** Lets the sound chip play on its own, which saves battery. */
    val offload: Boolean = true,
    val float: Boolean = false,
    val skipSilence: Boolean = false,
    val stopWithApp: Boolean = false,
    val fullscreen: Boolean = false,
    val bars: Boolean = false,
    /** How each list is sorted. */
    val songs: Order = Order(),
    val albums: Order = Order(),
    val artists: Order = Order(),
    val genres: Order = Order(),
    /** Whose music is shown: [PHONE] or the id of a [Server]. */
    val source: String = PHONE,
)

const val PHONE = "phone"

/** All that the app itself knows; the songs are Android's or the server's. */
@Serializable
data class Saved(
    val playlists: List<SavedPlaylist> = emptyList(),
    val favorites: List<Ref> = emptyList(),
    /** How often each song on the phone was listened to, by [Ref.lasting]. */
    val plays: Map<String, Plays> = emptyMap(),
    val servers: List<Server> = emptyList(),
    val settings: Settings = Settings(),
) {
    fun toText(): String = json.encodeToString(serializer(), this)

    fun played(song: Song, at: Long): Saved {
        val before = plays[song.ref.lasting] ?: Plays()
        return copy(plays = plays + (song.ref.lasting to Plays(before.count + 1, at)))
    }

    fun isFavorite(song: Song) = favorites.any { it.isSame(song) }

    fun withFavorite(song: Song, on: Boolean): Saved {
        val others = favorites.filterNot { it.isSame(song) }
        return copy(favorites = if (on) others + song.ref else others)
    }

    fun change(playlist: String, how: (List<Ref>) -> List<Ref>) = copy(playlists = playlists.map { if (it.id == playlist) it.copy(songs = how(it.songs)) else it })

    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        /** @throws kotlinx.serialization.SerializationException when the text is damaged */
        fun fromText(text: String): Saved = json.decodeFromString(serializer(), text)
    }
}

private fun Ref.isSame(song: Song) = if (path.isEmpty()) id == song.id else path == song.path

/** What was playing, to go on with after the app was closed. */
@Serializable
data class SavedQueue(val songs: List<Song> = emptyList(), val index: Int = 0, val position: Long = 0) {
    fun toText(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        fun fromText(text: String): SavedQueue = json.decodeFromString(serializer(), text)
    }
}

/** The list with what is at [from] moved to [to]. */
fun <T> List<T>.moved(from: Int, to: Int): List<T> = if (from !in indices || to !in indices) this else toMutableList().apply { add(to, removeAt(from)) }
