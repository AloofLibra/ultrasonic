/*
 * DownloadsFragment.kt
 * Copyright (C) 2009-2021 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.fragment

import android.app.Application
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.viewModelScope
import io.reactivex.rxjava3.disposables.CompositeDisposable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import org.moire.ultrasonic.R
import org.moire.ultrasonic.adapters.TrackViewBinder
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.model.GenericListModel
import org.moire.ultrasonic.service.DownloadService
import org.moire.ultrasonic.service.MediaPlayerManager
import org.moire.ultrasonic.service.MusicService
import org.moire.ultrasonic.service.DownloadState
import org.moire.ultrasonic.service.DownloadState.Companion.isFinalState
import org.moire.ultrasonic.service.RxBus
import org.moire.ultrasonic.service.plusAssign
import org.moire.ultrasonic.subsonic.VideoPlayer
import org.moire.ultrasonic.util.ContextMenuUtil
import org.moire.ultrasonic.util.CommunicationError
import org.moire.ultrasonic.util.Util
import org.moire.ultrasonic.util.Storage
import org.moire.ultrasonic.util.FileUtil.getPinnedFile

/**
 * Displays saved offline tracks together with active and failed downloads.
 */
class DownloadsFragment : MultiListFragment<Track>() {
    private val mediaPlayerManager: MediaPlayerManager by inject()

    /**
     * The ViewModel to use to get the data
     */
    override val listModel: DownloadListModel by viewModels()

    /**
     * The central function to pass a query to the model and return a LiveData object
     */
    override fun getLiveData(refresh: Boolean, append: Boolean): LiveData<List<Track>> {
        return listModel.getList()
    }

    override fun setTitle(title: String?) {
        FragmentTitle.setTitle(this, Util.appContext().getString(R.string.menu_downloads))
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        viewAdapter.register(
            TrackViewBinder(
                { track, position ->
                    if (track.isVideo) VideoPlayer.playVideo(requireContext(), track)
                    else mediaPlayerManager.playTrackList(viewAdapter.getCurrentList(), position)
                },
                ::onContextMenuItemSelected,
                checkable = false,
                draggable = false,
                lifecycleOwner = viewLifecycleOwner
            )
        )

        val liveDataList = listModel.getList()

        emptyTextView.setText(R.string.download_empty)
        liveDataList.observe(viewLifecycleOwner) { tracks ->
            emptyView.isVisible = tracks.isNullOrEmpty()
            viewAdapter.submitList(tracks)
        }
    }

    override fun onContextMenuItemSelected(menuItem: MenuItem, item: Track): Boolean {
        return ContextMenuUtil.handleContextMenuTracks(
            menuItem, listOf(item), mediaPlayerManager, this
        )
    }

    override fun onItemClick(item: Track) {
        mediaPlayerManager.playTrackList(listOf(item), 0)
    }
}

class DownloadListModel(application: Application) : GenericListModel(application) {
    private val downloads = MediatorLiveData<List<Track>>()
    private val subscriptions = CompositeDisposable()
    private var loadJob: Job? = null

    init {
        downloads.addSource(DownloadService.observableDownloads) { reload() }
        subscriptions += RxBus.trackDownloadStateObservable
            .filter { it.state.isFinalState() || it.state == DownloadState.IDLE }
            .observeOn(RxBus.mainThread())
            .subscribe { reload() }
        subscriptions += RxBus.activeServerChangedObservable.subscribe { reload() }
    }

    fun getList(): LiveData<List<Track>> {
        reload()
        return downloads
    }

    override fun load(
        isOffline: Boolean,
        useId3Tags: Boolean,
        musicService: MusicService,
        refresh: Boolean
    ) {
        reload()
    }

    private fun reload() {
        viewModelScope.launch(Dispatchers.Main.immediate + CommunicationError.getHandler(context)) {
            loadJob?.cancel()
            loadJob = launch {
                val serverId = ActiveServerProvider.getActiveServerId()
                val queued = DownloadService.observableDownloads.value.orEmpty()
                val tracks: List<Track> = withContext(Dispatchers.IO) {
                    val saved = activeServerProvider.offlineMetaDatabase.trackDao().get()
                        .filter { Storage.isPathExists(it.getPinnedFile()) }
                    (queued + saved).filter {
                        serverId == ActiveServerProvider.OFFLINE_DB_ID || it.serverId == serverId
                    }.distinctBy { it.serverId to it.id }.sorted()
                }
                downloads.value = tracks
            }
        }
    }

    override fun onCleared() {
        subscriptions.dispose()
        super.onCleared()
    }
}
