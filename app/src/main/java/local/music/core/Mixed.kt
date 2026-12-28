// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.core

import kotlin.random.Random

/** The order of a shuffled queue: which place of the list is played when. */
object Mixed {
    /** Everything mixed, but [first] first, so that no song is left out. */
    fun start(size: Int, first: Int, random: Random): IntArray {
        if (size == 0) return IntArray(0)
        val rest = (0 until size).filter { it != first }.shuffled(random)
        return (if (first in 0 until size) listOf(first) + rest else rest).toIntArray()
    }

    /**
     * [count] songs came into the list at place [at] while the one at [current] plays. Right behind that one they were meant
     * to be next, and are; anywhere else they are mixed into what is still to come.
     */
    fun insert(order: IntArray, at: Int, count: Int, current: Int, random: Random): IntArray {
        val moved = order.map { if (it >= at) it + count else it }.toMutableList()
        val new = at until at + count
        val now = moved.indexOf(if (current >= at) current + count else current)
        if (now >= 0 && at == current + 1) moved.addAll(now + 1, new.toList())
        else for (place in new) moved.add(random.nextInt(now + 1, moved.size + 1), place)
        return moved.toIntArray()
    }

    /** The places [from] until [to] are gone from the list. */
    fun remove(order: IntArray, from: Int, to: Int): IntArray =
        order.filter { it !in from until to }.map { if (it >= to) it - (to - from) else it }.toIntArray()
}
