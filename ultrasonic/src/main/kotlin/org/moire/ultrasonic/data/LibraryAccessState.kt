package org.moire.ultrasonic.data

/**
 * The server selected by the user is deliberately kept separate from whether it can currently be
 * reached.  In particular, entering offline mode must not make us forget which server to retry.
 */
data class LibraryAccessState(
    val selectedServerId: Int,
    val explicitOffline: Boolean = false,
    val automaticOfflineReason: AutomaticOfflineReason? = null
) {
    val isOffline: Boolean
        get() = explicitOffline || automaticOfflineReason != null || selectedServerId < 1

    /** The server currently exposed to consumers, as opposed to the saved server selection. */
    val effectiveServerId: Int
        get() = if (isOffline) ActiveServerProvider.OFFLINE_DB_ID else selectedServerId

    enum class AutomaticOfflineReason {
        NO_CONNECTIVITY,
        DNS,
        TIMEOUT,
        IO,
        PLAYBACK_NETWORK_ERROR
    }
}
