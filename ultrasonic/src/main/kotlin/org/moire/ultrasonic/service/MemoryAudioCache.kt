package org.moire.ultrasonic.service

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.util.FileUtil
import timber.log.Timber

/** Complete compressed audio only; no PCM copies, disk spill or partially playable entries. */
class MemoryAudioCache(val maxBytes: Long = minOf(96L * 1024 * 1024,
    Runtime.getRuntime().maxMemory() / 4)) {
    private data class Chunk(val bytes: ByteArray, val length: Int)
    private data class Audio(val chunks: List<Chunk>) {
        val allocated = chunks.sumOf { it.bytes.size.toLong() }
        val length = chunks.sumOf { it.length.toLong() }
        fun open(): InputStream = SequenceInputStream(Collections.enumeration(
            chunks.map { ByteArrayInputStream(it.bytes, 0, it.length) }))
    }

    private val entries = mutableMapOf<String, Audio>()
    private val skipped = mutableSetOf<String>()
    private var window = emptyList<String>()
    private var generation = 0L
    private var worker: Job? = null
    private var activeStream: InputStream? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val loading = Mutex()

    @get:Synchronized
    val allocatedBytes: Long get() = entries.values.sumOf { it.allocated }

    @Synchronized
    fun open(key: String): Pair<InputStream, Long>? = entries[key]?.let { it.open() to it.length }

    @Synchronized
    fun retain(keys: List<String>) {
        val next = keys.distinct().take(3)
        if (next == window) return
        generation++
        window = next
        worker?.cancel()
        val closing = activeStream
        activeStream = null
        if (closing != null) scope.launch { runCatching { closing.close() } }
        entries.keys.retainAll(window.toSet())
        skipped.clear()
    }

    @Synchronized
    fun clear() {
        retain(emptyList())
    }

    @Synchronized
    fun prefetch(tracks: List<Track>, bitrate: Int, fetch: (Track, Int) -> InputStream?): Job? {
        val requested = tracks.take(3).distinctBy { key(it, bitrate) }
        retain(requested.map { key(it, bitrate) })
        if (worker?.isActive == true) return worker
        val version = generation
        worker = scope.launch {
            loading.withLock {
                for (track in requested) {
                    currentCoroutineContext().ensureActive()
                    val key = key(track, bitrate)
                    if (synchronized(this@MemoryAudioCache) {
                        key in entries || key in skipped || generation != version
                    }) continue
                    try {
                        val stream = fetch(track, bitrate)
                        if (stream == null) {
                            synchronized(this@MemoryAudioCache) {
                                if (generation == version) skipped.add(key)
                            }
                            continue
                        }
                        stream.use { input ->
                            currentCoroutineContext().ensureActive()
                            synchronized(this@MemoryAudioCache) {
                                if (generation != version) throw CancellationException()
                                activeStream = input
                            }
                            val audio = readAudio(input)
                            synchronized(this@MemoryAudioCache) {
                                if (generation == version) {
                                    if (audio != null) entries[key] = audio else skipped.add(key)
                                }
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Timber.d(error, "Could not prefetch audio into RAM")
                    } finally {
                        synchronized(this@MemoryAudioCache) { activeStream = null }
                    }
                }
            }
        }
        return worker
    }

    private suspend fun readAudio(input: InputStream): Audio? {
        val chunks = mutableListOf<Chunk>()
        var allocated = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val available = maxBytes - allocatedBytes - allocated
            if (available <= 0) return if (input.read() == -1 && chunks.isNotEmpty()) Audio(chunks) else null
            val bytes = ByteArray(minOf(64 * 1024L, available).toInt())
            var count = 0
            while (count < bytes.size) {
                currentCoroutineContext().ensureActive()
                val read = input.read(bytes, count, bytes.size - count)
                if (read == -1) break
                count += read
            }
            if (count > 0) {
                val chunk = if (count == bytes.size) bytes else bytes.copyOf(count)
                chunks.add(Chunk(chunk, count))
                allocated += chunk.size
            }
            if (count < bytes.size) return chunks.takeIf { it.isNotEmpty() }?.let { Audio(it) }
        }
    }

    companion object {
        val instance = MemoryAudioCache()
        fun key(track: Track, bitrate: Int): String =
            "${track.id}|$bitrate|${FileUtil.getSongFile(track)}|${track.serverId}"
    }
}
