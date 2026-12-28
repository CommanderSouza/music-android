// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import local.music.core.Cover
import local.music.core.PHONE
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** The pictures of albums, artists and playlists. Those of servers stay on the phone for a while, 64 MB of them at most. */
internal object Covers {
    private val kept = object : LruCache<String, Bitmap>(32 shl 20) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** What has no picture need not be asked for again and again; until the app is closed. */
    private val none = LruCache<String, Boolean>(4000)
    private val few = Semaphore(6)

    /**
     * An address that only this app understands, for the player to carry around. The real one of a server's picture holds the
     * login, and other apps get to see what the player says about a song.
     */
    fun uri(cover: Cover): Uri = Uri.Builder().scheme(SCHEME).authority("cover").appendPath(cover.source).appendPath(cover.id).build()
    fun cover(uri: Uri): Cover? = if (uri.scheme == SCHEME && uri.authority == "cover" && uri.pathSegments.size == 2) Cover(uri.pathSegments[0], uri.pathSegments[1]) else null

    private fun name(cover: Cover, size: Int) = "${cover.source}/${cover.id}@$size"
    fun cached(cover: Cover, size: Int): Bitmap? = kept[name(cover, size)]

    /** The picture, about [size] pixels wide, or null when there is none. */
    suspend fun load(context: Context, cover: Cover, size: Int): Bitmap? {
        val name = name(cover, size)
        kept[name]?.let { return it }
        if (none[name] == true) return null
        return few.withPermit {
            kept[name] ?: withContext(Dispatchers.IO) {
                try {
                    val bitmap = if (cover.source == PHONE) context.contentResolver.loadThumbnail(Phone.album(cover.id), Size(size, size), null) else remote(context, cover, size)
                    if (bitmap == null) none.put(name, true) else kept.put(name, bitmap)
                    bitmap
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    if (cover.source == PHONE) none.put(name, true)
                    null
                }
            }
        }
    }

    private suspend fun remote(context: Context, cover: Cover, size: Int): Bitmap? {
        val folder = File(context.cacheDir, "covers/${cover.source}")
        val file = File(folder, MessageDigest.getInstance("SHA-256").digest("${cover.id}@$size".toByteArray()).joinToString("") { "%02x".format(it) })
        if (file.length() > 0) decode(file.readBytes(), size)?.let {
            file.setLastModified(System.currentTimeMillis())
            return it
        }
        val bytes = Http.get(Library.remote(cover.source).picture(cover.id, size), 12L shl 20)
        val bitmap = decode(bytes, size) ?: return null
        folder.mkdirs()
        val part = File.createTempFile("part", null, folder)
        part.writeBytes(bytes)
        if (!part.renameTo(file)) part.delete()
        trim(File(context.cacheDir, "covers"))
        return bitmap
    }

    fun decode(bytes: ByteArray, size: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private var sinceTrim = 0

    @Synchronized
    private fun trim(folder: File) {
        if (sinceTrim++ % 50 != 0) return
        val files = folder.walkTopDown().filter { it.isFile }.sortedByDescending { it.lastModified() }.toList()
        var sum = 0L
        for (file in files) {
            sum += file.length()
            if (sum > 64L shl 20) file.delete()
        }
    }

    /** For the tests, which have no files to take pictures from. */
    internal fun keep(cover: Cover, size: Int, bitmap: Bitmap) {
        kept.put(name(cover, size), bitmap)
    }

    /** Files have changed, and their pictures may have, too. */
    fun again() {
        kept.evictAll()
        none.evictAll()
    }

    fun forget(context: Context, source: String) {
        again()
        File(context.cacheDir, "covers/$source").deleteRecursively()
    }

    const val SCHEME = "music"
}
