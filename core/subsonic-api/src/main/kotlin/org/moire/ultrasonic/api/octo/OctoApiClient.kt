package org.moire.ultrasonic.api.octo

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import java.io.IOException
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.logging.HttpLoggingInterceptor
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.api.subsonic.models.MusicDirectoryChild

data class OctoCapabilities(
    val myWave: Boolean = false,
    val libraryUploads: Boolean = false,
    val version: Int = 0
)

data class WaveSong(val song: MusicDirectoryChild, val source: String)
data class WaveBatch(
    val sessionId: String,
    val items: List<WaveSong>,
    val cursor: String,
    val hasMore: Boolean,
    val relaxed: Boolean
)

class OctoApiException(val code: Int, message: String) : IOException(message)

/** Uses the same authenticated transport and certificate policy as Subsonic. */
class OctoApiClient(private val subsonic: SubsonicAPIClient) {
    val client = subsonic.okHttpClient.newBuilder().dispatcher(Dispatcher())
        .apply { interceptors().removeAll { it is HttpLoggingInterceptor } }.build()

    fun cancel() = client.dispatcher.cancelAll()

    fun url(path: String): HttpUrl = requireNotNull(
        subsonic.baseUrl.toHttpUrl().resolve("../api/$path")
    )

    fun request(method: String, path: String, body: RequestBody? = null): JsonNode {
        val request = Request.Builder().url(url(path)).method(method, body).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val message = when (response.code) {
                    401, 403 -> "Octo authorization failed"
                    404, 410 -> "Octo session or feature is no longer available"
                    413 -> "File exceeds the server upload limit"
                    429 -> "Octo is busy; retry later"
                    else -> "Octo request failed (${response.code})"
                }
                throw OctoApiException(response.code, message)
            }
            val text = response.body?.string().orEmpty()
            return if (text.isBlank()) mapper.createObjectNode() else mapper.readTree(text)
        }
    }

    fun capabilities(): OctoCapabilities = try {
        mapper.treeToValue(request("GET", "capabilities"), OctoCapabilities::class.java)
    } catch (error: OctoApiException) {
        if (error.code == 404) OctoCapabilities() else throw error
    }

    fun createSession(discoveryPercent: Int, seed: String? = null): WaveBatch {
        require(discoveryPercent in 0..100)
        val body = mapper.createObjectNode().put("kind", "my-wave")
            .put("discoveryPercent", discoveryPercent)
        if (seed != null) body.put("seed", seed)
        return parseBatch(request("POST", "radio/sessions", jsonBody(body)))
    }

    fun next(sessionId: String, cursor: String): WaveBatch {
        val path = "radio/sessions/${segment(sessionId)}/next"
        val requestUrl = url(path).newBuilder().addQueryParameter("cursor", cursor).build()
        return parseBatch(request("GET", "$path?${requestUrl.encodedQuery}"))
    }

    fun restore(sessionId: String): WaveBatch = parseBatch(
        request("GET", "radio/sessions/${segment(sessionId)}")
    )

    fun delete(sessionId: String) {
        request("DELETE", "radio/sessions/${segment(sessionId)}")
    }

    fun feedback(sessionId: String, eventId: String, songId: String, type: String, positionMs: Long) {
        require(type in setOf("completed", "user_skip", "like", "dislike", "unavailable"))
        val body = mapper.createObjectNode().put("eventId", eventId).put("songId", songId)
            .put("type", type).put("positionMs", positionMs.coerceAtLeast(0))
        request("POST", "radio/sessions/${segment(sessionId)}/feedback", jsonBody(body))
    }

    private fun segment(value: String): String = HttpUrl.Builder().scheme("https").host("octo.invalid")
        .addPathSegment(value).build().encodedPath.removePrefix("/")

    companion object {
        val mapper = SubsonicAPIClient.jacksonMapper.copy()
            .configure(DeserializationFeature.UNWRAP_ROOT_VALUE, false)

        fun jsonBody(value: JsonNode): RequestBody = value.toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())

        fun parseBatch(value: JsonNode): WaveBatch {
            val id = value.path("sessionId").asText()
            val cursor = value.path("cursor").asText()
            require(id.isNotBlank() && cursor.isNotBlank() && value.path("items").isArray) {
                "Invalid Octo wave response"
            }
            val items = value.path("items").map {
                val song = mapper.treeToValue(it, MusicDirectoryChild::class.java)
                require(song.id.isNotBlank() && !song.isDir) { "Invalid Octo song" }
                WaveSong(song, it.path("source").asText("library"))
            }
            return WaveBatch(id, items, cursor, value.path("hasMore").asBoolean(true),
                value.path("relaxed").asBoolean(false))
        }
    }
}
