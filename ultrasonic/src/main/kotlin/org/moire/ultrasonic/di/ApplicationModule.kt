package org.moire.ultrasonic.di

import org.koin.core.Koin
import org.koin.dsl.module
import org.moire.ultrasonic.adapters.PopupMenuFactory
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.service.MusicServiceFactory
import org.moire.ultrasonic.subsonic.ImageLoaderProvider
import org.moire.ultrasonic.subsonic.VideoPlayer
import org.moire.ultrasonic.util.CacheCleaner
import org.moire.ultrasonic.util.CommunicationError
import org.moire.ultrasonic.util.ContextMenuUtil
import org.moire.ultrasonic.util.DownloadUtil

/**
 * This Koin module contains the registration of general classes needed for Ultrasonic
 */
val applicationModule = module {
    single { ActiveServerProvider(get()) }

    // Must NOT live in musicServiceModule: that module is unloaded/reloaded by the
    // factory itself whenever the library access state changes.
    single { MusicServiceFactory(get(), getKoin()) }

    // The ImageLoaderProvider resolves the SubsonicAPIClient and the ServerID from the
    // music service module at request time, because that module is regenerated whenever
    // the active server changes. It therefore receives the Koin instance itself instead
    // of a fixed snapshot of its definitions.
    single { ImageLoaderProvider(getKoin()) }

    single { PopupMenuFactory(get()) }
    single { CacheCleaner(get(), get()) }
    single { CommunicationError(get()) }
    single { DownloadUtil(get(), get(), get()) }
    single { ContextMenuUtil(get(), get(), get()) }
    single { VideoPlayer(get()) }
}
