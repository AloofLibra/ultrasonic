package org.moire.ultrasonic.fragment

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelStore
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.MetaDatabase
import org.moire.ultrasonic.data.TrackDao
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.service.DownloadService
import org.moire.ultrasonic.util.FileUtil
import org.moire.ultrasonic.util.FileUtil.getCompleteFile
import org.moire.ultrasonic.util.FileUtil.getPinnedFile
import org.moire.ultrasonic.util.Settings
import org.moire.ultrasonic.util.Storage
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class DownloadListModelTest {
    private var previousApp: UApp? = null
    private var previousDirectory: File? = null
    private var previousServer = -1
    private lateinit var directory: File
    private val store = ViewModelStore()

    @Before
    fun setup() {
        val app = RuntimeEnvironment.getApplication()
        val context = mock<Context>()
        whenever(context.getString(any())).thenAnswer { "setting-${it.arguments[0]}" }
        whenever(context.applicationContext).thenReturn(context)
        whenever(context.getSharedPreferences(any(), any())).thenReturn(
            app.getSharedPreferences("download-list", 0)
        )
        previousApp = UApp.instance
        previousDirectory = FileUtil.cachedUltrasonicDirectory
        UApp.instance = mock<UApp>().also { whenever(it.applicationContext).thenReturn(context) }
        directory = File(app.cacheDir, "download-list").apply { mkdirs() }
        FileUtil.cachedUltrasonicDirectory = directory
        Settings.customCacheLocation = false
        previousServer = Settings.activeServer
        Settings.activeServer = 1
        Storage.reset()
        DownloadService.observableDownloads.value = emptyList()
    }

    @After
    fun teardown() {
        store.clear()
        DownloadService.observableDownloads.value = emptyList()
        directory.deleteRecursively()
        Settings.activeServer = previousServer
        UApp.instance = previousApp
        FileUtil.cachedUltrasonicDirectory = previousDirectory
        Storage.reset()
        stopKoin()
    }

    @Test
    fun completedDownloadsSurviveModelRecreationButCacheAndOtherServersAreExcluded() {
        val saved = Track("saved", serverId = 1, title = "Saved", suffix = "mp3")
        val cache = Track("cache", serverId = 1, title = "Cache", suffix = "mp3")
        val foreign = Track("foreign", serverId = 2, title = "Foreign", suffix = "mp3")
        val missing = Track("missing", serverId = 1, title = "Missing", suffix = "mp3")
        for (path in listOf(saved.getPinnedFile(), foreign.getPinnedFile(), cache.getCompleteFile())) {
            File(path).apply { parentFile!!.mkdirs(); writeText("audio") }
        }
        val dao = mock<TrackDao>()
        whenever(dao.get()).thenReturn(listOf(saved, cache, foreign, missing))
        val db = mock<MetaDatabase>()
        whenever(db.trackDao()).thenReturn(dao)
        val provider = mock<ActiveServerProvider>()
        whenever(provider.offlineMetaDatabase).thenReturn(db)
        startKoin { modules(module { single { provider } }) }

        repeat(2) { attempt ->
            val model = DownloadListModel(RuntimeEnvironment.getApplication())
            store.put("model-$attempt", model)
            val data = model.getList()
            val observer = Observer<List<Track>> { }
            data.observeForever(observer)
            val deadline = System.nanoTime() + 3_000_000_000L
            while (data.value == null && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertEquals(listOf(saved), data.value)
            data.removeObserver(observer)
        }
    }
}
