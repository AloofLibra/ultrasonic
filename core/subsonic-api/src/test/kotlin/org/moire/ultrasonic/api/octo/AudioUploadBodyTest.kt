package org.moire.ultrasonic.api.octo

import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import okio.Buffer

class AudioUploadBodyTest {
    @Test fun streamsWithBoundedReadsAndReopensForRetry() {
        var opens = 0
        var maximumRead = 0
        val bytes = ByteArray(100000) { (it % 255).toByte() }
        val body = AudioUploadBody(bytes.size.toLong(), "audio/flac", {
            opens++
            object : ByteArrayInputStream(bytes) {
                override fun read(target: ByteArray, offset: Int, length: Int): Int {
                    maximumRead = maxOf(maximumRead, length)
                    return super.read(target, offset, length)
                }
            }
        }, { false }, {})
        repeat(2) {
            val sink = Buffer()
            body.writeTo(sink)
            assertTrue(bytes.contentEquals(sink.readByteArray()))
        }
        assertEquals(2, opens)
        assertTrue(maximumRead <= 32768)
    }
    @Test fun supportsUnknownSizeAndRejectsTruncatedProviders() {
        val source = { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }
        val unknown = AudioUploadBody(-1, "audio/mpeg", source, { false }, {})
        assertEquals(-1, unknown.contentLength())
        val sink = Buffer(); unknown.writeTo(sink); assertEquals(3, sink.size)
        assertFailsWith<IOException> {
            AudioUploadBody(10, "audio/mpeg", source, { false }, {}).writeTo(Buffer())
        }
        assertFailsWith<IOException> {
            AudioUploadBody(3, "audio/mpeg", source, { true }, {}).writeTo(Buffer())
        }
    }
}
