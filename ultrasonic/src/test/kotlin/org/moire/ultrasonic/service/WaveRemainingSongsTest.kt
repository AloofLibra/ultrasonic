package org.moire.ultrasonic.service

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class WaveRemainingSongsTest {
    @Test
    fun `refill follows shuffle order instead of numeric queue index`() {
        val timeline = mock<Timeline>()
        val player = mock<Player>()
        whenever(player.currentTimeline).thenReturn(timeline)
        whenever(player.currentMediaItemIndex).thenReturn(0)
        whenever(player.shuffleModeEnabled).thenReturn(true)
        val next = mapOf(0 to 19, 19 to 7, 7 to C.INDEX_UNSET)
        whenever(timeline.getNextWindowIndex(any(), eq(Player.REPEAT_MODE_OFF), eq(true)))
            .thenAnswer { next[it.getArgument<Int>(0)] ?: C.INDEX_UNSET }
        assertEquals(2, player.waveRemainingSongs())
    }

    @Test
    fun `large queues only inspect the refill threshold plus one`() {
        val timeline = mock<Timeline>()
        val player = mock<Player>()
        whenever(player.currentTimeline).thenReturn(timeline)
        whenever(player.currentMediaItemIndex).thenReturn(0)
        whenever(timeline.getNextWindowIndex(any(), eq(Player.REPEAT_MODE_OFF), eq(false)))
            .thenAnswer { it.getArgument<Int>(0) + 1 }
        assertEquals(9, player.waveRemainingSongs())
    }
}
