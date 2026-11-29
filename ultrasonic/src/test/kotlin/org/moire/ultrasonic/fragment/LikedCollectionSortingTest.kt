package org.moire.ultrasonic.fragment

import android.app.Application
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.never
import org.mockito.kotlin.spy
import org.mockito.kotlin.verify
import org.moire.ultrasonic.NavigationGraphDirections
import org.moire.ultrasonic.view.SortOrder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22])
class LikedCollectionSortingTest {
    @Test
    fun likedArgumentsDisableSortingAndIgnoreStaleSelection() {
        val fragment = spy(TrackCollectionFragment().apply {
            arguments = NavigationGraphDirections.toTrackCollection(getStarred = true).arguments
        })

        assertFalse(fragment.viewCapabilities.supportsGrid)
        assertTrue(fragment.viewCapabilities.supportedSortOrders.isEmpty())
        fragment.setOrderType(SortOrder.RANDOM)
        fragment.setOrderType(SortOrder.STARRED)

        verify(fragment, never()).getLiveData(refresh = true, append = false)
    }
}
