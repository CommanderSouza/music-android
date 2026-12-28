// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import local.escale.theme.EscaleTheme
import local.music.core.Item
import local.music.core.Key
import local.music.core.Kind
import local.music.core.PHONE
import local.music.core.Song
import java.io.IOException

class MainActivity : ComponentActivity() {
    private lateinit var playing: Playing

    /** What other apps asked for, until the app has dealt with it. */
    private val asked = mutableStateListOf<Screen>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Library.init(this)
        playing = Playing(applicationContext)
        if (savedInstanceState == null) read(intent)
        lifecycleScope.launch { Library.settingsFlow.collect { fullscreen(it.fullscreen) } }
        setContent { EscaleTheme { CompositionLocalProvider(LocalPlaying provides playing) { Root(asked) } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    override fun onStart() {
        super.onStart()
        playing.connect()
        Library.refresh()
    }

    override fun onStop() {
        super.onStop()
        playing.disconnect()
    }

    private fun fullscreen(on: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
    }

    private fun read(intent: Intent) {
        val key = intent.getStringExtra(EXTRA_ID)?.let(Key::parse)
        when (intent.action) {
            ACTION_PLAYER -> asked += Screen.Player
            ACTION_OPEN -> if (key != null) if (key.kind == Kind.Song) start { listOfNotNull(Library.song(key.toString())) } else asked += Screen.of(key)
            ACTION_PLAY -> if (key != null) start { Library.songsOf(key) }
            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> start { Tree.spoken(intent.getStringExtra(SearchManager.QUERY).orEmpty()) }
            Intent.ACTION_VIEW -> {
                val id = intent.data?.lastPathSegment ?: return
                val kind = when (intent.resolveType(this)?.substringAfterLast('/')) {
                    "album" -> Kind.Album
                    "artist" -> Kind.Artist
                    "genre" -> Kind.Genre
                    else -> return
                }
                asked += Screen.of(Key(PHONE, kind, id))
            }
        }
    }

    private fun start(what: suspend () -> List<Song>) {
        lifecycleScope.launch {
            try {
                val songs = what()
                if (songs.isEmpty()) return@launch
                playing.play(songs)
                asked += Screen.Player
            } catch (e: IOException) {
                Library.say(e)
            }
        }
    }

    companion object {
        const val ACTION_PLAYER = "local.music.action.PLAYER"

        /** Opens an album, an artist, a genre or a playlist, or plays a song: [EXTRA_ID] is its key. */
        const val ACTION_OPEN = "local.music.action.OPEN"

        /** Plays it at once. */
        const val ACTION_PLAY = "local.music.action.PLAY"
        const val EXTRA_ID = "id"
    }
}

sealed interface Screen {
    data class Album(val key: Key) : Screen
    data class Artist(val key: Key) : Screen
    data class Genre(val key: Key) : Screen
    data class Playlist(val key: Key) : Screen
    data object Player : Screen
    data object Servers : Screen
    data class Server(val id: String?) : Screen
    data object Settings : Screen

    companion object {
        fun of(key: Key): Screen = when (key.kind) {
            Kind.Album -> Album(key)
            Kind.Artist -> Artist(key)
            Kind.Genre -> Genre(key)
            Kind.Playlist -> Playlist(key)
            Kind.Song -> Player
        }
    }
}

/** What the main screen can show, in the order of its buttons. */
enum class View { Home, Songs, Albums, Artists, Genres, Playlists }

/** Where the screens go, and how they tell what happened. */
class Nav(private val scope: CoroutineScope, val snack: SnackbarHostState, private val reason: (Throwable) -> String) {
    val stack: SnapshotStateList<Screen> = mutableStateListOf()

    var query by mutableStateOf("")
    var view by mutableStateOf(View.Home)

    /** What the player's page shows: the cover, the lyrics or the queue. */
    var pane by mutableIntStateOf(0)

    /** The song whose menu is open, and the playlist it was opened in. */
    var menu by mutableStateOf<Menu?>(null)

    /** Songs that wait for a playlist to be chosen. */
    var choosing by mutableStateOf<List<Song>?>(null)

    fun go(screen: Screen) {
        if (stack.lastOrNull() == screen) return
        // The player is never under itself
        if (stack.lastOrNull() == Screen.Player) stack.removeAt(stack.lastIndex)
        stack += screen
    }

    fun open(item: Item) = go(Screen.of(item.key))

    fun back() {
        stack.removeLastOrNull()
    }

    fun say(text: String) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            snack.showSnackbar(text)
        }
    }

    /** Does something that may take a while or fail, and tells when it did. */
    fun run(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: IOException) {
                say(reason(e))
            }
        }
    }
}

val LocalNav = staticCompositionLocalOf<Nav> { error("No navigation") }
val LocalPlaying = staticCompositionLocalOf<Playing> { error("No player") }

@Composable
private fun Root(asked: SnapshotStateList<Screen>) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val nav = remember { Nav(scope, SnackbarHostState()) { reason(context, it) } }
    val playing = LocalPlaying.current
    LaunchedEffect(Unit) { Library.said.collect { nav.say(reason(context, it)) } }
    LaunchedEffect(Unit) { Sound.failed.collect { nav.say(if (it.isEmpty()) resources.getString(R.string.wrong_file) else resources.getString(R.string.wrong_song, it)) } }
    LaunchedEffect(asked.size) { while (asked.isNotEmpty()) nav.go(asked.removeAt(0)) }
    val hearts by Library.hearts.collectAsStateWithLifecycle()
    val changed by Library.changed.collectAsStateWithLifecycle()
    LaunchedEffect(hearts, changed) { playing.lookAgain() }
    CompositionLocalProvider(LocalNav provides nav) { Frame() }
}

/** All screens, one over the other, and the small player under them. */
@Composable
fun Frame() {
    val nav = LocalNav.current
    val playing = LocalPlaying.current
    Surface(Modifier.fillMaxSize(), color = ScreenColor) {
        val top = nav.stack.lastOrNull()
        val small = top != Screen.Player && playing.now.song != null
        Column {
            Box(Modifier.weight(1f).then(if (small) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
                // The lists stay underneath, where they were scrolled to
                MainScreen()
                if (top != null) Box(Modifier.fillMaxSize()) {
                    BackHandler { nav.back() }
                    when (top) {
                        is Screen.Album -> AlbumScreen(top.key)
                        is Screen.Artist -> ArtistScreen(top.key)
                        is Screen.Genre -> GenreScreen(top.key)
                        is Screen.Playlist -> PlaylistScreen(top.key)
                        Screen.Player -> PlayerScreen()
                        Screen.Servers -> ServersScreen()
                        is Screen.Server -> ServerScreen(top.id)
                        Screen.Settings -> SettingsScreen()
                    }
                }
            }
            if (small) SmallPlayer()
        }
        nav.menu?.let { SongMenu(it) }
        nav.choosing?.let { ChoosePlaylist(it) }
    }
}
