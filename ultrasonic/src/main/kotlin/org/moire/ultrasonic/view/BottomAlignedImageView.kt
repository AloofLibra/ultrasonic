package org.moire.ultrasonic.view

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.graphics.withTranslation
import kotlin.math.min

/** Keeps a fitted image horizontally centered and aligned with the bottom of its view. */
class BottomAlignedImageView(context: Context, attrs: AttributeSet?) :
    AppCompatImageView(context, attrs) {
    override fun onDraw(canvas: Canvas) {
        val image = drawable
        val imageWidth = image?.intrinsicWidth ?: 0
        val imageHeight = image?.intrinsicHeight ?: 0
        val availableWidth = width - paddingLeft - paddingRight
        val availableHeight = height - paddingTop - paddingBottom
        if (minOf(imageWidth, imageHeight, availableWidth, availableHeight) <= 0) {
            super.onDraw(canvas)
            return
        }

        val scale = min(
            availableWidth.toFloat() / imageWidth,
            availableHeight.toFloat() / imageHeight
        )
        val offset = (availableHeight - imageHeight * scale) / 2f
        canvas.withTranslation(y = offset) {
            super.onDraw(this)
        }
    }
}
