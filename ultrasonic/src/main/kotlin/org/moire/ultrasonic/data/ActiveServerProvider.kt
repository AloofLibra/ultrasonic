/*
 * ActiveServerProvider.kt
 * Copyright (C) 2009-2022 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.data

import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.moire.ultrasonic.R
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient.Companion.OFFLINE_DB_URL
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.di.DB_FILENAME
import org.moire.ultrasonic.service.MusicServiceFactory.resetMusicService
import org.moire.ultrasonic.service.UltrasonicBus
import org.moire.ultrasonic.util.Constants
import org.moire.ultrasonic.util.Settings
import org.moire.ultrasonic.util.Util
import timber.log.Timber

/**
 * This class can be used to retrieve the properties of the Active Server
 * It caches the settings read up from the DB to improve performance.
 */
class ActiveServerProvider(private val repository: ServerSettingDao) :
    CoroutineScope by CoroutineScope(Dispatchers.IO) {
    private var cachedServer: ServerSetting? = null
    private var cachedDatabase: MetaDatabase? = null
    private var cachedServerId: Int? = null

    @Volatile private var automaticOfflineReason: LibraryAccessState.AutomaticOfflineReason? = null

    init {
        _accessState.value = LibraryAccessState(Settings.activeServer, Settings.explicitOffline)
    }

    fun getLibraryAccessState(): LibraryAccessState = _accessState.value

    /**
     * Observes the library access state. New collectors immediately receive the current
     * state, therefore they don't need to query and render it once before collecting.
     */
    // Named "accessState" so ktlint recognizes it as the backing property of _accessState
    val accessState: StateFlow<LibraryAccessState> get() = _accessState.asStateFlow()

    // Selects manual offline mode without replacing the user's selected server.
    fun setExplicitOffline(enabled: Boolean) {
        val old = _accessState.value
        if (old.explicitOffline == enabled) return
        Settings.explicitOffline = enabled
        publishAccessState(
            old.copy(explicitOffline = enabled, automaticOfflineReason = automaticOfflineReason)
        )
    }

    // Called only for transport failures; auth and API failures must remain visible to the user.
    fun enterAutomaticOffline(reason: LibraryAccessState.AutomaticOfflineReason) {
        if (_accessState.value.explicitOffline || automaticOfflineReason == reason) return
        automaticOfflineReason = reason
        publishAccessState(_accessState.value.copy(automaticOfflineReason = reason))
    }

    fun restoreOnline() {
        if (automaticOfflineReason == null) return
        automaticOfflineReason = null
        publishAccessState(_accessState.value.copy(automaticOfflineReason = null))
    }

    // Converts only transport failures into automatic offline mode. HTTP and Subsonic API errors
    // deliberately do not match this list: credentials and server-side errors need to be shown,
    // not hidden behind offline browsing.
    // Returns true if a transport failure was recognized, i.e. the library is (or is about to
    // be) browsed from the local catalog because of it.
    fun reportNetworkFailure(error: Throwable, playback: Boolean = false): Boolean {
        val state = _accessState.value
        if (state.explicitOffline || state.selectedServerId < 1) return false
        val reason = classifyTransportFailure(error, playback) ?: return false
        // activeServerChanging is synchronous and its subscribers interact with Media3.
        // Network callers commonly run on Dispatchers.IO, so move the whole transition to
        // the main thread before publishing it.
        launch {
            withContext(Dispatchers.Main) {
                enterAutomaticOffline(reason)
            }
        }
        return true
    }

    private fun publishAccessState(newState: LibraryAccessState) {
        val oldState = _accessState.value
        if (oldState == newState) return
        _accessState.value = newState
        resetMusicService()
        // Consumers receive the effective server. The selected server ID remains available
        // through getSelectedServerId() while offline.
        UltrasonicBus.publishActiveServerChanged(getActiveServer())
    }

    // Effective server for UI and service capability checks.
    fun getActiveServer(): ServerSetting =
        if (isOffline()) OFFLINE_DB else getActiveServer(getSelectedServerId())

    // Settings for a concrete server, irrespective of the current access state.
    fun getActiveServer(serverId: Int): ServerSetting {
        if (serverId > OFFLINE_DB_ID) {
            if (cachedServer != null && cachedServer!!.id == serverId) return cachedServer!!

            // Ideally this is the only call where we block the thread while using the repository
            runBlocking {
                withContext(Dispatchers.IO) {
                    cachedServer = repository.findById(serverId)
                }
                Timber.d(
                    "getActiveServer retrieved from DataBase, id: %s cachedServer: %s",
                    serverId,
                    cachedServer
                )
            }

            if (cachedServer != null) {
                return cachedServer!!
            }

            // A deleted server has no meaningful online state to preserve.
            clearSelectedServer()
        }

        return OFFLINE_DB
    }

    /**
     * Resolves the index (sort order) of a server to its id (unique)
     * @param index: The index of the server in the server selector
     * @return id: The unique id of the server
     */
    fun getServerIdFromIndex(index: Int): Int {
        if (index <= OFFLINE_DB_INDEX) {
            // Offline mode is selected
            return OFFLINE_DB_ID
        }

        var id: Int

        runBlocking {
            id = repository.findByIndex(index)?.id ?: 0
        }

        return id
    }

    /**
     * Sets the Active Server by the Server Index in the Server Selector List
     * @param index: The index of the Active Server in the Server Selector List
     */
    fun setActiveServerByIndex(index: Int) {
        Timber.d("setActiveServerByIndex $index")
        if (index <= OFFLINE_DB_INDEX) {
            // Offline mode is selected
            setActiveServerById(OFFLINE_DB_ID)
            return
        }

        launch {
            val serverId = repository.findByIndex(index)?.id ?: 0
            setActiveServerById(serverId)
        }
    }

    /**
     * Sets the Active Server by its unique id
     * @param serverId: The id of the desired server
     */
    fun setActiveServerById(serverId: Int) {
        if (serverId == OFFLINE_DB_ID) {
            setExplicitOffline(true)
            return
        }
        val oldState = _accessState.value
        if (oldState.selectedServerId == serverId && !oldState.explicitOffline &&
            oldState.automaticOfflineReason == null
        ) {
            return
        }

        // Use a coroutine to post the server change to the end of the message queue
        launch {
            withContext(Dispatchers.Main) {
                Settings.activeServer = serverId
                Settings.explicitOffline = false
                automaticOfflineReason = null
                publishAccessState(LibraryAccessState(serverId))
                Timber.i("setActiveServerById done, new id: %s", serverId)
            }
        }
    }

    /** Clears a deleted selected server; unlike manual offline mode, there is nothing to restore. */
    fun clearSelectedServer() {
        launch {
            withContext(Dispatchers.Main) {
                if (_accessState.value.selectedServerId == OFFLINE_DB_ID &&
                    _accessState.value.explicitOffline
                ) {
                    return@withContext
                }
                Settings.activeServer = OFFLINE_DB_ID
                Settings.explicitOffline = true
                automaticOfflineReason = null
                publishAccessState(LibraryAccessState(OFFLINE_DB_ID, explicitOffline = true))
            }
        }
    }

    @Synchronized
    fun getActiveMetaDatabase(): MetaDatabase {
        if (isOffline()) return offlineMetaDatabase

        return getSelectedMetaDatabase()
    }

    /**
     * Metadata for the server selected by the user, even if it is temporarily unreachable.
     * Background work that belongs to that server (for example a completed download) must use
     * this rather than the effective, offline database.
     */
    @Synchronized
    fun getSelectedMetaDatabase(): MetaDatabase {
        val selectedServer = getSelectedServerId()

        if (selectedServer == cachedServerId && cachedDatabase != null) {
            return cachedDatabase!!
        }

        if (selectedServer < 1) {
            return offlineMetaDatabase
        }

        Timber.i("Switching to new database, id:$selectedServer")
        cachedServerId = selectedServer
        cachedDatabase = initDatabase(selectedServer)

        return cachedDatabase!!
    }

    val offlineMetaDatabase: MetaDatabase by lazy {
        initDatabase(0)
    }

    private fun initDatabase(serverId: Int): MetaDatabase = Room.databaseBuilder(
        UApp.applicationContext(),
        MetaDatabase::class.java,
        METADATA_DB + serverId
    )
        .addMigrations(META_MIGRATION_2_3, META_MIGRATION_3_4)
        .fallbackToDestructiveMigrationOnDowngrade(true)
        .build()

    @Synchronized
    fun deleteMetaDatabase(id: Int) {
        cachedDatabase?.close()
        UApp.applicationContext().deleteDatabase(METADATA_DB + id)
        Timber.i("Deleted metadataBase, id:$id")
    }

    /**
     * Sets the minimum Subsonic API version of the current server.
     */
    fun setMinimumApiVersion(apiVersion: String) {
        launch {
            if (cachedServer != null) {
                cachedServer!!.minimumApiVersion = apiVersion
                repository.update(cachedServer!!)
            }
        }
    }

    /**
     * Invalidates the Active Server Setting cache
     * This should be called when the Active Server or one of its properties changes
     */
    fun invalidateCache() {
        Timber.d("Cache is invalidated")
        cachedServer = null
    }

    /**
     * Gets the Rest Url of the Active Server
     * @param method: The Rest resource to use
     * @return The Rest Url of the method on the server
     */
    fun getRestUrl(method: String?): String {
        val builder = StringBuilder(8192)
        val activeServer = getActiveServer()
        val serverUrl: String = activeServer.url
        val username: String = activeServer.userName
        var password: String = activeServer.password

        // Slightly obfuscate password
        password = "enc:" + Util.utf8HexEncode(password)
        builder.append(serverUrl)
        if (builder[builder.length - 1] != '/') {
            builder.append('/')
        }
        builder.append("rest/").append(method).append(".view")
        builder.append("?u=").append(username)
        builder.append("&p=").append(password)
        builder.append("&v=").append(Constants.REST_PROTOCOL_VERSION)
        builder.append("&c=").append(Constants.REST_CLIENT_ID)
        return builder.toString()
    }

    companion object {
        const val METADATA_DB = "$DB_FILENAME-meta-"
        const val OFFLINE_DB_ID = -1
        const val OFFLINE_DB_INDEX = 0

        val OFFLINE_DB = ServerSetting(
            id = OFFLINE_DB_ID,
            index = OFFLINE_DB_INDEX,
            name = UApp.applicationContext().getString(R.string.main_offline),
            url = OFFLINE_DB_URL,
            userName = "",
            password = "",
            jukeboxByDefault = false,
            allowSelfSignedCertificate = false,
            forcePlainTextPassword = false,
            musicFolderId = "",
            minimumApiVersion = null,
            bookmarkSupport = false,
            podcastSupport = false,
            shareSupport = false,
            chatSupport = false,
            videoSupport = false,
            jukeboxSupport = false
        )

        /**
         * Queries if the Active Server is the "Offline" mode of Ultrasonic
         * @return True, if the "Offline" mode is selected
         */
        fun isOffline(): Boolean = _accessState.value.isOffline

        /**
         * Queries the Id of the Active Server
         */

        // The server selected by the user; this is not the effective server while offline.
        fun getSelectedServerId(): Int = Settings.activeServer

        // Deprecated: use getSelectedServerId() when referring to the user's selected server.
        // This name predates the separation between server selection and access state.
        @Deprecated("Use getSelectedServerId()")
        fun getActiveServerId(): Int = getSelectedServerId()

        private val _accessState: MutableStateFlow<LibraryAccessState> =
            MutableStateFlow(LibraryAccessState(Settings.activeServer, Settings.explicitOffline))

        /**
         * Queries if Scrobbling is enabled
         */
        fun isScrobblingEnabled(): Boolean {
            if (isOffline()) {
                return false
            }
            return Settings.scrobbleEnabled
        }

        /**
         * Queries if ID3 tags should be used
         */
        fun shouldUseId3Tags(): Boolean =
            Settings.id3TagsEnabledOnline && (!isOffline() || Settings.id3TagsEnabledOffline)

        /**
         * Queries if Server Scaling is enabled
         */
        fun isServerScalingEnabled(): Boolean {
            if (isOffline()) {
                return false
            }
            return Settings.serverScaling
        }
    }
}
