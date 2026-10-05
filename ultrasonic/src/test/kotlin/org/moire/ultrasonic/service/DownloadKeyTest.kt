package org.moire.ultrasonic.service

import org.amshove.kluent.shouldBeEqualTo
import org.junit.Test
import org.moire.ultrasonic.domain.Track

class DownloadKeyTest {
    @Test
    fun `track keeps its source server when selection changes`() {
        val track = Track(id = "same-id", serverId = 7)

        track.downloadKey(selectedServerId = 9) shouldBeEqualTo DownloadKey(7, "same-id")
    }

    @Test
    fun `legacy track captures selected server at enqueue`() {
        val track = Track(id = "same-id")

        track.downloadKey(selectedServerId = 7) shouldBeEqualTo DownloadKey(7, "same-id")
    }
}
