package org.moire.ultrasonic.fragment

import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.mock
import org.moire.ultrasonic.domain.Identifiable
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.domain.filterForPlaylist

class PlaylistTrackPositionTest {
    @Test
    fun tapsKeepExactOccurrenceAndIgnoreHeader() {
        val entries = listOf(mock<Identifiable>(), Track(id = "same"), Track(id = "other"),
            Track(id = "same"))
        assertEquals(0, playlistTrackPosition(entries, 1))
        assertEquals(1, playlistTrackPosition(entries, 2))
        assertEquals(2, playlistTrackPosition(entries, 3))
        assertEquals(-1, playlistTrackPosition(entries, 0))
        assertEquals(-1, playlistTrackPosition(entries, -1))
        assertEquals(-1, playlistTrackPosition(entries, entries.size))
    }

    @Test
    fun searchUsesDisplayedQueuePosition() {
        val tracks = listOf(Track(id = "hidden", title = "Other"),
            Track(id = "first", title = "Match"), Track(id = "second", title = "Match"))
        val displayed = tracks.filterForPlaylist("match")
        assertEquals(listOf("first", "second"), displayed.map { it.id })
        assertEquals(1, playlistTrackPosition(displayed, 1))
    }
}
