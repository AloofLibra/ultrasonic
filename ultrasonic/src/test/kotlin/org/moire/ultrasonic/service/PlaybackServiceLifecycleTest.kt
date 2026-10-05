/*
 * PlaybackServiceLifecycleTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.content.Context
import android.os.Bundle
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.amshove.kluent.shouldNotBeNull
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.mockito.Mockito.reset
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.LibraryAccessState
import org.moire.ultrasonic.data.ServerSetting
import org.moire.ultrasonic.subsonic.ImageLoaderProvider
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/**
 * Lifecycle smoke tests for [PlaybackService]: with the Koin graph replaced by mocks the
 * service must be able to come up (session + player + callback created, state store
 * restoring), publish its session through onGetSession, and tear everything down again
 * (persisting the final state exactly once) on onDestroy and onTaskRemoved.
 *
 * The full Koin application graph is intentionally NOT started; a minimal module with
 * mocks for the service's six injected collaborators is used instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackServiceLifecycleTest {

    private val activeServerProvider: ActiveServerProvider = mock()
    private val downloadManager: DownloadManager = mock()
    private val musicServiceFactory: MusicServiceFactory = mock()
    private val playbackStateSerializer: PlaybackStateSerializer = mock()
    private val ratingManager: RatingManager = mock()
    private val imageLoaderProvider: ImageLoaderProvider = mock()

    private var controller: ServiceController<PlaybackService>? = null

    @Before
    fun setUp() {
        bootstrapUApp()
        stubServerState()

        startKoin {
            modules(
                module {
                    single { activeServerProvider }
                    single { downloadManager }
                    single { musicServiceFactory }
                    single { playbackStateSerializer }
                    single { ratingManager }
                    single { imageLoaderProvider }
                }
            )
        }
    }

    @After
    fun tearDown() {
        stopKoin()
        UApp.instance = null
    }

    private fun bootstrapUApp(): Context = bootstrapTestUApp()

    private fun stubServerState() {
        reset(activeServerProvider)
        whenever(activeServerProvider.isOffline()).thenReturn(false)
        whenever(activeServerProvider.getActiveServer()).thenReturn(
            ServerSetting(
                id = 1,
                index = 0,
                name = "server",
                url = "https://example.com",
                userName = "user",
                password = "pass",
                jukeboxByDefault = false,
                allowSelfSignedCertificate = false,
                forcePlainTextPassword = false,
                musicFolderId = null,
                minimumApiVersion = null
            )
        )
        whenever(activeServerProvider.accessState)
            .thenReturn(MutableStateFlow(LibraryAccessState(selectedServerId = 1)))
    }

    private fun createService(): PlaybackService {
        val serviceController = Robolectric.buildService(PlaybackService::class.java).create()
        controller = serviceController
        return serviceController.get()
    }

    private fun testControllerInfo() = androidx.media3.session.MediaSession.ControllerInfo
        .createTestOnlyControllerInfo(
            "org.moire.ultrasonic.test",
            1,
            1,
            1,
            1,
            true,
            Bundle.EMPTY,
            true
        )

    @Test
    fun `onCreate builds the session and exposes it through onGetSession`() {
        val service = createService()

        val session = service.onGetSession(testControllerInfo())

        session.shouldNotBeNull()
        controller!!.destroy()
        verify(playbackStateSerializer, times(1)).serializeNow(any())
    }

    @Test
    fun `onDestroy persists the final state exactly once`() {
        createService()

        controller!!.destroy()

        verify(playbackStateSerializer, times(1)).serializeNow(any())
    }

    @Test
    fun `onTaskRemoved releases player and session when started`() {
        createService()

        controller!!.get().onTaskRemoved(null)

        // The release path persists the final player state exactly once.
        verify(playbackStateSerializer, times(1)).serializeNow(any())
    }

    @Test
    fun `repeated create and destroy cycles do not fail`() {
        createService()
        controller!!.destroy()

        val service = createService()

        service.onGetSession(testControllerInfo()).shouldNotBeNull()
        controller!!.destroy()
        verify(playbackStateSerializer, times(2)).serializeNow(any())
    }
}
