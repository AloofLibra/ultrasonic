package org.moire.ultrasonic.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.verifyNoMoreInteractions
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.api.subsonic.SubsonicAPIDefinition
import org.moire.ultrasonic.api.subsonic.SubsonicAPIVersions
import org.moire.ultrasonic.api.subsonic.models.Playlist
import org.moire.ultrasonic.api.subsonic.response.SubsonicResponse
import retrofit2.Call
import retrofit2.Response

class PlaylistAppendTest {
    @Test
    fun ownedAndExplicitlyWritableSharedPlaylistsOnly() {
        assertTrue(Playlist(id = "own", owner = "family").canAppend("family"))
        assertTrue(Playlist(id = "shared", owner = "other", readonly = false).canAppend("family"))
        assertFalse(Playlist(id = "public", owner = "other", public = true).canAppend("family"))
        assertFalse(Playlist(id = "private", owner = "other").canAppend("family"))
        assertFalse(Playlist(id = "smart", owner = "family", readonly = true).canAppend("family"))
        assertFalse(Playlist(id = "unknown").canAppend("family"))
        assertFalse(Playlist(id = "own", owner = "family").canAppend("Family"))
        assertFalse(Playlist(id = "own").canAppend(""))
        assertFalse(Playlist(id = " ", owner = "family", readonly = false).canAppend("family"))
        assertFalse(Playlist(id = "og" + "a".repeat(20), name = "▸ Duplicates",
            owner = "family").canAppend("family"))
        assertTrue(Playlist(id = "og" + "a".repeat(20), name = "My playlist",
            owner = "family").canAppend("family"))
        assertFalse(Playlist(id = "action", name = "➖ Remove from my library",
            owner = "family", readonly = false).canAppend("family"))
        assertFalse(Playlist(id = "action", name = "Request a copy in FLAC",
            owner = "family").canAppend("family"))
    }

    @Test
    fun appendsExactIdsWithoutReplacingExistingEntriesOrMetadata() {
        val api = mock<SubsonicAPIDefinition>()
        val call = mock<Call<SubsonicResponse>>()
        val ids = listOf("local-track", "external:radio-track", "local-track")
        whenever(api.updatePlaylist("own", songIdsToAdd = ids)).thenReturn(call)
        whenever(call.execute()).thenReturn(Response.success(SubsonicResponse(
            SubsonicResponse.Status.OK, SubsonicAPIVersions.V1_16_0, null)))

        appendToPlaylist(api, Playlist(id = "own", owner = "family"), "family", ids)

        verify(api).updatePlaylist("own", null, null, null, ids, null)
        verifyNoMoreInteractions(api)
    }

    @Test
    fun rejectsOtherUsersPlaylistsAndEmptyTracksBeforeCallingServer() {
        val api = mock<SubsonicAPIDefinition>()
        assertThrows(IllegalArgumentException::class.java) {
            appendToPlaylist(api, Playlist(id = "other", owner = "other", public = true),
                "family", listOf("track"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            appendToPlaylist(api, Playlist(id = "action", name = "Remove from my library",
                owner = "family", readonly = false), "family", listOf("track"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            appendToPlaylist(api, Playlist(id = "own", owner = "family"), "family", emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            appendToPlaylist(api, Playlist(id = "own", owner = "family"), "family", listOf(" "))
        }
        verifyNoInteractions(api)
    }
}
