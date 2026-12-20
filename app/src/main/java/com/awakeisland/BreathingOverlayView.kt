package com.awakeisland

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewAnimationUtils
import android.view.ViewTreeObserver
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot

/**
 * Full-screen pitch-black interactive overlay with a breathing Canvas aura,
 * circular reveal from the floating island's coordinates, and delayed "Stay" dismissal.
 */
class BreathingOverlayView(
    context: Context,
    appDisplayText: String,
    private val originX: Int,
    private val originY: Int,
    private val onCloseApp: () -> Unit,
    private val onStay: () -> Unit
) : FrameLayout(context) {

    private val stayButton: TextView
    private var stayRevealRunnable: Runnable? = null
    private var isCollapsing = false

    init {
        setBackgroundColor(Color.BLACK)
        isClickable = true
        isFocusable = true

        val density = resources.displayMetrics.density

        // 1. Abstract breathing Canvas animation
        addView(
            BreathingAuraView(context),
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        // 2. Centered prompt & primary "Close App" action
        val centerContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((32 * density).toInt(), 0, (32 * density).toInt(), 0)
        }

        val appInfoView = TextView(context).apply {
            text = appDisplayText
            setTextColor(Color.parseColor("#CCFFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
        }

        val promptView = TextView(context).apply {
            text = "Exhale. Break the loop."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(0, (14 * density).toInt(), 0, (36 * density).toInt())
        }

        val closeAppButton = TextView(context).apply {
            text = "Close App"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_button_primary)
            setPadding(
                (36 * density).toInt(),
                (15 * density).toInt(),
                (36 * density).toInt(),
                (15 * density).toInt()
            )
            setOnClickListener {
                if (!isCollapsing) {
                    collapseAndRun(onCloseApp)
                }
            }
        }

        centerContainer.addView(appInfoView)
        centerContainer.addView(promptView)
        centerContainer.addView(
            closeAppButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        addView(
            centerContainer,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )

        // 3. Secondary "Stay" action at bottom, fading in after 2-second delay
        stayButton = TextView(context).apply {
            text = "Stay"
            setTextColor(Color.parseColor("#8E8E93"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            alpha = 0f
            isEnabled = false
            setPadding(
                (28 * density).toInt(),
                (14 * density).toInt(),
                (28 * density).toInt(),
                (14 * density).toInt()
            )
            setOnClickListener {
                if (!isCollapsing) {
                    collapseAndRun(onStay)
                }
            }
        }

        val stayParams = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = (56 * density).toInt()
        }
        addView(stayButton, stayParams)

        // Start circular reveal once laid out
        viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                viewTreeObserver.removeOnPreDrawListener(this)
                startRevealAnimation()
                return true
            }
        })
    }

    private fun startRevealAnimation() {
        val endRadius = maxRevealRadius()
        val reveal = ViewAnimationUtils.createCircularReveal(
            this,
            originX,
            originY,
            16f,
            endRadius
        ).apply {
            duration = 360L
            interpolator = AccelerateDecelerateInterpolator()
        }
        reveal.start()

        val revealStay = Runnable {
            stayButton.isEnabled = true
            stayButton.animate()
                .alpha(0.70f)
                .setDuration(450L)
                .start()
        }
        stayRevealRunnable = revealStay
        postDelayed(revealStay, 2000L)
    }

    fun collapseAndRun(onComplete: () -> Unit) {
        if (isCollapsing) return
        isCollapsing = true
        stayRevealRunnable?.let { removeCallbacks(it) }

        val startRadius = maxRevealRadius()
        val collapse = ViewAnimationUtils.createCircularReveal(
            this,
            originX,
            originY,
            startRadius,
            12f
        ).apply {
            duration = 280L
            interpolator = AccelerateDecelerateInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    visibility = View.INVISIBLE
                    onComplete()
                }
            })
        }
        collapse.start()
    }

    private fun maxRevealRadius(): Float {
        val dx = maxOf(originX, width - originX).toDouble()
        val dy = maxOf(originY, height - originY).toDouble()
        return hypot(dx, dy).toFloat()
    }

    override fun onDetachedFromWindow() {
        stayRevealRunnable?.let { removeCallbacks(it) }
        stayRevealRunnable = null
        stayButton.animate().cancel()
        super.onDetachedFromWindow()
    }
}
