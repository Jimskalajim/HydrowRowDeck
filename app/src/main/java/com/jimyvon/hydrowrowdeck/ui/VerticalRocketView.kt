package com.jimyvon.hydrowrowdeck.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.jimyvon.hydrowrowdeck.model.GhostState
import com.jimyvon.hydrowrowdeck.model.LiveAwardBanner
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Tall vertical rocket race view with multi-stage exponential afterburner flame
 * and lightweight native Canvas mid-row award banners + celebration shockwaves.
 */
class VerticalRocketView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(145, 226, 232, 240) }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(42, 255, 255, 255)
        strokeWidth = 2f
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(105, 148, 163, 184)
        textSize = 11f
        textAlign = Paint.Align.LEFT
    }
    private val finishPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#10B981")
        strokeWidth = 3f
    }
    private val rocketPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outerFlamePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val innerFlamePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val winPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A") }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    // Award banner & celebration shockwave paints
    private val bannerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bannerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val bannerTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val bannerSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = 12f
        textAlign = Paint.Align.CENTER
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val burstPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bannerRect = RectF()
    private val path = Path()

    private var state: GhostState = GhostState()
    private var customGoalHeader: String? = null
    private var activeBanner: LiveAwardBanner? = null
    private var scrollPx = 0f
    private var animTime = 0f

    /** When true (floating over Netflix/Prime/Disney+), renders a translucent glass strip instead of opaque sky. */
    var ghostMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    // Simple spark particle pool (xOffset, yOffset, alpha, radius)
    private val sparks = Array(10) { FloatArray(4) }

    // Fixed pseudo-random star coordinates (0..1)
    private val stars = Array(32) { i ->
        floatArrayOf(
            ((i * 73) % 97) / 97f,
            ((i * 41) % 89) / 89f,
            1.1f + (i % 3) * 0.85f
        )
    }

    fun updateState(newState: GhostState) {
        state = newState
        invalidate()
    }

    fun setGoalHeader(header: String?) {
        customGoalHeader = header
        invalidate()
    }

    fun triggerCelebration(banner: LiveAwardBanner) {
        activeBanner = banner
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                Color.parseColor("#040914"), // Deep space / goal top
                Color.parseColor("#0C2038"), // Stratosphere
                Color.parseColor("#1E3A5F")  // Launch twilight bottom
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // Advance star scroll from real boat velocity
        val speedMps = if (state.metrics.watts > 0 || state.metrics.distanceMeters > 0.0) {
            state.metrics.metersPerSecond.toFloat().coerceIn(0f, 7f)
        } else 0.25f
        scrollPx += speedMps * 1.15f
        animTime += 0.20f

        if (ghostMode) {
            // Translucent smoked-glass backdrop so full-screen video shines right through
            canvas.drawColor(Color.argb(64, 4, 10, 22))
        } else {
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            // Scrolling stars (only in full dashboard mode to keep media overlay crystal clear)
            for (s in stars) {
                val sx = s[0] * w
                val sy = ((s[1] * h) + scrollPx * (0.4f + s[2] * 0.35f)) % h
                canvas.drawCircle(sx, sy, s[2], starPaint)
            }
        }

        val topY = 58f
        val bottomY = h - 38f
        val usableH = (bottomY - topY).coerceAtLeast(100f)

        // Finish / orbit line at top
        canvas.drawLine(12f, topY, w - 12f, topY, finishPaint)
        val goalM = state.metrics.goalDistanceMeters
        val goalLabel = customGoalHeader
            ?: if (goalM > 0.0) "GOAL %.0f m".format(goalM) else "PACE RACE"
        tickPaint.color = Color.parseColor("#34D399")
        canvas.drawText(goalLabel, 14f, topY - 12f, tickPaint)

        // 25%, 50%, 75% altitude markers when a distance goal is set
        tickPaint.color = Color.argb(95, 148, 163, 184)
        if (goalM > 0.0) {
            for (frac in floatArrayOf(0.25f, 0.50f, 0.75f)) {
                val ty = bottomY - usableH * frac
                canvas.drawLine(12f, ty, w - 12f, ty, trackPaint)
                canvas.drawText("%.0fm".format(goalM * frac), 14f, ty - 5f, tickPaint)
            }
        }

        // Three vertical lanes
        val avgX = w * 0.22f
        val youX = w * 0.50f
        val yestX = w * 0.78f
        for (lx in floatArrayOf(avgX, youX, yestX)) {
            canvas.drawLine(lx, topY, lx, bottomY, trackPaint)
        }

        val youY: Float
        val yestY: Float
        val avgY: Float

        if (goalM > 0.0) {
            youY = bottomY - usableH * (state.metrics.distanceMeters / goalM).toFloat().coerceIn(0f, 1f)
            yestY = bottomY - usableH * (state.yesterdayDistanceMeters / goalM).toFloat().coerceIn(0f, 1f)
            avgY = bottomY - usableH * (state.avgDistanceMeters / goalM).toFloat().coerceIn(0f, 1f)
        } else {
            val midY = topY + usableH * 0.55f
            val pxPerMeter = 2.6f
            youY = midY
            yestY = (midY - (state.yesterdayDistanceMeters - state.metrics.distanceMeters).toFloat() * pxPerMeter)
                .coerceIn(topY + 20f, bottomY - 12f)
            avgY = (midY - (state.avgDistanceMeters - state.metrics.distanceMeters).toFloat() * pxPerMeter)
                .coerceIn(topY + 20f, bottomY - 12f)
        }

        val ghostWatts = if (state.metrics.distanceMeters > 0.0) 95 else 0

        // Draw ghosts first so YOU stands out cleanly in foreground
        drawRocket(canvas, avgX, avgY, Color.argb(185, 56, 189, 248), ghostWatts, "AVG", isPlayer = false)
        drawRocket(canvas, yestX, yestY, Color.argb(205, 245, 158, 11), ghostWatts, "YEST", isPlayer = false)

        // Player rocket with subtle thrust shake on hard pulls (>150 W)
        val watts = state.metrics.watts
        val shakeX = if (watts >= 150) {
            val amp = ((watts - 140) / 140f).coerceIn(0.4f, 2.2f)
            sin(animTime * 9.5f).toFloat() * amp
        } else 0f
        drawRocket(canvas, youX + shakeX, youY, Color.WHITE, watts, "YOU", isPlayer = true)

        // Mid-row celebration shockwave + glowing award banner
        drawCelebrationOverlay(canvas, w, youX, youY)
    }

    private fun drawCelebrationOverlay(canvas: Canvas, w: Float, rocketX: Float, rocketY: Float) {
        val banner = activeBanner ?: return
        val ageMs = System.currentTimeMillis() - banner.createdAtMs
        if (ageMs >= banner.durationMs) {
            activeBanner = null
            return
        }
        val progress = (ageMs.toFloat() / banner.durationMs.toFloat()).coerceIn(0f, 1f)

        // 1) Expanding orbit shockwave + 18 sparks during the first 1.2 seconds
        if (ageMs < 1200L) {
            val burstT = (ageMs / 1200f).coerceIn(0f, 1f)
            val ringAlpha = ((1f - burstT) * 210f).toInt().coerceIn(0, 255)
            ringPaint.color = banner.accentColor
            ringPaint.alpha = ringAlpha
            val radius = 22f + burstT * 140f
            canvas.drawCircle(rocketX, rocketY, radius, ringPaint)

            burstPaint.color = banner.accentColor
            for (i in 0 until 18) {
                val angle = (i * (Math.PI * 2.0 / 18.0)) + burstT * 0.45
                val dist = 16f + burstT * (95f + (i % 3) * 32f)
                val px = rocketX + (cos(angle) * dist).toFloat()
                val py = rocketY + (sin(angle) * dist).toFloat()
                burstPaint.alpha = ((1f - burstT) * 245f).toInt().coerceIn(0, 255)
                canvas.drawCircle(px, py, 2.2f + (1f - burstT) * 2.8f, burstPaint)
            }
        }

        // 2) Glowing top banner with smooth fade-in / fade-out
        val alphaFrac = when {
            progress < 0.12f -> progress / 0.12f
            progress > 0.80f -> (1f - progress) / 0.20f
            else -> 1f
        }.coerceIn(0f, 1f)

        val bw = (w * 0.62f).coerceIn(240f, 440f)
        val bh = 54f
        val left = (w - bw) / 2f
        val top = 66f - (1f - alphaFrac) * 10f
        bannerRect.set(left, top, left + bw, top + bh)

        bannerBgPaint.color = Color.argb((220 * alphaFrac).toInt(), 10, 22, 40)
        canvas.drawRoundRect(bannerRect, 14f, 14f, bannerBgPaint)

        bannerStrokePaint.color = banner.accentColor
        bannerStrokePaint.alpha = (235 * alphaFrac).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(bannerRect, 14f, 14f, bannerStrokePaint)

        bannerTitlePaint.color = banner.accentColor
        bannerTitlePaint.alpha = (255 * alphaFrac).toInt().coerceIn(0, 255)
        canvas.drawText(banner.title, w / 2f, top + 24f, bannerTitlePaint)

        bannerSubPaint.alpha = (230 * alphaFrac).toInt().coerceIn(0, 255)
        canvas.drawText(banner.subtitle, w / 2f, top + 43f, bannerSubPaint)
    }

    private fun drawRocket(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        bodyColor: Int,
        watts: Int,
        label: String,
        isPlayer: Boolean
    ) {
        if (watts > 0) {
            val flicker = 0.86f + 0.24f * sin(animTime * 3.1f + cx).toFloat()
            val powerFactor = (watts / 180f).toDouble().pow(1.45).toFloat().coerceIn(0.12f, 2.4f)
            val baseLen = if (isPlayer) 18f + powerFactor * 48f else 22f
            val flameLen = baseLen * flicker
            val flameHalfW = if (isPlayer) (6f + (watts / 250f).coerceIn(0f, 1f) * 6f) else 5.5f

            val outerColor: Int
            val innerColor: Int
            when {
                !isPlayer -> {
                    outerColor = Color.argb(135, Color.red(bodyColor), Color.green(bodyColor), Color.blue(bodyColor))
                    innerColor = Color.argb(165, 255, 255, 255)
                }
                watts >= 250 -> {
                    outerColor = Color.parseColor("#38BDF8")
                    innerColor = Color.parseColor("#F0F9FF")
                }
                watts >= 150 -> {
                    outerColor = Color.parseColor("#F97316")
                    innerColor = Color.parseColor("#FEF08A")
                }
                watts >= 80 -> {
                    outerColor = Color.parseColor("#EA580C")
                    innerColor = Color.parseColor("#FDBA74")
                }
                else -> {
                    outerColor = Color.parseColor("#D97706")
                    innerColor = Color.parseColor("#FDE68A")
                }
            }

            // Outer plume
            outerFlamePaint.color = outerColor
            path.reset()
            path.moveTo(cx - flameHalfW, cy + 15f)
            path.quadTo(cx - flameHalfW * 0.5f, cy + 15f + flameLen * 0.6f, cx, cy + 15f + flameLen)
            path.quadTo(cx + flameHalfW * 0.5f, cy + 15f + flameLen * 0.6f, cx + flameHalfW, cy + 15f)
            path.close()
            canvas.drawPath(path, outerFlamePaint)

            // White-hot / bright inner core
            innerFlamePaint.color = innerColor
            val coreW = flameHalfW * 0.52f
            val coreLen = flameLen * 0.58f
            path.reset()
            path.moveTo(cx - coreW, cy + 15f)
            path.lineTo(cx, cy + 15f + coreLen)
            path.lineTo(cx + coreW, cy + 15f)
            path.close()
            canvas.drawPath(path, innerFlamePaint)

            // Exhaust sparks on hard pulls (150 W+) for player rocket
            if (isPlayer && watts >= 150) {
                sparkPaint.color = if (watts >= 250) Color.parseColor("#BAE6FD") else Color.parseColor("#FDE047")
                for (i in sparks.indices) {
                    val sp = sparks[i]
                    val phase = (animTime * 1.4f + i * 0.65f) % 1f
                    val spread = sin(i * 4.1f + animTime).toFloat() * (8f + (watts / 30f))
                    sp[0] = cx + spread * phase
                    sp[1] = cy + 18f + phase * (flameLen + 26f)
                    sp[2] = (1f - phase) * 230f
                    sp[3] = 1.6f + (1f - phase) * 2.4f
                    sparkPaint.alpha = sp[2].toInt().coerceIn(0, 255)
                    canvas.drawCircle(sp[0], sp[1], sp[3], sparkPaint)
                }
            }
        }

        // Fins
        rocketPaint.color = bodyColor
        path.reset()
        path.moveTo(cx - 8f, cy + 4f)
        path.lineTo(cx - 15f, cy + 16f)
        path.lineTo(cx - 7f, cy + 13f)
        path.close()
        canvas.drawPath(path, rocketPaint)

        path.reset()
        path.moveTo(cx + 8f, cy + 4f)
        path.lineTo(cx + 15f, cy + 16f)
        path.lineTo(cx + 7f, cy + 13f)
        path.close()
        canvas.drawPath(path, rocketPaint)

        // Fuselage & nosecone
        path.reset()
        path.moveTo(cx, cy - 21f)
        path.quadTo(cx + 9.5f, cy - 7f, cx + 8.5f, cy + 14f)
        path.lineTo(cx - 8.5f, cy + 14f)
        path.quadTo(cx - 9.5f, cy - 7f, cx, cy - 21f)
        path.close()
        canvas.drawPath(path, rocketPaint)

        // Cockpit window
        canvas.drawCircle(cx, cy - 4f, 3.3f, winPaint)

        // Compact label tucked neatly above nosecone
        canvas.drawText(label, cx, cy - 27f, labelPaint)
    }
}
