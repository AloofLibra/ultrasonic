package org.moire.ultrasonic.fragment

import org.moire.ultrasonic.domain.Identifiable
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.service.MediaPlayerManager

internal fun MediaPlayerManager.playTrackList(
    entries: List<Identifiable>,
    adapterPosition: Int,
    playlistName: String? = null
) {
    val position = playlistTrackPosition(entries, adapterPosition)
    if (position < 0) return
    suggestedPlaylistName = playlistName
    isShufflePlayEnabled = false
    addToPlaylist(
        songs = entries.filterIsInstance<Track>().filter { !it.isDirectory && !it.isVideo },
        insertionMode = MediaPlayerManager.InsertionMode.CLEAR,
        autoPlay = false,
        shuffle = false
    )
    play(position)
}
