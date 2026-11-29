package org.moire.ultrasonic.view

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

/** Decorative contours; the surrounding control owns clicks and accessibility. */
class WaveOrbitView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val density = resources.displayMetrics.density
    private val contour = RectF()
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private var phase = 0f
    private var playing = false
    private var animator: ValueAnimator? = null
    private var observingSettings = false
    private val durationScaleObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = updateAnimation()
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
    }

    fun setPlaying(playing: Boolean) {
        this.playing = playing
        updateAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                durationScaleObserver
            )
            observingSettings = true
        } catch (_: SecurityException) {
            // Restricted devices can still use the scale checked when playback changes.
        }
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        if (observingSettings) {
            context.contentResolver.unregisterContentObserver(durationScaleObserver)
            observingSettings = false
        }
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateAnimation()
    }

    private fun updateAnimation() {
        if (!playing || !isAttachedToWindow || !isShown || windowVisibility != VISIBLE ||
            !animationsEnabled()
        ) {
            stopAnimation()
            return
        }
        if (animator != null) return
        animator = ValueAnimator.ofFloat(phase, phase + TWO_PI).apply {
            duration = 8_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = (it.animatedValue as Float) % TWO_PI
                invalidate()
            }
            start()
        }
    }

    private fun animationsEnabled(): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            Settings.Global.getFloat(
                context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
            ) > 0f
        }
    } catch (_: SecurityException) {
        true
    }

    private fun stopAnimation() {
        animator?.apply {
            removeAllUpdateListeners()
            cancel()
        }
        animator = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        glow.shader = RadialGradient(
            w / 2f, h / 2f, maxOf(w, h, 1) / 2f,
            intArrayOf(Color.argb(24, 151, 115, 229), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centerX = width / 2f
        val centerY = height / 2f
        if (width == 0 || height == 0) return
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glow)
        val drift = sin(phase)
        paint.strokeWidth = 0.8f * density
        for (i in 0 until CONTOURS) {
            val radiusX = (174f + i * 8f) * width / 450f
            val radiusY = (58f + i * 5f) * height / 265f
            contour.set(centerX - radiusX, centerY - radiusY,
                centerX + radiusX, centerY + radiusY)
            paint.color = if (i % 3 == 0) Color.rgb(143, 225, 211)
                else Color.rgb(155, 122, 208)
            paint.alpha = 51 + i * 9
            canvas.save()
            canvas.scale(1f + 0.035f * drift, 1f + 0.035f * drift, centerX, centerY)
            canvas.rotate(i * 3f - 20f + 3f * drift, centerX, centerY)
            canvas.drawOval(contour, paint)
            canvas.restore()
        }
    }

    private companion object {
        const val CONTOURS = 13
        val TWO_PI = (PI * 2).toFloat()
    }
}
