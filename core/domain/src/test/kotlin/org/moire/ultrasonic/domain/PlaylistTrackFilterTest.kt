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
    fun queryTermsCanMatchAcrossTitleArtistAndAlbum() {
        val tracks = listOf(
            track("match", title = "Blue", artist = "The Beatles", album = "Train"),
            track("miss", title = "Blue Train", artist = "Other Artist")
        )

        assertEquals(listOf("match"), tracks.filterForPlaylist("beatles train").map { it.id })
    }

    @Test
    fun missingMetadataDoesNotMatchOrCrash() {
        val tracks = listOf(track("missing"), track("hit", title = "Signal"))

        assertEquals(listOf("hit"), tracks.filterForPlaylist("signal").map { it.id })
    }

    @Test
    fun unicodeCompositionAndSpacesMatchWithoutChangingLargePlaylist() {
        val tracks = (0 until 10_000).map { index ->
            track(index.toString(), title = "Cafe\u0301 $index", artist = "БЬОРК", album = "Road")
        }
        val found = tracks.filterForPlaylist(" CAFÉ\u00a0бьорк road ")
        assertEquals(tracks.map { it.id }, found.map { it.id })
        assertEquals(10_000, tracks.size)
        assertEquals("Cafe\u0301 0", tracks.first().title)
        assertEquals(emptyList<Track>(), tracks.filterForPlaylist("unknown"))
        assertEquals(tracks, tracks.filterForPlaylist("\u00a0\t"))
    }

    private fun track(
        id: String,
        title: String? = null,
        artist: String? = null,
        album: String? = null
    ) = Track(id = id, title = title, artist = artist, album = album)
}
