// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import local.music.core.Album
import local.music.core.AlbumPage
import local.music.core.Artist
import local.music.core.ArtistPage
import local.music.core.Entry
import local.music.core.GenrePage
import local.music.core.Item
import local.music.core.Key
import local.music.core.Kind
import local.music.core.Playlist
import local.music.core.PlaylistPage
import local.music.core.Song
import local.music.core.moved

@Composable
fun AlbumScreen(key: Key) {
    val changed by Library.changed.collectAsStateWithLifecycle()
    ItemPage(load(key, changed) { Library.album(key) }, { it.songs }) { album(it) }
}

@Composable
fun ArtistScreen(key: Key) {
    val changed by Library.changed.collectAsStateWithLifecycle()
    ItemPage(load(key, changed) { Library.artist(key) }, { it.songs }) { artist(it) }
}

@Composable
fun GenreScreen(key: Key) {
    val changed by Library.changed.collectAsStateWithLifecycle()
    ItemPage(load(key, changed) { Library.genre(key) }, { it.songs }) { genre(it) }
}

@Composable
fun PlaylistScreen(key: Key) {
    val changed by Library.changed.collectAsStateWithLifecycle()
    val hearts by Library.hearts.collectAsStateWithLifecycle()
    PlaylistContent(load(key, changed to if (key.id == Playlist.FAVORITES) hearts else 0) { Library.playlist(key) })
}

/** The page of an album, an artist or a genre: a bar with what one can do with all its songs, and a list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> ItemPage(page: Load<T>, songs: (T) -> List<Song>, list: LazyListState = rememberLazyListState(), menu: (@Composable (close: () -> Unit) -> Unit)? = null, content: LazyListScope.(T) -> Unit) {
    val nav = LocalNav.current
    val playing = LocalPlaying.current
    val value = page.value
    val all = remember(value) { value?.let(songs).orEmpty() }
    val next = stringResource(R.string.added_next)
    val queued = stringResource(R.string.added_queue)
    Scaffold(
        containerColor = ScreenColor,
        topBar = {
            TopAppBar({}, colors = barColors(), navigationIcon = { SymButton(R.drawable.sym_arrow_back, stringResource(R.string.back), onClick = nav::back) }, actions = {
                if (value == null) return@TopAppBar
                var open by remember { mutableStateOf(false) }
                Box {
                    SymButton(R.drawable.sym_more_vert, stringResource(R.string.more)) { open = true }
                    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium) {
                        if (all.isNotEmpty()) {
                            DropdownMenuItem({ Text(stringResource(R.string.play_next)) }, { open = false; playing.add(all, true); nav.say(next) }, leadingIcon = { Sym(R.drawable.sym_playlist_play) })
                            DropdownMenuItem({ Text(stringResource(R.string.queue_add)) }, { open = false; playing.add(all, false); nav.say(queued) }, leadingIcon = { Sym(R.drawable.sym_queue_music) })
                            DropdownMenuItem({ Text(stringResource(R.string.playlist_add)) }, { open = false; nav.choosing = all }, leadingIcon = { Sym(R.drawable.sym_playlist_add) })
                        }
                        menu?.invoke { open = false }
                    }
                }
            })
        },
        snackbarHost = { SnackbarHost(nav.snack) },
    ) { padding ->
        Box(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            Loaded(page) { LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = 12.dp, end = 12.dp, bottom = padding.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { content(it) } }
        }
    }
}

/** The picture, the name, and the two ways to play it all. */
@Composable
private fun Head(item: Item, detail: String, songs: List<Song>, onDetail: (() -> Unit)? = null) = Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    val playing = LocalPlaying.current
    val person = item is Artist
    Picture(item.cover, if (item is Playlist && item.favorites) R.drawable.sym_favorite_fill1 else item.kind.icon, if (person) CircleShape else MaterialTheme.shapes.large, Modifier.size(if (person) 120.dp else 200.dp), 768)
    Text(title(item), Modifier.padding(start = 12.dp, end = 12.dp, top = 16.dp), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
    if (item is Album && item.artist.isNotEmpty()) androidx.compose.material3.TextButton({ onDetail?.invoke() }, enabled = onDetail != null, shape = MaterialTheme.shapes.small) { Text(item.artist, style = MaterialTheme.typography.titleMedium) }
    Text(detail, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (songs.isNotEmpty()) Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Act(stringResource(R.string.play), R.drawable.sym_play_arrow_fill1, Modifier.weight(1f), main = true) { playing.play(songs, 0, false) }
        Act(stringResource(R.string.shuffle), R.drawable.sym_shuffle, Modifier.weight(1f)) { playing.shuffle(songs) }
    }
}

@Composable
private fun length(songs: List<Song>) = joined(pluralStringResource(R.plurals.songs_count, songs.size, songs.size), clock(songs.sumOf { it.duration }))

private fun LazyListScope.songs(songs: List<Song>, start: @Composable (Song) -> Unit, detail: @Composable (Song) -> String = { subtitle(it) }, all: List<Song> = songs) =
    itemsIndexed(songs, key = { _, song -> song.key.toString() }) { i, song ->
        val playing = LocalPlaying.current
        SongRow(song, i, songs.size, start = { start(song) }, detail = detail(song)) { playing.play(all, all.indexOf(song), false) }
    }

fun LazyListScope.album(page: AlbumPage) {
    val album = page.album
    item {
        val nav = LocalNav.current
        Head(album, joined(album.year.takeIf { it > 0 }?.toString(), length(page.songs)), page.songs, if (album.artistId.isEmpty()) null else ({ nav.go(Screen.Artist(Key(album.source, Kind.Artist, album.artistId))) }))
    }
    val discs = page.songs.groupBy { it.disc }
    for ((disc, songs) in discs) {
        if (discs.size > 1) item(key = "disc$disc") { GroupTitle(stringResource(R.string.disc, disc.coerceAtLeast(1))) }
        songs(songs, { Number(it.track) }, { if (it.artist == album.artist) "" else it.artist }, page.songs)
    }
}

@Composable
private fun Number(track: Int) = Box(Modifier.width(32.dp), Alignment.Center) {
    if (track > 0) Text(track.toString(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) else Sym(R.drawable.sym_music_note, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

fun LazyListScope.artist(page: ArtistPage) {
    item { Head(page.artist, joined(pluralStringResource(R.plurals.albums_count, page.albums.size, page.albums.size).takeIf { page.albums.isNotEmpty() }, length(page.songs)), page.songs) }
    albums(R.string.albums, page.albums)
    albums(R.string.also_on, page.also)
    if (page.songs.isNotEmpty()) item(key = "songs") { GroupTitle(stringResource(R.string.songs)) }
    songs(page.songs, { Thumb(it) }, { it.album })
}

fun LazyListScope.genre(page: GenrePage) {
    item { Head(page.genre, length(page.songs), page.songs) }
    albums(R.string.albums, page.albums)
    if (page.songs.isNotEmpty()) item(key = "songs") { GroupTitle(stringResource(R.string.songs)) }
    songs(page.songs, { Thumb(it) })
}

private fun LazyListScope.albums(name: Int, albums: List<Album>) {
    if (albums.isEmpty()) return
    item(key = "albums$name") {
        val nav = LocalNav.current
        Column {
            GroupTitle(stringResource(name))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(albums, key = { it.id }) { album -> Tile(album, Modifier.width(148.dp)) { nav.open(album) } } }
        }
    }
}

@Composable
fun PlaylistContent(page: Load<PlaylistPage>) {
    val nav = LocalNav.current
    val list = rememberLazyListState()
    val order = rememberReorder(list, 1, page.value?.entries.orEmpty())
    val playlist = page.value?.playlist
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    ItemPage(page, { it.entries.map { entry -> entry.song } }, list, if (playlist == null || playlist.favorites) null else ({ close ->
        DropdownMenuItem({ Text(stringResource(R.string.playlist_rename)) }, { close(); renaming = true }, leadingIcon = { Sym(R.drawable.sym_edit) })
        DropdownMenuItem({ Text(stringResource(R.string.playlist_delete)) }, { close(); deleting = true }, leadingIcon = { Sym(R.drawable.sym_delete) })
    })) {
        val songs = it.entries.map { entry -> entry.song }
        item { Head(it.playlist, length(songs), songs) }
        if (songs.isEmpty()) item { Empty(if (it.playlist.favorites) R.drawable.sym_favorite else R.drawable.sym_queue_music, stringResource(if (it.playlist.favorites) R.string.no_favorites else R.string.no_entries)) }
        itemsIndexed(order.items, key = { _, entry -> "${entry.place}/${entry.song.key}" }) { i, entry ->
            val playing = LocalPlaying.current
            Movable(order, i, it.playlist.source == local.music.core.PHONE || !it.playlist.favorites, { from, to -> Library.move(it.playlist, it.entries[from].place, it.entries[to].place) }) { modifier, handle ->
                SongRow(entry.song, i, order.items.size, modifier, start = { handle(); Thumb(entry.song) }, menu = Menu(entry.song, it.playlist, entry)) { playing.play(songs, i, false) }
            }
        }
    }
    if (playlist == null) return
    if (renaming) NameDialog(stringResource(R.string.playlist_rename), playlist.name, stringResource(R.string.rename), { renaming = false }) { Library.rename(playlist, it) }
    if (deleting) Confirm(stringResource(R.string.playlist_delete), stringResource(R.string.playlist_delete_ask, playlist.name), stringResource(R.string.delete), { deleting = false }) {
        nav.back()
        Library.delete(playlist)
    }
}

/** A list whose rows can be dragged to another place. [first] is where they start in the lazy list. */
class Reorder<T>(private val list: LazyListState, private val first: Int, private val scroll: (Float) -> Unit) {
    var items by mutableStateOf<List<T>>(emptyList())
    var held by mutableIntStateOf(-1)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    private var from = -1

    fun start(index: Int) {
        held = index
        from = index
        offset = 0f
    }

    fun drag(by: Float) {
        offset += by
        val rows = list.layoutInfo.visibleItemsInfo
        val me = rows.firstOrNull { it.index == held + first } ?: return
        val middle = me.offset + me.size / 2 + offset
        if (middle < list.layoutInfo.viewportStartOffset + me.size) scroll(-me.size / 4f)
        if (middle > list.layoutInfo.viewportEndOffset - me.size) scroll(me.size / 4f)
        val over = rows.firstOrNull { it.index != me.index && it.index - first in items.indices && middle >= it.offset && middle <= it.offset + it.size } ?: return
        // The list would else follow its first row when that one moves
        if (me.index == list.firstVisibleItemIndex || over.index == list.firstVisibleItemIndex) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        items = items.moved(held, over.index - first)
        offset += me.offset - over.offset
        held = over.index - first
    }

    fun end(onMove: (Int, Int) -> Unit) {
        if (from >= 0 && held >= 0 && from != held) onMove(from, held)
        held = -1
        from = -1
        offset = 0f
    }
}

@Composable
fun <T> rememberReorder(list: LazyListState, first: Int, items: List<T>): Reorder<T> {
    val scope = rememberCoroutineScope()
    val order = remember(list) { Reorder<T>(list, first) { by -> scope.launch { list.scrollBy(by) } }.apply { this.items = items } }
    LaunchedEffect(items) { if (order.held < 0) order.items = items }
    return order
}

/** A row of a [Reorder]; its content places the handle, which is not there when it cannot be [moved][can]. */
@Composable
fun LazyItemScope.Movable(order: Reorder<*>, index: Int, can: Boolean, onMove: (Int, Int) -> Unit, content: @Composable (Modifier, handle: @Composable () -> Unit) -> Unit) {
    val held = order.held == index
    val place by rememberUpdatedState(index)
    val moves by rememberUpdatedState(onMove)
    content(if (held) Modifier.zIndex(1f).graphicsLayer { translationY = order.offset; shadowElevation = 6.dp.toPx() } else Modifier.animateItem()) {
        if (can) Sym(R.drawable.sym_drag_handle, stringResource(R.string.move), Modifier.padding(end = 12.dp).pointerInput(order) {
            detectDragGestures({ order.start(place) }, { order.end { from, to -> moves(from, to) } }, { order.end { from, to -> moves(from, to) } }) { change, by ->
                change.consume()
                order.drag(by.y)
            }
        }, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
