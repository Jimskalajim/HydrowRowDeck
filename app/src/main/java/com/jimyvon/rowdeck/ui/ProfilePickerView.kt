package com.jimyvon.rowdeck.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.jimyvon.rowdeck.data.FamilyProfile
import com.jimyvon.rowdeck.model.ProfileStats
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Wake-Up Profile Picker ("Who's Rowing?") rendered over ScenicWallpaperView.
 * Displays translucent dark-glass Name Cards for every family profile plus an
 * "+ Add Profile" card, live clock/date, and quick access to the wake-up timeout setting.
 */
class ProfilePickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var onSelectProfile: ((FamilyProfile) -> Unit)? = null
    var onAddProfile: (() -> Unit)? = null
    var onTapTimeoutSetting: (() -> Unit)? = null

    private val statusChip: TextView
    private val clockText: TextView
    private val dateText: TextView
    private val greetingText: TextView
    private val cardsRow: LinearLayout
    private val timeoutPill: TextView

    private val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
    private val dateFmt = SimpleDateFormat("EEEE, MMM d", Locale.US)

    init {
        orientation = VERTICAL
        setPadding(dp(36), dp(26), dp(36), dp(24))
        setBackgroundColor(Color.TRANSPARENT)

        // Top bar: ROWDECK + status (left) | Clock & Date (right)
        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val brandBox = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = TextView(context).apply {
            text = "ROWDECK"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            setTextColor(Color.parseColor("#38BDF8"))
        }
        brandBox.addView(brand, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(14)
        })

        statusChip = TextView(context).apply {
            text = "Connecting..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = glassDrawable("#B80A1628", "#334155", dp(20).toFloat(), 1)
        }
        brandBox.addView(statusChip)
        topBar.addView(brandBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val clockBox = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.END
        }
        clockText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.WHITE)
            setShadowLayer(8f, 0f, 2f, Color.argb(180, 0, 0, 0))
        }
        dateText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#CBD5E1"))
            setShadowLayer(6f, 0f, 2f, Color.argb(180, 0, 0, 0))
        }
        clockBox.addView(clockText)
        clockBox.addView(dateText)
        topBar.addView(clockBox)

        addView(topBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Center content area
        val centerArea = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
        }

        greetingText = TextView(context).apply {
            text = "Welcome back"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.06f
            setTextColor(Color.parseColor("#93C5FD"))
            gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 2f, Color.argb(190, 0, 0, 0))
        }
        centerArea.addView(greetingText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })

        val headline = TextView(context).apply {
            text = "Who's Rowing?"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 38f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(12f, 0f, 3f, Color.argb(200, 0, 0, 0))
        }
        centerArea.addView(headline, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(32)
        })

        val hScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        cardsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        hScroll.addView(cardsRow)
        centerArea.addView(hScroll, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        addView(centerArea, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Bottom bar: subtle instruction + quick wake-up timeout chip
        val bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val hintText = TextView(context).apply {
            text = "Tap your name card to open your personal RowDeck start page"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#CBD5E1"))
            setShadowLayer(6f, 0f, 2f, Color.argb(180, 0, 0, 0))
        }
        bottomBar.addView(hintText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        timeoutPill = TextView(context).apply {
            text = "⏱ Login Screen: 30 min idle"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = glassDrawable("#CC0A1628", "#475569", dp(20).toFloat(), 1)
            setOnClickListener { onTapTimeoutSetting?.invoke() }
        }
        bottomBar.addView(timeoutPill)

        addView(bottomBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        updateClock()
    }

    fun updateClock() {
        val now = Date()
        clockText.text = timeFmt.format(now)
        dateText.text = dateFmt.format(now)
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        greetingText.text = when {
            hour < 12 -> "GOOD MORNING"
            hour < 17 -> "GOOD AFTERNOON"
            else -> "GOOD EVENING"
        }
    }

    fun updateStatus(msg: String) {
        statusChip.text = msg
    }

    fun refresh(
        profilesWithStats: List<Pair<FamilyProfile, ProfileStats>>,
        activeProfileName: String,
        timeoutLabel: String
    ) {
        updateClock()
        timeoutPill.text = "⏱ Login Screen: $timeoutLabel"
        cardsRow.removeAllViews()

        for ((profile, stats) in profilesWithStats) {
            val isActive = profile.name.equals(activeProfileName, ignoreCase = true)
            cardsRow.addView(buildProfileCard(profile, stats, isActive))
        }
        cardsRow.addView(buildAddProfileCard())
    }

    private fun buildProfileCard(
        profile: FamilyProfile,
        stats: ProfileStats,
        isActive: Boolean
    ): View {
        val accent = safeColor(profile.accentHex, "#38BDF8")
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(22), dp(20), dp(20))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (isActive) "#E00E1F38" else "#CC091526"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(if (isActive) 3 else 2), accent)
            }
            elevation = dp(6).toFloat()
            setOnClickListener { onSelectProfile?.invoke(profile) }
        }

        // Circular initial avatar
        val initial = profile.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "R"
        val avatar = TextView(context).apply {
            text = initial
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(72, Color.red(accent), Color.green(accent), Color.blue(accent)))
                setStroke(dp(2), accent)
            }
        }
        card.addView(avatar, LayoutParams(dp(82), dp(82)).apply {
            bottomMargin = dp(16)
        })

        // Profile name
        val nameView = TextView(context).apply {
            text = profile.name
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        card.addView(nameView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        // Weekly meters & streak
        val wkStr = when {
            stats.weeklyMeters >= 1000.0 -> "%.1fk m/wk".format(stats.weeklyMeters / 1000.0)
            stats.weeklyMeters > 0.0 -> "%.0f m/wk".format(stats.weeklyMeters)
            else -> "Ready to row"
        }
        val statsText = TextView(context).apply {
            text = if (stats.streakDays > 0) "🔥 ${stats.streakDays}d  •  $wkStr" else wkStr
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (stats.streakDays > 0) Color.parseColor("#FDE047") else Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
        }
        card.addView(statsText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        // Subtle "CONTINUE" or "SELECT" pill
        val badge = TextView(context).apply {
            text = if (isActive) "CONTINUE" else "SELECT"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            setTextColor(if (isActive) Color.WHITE else Color.parseColor("#CBD5E1"))
            setPadding(dp(20), dp(6), dp(20), dp(6))
            background = GradientDrawable().apply {
                setColor(if (isActive) accent else Color.parseColor("#334155"))
                cornerRadius = dp(14).toFloat()
            }
        }
        card.addView(badge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        return card.apply {
            minimumHeight = dp(268)
            layoutParams = LayoutParams(dp(228), LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(20)
            }
        }
    }

    private fun buildAddProfileCard(): View {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(22), dp(20), dp(20))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#99091526"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(2), Color.parseColor("#64748B"), dp(10).toFloat(), dp(6).toFloat())
            }
            setOnClickListener { onAddProfile?.invoke() }
        }

        val plus = TextView(context).apply {
            text = "+"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 38f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2638BDF8"))
                setStroke(dp(2), Color.parseColor("#64748B"))
            }
        }
        card.addView(plus, LayoutParams(dp(72), dp(72)).apply {
            bottomMargin = dp(16)
        })

        val label = TextView(context).apply {
            text = "Add Profile"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
        }
        card.addView(label)

        return card.apply {
            minimumHeight = dp(268)
            layoutParams = LayoutParams(dp(194), LayoutParams.WRAP_CONTENT)
        }
    }

    private fun glassDrawable(fillHex: String, strokeHex: String, radiusPx: Float, strokeDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusPx
            setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }

    private fun safeColor(hex: String, fallback: String): Int = try {
        Color.parseColor(hex)
    } catch (_: Throwable) {
        Color.parseColor(fallback)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
