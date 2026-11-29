package org.moire.ultrasonic.service

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.moire.ultrasonic.domain.Playlist
import org.moire.ultrasonic.domain.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class PlaylistStoreTest {
    @Test
    fun `playlist membership order and metadata survive restart and remain scoped`() {
        val context = RuntimeEnvironment.getApplication()
        java.io.File(context.filesDir, "playlists").deleteRecursively()
        val a = Track("a", serverId = 7, title = "Первый", path = "artist/album/a.flac")
        val b = Track("b", serverId = 7, title = "Second")
        var store = PlaylistStore(context)
        run {
            store.update("server-a") {
                LocalPlaylists(listOf(Playlist("1", "Mix"), Playlist("2", "Mix")),
                    mapOf("1" to listOf(b, a, b), "2" to listOf(a)))
            }
            store.update("server-b") {
                LocalPlaylists(listOf(Playlist("1", "Other")), mapOf("1" to emptyList()))
            }
        }
        store = PlaylistStore(context)
        run {
            val lists = store.offlinePlaylists()
            assertEquals(3, lists.size)
            assertEquals(3, lists.map { it.id }.distinct().size)
            assertEquals(listOf(b, a, b), store.offlineTracks("local/server-a/1"))
            assertEquals(listOf(a), store.offlineTracks("local/server-a/2"))
            assertEquals(emptyList<Track>(), store.offlineTracks("local/server-b/1"))
            assertNull(store.offlineTracks("legacy"))
            store.update("server-a") { old ->
                old.copy(playlists = old.playlists.filterNot { it.id == "1" },
                    tracks = old.tracks - "1")
            }
            assertNull(store.offlineTracks("local/server-a/1"))
            assertEquals(listOf(a), store.offlineTracks("local/server-a/2"))
        }
    }
    @Test
    fun largePlaylistHasNoDatabaseCursorWindowLimit() {
        val context = RuntimeEnvironment.getApplication()
        java.io.File(context.filesDir, "playlists").deleteRecursively()
        val tracks = (1..10000).map { Track("$it", title = "Track $it " + "x".repeat(250)) }
        PlaylistStore(context).update("large") {
            LocalPlaylists(listOf(Playlist("1", "Library")), mapOf("1" to tracks))
        }
        assertTrue(java.io.File(context.filesDir, "playlists/large.bin").length() > 2 * 1024 * 1024)
        assertEquals(tracks, PlaylistStore(context).offlineTracks("local/large/1"))
    }

    @Test
    fun unchangedSynchronizationDoesNotRewriteFlash() {
        val context = RuntimeEnvironment.getApplication()
        java.io.File(context.filesDir, "playlists").deleteRecursively()
        val store = PlaylistStore(context)
        store.update("same") { LocalPlaylists(listOf(Playlist("1", "Music"))) }
        val file = java.io.File(context.filesDir, "playlists/same.bin")
        assertTrue(file.setLastModified(123000L))
        store.update("same") { it.copy(playlists = it.playlists.toList()) }
        assertEquals(123000L, file.lastModified())
    }

}
