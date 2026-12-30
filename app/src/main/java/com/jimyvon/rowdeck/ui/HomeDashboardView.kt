package com.jimyvon.rowdeck.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jimyvon.rowdeck.data.FamilyProfile
import com.jimyvon.rowdeck.data.PullToStartMode
import com.jimyvon.rowdeck.model.HeartRateState
import com.jimyvon.rowdeck.model.ProfileStats

/**
 * Data model for a single Projectivy-style card inside a horizontal row.
 */
data class HomeCardItem(
    val id: String,
    val icon: String,
    val title: String,
    val subtitle: String,
    val accentHex: String,
    val iconDrawable: Drawable? = null,
    val onClick: () -> Unit
)

/**
 * Projectivy-style Personal Start Page rendered over ScenicWallpaperView.
 * Features a sleek translucent top header bar and 4 vertically stacked,
 * horizontally scrollable card rows sorted by per-user most-recently-used order.
 */
class HomeDashboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var onSwitchUser: (() -> Unit)? = null
    var onTapDrag: (() -> Unit)? = null
    var onTapHr: (() -> Unit)? = null
    var onTapStreak: (() -> Unit)? = null
    var onTapPullToStart: (() -> Unit)? = null

    private val userChip: TextView
    private val statusChip: TextView
    private val pullToStartChip: TextView
    private val dragChip: TextView
    private val hrChip: TextView
    private val streakChip: TextView
    private val rowsContainer: LinearLayout

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        setPadding(dp(28), dp(18), dp(28), dp(14))

        // Translucent dark-glass top header bar
        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC081426"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#334155"))
            }
        }

        val brand = TextView(context).apply {
            text = "ROWDECK"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            setTextColor(Color.parseColor("#38BDF8"))
        }
        topBar.addView(brand, wrapEnd(14))

        userChip = headerPill("👤 Rower 1 ▾", "#162844", "#38BDF8") {
            onSwitchUser?.invoke()
        }
        topBar.addView(userChip, wrapEnd(10))

        statusChip = headerPill("Connecting...", "#0F172A", "#CBD5E1") {}
        topBar.addView(statusChip, wrapEnd(10))

        pullToStartChip = headerPill("⚡ Pull-to-Start: Off", "#0F172A", "#94A3B8") {
            onTapPullToStart?.invoke()
        }
        topBar.addView(pullToStartChip, wrapEnd(10))

        // Spacer
        topBar.addView(View(context), LayoutParams(0, 1, 1f))

        dragChip = headerPill("Drag 104", "#0F172A", "#38BDF8") {
            onTapDrag?.invoke()
        }
        topBar.addView(dragChip, wrapEnd(8))

        hrChip = headerPill("♥ --", "#0F172A", "#94A3B8") {
            onTapHr?.invoke()
        }
        topBar.addView(hrChip, wrapEnd(8))

        streakChip = headerPill("🔥 0d • 0m/wk", "#172554", "#FDE047") {
            onTapStreak?.invoke()
        }
        topBar.addView(streakChip)

        addView(topBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(16)
        })

        // Scrollable stack of 4 Projectivy-style horizontal card rows
        val vScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        rowsContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, dp(2), 0, dp(20))
        }
        vScroll.addView(rowsContainer)
        addView(vScroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun updateHeader(
        profile: FamilyProfile,
        stats: ProfileStats,
        pullToStartMode: PullToStartMode,
        dragValue: Int
    ) {
        val accent = safeColor(profile.accentHex, "#38BDF8")
        userChip.text = "👤 ${profile.name}  ▾"
        userChip.setTextColor(accent)
        (userChip.background as? GradientDrawable)?.setStroke(dp(1), accent)

        val wkStr = if (stats.weeklyMeters >= 1000.0) {
            "%.1fk/wk".format(stats.weeklyMeters / 1000.0)
        } else {
            "%.0fm/wk".format(stats.weeklyMeters)
        }
        streakChip.text = "🔥 ${stats.streakDays}d • $wkStr"
        dragChip.text = "Drag $dragValue"

        if (pullToStartMode == PullToStartMode.OFF) {
            pullToStartChip.text = "Pull-to-Start: Off"
            pullToStartChip.setTextColor(Color.parseColor("#94A3B8"))
            (pullToStartChip.background as? GradientDrawable)?.setStroke(dp(1), Color.parseColor("#334155"))
        } else {
            pullToStartChip.text = "⚡ Pull → ${pullToStartMode.label}"
            pullToStartChip.setTextColor(Color.parseColor("#4ADE80"))
            (pullToStartChip.background as? GradientDrawable)?.setStroke(dp(1), Color.parseColor("#10B981"))
        }
    }

    fun updateLiveStatus(rowerStatus: String, dragValue: Int, hr: HeartRateState) {
        statusChip.text = rowerStatus
        dragChip.text = "Drag $dragValue"
        if (hr.bpm > 0) {
            hrChip.text = "♥ ${hr.bpm}"
            hrChip.setTextColor(safeColor(hr.zoneColorHex, "#F43F5E"))
        } else if (hr.connected) {
            hrChip.text = "♥ LINKED"
            hrChip.setTextColor(Color.parseColor("#38BDF8"))
        } else {
            hrChip.text = "♥ HR"
            hrChip.setTextColor(Color.parseColor("#94A3B8"))
        }
    }

    data class RowSpec(
        val title: String,
        val items: List<HomeCardItem>,
        val lastUsedId: String?
    )

    fun renderRows(rows: List<RowSpec>) {
        rowsContainer.removeAllViews()
        for (spec in rows) {
            if (spec.items.isEmpty()) continue
            rowsContainer.addView(buildRowSection(spec))
        }
    }

    private fun buildRowSection(spec: RowSpec): View {
        val section = LinearLayout(context).apply {
            orientation = VERTICAL
        }

        val header = TextView(context).apply {
            text = spec.title.uppercase()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            setTextColor(Color.parseColor("#F1F5F9"))
            setShadowLayer(6f, 0f, 2f, Color.argb(210, 0, 0, 0))
            setPadding(dp(4), 0, 0, dp(8))
        }
        section.addView(header)

        val hScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val strip = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(2), dp(2), dp(12), dp(6))
        }

        spec.items.forEachIndexed { idx, item ->
            val showLastUsed = idx == 0 && spec.lastUsedId != null && item.id == spec.lastUsedId
            strip.addView(buildCard(item, showLastUsed))
        }

        hScroll.addView(strip)
        section.addView(hScroll)

        return section.apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(18)
            }
        }
    }

    private fun buildCard(item: HomeCardItem, isLastUsed: Boolean): View {
        val accent = safeColor(item.accentHex, "#38BDF8")
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (isLastUsed) "#DE0F223D" else "#CF0A172B"))
                cornerRadius = dp(18).toFloat()
                setStroke(
                    dp(if (isLastUsed) 2 else 1),
                    if (isLastUsed) accent else Color.argb(145, Color.red(accent), Color.green(accent), Color.blue(accent))
                )
            }
            elevation = dp(4).toFloat()
            setOnClickListener { item.onClick() }
        }

        // Top row: icon (real app drawable if provided, else emoji) + optional LAST USED pill
        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (item.iconDrawable != null) {
            val img = ImageView(context).apply {
                setImageDrawable(item.iconDrawable)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            topRow.addView(img, LayoutParams(dp(34), dp(34)))
            topRow.addView(View(context), LayoutParams(0, 1, 1f))
        } else {
            val iconView = TextView(context).apply {
                text = item.icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            }
            topRow.addView(iconView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }

        if (isLastUsed) {
            val badge = TextView(context).apply {
                text = "LAST USED"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setTextColor(Color.WHITE)
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = GradientDrawable().apply {
                    setColor(accent)
                    cornerRadius = dp(8).toFloat()
                }
            }
            topRow.addView(badge)
        }
        card.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        // Title
        val titleView = TextView(context).apply {
            text = item.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        card.addView(titleView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(4)
        })

        // Subtitle
        val subView = TextView(context).apply {
            text = item.subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        card.addView(subView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        return card.apply {
            layoutParams = LayoutParams(dp(218), dp(116)).apply {
                marginEnd = dp(14)
            }
        }
    }

    private fun headerPill(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(fgHex))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#334155"))
            }
            setOnClickListener { onClick() }
        }

    private fun wrapEnd(dpVal: Int): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(dpVal)
        }

    private fun safeColor(hex: String, fallback: String): Int = try {
        Color.parseColor(hex)
    } catch (_: Throwable) {
        Color.parseColor(fallback)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
