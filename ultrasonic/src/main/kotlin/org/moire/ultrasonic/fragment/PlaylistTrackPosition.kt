package org.moire.ultrasonic.fragment

import org.moire.ultrasonic.domain.Identifiable
import org.moire.ultrasonic.domain.Track

internal fun playlistTrackPosition(entries: List<Identifiable>, adapterPosition: Int): Int {
    val track = entries.getOrNull(adapterPosition) as? Track ?: return -1
    if (track.isDirectory || track.isVideo) return -1
    return entries.take(adapterPosition).count { it is Track && !it.isDirectory && !it.isVideo }
}
