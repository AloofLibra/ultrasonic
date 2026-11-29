package org.moire.ultrasonic.service

import android.app.Application
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.moire.ultrasonic.api.octo.WaveSong
import org.moire.ultrasonic.api.octo.OctoApiClient
import org.moire.ultrasonic.api.octo.OctoApiException
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.api.subsonic.SubsonicAPIVersions
import org.moire.ultrasonic.api.subsonic.SubsonicClientConfiguration
import org.moire.ultrasonic.api.subsonic.models.MusicDirectoryChild
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class WaveStoreTest {
    @Test
    fun `queue cursor position and unsent feedback survive reopening together`() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("mywave.db")
        val snapshot = SavedWave(7, "https://octo.test", "session", "cursor-b", 60,
            listOf(WaveSong(MusicDirectoryChild(id = "a", title = "Song", duration = 200), "library")),
            setOf("a"), positionMs = 12000,
            feedback = listOf(PendingWaveFeedback("stable-event", "a", "completed", 200000)))
        val original = WaveStore(context)
        original.save(snapshot)
        original.close()
        val reopened = WaveStore(context)
        try {
            assertEquals(snapshot, reopened.load(7))
            assertNull(reopened.load(8))
            reopened.delete(7)
            assertNull(reopened.load(7))
        } finally {
            reopened.close()
        }
    }

    @Test
    fun `replacement retains old outbox until feedback and close succeed on old transport`() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("mywave.db")
        val store = WaveStore(context)
        try {
            val old = SavedWave(7, "https://old-octo.test", "old-session", "cursor-a", 60,
                emptyList(), emptySet(), feedback = listOf(
                    PendingWaveFeedback("stable-event", "song1", "like", 3000, "old-session")))
            val current = old.copy(sessionId = "new-session", feedback = emptyList())
            store.save(old)
            store.replace(current, old)
            assertEquals(current, store.load(7))
            assertEquals(old.feedback, store.retired(7, old.serverUrl).single().feedback)

            var failFeedback = true
            val calls = mutableListOf<String>()
            val eventIds = mutableListOf<String>()
            val transport = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                assertEquals("old-octo.test", request.url.host)
                calls.add(request.method)
                if (request.method == "POST") {
                    val buffer = Buffer()
                    request.body!!.writeTo(buffer)
                    eventIds.add(OctoApiClient.mapper.readTree(buffer.readUtf8()).path("eventId").asText())
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(if (failFeedback) 503 else 200).message("test")
                    .body("{}".toResponseBody()).build()
            }.build()
            val client = OctoApiClient(SubsonicAPIClient(SubsonicClientConfiguration(
                old.serverUrl, "driver", "password", SubsonicAPIVersions.V1_16_0, "MyWave"),
                baseOkClient = transport))
            try {
                runBlocking { closeRetiredWaves(store, client, 7, old.serverUrl) }
                fail("Unsent feedback must keep the session pending")
            } catch (expected: OctoApiException) {
                assertEquals(503, expected.code)
            }
            assertEquals(old.feedback, store.retired(7, old.serverUrl).single().feedback)
            assertEquals(listOf("POST"), calls)
            failFeedback = false
            runBlocking { closeRetiredWaves(store, client, 7, old.serverUrl) }
            assertEquals(listOf("POST", "POST", "DELETE"), calls)
            assertEquals(listOf("stable-event", "stable-event"), eventIds)
            assertTrue(store.retired(7, old.serverUrl).isEmpty())
            assertEquals(current, store.load(7))
        } finally {
            store.close()
        }
    }

    @Test
    fun `leaving clears only the matching active session and retains pending feedback`() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("mywave.db")
        val store = WaveStore(context)
        try {
            val old = SavedWave(7, "https://octo.test", "old", "cursor", 60,
                emptyList(), emptySet(), feedback = listOf(
                    PendingWaveFeedback("event", "song", "completed", 200000, "old")))
            store.save(old)
            store.retire(old)
            assertNull(store.load(7))
            assertEquals(old.feedback, store.retired(7, old.serverUrl).single().feedback)
            val newer = old.copy(sessionId = "new", feedback = emptyList())
            store.save(newer)
            store.retire(old)
            assertEquals(newer, store.load(7))
        } finally {
            store.close()
        }
    }
}
