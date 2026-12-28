// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import local.escale.integration.EscaleProvider
import local.music.core.Found
import local.music.core.Item
import local.music.core.Key
import local.music.core.Kind
import local.music.core.PHONE
import local.music.core.Song

/**
 * The library for Escale: `search` (the words in arg) with a `limit` for each kind of thing, and `cover` (a key in arg) with a `size`.
 * It is only the music on the phone: what somebody types into a launcher goes to no server.
 */
class ShareWithEscale : EscaleProvider() {
    override fun answer(context: Context, method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
        "search" -> runBlocking {
            withContext(Dispatchers.Main) { Library.init(context) }
            val here = Library.phoneNow()
            val limit = (extras?.getInt("limit", 5) ?: 5).coerceIn(1, 50)
            found(context, if (here == null) null else Library.search(PHONE, arg.orEmpty()), limit)
        }
        "cover" -> runBlocking {
            withContext(Dispatchers.Main) { Library.init(context) }
            val item = arg?.let(Key::parse)?.let { item(it) }
            Bundle().apply { putBoolean("ready", true); putParcelable("cover", item?.cover?.let { Covers.load(context, it, (extras?.getInt("size", 256) ?: 256).coerceIn(32, 1024)) }) }
        }
        else -> null
    }

    private suspend fun item(key: Key): Item? {
        if (key.source != PHONE) return null
        val here = Library.phoneNow() ?: return null
        return here.song(key.id).takeIf { key.kind == Kind.Song } ?: here.albums.takeIf { key.kind == Kind.Album }?.firstOrNull { it.id == key.id }
            ?: here.artists.takeIf { key.kind == Kind.Artist }?.firstOrNull { it.id == key.id } ?: Library.playlists(PHONE).takeIf { key.kind == Kind.Playlist }?.firstOrNull { it.id == key.id }
    }

    companion object {
        /** `ready` is false when Music has to be opened first, to be let at the files. */
        fun found(context: Context, found: Found?, limit: Int) = Bundle().apply {
            putBoolean("ready", found != null)
            // What one looks for by name comes first, then the songs
            val items = found?.run { artists.take(limit) + albums.take(limit) + playlists.take(limit) + songs.take(limit) }.orEmpty()
            putStringArray("ids", Array(items.size) { items[it].key.toString() })
            putIntArray("kinds", IntArray(items.size) { items[it].kind.ordinal })
            putStringArray("titles", Array(items.size) { title(context, items[it]) })
            putStringArray("details", Array(items.size) { subtitle(context, items[it]) })
            putStringArray("paths", Array(items.size) { (items[it] as? Song)?.path.orEmpty() })
            putBooleanArray("covers", BooleanArray(items.size) { items[it].cover != null })
        }
    }
}
