package org.moire.ultrasonic.di

import org.koin.dsl.module
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.service.MusicServiceFactory
import org.moire.ultrasonic.subsonic.ImageLoaderProvider
import org.moire.ultrasonic.util.CacheCleaner

/**
 * This Koin module contains the registration of general classes needed for Ultrasonic
 */
val applicationModule = module {
    single { ActiveServerProvider(get()) }

    // Must NOT live in musicServiceModule: that module is unloaded/reloaded by the
    // factory itself whenever the library access state changes.
    single { MusicServiceFactory(get()) }

    single { ImageLoaderProvider() }
    single { CacheCleaner() }
}
