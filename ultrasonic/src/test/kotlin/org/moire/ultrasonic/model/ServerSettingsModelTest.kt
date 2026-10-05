package org.moire.ultrasonic.model

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.data.ServerSetting
import org.moire.ultrasonic.data.ServerSettingDao
import org.moire.ultrasonic.service.MusicServiceFactory
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ServerSettingsModelTest {
    @Test
    fun `active server client is invalidated after settings and state are updated`() = runBlocking {
        val repository: ServerSettingDao = mock()
        val provider: ActiveServerProvider = mock()
        val factory: MusicServiceFactory = mock()
        val server = ServerSetting().apply { id = 7 }
        whenever(provider.getSelectedServerId()).thenReturn(7)
        whenever(provider.isOffline()).thenReturn(true)
        val model = ServerSettingsModel(
            repository,
            provider,
            factory,
            ApplicationProvider.getApplicationContext<Application>()
        )

        model.updateItem(server)

        val order = inOrder(repository, provider, factory)
        order.verify(repository).update(server)
        order.verify(provider).invalidateCache()
        order.verify(factory).resetMusicService()
    }
}
