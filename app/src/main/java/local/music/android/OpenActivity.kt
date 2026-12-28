// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.escale.theme.EscaleTheme
import local.music.core.Song
import java.io.File

/** What the sheet over another app shows about the file that was opened. */
data class Opened(val title: String = "", val artist: String = "", val picture: ImageBitmap? = null, val playing: Boolean = false, val duration: Long = 0, val error: Boolean = false, val song: Song? = null)

/** Plays one file for another app, in a sheet over it. What was playing before stops, but its queue stays. */
@OptIn(UnstableApi::class)
class OpenActivity : ComponentActivity() {
    private var player: ExoPlayer? = null
    private var opened by mutableStateOf(Opened())
    private var position by mutableLongStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: return finish()
        // Another app must not have this one read its own files to it
        if (uri.scheme == ContentResolver.SCHEME_FILE && File(uri.path.orEmpty()).canonicalFile.startsWith(dataDir.canonicalFile)) return finish()
        Library.init(this)
        val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(Http.client).setUserAgent(Http.AGENT)))
        val new = ExoPlayer.Builder(this).setAudioAttributes(Sound.ATTRIBUTES, true).setHandleAudioBecomingNoisy(true).setMediaSourceFactory(sources).build()
        player = new
        new.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = look(player)
            override fun onPlayerError(error: PlaybackException) {
                opened = opened.copy(error = true)
            }
        })
        new.setMediaItem(MediaItem.Builder().setUri(uri).setMimeType(intent.type?.takeIf { it.startsWith("application/") }).build())
        new.prepare()
        new.play()
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) { name(uri) }
            if (opened.title.isEmpty()) opened = opened.copy(title = name)
            Library.song(uri)?.let { opened = opened.copy(song = it) }
        }
        lifecycleScope.launch {
            while (isActive) {
                position = new.currentPosition
                delay(200)
            }
        }
        setContent {
            EscaleTheme {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).clickable(remember { MutableInteractionSource() }, null, onClick = ::finish), Alignment.BottomCenter) {
                    OpenSheet(opened, position, ::toggle, { new.seekTo(it) }, opened.song?.let { song -> { inMusic(song) } })
                }
            }
        }
    }

    private fun look(player: Player) {
        val metadata = player.mediaMetadata
        val picture = if (opened.picture == null) metadata.artworkData?.let { Covers.decode(it, 256)?.asImageBitmap() } else opened.picture
        opened = opened.copy(
            title = metadata.title?.toString() ?: opened.title, artist = metadata.artist?.toString() ?: opened.artist, picture = picture,
            playing = player.isPlaying, duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0,
        )
    }

    private fun toggle() {
        val player = player ?: return
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        if (player.isPlaying) player.pause() else player.play()
    }

    /** Hands over to the app itself, where the song gets a queue. */
    private fun inMusic(song: Song) {
        startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_PLAY).putExtra(MainActivity.EXTRA_ID, song.key.toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun name(uri: Uri): String {
        val name = if (uri.scheme != ContentResolver.SCHEME_CONTENT) null else try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: Exception) { // whatever another app's provider throws
            null
        }
        return name ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')
    }

    override fun onStop() {
        super.onStop()
        // A sheet is for a quick listen: whoever leaves it has heard enough
        if (!isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
    }
}

@Composable
fun OpenSheet(opened: Opened, position: Long, onToggle: () -> Unit, onSeek: (Long) -> Unit, onMusic: (() -> Unit)?) {
    val corner = MaterialTheme.shapes.extraLarge
    Surface(
        Modifier.widthIn(max = 560.dp).fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) {}, shape = RoundedCornerShape(corner.topStart, corner.topEnd, ZeroCornerSize, ZeroCornerSize),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.navigationBarsPadding().padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) {
                    if (opened.picture != null) androidx.compose.foundation.Image(opened.picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Sym(R.drawable.sym_music_note, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(opened.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val detail = if (opened.error) stringResource(R.string.wrong_file) else opened.artist
                    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = if (opened.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledIconButton(onToggle, Modifier.size(56.dp), enabled = !opened.error, shape = MaterialTheme.shapes.large) {
                    Sym(if (opened.playing) R.drawable.sym_pause_fill1 else R.drawable.sym_play_arrow_fill1, stringResource(if (opened.playing) R.string.pause else R.string.play), Modifier.size(32.dp))
                }
            }
            var dragged by remember { mutableStateOf<Float?>(null) }
            val length = opened.duration.coerceAtLeast(1).toFloat()
            val label = stringResource(R.string.position)
            Slider(
                dragged ?: position.toFloat().coerceIn(0f, length), { dragged = it }, Modifier.padding(top = 12.dp).semantics { contentDescription = label }, enabled = opened.duration > 0, valueRange = 0f..length,
                onValueChangeFinished = { dragged?.let { onSeek(it.toLong()) }; dragged = null },
            )
            Row {
                Text(clock(dragged?.toLong() ?: position), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (opened.duration > 0) Text(clock(opened.duration), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onMusic != null) Act(stringResource(R.string.open_in_music), R.drawable.sym_open_in_new, Modifier.fillMaxWidth().padding(top = 16.dp), onClick = onMusic)
        }
    }
}
