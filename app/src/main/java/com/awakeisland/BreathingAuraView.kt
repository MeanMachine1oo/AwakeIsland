package com.awakeisland

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Custom Canvas view rendering a slow-breathing abstract aura of concentric
 * sine-modulated rings on a 4-second exhale rhythm to break scrolling trances.
 */
class BreathingAuraView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var phase = 0f
    private var animator: ValueAnimator? = null

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val ringPath = Path()
    private var cachedWidth = 0
    private var cachedHeight = 0

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    private fun startAnimation() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
            duration = 4000L // 4-second exhale rhythm
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopAnimation() {
        animator?.cancel()
        animator = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cachedWidth = w
        cachedHeight = h
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = cachedWidth.toFloat()
        val h = cachedHeight.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.46f
        val maxRadius = min(w, h) * 0.46f

        // Smooth 0..1 breath factor following a 4-second cosine exhale wave
        val breath = (1f - cos(phase)) * 0.5f

        // Soft radial ambient glow in center
        val glowRadius = maxRadius * (0.65f + 0.25f * breath)
        glowPaint.shader = RadialGradient(
            cx,
            cy,
            glowRadius,
            intArrayOf(
                Color.argb((38 + 24 * breath).toInt(), 140, 180, 255),
                Color.argb((14 + 10 * breath).toInt(), 90, 130, 220),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        // Concentric fluid sine-wave rings
        val ringCount = 5
        val steps = 72
        val angleStep = (2.0 * PI / steps).toFloat()

        for (i in 0 until ringCount) {
            val layerProgress = i.toFloat() / ringCount
            val baseRadius = maxRadius * (0.28f + layerProgress * 0.58f + 0.08f * breath)
            val waveAmplitude = maxRadius * (0.018f + 0.012f * layerProgress) * (0.6f + 0.4f * breath)
            val freq = 3 + (i % 3)
            val layerPhase = phase + i * 0.85f

            ringPath.reset()
            for (s in 0..steps) {
                val theta = s * angleStep
                val offset = sin(theta * freq + layerPhase) * waveAmplitude +
                    cos(theta * (freq - 1) - layerPhase * 0.7f) * (waveAmplitude * 0.45f)
                val r = baseRadius + offset
                val x = cx + r * cos(theta)
                val y = cy + r * sin(theta)
                if (s == 0) {
                    ringPath.moveTo(x, y)
                } else {
                    ringPath.lineTo(x, y)
                }
            }
            ringPath.close()

            val alpha = ((1f - layerProgress * 0.65f) * (26f + 32f * breath)).toInt().coerceIn(8, 90)
            ringPaint.color = Color.argb(alpha, 210, 228, 255)
            ringPaint.strokeWidth = (2.2f - layerProgress * 1.1f).coerceAtLeast(0.8f) * resources.displayMetrics.density
            canvas.drawPath(ringPath, ringPaint)
        }
    }
}
