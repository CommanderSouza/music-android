package local.music.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CatalogueTest {
    private fun song(id: Int, title: String, artist: String, album: String, track: Int = 0, disc: Int = 0, albumArtist: String = "", genre: String = "", year: Int = 0, added: Long = 0) = Song(
        PHONE, "$id", title, artist, if (artist.isEmpty()) "" else "a$artist", album, "b$album", albumArtist, genre, if (genre.isEmpty()) "" else "g$genre", disc, track, year, 1000, path = "/music/$id.flac", added = added,
    )

    private val songs = listOf(
        song(1, "Zebra", "Ána", "First", 2, 1, genre = "Folk", year = 1999, added = 5), song(2, "Água", "Ána", "First", 1, 1, genre = "Folk", year = 1999, added = 5),
        song(3, "Coda", "Ána", "First", 1, 2, genre = "Folk"), song(4, "Mix", "Bruno", "Party", 1, albumArtist = "Various"), song(5, "Remix", "Ána", "Party", 2, albumArtist = "Various", added = 9), song(6, "", "", ""),
    )
    private val all = Catalogue(songs, { mapOf("5" to 7, "1" to 2)[it.id] ?: 0 }, { if (it.id == "4") 50 else if (it.id == "1") 40 else 0 })

    @Test fun albumsAreWhatTheSongsSay() {
        val first = all.album("bFirst")!!
        assertEquals(listOf("Água", "Zebra", "Coda"), first.songs.map { it.title })
        assertEquals("Ána", first.album.artist)
        assertEquals("aÁna", first.album.artistId)
        assertEquals(1999, first.album.year)
        assertEquals("Various", all.album("bParty")!!.album.artist)
        assertEquals("", all.album("bParty")!!.album.artistId)
    }

    @Test fun anArtistHasOwnAlbumsAndGuestSongs() {
        val page = all.artist("aÁna")!!
        assertEquals(listOf("First"), page.albums.map { it.name })
        assertEquals(listOf("Party"), page.also.map { it.name })
        assertEquals(4, page.songs.size)
        assertNull(all.artist("nobody"))
    }

    @Test fun songsWithoutAGenreHaveAPageToo() {
        val none = all.genres.first { it.name.isEmpty() }
        assertEquals(3, all.genre(none.id)!!.songs.size)
        assertEquals(3, all.genre("gFolk")!!.songs.size)
    }

    @Test fun searchNeedsAllWordsAndNoAccents() {
        assertEquals(listOf("Água"), all.search("agua").songs.map { it.title })
        assertEquals(listOf("Remix"), all.search("remix ana").songs.map { it.title })
        assertEquals(listOf("Ána"), all.search("ÁNA").artists.map { it.name })
        assertEquals(emptyList(), all.search("ana zzz").songs)
        // What starts with the word comes before what only has it
        assertEquals(listOf("Mix", "Remix"), all.search("mix").songs.map { it.title })
        assertEquals(true, all.search("  ").none)
    }

    @Test fun sortingPutsTheNamelessLast() {
        assertEquals(listOf("Água", "Coda", "Mix", "Remix", "Zebra", ""), songs.sorted(Order()).map { it.title })
        assertEquals(listOf("Zebra", "Remix", "Mix", "Coda", "Água", ""), songs.sorted(Order(down = true)).map { it.title })
        assertEquals("Remix", songs.sorted(Order(Sort.Plays, true), all.plays).first().title)
        assertEquals("Party", all.albums.sorted(Order(Sort.Added, true)).first().name)
    }

    @Test fun theStartPageKnowsWhatWasPlayed() {
        val shelves = all.shelves(1).associate { it.about to it.items.map { item -> item.name } }
        assertEquals(listOf("Party", "First"), shelves[Shelf.About.PlayedLately])
        assertEquals(listOf("Party", "First"), shelves[Shelf.About.MostPlayedAlbums])
        assertEquals(listOf("Ána"), shelves[Shelf.About.MostPlayedArtists])
        assertEquals(all.shelves(7).map { it.items.map(Item::key) }, all.shelves(7).map { it.items.map(Item::key) })
        assertEquals(emptyList(), Catalogue(emptyList()).shelves(1))
    }

    @Test fun aSongIsFoundAgainAfterAndroidCountedAnew() {
        assertEquals("1", all.find(songs[0].ref)?.id)
        // Another number, the same file
        assertEquals("1", all.find(Ref("99", "/music/1.flac", "Zebra"))?.id)
        // The number belongs to another song now, and the file is where it was
        assertEquals("1", all.find(Ref("2", "/music/1.flac", "Zebra"))?.id)
        // Moved, but still itself
        assertEquals("1", all.find(Ref("1", "/old/1.flac", "Zebra"))?.id)
        assertNull(all.find(Ref("1", "/old/x.flac", "Something else")))
    }

    @Test fun keysKeepSlashes() {
        val key = Key("srv", Kind.Genre, "R&B/Soul")
        assertEquals(key, Key.parse(key.toString()))
        assertNull(Key.parse("srv/genre/"))
        assertNull(Key.parse("srv/nothing/1"))
        assertNull(Key.parse("list/albums"))
    }

    @Test fun lettersOfAnIndex() {
        assertEquals('A', initial("água"))
        assertEquals('#', initial("1999"))
        assertEquals('Z', initial("(zebra)"))
        assertEquals('#', initial("..."))
    }
}
