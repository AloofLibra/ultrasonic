/*
 * CoverArtFetcherTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.imageloader

import android.content.Context
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import coil3.decode.DataSource
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldNotBe
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Answers
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.api.subsonic.response.StreamResponse
import org.moire.ultrasonic.util.FileUtil
import org.robolectric.RobolectricTestRunner
import retrofit2.Response
import timber.log.Timber

@RunWith(RobolectricTestRunner::class)
class CoverArtFetcherTest {
    private val mockApiClient: SubsonicAPIClient = mock(defaultAnswer = Answers.RETURNS_DEEP_STUBS)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val imageLoader = coil3.ImageLoader.Builder(context).build()

    @Before
    fun setUp() {
        FileUtil.cachedUltrasonicDirectory = File(
            Environment.getExternalStorageDirectory(),
            "Android/data/org.moire.ultrasonic"
        )
        clearAlbumArtDirectory()
    }

    @After
    fun tearDown() {
        clearAlbumArtDirectory()
    }

    private fun clearAlbumArtDirectory() {
        FileUtil.albumArtDirectory.listFiles()?.forEach { it.delete() }
        FileUtil.albumArtDirectory.mkdirs()
    }

    @Test
    fun `Should throw IOException when request to api failed`() = runTest {
        // Create the fetcher under test.
        val fetcher = CoverArtFetcher.Factory { mockApiClient }.create(
            CoverArtRequest("some", "-1", 0),
            Options(context),
            imageLoader
        )

        // Create and return a fake stream response with an error code.
        val streamResponse = StreamResponse(null, null, 500)
        whenever(
            mockApiClient.toStreamResponse(any())
        ).thenReturn(streamResponse)

        // Verify we throw an IOException when getting a bad stream response.
        var thrown = false
        try {
            fetcher.fetch()
        } catch (ioException: IOException) {
            thrown = true
            Timber.d("Caught expected exception: %s", ioException)
        }
        thrown shouldBeEqualTo true
    }

    @Test
    fun `Should load bitmap from network`() = runTest {
        // Create the fetcher under test.
        val id = "id"
        val size = 0
        val fetcher = CoverArtFetcher.Factory { mockApiClient }.create(
            CoverArtRequest(id, "someCacheKey.jpg", size),
            Options(context),
            imageLoader
        )

        // Prepare a fake stream response with a test image.
        val testImage = "Big_Buck_Bunny.jpeg"
        val streamResponse = StreamResponse(
            loadResourceStream(testImage),
            apiError = null,
            responseHttpCode = 200
        )

        // If the correct subsonic API is called return the above fake stream response.
        val mockResponse: Response<ResponseBody> = mock()
        `when`(mockApiClient.api.getCoverArt(id, size.toLong()).execute()).thenReturn(mockResponse)
        `when`(
            mockApiClient.toStreamResponse(mockResponse)
        ).thenReturn(streamResponse)

        // Run the fetch and validate the result.
        val result = fetcher.fetch() as SourceFetchResult
        result.dataSource shouldBeEqualTo DataSource.NETWORK
        result.source shouldNotBe null
        val expectedFile = File(javaClass.classLoader!!.getResource(testImage).toURI())
        val actualFile = result.source.file().toFile()
        actualFile.readLines() shouldBeEqualTo expectedFile.readLines()
    }

    @Test
    fun `Fetch pinned image from disk`() = runTest {
        // Create the fetcher under test.
        val id = "id"
        val size = 0
        val cacheKey = "Big_Buck_Bunny.jpeg"
        val fetcher = CoverArtFetcher.Factory { mockApiClient }.create(
            CoverArtRequest(id, cacheKey, size),
            Options(context),
            imageLoader
        )

        // Copy the test image into the pinned album art directory so the fetcher can find it.
        val sourceFile = File(javaClass.classLoader!!.getResource(cacheKey).toURI())
        val cachedAlbumArtFile = File(FileUtil.albumArtDirectory, cacheKey)
        sourceFile.copyTo(cachedAlbumArtFile)

        // Fetch and validate the result.
        val result = fetcher.fetch() as ImageFetchResult
        result.dataSource shouldBeEqualTo DataSource.DISK
        result.image shouldNotBe null
    }

    @Test
    fun `Should cache the network image to disk`() = runTest {
        // Create the fetcher under test.
        val id = "id"
        val size = 0
        val cacheKey = "someCacheKey.jpeg"
        val fetcher = CoverArtFetcher.Factory { mockApiClient }.create(
            CoverArtRequest(id, cacheKey, size),
            Options(context),
            imageLoader
        )

        // Prepare a fake stream response with a test image.
        val testImage = "Big_Buck_Bunny.jpeg"
        val streamResponse = StreamResponse(
            loadResourceStream(testImage),
            apiError = null,
            responseHttpCode = 200
        )

        val mockResponse: Response<ResponseBody> = mock()
        `when`(mockApiClient.api.getCoverArt(id, size.toLong()).execute()).thenReturn(mockResponse)
        whenever(mockApiClient.toStreamResponse(mockResponse)).thenReturn(streamResponse)

        // Run the fetch and validate the result.
        val result = fetcher.fetch() as SourceFetchResult
        result.dataSource shouldBeEqualTo DataSource.NETWORK

        // The downloaded image must have been written to the album art cache so that
        // later requests are served from disk instead of the network again.
        val cachedFile = File(FileUtil.albumArtDirectory, cacheKey)
        cachedFile.exists() shouldBeEqualTo true
        val expectedFile = File(javaClass.classLoader!!.getResource(testImage).toURI())
        cachedFile.readBytes() shouldBeEqualTo expectedFile.readBytes()

        // The atomic write must not leave temporary files behind.
        FileUtil.albumArtDirectory.listFiles()!!.none { it.name.endsWith(".tmp") }
            .shouldBeEqualTo(true)
    }

    @Test
    fun `Should wait for an in-flight download of the larger image`() = runTest {
        // Create the fetcher under test. The fetch request is for a small image.
        val id = "id"
        val size = 0
        val cacheKeySmall = "Big_Buck_Bunny.jpeg-small"
        val cacheKeyLarge = "Big_Buck_Bunny.jpeg"
        val fetcher = CoverArtFetcher.Factory { mockApiClient }.create(
            CoverArtRequest(id, cacheKeySmall, size),
            Options(context),
            imageLoader
        )

        val sourceFile = File(javaClass.classLoader!!.getResource(cacheKeyLarge).toURI())

        // Simulate another consumer (e.g. the offline cache task) that is currently
        // downloading the large variant of the cover.
        // A null return means this caller registered the download successfully.
        CoverArtDownloadRegistry.tryStart(FileUtil.getAlbumArtFile(cacheKeyLarge))
            .shouldBeEqualTo(null)

        // Start the fetch while the large image is still being downloaded.
        val fetch = async(Dispatchers.IO) { fetcher.fetch() }

        // Give the fetcher time to reach the wait for the in-flight download.
        Thread.sleep(500)

        // Finish the other download, which caches the large image on disk.
        sourceFile.copyTo(File(FileUtil.albumArtDirectory, cacheKeyLarge), overwrite = true)
        CoverArtDownloadRegistry.finish(FileUtil.getAlbumArtFile(cacheKeyLarge))

        // The fetcher must be served from the disk cache instead of fetching the small
        // image from the network again.
        val result = fetch.await() as ImageFetchResult
        result.dataSource shouldBeEqualTo DataSource.DISK
        result.image shouldNotBe null

        // The small variant must never have been requested from the network.
        verify(mockApiClient.api, never()).getCoverArt(any(), any())
        File(FileUtil.albumArtDirectory, cacheKeySmall).exists() shouldBeEqualTo false
    }

    @Test
    fun `Fetch pinned image from disk falling back to larger image`() = runTest {
        // Create the fetcher under test. The fetch request is for a small image.
        val id = "id"
        val size = 0
        val cacheKeySmall = "Big_Buck_Bunny.jpeg-small"
        val cacheKeyLarge = "Big_Buck_Bunny.jpeg"
        val fetcher = CoverArtFetcher.Factory { mockApiClient }.create(
            CoverArtRequest(id, cacheKeySmall, size),
            Options(context),
            imageLoader
        )

        // Copy the test image into the pinned album art directory so the fetcher can find it. We
        // only make a large version of the image so the initial cache check for the small image
        // will fail but we should fall back to the larger image.
        val sourceFile = File(javaClass.classLoader!!.getResource(cacheKeyLarge).toURI())
        val cachedAlbumArtFile = File(FileUtil.albumArtDirectory, cacheKeyLarge)
        sourceFile.copyTo(cachedAlbumArtFile)

        // Fetch and validate the result.
        val result = fetcher.fetch() as ImageFetchResult
        result.dataSource shouldBeEqualTo DataSource.DISK
        result.image shouldNotBe null
    }
}
