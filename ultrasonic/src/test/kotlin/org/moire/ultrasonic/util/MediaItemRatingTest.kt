package org.moire.ultrasonic.util

import android.app.Application
import android.os.Bundle
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.StarRating
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class MediaItemRatingTest {
    @After
    fun clearCaches() {
        MediaItemConverter.trackCache.clear()
        MediaItemConverter.mediaItemCache.clear()
    }

    @Test
    fun confirmedHeartOverridesOldImmutableRatingAfterBothCachesAreCleared() {
        val item = item(7)
        val otherAccount = item(8)
        item.toTrack()
        otherAccount.toTrack()
        for (expected in listOf(true, false, true)) {
            item.applyConfirmedRating(HeartRating(expected))
            assertEquals(expected, item.toTrack().starred)
            assertFalse(otherAccount.toTrack().starred)
            clearCaches()
            assertEquals(expected, item.toTrack().starred)
            assertFalse(otherAccount.toTrack().starred)
        }
        assertEquals(false, (item.mediaMetadata.userRating as HeartRating).isHeart)
    }

    @Test
    fun confirmedFiveStarRatingSurvivesReconstructionAlongsideHeart() {
        val item = item(7)
        item.applyConfirmedRating(HeartRating(true))
        item.applyConfirmedRating(StarRating(5, 4f))
        clearCaches()
        assertEquals(true, item.toTrack().starred)
        assertEquals(4, item.toTrack().userRating)
    }

    private fun item(serverId: Int): MediaItem = MediaItem.Builder().setMediaId("song")
        .setMediaMetadata(MediaMetadata.Builder().setUserRating(HeartRating(false))
            .setExtras(Bundle().apply {
                putInt("serverId", serverId)
                putBoolean("starred", false)
            }).build()).build()
}
