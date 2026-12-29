package com.jimyvon.hydrowrowdeck.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.jimyvon.hydrowrowdeck.model.GhostState
import kotlin.math.sin

/**
 * Lightweight hardware-accelerated 2D scenic lake & ghost boat renderer
 * tuned for the Hydrow Origin GPU (Android 10 / 160 dpi).
 */
class ScenicWaterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hillFarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1B364C") }
    private val hillNearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#112636") }
    private val waterPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(45, 190, 230, 255)
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }
    private val buoyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") }
    private val boatPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 22f
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()

    private var state: GhostState = GhostState()
    private var scrollPx = 0f
    private var animTime = 0f

    fun updateState(newState: GhostState) {
        state = newState
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val horizonY = h * 0.44f
        skyPaint.shader = LinearGradient(
            0f, 0f, 0f, horizonY,
            intArrayOf(
                Color.parseColor("#0B1B2E"),
                Color.parseColor("#1E3A5F"),
                Color.parseColor("#D97757")
            ),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        waterPaint.shader = LinearGradient(
            0f, horizonY, 0f, h.toFloat(),
            intArrayOf(
                Color.parseColor("#12344D"),
                Color.parseColor("#0A2233"),
                Color.parseColor("#06141F")
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val horizonY = h * 0.44f

        // Advance parallax smoothly from real boat velocity
        val speedMps = if (state.isRacing) state.metrics.metersPerSecond.toFloat() else 0.4f
        scrollPx += speedMps * 1.4f
        animTime += 0.04f

        // Sky
        canvas.drawRect(0f, 0f, w, horizonY, skyPaint)

        // Parallax mountain ranges
        drawHills(canvas, w, horizonY, 0.15f, 95f, 0.0045f, hillFarPaint)
        drawHills(canvas, w, horizonY, 0.35f, 55f, 0.008f, hillNearPaint)

        // Water surface
        canvas.drawRect(0f, horizonY, w, h, waterPaint)

        // Animated ripples
        for (i in 0 until 14) {
            val y = horizonY + 18f + (i * (h - horizonY) / 14f)
            val offset = ((scrollPx * (0.6f + i * 0.12f)) % 220f)
            var x = -offset
            while (x < w + 220f) {
                canvas.drawLine(x, y, x + 56f + i * 3f, y, ripplePaint)
                x += 220f
            }
        }

        // Course buoys moving past in foreground lane
        val buoySpacing = 260f
        val buoyOffset = (scrollPx * 3.0f) % buoySpacing
        var bx = w - buoyOffset
        while (bx > -40f) {
            canvas.drawCircle(bx, horizonY + (h - horizonY) * 0.12f, 5f, buoyPaint)
            bx -= buoySpacing
        }

        // Ghost lanes
        val centerX = w * 0.48f
        val pxPerMeter = (w * 0.009f).coerceIn(5f, 14f)

        val avgLaneY = horizonY + (h - horizonY) * 0.24f
        val yesterdayLaneY = horizonY + (h - horizonY) * 0.44f
        val youLaneY = horizonY + (h - horizonY) * 0.62f

        val avgX = (centerX - (state.deltaVsAvgMeters.toFloat() * pxPerMeter))
            .coerceIn(w * 0.12f, w * 0.88f)
        val yestX = (centerX - (state.deltaVsYesterdayMeters.toFloat() * pxPerMeter))
            .coerceIn(w * 0.12f, w * 0.88f)

        // Subtle stroke bob synced to SPM
        val bob = if (state.isRacing && state.metrics.spm > 0) {
            sin(animTime * (state.metrics.spm / 18f)).toFloat() * 3.5f
        } else 0f

        // Course progress bar & finish line synced to Catch's goal distance
        val goalM = state.metrics.goalDistanceMeters
        if (goalM > 0.0) {
            val pct = (state.metrics.distanceMeters / goalM).toFloat().coerceIn(0f, 1f)
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 255, 255, 255) }
            canvas.drawRect(0f, 0f, w, 5f, barPaint)
            barPaint.color = Color.parseColor("#10B981")
            canvas.drawRect(0f, 0f, w * pct, 5f, barPaint)

            val metersLeft = (goalM - state.metrics.distanceMeters).toFloat()
            if (metersLeft in -30f..140f) {
                val finishX = (centerX + metersLeft * pxPerMeter).coerceIn(0f, w)
                val finishPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(210, 255, 255, 255)
                    strokeWidth = 4f
                }
                canvas.drawLine(finishX, horizonY, finishX, h, finishPaint)
                canvas.drawText("FINISH %.0fm".format(goalM), finishX, horizonY + 26f, labelPaint)
            }
        }

        drawShell(canvas, avgX, avgLaneY, Color.argb(170, 56, 189, 248), "AVG", 0.85f)
        drawShell(canvas, yestX, yesterdayLaneY, Color.argb(190, 245, 158, 11), "YEST", 0.92f)
        drawShell(canvas, centerX, youLaneY + bob, Color.parseColor("#FFFFFF"), "YOU", 1.05f)
    }

    private fun drawHills(
        canvas: Canvas,
        w: Float,
        baseY: Float,
        parallax: Float,
        amp: Float,
        freq: Float,
        paint: Paint
    ) {
        path.reset()
        path.moveTo(0f, baseY)
        val shift = scrollPx * parallax
        var x = 0f
        while (x <= w + 40f) {
            val y = baseY - (amp * 0.55f +
                sin((x + shift) * freq) * amp * 0.45f +
                sin((x + shift) * freq * 2.1f) * amp * 0.2f).toFloat()
            path.lineTo(x, y)
            x += 40f
        }
        path.lineTo(w, baseY)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawShell(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        color: Int,
        label: String,
        scale: Float
    ) {
        val halfLen = 58f * scale
        val hullH = 11f * scale
        boatPaint.color = color

        path.reset()
        path.moveTo(cx - halfLen, cy)
        path.lineTo(cx - halfLen * 0.7f, cy - hullH)
        path.lineTo(cx + halfLen * 0.75f, cy - hullH * 0.7f)
        path.lineTo(cx + halfLen, cy)
        path.lineTo(cx + halfLen * 0.75f, cy + hullH * 0.45f)
        path.lineTo(cx - halfLen * 0.7f, cy + hullH * 0.45f)
        path.close()
        canvas.drawPath(path, boatPaint)

        // Rower silhouette
        canvas.drawCircle(cx, cy - hullH - 10f * scale, 5.5f * scale, boatPaint)
        canvas.drawText(label, cx, cy + hullH + 26f, labelPaint)
    }
}
