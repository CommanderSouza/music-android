// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** Turns sound into [bars] heights between 0 and 1, low tones first. */
class Spectrum(private val bars: Int, private val size: Int = 1024) {
    private val re = FloatArray(size)
    private val im = FloatArray(size)
    private val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / (size - 1))).toFloat() }

    init {
        require(size.countOneBits() == 1)
    }

    /** [sound] holds at least [size] samples between -1 and 1, taken [rate] times a second. */
    fun of(sound: FloatArray, rate: Int): FloatArray {
        for (i in 0 until size) {
            re[i] = sound[i] * window[i]
            im[i] = 0f
        }
        transform()
        val top = minOf(HIGH, rate / 2.0)
        return FloatArray(bars) { bar ->
            // Each bar spans the same musical distance
            val from = LOW * (top / LOW).pow(bar.toDouble() / bars)
            val to = LOW * (top / LOW).pow((bar + 1.0) / bars)
            val first = (from * size / rate).toInt().coerceIn(1, size / 2 - 1)
            val last = (to * size / rate).toInt().coerceIn(first, size / 2 - 1)
            val loudest = (first..last).maxOf { hypot(re[it], im[it]) } / (size / 4f)
            // High tones carry less, so they are lifted a little
            val decibels = 20 * log10(loudest.coerceAtLeast(1e-6f)) + 3 * bar * 6f / bars
            ((decibels + RANGE) / RANGE).coerceIn(0f, 1f)
        }
    }

    /** The fast Fourier transform, in place. */
    private fun transform() {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var length = 2
        while (length <= size) {
            val angle = -2 * PI / length
            for (k in 0 until length / 2) {
                val c = cos(angle * k).toFloat()
                val s = sin(angle * k).toFloat()
                for (i in k until size step length) {
                    val o = i + length / 2
                    val x = re[o] * c - im[o] * s
                    val y = re[o] * s + im[o] * c
                    re[o] = re[i] - x
                    im[o] = im[i] - y
                    re[i] += x
                    im[i] += y
                }
            }
            length *= 2
        }
    }

    private companion object {
        const val LOW = 50.0
        const val HIGH = 16_000.0
        const val RANGE = 60f
    }
}
