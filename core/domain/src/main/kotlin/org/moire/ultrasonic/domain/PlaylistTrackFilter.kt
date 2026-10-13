package org.moire.ultrasonic.domain

/**
 * Filters an already loaded playlist without changing its order or queue contents.
 */
fun Iterable<Track>.filterForPlaylist(query: String): List<Track> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return toList()

    return filter { track ->
        track.title.matchesPlaylistQuery(normalizedQuery) ||
            track.artist.matchesPlaylistQuery(normalizedQuery) ||
            track.album.matchesPlaylistQuery(normalizedQuery)
    }
}

private fun String?.matchesPlaylistQuery(query: String): Boolean =
    this?.contains(query, ignoreCase = true) == true
