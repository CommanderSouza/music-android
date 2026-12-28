// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.core

/**
 * Tells when a song counts as listened to: after half a minute, or half of a shorter song. Pauses do not count, and each song
 * counts once, however often one jumps about in it. The idea is Twelve's.
 */
class Listened(private val now: () -> Long) {
    private var need = 0L
    private var heard = 0L
    private var since: Long? = null
    private var done = true

    /** A new song starts; its [duration] is in milliseconds, 0 if unknown. */
    fun start(duration: Long) {
        need = if (duration in 1 until 2 * ENOUGH) duration / 2 else ENOUGH
        heard = 0
        since = null
        done = false
    }

    fun playing(on: Boolean) {
        since?.let { heard += now() - it }
        since = if (on) now() else null
    }

    /** How long it still has to play, or null when there is nothing to wait for. */
    fun left(): Long? = if (done || since == null) null else (need - heard - (now() - since!!)).coerceAtLeast(0)

    fun count() {
        done = true
    }

    private companion object {
        const val ENOUGH = 30_000L
    }
}
