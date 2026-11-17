package org.moire.ultrasonic.log

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import timber.log.Timber

class FileLoggerTreeTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `disabling drains queued entries including exceptions`() {
        val directory = temporaryFolder.newFolder()
        Timber.plant(FileLoggerTree({ directory }))
        try {
            repeat(100) { Timber.tag("test").i("entry %d", it) }
            Timber.tag("test").w(IllegalStateException("example"), "failure")
        } finally {
            FileLoggerTree.uprootFromTimberForest()
        }

        val content = File(directory, "ultrasonic.1.log").readText()
        assertEquals(100, Regex("entry [0-9]+").findAll(content).count())
        assertTrue(content.contains("failure"))
        assertEquals(1, Regex("java.lang.IllegalStateException: example").findAll(content).count())
    }

    @Test
    fun `rotation selects the highest numeric file number`() {
        val directory = temporaryFolder.newFolder()
        File(directory, "ultrasonic.9.log").writeText("old")
        File(directory, "ultrasonic.10.log").writeText("full")
        Timber.plant(FileLoggerTree({ directory }, maxFileLength = 1))
        try {
            Timber.tag("test").i("new entry")
        } finally {
            FileLoggerTree.uprootFromTimberForest()
        }
        assertTrue(File(directory, "ultrasonic.11.log").readText().contains("new entry"))
    }
}
