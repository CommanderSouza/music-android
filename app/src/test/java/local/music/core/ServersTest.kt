package local.music.core

import kotlinx.coroutines.runBlocking
import java.net.URLDecoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Both kinds of server, played by a few written answers in the form their documentation shows. */
class ServersTest {
    private val asked = mutableListOf<Question>()
    private fun params(question: Question) = question.url.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    private fun Question.path() = url.substringBefore('?').removePrefix("https://x.org/")
    private operator fun Question.get(name: String) = params(this).firstOrNull { it.first == name }?.second

    // --- Subsonic

    private fun subsonic(plain: Boolean = false, answer: (Question) -> String) = Subsonic("s", "https://x.org", "ann", "sesame", plain) { asked += it; answer(it) }
    private fun ok(rest: String = "") = """{"subsonic-response":{"status":"ok","version":"1.16.1","type":"navidrome","serverVersion":"0.60"$rest}}"""

    @Test fun subsonicLogsInWithoutSendingThePassword() = runBlocking {
        assertEquals("navidrome 0.60", subsonic { ok() }.greet())
        val question = asked.single()
        assertEquals("rest/ping", question.path())
        assertFalse("sesame" in question.url)
        val salt = question["s"]!!
        assertEquals(java.security.MessageDigest.getInstance("MD5").digest("sesame$salt".toByteArray()).joinToString("") { "%02x".format(it) }, question["t"])
        subsonic(plain = true) { ok() }.greet()
        assertEquals("enc:736573616d65", asked.last()["p"])
        assertNull(asked.last()["t"])
    }

    @Test fun subsonicSaysNo() = runBlocking {
        fun why(answer: String) = assertFailsWith<ServerException> { runBlocking { subsonic { answer }.greet() } }.why
        assertEquals(ServerException.Why.Login, why("""{"subsonic-response":{"status":"failed","error":{"code":40,"message":"Wrong username or password"}}}"""))
        assertEquals(ServerException.Why.Gone, why("""{"subsonic-response":{"status":"failed","error":{"code":70}}}"""))
        assertEquals(ServerException.Why.NoServer, why("<html>Hello</html>"))
        assertEquals(ServerException.Why.NoServer, why("{}"))
    }

    @Test fun subsonicHandsOutAlbumsByTheHundreds() = runBlocking {
        val server = subsonic {
            val offset = it["offset"]!!.toInt()
            val count = if (offset == 0) 500 else 3
            ok(""","albumList2":{"album":[${(0 until count).joinToString(",") { i -> """{"id":"${offset + i}","name":"A${offset + i}","artist":"B","artistId":7,"year":null,"songCount":4,"coverArt":"c","created":"2024-01-02T03:04:05Z"}""" }}]}""")
        }
        val albums = server.albums()
        assertEquals(503, albums.size)
        assertEquals(Album("s", "502", "A502", "B", "7", 0, 4, 1_704_164_645_000, 0, "c"), albums.last())
        assertEquals(listOf("0", "500"), asked.map { it["offset"] })
    }

    @Test fun subsonicSongs() = runBlocking {
        val child = """{"id":"1","title":"T","album":"Al","artist":"Ar","artistId":"a","albumId":"b","track":3,"discNumber":2,"year":2001,"genre":"R&B/Soul","coverArt":"c","size":9,"contentType":"audio/flac","duration":61,"bitRate":900,"starred":"2024-01-01T00:00:00Z"}"""
        val song = subsonic { ok(""","song":$child""") }.song("1")
        assertEquals(Song("s", "1", "T", "Ar", "a", "Al", "b", "", "R&B/Soul", "R&B/Soul", 2, 3, 2001, 61_000, "audio/flac", 900_000, 9, "", 0, "c", true), song)
        // An old server that answers an empty search with nothing
        val old = subsonic { if ("search3" in it.url) ok(""","searchResult3":{}""") else ok(""","randomSongs":{"song":[$child]}""") }
        assertEquals(1, old.songs().size)
    }

    @Test fun subsonicPlaylists() = runBlocking {
        val server = subsonic {
            if ("getPlaylists" in it.url) ok(""","playlists":{"playlist":[{"id":"p","name":"Road","songCount":2}]}""")
            else ok(""","playlist":{"id":"p","name":"Road","songCount":3,"entry":[{"id":"1","title":"a"},{"id":"2","title":"b"},{"id":"1","title":"a"}]}""")
        }
        assertEquals(listOf("favorites", "p"), server.playlists().map { it.id })
        val page = server.playlist("p")
        assertEquals(listOf(0 to "1", 1 to "2", 2 to "1"), page.entries.map { it.place to it.song.id })
        server.take("p", listOf(page.entries[2]))
        assertEquals("2", asked.last()["songIndexToRemove"])
        server.move("p", 0, 1)
        assertEquals(listOf("2", "1", "1"), params(asked.last()).filter { it.first == "songId" }.map { it.second })
        assertEquals("p", asked.last()["playlistId"])
        server.add("p", (1..250).map { Song("s", "$it", "") })
        assertEquals(3, asked.takeLast(3).count { "updatePlaylist" in it.url })
    }

    @Test fun subsonicLyrics() = runBlocking {
        val song = Song("s", "1", "T", "Ar")
        val new = subsonic { ok(""","lyricsList":{"structuredLyrics":[{"lang":"x","synced":false,"line":[{"value":"plain"}]},{"lang":"x","synced":true,"offset":100,"line":[{"start":1000,"value":"sung"}]}]}""") }
        assertEquals(Lyrics.Line(900, "sung"), new.lyrics(song)!!.lines.single())
        val old = subsonic { if ("BySongId" in it.url) """{"subsonic-response":{"status":"failed","error":{"code":0}}}""" else ok(""","lyrics":{"value":"a\nb"}""") }
        assertEquals(2, old.lyrics(song)!!.lines.size)
        assertNull(subsonic { ok() }.lyrics(song))
    }

    // --- Jellyfin

    private var token = "one"

    private fun jellyfin(answer: (Question) -> String) = Jellyfin("s", "https://x.org", "ann", "sesame", "phone", Asker {
        asked += it
        when {
            it.path() == "System/Info/Public" -> """{"Version":"10.11.0"}"""
            it.path() == "Users/AuthenticateByName" -> if ("sesame" in it.body!!) """{"AccessToken":"$token"}""" else throw Jellyfin.Refused()
            "Token=\"$token\"" !in it.headers.getValue("Authorization") -> throw Jellyfin.Refused()
            else -> answer(it)
        }
    })

    @Test fun jellyfinLogsInOnceAndAgainWhenItHasTo() = runBlocking {
        val server = jellyfin { """{"Items":[]}""" }
        assertEquals("Jellyfin 10.11.0", server.greet())
        server.genres()
        assertEquals(1, asked.count { "Authenticate" in it.url })
        token = "two"
        server.genres()
        assertEquals(2, asked.count { "Authenticate" in it.url })
        assertTrue(asked.none { "sesame" in it.url })
        val wrong = Jellyfin("s", "https://x.org", "ann", "no", "phone") { if ("Public" in it.url) """{"Version":"10.11.0"}""" else throw Jellyfin.Refused() }
        assertEquals(ServerException.Why.Login, assertFailsWith<ServerException> { runBlocking { wrong.greet() } }.why)
        assertEquals(ServerException.Why.NoServer, assertFailsWith<ServerException> { runBlocking { Jellyfin("s", "https://x.org", "a", "b", "c") { "<html>" }.greet() } }.why)
    }

    private val item = """{"Id":"1","Name":"T","Type":"Audio","Album":"Al","AlbumId":"b","AlbumArtist":"Ar","ArtistItems":[{"Name":"Ar","Id":"a"},{"Name":"Guest","Id":"g"}],"GenreItems":[{"Name":"Pop","Id":"p"}],"ProductionYear":2001,"ParentIndexNumber":2,"IndexNumber":3,"RunTimeTicks":610000000,"DateCreated":"2024-01-02T03:04:05.1234567Z","UserData":{"IsFavorite":true,"PlayCount":4},"PlaylistItemId":"e1","ChildCount":null}"""

    @Test fun jellyfinSongs() = runBlocking {
        assertEquals(Song("s", "1", "T", "Ar, Guest", "a", "Al", "b", "Ar", "Pop", "p", 2, 3, 2001, 61_000, added = 1_704_164_645_123, picture = "b", favorite = true), jellyfin { item }.song("1"))
    }

    @Test fun jellyfinPlaylistsAreEditedByEntry() = runBlocking {
        val server = jellyfin { if ("Playlists/p/Items" in it.url && it.method == "GET") """{"Items":[$item]}""" else if (it.method == "GET") """{"Id":"p","Name":"Road"}""" else "" }
        val entry = server.playlist("p").entries.single()
        server.take("p", listOf(entry))
        assertEquals("DELETE" to "e1", asked.last().method to asked.last()["EntryIds"])
        server.move("p", 0, 2)
        assertEquals("POST" to "Playlists/p/Items/e1/Move/2", asked.last().method to asked.last().path())
        // Somebody else changed the list meanwhile
        assertFailsWith<ServerException> { runBlocking { server.take("p", listOf(Entry(0, entry.song.copy(id = "other")))) } }
        server.create("New", listOf(entry.song))
        assertEquals("""{"Name":"New","Ids":["1"],"MediaType":"Audio","IsPublic":false}""", asked.last().body)
    }

    @Test fun jellyfinLyricsAndStreams() = runBlocking {
        val song = Song("s", "1", "T")
        assertEquals(listOf(Lyrics.Line(1000, "sung")), jellyfin { """{"Lyrics":[{"Text":"sung","Start":10000000}]}""" }.lyrics(song)!!.lines)
        assertFalse(jellyfin { """{"Lyrics":[{"Text":"plain"}]}""" }.lyrics(song)!!.timed)
        assertNull(jellyfin { throw ServerException(ServerException.Why.Gone, "") }.lyrics(song))
        val stream = jellyfin { "" }.stream("1")
        assertEquals("https://x.org/Audio/1/stream?static=true", stream.url)
        assertTrue("Token=\"one\"" in stream.headers.getValue("Authorization"))
    }
}
