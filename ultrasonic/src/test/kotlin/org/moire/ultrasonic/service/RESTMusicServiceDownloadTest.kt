package org.moire.ultrasonic.service

import android.app.Application
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Before
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.api.subsonic.SubsonicAPIDefinition
import org.moire.ultrasonic.api.subsonic.SubsonicRESTException
import org.moire.ultrasonic.domain.Track
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoMoreInteractions
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import retrofit2.Call
import retrofit2.Response

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class RESTMusicServiceDownloadTest {
    private val api = mock<SubsonicAPIDefinition>()
    private val client = mock<SubsonicAPIClient>().also { whenever(it.api).thenReturn(api) }
    private lateinit var service: RESTMusicService
    private var previousApp: UApp? = null
    private val track = Track("external-song")

    @Before
    fun setup() {
        previousApp = UApp.instance
        UApp.instance = mock<UApp>().also {
            whenever(it.applicationContext).thenReturn(RuntimeEnvironment.getApplication())
        }
        service = RESTMusicService(client, mock())
    }

    @After
    fun teardown() {
        UApp.instance = previousApp
    }

    @Test
    fun originalAudioDoesNotFallBackToStream() {
        download(Response.success("audio".toResponseBody("audio/mpeg".toMediaType())))
        val (stream, partial) = service.getDownloadInputStream(track, 12, 0, true)
        assertEquals("audio", stream.bufferedReader().use { it.readText() })
        assertFalse(partial)
        verify(api).download(track.id, 0, offset = 12)
        verifyNoMoreInteractions(api)
    }

    @Test
    fun successfulEmptyEnvelopeFallsBackWithSameRangeAndRetainsPartialResponse() {
        download(json("""{"subsonic-response":{"status":"ok","version":"1.16.1"}}"""))
        val call = mock<Call<ResponseBody>>()
        whenever(api.stream(track.id, 0, offset = 12)).thenReturn(call)
        whenever(call.execute()).thenReturn(
            Response.success(206, "rest".toResponseBody("audio/mpeg".toMediaType()))
        )
        val (stream, partial) = service.getDownloadInputStream(track, 12, 0, true)
        assertEquals("rest", stream.bufferedReader().use { it.readText() })
        assertTrue(partial)
    }

    @Test
    fun httpPermissionFailureDoesNotFallBack() {
        download(Response.error(403, "forbidden".toResponseBody()))
        assertFails()
        verify(api).download(track.id, 0, offset = 12)
        verifyNoMoreInteractions(api)
    }

    @Test
    fun subsonicPermissionFailureDoesNotFallBack() {
        download(json("""{"subsonic-response":{"status":"failed","version":"1.16.1","error":{"code":50,"message":"Not authorized"}}}"""))
        assertFails(SubsonicRESTException::class.java)
        verify(api).download(track.id, 0, offset = 12)
        verifyNoMoreInteractions(api)
    }

    @Test
    fun streamUrlPreservesRequestedBitrateAndFormat() {
        val call = mock<Call<ResponseBody>>()
        whenever(api.stream(track.id, 256, "mp3")).thenReturn(call)
        whenever(call.request()).thenReturn(okhttp3.Request.Builder()
            .url("https://stream.test/audio?maxBitRate=256&format=mp3").build())
        whenever(client.okHttpClient).thenReturn(okhttp3.OkHttpClient())
        val url = service.getStreamUrl(track.id, 256, "mp3")
        assertTrue(url.contains("maxBitRate=256"))
        assertTrue(url.contains("format=mp3"))
        verify(api).stream(track.id, 256, "mp3")
    }

    private fun download(response: Response<ResponseBody>) {
        val call = mock<Call<ResponseBody>>()
        whenever(api.download(track.id, 0, offset = 12)).thenReturn(call)
        whenever(call.execute()).thenReturn(response)
    }

    private fun json(body: String): Response<ResponseBody> = Response.success(
        body.toResponseBody("application/json".toMediaType())
    )

    private fun assertFails(expected: Class<out Exception> = IOException::class.java) {
        try {
            service.getDownloadInputStream(track, 12, 0, true)
            throw AssertionError("Expected permission failure")
        } catch (error: Exception) {
            assertTrue(expected.isInstance(error))
        }
    }
}
