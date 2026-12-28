// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import local.music.core.Artist
import local.music.core.Cover
import local.music.core.Entry
import local.music.core.Item
import local.music.core.Key
import local.music.core.Kind
import local.music.core.PHONE
import local.music.core.Playlist
import local.music.core.Song
import java.io.IOException

/** What a screen waits for. An old [value] stays while a new one is on its way. */
class Load<T>(val value: T? = null, val error: Throwable? = null)

/** Fetches something for a screen: anew when [about] is another thing, and once more, behind the scenes, when [again] changes. */
@Composable
fun <T> load(about: Any?, again: Any? = null, what: suspend () -> T): Load<T> {
    var state by remember(about) { mutableStateOf(Load<T>()) }
    LaunchedEffect(about, again) {
        state = try {
            Load(what())
        } catch (e: IOException) {
            Load(state.value, e)
        }
    }
    return state
}

/** Shows what was fetched, or that it is on its way, or why it did not come. */
@Composable
fun <T> Loaded(load: Load<T>, modifier: Modifier = Modifier, onAgain: (() -> Unit)? = null, content: @Composable (T) -> Unit) {
    val value = load.value
    when {
        value != null -> content(value)
        load.error != null -> Empty(R.drawable.sym_error, reason(LocalContext.current, load.error), modifier) { if (onAgain != null) Act(stringResource(R.string.again), R.drawable.sym_refresh, onClick = onAgain) }
        else -> Box(modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { CircularProgressIndicator() }
    }
}

@get:DrawableRes
val Kind.icon get() = when (this) {
    Kind.Song -> R.drawable.sym_music_note
    Kind.Album -> R.drawable.sym_album
    Kind.Artist -> R.drawable.sym_artist
    Kind.Genre -> R.drawable.sym_genres
    Kind.Playlist -> R.drawable.sym_queue_music
}

/** A picture, or [icon] on a quiet ground while there is none. */
@Composable
fun Picture(cover: Cover?, @DrawableRes icon: Int, shape: Shape, modifier: Modifier = Modifier, pixels: Int) {
    val context = LocalContext.current
    var image by remember(cover, pixels) { mutableStateOf<ImageBitmap?>(cover?.let { Covers.cached(it, pixels) }?.asImageBitmap()) }
    if (cover != null && image == null) LaunchedEffect(cover, pixels) { image = Covers.load(context, cover, pixels)?.asImageBitmap() }
    val shown = image
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) {
        if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize(0.45f), Alignment.Center) { androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(icon), null, Modifier.fillMaxSize(), MaterialTheme.colorScheme.onSecondaryContainer) }
    }
}

/** The picture of [item] at the start of a row; people are round, whatever Escale's corners are. */
@Composable
fun Thumb(item: Item, size: Dp = 48.dp) = Picture(item.cover, if (item is Playlist && item.favorites) R.drawable.sym_favorite_fill1 else item.kind.icon, if (item is Artist) CircleShape else MaterialTheme.shapes.small, Modifier.size(size), 192)

/** One row of a list of anything. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemRow(item: Item, index: Int, count: Int, modifier: Modifier = Modifier, start: (@Composable () -> Unit)? = { Thumb(item) }, detail: String = subtitle(item), onLong: (() -> Unit)? = null, onClick: () -> Unit, end: @Composable RowScope.() -> Unit = {}) {
    val now = item is Song && LocalPlaying.current.now.song?.key == item.key
    Surface(modifier.fillMaxWidth(), shape = groupShape(index, count), color = MaterialTheme.colorScheme.surfaceBright) {
        Row(Modifier.combinedClickable(onLongClick = onLong, onClick = onClick).heightIn(min = 64.dp).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            start?.invoke()
            Column(Modifier.weight(1f).padding(start = 16.dp, end = 8.dp)) {
                Text(title(item), style = MaterialTheme.typography.titleMedium, color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            end()
        }
    }
}

/** A song in a list, with its length and its menu. */
@Composable
fun SongRow(song: Song, index: Int, count: Int, modifier: Modifier = Modifier, start: (@Composable () -> Unit)? = { Thumb(song) }, detail: String = subtitle(song), menu: Menu = Menu(song), onClick: () -> Unit) {
    val nav = LocalNav.current
    ItemRow(song, index, count, modifier, start, detail, { nav.menu = menu }, onClick) {
        if (song.duration > 0) Text(clock(song.duration), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SymButton(R.drawable.sym_more_vert, stringResource(R.string.more)) { nav.menu = menu }
    }
}

/** An album or an artist in a grid or on a shelf. */
@Composable
fun Tile(item: Item, modifier: Modifier = Modifier, onClick: () -> Unit) = Surface(onClick, modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceBright) {
    val round = item is Artist
    Column(Modifier.padding(8.dp), horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
        Picture(item.cover, item.kind.icon, if (round) CircleShape else MaterialTheme.shapes.small, Modifier.fillMaxWidth().aspectRatio(1f), 384)
        Text(title(item), Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        // A line for every tile, so that all have one height
        Text(subtitle(item), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** An index of letters beside a list: a touch or a drag goes to the letter. [letters] holds each with the place it starts at. */
@Composable
fun Letters(letters: List<Pair<Char, Int>>, modifier: Modifier = Modifier, onGo: (Int) -> Unit) = Column(
    modifier.width(32.dp).fillMaxHeight().padding(vertical = 8.dp).pointerInput(letters) {
        awaitEachGesture {
            var last = -1
            fun go(y: Float) {
                val i = (y / size.height * letters.size).toInt().coerceIn(letters.indices)
                if (i != last) onGo(letters[i].second)
                last = i
            }
            go(awaitFirstDown().also { it.consume() }.position.y)
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull() ?: break
                if (!change.pressed) break
                change.consume()
                go(change.position.y)
            }
        }
    },
    Arrangement.SpaceEvenly, Alignment.CenterHorizontally,
) { for ((letter, _) in letters) Text(letter.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center) }

/** What the menu of a song is about; [entry] is its place in [playlist], when it was opened there. */
class Menu(val song: Song, val playlist: Playlist? = null, val entry: Entry? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongMenu(menu: Menu) {
    val nav = LocalNav.current
    ModalBottomSheet({ nav.menu = null }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge.let { androidx.compose.foundation.shape.RoundedCornerShape(it.topStart, it.topEnd, androidx.compose.foundation.shape.ZeroCornerSize, androidx.compose.foundation.shape.ZeroCornerSize) }) {
        SongMenuContent(menu)
    }
}

@Composable
fun SongMenuContent(menu: Menu) {
    val nav = LocalNav.current
    val playing = LocalPlaying.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val hearts by Library.hearts.collectAsStateWithLifecycle()
    val song = remember(menu, hearts) { Library.known(menu.song.key.toString()) ?: menu.song }
    fun does(what: () -> Unit): () -> Unit = { nav.menu = null; what() }
    Row(Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(song, 56.dp)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title(song), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle(song), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Heart(song)
    }
    Section {
        row { Line(stringResource(R.string.play_next), icon = R.drawable.sym_playlist_play, onClick = does { playing.add(listOf(song), true); nav.say(resources.getString(R.string.added_next)) }) }
        row { Line(stringResource(R.string.queue_add), icon = R.drawable.sym_queue_music, onClick = does { playing.add(listOf(song), false); nav.say(resources.getString(R.string.added_queue)) }) }
        row { Line(stringResource(R.string.playlist_add), icon = R.drawable.sym_playlist_add, onClick = does { nav.choosing = listOf(song) }) }
        val entry = menu.entry
        if (menu.playlist != null && entry != null) row { Line(stringResource(R.string.playlist_remove), icon = R.drawable.sym_remove, onClick = does { Library.take(menu.playlist, entry) }) }
    }
    Section {
        if (song.albumId.isNotEmpty()) row { Line(stringResource(R.string.album_open), song.album, R.drawable.sym_album, onClick = does { nav.go(Screen.Album(Key(song.source, Kind.Album, song.albumId))) }) }
        if (song.artistId.isNotEmpty()) row { Line(stringResource(R.string.artist_open), song.artist, R.drawable.sym_artist, onClick = does { nav.go(Screen.Artist(Key(song.source, Kind.Artist, song.artistId))) }) }
        if (song.genreId.isNotEmpty()) row { Line(stringResource(R.string.genre_open), song.genre, R.drawable.sym_genres, onClick = does { nav.go(Screen.Genre(Key(song.source, Kind.Genre, song.genreId))) }) }
        if (song.source == PHONE) row {
            Line(stringResource(R.string.share), icon = R.drawable.sym_share, onClick = does {
                val send = Intent(Intent.ACTION_SEND).setType(song.mime.ifEmpty { "audio/*" }).putExtra(Intent.EXTRA_STREAM, song.playable()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(send, null))
            })
        }
    }
}

@Composable
fun Heart(song: Song, enabled: Boolean = true) = SymButton(
    if (song.favorite) R.drawable.sym_favorite_fill1 else R.drawable.sym_favorite, stringResource(if (song.favorite) R.string.favorite_remove else R.string.favorite_add), enabled,
) { Library.favorite(song, !song.favorite) }

/** Asks which playlist some songs should go to. Only those of the same source can take them. */
@Composable
fun ChoosePlaylist(songs: List<Song>) {
    val nav = LocalNav.current
    val resources = LocalResources.current
    val source = songs.first().source
    val here = remember(songs) { songs.filter { it.source == source } }
    val lists = load(source) { Library.playlists(source) }
    var naming by remember { mutableStateOf(false) }
    if (naming) return NameDialog(stringResource(R.string.playlist_new), "", stringResource(R.string.create), { nav.choosing = null }) {
        Library.create(source, it, here)
        nav.say(resources.getString(R.string.playlist_added, it))
    }
    AlertDialog(
        { nav.choosing = null },
        title = { Text(stringResource(R.string.playlist_add)) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                item { Choice(stringResource(R.string.playlist_new), R.drawable.sym_add) { naming = true } }
                if (lists.value == null) item { Loaded(lists) {} }
                items(lists.value.orEmpty()) { list ->
                    val name = title(list)
                    Choice(name, if (list.favorites) R.drawable.sym_favorite else R.drawable.sym_queue_music) {
                        nav.choosing = null
                        Library.add(list, here)
                        nav.say(resources.getString(R.string.playlist_added, name))
                    }
                }
            }
        },
        confirmButton = { TextButton({ nav.choosing = null }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Choice(name: String, @DrawableRes icon: Int, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraSmall).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Sym(icon, tint = MaterialTheme.colorScheme.primary)
    Text(name, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Asks for a name. */
@Composable
fun NameDialog(title: String, name: String, action: String, onDismiss: () -> Unit, onName: (String) -> Unit) {
    var text by remember { mutableStateOf(name) }
    fun done() {
        if (text.isBlank()) return
        onDismiss()
        onName(text.trim())
    }
    AlertDialog(
        onDismiss, title = { Text(title) },
        text = { Entry(text, { text = it }, stringResource(R.string.playlist_name), action = ImeAction.Done, words = true, onDone = ::done) },
        confirmButton = { TextButton(::done, enabled = text.isNotBlank()) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
