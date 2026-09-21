/*
 * PlaybackConnectivityErrorTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import androidx.media3.common.PlaybackException
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Test

class PlaybackConnectivityErrorTest {
    @Test
    fun `network connection failure triggers offline fallback`() {
        isPlaybackConnectivityError(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        ) shouldBeEqualTo true
    }

    @Test
    fun `network timeout triggers offline fallback`() {
        isPlaybackConnectivityError(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        ) shouldBeEqualTo true
    }

    @Test
    fun `bad HTTP status does not trigger offline fallback`() {
        isPlaybackConnectivityError(
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        ) shouldBeEqualTo false
    }

    @Test
    fun `local file failure does not trigger offline fallback`() {
        isPlaybackConnectivityError(
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
        ) shouldBeEqualTo false
    }
}
