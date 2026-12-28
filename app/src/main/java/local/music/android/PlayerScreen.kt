// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.audiofx.AudioEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.inspector.MetadataRetriever
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import local.escale.theme.EscaleTheme
import local.music.core.Lyrics
import local.music.core.PHONE
import local.music.core.Song
import java.text.NumberFormat
import java.util.concurrent.ExecutionException
import kotlin.math.roundToInt

/** Where the song is, kept up to date while it plays. */
@Composable
private fun position(playing: Playing): State<Long> {
    val now = playing.now
    return produceState(playing.position, now, playing.at) {
        value = playing.position
        while (now.playing) {
            delay(200)
            value = playing.position
        }
    }
}

/** The player under all other screens: a tap opens its page. */
@Composable
fun SmallPlayer() {
    val nav = LocalNav.current
    val playing = LocalPlaying.current
    val now = playing.now
    val song = now.song ?: return
    val position by position(playing)
    Surface({ nav.go(Screen.Player) }, Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Thumb(song, 44.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(song.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist.ifEmpty { stringResource(R.string.unknown_artist) }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (now.waiting) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 3.dp)
                else SymButton(if (now.playing) R.drawable.sym_pause_fill1 else R.drawable.sym_play_arrow_fill1, stringResource(if (now.playing) R.string.pause else R.string.play), onClick = playing::toggle)
                SymButton(R.drawable.sym_skip_next_fill1, stringResource(R.string.next), onClick = playing::next)
            }
            LinearProgressIndicator({ if (now.duration > 0) (position.toFloat() / now.duration).coerceIn(0f, 1f) else 0f }, Modifier.fillMaxWidth().height(3.dp), trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {})
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen() {
    val nav = LocalNav.current
    val playing = LocalPlaying.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val song = playing.now.song
    var speed by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    val equalizer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    Scaffold(
        containerColor = ScreenColor,
        topBar = {
            TopAppBar({}, colors = barColors(), navigationIcon = { SymButton(R.drawable.sym_keyboard_arrow_down, stringResource(R.string.close), onClick = nav::back) }, actions = {
                var open by remember { mutableStateOf(false) }
                Box {
                    SymButton(R.drawable.sym_more_vert, stringResource(R.string.more)) { open = true }
                    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium) {
                        if (song != null) DropdownMenuItem({ Text(stringResource(R.string.this_song)) }, { open = false; nav.menu = Menu(song) }, leadingIcon = { Sym(R.drawable.sym_music_note) })
                        DropdownMenuItem({ Text(stringResource(R.string.speed)) }, { open = false; speed = true }, leadingIcon = { Sym(R.drawable.sym_speed) })
                        DropdownMenuItem({ Text(stringResource(R.string.equalizer)) }, {
                            open = false
                            try {
                                equalizer.launch(
                                    Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                                        .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, Sound.session.value).putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                                )
                            } catch (_: ActivityNotFoundException) {
                                nav.say(resources.getString(R.string.no_equalizer))
                            }
                        }, leadingIcon = { Sym(R.drawable.sym_equalizer) })
                        DropdownMenuItem({ Text(stringResource(R.string.info)) }, { open = false; info = true }, leadingIcon = { Sym(R.drawable.sym_info) })
                    }
                }
            })
        },
        snackbarHost = { SnackbarHost(nav.snack) },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            if (song == null) return@BoxWithConstraints Empty(R.drawable.sym_music_note, stringResource(R.string.no_queue))
            if (maxWidth > maxHeight) Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
                Pane(song, Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Controls(song) }
            } else Column {
                Pane(song, Modifier.weight(1f).fillMaxWidth())
                Column(Modifier.padding(horizontal = 24.dp)) { Controls(song) }
            }
        }
    }
    if (speed) SpeedDialog(playing.now) { speed = false }
    if (info) InfoDialog(song) { info = false }
}

/** The cover, the lyrics or the queue. */
@Composable
private fun Pane(song: Song, modifier: Modifier) = Box(modifier, Alignment.Center) {
    when (LocalNav.current.pane) {
        0 -> {
            val bars = Library.settingsFlow.collectAsStateWithLifecycle(Library.settings).value.bars
            Box(Modifier.padding(horizontal = 32.dp, vertical = 8.dp).widthIn(max = 480.dp).aspectRatio(1f), Alignment.BottomCenter) {
                Picture(song.cover, R.drawable.sym_music_note, MaterialTheme.shapes.large, Modifier.fillMaxSize(), 1024)
                if (bars) Bars(LocalPlaying.current.now.playing, Modifier.fillMaxWidth().fillMaxHeight(0.3f).padding(16.dp))
            }
        }
        1 -> LyricsPane(song)
        else -> QueuePane()
    }
}

@Composable
private fun Bars(playing: Boolean, modifier: Modifier) {
    var heights by remember { mutableStateOf(FloatArray(Sound.COUNT)) }
    DisposableEffect(Unit) {
        Sound.watched = true
        onDispose { Sound.watched = false }
    }
    LaunchedEffect(playing) {
        while (playing || heights.any { it > 0.01f }) withFrameMillis {
            val new = if (playing) Sound.bars.now() else null
            // Up at once, down slowly, as the eye likes it
            heights = FloatArray(Sound.COUNT) { i -> maxOf(new?.get(i) ?: 0f, heights[i] * 0.9f) }
        }
    }
    BarsOf(heights, modifier)
}

@Composable
fun BarsOf(heights: FloatArray, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val gap = 3.dp.toPx()
        val width = (size.width - gap * (heights.size - 1)) / heights.size
        val corner = EscaleTheme.scaled(4.dp).toPx().coerceAtMost(width / 2)
        heights.forEachIndexed { i, height -> drawRoundRect(color, Offset(i * (width + gap), size.height * (1 - height)), Size(width, size.height * height), CornerRadius(corner), alpha = 0.85f) }
    }
}

@Composable
private fun Controls(song: Song) {
    val nav = LocalNav.current
    val playing = LocalPlaying.current
    val now = playing.now
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(song.title, Modifier.basicMarquee(), style = MaterialTheme.typography.headlineSmall, maxLines = 1)
            Text(song.artist.ifEmpty { stringResource(R.string.unknown_artist) }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Heart(song)
    }
    val position by position(playing)
    var dragged by remember(song.key) { mutableStateOf<Float?>(null) }
    val duration = now.duration.coerceAtLeast(1).toFloat()
    val label = stringResource(R.string.position)
    Slider(
        dragged ?: position.toFloat().coerceIn(0f, duration), { dragged = it }, Modifier.padding(top = 8.dp).semantics { contentDescription = label }, enabled = now.duration > 0, valueRange = 0f..duration,
        onValueChangeFinished = { dragged?.let { playing.seek(it.toLong()) }; dragged = null },
    )
    Row {
        val style = MaterialTheme.typography.labelMedium
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Text(clock(dragged?.toLong() ?: position), style = style, color = color)
        Text(joined(quality(song)), Modifier.weight(1f), style = style, color = color, textAlign = TextAlign.Center)
        Text(clock(now.duration), style = style, color = color)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val on = MaterialTheme.colorScheme.primary
        val off = MaterialTheme.colorScheme.onSurfaceVariant
        IconButton({ playing.shuffle(!now.shuffle) }) { Sym(if (now.shuffle) R.drawable.sym_shuffle_on else R.drawable.sym_shuffle, stringResource(if (now.shuffle) R.string.shuffle_off else R.string.shuffle_on), tint = if (now.shuffle) on else off) }
        IconButton(playing::previous, Modifier.size(56.dp)) { Sym(R.drawable.sym_skip_previous_fill1, stringResource(R.string.previous), Modifier.size(36.dp)) }
        FilledIconButton(playing::toggle, Modifier.size(72.dp), shape = MaterialTheme.shapes.large) {
            if (now.waiting) CircularProgressIndicator(Modifier.size(32.dp), MaterialTheme.colorScheme.onPrimary)
            else Sym(if (now.playing) R.drawable.sym_pause_fill1 else R.drawable.sym_play_arrow_fill1, stringResource(if (now.playing) R.string.pause else R.string.play), Modifier.size(40.dp))
        }
        IconButton(playing::next, Modifier.size(56.dp)) { Sym(R.drawable.sym_skip_next_fill1, stringResource(R.string.next), Modifier.size(36.dp)) }
        IconButton(playing::repeat) {
            val (icon, name) = when (now.repeat) {
                Player.REPEAT_MODE_ALL -> R.drawable.sym_repeat_on to R.string.repeat_one
                Player.REPEAT_MODE_ONE -> R.drawable.sym_repeat_one_on to R.string.repeat_off
                else -> R.drawable.sym_repeat to R.string.repeat_all
            }
            Sym(icon, stringResource(name), tint = if (now.repeat == Player.REPEAT_MODE_OFF) off else on)
        }
    }
    Names(listOf(R.drawable.sym_album to stringResource(R.string.cover), R.drawable.sym_lyrics to stringResource(R.string.lyrics), R.drawable.sym_queue_music to stringResource(R.string.queue)), nav.pane, Modifier.padding(bottom = 16.dp)) { nav.pane = it }
}

/** `FLAC · 44.1 kHz`, as far as it is known. */
@OptIn(UnstableApi::class)
@Composable
private fun quality(song: Song): String {
    val format by Sound.format.collectAsStateWithLifecycle()
    val type = typeName(song.mime.ifEmpty { format?.sampleMimeType.orEmpty() })
    val rate = format?.sampleRate?.takeIf { it > 0 }?.let { stringResource(R.string.khz, number(it / 1000f)) }
    return joined(type, rate)
}

private fun number(value: Float): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(value)

@OptIn(UnstableApi::class)
fun typeName(mime: String): String? = when (mime) {
    "" -> null
    MimeTypes.AUDIO_MPEG -> "MP3"
    MimeTypes.AUDIO_AAC, "audio/aac", "audio/mp4", "audio/m4a" -> "AAC"
    MimeTypes.AUDIO_FLAC, "audio/x-flac" -> "FLAC"
    MimeTypes.AUDIO_VORBIS -> "Vorbis"
    MimeTypes.AUDIO_OPUS -> "Opus"
    MimeTypes.AUDIO_ALAC -> "ALAC"
    MimeTypes.AUDIO_RAW, "audio/x-wav", "audio/wav" -> "WAV"
    else -> mime.substringAfter('/').removePrefix("x-").uppercase()
}

@Composable
private fun QueuePane() {
    val playing = LocalPlaying.current
    val list = rememberLazyListState()
    val order = rememberReorder(list, 1, playing.queue)
    val mixed = playing.now.shuffle
    LaunchedEffect(playing.queue.isEmpty()) { if (playing.at > 0) list.scrollToItem(playing.at) }
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            Row(Modifier.padding(start = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (mixed) stringResource(R.string.queue_shuffled) else "${playing.at + 1} / ${playing.queue.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
                TextButton(playing::clear, shape = MaterialTheme.shapes.small) { Text(stringResource(R.string.queue_clear)) }
            }
        }
        itemsIndexed(order.items, key = { _, queued -> "${queued.place}/${queued.song.key}" }) { i, queued ->
            Movable(order, i, !mixed, playing::move) { modifier, handle ->
                // The same song may be in the queue twice, so the place says which one plays
                val here = playing.queue.getOrNull(playing.at)?.place == queued.place
                ItemRow(queued.song, i, order.items.size, modifier, start = {
                    handle()
                    if (here) Box(Modifier.size(48.dp), Alignment.Center) { Sym(R.drawable.sym_graphic_eq, tint = MaterialTheme.colorScheme.primary) } else Thumb(queued.song)
                }, onClick = { playing.jump(queued) }) { SymButton(R.drawable.sym_close, stringResource(R.string.remove)) { playing.remove(queued) } }
            }
        }
    }
}

/** Holds null for a song without lyrics, to tell that from one that is still asked for. */
class LyricsFound(val lyrics: Lyrics?)

@Composable
private fun LyricsPane(song: Song) {
    val context = LocalContext.current
    val found = load(song.key) { LyricsFound(if (song.source == PHONE) embedded(context, song) else Library.lyrics(song)) }
    val playing = LocalPlaying.current
    val position by position(playing)
    Loaded(found) {
        if (it.lyrics == null) Empty(R.drawable.sym_lyrics, stringResource(R.string.no_lyrics)) else LyricsList(it.lyrics, it.lyrics.lineAt(position)) { at -> playing.seek(at) }
    }
}

@Composable
fun LyricsList(lyrics: Lyrics, now: Int, onSeek: (Long) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(now) {
        // Not under the finger of who reads ahead
        if (now >= 0 && !list.isScrollInProgress) list.animateScrollToItem(now, -list.layoutInfo.viewportSize.height / 3)
    }
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(horizontal = 24.dp, vertical = 24.dp)) {
        itemsIndexed(lyrics.lines) { i, line ->
            val color = if (!lyrics.timed || i == now) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            Text(line.text.ifEmpty { "♪".takeIf { lyrics.timed }.orEmpty() }, Modifier.fillMaxWidth().clickable(lyrics.timed) { line.at?.let(onSeek) }.padding(vertical = if (lyrics.timed) 8.dp else 2.dp), color, style = if (lyrics.timed) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge)
        }
    }
}

/** The lyrics that are written into the file. Files beside it (`.lrc`) Android shows to no player. */
@OptIn(UnstableApi::class)
private suspend fun embedded(context: Context, song: Song): Lyrics? = withContext(Dispatchers.IO) {
    withTimeoutOrNull(8000) {
        val groups = try {
            MetadataRetriever.Builder(context, MediaItem.fromUri(song.playable())).build().use { it.retrieveTrackGroups().await() }
        } catch (_: ExecutionException) {
            return@withTimeoutOrNull null
        } catch (_: java.io.IOException) {
            return@withTimeoutOrNull null
        } catch (_: androidx.media3.common.PlaybackException) {
            return@withTimeoutOrNull null
        }
        val entries = (0 until groups.length).flatMap { group -> (0 until groups[group].length).mapNotNull { groups[group].getFormat(it).metadata } }.flatMap { metadata -> (0 until metadata.length()).map(metadata::get) }
        entries.firstNotNullOfOrNull { (it as? BinaryFrame)?.takeIf { frame -> frame.id == "SYLT" }?.let { frame -> Lyrics.fromSylt(frame.data) } }
            ?: entries.firstNotNullOfOrNull {
                when {
                    it is BinaryFrame && it.id == "USLT" -> Lyrics.fromUslt(it.data)
                    // In an MP4, the player calls them the same
                    it is TextInformationFrame && it.id == "USLT" -> Lyrics.parse(it.values.joinToString("\n"))
                    it is VorbisComment && it.key.uppercase() in setOf("LYRICS", "SYNCEDLYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS") -> Lyrics.parse(it.value)
                    else -> null
                }
            }
    }
}

@Composable
fun SpeedDialog(now: Now, onDismiss: () -> Unit) {
    val playing = LocalPlaying.current
    var speed by remember { mutableStateOf(now.speed) }
    var pitch by remember { mutableStateOf(now.pitch) }
    var same by remember { mutableStateOf(now.speed != 1f && now.speed == now.pitch) }
    fun set() = playing.speed(speed, if (same) speed else pitch)
    AlertDialog(
        onDismiss, title = { Text(stringResource(R.string.speed)) },
        text = {
            Column {
                Amount(stringResource(R.string.speed_label), speed, { speed = it }, ::set)
                if (!same) Amount(stringResource(R.string.pitch_label), pitch, { pitch = it }, ::set)
                Row(Modifier.clickable { same = !same; if (!same) pitch = 1f; set() }.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pitch_follow), Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    androidx.compose.material3.Switch(same, { same = it; if (!it) pitch = 1f; set() })
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = { TextButton({ speed = 1f; pitch = 1f; same = false; playing.speed(1f, 1f) }) { Text(stringResource(R.string.reset)) } },
    )
}

@Composable
private fun Amount(name: String, value: Float, onChange: (Float) -> Unit, onDone: () -> Unit) {
    Row {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text("${NumberFormat.getNumberInstance().apply { minimumFractionDigits = 2 }.format(value)}×", style = MaterialTheme.typography.titleMedium)
    }
    Slider(value, { onChange((it * 20).roundToInt() / 20f) }, Modifier.semantics { contentDescription = name }, valueRange = 0.5f..2f, onValueChangeFinished = onDone)
}

@OptIn(UnstableApi::class)
@Composable
fun InfoDialog(song: Song?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val format by Sound.format.collectAsStateWithLifecycle()
    val output by Sound.output.collectAsStateWithLifecycle()
    val device = remember(output) { Sound.device(context) }
    AlertDialog(
        onDismiss, title = { Text(stringResource(R.string.info)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { InfoContent(song, format, output, device) } },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun InfoContent(song: Song?, format: Format?, output: Sound.Output?, device: AudioDeviceInfo?) {
    val context = LocalContext.current
    GroupTitle(stringResource(R.string.info_file), Modifier.padding(start = 0.dp))
    Fact(R.string.info_format, typeName(song?.mime.orEmpty().ifEmpty { format?.sampleMimeType.orEmpty() }))
    Fact(R.string.info_rate, format?.sampleRate?.takeIf { it > 0 }?.let { stringResource(R.string.khz, number(it / 1000f)) })
    Fact(R.string.info_channels, format?.channelCount?.takeIf { it > 0 }?.toString())
    Fact(R.string.info_bitrate, (song?.bitrate?.takeIf { it > 0 } ?: format?.averageBitrate?.takeIf { it > 0 } ?: format?.bitrate?.takeIf { it > 0 })?.let { stringResource(R.string.kbps, it / 1000) })
    Fact(R.string.info_size, song?.size?.takeIf { it > 0 }?.let { android.text.format.Formatter.formatShortFileSize(context, it) })
    Fact(R.string.info_place, song?.path)
    GroupTitle(stringResource(R.string.info_out))
    if (output == null) return Text(stringResource(R.string.info_nothing), Modifier.padding(horizontal = 16.dp))
    Fact(R.string.info_device, device?.let { name(context, it) })
    Fact(R.string.info_way, stringResource(if (output.offload) R.string.info_way_chip else R.string.info_way_app))
    if (!output.offload) Fact(R.string.info_format, when (output.encoding) {
        C.ENCODING_PCM_16BIT -> "16 bit"
        C.ENCODING_PCM_24BIT -> "24 bit"
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> "32 bit"
        else -> null
    })
    Fact(R.string.info_rate, stringResource(R.string.khz, number(output.rate / 1000f)))
    Fact(R.string.info_channels, output.channels.takeIf { it > 0 }?.toString())
    val rate = format?.sampleRate ?: 0
    if (!output.offload && rate > 0 && output.rate != rate) Text(stringResource(R.string.info_resampled, stringResource(R.string.khz, number(rate / 1000f)), stringResource(R.string.khz, number(output.rate / 1000f))), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.tertiary)
}

@Composable
private fun Fact(name: Int, value: String?) {
    if (value.isNullOrEmpty()) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(stringResource(name), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1.6f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun name(context: Context, device: AudioDeviceInfo): String {
    val kind = context.getString(
        when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> return context.getString(R.string.device_speaker)
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> return context.getString(R.string.device_wired)
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_HEARING_AID -> R.string.device_bluetooth
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> R.string.device_usb
            else -> R.string.device_other
        }
    )
    return joined(kind, device.productName?.toString())
}
