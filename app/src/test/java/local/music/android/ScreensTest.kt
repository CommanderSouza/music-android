package local.music.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import local.escale.theme.EscaleTheme
import local.music.core.Catalogue
import local.music.core.Cover
import local.music.core.Key
import local.music.core.Kind
import local.music.core.Lyrics
import local.music.core.Order
import local.music.core.PHONE
import local.music.core.Playlist
import local.music.core.PlaylistPage
import local.music.core.Entry
import local.music.core.Server
import local.music.core.Settings
import local.music.core.Song
import local.music.core.sorted
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.sin

/**
 * The screens with made-up music, drawn on the JVM in light and dark and with Escale's square and round corners.
 * `gradle :app:recordRoborazziDebug` redraws src/test/screenshots.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w400dp-h800dp-xhdpi")
class ScreensTest(private val dark: Boolean, private val corner: Int) {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val name = (if (dark) "dark" else "light") + "_r$corner"
    private lateinit var playing: Playing

    @Before
    fun setUp() {
        if (dark) RuntimeEnvironment.setQualifiers("+night")
        SampleTheme.use(context, corner)
        for (album in 1..8) for (size in listOf(192, 384, 768, 1024)) Covers.keep(Cover(PHONE, "$album"), size, Sample.cover(album))
        Library.remember(Sample.songs)
        playing = Playing(context).apply {
            now = Now(Sample.songs[1], playing = true, duration = Sample.songs[1].duration)
            queue = Sample.songs.take(9).mapIndexed(::Queued)
            at = 1
        }
    }

    private fun shoot(file: String, prepare: Nav.() -> Unit = {}, content: @Composable () -> Unit) = captureRoboImage("src/test/screenshots/${file}_$name.png") {
        EscaleTheme {
            val scope = rememberCoroutineScope()
            val nav = remember { Nav(scope, SnackbarHostState()) { reason(context, it) }.apply(prepare) }
            CompositionLocalProvider(LocalNav provides nav, LocalPlaying provides playing) {
                Surface(Modifier.fillMaxSize(), color = ScreenColor) { content() }
            }
        }
    }

    private fun main(file: String, shown: Shown, view: View, query: String = "", servers: List<Server> = emptyList(), order: Order = Order(), allowed: Boolean = true) =
        shoot(file, { this.view = view; this.query = query }) {
            Column {
                Box(Modifier.weight(1f)) { MainList(Load(shown), PHONE, servers, order, allowed, {}, {}) }
                if (allowed) SmallPlayer()
            }
        }

    @Test fun home() = main("home", Shown.Shelves(Sample.all.shelves(3)), View.Home, servers = listOf(Sample.server))
    @Test fun songs() = main("songs", Shown.Songs(Sample.songs.sorted(Order())), View.Songs)
    @Test fun albums() = main("albums", Shown.Albums(Sample.all.albums.sorted(Order())), View.Albums)
    @Test fun artists() = main("artists", Shown.Items(Sample.all.artists.sorted(Order())), View.Artists)
    @Test fun genres() = main("genres", Shown.Items(Sample.all.genres.sorted(Order())), View.Genres)
    @Test fun playlists() = main("playlists", Shown.Items(listOf(Playlist(PHONE, Playlist.FAVORITES, "", 12), Playlist(PHONE, "1", "Estrada", 24, "3"), Playlist(PHONE, "2", "Sunday morning", 9, "5"))), View.Playlists)
    @Test fun search() = main("search", Shown.Results(Sample.all.search("la")), View.Songs, "la")
    @Test fun permission() = main("permission", Shown.Songs(emptyList()), View.Home, allowed = false)
    @Test fun nothing() = main("nothing", Shown.Songs(emptyList()), View.Songs)

    @Test fun album() = shoot("album") { ItemPage(Load(Sample.all.album("1")!!), { it.songs }) { album(it) } }
    @Test fun artist() = shoot("artist") { ItemPage(Load(Sample.all.artist("a1")!!), { it.songs }) { artist(it) } }
    @Test fun playlist() = shoot("playlist") { PlaylistContent(Load(PlaylistPage(Playlist(PHONE, "1", "Estrada", 7, "3"), Sample.songs.drop(3).take(7).mapIndexed(::Entry)))) }

    @Test fun player() = shoot("player") { PlayerScreen() }

    @Test fun playerWide() {
        RuntimeEnvironment.setQualifiers("+w800dp-h400dp-land")
        shoot("player_wide") { PlayerScreen() }
    }

    @Test fun queue() = shoot("queue", { pane = 2 }) { PlayerScreen() }

    @Test fun bars() = shoot("bars") {
        Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) { BarsOf(FloatArray(Sound.COUNT) { 0.35f + 0.3f * sin(it * 0.7f) }, Modifier.fillMaxSize(0.5f)) }
    }

    @Test fun lyrics() = shoot("lyrics") { LyricsList(Lyrics.parse(Sample.LYRICS)!!, 2) {} }
    @Test fun menu() = shoot("menu") { Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) { Column(Modifier.padding(top = 24.dp)) { SongMenuContent(Menu(Sample.songs[1])) } } }
    @Test fun settings() = shoot("settings") { Page("Settings") { SettingsContent(Settings(bars = true), listOf(Sample.server)) } }
    @Test fun servers() = shoot("servers") { Page("Servers") { ServersContent(listOf(Sample.server)) } }
    @Test fun noServers() = shoot("servers_none") { Page("Servers") { ServersContent(emptyList()) } }
    @Test fun server() = shoot("server") { ServerScreen(null) }

    @Test fun opened() = shoot("opened") {
        Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { OpenSheet(Opened("Voice memo from the rehearsal", "Unknown", playing = true, duration = 184_000, song = Sample.songs[0]), 61_000, {}, {}, {}) }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0} r={1}")
        fun looks() = listOf(arrayOf<Any>(false, 0), arrayOf<Any>(false, 24), arrayOf<Any>(true, 0), arrayOf<Any>(true, 24))
    }
}

/** Music that nobody ever made. */
object Sample {
    private val albums = listOf(
        listOf("Low Tide", "Marina Vale", "Ambient", "Harbour Lights", "Salt", "A Room by the Sea", "Undertow", "Low Tide", "Gulls", "Last Ferry"),
        listOf("Casa de Barro", "Os Serranos", "Samba", "Lamparina", "Chuva no Telhado", "Fogão a Lenha", "Quintal", "Janela"),
        listOf("Paper Moons", "The Slow Clocks", "Rock", "Second Hand", "Paper Moons", "Wind It Up", "Overtime"),
        listOf("Nocturnes for Nobody", "Ilse Brandt", "Classical", "Nocturne No. 1", "Nocturne No. 2", "Nocturne No. 3"),
        listOf("Neon Orchard", "Kitefall", "Electronic", "Pear", "Quince", "Plum", "Apple", "Fig"),
        listOf("Letters Home", "Marina Vale", "Folk", "Dear Ana", "Postcard", "Return to Sender"),
        listOf("Trem das Seis", "Os Serranos", "Samba", "Estação", "Trilho", "Apito", "Plataforma Dois"),
        listOf("Glass Weather", "Oona & the Barometers", "Rock", "Falling", "Fair", "Change", "Storm Glass"),
    )
    val songs: List<Song> = albums.flatMapIndexed { a, (name, artist, genre) ->
        val by = albums.map { it[1] }.distinct().indexOf(artist) + 1
        albums[a].drop(3).mapIndexed { t, title ->
            Song(
                PHONE, "${a * 20 + t}", title, artist, "a$by", name, "${a + 1}", artist, genre, "g$genre", 0, t + 1, 2015 + a, 150_000L + (a * 37 + t * 53) % 190 * 1000, "audio/flac",
                picture = "${a + 1}", path = "/music/$a/$t.flac", added = 1000L * a, favorite = (a + t) % 4 == 1,
            )
        }
    }
    val all = Catalogue(songs, { (it.id.toInt() * 7) % 5 }, { it.id.toLong() * 100 })
    val server = Server("s", "Navidrome", Server.Type.Subsonic, "https://music.example.org", "ana", "")
    const val LYRICS = "[00:01]The lamps go out along the pier\n[00:06]One by one by one\n[00:11]And every boat that ties up here\n[00:16]Forgets where it came from\n[00:22]\n[00:26]Harbour lights, harbour lights\n[00:31]Count me in tonight"

    private val colors = listOf(0xFF2D6A8E to 0xFFBFE3E0, 0xFF9A3B1F to 0xFFF2C14E, 0xFF23233B to 0xFFE8E3D3, 0xFF111418 to 0xFF6E7F9C, 0xFF7B2FF7 to 0xFFF107A3, 0xFF6B8F5E to 0xFFF1E9C9, 0xFFB23A48 to 0xFFFCB9B2, 0xFF3A6EA5 to 0xFFC0D6DF)

    /** A cover: a gradient and a few circles or stripes. */
    fun cover(album: Int): Bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).also { bitmap ->
        val (from, to) = colors[album - 1].let { it.first.toInt() to it.second.toInt() }
        val canvas = Canvas(bitmap)
        canvas.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 512f, 512f, from, to, Shader.TileMode.CLAMP) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = to; alpha = 150; style = if (album % 2 == 0) Paint.Style.STROKE else Paint.Style.FILL; strokeWidth = 14f }
        for (i in 0..3) if (album % 3 == 0) canvas.drawRect(60f + i * 110, 120f + i * 20, 120f + i * 110, 420f - i * 30, paint) else canvas.drawCircle(150f + i * 60, 330f - i * 50, 150f - i * 32, paint)
    }
}
