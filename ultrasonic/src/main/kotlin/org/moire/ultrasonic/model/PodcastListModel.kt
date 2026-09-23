/*
 * PodcastListModel.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */
package org.moire.ultrasonic.model

import android.app.Application
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import org.moire.ultrasonic.domain.PodcastsChannel
import org.moire.ultrasonic.service.MusicService

/**
 * Provides a ViewModel which contains the list of available Podcast channels
 */
class PodcastListModel(application: Application) : GenericListModel(application) {
    private val channels: MutableLiveData<List<PodcastsChannel>> = MutableLiveData()

    /**
     * Retrieves the Podcast channels in a LiveData
     */
    fun getItems(refresh: Boolean, swipe: SwipeRefreshLayout): LiveData<List<PodcastsChannel>> {
        // Don't reload the data if navigating back to the view that was active before.
        // This way, we keep the scroll position
        if (channels.value?.isEmpty() != false || refresh) {
            backgroundLoadFromServer(refresh, swipe)
        }
        return channels
    }

    override fun load(
        isOffline: Boolean,
        useId3Tags: Boolean,
        musicService: MusicService,
        refresh: Boolean
    ) {
        super.load(isOffline, useId3Tags, musicService, refresh)

        channels.postValue(musicService.getPodcastsChannels(refresh))
    }
}
