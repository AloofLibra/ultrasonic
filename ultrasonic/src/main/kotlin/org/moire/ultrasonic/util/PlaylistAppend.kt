package org.moire.ultrasonic.util

import org.moire.ultrasonic.api.subsonic.SubsonicAPIDefinition
import org.moire.ultrasonic.api.subsonic.models.Playlist
import org.moire.ultrasonic.api.subsonic.throwOnFailure

internal fun Playlist.canAppend(username: String): Boolean =
    id.isNotBlank() && username.isNotBlank() && readonly != true &&
        (owner == username || readonly == false) &&
        // shortcut: Old Octo omits readonly on generated lists; remove when its metadata is complete.
        !(readonly == null && name.startsWith("▸") && id.length == 22 &&
            (id.startsWith("or") || id.startsWith("og"))) &&
        // Octo action lists trigger requests/removal; they never retain appended songs.
        listOf("Request a copy", "Request a copy in FLAC", "Remove from my library")
            .none { name.trim().endsWith(it, ignoreCase = true) }

internal fun appendToPlaylist(
    api: SubsonicAPIDefinition,
    playlist: Playlist,
    username: String,
    songIds: List<String>
) {
    require(playlist.canAppend(username)) { "Playlist is not writable" }
    require(songIds.isNotEmpty() && songIds.all { it.isNotBlank() }) { "No valid tracks" }
    // Only songIdToAdd preserves existing entries and playlist metadata.
    api.updatePlaylist(id = playlist.id, songIdsToAdd = songIds).execute().throwOnFailure()
}
