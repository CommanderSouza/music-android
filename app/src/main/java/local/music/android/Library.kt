// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import local.music.core.Album
import local.music.core.AlbumPage
import local.music.core.Artist
import local.music.core.ArtistPage
import local.music.core.Catalogue
import local.music.core.Entry
import local.music.core.Found
import local.music.core.Genre
import local.music.core.GenrePage
import local.music.core.Item
import local.music.core.Jellyfin
import local.music.core.Key
import local.music.core.Kind
import local.music.core.Lyrics
import local.music.core.PHONE
import local.music.core.Playlist
import local.music.core.PlaylistPage
import local.music.core.Remote
import local.music.core.Saved
import local.music.core.SavedPlaylist
import local.music.core.Server
import local.music.core.ServerException
import local.music.core.Settings
import local.music.core.Shelf
import local.music.core.Song
import local.music.core.Subsonic
import local.music.core.fold
import local.music.core.moved
import local.music.core.ref
import local.music.core.words
import local.escale.integration.EscaleProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** All the music there is: on the phone and on the user's servers, and what the app itself keeps about it. */
@SuppressLint("StaticFieldLeak") // the application's context
object Library {
    private lateinit var context: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val file by lazy { AtomicFile(File(context.filesDir, "library.json")) }
    private val writing = Dispatchers.IO.limitedParallelism(1)

    private val _saved = MutableStateFlow(Saved())

    /** What the app keeps: playlists, hearts, how often songs were played, servers and settings. */
    val saved: StateFlow<Saved> = _saved
    private val loaded = MutableStateFlow(false)

    private val songs = MutableStateFlow<List<Song>?>(null)
    private val _phone = MutableStateFlow<Catalogue?>(null)

    /** The music on the phone; null until it was read. */
    val phone: StateFlow<Catalogue?> = _phone

    /** Goes up when something in the source changed that a screen may show. */
    private val _changed = MutableStateFlow(0)
    val changed: StateFlow<Int> = _changed

    /** Goes up when a heart was given or taken. */
    private val _hearts = MutableStateFlow(0)
    val hearts: StateFlow<Int> = _hearts

    private val _said = MutableSharedFlow<Throwable>(extraBufferCapacity = 8)

    /** What went wrong in the background and the user should hear of. */
    val said: SharedFlow<Throwable> = _said

    fun say(e: Throwable) {
        _said.tryEmit(e)
    }

    /** Songs that a screen or the queue has seen, by their key, so that the player can tell what it plays. */
    private val seen = ConcurrentHashMap<String, Song>()
    private val remotes = ConcurrentHashMap<String, Pair<Server, Remote>>()

    /** Draws the lots of the start page; another one after a refresh. */
    private val seed = MutableStateFlow(System.currentTimeMillis())

    @OptIn(FlowPreview::class)
    @Synchronized
    fun init(context: Context) {
        if (::context.isInitialized) return
        this.context = context.applicationContext
        scope.launch {
            _saved.value = withContext(Dispatchers.IO) { load() }
            loaded.value = true
            launch { songs.filterNotNull().collect { rebuild() } }
            refresh()
            // Many files at once make many announcements
            Phone.changes(this@Library.context).debounce(1500).collect { refresh() }
        }
    }

    private fun load(): Saved = try {
        Saved.fromText(file.readFully().decodeToString())
    } catch (_: FileNotFoundException) {
        Saved()
    } catch (e: Exception) {
        if (e !is SerializationException && e !is IOException && e !is IllegalArgumentException) throw e
        // Never write over a file that could not be read: it may be repaired
        Log.e("Library", "library.json cannot be read", e)
        file.baseFile.renameTo(File(file.baseFile.path + ".damaged"))
        Saved()
    }

    private fun store(saved: Saved) {
        val text = saved.toText().toByteArray()
        val out = file.startWrite()
        try {
            out.write(text)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            Log.e("Library", "Cannot write library.json", e)
        }
    }

    private fun change(how: (Saved) -> Saved) {
        // Before it was read there is nothing to change, and what is there must not be written over
        if (!loaded.value) return
        val before = _saved.value
        _saved.update(how)
        val now = _saved.value
        if (now != before) scope.launch(writing) { store(_saved.value) }
    }

    /** Reads the phone's songs again. */
    fun refresh() {
        if (!Phone.allowed(context)) return
        scope.launch {
            val read = withContext(Dispatchers.IO) {
                try {
                    Phone.read(context)
                } catch (e: SecurityException) { // taken back meanwhile
                    null
                }
            }
            if (read == null || read == songs.value) return@launch
            Covers.again()
            songs.value = read
        }
    }

    private suspend fun rebuild() {
        val all = songs.value ?: return
        val saved = _saved.value
        val new = withContext(Dispatchers.Default) {
            val hearts = saved.favorites.mapTo(HashSet()) { it.lasting }
            val plays = saved.plays
            Catalogue(all.map { if (it.ref.lasting in hearts) it.copy(favorite = true) else it }, { plays[it.ref.lasting]?.count ?: 0 }, { plays[it.ref.lasting]?.last ?: 0 })
        }
        _phone.value = new
        new.songs.forEach { seen[it.key.toString()] = it }
        _changed.value++
        EscaleProvider.changed(context)
    }

    private fun rebuildSoon() {
        scope.launch { rebuild() }
    }

    /** The phone's music, once it is there. Null without the permission. */
    suspend fun phoneNow(): Catalogue? = _phone.value ?: if (!Phone.allowed(context)) null else withTimeoutOrNull(5000) { _phone.first { it != null } }

    // --- Settings and servers

    val settings get() = _saved.value.settings
    val settingsFlow = _saved.map { it.settings }.distinctUntilChanged()

    fun set(how: (Settings) -> Settings) {
        change { it.copy(settings = how(it.settings)) }
        early.edit().putBoolean("float", settings.float).apply()
    }

    /** What the player has to know when it is made, which can be before library.json was read. */
    private val early by lazy { context.getSharedPreferences("early", Context.MODE_PRIVATE) }
    val float get() = early.getBoolean("float", false)

    fun choose(source: String) {
        set { it.copy(source = source) }
        _changed.value++
    }

    /** Asks servers anew, and draws other lots for the start page. */
    fun shuffleHome() {
        lists.clear()
        seed.value = System.currentTimeMillis()
        _changed.value++
    }

    /** Keeps [server], with [password] unless it stays the same, once it let us in. Answers with what it says it is. */
    suspend fun keep(server: Server, password: String?): String {
        val new = if (password == null) server else server.copy(secret = Secrets.encrypt(password))
        val greeting = remote(new).greet()
        val known = _saved.value.servers.any { it.id == new.id }
        change { saved -> saved.copy(servers = if (known) saved.servers.map { if (it.id == new.id) new else it } else saved.servers + new, settings = saved.settings.copy(source = new.id)) }
        remotes.remove(new.id)
        lists.clear()
        _changed.value++
        return greeting
    }

    fun forget(server: Server) {
        change { it.copy(servers = it.servers.filterNot { other -> other.id == server.id }, settings = if (it.settings.source == server.id) it.settings.copy(source = PHONE) else it.settings) }
        remotes.remove(server.id)
        Covers.forget(context, server.id)
        _changed.value++
    }

    /** How this phone is called by the servers. */
    private val device by lazy {
        val prefs = context.getSharedPreferences("device", Context.MODE_PRIVATE)
        prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
    }

    private fun remote(server: Server): Remote {
        val password = Secrets.decrypt(server.secret) ?: throw ServerException(ServerException.Why.Login, "")
        return when (server.type) {
            Server.Type.Subsonic -> Subsonic(server.id, server.url, server.user, password, server.plain, Http)
            Server.Type.Jellyfin -> Jellyfin(server.id, server.url, server.user, password, device, Http)
        }
    }

    /** Throws when the server was taken away. */
    internal fun remote(source: String): Remote {
        val server = _saved.value.servers.firstOrNull { it.id == source } ?: throw ServerException(ServerException.Why.Gone, "")
        remotes[source]?.let { (known, remote) -> if (known == server) return remote }
        return remote(server).also { remotes[source] = server to it }
    }

    // --- Looking. All of these throw an IOException when a server cannot be reached.

    private suspend fun catalogue(): Catalogue = phoneNow() ?: Catalogue(emptyList())
    private fun gone(): Nothing = throw ServerException(ServerException.Why.Gone, "")
    private fun <T> T.see(songs: (T) -> List<Song>): T = also { songs(it).forEach { song -> seen[song.key.toString()] = song } }

    /** The long lists of servers, until the user refreshes: they take a while, and sorting them anew should not. */
    private val lists = ConcurrentHashMap<String, List<Item>>()

    @Suppress("UNCHECKED_CAST") // each name has one type
    private suspend fun <T : Item> kept(name: String, ask: suspend () -> List<T>): List<T> = (lists[name] ?: ask().also { lists[name] = it }) as List<T>

    suspend fun songs(source: String): List<Song> = if (source == PHONE) catalogue().songs else kept("$source/songs") { remote(source).songs().see { it } }
    suspend fun albums(source: String): List<Album> = if (source == PHONE) catalogue().albums else kept("$source/albums") { remote(source).albums() }
    suspend fun artists(source: String): List<Artist> = if (source == PHONE) catalogue().artists else kept("$source/artists") { remote(source).artists() }
    suspend fun genres(source: String): List<Genre> = if (source == PHONE) catalogue().genres else kept("$source/genres") { remote(source).genres() }
    suspend fun shelves(source: String): List<Shelf> = if (source == PHONE) catalogue().let { withContext(Dispatchers.Default) { it.shelves(seed.value) } }
    else remote(source).shelves().see { shelves -> shelves.flatMap { it.items }.filterIsInstance<Song>() }

    suspend fun playlists(source: String): List<Playlist> {
        if (source != PHONE) return remote(source).playlists()
        val here = catalogue()
        val saved = _saved.value
        return listOf(Playlist(PHONE, Playlist.FAVORITES, "", saved.favorites.count { here.find(it) != null })) + saved.playlists.sortedBy { fold(it.name) }.map { playlist(it, here) }
    }

    private fun playlist(it: SavedPlaylist, here: Catalogue): Playlist {
        val songs = it.songs.mapNotNull(here::find)
        return Playlist(PHONE, it.id, it.name, songs.size, songs.firstOrNull { song -> song.picture.isNotEmpty() }?.picture.orEmpty())
    }

    suspend fun album(key: Key): AlbumPage = if (key.source == PHONE) catalogue().album(key.id) ?: gone() else remote(key.source).album(key.id).see { it.songs }
    suspend fun artist(key: Key): ArtistPage = if (key.source == PHONE) catalogue().artist(key.id) ?: gone() else remote(key.source).artist(key.id).see { it.songs }
    suspend fun genre(key: Key): GenrePage = if (key.source == PHONE) catalogue().genre(key.id) ?: gone() else remote(key.source).genre(key.id).see { it.songs }

    suspend fun playlist(key: Key): PlaylistPage {
        if (key.source != PHONE) return remote(key.source).playlist(key.id).see { page -> page.entries.map { it.song } }
        val here = catalogue()
        val saved = _saved.value
        // Songs on a card that is out keep their place, and come back with it
        fun entries(refs: List<local.music.core.Ref>) = refs.mapIndexedNotNull { i, ref -> here.find(ref)?.let { Entry(i, it) } }
        if (key.id == Playlist.FAVORITES) return entries(saved.favorites).let { PlaylistPage(Playlist(PHONE, key.id, "", it.size), it) }
        val list = saved.playlists.firstOrNull { it.id == key.id } ?: gone()
        return PlaylistPage(playlist(list, here), entries(list.songs))
    }

    suspend fun search(source: String, query: String): Found {
        if (source != PHONE) return remote(source).search(query).see { it.songs }
        val here = catalogue()
        val words = words(query)
        return withContext(Dispatchers.Default) { here.search(query) }.copy(playlists = _saved.value.playlists.filter { list -> words.isNotEmpty() && words.all { it in fold(list.name) } }.map { playlist(it, here) })
    }

    /** The song with this key as it was last seen, without asking anyone. */
    fun known(key: String): Song? = seen[key]
    fun remember(songs: List<Song>) = songs.forEach { seen.putIfAbsent(it.key.toString(), it) }

    suspend fun song(key: String): Song? = seen[key] ?: Key.parse(key)?.let {
        if (it.kind != Kind.Song) null else if (it.source == PHONE) catalogue().song(it.id) else try {
            remote(it.source).song(it.id).see { song -> listOf(song) }
        } catch (_: IOException) {
            null
        }
    }

    /** The song that another app means with the address of a file. */
    suspend fun song(uri: Uri): Song? {
        if (uri.authority != "media") return null
        return phoneNow()?.song(uri.lastPathSegment.orEmpty())
    }

    /** All songs of an album, an artist, a genre or a playlist, or the song itself, in the order to play them in. */
    suspend fun songsOf(key: Key): List<Song> = when (key.kind) {
        Kind.Song -> listOfNotNull(song(key.toString()))
        Kind.Album -> album(key).songs
        Kind.Artist -> artist(key).songs
        Kind.Genre -> genre(key).songs
        Kind.Playlist -> playlist(key).entries.map { it.song }
    }

    suspend fun lyrics(song: Song): Lyrics? = if (song.source == PHONE) null else remote(song.source).lyrics(song)

    // --- Changing

    /** Does something on a server, and says so when it failed. */
    private fun there(source: String, tell: MutableStateFlow<Int> = _changed, what: suspend (Remote) -> Unit) {
        scope.launch {
            try {
                what(remote(source))
            } catch (e: IOException) {
                _said.tryEmit(e)
            }
            tell.value++
        }
    }

    fun favorite(song: Song, on: Boolean) {
        val key = song.key.toString()
        seen[key] = (seen[key] ?: song).copy(favorite = on)
        _hearts.value++
        if (song.source != PHONE) {
            return there(song.source, _hearts) {
                try {
                    it.favorite(song, on)
                } catch (e: IOException) {
                    seen[key] = song.copy(favorite = !on)
                    throw e
                }
            }
        }
        change { it.withFavorite(song, on) }
        rebuildSoon()
    }

    fun create(source: String, name: String, songs: List<Song> = emptyList()) {
        if (source != PHONE) return there(source) { it.create(name, songs) }
        change { it.copy(playlists = it.playlists + SavedPlaylist(UUID.randomUUID().toString(), name, songs.map { song -> song.ref })) }
        _changed.value++
    }

    fun rename(playlist: Playlist, name: String) {
        if (playlist.source != PHONE) return there(playlist.source) { it.rename(playlist.id, name) }
        change { it.copy(playlists = it.playlists.map { list -> if (list.id == playlist.id) list.copy(name = name) else list }) }
        _changed.value++
    }

    fun delete(playlist: Playlist) {
        if (playlist.source != PHONE) return there(playlist.source) { it.delete(playlist.id) }
        change { it.copy(playlists = it.playlists.filterNot { list -> list.id == playlist.id }) }
        _changed.value++
    }

    fun add(playlist: Playlist, songs: List<Song>) {
        if (playlist.favorites) return songs.filterNot { it.favorite }.forEach { favorite(it, true) }
        if (playlist.source != PHONE) return there(playlist.source) { it.add(playlist.id, songs) }
        change { it.change(playlist.id) { refs -> refs + songs.map { song -> song.ref } } }
        _changed.value++
    }

    fun take(playlist: Playlist, entry: Entry) {
        if (playlist.favorites) return favorite(entry.song, false)
        if (playlist.source != PHONE) return there(playlist.source) { it.take(playlist.id, listOf(entry)) }
        change { it.change(playlist.id) { refs -> refs.filterIndexed { i, _ -> i != entry.place } } }
        _changed.value++
    }

    /** Moves what is at one place of the playlist to another; places as in [Entry.place]. */
    fun move(playlist: Playlist, from: Int, to: Int) {
        if (from == to) return
        if (playlist.source != PHONE) return there(playlist.source) { it.move(playlist.id, from, to) }
        if (playlist.favorites) change { it.copy(favorites = it.favorites.moved(from, to)) } else change { it.change(playlist.id) { refs -> refs.moved(from, to) } }
        _changed.value++
    }

    /** The user heard enough of [song] for it to count; it began [at] this time. */
    fun listened(song: Song, at: Long) {
        if (song.source == PHONE) {
            change { it.played(song, at) }
            return rebuildSoon()
        }
        scope.launch {
            // Nobody has to hear that a count is off by one
            try {
                remote(song.source).listened(song, at)
            } catch (e: IOException) {
                Log.w("Library", "The server did not hear of a play: ${e.javaClass.simpleName}")
            }
        }
    }

    fun forgetPlays() {
        change { it.copy(plays = emptyMap()) }
        rebuildSoon()
    }

    /** Has Android look for new and changed files in all shared folders. */
    fun rescan() {
        val folders = context.getSystemService(StorageManager::class.java).storageVolumes.filter { it.state == Environment.MEDIA_MOUNTED }.mapNotNull { it.directory?.path }
        MediaScannerConnection.scanFile(context, folders.toTypedArray(), null, null)
    }
}
