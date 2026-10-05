/*
 * MediaPlayerManagerTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionResult
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeInstanceOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.app.UApp
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * Verifies [MediaPlayerManager], the [PlaybackRepository] seam between the UI and the
 * session, in two settings:
 *
 * - end to end through a real MediaSession/MediaController pair (as in
 *   ShuffleStartSessionIntegrationTest): queue replacement semantics and snapshot updates,
 * - against a mocked MediaController: the play/pause/stop delegation, the play-order move
 *   and backend/shutdown custom commands, progress mapping, the player error listener and
 *   the connection state mirroring.
 */
@RunWith(RobolectricTestRunner::class)
class MediaPlayerManagerSessionTests {
    private lateinit var player: ExoPlayer
    private lateinit var queuePlayer: QueueAwarePlayer
    private lateinit var session: MediaSession
    private lateinit var controller: MediaController
    private lateinit var repository: MediaPlayerManager
    private val recordedCommands = mutableListOf<SessionCommand>()
    private val recordedArgs = mutableListOf<Bundle>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        player = ExoPlayer.Builder(context).build()
        queuePlayer = QueueAwarePlayer(player)

        val callback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult = MediaSession.ConnectionResult.accept(
                SessionCommands.Builder().build(),
                Player.Commands.Builder().addAllCommands().build()
            )

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                recordedCommands += customCommand
                recordedArgs += args
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }

        session = MediaSession.Builder(context, queuePlayer)
            .setCallback(callback)
            .setId("manager-test")
            .build()

        val future = MediaController.Builder(context, session.token)
            .setApplicationLooper(Looper.getMainLooper())
            .buildAsync()
        while (!future.isDone) ShadowLooper.idleMainLooper()
        controller = future.get()

        repository = MediaPlayerManager(FakeControllerProvider(controller))
    }

    @After
    fun tearDown() {
        controller.release()
        session.release()
        player.release()
    }

    private class FakeControllerProvider(private val controller: MediaController) :
        MediaControllerProvider {
        override val connection: StateFlow<ControllerConnection> =
            MutableStateFlow(ControllerConnection.Connected)
        override var current: MediaController? = controller
        override fun connect(onConnected: (MediaController) -> Unit) {
            onConnected(controller)
        }

        override suspend fun awaitController(): MediaController = controller
        override fun release() {}
    }

    private fun pump() {
        ShadowLooper.idleMainLooper()
    }

    private fun awaitAtLeast(timeoutMs: Long = 5000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for condition" }
            pump()
            Thread.sleep(10)
        }
    }

    private fun mediaItems(count: Int): List<MediaItem> = (0 until count).map {
        MediaItem.Builder().setMediaId("track-$it").setUri("https://example.com/$it.mp3").build()
    }

    @Test
    fun `setMediaItems without start index resets to the first play order item`() {
        runBlocking { repository.setMediaItems(mediaItems(9), C.INDEX_UNSET, 0) }
        awaitAtLeast { repository.snapshot.value.queueInPlayOrder.size == 9 }

        assertEquals(9, repository.snapshot.value.queueInPlayOrder.size)
        assertEquals(0, repository.snapshot.value.currentMediaItemIndex)
        assertEquals(0, repository.snapshot.value.currentPlayOrderIndex)
        assertEquals(0, queuePlayer.currentMediaItemIndex)
    }

    @Test
    fun `setMediaItems with explicit index keeps the requested index`() {
        runBlocking { repository.setMediaItems(mediaItems(9), 4, 0) }
        awaitAtLeast { repository.snapshot.value.queueInPlayOrder.size == 9 }

        assertEquals(4, repository.snapshot.value.currentMediaItemIndex)
        assertEquals(4, queuePlayer.currentMediaItemIndex)
    }

    @Test
    fun `play and pause propagate to the session player and the snapshot`() {
        runBlocking { repository.setMediaItems(mediaItems(3), 0, 0) }
        awaitAtLeast { repository.snapshot.value.queueInPlayOrder.size == 3 }

        runBlocking { repository.play() }
        awaitAtLeast { repository.snapshot.value.playWhenReady }
        assertTrue(controller.playWhenReady)

        runBlocking { repository.pause() }
        awaitAtLeast { !repository.snapshot.value.playWhenReady }
        assertTrue(!controller.playWhenReady)
    }

    @Test
    fun `setRepeatMode is reflected in the snapshot and the session player`() {
        runBlocking { repository.setMediaItems(mediaItems(3), 0, 0) }
        awaitAtLeast { repository.snapshot.value.queueInPlayOrder.size == 3 }

        runBlocking { repository.setRepeatMode(Player.REPEAT_MODE_ONE) }
        awaitAtLeast { repository.snapshot.value.repeatMode == Player.REPEAT_MODE_ONE }

        assertEquals(Player.REPEAT_MODE_ONE, queuePlayer.repeatMode)
    }

    @Test
    fun `setShuffleModeEnabled without fromStart toggles the session player directly`() {
        runBlocking { repository.setMediaItems(mediaItems(5), 0, 0) }
        awaitAtLeast { repository.snapshot.value.queueInPlayOrder.size == 5 }

        runBlocking { repository.setShuffleModeEnabled(true, fromStart = false) }
        awaitAtLeast { repository.snapshot.value.shuffleModeEnabled }

        assertTrue(queuePlayer.shuffleModeEnabled)
        assertTrue(
            "the direct toggle must not use the custom shuffle command",
            recordedCommands.none {
                it.customAction == PlaybackService.CUSTOM_COMMAND_SHUFFLE
            }
        )
    }
}

@RunWith(RobolectricTestRunner::class)
class MediaPlayerManagerControllerTests {

    private lateinit var mockController: MediaController
    private lateinit var repository: MediaPlayerManager
    private lateinit var connectionFlow: MutableStateFlow<ControllerConnection>
    private val capturedListeners = ArgumentCaptor.forClass(Player.Listener::class.java)
    private val recordedCustomCommands = mutableListOf<Pair<String, Bundle>>()

    @Before
    fun setUp() {
        bootstrapTestUApp()

        mockController = mock()
        stubSnapshotInputs(mockController)
        // Record custom commands manually: re-capturing with the same ArgumentCaptor
        // across multiple verify() calls would append stale values.
        whenever(mockController.sendCustomCommand(any(), any())).thenAnswer { invocation ->
            recordedCustomCommands +=
                (invocation.arguments[0] as SessionCommand).customAction to
                (invocation.arguments[1] as Bundle)
            Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        connectionFlow = MutableStateFlow(ControllerConnection.Connected)
        repository = MediaPlayerManager(
            MutableControllerProvider(mockController, connectionFlow)
        )
        // Let the init collector attach the listener.
        ShadowLooper.idleMainLooper()
        verify(mockController).addListener(capturedListeners.capture())
    }

    @After
    fun tearDown() {
        UApp.instance = null
    }

    private fun stubSnapshotInputs(controller: MediaController) {
        whenever(controller.currentTimeline).thenReturn(Timeline.EMPTY)
        whenever(controller.deviceInfo).thenReturn(DeviceInfo.UNKNOWN)
        whenever(controller.availableCommands).thenReturn(Player.Commands.EMPTY)
    }

    private fun listener(): Player.Listener = capturedListeners.value

    private fun emptyEvents(): Player.Events = Player.Events(FlagSet.Builder().build())

    @Test
    fun `play, pause, toggle and stop are delegated to the controller`() = runBlocking<Unit> {
        repository.play()
        verify(mockController).play()

        repository.pause()
        verify(mockController).pause()

        whenever(mockController.isPlaying).thenReturn(true)
        repository.togglePlayPause()
        verify(mockController, times(2)).pause()

        whenever(mockController.isPlaying).thenReturn(false)
        repository.togglePlayPause()
        verify(mockController, times(2)).play()

        repository.stop()
        verify(mockController).stop()
    }

    @Test
    fun `seek commands are delegated to the controller`() = runBlocking<Unit> {
        repository.seekTo(2, 456)
        verify(mockController).seekTo(2, 456)

        repository.seekToNext()
        verify(mockController).seekToNext()

        repository.seekToPrevious()
        verify(mockController).seekToPrevious()
    }

    @Test
    fun `moveMediaItemInPlayOrder sends the corresponding custom command`() = runBlocking<Unit> {
        repository.moveMediaItemInPlayOrder(1, 4)

        assertEquals(1, recordedCustomCommands.size)
        val (action, args) = recordedCustomCommands[0]
        action shouldBeEqualTo PlaybackService.CUSTOM_COMMAND_MOVE_IN_PLAY_ORDER
        args.getInt(PlaybackService.COMMAND_ARGUMENT_FROM) shouldBeEqualTo 1
        args.getInt(PlaybackService.COMMAND_ARGUMENT_TO) shouldBeEqualTo 4
    }

    @Test
    fun `shutdown and setBackend send the corresponding custom commands`() = runBlocking<Unit> {
        repository.shutdown()
        repository.setBackend(PlaybackBackend.JUKEBOX)

        assertEquals(2, recordedCustomCommands.size)
        assertEquals(
            PlaybackService.CUSTOM_COMMAND_SHUTDOWN,
            recordedCustomCommands[0].first
        )
        assertEquals(
            PlaybackService.CUSTOM_COMMAND_SET_BACKEND,
            recordedCustomCommands[1].first
        )
    }

    @Test
    fun `setShuffleModeEnabled with fromStart sends the shuffle custom command`() =
        runBlocking<Unit> {
            repository.setShuffleModeEnabled(true, fromStart = true)

            assertEquals(1, recordedCustomCommands.size)
            val (action, args) = recordedCustomCommands[0]
            action shouldBeEqualTo PlaybackService.CUSTOM_COMMAND_SHUFFLE
            args.getBoolean(PlaybackService.COMMAND_ARGUMENT_FROM_START) shouldBeEqualTo true
        }

    @Test
    fun `readProgress maps the controller progress`() = runBlocking<Unit> {
        whenever(mockController.currentPosition).thenReturn(1234)
        whenever(mockController.duration).thenReturn(45678)
        whenever(mockController.bufferedPercentage).thenReturn(42)

        val progress = repository.readProgress()

        progress.currentPositionMs shouldBeEqualTo 1234
        progress.durationMs shouldBeEqualTo 45678
        progress.bufferedPercentage shouldBeEqualTo 42
    }

    @Test
    fun `player events are published into the snapshot`() {
        whenever(mockController.playbackState).thenReturn(Player.STATE_READY)
        whenever(mockController.playWhenReady).thenReturn(true)
        whenever(mockController.isPlaying).thenReturn(true)

        listener().onEvents(mockController, emptyEvents())

        val snapshot = repository.snapshot.value
        snapshot.playbackState shouldBeEqualTo Player.STATE_READY
        snapshot.playWhenReady shouldBeEqualTo true
        snapshot.isPlaying shouldBeEqualTo true
    }

    @Test
    fun `player errors are published into the snapshot`() {
        val error = PlaybackException("test", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)

        listener().onPlayerError(error)

        repository.snapshot.value.playerError shouldBeEqualTo error
    }

    @Test
    fun `remote device info is reported as the jukebox backend`() {
        whenever(mockController.deviceInfo).thenReturn(
            DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).build()
        )

        listener().onEvents(mockController, emptyEvents())

        repository.snapshot.value.backend shouldBeEqualTo PlaybackBackend.JUKEBOX
    }

    @Test
    fun `disconnected connection is mirrored into the snapshot`() {
        connectionFlow.value = ControllerConnection.Disconnected
        ShadowLooper.idleMainLooper()

        repository.snapshot.value.connection
            .shouldBeInstanceOf(ControllerConnection.Disconnected::class.java)
    }

    private class MutableControllerProvider(
        private val controller: MediaController,
        override val connection: StateFlow<ControllerConnection>
    ) : MediaControllerProvider {
        override var current: MediaController? = controller
        override fun connect(onConnected: (MediaController) -> Unit) {
            onConnected(controller)
        }

        override suspend fun awaitController(): MediaController = controller
        override fun release() {}
    }

    private class FakeControllerProvider(private val controller: MediaController) :
        MediaControllerProvider {
        override val connection: StateFlow<ControllerConnection> =
            MutableStateFlow(ControllerConnection.Connected)
        override var current: MediaController? = controller
        override fun connect(onConnected: (MediaController) -> Unit) {
            onConnected(controller)
        }

        override suspend fun awaitController(): MediaController = controller
        override fun release() {}
    }
}
