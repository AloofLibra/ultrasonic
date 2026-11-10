package org.moire.ultrasonic.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CleanupCoordinatorTest {
    @Test
    fun `full and space cleanups run serially and duplicate requests coalesce`() = runTest {
        val coordinator = CleanupCoordinator()
        val release = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val handler = CoroutineExceptionHandler { _, _ -> }

        coordinator.request(this, CleanupKind.FULL, handler) {
            events += "full start"
            release.await()
            events += "full end"
        }
        runCurrent()
        coordinator.request(this, CleanupKind.FULL, handler) { events += "duplicate" }
        coordinator.request(this, CleanupKind.SPACE, handler) { events += "space" }
        coordinator.request(this, CleanupKind.SPACE, handler) { events += "duplicate space" }
        launch { coordinator.runExclusive { events += "selective" } }
        runCurrent()
        assertEquals(listOf("full start"), events)

        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("full start", "full end", "space", "selective"), events)

        coordinator.request(this, CleanupKind.FULL, handler) { events += "again" }
        advanceUntilIdle()
        assertEquals("again", events.last())
    }

    @Test
    fun `failed cleanup releases its request and lock`() = runTest {
        val coordinator = CleanupCoordinator()
        val failures = mutableListOf<Throwable>()
        val handler = CoroutineExceptionHandler { _, error -> failures += error }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        var ran = false
        coordinator.request(scope, CleanupKind.FULL, handler) { error("failed") }
        advanceUntilIdle()
        coordinator.request(scope, CleanupKind.FULL, handler) { ran = true }
        advanceUntilIdle()
        scope.cancel()
        assertEquals(1, failures.size)
        assertEquals(true, ran)
    }
}
