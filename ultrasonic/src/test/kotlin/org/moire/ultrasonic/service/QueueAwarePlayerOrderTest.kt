/*
 * QueueAwarePlayerOrderTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * Covers the queue-order semantics of [QueueAwarePlayer] beyond the shuffle-start cases
 * already verified in QueueAwarePlayerShuffleStartTest: the currentShuffleOrder /
 * restoreShuffleOrder round-trip, the moveInPlayOrder paths (shuffled and unshuffled),
 * and the addMediaItems "insert next" repair of the shuffle order.
 */
@RunWith(RobolectricTestRunner::class)
class QueueAwarePlayerOrderTest {
    private lateinit var player: ExoPlayer
    private lateinit var queuePlayer: QueueAwarePlayer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        player = ExoPlayer.Builder(context).build()
        queuePlayer = QueueAwarePlayer(player)
    }

    @After
    fun tearDown() {
        player.release()
    }

    private fun mediaItems(count: Int): List<MediaItem> = (0 until count).map {
        MediaItem.Builder().setMediaId("track-$it").setUri("https://example.com/$it.mp3").build()
    }

    private fun playOrder(p: androidx.media3.common.Player): List<Int> {
        val timeline = p.currentTimeline
        val order = mutableListOf<Int>()
        var index = timeline.getFirstWindowIndex(p.shuffleModeEnabled)
        while (index != C.INDEX_UNSET) {
            order.add(index)
            index =
                timeline.getNextWindowIndex(
                    index,
                    androidx.media3.common.Player.REPEAT_MODE_OFF,
                    p.shuffleModeEnabled
                )
        }
        return order
    }

    private fun idleMain() {
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun `currentShuffleOrder is null while shuffle is disabled`() {
        queuePlayer.setMediaItems(mediaItems(5))
        queuePlayer.prepare()

        assertNull(queuePlayer.currentShuffleOrder())
    }

    @Test
    fun `currentShuffleOrder returns the play order while shuffle is enabled`() {
        queuePlayer.setMediaItems(mediaItems(5))
        queuePlayer.prepare()
        queuePlayer.shuffleModeEnabled = true

        val order = queuePlayer.currentShuffleOrder()
        assertEquals("the play order must be a permutation of all queue indices", 5, order!!.size)
        assertEquals((0 until 5).toList(), order.sorted().toList())
    }

    @Test
    fun `restoreShuffleOrder round-trips the previously captured play order`() {
        queuePlayer.setMediaItems(mediaItems(5), 2, 0)
        queuePlayer.prepare()
        queuePlayer.shuffleModeEnabled = true
        val order = queuePlayer.currentShuffleOrder()!!

        // Restoring the captured order while shuffle stays enabled must yield the same
        // play order again. (Toggling shuffle off/on is NOT part of the round-trip: the
        // toggle itself assigns a fresh anchored shuffle order by design.)
        queuePlayer.restoreShuffleOrder(order)

        assertEquals(order.toList(), queuePlayer.currentShuffleOrder()!!.toList())
    }

    @Test
    fun `restoreShuffleOrder ignores orders with a mismatched size`() {
        queuePlayer.setMediaItems(mediaItems(5), 0, 0)
        queuePlayer.prepare()
        queuePlayer.shuffleModeEnabled = true
        val before = queuePlayer.currentShuffleOrder()!!.toList()

        queuePlayer.restoreShuffleOrder(intArrayOf(0, 1, 2))

        assertEquals(before, queuePlayer.currentShuffleOrder()!!.toList())
    }

    @Test
    fun `restoreShuffleOrder ignores a null order`() {
        queuePlayer.setMediaItems(mediaItems(5), 0, 0)
        queuePlayer.prepare()
        queuePlayer.shuffleModeEnabled = true
        val before = queuePlayer.currentShuffleOrder()!!.toList()

        queuePlayer.restoreShuffleOrder(null)

        assertEquals(before, queuePlayer.currentShuffleOrder()!!.toList())
    }

    @Test
    fun `moveInPlayOrder with shuffle off moves the requested item within the timeline`() {
        queuePlayer.setMediaItems(mediaItems(5))
        queuePlayer.prepare()

        queuePlayer.moveInPlayOrder(0, 3)
        idleMain()

        // Unshuffled: play order equals the timeline order, so the window indices stay
        // in canonical sequence and the move shows up in which item each index holds.
        assertEquals(listOf(0, 1, 2, 3, 4), playOrder(queuePlayer))
        assertEquals("track-0", queuePlayer.getMediaItemAt(3).mediaId)
        assertEquals("track-1", queuePlayer.getMediaItemAt(0).mediaId)
    }

    @Test
    fun `moveInPlayOrder with shuffle on moves the item within the play order`() {
        queuePlayer.setMediaItems(mediaItems(5), 0, 0)
        queuePlayer.prepare()
        queuePlayer.shuffleModeEnabled = true
        val before = playOrder(queuePlayer)
        val movedItem = before.first()

        queuePlayer.moveInPlayOrder(0, 4)
        idleMain()

        val after = playOrder(queuePlayer)
        assertEquals(
            "the item that was first in play order must end up at play-order position 4",
            4,
            after.indexOf(movedItem)
        )
        assertEquals("the same set of items is retained", before.sorted(), after.sorted())
    }

    @Test
    fun `addMediaItems right after the current item are inserted next in play order`() {
        queuePlayer.setMediaItems(mediaItems(5), 2, 0)
        queuePlayer.prepare()
        queuePlayer.shuffleModeEnabled = true

        val inserted = listOf(
            MediaItem.Builder().setMediaId(
                "track-new-1"
            ).setUri("https://example.com/n1.mp3").build(),
            MediaItem.Builder().setMediaId(
                "track-new-2"
            ).setUri("https://example.com/n2.mp3").build()
        )
        queuePlayer.addMediaItems(3, inserted)
        idleMain()

        val order = playOrder(queuePlayer)
        assertEquals(7, order.size)
        val currentPos = order.indexOf(2)
        assertEquals(
            "both new items must play right after the current item",
            listOf(3, 4),
            order.drop(currentPos + 1).take(2)
        )
        assertTrue(order.containsAll((0 until 5).toList()))
    }
}
