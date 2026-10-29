/*
 * CoverArtFetcher.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.imageloader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import okio.buffer
import okio.source
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.util.FileUtil
import org.moire.ultrasonic.util.FileUtil.SUFFIX_LARGE
import org.moire.ultrasonic.util.FileUtil.SUFFIX_SMALL
import org.moire.ultrasonic.util.Util
import timber.log.Timber

data class CoverArtRequest(val id: String, val cacheKey: String, val size: Int)

class CoverArtKeyer : Keyer<CoverArtRequest> {
    override fun key(data: CoverArtRequest, options: Options): String? = data.cacheKey
}

class CoverArtFetcher(
    private val coverArtRequest: CoverArtRequest,
    private val options: Options,
    private val client: SubsonicAPIClient
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        // Check the cache before sending out a network request
        getCachedImage()?.let { return it }

        // If the other size variant of this image is currently being downloaded (e.g. the
        // offline cache task prefetches the large cover while a list row wants the small
        // one), wait for it: afterwards the cache fallback above can serve the request
        // without issuing a second network request.
        awaitInFlightDownload(counterpartFile())
        getCachedImage()?.let { return it }

        // Download the image ourselves. If another consumer is already downloading the
        // exact same file, wait for it and re-check the cache instead of downloading it
        // twice.
        val file = FileUtil.getAlbumArtFile(coverArtRequest.cacheKey)
        while (true) {
            val inFlight = CoverArtDownloadRegistry.tryStart(file) ?: break
            inFlight.await()
            getCachedImage()?.let { return it }
        }

        try {
            // Try to fetch the image from the API
            // Inverted call order, because Mockito has problems with chained calls.
            val response = client.toStreamResponse(
                client.api.getCoverArt(
                    coverArtRequest.id,
                    coverArtRequest.size.toLong()
                ).execute()
            )

            // Handle the response
            if (!response.hasError() && response.stream != null) {
                // Persist the image so that later requests - including retried requests
                // from rows that were cancelled after scrolling out of view - are served
                // from disk instead of downloading the image from the network again.
                val bytes = response.stream!!.use { it.readBytes() }
                runCatching { writeCoverArtFileAtomically(file, bytes) }.onFailure {
                    Timber.w(it, "Could not cache cover art to %s", file)
                }

                return SourceFetchResult(
                    ImageSource(ByteArrayInputStream(bytes).source().buffer(), options.fileSystem),
                    null,
                    DataSource.NETWORK
                )
            }

            // Throw an error if still not successful
            throw IOException("${response.apiError}")
        } finally {
            CoverArtDownloadRegistry.finish(file)
        }
    }

    /**
     * Waits for a download of [file] that is currently running in another consumer, if any.
     */
    private fun awaitInFlightDownload(file: String?) {
        if (file == null) return
        CoverArtDownloadRegistry.inFlight(file)?.let { it.await() }
    }

    /**
     * Returns the cache file of the same cover art in the other size variant (small <->
     * large), or null if this request's key does not carry a size suffix.
     */
    private fun counterpartFile(): String? {
        val counterpartKey = when {
            coverArtRequest.cacheKey.endsWith(SUFFIX_SMALL) ->
                coverArtRequest.cacheKey.replace(SUFFIX_SMALL, SUFFIX_LARGE)

            coverArtRequest.cacheKey.endsWith(SUFFIX_LARGE) ->
                coverArtRequest.cacheKey.replace(SUFFIX_LARGE, SUFFIX_SMALL)

            else -> return null
        }
        return FileUtil.getAlbumArtFile(counterpartKey)
    }

    private fun getCachedImage(): FetchResult? {
        val result = getCachedImage(coverArtRequest.cacheKey)
        if (result != null) return result
        // The image wasn't cached, check if a large version is cached that we can later downsize.
        val largeKey = coverArtRequest.cacheKey.replace(SUFFIX_SMALL, SUFFIX_LARGE)
        if (largeKey == coverArtRequest.cacheKey) {
            // We were already checking for the large image, nothing found in the cache.
            return null
        }
        // Check for the large size in the cache.
        return getCachedImage(largeKey)
    }

    private fun getCachedImage(cacheKey: String): FetchResult? {
        val bitmap = getAlbumArtBitmapFromDisk(cacheKey, coverArtRequest.size) ?: return null
        return ImageFetchResult(
            bitmap.asImage(),
            false,
            DataSource.DISK
        )
    }

    private fun getAlbumArtBitmapFromDisk(filename: String, size: Int?): Bitmap? {
        val albumArtFile = FileUtil.getAlbumArtFile(filename)
        val bitmap: Bitmap? = null
        if (File(albumArtFile).exists()) {
            return getBitmapFromDisk(albumArtFile, size, bitmap)
        }
        return null
    }

    private fun getBitmapFromDisk(path: String, size: Int?, bitmap: Bitmap?): Bitmap? {
        var bitmap1 = bitmap
        val opt = BitmapFactory.Options()
        if (size != null && size > 0) {
            // With this flag we only calculate the size first
            opt.inJustDecodeBounds = true

            // Decode the size
            BitmapFactory.decodeFile(path, opt)

            // Now set the remaining flags
            opt.inSampleSize = Util.calculateInSampleSize(
                opt,
                size,
                Util.getScaledHeight(opt.outHeight.toDouble(), opt.outWidth.toDouble(), size)
            )

            // Enable real decoding
            opt.inJustDecodeBounds = false
        }
        try {
            bitmap1 = BitmapFactory.decodeFile(path, opt)
        } catch (expected: Exception) {
            Timber.e(expected, "Exception in BitmapFactory.decodeFile()")
        }
        return bitmap1
    }

    /**
     * The client is resolved lazily through [clientProvider] at request time, because the
     * SubsonicAPIClient is regenerated whenever the active server changes.
     */
    class Factory(private val clientProvider: () -> SubsonicAPIClient) :
        Fetcher.Factory<CoverArtRequest> {
        override fun create(
            data: CoverArtRequest,
            options: Options,
            imageLoader: coil3.ImageLoader
        ): Fetcher = CoverArtFetcher(data, options, clientProvider())
    }

    companion object {
        /**
         * Writes [bytes] to a temporary file next to [targetPath] and then atomically
         * renames it over the target, so concurrent readers never see a partially written
         * cover art file.
         */
        internal fun writeCoverArtFileAtomically(targetPath: String, bytes: ByteArray) {
            val target = File(targetPath)
            if (target.exists()) return

            val temp = File.createTempFile(target.name, ".tmp", target.parentFile)
            try {
                FileOutputStream(temp).use { it.write(bytes) }
                if (!temp.renameTo(target)) {
                    // The target appeared in the meantime or the rename failed,
                    // don't leave the temporary file behind.
                    temp.delete()
                }
            } catch (e: IOException) {
                temp.delete()
                throw e
            }
        }
    }
}
