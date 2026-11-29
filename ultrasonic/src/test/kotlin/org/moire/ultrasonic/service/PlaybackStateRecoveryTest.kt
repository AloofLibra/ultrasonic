package org.moire.ultrasonic.service

import android.app.Application
import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.ObjectOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.util.Constants
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class PlaybackStateRecoveryTest {
    private lateinit var context: Context
    private val snapshot = PlaybackState(listOf(Track("song1", 7)), 0, 12345)

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        AtomicFile(File(context.filesDir, Constants.FILENAME_PLAYLIST_SER)).delete()
        File(context.cacheDir, Constants.FILENAME_PLAYLIST_SER).delete()
        stopKoin()
        startKoin { modules(module { single<Context> { context } }) }
    }

    @After
    fun teardown() = stopKoin()

    @Test
    fun `interrupted overwrite restores last committed queue and position`() {
        val file = AtomicFile(File(context.filesDir, Constants.FILENAME_PLAYLIST_SER))
        val initial = file.startWrite()
        val output = ObjectOutputStream(initial)
        output.writeObject(snapshot)
        output.flush()
        file.finishWrite(initial)
        // Closing without finishWrite models abrupt power loss in the middle of a rewrite.
        file.startWrite().use { it.write(byteArrayOf(1, 2, 3)) }
        assertEquals(snapshot, PlaybackStateSerializer().deserializeNow())
    }

    @Test
    fun `existing installation can still restore its old cached queue`() {
        ObjectOutputStream(File(context.cacheDir, Constants.FILENAME_PLAYLIST_SER).outputStream()).use {
            it.writeObject(snapshot)
        }
        assertEquals(snapshot, PlaybackStateSerializer().deserializeNow())
    }

    @Test
    fun `headless empty restore still enables later background checkpoints`() {
        val serializer = PlaybackStateSerializer()
        assertNull(serializer.deserializeNow())
        serializer.serializeAsync(snapshot.songs, 0, 12345, false, 0)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline && serializer.deserializeNow() != snapshot) {
            Thread.sleep(10)
        }
        assertEquals(snapshot, serializer.deserializeNow())
    }
}
