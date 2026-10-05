package org.moire.ultrasonic.data

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.amshove.kluent.shouldBeEqualTo
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.util.FileUtil
import org.moire.ultrasonic.util.Storage
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CachedDataSourceTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        val realContext = ApplicationProvider.getApplicationContext<Context>()
        context = mock()
        whenever(context.getString(any())).thenAnswer { it.arguments[0].toString() }
        whenever(context.getSharedPreferences(any(), any())).thenAnswer {
            realContext.getSharedPreferences(it.arguments[0] as String, it.arguments[1] as Int)
        }
        whenever(context.getExternalFilesDir(anyOrNull()))
            .thenReturn(File(realContext.cacheDir, "media").apply { mkdirs() })
        whenever(context.contentResolver).thenReturn(realContext.contentResolver)
        val app: UApp = mock()
        whenever(app.applicationContext).thenReturn(context)
        UApp.instance = app
        FileUtil.cachedUltrasonicDirectory = null
        Storage.reset()
    }

    @After
    fun tearDown() {
        UApp.instance = null
        Storage.reset()
    }

    @Test
    fun `cache hit followed by miss reads from upstream`() {
        val directory = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val cached = File(directory, "cached-song.mp3").apply {
            writeBytes(byteArrayOf(1, 2))
        }
        val missing = File(directory, "missing-song.mp3")
        missing.delete()
        val upstream: DataSource = mock()
        whenever(upstream.open(any())).thenReturn(3)
        whenever(upstream.read(any(), eq(0), eq(3))).thenReturn(3)
        val source = CachedDataSource(upstream)

        source.open(DataSpec(Uri.parse("1|0|${cached.absolutePath}")))
        source.read(ByteArray(2), 0, 2) shouldBeEqualTo 2
        source.close()

        source.open(DataSpec(Uri.parse("2|0|${missing.absolutePath}")))
        source.read(ByteArray(3), 0, 3) shouldBeEqualTo 3
        verify(upstream).read(any(), eq(0), eq(3))
        source.close()
    }
}
