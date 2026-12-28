// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.core

import java.text.Normalizer

private val marks = Regex("\\p{Mn}+")

/** [text] without accents and in small letters, to sort and to search by: *Ágætis* is found by *agaetis*. */
fun fold(text: String): String {
    if (text.all { it.code < 128 }) return text.lowercase()
    return Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").lowercase().replace("æ", "ae").replace("ø", "o").replace("ß", "ss").replace("ł", "l")
}

/** The words of a question, folded. */
fun words(query: String): List<String> = fold(query).split(' ').filter { it.isNotBlank() }

/** The letter under which [name] stands in an index, `#` for anything that is no letter. */
fun initial(name: String): Char = fold(name).firstOrNull { it.isLetterOrDigit() }?.takeIf { it.isLetter() }?.uppercaseChar() ?: '#'

fun List<Song>.sorted(order: Order, plays: (Song) -> Int = { 0 }): List<Song> = put(this, order, { it.title }) {
    when (order.by) {
        Sort.Name -> null
        Sort.Artist -> compareBy({ fold(it.artist) }, { fold(it.album) }, { it.disc }, { it.track })
        Sort.Year -> compareBy { it.year }
        Sort.Added -> compareBy { it.added }
        Sort.Plays -> compareBy(plays)
    }
}

@JvmName("sortedAlbums")
fun List<Album>.sorted(order: Order): List<Album> = put(this, order, { it.name }) {
    when (order.by) {
        Sort.Name -> null
        Sort.Artist -> compareBy({ fold(it.artist) }, { it.year })
        Sort.Year -> compareBy { it.year }
        Sort.Added -> compareBy { it.added }
        Sort.Plays -> compareBy { it.plays }
    }
}

@JvmName("sortedArtists")
fun List<Artist>.sorted(order: Order): List<Artist> = put(this, order, { it.name }) { if (order.by == Sort.Plays) compareBy { it.plays } else null }

@JvmName("sortedGenres")
fun List<Genre>.sorted(order: Order): List<Genre> = put(this, order, { it.name }) { if (order.by == Sort.Plays) compareBy { it.plays } else null }

/** By what [order] says and then by name. What has no name always comes last. */
private fun <T> put(list: List<T>, order: Order, name: (T) -> String, first: () -> Comparator<T>?): List<T> {
    val (named, nameless) = list.map { it to fold(name(it)) }.partition { it.second.isNotEmpty() }
    val byName = compareBy<Pair<T, String>> { it.second }
    val by = first()?.let { chosen ->
        val turned = if (order.down) chosen.reversed() else chosen
        Comparator<Pair<T, String>> { a, b -> turned.compare(a.first, b.first) }.then(byName)
    } ?: if (order.down) byName.reversed() else byName
    return (named.sortedWith(by) + nameless).map { it.first }
}
