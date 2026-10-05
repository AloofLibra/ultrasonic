/*
 * PlaybackStateStoreTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.util.toMediaItem
import org.robolectric.RobolectricTestRunner

/**
 * Verifies the authoritative Player state persistence of [PlaybackStateStore]:
 * restoring a serialized state into a fresh player, the deferred callbacks and the
 * playback resumption future, and the debounced / immediate / closing persist paths.
 *
 * The serializer is mocked; the player is a real ExoPlayer wrapped in a
 * [QueueAwarePlayer] under Robolectric so restore() and toPlaybackState() run the
 * real Media3 timeline code. The persist scope uses the test scheduler so the
 * debounce delay elapses in virtual time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PlaybackStateStoreTest {

    private val serializer: PlaybackStateSerializer = mock()
    private val serializedStates = mutableListOf<PlaybackState>()
    private lateinit var player: ExoPlayer
    private lateinit var queuePlayer: QueueAwarePlayer
    private lateinit var store: PlaybackStateStore

    private val tracks = (0 until 3).map { i ->
        Track(id = "track-$i", serverId = 1, title = "Song $i")
    }

    @Before
    fun setUp() {
        val context = bootstrapTestUApp()

        player = ExoPlayer.Builder(context).build()
        queuePlayer = QueueAwarePlayer(player)

        // Record serialized states: ArgumentCaptor trips Kotlin's non-null parameter
        // checks with mockito-kotlin's null-returning capture().
        whenever(serializer.serializeNow(any())).thenAnswer { invocation ->
            serializedStates += invocation.arguments[0] as PlaybackState
            Unit
        }
    }

    @After
    fun tearDown() {
        player.release()
        UApp.instance = null
    }

    private fun storeWithScheduler(
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher? = null,
        schedulerDelayMs: Long = 100
    ): PlaybackStateStore = PlaybackStateStore(
        serializer,
        ioDispatcher ?: kotlinx.coroutines.Dispatchers.IO,
        schedulerDelayMs
    )

    private fun recordedSerializedStates(): List<PlaybackState> = serializedStates.toList()

    private fun playbackState(
        shufflePlay: Boolean = false,
        repeatMode: Int = Player.REPEAT_MODE_OFF,
        shuffleOrder: IntArray? = null
    ) = PlaybackState(
        songs = tracks,
        currentPlayingIndex = 1,
        currentPlayingPosition = 1234,
        shufflePlay = shufflePlay,
        repeatMode = repeatMode,
        shuffleOrder = shuffleOrder
    )

    private fun stubDeserialization(state: PlaybackState?) {
        whenever(serializer.deserialize(any())).doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val callback = invocation.arguments[0] as (PlaybackState?) -> Unit
            callback(state)
            Unit
        }
    }

    @Test
    fun `restore populates queue index position repeat and shuffle on fresh player`() {
        stubDeserialization(
            playbackState(
                shufflePlay = true,
                repeatMode = Player.REPEAT_MODE_ALL,
                shuffleOrder = intArrayOf(1, 0, 2)
            )
        )
        store = storeWithScheduler()

        store.restore { queuePlayer }

        player.mediaItemCount shouldBeEqualTo 3
        player.currentMediaItemIndex shouldBeEqualTo 1
        player.currentPosition shouldBeEqualTo 1234
        player.repeatMode shouldBeEqualTo Player.REPEAT_MODE_ALL
        player.shuffleModeEnabled shouldBeEqualTo true
    }

    @Test
    fun `restore with null state leaves player empty but still signals restoration`() {
        stubDeserialization(null)
        store = storeWithScheduler()
        var restoredCallbacks = 0

        store.whenRestored { restoredCallbacks++ }
        store.restore { queuePlayer }

        player.mediaItemCount shouldBeEqualTo 0
        restoredCallbacks shouldBeEqualTo 1
        val resumption = store.playbackResumption()
        resumption.get(1, TimeUnit.SECONDS).startIndex shouldBeEqualTo C.INDEX_UNSET
    }

    @Test
    fun `restore does not overwrite a player that already has items`() {
        stubDeserialization(playbackState())
        store = storeWithScheduler()

        player.setMediaItems(listOf(tracks[0].toMediaItem()))
        store.restore { queuePlayer }

        player.mediaItemCount shouldBeEqualTo 1
    }

    @Test
    fun `whenRestored registered before restore runs after restoration in registration order`() {
        stubDeserialization(playbackState())
        store = storeWithScheduler()
        val calls = mutableListOf<String>()

        store.whenRestored { calls.add("first") }
        store.whenRestored { calls.add("second") }
        store.restore { queuePlayer }
        store.whenRestored { calls.add("third") }

        calls shouldBeEqualTo listOf("first", "second", "third")
    }

    @Test
    fun `playbackResumption future requested before restore resolves with saved state`() {
        stubDeserialization(playbackState())
        store = storeWithScheduler()

        val future = store.playbackResumption()
        future.isDone shouldBeEqualTo false
        store.restore { queuePlayer }

        val resumption = future.get(1, TimeUnit.SECONDS)
        resumption.mediaItems.size shouldBeEqualTo 3
        resumption.startIndex shouldBeEqualTo 1
        resumption.startPositionMs shouldBeEqualTo 1234
    }

    @Test
    fun `playbackResumption requested after restore is immediately done`() {
        stubDeserialization(playbackState())
        store = storeWithScheduler()
        store.restore { queuePlayer }

        val future = store.playbackResumption()
        future.isDone shouldBeEqualTo true
        future.get().mediaItems.size shouldBeEqualTo 3
    }

    @Test
    fun `immediate persist serializes the player state synchronously`() {
        store = storeWithScheduler()
        player.setMediaItems(tracks.map { it.toMediaItem() }, 1, 2000)
        player.repeatMode = Player.REPEAT_MODE_ONE

        store.persist(queuePlayer, immediate = true)

        val states = recordedSerializedStates()
        states.size shouldBeEqualTo 1
        val state = states.first()
        state.songs.size shouldBeEqualTo 3
        state.currentPlayingIndex shouldBeEqualTo 1
        state.currentPlayingPosition shouldBeEqualTo 2000
        state.repeatMode shouldBeEqualTo Player.REPEAT_MODE_ONE
    }

    @Test
    fun `debounced persist writes only once after the delay and coalesces pending writes`() =
        runTest {
            // The store's persist scope shares the runTest scheduler through this
            // dispatcher, making the debounce delay controllable in virtual time.
            store = storeWithScheduler(UnconfinedTestDispatcher(testScheduler))
            player.setMediaItems(tracks.map { it.toMediaItem() })

            store.persist(queuePlayer)
            verify(serializer, never()).serializeNow(anyOrNull())

            // Update the state before the first write fires: the pending write must be
            // cancelled and only the latest state must be serialized, exactly once.
            player.seekToDefaultPosition(2)
            store.persist(queuePlayer)

            testScheduler.advanceTimeBy(150)
            testScheduler.runCurrent()

            val states = recordedSerializedStates()
            states.size shouldBeEqualTo 1
            states.first().currentPlayingIndex shouldBeEqualTo 2
        }

    @Test
    fun `close persists immediately and stops further restore processing`() {
        stubDeserialization(playbackState())
        store = storeWithScheduler()
        player.setMediaItems(tracks.map { it.toMediaItem() }, 2, 300)

        store.close(queuePlayer)

        val states = recordedSerializedStates()
        states.size shouldBeEqualTo 1
        states.first().currentPlayingIndex shouldBeEqualTo 2

        // After close, the deserialization callback must be a no-op.
        var restoredCallbacks = 0
        store.whenRestored { restoredCallbacks++ }
        store.restore { queuePlayer }
        restoredCallbacks shouldBeEqualTo 0
        player.mediaItemCount shouldBeEqualTo 3
    }

    @Test
    fun `restore uses the player returned by the supplier`() {
        stubDeserialization(playbackState())
        store = storeWithScheduler()
        val otherPlayer = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        try {
            store.restore { otherPlayer }
            otherPlayer.mediaItemCount shouldBeEqualTo 3
        } finally {
            otherPlayer.release()
        }
    }
}
