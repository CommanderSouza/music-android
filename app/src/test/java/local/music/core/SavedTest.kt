package local.music.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SavedTest {
    private fun song(id: String) = Song(PHONE, id, "T$id", path = "/m/$id")

    @Test fun survivesBeingWrittenDown() {
        val saved = Saved(
            listOf(SavedPlaylist("p", "Road", listOf(song("1").ref))), listOf(song("2").ref), mapOf("/m/1" to Plays(3, 9)),
            listOf(Server("s", "Home", Server.Type.Jellyfin, "https://x", "u", "secret")), Settings(offload = false, songs = Order(Sort.Added, true), source = "s"),
        )
        assertEquals(saved, Saved.fromText(saved.toText()))
        // An older or newer file, and a value nobody knows
        assertEquals(Saved(), Saved.fromText("""{"later":1,"settings":{"songs":{"by":"Colour"}}}"""))
    }

    @Test fun heartsAndPlaysFollowTheFile() {
        val saved = Saved().withFavorite(song("1"), true).played(song("1"), 10).played(song("1"), 20)
        val renumbered = song("1").copy(id = "77")
        assertTrue(saved.isFavorite(renumbered))
        assertEquals(1, saved.withFavorite(renumbered, true).favorites.size)
        assertFalse(saved.withFavorite(renumbered, false).isFavorite(song("1")))
        assertEquals(Plays(3, 30), saved.played(renumbered, 30).plays.getValue("/m/1"))
    }

    @Test fun playlistsAreEdited() {
        val refs = listOf("1", "2", "3").map { song(it).ref }
        val saved = Saved(listOf(SavedPlaylist("p", "Road", refs), SavedPlaylist("q", "Other", refs))).change("p") { it.moved(0, 2) }
        assertEquals(listOf("2", "3", "1"), saved.playlists[0].songs.map { it.id })
        assertEquals(refs, saved.playlists[1].songs)
        assertEquals(refs, refs.moved(0, 9))
    }

    @Test fun addressesOfServers() {
        assertEquals("https://music.example.org", serverAddress(" music.example.org/ "))
        assertEquals("http://192.168.1.4:4533", serverAddress("http://192.168.1.4:4533"))
        assertEquals("https://x.org/jellyfin", serverAddress("https://x.org/jellyfin/web/index.html"))
        assertEquals("https://x.org/sub", serverAddress("https://x.org/sub/rest"))
        assertEquals(null, serverAddress("two words"))
        assertEquals(null, serverAddress("https://user:pass@x.org"))
        assertEquals(null, serverAddress("ftp://x.org"))
        assertEquals(null, serverAddress(""))
    }
}
