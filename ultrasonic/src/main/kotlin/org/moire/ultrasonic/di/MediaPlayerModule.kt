package org.moire.ultrasonic.di

import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import org.moire.ultrasonic.model.NowPlayingViewModel
import org.moire.ultrasonic.model.PlayerViewModel
import org.moire.ultrasonic.service.DefaultMediaControllerProvider
import org.moire.ultrasonic.service.ExternalStorageMonitor
import org.moire.ultrasonic.service.MediaControllerProvider
import org.moire.ultrasonic.service.MediaPlayerManager
import org.moire.ultrasonic.service.PlaybackQueueActions
import org.moire.ultrasonic.service.PlaybackRepository
import org.moire.ultrasonic.service.PlaybackStateSerializer
import org.moire.ultrasonic.service.RatingManager
import org.moire.ultrasonic.subsonic.NetworkAndStorageChecker
import org.moire.ultrasonic.subsonic.ShareHandler

/**
 * This Koin module contains the registration of classes related to the media player
 */
val mediaPlayerModule = module {

    // These are dependency-free
    single { PlaybackStateSerializer() }
    single { ExternalStorageMonitor() }
    single { NetworkAndStorageChecker() }
    single { ShareHandler() }

    single<MediaControllerProvider> { DefaultMediaControllerProvider(get()) }
    single<PlaybackRepository> { MediaPlayerManager(get()) }
    single { PlaybackQueueActions(get()) }
    single(createdAtStart = true) { RatingManager.instance }
    viewModel { NowPlayingViewModel(get()) }
    viewModel { PlayerViewModel(get()) }
}
