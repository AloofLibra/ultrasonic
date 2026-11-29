package org.moire.ultrasonic.api.octo

import com.fasterxml.jackson.databind.JsonNode
import okhttp3.Call
import okhttp3.Request
import okhttp3.RequestBody
import java.util.concurrent.TimeUnit

/** A separate call handle lets an upload be cancelled without stopping wave requests. */
fun OctoApiClient.uploadRequest(path: String, body: RequestBody? = null,
                               key: String? = null, keepCopy: Boolean = false, onCall: (Call) -> Unit): JsonNode {
    val builder = Request.Builder().url(url(path))
    if (body == null) builder.get() else builder.post(body)
    if (key != null) builder.header("Idempotency-Key", key)
    if (keepCopy) builder.header("X-Upload-Conflict", "keep-copy")
    val transport = client.newBuilder().readTimeout(16, TimeUnit.MINUTES)
        .writeTimeout(60, TimeUnit.SECONDS).build()
    val call = transport.newCall(builder.build())
    onCall(call)
    call.execute().use { response ->
        val text = response.body?.string().orEmpty()
        val answer = if (text.isBlank()) OctoApiClient.mapper.createObjectNode()
                     else OctoApiClient.mapper.readTree(text)
        if (!response.isSuccessful) throw OctoApiException(response.code,
            answer.path("reason").asText("Upload failed (${response.code})"))
        return answer
    }
}
