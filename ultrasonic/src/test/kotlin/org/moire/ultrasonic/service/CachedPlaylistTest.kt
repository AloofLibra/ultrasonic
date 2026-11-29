package org.moire.ultrasonic.service

import android.app.Application
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.MetaDatabase
import org.moire.ultrasonic.data.ServerSetting
import org.moire.ultrasonic.domain.MusicDirectory
import org.moire.ultrasonic.domain.Playlist
import org.moire.ultrasonic.domain.Track
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class CachedPlaylistTest {
    private lateinit var store: PlaylistStore
    private lateinit var scope: String
    private val remote = mock<MusicService>()
    private lateinit var service: CachedMusicService
    private var background: CountDownLatch? = null

    @Before
    fun setup() {
        val context = RuntimeEnvironment.getApplication()
        java.io.File(context.filesDir, "playlists").deleteRecursively()
        store = PlaylistStore(context)
        val server = mock<ServerSetting>()
        whenever(server.id).thenReturn(7)
        whenever(server.url).thenReturn("https://server.test")
        whenever(server.userName).thenReturn("listener")
        scope = PlaylistStore.scope(server)
        val provider = mock<ActiveServerProvider>()
        val database = mock<MetaDatabase>()
        whenever(provider.getActiveServer()).thenReturn(server)
        whenever(provider.getActiveMetaDatabase()).thenReturn(database)
        whenever(database.artistDao()).thenReturn(mock())
        whenever(database.albumDao()).thenReturn(mock())
        whenever(database.indexDao()).thenReturn(mock())
        whenever(database.musicFoldersDao()).thenReturn(mock())
        stopKoin()
        startKoin { modules(module { single { provider }; single { store } }) }
        service = CachedMusicService(remote)
    }

    @After
    fun teardown() {
        background?.await(3, TimeUnit.SECONDS)
        // The background call may still be unwinding after the mocked request throws.
        synchronized(service) { /* Wait until the background synchronization exits. */ }
        stopKoin()
    }

    @Test
    fun successfulRefreshPersistsWholePlaylistsAndRemovesDeletedMembership() {
        store.update(scope) { LocalPlaylists(listOf(Playlist("old", "Old")),
            mapOf("old" to listOf(Track("removed")))) }
        val playlist = Playlist("1", "Music")
        val tracks = listOf(Track("b", serverId = 7), Track("a", serverId = 7))
        whenever(remote.getPlaylists(true)).thenReturn(listOf(playlist))
        whenever(remote.getPlaylist("1", "Music")).thenReturn(MusicDirectory().apply { addAll(tracks) })
        assertEquals(listOf(playlist), service.getPlaylists(true))
        assertEquals(tracks, store.load(scope)!!.tracks["1"])
        assertNull(store.load(scope)!!.tracks["old"])
    }

    @Test
    fun offlineRefreshAndOpeningPlaylistKeepLocalMetadata() {
        val playlist = Playlist("1", "Music")
        val tracks = listOf(Track("a", serverId = 7, title = "Offline"))
        store.update(scope) { LocalPlaylists(listOf(playlist), mapOf("1" to tracks)) }
        background = CountDownLatch(1)
        whenever(remote.getPlaylists(true)).thenAnswer {
            background!!.countDown()
            throw IOException("offline")
        }
        assertEquals(listOf(playlist), service.getPlaylists(true))
        background = CountDownLatch(1)
        assertEquals(tracks, service.getPlaylist("1", "Music").getTracks())
        assertTrue(background!!.await(3, TimeUnit.SECONDS))
        assertEquals(tracks, store.load(scope)!!.tracks["1"])
    }
}
