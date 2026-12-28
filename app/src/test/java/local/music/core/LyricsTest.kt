package local.music.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsTest {
    @Test fun readsLrc() {
        val lyrics = Lyrics.parse("[ar:Someone]\n[offset:+500]\n[00:12.00]One <00:12.50>word\r\n[00:20.5][01:02.345]Chorus\n\n[00:16.00]")!!
        assertTrue(lyrics.timed)
        assertEquals(listOf(11_500L to "One word", 15_500L to "", 20_000L to "Chorus", 61_845L to "Chorus"), lyrics.lines.map { it.at to it.text })
        assertEquals(-1, lyrics.lineAt(0))
        assertEquals(0, lyrics.lineAt(11_500))
        assertEquals(3, lyrics.lineAt(999_999))
    }

    @Test fun readsPlainWords() {
        val lyrics = Lyrics.parse("\n\nOne [x2]\n\nTwo\n")!!
        assertFalse(lyrics.timed)
        assertEquals(listOf("One [x2]", "", "Two"), lyrics.lines.map { it.text })
        assertEquals(-1, lyrics.lineAt(5))
        assertNull(Lyrics.parse(" \n[ar:Nobody]\n"))
    }

    @Test fun readsUslt() {
        assertEquals("Olá", Lyrics.fromUslt(byteArrayOf(3) + "por".toByteArray() + byteArrayOf(0) + "Olá".toByteArray())!!.lines.single().text)
        val wide = byteArrayOf(1) + "eng".toByteArray() + "x".toByteArray(Charsets.UTF_16) + byteArrayOf(0, 0) + "Ő\nb".toByteArray(Charsets.UTF_16)
        assertEquals(listOf("Ő", "b"), Lyrics.fromUslt(wide)!!.lines.map { it.text })
        assertNull(Lyrics.fromUslt(byteArrayOf(3, 1)))
        assertNull(Lyrics.fromUslt(byteArrayOf(3) + "eng".toByteArray() + "no end".toByteArray()))
    }

    @Test fun readsSylt() {
        fun at(ms: Int) = byteArrayOf((ms shr 24).toByte(), (ms shr 16).toByte(), (ms shr 8).toByte(), ms.toByte())
        val head = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(2, 1, 0)
        val lines = Lyrics.fromSylt(head + "One".toByteArray() + 0 + at(1000) + "Two".toByteArray() + 0 + at(70_000))!!
        assertEquals(listOf(1000L to "One", 70_000L to "Two"), lines.lines.map { it.at to it.text })
        val syllables = Lyrics.fromSylt(head + "\nHel".toByteArray() + 0 + at(1000) + "lo".toByteArray() + 0 + at(1200) + "\nyou".toByteArray() + 0 + at(2000))!!
        assertEquals(listOf(1000L to "Hello", 2000L to "you"), syllables.lines.map { it.at to it.text })
        assertNull(Lyrics.fromSylt(byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(1, 1, 0)))
    }
}
