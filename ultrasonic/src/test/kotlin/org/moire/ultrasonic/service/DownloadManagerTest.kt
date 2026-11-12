/*
 * DownloadManagerTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.content.Context
import android.os.Environment
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.LocalMediaCatalogDao
import org.moire.ultrasonic.data.MetaDatabase
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.subsonic.ImageLoaderProvider
import org.moire.ultrasonic.util.CacheCleaner
import org.moire.ultrasonic.util.FileUtil
import org.moire.ultrasonic.util.FileUtil.getCompleteFile
import org.moire.ultrasonic.util.Storage
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowEnvironment

/**
 * Verifies the queue management of the injectable [DownloadManager]: enqueueing and
 * deduplication, state reporting, cleanup, and the download state callback transitions.
 *
 * Robolectric is required because the manager uses storage paths and Android settings.
 * No service is attached for most tests, so enqueued tracks stay in the queue and no
 * download tasks are started against the mocked MusicServiceFactory.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DownloadManagerTest {

    private class FakeHost : DownloadManager.Host {
        var drainedCount = 0
        var storageAvailable = true
        var storageChecks = 0

        override val isExternalStorageAvailable: Boolean
            get() {
                storageChecks++
                return storageAvailable
            }

        override fun onDownloadsDrained() {
            drainedCount++
        }
    }

    private val activeServerProvider: ActiveServerProvider = mock()
    private val cacheCleaner: CacheCleaner = mock()
    private val musicServiceFactory: MusicServiceFactory = mock()
    private val imageLoaderProvider: ImageLoaderProvider = mock()
    private val serviceController: DownloadServiceController = mock()
    private val metaDatabase: MetaDatabase = mock()
    private val catalogDao: LocalMediaCatalogDao = mock()
    private val host = FakeHost()

    private lateinit var manager: DownloadManager

    @Before
    fun setUp() {
        // Bootstrap the app context the same way MusicServiceFactoryTest does: the
        // manager and the storage utilities resolve paths through UApp.instance.
        val realContext = ApplicationProvider.getApplicationContext<Context>()
        val appContext: Context = mock()
        whenever(appContext.getString(any())).thenAnswer { it.arguments[0].toString() }
        whenever(appContext.applicationContext).thenReturn(appContext)
        whenever(appContext.packageName).thenReturn(realContext.packageName)
        whenever(appContext.getSharedPreferences(any(), any())).thenAnswer {
            realContext.getSharedPreferences(it.arguments[0] as String, it.arguments[1] as Int)
        }
        // Use a fixed writable directory: Robolectric's getExternalFilesDir may return
        // null in this setup. FileUtil calls it with a null type, so the matcher must
        // accept nulls (mockito-kotlin's any() excludes them).
        val mediaDir = File(realContext.cacheDir, "media").apply { mkdirs() }
        whenever(appContext.getExternalFilesDir(anyOrNull())).thenReturn(mediaDir)
        whenever(appContext.getSystemService(any())).thenAnswer {
            realContext.getSystemService(it.arguments[0] as String)
        }
        val app: UApp = mock()
        whenever(app.applicationContext).thenReturn(appContext)
        UApp.instance = app

        // Reset the cached storage roots: they are statics which otherwise point to
        // the previous test's temporary directory.
        FileUtil.cachedUltrasonicDirectory = null
        Storage.reset()
        // Robolectric defaults to "removed" external storage; downloads require a
        // mounted storage.
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)

        whenever(activeServerProvider.offlineMetaDatabase).thenReturn(metaDatabase)
        whenever(metaDatabase.localMediaCatalogDao()).thenReturn(catalogDao)
        whenever(activeServerProvider.getSelectedServerId()).doReturn(1)
        whenever(catalogDao.get(any(), any())).doReturn(null)
        whenever(catalogDao.referencesToPath(any())).doReturn(0)

        manager = DownloadManager(
            activeServerProvider,
            cacheCleaner,
            musicServiceFactory,
            imageLoaderProvider,
            serviceController
        )
    }

    private fun track(id: String) = Track(
        id = id,
        title = "Song $id",
        artist = "Artist",
        album = "Album",
        suffix = "mp3",
        path = "Artist/Album/$id.mp3"
    )

    @Test
    fun `downloadAsync enqueues tracks and reports them as in flight`() {
        runBlocking {
            manager.downloadAsync(listOf(track("1"), track("2")))
        }

        manager.getDownloadState(track("1")) shouldBeEqualTo DownloadState.QUEUED
        manager.getDownloadState(track("2")) shouldBeEqualTo DownloadState.QUEUED
        manager.inFlightDownloads().size shouldBeEqualTo 2
    }

    @Test
    fun `downloadAsync does not duplicate tracks which are already queued`() {
        runBlocking {
            val tracks = listOf(track("1"), track("2"))
            manager.downloadAsync(tracks)
            manager.downloadAsync(tracks)
        }

        manager.inFlightDownloads().size shouldBeEqualTo 2
    }

    @Test
    fun `queued item keeps its source after selected server changes`() {
        runBlocking {
            manager.downloadAsync(listOf(track("shared")))
        }
        whenever(activeServerProvider.getSelectedServerId()).thenReturn(2)

        manager.inFlightDownloads().single().serverId shouldBeEqualTo 1
    }

    @Test
    fun `deleting one server removes only its queued downloads`() {
        runBlocking {
            val first = track("first").copy(serverId = 1)
            val second = track("second").copy(serverId = 2)
            manager.downloadAsync(listOf(first, second))

            manager.cancelForServer(1)

            manager.inFlightDownloads().map { it.serverId } shouldBeEqualTo listOf(2)
        }
    }

    @Test
    fun `already downloaded tracks are skipped instead of queued`() {
        runBlocking {
            val downloaded = track("1")
            val parent = FileUtil.getParentPath(downloaded.getCompleteFile())!!
            Storage.createDirsOnPath(parent)
            Storage.getOrCreateFileFromPath(downloaded.getCompleteFile())

            manager.downloadAsync(listOf(downloaded, track("2")))

            manager.getDownloadState(downloaded) shouldBeEqualTo DownloadState.DONE
            // Only the not-downloaded track was enqueued
            manager.inFlightDownloads().size shouldBeEqualTo 1
            manager.inFlightDownloads().first().id shouldBeEqualTo "2"
        }
    }

    @Test
    fun `getDownloadState returns IDLE for unknown tracks`() {
        manager.getDownloadState(track("unknown")) shouldBeEqualTo DownloadState.IDLE
    }

    @Test
    fun `clearDownloads empties the queue and publishes an empty list`() {
        runBlocking {
            manager.downloadAsync(listOf(track("1"), track("2")))
        }

        manager.clearDownloads()
        shadowOf(Looper.getMainLooper()).idle()

        manager.getDownloadState(track("1")) shouldBeEqualTo DownloadState.IDLE
        manager.getDownloadState(track("2")) shouldBeEqualTo DownloadState.IDLE
        manager.observableDownloads.value shouldBeEqualTo emptyList()
    }

    @Test
    fun `attachService drains an empty queue`() {
        manager.attachService(host)

        host.drainedCount shouldBeEqualTo 1
        verify(cacheCleaner).cleanSpace()
    }

    @Test
    fun `retrying requeues the track and increments the try count`() {
        val item = DownloadableTrack(track("5"), 1, false, 0, 0)

        manager.downloadStateChangedCallback(item, DownloadState.RETRYING, null)

        item.tryCount shouldBeEqualTo 1
        manager.getDownloadState(track("5")) shouldBeEqualTo DownloadState.QUEUED
    }

    @Test
    fun `failed downloads are remembered and removed by delete`() {
        val item = DownloadableTrack(track("6"), 1, false, 0, 0)
        manager.downloadStateChangedCallback(item, DownloadState.FAILED, null)
        manager.getDownloadState(track("6")) shouldBeEqualTo DownloadState.FAILED

        runBlocking {
            manager.deleteAsync(listOf(track("6")))
        }

        manager.getDownloadState(track("6")) shouldBeEqualTo DownloadState.IDLE
    }

    @Test
    fun `download progress is remembered while the track is downloading`() {
        val item = DownloadableTrack(track("7"), 1, false, 0, 0)

        manager.downloadStateChangedCallback(item, DownloadState.DOWNLOADING, 40)
        manager.downloadStateChangedCallback(item, DownloadState.DOWNLOADING, 41)

        manager.getDownloadProgress(track("7")) shouldBeEqualTo 41
    }

    @Test
    fun `state only updates do not clear the remembered download progress`() {
        val item = DownloadableTrack(track("7"), 1, false, 0, 0)

        manager.downloadStateChangedCallback(item, DownloadState.DOWNLOADING, 40)
        manager.downloadStateChangedCallback(item, DownloadState.DOWNLOADING, null)

        manager.getDownloadProgress(track("7")) shouldBeEqualTo 40
    }

    @Test
    fun `reaching a final state clears the remembered download progress`() {
        val item = DownloadableTrack(track("7"), 1, false, 0, 0)

        manager.downloadStateChangedCallback(item, DownloadState.DOWNLOADING, 40)
        manager.downloadStateChangedCallback(item, DownloadState.DONE, null)

        manager.getDownloadProgress(track("7")) shouldBeEqualTo null
    }

    @Test
    fun `download progress of unknown tracks is null`() {
        manager.getDownloadProgress(track("unknown")) shouldBeEqualTo null
    }

    @Test
    fun `late task callbacks after detach do not restart the service`() {
        manager.attachService(host)
        manager.detachService()

        val item = DownloadableTrack(track("9"), 1, false, 0, 0)
        manager.downloadStateChangedCallback(item, DownloadState.FAILED, null)

        manager.getDownloadState(track("9")) shouldBeEqualTo DownloadState.FAILED
        // The drained counter must not have increased again: the detached manager
        // must not trigger any further processing.
        host.drainedCount shouldBeEqualTo 1
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun `cooldown delays queued work and backs off until a success`() {
        manager.attachService(host)
        host.storageAvailable = false
        val item = DownloadableTrack(track("retry"), 1, false, 0, 0)
        val looper = shadowOf(Looper.getMainLooper())

        fun checkDelay(seconds: Long) {
            val checks = host.storageChecks
            manager.processNextTracks()
            looper.idleFor(seconds - 1, TimeUnit.SECONDS)
            host.storageChecks shouldBeEqualTo checks
            looper.idleFor(1, TimeUnit.SECONDS)
            host.storageChecks shouldBeEqualTo checks + 1
        }

        manager.downloadStateChangedCallback(item, DownloadState.RETRYING, null)
        checkDelay(5)
        for (delay in listOf(10L, 20L, 40L, 60L, 60L)) {
            manager.downloadStateChangedCallback(item, DownloadState.FAILED, null)
            // A failure removes this item; requeue a different item to exercise the queue-wide gate.
            val queued = DownloadableTrack(track("queued-$delay"), 1, false, 0, 0)
            runBlocking { manager.downloadAsync(listOf(queued.track)) }
            checkDelay(delay)
        }

        manager.downloadStateChangedCallback(item, DownloadState.FAILED, null)
        manager.downloadStateChangedCallback(item, DownloadState.DONE, null)
        checkDelay(60)
        manager.downloadStateChangedCallback(item, DownloadState.FAILED, null)
        checkDelay(5)
        manager.detachService()
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun `clearing or detaching cancels scheduled processing`() {
        manager.attachService(host)
        host.storageAvailable = false
        val item = DownloadableTrack(track("retry"), 1, false, 0, 0)
        val looper = shadowOf(Looper.getMainLooper())

        manager.downloadStateChangedCallback(item, DownloadState.RETRYING, null)
        manager.clearDownloads()
        val checksAfterClear = host.storageChecks
        looper.idleFor(1, TimeUnit.MINUTES)
        host.storageChecks shouldBeEqualTo checksAfterClear

        manager.downloadStateChangedCallback(item, DownloadState.RETRYING, null)
        manager.detachService()
        val checksAfterDetach = host.storageChecks
        looper.idleFor(1, TimeUnit.MINUTES)
        host.storageChecks shouldBeEqualTo checksAfterDetach
    }
}
