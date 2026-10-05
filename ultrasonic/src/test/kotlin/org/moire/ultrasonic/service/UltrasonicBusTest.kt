/*
 * UltrasonicBusTest.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import androidx.media3.common.HeartRating
import androidx.media3.common.Rating
import androidx.media3.common.StarRating
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEmpty
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldContain
import org.junit.Test
import org.junit.runner.RunWith
import org.moire.ultrasonic.data.RatingUpdate
import org.moire.ultrasonic.data.ServerSetting
import org.robolectric.RobolectricTestRunner

/**
 * Verifies the publish/subscribe wiring of the [UltrasonicBus] event bus: each publisher
 * feeds exactly its documented flow, events are delivered to active collectors, and
 * (being a replay-less SharedFlow) late subscribers do not receive past events.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UltrasonicBusTest {

    private val server = ServerSetting(
        id = 1,
        index = 0,
        name = "server",
        url = "https://example.com",
        userName = "user",
        password = "pass",
        jukeboxByDefault = false,
        allowSelfSignedCertificate = false,
        forcePlainTextPassword = false,
        musicFolderId = null,
        minimumApiVersion = null
    )

    @Test
    fun `activeServerChanged delivers published servers`() = runTest {
        val received = mutableListOf<ServerSetting>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.activeServerChanged.collect { received += it }
        }

        UltrasonicBus.publishActiveServerChanged(server)

        received.shouldContain(server)
    }

    @Test
    fun `themeChangedEvent delivers a unit event`() = runTest {
        val received = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.themeChangedEvent.collect { received += Unit }
        }

        UltrasonicBus.publishThemeChanged()

        received.size shouldBeEqualTo 1
    }

    @Test
    fun `musicFolderChangedEvent delivers the folder`() = runTest {
        val received = mutableListOf<UltrasonicBus.Folder>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.musicFolderChangedEvent.collect { received += it }
        }

        UltrasonicBus.publishMusicFolderChanged(UltrasonicBus.Folder("42"))

        received shouldBeEqualTo listOf(UltrasonicBus.Folder("42"))
    }

    @Test
    fun `musicFolderChangedEvent accepts a null folder id`() = runTest {
        val received = mutableListOf<UltrasonicBus.Folder>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.musicFolderChangedEvent.collect { received += it }
        }

        UltrasonicBus.publishMusicFolderChanged(UltrasonicBus.Folder(null))

        received shouldBeEqualTo listOf(UltrasonicBus.Folder(null))
    }

    @Test
    fun `trackDownloadState delivers state changes`() = runTest {
        val received = mutableListOf<UltrasonicBus.TrackDownloadState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.trackDownloadState.collect { received += it }
        }

        val event = UltrasonicBus.TrackDownloadState(
            "abc",
            DownloadState.DOWNLOADING,
            50
        )
        UltrasonicBus.publishTrackDownloadState(event)

        received shouldBeEqualTo listOf(event)
    }

    @Test
    fun `publishRatingSubmitted feeds ratingSubmitter and not ratingPublished`() = runTest {
        val submitted = mutableListOf<RatingUpdate>()
        val published = mutableListOf<RatingUpdate>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.ratingSubmitter.collect { submitted += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.ratingPublished.collect { published += it }
        }

        val update = RatingUpdate("abc", StarRating(5))
        UltrasonicBus.publishRatingSubmitted(update)

        submitted shouldBeEqualTo listOf(update)
        published.shouldBeEmpty()
    }

    @Test
    fun `publishRatingPublished feeds ratingPublished and not ratingSubmitter`() = runTest {
        val submitted = mutableListOf<RatingUpdate>()
        val published = mutableListOf<RatingUpdate>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.ratingSubmitter.collect { submitted += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.ratingPublished.collect { published += it }
        }

        val update = RatingUpdate("abc", HeartRating(true), success = true)
        UltrasonicBus.publishRatingPublished(update)

        published shouldBeEqualTo listOf(update)
        submitted.shouldBeEmpty()
    }

    @Test
    fun `dismissNowPlayingCommand delivers a unit event`() = runTest {
        val received = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.dismissNowPlayingCommand.collect { received += Unit }
        }

        UltrasonicBus.publishDismissNowPlayingCommand()

        received.size shouldBeEqualTo 1
    }

    @Test
    fun `late subscribers receive no previously published events`() = runTest {
        UltrasonicBus.publishActiveServerChanged(server)
        UltrasonicBus.publishTrackDownloadState(
            UltrasonicBus.TrackDownloadState("x", DownloadState.DONE, 100)
        )
        UltrasonicBus.publishRatingSubmitted(RatingUpdate("x", StarRating(1)))

        val servers = mutableListOf<ServerSetting>()
        val downloads = mutableListOf<UltrasonicBus.TrackDownloadState>()
        val ratings = mutableListOf<RatingUpdate>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.activeServerChanged.collect { servers += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.trackDownloadState.collect { downloads += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.ratingSubmitter.collect { ratings += it }
        }

        servers.shouldBeEmpty()
        downloads.shouldBeEmpty()
        ratings.shouldBeEmpty()
    }

    @Test
    fun `multiple subscribers on the same flow each receive the event`() = runTest {
        val first = mutableListOf<Rating>()
        val second = mutableListOf<Rating>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.ratingSubmitter.collect { first += it.rating }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UltrasonicBus.ratingSubmitter.collect { second += it.rating }
        }

        UltrasonicBus.publishRatingSubmitted(RatingUpdate("abc", HeartRating(true)))

        (first + second).size shouldBeEqualTo 2
    }
}
