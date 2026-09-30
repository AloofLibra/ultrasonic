/*
 This file is part of Subsonic.

 Subsonic is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 Subsonic is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with Subsonic.  If not, see <http://www.gnu.org/licenses/>.

 Copyright 2009 (C) Sindre Mehus
 */
package org.moire.ultrasonic.service

import org.koin.core.Koin
import org.koin.core.qualifier.named
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.LibraryAccessState
import org.moire.ultrasonic.di.OFFLINE_MUSIC_SERVICE
import org.moire.ultrasonic.di.ONLINE_MUSIC_SERVICE
import org.moire.ultrasonic.di.musicServiceModule
import timber.log.Timber

/*
 * TODO: When the music service module is regenerated, a large number of classes are completely
 * newly instantiated, which take quite a bit of time.
 */

/**
 * Provides the [MusicService] matching the current library access state.
 *
 * The Subsonic client snapshots the server settings when its Koin module is loaded, so
 * after an access state change (server switch, offline transition, ...) the module must
 * be regenerated before the next service is handed out. Instead of relying on an
 * external reset call, [getMusicService] checks for itself whether the module is still
 * valid for the current state, and regenerates it if needed.
 */
class MusicServiceFactory(
    private val activeServerProvider: ActiveServerProvider,
    // The Koin instance is injected instead of using the KoinComponent service locator,
    // because this factory is the one component that must resolve from a Koin module
    // that is regenerated at runtime (see below).
    private val koin: Koin
) {

    // Identifies the access state the module was last loaded for. Only the transition
    // dimensions are compared: server property edits (invalidateCache) intentionally do
    // not regenerate the module.
    private var loadedStateKey: Triple<Int, Boolean, LibraryAccessState.AutomaticOfflineReason?>? =
        null

    private val accessStateKey: Triple<Int, Boolean, LibraryAccessState.AutomaticOfflineReason?>
        get() {
            val state = activeServerProvider.getLibraryAccessState()
            return Triple(
                state.selectedServerId,
                state.explicitOffline,
                state.automaticOfflineReason
            )
        }

    fun getMusicService(): MusicService {
        ensureMusicServiceUpToDate()
        return if (activeServerProvider.isOffline()) {
            koin.get(named(OFFLINE_MUSIC_SERVICE))
        } else {
            koin.get(named(ONLINE_MUSIC_SERVICE))
        }
    }

    /**
     * Regenerates the music service module immediately, e.g. after the properties of
     * the active server were edited. The next [getMusicService] call then serves the
     * updated services.
     */
    @Synchronized
    fun resetMusicService() {
        Timber.i("Regenerating Koin Music Service Module")
        koin.unloadModules(listOf(musicServiceModule))
        koin.loadModules(listOf(musicServiceModule))
        loadedStateKey = accessStateKey
    }

    // Regenerate the module if the access state changed since the last load.
    @Synchronized
    private fun ensureMusicServiceUpToDate() {
        val currentKey = accessStateKey
        if (currentKey == loadedStateKey) return

        resetMusicService()
    }
}
