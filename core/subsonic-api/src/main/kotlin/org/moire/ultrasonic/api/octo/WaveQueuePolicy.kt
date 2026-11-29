package org.moire.ultrasonic.api.octo

object WaveQueuePolicy {
    const val REFILL_REMAINING = 8
    const val RETAIN_PREVIOUS = 30

    fun shouldRefill(count: Int, index: Int): Boolean = count - index - 1 <= REFILL_REMAINING

    fun newSongs(
        items: List<WaveSong>,
        seen: Set<String>,
        queued: Set<String>,
        relaxed: Boolean
    ): List<WaveSong> {
        val unique = items.distinctBy { it.song.id }
        val songs = unique.filter { it.song.id !in if (relaxed) queued else seen }
        // A small exhausted catalog must still be playable; the UI exposes relaxed mode.
        return if (songs.isEmpty() && relaxed) unique else songs
    }

    fun feedbackType(reason: Int, oldIndex: Int, newIndex: Int): String? = when {
        reason == 0 -> "completed" // Media3 DISCONTINUITY_REASON_AUTO_TRANSITION
        reason == 1 && newIndex > oldIndex -> "user_skip" // Explicit forward seek
        else -> null
    }
}
