/*
 * UAppTestBootstrap.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.service

import android.content.Context
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.util.FileUtil
import org.moire.ultrasonic.util.Storage
import org.robolectric.shadows.ShadowEnvironment

/**
 * Bootstraps [UApp.instance] with a mocked application context the same way
 * MusicServiceFactoryTest and DownloadManagerTest do, and resets the static storage
 * caches. Returns the mocked application context for additional stubbing.
 */
fun bootstrapTestUApp(): Context {
    val realContext = ApplicationProvider.getApplicationContext<Context>()
    val appContext: Context = mock()
    whenever(appContext.getString(any())).thenAnswer { it.arguments[0].toString() }
    whenever(appContext.getString(any(), any())).thenAnswer {
        it.arguments[0].toString()
    }
    whenever(appContext.applicationContext).thenReturn(appContext)
    whenever(appContext.packageName).thenReturn(realContext.packageName)
    whenever(appContext.packageManager).thenReturn(realContext.packageManager)
    whenever(appContext.contentResolver).thenReturn(realContext.contentResolver)
    whenever(appContext.resources).thenReturn(realContext.resources)
    whenever(appContext.mainLooper).thenReturn(realContext.mainLooper)
    whenever(appContext.getSharedPreferences(any(), any())).thenAnswer {
        realContext.getSharedPreferences(it.arguments[0] as String, it.arguments[1] as Int)
    }
    whenever(appContext.getSystemService(any())).thenAnswer {
        realContext.getSystemService(it.arguments[0] as String)
    }
    // Use a fixed writable directory: Robolectric's getExternalFilesDir may return null
    // in this setup. FileUtil calls it with a null type, so the matcher must accept
    // nulls (mockito-kotlin's any() excludes them).
    val mediaDir = File(realContext.cacheDir, "media").apply { mkdirs() }
    whenever(appContext.getExternalFilesDir(anyOrNull())).thenReturn(mediaDir)

    val app: UApp = mock()
    whenever(app.applicationContext).thenReturn(appContext)
    UApp.instance = app

    // Reset the cached storage roots: they are statics which otherwise point to the
    // previous test's temporary directory.
    FileUtil.cachedUltrasonicDirectory = null
    Storage.reset()
    ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)

    return appContext
}
