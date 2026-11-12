/*
 * DownloadManager.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.MutableLiveData
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.PriorityBlockingQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.toLocalMediaCatalogEntry
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.service.DownloadState.Companion.isFinalState
import org.moire.ultrasonic.subsonic.ImageLoaderProvider
import org.moire.ultrasonic.util.CacheCleaner
import org.moire.ultrasonic.util.FileUtil.getCompleteFile
import org.moire.ultrasonic.util.FileUtil.getPartialFile
import org.moire.ultrasonic.util.FileUtil.getPinnedFile
import org.moire.ultrasonic.util.Settings
import org.moire.ultrasonic.util.Storage
import org.moire.ultrasonic.util.Util
import timber.log.Timber

private const val CHECK_INTERVAL = 5000L
private const val MAX_RETRY_INTERVAL = 60000L

/**
 * Owns the download queue, the active downloads and all download state.
 *
 * This is the injectable counterpart of the former static [DownloadService] companion:
 * the Android [DownloadService] is now only a thin lifecycle shell (foreground service,
 * notification, Wi-Fi lock, storage monitor) which attaches itself here, while all queue
 * management, task bookkeeping and state publication live in this class. Being a plain
 * injectable singleton, the manager can be unit tested without an Android service.
 *
 * The manager may be used while no service is attached: enqueueing downloads simply
 * requests the service start, and processing begins once [attachService] is called.
 */
@Suppress("TooManyFunctions", "MagicNumber", "NestedBlockDepth")
class DownloadManager(
    private val activeServerProvider: ActiveServerProvider,
    private val cacheCleaner: CacheCleaner,
    private val musicServiceFactory: MusicServiceFactory,
    private val imageLoaderProvider: ImageLoaderProvider,
    private val serviceController: DownloadServiceController
) {
    /**
     * The lifecycle counterpart of the manager. The Android service implements this;
     * tests provide a simple fake.
     */
    interface Host {
        /** Whether the storage the service registered its monitor for is usable. */
        val isExternalStorageAvailable: Boolean

        /** The queue is drained and no downloads are active; the host should stop itself. */
        fun onDownloadsDrained()
    }

    private var host: Host? = null
    private var scope: CoroutineScope? = null
    private var isShuttingDown = false
    private val retryHandler = Handler(Looper.getMainLooper())
    private var nextRetryDelay = CHECK_INTERVAL
    private var cooldownUntil = 0L
    private val retryRunnable = Runnable { processNextTracks() }

    private val downloadQueue = PriorityBlockingQueue<DownloadableTrack>()
    private val activeDownloads = ConcurrentHashMap<String, DownloadTask>()
    private val failedList = ConcurrentHashMap<String, DownloadableTrack>()

    // The last published progress percentage per track id. It allows UI elements which
    // rebind a track (e.g. a recycled list row) to restore the current progress value
    // immediately instead of flashing zero until the next progress event arrives.
    private val downloadProgress = ConcurrentHashMap<String, Int>()

    val observableDownloads = MutableLiveData<List<Track>>()

    private var backgroundPriorityCounter = 100

    /**
     * Called by the service in [android.app.Service.onCreate]. Creates the task scope and
     * processes anything that was queued while the service was not running.
     */
    @Synchronized
    fun attachService(serviceHost: Host) {
        host = serviceHost
        isShuttingDown = false

        // Create Coroutine lifecycle scope. We use a SupervisorJob(), otherwise the failure of
        // one task would mean the failure of all tasks!
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        // Process anything that was queued while no service was running (this includes
        // enqueues that happened while a service start was still in flight).
        processNextTracks()
    }

    /**
     * Called by the service in [android.app.Service.onDestroy]. Cancels all tasks, drains
     * the queue and drops the scope; queue state survives for the next service instance.
     */
    @Synchronized
    fun detachService() {
        host = null
        isShuttingDown = true
        clearDownloads()
        downloadProgress.clear()
        observableDownloads.value = listOf()

        scope?.cancel()
        scope = null
    }

    @Synchronized
    fun processNextTracks() {
        val serviceScope = scope ?: return
        val serviceHost = host ?: return

        val remainingCooldown = cooldownUntil - SystemClock.elapsedRealtime()
        if (remainingCooldown > 0 && downloadQueue.isNotEmpty()) {
            scheduleProcessing(remainingCooldown)
            return
        }

        retryHandler.removeCallbacks(retryRunnable)
        if (
            !Util.hasUsableNetwork() ||
            !Util.isExternalStoragePresent() ||
            !serviceHost.isExternalStorageAvailable
        ) {
            scheduleProcessing(CHECK_INTERVAL)
            return
        }

        Timber.v("DownloadManager processNextTracks checking downloads")
        var listChanged = false

        // Fill up active List with waiting tasks
        while (activeDownloads.size < Settings.parallelDownloads && downloadQueue.peek() != null) {
            // Use poll() instead of remove() which throws an Exception if there is no element.
            val track: DownloadableTrack = downloadQueue.poll() ?: continue

            val downloadTask = DownloadTask(
                track,
                serviceScope,
                ::downloadStateChangedCallback,
                musicServiceFactory,
                imageLoaderProvider,
                activeServerProvider
            )
            activeDownloads[track.id] = downloadTask

            downloadTask.start()
            listChanged = true
        }

        // Stop the service when done downloading
        if (activeDownloads.isEmpty()) {
            cacheCleaner.cleanSpace()
            serviceHost.onDownloadsDrained()
        }

        if (listChanged) {
            updateLiveData()
        }
    }

    private fun scheduleProcessing(delay: Long) {
        if (isShuttingDown) return
        retryHandler.removeCallbacks(retryRunnable)
        retryHandler.postDelayed(retryRunnable, delay)
    }

    @Synchronized
    internal fun downloadStateChangedCallback(
        item: DownloadableTrack,
        downloadState: DownloadState,
        progress: Int?
    ) {
        postState(item.track, downloadState, progress)

        // Requeue/record BEFORE processing the next tracks, so that a RETRYING item is
        // already eligible for polling; otherwise a retry could be stranded until the
        // next callback fires.
        when (downloadState) {
            DownloadState.FAILED -> {
                downloadQueue.remove(item)
                failedList[item.id] = item
            }

            DownloadState.RETRYING -> {
                item.tryCount++
                downloadQueue.add(item)
            }

            else -> {}
        }

        if (downloadState.isFinalState()) {
            activeDownloads.remove(item.id)
            when (downloadState) {
                DownloadState.RETRYING, DownloadState.FAILED -> if (!isShuttingDown &&
                    host != null
                ) {
                    cooldownUntil = SystemClock.elapsedRealtime() + nextRetryDelay
                    nextRetryDelay = (nextRetryDelay * 2).coerceAtMost(MAX_RETRY_INTERVAL)
                }

                DownloadState.DONE, DownloadState.PINNED -> nextRetryDelay = CHECK_INTERVAL

                else -> {}
            }
            processNextTracks()
        }
    }

    @Synchronized
    fun download(
        tracks: List<Track>,
        save: Boolean = false,
        isHighPriority: Boolean = false,
        updateSaveFlag: Boolean = false
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            downloadAsync(tracks, save, isHighPriority, updateSaveFlag)
        }
    }

    suspend fun downloadAsync(
        tracks: List<Track>,
        save: Boolean = false,
        isHighPriority: Boolean = false,
        updateSaveFlag: Boolean = false
    ) {
        withContext(Dispatchers.IO) {
            // Remove tracks which are already downloaded and update the save flag
            // if needed
            var filteredTracks = if (updateSaveFlag) {
                setSaveFlagForTracks(save, tracks)
            } else {
                removeDownloadedTracksFromList(tracks)
            }

            // Remove tracks which are currently downloading
            filteredTracks = filteredTracks.filter {
                !downloadQueue.any { i -> i.id == it.id } &&
                    !activeDownloads.containsKey(it.id)
            }

            // The remaining tracks should be added to the download queue
            // By using the counter we ensure that the songs are added in the correct order
            var priority = 0
            val selectedServerId = activeServerProvider.getSelectedServerId()
            val tracksToDownload =
                filteredTracks.map {
                    val sourceServerId = it.downloadSourceServerId(selectedServerId)
                    DownloadableTrack(
                        it.copy(serverId = sourceServerId),
                        sourceServerId,
                        save,
                        0,
                        if (isHighPriority) priority++ else backgroundPriorityCounter++
                    )
                }

            if (tracksToDownload.isNotEmpty()) {
                downloadQueue.addAll(tracksToDownload)
                tracksToDownload.forEach { postState(it.track, DownloadState.QUEUED) }
                processNextTracksOnService()
            }
        }
    }

    private fun removeDownloadedTracksFromList(tracks: List<Track>): List<Track> {
        // Use existence checks instead of Storage.getFromPath here: with the default
        // java.io based storage root, getFromPath returns a file wrapper even for
        // nonexistent paths, which would wrongly filter out every track.
        return tracks.filter { track ->
            when {
                Storage.isPathExists(track.getCompleteFile()) -> {
                    postState(track, DownloadState.DONE)
                    false
                }

                Storage.isPathExists(track.getPinnedFile()) -> {
                    postState(track, DownloadState.PINNED)
                    false
                }

                else -> true
            }
        }
    }

    private fun updateLiveData() {
        val temp: MutableList<Track> = ArrayList()
        temp.addAll(activeDownloads.values.map { it.downloadTrack.track })
        temp.addAll(downloadQueue.map { x -> x.track })
        observableDownloads.postValue(temp.distinct().sorted())
    }

    @Synchronized
    fun clearDownloads() {
        retryHandler.removeCallbacks(retryRunnable)
        cooldownUntil = 0L
        nextRetryDelay = CHECK_INTERVAL
        // Clear the pending queue
        while (!downloadQueue.isEmpty()) {
            postState(downloadQueue.remove().track, DownloadState.IDLE)
        }
        // Cancel all active downloads
        for (download in activeDownloads) {
            download.value.cancel()
        }
        activeDownloads.clear()
        updateLiveData()
    }

    private fun setSaveFlagForTracks(shouldPin: Boolean, tracks: List<Track>): List<Track> {
        // Walk through the tracks. If a track is pinned or complete and needs to be changed
        // to the other state, rename it, but don't return it, thereby excluding it from
        // further processing.
        // If it is neither pinned nor saved, return it, so that it can be processed.
        val filteredTracks: List<Track> = tracks.map { track ->
            // Gate on existence checks instead of getFromPath's nullability: with the
            // default java.io based storage root, getFromPath returns a file wrapper
            // even for nonexistent paths.
            val completeFile = if (Storage.isPathExists(track.getCompleteFile())) {
                Storage.getFromPath(track.getCompleteFile())
            } else {
                null
            }
            val pinnedFile = if (Storage.isPathExists(track.getPinnedFile())) {
                Storage.getFromPath(track.getPinnedFile())
            } else {
                null
            }

            if (shouldPin) {
                completeFile?.let {
                    Storage.renameOrDeleteIfAlreadyExists(it, track.getPinnedFile())
                    postState(track, DownloadState.PINNED)
                }
            } else {
                pinnedFile?.let {
                    Storage.renameOrDeleteIfAlreadyExists(it, track.getCompleteFile())
                    postState(track, DownloadState.DONE)
                }
            }
            val localPath = when {
                Storage.isPathExists(track.getPinnedFile()) -> track.getPinnedFile()
                Storage.isPathExists(track.getCompleteFile()) -> track.getCompleteFile()
                else -> null
            }
            localPath?.let { updateLocalMediaCatalog(track, it) }
            track
        }

        // Update Pinned flag of items in progress
        downloadQueue.filter { item -> tracks.any { it.id == item.id } }
            .forEach { it.pinned = shouldPin }
        tracks.forEach {
            activeDownloads[it.id]?.downloadTrack?.pinned = shouldPin
        }
        tracks.forEach {
            failedList[it.id]?.pinned = shouldPin
        }
        return filteredTracks
    }

    fun requestStop() {
        serviceController.stopService()
        failedList.clear()
    }

    /** Finishes work for a server before its metadata database is closed and deleted. */
    suspend fun cancelForServer(serverId: Int) {
        val tasks = synchronized(this) {
            downloadQueue.removeIf { it.sourceServerId == serverId }
            failedList.entries.removeIf { it.value.sourceServerId == serverId }
            activeDownloads.values.filter { it.downloadTrack.sourceServerId == serverId }
        }
        tasks.forEach { it.cancelAndJoin() }
        updateLiveData()
    }

    private fun delete(track: Track) {
        CoroutineScope(Dispatchers.IO).launch {
            deleteAsync(track)
        }
    }

    private suspend fun deleteAsync(track: Track) {
        withContext(Dispatchers.IO) {
            downloadQueue.get(track.id)?.let { downloadQueue.remove(it) }
            failedList.remove(track.id)
            cancelDownload(track)

            Storage.delete(track.getPartialFile())
            // A legacy filename can be shared by catalog rows from different servers.
            // Delete the catalog record first and only remove a completed file when it has no owners.
            val catalog = activeServerProvider.offlineMetaDatabase.localMediaCatalogDao()
            val sourceServerId = if (track.serverId > 0) {
                track.serverId
            } else {
                activeServerProvider.getSelectedServerId()
            }
            val catalogEntry = catalog.get(sourceServerId, track.id)
            val pathsToDelete = if (catalogEntry != null) {
                listOf(catalogEntry.localPath)
            } else {
                // Downloads created before the catalog may still need the legacy lookup.
                listOf(track.getCompleteFile(), track.getPinnedFile())
            }
            catalog.delete(sourceServerId, track.id)
            pathsToDelete.distinct().forEach { path ->
                if (catalog.referencesToPath(path) == 0) Storage.delete(path)
            }
            postState(track, DownloadState.IDLE)
            cacheCleaner.cleanDatabaseSelective(track)
            pathsToDelete.forEach(Util::scanMedia)
        }
    }

    @Synchronized
    fun unpin(tracks: List<Track>) {
        tracks.forEach(::unpin)
    }

    @Synchronized
    fun delete(tracks: List<Track>) {
        tracks.forEach(::delete)
    }

    suspend fun unpinAsync(tracks: List<Track>) {
        tracks.forEach { unpinAsync(it) }
    }

    suspend fun deleteAsync(tracks: List<Track>) {
        tracks.forEach { deleteAsync(it) }
    }

    private fun unpin(track: Track) {
        CoroutineScope(Dispatchers.IO).launch {
            unpinAsync(track)
        }
    }

    private suspend fun unpinAsync(track: Track) {
        withContext(Dispatchers.IO) {
            // Update Pinned flag of items in progress
            downloadQueue.get(track.id)?.pinned = false
            activeDownloads[track.id]?.downloadTrack?.pinned = false
            failedList[track.id]?.pinned = false

            val pinnedFile = track.getPinnedFile()
            if (!Storage.isPathExists(pinnedFile)) return@withContext
            val file = Storage.getFromPath(track.getPinnedFile()) ?: return@withContext
            try {
                Storage.rename(file, track.getCompleteFile())
            } catch (ignored: FileAlreadyExistsException) {
                // Play console has revealed a crash when for some reason both files exist
                Storage.delete(file.path)
            }
            if (Storage.isPathExists(track.getCompleteFile())) {
                updateLocalMediaCatalog(track, track.getCompleteFile())
            }
            postState(track, DownloadState.DONE)
        }
    }

    private fun updateLocalMediaCatalog(track: Track, localPath: String) {
        val sourceServerId = if (track.serverId > 0) {
            track.serverId
        } else {
            activeServerProvider.getSelectedServerId()
        }
        activeServerProvider
            .offlineMetaDatabase.localMediaCatalogDao()
            .upsert(
                track.toLocalMediaCatalogEntry(
                    sourceServerId = sourceServerId,
                    localPath = localPath,
                    pinned = localPath == track.getPinnedFile()
                )
            )
    }

    @Suppress("ReturnCount")
    fun getDownloadState(track: Track): DownloadState {
        // The activeDownloads lookup below reports DOWNLOADING or RETRYING for tracks
        // that are being downloaded right now; QUEUED is only correct for tracks that
        // are still waiting in the queue.
        if (downloadQueue.contains(track.id)) return DownloadState.QUEUED

        val downloadableTrack = activeDownloads[track.id]?.downloadTrack
        if (downloadableTrack != null) {
            if (downloadableTrack.tryCount > 0) return DownloadState.RETRYING
            return DownloadState.DOWNLOADING
        }
        if (failedList[track.id] != null) return DownloadState.FAILED
        if (Storage.isPathExists(track.getCompleteFile())) return DownloadState.DONE
        if (Storage.isPathExists(track.getPinnedFile())) return DownloadState.PINNED
        return DownloadState.IDLE
    }

    private fun processNextTracksOnService() {
        if (host != null) {
            processNextTracks()
        } else {
            // The service is not running; it is started now and processNextTracks is
            // triggered from attachService once the service is up.
            startService()
        }
    }

    private fun cancelDownload(track: Track) {
        activeDownloads[track.id]?.cancel()
    }

    private fun postState(track: Track, state: DownloadState, progress: Int? = null) {
        if (progress != null) {
            downloadProgress[track.id] = progress
        } else if (state.isFinalState() || state == DownloadState.IDLE) {
            // The download is over (or was given up for a retry): forget the stale
            // percentage so a rebinding row does not display it for another track.
            downloadProgress.remove(track.id)
        }
        UltrasonicBus.publishTrackDownloadState(
            UltrasonicBus.TrackDownloadState(
                track.id,
                state,
                progress
            )
        )
    }

    /**
     * The last progress percentage published for a track which is still downloading,
     * or null if the track is not downloading or its size is unknown.
     */
    fun getDownloadProgress(track: Track): Int? = downloadProgress[track.id]

    /**
     * Tracks which are queued or actively downloading in this manager.
     *
     * The CacheCleaner uses this to protect the files of in-flight downloads from
     * its partial file cleanup; without it a cleanup triggered by a completed
     * download can delete the partial files of the other parallel downloads.
     */
    fun inFlightDownloads(): List<Track> =
        (downloadQueue.map { it.track } + activeDownloads.values.map { it.downloadTrack.track })
            .distinctBy { it.id }

    private fun startService() {
        try {
            serviceController.startService()
        } catch (e: IllegalStateException) {
            Timber.w(e, "Failed to start download service: the app is in the background")
        }
    }

    fun PriorityBlockingQueue<DownloadableTrack>.get(id: String): DownloadableTrack? {
        for (el in this) {
            if (el.id == id) return el
        }
        return null
    }

    fun PriorityBlockingQueue<DownloadableTrack>.contains(id: String): Boolean =
        (this.get(id) != null)
}

/**
 * Starts and stops the [DownloadService] through the Android context. Kept separate from
 * [DownloadManager] so the manager itself stays free of Android context handling and can
 * be unit tested with a stubbed controller.
 */
class DownloadServiceController(private val context: Context) {
    fun startService() {
        val intent = Intent(context, DownloadService::class.java)
        context.startForegroundService(intent)
    }

    fun stopService() {
        val intent = Intent(context, DownloadService::class.java)
        context.stopService(intent)
    }
}
