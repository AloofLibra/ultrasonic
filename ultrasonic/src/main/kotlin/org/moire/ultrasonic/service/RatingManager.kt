/*
 * RatingManager.kt
 * Copyright (C) 2009-2023 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import androidx.media3.common.HeartRating
import androidx.media3.common.StarRating
import io.reactivex.rxjava3.disposables.CompositeDisposable
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.util.MediaItemConverter
import org.moire.ultrasonic.data.RatingUpdate
import org.moire.ultrasonic.service.MusicServiceFactory.getMusicService
import timber.log.Timber

/*
* This class subscribes to RatingEvents and submits them to the server.
* In the future it could be extended to store the ratings when offline
* and submit them when back online.
* Only the manager should publish RatingSubmitted events
 */
class RatingManager : CoroutineScope by CoroutineScope(Dispatchers.Default) {
    private val rxBusSubscription: CompositeDisposable = CompositeDisposable()

    private val submissions = Mutex()

    init {
        rxBusSubscription += RxBus.ratingSubmitterObservable.subscribe {
            submitRating(it)
        }
    }

    internal fun submitRating(update: RatingUpdate) {
        val service = getMusicService()
        val serverId = ActiveServerProvider.getActiveServerId()
        // Enter in request order; a slower response must not overwrite a later rating.
        launch(start = CoroutineStart.UNDISPATCHED) {
            submissions.withLock {
                if (service !== getMusicService() ||
                    serverId != ActiveServerProvider.getActiveServerId() ||
                    (update.serverId != null && update.serverId != serverId)) return@withLock
                val success = try {
                    withContext(Dispatchers.IO) {
                        when (val rating = update.rating) {
                            is HeartRating -> if (rating.isHeart) service.star(update.id)
                                else service.unstar(update.id)
                            is StarRating -> service.setRating(update.id, rating.starRating.toInt())
                            else -> error("Unsupported rating")
                        }
                    }
                    true
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Timber.e(error)
                    false
                }
                if (service !== getMusicService() ||
                    serverId != ActiveServerProvider.getActiveServerId()) return@withLock
                if (success) {
                    MediaItemConverter.updateRating(serverId, update.id, update.rating)
                }
                RxBus.ratingPublished.onNext(update.copy(success = success, serverId = serverId))
            }
        }
    }

    companion object {
        val instance: RatingManager by lazy {
            RatingManager()
        }
    }
}
