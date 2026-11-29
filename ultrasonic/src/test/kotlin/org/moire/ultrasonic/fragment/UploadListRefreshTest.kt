package org.moire.ultrasonic.fragment

import android.app.Application
import android.content.Context
import android.view.MenuItem
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.model.GenericListModel
import org.moire.ultrasonic.mywave.UploadService
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.verifyNoMoreInteractions
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class UploadListRefreshTest {
    @Test
    fun eachListRefreshesOncePerCompletionOnTheMatchingServer() {
        val application = RuntimeEnvironment.getApplication()
        val prefs = application.getSharedPreferences("upload-list-refresh-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val first = TestList().apply { swipeRefresh = SwipeRefreshLayout(application) }
        val second = TestList().apply { swipeRefresh = SwipeRefreshLayout(application) }

        first.refreshAfterUpload(1, UploadService.completionRevision(prefs, 1))
        verifyNoInteractions(first.listModel)
        UploadService.recordCompletion(prefs, 1)
        assertEquals(1L, UploadService.completionRevision(prefs, 1))
        assertEquals(0L, UploadService.completionRevision(prefs, 2))
        first.refreshAfterUpload(2, UploadService.completionRevision(prefs, 2))
        verifyNoInteractions(first.listModel)

        repeat(2) {
            first.refreshAfterUpload(1, UploadService.completionRevision(prefs, 1))
            second.refreshAfterUpload(1, UploadService.completionRevision(prefs, 1))
        }
        verify(first.listModel).backgroundLoadFromServer(true, first.swipeRefresh!!)
        verify(second.listModel).backgroundLoadFromServer(true, second.swipeRefresh!!)
        UploadService.recordCompletion(prefs, 1)
        first.refreshAfterUpload(1, UploadService.completionRevision(prefs, 1))
        verify(first.listModel, times(2)).backgroundLoadFromServer(true, first.swipeRefresh!!)
        verifyNoMoreInteractions(first.listModel, second.listModel)
    }

    @Test
    fun missingListViewDoesNotConsumeCompletion() {
        val application = RuntimeEnvironment.getApplication()
        val fragment = TestList()
        fragment.refreshAfterUpload(1, 1)
        verifyNoInteractions(fragment.listModel)
        fragment.swipeRefresh = SwipeRefreshLayout(application)
        fragment.refreshAfterUpload(1, 1)
        verify(fragment.listModel).backgroundLoadFromServer(true, fragment.swipeRefresh!!)
    }

    private class TestList : MultiListFragment<Track>() {
        override val listModel: GenericListModel = mock()
        override fun onContextMenuItemSelected(menuItem: MenuItem, item: Track) = false
        override fun onItemClick(item: Track) = Unit
    }
}
