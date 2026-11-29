package org.moire.ultrasonic.util

import android.app.Application
import android.content.Context
import android.os.Environment
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.moire.ultrasonic.app.UApp
import org.mockito.kotlin.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22])
class MediaStorageTest {
    @Test
    fun internalCacheWorksWithoutSdCardAndRejectsFileAsRoot() {
        val application = RuntimeEnvironment.getApplication()
        val context: Context = mock()
        whenever(context.getString(any())).thenAnswer { "setting-${it.arguments[0]}" }
        whenever(context.getSharedPreferences(any(), any())).thenReturn(
            application.getSharedPreferences("media-storage-test", 0)
        )
        whenever(context.applicationContext).thenReturn(context)
        whenever(context.filesDir).thenReturn(application.filesDir)
        val previousApp = UApp.instance
        val previousDirectory = FileUtil.cachedUltrasonicDirectory
        val app: UApp = mock()
        whenever(app.applicationContext).thenReturn(context)
        try {
            UApp.instance = app
            Settings.customCacheLocation = false
            ShadowEnvironment.setExternalStorageState(Environment.MEDIA_REMOVED)
            FileUtil.cachedUltrasonicDirectory = context.filesDir
            Storage.reset()
            assertTrue(Storage.isMediaRootWritable())

            val invalidRoot = File(context.filesDir, "not-a-directory")
            invalidRoot.writeText("file")
            FileUtil.cachedUltrasonicDirectory = invalidRoot
            Storage.reset()
            assertFalse(Storage.isMediaRootWritable())
        } finally {
            UApp.instance = previousApp
            FileUtil.cachedUltrasonicDirectory = previousDirectory
            Storage.reset()
        }
    }
}
