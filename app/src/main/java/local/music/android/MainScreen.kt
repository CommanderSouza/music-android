// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.music.core.Album
import local.music.core.Artist
import local.music.core.Found
import local.music.core.Genre
import local.music.core.Item
import local.music.core.Order
import local.music.core.PHONE
import local.music.core.Playlist
import local.music.core.Server
import local.music.core.Shelf
import local.music.core.Song
import local.music.core.Sort
import local.music.core.initial
import local.music.core.sorted

/** What the main screen has to show. */
sealed interface Shown {
    data class Shelves(val shelves: List<Shelf>) : Shown
    data class Songs(val songs: List<Song>) : Shown
    data class Albums(val albums: List<Album>) : Shown

    /** Artists, genres or playlists. */
    data class Items(val items: List<Item>) : Shown
    data class Results(val found: Found) : Shown
}

private val View.icon: Int
    @DrawableRes get() = when (this) {
        View.Home -> R.drawable.sym_home
        View.Songs -> R.drawable.sym_music_note
        View.Albums -> R.drawable.sym_album
        View.Artists -> R.drawable.sym_artist
        View.Genres -> R.drawable.sym_genres
        View.Playlists -> R.drawable.sym_queue_music
    }

private val View.title: Int
    @StringRes get() = when (this) {
        View.Home -> R.string.home
        View.Songs -> R.string.songs
        View.Albums -> R.string.albums
        View.Artists -> R.string.artists
        View.Genres -> R.string.genres
        View.Playlists -> R.string.playlists
    }

@Composable
fun MainScreen() {
    val nav = LocalNav.current
    val context = LocalContext.current
    val saved by Library.saved.collectAsStateWithLifecycle()
    val changed by Library.changed.collectAsStateWithLifecycle()
    val settings = saved.settings
    val source = settings.source.takeIf { id -> saved.servers.any { it.id == id } } ?: PHONE
    var allowed by remember { mutableStateOf(Phone.allowed(context)) }
    var tries by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        allowed = Phone.allowed(context)
        onPauseOrDispose {}
    }
    BackHandler(nav.stack.isEmpty() && nav.query.isNotEmpty()) { nav.query = "" }
    BackHandler(nav.stack.isEmpty() && nav.query.isEmpty() && nav.view != View.Home) { nav.view = View.Home }

    val searching = nav.query.isNotBlank()
    val order = when (nav.view) {
        View.Songs -> settings.songs
        View.Albums -> settings.albums
        View.Artists -> settings.artists
        View.Genres -> settings.genres
        else -> Order()
    }
    // While typing, the results of the word before stay
    val shown = load(Triple(source, nav.view.takeIf { !searching }, allowed), listOf(changed, order, tries, nav.query.trim())) {
        if (searching) {
            delay(250)
            return@load Shown.Results(Library.search(source, nav.query.trim()))
        }
        when (nav.view) {
            View.Home -> Shown.Shelves(Library.shelves(source))
            View.Songs -> Library.songs(source).let { songs -> withContext(Dispatchers.Default) { Shown.Songs(songs.sorted(order, Library.phone.value?.plays ?: { 0 })) } }
            View.Albums -> Library.albums(source).let { albums -> withContext(Dispatchers.Default) { Shown.Albums(albums.sorted(order)) } }
            View.Artists -> Library.artists(source).let { artists -> withContext(Dispatchers.Default) { Shown.Items(artists.sorted(order)) } }
            View.Genres -> Shown.Items(Library.genres(source).sorted(order))
            View.Playlists -> Shown.Items(Library.playlists(source))
        }
    }
    MainList(shown, source, saved.servers, order, allowed || source != PHONE, onAllowed = { allowed = it; Library.refresh() }) { tries++ }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainList(shown: Load<out Shown>, source: String, servers: List<Server>, order: Order, allowed: Boolean, onAllowed: (Boolean) -> Unit, onAgain: () -> Unit) {
    val nav = LocalNav.current
    var naming by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = ScreenColor,
        topBar = {
            Column(Modifier.statusBarsPadding().padding(horizontal = 12.dp)) {
                SearchBar(nav.query, { nav.query = it }, source, servers)
                if (nav.query.isBlank()) Views(nav.view, Modifier.padding(bottom = 8.dp)) { nav.view = it }
            }
        },
        snackbarHost = { if (nav.stack.isEmpty()) SnackbarHost(nav.snack) },
        floatingActionButton = {
            if (allowed && nav.view == View.Playlists && nav.query.isBlank()) FloatingActionButton({ naming = true }, shape = MaterialTheme.shapes.large) { Sym(R.drawable.sym_add, stringResource(R.string.playlist_new)) }
        },
    ) { padding ->
        Box(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            if (!allowed) return@Box Permission(onAllowed)
            Loaded(shown, onAgain = onAgain) { Content(it, source, order, padding.calculateBottomPadding()) }
        }
    }
    if (naming) NameDialog(stringResource(R.string.playlist_new), "", stringResource(R.string.create), { naming = false }) { Library.create(source, it) }
}

@Composable
private fun Permission(onAllowed: (Boolean) -> Unit) {
    val context = LocalContext.current
    val activity: Activity? = LocalActivity.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Android does not ask a third time; then only its settings help
        if (!granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.READ_MEDIA_AUDIO) == false)
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        onAllowed(granted)
    }
    val nav = LocalNav.current
    Empty(R.drawable.sym_library_music, stringResource(R.string.no_permission)) {
        Act(stringResource(R.string.allow), R.drawable.sym_check, main = true) { ask.launch(Phone.PERMISSION) }
        Spacer(Modifier.height(8.dp))
        Act(stringResource(R.string.no_server_add), R.drawable.sym_dns) { nav.go(Screen.Server(null)) }
    }
}

@Composable
private fun Content(shown: Shown, source: String, order: Order, bottom: androidx.compose.ui.unit.Dp) {
    val nav = LocalNav.current
    val playing = LocalPlaying.current
    val around = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = bottom + if (nav.view == View.Playlists) 96.dp else 24.dp)
    val sorts = if (source == PHONE) listOf(Sort.Name, Sort.Artist, Sort.Year, Sort.Added, Sort.Plays) else listOf(Sort.Name, Sort.Artist, Sort.Year, Sort.Added)
    when (shown) {
        is Shown.Shelves -> if (shown.shelves.isEmpty()) NoMusic(source) else Shelves(shown.shelves, source, bottom)
        is Shown.Songs -> {
            if (shown.songs.isEmpty()) return NoMusic(source)
            Lettered(shown.songs, order, bottom, { it.title }, header = {
                Header(pluralStringResource(R.plurals.songs_count, shown.songs.size, shown.songs.size), order, sorts, { new -> Library.set { it.copy(songs = new) } }) { Act(stringResource(R.string.shuffle), R.drawable.sym_shuffle) { playing.shuffle(shown.songs) } }
            }) { i, song, modifier -> SongRow(song, i, shown.songs.size, modifier) { playing.play(shown.songs, i, false) } }
        }
        is Shown.Albums -> {
            if (shown.albums.isEmpty()) return NoMusic(source)
            val grid = rememberLazyGridState()
            LaunchedEffect(order) { grid.scrollToItem(0) }
            LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), grid, around, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) { Header(pluralStringResource(R.plurals.albums_count, shown.albums.size, shown.albums.size), order, sorts, { new -> Library.set { it.copy(albums = new) } }) }
                items(shown.albums, key = { it.id }) { album -> Tile(album) { nav.open(album) } }
            }
        }
        is Shown.Items -> {
            val lists = nav.view == View.Playlists
            if (shown.items.isEmpty()) return NoMusic(source)
            Lettered(shown.items, order, if (lists) bottom + 72.dp else bottom, { it.name }, header = {
                val change: (Order) -> Unit = { new -> Library.set { if (nav.view == View.Artists) it.copy(artists = new) else it.copy(genres = new) } }
                val what = if (nav.view == View.Artists) R.plurals.artists_count else R.plurals.genres_count
                if (!lists) Header(pluralStringResource(what, shown.items.size, shown.items.size), order, if (source == PHONE) listOf(Sort.Name, Sort.Plays) else listOf(Sort.Name), change)
            }) { i, item, modifier -> ItemRow(item, i, shown.items.size, modifier, onClick = { nav.open(item) }) }
        }
        is Shown.Results -> if (shown.found.none) Empty(R.drawable.sym_search, stringResource(R.string.no_results)) else LazyColumn(Modifier.fillMaxSize(), contentPadding = around, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            results(R.string.songs, shown.found.songs) { i, song -> SongRow(song, i, shown.found.songs.size) { playing.play(shown.found.songs, i, false) } }
            for ((name, items) in listOf(R.string.albums to shown.found.albums, R.string.artists to shown.found.artists, R.string.playlists to shown.found.playlists, R.string.genres to shown.found.genres))
                results(name, items) { i, item -> ItemRow(item, i, items.size, onClick = { nav.open(item) }) }
        }
    }
}

private fun <T : Item> LazyListScope.results(@StringRes name: Int, items: List<T>, row: @Composable (Int, T) -> Unit) {
    if (items.isEmpty()) return
    item(key = name) { GroupTitle(stringResource(name)) }
    itemsIndexed(items, key = { _, item -> item.key.toString() }) { i, item -> row(i, item) }
}

@Composable
fun GroupTitle(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)

/** A list as one group of cards. Sorted by name and long enough, it gets an index of letters beside it. */
@Composable
private fun <T : Item> Lettered(items: List<T>, order: Order, bottom: androidx.compose.ui.unit.Dp, name: (T) -> String, header: @Composable () -> Unit, row: @Composable (Int, T, Modifier) -> Unit) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val letters = remember(items, order) {
        if (order.by != Sort.Name || items.size < 40) emptyList() else buildList<Pair<Char, Int>> { items.forEachIndexed { i, item -> initial(name(item)).let { if (none { (letter, _) -> letter == it }) add(it to i) } } }
    }
    LaunchedEffect(order) { list.scrollToItem(0) }
    Row {
        LazyColumn(Modifier.weight(1f), list, PaddingValues(start = 12.dp, end = if (letters.isEmpty()) 12.dp else 0.dp, top = 4.dp, bottom = bottom + 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item(key = "header") { header() }
            itemsIndexed(items, key = { _, item -> item.key.toString() }) { i, item -> row(i, item, Modifier) }
        }
        if (letters.isNotEmpty()) Letters(letters, Modifier.padding(bottom = bottom)) { at -> scope.launch { list.scrollToItem(at + 1) } }
    }
}

/** Over a list: how many there are, what to do with all of them, and how they are sorted. */
@Composable
private fun Header(count: String, order: Order, sorts: List<Sort>, onOrder: (Order) -> Unit, action: (@Composable () -> Unit)? = null) = Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    if (action != null) action()
    Text(count, Modifier.weight(1f).padding(horizontal = 16.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }, shape = MaterialTheme.shapes.small) {
            Sym(if (order.down) R.drawable.sym_arrow_downward else R.drawable.sym_arrow_upward, stringResource(R.string.sort), Modifier.size(18.dp))
            Text(stringResource(order.by.title), Modifier.padding(start = 6.dp))
        }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium) {
            for (sort in sorts) DropdownMenuItem(
                { Text(stringResource(sort.title)) }, { open = false; onOrder(Order(sort, if (sort == order.by) order.down else sort in listOf(Sort.Year, Sort.Added, Sort.Plays))) },
                leadingIcon = { if (sort == order.by) Sym(R.drawable.sym_check) else Spacer(Modifier.size(24.dp)) },
            )
            HorizontalDivider()
            DropdownMenuItem({ Text(stringResource(if (order.down) R.string.sort_up else R.string.sort_down)) }, { open = false; onOrder(order.copy(down = !order.down)) }, leadingIcon = { Sym(if (order.down) R.drawable.sym_arrow_upward else R.drawable.sym_arrow_downward) })
        }
    }
}

@Composable
private fun NoMusic(source: String) {
    val nav = LocalNav.current
    if (source == PHONE) Empty(R.drawable.sym_library_music, stringResource(R.string.no_songs)) { Act(stringResource(R.string.no_server_add), R.drawable.sym_dns) { nav.go(Screen.Server(null)) } }
    else Empty(R.drawable.sym_dns, stringResource(R.string.no_songs_server))
}

/** The start page. */
@Composable
private fun Shelves(shelves: List<Shelf>, source: String, bottom: androidx.compose.ui.unit.Dp) {
    val nav = LocalNav.current
    val playing = LocalPlaying.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = bottom + 24.dp)) {
        item {
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Act(stringResource(R.string.shuffle_all), R.drawable.sym_shuffle, Modifier.weight(1f), main = true) { nav.run { playing.shuffle(Library.songs(source)) } }
                Act(stringResource(R.string.favorites), R.drawable.sym_favorite, Modifier.weight(0.7f)) { nav.go(Screen.Playlist(local.music.core.Key(source, local.music.core.Kind.Playlist, Playlist.FAVORITES))) }
            }
        }
        items(shelves, key = { it.about }) { shelf ->
            Column {
                GroupTitle(stringResource(shelf.about.title), Modifier.padding(start = 12.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(shelf.items, key = { _, item -> item.key.toString() }) { i, item ->
                        if (item is Genre) GenreChip(item) { nav.open(item) }
                        else Tile(item, Modifier.width(if (item is Artist) 128.dp else 148.dp)) { if (item is Song) playing.play(shelf.items.filterIsInstance<Song>(), i, false) else nav.open(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GenreChip(genre: Genre, onClick: () -> Unit) = Surface(onClick, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceBright) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Sym(R.drawable.sym_genres, tint = MaterialTheme.colorScheme.primary)
        Text(genre.name, Modifier.padding(start = 12.dp).widthIn(max = 200.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Escale's connected button group, where only the chosen view has room for its name. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Views(selected: View, modifier: Modifier = Modifier, onSelect: (View) -> Unit) = Names(View.entries.map { it.icon to stringResource(it.title) }, selected.ordinal, modifier) { onSelect(View.entries[it]) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Names(choices: List<Pair<Int, String>>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val outer = MaterialTheme.shapes.large
    val inner = MaterialTheme.shapes.small
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        choices.forEachIndexed { i, (icon, name) ->
            val start = if (i == 0) outer else inner
            val end = if (i == choices.lastIndex) outer else inner
            val shape = RoundedCornerShape(start.topStart, end.topEnd, end.bottomEnd, start.bottomStart)
            ToggleButton(
                i == selected, { onSelect(i) }, Modifier.weight(if (i == selected && choices.size > 3) 2.6f else 1f).height(40.dp).semantics { contentDescription = name }, shapes = ToggleButtonShapes(shape, shape, shape),
                contentPadding = PaddingValues(horizontal = 4.dp), colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
            ) {
                Sym(icon, null, Modifier.size(20.dp))
                if (i == selected || choices.size <= 3) Text(name, Modifier.padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, source: String, servers: List<Server>) {
    val nav = LocalNav.current
    val focus = LocalFocusManager.current
    var open by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(48.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Sym(R.drawable.sym_search, null, Modifier.padding(horizontal = 12.dp).size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                val style = MaterialTheme.typography.bodyLarge
                if (query.isEmpty()) Text(stringResource(R.string.search_hint), style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    query, onQuery, Modifier.fillMaxWidth(), singleLine = true, textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                )
            }
            if (query.isNotEmpty()) SymButton(R.drawable.sym_close, stringResource(R.string.clear)) { onQuery("") }
            // Whose music: only a choice once there is a server
            if (servers.isNotEmpty()) Box {
                val server = servers.firstOrNull { it.id == source }
                val change = stringResource(R.string.source_change)
                Surface({ choosing = true }, Modifier.height(36.dp).semantics { contentDescription = change }, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Sym(if (server == null) R.drawable.sym_smartphone else R.drawable.sym_dns, null, Modifier.size(18.dp))
                        Text(server?.name ?: stringResource(R.string.phone), Modifier.padding(start = 6.dp).widthIn(max = 96.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                DropdownMenu(choosing, { choosing = false }, shape = MaterialTheme.shapes.medium) {
                    DropdownMenuItem({ Text(stringResource(R.string.phone)) }, { choosing = false; Library.choose(PHONE) }, leadingIcon = { Sym(R.drawable.sym_smartphone) }, trailingIcon = { if (server == null) Sym(R.drawable.sym_check) })
                    for (it in servers) DropdownMenuItem({ Text(it.name) }, { choosing = false; Library.choose(it.id) }, leadingIcon = { Sym(R.drawable.sym_dns) }, trailingIcon = { if (it == server) Sym(R.drawable.sym_check) })
                }
            }
            Box(Modifier.padding(end = 4.dp)) {
                SymButton(R.drawable.sym_more_vert, stringResource(R.string.more)) { open = true }
                DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium) {
                    DropdownMenuItem({ Text(stringResource(R.string.refresh)) }, { open = false; Library.refresh(); Library.shuffleHome() }, leadingIcon = { Sym(R.drawable.sym_refresh) })
                    DropdownMenuItem({ Text(stringResource(R.string.servers)) }, { open = false; nav.go(Screen.Servers) }, leadingIcon = { Sym(R.drawable.sym_dns) })
                    DropdownMenuItem({ Text(stringResource(R.string.settings)) }, { open = false; nav.go(Screen.Settings) }, leadingIcon = { Sym(R.drawable.sym_settings) })
                }
            }
        }
    }
}
