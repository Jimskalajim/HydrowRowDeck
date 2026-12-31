package com.jimyvon.rowdeck.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.jimyvon.rowdeck.engine.StrokeIqEngine
import com.jimyvon.rowdeck.model.HrAnalyticsState
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.model.SerialDiagnostics
import com.jimyvon.rowdeck.model.StrokeIqLiveState
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 3-arc radial Performance Index ring (0..1000) displaying Precision (Cyan),
 * Power (Orange), and Endurance (Emerald) around a central composite score.
 */
class PerformanceIndexRingView(context: Context) : View(context) {

    private var overallScore: Int = 0
    private var precisionScore: Int = 0
    private var powerScore: Int = 0
    private var enduranceScore: Int = 0
    private var subtitle: String = "STROKE IQ"

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#1E293B")
    }
    private val precPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#38BDF8")
    }
    private val powPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#F97316")
    }
    private val endPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#10B981")
    }
    private val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val arcRect = RectF()

    fun setScores(
        overall: Int,
        precision: Int,
        power: Int,
        endurance: Int,
        subtitleText: String = "STROKE IQ"
    ) {
        overallScore = overall.coerceIn(0, 1000)
        precisionScore = precision.coerceIn(0, 1000)
        powerScore = power.coerceIn(0, 1000)
        enduranceScore = endurance.coerceIn(0, 1000)
        subtitle = subtitleText
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val size = min(w, h)
        val strokeW = (size * 0.085f).coerceIn(8f, 22f)
        trackPaint.strokeWidth = strokeW
        precPaint.strokeWidth = strokeW
        powPaint.strokeWidth = strokeW
        endPaint.strokeWidth = strokeW

        val pad = strokeW * 1.45f
        val cx = w / 2f
        val cy = h / 2f
        val r = (size / 2f) - pad
        arcRect.set(cx - r, cy - r, cx + r, cy + r)

        // 3 equal 108-degree segments separated by 12-degree gaps:
        // Top = Precision (-144°..+108°), Bottom-Right = Endurance (-24°..+108°), Bottom-Left = Power (96°..+108°)
        val segSpan = 104f
        drawSegment(canvas, -142f, segSpan, precisionScore / 1000f, precPaint)
        drawSegment(canvas, -22f, segSpan, enduranceScore / 1000f, endPaint)
        drawSegment(canvas, 98f, segSpan, powerScore / 1000f, powPaint)

        // Center Score
        scorePaint.textSize = size * 0.25f
        subPaint.textSize = size * 0.072f
        canvas.drawText(subtitle, cx, cy - size * 0.13f, subPaint)
        val scoreStr = if (overallScore > 0) overallScore.toString() else "--"
        canvas.drawText(scoreStr, cx, cy + scorePaint.textSize * 0.34f, scorePaint)

        // Outer pillar captions
        labelPaint.textSize = (size * 0.064f).coerceAtLeast(10f)
        labelPaint.color = Color.parseColor("#38BDF8")
        canvas.drawText("PREC ${if (precisionScore > 0) precisionScore else "--"}", cx, pad * 0.72f, labelPaint)

        labelPaint.color = Color.parseColor("#F97316")
        canvas.drawText("POW ${if (powerScore > 0) powerScore else "--"}", cx - r * 0.62f, h - pad * 0.28f, labelPaint)

        labelPaint.color = Color.parseColor("#10B981")
        canvas.drawText("END ${if (enduranceScore > 0) enduranceScore else "--"}", cx + r * 0.62f, h - pad * 0.28f, labelPaint)
    }

    private fun drawSegment(
        canvas: Canvas,
        startDeg: Float,
        spanDeg: Float,
        fraction: Float,
        paint: Paint
    ) {
        canvas.drawArc(arcRect, startDeg, spanDeg, false, trackPaint)
        val sweep = (spanDeg * fraction.coerceIn(0f, 1f))
        if (sweep > 1.5f) {
            canvas.drawArc(arcRect, startDeg, sweep, false, paint)
        }
    }
}

/**
 * Compact native Canvas rowing force-curve viewer comparing the user's live
 * (or session-average) curve against the dashed ideal biomechanical haystack curve.
 */
class ForceCurveMiniView(context: Context) : View(context) {

    private var userCurve: FloatArray = FloatArray(StrokeIqEngine.CURVE_BINS)
    private var peakPosPct: Int = 0
    private var hasData: Boolean = false
    private var caption: String = "FORCE CURVE"

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#081222")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E3A5F")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(65, 148, 163, 184)
        strokeWidth = 1f
    }
    private val idealPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 148, 163, 184)
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        pathEffect = DashPathEffect(floatArrayOf(7f, 5f), 0f)
    }
    private val userStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val userFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val peakDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FDE047")
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 10f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val idealPath = Path()
    private val userPath = Path()
    private val fillPath = Path()
    private val bgRect = RectF()
    private var lastGradientHeight = -1

    fun updateCurve(curve: FloatArray, peakPct: Int, label: String = "FORCE CURVE") {
        userCurve = curve
        peakPosPct = peakPct
        caption = label
        hasData = curve.any { it > 0.05f }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return

        bgRect.set(1f, 1f, w - 1f, h - 1f)
        canvas.drawRoundRect(bgRect, 10f, 10f, bgPaint)
        canvas.drawRoundRect(bgRect, 10f, 10f, borderPaint)

        val padL = 8f
        val padR = 8f
        val padT = 18f
        val padB = 14f
        val plotW = (w - padL - padR).coerceAtLeast(10f)
        val plotH = (h - padT - padB).coerceAtLeast(10f)

        // Subtle horizontal guide lines
        canvas.drawLine(padL, padT + plotH * 0.5f, w - padR, padT + plotH * 0.5f, gridPaint)
        canvas.drawLine(padL, padT + plotH, w - padR, padT + plotH, gridPaint)

        // Caption + Peak indicator
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.parseColor("#94A3B8")
        canvas.drawText(caption, padL, 12f, textPaint)
        if (hasData && peakPosPct > 0) {
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = if (peakPosPct > 54) Color.parseColor("#FACC15") else Color.parseColor("#4ADE80")
            canvas.drawText("PEAK $peakPosPct%", w - padR, 12f, textPaint)
        } else {
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = Color.parseColor("#64748B")
            canvas.drawText("IDEAL - -", w - padR, 12f, textPaint)
        }

        // Draw dashed ideal curve
        val ideal = StrokeIqEngine.IDEAL_CURVE
        idealPath.reset()
        for (i in ideal.indices) {
            val x = padL + (i.toFloat() / (ideal.size - 1)) * plotW
            val y = padT + plotH * (1f - ideal[i])
            if (i == 0) idealPath.moveTo(x, y) else idealPath.lineTo(x, y)
        }
        canvas.drawPath(idealPath, idealPaint)

        // Draw user's curve if available
        if (hasData && userCurve.size >= 4) {
            if (lastGradientHeight != height) {
                lastGradientHeight = height
                userFillPaint.shader = LinearGradient(
                    0f, padT, 0f, padT + plotH,
                    Color.argb(120, 56, 189, 248),
                    Color.argb(12, 16, 185, 129),
                    Shader.TileMode.CLAMP
                )
            }
            userPath.reset()
            fillPath.reset()
            var peakX = padL
            var peakY = padT + plotH
            var peakVal = -1f

            for (i in userCurve.indices) {
                val x = padL + (i.toFloat() / (userCurve.size - 1)) * plotW
                val v = userCurve[i].coerceIn(0f, 1f)
                val y = padT + plotH * (1f - v)
                if (i == 0) {
                    userPath.moveTo(x, y)
                    fillPath.moveTo(x, padT + plotH)
                    fillPath.lineTo(x, y)
                } else {
                    userPath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
                if (v > peakVal) {
                    peakVal = v
                    peakX = x
                    peakY = y
                }
            }
            fillPath.lineTo(padL + plotW, padT + plotH)
            fillPath.close()

            canvas.drawPath(fillPath, userFillPaint)
            canvas.drawPath(userPath, userStrokePaint)
            canvas.drawCircle(peakX, peakY, 4f, peakDotPaint)
        }

        // Bottom axis labels
        textPaint.color = Color.parseColor("#64748B")
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("CATCH", padL, h - 3f, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("FINISH", w - padR, h - 3f, textPaint)
    }
}

/**
 * Horizontal stacked 5-zone Heart Rate time distribution bar (Z1..Z5).
 */
class HrZoneBarView(context: Context) : View(context) {

    private var zoneSeconds: IntArray = IntArray(5)
    private var activeZoneIdx: Int = 0

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B")
    }
    private val segPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val zoneColors = intArrayOf(
        Color.parseColor("#38BDF8"), // Z1 Recovery
        Color.parseColor("#4ADE80"), // Z2 Aerobic
        Color.parseColor("#FACC15"), // Z3 Tempo
        Color.parseColor("#FB923C"), // Z4 Threshold
        Color.parseColor("#F43F5E")  // Z5 Peak
    )
    private val rect = RectF()

    fun setZones(seconds: IntArray, activeZone: Int = 0) {
        zoneSeconds = if (seconds.size >= 5) seconds else IntArray(5)
        activeZoneIdx = activeZone
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, trackPaint)

        val total = zoneSeconds.sum()
        if (total <= 0) {
            if (activeZoneIdx in 1..5) {
                segPaint.color = zoneColors[activeZoneIdx - 1]
                val segW = w / 5f
                val left = (activeZoneIdx - 1) * segW
                rect.set(left, 0f, left + segW, h)
                canvas.drawRoundRect(rect, h / 2f, h / 2f, segPaint)
            }
            return
        }

        var cursorX = 0f
        for (i in 0 until 5) {
            val sec = zoneSeconds[i]
            if (sec <= 0) continue
            val segW = (sec.toFloat() / total.toFloat()) * w
            segPaint.color = zoneColors[i]
            rect.set(cursorX, 0f, (cursorX + segW).coerceAtMost(w), h)
            canvas.drawRect(rect, segPaint)
            cursorX += segW
        }
    }
}

/**
 * Compact, data-rich right-hand Stroke IQ & Pro Heart Rate telemetry dock.
 * Used both underneath the Yesterday/Average Ghost Rocket strip in MediaGhostOverlayService
 * and inside the collapsible right-hand IQ drawer on the Active Row screen.
 */
class StrokeIqSidePanelView(
    context: Context,
    private val overlayCompact: Boolean = false
) : LinearLayout(context) {

    private val titleScoreText: TextView
    private val pillarsText: TextView
    private val forceCurveView: ForceCurveMiniView
    private val cueText: TextView
    private val mechLine1: TextView
    private val mechLine2: TextView
    private val mechLine3: TextView

    private val hrDivider: View
    private val hrContainer: LinearLayout
    private val hrMainText: TextView
    private val hrZoneBar: HrZoneBarView
    private val hrDetail1: TextView
    private val hrDetail2: TextView

    init {
        orientation = VERTICAL
        setPadding(
            if (overlayCompact) 8 else 12,
            if (overlayCompact) 6 else 10,
            if (overlayCompact) 8 else 12,
            if (overlayCompact) 8 else 10
        )
        background = GradientDrawable().apply {
            setColor(if (overlayCompact) Color.argb(185, 7, 17, 32) else Color.parseColor("#0B172A"))
            cornerRadius = if (overlayCompact) 12f else 16f
            setStroke(if (overlayCompact) 1 else 2, Color.parseColor("#1E3A5F"))
        }

        val textScale = if (overlayCompact) 0.92f else 1.0f

        titleScoreText = TextView(context).apply {
            text = "STROKE IQ  --"
            textSize = 13f * textScale
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        addView(titleScoreText)

        pillarsText = TextView(context).apply {
            text = "P --  •  W --  •  E --"
            textSize = 11f * textScale
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 5)
        }
        addView(pillarsText)

        forceCurveView = ForceCurveMiniView(context)
        addView(
            forceCurveView,
            LayoutParams(LayoutParams.MATCH_PARENT, if (overlayCompact) 72 else 110).apply {
                bottomMargin = 5
            }
        )

        cueText = TextView(context).apply {
            text = "Row 3+ strokes for Stroke IQ"
            textSize = 10.5f * textScale
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            maxLines = 2
            setPadding(6, 4, 6, 4)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#12233D"))
                cornerRadius = 8f
            }
        }
        addView(cueText, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 6 })

        mechLine1 = makeMetricLine(context, 10.5f * textScale, "#E2E8F0")
        mechLine2 = makeMetricLine(context, 10.5f * textScale, "#CBD5E1")
        mechLine3 = makeMetricLine(context, 10f * textScale, "#94A3B8")
        addView(mechLine1)
        addView(mechLine2)
        addView(mechLine3)

        hrDivider = View(context).apply {
            setBackgroundColor(Color.parseColor("#1E3A5F"))
            visibility = View.GONE
        }
        addView(hrDivider, LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
            topMargin = 6
            bottomMargin = 6
        })

        hrContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
        }
        hrMainText = TextView(context).apply {
            text = "♥ -- bpm"
            textSize = 12f * textScale
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#F43F5E"))
            gravity = Gravity.CENTER
        }
        hrContainer.addView(hrMainText)

        hrZoneBar = HrZoneBarView(context)
        hrContainer.addView(hrZoneBar, LayoutParams(LayoutParams.MATCH_PARENT, if (overlayCompact) 8 else 10).apply {
            topMargin = 4
            bottomMargin = 4
        })

        hrDetail1 = makeMetricLine(context, 10f * textScale, "#E2E8F0")
        hrDetail2 = makeMetricLine(context, 10f * textScale, "#94A3B8")
        hrContainer.addView(hrDetail1)
        hrContainer.addView(hrDetail2)
        addView(hrContainer)
    }

    fun update(
        metrics: RowingMetrics,
        iq: StrokeIqLiveState,
        hr: HrAnalyticsState,
        diag: SerialDiagnostics
    ) {
        val overallStr = if (iq.overallScore > 0) "${iq.overallScore}" else "--"
        titleScoreText.text = "STROKE IQ  $overallStr"
        titleScoreText.setTextColor(
            when {
                iq.overallScore >= 800 -> Color.parseColor("#4ADE80")
                iq.overallScore >= 600 -> Color.parseColor("#38BDF8")
                iq.overallScore > 0 -> Color.parseColor("#FACC15")
                else -> Color.WHITE
            }
        )

        val pStr = if (iq.precisionScore > 0) "${iq.precisionScore}" else "--"
        val wStr = if (iq.powerScore > 0) "${iq.powerScore}" else "--"
        val eVal = if (iq.enduranceScore > 0) iq.enduranceScore else iq.provisionalEndurance
        val eStr = when {
            iq.enduranceScore > 0 -> "${iq.enduranceScore}"
            eVal > 0 -> "${eVal}*"
            else -> "--"
        }
        pillarsText.text = "PREC $pStr  •  POW $wStr  •  END $eStr"

        forceCurveView.updateCurve(
            curve = iq.forceCurve,
            peakPct = iq.peakForcePosPct,
            label = if (iq.strokeSamplesCount > 0) "CURVE (#${iq.strokeSamplesCount})" else "FORCE CURVE"
        )

        cueText.text = iq.liveCue
        try {
            cueText.setTextColor(Color.parseColor(iq.liveCueColorHex))
        } catch (_: Throwable) {
            cueText.setTextColor(Color.parseColor("#38BDF8"))
        }

        val drStr = if (metrics.driveRecoveryRatio > 0.0) "1:%.1f".format(metrics.driveRecoveryRatio) else "--"
        val lenStr = if (metrics.strokeLengthM > 0.0) "%.2fm".format(metrics.strokeLengthM) else "--"
        val rfdStr = if (iq.catchRfdScore > 0) "${iq.catchRfdScore}" else "--"
        mechLine1.text = "D:R $drStr  •  Len $lenStr  •  RFD $rfdStr"

        val wkgPart = if (iq.wattsPerKg > 0.05) " • %.2f W/kg".format(iq.wattsPerKg) else ""
        val effectiveKcal = if (hr.connected && hr.hrCalories >= 1.0) hr.hrCalories else metrics.calories
        mechLine2.text = "Avg ${metrics.avgWatts}W • Pk ${metrics.peakWatts}W$wkgPart"

        val dragTag = when {
            diag.confirmedDrag > 0 && diag.dragConfirmed -> "D${diag.confirmedDrag}✓"
            diag.confirmedDrag > 0 -> "D${diag.confirmedDrag}"
            else -> ""
        }
        val fatTag = when {
            iq.formFatigueDelta <= -40 -> " • Fat ${iq.formFatigueDelta}"
            abs(iq.paceDecouplingPct) >= 4.0 -> " • Fade %.0f%%".format(iq.paceDecouplingPct)
            else -> ""
        }
        val dragSuffix = if (dragTag.isNotEmpty()) " • $dragTag" else ""
        mechLine3.text = "%.0f kcal".format(effectiveKcal) + dragSuffix + fatTag

        // Detailed Heart Rate Analytics block (auto-expands whenever a BLE HR strap is connected)
        if (hr.connected && hr.bpm > 0) {
            hrDivider.visibility = View.VISIBLE
            hrContainer.visibility = View.VISIBLE
            hrMainText.text = "♥ ${hr.bpm} bpm  (${hr.pctMaxHr}% • ${hr.zoneLabel} ${hr.zoneName})"
            try {
                hrMainText.setTextColor(Color.parseColor(hr.zoneColorHex))
            } catch (_: Throwable) {
            }
            hrZoneBar.setZones(hr.zoneSeconds, hr.zoneIndex)

            val wpbStr = if (hr.wattsPerBeat > 0.05) "%.2f W/bpm".format(hr.wattsPerBeat) else "-- W/bpm"
            val trimpStr = "Load %.0f".format(hr.trimpScore)
            hrDetail1.text = "$wpbStr  •  $trimpStr  •  Avg ${hr.avgHr}"

            val hrvPart = if (hr.hrvRmssdMs >= 3.0) "HRV %.0fms".format(hr.hrvRmssdMs) else "Max ${hr.maxHrObserved}/${hr.maxHr}"
            val driftPart = if (abs(hr.cardiacDriftPct) >= 0.5) " • Drift %+.1f%%".format(hr.cardiacDriftPct) else ""
            hrDetail2.text = "$hrvPart$driftPart"
        } else {
            hrDivider.visibility = View.GONE
            hrContainer.visibility = View.GONE
        }
    }

    private fun makeMetricLine(context: Context, sp: Float, colorHex: String): TextView =
        TextView(context).apply {
            textSize = sp
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor(colorHex))
            gravity = Gravity.CENTER
            setPadding(0, 1, 0, 1)
        }
}
