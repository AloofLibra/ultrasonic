package org.moire.ultrasonic.api.octo

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.api.subsonic.SubsonicAPIVersions
import org.moire.ultrasonic.api.subsonic.SubsonicClientConfiguration
import org.moire.ultrasonic.api.subsonic.models.MusicDirectoryChild

class OctoApiClientTest {
    private fun client(server: MockWebServer) = OctoApiClient(SubsonicAPIClient(
        SubsonicClientConfiguration(server.url("/octo").toString(), "driver", "password",
            SubsonicAPIVersions.V1_16_0, "MyWave")
    ))

    @Test
    fun `extension requests reuse Subsonic authentication and encoded cursor`() {
        MockWebServer().use { server ->
            val body = """{"sessionId":"s1","cursor":"next","items":[{"id":"song1","title":"Title","source":"library"}],"hasMore":true} """
            server.enqueue(MockResponse().setBody(body))
            val batch = client(server).next("s1", "a/b +?")
            assertEquals("song1", batch.items.single().song.id)
            assertEquals("library", batch.items.single().source)
            val request = server.takeRequest()
            assertEquals("/octo/api/radio/sessions/s1/next", request.requestUrl!!.encodedPath)
            assertEquals("a/b +?", request.requestUrl!!.queryParameter("cursor"))
            assertEquals("driver", request.requestUrl!!.queryParameter("u"))
            assertEquals("json", request.requestUrl!!.queryParameter("f"))
            assertNotNull(request.requestUrl!!.queryParameter("t"))
            assertNotNull(request.requestUrl!!.queryParameter("s"))
            assertNotNull(request.requestUrl!!.queryParameter("v"))
            assertNull(request.getHeader("Authorization"))
        }
    }

    @Test
    fun `unsupported capabilities remain usable as ordinary Subsonic`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            assertFalse(client(server).capabilities().myWave)
        }
    }

    @Test
    fun `Octo extensions use the configured self-signed certificate policy`() {
        val subsonic = SubsonicAPIClient(SubsonicClientConfiguration("https://octo.test",
            "driver", "password", SubsonicAPIVersions.V1_16_0, "MyWave",
            allowSelfSignedCertificate = true))
        assertTrue(subsonic.allowsSelfSignedCertificate)
        assertNotNull(OctoApiClient(subsonic))
    }

    @Test
    fun `retry sends the exact same feedback event`() {
        MockWebServer().use { server ->
            repeat(2) { server.enqueue(MockResponse().setBody("{}")) }
            val client = client(server)
            repeat(2) { client.feedback("s1", "event1", "song1", "unavailable", 1300) }
            val first = server.takeRequest().body.readUtf8()
            assertEquals(first, server.takeRequest().body.readUtf8())
            assertEquals("unavailable", OctoApiClient.mapper.readTree(first).path("type").asText())
        }
    }

    @Test
    fun `refill and feedback classify actual transitions`() {
        assertTrue(WaveQueuePolicy.shouldRefill(20, 11))
        assertFalse(WaveQueuePolicy.shouldRefill(20, 10))
        assertEquals("completed", WaveQueuePolicy.feedbackType(0, 3, 4))
        assertEquals("user_skip", WaveQueuePolicy.feedbackType(1, 3, 4))
        assertNull(WaveQueuePolicy.feedbackType(1, 3, 3))
        assertNull(WaveQueuePolicy.feedbackType(1, 3, 2))
        assertNull(WaveQueuePolicy.feedbackType(4, 3, 4))
    }

    @Test
    fun `replayed batches and repeated song ids are deduplicated`() {
        val song = WaveSong(MusicDirectoryChild(id = "a"), "library")
        val second = WaveSong(MusicDirectoryChild(id = "b"), "library")
        assertEquals(listOf(second), WaveQueuePolicy.newSongs(listOf(song, song, second),
            setOf("a"), setOf("a"), false))
        assertTrue(WaveQueuePolicy.newSongs(listOf(song), setOf("a"), emptySet(), false).isEmpty())
        assertEquals(listOf(song), WaveQueuePolicy.newSongs(listOf(song, song), setOf("a"),
            emptySet(), true))
    }
}
