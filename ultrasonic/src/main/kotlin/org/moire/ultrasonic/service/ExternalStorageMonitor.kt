/*
 * ExternalStorageMonitor.kt
 * Copyright (C) 2009-2023 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import org.moire.ultrasonic.app.UApp.Companion.applicationContext
import org.moire.ultrasonic.util.Storage
import timber.log.Timber

/**
 * Monitors the state of the mobile's external storage
 */
class ExternalStorageMonitor {
    private var ejectEventReceiver: BroadcastReceiver? = null

    fun onCreate(ejectedCallback: Runnable) {
        // Only a loss of the selected media storage affects playback.
        ejectEventReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!Storage.isMediaRootWritable()) {
                    Timber.i("Media storage is unavailable. Stopping playback.")
                    ejectedCallback.run()
                } else {
                    Timber.i("External media is available.")
                }
            }
        }
        val ejectFilter = IntentFilter(Intent.ACTION_MEDIA_EJECT)
        ejectFilter.addAction(Intent.ACTION_MEDIA_MOUNTED)
        ejectFilter.addDataScheme("file")
        applicationContext().registerReceiver(ejectEventReceiver, ejectFilter)
    }

    fun onDestroy() {
        applicationContext().unregisterReceiver(ejectEventReceiver)
    }
}
