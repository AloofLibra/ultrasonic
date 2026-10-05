/*
 * MediaLibrarySessionCallbackTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import org.amshove.kluent.shouldBeEqualTo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.RatingUpdate
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.util.toMediaItem
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * Verifies the custom-command surface of [MediaLibrarySessionCallback] end to end:
 * a real MediaSession is built with the real callback (its collaborators mocked), and
 * the commands are submitted through a connected MediaController exactly the way
 * Android Auto / media controllers do.
 */
@RunWith(RobolectricTestRunner::class)
class MediaLibrarySessionCallbackTest {

    private val activeServerProvider: ActiveServerProvider = mock()
    private val musicServiceFactory: MusicServiceFactory = mock()
    private val ratingManager: RatingManager = mock()

    private var shutdownCount = 0
    private var shuffleFromStartCount = 0
    private var lastBackend: PlaybackBackend? = null
    private val moveCalls = mutableListOf<Pair<Int, Int>>()

    private lateinit var player: ExoPlayer
    private lateinit var queuePlayer: QueueAwarePlayer
    private lateinit var session: MediaSession
    private lateinit var controller: MediaController
    private lateinit var callback: MediaLibrarySessionCallback

    @Before
    fun setUp() {
        bootstrapUApp()

        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        queuePlayer = QueueAwarePlayer(player)

        callback = MediaLibrarySessionCallback(
            activeServerProvider,
            musicServiceFactory,
            ratingManager,
            moveInPlayOrder = { from, to -> moveCalls += from to to },
            shuffleFromStart = { shuffleFromStartCount++ },
            setBackend = { lastBackend = it },
            shutdown = { shutdownCount++ },
            playbackResumption = {
                Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(
                        emptyList(),
                        androidx.media3.common.C.INDEX_UNSET,
                        androidx.media3.common.C.TIME_UNSET
                    )
                )
            }
        )

        session = MediaSession.Builder(ApplicationProvider.getApplicationContext(), queuePlayer)
            .setCallback(callback)
            .setId("callback-test-${System.nanoTime()}")
            .build()

        val future = MediaController.Builder(
            ApplicationProvider.getApplicationContext(),
            session.token
        )
            .setApplicationLooper(Looper.getMainLooper())
            .buildAsync()
        while (!future.isDone) ShadowLooper.idleMainLooper()
        controller = future.get()
    }

    @After
    fun tearDown() {
        controller.release()
        session.release()
        player.release()
        pump()
        UApp.instance = null
    }

    private fun bootstrapUApp(): Context = bootstrapTestUApp()

    private fun pump() {
        ShadowLooper.idleMainLooper()
    }

    /**
     * Lets asynchronous work queued during the controller connection settle: the callback's
     * onConnect registers a CarConnection LiveData observer whose initial async emission
     * must be consumed before repeat-mode assertions, otherwise it can asynchronously
     * reset the repeat mode (see test notes below).
     */
    private fun settle() {
        repeat(3) { pump() }
    }

    private fun mediaItems(count: Int): List<MediaItem> = (0 until count).map {
        MediaItem.Builder().setMediaId("track-$it").setUri("https://example.com/$it.mp3").build()
    }

    private fun currentTrackMediaItem(): MediaItem =
        Track(id = "track-1", serverId = 1, title = "Song 1").toMediaItem()

    private fun sendCommand(action: String, args: Bundle = Bundle.EMPTY): SessionResult {
        val future = controller.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)
        while (!future.isDone) pump()
        return future.get()
    }

    @Test
    fun `shutdown command invokes the shutdown handler`() {
        val result = sendCommand(PlaybackService.CUSTOM_COMMAND_SHUTDOWN)

        assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
        assertEquals(1, shutdownCount)
    }

    @Test
    fun `move in play order with valid arguments invokes the handler`() {
        val args = Bundle().apply {
            putInt(PlaybackService.COMMAND_ARGUMENT_FROM, 2)
            putInt(PlaybackService.COMMAND_ARGUMENT_TO, 5)
        }

        val result = sendCommand(PlaybackService.CUSTOM_COMMAND_MOVE_IN_PLAY_ORDER, args)

        assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
        assertEquals(listOf(2 to 5), moveCalls)
    }

    @Test
    fun `move in play order with negative arguments is rejected`() {
        val args = Bundle().apply {
            putInt(PlaybackService.COMMAND_ARGUMENT_FROM, -1)
            putInt(PlaybackService.COMMAND_ARGUMENT_TO, 3)
        }

        val result = sendCommand(PlaybackService.CUSTOM_COMMAND_MOVE_IN_PLAY_ORDER, args)

        assertEquals(SessionError.ERROR_BAD_VALUE, result.resultCode)
        assertTrue(moveCalls.isEmpty())
    }

    @Test
    fun `set backend with a valid name invokes the handler`() {
        val args = Bundle().apply {
            putString(PlaybackService.COMMAND_ARGUMENT_BACKEND, PlaybackBackend.JUKEBOX.name)
        }

        val result = sendCommand(PlaybackService.CUSTOM_COMMAND_SET_BACKEND, args)

        assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
        assertEquals(PlaybackBackend.JUKEBOX, lastBackend)
    }

    @Test
    fun `set backend with an unknown name is rejected`() {
        val args = Bundle().apply {
            putString(PlaybackService.COMMAND_ARGUMENT_BACKEND, "NOT_A_BACKEND")
        }

        val result = sendCommand(PlaybackService.CUSTOM_COMMAND_SET_BACKEND, args)

        assertEquals(SessionError.ERROR_BAD_VALUE, result.resultCode)
        assertNull(lastBackend)
    }

    @Test
    fun `set backend with a missing name is rejected`() {
        val result = sendCommand(PlaybackService.CUSTOM_COMMAND_SET_BACKEND)

        assertEquals(SessionError.ERROR_BAD_VALUE, result.resultCode)
        assertNull(lastBackend)
    }

    @Test
    fun `shuffle command without fromStart toggles the player shuffle mode`() {
        queuePlayer.setMediaItems(mediaItems(5), 0, 0)
        queuePlayer.prepare()
        pump()
        assertFalse(queuePlayer.shuffleModeEnabled)

        sendCommand(PlaybackService.CUSTOM_COMMAND_SHUFFLE)
        pump()

        assertTrue("shuffle must be toggled on", queuePlayer.shuffleModeEnabled)

        sendCommand(PlaybackService.CUSTOM_COMMAND_SHUFFLE)
        pump()

        assertFalse("shuffle must be toggled back off", queuePlayer.shuffleModeEnabled)
        assertEquals(0, shuffleFromStartCount)
    }

    @Test
    fun `shuffle command with fromStart delegates to the shuffleFromStart handler`() {
        val args = Bundle().apply {
            putBoolean(PlaybackService.COMMAND_ARGUMENT_FROM_START, true)
        }

        sendCommand(PlaybackService.CUSTOM_COMMAND_SHUFFLE, args)

        assertEquals(1, shuffleFromStartCount)
    }

    @Test
    fun `repeat mode command cycles the repeat mode of the player`() {
        queuePlayer.setMediaItems(mediaItems(3))
        queuePlayer.prepare()
        settle()
        assertEquals(Player.REPEAT_MODE_OFF, queuePlayer.repeatMode)

        sendCommand(PlaybackService.CUSTOM_COMMAND_REPEAT_MODE)
        pump()
        assertEquals(Player.REPEAT_MODE_ALL, queuePlayer.repeatMode)

        sendCommand(PlaybackService.CUSTOM_COMMAND_REPEAT_MODE)
        pump()
        assertEquals(Player.REPEAT_MODE_ONE, queuePlayer.repeatMode)

        sendCommand(PlaybackService.CUSTOM_COMMAND_REPEAT_MODE)
        pump()
        assertEquals(Player.REPEAT_MODE_OFF, queuePlayer.repeatMode)
    }

    @Test
    fun `heart on command submits a heart rating for the current item`() {
        queuePlayer.setMediaItems(listOf(currentTrackMediaItem()), 0, 0)
        queuePlayer.prepare()

        val result = sendCommand(PlaybackService.CUSTOM_COMMAND_TOGGLE_HEART_ON)

        assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
        val captor = argumentCaptor<RatingUpdate>()
        verify(ratingManager, timeout(5000)).submitRating(captor.capture())
        captor.firstValue.id shouldBeEqualTo "track-1"
        captor.firstValue.rating shouldBeEqualTo HeartRating(true)
    }

    @Test
    fun `heart off command submits an unheart rating for the current item`() {
        queuePlayer.setMediaItems(listOf(currentTrackMediaItem()), 0, 0)
        queuePlayer.prepare()

        sendCommand(PlaybackService.CUSTOM_COMMAND_TOGGLE_HEART_OFF)

        val captor = argumentCaptor<RatingUpdate>()
        verify(ratingManager, timeout(5000)).submitRating(captor.capture())
        captor.firstValue.rating shouldBeEqualTo HeartRating(false)
    }

    @Test
    fun `heart command without a current item does not submit a rating`() {
        val result = sendCommand(PlaybackService.CUSTOM_COMMAND_TOGGLE_HEART_ON)

        // The media3 base implementation rejects the rating as unsupported.
        assertEquals(SessionError.ERROR_NOT_SUPPORTED, result.resultCode)
        verify(ratingManager, timeout(5000).times(0)).submitRating(any())
    }

    @Test
    fun `onPlaybackResumption delegates to the provided resumption future`() {
        val latch =
            com.google.common.util.concurrent.SettableFuture
                .create<MediaSession.MediaItemsWithStartPosition>()
        val resumptionCallback = MediaLibrarySessionCallback(
            activeServerProvider,
            musicServiceFactory,
            ratingManager,
            moveInPlayOrder = { _, _ -> },
            shuffleFromStart = {},
            setBackend = {},
            shutdown = {},
            playbackResumption = { latch }
        )

        assertEquals(
            latch,
            resumptionCallback.onPlaybackResumption(
                session,
                testControllerInfo(),
                true
            )
        )
    }

    @Test
    fun `onConnect grants the custom session commands to controllers`() {
        // The connection in setUp already went through onConnect; all custom commands
        // must have been accepted, which the sendCommand helper implicitly relies on.
        // Assert it explicitly with a command that only exists in the custom set.
        val args = Bundle().apply {
            putInt(PlaybackService.COMMAND_ARGUMENT_FROM, 0)
            putInt(PlaybackService.COMMAND_ARGUMENT_TO, 1)
        }
        val result = sendCommand(PlaybackService.CUSTOM_COMMAND_MOVE_IN_PLAY_ORDER, args)

        assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
    }

    private companion object {
        fun testControllerInfo(): MediaSession.ControllerInfo =
            MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                "org.moire.ultrasonic.test",
                1,
                1,
                1,
                1,
                true,
                Bundle.EMPTY,
                true
            )
    }
}
