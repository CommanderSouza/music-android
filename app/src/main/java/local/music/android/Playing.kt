// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.content.ComponentName
import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import local.music.core.Song
import java.util.concurrent.ExecutionException

/** What the player does right now, as the screens show it. */
data class Now(
    val song: Song? = null,
    val playing: Boolean = false,
    /** It waits for the network. */
    val waiting: Boolean = false,
    val duration: Long = 0,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val speed: Float = 1f,
    val pitch: Float = 1f,
)

/** A song in the queue; [place] is where the player has it, whatever the order it plays in. */
data class Queued(val place: Int, val song: Song)

/** The screens' hand on the player, which itself lives in [PlaybackService]. */
@OptIn(UnstableApi::class)
class Playing(private val context: Context) {
    var now by mutableStateOf(Now())

    /** In the order in which it plays, and where in it the player is. */
    var queue by mutableStateOf<List<Queued>>(emptyList())
    var at by mutableStateOf(-1)

    private var connecting: ListenableFuture<MediaController>? = null
    private var player: MediaController? = null
    private val waiting = mutableListOf<(MediaController) -> Unit>()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = look(player, events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED))
    }

    fun connect() {
        if (connecting != null) return
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        connecting = future
        future.addListener({
            if (connecting !== future) return@addListener
            val new = try {
                future.get()
            } catch (_: ExecutionException) {
                connecting = null
                return@addListener
            }
            player = new
            new.addListener(listener)
            look(new, true)
            waiting.toList().also { waiting.clear() }.forEach { it(new) }
        }, context.mainExecutor)
    }

    fun disconnect() {
        player?.removeListener(listener)
        player = null
        connecting?.let(MediaController::releaseFuture)
        connecting = null
    }

    private fun look(player: Player, queueToo: Boolean) {
        val song = player.currentMediaItem?.let { Library.known(it.mediaId) }
        now = Now(
            song, player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE, player.playWhenReady && player.playbackState == Player.STATE_BUFFERING,
            player.duration.takeIf { it != C.TIME_UNSET } ?: song?.duration ?: 0, player.shuffleModeEnabled, player.repeatMode, player.playbackParameters.speed, player.playbackParameters.pitch,
        )
        if (queueToo) {
            val timeline = player.currentTimeline
            val order = mutableListOf<Int>()
            var index = timeline.getFirstWindowIndex(player.shuffleModeEnabled)
            while (index != C.INDEX_UNSET && order.size < timeline.windowCount) {
                order += index
                index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            }
            queue = order.mapNotNull { place -> Library.known(player.getMediaItemAt(place).mediaId)?.let { Queued(place, it) } }
            at = queue.indexOfFirst { it.place == player.currentMediaItemIndex }
        }
    }

    /** A heart may have changed. */
    fun lookAgain() {
        now = now.copy(song = now.song?.let { Library.known(it.key.toString()) ?: it })
        queue = queue.map { it.copy(song = Library.known(it.song.key.toString()) ?: it.song) }
    }

    val position: Long get() = player?.currentPosition ?: 0

    private fun use(what: (MediaController) -> Unit) {
        val here = player
        if (here != null) what(here) else {
            waiting += what
            connect()
        }
    }

    /** Plays [songs] from the one at [start]; mixed when [shuffle] is true, and as before when it is null. */
    fun play(songs: List<Song>, start: Int = 0, shuffle: Boolean? = null) {
        if (songs.isEmpty()) return
        Library.remember(songs)
        use { player ->
            if (shuffle != null) player.shuffleModeEnabled = shuffle
            player.setMediaItems(songs.map { it.toMediaItem(context) }, start, 0)
            player.prepare()
            player.play()
        }
    }

    fun shuffle(songs: List<Song>) {
        if (songs.isNotEmpty()) play(songs, songs.indices.random(), true)
    }

    fun toggle() = use { if (Util.shouldShowPlayButton(it)) Util.handlePlayButtonAction(it) else it.pause() }
    fun next() = use { it.seekToNext() }
    fun previous() = use { it.seekToPrevious() }
    fun seek(to: Long) = use { it.seekTo(to) }
    fun shuffle(on: Boolean) = use { it.shuffleModeEnabled = on }
    fun repeat() = use { it.repeatMode = PlaybackService.nextRepeat(it.repeatMode) }
    fun speed(speed: Float, pitch: Float) = use { it.playbackParameters = PlaybackParameters(speed, pitch) }

    /** Puts [songs] right behind the one that plays, or at the end; starts when there was nothing. */
    fun add(songs: List<Song>, next: Boolean) {
        if (songs.isEmpty()) return
        Library.remember(songs)
        use { player ->
            val items = songs.map { it.toMediaItem(context) }
            val empty = player.mediaItemCount == 0
            if (next && !empty) player.addMediaItems(player.currentMediaItemIndex + 1, items) else player.addMediaItems(items)
            if (empty) {
                player.prepare()
                player.play()
            }
        }
    }

    fun jump(queued: Queued) = use {
        it.seekToDefaultPosition(queued.place)
        it.prepare()
        it.play()
    }

    fun remove(queued: Queued) = use { it.removeMediaItem(queued.place) }
    fun move(from: Int, to: Int) = use { it.moveMediaItem(from, to) }
    fun clear() = use { it.clearMediaItems() }
}
