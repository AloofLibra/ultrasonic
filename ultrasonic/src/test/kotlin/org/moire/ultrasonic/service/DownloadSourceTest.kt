package org.moire.ultrasonic.service

import org.amshove.kluent.shouldBeEqualTo
import org.junit.Test
import org.moire.ultrasonic.domain.Track

class DownloadSourceTest {
    @Test
    fun `track keeps its source server when selection changes`() {
        val track = Track(id = "same-id", serverId = 7)

        track.downloadSourceServerId(selectedServerId = 9) shouldBeEqualTo 7
    }

    @Test
    fun `legacy track captures selected server at enqueue`() {
        val track = Track(id = "same-id")

        track.downloadSourceServerId(selectedServerId = 7) shouldBeEqualTo 7
    }
}
