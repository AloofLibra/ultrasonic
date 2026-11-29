package org.moire.ultrasonic.util

import android.content.Context
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.moire.ultrasonic.app.UApp
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class FileUtilStorageTest {
    @Test
    fun storageFollowsTheApplicationPackageAndFallsBackWithoutExternalStorage() {
        val previousApp = UApp.instance
        val previousDirectory = FileUtil.cachedUltrasonicDirectory
        val app: UApp = mock()
        val context: Context = mock()
        whenever(app.applicationContext).thenReturn(context)
        whenever(context.filesDir).thenReturn(File("/internal/mywave/files"))
        try {
            UApp.instance = app
            FileUtil.cachedUltrasonicDirectory = null
            whenever(context.getExternalFilesDir(null)).thenReturn(File("/external/mywave/files"))
            assertEquals(File("/external/mywave/files"), FileUtil.ultrasonicDirectory)
            FileUtil.cachedUltrasonicDirectory = null
            whenever(context.getExternalFilesDir(null)).thenReturn(null)
            assertEquals(File("/internal/mywave/files"), FileUtil.ultrasonicDirectory)
        } finally {
            UApp.instance = previousApp
            FileUtil.cachedUltrasonicDirectory = previousDirectory
        }
    }
}
