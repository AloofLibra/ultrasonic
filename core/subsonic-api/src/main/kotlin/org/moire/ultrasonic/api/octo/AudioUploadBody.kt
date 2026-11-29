package org.moire.ultrasonic.api.octo

import java.io.IOException
import java.io.InputStream
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

/** Opens the content stream anew for each safe retry and holds only one 32 KiB buffer. */
class AudioUploadBody(
    private val size: Long,
    private val type: String,
    private val open: () -> InputStream,
    private val cancelled: () -> Boolean,
    private val progress: (Long) -> Unit
) : RequestBody() {
    override fun contentType() = type.toMediaType()
    override fun contentLength() = size
    override fun writeTo(sink: BufferedSink) {
        open().use { input ->
            val buffer = ByteArray(32 * 1024)
            var bytes = 0L
            while (true) {
                if (cancelled()) throw IOException("Загрузка отменена")
                val read = input.read(buffer)
                if (read < 0) break
                bytes += read
                if (size >= 0 && bytes > size) throw IOException("Размер выбранного файла изменился")
                sink.write(buffer, 0, read)
                progress(bytes)
            }
            if (size >= 0 && bytes != size) throw IOException("Выбранный файл прочитан не полностью")
        }
    }
}
