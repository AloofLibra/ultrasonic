package org.moire.ultrasonic.service

import android.app.Application
import android.content.Context
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.PriorityBlockingQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.MetaDatabase
import org.moire.ultrasonic.data.TrackDao
import org.moire.ultrasonic.di.OFFLINE_MUSIC_SERVICE
import org.moire.ultrasonic.di.ONLINE_MUSIC_SERVICE
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.util.FileUtil
import org.moire.ultrasonic.util.FileUtil.getCompleteFile
import org.moire.ultrasonic.util.FileUtil.getPinnedFile
import org.moire.ultrasonic.util.Settings
import org.moire.ultrasonic.util.Storage
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class DownloadServiceTest {
    private var previousApp: UApp? = null
    private var previousDirectory: File? = null
    private lateinit var directory: File
    private lateinit var offlineTracks: TrackDao

    @Before
    fun setup() {
        val application = RuntimeEnvironment.getApplication()
        val context = mock<Context>()
        whenever(context.getString(any())).thenAnswer { "setting-${it.arguments[0]}" }
        whenever(context.getSharedPreferences(any(), any())).thenReturn(
            application.getSharedPreferences("download-service-test", 0)
        )
        whenever(context.applicationContext).thenReturn(context)
        previousApp = UApp.instance
        previousDirectory = FileUtil.cachedUltrasonicDirectory
        UApp.instance = mock<UApp>().also { whenever(it.applicationContext).thenReturn(context) }
        directory = File(application.cacheDir, "download-service-test").apply { mkdirs() }
        FileUtil.cachedUltrasonicDirectory = directory
        Settings.customCacheLocation = false
        Storage.reset()
        val provider = mock<ActiveServerProvider>()
        val database = mock<MetaDatabase>()
        whenever(provider.offlineMetaDatabase).thenReturn(database)
        offlineTracks = mock()
        whenever(database.trackDao()).thenReturn(offlineTracks)
        stopKoin()
        startKoin { modules(module { single { provider } }) }
    }

    @After
    fun teardown() {
        queue().clear()
        directory.deleteRecursively()
        UApp.instance = previousApp
        FileUtil.cachedUltrasonicDirectory = previousDirectory
        Storage.reset()
        stopKoin()
    }

    @Test
    fun existingFilesAreSkippedAndCachedFileCanBePinnedWithoutRequeueing() {
        val cached = Track("cached", title = "Cached", artist = "Artist", suffix = "mp3")
        val fresh = Track("fresh", title = "Fresh", artist = "Artist", suffix = "mp3")
        File(cached.getCompleteFile()).apply { parentFile!!.mkdirs(); writeText("audio") }

        assertEquals(listOf(fresh), companionCall("removeDownloadedTracksFromList", listOf(cached, fresh)))
        assertEquals(listOf(fresh), companionCall("setSaveFlagForTracks", true, listOf(cached, fresh)))
        assertTrue(Storage.isPathExists(cached.getPinnedFile()))
        assertFalse(Storage.isPathExists(cached.getCompleteFile()))
        assertEquals(listOf(fresh), companionCall("setSaveFlagForTracks", true, listOf(cached, fresh)))
        verify(offlineTracks, times(2)).insert(cached)
    }

    @Test
    fun retryIsQueuedBeforeNextTracksAreProcessed() {
        val item = DownloadableTrack(Track("retry", title = "Retry"), true, 0, 0)
        val service = mock<DownloadService>()
        var processed = false
        doAnswer {
            assertEquals(item, queue().peek())
            assertEquals(1, item.tryCount)
            processed = true
            null
        }.whenever(service).processNextTracks()

        DownloadService::class.java.getDeclaredMethod(
            "downloadStateChangedCallback", DownloadableTrack::class.java,
            DownloadState::class.java, Integer::class.java
        ).apply { isAccessible = true }.invoke(service, item, DownloadState.RETRYING, null)

        assertTrue(processed)
    }

    @Test
    fun offlineTrackIsSavedBeforeOptionalMetadataFailure() {
        val music = mock<MusicService>()
        val provider = mock<ActiveServerProvider>()
        val database = mock<MetaDatabase>()
        val tracks = mock<TrackDao>()
        whenever(provider.getActiveMetaDatabase()).thenReturn(database)
        whenever(provider.offlineMetaDatabase).thenReturn(database)
        whenever(database.trackDao()).thenReturn(tracks)
        whenever(database.artistDao()).thenReturn(mock())
        doThrow(IOException("metadata unavailable")).whenever(music).getArtists(true)
        stopKoin()
        startKoin { modules(module {
            single<MusicService>(named(OFFLINE_MUSIC_SERVICE)) { music }
            single<MusicService>(named(ONLINE_MUSIC_SERVICE)) { music }
            single { provider }
        }) }
        val track = Track("downloaded", artistId = "artist")
        val task = DownloadTask(DownloadableTrack(track, true, 0, 0),
            CoroutineScope(Dispatchers.Unconfined)) { _, _, _ -> }
        try {
            DownloadTask::class.java.getDeclaredMethod("cacheMetadataAndArtwork", Track::class.java)
                .apply { isAccessible = true }.invoke(task, track)
            throw AssertionError("Expected optional metadata request to fail")
        } catch (error: InvocationTargetException) {
            assertTrue(error.cause is IOException)
        }
        inOrder(tracks, music) {
            verify(tracks).insert(track)
            verify(music).getArtists(true)
        }
    }

    @Test
    fun temporaryWindowEvictsOldAudioAndKeepsSavedTracks() {
        val cleaner = org.moire.ultrasonic.util.CacheCleaner()
        org.koin.core.context.loadKoinModules(module {
            single<org.moire.ultrasonic.util.CacheCleaner> { mock() }
        })
        val old = Track("old", title = "Old", suffix = "mp3")
        val current = Track("current", title = "Current", suffix = "mp3")
        val saved = Track("saved", title = "Saved", suffix = "mp3")
        for (path in listOf(old.getCompleteFile(), current.getCompleteFile(), saved.getPinnedFile())) {
            File(path).apply { parentFile!!.mkdirs(); writeText("audio") }
        }
        queue().add(DownloadableTrack(old, false, 0, 0))
        queue().add(DownloadableTrack(saved, true, 0, 1))
        try {
            DownloadService.setTemporaryTracks(listOf(current))
            assertEquals(listOf(saved.id), queue().map { it.id })
            cleaner.javaClass.getDeclaredMethod("backgroundSpaceCleanup")
                .apply { isAccessible = true }.invoke(cleaner)
            assertFalse(File(old.getCompleteFile()).exists())
            assertTrue(File(current.getCompleteFile()).exists())
            assertTrue(File(saved.getPinnedFile()).exists())
        } finally {
            DownloadService.setTemporaryTracks(emptyList())
        }
    }

    @Test
    fun cachedPlaybackSupportsSeekAndReusingSourceAfterCacheMiss() {
        val track = Track("cached", title = "Seek", suffix = "mp3")
        File(track.getCompleteFile()).apply { parentFile!!.mkdirs(); writeText("0123456789") }
        val upstream = mock<androidx.media3.datasource.DataSource>()
        whenever(upstream.open(any())).thenReturn(42L)
        whenever(upstream.read(any(), any(), any())).thenReturn(1)
        val source = org.moire.ultrasonic.data.CachedDataSource(upstream)
        val cachedSpec = androidx.media3.datasource.DataSpec.Builder()
            .setUri("cached|0|${track.getPinnedFile()}").setPosition(4).setLength(2).build()
        try {
            assertEquals(2L, source.open(cachedSpec))
            val buffer = ByteArray(10)
            assertEquals(2, source.read(buffer, 0, buffer.size))
            assertEquals("45", String(buffer, 0, 2))
            assertEquals(androidx.media3.common.C.RESULT_END_OF_INPUT,
                source.read(buffer, 0, buffer.size))
            source.close()
            val missing = androidx.media3.datasource.DataSpec.Builder()
                .setUri("missing|0|${directory.absolutePath}/missing.mp3").build()
            assertEquals(42L, source.open(missing))
            assertEquals(1, source.read(buffer, 0, buffer.size))
            verify(upstream).open(missing)
            verify(upstream).read(buffer, 0, buffer.size)
        } finally {
            source.close()
        }
    }

    @Test
    fun preloadIsSmallEvenWithLegacyUnlimitedPreference() {
        val key = "setting-${org.moire.ultrasonic.R.string.setting_key_preload_count}"
        Settings.preferences.edit().remove(key).commit()
        assertEquals(3, Settings.preloadCount)
        for (value in listOf("-1", "1000", "5")) {
            Settings.preferences.edit().putString(key, value).commit()
            assertEquals(3, Settings.preloadCount)
        }
        Settings.preferences.edit().putString(key, "1").commit()
        assertEquals(1, Settings.preloadCount)
        Settings.preferences.edit().remove(key).commit()
    }

    @Test
    fun emptyDownloadServiceStopsWithoutWaitingForNetwork() {
        val cleaner = mock<org.moire.ultrasonic.util.CacheCleaner>()
        org.koin.core.context.loadKoinModules(module { single { cleaner } })
        queue().clear()
        val service = org.mockito.kotlin.spy(DownloadService())
        org.mockito.kotlin.doNothing().whenever(service).stopSelf()
        service.processNextTracks()
        verify(cleaner).cleanSpace()
        verify(service).stopSelf()
    }

    @Test
    fun ramCacheBoundsBytesAndDoesNotPublishOversizedOrFailedAudio() = kotlinx.coroutines.runBlocking {
        val cache = MemoryAudioCache(10)
        val tracks = listOf("large", "a", "b").map { Track(it, title = it, suffix = "mp3") }
        var calls = 0
        val fetch: (Track, Int) -> java.io.InputStream = { track, rate ->
            assertEquals(256, rate)
            calls++
            (when (track.id) { "large" -> "12345678901"; "a" -> "abcd"; else -> "123456" })
                .byteInputStream()
        }
        cache.prefetch(tracks, 256, fetch)!!.join()
        assertEquals(10L, cache.allocatedBytes)
        assertEquals(null, cache.open(MemoryAudioCache.key(tracks[0], 256)))
        assertEquals("abcd", cache.open(MemoryAudioCache.key(tracks[1], 256))!!.first
            .bufferedReader().use { it.readText() })
        cache.prefetch(tracks, 256, fetch)!!.join()
        assertEquals(3, calls)
        val reader = cache.open(MemoryAudioCache.key(tracks[2], 256))!!.first
        cache.clear()
        assertEquals(0L, cache.allocatedBytes)
        assertEquals("123456", reader.bufferedReader().use { it.readText() })
        cache.prefetch(listOf(tracks[0]), 256) { _, _ ->
            object : java.io.InputStream() {
                override fun read(): Int = throw IOException("disconnected")
            }
        }!!.join()
        assertEquals(null, cache.open(MemoryAudioCache.key(tracks[0], 256)))
        assertEquals(0L, cache.allocatedBytes)
        assertFalse(directory.walkTopDown().any { it.isFile })
    }

    @Test
    fun ramPlaybackWorksOfflineWithSeekAndEvictsAtWindowChange() = kotlinx.coroutines.runBlocking {
        val cache = MemoryAudioCache.instance
        cache.clear()
        val track = Track("ram", serverId = 7, title = "RAM", suffix = "mp3")
        val key = MemoryAudioCache.key(track, 256)
        cache.prefetch(listOf(track), 256) { _, _ -> "0123456789".byteInputStream() }!!.join()
        val upstream = mock<androidx.media3.datasource.DataSource>()
        val source = org.moire.ultrasonic.data.CachedDataSource(upstream)
        try {
            val spec = androidx.media3.datasource.DataSpec.Builder()
                .setUri(key).setPosition(4).setLength(2).build()
            assertEquals(2L, source.open(spec))
            val buffer = ByteArray(8)
            assertEquals(2, source.read(buffer, 0, 8))
            assertEquals("45", String(buffer, 0, 2))
            org.mockito.kotlin.verifyNoInteractions(upstream)
            assertFalse(File(track.getCompleteFile()).exists())
            assertFalse(File(track.getPinnedFile()).exists())
            cache.retain(listOf("another-window"))
            assertEquals(null, cache.open(key))
            assertEquals(0L, cache.allocatedBytes)
            assertTrue(key != MemoryAudioCache.key(track.copy(serverId = 8), 256))
            assertTrue(key != MemoryAudioCache.key(track, 128))
        } finally {
            source.close()
            cache.clear()
        }
    }

    @Test
    fun clearingRamCacheClosesAnActiveNetworkRead() = kotlinx.coroutines.runBlocking {
        val cache = MemoryAudioCache(1024)
        val reading = java.util.concurrent.CountDownLatch(1)
        val closed = java.util.concurrent.CountDownLatch(1)
        val job = cache.prefetch(listOf(Track("slow", title = "Slow")), 256) { _, _ ->
            object : java.io.InputStream() {
                override fun read(): Int {
                    reading.countDown()
                    check(closed.await(3, java.util.concurrent.TimeUnit.SECONDS))
                    throw IOException("closed")
                }
                override fun close() { closed.countDown() }
            }
        }!!
        try {
            assertTrue(reading.await(3, java.util.concurrent.TimeUnit.SECONDS))
            cache.clear()
            kotlinx.coroutines.withTimeout(3000) { job.join() }
            assertEquals(0L, cache.allocatedBytes)
            assertEquals(0L, closed.count)
        } finally { cache.clear() }
    }

    private fun companionCall(name: String, vararg arguments: Any): Any? {
        val method = DownloadService.Companion.javaClass.declaredMethods.single { it.name == name }
        return method.apply { isAccessible = true }.invoke(DownloadService.Companion, *arguments)
    }

    @Suppress("UNCHECKED_CAST")
    private fun queue(): PriorityBlockingQueue<DownloadableTrack> = DownloadService::class.java
        .getDeclaredField("downloadQueue").apply { isAccessible = true }.get(null)
        as PriorityBlockingQueue<DownloadableTrack>
}
