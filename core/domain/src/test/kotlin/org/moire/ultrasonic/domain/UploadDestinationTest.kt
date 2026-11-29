package org.moire.ultrasonic.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadDestinationTest {
    @Test fun retriesRequireSameServerUrlAndAccount() {
        val saved = UploadDestination(1, "https://octo.test/music", "alice")
        assertTrue(saved.matches(saved.copy()))
        assertFalse(saved.matches(saved.copy(serverId = 2)))
        assertFalse(saved.matches(saved.copy(serverUrl = "https://other.test/music")))
        assertFalse(saved.matches(saved.copy(username = "bob")))
    }
}
