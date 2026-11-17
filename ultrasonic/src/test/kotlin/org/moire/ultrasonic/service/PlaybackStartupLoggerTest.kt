package org.moire.ultrasonic.service

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import timber.log.Timber

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PlaybackStartupLoggerTest {
    private val messages = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            messages += message
        }
    }

    @Before
    fun setUp() = Timber.plant(tree)

    @After
    fun tearDown() = Timber.uproot(tree)

    @Test
    fun `startup logs format and timing without exposing stream credentials`() {
        val logger = PlaybackStartupLogger()
        val extras = Bundle().apply {
            putString("contentType", "audio/flac")
            putString("suffix", "flac")
            putInt("bitRate", 900)
        }
        val item = MediaItem.Builder()
            .setMediaId("track-1")
            .setUri("https://user:secret@example.com/stream?token=secret")
            .setMediaMetadata(MediaMetadata.Builder().setExtras(extras).build())
            .build()
        val player: Player = mock()
        whenever(player.currentMediaItem).thenReturn(item)
        whenever(player.playWhenReady).thenReturn(true)

        logger.onMediaItemChanged(item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, true)
        logger.onPlaybackStateChanged(Player.STATE_BUFFERING, player)
        logger.onPlaybackStateChanged(Player.STATE_READY, player)
        logger.onIsPlayingChanged(true, player)

        assertTrue(
            messages.any {
                it.contains("sourceFormat=audio/flac") &&
                    it.contains("suffix=flac")
            }
        )
        assertTrue(messages.any { it.contains("buffering started") })
        assertFalse(
            messages.any {
                listOf("bufferingMs=", "playRequestToPlayingMs=").any(it::contains)
            }
        )
        assertFalse(messages.any { it.contains("secret") || it.contains("example.com") })
    }
}
