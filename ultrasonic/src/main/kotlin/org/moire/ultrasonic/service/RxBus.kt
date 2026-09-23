package org.moire.ultrasonic.service

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.subjects.PublishSubject
import org.moire.ultrasonic.data.LibraryAccessState
import org.moire.ultrasonic.data.RatingUpdate
import org.moire.ultrasonic.data.ServerSetting

class RxBus {

    /**
     * IMPORTANT: methods like .delay() or .throttle() will implicitly change the thread to the
     * RxComputationScheduler. Always use the function call with the additional arguments of the
     * desired scheduler
     **/
    companion object {

        fun mainThread(): Scheduler = AndroidSchedulers.mainThread()

        var activeServerChangingPublisher: PublishSubject<Int> =
            PublishSubject.create()

        // Subscribers should be called synchronously, not on another thread
        var activeServerChangingObservable: Observable<Int> =
            activeServerChangingPublisher

        var activeServerChangedPublisher: PublishSubject<ServerSetting> =
            PublishSubject.create()
        var activeServerChangedObservable: Observable<ServerSetting> =
            activeServerChangedPublisher.observeOn(mainThread())

        val libraryAccessStateChangedPublisher: PublishSubject<LibraryAccessState> =
            PublishSubject.create()
        val libraryAccessStateChangedObservable: Observable<LibraryAccessState> =
            libraryAccessStateChangedPublisher.observeOn(mainThread())

        val themeChangedEventPublisher: PublishSubject<Unit> =
            PublishSubject.create()
        val themeChangedEventObservable: Observable<Unit> =
            themeChangedEventPublisher.observeOn(mainThread())

        val musicFolderChangedEventPublisher: PublishSubject<Folder> =
            PublishSubject.create()
        val musicFolderChangedEventObservable: Observable<Folder> =
            musicFolderChangedEventPublisher.observeOn(mainThread())

        val trackDownloadStatePublisher: PublishSubject<TrackDownloadState> =
            PublishSubject.create()
        val trackDownloadStateObservable: Observable<TrackDownloadState> =
            trackDownloadStatePublisher.observeOn(mainThread())

        // Sends a RatingUpdate which was just triggered by the user
        val ratingSubmitter: PublishSubject<RatingUpdate> =
            PublishSubject.create()
        val ratingSubmitterObservable: Observable<RatingUpdate> =
            ratingSubmitter

        // Sends a RatingUpdate which was successfully submitted to the server or database
        val ratingPublished: PublishSubject<RatingUpdate> =
            PublishSubject.create()
        val ratingPublishedObservable: Observable<RatingUpdate> =
            ratingPublished

        // Commands
        val dismissNowPlayingCommandPublisher: PublishSubject<Unit> =
            PublishSubject.create()
        val dismissNowPlayingCommandObservable: Observable<Unit> =
            dismissNowPlayingCommandPublisher.observeOn(mainThread())
    }

    data class TrackDownloadState(val id: String, val state: DownloadState, val progress: Int?)

    data class Folder(val id: String?)
}

operator fun CompositeDisposable.plusAssign(disposable: Disposable) {
    this.add(disposable)
}
