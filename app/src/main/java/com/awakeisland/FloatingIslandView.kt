package com.awakeisland

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Pure-black, 50dp-radius floating pill anchored next to the front camera cutout.
 * Rests at 0.30 alpha and pulses to 1.0 alpha on minute ticks or app switches.
 */
class FloatingIslandView(context: Context) : FrameLayout(context) {

    private val labelView: TextView
    private var fadeOutRunnable: Runnable? = null

    init {
        setBackgroundResource(R.drawable.bg_floating_pill)
        alpha = RESTING_ALPHA
        isClickable = true
        isFocusable = false

        val density = resources.displayMetrics.density
        val padH = (11 * density).toInt()
        val padV = (4 * density).toInt()
        setPadding(padH, padV, padH, padV)

        labelView = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            text = "00:00"
        }

        addView(
            labelView,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
    }

    fun updateTime(appSeconds: Long?, totalSeconds: Long, isHome: Boolean) {
        val builder = SpannableStringBuilder()
        if (!isHome && appSeconds != null) {
            appendColoredTime(builder, appSeconds)
            appendColoredText(builder, " · ", Color.WHITE)
        }
        appendColoredTime(builder, totalSeconds)
        labelView.text = builder
    }

    private fun appendColoredTime(builder: SpannableStringBuilder, seconds: Long) {
        val color = if (seconds >= ONE_HOUR_SECONDS) OVER_HOUR_RED else Color.WHITE
        appendColoredText(builder, PrefsStore.formatDuration(seconds), color)
    }

    private fun appendColoredText(builder: SpannableStringBuilder, text: String, color: Int) {
        val start = builder.length
        builder.append(text)
        builder.setSpan(
            ForegroundColorSpan(color),
            start,
            builder.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }

    fun pulse() {
        animate().cancel()
        fadeOutRunnable?.let { removeCallbacks(it) }

        animate()
            .alpha(1.0f)
            .setDuration(250L)
            .withEndAction {
                val holdAndFade = Runnable {
                    animate()
                        .alpha(RESTING_ALPHA)
                        .setDuration(600L)
                        .start()
                }
                fadeOutRunnable = holdAndFade
                postDelayed(holdAndFade, 2000L)
            }
            .start()
    }

    fun triggerTapHaptic() {
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        fadeOutRunnable?.let { removeCallbacks(it) }
        fadeOutRunnable = null
        super.onDetachedFromWindow()
    }

    companion object {
        private const val RESTING_ALPHA = 0.30f
        private const val ONE_HOUR_SECONDS = 3600L
        private const val OVER_HOUR_RED = 0xFFFF453A.toInt()
    }
}
