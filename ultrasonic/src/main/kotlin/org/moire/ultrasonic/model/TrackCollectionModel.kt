/*
 * TrackCollectionModel.kt
 * Copyright (C) 2009-2021 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.model

import android.content.Context
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.domain.MusicDirectory
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.service.CachedMusicService
import org.moire.ultrasonic.service.DownloadManager
import org.moire.ultrasonic.service.DownloadState
import org.moire.ultrasonic.service.MusicServiceFactory
import org.moire.ultrasonic.util.CommunicationError
import org.moire.ultrasonic.util.Util
import timber.log.Timber

/*
* Model for retrieving different collections of tracks from the API
*/
class TrackCollectionModel(
    applicationContext: Context,
    activeServerProvider: ActiveServerProvider,
    musicServiceFactory: MusicServiceFactory,
    communicationError: CommunicationError,
    private val downloadManager: DownloadManager
) : GenericListModel(
    applicationContext,
    activeServerProvider,
    musicServiceFactory,
    communicationError
) {

    val currentList: MutableLiveData<List<MusicDirectory.Child>> = MutableLiveData()
    private var loadedUntil: Int = 0
    private var albumRefreshJob: Job? = null

    /*
     * Especially when dealing with indexes, this method can return Albums, Entries or a mix of both!
     */
    suspend fun getMusicDirectory(refresh: Boolean, id: String, name: String?) {
        albumRefreshJob?.cancel()
        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val musicDirectory = service.getMusicDirectory(id, name, refresh)
            currentListIsSortable = true
            updateList(musicDirectory)
        }
    }

    suspend fun getAlbum(refresh: Boolean, id: String, name: String?) {
        albumRefreshJob?.cancel()
        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val musicDirectory: MusicDirectory = service.getAlbumAsDir(id, name, refresh)
            currentListIsSortable = true
            updateList(musicDirectory)
        }
    }

    @Suppress("TooGenericExceptionCaught") // A failed refresh must leave cached content visible.
    suspend fun getAlbumWithBackgroundRefresh(id: String, name: String?, useId3Tags: Boolean) {
        albumRefreshJob?.cancel()
        val service = musicServiceFactory.getMusicService()
        val cached = withContext(Dispatchers.IO) {
            (service as? CachedMusicService)?.getCachedAlbumDirectory(id, useId3Tags)
        }
        if (cached == null) {
            if (useId3Tags) getAlbum(false, id, name) else getMusicDirectory(false, id, name)
            return
        }

        currentListIsSortable = true
        currentList.value = cached.getChildren()
        albumRefreshJob = viewModelScope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) {
                    if (useId3Tags) {
                        service.getAlbumAsDir(id, name, true)
                    } else {
                        service.getMusicDirectory(id, name, true)
                    }
                }
                currentList.value = fresh.getChildren()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Timber.w(exception, "Could not refresh cached album")
            }
        }
    }

    suspend fun getSongsForGenre(genre: String, count: Int, offset: Int, append: Boolean) {
        // Handle the logic for endless scrolling:
        // If appending the existing list, set the offset from where to load
        var newOffset = offset
        if (append) newOffset += (count + loadedUntil)

        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val musicDirectory = service.getSongsByGenre(genre, count, newOffset)
            currentListIsSortable = false
            updateList(musicDirectory, append)

            // Update current offset
            loadedUntil = newOffset
        }
    }

    suspend fun getStarred() {
        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val musicDirectory: MusicDirectory

            musicDirectory = if (activeServerProvider.shouldUseId3Tags()) {
                Util.getSongsFromSearchResult(service.getStarred2())
            } else {
                Util.getSongsFromSearchResult(service.getStarred())
            }
            currentListIsSortable = false
            updateList(musicDirectory)
        }
    }

    suspend fun getVideos(refresh: Boolean) {
        showHeader = false

        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val videos = service.getVideos(refresh)
            if (videos != null) {
                currentListIsSortable = false
                updateList(videos)
            }
        }
    }

    suspend fun getRandom(size: Int, append: Boolean) {
        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val musicDirectory = service.getRandomSongs(size)
            currentListIsSortable = false
            updateList(musicDirectory, append)
        }
    }

    suspend fun getPlaylist(playlistId: String, playlistName: String) {
        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val musicDirectory = service.getPlaylist(playlistId, playlistName)
            currentListIsSortable = false
            updateList(musicDirectory)
        }
    }

    suspend fun getPodcastEpisodes(podcastChannelId: String) {
        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val musicDirectory = service.getPodcastEpisodes(podcastChannelId)
            if (musicDirectory != null) {
                currentListIsSortable = false
                updateList(musicDirectory)
            }
        }
    }

    suspend fun getShare(shareId: String) {
        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val musicDirectory = MusicDirectory()

            val shares = service.getShares(true)

            for (share in shares) {
                if (share.id == shareId) {
                    for (entry in share.getEntries()) {
                        musicDirectory.add(entry)
                    }
                    break
                }
            }
            currentListIsSortable = false
            updateList(musicDirectory)
        }
    }

    suspend fun getBookmarks() {
        withContext(Dispatchers.IO) {
            val service = musicServiceFactory.getMusicService()
            val musicDirectory = Util.getSongsFromBookmarks(service.getBookmarks())
            currentListIsSortable = false
            updateList(musicDirectory)
        }
    }

    private fun updateList(root: MusicDirectory, append: Boolean = false) {
        val newList = if (append) {
            // Prevent duplicates.
            (currentList.value!! + root.getChildren()).distinctBy { it.id }
        } else {
            root.getChildren()
        }

        currentList.postValue(newList)
    }

    @Synchronized
    fun calculateButtonState(selection: List<Track>, onComplete: (ButtonStates) -> Unit) {
        val enabled = selection.isNotEmpty()
        var unpinEnabled = false
        var deleteEnabled = false
        var downloadEnabled = false
        var pinnedCount = 0

        viewModelScope.launch(Dispatchers.IO) {
            for (song in selection) {
                when (downloadManager.getDownloadState(song)) {
                    DownloadState.DONE -> {
                        deleteEnabled = true
                    }

                    DownloadState.PINNED -> {
                        deleteEnabled = true
                        pinnedCount++
                        unpinEnabled = true
                    }

                    DownloadState.IDLE, DownloadState.FAILED -> {
                        downloadEnabled = true
                    }

                    else -> {}
                }
            }
        }.invokeOnCompletion {
            val pinEnabled = selection.size > pinnedCount

            onComplete(
                ButtonStates(
                    all = enabled,
                    pin = pinEnabled,
                    unpin = unpinEnabled,
                    delete = deleteEnabled,
                    download = downloadEnabled
                )
            )
        }
    }

    companion object {
        data class ButtonStates(
            val all: Boolean,
            val pin: Boolean,
            val unpin: Boolean,
            val delete: Boolean,
            val download: Boolean
        )
    }
}
