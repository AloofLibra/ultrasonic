package org.moire.ultrasonic.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistTrackFilterTest {
    @Test
    fun blankQueryKeepsOriginalOrder() {
        val tracks = listOf(
            track("1", title = "First"),
            track("2", title = "Second")
        )

        assertEquals(listOf("1", "2"), tracks.filterForPlaylist("").map { it.id })
        assertEquals(listOf("1", "2"), tracks.filterForPlaylist("   ").map { it.id })
    }

    @Test
    fun queryMatchesTitleArtistOrAlbumIgnoringCase() {
        val tracks = listOf(
            track("title", title = "Ночной поезд"),
            track("artist", artist = "The Beatles"),
            track("album", album = "Blue Train"),
            track("other", title = "Morning")
        )

        assertEquals(listOf("title"), tracks.filterForPlaylist("ПОЕЗД").map { it.id })
        assertEquals(listOf("artist"), tracks.filterForPlaylist("beatles").map { it.id })
        assertEquals(listOf("album"), tracks.filterForPlaylist("blue").map { it.id })
        assertEquals(listOf("album"), tracks.filterForPlaylist("train").map { it.id })
    }

    @Test
    fun missingMetadataDoesNotMatchOrCrash() {
        val tracks = listOf(track("missing"), track("hit", title = "Signal"))

        assertEquals(listOf("hit"), tracks.filterForPlaylist("signal").map { it.id })
    }

    private fun track(
        id: String,
        title: String? = null,
        artist: String? = null,
        album: String? = null
    ) = Track(id = id, title = title, artist = artist, album = album)
}
