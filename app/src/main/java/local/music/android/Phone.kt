// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.MediaStore.Audio.AudioColumns
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import local.music.core.PHONE
import local.music.core.Song

/** The songs on the phone, as Android lists them. */
internal object Phone {
    const val PERMISSION = Manifest.permission.READ_MEDIA_AUDIO
    private val all: Uri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private val albums: Uri = MediaStore.Audio.Albums.getContentUri(MediaStore.VOLUME_EXTERNAL)

    fun allowed(context: Context) = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun uri(id: String): Uri = ContentUris.withAppendedId(all, id.toLongOrNull() ?: -1)
    fun album(id: String): Uri = ContentUris.withAppendedId(albums, id.toLongOrNull() ?: -1)

    /** Emits whenever Android says that files came, went or changed. */
    fun changes(context: Context): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        context.contentResolver.registerContentObserver(all, true, observer)
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.conflate()

    private val columns = arrayOf(
        AudioColumns._ID, AudioColumns.TITLE, AudioColumns.ARTIST, AudioColumns.ARTIST_ID, AudioColumns.ALBUM, AudioColumns.ALBUM_ID, AudioColumns.ALBUM_ARTIST,
        AudioColumns.GENRE, AudioColumns.GENRE_ID, AudioColumns.TRACK, AudioColumns.YEAR, AudioColumns.DURATION, AudioColumns.MIME_TYPE, AudioColumns.BITRATE,
        AudioColumns.SIZE, AudioColumns.DATA, AudioColumns.DATE_ADDED, AudioColumns.DISC_NUMBER, AudioColumns.CD_TRACK_NUMBER,
    )

    /** Reads the whole list. Ringtones, alarms and recordings are no music. */
    fun read(context: Context): List<Song> {
        val wanted = "${AudioColumns.IS_MUSIC} != 0 OR ${AudioColumns.IS_PODCAST} != 0 OR ${AudioColumns.IS_AUDIOBOOK} != 0"
        val songs = mutableListOf<Song>()
        context.contentResolver.query(all, columns, wanted, null, null)?.use { rows ->
            val at = columns.associateWith(rows::getColumnIndexOrThrow)
            fun text(column: String) = rows.getString(at.getValue(column))?.trim().orEmpty().takeIf { it != MediaStore.UNKNOWN_STRING }.orEmpty()
            fun number(column: String) = rows.getLong(at.getValue(column))
            fun id(column: String) = number(column).let { if (it <= 0) "" else it.toString() }
            while (rows.moveToNext()) {
                val album = id(AudioColumns.ALBUM_ID)
                val track = number(AudioColumns.TRACK).toInt()
                val path = text(AudioColumns.DATA)
                songs += Song(
                    PHONE, number(AudioColumns._ID).toString(), text(AudioColumns.TITLE).ifEmpty { path.substringAfterLast('/').substringBeforeLast('.') },
                    text(AudioColumns.ARTIST), id(AudioColumns.ARTIST_ID), text(AudioColumns.ALBUM), album, text(AudioColumns.ALBUM_ARTIST), text(AudioColumns.GENRE),
                    if (text(AudioColumns.GENRE).isEmpty()) "" else id(AudioColumns.GENRE_ID),
                    // `1/2` in the file; the old way puts the disc into the thousands of the track
                    leading(text(AudioColumns.DISC_NUMBER)) ?: (track / 1000), leading(text(AudioColumns.CD_TRACK_NUMBER)) ?: (track % 1000),
                    number(AudioColumns.YEAR).toInt(), number(AudioColumns.DURATION), text(AudioColumns.MIME_TYPE), number(AudioColumns.BITRATE).toInt(), number(AudioColumns.SIZE),
                    path, number(AudioColumns.DATE_ADDED) * 1000, album,
                )
            }
        }
        return songs
    }

    private fun leading(text: String): Int? = text.takeWhile { it.isDigit() }.toIntOrNull()?.takeIf { it in 1..999 }
}
