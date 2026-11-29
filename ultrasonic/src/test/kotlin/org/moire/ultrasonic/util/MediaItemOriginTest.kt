package org.moire.ultrasonic.util

import android.app.Application
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22])
class MediaItemOriginTest {
    @After
    fun clearCaches() {
        MediaItemConverter.trackCache.clear()
        MediaItemConverter.mediaItemCache.clear()
    }

    @Test
    fun sameSongIdKeepsEachServersMetadataAndPlaylistOrigin() {
        fun item(server: Int, title: String, starred: Boolean) = MediaItem.Builder()
            .setMediaId("shared-song-id")
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setExtras(Bundle().apply {
                putInt("serverId", server)
                putBoolean("starred", starred)
            }).build()).build()
        val first = item(1, "First account", true)
        val second = item(2, "Second account", false)
        assertEquals(1, first.toTrack().serverId)
        assertEquals(2, second.toTrack().serverId)
        assertEquals("Second account", second.toTrack().title)
        assertFalse(second.toTrack().starred)
        assertEquals("First account", first.toTrack().title)
        assertTrue(first.toTrack().starred)
    }

    @Test
    fun missingServerDoesNotBecomeTheOfflineServer() {
        val item = MediaItem.Builder().setMediaId("unknown-origin")
            .setMediaMetadata(MediaMetadata.Builder().setExtras(Bundle()).build()).build()
        assertEquals(-1, item.toTrack().serverId)
    }
}
