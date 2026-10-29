/*
 * CoverArtDownloadRegistry.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.imageloader

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch

/**
 * Keeps track of cover art files that are currently being downloaded.
 *
 * It is shared between [CoverArtFetcher] (image requests from list rows and detail
 * views) and [ImageLoader.downloadCoverArt] (the offline cache task and widgets), so
 * that concurrent requests for the same file share a single network download instead
 * of racing each other, and so that a download that was started for one consumer is
 * not needlessly repeated when another consumer wants the same file.
 */
internal object CoverArtDownloadRegistry {
    private val inProgress = ConcurrentHashMap<String, CountDownLatch>()

    /** Returns the latch of a download that is currently running for [file], if any. */
    fun inFlight(file: String): CountDownLatch? = inProgress[file]

    /**
     * Registers the caller as the downloader of [file].
     *
     * @return an already existing latch if another consumer is currently downloading
     * the file, in which case the caller should await it and re-check the cache, or
     * null if the caller now owns the download and must call [finish] when done.
     */
    fun tryStart(file: String): CountDownLatch? = inProgress.putIfAbsent(file, CountDownLatch(1))

    /** Marks the download of [file] as finished and wakes up waiting consumers. */
    fun finish(file: String) {
        inProgress.remove(file)?.countDown()
    }
}
