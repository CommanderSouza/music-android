package local.music.core

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayingTest {
    @Test fun aMixtureStartsWithTheChosenSongAndHasAll() {
        repeat(20) { seed ->
            val order = Mixed.start(10, 4, Random(seed))
            assertEquals(4, order.first())
            assertEquals((0 until 10).toList(), order.sorted())
        }
        assertEquals(3, Mixed.start(3, -1, Random(1)).size)
        assertEquals(0, Mixed.start(0, 0, Random(1)).size)
    }

    @Test fun nextIsNextAlsoWhenMixed() {
        // Plays 2, then 0, then 1; two songs come in right behind place 2
        assertEquals(listOf(2, 3, 4, 0, 1), Mixed.insert(intArrayOf(2, 0, 1), 3, 2, 2, Random(1)).toList())
        assertEquals(listOf(0, 1, 3, 2), Mixed.insert(intArrayOf(0, 2, 1), 1, 1, 0, Random(1)).toList())
    }

    @Test fun whatIsAddedAtTheEndIsStillToCome() {
        repeat(50) { seed ->
            // 1 was played and 0 plays now, so nothing new may land before that
            val order = Mixed.insert(intArrayOf(1, 0, 2), 3, 2, 0, Random(seed)).toList()
            assertEquals(listOf(1, 0), order.take(2))
            assertEquals((0 until 5).toList(), order.sorted())
        }
    }

    @Test fun removingClosesTheGap() {
        assertEquals(listOf(2, 0, 1), Mixed.remove(intArrayOf(3, 1, 0, 2), 1, 2).toList())
        assertEquals(emptyList(), Mixed.remove(intArrayOf(1, 0), 0, 2).toList())
    }

    @Test fun halfAMinuteCountsAndPausesDoNot() {
        var now = 0L
        val listened = Listened { now }
        assertNull(listened.left())
        listened.start(200_000)
        listened.playing(true)
        assertEquals(30_000, listened.left())
        now = 10_000
        listened.playing(false)
        assertNull(listened.left())
        now = 90_000
        listened.playing(true)
        assertEquals(20_000, listened.left())
        now = 110_000
        assertEquals(0, listened.left())
        listened.count()
        assertNull(listened.left())
        listened.start(20_000)
        listened.playing(true)
        assertEquals(10_000, listened.left())
    }

    @Test fun aToneLiftsItsBar() {
        val rate = 44_100
        fun loudest(hertz: Double) = Spectrum(24).of(FloatArray(1024) { (0.8 * sin(2 * PI * hertz * it / rate)).toFloat() }, rate).let { bars -> bars.indices.maxBy { bars[it] } }
        assertTrue(loudest(100.0) < 5)
        assertTrue(loudest(1000.0) in 11..14, "${loudest(1000.0)}")
        assertTrue(loudest(10_000.0) > 19)
        assertTrue(Spectrum(24).of(FloatArray(1024), rate).all { it == 0f })
    }
}
