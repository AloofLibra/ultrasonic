package org.moire.ultrasonic.fragment

import org.junit.Assert.assertEquals
import org.junit.Test

class MiniPlayerProgressTest {
    @Test
    fun progressHandlesUnknownDurationSeekAndLongTracks() {
        assertEquals(0, miniPlayerProgress(500, 0))
        assertEquals(0, miniPlayerProgress(500, -1))
        assertEquals(0, miniPlayerProgress(-500, 1000))
        assertEquals(500, miniPlayerProgress(1000, 2000))
        assertEquals(1000, miniPlayerProgress(2500, 2000))
        assertEquals(1000, miniPlayerProgress(Int.MAX_VALUE, Int.MAX_VALUE))
    }
}
