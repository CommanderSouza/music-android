// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.core

import java.nio.charset.Charset

/** The words of a song. [Line.at] is when a line is sung, in milliseconds; null when nobody wrote it down. */
class Lyrics(lines: List<Line>) {
    data class Line(val at: Long?, val text: String)

    val lines = if (lines.all { it.at != null }) lines.sortedBy { it.at } else lines
    val timed = lines.isNotEmpty() && lines.all { it.at != null }

    /** The line that is sung at [position], or -1 before the first one. */
    fun lineAt(position: Long): Int = if (!timed) -1 else lines.indexOfLast { it.at!! <= position }

    companion object {
        private val time = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
        private val word = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")
        private val tag = Regex("\\[([a-zA-Z#]+):([^]]*)]")

        /** Reads lyrics as they are written: with the times of an LRC file, or as they come. Null when there are none. */
        fun parse(text: String): Lyrics? {
            var offset = 0L
            val timed = mutableListOf<Line>()
            val plain = mutableListOf<String>()
            for (raw in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
                val line = raw.trim().removePrefix("\uFEFF")
                val head = tag.matchEntire(line)
                if (head != null) {
                    if (head.groupValues[1].equals("offset", ignoreCase = true)) offset = head.groupValues[2].trim().toLongOrNull() ?: 0
                    continue
                }
                var rest = line
                val times = mutableListOf<Long>()
                while (true) {
                    val match = time.find(rest)?.takeIf { it.range.first == 0 } ?: break
                    val (minutes, seconds, part) = match.destructured
                    times += minutes.toLong() * 60_000 + seconds.toLong() * 1000 + if (part.isEmpty()) 0 else part.padEnd(3, '0').toLong()
                    rest = rest.substring(match.range.last + 1).trimStart()
                }
                rest = rest.replace(word, "").trim()
                if (times.isEmpty()) plain += rest else times.mapTo(timed) { Line(it, rest) }
            }
            // A positive offset shows the words earlier
            if (timed.isNotEmpty()) return Lyrics(timed.map { it.copy(at = (it.at!! - offset).coerceAtLeast(0)) })
            return fromPlain(plain)
        }

        private fun fromPlain(lines: List<String>): Lyrics? {
            val kept = lines.dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
            return if (kept.isEmpty()) null else Lyrics(kept.map { Line(null, it) })
        }

        /** The words in an MP3's `USLT` frame: an encoding, a language, a description and the text. */
        fun fromUslt(frame: ByteArray): Lyrics? {
            if (frame.size < 5) return null
            val texts = Texts(frame, frame[0].toInt(), 4)
            texts.next()
            return parse(texts.rest())
        }

        /** The words with their times in an MP3's `SYLT` frame. Times that count frames instead of milliseconds are of no use. */
        fun fromSylt(frame: ByteArray): Lyrics? {
            if (frame.size < 7 || frame[4].toInt() != 2) return null
            val texts = Texts(frame, frame[0].toInt(), 6)
            texts.next()
            val pieces = mutableListOf<Line>()
            while (texts.at < frame.size) {
                val text = texts.next()
                if (texts.at + 4 > frame.size) break
                val at = (0 until 4).fold(0L) { sum, i -> sum shl 8 or (frame[texts.at + i].toLong() and 0xFF) }
                texts.at += 4
                pieces += Line(at, text)
            }
            // Syllables come one by one, and a line break starts each new line
            if (pieces.count { it.text.startsWith("\n") } > 1) {
                val joined = mutableListOf<Line>()
                for (piece in pieces) {
                    if (piece.text.startsWith("\n") || joined.isEmpty()) joined += Line(piece.at, piece.text.removePrefix("\n"))
                    else joined[joined.lastIndex] = joined.last().let { Line(it.at, it.text + piece.text) }
                }
                return Lyrics(joined.map { Line(it.at, it.text.trim()) })
            }
            return if (pieces.isEmpty()) null else Lyrics(pieces.map { Line(it.at, it.text.trim()) })
        }
    }

    /** The texts of an ID3 frame, one after the other, each ending with a zero. */
    private class Texts(private val bytes: ByteArray, encoding: Int, var at: Int) {
        private val charset: Charset = when (encoding) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        private val wide = encoding == 1 || encoding == 2

        fun next(): String {
            val start = at
            val step = if (wide) 2 else 1
            while (at + step <= bytes.size && !(bytes[at].toInt() == 0 && (!wide || bytes[at + 1].toInt() == 0))) at += step
            val text = String(bytes, start, minOf(at, bytes.size) - start, charset)
            at = minOf(at + step, bytes.size)
            return text
        }

        fun rest(): String = String(bytes, at, bytes.size - at, charset).trimEnd('\u0000')
    }
}
