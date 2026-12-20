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
 * Opaque white, 50dp-radius floating pill anchored next to the front camera cutout.
 */
class FloatingIslandView(context: Context) : FrameLayout(context) {

    private val labelView: TextView

    init {
        setBackgroundResource(R.drawable.bg_floating_pill)
        alpha = 1.0f
        isClickable = true
        isFocusable = false

        val density = resources.displayMetrics.density
        val padH = (11 * density).toInt()
        val padV = (4 * density).toInt()
        setPadding(padH, padV, padH, padV)

        labelView = TextView(context).apply {
            setTextColor(Color.BLACK)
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
            appendColoredText(builder, " · ", Color.BLACK)
        }
        appendColoredTime(builder, totalSeconds)
        labelView.text = builder
    }

    private fun appendColoredTime(builder: SpannableStringBuilder, seconds: Long) {
        val color = if (seconds >= ONE_HOUR_SECONDS) OVER_HOUR_RED else Color.BLACK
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
        alpha = 1.0f
    }

    fun triggerTapHaptic() {
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    companion object {
        private const val ONE_HOUR_SECONDS = 3600L
        private const val OVER_HOUR_RED = 0xFFD32F2F.toInt()
    }
}
