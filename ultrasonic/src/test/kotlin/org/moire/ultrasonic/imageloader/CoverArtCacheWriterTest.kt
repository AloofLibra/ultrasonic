/*
 * CoverArtCacheWriterTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.imageloader

import java.io.File
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Tests the atomic cache file writer, which makes sure concurrent readers never see
 * a partially written cover art file.
 */
class CoverArtCacheWriterTest {

    @Test
    fun `writeCoverArtFileAtomically should write the content to the target file`() {
        val temporaryFolder = TemporaryFolder()
        temporaryFolder.create()
        val target = File(temporaryFolder.root, "cover.jpeg")
        val bytes = byteArrayOf(1, 2, 3)

        CoverArtFetcher.writeCoverArtFileAtomically(target.path, bytes)

        target.exists() shouldBeEqualTo true
        target.readBytes() shouldBeEqualTo bytes
        temporaryFolder.root.listFiles()!!.none { it.name.endsWith(".tmp") }
            .shouldBeEqualTo(true)
    }

    @Test
    fun `writeCoverArtFileAtomically should not overwrite an existing target`() {
        val temporaryFolder = TemporaryFolder()
        temporaryFolder.create()
        val target = File(temporaryFolder.root, "cover.jpeg")
        target.writeBytes(byteArrayOf(9))

        CoverArtFetcher.writeCoverArtFileAtomically(target.path, byteArrayOf(1, 2, 3))

        target.readBytes() shouldBeEqualTo byteArrayOf(9)
        temporaryFolder.root.listFiles()!!.none { it.name.endsWith(".tmp") }
            .shouldBeEqualTo(true)
    }
}
