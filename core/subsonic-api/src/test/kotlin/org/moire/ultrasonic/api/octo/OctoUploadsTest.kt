package org.moire.ultrasonic.api.octo

import java.io.ByteArrayInputStream
import okhttp3.MultipartBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.api.subsonic.SubsonicAPIVersions
import org.moire.ultrasonic.api.subsonic.SubsonicClientConfiguration

class OctoUploadsTest {
    @Test fun copyChoiceAndRetryReuseAuthenticatedUploadTransport() {
        MockWebServer().use { server ->
            val api = OctoApiClient(SubsonicAPIClient(SubsonicClientConfiguration(
                server.url("/octo").toString(), "driver", "password", SubsonicAPIVersions.V1_16_0, "MyWave")))
            val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("file", "song.mp3",
                AudioUploadBody(3, "audio/mpeg", { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, { false }, {})).build()
            val key = "a717db76-3d5b-4f4c-8590-df7b80446cb0"
            for (copy in listOf(false, true, true)) {
                server.enqueue(MockResponse().setBody("{\"uploadId\":\"id\",\"status\":\"importing\"}"))
                api.uploadRequest("library/uploads", body, key, copy) {}
                val request = server.takeRequest()
                assertEquals("/octo/api/library/uploads", request.requestUrl!!.encodedPath)
                assertEquals("driver", request.requestUrl!!.queryParameter("u"))
                assertNotNull(request.requestUrl!!.queryParameter("t"))
                assertEquals(key, request.getHeader("Idempotency-Key"))
                assertEquals(if (copy) "keep-copy" else null, request.getHeader("X-Upload-Conflict"))
                assertTrue(request.body.readUtf8().contains("filename=\"song.mp3\""))
            }
        }
    }
}
