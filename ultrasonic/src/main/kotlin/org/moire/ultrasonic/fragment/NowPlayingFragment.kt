/*
 * NowPlayingFragment.kt
 * Copyright (C) 2009-2022 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.fragment

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.HeartRating
import org.moire.ultrasonic.activity.NavigationActivity
import com.google.android.material.button.MaterialButton
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import java.lang.Exception
import kotlin.math.abs
import org.koin.android.ext.android.inject
import org.koin.androidx.scope.ScopeFragment
import org.moire.ultrasonic.R
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.ActiveServerProvider.Companion.isOffline
import org.moire.ultrasonic.data.RatingUpdate
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.service.MediaPlayerManager
import org.moire.ultrasonic.service.RxBus
import org.moire.ultrasonic.service.plusAssign
import org.moire.ultrasonic.subsonic.ImageLoaderProvider
import org.moire.ultrasonic.util.Util.applyTheme
import org.moire.ultrasonic.util.Util.getNotificationImageSize
import org.moire.ultrasonic.util.toTrack
import timber.log.Timber

/**
 * Contains the mini-now playing information box displayed at the bottom of the screen
 */
class NowPlayingFragment : ScopeFragment() {

    private var downX = 0f
    private var downY = 0f

    private var playButton: MaterialButton? = null
    private var nowPlayingAlbumArtImage: ImageView? = null
    private var nowPlayingTrack: TextView? = null
    private var nowPlayingArtist: TextView? = null

    private val rxBusSubscription = CompositeDisposable()
    private var likeButton: MaterialButton? = null
    private var progressBar: ProgressBar? = null
    private var pendingLike: Pair<Int, String>? = null
    private val mediaPlayerManager: MediaPlayerManager by inject()
    private val imageLoaderProvider: ImageLoaderProvider by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme(this.context)
        super.onCreate(savedInstanceState)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.now_playing, container, false)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        progressBar = view.findViewById(R.id.mywave_mini_progress)
        playButton = view.findViewById(R.id.now_playing_control_play)
        likeButton = view.findViewById(R.id.mywave_mini_like)
        likeButton!!.setOnClickListener {
            val track = mediaPlayerManager.currentMediaItem?.toTrack() ?: return@setOnClickListener
            if (isOffline() || track.serverId != ActiveServerProvider.getActiveServerId() ||
                pendingLike == (track.serverId to track.id)) return@setOnClickListener
            pendingLike = track.serverId to track.id
            likeButton!!.isEnabled = false
            RxBus.ratingSubmitter.onNext(RatingUpdate(
                track.id, HeartRating(!track.starred), serverId = track.serverId
            ))
        }
        rxBusSubscription += RxBus.ratingPublishedObservable
            .observeOn(AndroidSchedulers.mainThread()).subscribe { rating ->
                val current = mediaPlayerManager.currentMediaItem?.toTrack()
                if (current != null && rating.id == current.id &&
                    (rating.serverId == null || rating.serverId == current.serverId) &&
                    rating.rating is HeartRating) {
                    if (pendingLike?.second == rating.id) pendingLike = null
                    if (rating.success == true) {
                        likeButton?.isSelected = rating.rating.isHeart
                        likeButton?.contentDescription = getString(if (rating.rating.isHeart)
                            R.string.mywave_unlike else R.string.mywave_like)
                        likeButton?.setIconResource(if (rating.rating.isHeart)
                            R.drawable.mywave_player_heart_full else R.drawable.mywave_player_heart)
                    } else {
                        Toast.makeText(context, R.string.mywave_rating_failed, Toast.LENGTH_SHORT).show()
                    }
                    likeButton?.isEnabled = !isOffline() &&
                        current.serverId == ActiveServerProvider.getActiveServerId()
                }
            }
        rxBusSubscription += RxBus.activeServerChangedObservable
            .observeOn(AndroidSchedulers.mainThread()).subscribe {
                pendingLike = null
                update()
            }
        nowPlayingAlbumArtImage = view.findViewById(R.id.now_playing_image)
        nowPlayingTrack = view.findViewById(R.id.now_playing_title)
        nowPlayingArtist = view.findViewById(R.id.now_playing_artist)
        view.setOnClickListener {
            (requireActivity() as NavigationActivity).openPlayer()
        }
        nowPlayingAlbumArtImage!!.setOnClickListener { view.performClick() }
        view.setOnTouchListener { target, event -> handleOnTouch(target, event) }
        playButton!!.setOnClickListener { mediaPlayerManager.togglePlayPause() }
        rxBusSubscription += RxBus.playerStateObservable
            .observeOn(AndroidSchedulers.mainThread()).subscribe { update(it.track) }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    if (view.isShown) updateProgress()
                    delay(if (view.isShown && mediaPlayerManager.isPlaying) 250L else 1_000L)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        update()
    }

    override fun onDestroyView() {
        rxBusSubscription.clear()
        playButton = null
        likeButton = null
        progressBar = null
        pendingLike = null
        nowPlayingAlbumArtImage = null
        nowPlayingTrack = null
        nowPlayingArtist = null
        super.onDestroyView()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun update(track: Track? = null) {
        try {
            if (mediaPlayerManager.isPlaying) {
                playButton!!.setIconResource(R.drawable.media_pause)
                playButton!!.contentDescription = getString(R.string.buttons_pause)
            } else {
                playButton!!.setIconResource(R.drawable.media_start)
                playButton!!.contentDescription = getString(R.string.buttons_play)
            }

            val file = mediaPlayerManager.currentMediaItem?.toTrack() ?: track

            if (file == null || pendingLike != (file.serverId to file.id)) pendingLike = null
            likeButton?.isEnabled = !isOffline() && file != null &&
                file.serverId == ActiveServerProvider.getActiveServerId() && pendingLike == null
            updateProgress()
            likeButton?.isSelected = file?.starred == true
            likeButton?.contentDescription = getString(if (file?.starred == true)
                R.string.mywave_unlike else R.string.mywave_like)
            likeButton?.setIconResource(if (file?.starred == true)
                R.drawable.mywave_player_heart_full else R.drawable.mywave_player_heart)
            if (file != null) {
                val title = file.title
                val artist = file.artist
                nowPlayingTrack!!.text = title
                nowPlayingArtist!!.text = artist
                val size = getNotificationImageSize(requireContext())

                imageLoaderProvider.executeOn {
                    it.loadImage(
                        nowPlayingAlbumArtImage,
                        file,
                        false,
                        size
                    )
                }


            }

        } catch (all: Exception) {
            Timber.w(all, "Failed to get notification cover art")
        }
    }

    private fun updateProgress() {
        progressBar?.progress = miniPlayerProgress(
            mediaPlayerManager.playerPosition, mediaPlayerManager.playerDuration
        )
    }

    private fun handleOnTouch(view: View, event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
            }

            MotionEvent.ACTION_UP -> {
                val upX = event.x
                val upY = event.y
                val deltaX = downX - upX
                val deltaY = downY - upY

                if (abs(deltaX) > MIN_DISTANCE) {
                    // left or right
                    if (deltaX < 0) {
                        mediaPlayerManager.seekToPrevious()
                    }
                    if (deltaX > 0) {
                        mediaPlayerManager.seekToNext()
                    }
                } else if (abs(deltaY) > MIN_DISTANCE) {
                    if (deltaY < 0) {
                        RxBus.dismissNowPlayingCommandPublisher.onNext(Unit)
                    }
                } else {
                    view.performClick()
                }
            }
        }
        return true
    }

    companion object {
        private const val MIN_DISTANCE = 30
    }
}

internal fun miniPlayerProgress(positionMs: Int, durationMs: Int): Int {
    if (durationMs <= 0) return 0
    return (positionMs.coerceAtLeast(0).toLong() * 1000 / durationMs).coerceIn(0, 1000).toInt()
}
