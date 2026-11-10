package org.moire.ultrasonic.log

import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.moire.ultrasonic.util.FileUtil
import timber.log.Timber

/** Writes diagnostic logs on one background worker, with bounded memory use. */
@Suppress("MagicNumber")
class FileLoggerTree internal constructor(
    private val directory: () -> File = { FileUtil.ultrasonicDirectory },
    private val maxFileLength: Long = MAX_LOGFILE_LENGTH.toLong()
) : Timber.DebugTree() {
    private data class LogMessage(
        val time: Long,
        val priority: Int,
        val tag: String?,
        val message: String
    )

    private val messages = Channel<LogMessage>(QUEUE_CAPACITY)
    private val dropped = AtomicInteger()
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        val dateFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
        var file = numberedFile(directory(), next = false)
        for (first in messages) {
            val batch = mutableListOf(first)
            while (batch.size < BATCH_SIZE) {
                batch.add(messages.tryReceive().getOrNull() ?: break)
            }
            try {
                if (file.length() > maxFileLength) file = numberedFile(directory(), next = true)
                FileWriter(file, true).buffered().use { writer ->
                    val droppedCount = dropped.getAndSet(0)
                    if (droppedCount > 0) writer.appendLine("Dropped $droppedCount log messages")
                    for (msg in batch) {
                        val time = dateFormat.format(Date(msg.time))
                        writer.appendLine(
                            "$time: ${logLevelToString(msg.priority)} ${msg.tag} ${msg.message}"
                        )
                        writer.appendLine()
                    }
                }
            } catch (all: Exception) {
                super.log(6, TAG, "Failed to write log to $file", all)
            }
        }
    }

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        // Timber has already included the throwable in the formatted message.
        if (messages.trySend(
                LogMessage(System.currentTimeMillis(), priority, tag, message)
            ).isFailure
        ) {
            dropped.incrementAndGet()
        }
    }

    private fun close() {
        messages.close()
        runBlocking { worker.join() }
    }

    private fun logLevelToString(logLevel: Int): String = when (logLevel) {
        2 -> "V"
        3 -> "D"
        4 -> "I"
        5 -> "W"
        6 -> "E"
        7 -> "A"
        else -> "U"
    }

    companion object {
        val TAG = FileLoggerTree::class.simpleName
        const val FILENAME = "ultrasonic.*.log"
        const val MAX_LOGFILE_LENGTH = 10000000
        private const val QUEUE_CAPACITY = 2048
        private const val BATCH_SIZE = 128
        private val fileNameRegex = Regex(FILENAME.replace(".", "\\.").replace("*", "\\d*"))
        private val fileNumberRegex = Regex(FILENAME.replace(".", "\\.").replace("*", "(\\d+)"))

        private fun logFiles(directory: File): Array<out File> =
            directory.listFiles { file -> file.name.matches(fileNameRegex) } ?: emptyArray()

        private fun numberedFile(directory: File, next: Boolean): File {
            val lastNumber = logFiles(directory).mapNotNull {
                fileNumberRegex.matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull()
            }.maxOrNull() ?: 0
            val number = if (next) lastNumber + 1 else lastNumber.coerceAtLeast(1)
            return File(directory, FILENAME.replace("*", number.toString()))
        }

        @Synchronized
        fun plantToTimberForest() {
            if (Timber.forest().none { it is FileLoggerTree }) Timber.plant(FileLoggerTree())
        }

        @Synchronized
        fun uprootFromTimberForest() {
            val tree = Timber.forest().filterIsInstance<FileLoggerTree>().singleOrNull() ?: return
            Timber.uproot(tree)
            tree.close()
        }

        fun getLogFileNumber(): Int = logFiles(FileUtil.ultrasonicDirectory).size

        fun getLogFileSizes(): Long = logFiles(FileUtil.ultrasonicDirectory).sumOf { it.length() }

        fun deleteLogFiles() {
            logFiles(FileUtil.ultrasonicDirectory).forEach { it.delete() }
        }
    }
}
