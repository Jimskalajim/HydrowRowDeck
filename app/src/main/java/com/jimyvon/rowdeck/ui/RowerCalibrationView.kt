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
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.jimyvon.rowdeck.data.LauncherPrefs
import com.jimyvon.rowdeck.engine.StrokeIqEngine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Dedicated widescreen Rower Sensor Calibration & Live Force-Curve Tuner.
 *
 * Lets the rower pull live strokes (while suppressing Pull-to-Start) to:
 *  - Watch real-time clutch-engaged Force Curve, Catch Slip (cm), Engaged Length (m),
 *    Peak Force (N), and live handle slide position at 30 FPS.
 *  - Run a guided 5-stroke Full-Range Calibration (after warming up the magnetic brake).
 *  - Tune Clutch Engagement Threshold (5..40 N), Ideal Peak Target (28%..50%), and
 *    Engaged vs. Calibrated Full Slide plotting.
 *  - Dial in Bluetooth Earbud Audio Sync (0..360 ms) using a live audio + visual flash test beat.
 */
class RowerCalibrationView(
    context: Context,
    private val prefs: LauncherPrefs,
    private val iqEngine: StrokeIqEngine,
    private val onCalibrationChanged: () -> Unit,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private val uiHandler = Handler(Looper.getMainLooper())
    private val testAudio = RiverDrumAudioEngine()

    private val scopeView: LiveCalibrationScopeView = LiveCalibrationScopeView(context)
    private val statForceVal: TextView
    private val statSpanVal: TextView
    private val statSlipVal: TextView
    private val statPeakVal: TextView
    private val statRfdVal: TextView

    private val calStatusText: TextView
    private val calActionBtn: TextView
    private val threshValText: TextView
    private val peakTargetValText: TextView
    private val scaleToggleBtn: TextView
    private val btStatusText: TextView
    private val btOffsetValText: TextView
    private val btPulseDot: TextView

    // Guided 5-stroke calibration capture state
    private var capturingCalibration = false
    private val capturedSamples = ArrayList<StrokeIqEngine.StrokeCalSample>(8)
    private var btAudioConnected = false

    private var running = false
    private val refreshTick = object : Runnable {
        override fun run() {
            if (!running) return
            refreshLiveReadouts()
            scopeView.invalidate()
            uiHandler.postDelayed(this, 33L)
        }
    }

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#0B192C"))
            cornerRadius = 22f
            setStroke(2, Color.parseColor("#1E3A5F"))
        }
        clipToOutline = true
        setPadding(24, 18, 24, 16)

        // =====================================================================
        // Header Row
        // =====================================================================
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 12)
        }
        val titleCol = LinearLayout(context).apply { orientation = VERTICAL }
        titleCol.addView(TextView(context).apply {
            text = "🎛️  ROWER CALIBRATION & LIVE CURVE TUNER"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
        })
        titleCol.addView(TextView(context).apply {
            text = "Pull live strokes right here to inspect real handle force, clutch slip & timing — Pull-to-Start is paused while open."
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
        })
        headerRow.addView(titleCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 12 })

        val doneBtn = makeActionPill("✓  SAVE & CLOSE", "#059669", "#6EE7B7") {
            stopAndCleanup()
            onClose()
        }
        headerRow.addView(doneBtn)
        addView(headerRow)

        // =====================================================================
        // Widescreen 2-Column Body
        // =====================================================================
        val mainRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.TOP
        }

        // --- LEFT COLUMN: Live Oscilloscope + Slide Bar + 5 Telemetry Tiles ---
        val leftCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }

        leftCol.addView(scopeView, LayoutParams(LayoutParams.MATCH_PARENT, 355).apply { bottomMargin = 12 })

        val statsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statForceVal = addStatTile(statsRow, "PEAK FORCE", "-- N", "#38BDF8")
        statSpanVal = addStatTile(statsRow, "ENGAGED", "-- m", "#4ADE80")
        statSlipVal = addStatTile(statsRow, "CATCH SLIP", "-- cm", "#F59E0B")
        statPeakVal = addStatTile(statsRow, "PEAK POS", "--%", "#FDE047")
        statRfdVal = addStatTile(statsRow, "CATCH RFD", "--", "#A78BFA", isLast = true)
        leftCol.addView(statsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        mainRow.addView(leftCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.24f).apply { marginEnd = 18 })

        // --- RIGHT COLUMN: 3 Tuning Cards ---
        val rightCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }

        // Card 1: 5-Stroke Full-Range Calibration
        val calCard = makeCard("#0F1E36", "#38BDF8")
        calCard.addView(TextView(context).apply {
            text = "🎯  5-STROKE FULL-RANGE CALIBRATION"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
        })
        calStatusText = TextView(context).apply {
            text = ""
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 5, 0, 8)
        }
        calCard.addView(calStatusText)

        val calBtnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        calActionBtn = makeActionPill("▶  CALIBRATE (5 STROKES)", "#0284C7", "#7DD3FC") {
            toggleGuidedCalibration()
        }
        calBtnRow.addView(calActionBtn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 })

        val calResetBtn = makeSmallPill("RESET", "#1E293B", "#94A3B8") {
            capturingCalibration = false
            capturedSamples.clear()
            prefs.clearSlideCalibration()
            applyPrefsToEngine()
            refreshControlLabels()
        }
        calBtnRow.addView(calResetBtn)
        calCard.addView(calBtnRow)
        rightCol.addView(calCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 })

        // Card 2: Force Curve Tuners
        val curveCard = makeCard("#0F1E36", "#1E3A5F")
        curveCard.addView(TextView(context).apply {
            text = "⚙️  FORCE CURVE TUNING"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE047"))
            setPadding(0, 0, 0, 8)
        })

        // Row A: Clutch Engage Threshold (N)
        val threshRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8)
        }
        threshRow.addView(TextView(context).apply {
            text = "Clutch Engage Threshold\n(trims 0 N freewheel slip)"
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        threshRow.addView(makeSmallPill("−", "#1E293B", "#FFFFFF") { nudgeThreshold(-5f) }, wrapEnd(6))
        threshValText = TextView(context).apply {
            text = "10 N"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#4ADE80"))
            gravity = Gravity.CENTER
            minWidth = 68
        }
        threshRow.addView(threshValText, wrapEnd(6))
        threshRow.addView(makeSmallPill("+", "#1E293B", "#FFFFFF") { nudgeThreshold(+5f) })
        curveCard.addView(threshRow)

        // Row B: Ideal Peak Position %
        val peakRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8)
        }
        peakRow.addView(TextView(context).apply {
            text = "Ideal Peak Target\n(dashed gold reference)"
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        peakRow.addView(makeSmallPill("−", "#1E293B", "#FFFFFF") { nudgeTargetPeak(-2) }, wrapEnd(6))
        peakTargetValText = TextView(context).apply {
            text = "38%"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#FDE047"))
            gravity = Gravity.CENTER
            minWidth = 68
        }
        peakRow.addView(peakTargetValText, wrapEnd(6))
        peakRow.addView(makeSmallPill("+", "#1E293B", "#FFFFFF") { nudgeTargetPeak(+2) })
        curveCard.addView(peakRow)

        // Row C: Graph Scale Mode (Engaged 0-100% vs Calibrated Full Slide)
        val scaleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scaleRow.addView(TextView(context).apply {
            text = "Graph Scale Mode\n(Full Slide shows short pulls)"
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 })
        scaleToggleBtn = makeSmallPill("ENGAGED 0–100%", "#16324A", "#7DD3FC") {
            toggleScaleMode()
        }
        scaleRow.addView(scaleToggleBtn)
        curveCard.addView(scaleRow)
        rightCol.addView(curveCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 })

        // Card 3: Bluetooth Earbuds Audio Sync Tuner
        val btCard = makeCard("#0F1E36", "#1E3A5F")
        btCard.addView(TextView(context).apply {
            text = "🎧  BLUETOOTH AUDIO SYNC (RIVER DRUM)"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#5EEAD4"))
        })
        btStatusText = TextView(context).apply {
            text = ""
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 4, 0, 8)
        }
        btCard.addView(btStatusText)

        val btCtrlRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8)
        }
        btCtrlRow.addView(makeSmallPill("−20", "#1E293B", "#FFFFFF") { nudgeBtSync(-20) }, wrapEnd(6))
        btOffsetValText = TextView(context).apply {
            text = "AUTO (220ms)"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#7DD3FC"))
            gravity = Gravity.CENTER
        }
        btCtrlRow.addView(btOffsetValText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 6 })
        btCtrlRow.addView(makeSmallPill("+20", "#1E293B", "#FFFFFF") { nudgeBtSync(+20) }, wrapEnd(6))
        btCtrlRow.addView(makeSmallPill("AUTO", "#16324A", "#5EEAD4") {
            prefs.setAudioSyncOverrideMs(-1)
            onCalibrationChanged()
            refreshControlLabels()
        })
        btCard.addView(btCtrlRow)

        val testRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val testBeatBtn = makeActionPill("🥁  TEST DRUM + FLASH SYNC", "#0F766E", "#5EEAD4") {
            fireSyncTestBeat()
        }
        testRow.addView(testBeatBtn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 10 })

        btPulseDot = TextView(context).apply {
            text = "FLASH"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#64748B"))
            gravity = Gravity.CENTER
            setPadding(12, 10, 12, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#141E30"))
                cornerRadius = 12f
                setStroke(2, Color.parseColor("#334155"))
            }
        }
        testRow.addView(btPulseDot)
        btCard.addView(testRow)
        rightCol.addView(btCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        mainRow.addView(rightCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.86f))
        addView(mainRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Wire stroke completion hook & start live loop
        detectAudioOutput()
        refreshControlLabels()
        iqEngine.onStrokeCompleted = { sample ->
            uiHandler.post { handleStrokeSample(sample) }
        }
        testAudio.start()
        running = true
        uiHandler.post(refreshTick)
    }

    fun stopAndCleanup() {
        running = false
        uiHandler.removeCallbacksAndMessages(null)
        iqEngine.onStrokeCompleted = null
        testAudio.release()
    }

    private fun detectAudioOutput() {
        var btFound = false
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null) {
                for (dev in am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                    if (dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        dev.type == AudioDeviceInfo.TYPE_HEARING_AID
                    ) {
                        btFound = true
                        break
                    }
                }
                @Suppress("DEPRECATION")
                if (!btFound && am.isBluetoothA2dpOn) btFound = true
            }
        } catch (_: Throwable) {
        }
        btAudioConnected = btFound
        testAudio.earbudTone = btFound || prefs.getAudioSyncOverrideMs() >= 100
    }

    private fun toggleGuidedCalibration() {
        if (capturingCalibration) {
            capturingCalibration = false
            capturedSamples.clear()
        } else {
            capturingCalibration = true
            capturedSamples.clear()
        }
        refreshControlLabels()
    }

    private fun handleStrokeSample(sample: StrokeIqEngine.StrokeCalSample) {
        if (!capturingCalibration) return
        if (!sample.catchPosM.isFinite() || !sample.finishPosM.isFinite()) return
        if (sample.engagedSpanM < 0.30f || sample.peakForceN < 60f) return

        capturedSamples.add(sample)
        if (capturedSamples.size >= 5) {
            val avgCatch = capturedSamples.map { it.catchPosM }.average().toFloat()
            val avgFinish = capturedSamples.map { it.finishPosM }.average().toFloat()
            val avgSpan = capturedSamples.map { it.engagedSpanM }.average().toFloat()
            val avgSlip = capturedSamples.map { it.catchSlipCm }.average().toFloat()
            prefs.saveSlideCalibration(avgCatch, avgFinish, avgSpan, avgSlip)
            capturingCalibration = false
            capturedSamples.clear()
            applyPrefsToEngine()
        }
        refreshControlLabels()
    }

    private fun nudgeThreshold(deltaN: Float) {
        val next = (prefs.getForceEngageThresholdN() + deltaN).coerceIn(5f, 40f)
        prefs.setForceEngageThresholdN(next)
        applyPrefsToEngine()
        refreshControlLabels()
    }

    private fun nudgeTargetPeak(deltaPct: Int) {
        val next = (prefs.getTargetPeakPct() + deltaPct).coerceIn(28, 50)
        prefs.setTargetPeakPct(next)
        applyPrefsToEngine()
        refreshControlLabels()
        scopeView.invalidate()
    }

    private fun toggleScaleMode() {
        val cur = prefs.getUseCalibratedFullSlide()
        if (!cur && !prefs.hasSlideCalibration()) {
            calStatusText.text = "Run 5-Stroke Calibration above first so RowDeck knows your full slide span!"
            calStatusText.setTextColor(Color.parseColor("#FACC15"))
            return
        }
        prefs.setUseCalibratedFullSlide(!cur)
        applyPrefsToEngine()
        refreshControlLabels()
        scopeView.invalidate()
    }

    private fun nudgeBtSync(deltaMs: Int) {
        val curOverride = prefs.getAudioSyncOverrideMs()
        val base = if (curOverride >= 0) curOverride else if (btAudioConnected) 220 else 45
        val next = (base + deltaMs).coerceIn(0, 360)
        prefs.setAudioSyncOverrideMs(next)
        detectAudioOutput()
        onCalibrationChanged()
        refreshControlLabels()
    }

    private fun fireSyncTestBeat() {
        detectAudioOutput()
        val overrideMs = prefs.getAudioSyncOverrideMs()
        val leadMs = if (overrideMs >= 0) overrideMs else if (btAudioConnected) 220 else 45
        testAudio.play(RiverDrumAudioEngine.DrumSfx.BEAT_STEADY)
        // Flash visual indicator exactly `leadMs` later: when sound and flash coincide, BT sync is dead-on!
        uiHandler.postDelayed({
            if (!running) return@postDelayed
            btPulseDot.text = "★ HIT!"
            btPulseDot.setTextColor(Color.parseColor("#0B192C"))
            (btPulseDot.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#FDE047"))
                setStroke(2, Color.WHITE)
            }
            uiHandler.postDelayed({
                if (!running) return@postDelayed
                btPulseDot.text = "FLASH"
                btPulseDot.setTextColor(Color.parseColor("#64748B"))
                (btPulseDot.background as? GradientDrawable)?.apply {
                    setColor(Color.parseColor("#141E30"))
                    setStroke(2, Color.parseColor("#334155"))
                }
            }, 170L)
        }, leadMs.toLong())
    }

    private fun applyPrefsToEngine() {
        iqEngine.forceEngageThresholdN = prefs.getForceEngageThresholdN()
        iqEngine.targetPeakPct = prefs.getTargetPeakPct()
        iqEngine.useCalibratedFullSlide = prefs.getUseCalibratedFullSlide()
        iqEngine.calibratedCatchPosM = prefs.getCalibratedCatchM()
        iqEngine.calibratedFinishPosM = prefs.getCalibratedFinishM()
        iqEngine.calibratedEngagedSpanM = prefs.getCalibratedEngagedSpanM()
        onCalibrationChanged()
    }

    private fun refreshControlLabels() {
        if (capturingCalibration) {
            calStatusText.text = "Pull 5 steady full strokes (after brake warm-up): captured ${capturedSamples.size} / 5..."
            calStatusText.setTextColor(Color.parseColor("#FDE047"))
            calActionBtn.text = "●  CAPTURING ${capturedSamples.size} / 5... (TAP CANCEL)"
            (calActionBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#B45309"))
                setStroke(2, Color.parseColor("#FDE047"))
            }
        } else if (prefs.hasSlideCalibration()) {
            val cM = prefs.getCalibratedCatchM()
            val fM = prefs.getCalibratedFinishM()
            val spanM = prefs.getCalibratedEngagedSpanM()
            val slipCm = prefs.getCalibratedSlipCm()
            calStatusText.text = "✅ Calibrated: %.2fm → %.2fm (%.2fm engaged • %.0fcm slip)".format(cM, fM, spanM, slipCm)
            calStatusText.setTextColor(Color.parseColor("#4ADE80"))
            calActionBtn.text = "🎯  RE-CALIBRATE (5 STROKES)"
            (calActionBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#0284C7"))
                setStroke(2, Color.parseColor("#7DD3FC"))
            }
        } else {
            calStatusText.text = "Warm up 5+ strokes so the magnetic brake settles, then tap Calibrate and pull 5 full strokes."
            calStatusText.setTextColor(Color.parseColor("#CBD5E1"))
            calActionBtn.text = "▶  CALIBRATE (5 STROKES)"
            (calActionBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#0284C7"))
                setStroke(2, Color.parseColor("#7DD3FC"))
            }
        }

        threshValText.text = "${prefs.getForceEngageThresholdN().roundToInt()} N"
        peakTargetValText.text = "${prefs.getTargetPeakPct()}%"

        val fullSlide = prefs.getUseCalibratedFullSlide() && prefs.hasSlideCalibration()
        scaleToggleBtn.text = if (fullSlide) "CALIBRATED FULL SLIDE" else "ENGAGED 0–100%"
        (scaleToggleBtn.background as? GradientDrawable)?.apply {
            setColor(Color.parseColor(if (fullSlide) "#0F766E" else "#16324A"))
            setStroke(2, Color.parseColor(if (fullSlide) "#5EEAD4" else "#38BDF8"))
        }

        detectAudioOutput()
        btStatusText.text = if (btAudioConnected) {
            "🎧 Bluetooth earbuds detected — match the drumbeat to the yellow FLASH!"
        } else {
            "🔊 Console speakers active — tap Test Drum + Flash to verify timing."
        }
        val ov = prefs.getAudioSyncOverrideMs()
        btOffsetValText.text = if (ov < 0) {
            val autoMs = if (btAudioConnected) 220 else 45
            "AUTO (${autoMs}ms)"
        } else {
            "${ov} ms lead"
        }
    }

    private fun refreshLiveReadouts() {
        val iq = iqEngine.latestStrokeIq
        val liveF = iqEngine.latestRawForceN.roundToInt()
        val pkF = iqEngine.latestPeakForceN.roundToInt()
        statForceVal.text = if (liveF >= 15) "$liveF N" else if (pkF > 0) "$pkF N" else "-- N"
        val spanM = iqEngine.latestEngagedSpanM
        statSpanVal.text = if (spanM >= 0.05f) "%.2f m".format(spanM) else "-- m"
        val slip = iqEngine.latestCatchSlipCm
        statSlipVal.text = if (slip >= 1f) "%.0f cm".format(slip) else "-- cm"
        statPeakVal.text = if (iq.peakForcePosPct > 0) "${iq.peakForcePosPct}%" else "--%"
        statRfdVal.text = if (iq.catchRfdScore > 0) "${iq.catchRfdScore}" else "--"
    }

    // =========================================================================
    // Helper View Builders
    // =========================================================================

    private fun makeCard(bgHex: String, strokeHex: String): LinearLayout =
        LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(16, 12, 16, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 14f
                setStroke(1, Color.parseColor(strokeHex))
            }
        }

    private fun makeActionPill(label: String, bgHex: String, strokeHex: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(18, 11, 18, 11)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 12f
                setStroke(2, Color.parseColor(strokeHex))
            }
            setOnClickListener { onClick() }
        }

    private fun makeSmallPill(label: String, bgHex: String, textHex: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(textHex))
            gravity = Gravity.CENTER
            setPadding(14, 8, 14, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 10f
                setStroke(1, Color.parseColor("#475569"))
            }
            setOnClickListener { onClick() }
        }

    private fun addStatTile(parent: LinearLayout, label: String, initVal: String, colorHex: String, isLast: Boolean = false): TextView {
        val box = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(8, 10, 8, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1E36"))
                cornerRadius = 12f
                setStroke(1, Color.parseColor("#1E3A5F"))
            }
        }
        box.addView(TextView(context).apply {
            text = label
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
        })
        val valueTv = TextView(context).apply {
            text = initVal
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor(colorHex))
            setPadding(0, 3, 0, 0)
        }
        box.addView(valueTv)
        parent.addView(box, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            if (!isLast) marginEnd = 8
        })
        return valueTv
    }

    private fun wrapEnd(marginEndPx: Int): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = marginEndPx }

    // =========================================================================
    // Live 30 FPS Force-Curve Oscilloscope + Clutch-Slip Slide Bar Canvas
    // =========================================================================

    private inner class LiveCalibrationScopeView(context: Context) : View(context) {

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(55, 148, 163, 184)
            strokeWidth = 1.2f
        }
        private val idealPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(190, 253, 224, 71)
            strokeWidth = 2.6f
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        }
        private val avgCurvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(150, 251, 146, 60)
            strokeWidth = 2.8f
        }
        private val liveCurvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#38BDF8")
            strokeWidth = 4.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val curvePath = Path()
        private val fillPath = Path()
        private val bgRect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 20f || h <= 20f) return

            bgRect.set(0f, 0f, w, h)
            bgPaint.color = Color.parseColor("#081426")
            canvas.drawRoundRect(bgRect, 16f, 16f, bgPaint)

            // Upper chart bounds (Force Curve)
            val left = 26f
            val right = w - 26f
            val top = 34f
            val bottom = h - 98f
            val cw = right - left
            val ch = (bottom - top).coerceAtLeast(60f)

            // Legend header
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = 13f
            textPaint.color = Color.parseColor("#38BDF8")
            canvas.drawText("■ LIVE STROKE", left, 22f, textPaint)
            textPaint.color = Color.parseColor("#FB923C")
            canvas.drawText("■ SESSION AVG", left + 132f, 22f, textPaint)
            textPaint.color = Color.parseColor("#FDE047")
            canvas.drawText("--- IDEAL (${iqEngine.targetPeakPct}%)", left + 270f, 22f, textPaint)

            val scaleLabel = if (iqEngine.useCalibratedFullSlide && prefs.hasSlideCalibration()) "FULL SLIDE SCALE" else "ENGAGED 0–100%"
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = Color.parseColor("#5EEAD4")
            canvas.drawText(scaleLabel, right, 22f, textPaint)

            // Subtle reference grid (25%, 50%, 75%)
            for (frac in floatArrayOf(0.25f, 0.50f, 0.75f)) {
                val gx = left + cw * frac
                canvas.drawLine(gx, top, gx, bottom, gridPaint)
            }
            canvas.drawLine(left, bottom, right, bottom, gridPaint)

            // 1) Dashed Gold Ideal Curve
            val ideal = StrokeIqEngine.buildIdealCurve(iqEngine.targetPeakPct)
            drawCurve(canvas, ideal, left, top, cw, ch, idealPaint, fill = false)

            val iq = iqEngine.latestStrokeIq
            val hasData = iq.strokeSamplesCount > 0 && iq.forceCurve.any { it > 0.05f }

            if (hasData) {
                // 2) Session Average Curve (amber)
                if (iq.strokeSamplesCount >= 2) {
                    drawCurve(canvas, iq.avgForceCurve, left, top, cw, ch, avgCurvePaint, fill = false)
                }
                // 3) Live Last Stroke Curve (cyan + soft gradient fill)
                fillPaint.shader = LinearGradient(
                    0f, top, 0f, bottom,
                    Color.argb(95, 56, 189, 248),
                    Color.argb(10, 56, 189, 248),
                    Shader.TileMode.CLAMP
                )
                drawCurve(canvas, iq.forceCurve, left, top, cw, ch, liveCurvePaint, fill = true)
                fillPaint.shader = null

                // Highlight Peak Dot
                var peakBin = 0
                for (b in 1 until iq.forceCurve.size) {
                    if (iq.forceCurve[b] > iq.forceCurve[peakBin]) peakBin = b
                }
                val px = left + (peakBin.toFloat() / (iq.forceCurve.size - 1)) * cw
                val py = bottom - iq.forceCurve[peakBin].coerceIn(0f, 1f) * ch
                dotPaint.color = Color.parseColor("#FDE047")
                canvas.drawCircle(px, py, 7f, dotPaint)
                textPaint.textAlign = Paint.Align.CENTER
                textPaint.textSize = 13f
                textPaint.color = Color.parseColor("#FDE047")
                canvas.drawText("PEAK ${iq.peakForcePosPct}%", px.coerceIn(left + 44f, right - 44f), max(top + 16f, py - 12f), textPaint)
            } else {
                textPaint.textAlign = Paint.Align.CENTER
                textPaint.textSize = 17f
                textPaint.color = Color.parseColor("#64748B")
                canvas.drawText("Pull the handle to inspect your live clutch-engaged force curve", w * 0.5f, top + ch * 0.52f, textPaint)
            }

            // Axis labels
            textPaint.textSize = 12f
            textPaint.color = Color.parseColor("#94A3B8")
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText("CATCH (CLUTCH LOCK)", left, bottom + 17f, textPaint)
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("50%", left + cw * 0.5f, bottom + 17f, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("FINISH", right, bottom + 17f, textPaint)

            // =================================================================
            // Bottom Live Handle Slide & Clutch-Slip Visualizer (0.35m -> 1.70m)
            // =================================================================
            val barTop = bottom + 38f
            val barH = 22f
            val barRect = RectF(left, barTop, right, barTop + barH)
            bgPaint.color = Color.parseColor("#14233C")
            canvas.drawRoundRect(barRect, 11f, 11f, bgPaint)

            val minSlideM = 0.35f
            val maxSlideM = 1.70f
            fun mapM(m: Float): Float = left + ((m - minSlideM) / (maxSlideM - minSlideM)).coerceIn(0f, 1f) * cw

            // Calibrated full stroke bracket markers (subtle white ticks)
            if (prefs.hasSlideCalibration()) {
                val calX0 = mapM(prefs.getCalibratedCatchM())
                val calX1 = mapM(prefs.getCalibratedFinishM())
                gridPaint.color = Color.argb(150, 226, 232, 240)
                gridPaint.strokeWidth = 2.5f
                canvas.drawLine(calX0, barTop - 5f, calX0, barTop + barH + 5f, gridPaint)
                canvas.drawLine(calX1, barTop - 5f, calX1, barTop + barH + 5f, gridPaint)
                gridPaint.color = Color.argb(55, 148, 163, 184)
                gridPaint.strokeWidth = 1.2f
            }

            // Orange Catch-Slip band (catch -> engage) + Green True-Engaged band (engage -> release)
            val dCatch = iqEngine.latestDriveCatchM
            val dEngStart = iqEngine.latestEngageStartM
            val dEngEnd = iqEngine.latestEngageEndM
            if (dCatch.isFinite() && dEngStart.isFinite()) {
                val x0 = min(mapM(dCatch), mapM(dEngStart))
                val x1 = max(mapM(dCatch), mapM(dEngStart))
                bgPaint.color = Color.argb(200, 245, 158, 11)
                canvas.drawRoundRect(RectF(x0, barTop + 3f, x1, barTop + barH - 3f), 6f, 6f, bgPaint)
            }
            if (dEngStart.isFinite() && dEngEnd.isFinite()) {
                val x0 = min(mapM(dEngStart), mapM(dEngEnd))
                val x1 = max(mapM(dEngStart), mapM(dEngEnd))
                bgPaint.color = Color.argb(225, 34, 197, 94)
                canvas.drawRoundRect(RectF(x0, barTop + 2f, x1, barTop + barH - 2f), 8f, 8f, bgPaint)
            }

            // Live 60 Hz Handle Position Indicator
            val rawM = iqEngine.latestRawPosM
            if (rawM.isFinite()) {
                val hx = mapM(rawM)
                val engagedNow = iqEngine.latestRawForceN >= iqEngine.forceEngageThresholdN
                dotPaint.color = if (engagedNow) Color.parseColor("#4ADE80") else Color.WHITE
                canvas.drawCircle(hx, barTop + barH * 0.5f, 10f, dotPaint)
                dotPaint.color = Color.parseColor("#0B192C")
                canvas.drawCircle(hx, barTop + barH * 0.5f, 4f, dotPaint)
            }

            // Slide bar legend underneath
            val legY = barTop + barH + 20f
            textPaint.textSize = 11.5f
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = Color.parseColor("#F59E0B")
            canvas.drawText("■ ORANGE = Clutch Freewheel Slip (0 N)", left, legY, textPaint)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.parseColor("#4ADE80")
            canvas.drawText("■ GREEN = True Engaged Drive", left + cw * 0.56f, legY, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = Color.WHITE
            val posLabel = if (rawM.isFinite()) "Handle: %.2f m".format(rawM) else "Handle: -- m"
            canvas.drawText(posLabel, right, legY, textPaint)
        }

        private fun drawCurve(
            canvas: Canvas,
            pts: FloatArray,
            left: Float,
            top: Float,
            cw: Float,
            ch: Float,
            strokePaint: Paint,
            fill: Boolean
        ) {
            if (pts.size < 2) return
            val bottom = top + ch
            curvePath.reset()
            for (i in pts.indices) {
                val x = left + (i.toFloat() / (pts.size - 1)) * cw
                val y = bottom - pts[i].coerceIn(0f, 1f) * ch
                if (i == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
            }
            if (fill) {
                fillPath.set(curvePath)
                fillPath.lineTo(left + cw, bottom)
                fillPath.lineTo(left, bottom)
                fillPath.close()
                canvas.drawPath(fillPath, fillPaint)
            }
            canvas.drawPath(curvePath, strokePaint)
        }
    }
}
