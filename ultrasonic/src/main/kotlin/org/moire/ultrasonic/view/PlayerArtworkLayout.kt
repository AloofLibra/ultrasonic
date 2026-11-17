package org.moire.ultrasonic.view

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.min
import org.moire.ultrasonic.R

/** Fits the artwork above the rating row, leaving the remaining height to weighted spacers. */
class PlayerArtworkLayout(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val artwork = findViewById<ImageView>(R.id.current_playing_album_art_image)
        val rating = findViewById<View>(R.id.song_rating)
        measureChild(rating, widthMeasureSpec, heightMeasureSpec)
        val availableWidth = (
            MeasureSpec.getSize(
                widthMeasureSpec
            ) - paddingLeft - paddingRight
            ).coerceAtLeast(0)
        val availableHeight = (
            MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom -
                rating.measuredHeight
            ).coerceAtLeast(0)
        val drawable = artwork.drawable
        val imageWidth = drawable?.intrinsicWidth ?: 0
        val imageHeight = drawable?.intrinsicHeight ?: 0
        val naturalHeight = if (imageWidth > 0 && imageHeight > 0) {
            (availableWidth.toFloat() * imageHeight / imageWidth).toInt()
        } else {
            availableWidth
        }
        artwork.layoutParams.height = min(naturalHeight, availableHeight)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
