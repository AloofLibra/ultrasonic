package org.moire.ultrasonic.fragment

import org.junit.Test
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.moire.ultrasonic.domain.Identifiable
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.service.MediaPlayerManager

class TrackListPlaybackTest {
    @Test
    fun mixedSearchResultsPlayExactOccurrenceIncludingExternalTracks() {
        val player = mock<MediaPlayerManager>()
        val first = Track(id = "local")
        val external = Track(id = "youtube:external")
        val video = Track(id = "video", isVideo = true)
        val directory = Track(id = "directory", isDirectory = true)
        val entries = listOf(mock<Identifiable>(), first, video, directory, external,
            mock<Identifiable>(), first)
        player.playTrackList(entries, 6, "Results")
        inOrder(player) {
            verify(player).suggestedPlaylistName = "Results"
            verify(player).isShufflePlayEnabled = false
            verify(player).addToPlaylist(
                songs = listOf(first, external, first), autoPlay = false, shuffle = false,
                insertionMode = MediaPlayerManager.InsertionMode.CLEAR
            )
            verify(player).play(2)
        }
    }

    @Test
    fun stalePositionAndNonAudioRowsDoNotReplaceQueue() {
        val player = mock<MediaPlayerManager>()
        val entries = listOf(mock<Identifiable>(), Track(id = "video", isVideo = true))
        for (position in listOf(-1, 0, 1, 2)) player.playTrackList(entries, position)
        verifyNoInteractions(player)
    }
}
