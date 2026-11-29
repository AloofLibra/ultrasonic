package org.moire.ultrasonic.api.subsonic

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpLoggingPrivacyTest {
    @Test
    fun `debug diagnostics keep endpoints and status without credentials`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Set-Cookie", "session=cookie-secret").setBody("ok"))
            val messages = mutableListOf<String>()
            val client = SubsonicAPIClient(SubsonicClientConfiguration(server.url("/").toString(),
                "private-user", "password-secret", SubsonicAPIVersions.V1_16_0, "MyWave", debug = true),
                { messages.add(it) })
            val url = server.url("/rest/ping.view?apiKey=key-secret").newBuilder()
                .username("proxy-user").password("proxy-secret").build()
            client.okHttpClient.newCall(Request.Builder().url(url)
                .header("Authorization", "Bearer bearer-secret").build()).execute().close()
            val log = messages.joinToString("\n")
            for (secret in listOf("private-user", "password-secret", "proxy-user", "proxy-secret",
                "key-secret", "bearer-secret", "cookie-secret")) assertFalse(log.contains(secret))
            val request = server.takeRequest()
            assertFalse(log.contains(request.requestUrl!!.queryParameter("t")!!))
            assertFalse(log.contains(request.requestUrl!!.queryParameter("s")!!))
            assertTrue(log.contains("/rest/ping.view"))
            assertTrue(log.contains("200"))
        }
    }
}
