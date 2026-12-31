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
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.jimyvon.rowdeck.engine.StrokeIqEngine
import com.jimyvon.rowdeck.model.HrAnalyticsState
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.model.StrokeIqLiveState
import com.jimyvon.rowdeck.telemetry.LiveTelemetryBus
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Dedicated full-screen interactive Rowing Techniques & Form Lab view ("Stroke Coach").
 *
 * Features:
 *  - Large, high-contrast Coaching Banner readable from 4 ft away (1-tap BIG TIPS toggle)
 *  - 5 Guided Training Drills (Free Coach, Catch Connect, Haystack, 1:2 Rhythm, Legs-First)
 *  - Giant Force-Curve Arena with shaded green target corridor, phase bands (CATCH/LEGS/CORE/ARMS),
 *    last 3 ghost stroke curves, and live drive cursor
 *  - Animated 1:2 Drive-to-Recovery Rhythm Glide Pacer synced to live handle position
 *  - Clean-stroke streak counter, drill progress target, and optional gentle harmonic chimes
 *  - Glanceable bottom biomechanics & HR efficiency readout strip
 */
class StrokeCoachView(context: Context) : LinearLayout(context) {

    enum class CoachDrill(
        val id: String,
        val pillLabel: String,
        val title: String,
        val targetCount: Int,
        val introTip: String
    ) {
        FREE(
            id = "free",
            pillLabel = "🎯 Free Coach",
            title = "Free Form Coach",
            targetCount = 0,
            introTip = "Row naturally for 3+ strokes. Aim for one smooth cyan hill inside the green haystack corridor."
        ),
        CATCH(
            id = "catch",
            pillLabel = "🪝 Catch Connect",
            title = "Drill: Catch Connection",
            targetCount = 20,
            introTip = "Lock your lats and push through your heels the instant you reverse at the catch (Target: RFD 760+)."
        ),
        HAYSTACK(
            id = "haystack",
            pillLabel = "⛰️ Haystack",
            title = "Drill: Smooth Haystack",
            targetCount = 20,
            introTip = "Keep your curve inside the shaded green corridor with no mid-drive dip (Target: Precision 800+)."
        ),
        RHYTHM(
            id = "rhythm",
            pillLabel = "⏱ 1:2 Rhythm",
            title = "Drill: 1:2 Rhythm Glide",
            targetCount = 20,
            introTip = "Match the pacer orb below: quick leg drive, then a calm controlled recovery twice as long (D:R 1:1.8–1:2.4)."
        ),
        LEGS_FIRST(
            id = "legs",
            pillLabel = "🦵 Legs-First",
            title = "Drill: Legs-First Power",
            targetCount = 20,
            introTip = "Build peak force early in the drive (32%–50%) with your legs, then finish light without over-leaning back."
        )
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var showBigTips: Boolean = prefs.getBoolean(KEY_BIG_TIPS, true)
    private var chimeEnabled: Boolean = prefs.getBoolean(KEY_CHIME, true)
    private var activeDrill: CoachDrill = CoachDrill.FREE

    // Drill & streak state
    private var lastProcessedStrokeCount = -1
    private var cleanStreak = 0
    private var bestStreak = 0
    private var drillHits = 0
    private var drillCompletedBannerUntilMs = 0L

    // Smart anti-flicker coaching hold (~4 strokes unless fixed)
    private var heldHeadline = "READY TO COACH"
    private var heldBody = CoachDrill.FREE.introTip
    private var heldColorHex = "#38BDF8"
    private var strokesSinceCueChange = 99
    private var consecutiveCleanSinceFlaw = 0

    // Ghost stroke history (last 3 completed normalized curves)
    private val ghostCurves = ArrayDeque<FloatArray>(4)

    // UI references
    private val drillButtons = LinkedHashMap<CoachDrill, TextView>()
    private val bigTipsBtn: TextView
    private val chimeBtn: TextView
    private val bannerBox: LinearLayout
    private val bannerHeadline: TextView
    private val bannerBody: TextView
    private val canvasView: CoachArenaCanvas
    private val tilePrec: TextView
    private val tileRfd: TextView
    private val tilePeak: TextView
    private val tileDr: TextView
    private val tileLen: TextView
    private val tileHrLabel: TextView
    private val tileHrVal: TextView

    // Pre-synthesized gentle PCM bell chimes (zero asset bloat)
    private val cleanChimePcm: ShortArray = synthesizeChime(freq1 = 659.25, freq2 = 987.77, durationMs = 110)
    private val completeChimePcm: ShortArray = synthesizeChime(freq1 = 523.25, freq2 = 1046.50, durationMs = 240)
    @Volatile private var audioReleased = false

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor("#071120"))
        setPadding(12, 8, 12, 8)

        // 1) Top Drill & Toggle Control Bar
        val controlBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8)
        }
        for (drill in CoachDrill.values()) {
            val btn = makePill(drill.pillLabel, Color.parseColor("#1E293B"), Color.parseColor("#CBD5E1")) {
                selectDrill(drill)
            }
            drillButtons[drill] = btn
            controlBar.addView(btn, wrapEnd(6))
        }
        // Spacer
        controlBar.addView(View(context), LayoutParams(0, 1, 1f))

        bigTipsBtn = makePill("", Color.parseColor("#0284C7"), Color.WHITE) {
            showBigTips = !showBigTips
            prefs.edit().putBoolean(KEY_BIG_TIPS, showBigTips).apply()
            refreshToggleButtons()
        }
        controlBar.addView(bigTipsBtn, wrapEnd(6))

        chimeBtn = makePill("", Color.parseColor("#0F766E"), Color.WHITE) {
            chimeEnabled = !chimeEnabled
            prefs.edit().putBoolean(KEY_CHIME, chimeEnabled).apply()
            refreshToggleButtons()
            if (chimeEnabled) playChime(cleanChimePcm)
        }
        controlBar.addView(chimeBtn, wrapEnd(6))

        val resetBtn = makePill("↺ RESET", Color.parseColor("#334155"), Color.WHITE) {
            resetDrillProgress()
        }
        controlBar.addView(resetBtn)
        addView(controlBar)

        // 2) Big, High-Contrast Coaching Banner (collapsible via BIG TIPS toggle)
        bannerBox = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(20, 10, 20, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F2038"))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
        }
        bannerHeadline = TextView(context).apply {
            text = heldHeadline
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }
        bannerBody = TextView(context).apply {
            text = heldBody
            textSize = 15.5f
            setTextColor(Color.parseColor("#F1F5F9"))
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 0)
        }
        bannerBox.addView(bannerHeadline)
        bannerBox.addView(bannerBody)
        addView(bannerBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = 8
        })

        // 3) Giant Interactive Force Curve + 1:2 Rhythm Glide Canvas
        canvasView = CoachArenaCanvas(context)
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
            bottomMargin = 8
        })

        // 4) Bottom Glanceable Biomechanics & HR Strip
        val tileRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        tilePrec = addTile(tileRow, "PRECISION", "--", "#38BDF8")
        tileRfd = addTile(tileRow, "CATCH RFD", "--", "#4ADE80")
        tilePeak = addTile(tileRow, "PEAK POS", "--", "#FDE047")
        tileDr = addTile(tileRow, "D:R RHYTHM", "--", "#F59E0B")
        tileLen = addTile(tileRow, "STROKE LEN", "--", "#E2E8F0")
        val hrPair = addTileWithLabel(tileRow, "CONSISTENCY", "--", "#A855F7")
        tileHrLabel = hrPair.first
        tileHrVal = hrPair.second
        addView(tileRow)

        refreshDrillButtons()
        refreshToggleButtons()
    }

    fun selectDrill(drill: CoachDrill) {
        activeDrill = drill
        resetDrillProgress()
        refreshDrillButtons()
    }

    fun resetDrillProgress() {
        cleanStreak = 0
        drillHits = 0
        drillCompletedBannerUntilMs = 0L
        strokesSinceCueChange = 99
        consecutiveCleanSinceFlaw = 0
        ghostCurves.clear()
        heldHeadline = activeDrill.title.uppercase()
        heldBody = activeDrill.introTip
        heldColorHex = "#38BDF8"
        renderBanner()
        canvasView.invalidate()
    }

    fun updateState(metrics: RowingMetrics, iq: StrokeIqLiveState, hr: HrAnalyticsState) {
        // Detect new analyzed stroke
        if (iq.strokeSamplesCount > 0 && iq.strokeSamplesCount != lastProcessedStrokeCount) {
            if (lastProcessedStrokeCount >= 0 && iq.strokeSamplesCount > lastProcessedStrokeCount) {
                onNewStrokeAnalyzed(metrics, iq, hr)
            } else if (iq.strokeSamplesCount < lastProcessedStrokeCount) {
                // Session reset
                ghostCurves.clear()
                cleanStreak = 0
                drillHits = 0
            }
            lastProcessedStrokeCount = iq.strokeSamplesCount
        }

        // Update glanceable bottom tiles
        tilePrec.text = if (iq.precisionScore > 0) "${iq.precisionScore}" else "--"
        tilePrec.setTextColor(
            when {
                iq.precisionScore >= 820 -> Color.parseColor("#4ADE80")
                iq.precisionScore >= 680 -> Color.parseColor("#38BDF8")
                iq.precisionScore > 0 -> Color.parseColor("#FACC15")
                else -> Color.parseColor("#94A3B8")
            }
        )
        tileRfd.text = if (iq.catchRfdScore > 0) "${iq.catchRfdScore}" else "--"
        tilePeak.text = if (iq.peakForcePosPct > 0) "${iq.peakForcePosPct}%" else "--"
        tilePeak.setTextColor(
            when {
                iq.peakForcePosPct in 32..50 -> Color.parseColor("#4ADE80")
                iq.peakForcePosPct > 54 -> Color.parseColor("#FACC15")
                iq.peakForcePosPct > 0 -> Color.parseColor("#38BDF8")
                else -> Color.parseColor("#94A3B8")
            }
        )
        tileDr.text = if (metrics.driveRecoveryRatio > 0.0) "1:%.1f".format(metrics.driveRecoveryRatio) else "--"
        tileDr.setTextColor(
            when {
                metrics.driveRecoveryRatio in 1.75..2.45 -> Color.parseColor("#4ADE80")
                metrics.driveRecoveryRatio in 0.2..1.52 -> Color.parseColor("#FB923C")
                metrics.driveRecoveryRatio > 0.0 -> Color.parseColor("#38BDF8")
                else -> Color.parseColor("#94A3B8")
            }
        )
        tileLen.text = if (metrics.strokeLengthM > 0.0) "%.2f m".format(metrics.strokeLengthM) else "--"

        if (hr.connected && hr.bpm > 0) {
            tileHrLabel.text = "♥ HR • ${hr.zoneLabel} (${hr.pctMaxHr}%)"
            val wpb = if (hr.wattsPerBeat > 0.05) " • %.2f W/b".format(hr.wattsPerBeat) else ""
            tileHrVal.text = "${hr.bpm}$wpb"
            try {
                tileHrVal.setTextColor(Color.parseColor(hr.zoneColorHex))
            } catch (_: Throwable) {
            }
        } else {
            tileHrLabel.text = "CONSISTENCY"
            tileHrVal.text = if (iq.consistencyScore > 0) "${iq.consistencyScore}" else "--"
            tileHrVal.setTextColor(Color.parseColor("#A855F7"))
        }

        // Feed giant canvas at ~30 fps for silky handle glide + target rhythm pacer
        canvasView.updateFrame(
            metrics = metrics,
            iq = iq,
            ghosts = ghostCurves.toList(),
            drill = activeDrill,
            streak = cleanStreak,
            bestStreak = bestStreak,
            drillHits = drillHits,
            drillCompleteFlash = System.currentTimeMillis() < drillCompletedBannerUntilMs
        )
    }

    private fun onNewStrokeAnalyzed(metrics: RowingMetrics, iq: StrokeIqLiveState, hr: HrAnalyticsState) {
        // Save curve into rolling 3-stroke ghost trail
        if (iq.forceCurve.any { it > 0.05f }) {
            if (ghostCurves.size >= 3) ghostCurves.removeFirst()
            ghostCurves.addLast(iq.forceCurve.copyOf())
        }

        // Evaluate whether this stroke met the active drill's clean target
        val isCleanTarget = when (activeDrill) {
            CoachDrill.FREE -> iq.precisionScore >= 780 && iq.peakForcePosPct in 30..53
            CoachDrill.CATCH -> iq.catchRfdScore >= 760
            CoachDrill.HAYSTACK -> iq.precisionScore >= 800
            CoachDrill.RHYTHM -> metrics.driveRecoveryRatio in 1.75..2.45
            CoachDrill.LEGS_FIRST -> iq.peakForcePosPct in 32..50 && iq.precisionScore >= 750
        }

        if (isCleanTarget) {
            cleanStreak++
            if (cleanStreak > bestStreak) bestStreak = cleanStreak
            consecutiveCleanSinceFlaw++
            if (activeDrill.targetCount > 0) {
                val prevHits = drillHits
                drillHits = (drillHits + 1).coerceAtMost(activeDrill.targetCount)
                if (prevHits < activeDrill.targetCount && drillHits >= activeDrill.targetCount) {
                    drillCompletedBannerUntilMs = System.currentTimeMillis() + 6000L
                    if (chimeEnabled) playChime(completeChimePcm)
                } else if (chimeEnabled && (cleanStreak == 1 || cleanStreak % 3 == 0)) {
                    playChime(cleanChimePcm)
                }
            } else if (chimeEnabled && cleanStreak % 5 == 0) {
                playChime(cleanChimePcm)
            }
        } else {
            cleanStreak = 0
            consecutiveCleanSinceFlaw = 0
        }

        // Build detailed coaching cue (smart 4-stroke hold so text never flickers)
        strokesSinceCueChange++
        val (newHead, newBody, newColor, isPraise) = evaluateDetailedCue(metrics, iq, hr, isCleanTarget)
        val shouldSwitch = when {
            strokesSinceCueChange >= 4 -> true
            isPraise && consecutiveCleanSinceFlaw == 2 -> true
            activeDrill.targetCount > 0 && drillHits >= activeDrill.targetCount && System.currentTimeMillis() < drillCompletedBannerUntilMs -> true
            else -> false
        }
        if (shouldSwitch) {
            heldHeadline = newHead
            heldBody = newBody
            heldColorHex = newColor
            strokesSinceCueChange = 0
            renderBanner()
        }
    }

    private data class CueDecision(
        val headline: String,
        val body: String,
        val colorHex: String,
        val isPraise: Boolean
    )

    private fun evaluateDetailedCue(
        metrics: RowingMetrics,
        iq: StrokeIqLiveState,
        hr: HrAnalyticsState,
        isCleanTarget: Boolean
    ): CueDecision {
        if (activeDrill.targetCount > 0 && drillHits >= activeDrill.targetCount) {
            return CueDecision(
                headline = "🏆 DRILL COMPLETE — ${activeDrill.title.uppercase()}!",
                body = "Awesome control! You nailed ${activeDrill.targetCount}/${activeDrill.targetCount} target strokes (Best Streak: $bestStreak). Pick another drill above or keep grooving.",
                colorHex = "#4ADE80",
                isPraise = true
            )
        }

        val dr = metrics.driveRecoveryRatio
        val drStr = if (dr > 0.0) "1:%.1f".format(dr) else "--"
        val lowerCue = iq.liveCue.lowercase()

        // Drill-specific coaching takes priority when a drill is active
        when (activeDrill) {
            CoachDrill.CATCH -> {
                return if (isCleanTarget) {
                    CueDecision(
                        "🪝 CRISP CATCH CONNECTION! (RFD ${iq.catchRfdScore})",
                        "Great front-end lock! Your legs engaged immediately at the catch — keep hanging off your lats as you push away.",
                        "#4ADE80",
                        true
                    )
                } else {
                    CueDecision(
                        "🪝 SOFT CATCH — ENGAGE FASTER (RFD ${iq.catchRfdScore})",
                        "The handle moved before heavy force built. Brace your core and push sharply through your heels the instant your shins reach vertical.",
                        "#FB923C",
                        false
                    )
                }
            }
            CoachDrill.RHYTHM -> {
                return when {
                    isCleanTarget -> CueDecision(
                        "⏱ DIALED 1:2 RHYTHM! (D:R $drStr)",
                        "Smooth, patient recovery! Your hands clear first and the slide glides gently into the catch — keep matching the emerald orb.",
                        "#4ADE80",
                        true
                    )
                    dr in 0.2..1.74 -> CueDecision(
                        "⏱ RUSHING THE SLIDE (D:R $drStr)",
                        "You're coming up the slide too fast. Pause a split-second at the finish, extend arms → rock hips → then glide slowly up the rail.",
                        "#FB923C",
                        false
                    )
                    else -> CueDecision(
                        "⏱ SLIGHTLY LONG RECOVERY (D:R $drStr)",
                        "Nice control on the slide — keep the handle moving continuously around the finish and accelerate smoothly into the next drive.",
                        "#38BDF8",
                        false
                    )
                }
            }
            CoachDrill.LEGS_FIRST -> {
                return when {
                    isCleanTarget -> CueDecision(
                        "🦵 STRONG LEGS-FIRST DRIVE! (PEAK ${iq.peakForcePosPct}%)",
                        "Textbook sequencing! Your legs built peak power right in the 32%–50% sweet spot with a clean, relaxed arm finish.",
                        "#4ADE80",
                        true
                    )
                    iq.peakForcePosPct > 50 -> CueDecision(
                        "⚡ LATE PEAK AT ${iq.peakForcePosPct}% — DRIVE EARLIER WITH LEGS",
                        "You're saving too much force for your back and arms at the end. Keep shoulders in front of hips as you explode off the footplate, and lean back less.",
                        "#FACC15",
                        false
                    )
                    else -> CueDecision(
                        "🦵 HOLD CONNECTION THROUGH MID-DRIVE (PEAK ${iq.peakForcePosPct}%)",
                        "Strong jump off the catch — now blend smoothly into your hip swing so power sustains across the middle of the green corridor.",
                        "#38BDF8",
                        false
                    )
                }
            }
            CoachDrill.HAYSTACK, CoachDrill.FREE -> {
                // Full biomechanical diagnostic ladder
                return when {
                    lowerCue.contains("dip") -> CueDecision(
                        "🔥 MID-DRIVE DIP — BRACE YOUR CORE",
                        "Your curve dipped between legs and body swing. Lock a short plank through your core at the catch so leg power flows directly into your hips.",
                        "#FB923C",
                        false
                    )
                    iq.peakForcePosPct > 54 || lowerCue.contains("heavy finish") -> CueDecision(
                        "⚡ HEAVY FINISH — EASE LAYBACK (PEAK ${iq.peakForcePosPct}%)",
                        "Nice power, but force is peaking late in the stroke. Drive harder with your legs earlier, lean back slightly less, and finish cleanly to your lower ribs.",
                        "#FACC15",
                        false
                    )
                    iq.catchRfdScore in 1..620 || lowerCue.contains("soft catch") -> CueDecision(
                        "🪝 SOFT CATCH — LOCK LATS FIRST (RFD ${iq.catchRfdScore})",
                        "Force climbed slowly at the start of the stroke. Keep your arms straight and lats engaged before pushing through your heels.",
                        "#FB923C",
                        false
                    )
                    dr in 0.2..1.52 -> CueDecision(
                        "⏱ RUSHING THE RECOVERY (D:R $drStr)",
                        "Slow the slide back down toward a 1:2 rhythm (arms away → body over → legs bend). A calmer recovery lets your heart rate recover and sets up a stronger catch.",
                        "#FACC15",
                        false
                    )
                    iq.formFatigueDelta <= -70 -> CueDecision(
                        "🛡️ HOLD FORM UNDER FATIGUE (${iq.formFatigueDelta} PTS)",
                        "Precision slipped slightly as fatigue built. Keep your chest tall, sit up at the catch, and match your opening stroke length.",
                        "#FACC15",
                        false
                    )
                    hr.connected && hr.cardiacDriftPct >= 7.5 -> CueDecision(
                        "♥ CARDIAC DRIFT +${"%.1f".format(hr.cardiacDriftPct)}% — SMOOTH OUT",
                        "Heart rate is climbing relative to watts (${"%.2f".format(hr.wattsPerBeat)} W/bpm). Relax your grip on the recovery and breathe out cleanly at the finish.",
                        "#FB923C",
                        false
                    )
                    isCleanTarget -> CueDecision(
                        "🎯 DIALED STROKE — CLEAN HAYSTACK! (${iq.precisionScore}/1000)",
                        "Right inside the green corridor (Peak ${iq.peakForcePosPct}% • D:R $drStr • Streak $cleanStreak). Repeat this exact feel stroke after stroke!",
                        "#4ADE80",
                        true
                    )
                    else -> CueDecision(
                        "📈 SMOOTH CURVE — DIAL IN CONSISTENCY (${iq.precisionScore}/1000)",
                        "Solid single-peak shape (Peak ${iq.peakForcePosPct}% • RFD ${iq.catchRfdScore}). Hit the exact same catch reach and finish point every stroke to break 820+.",
                        "#38BDF8",
                        false
                    )
                }
            }
        }
    }

    private fun renderBanner() {
        bannerHeadline.text = heldHeadline
        bannerBody.text = heldBody
        val accent = try {
            Color.parseColor(heldColorHex)
        } catch (_: Throwable) {
            Color.parseColor("#38BDF8")
        }
        bannerHeadline.setTextColor(accent)
        (bannerBox.background as? GradientDrawable)?.setStroke(2, accent)
    }

    private fun refreshDrillButtons() {
        for ((drill, btn) in drillButtons) {
            val selected = drill == activeDrill
            (btn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor(if (selected) "#0284C7" else "#1E293B"))
                setStroke(if (selected) 2 else 0, Color.parseColor("#7DD3FC"))
            }
            btn.setTextColor(if (selected) Color.WHITE else Color.parseColor("#CBD5E1"))
        }
    }

    private fun refreshToggleButtons() {
        bannerBox.visibility = if (showBigTips) View.VISIBLE else View.GONE
        bigTipsBtn.text = if (showBigTips) "💬 BIG TIPS ON" else "💬 BIG TIPS OFF"
        (bigTipsBtn.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (showBigTips) "#0284C7" else "#334155")
        )
        chimeBtn.text = if (chimeEnabled) "🔊 CHIME ON" else "🔇 MUTED"
        (chimeBtn.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (chimeEnabled) "#0F766E" else "#334155")
        )
    }

    private fun playChime(pcm: ShortArray) {
        if (audioReleased) return
        Thread({
            try {
                val sampleRate = 22050
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep((pcm.size * 1000L / sampleRate) + 40L)
                track.release()
            } catch (_: Throwable) {
            }
        }, "StrokeCoachChime").apply {
            isDaemon = true
            start()
        }
    }

    fun releaseAudio() {
        audioReleased = true
    }

    private fun synthesizeChime(freq1: Double, freq2: Double, durationMs: Int): ShortArray {
        val sr = 22050
        val samples = (sr * durationMs) / 1000
        val out = ShortArray(samples)
        for (i in 0 until samples) {
            val t = i.toDouble() / sr
            val env = exp(-t * 14.0) * (1.0 - exp(-t * 180.0))
            val wave = 0.65 * sin(2.0 * PI * freq1 * t) + 0.35 * sin(2.0 * PI * freq2 * t)
            out[i] = (wave * env * 11000.0).roundToInt().coerceIn(-32000, 32000).toShort()
        }
        return out
    }

    private fun addTile(parent: LinearLayout, label: String, value: String, colorHex: String): TextView =
        addTileWithLabel(parent, label, value, colorHex).second

    private fun addTileWithLabel(
        parent: LinearLayout,
        label: String,
        value: String,
        colorHex: String
    ): Pair<TextView, TextView> {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(10, 6, 10, 6)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1D33"))
                cornerRadius = 10f
                setStroke(1, Color.parseColor("#1E3A5F"))
            }
        }
        val lbl = TextView(context).apply {
            text = label
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
        }
        val v = TextView(context).apply {
            text = value
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor(colorHex))
        }
        card.addView(lbl)
        card.addView(v)
        parent.addView(card, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 6 })
        return lbl to v
    }

    private fun makePill(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
            gravity = Gravity.CENTER
            setPadding(12, 8, 12, 8)
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = 10f
            }
            setOnClickListener { onClick() }
        }

    private fun wrapEnd(px: Int): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = px }

    /**
     * Giant high-resolution Canvas rendering:
     *  - Top 75%: Force Curve Arena with shaded green ideal corridor, phase zones,
     *             3 trailing ghost strokes, bright current stroke, peak marker & streak badge
     *  - Bottom 25%: Smooth 1:2 Drive-to-Recovery Rhythm Glide Bar synced to live handle position
     */
    private class CoachArenaCanvas(context: Context) : View(context) {

        private var currentCurve: FloatArray = FloatArray(StrokeIqEngine.CURVE_BINS)
        private var ghostCurves: List<FloatArray> = emptyList()
        private var peakPosPct: Int = 0
        private var activeDrill: CoachDrill = CoachDrill.FREE
        private var streak: Int = 0
        private var bestStreak: Int = 0
        private var drillHits: Int = 0
        private var drillCompleteFlash: Boolean = false
        private var liveSpm: Int = 20
        private var liveDrRatio: Double = 0.0
        private var rhythmPhase: Double = 0.0
        private var lastTickMs: Long = System.currentTimeMillis()

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#081526")
            style = Paint.Style.FILL
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E3A5F")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(65, 148, 163, 184)
            strokeWidth = 1.2f
        }
        private val corridorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 16, 185, 129)
            style = Paint.Style.FILL
        }
        private val idealLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 52, 211, 153)
            style = Paint.Style.STROKE
            strokeWidth = 3f
            pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        }
        private val ghostLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val userLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val userFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val peakDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FDE047")
            style = Paint.Style.FILL
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#132642")
            style = Paint.Style.FILL
        }
        private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        private val corridorPath = Path()
        private val idealPath = Path()
        private val curvePath = Path()
        private val fillPath = Path()
        private val rect = RectF()
        private var lastGradH = -1f

        fun updateFrame(
            metrics: RowingMetrics,
            iq: StrokeIqLiveState,
            ghosts: List<FloatArray>,
            drill: CoachDrill,
            streak: Int,
            bestStreak: Int,
            drillHits: Int,
            drillCompleteFlash: Boolean
        ) {
            currentCurve = iq.forceCurve
            ghostCurves = ghosts
            peakPosPct = iq.peakForcePosPct
            activeDrill = drill
            this.streak = streak
            this.bestStreak = bestStreak
            this.drillHits = drillHits
            this.drillCompleteFlash = drillCompleteFlash
            liveSpm = if (metrics.spm in 12..40) metrics.spm else 20
            liveDrRatio = metrics.driveRecoveryRatio

            val now = System.currentTimeMillis()
            val dtSec = ((now - lastTickMs) / 1000.0).coerceIn(0.0, 0.2)
            lastTickMs = now
            val cyclesPerSec = liveSpm / 60.0
            rhythmPhase = (rhythmPhase + dtSec * cyclesPerSec) % 1.0
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 20f || h <= 20f) return

            rect.set(1f, 1f, w - 1f, h - 1f)
            canvas.drawRoundRect(rect, 16f, 16f, bgPaint)
            canvas.drawRoundRect(rect, 16f, 16f, borderPaint)

            val padL = 28f
            val padR = 28f
            val curveTop = 44f
            val rhythmHeight = (h * 0.23f).coerceIn(76f, 128f)
            val curveBottom = (h - rhythmHeight - 16f).coerceAtLeast(curveTop + 80f)
            val plotW = (w - padL - padR).coerceAtLeast(40f)
            val plotH = (curveBottom - curveTop).coerceAtLeast(40f)

            drawPhaseBands(canvas, padL, curveTop, plotW, plotH)
            drawIdealCorridor(canvas, padL, curveTop, plotW, plotH)
            drawGhostAndLiveCurves(canvas, padL, curveTop, plotW, plotH)
            drawLiveDriveCursor(canvas, padL, curveTop, plotW, plotH)
            drawOverlayBadges(canvas, w, padL, padR)
            drawRhythmGlideBar(canvas, padL, curveBottom + 14f, plotW, rhythmHeight - 24f)
        }

        private fun drawPhaseBands(canvas: Canvas, padL: Float, top: Float, plotW: Float, plotH: Float) {
            val bands = listOf(
                Triple(0.00f, 0.20f, "CATCH"),
                Triple(0.20f, 0.50f, "LEGS"),
                Triple(0.50f, 0.75f, "CORE"),
                Triple(0.75f, 1.00f, "ARMS / FINISH")
            )
            bands.forEachIndexed { idx, (startF, endF, title) ->
                val x1 = padL + startF * plotW
                val x2 = padL + endF * plotW
                bandPaint.color = if (idx % 2 == 0) Color.argb(26, 56, 189, 248) else Color.argb(12, 148, 163, 184)
                canvas.drawRect(x1, top, x2, top + plotH, bandPaint)
                if (idx > 0) {
                    canvas.drawLine(x1, top, x1, top + plotH, gridPaint)
                }
                labelPaint.textSize = 13f
                labelPaint.color = Color.parseColor("#64748B")
                labelPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(title, (x1 + x2) / 2f, top + 18f, labelPaint)
            }
            // Horizontal reference guides
            canvas.drawLine(padL, top + plotH * 0.5f, padL + plotW, top + plotH * 0.5f, gridPaint)
            canvas.drawLine(padL, top + plotH, padL + plotW, top + plotH, gridPaint)
        }

        private fun drawIdealCorridor(canvas: Canvas, padL: Float, top: Float, plotW: Float, plotH: Float) {
            val ideal = StrokeIqEngine.IDEAL_CURVE
            val n = ideal.size
            val bandHalf = 0.14f

            corridorPath.reset()
            for (i in 0 until n) {
                val x = padL + (i.toFloat() / (n - 1)) * plotW
                val upper = (ideal[i] + bandHalf).coerceIn(0f, 1.02f)
                val y = top + plotH * (1f - upper * 0.90f)
                if (i == 0) corridorPath.moveTo(x, y) else corridorPath.lineTo(x, y)
            }
            for (i in n - 1 downTo 0) {
                val x = padL + (i.toFloat() / (n - 1)) * plotW
                val lower = (ideal[i] - bandHalf).coerceAtLeast(0f)
                val y = top + plotH * (1f - lower * 0.90f)
                corridorPath.lineTo(x, y)
            }
            corridorPath.close()
            canvas.drawPath(corridorPath, corridorFillPaint)

            idealPath.reset()
            for (i in 0 until n) {
                val x = padL + (i.toFloat() / (n - 1)) * plotW
                val y = top + plotH * (1f - ideal[i] * 0.90f)
                if (i == 0) idealPath.moveTo(x, y) else idealPath.lineTo(x, y)
            }
            canvas.drawPath(idealPath, idealLinePaint)
        }

        private fun drawGhostAndLiveCurves(canvas: Canvas, padL: Float, top: Float, plotW: Float, plotH: Float) {
            // Trailing 3 ghost curves
            val alphas = intArrayOf(38, 68, 104)
            ghostCurves.forEachIndexed { idx, curve ->
                if (curve.size < 4) return@forEachIndexed
                val alpha = alphas.getOrElse(idx) { 75 }
                ghostLinePaint.color = Color.argb(alpha, 125, 211, 252)
                curvePath.reset()
                for (i in curve.indices) {
                    val x = padL + (i.toFloat() / (curve.size - 1)) * plotW
                    val y = top + plotH * (1f - curve[i].coerceIn(0f, 1f) * 0.90f)
                    if (i == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
                }
                canvas.drawPath(curvePath, ghostLinePaint)
            }

            // Current stroke curve
            val hasData = currentCurve.any { it > 0.05f }
            if (!hasData || currentCurve.size < 4) {
                labelPaint.textSize = 18f
                labelPaint.color = Color.parseColor("#64748B")
                labelPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(
                    "Pull the handle to plot your live force curve inside the green target corridor",
                    padL + plotW / 2f,
                    top + plotH * 0.56f,
                    labelPaint
                )
                return
            }

            if (abs(lastGradH - plotH) > 2f) {
                lastGradH = plotH
                userFillPaint.shader = LinearGradient(
                    0f, top, 0f, top + plotH,
                    Color.argb(125, 56, 189, 248),
                    Color.argb(10, 16, 185, 129),
                    Shader.TileMode.CLAMP
                )
            }

            curvePath.reset()
            fillPath.reset()
            var peakX = padL
            var peakY = top + plotH
            var peakV = -1f

            for (i in currentCurve.indices) {
                val x = padL + (i.toFloat() / (currentCurve.size - 1)) * plotW
                val v = currentCurve[i].coerceIn(0f, 1f)
                val y = top + plotH * (1f - v * 0.90f)
                if (i == 0) {
                    curvePath.moveTo(x, y)
                    fillPath.moveTo(x, top + plotH)
                    fillPath.lineTo(x, y)
                } else {
                    curvePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
                if (v > peakV) {
                    peakV = v
                    peakX = x
                    peakY = y
                }
            }
            fillPath.lineTo(padL + plotW, top + plotH)
            fillPath.close()

            canvas.drawPath(fillPath, userFillPaint)
            canvas.drawPath(curvePath, userLinePaint)
            canvas.drawCircle(peakX, peakY, 8f, peakDotPaint)

            if (peakPosPct > 0) {
                labelPaint.textSize = 13f
                labelPaint.color = Color.parseColor("#FDE047")
                labelPaint.textAlign = Paint.Align.CENTER
                canvas.drawText("PEAK $peakPosPct%", peakX.coerceIn(padL + 44f, padL + plotW - 44f), (peakY - 14f).coerceAtLeast(top + 28f), labelPaint)
            }
        }

        private fun drawLiveDriveCursor(canvas: Canvas, padL: Float, top: Float, plotW: Float, plotH: Float) {
            val fresh = (System.currentTimeMillis() - LiveTelemetryBus.handleUpdatedAtMs) < 1500L
            if (!fresh || !LiveTelemetryBus.handleIsDriving) return
            val x = padL + LiveTelemetryBus.handlePosNorm.coerceIn(0f, 1f) * plotW
            gridPaint.color = Color.argb(170, 56, 189, 248)
            gridPaint.strokeWidth = 3f
            canvas.drawLine(x, top + 24f, x, top + plotH, gridPaint)
            gridPaint.color = Color.argb(65, 148, 163, 184)
            gridPaint.strokeWidth = 1.2f
        }

        private fun drawOverlayBadges(canvas: Canvas, w: Float, padL: Float, padR: Float) {
            // Left header legend
            labelPaint.textSize = 13f
            labelPaint.textAlign = Paint.Align.LEFT
            labelPaint.color = Color.parseColor("#34D399")
            canvas.drawText("- - IDEAL HAYSTACK CORRIDOR", padL, 28f, labelPaint)

            labelPaint.color = Color.parseColor("#38BDF8")
            canvas.drawText("━━ YOUR STROKE (+3 GHOSTS)", padL + 235f, 28f, labelPaint)

            // Right streak & drill counter badge
            val rightText = if (activeDrill.targetCount > 0) {
                val badge = if (drillCompleteFlash) "🏆 COMPLETE!" else "DRILL $drillHits/${activeDrill.targetCount}"
                "🔥 STREAK $streak (BEST $bestStreak)   •   $badge"
            } else {
                "🔥 CLEAN STREAK: $streak  (BEST $bestStreak)"
            }
            labelPaint.textSize = 14f
            labelPaint.textAlign = Paint.Align.RIGHT
            labelPaint.color = if (streak >= 3 || drillCompleteFlash) Color.parseColor("#FDE047") else Color.parseColor("#CBD5E1")
            canvas.drawText(rightText, w - padR, 28f, labelPaint)
        }

        private fun drawRhythmGlideBar(canvas: Canvas, padL: Float, top: Float, plotW: Float, barAreaH: Float) {
            val cy = top + barAreaH * 0.58f
            val trackH = 16f

            // Header for rhythm bar
            labelPaint.textSize = 12.5f
            labelPaint.textAlign = Paint.Align.LEFT
            labelPaint.color = Color.parseColor("#94A3B8")
            canvas.drawText("1:2 RHYTHM GLIDE PACER ($liveSpm s/m) — DRIVE (CYAN) → CALM RECOVERY (GREEN)", padL, top + 12f, labelPaint)

            val drBadge = if (liveDrRatio > 0.0) "LIVE D:R 1:%.1f".format(liveDrRatio) else "TARGET 1:2.0"
            labelPaint.textAlign = Paint.Align.RIGHT
            labelPaint.color = when {
                liveDrRatio in 1.75..2.45 -> Color.parseColor("#4ADE80")
                liveDrRatio in 0.2..1.52 -> Color.parseColor("#FB923C")
                else -> Color.parseColor("#38BDF8")
            }
            canvas.drawText(drBadge, padL + plotW, top + 12f, labelPaint)

            // Track background
            rect.set(padL, cy - trackH / 2f, padL + plotW, cy + trackH / 2f)
            canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackPaint)

            // Ideal 1:2 Target Pacer Orb (33% drive left->right, 67% smooth recovery right->left)
            val targetDriving = rhythmPhase < 0.333
            val targetPos = if (targetDriving) {
                (rhythmPhase / 0.333).toFloat()
            } else {
                (1.0 - (rhythmPhase - 0.333) / 0.667).toFloat()
            }
            val targetX = padL + targetPos.coerceIn(0f, 1f) * plotW
            orbPaint.color = if (targetDriving) Color.argb(145, 56, 189, 248) else Color.argb(145, 52, 211, 153)
            canvas.drawCircle(targetX, cy, 16f, orbPaint)

            // User Live Handle Orb (~60 Hz)
            val fresh = (System.currentTimeMillis() - LiveTelemetryBus.handleUpdatedAtMs) < 3000L
            val userPos = if (fresh) LiveTelemetryBus.handlePosNorm.coerceIn(0f, 1f) else 0f
            val userDriving = fresh && LiveTelemetryBus.handleIsDriving
            val userX = padL + userPos * plotW
            orbPaint.color = when {
                userDriving -> Color.parseColor("#38BDF8")
                liveDrRatio in 0.2..1.52 -> Color.parseColor("#FB923C")
                else -> Color.parseColor("#4ADE80")
            }
            canvas.drawCircle(userX, cy, 11f, orbPaint)
            orbPaint.color = Color.WHITE
            canvas.drawCircle(userX, cy, 4f, orbPaint)

            // Catch / Finish end markers
            labelPaint.textSize = 11f
            labelPaint.color = Color.parseColor("#64748B")
            labelPaint.textAlign = Paint.Align.LEFT
            canvas.drawText("CATCH", padL, cy + 28f, labelPaint)
            labelPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("FINISH", padL + plotW, cy + 28f, labelPaint)
        }
    }

    companion object {
        private const val PREFS_NAME = "rowdeck_stroke_coach"
        private const val KEY_BIG_TIPS = "show_big_tips"
        private const val KEY_CHIME = "chime_enabled"
    }
}
