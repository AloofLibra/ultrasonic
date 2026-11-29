package org.moire.ultrasonic.fragment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.moire.ultrasonic.R
import org.moire.ultrasonic.api.octo.OctoCapabilities

class HomeActionsTest {
    @Test
    fun waveButtonResumesAnExistingMixInsteadOfStartingANewSession() {
        assertEquals(WaveHomeAction.RESUME, waveHomeAction(true, 25, false))
        assertEquals(WaveHomeAction.PAUSE, waveHomeAction(true, 25, true))
        assertEquals(WaveHomeAction.START, waveHomeAction(false, 25, true))
        assertEquals(WaveHomeAction.START, waveHomeAction(true, 0, false))
    }

    @Test
    fun waveTransportStaysAvailableDuringRefillAndOffline() {
        assertTrue(homeActions(false, 25, OctoCapabilities(true, true), true, false, true).canStartWave)
        assertTrue(homeActions(true, 25, OctoCapabilities(), false, false, true).canStartWave)
        assertFalse(homeActions(true, 0, OctoCapabilities(), false, false, true).canStartWave)
    }

    @Test
    fun offlineDisablesExtensionsButKeepsAnExistingQueuePlayable() {
        val actions = homeActions(true, 3, OctoCapabilities(true, true), false, false)
        assertTrue(actions.canContinue)
        assertFalse(actions.canStartWave)
        assertFalse(actions.canUpload)
        assertEquals(R.string.mywave_home_offline, actions.statusMessage)
    }

    @Test
    fun unsupportedExtensionsAndEmptyQueueAreDisabled() {
        val actions = homeActions(false, 0, OctoCapabilities(), false, false)
        assertFalse(actions.canContinue)
        assertFalse(actions.canStartWave)
        assertFalse(actions.canUpload)
        assertEquals(R.string.mywave_wave_unavailable, actions.statusMessage)
    }

    @Test
    fun familyWaveSupportDoesNotEnableUploads() {
        val actions = homeActions(false, 1, OctoCapabilities(myWave = true), false, false)
        assertTrue(actions.canStartWave)
        assertFalse(actions.canUpload)
    }

    @Test
    fun failedCapabilityLookupAllowsRetryAndLoadingOnlyDisablesWaveStart() {
        val retry = homeActions(false, 0, null, false, true)
        assertTrue(retry.canStartWave)
        assertTrue(retry.canUpload)
        assertEquals(R.string.mywave_capabilities_retry, retry.statusMessage)
        val loading = homeActions(false, 1, OctoCapabilities(true, true), true, false)
        assertFalse(loading.canStartWave)
        assertTrue(loading.canUpload)
    }
}
