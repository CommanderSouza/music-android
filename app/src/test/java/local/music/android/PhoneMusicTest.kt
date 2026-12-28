// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.provider.MediaStore.Audio.AudioColumns
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import local.music.core.Key
import local.music.core.Kind
import local.music.core.PHONE
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** From Android's list of files to what Escale finds, and the queue of the real player. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class PhoneMusicTest {
    private val app = RuntimeEnvironment.getApplication()

    /** Android's list, with only what the test needs in each row. */
    class Files : ContentProvider() {
        override fun query(uri: Uri, columns: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor = MatrixCursor(columns!!).apply {
            for (row in rows) addRow(columns.map { row[it] })
        }
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        Robolectric.buildContentProvider(Files::class.java).create(ProviderInfo().apply { authority = "media" })
        Library.init(app)
        Library.refresh()
        wait { Library.phone.value?.songs?.size == rows.size }
    }

    /** Lets the main thread work until [done]. */
    private fun wait(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < until) { "It took too long" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> soon(what: suspend () -> T): T {
        val answer = CoroutineScope(Dispatchers.Default).async { what() }
        wait { answer.isCompleted }
        return answer.getCompleted()
    }

    @Test
    fun `Android's rows become songs`() {
        val song = Library.phone.value!!.song("11")!!
        assertEquals("Água Viva", song.title)
        assertEquals("Nara", song.artist)
        assertEquals(2, song.track)
        assertEquals(1, song.disc)
        assertEquals("", Library.phone.value!!.song("12")!!.artist, "Android's word for an unknown artist is no name")
        assertEquals("take 3", Library.phone.value!!.song("13")!!.title, "without a title, the name of the file")
    }

    @Test
    fun `Escale finds music without its accents`() {
        val found = soon { Library.search(PHONE, "agua") }
        val answer = ShareWithEscale.found(app, found, 5)
        assertTrue(answer.getBoolean("ready"))
        assertContentEquals(arrayOf("phone/album/5", "phone/song/11"), answer.getStringArray("ids"))
        assertContentEquals(intArrayOf(Kind.Album.ordinal, Kind.Song.ordinal), answer.getIntArray("kinds"))
        assertContentEquals(arrayOf("Água", "Água Viva"), answer.getStringArray("titles"))
        assertContentEquals(arrayOf("", "/storage/emulated/0/Music/a.flac"), answer.getStringArray("paths"))
        assertEquals(2, answer.getStringArray("details")!!.size)
        assertEquals(2, answer.getBooleanArray("covers")!!.size)
        assertFalse(ShareWithEscale.found(app, null, 5).getBoolean("ready"), "without the permission Music has to be opened first")
    }

    @Test
    fun `nobody but Escale is answered`() {
        val provider = Robolectric.buildContentProvider(ShareWithEscale::class.java).create(ProviderInfo().apply { authority = "${app.packageName}.escale" }).get()
        assertFailsWith<SecurityException> { provider.call("search", "agua", Bundle()) }
    }

    /** The places of the queue in the order in which the player goes through them. */
    private fun Player.order(): List<Int> = generateSequence(currentTimeline.getFirstWindowIndex(shuffleModeEnabled).takeIf { it != C.INDEX_UNSET }) {
        currentTimeline.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, shuffleModeEnabled).takeIf { next -> next != C.INDEX_UNSET }
    }.take(100).toList()

    @Test
    fun `the app starts, and opens what Escale asks for`() {
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, PlaybackService::class.java), service.get().onBind(Intent(MediaSessionService.SERVICE_INTERFACE)))
        val ask = Intent(app, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN).putExtra(MainActivity.EXTRA_ID, "phone/album/6")
        val activity = Robolectric.buildActivity(MainActivity::class.java, ask).setup()
        fun texts(node: SemanticsNode): List<String> = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::texts)
        fun shown(view: View): List<String> = if (view is RootForTest) texts(view.semanticsOwner.unmergedRootSemanticsNode) else if (view is ViewGroup) (0 until view.childCount).flatMap { shown(view.getChildAt(it)) } else emptyList()
        wait { "Terra" in shown(activity.get().window.decorView) }
        // And plays what it says, through the same door as every other controller
        activity.newIntent(Intent(app, MainActivity::class.java).setAction(MainActivity.ACTION_PLAY).putExtra(MainActivity.EXTRA_ID, "phone/album/6"))
        val player = service.get().player
        wait { player.mediaItemCount == 2 && player.playWhenReady }
        assertEquals("phone/song/12", player.currentMediaItem!!.mediaId)
        wait { "Queue" in shown(activity.get().window.decorView) }
        activity.pause().stop().destroy()
        service.destroy()
    }

    @Test
    fun `a shuffled queue starts with the chosen song and leaves none out`() {
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val player = service.get().player
        val songs = (1..30).map { Library.phone.value!!.song("11")!!.copy(id = "$it") }
        Library.remember(songs)
        repeat(5) { round ->
            player.shuffleModeEnabled = true
            player.setMediaItems(songs.map { it.toMediaItem(app) }, 17, 0)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(17, player.currentMediaItemIndex)
            assertEquals(17, player.order().first(), "round $round")
            assertEquals((0 until 30).toList(), player.order().sorted())
        }
        // What is meant to be next is next, mixed or not
        player.addMediaItem(18, songs[0].copy(id = "99").toMediaItem(app))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(17, 18), player.order().take(2))
        assertEquals((0 until 31).toList(), player.order().sorted())
        player.removeMediaItem(3)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(16, 17), player.order().take(2))
        assertEquals((0 until 30).toList(), player.order().sorted())
        // Switched on in the middle, it goes on from the song that plays
        player.shuffleModeEnabled = false
        player.seekToDefaultPosition(9)
        player.shuffleModeEnabled = true
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(9, player.order().first())
        service.destroy()
    }

    @Test
    fun `the queue is back after a restart`() {
        val first = Robolectric.buildService(PlaybackService::class.java).create()
        shadowOf(Looper.getMainLooper()).idle()
        val songs = Library.phone.value!!.songs
        first.get().player.setMediaItems(songs.map { it.toMediaItem(app) }, 1, 42_000)
        first.get().player.repeatMode = Player.REPEAT_MODE_ALL
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        wait { java.io.File(app.filesDir, "queue.json").exists() }
        first.destroy()
        val second = Robolectric.buildService(PlaybackService::class.java).create()
        val player = second.get().player
        wait { player.mediaItemCount == songs.size }
        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(42_000, player.currentPosition)
        assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
        assertFalse(player.playWhenReady, "it waits to be asked")
        assertNotNull(Key.parse(player.currentMediaItem!!.mediaId))
        second.destroy()
    }

    private companion object {
        fun row(id: Int, title: String?, artist: String, album: String, albumId: Int, track: Int, path: String) = mapOf<String, Any?>(
            AudioColumns._ID to id, AudioColumns.TITLE to title, AudioColumns.ARTIST to artist, AudioColumns.ARTIST_ID to 3, AudioColumns.ALBUM to album, AudioColumns.ALBUM_ID to albumId,
            AudioColumns.TRACK to track, AudioColumns.YEAR to 1999, AudioColumns.DURATION to 200_000, AudioColumns.MIME_TYPE to "audio/flac", AudioColumns.SIZE to 1000, AudioColumns.DATA to path,
        )

        val rows = listOf(
            row(11, "Água Viva", "Nara", "Água", 5, 1002, "/storage/emulated/0/Music/a.flac"),
            row(12, "Terra", "<unknown>", "Chão", 6, 1, "/storage/emulated/0/Music/b.flac"),
            row(13, null, "Nara", "Chão", 6, 2, "/storage/emulated/0/Music/take 3.flac"),
        )
    }
}
