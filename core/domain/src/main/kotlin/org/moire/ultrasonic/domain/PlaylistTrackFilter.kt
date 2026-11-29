package org.moire.ultrasonic.domain

import java.text.Normalizer

/**
 * Filters an already loaded playlist without changing its order or queue contents.
 */
fun Iterable<Track>.filterForPlaylist(query: String): List<Track> {
    val terms = Normalizer.normalize(query, Normalizer.Form.NFC)
        .split(Regex("[\\s\\p{Z}]+")).filter(String::isNotEmpty)
    if (terms.isEmpty()) return toList()

    return filter { track ->
        val fields = listOfNotNull(track.title, track.artist, track.album)
            .map { Normalizer.normalize(it, Normalizer.Form.NFC) }
        terms.all { term -> fields.any { it.contains(term, ignoreCase = true) } }
    }
}
