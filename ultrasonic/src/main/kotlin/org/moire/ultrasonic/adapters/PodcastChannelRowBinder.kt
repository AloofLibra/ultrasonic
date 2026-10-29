/*
 * PodcastChannelRowBinder.kt
 * Copyright (C) 2009-2026 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isGone
import com.drakeet.multitype.ItemViewBinder
import org.moire.ultrasonic.R
import org.moire.ultrasonic.domain.PodcastsChannel
import org.moire.ultrasonic.subsonic.ImageLoaderProvider
import org.moire.ultrasonic.util.FileUtil

class PodcastChannelRowBinder(
    private val onItemClick: (PodcastsChannel) -> Unit,
    private val imageLoaderProvider: ImageLoaderProvider
) : ItemViewBinder<PodcastsChannel, AlbumRowDelegate.ListViewHolder>() {

    override fun onBindViewHolder(holder: AlbumRowDelegate.ListViewHolder, item: PodcastsChannel) {
        holder.album.text = item.title
        holder.artist.text = item.url
        holder.star.isGone = true
        holder.details.setOnClickListener { onItemClick(item) }
        holder.coverArt.setOnClickListener { onItemClick(item) }

        if (item.coverArt != null) {
            // Bind the load request synchronously: Coil keys its requests per view and
            // retargets them when the holder is rebound, so a background dispatcher hop
            // is not needed and would only risk binding the request to a stale holder.
            imageLoaderProvider.getImageLoader().loadImage(
                holder.coverArt,
                item.coverArt,
                FileUtil.getArtistArtKey(item.title, false),
                false,
                0
            )
        } else {
            holder.coverArt.setImageResource(R.drawable.unknown_album)
        }
    }

    override fun onCreateViewHolder(
        inflater: LayoutInflater,
        parent: ViewGroup
    ): AlbumRowDelegate.ListViewHolder = AlbumRowDelegate.ListViewHolder(parent, inflater)
}
