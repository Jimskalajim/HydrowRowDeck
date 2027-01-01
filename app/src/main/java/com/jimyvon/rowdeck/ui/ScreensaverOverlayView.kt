package com.jimyvon.rowdeck.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Two-stage built-in screensaver overlay for RowDeck:
 * - Stage 1 (after 5 min idle): Dimmed ambient clock gently repositioning once per
 *   minute to prevent burn-in while pausing background game loops.
 * - Stage 2 (after 15 min idle): Pure #000000 black screen + hardware LED backlight
 *   shutoff (/sys/class/leds/lcd-backlight/brightness = 0) with instant tap-or-pull wake
 *   into the Profile Picker ("Who's Rowing?").
 */
class ScreensaverOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onWakeTap: (() -> Unit)? = null

    private val clockBox: LinearLayout
    private val clockText: TextView
    private val dateText: TextView
    private val hintText: TextView

    private val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
    private val dateFmt = SimpleDateFormat("EEEE, MMMM d", Locale.US)
    private var stage = 0 // 0 = off, 1 = 5-min ambient screensaver, 2 = 20-min black screen
    private var driftIndex = 0

    init {
        isClickable = true
        isFocusable = true
        visibility = View.GONE

        clockBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

        val brand = TextView(context).apply {
            text = "ROWDECK"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.22f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
        }
        clockBox.addView(brand)

        clockText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 84f)
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            setShadowLayer(16f, 0f, 4f, Color.argb(200, 0, 0, 0))
        }
        clockBox.addView(clockText)

        dateText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setShadowLayer(10f, 0f, 2f, Color.argb(190, 0, 0, 0))
        }
        clockBox.addView(dateText)

        hintText = TextView(context).apply {
            text = "Tap anywhere or pull handle to wake"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, 0)
        }
        clockBox.addView(hintText)

        addView(
            clockBox,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )

        setOnClickListener { onWakeTap?.invoke() }
    }

    fun getStage(): Int = stage

    fun setStage(newStage: Int) {
        if (stage == newStage) return
        stage = newStage
        when (newStage) {
            0 -> {
                visibility = View.GONE
            }
            1 -> {
                visibility = View.VISIBLE
                setBackgroundColor(Color.argb(175, 2, 6, 14))
                clockBox.visibility = View.VISIBLE
                updateClock(shiftPosition = true)
            }
            2 -> {
                visibility = View.VISIBLE
                setBackgroundColor(Color.BLACK)
                clockBox.visibility = View.GONE
            }
        }
    }

    fun updateClock(shiftPosition: Boolean = false) {
        if (stage != 1) return
        val now = Date()
        clockText.text = timeFmt.format(now)
        dateText.text = dateFmt.format(now)
        if (shiftPosition) {
            val offsets = listOf(
                0 to 0,
                -140 to -50,
                140 to -45,
                -110 to 55,
                120 to 50
            )
            val (dx, dy) = offsets[driftIndex % offsets.size]
            driftIndex++
            clockBox.translationX = dp(dx).toFloat()
            clockBox.translationY = dp(dy).toFloat()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
