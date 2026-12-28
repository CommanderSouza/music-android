// SPDX-License-Identifier: GPL-3.0-or-later
// The way the pieces of Media3 go together here was learned from LineageOS's Twelve (Apache-2.0).
package local.music.android

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Rating
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import local.music.core.Listened
import local.music.core.Mixed
import local.music.core.SavedQueue
import local.music.core.Settings
import local.music.core.Song
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.random.Random

/** Plays, also while the app is closed, and lets the launcher, the lock screen, headphones and cars control it. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal lateinit var player: ExoPlayer
        private set
    private lateinit var session: MediaLibrarySession
    private val tree by lazy { Tree(this) }
    private val queueFile by lazy { AtomicFile(File(filesDir, "queue.json")) }

    override fun onCreate() {
        super.onCreate()
        Library.init(this)
        val settings = Library.settings
        val sources = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(Http.client).setUserAgent(Http.AGENT)), ::address)
        player = ExoPlayer.Builder(this, Sound.Renderers(this, Library.float)).setAudioAttributes(Sound.ATTRIBUTES, true).setHandleAudioBecomingNoisy(true)
            .setMediaSourceFactory(DefaultMediaSourceFactory(sources)).setWakeMode(C.WAKE_MODE_NETWORK).build()
        player.setShuffleOrder(QueueOrder(IntArray(0)))
        apply(settings)
        session = MediaLibrarySession.Builder(this, player, Callback()).setBitmapLoader(CacheBitmapLoader(Pictures()))
            .setSessionActivity(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_PLAYER), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setMediaButtonPreferences(buttons()).build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.sym_music_note) })
        player.addListener(listener)
        player.addAnalyticsListener(sound)
        scope.launch { Library.settingsFlow.collect(::apply) }
        scope.launch { Library.hearts.collect { hearts() } }
        scope.launch { Library.changed.collect { hearts() } }
        scope.launch { restore() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        keepPlace()
        if (Library.settings.stopWithApp || !isPlaybackOngoing) pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        keepPlace()
        effects(false)
        scope.cancel()
        session.release()
        player.release()
        Sound.session.value = 0
        Sound.format.value = null
        Sound.output.value = null
        super.onDestroy()
    }

    // --- How it sounds

    private fun apply(settings: Settings) {
        player.skipSilenceEnabled = settings.skipSilence
        offload()
    }

    /** The sound chip can only play a song as it is. What changes the sound, or looks at it, needs the processor. */
    private fun offload() {
        val settings = Library.settings
        val on = settings.offload && !settings.skipSilence && !settings.bars && !Library.float && player.playbackParameters.let { it.speed == 1f && it.pitch == 1f }
        val mode = if (on) AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED else AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        if (player.trackSelectionParameters.audioOffloadPreferences.audioOffloadMode == mode) return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setAudioOffloadPreferences(AudioOffloadPreferences.Builder().setAudioOffloadMode(mode).build()).build()
    }

    /** Finds out where a server keeps a song, on the player's own thread. */
    private fun address(spec: DataSpec): DataSpec {
        val uri = spec.uri
        if (uri.scheme != Covers.SCHEME) return spec
        val (source, id) = uri.pathSegments
        val question = runBlocking { Library.remote(source).stream(id) }
        return spec.buildUpon().setUri(Uri.parse(question.url)).setHttpRequestHeaders(spec.httpRequestHeaders + question.headers).build()
    }

    private val sound = object : AnalyticsListener {
        override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
            Sound.format.value = format
        }

        override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            Sound.output.value = Sound.Output(audioTrackConfig.encoding, audioTrackConfig.sampleRate, Integer.bitCount(audioTrackConfig.channelConfig), audioTrackConfig.offload)
        }

        override fun onAudioSessionIdChanged(eventTime: AnalyticsListener.EventTime, audioSessionId: Int) {
            effects(false)
            Sound.session.value = audioSessionId
            effects(true)
        }
    }

    /** Tells equalizers that there is something to work on. */
    private fun effects(open: Boolean) {
        val id = Sound.session.value
        if (id == 0) return
        sendBroadcast(
            Intent(if (open) AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION else AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, id).putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        )
    }

    // --- What happens while playing

    private val listened = Listened(SystemClock::elapsedRealtime)
    private var began = 0L
    private var counting: Job? = null
    private var saving: Job? = null
    private var failures = 0

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                listened.start(player.mediaMetadata.durationMs ?: 0)
                began = System.currentTimeMillis()
            }
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)) {
                listened.playing(player.isPlaying)
                count()
            }
            if (events.containsAny(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED)) session.setMediaButtonPreferences(buttons())
            if (events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) offload()
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)) keepPlace()
        }

        override fun onPlayerError(error: PlaybackException) {
            Sound.failed.tryEmit(player.mediaMetadata.title?.toString().orEmpty())
            // One broken file does not end the music. Without a network the next song would not play either.
            val network = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            if (network || ++failures > 5 || !player.hasNextMediaItem()) return
            player.seekToNextMediaItem()
            player.prepare()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) failures = 0
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
            val order = player.shuffleOrder as? QueueOrder
            // A new queue starts its mixture with the song it was started at, or some would be left out
            if (order != null && order.fresh && !timeline.isEmpty) mix()
            keepQueue()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (shuffleModeEnabled) mix()
        }
    }

    private fun mix() = player.setShuffleOrder(QueueOrder(Mixed.start(player.mediaItemCount, player.currentMediaItemIndex, Random)))

    private fun count() {
        counting?.cancel()
        val left = listened.left() ?: return
        val song = player.currentMediaItem?.mediaId ?: return
        counting = scope.launch {
            delay(left)
            listened.count()
            Library.song(song)?.let { Library.listened(it, began) }
        }
    }

    /** The order of a shuffled queue; see [Mixed]. */
    private inner class QueueOrder(private val order: IntArray, val fresh: Boolean = false) : ShuffleOrder {
        private val places = IntArray(order.size).also { order.forEachIndexed { i, at -> it[at] = i } }
        override fun getLength() = order.size
        override fun getNextIndex(index: Int) = order.getOrElse(places[index] + 1) { C.INDEX_UNSET }
        override fun getPreviousIndex(index: Int) = order.getOrElse(places[index] - 1) { C.INDEX_UNSET }
        override fun getLastIndex() = order.lastOrNull() ?: C.INDEX_UNSET
        override fun getFirstIndex() = order.firstOrNull() ?: C.INDEX_UNSET

        override fun cloneAndInsert(insertionIndex: Int, insertionCount: Int): ShuffleOrder =
            if (order.isEmpty()) QueueOrder(Mixed.start(insertionCount, -1, Random), fresh = true)
            else QueueOrder(Mixed.insert(order, insertionIndex, insertionCount, player.currentMediaItemIndex, Random), fresh)

        override fun cloneAndRemove(indexFrom: Int, indexToExclusive: Int): ShuffleOrder = QueueOrder(Mixed.remove(order, indexFrom, indexToExclusive), fresh)
        override fun cloneAndClear(): ShuffleOrder = QueueOrder(IntArray(0), fresh = true)
    }

    // --- The queue after a restart

    private val writing = Dispatchers.IO.limitedParallelism(1)
    private val place by lazy { getSharedPreferences("place", Context.MODE_PRIVATE) }

    /** Whether what was kept is back in the player; before that, nothing may be written over it. */
    private var restored = false

    private suspend fun kept(): SavedQueue {
        val queue = withContext(writing) {
            try {
                SavedQueue.fromText(queueFile.readFully().decodeToString())
            } catch (_: FileNotFoundException) {
                SavedQueue()
            } catch (e: Exception) {
                if (e !is IOException && e !is IllegalArgumentException) throw e
                Log.w("PlaybackService", "The last queue cannot be read", e)
                SavedQueue()
            }
        }
        val index = place.getInt("index", 0)
        return if (index in queue.songs.indices) queue.copy(index = index, position = place.getLong("position", 0)) else queue
    }

    private suspend fun restore() {
        val queue = kept()
        if (player.mediaItemCount == 0 && queue.songs.isNotEmpty()) {
            Library.remember(queue.songs)
            player.repeatMode = place.getInt("repeat", Player.REPEAT_MODE_OFF)
            player.shuffleModeEnabled = place.getBoolean("shuffle", false)
            player.setMediaItems(queue.songs.map { it.toMediaItem(this) }, queue.index, queue.position)
        }
        restored = true
    }

    private fun keepQueue() {
        if (!restored && player.mediaItemCount == 0) return
        saving?.cancel()
        saving = scope.launch {
            delay(1000)
            val songs = (0 until player.mediaItemCount).mapNotNull { Library.known(player.getMediaItemAt(it).mediaId) }
            val index = player.currentMediaItemIndex
            withContext(writing) {
                val out = queueFile.startWrite()
                try {
                    out.write(SavedQueue(songs, index).toText().toByteArray())
                    queueFile.finishWrite(out)
                } catch (e: IOException) {
                    queueFile.failWrite(out)
                }
            }
        }
        keepPlace()
    }

    private fun keepPlace() {
        if (player.mediaItemCount == 0) return
        place.edit().putInt("index", player.currentMediaItemIndex).putLong("position", player.currentPosition).putInt("repeat", player.repeatMode).putBoolean("shuffle", player.shuffleModeEnabled).apply()
    }

    // --- Hearts

    /** Brings the hearts of what is in the queue up to date. Only the song that plays is looked at by others. */
    private fun hearts() {
        val item = player.currentMediaItem ?: return
        val song = Library.known(item.mediaId) ?: return
        if ((item.mediaMetadata.userRating as? HeartRating)?.isHeart == song.favorite) return
        val metadata: MediaMetadata = item.mediaMetadata.buildUpon().setUserRating(HeartRating(song.favorite)).build()
        player.replaceMediaItem(player.currentMediaItemIndex, item.buildUpon().setMediaMetadata(metadata).build())
        session.setMediaButtonPreferences(buttons())
    }

    private fun buttons(): List<CommandButton> {
        val heart = player.currentMediaItem?.let { Library.known(it.mediaId)?.favorite } == true
        fun button(icon: Int, picture: Int, name: Int, command: String) =
            CommandButton.Builder(icon).setCustomIconResId(picture).setDisplayName(getString(name)).setSessionCommand(SessionCommand(command, Bundle.EMPTY)).build()
        return listOf(
            if (heart) button(CommandButton.ICON_HEART_FILLED, R.drawable.sym_favorite_fill1, R.string.favorite_remove, HEART) else button(CommandButton.ICON_HEART_UNFILLED, R.drawable.sym_favorite, R.string.favorite_add, HEART),
            if (player.shuffleModeEnabled) button(CommandButton.ICON_SHUFFLE_ON, R.drawable.sym_shuffle_on, R.string.shuffle_off, SHUFFLE) else button(CommandButton.ICON_SHUFFLE_OFF, R.drawable.sym_shuffle, R.string.shuffle_on, SHUFFLE),
            when (player.repeatMode) {
                Player.REPEAT_MODE_ALL -> button(CommandButton.ICON_REPEAT_ALL, R.drawable.sym_repeat_on, R.string.repeat_one, REPEAT)
                Player.REPEAT_MODE_ONE -> button(CommandButton.ICON_REPEAT_ONE, R.drawable.sym_repeat_one_on, R.string.repeat_off, REPEAT)
                else -> button(CommandButton.ICON_REPEAT_OFF, R.drawable.sym_repeat, R.string.repeat_all, REPEAT)
            },
        )
    }

    private inner class Callback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            .setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().apply { for (command in listOf(HEART, SHUFFLE, REPEAT)) add(SessionCommand(command, Bundle.EMPTY)) }.build()
            ).build()

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                HEART -> player.currentMediaItem?.let { Library.known(it.mediaId) }?.let { Library.favorite(it, !it.favorite) }
                SHUFFLE -> player.shuffleModeEnabled = !player.shuffleModeEnabled
                REPEAT -> player.repeatMode = nextRepeat(player.repeatMode)
                else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onSetRating(session: MediaSession, controller: MediaSession.ControllerInfo, mediaId: String, rating: Rating): ListenableFuture<SessionResult> {
            val song = Library.known(mediaId)
            if (rating !is HeartRating || song == null) return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            Library.favorite(song, rating.isHeart)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onSetRating(session: MediaSession, controller: MediaSession.ControllerInfo, rating: Rating): ListenableFuture<SessionResult> =
            onSetRating(session, controller, player.currentMediaItem?.mediaId.orEmpty(), rating)

        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>): ListenableFuture<List<MediaItem>> =
            scope.future { resolved(mediaItems).map { it.toMediaItem(this@PlaybackService) } }

        override fun onSetMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            scope.future {
                val songs = resolved(mediaItems)
                val single = mediaItems.size == 1 && songs.size > 1
                MediaSession.MediaItemsWithStartPosition(songs.map { it.toMediaItem(this@PlaybackService) }, if (single) C.INDEX_UNSET else startIndex, if (single) C.TIME_UNSET else startPositionMs)
            }

        private suspend fun resolved(items: List<MediaItem>): List<Song> = try {
            tree.resolve(items).also(Library::remember)
        } catch (e: IOException) {
            Log.w("PlaybackService", "Nothing to play", e)
            emptyList()
        }

        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            scope.future {
                val queue = kept()
                Library.remember(queue.songs)
                MediaSession.MediaItemsWithStartPosition(queue.songs.map { it.toMediaItem(this@PlaybackService) }, queue.index, queue.position)
            }

        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(tree.root, params))

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> =
            answer { tree.item(mediaId)?.let { LibraryResult.ofItem(it, null) } }

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            answer { tree.children(parentId)?.let { LibraryResult.ofItemList(it.page(page, pageSize), params) } }

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> = answer {
            session.notifySearchResultChanged(browser, query, tree.search(query).size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            answer { LibraryResult.ofItemList(tree.search(query).map { it.toBrowsable(this@PlaybackService) }.page(page, pageSize), params) }

        private fun <T> List<T>.page(page: Int, size: Int): List<T> = drop((page.toLong() * size).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).take(size)

        private fun <T : Any> answer(what: suspend () -> LibraryResult<T>?): ListenableFuture<LibraryResult<T>> = scope.future {
            try {
                what() ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            } catch (e: IOException) {
                LibraryResult.ofError(SessionError.ERROR_IO)
            }
        }
    }

    /** Covers for the notification, the lock screen and the launcher. */
    private inner class Pictures : BitmapLoader {
        override fun supportsMimeType(mimeType: String) = mimeType.startsWith("image/")
        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = scope.future(Dispatchers.Default) { Covers.decode(data, SIZE) ?: throw IOException("No picture") }
        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = scope.future { Covers.cover(uri)?.let { Covers.load(this@PlaybackService, it, SIZE) } ?: throw IOException("No picture") }
    }

    companion object {
        private const val HEART = "local.music.HEART"
        private const val SHUFFLE = "local.music.SHUFFLE"
        private const val REPEAT = "local.music.REPEAT"
        private const val SIZE = 512

        fun nextRepeat(mode: Int) = when (mode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
}
