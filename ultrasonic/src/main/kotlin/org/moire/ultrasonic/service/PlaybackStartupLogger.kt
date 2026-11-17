package org.moire.ultrasonic.service

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import timber.log.Timber

/** Logs startup and buffering milestones without including stream URLs or credentials. */
internal class PlaybackStartupLogger {
    fun onMediaItemChanged(item: MediaItem?, reason: Int, playWhenReady: Boolean) {
        val extras = item?.mediaMetadata?.extras
        Timber.i(
            "Playback item changed: mediaId=%s reason=%s playWhenReady=%s " +
                "sourceFormat=%s suffix=%s bitrateKbps=%s transcodedFormat=%s transcodedSuffix=%s",
            item?.mediaId,
            transitionReason(reason),
            playWhenReady,
            extras?.getString("contentType"),
            extras?.getString("suffix"),
            extras?.takeIf { it.containsKey("bitRate") }?.getInt("bitRate"),
            extras?.getString("transcodedContentType"),
            extras?.getString("transcodedSuffix")
        )
    }

    fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int, mediaId: String?) {
        Timber.i("Playback playWhenReady=%s reason=%d mediaId=%s", playWhenReady, reason, mediaId)
    }

    fun onPlaybackStateChanged(state: Int, player: Player) {
        when (state) {
            Player.STATE_BUFFERING -> {
                Timber.i(
                    "Playback buffering started: mediaId=%s positionMs=%d playWhenReady=%s",
                    player.currentMediaItem?.mediaId,
                    player.currentPosition,
                    player.playWhenReady
                )
            }

            Player.STATE_READY -> {
                Timber.i(
                    "Playback ready: mediaId=%s playWhenReady=%s",
                    player.currentMediaItem?.mediaId,
                    player.playWhenReady
                )
            }

            Player.STATE_IDLE, Player.STATE_ENDED -> {
                Timber.i(
                    "Playback state=%s mediaId=%s",
                    if (state ==
                        Player.STATE_IDLE
                    ) {
                        "idle"
                    } else {
                        "ended"
                    },
                    player.currentMediaItem?.mediaId
                )
            }
        }
    }

    fun onIsPlayingChanged(isPlaying: Boolean, player: Player) {
        Timber.i(
            "Playback isPlaying=%s mediaId=%s suppressionReason=%d",
            isPlaying,
            player.currentMediaItem?.mediaId,
            player.playbackSuppressionReason
        )
    }

    @UnstableApi
    fun onTracksChanged(tracks: Tracks, mediaId: String?) {
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (index in 0 until group.length) {
                if (!group.isTrackSelected(index)) continue
                val format = group.getTrackFormat(index)
                Timber.i(
                    "Playback audio format: mediaId=%s mime=%s container=%s codecs=%s " +
                        "bitrateBps=%d sampleRateHz=%d channels=%d",
                    mediaId,
                    format.sampleMimeType,
                    format.containerMimeType,
                    format.codecs,
                    format.bitrate,
                    format.sampleRate,
                    format.channelCount
                )
            }
        }
    }

    private fun transitionReason(reason: Int): String = when (reason) {
        Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "automatic"
        Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "seek"
        Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "repeat"
        Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> "playlist changed"
        else -> "unknown ($reason)"
    }
}
