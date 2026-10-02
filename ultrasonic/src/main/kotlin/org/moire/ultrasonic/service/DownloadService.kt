/*
 * DownloadService.kt
 * Copyright (C) 2009-2023 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.moire.ultrasonic.R
import org.moire.ultrasonic.util.NotificationUtil
import org.moire.ultrasonic.util.NotificationUtil.stopForegroundRemoveNotification
import org.moire.ultrasonic.util.Util
import timber.log.Timber

private const val NOTIFICATION_CHANNEL_ID = "org.moire.ultrasonic"
private const val NOTIFICATION_CHANNEL_NAME = "Ultrasonic background service"
private const val NOTIFICATION_ID = 3033

/**
 * Android Foreground service which is used to download tracks even when the app is not visible
 *
 * "A foreground service is a service that the user is
 * actively aware of and isn’t a candidate for the system to kill when low on memory."
 *
 * The service is a thin lifecycle shell: all queue management and download logic lives in
 * the injectable [DownloadManager], which this service attaches to on creation and
 * detaches from on destruction.
 */
class DownloadService :
    Service(),
    KoinComponent,
    DownloadManager.Host {
    private val downloadManager: DownloadManager by inject()
    private val storageMonitor: ExternalStorageMonitor by inject()
    private val binder: IBinder = SimpleServiceBinder(this)

    private var isInForeground = false
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent): IBinder = binder

    override val isExternalStorageAvailable: Boolean
        get() = storageMonitor.isExternalStorageAvailable

    override fun onCreate() {
        super.onCreate()

        storageMonitor.onCreate { requestStop() }

        val notificationManagerCompat = NotificationManagerCompat.from(this)

        // Create Notification Channel
        NotificationUtil.ensureNotificationChannel(
            id = NOTIFICATION_CHANNEL_ID,
            name = NOTIFICATION_CHANNEL_NAME,
            importance = 2,
            notificationManager = notificationManagerCompat
        )
        updateNotification()

        if (wifiLock == null) {
            wifiLock = Util.createWifiLock(toString())
            wifiLock?.acquire()
        }

        downloadManager.attachService(this)
        Timber.i("DownloadService created")
    }

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        storageMonitor.onDestroy()

        isInForeground = false
        stopForegroundRemoveNotification()

        wifiLock?.release()
        wifiLock = null

        downloadManager.detachService()

        Timber.i("DownloadService destroyed")
    }

    private fun requestStop() {
        downloadManager.requestStop()
    }

    override fun onDownloadsDrained() {
        stopSelf()
    }

    // We should use a single notification builder, otherwise the notification may not be updated
    // Set some values that never change
    private val notificationBuilder: NotificationCompat.Builder by lazy {
        NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ultrasonic)
            .setAutoCancel(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(NotificationUtil.getPendingIntentToShowPlayer(this))
            .setPriority(NotificationCompat.PRIORITY_LOW)
    }

    private fun updateNotification() {
        val notification = buildForegroundNotification()

        if (isInForeground) {
            val manager = NotificationManagerCompat.from(this)
            NotificationUtil.postNotificationIfPermitted(manager, NOTIFICATION_ID, notification)
            Timber.v("Updated notification")
        } else {
            startForeground(NOTIFICATION_ID, notification)
            isInForeground = true
            Timber.v("Created Foreground notification")
        }
    }

    /**
     * This method builds a notification, reusing the Notification Builder if possible
     */
    @Suppress("SpreadOperator")
    private fun buildForegroundNotification(): Notification {
        notificationBuilder.setContentTitle(getString(R.string.notification_downloading_title))
        return notificationBuilder.build()
    }
}

class SimpleServiceBinder<S>(val service: S) : Binder()
