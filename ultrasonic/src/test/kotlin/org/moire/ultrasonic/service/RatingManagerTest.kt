package org.moire.ultrasonic.service

import android.app.Application
import android.content.Context
import androidx.media3.common.HeartRating
import io.reactivex.rxjava3.disposables.Disposable
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.data.RatingUpdate
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.util.MediaItemConverter
import org.moire.ultrasonic.util.buildMediaItem
import org.moire.ultrasonic.util.toTrack
import org.moire.ultrasonic.di.OFFLINE_MUSIC_SERVICE
import org.moire.ultrasonic.di.ONLINE_MUSIC_SERVICE
import org.mockito.Mockito.after
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoMoreInteractions
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class RatingManagerTest {
    private val service = mock<MusicService>()
    private var previousApp: UApp? = null
    private lateinit var manager: RatingManager
    private var published: Disposable? = null

    @Before
    fun setup() {
        val application = RuntimeEnvironment.getApplication()
        val context = mock<Context>()
        whenever(context.getString(any())).thenAnswer { "setting-${it.arguments[0]}" }
        whenever(context.getSharedPreferences(any(), any())).thenReturn(
            application.getSharedPreferences("rating-manager-test", 0)
        )
        whenever(context.applicationContext).thenReturn(context)
        previousApp = UApp.instance
        UApp.instance = mock<UApp>().also { whenever(it.applicationContext).thenReturn(context) }
        stopKoin()
        startKoin {
            modules(module {
                single<MusicService>(named(OFFLINE_MUSIC_SERVICE)) { service }
                single<MusicService>(named(ONLINE_MUSIC_SERVICE)) { service }
            })
        }
        manager = RatingManager()
    }

    @After
    fun teardown() {
        published?.dispose()
        manager.cancel()
        MediaItemConverter.trackCache.clear()
        MediaItemConverter.mediaItemCache.clear()
        UApp.instance = previousApp
        stopKoin()
    }

    @Test
    fun failedRatingLeavesConfirmedStateAndCanRetryOrRepeatTheSameRequest() {
        doThrow(IOException("offline")).doNothing().whenever(service).star("song")
        val item = buildMediaItem("Song", "song", true)
        item.toTrack()
        val request = RatingUpdate("song", HeartRating(true))
        val results = LinkedBlockingQueue<RatingUpdate>()
        published = RxBus.ratingPublishedObservable.subscribe { results.offer(it) }

        manager.submitRating(request)
        assertEquals(false, results.poll(3, TimeUnit.SECONDS)?.success)
        MediaItemConverter.trackCache.clear()
        assertFalse(item.toTrack().starred)
        manager.submitRating(request)
        val confirmation = results.poll(3, TimeUnit.SECONDS)
        assertEquals(true, confirmation?.success)
        assertEquals(ActiveServerProvider.getActiveServerId(), confirmation?.serverId)
        MediaItemConverter.trackCache.clear()
        assertTrue(item.toTrack().starred)
        manager.submitRating(request)
        assertEquals(true, results.poll(3, TimeUnit.SECONDS)?.success)
        verify(service, after(250).times(3)).star("song")
        verifyNoMoreInteractions(service)
    }

    @Test
    fun aLaterUnlikeWaitsForAnEarlierSlowLike() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        doAnswer {
            entered.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            null
        }.whenever(service).star("song")
        val item = buildMediaItem("Song", "song", true)
        item.toTrack()
        val results = LinkedBlockingQueue<RatingUpdate>()
        published = RxBus.ratingPublishedObservable.subscribe { results.offer(it) }
        try {
            manager.submitRating(RatingUpdate("song", HeartRating(true)))
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            manager.submitRating(RatingUpdate("song", HeartRating(false)))
        } finally {
            release.countDown()
        }
        assertEquals(HeartRating(true), results.poll(3, TimeUnit.SECONDS)?.rating)
        assertEquals(HeartRating(false), results.poll(3, TimeUnit.SECONDS)?.rating)
        MediaItemConverter.trackCache.clear()
        assertFalse(item.toTrack().starred)
        inOrder(service) {
            verify(service).star("song")
            verify(service).unstar("song")
        }
    }

    @Test
    fun mismatchedServerRequestDoesNotReachApi() {
        manager.submitRating(RatingUpdate("song", HeartRating(true),
            serverId = ActiveServerProvider.getActiveServerId() + 1))
        verifyNoInteractions(service)
    }

    @Test
    fun confirmedLikeUnlikeLikeSurvivesCacheEvictionWithoutServerEcho() {
        val item = buildMediaItem("Song", "song", true)
        val source = item.toTrack().serverId
        val results = LinkedBlockingQueue<RatingUpdate>()
        published = RxBus.ratingPublishedObservable.subscribe { results.offer(it) }

        for (expected in listOf(true, false, true)) {
            val desired = !item.toTrack().starred
            assertEquals(expected, desired)
            manager.submitRating(RatingUpdate("song", HeartRating(desired), serverId = source))
            assertEquals(true, results.poll(3, TimeUnit.SECONDS)?.success)
            MediaItemConverter.trackCache.clear()
            assertEquals(expected, item.toTrack().starred)
            assertEquals(expected, item.mediaMetadata.extras?.getBoolean("starred"))
        }
        verify(service, after(250).times(2)).star("song")
        verify(service).unstar("song")
        verifyNoMoreInteractions(service)
    }
}
