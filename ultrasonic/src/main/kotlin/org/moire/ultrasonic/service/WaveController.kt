package org.moire.ultrasonic.service

import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import java.util.UUID
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.moire.ultrasonic.api.octo.OctoApiClient
import org.moire.ultrasonic.api.octo.OctoApiException
import org.moire.ultrasonic.api.octo.OctoCapabilities
import org.moire.ultrasonic.api.octo.WaveBatch
import org.moire.ultrasonic.api.octo.WaveQueuePolicy
import org.moire.ultrasonic.api.octo.WaveSong
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.api.subsonic.models.MusicDirectoryChild
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.domain.toTrackEntity
import org.moire.ultrasonic.util.toMediaItem
import org.moire.ultrasonic.util.toTrack
import timber.log.Timber

data class WaveStatus(
    val active: Boolean = false,
    val loading: Boolean = false,
    val relaxed: Boolean = false,
    val error: String? = null
)

/** The service owns the player; this singleton keeps refilling with no Activity alive. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class WaveController(private val store: WaveStore) : KoinComponent {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writes = Mutex()
    private val requests = Mutex()
    private val mutableState = MutableStateFlow(WaveStatus())
    val state: StateFlow<WaveStatus> = mutableState
    private var player: Player? = null
    private var saved: SavedWave? = null
    private var api: OctoApiClient? = null
    private var restoreJob: Job? = null
    private var verificationJob: Job? = null
    private var refillJob: Job? = null
    private var checkpointJob: Job? = null
    private var deletionJob: Job? = null
    private val closingJobs = mutableMapOf<String, Job>()
    private var applying = false
    private var generation = 0
    private var endedReported = false
    private var recoverAfterRefill = false
    var restoring = false
        private set

    private fun newApi() = OctoApiClient(get<SubsonicAPIClient>())

    suspend fun capabilities(): OctoCapabilities = withContext(Dispatchers.IO) {
        if (ActiveServerProvider.isOffline()) OctoCapabilities() else newApi().capabilities()
    }

    fun currentSource(): String? {
        val id = player?.currentMediaItem?.mediaId ?: return null
        return saved?.songs?.firstOrNull { it.song.id == id }?.source
    }

    fun attach(newPlayer: Player) {
        detach()
        player = newPlayer
        newPlayer.addListener(listener)
        restoring = true
        val stamp = generation
        restoreJob = scope.launch {
            try {
                val server = get<ActiveServerProvider>().getActiveServer()
                val snapshot = withContext(Dispatchers.IO) { store.load(server.id) }
                if (stamp != generation) return@launch
                if (!ActiveServerProvider.isOffline()) retryRetired(newApi(), server.id, server.url)
                if (snapshot != null && snapshot.serverUrl == server.url && snapshot.songs.isNotEmpty()) {
                    saved = snapshot
                    api = newApi()
                    applyQueue(snapshot, false)
                    mutableState.value = WaveStatus(active = true, relaxed = snapshot.relaxed)
                    verificationJob = scope.launch {
                        try {
                            requests.withLock {
                                val client = api ?: return@withLock
                                try {
                                    withContext(Dispatchers.IO) { client.restore(snapshot.sessionId) }
                                } catch (error: OctoApiException) {
                                    if (error.code != 404 && error.code != 410) throw error
                                    withNewSession(client, snapshot.serverId, snapshot.serverUrl,
                                        snapshot.discoveryPercent, snapshot.seed) { batch ->
                                        if (stamp != generation) false else appendBatch(batch)
                                    }
                                }
                            }
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            showError(error)
                        } finally {
                            if (stamp == generation) ensureRefill()
                        }
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                showError(error)
            } finally {
                if (stamp == generation) restoring = false
            }
        }
        checkpointJob = scope.launch {
            while (true) {
                delay(10_000)
                if (saved != null) {
                    try {
                        checkpoint()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        showError(error)
                    }
                    ensureRefill()
                }
            }
        }
    }

    fun detach() {
        snapshotPlayer()
        saved?.let { snapshot -> scope.launch { persist(snapshot) } }
        generation++
        api?.cancel()
        restoreJob?.cancel()
        verificationJob?.cancel()
        refillJob?.cancel()
        checkpointJob?.cancel()
        player?.removeListener(listener)
        player = null
        saved = null
        recoverAfterRefill = false
        restoring = false
        mutableState.value = WaveStatus()
    }

    suspend fun start(discoveryPercent: Int = 60, seed: String? = null) {
        require(discoveryPercent in 0..100)
        restoreJob?.join()
        deletionJob?.join()
        check(player != null) { "Playback service is not ready" }
        check(!ActiveServerProvider.isOffline()) { "My Wave needs an Octo connection" }
        refillJob?.cancel()
        api?.cancel()
        verificationJob?.cancel()
        requests.withLock {
            val stamp = generation
            val server = get<ActiveServerProvider>().getActiveServer()
            val client = newApi()
            api = client
            mutableState.value = mutableState.value.copy(loading = true, error = null)
            try {
                withContext(Dispatchers.IO) {
                    check(client.capabilities().myWave) { "This server does not support My Wave" }
                }
                withNewSession(client, server.id, server.url, discoveryPercent, seed) { batch ->
                    check(batch.items.isNotEmpty()) { "My Wave has no playable songs yet" }
                    if (stamp != generation) return@withNewSession false
                    val snapshot = SavedWave(server.id, server.url, batch.sessionId, batch.cursor,
                        discoveryPercent, batch.items.distinctBy { it.song.id },
                        batch.items.map { it.song.id }.toSet(), relaxed = batch.relaxed,
                        hasMore = batch.hasMore, seed = seed)
                    val previous = saved
                    writes.withLock { withContext(Dispatchers.IO) { store.replace(snapshot, previous) } }
                    if (stamp != generation) return@withNewSession false
                    saved = snapshot
                    applyQueue(snapshot, true)
                    mutableState.value = WaveStatus(active = true, relaxed = batch.relaxed)
                    ensureRefill()
                    true
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                showError(error)
                throw error
            } finally {
                mutableState.value = mutableState.value.copy(loading = false)
            }
        }
    }

    /** A response can arrive after cancellation; every unadopted session must still close. */
    private suspend fun withNewSession(
        client: OctoApiClient,
        serverId: Int,
        serverUrl: String,
        discoveryPercent: Int,
        seed: String?,
        adopt: suspend (WaveBatch) -> Boolean
    ) {
        var created: WaveBatch? = null
        var adopted = false
        try {
            val batch = withContext(Dispatchers.IO) {
                client.createSession(discoveryPercent, seed).also { created = it }
            }
            adopted = adopt(batch)
        } finally {
            val batch = created
            if (batch != null) withContext(NonCancellable) {
                if (!adopted) {
                    val abandoned = SavedWave(serverId, serverUrl, batch.sessionId, batch.cursor,
                        discoveryPercent, emptyList(), emptySet(), seed = seed)
                    writes.withLock { withContext(Dispatchers.IO) { store.retire(abandoned) } }
                }
                try {
                    closeRetiredWaves(store, client, serverId, serverUrl)
                } catch (error: Exception) {
                    Timber.w(error, "My Wave session closure will retry")
                    retryRetired(client, serverId, serverUrl)
                }
            }
        }
    }

    private fun retryRetired(client: OctoApiClient, serverId: Int, serverUrl: String) {
        val key = "$serverId|$serverUrl"
        if (closingJobs[key]?.isActive == true) return
        closingJobs[key] = scope.launch {
            var retryDelay = 1_000L
            while (true) {
                try {
                    closeRetiredWaves(store, client, serverId, serverUrl)
                    break
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Timber.w(error, "Could not close previous My Wave session")
                    delay(retryDelay)
                    retryDelay = (retryDelay * 2).coerceAtMost(60_000L)
                }
            }
        }
    }

    suspend fun restoredQueue(): MediaSession.MediaItemsWithStartPosition? {
        restoreJob?.join()
        snapshotPlayer()
        val snapshot = saved ?: return null
        return MediaSession.MediaItemsWithStartPosition(
            snapshot.songs.map { mediaItem(it, snapshot.serverId) }, snapshot.index, snapshot.positionMs)
    }

    suspend fun stop() {
        leaveWave()
        deletionJob?.join()
    }

    /** Called when the user replaces the queue with ordinary library tracks. */
    fun leaveWave() {
        snapshotPlayer()
        val previous = saved ?: return
        val oldClient = api ?: return
        generation++
        api?.cancel()
        restoreJob?.cancel()
        verificationJob?.cancel()
        refillJob?.cancel()
        saved = null
        restoring = false
        mutableState.value = WaveStatus()
        deletionJob = scope.launch {
            writes.withLock { withContext(Dispatchers.IO) { store.retire(previous) } }
            retryRetired(oldClient, previous.serverId, previous.serverUrl)
        }
    }

    fun feedback(type: String) {
        require(type == "like" || type == "dislike")
        val current = player ?: return
        val id = current.currentMediaItem?.mediaId ?: return
        enqueueFeedback(id, type, current.currentPosition)
        if (type == "dislike" && current.hasNextMediaItem()) current.seekToNextMediaItem()
    }

    private fun enqueueFeedback(id: String, type: String, position: Long) {
        val snapshot = saved ?: return
        if (id !in snapshot.issued) return
        val event = PendingWaveFeedback(UUID.randomUUID().toString(), id, type,
            position.coerceAtLeast(0), snapshot.sessionId)
        saved = snapshot.copy(feedback = snapshot.feedback + event)
        scope.launch {
            checkpoint()
            ensureRefill()
        }
    }

    private fun ensureRefill() {
        if (saved == null || refillJob?.isActive == true) return
        refillJob = scope.launch {
            requests.withLock {
                var retryDelay = 1_000L
                while (saved != null) {
                    val snapshot = saved ?: break
                    val current = player ?: break
                    val needsBatch = snapshot.hasMore && (current.playbackState == Player.STATE_ENDED ||
                        WaveQueuePolicy.shouldRefill(current.waveRemainingSongs() + 1, 0))
                    if (!needsBatch && snapshot.feedback.isEmpty()) break
                    val stamp = generation
                    val client = api ?: newApi().also { api = it }
                    mutableState.value = mutableState.value.copy(loading = needsBatch, error = null)
                    try {
                        flushFeedback(client, stamp)
                        if (needsBatch) {
                            try {
                                val batch = withContext(Dispatchers.IO) {
                                    client.next(snapshot.sessionId, snapshot.cursor)
                                }
                                if (stamp != generation) break
                                appendBatch(batch)
                            } catch (error: OctoApiException) {
                                if (error.code != 404 && error.code != 410) throw error
                                withNewSession(client, snapshot.serverId, snapshot.serverUrl,
                                    snapshot.discoveryPercent, snapshot.seed) { batch ->
                                    if (stamp != generation) false else appendBatch(batch)
                                }
                            }
                        }
                        mutableState.value = mutableState.value.copy(loading = false, error = null)
                        retryDelay = 1_000L
                        if (needsBatch) delay(1_000)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        if (stamp != generation) break
                        showError(error)
                        delay(retryDelay)
                        retryDelay = (retryDelay * 2).coerceAtMost(60_000L)
                    }
                }
            }
        }
    }

    private suspend fun flushFeedback(client: OctoApiClient, stamp: Int) {
        while (true) {
            val snapshot = saved ?: return
            val event = snapshot.feedback.firstOrNull() ?: return
            try {
                withContext(Dispatchers.IO) {
                    client.feedback(event.sessionId.ifBlank { snapshot.sessionId }, event.eventId, event.songId,
                        event.type, event.positionMs)
                }
            } catch (error: OctoApiException) {
                if (error.code !in setOf(400, 404, 410, 422)) throw error
            }
            if (stamp != generation) return
            saved = saved?.copy(feedback = saved!!.feedback.filterNot { it.eventId == event.eventId })
            checkpoint()
        }
    }

    private suspend fun appendBatch(batch: WaveBatch): Boolean {
        snapshotPlayer()
        val snapshot = saved ?: return false
        val current = player ?: return false
        val stamp = generation
        val queued = snapshot.songs.drop(snapshot.index + 1).map { it.song.id }.toSet()
        val items = WaveQueuePolicy.newSongs(batch.items, snapshot.seen, queued, batch.relaxed)
        val resumedSession = batch.sessionId != snapshot.sessionId
        val updated = snapshot.copy(sessionId = batch.sessionId, cursor = batch.cursor,
            songs = snapshot.songs + items, seen = snapshot.seen + items.map { it.song.id },
            issued = if (resumedSession) batch.items.map { it.song.id }.toSet()
                else snapshot.issued + batch.items.map { it.song.id },
            feedback = if (resumedSession) emptyList() else snapshot.feedback,
            relaxed = batch.relaxed, hasMore = batch.hasMore)
        applying = true
        try {
            writes.withLock { withContext(Dispatchers.IO) {
                store.replace(updated, if (resumedSession) snapshot else null)
            } }
            if (stamp != generation) return false
            saved = updated
            current.addMediaItems(items.map { mediaItem(it, updated.serverId) })
            if ((current.playbackState == Player.STATE_ENDED || recoverAfterRefill) && items.isNotEmpty()) {
                recoverAfterRefill = false
                current.seekTo(snapshot.songs.size, 0)
                current.prepare()
                if (current.playWhenReady) current.play()
            }
        } finally {
            applying = false
        }
        mutableState.value = mutableState.value.copy(relaxed = batch.relaxed)
        return true
    }

    private fun mediaItem(item: WaveSong, serverId: Int): MediaItem = item.song.toTrackEntity(serverId)
        .toMediaItem()

    private fun applyQueue(snapshot: SavedWave, autoPlay: Boolean) {
        val current = player ?: return
        applying = true
        recoverAfterRefill = false
        try {
            current.playWhenReady = autoPlay
            current.shuffleModeEnabled = false
            current.repeatMode = Player.REPEAT_MODE_OFF
            current.setMediaItems(snapshot.songs.map { mediaItem(it, snapshot.serverId) },
                snapshot.index.coerceIn(0, snapshot.songs.lastIndex), snapshot.positionMs)
            current.prepare()
            if (autoPlay) current.play()
        } finally {
            applying = false
        }
    }

    private fun snapshotPlayer() {
        val snapshot = saved ?: return
        val current = player ?: return
        val items = snapshot.songs.associateBy { it.song.id }
        val songs = (0 until current.mediaItemCount).map {
            val item = current.getMediaItemAt(it)
            val track = item.toTrack()
            val known = items[item.mediaId]
            if (known != null) known.copy(song = known.song.copy(
                starred = if (track.starred) known.song.starred ?: Calendar.getInstance() else null))
            else track.let {
                WaveSong(MusicDirectoryChild(id = track.id, title = track.title.orEmpty(),
                    album = track.album.orEmpty(), artist = track.artist.orEmpty(),
                    coverArt = track.coverArt.orEmpty(), duration = track.duration ?: -1,
                    contentType = track.contentType.orEmpty(), suffix = track.suffix.orEmpty(),
                    albumId = track.albumId.orEmpty(), artistId = track.artistId.orEmpty()), "library")
            }
        }
        if (songs.isEmpty()) return
        saved = snapshot.copy(songs = songs, index = current.currentMediaItemIndex.coerceAtLeast(0),
            positionMs = current.currentPosition.coerceAtLeast(0))
    }

    private suspend fun checkpoint() {
        if (applying) return
        snapshotPlayer()
        saved?.let { persist(it) }
    }

    private suspend fun persist(snapshot: SavedWave) = writes.withLock {
        withContext(Dispatchers.IO) { store.save(snapshot) }
    }

    private fun showError(error: Exception) {
        Timber.w(error, "My Wave request failed")
        mutableState.value = mutableState.value.copy(loading = false,
            error = error.message ?: "Could not reach Octo; the saved queue is still available")
    }

    private val listener = object : Player.Listener {
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo, reason: Int) {
            if (applying || saved == null) return
            val type = WaveQueuePolicy.feedbackType(reason, oldPosition.mediaItemIndex,
                newPosition.mediaItemIndex)
            if (type != null) oldPosition.mediaItem?.mediaId?.let {
                enqueueFeedback(it, type, oldPosition.positionMs)
            }
            endedReported = false
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (applying || saved == null) return
            val current = player ?: return
            // Keep previous available while bounding memory during day-long sessions.
            if (!current.shuffleModeEnabled && current.currentMediaItemIndex > WaveQueuePolicy.RETAIN_PREVIOUS) {
                applying = true
                current.removeMediaItems(0, current.currentMediaItemIndex - WaveQueuePolicy.RETAIN_PREVIOUS)
                applying = false
            }
            scope.launch { checkpoint() }
            ensureRefill()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            if (applying || saved == null) return
            if (timeline.isEmpty) {
                leaveWave()
                return
            }
            scope.launch { checkpoint() }
            ensureRefill()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (applying || saved == null) return
            if (playbackState == Player.STATE_ENDED && !endedReported) {
                endedReported = true
                player?.currentMediaItem?.mediaId?.let {
                    enqueueFeedback(it, "completed", player?.currentPosition ?: 0)
                }
            }
            scope.launch { checkpoint() }
            ensureRefill()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!applying && saved != null) scope.launch { checkpoint() }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (applying || saved == null) return
            val current = player ?: return
            current.currentMediaItem?.mediaId?.let {
                enqueueFeedback(it, "unavailable", current.currentPosition)
            }
            if (current.hasNextMediaItem()) {
                applying = true
                current.seekToNextMediaItem()
                current.prepare()
                current.play()
                applying = false
                scope.launch { checkpoint() }
            } else {
                recoverAfterRefill = true
            }
            ensureRefill()
        }
    }
}

internal fun Player.waveRemainingSongs(): Int {
    var index = currentMediaItemIndex
    if (index == C.INDEX_UNSET) return 0
    var count = 0
    while (count <= WaveQueuePolicy.REFILL_REMAINING) {
        index = currentTimeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, shuffleModeEnabled)
        if (index == C.INDEX_UNSET) return count
        count++
    }
    return count
}

/** Use the captured server transport; closing never follows a newly selected server. */
internal suspend fun closeRetiredWaves(
    store: WaveStore,
    client: OctoApiClient,
    serverId: Int,
    serverUrl: String
) = withContext(Dispatchers.IO) {
    for (snapshot in store.retired(serverId, serverUrl)) {
        for (event in snapshot.feedback) {
            try {
                client.feedback(event.sessionId.ifBlank { snapshot.sessionId }, event.eventId,
                    event.songId, event.type, event.positionMs)
            } catch (error: OctoApiException) {
                if (error.code !in setOf(400, 404, 410, 422)) throw error
            }
        }
        val sessions = snapshot.feedback.map { it.sessionId.ifBlank { snapshot.sessionId } }.toSet() +
            snapshot.sessionId
        for (sessionId in sessions) {
            try {
                client.delete(sessionId)
            } catch (error: OctoApiException) {
                if (error.code != 404 && error.code != 410) throw error
            }
        }
        store.closed(snapshot.sessionId)
    }
}
