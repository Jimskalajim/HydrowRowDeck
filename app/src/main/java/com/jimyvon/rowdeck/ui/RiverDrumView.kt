package com.jimyvon.rowdeck.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.util.AttributeSet
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jimyvon.rowdeck.model.GhostState
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.model.formatClock
import com.jimyvon.rowdeck.telemetry.LiveTelemetryBus
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * River Drum — Native-inspired Cedar Drum & River Journey Stroke-Rhythm Game.
 *
 * Features:
 * - Pre-row Session Chooser: 5 min, 15 min, 30 min, or Open-Ended (no time limit),
 *   automatically scaling the 4 scenic river stages to match your chosen duration.
 * - Interactive First-Launch Pull Tutorial: 3 live hands-on steps (Strike on Ring,
 *   Calm 1:2 Recovery Glide, Power Pulls & Stage 4 Dynamic Drag) that respond to real
 *   handle pulls before the session clock begins (replayable anytime via `?`).
 * - 4 scenic river stages (Stillwater Dawn -> Redrock Canyon -> Moonlit Rapids -> Thunder Falls)
 *   with Dynamic Drag STRICTLY reserved for Stage 4 (Thunder Falls - Advanced).
 * - Prominent, high-contrast START ROW / FINISH ROW controls and a celebratory
 *   Journey Complete finish screen with Finish & Save or Keep Rowing options.
 */
class RiverDrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    enum class SessionDuration(
        val seconds: Int,
        val title: String,
        val shortLabel: String,
        val subtitle: String
    ) {
        MIN_5(300, "5 MIN", "5m", "Quick Sprint\n1m 15s / stage"),
        MIN_15(900, "15 MIN", "15m", "Full Journey\n3m 45s / stage"),
        MIN_30(1800, "30 MIN", "30m", "Endurance Flow\n7m 30s / stage"),
        OPEN(0, "OPEN ENDED", "∞", "No Time Limit\nStop anytime")
    }

    enum class RunPhase {
        SETUP,
        TUTORIAL,
        PLAYING,
        COMPLETE
    }

    enum class RiverStage(
        val index: Int,
        val title: String,
        val pillLabel: String,
        val baseSpm: Float,
        val peakSpm: Float,
        val powerBeatEvery: Int,
        val powerWattThreshold: Int,
        val stageMetersTarget: Float,
        val dynamicDragAllowed: Boolean
    ) {
        DAWN(
            index = 0,
            title = "Stillwater Dawn",
            pillLabel = "🌅 DAWN",
            baseSpm = 20f,
            peakSpm = 22f,
            powerBeatEvery = 0,
            powerWattThreshold = 95,
            stageMetersTarget = 350f,
            dynamicDragAllowed = false
        ),
        CANYON(
            index = 1,
            title = "Redrock Canyon",
            pillLabel = "🏜 CANYON",
            baseSpm = 22f,
            peakSpm = 25f,
            powerBeatEvery = 6,
            powerWattThreshold = 115,
            stageMetersTarget = 450f,
            dynamicDragAllowed = false
        ),
        RAPIDS(
            index = 2,
            title = "Moonlit Rapids",
            pillLabel = "🌙 RAPIDS",
            baseSpm = 24f,
            peakSpm = 28f,
            powerBeatEvery = 5,
            powerWattThreshold = 135,
            stageMetersTarget = 550f,
            dynamicDragAllowed = false
        ),
        THUNDER(
            index = 3,
            title = "Thunder Falls",
            pillLabel = "⛈ THUNDER",
            baseSpm = 24f,
            peakSpm = 30f,
            powerBeatEvery = 4,
            powerWattThreshold = 150,
            stageMetersTarget = 700f,
            dynamicDragAllowed = true
        )
    }

    enum class CadenceMode(val label: String) {
        AUTO_SYNC("🧭 MY PACE"),
        BUILD_2("📈 +2 BUILD"),
        STEADY("🔒 STEADY")
    }

    private data class StagePalette(
        val skyTop: Int,
        val skyMid: Int,
        val skyHorizon: Int,
        val farRidge: Int,
        val midRidge: Int,
        val shoreColor: Int,
        val waterTop: Int,
        val waterBottom: Int,
        val accentHex: String,
        val emberColor: Int,
        val sunMoonColor: Int,
        val showStars: Boolean,
        val hasStorm: Boolean
    )

    private val palettes = arrayOf(
        // 0: Stillwater Dawn
        StagePalette(
            skyTop = Color.parseColor("#132038"),
            skyMid = Color.parseColor("#4F4568"),
            skyHorizon = Color.parseColor("#EAA06B"),
            farRidge = Color.parseColor("#4A3E5C"),
            midRidge = Color.parseColor("#2A3044"),
            shoreColor = Color.parseColor("#15202E"),
            waterTop = Color.parseColor("#6D576B"),
            waterBottom = Color.parseColor("#142236"),
            accentHex = "#FBBF24",
            emberColor = Color.parseColor("#FDE68A"),
            sunMoonColor = Color.parseColor("#FEF08A"),
            showStars = false,
            hasStorm = false
        ),
        // 1: Redrock Canyon
        StagePalette(
            skyTop = Color.parseColor("#1D132B"),
            skyMid = Color.parseColor("#7C2D3B"),
            skyHorizon = Color.parseColor("#E87A45"),
            farRidge = Color.parseColor("#8A3A35"),
            midRidge = Color.parseColor("#542228"),
            shoreColor = Color.parseColor("#2A1318"),
            waterTop = Color.parseColor("#7F3E3A"),
            waterBottom = Color.parseColor("#1E1224"),
            accentHex = "#F97316",
            emberColor = Color.parseColor("#FDBA74"),
            sunMoonColor = Color.parseColor("#FDBA74"),
            showStars = false,
            hasStorm = false
        ),
        // 2: Moonlit Rapids
        StagePalette(
            skyTop = Color.parseColor("#071126"),
            skyMid = Color.parseColor("#102849"),
            skyHorizon = Color.parseColor("#1E4E68"),
            farRidge = Color.parseColor("#173452"),
            midRidge = Color.parseColor("#0E223A"),
            shoreColor = Color.parseColor("#071324"),
            waterTop = Color.parseColor("#164A63"),
            waterBottom = Color.parseColor("#061326"),
            accentHex = "#38BDF8",
            emberColor = Color.parseColor("#7DD3FC"),
            sunMoonColor = Color.parseColor("#E0F2FE"),
            showStars = true,
            hasStorm = false
        ),
        // 3: Thunder Falls (Advanced Stage)
        StagePalette(
            skyTop = Color.parseColor("#0C0A1E"),
            skyMid = Color.parseColor("#271A45"),
            skyHorizon = Color.parseColor("#5B2B5C"),
            farRidge = Color.parseColor("#2C1C45"),
            midRidge = Color.parseColor("#1B1230"),
            shoreColor = Color.parseColor("#0E091C"),
            waterTop = Color.parseColor("#3B2552"),
            waterBottom = Color.parseColor("#0B0A1D"),
            accentHex = "#C084FC",
            emberColor = Color.parseColor("#E9D5FF"),
            sunMoonColor = Color.parseColor("#F5D0FE"),
            showStars = true,
            hasStorm = true
        )
    )

    // Callbacks wired to MainActivity
    var onRequestDrag: ((Int) -> Unit)? = null
    var onDynamicDragToggled: ((Boolean) -> Unit)? = null
    var onStartSessionRequested: ((durationSec: Int, label: String) -> Unit)? = null
    var onFinishSessionRequested: ((goalCompleted: Boolean) -> Unit)? = null

    private val canvasView: RiverDrumCanvasView
    private val audioEngine = RiverDrumAudioEngine()

    // Top HUD controls
    private val scoreText: TextView
    private val subText: TextView
    private val stageBtn: TextView
    private val cadenceBtn: TextView
    private val spmMinusBtn: TextView
    private val spmPlusBtn: TextView
    private val audioBtn: TextView
    private val btSyncBtn: TextView
    private val dragBtn: TextView
    private val helpBtn: TextView
    private val bannerText: TextView

    // Big bottom-right primary Start / Finish action button
    private val bigActionBtn: TextView

    // 1) Pre-Row Session Duration Setup Overlay
    private val setupOverlay: FrameLayout
    private val durationCards = LinkedHashMap<SessionDuration, LinearLayout>()
    private val setupStartBtn: TextView
    private val setupTutorialNote: TextView

    // 2) Interactive Pull-Along Tutorial Top Card
    private val tutorialCard: LinearLayout
    private val tutStepBadge: TextView
    private val tutHeadline: TextView
    private val tutBody: TextView
    private val tutProgressText: TextView
    private val tutPrimaryBtn: TextView
    private val tutSkipBtn: TextView

    // 3) Journey Complete Finish Overlay
    private val completeOverlay: FrameLayout
    private val compTitleText: TextView
    private val compStatsText: TextView
    private val compDetailText: TextView

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var profileName = "Rower 1"
    private var currentStage = RiverStage.DAWN
    private var cadenceMode = CadenceMode.AUTO_SYNC
    private var selectedDuration = SessionDuration.MIN_15
    private var runPhase = RunPhase.SETUP
    private var steadyTargetSpm = 22
    private var advancedDragEnabled = true
    private var btAudioDetected = false
    private var wiredHeadsetDetected = false
    private var audioSyncOverrideMs = -1 // -1 = AUTO (220ms on BT earbuds, 45ms on speakers)
    private var lastAudioDeviceCheckMs = 0L

    // Tutorial state (0=Strike 2 catches, 1=Smooth 1:2 glide, 2=Power Ring preview)
    private var tutorialStep = 0
    private var tutorialCatchesHit = 0
    private var tutorialGlideDone = false

    // Session timing
    private var sessionActive = false
    private var sessionTimerStarted = false
    private var sessionGoalCompleted = false
    private var sessionElapsedSec = 0f
    private var sessionMeters = 0f
    private var manualStageJumpInTimed = false
    private var engineRacingMirror = false

    private var baseUserDrag = 104
    private var lastRequestedDrag = -1
    private var lastDragWriteMs = 0L
    private var lastHudUpdateMs = 0L

    // Live telemetry mirror
    private var liveWatts = 0
    private var liveSpm = 0
    private var liveDistM = 0.0
    private var liveDrRatio = 0.0
    private var liveIsSim = false
    private var lastMetricsDistM = 0.0

    // High score per profile
    private var bestScore = 0

    init {
        setBackgroundColor(Color.parseColor("#0C1628"))

        canvasView = RiverDrumCanvasView(context)
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Top-left compact HUD pill: Score, Best, Accuracy, Streak
        val scoreBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 10, 18, 10)
            background = GradientDrawable().apply {
                setColor(Color.argb(195, 14, 18, 30))
                cornerRadius = 16f
                setStroke(1, Color.argb(120, 251, 191, 36))
            }
        }
        scoreText = TextView(context).apply {
            text = "SCORE 0"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#FEF3C7"))
        }
        subText = TextView(context).apply {
            text = "STREAK 0 • FLOW 1× • BEST 0"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#FDE68A"))
        }
        scoreBox.addView(scoreText)
        scoreBox.addView(subText)
        addView(scoreBox, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.START
            setMargins(16, 12, 0, 0)
        })

        // Top-right compact interactive controls
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        stageBtn = makePill(currentStage.pillLabel, "#2A1F18", "#FBBF24") {
            cycleStage()
        }
        controls.addView(stageBtn, wrapEnd(5))

        cadenceBtn = makePill(cadenceMode.label, "#17253D", "#7DD3FC") {
            cycleCadenceMode()
        }
        controls.addView(cadenceBtn, wrapEnd(4))

        spmMinusBtn = makePill("−", "#1E293B", "#FDE68A") {
            nudgeTargetSpm(-1)
        }
        controls.addView(spmMinusBtn, wrapEnd(4))

        spmPlusBtn = makePill("+", "#1E293B", "#FDE68A") {
            nudgeTargetSpm(+1)
        }
        controls.addView(spmPlusBtn, wrapEnd(5))

        audioBtn = makePill(audioEngine.audioMode.label, "#14302E", "#5EEAD4") {
            cycleAudioMode()
        }
        controls.addView(audioBtn, wrapEnd(4))

        btSyncBtn = makePill("🔊 SYNC", "#141E30", "#94A3B8") {
            cycleAudioSyncOffset()
        }
        controls.addView(btSyncBtn, wrapEnd(5))

        dragBtn = makePill("🔒 DRAG FIXED", "#1E293B", "#94A3B8") {
            onTapDragPill()
        }
        controls.addView(dragBtn, wrapEnd(5))

        helpBtn = makePill("?", "#1E3A5F", "#7DD3FC") {
            startInteractiveTutorial()
        }
        controls.addView(helpBtn, wrapEnd(5))

        val resetBtn = makePill("⏱", "#334155", "#FEF3C7") {
            showSetupOverlay()
        }
        controls.addView(resetBtn)

        addView(controls, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.END
            setMargins(0, 12, 16, 0)
        })

        // Floating stage / tip banner
        bannerText = TextView(context).apply {
            text = ""
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FEF3C7"))
            setPadding(22, 8, 22, 8)
            background = GradientDrawable().apply {
                setColor(Color.argb(220, 22, 18, 34))
                cornerRadius = 24f
                setStroke(2, Color.parseColor("#F59E0B"))
            }
            visibility = View.GONE
        }
        addView(bannerText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setMargins(0, 92, 0, 0)
        })

        // Big, unmistakable START ROW / FINISH ROW action button (bottom-right)
        bigActionBtn = TextView(context).apply {
            text = "▶  START ROW"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(28, 16, 28, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#059669"))
                cornerRadius = 20f
                setStroke(3, Color.parseColor("#6EE7B7"))
            }
            elevation = 8f
            setOnClickListener { onTapBigActionButton() }
        }
        addView(bigActionBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, 20, 20)
        })

        // =====================================================================
        // 1) Interactive Pull-Along Tutorial Card (anchored upper-center so drum & rings stay 100% visible!)
        // =====================================================================
        tutorialCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 14, 24, 14)
            background = GradientDrawable().apply {
                setColor(Color.argb(232, 12, 22, 40))
                cornerRadius = 20f
                setStroke(2, Color.parseColor("#FBBF24"))
            }
            elevation = 10f
            visibility = View.GONE
        }

        val tutHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tutStepBadge = TextView(context).apply {
            text = "INTERACTIVE TUTORIAL  •  STEP 1 OF 3"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FBBF24"))
        }
        tutHeaderRow.addView(tutStepBadge, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        tutSkipBtn = makePill("SKIP TUTORIAL →", "#334155", "#E2E8F0") {
            completeTutorialAndBeginSession()
        }
        tutHeaderRow.addView(tutSkipBtn)
        tutorialCard.addView(tutHeaderRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 6 })

        tutHeadline = TextView(context).apply {
            text = "PULL RIGHT WHEN THE GOLD RING TOUCHES THE DRUM RIM"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        tutorialCard.addView(tutHeadline)

        tutBody = TextView(context).apply {
            text = "Watch the gold circle shrink onto the cedar drum below — start your stroke right as it meets the rim."
            textSize = 14f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 8)
        }
        tutorialCard.addView(tutBody)

        val tutFooterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        tutProgressText = TextView(context).apply {
            text = "○ PULL 1     ○ PULL 2"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#4ADE80"))
            setPadding(0, 0, 18, 0)
        }
        tutFooterRow.addView(tutProgressText)

        tutPrimaryBtn = TextView(context).apply {
            text = "NEXT STEP →"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(20, 10, 20, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#059669"))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#6EE7B7"))
            }
            setOnClickListener { onTapTutorialNext() }
        }
        tutFooterRow.addView(tutPrimaryBtn)
        tutorialCard.addView(tutFooterRow)

        addView(tutorialCard, LayoutParams(740, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setMargins(0, 74, 0, 0)
        })

        // =====================================================================
        // 2) Pre-Row Duration Setup Overlay (5 min / 15 min / 30 min / Open Ended)
        // =====================================================================
        setupOverlay = FrameLayout(context).apply {
            setBackgroundColor(Color.argb(175, 6, 11, 22))
            isClickable = true
            isFocusable = true
        }
        val setupCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(30, 24, 30, 24)
            background = GradientDrawable().apply {
                setColor(Color.argb(242, 13, 21, 38))
                cornerRadius = 24f
                setStroke(2, Color.parseColor("#D97706"))
            }
            elevation = 14f
        }

        setupCard.addView(TextView(context).apply {
            text = "🥁  RIVER DRUM"
            textSize = 28f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#FEF3C7"))
            gravity = Gravity.CENTER
        })

        setupCard.addView(TextView(context).apply {
            text = "Choose your session length — all 4 river stages scale automatically.\nStages 1–3 keep your drag fixed; Stage 4 (Thunder Falls) unlocks Dynamic Drag."
            textSize = 13.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(0, 6, 0, 18)
        })

        val durRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        for (dur in SessionDuration.values()) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(16, 14, 16, 14)
                setOnClickListener {
                    selectedDuration = dur
                    refreshDurationCards()
                }
            }
            card.addView(TextView(context).apply {
                text = if (dur == SessionDuration.OPEN) "♾  OPEN" else "⏱  ${dur.title}"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            card.addView(TextView(context).apply {
                text = dur.subtitle
                textSize = 11.5f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(0, 5, 0, 0)
            })
            durationCards[dur] = card
            durRow.addView(card, LinearLayout.LayoutParams(162, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = 6
                marginEnd = 6
            })
        }
        setupCard.addView(durRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 20 })

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        setupStartBtn = TextView(context).apply {
            text = "▶   START ROW"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(42, 16, 42, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#059669"))
                cornerRadius = 18f
                setStroke(3, Color.parseColor("#6EE7B7"))
            }
            setOnClickListener { onTapSetupStart() }
        }
        btnRow.addView(setupStartBtn, wrapEnd(14))

        val setupTutBtn = TextView(context).apply {
            text = "🎓  TUTORIAL"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FEF3C7"))
            gravity = Gravity.CENTER
            setPadding(24, 16, 24, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E3A5F"))
                cornerRadius = 18f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
            setOnClickListener { startInteractiveTutorial() }
        }
        btnRow.addView(setupTutBtn)
        setupCard.addView(btnRow)

        setupTutorialNote = TextView(context).apply {
            text = ""
            textSize = 12f
            setTextColor(Color.parseColor("#FDE68A"))
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 0)
        }
        setupCard.addView(setupTutorialNote)

        setupOverlay.addView(setupCard, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        })
        addView(setupOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // =====================================================================
        // 3) Journey Complete Summary Overlay (when 5 / 15 / 30 min clock finishes)
        // =====================================================================
        completeOverlay = FrameLayout(context).apply {
            setBackgroundColor(Color.argb(185, 6, 11, 22))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
        }
        val compCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(34, 26, 34, 26)
            background = GradientDrawable().apply {
                setColor(Color.argb(245, 14, 22, 40))
                cornerRadius = 24f
                setStroke(3, Color.parseColor("#FBBF24"))
            }
            elevation = 14f
        }

        compTitleText = TextView(context).apply {
            text = "🏆  JOURNEY COMPLETE!"
            textSize = 28f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#FDE047"))
            gravity = Gravity.CENTER
        }
        compCard.addView(compTitleText)

        compStatsText = TextView(context).apply {
            text = "SCORE 0  •  ACCURACY --%  •  BEST STREAK 0"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 6)
        }
        compCard.addView(compStatsText)

        compDetailText = TextView(context).apply {
            text = "All 4 river stages conquered — great rhythm!"
            textSize = 14f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 22)
        }
        compCard.addView(compDetailText)

        val compBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val finishSaveBtn = TextView(context).apply {
            text = "🏁  FINISH & SAVE ROW"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(30, 16, 30, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#059669"))
                cornerRadius = 18f
                setStroke(3, Color.parseColor("#6EE7B7"))
            }
            setOnClickListener { finishAndSaveSession() }
        }
        compBtnRow.addView(finishSaveBtn, wrapEnd(14))

        val keepGoingBtn = TextView(context).apply {
            text = "♾  KEEP ROWING"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FEF3C7"))
            setPadding(24, 16, 24, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E3A5F"))
                cornerRadius = 18f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
            setOnClickListener { continueEndlessAfterComplete() }
        }
        compBtnRow.addView(keepGoingBtn)
        compCard.addView(compBtnRow)

        completeOverlay.addView(compCard, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        })
        addView(completeOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        audioSyncOverrideMs = prefs.getInt(KEY_AUDIO_SYNC_MS, -1)
        refreshAudioOutputState(force = true)
        refreshDurationCards()
        refreshControlPills()
        refreshPhaseOverlays()
    }

    fun setProfile(name: String) {
        profileName = name
        bestScore = prefs.getInt(bestKey(name), 0)
        refreshDurationCards()
        refreshHudNow()
    }

    fun resetRun() {
        currentStage = RiverStage.DAWN
        audioEngine.stageIndex = 0
        releaseDynamicDragIfActive()
        sessionActive = false
        sessionTimerStarted = false
        sessionGoalCompleted = false
        sessionElapsedSec = 0f
        sessionMeters = 0f
        manualStageJumpInTimed = false
        canvasView.resetGame()
        runPhase = RunPhase.SETUP
        audioSyncOverrideMs = prefs.getInt(KEY_AUDIO_SYNC_MS, -1)
        refreshAudioOutputState(force = true)
        refreshDurationCards()
        refreshControlPills()
        refreshPhaseOverlays()
        refreshHudNow()
    }

    fun resumeLoop() {
        audioSyncOverrideMs = prefs.getInt(KEY_AUDIO_SYNC_MS, -1)
        refreshAudioOutputState(force = true)
        refreshControlPills()
        audioEngine.resume()
        canvasView.startLoop()
    }

    fun pauseLoop() {
        canvasView.stopLoop()
        audioEngine.pause()
        releaseDynamicDragIfActive()
    }

    fun releaseAudio() {
        canvasView.stopLoop()
        audioEngine.release()
    }

    fun updateState(state: GhostState, currentDrag: Int = 104) {
        val m = state.metrics
        liveWatts = m.watts
        liveSpm = m.spm
        liveDistM = m.distanceMeters
        liveDrRatio = m.driveRecoveryRatio
        liveIsSim = m.source == RowingMetrics.Source.SIMULATOR
        engineRacingMirror = state.isRacing

        if (!currentStage.dynamicDragAllowed || !advancedDragEnabled || lastRequestedDrag < 0) {
            if (currentDrag in 60..210) {
                baseUserDrag = currentDrag
            }
        }

        val deltaDist = if (liveDistM >= lastMetricsDistM) (liveDistM - lastMetricsDistM) else 0.0
        lastMetricsDistM = liveDistM

        canvasView.onMetricsTick(deltaDist.toFloat(), m)

        val now = System.currentTimeMillis()
        if (now - lastHudUpdateMs >= 160L) {
            lastHudUpdateMs = now
            refreshHudNow()
        }
    }

    // =========================================================================
    // Session Setup, Tutorial & Finish Flow
    // =========================================================================

    private fun hasSeenTutorial(): Boolean =
        prefs.getBoolean(tutorialKey(profileName), false)

    private fun markTutorialSeen() {
        prefs.edit().putBoolean(tutorialKey(profileName), true).apply()
    }

    private fun showSetupOverlay() {
        releaseDynamicDragIfActive()
        runPhase = RunPhase.SETUP
        refreshDurationCards()
        refreshPhaseOverlays()
    }

    private fun onTapSetupStart() {
        if (!hasSeenTutorial()) {
            startInteractiveTutorial()
        } else {
            beginActivePlayingSession()
        }
    }

    private fun startInteractiveTutorial() {
        currentStage = RiverStage.DAWN
        audioEngine.stageIndex = 0
        releaseDynamicDragIfActive()
        runPhase = RunPhase.TUTORIAL
        tutorialStep = 0
        tutorialCatchesHit = 0
        tutorialGlideDone = false
        canvasView.resetGame()
        canvasView.prepareTutorialStep(0)
        refreshControlPills()
        refreshPhaseOverlays()
        renderTutorialCard()
    }

    private fun onTapTutorialNext() {
        when (tutorialStep) {
            0 -> {
                tutorialStep = 1
                tutorialGlideDone = false
                canvasView.prepareTutorialStep(1)
                renderTutorialCard()
            }
            1 -> {
                tutorialStep = 2
                canvasView.prepareTutorialStep(2)
                renderTutorialCard()
            }
            else -> {
                completeTutorialAndBeginSession()
            }
        }
    }

    private fun completeTutorialAndBeginSession() {
        markTutorialSeen()
        beginActivePlayingSession()
    }

    private fun beginActivePlayingSession() {
        currentStage = RiverStage.DAWN
        audioEngine.stageIndex = 0
        releaseDynamicDragIfActive()
        runPhase = RunPhase.PLAYING
        sessionActive = true
        sessionTimerStarted = false
        sessionGoalCompleted = false
        sessionElapsedSec = 0f
        sessionMeters = 0f
        manualStageJumpInTimed = false
        canvasView.resetGame()

        val label = if (selectedDuration == SessionDuration.OPEN) {
            "River Drum • Open"
        } else {
            "River Drum • ${selectedDuration.title}"
        }
        onStartSessionRequested?.invoke(selectedDuration.seconds, label)

        refreshControlPills()
        refreshPhaseOverlays()
        val msg = when {
            cadenceMode == CadenceMode.AUTO_SYNC && selectedDuration == SessionDuration.OPEN ->
                "🧭 60s Warm-Up Sync (22 SPM) — Row naturally for 1 min to lock your true pace (or tap −/+ anytime)!"
            cadenceMode == CadenceMode.AUTO_SYNC ->
                "⏱ ${selectedDuration.title} • 60s Warm-Up Sync starts at 22 SPM, then locks to YOUR pace!"
            selectedDuration == SessionDuration.OPEN ->
                "🥁 Open-Ended Row Ready — Pull handle to join the drumbeat!"
            else ->
                "⏱ ${selectedDuration.title} Journey Ready — Clock starts on your first pull!"
        }
        showBanner(msg, "#4ADE80")
        refreshHudNow()
    }

    private fun triggerJourneyComplete() {
        runPhase = RunPhase.COMPLETE
        sessionGoalCompleted = true
        releaseDynamicDragIfActive()
        audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_POWER)
        val sc = canvasView.score
        val isNewBest = sc > bestScore && sc > 0
        if (sc > bestScore) {
            bestScore = sc
            prefs.edit().putInt(bestKey(profileName), bestScore).apply()
        }
        val acc = canvasView.accuracyPct()
        val accStr = if (acc >= 0) "$acc%" else "--"
        compTitleText.text = if (isNewBest) "🏆  JOURNEY COMPLETE  •  NEW BEST!" else "🏆  JOURNEY COMPLETE!"
        compStatsText.text = "SCORE %,d   •   ACCURACY %s   •   BEST STREAK %d".format(sc, accStr, canvasView.bestStreak)
        compDetailText.text = "%s Completed  •  %.0f m Rowed  •  %d Power Surges Crushed".format(
            selectedDuration.title,
            max(sessionMeters.toDouble(), liveDistM),
            canvasView.powerSurgesHit
        )
        refreshPhaseOverlays()
    }

    private fun continueEndlessAfterComplete() {
        selectedDuration = SessionDuration.OPEN
        runPhase = RunPhase.PLAYING
        sessionActive = true
        sessionTimerStarted = true
        refreshDurationCards()
        refreshPhaseOverlays()
        showBanner("♾ Continuing Open-Ended — Tap FINISH ROW whenever you're ready!", "#38BDF8")
    }

    private fun finishAndSaveSession() {
        val completed = sessionGoalCompleted
        releaseDynamicDragIfActive()
        sessionActive = false
        sessionTimerStarted = false
        sessionGoalCompleted = false
        runPhase = RunPhase.SETUP
        refreshPhaseOverlays()
        onFinishSessionRequested?.invoke(completed)
    }

    private fun onTapBigActionButton() {
        if (sessionActive || engineRacingMirror) {
            finishAndSaveSession()
        } else {
            showSetupOverlay()
        }
    }

    private fun renderTutorialCard() {
        when (tutorialStep) {
            0 -> {
                tutStepBadge.text = "INTERACTIVE TUTORIAL  •  STEP 1 OF 3"
                tutHeadline.text = "PULL WHEN THE RING & GOLD BALL MEET AT CATCH"
                tutBody.text = "Watch the outer gold ring shrink as the gold ball glides back to CATCH — start your pull the moment the ring touches the rim!"
                val p1 = if (tutorialCatchesHit >= 1) "✓ PULL 1" else "○ PULL 1"
                val p2 = if (tutorialCatchesHit >= 2) "✓ PULL 2" else "○ PULL 2"
                tutProgressText.text = "$p1     $p2"
                tutProgressText.setTextColor(Color.parseColor("#4ADE80"))
                tutPrimaryBtn.text = "NEXT →"
            }
            1 -> {
                tutStepBadge.text = "INTERACTIVE TUTORIAL  •  STEP 2 OF 3"
                tutHeadline.text = "CALM 1:2 RECOVERY GLIDE"
                tutBody.text = "See the glowing outer arc & gold pacer orb around the drum? Drive briskly, then glide smoothly back to the catch without rushing."
                tutProgressText.text = if (tutorialGlideDone) "✓ SMOOTH GLIDE!" else "○ COMPLETE 1 CALM RECOVERY"
                tutProgressText.setTextColor(Color.parseColor("#34D399"))
                tutPrimaryBtn.text = "NEXT →"
            }
            else -> {
                tutStepBadge.text = "INTERACTIVE TUTORIAL  •  STEP 3 OF 3"
                tutHeadline.text = "POWER RINGS & STAGE 4 DYNAMIC DRAG"
                tutBody.text = "Amber & Purple rings ask for a stronger pull for bonus surges! Stages 1–3 keep your drag fixed; Stage 4 (Thunder Falls) unlocks Dynamic Drag."
                tutProgressText.text = "READY TO ROW!"
                tutProgressText.setTextColor(Color.parseColor("#FDE047"))
                tutPrimaryBtn.text = "▶  BEGIN MY ROW!"
            }
        }
    }

    private fun refreshDurationCards() {
        for ((dur, card) in durationCards) {
            val selected = dur == selectedDuration
            card.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (selected) "#1B3452" else "#0F172A"))
                cornerRadius = 16f
                setStroke(
                    if (selected) 3 else 1,
                    Color.parseColor(if (selected) "#FBBF24" else "#334155")
                )
            }
        }
        val firstTime = !hasSeenTutorial()
        setupStartBtn.text = if (firstTime) {
            "▶  START ${selectedDuration.title} (+ 20s TUTORIAL)"
        } else {
            "▶  START ${selectedDuration.title} ROW"
        }
        setupTutorialNote.text = if (firstTime) {
            "First time playing? We'll walk you through 2 quick pulls before your timer starts (skippable anytime)."
        } else {
            "Tip: Tap ⏱ in the top-right anytime to switch between 5m, 15m, 30m, or Open-Ended."
        }
    }

    private fun refreshPhaseOverlays() {
        setupOverlay.visibility = if (runPhase == RunPhase.SETUP) View.VISIBLE else View.GONE
        tutorialCard.visibility = if (runPhase == RunPhase.TUTORIAL) View.VISIBLE else View.GONE
        completeOverlay.visibility = if (runPhase == RunPhase.COMPLETE) View.VISIBLE else View.GONE

        val showBigBottomBtn = runPhase == RunPhase.PLAYING
        bigActionBtn.visibility = if (showBigBottomBtn) View.VISIBLE else View.GONE
        if (showBigBottomBtn) {
            if (sessionActive || engineRacingMirror) {
                bigActionBtn.text = "🏁  FINISH ROW"
                (bigActionBtn.background as? GradientDrawable)?.apply {
                    setColor(Color.parseColor("#DC2626"))
                    setStroke(3, Color.parseColor("#FCA5A5"))
                }
            } else {
                bigActionBtn.text = "▶  START ROW"
                (bigActionBtn.background as? GradientDrawable)?.apply {
                    setColor(Color.parseColor("#059669"))
                    setStroke(3, Color.parseColor("#6EE7B7"))
                }
            }
        }
    }

    private fun cycleStage() {
        val stages = RiverStage.values()
        val next = stages[(currentStage.index + 1) % stages.size]
        manualStageJumpInTimed = true
        enterStage(next, manualJump = true)
    }

    private fun enterStage(next: RiverStage, manualJump: Boolean) {
        val prevAllowed = currentStage.dynamicDragAllowed
        currentStage = next
        audioEngine.stageIndex = next.index
        canvasView.onStageChanged(next, manualJump)

        if (prevAllowed && !next.dynamicDragAllowed) {
            releaseDynamicDragIfActive()
        }

        refreshControlPills()
        if (next.dynamicDragAllowed) {
            val dragMsg = if (advancedDragEnabled) "⚡ Advanced Dynamic Drag ON" else "Dynamic Drag OFF"
            showBanner("⛈ Stage 4: Thunder Falls (ADVANCED) — $dragMsg", "#C084FC")
        } else {
            showBanner("${next.pillLabel} — ${next.title} (Fixed Drag)", palettes[next.index].accentHex)
        }
    }

    private fun nudgeTargetSpm(delta: Int) {
        val next = (canvasView.currentTargetSpmInt() + delta).coerceIn(18, 30)
        steadyTargetSpm = next
        canvasView.applyManualSpmOverride(next.toFloat())
        refreshControlPills()
        showBanner("🥁 Target Pace: $next SPM", "#FDE68A")
    }

    private fun cycleCadenceMode() {
        val modes = CadenceMode.values()
        cadenceMode = modes[(cadenceMode.ordinal + 1) % modes.size]
        canvasView.onCadenceModeChanged(cadenceMode)
        refreshControlPills()
        val msg = when (cadenceMode) {
            CadenceMode.AUTO_SYNC -> "🧭 My Pace: 1-min sync locks your exact whole-number SPM consistently (tap −/+ anytime)"
            CadenceMode.BUILD_2 -> "📈 +2 Build: Holds your synced pace on Stages 1–2, then steps +2 SPM on Stages 3–4"
            CadenceMode.STEADY -> "🔒 Steady Pace: Holds ${canvasView.currentTargetSpmInt()} SPM immediately with no warm-up"
        }
        showBanner(msg, "#38BDF8")
    }

    private fun cycleAudioMode() {
        val modes = RiverDrumAudioEngine.AudioMode.values()
        val next = modes[(audioEngine.audioMode.ordinal + 1) % modes.size]
        audioEngine.audioMode = next
        refreshControlPills()
        if (next != RiverDrumAudioEngine.AudioMode.SILENT) {
            audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_STEADY)
        }
    }

    private fun onTapDragPill() {
        if (!currentStage.dynamicDragAllowed) {
            showBanner("🔒 Drag stays fixed on Stages 1–3 • Unlocks in Stage 4: Thunder Falls", "#94A3B8")
            return
        }
        advancedDragEnabled = !advancedDragEnabled
        if (!advancedDragEnabled) {
            releaseDynamicDragIfActive()
            showBanner("⛈ Stage 4 Dynamic Drag OFF — keeping your fixed drag ($baseUserDrag)", "#94A3B8")
        } else {
            showBanner("⚡ Stage 4 Dynamic Drag ON — Thunder Beats surge resistance +14", "#C084FC")
        }
        refreshControlPills()
    }

    private fun requestAdvancedDrag(targetDrag: Int) {
        if (!currentStage.dynamicDragAllowed || !advancedDragEnabled || runPhase != RunPhase.PLAYING) return
        val clamped = targetDrag.coerceIn(65, 220)
        val now = System.currentTimeMillis()
        if (clamped != lastRequestedDrag && (now - lastDragWriteMs >= 260L)) {
            lastRequestedDrag = clamped
            lastDragWriteMs = now
            onRequestDrag?.invoke(clamped)
        }
    }

    private fun releaseDynamicDragIfActive() {
        if (lastRequestedDrag >= 0) {
            lastRequestedDrag = -1
            onDynamicDragToggled?.invoke(false)
        }
    }

    private fun refreshControlPills() {
        val pal = palettes[currentStage.index]
        stageBtn.text = currentStage.pillLabel
        (stageBtn.background as? GradientDrawable)?.setStroke(2, Color.parseColor(pal.accentHex))
        stageBtn.setTextColor(Color.parseColor(pal.accentHex))

        cadenceBtn.text = when (cadenceMode) {
            CadenceMode.AUTO_SYNC -> "🧭 ${canvasView.currentTargetSpmInt()} SPM"
            CadenceMode.BUILD_2 -> "📈 ${canvasView.currentTargetSpmInt()} +2"
            CadenceMode.STEADY -> "🔒 ${canvasView.currentTargetSpmInt()} SPM"
        }
        // Always keep − / + visible so the rower can nudge SPM anytime with 1 tap!
        spmMinusBtn.visibility = View.VISIBLE
        spmPlusBtn.visibility = View.VISIBLE

        audioBtn.text = audioEngine.audioMode.label
        val audioActive = audioEngine.audioMode != RiverDrumAudioEngine.AudioMode.SILENT
        (audioBtn.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (audioActive) "#14302E" else "#1E293B")
        )

        val leadMs = effectiveAudioLeadMs()
        if (audioSyncOverrideMs >= 0) {
            btSyncBtn.text = "🎧 ${audioSyncOverrideMs}ms"
            (btSyncBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#1E3A5F"))
                setStroke(2, Color.parseColor("#38BDF8"))
            }
            btSyncBtn.setTextColor(Color.parseColor("#7DD3FC"))
        } else if (btAudioDetected) {
            btSyncBtn.text = "🎧 BT ${leadMs}ms"
            (btSyncBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#16324A"))
                setStroke(2, Color.parseColor("#38BDF8"))
            }
            btSyncBtn.setTextColor(Color.parseColor("#7DD3FC"))
        } else {
            btSyncBtn.text = "🔊 AUTO"
            (btSyncBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#141E30"))
                setStroke(1, Color.parseColor("#334155"))
            }
            btSyncBtn.setTextColor(Color.parseColor("#94A3B8"))
        }

        if (currentStage.dynamicDragAllowed) {
            dragBtn.text = if (advancedDragEnabled) "⚡ ADV DRAG ON" else "⚡ ADV DRAG OFF"
            val bg = if (advancedDragEnabled) "#3B175E" else "#1E293B"
            val stroke = if (advancedDragEnabled) "#C084FC" else "#475569"
            val txt = if (advancedDragEnabled) "#F5D0FE" else "#94A3B8"
            (dragBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor(bg))
                setStroke(2, Color.parseColor(stroke))
            }
            dragBtn.setTextColor(Color.parseColor(txt))
        } else {
            dragBtn.text = "🔒 DRAG FIXED"
            (dragBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#141E30"))
                setStroke(1, Color.parseColor("#334155"))
            }
            dragBtn.setTextColor(Color.parseColor("#94A3B8"))
        }
    }

    private fun refreshAudioOutputState(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAudioDeviceCheckMs < 2000L) return
        lastAudioDeviceCheckMs = now
        var btFound = false
        var wiredFound = false
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null) {
                val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                for (dev in outputs) {
                    when (dev.type) {
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                        AudioDeviceInfo.TYPE_HEARING_AID -> btFound = true
                        AudioDeviceInfo.TYPE_WIRED_HEADSET,
                        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                        AudioDeviceInfo.TYPE_USB_HEADSET -> wiredFound = true
                    }
                }
                @Suppress("DEPRECATION")
                if (!btFound && am.isBluetoothA2dpOn) btFound = true
            }
        } catch (_: Throwable) {
        }
        val changed = (btFound != btAudioDetected) || (wiredFound != wiredHeadsetDetected)
        btAudioDetected = btFound
        wiredHeadsetDetected = wiredFound
        audioEngine.earbudTone = btFound || wiredFound || (audioSyncOverrideMs >= 100)
        if (changed) {
            post { refreshControlPills() }
        }
    }

    private fun effectiveAudioLeadMs(): Int {
        if (audioSyncOverrideMs >= 0) return audioSyncOverrideMs
        return if (btAudioDetected) BT_AUTO_LEAD_MS else SPEAKER_AUTO_LEAD_MS
    }

    private fun cycleAudioSyncOffset() {
        val steps = intArrayOf(-1, 150, 220, 280, 340, 0)
        val curIdx = steps.indexOf(audioSyncOverrideMs)
        audioSyncOverrideMs = steps[(curIdx + 1) % steps.size]
        prefs.edit().putInt(KEY_AUDIO_SYNC_MS, audioSyncOverrideMs).apply()
        refreshAudioOutputState(force = true)
        refreshControlPills()
        val msg = if (audioSyncOverrideMs < 0) {
            if (btAudioDetected) "🎧 Bluetooth Auto-Sync (${BT_AUTO_LEAD_MS}ms lead)"
            else "🔊 Speaker Auto-Sync (${SPEAKER_AUTO_LEAD_MS}ms lead)"
        } else if (audioSyncOverrideMs == 0) {
            "🔊 Audio Lead: 0ms (no pre-fire)"
        } else {
            "🎧 Bluetooth Audio Lead: ${audioSyncOverrideMs}ms early"
        }
        showBanner(msg, "#38BDF8")
        if (audioEngine.audioMode != RiverDrumAudioEngine.AudioMode.SILENT) {
            audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_STEADY)
        }
    }

    private fun refreshHudNow() {
        refreshAudioOutputState(force = false)
        val sc = canvasView.score
        if (sc > bestScore && runPhase == RunPhase.PLAYING) {
            bestScore = sc
            prefs.edit().putInt(bestKey(profileName), bestScore).apply()
        }
        scoreText.text = "SCORE %,d".format(sc)
        val acc = canvasView.accuracyPct()
        val accStr = if (acc >= 0) " • ACC $acc%" else ""
        val bestStr = "%,d".format(bestScore)
        subText.text = "STREAK ${canvasView.streak} • FLOW ${canvasView.flowMultiplier}×$accStr • BEST $bestStr"
    }

    private val hideBannerRunnable = Runnable { bannerText.visibility = View.GONE }

    private fun showBanner(msg: String, colorHex: String) {
        bannerText.text = msg
        val c = try {
            Color.parseColor(colorHex)
        } catch (_: Throwable) {
            Color.parseColor("#FBBF24")
        }
        bannerText.setTextColor(c)
        (bannerText.background as? GradientDrawable)?.setStroke(2, c)
        bannerText.visibility = View.VISIBLE
        removeCallbacks(hideBannerRunnable)
        postDelayed(hideBannerRunnable, 3400L)
    }

    private fun makePill(label: String, bgHex: String, textHex: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(textHex))
            setPadding(11, 8, 11, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 18f
                setStroke(1, Color.argb(120, 226, 232, 240))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun wrapEnd(marginEndPx: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = marginEndPx }

    private fun bestKey(name: String): String =
        "river_drum_best_${name.trim().lowercase()}"

    private fun tutorialKey(name: String): String =
        "river_drum_tut_seen_${name.trim().lowercase()}"

    // =========================================================================
    // 60 FPS Native Canvas Renderer & Rhythm Engine
    // =========================================================================

    private inner class RiverDrumCanvasView(context: Context) : View(context), Choreographer.FrameCallback {

        private inner class BeatNode {
            var active = false
            var beatId = 0
            var targetTime = 0f
            var isPower = false
            var isThunder = false
            var graded = false
            var guidePlayed = false
            var recoveryCuePlayed = false
            var pendingWattVerify = false
            var peakWattsSeen = 0
        }

        private inner class WaterRipple {
            var active = false
            var x = 0f
            var y = 0f
            var radius = 10f
            var maxRadius = 260f
            var alpha = 1f
            var color = Color.WHITE
            var strokeW = 3f
        }

        private inner class Spark {
            var active = false
            var x = 0f
            var y = 0f
            var vx = 0f
            var vy = 0f
            var life = 0f
            var maxLife = 0.7f
            var size = 4f
            var color = Color.WHITE
        }

        private inner class Callout {
            var active = false
            var text = ""
            var x = 0f
            var y = 0f
            var life = 0f
            var color = Color.WHITE
            var big = false
        }

        private inner class Ember {
            var x = 0f
            var y = 0f
            var vx = 0f
            var vy = 0f
            var phase = 0f
            var size = 2.5f
        }

        private val beats = Array(14) { BeatNode() }
        private val ripples = Array(16) { WaterRipple() }
        private val sparks = Array(64) { Spark() }
        private val callouts = Array(10) { Callout() }
        private val embers = Array(28) { Ember() }
        private val starX = FloatArray(45)
        private val starY = FloatArray(45)
        private val starPhase = FloatArray(45)

        // Reusable Paints & Paths (zero per-frame allocations)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val dashedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val tempPath = Path()
        private val tempRect = RectF()

        // Cached shaders rebuilt only on size/stage change
        private var cachedW = 0
        private var cachedH = 0
        private var cachedStageIdx = -1
        private var skyShader: LinearGradient? = null
        private var waterShader: LinearGradient? = null
        private var drumSkinShader: RadialGradient? = null
        private var drumCx = 0f
        private var drumCy = 0f
        private var drumRadius = 128f

        // Choreographer timing
        private var runningLoop = false
        private var lastFrameNs = 0L
        private var songTime = 0f
        private var animTime = 0f
        private var scrollDist = 0f

        // Rhythm & Score State
        var score = 0
        var streak = 0
        var bestStreak = 0
        var flowMultiplier = 1
        var powerSurgesHit = 0
        private var flowEnergy = 0f // 0..100
        private var totalGraded = 0
        private var totalOnBeat = 0
        private var stageMetersProgress = 0f
        private var stageBeatsCompleted = 0
        private var nextBeatId = 1
        private var nextSpawnBeatTime = 1.6f
        private var activeTargetSpm = 20f

        // 60-second settled Auto-Sync state (locks cleanly on your next real Catch after 1:00!)
        private var autoSyncLocked = false
        private var pendingAutoSyncLock = false
        private var autoSyncStartSec = -1f
        private var syncedBaseSpm = 22f
        private val autoSyncIntervals = FloatArray(48)
        private var autoSyncCount = 0
        private var autoSyncLastCatchTime = -1f

        // Rowing / Handle tracking
        private var isActivelyRowing = false
        private var lastActivityTime = -10f
        private var prevHandleDriving = false
        private var prevStrokeCount = 0
        private var lastCatchGradedTime = -10f
        private var lastDriveEndTime = -10f
        private var lastDriveDuration = 0.7f
        private var awaitingRecoveryGrade = false
        private var smoothHandlePos = 0f
        private var syncGlow = 0f
        private var visualIsDriving = false
        private var activePrevBeatTime = 0f
        private var activeNextBeatTime = 1.6f
        private var activeNextBeat: BeatNode? = null

        // Simulator synthetic handle phase
        private var simStrokePhase = 0f
        private var simPrevDriving = false

        // Visual feedback animations
        private var drumBounce = 0f
        private var drumGlow = 0f
        private var drumGlowColor = Color.parseColor("#FBBF24")
        private var canoeSurgeX = 0f
        private var canoeWakeEnergy = 0f
        private var lastGradeText = "PULL TO START"
        private var lastGradeColor = Color.parseColor("#FDE68A")
        private var lastGradeTimer = 0f
        private var lightningAlpha = 0f
        private var nextLightningTime = 4f
        private var thunderDragActiveUntil = -1f

        init {
            val rng = Random(7741)
            for (i in starX.indices) {
                starX[i] = rng.nextFloat()
                starY[i] = rng.nextFloat() * 0.42f
                starPhase[i] = rng.nextFloat() * 6.28f
            }
            for (e in embers) {
                e.x = rng.nextFloat()
                e.y = 0.15f + rng.nextFloat() * 0.75f
                e.vx = -0.025f - rng.nextFloat() * 0.045f
                e.vy = -0.008f - rng.nextFloat() * 0.015f
                e.phase = rng.nextFloat() * 6.28f
                e.size = 2f + rng.nextFloat() * 2.5f
            }
            resetGame()
        }

        fun accuracyPct(): Int = if (totalGraded == 0) -1 else ((totalOnBeat * 100f) / totalGraded).toInt()

        fun currentTargetSpmInt(): Int = activeTargetSpm.toInt().coerceIn(18, 30)

        fun applyManualSpmOverride(newSpm: Float) {
            val clamped = newSpm.coerceIn(18f, 30f)
            syncedBaseSpm = clamped
            activeTargetSpm = clamped
            if (cadenceMode == CadenceMode.AUTO_SYNC) {
                autoSyncLocked = true
            }
        }

        fun startLoop() {
            if (runningLoop) return
            runningLoop = true
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }

        fun stopLoop() {
            runningLoop = false
            Choreographer.getInstance().removeFrameCallback(this)
        }

        fun resetGame() {
            score = 0
            streak = 0
            bestStreak = 0
            flowMultiplier = 1
            powerSurgesHit = 0
            flowEnergy = 0f
            totalGraded = 0
            totalOnBeat = 0
            stageMetersProgress = 0f
            stageBeatsCompleted = 0
            songTime = 0f
            nextBeatId = 1
            activeTargetSpm = computeDesiredSpm()
            nextSpawnBeatTime = 1.4f
            autoSyncLocked = false
            pendingAutoSyncLock = false
            autoSyncStartSec = -1f
            syncedBaseSpm = 22f
            autoSyncCount = 0
            autoSyncLastCatchTime = -1f
            isActivelyRowing = false
            lastActivityTime = -10f
            lastCatchGradedTime = -10f
            awaitingRecoveryGrade = false
            thunderDragActiveUntil = -1f
            syncGlow = 0f
            activePrevBeatTime = 0f
            activeNextBeatTime = 1.4f
            activeNextBeat = null
            lastGradeText = if (cadenceMode == CadenceMode.AUTO_SYNC) "WARM-UP SYNC (1:00) — PULL TO BEGIN" else "PULL HANDLE TO START"
            lastGradeColor = Color.parseColor("#FDE68A")
            lastGradeTimer = 0f
            for (b in beats) b.active = false
            for (r in ripples) r.active = false
            for (s in sparks) s.active = false
            for (c in callouts) c.active = false
            cachedStageIdx = -1
            invalidate()
        }

        fun prepareTutorialStep(step: Int) {
            for (b in beats) b.active = false
            activeTargetSpm = 24f
            val period = beatPeriodSec()
            nextSpawnBeatTime = songTime + period * 0.7f
            if (step == 2) {
                // Spawn an immediately visible Amber Power Ring preview!
                val slot = beats[0]
                slot.active = true
                slot.beatId = nextBeatId++
                slot.targetTime = songTime + period * 1.1f
                slot.isPower = true
                slot.isThunder = false
                slot.graded = false
                slot.guidePlayed = false
                slot.recoveryCuePlayed = false
                slot.pendingWattVerify = false
                nextSpawnBeatTime = slot.targetTime + period
            }
        }

        fun onStageChanged(@Suppress("UNUSED_PARAMETER") stage: RiverStage, manualJump: Boolean) {
            stageMetersProgress = 0f
            stageBeatsCompleted = 0
            cachedStageIdx = -1
            thunderDragActiveUntil = -1f
            activeTargetSpm = computeDesiredSpm()
            if (manualJump) {
                for (b in beats) {
                    if (b.active && b.targetTime > songTime + 0.35f) b.active = false
                }
                nextSpawnBeatTime = songTime + beatPeriodSec()
            }
            invalidate()
        }

        fun onCadenceModeChanged(mode: CadenceMode) {
            if (mode == CadenceMode.AUTO_SYNC) {
                if (!autoSyncLocked) {
                    autoSyncStartSec = -1f
                    autoSyncCount = 0
                    autoSyncLastCatchTime = -1f
                    syncedBaseSpm = steadyTargetSpm.toFloat().coerceIn(18f, 28f)
                    activeTargetSpm = syncedBaseSpm
                    lastGradeText = "WARM-UP SYNC (1:00) — ROW NATURALLY"
                    lastGradeColor = Color.parseColor("#38BDF8")
                    lastGradeTimer = 3.0f
                }
            } else if (mode == CadenceMode.STEADY) {
                steadyTargetSpm = Math.round(activeTargetSpm).coerceIn(18, 30)
                syncedBaseSpm = steadyTargetSpm.toFloat()
                activeTargetSpm = syncedBaseSpm
            } else {
                activeTargetSpm = computeDesiredSpm()
            }
        }

        fun onTargetSpmAdjusted() {
            activeTargetSpm = computeDesiredSpm()
        }

        fun onMetricsTick(deltaMeters: Float, @Suppress("UNUSED_PARAMETER") m: RowingMetrics) {
            if (runPhase == RunPhase.PLAYING && deltaMeters > 0f) {
                sessionMeters += deltaMeters
                stageMetersProgress += deltaMeters
                // In Open-Ended mode, stages advance smoothly by distance/beats in ALL cadence modes!
                if (selectedDuration == SessionDuration.OPEN &&
                    currentStage != RiverStage.THUNDER
                ) {
                    if (stageMetersProgress >= currentStage.stageMetersTarget || stageBeatsCompleted >= 28) {
                        val nextIdx = (currentStage.index + 1).coerceAtMost(RiverStage.THUNDER.index)
                        enterStage(RiverStage.values()[nextIdx], manualJump = false)
                    }
                }
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN && (runPhase == RunPhase.PLAYING || runPhase == RunPhase.TUTORIAL)) {
                val dx = event.x - drumCx
                val dy = event.y - drumCy
                if (dx * dx + dy * dy <= (drumRadius * 1.45f) * (drumRadius * 1.45f)) {
                    onPlayerCatchDetected(
                        wattsNow = max(liveWatts, currentStage.powerWattThreshold + 10),
                        fromTapPreview = true
                    )
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!runningLoop) return
            val dt = if (lastFrameNs == 0L) {
                0.016f
            } else {
                ((frameTimeNanos - lastFrameNs) / 1_000_000_000.0).toFloat().coerceIn(0.004f, 0.05f)
            }
            lastFrameNs = frameTimeNanos

            stepSimulation(dt)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }

        private fun beatPeriodSec(): Float = 60f / activeTargetSpm.coerceIn(16f, 34f)

        private fun computeDesiredSpm(): Float {
            if (runPhase == RunPhase.TUTORIAL) return 22f
            return when (cadenceMode) {
                CadenceMode.STEADY -> steadyTargetSpm.toFloat().coerceIn(18f, 30f)
                CadenceMode.AUTO_SYNC -> {
                    // Exact whole-number SPM locked consistently to your 1-min practice pace (zero auto-drift!)
                    Math.round(syncedBaseSpm).coerceIn(18, 30).toFloat()
                }
                CadenceMode.BUILD_2 -> {
                    // Whole-number +0 on Stages 1-2, clean +2 whole-number lift on Stages 3-4
                    val base = Math.round(syncedBaseSpm).coerceIn(18, 28)
                    val lift = if (currentStage.index >= 2) 2 else 0
                    (base + lift).coerceIn(18, 30).toFloat()
                }
            }
        }

        private fun stepSimulation(dt: Float) {
            animTime += dt
            songTime += dt

            // Snap cleanly to whole-number target SPM so the drum matches your top-bar RHYTHM readout exactly!
            activeTargetSpm = computeDesiredSpm()

            // Timed Session Clock & Auto-Stage Scaling (5m / 15m / 30m)
            if (runPhase == RunPhase.PLAYING && sessionTimerStarted) {
                sessionElapsedSec += dt
                val totalSec = selectedDuration.seconds
                if (totalSec > 0) {
                    if (!manualStageJumpInTimed) {
                        val frac = (sessionElapsedSec / totalSec).coerceIn(0f, 0.999f)
                        val expectedStageIdx = (frac * 4f).toInt().coerceIn(0, 3)
                        if (expectedStageIdx > currentStage.index) {
                            enterStage(RiverStage.values()[expectedStageIdx], manualJump = false)
                        }
                    }
                    if (sessionElapsedSec >= totalSec) {
                        triggerJourneyComplete()
                        return
                    }
                }
            }

            // 60-second Warm-Up Auto-Sync: arm lock at 60s so it snaps cleanly on your NEXT real Catch (never mid-stroke!)
            if (runPhase == RunPhase.PLAYING &&
                cadenceMode == CadenceMode.AUTO_SYNC &&
                !autoSyncLocked &&
                !pendingAutoSyncLock &&
                autoSyncStartSec >= 0f &&
                (songTime - autoSyncStartSec) >= 60f
            ) {
                pendingAutoSyncLock = true
                lastGradeText = "SYNC READY — NEXT PULL STARTS!"
                lastGradeColor = Color.parseColor("#4ADE80")
                lastGradeTimer = 2.5f
            }

            // 1) Poll 60 Hz handle telemetry (or synthesize smooth 1:2 strokes in SIM mode)
            val nowMs = System.currentTimeMillis()
            val handleFresh = !liveIsSim && (nowMs - LiveTelemetryBus.handleUpdatedAtMs) < 2000L

            if (runPhase == RunPhase.PLAYING || runPhase == RunPhase.TUTORIAL) {
                if (handleFresh) {
                    val hPos = LiveTelemetryBus.handlePosNorm.coerceIn(0f, 1f)
                    val hDriving = LiveTelemetryBus.handleIsDriving
                    val hStrokeCount = LiveTelemetryBus.handleStrokeCount
                    val hWatts = max(liveWatts, LiveTelemetryBus.handleDriveWatts.toInt())

                    // Ultra-snappy 1:1 60 Hz tracking (zero sluggish lag!)
                    smoothHandlePos += (hPos - smoothHandlePos) * (dt * 45f).coerceAtMost(0.92f)
                    visualIsDriving = hDriving

                    // Listen ONLY to the true 60 Hz Catch edge (never double-trigger on Finish ds2 strokeCount!)
                    val catchEdge = hDriving && !prevHandleDriving && (hWatts >= 12 || hPos < 0.45f)

                    if (catchEdge) {
                        onPlayerCatchDetected(hWatts, fromTapPreview = false)
                    }

                    if (!hDriving && prevHandleDriving) {
                        lastDriveEndTime = songTime
                        lastDriveDuration = (songTime - lastCatchGradedTime).coerceIn(0.35f, 1.6f)
                        awaitingRecoveryGrade = true
                    }

                    if (hDriving || hWatts >= 15) {
                        lastActivityTime = songTime
                        isActivelyRowing = true
                    }

                    prevHandleDriving = hDriving
                    prevStrokeCount = hStrokeCount
                } else if (liveSpm >= 10 || liveWatts >= 15) {
                    val effSpm = liveSpm.coerceIn(16, 36).toFloat()
                    val strokeSec = 60f / effSpm
                    simStrokePhase += dt / strokeSec
                    val wrapped = simStrokePhase >= 1f
                    if (wrapped) simStrokePhase -= 1f

                    val drivingNow = simStrokePhase < 0.34f
                    val targetPos = if (drivingNow) {
                        (simStrokePhase / 0.34f).coerceIn(0f, 1f)
                    } else {
                        (1f - (simStrokePhase - 0.34f) / 0.66f).coerceIn(0f, 1f)
                    }
                    smoothHandlePos += (targetPos - smoothHandlePos) * (dt * 20f).coerceAtMost(1f)
                    visualIsDriving = drivingNow
                    lastActivityTime = songTime
                    isActivelyRowing = true

                    if (wrapped) {
                        onPlayerCatchDetected(liveWatts.coerceAtLeast(110), fromTapPreview = false)
                    }
                    if (!drivingNow && simPrevDriving) {
                        lastDriveEndTime = songTime
                        lastDriveDuration = strokeSec * 0.34f
                        awaitingRecoveryGrade = true
                    }
                    simPrevDriving = drivingNow
                } else {
                    smoothHandlePos += (0f - smoothHandlePos) * (dt * 5f).coerceAtMost(1f)
                    visualIsDriving = false
                    if (songTime - lastActivityTime > 4.8f) {
                        isActivelyRowing = false
                    }
                }
            } else {
                smoothHandlePos += (0f - smoothHandlePos) * (dt * 5f).coerceAtMost(1f)
                visualIsDriving = false
            }

            // 2) Spawn upcoming beat rings
            val period = beatPeriodSec()
            val lookahead = period * 2.5f
            while (nextSpawnBeatTime <= songTime + lookahead) {
                spawnBeat(nextSpawnBeatTime)
                nextSpawnBeatTime += period
            }

            // 3) Advance beats & resolve exact [prevBeat -> nextBeat] timeline for 0ms ring/ball lock
            var wantThunderDrag = false
            var latestPrevT = -Float.MAX_VALUE
            var earliestNextT = Float.MAX_VALUE
            var earliestNextNode: BeatNode? = null

            for (b in beats) {
                if (!b.active) continue
                val timeUntil = b.targetTime - songTime

                if (b.targetTime <= songTime && b.targetTime > latestPrevT) {
                    latestPrevT = b.targetTime
                }
                if (b.targetTime > songTime && b.targetTime < earliestNextT) {
                    earliestNextT = b.targetTime
                    earliestNextNode = b
                }

                // ONLY ONE CLEAN DRUMBEAT AT THE START OF EACH STROKE!
                // During the 1-min free warm-up (!autoSyncLocked), stay silent on un-synced guide beats
                // (we play the crisp drum right on YOUR catch instead so it never drifts into recovery!).
                // Once locked (or in Steady/Tutorial), pre-fire by effectiveAudioLeadMs() (auto 220ms for
                // Bluetooth earbuds or 45ms for console speakers) so the drum lands right on your catch!
                val audioLeadSec = (effectiveAudioLeadMs() / 1000f).coerceIn(0f, 0.45f)
                if (!b.guidePlayed && timeUntil <= audioLeadSec) {
                    b.guidePlayed = true
                    val shouldHearGuide = (runPhase == RunPhase.PLAYING && isActivelyRowing && !autoSyncWaiting()) ||
                        (runPhase == RunPhase.TUTORIAL)
                    if (shouldHearGuide) {
                        val sfx = when {
                            b.isThunder -> RiverDrumAudioEngine.DrumSfx.BEAT_THUNDER
                            b.isPower -> RiverDrumAudioEngine.DrumSfx.BEAT_POWER
                            else -> RiverDrumAudioEngine.DrumSfx.BEAT_STEADY
                        }
                        audioEngine.play(sfx)
                    }
                    if (b.isThunder) {
                        lightningAlpha = 0.55f
                    }
                }
                if (timeUntil in -0.02f..0.02f) {
                    drumBounce = max(drumBounce, if (b.isPower) 0.55f else 0.32f)
                }

                if (runPhase == RunPhase.PLAYING &&
                    b.isThunder && currentStage.dynamicDragAllowed && advancedDragEnabled && isActivelyRowing
                ) {
                    if (timeUntil in -0.95f..0.48f) {
                        wantThunderDrag = true
                    }
                }

                if (b.pendingWattVerify && runPhase == RunPhase.PLAYING) {
                    val curW = max(liveWatts, LiveTelemetryBus.handleDriveWatts.toInt())
                    if (curW > b.peakWattsSeen) b.peakWattsSeen = curW
                    if (timeUntil < -0.55f || !visualIsDriving) {
                        b.pendingWattVerify = false
                        if (b.peakWattsSeen >= currentStage.powerWattThreshold) {
                            val bonus = (160 * flowMultiplier)
                            score += bonus
                            powerSurgesHit++
                            canoeSurgeX = 1f
                            canoeWakeEnergy = 1f
                            val tag = if (b.isThunder) "⚡ THUNDER SURGE! +$bonus" else "🔥 POWER WAVE! +$bonus"
                            spawnCallout(tag, drumCx, drumCy - drumRadius - 36f, Color.parseColor("#FDE047"), big = true)
                            spawnRipple(drumCx, drumCy, drumRadius * 2.5f, Color.parseColor("#F59E0B"), 6f)
                            spawnBurst(drumCx, drumCy, 20, Color.parseColor("#FDE047"))
                        }
                    }
                }

                if (!b.graded && timeUntil < -0.46f) {
                    b.graded = true
                    if (runPhase == RunPhase.PLAYING && isActivelyRowing && !autoSyncWaiting()) {
                        totalGraded++
                        streak = 0
                        flowEnergy = (flowEnergy - 28f).coerceAtLeast(0f)
                        recomputeFlow()
                        lastGradeText = "MISSED BEAT"
                        lastGradeColor = Color.parseColor("#FB7185")
                        lastGradeTimer = 0.9f
                    }
                }

                if (timeUntil < -period * 1.15f) {
                    b.active = false
                }
            }

            // Lock exact prevBeat -> nextBeat anchors so outer ring & pacer ball stay 100% synchronized
            activeNextBeat = earliestNextNode
            activeNextBeatTime = if (earliestNextT < Float.MAX_VALUE) earliestNextT else (songTime + period)
            activePrevBeatTime = if (latestPrevT > -Float.MAX_VALUE) latestPrevT else (activeNextBeatTime - period)

            if (runPhase == RunPhase.PLAYING && currentStage.dynamicDragAllowed && advancedDragEnabled) {
                if (wantThunderDrag || songTime < thunderDragActiveUntil) {
                    requestAdvancedDrag(baseUserDrag + 14)
                } else if (lastRequestedDrag != baseUserDrag && lastRequestedDrag >= 0) {
                    requestAdvancedDrag(baseUserDrag)
                }
            }

            // Smooth real-time Sync Glow between YOUR inner bar and the PACE outer bar!
            val syncInterval = (activeNextBeatTime - activePrevBeatTime).coerceAtLeast(1.8f)
            val syncDriveDur = min(0.75f, syncInterval * 0.32f)
            val syncWaitDur = (syncInterval * 0.16f).coerceIn(0.28f, 0.48f)
            val syncDriveEnd = (syncDriveDur / syncInterval).coerceIn(0.22f, 0.34f)
            val syncReturnEnd = (1f - (syncWaitDur / syncInterval)).coerceIn(syncDriveEnd + 0.38f, 0.88f)
            val syncPhase = ((songTime - activePrevBeatTime) / syncInterval).coerceIn(0f, 1f)
            val curIdealPos = when {
                syncPhase < syncDriveEnd -> {
                    val d = (syncPhase / syncDriveEnd).coerceIn(0f, 1f)
                    (d * d * (3f - 2f * d)).coerceIn(0f, 1f)
                }
                syncPhase < syncReturnEnd -> {
                    val rf = ((syncPhase - syncDriveEnd) / (syncReturnEnd - syncDriveEnd)).coerceIn(0f, 1f)
                    val eo = 1f - (1f - rf) * (1f - rf)
                    (1f - (0.65f * eo + 0.35f * rf)).coerceIn(0f, 1f)
                }
                else -> 0f
            }
            val barsInSync = isActivelyRowing && abs(smoothHandlePos - curIdealPos) <= 0.15f
            syncGlow = if (barsInSync) {
                (syncGlow + dt * 5.5f).coerceAtMost(1f)
            } else {
                (syncGlow - dt * 4.5f).coerceAtLeast(0f)
            }

            // 4) Update canoe, river scroll, ripples, sparks, embers, lightning
            val speed = if (isActivelyRowing && runPhase != RunPhase.SETUP) {
                70f + (liveWatts * 0.72f) + canoeSurgeX * 120f + (flowMultiplier - 1) * 18f
            } else {
                28f
            }
            scrollDist += speed * dt
            drumBounce = (drumBounce - dt * 2.8f).coerceAtLeast(0f)
            drumGlow = (drumGlow - dt * 2.1f).coerceAtLeast(0f)
            canoeSurgeX = (canoeSurgeX - dt * 1.4f).coerceAtLeast(0f)
            canoeWakeEnergy = (canoeWakeEnergy - dt * 0.55f).coerceAtLeast(if (isActivelyRowing) 0.25f else 0f)
            if (lastGradeTimer > 0f) lastGradeTimer = (lastGradeTimer - dt).coerceAtLeast(0f)

            if (palettes[currentStage.index].hasStorm) {
                if (animTime >= nextLightningTime) {
                    lightningAlpha = 0.42f + Random.nextFloat() * 0.28f
                    nextLightningTime = animTime + 4.5f + Random.nextFloat() * 6.5f
                }
            }
            lightningAlpha = (lightningAlpha - dt * 2.4f).coerceAtLeast(0f)

            for (r in ripples) {
                if (!r.active) continue
                r.radius += (r.maxRadius * 0.95f) * dt
                r.alpha = (1f - r.radius / r.maxRadius).coerceIn(0f, 1f)
                if (r.radius >= r.maxRadius) r.active = false
            }

            for (s in sparks) {
                if (!s.active) continue
                s.life += dt
                s.x += s.vx * dt
                s.y += s.vy * dt
                s.vy += 120f * dt
                if (s.life >= s.maxLife) s.active = false
            }

            for (c in callouts) {
                if (!c.active) continue
                c.life += dt
                c.y -= 42f * dt
                if (c.life >= 1.25f) c.active = false
            }

            for (e in embers) {
                e.x += e.vx * dt * (1f + speed * 0.004f)
                e.y += e.vy * dt + sin(animTime * 1.8f + e.phase).toFloat() * 0.006f * dt
                if (e.x < -0.05f) {
                    e.x = 1.05f
                    e.y = 0.15f + Random.nextFloat() * 0.72f
                }
                if (e.y < 0.05f) e.y = 0.85f
            }
        }

        private fun autoSyncWaiting(): Boolean =
            cadenceMode == CadenceMode.AUTO_SYNC && !autoSyncLocked

        private fun spawnBeat(targetT: Float) {
            val slot = beats.firstOrNull { !it.active } ?: return
            val id = nextBeatId++
            val pEvery = if (runPhase == RunPhase.TUTORIAL) {
                if (tutorialStep == 2) 2 else 0
            } else {
                currentStage.powerBeatEvery
            }
            val isPower = pEvery > 0 && (id % pEvery == 0)
            val isThunder = isPower && currentStage.dynamicDragAllowed && runPhase == RunPhase.PLAYING

            slot.active = true
            slot.beatId = id
            slot.targetTime = targetT
            slot.isPower = isPower
            slot.isThunder = isThunder
            slot.graded = false
            slot.guidePlayed = false
            slot.recoveryCuePlayed = false
            slot.pendingWattVerify = false
            slot.peakWattsSeen = 0
        }

        private fun onPlayerCatchDetected(wattsNow: Int, fromTapPreview: Boolean) {
            // 1.15s refractory debounce guarantees Finish packets or bounce jitter can never double-trigger
            if (!fromTapPreview && (songTime - lastCatchGradedTime) < 1.15f) return

            // Interactive Tutorial Live Pull Handling!
            if (runPhase == RunPhase.TUTORIAL) {
                handleTutorialPull(fromTapPreview)
                return
            }

            if (runPhase != RunPhase.PLAYING) return

            // Start the 5/15/30 min session clock cleanly on the user's very first real pull!
            if (!sessionTimerStarted && !fromTapPreview) {
                sessionTimerStarted = true
            }

            val wasIdle = !isActivelyRowing && !fromTapPreview
            isActivelyRowing = true
            lastActivityTime = songTime

            // During the 60s Warm-Up Auto-Sync, record valid full-stroke gaps (1.9s..4.2s)
            // Once 60s passes (pendingAutoSyncLock), lock cleanly RIGHT ON THIS REAL CATCH!
            if (cadenceMode == CadenceMode.AUTO_SYNC && !autoSyncLocked && !fromTapPreview) {
                if (autoSyncStartSec < 0f) {
                    autoSyncStartSec = songTime
                    alignBeatsFromNow(compensateLatency = true, markCurrentGraded = true)
                }
                if (autoSyncLastCatchTime > 0f) {
                    val gap = songTime - autoSyncLastCatchTime
                    if (gap in 1.9f..4.2f && autoSyncCount < autoSyncIntervals.size) {
                        autoSyncIntervals[autoSyncCount++] = gap
                        if (autoSyncCount >= 3) {
                            syncedBaseSpm = computeSafeMedianAutoSyncSpm()
                            refreshControlPills()
                        }
                    }
                }
                autoSyncLastCatchTime = songTime
                lastCatchGradedTime = songTime

                if (pendingAutoSyncLock) {
                    pendingAutoSyncLock = false
                    val locked = computeSafeMedianAutoSyncSpm()
                    syncedBaseSpm = locked
                    steadyTargetSpm = locked.toInt()
                    activeTargetSpm = locked
                    autoSyncLocked = true
                    alignBeatsFromNow(compensateLatency = true, markCurrentGraded = true)
                    lastGradeText = "LOCKED AT ${locked.toInt()} SPM — GO!"
                    lastGradeColor = Color.parseColor("#4ADE80")
                    lastGradeTimer = 2.2f
                    drumBounce = 0.95f
                    drumGlow = 0.95f
                    drumGlowColor = Color.parseColor("#4ADE80")
                    audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_POWER)
                    spawnRipple(drumCx, drumCy, drumRadius * 2.15f, Color.parseColor("#4ADE80"), 5f)
                    refreshControlPills()
                    showBanner("🧭 1-Min Sync Complete — Locked at ${locked.toInt()} SPM (tap −/+ anytime)", "#4ADE80")
                    return
                }

                // During 1-min free warm-up, play ONE crisp drumbeat right on YOUR catch so it's always on your pull!
                val remSec = (60f - (songTime - autoSyncStartSec)).coerceAtLeast(0f)
                lastGradeText = "WARM-UP SYNC  •  ${formatClock(remSec.toDouble())} LEFT"
                lastGradeColor = Color.parseColor("#38BDF8")
                lastGradeTimer = 1.6f
                drumBounce = 0.78f
                drumGlow = 0.75f
                drumGlowColor = Color.parseColor("#38BDF8")
                canoeSurgeX = max(canoeSurgeX, 0.45f)
                canoeWakeEnergy = 0.9f
                audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_STEADY)
                spawnRipple(drumCx, drumCy, drumRadius * 1.95f, Color.parseColor("#38BDF8"), 4f)
                return
            }

            if (wasIdle) {
                alignBeatsFromNow(compensateLatency = !fromTapPreview, markCurrentGraded = false)
            }

            if (awaitingRecoveryGrade && !fromTapPreview) {
                awaitingRecoveryGrade = false
                val recSec = (songTime - lastDriveEndTime).coerceAtLeast(0.1f)
                val dr = if (liveDrRatio > 0.2) liveDrRatio else (recSec / lastDriveDuration).toDouble()
                if (dr in 1.55..3.1) {
                    val glideBonus = 40 * flowMultiplier
                    score += glideBonus
                    flowEnergy = (flowEnergy + 9f).coerceAtMost(100f)
                    recomputeFlow()
                    spawnCallout("GLIDE +$glideBonus", drumCx + drumRadius + 56f, drumCy + 10f, Color.parseColor("#34D399"), big = false)
                }
            }

            lastCatchGradedTime = songTime

            // Compensate ~80ms physical catch-detection latency on the rower's serial handle sensor
            val effectiveCatchTime = if (fromTapPreview) songTime else (songTime - 0.08f)

            var bestBeat: BeatNode? = null
            var bestAbs = Float.MAX_VALUE
            for (b in beats) {
                if (!b.active || b.graded) continue
                val d = abs(effectiveCatchTime - b.targetTime)
                if (d < bestAbs) {
                    bestAbs = d
                    bestBeat = b
                }
            }

            if (bestBeat == null || bestAbs > 0.78f) {
                drumBounce = 0.45f
                if (fromTapPreview) audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_STEADY)
                spawnRipple(drumCx, drumCy, drumRadius * 1.5f, Color.parseColor("#94A3B8"), 2.5f)
                return
            }

            val signedErr = effectiveCatchTime - bestBeat.targetTime
            bestBeat.graded = true
            totalGraded++

            when {
                bestAbs <= 0.24f -> {
                    totalOnBeat++
                    streak++
                    if (streak > bestStreak) bestStreak = streak
                    stageBeatsCompleted++
                    flowEnergy = (flowEnergy + 18f).coerceAtMost(100f)
                    recomputeFlow()

                    val pts = 150 * flowMultiplier
                    score += pts
                    drumBounce = 1.0f
                    drumGlow = 1.0f
                    drumGlowColor = if (bestBeat.isPower) Color.parseColor("#F59E0B") else Color.parseColor("#34D399")
                    canoeSurgeX = max(canoeSurgeX, 0.65f)
                    canoeWakeEnergy = 1f

                    lastGradeText = if (bestBeat.isThunder) "⚡ THUNDER PERFECT!" else if (bestBeat.isPower) "🔥 POWER PERFECT!" else "PERFECT!"
                    lastGradeColor = Color.parseColor("#4ADE80")
                    lastGradeTimer = 1.15f

                    if (bestBeat.isPower) {
                        bestBeat.pendingWattVerify = true
                        bestBeat.peakWattsSeen = wattsNow
                        if (bestBeat.isThunder) {
                            thunderDragActiveUntil = songTime + 0.85f
                        }
                    }

                    if (fromTapPreview) audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_STEADY)
                    spawnRipple(drumCx, drumCy, drumRadius * 2.25f, drumGlowColor, 5f)
                    spawnBurst(drumCx, drumCy, if (bestBeat.isPower) 18 else 11, drumGlowColor)
                    spawnCallout("+$pts", drumCx, drumCy - drumRadius - 10f, Color.parseColor("#4ADE80"), big = true)
                }

                bestAbs <= 0.44f -> {
                    totalOnBeat++
                    streak++
                    if (streak > bestStreak) bestStreak = streak
                    stageBeatsCompleted++
                    flowEnergy = (flowEnergy + 10f).coerceAtMost(100f)
                    recomputeFlow()

                    val pts = 90 * flowMultiplier
                    score += pts
                    drumBounce = 0.72f
                    drumGlow = 0.65f
                    drumGlowColor = Color.parseColor("#38BDF8")
                    canoeSurgeX = max(canoeSurgeX, 0.35f)

                    lastGradeText = "GREAT"
                    lastGradeColor = Color.parseColor("#38BDF8")
                    lastGradeTimer = 0.95f

                    if (bestBeat.isPower) {
                        bestBeat.pendingWattVerify = true
                        bestBeat.peakWattsSeen = wattsNow
                    }

                    if (fromTapPreview) audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_STEADY)
                    spawnRipple(drumCx, drumCy, drumRadius * 1.85f, Color.parseColor("#38BDF8"), 3.5f)
                    spawnCallout("GREAT +$pts", drumCx, drumCy - drumRadius - 10f, Color.parseColor("#38BDF8"), big = false)
                }

                else -> {
                    streak = 0
                    flowEnergy = (flowEnergy - 16f).coerceAtLeast(0f)
                    recomputeFlow()

                    val pts = 30
                    score += pts
                    drumBounce = 0.42f
                    drumGlow = 0.35f
                    drumGlowColor = Color.parseColor("#FB923C")

                    val hint = if (signedErr < 0f) "EARLY" else "LATE"
                    lastGradeText = hint
                    lastGradeColor = Color.parseColor("#FB923C")
                    lastGradeTimer = 0.95f

                    if (fromTapPreview) audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_STEADY)
                    spawnRipple(drumCx, drumCy, drumRadius * 1.45f, Color.parseColor("#FB923C"), 2.5f)
                    spawnCallout(hint, drumCx, drumCy - drumRadius - 10f, Color.parseColor("#FB923C"), big = false)
                }
            }
        }

        private fun handleTutorialPull(fromTapPreview: Boolean) {
            val prevCatch = lastCatchGradedTime
            lastCatchGradedTime = songTime
            drumBounce = 0.95f
            drumGlow = 0.95f
            drumGlowColor = Color.parseColor("#4ADE80")
            canoeSurgeX = 0.7f
            canoeWakeEnergy = 1f
            if (fromTapPreview) audioEngine.play(RiverDrumAudioEngine.DrumSfx.BEAT_STEADY)
            spawnRipple(drumCx, drumCy, drumRadius * 2.2f, Color.parseColor("#4ADE80"), 5f)
            spawnBurst(drumCx, drumCy, 12, Color.parseColor("#FDE047"))

            // Mark nearest beat graded so it clears smoothly
            beats.filter { it.active && !it.graded }
                .minByOrNull { abs(songTime - it.targetTime) }
                ?.let { it.graded = true }

            when (tutorialStep) {
                0 -> {
                    tutorialCatchesHit++
                    lastGradeText = "NICE CATCH! ($tutorialCatchesHit/2)"
                    lastGradeColor = Color.parseColor("#4ADE80")
                    lastGradeTimer = 1.2f
                    spawnCallout("NICE CATCH!", drumCx, drumCy - drumRadius - 10f, Color.parseColor("#4ADE80"), big = true)
                    renderTutorialCard()
                    if (tutorialCatchesHit >= 2) {
                        postDelayed({
                            if (runPhase == RunPhase.TUTORIAL && tutorialStep == 0) {
                                tutorialStep = 1
                                tutorialGlideDone = false
                                prepareTutorialStep(1)
                                renderTutorialCard()
                            }
                        }, 900L)
                    }
                }
                1 -> {
                    val gapSec = songTime - prevCatch
                    if (fromTapPreview || gapSec >= 1.5f) {
                        tutorialGlideDone = true
                        lastGradeText = "SMOOTH GLIDE!"
                        lastGradeColor = Color.parseColor("#34D399")
                        lastGradeTimer = 1.2f
                        spawnCallout("SMOOTH GLIDE!", drumCx, drumCy - drumRadius - 10f, Color.parseColor("#34D399"), big = true)
                        renderTutorialCard()
                        postDelayed({
                            if (runPhase == RunPhase.TUTORIAL && tutorialStep == 1) {
                                tutorialStep = 2
                                prepareTutorialStep(2)
                                renderTutorialCard()
                            }
                        }, 1100L)
                    } else {
                        lastGradeText = "TRY A SLOWER RECOVERY!"
                        lastGradeColor = Color.parseColor("#FB923C")
                        lastGradeTimer = 1.1f
                    }
                }
                else -> {
                    // Pulling on Step 3 celebrates power beat & launches straight into the session!
                    spawnCallout("🔥 READY TO ROW!", drumCx, drumCy - drumRadius - 12f, Color.parseColor("#FDE047"), big = true)
                    postDelayed({
                        if (runPhase == RunPhase.TUTORIAL && tutorialStep == 2) {
                            completeTutorialAndBeginSession()
                        }
                    }, 900L)
                }
            }
        }

        private fun computeSafeMedianAutoSyncSpm(): Float {
            if (autoSyncCount <= 0) return if (liveSpm in 18..28) liveSpm.toFloat() else 22f
            val copy = FloatArray(autoSyncCount) { autoSyncIntervals[it] }
            copy.sort()
            val medianGap = copy[copy.size / 2].coerceIn(2.0f, 3.8f)
            val fromGaps = (60f / medianGap).coerceIn(18f, 28f)
            val blended = if (liveSpm in 18..28) {
                (fromGaps * 0.65f + liveSpm * 0.35f).coerceIn(18f, 28f)
            } else {
                fromGaps
            }
            // Snap strictly to an exact whole-number SPM so top bar RHYTHM and drum target match 1:1!
            return Math.round(blended).coerceIn(18, 28).toFloat()
        }

        private fun alignBeatsFromNow(compensateLatency: Boolean = false, markCurrentGraded: Boolean = false) {
            val period = beatPeriodSec()
            val anchorT = if (compensateLatency) (songTime - 0.08f) else songTime
            for (b in beats) b.active = false
            val cur = beats[0]
            cur.active = true
            cur.beatId = nextBeatId++
            cur.targetTime = anchorT
            cur.isPower = false
            cur.isThunder = false
            cur.graded = markCurrentGraded
            cur.guidePlayed = true
            cur.recoveryCuePlayed = false
            cur.pendingWattVerify = false
            nextSpawnBeatTime = anchorT + period
        }

        private fun recomputeFlow() {
            flowMultiplier = when {
                flowEnergy >= 90f -> 5
                flowEnergy >= 68f -> 4
                flowEnergy >= 45f -> 3
                flowEnergy >= 22f -> 2
                else -> 1
            }
        }

        private fun spawnRipple(x: Float, y: Float, maxR: Float, color: Int, strokeW: Float) {
            val r = ripples.firstOrNull { !it.active } ?: ripples[0]
            r.active = true
            r.x = x
            r.y = y
            r.radius = drumRadius * 0.92f
            r.maxRadius = maxR
            r.alpha = 1f
            r.color = color
            r.strokeW = strokeW
        }

        private fun spawnBurst(cx: Float, cy: Float, count: Int, color: Int) {
            var spawned = 0
            for (s in sparks) {
                if (s.active) continue
                val ang = Random.nextFloat() * 6.28318f
                val spd = 90f + Random.nextFloat() * 210f
                s.active = true
                s.x = cx + cos(ang) * drumRadius * 0.85f
                s.y = cy + sin(ang) * drumRadius * 0.85f
                s.vx = cos(ang) * spd
                s.vy = sin(ang) * spd - 45f
                s.life = 0f
                s.maxLife = 0.45f + Random.nextFloat() * 0.35f
                s.size = 3f + Random.nextFloat() * 3.5f
                s.color = color
                spawned++
                if (spawned >= count) break
            }
        }

        private fun spawnCallout(text: String, x: Float, y: Float, color: Int, big: Boolean) {
            val c = callouts.firstOrNull { !it.active } ?: callouts[0]
            c.active = true
            c.text = text
            c.x = x
            c.y = y
            c.life = 0f
            c.color = color
            c.big = big
        }

        private fun ensureShaders(w: Int, h: Int) {
            if (w == cachedW && h == cachedH && cachedStageIdx == currentStage.index) return
            cachedW = w
            cachedH = h
            cachedStageIdx = currentStage.index

            val pal = palettes[currentStage.index]
            val horizonY = h * 0.47f

            skyShader = LinearGradient(
                0f, 0f, 0f, horizonY,
                intArrayOf(pal.skyTop, pal.skyMid, pal.skyHorizon),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            waterShader = LinearGradient(
                0f, horizonY, 0f, h.toFloat(),
                intArrayOf(pal.waterTop, pal.waterBottom),
                null,
                Shader.TileMode.CLAMP
            )

            // Centered, commanding rawhide drum centerpiece
            drumCx = w * 0.5f
            drumCy = h * 0.56f
            drumRadius = (min(w, h) * 0.185f).coerceIn(96f, 148f)

            drumSkinShader = RadialGradient(
                drumCx, drumCy - drumRadius * 0.18f, drumRadius * 1.05f,
                intArrayOf(
                    Color.parseColor("#E9D2A8"),
                    Color.parseColor("#C9A26B"),
                    Color.parseColor("#8F6338")
                ),
                floatArrayOf(0f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        override fun onDraw(canvas: Canvas) {
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return
            ensureShaders(w, h)

            val wf = w.toFloat()
            val hf = h.toFloat()
            val horizonY = hf * 0.47f
            val pal = palettes[currentStage.index]

            // 1) Sky + Lightning
            fillPaint.shader = skyShader
            canvas.drawRect(0f, 0f, wf, horizonY + 2f, fillPaint)
            fillPaint.shader = null

            if (lightningAlpha > 0.01f) {
                fillPaint.color = Color.argb((lightningAlpha * 95f).toInt().coerceIn(0, 120), 216, 180, 254)
                canvas.drawRect(0f, 0f, wf, horizonY, fillPaint)
            }

            // 2) Stars & Sun/Moon
            if (pal.showStars) {
                for (i in starX.indices) {
                    val tw = 0.45f + 0.55f * sin(animTime * 2.1f + starPhase[i]).toFloat()
                    fillPaint.color = Color.argb((tw * 210f).toInt(), 226, 232, 240)
                    canvas.drawCircle(starX[i] * wf, starY[i] * hf, 1.5f + tw * 1.2f, fillPaint)
                }
            }

            val orbX = wf * 0.76f
            val orbY = horizonY * 0.36f
            fillPaint.color = Color.argb(46, Color.red(pal.sunMoonColor), Color.green(pal.sunMoonColor), Color.blue(pal.sunMoonColor))
            canvas.drawCircle(orbX, orbY, 64f, fillPaint)
            fillPaint.color = pal.sunMoonColor
            canvas.drawCircle(orbX, orbY, 30f, fillPaint)
            if (currentStage == RiverStage.RAPIDS) {
                fillPaint.color = pal.skyMid
                canvas.drawCircle(orbX + 12f, orbY - 6f, 26f, fillPaint)
            }

            // 3) Parallax Ridges & Pine Shoreline
            drawParallaxRidges(canvas, wf, horizonY, pal)

            // 4) Mirrored River Water & Current Lines
            fillPaint.shader = waterShader
            canvas.drawRect(0f, horizonY, wf, hf, fillPaint)
            fillPaint.shader = null

            fillPaint.color = Color.argb(38, Color.red(pal.sunMoonColor), Color.green(pal.sunMoonColor), Color.blue(pal.sunMoonColor))
            for (i in 0 until 8) {
                val ry = horizonY + 12f + i * 24f
                val rw = 46f + i * 16f + sin(animTime * 2.4f + i).toFloat() * 14f
                canvas.drawRoundRect(orbX - rw * 0.5f, ry, orbX + rw * 0.5f, ry + 5f, 3f, 3f, fillPaint)
            }

            strokePaint.strokeWidth = 2f
            for (i in 0 until 14) {
                val laneY = horizonY + 18f + (i / 14f) * (hf - horizonY - 26f)
                val segLen = 55f + (i % 4) * 34f
                val speedMult = 0.45f + (i / 14f) * 1.15f
                val xStart = wf - ((scrollDist * speedMult + i * 173f) % (wf + segLen * 2f)) + segLen
                strokePaint.color = Color.argb(36 + (canoeWakeEnergy * 32f).toInt(), 226, 240, 255)
                canvas.drawLine(xStart, laneY, xStart - segLen, laneY, strokePaint)
            }

            // 5) Drum Shockwave Ripples
            for (r in ripples) {
                if (!r.active) continue
                strokePaint.color = Color.argb((r.alpha * 195f).toInt().coerceIn(0, 255), Color.red(r.color), Color.green(r.color), Color.blue(r.color))
                strokePaint.strokeWidth = r.strokeW * (0.4f + r.alpha * 0.6f)
                canvas.drawCircle(r.x, r.y, r.radius, strokePaint)
            }

            // 6) Drifting Canyon Embers
            for (e in embers) {
                val tw = 0.45f + 0.55f * sin(animTime * 3.1f + e.phase).toFloat()
                fillPaint.color = Color.argb((tw * 185f).toInt(), Color.red(pal.emberColor), Color.green(pal.emberColor), Color.blue(pal.emberColor))
                canvas.drawCircle(e.x * wf, e.y * hf, e.size, fillPaint)
            }

            // 7) Centerpiece Rawhide Drum + Contracting Beat Ring + Twin Merging Bars
            if (runPhase != RunPhase.SETUP) {
                drawCenterDrumInstrument(canvas)
            }

            // 9) Sparks & Callouts
            for (s in sparks) {
                if (!s.active) continue
                val a = ((1f - s.life / s.maxLife) * 255f).toInt().coerceIn(0, 255)
                fillPaint.color = Color.argb(a, Color.red(s.color), Color.green(s.color), Color.blue(s.color))
                canvas.drawCircle(s.x, s.y, s.size, fillPaint)
            }

            for (c in callouts) {
                if (!c.active) continue
                val a = ((1f - c.life / 1.25f) * 255f).toInt().coerceIn(0, 255)
                labelPaint.textSize = if (c.big) 24f else 17f
                labelPaint.color = Color.argb(a, 0, 0, 0)
                canvas.drawText(c.text, c.x + 2f, c.y + 2f, labelPaint)
                labelPaint.color = Color.argb(a, Color.red(c.color), Color.green(c.color), Color.blue(c.color))
                canvas.drawText(c.text, c.x, c.y, labelPaint)
            }

            // 10) Stage Header + Countdown Clock (hidden while Tutorial card sits up top)
            if (runPhase == RunPhase.PLAYING) {
                drawStageHeader(canvas, wf)
            }
        }

        private fun drawParallaxRidges(canvas: Canvas, wf: Float, horizonY: Float, pal: StagePalette) {
            tempPath.reset()
            tempPath.moveTo(0f, horizonY)
            val farShift = scrollDist * 0.14f
            val step = 64f
            var x = 0f
            while (x <= wf + step) {
                val wx = x + farShift
                val mesa = if (currentStage == RiverStage.CANYON) {
                    val s = sin(wx * 0.0052f) + 0.55f * sin(wx * 0.0115f)
                    when {
                        s > 0.55f -> 118f
                        s > 0.05f -> 76f
                        else -> 36f
                    }
                } else {
                    62f + 46f * sin(wx * 0.0046f) + 22f * cos(wx * 0.012f)
                }
                tempPath.lineTo(x, horizonY - mesa)
                x += step
            }
            tempPath.lineTo(wf, horizonY)
            tempPath.close()
            fillPaint.color = pal.farRidge
            canvas.drawPath(tempPath, fillPaint)

            tempPath.reset()
            tempPath.moveTo(0f, horizonY)
            val midShift = scrollDist * 0.30f
            x = 0f
            while (x <= wf + step) {
                val wx = x + midShift
                val hVal = 36f + 26f * sin(wx * 0.0078f + 1.3f) + 14f * sin(wx * 0.021f)
                tempPath.lineTo(x, horizonY - hVal)
                x += step
            }
            tempPath.lineTo(wf, horizonY)
            tempPath.close()
            fillPaint.color = pal.midRidge
            canvas.drawPath(tempPath, fillPaint)

            fillPaint.color = pal.shoreColor
            canvas.drawRect(0f, horizonY - 10f, wf, horizonY + 3f, fillPaint)
            val treeSpacing = 44f
            val treeShift = (scrollDist * 0.48f) % treeSpacing
            var tx = -treeShift
            var treeIdx = ((scrollDist * 0.48f) / treeSpacing).toInt()
            while (tx < wf + treeSpacing) {
                val treeH = 20f + ((treeIdx * 37) % 24)
                val treeW = 10f + ((treeIdx * 19) % 7)
                tempPath.reset()
                tempPath.moveTo(tx, horizonY - 6f - treeH)
                tempPath.lineTo(tx - treeW, horizonY - 4f)
                tempPath.lineTo(tx + treeW, horizonY - 4f)
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)
                tx += treeSpacing
                treeIdx++
            }
        }

        private fun drawCenterDrumInstrument(canvas: Canvas) {
            val bounceScale = 1f + drumBounce * 0.08f
            val r = drumRadius * bounceScale

            // Exact 0 ms locked beatPhase from the active [prevBeat -> nextBeat] interval!
            // 3-part natural rowing cycle:
            //   1) Crisp pull (~0.75s): CATCH -> FINISH
            //   2) Smooth return (~1.2-1.5s): FINISH -> CATCH (outer countdown ring shrinks inward!)
            //   3) Calm pause waiting at CATCH (~0.35-0.45s): poised & ready until outer ring touches the rim!
            val interval = (activeNextBeatTime - activePrevBeatTime).coerceAtLeast(1.8f)
            val driveDur = min(0.75f, interval * 0.32f)
            val waitDur = (interval * 0.16f).coerceIn(0.28f, 0.48f)
            val driveEnd = (driveDur / interval).coerceIn(0.22f, 0.34f)
            val returnEnd = (1f - (waitDur / interval)).coerceIn(driveEnd + 0.38f, 0.88f)

            val beatPhase = ((songTime - activePrevBeatTime) / interval).coerceIn(0f, 1f)
            val inDrivePhase = beatPhase < driveEnd
            val inWaitPhase = beatPhase >= returnEnd
            // Ring shrinks steadily across BOTH return + catch-wait so it touches drumRadius at beatPhase == 1.0!
            val ringFrac = if (inDrivePhase) 0f else ((beatPhase - driveEnd) / (1f - driveEnd)).coerceIn(0f, 1f)
            // Guide ball completes its return right at returnEnd, then rests calmly at CATCH during waitPhase!
            val returnFrac = if (inDrivePhase) 0f else ((beatPhase - driveEnd) / (returnEnd - driveEnd)).coerceIn(0f, 1f)

            // Target strike ring sits cleanly OUTSIDE the PACE bar (drumRadius + 38f) so the
            // shrinking countdown ring NEVER cuts across the PACE/YOU bars 200ms early!
            val targetRingR = drumRadius + 38f
            val outerR = targetRingR + 124f

            // Subtle target strike circle framing the outer edge of the PACE track
            strokePaint.color = Color.argb(if (inWaitPhase) 145 else 70, 253, 230, 138)
            strokePaint.strokeWidth = if (inWaitPhase) 2.8f else 1.8f
            canvas.drawCircle(drumCx, drumCy, targetRingR, strokePaint)

            // Outer dashed launch halo (where the single countdown ring starts when recovery begins)
            dashedPaint.color = Color.argb(46, 253, 230, 138)
            dashedPaint.strokeWidth = 1.6f
            canvas.drawCircle(drumCx, drumCy, outerR, dashedPaint)

            // 1) SINGLE CRISP OUTER COUNTDOWN RING — lands on targetRingR at the EXACT millisecond
            //    the drum sounds AND the PACE bar launches from CATCH!
            val nextB = activeNextBeat
            if (!inDrivePhase && nextB != null && !nextB.graded) {
                val ringR = outerR - ringFrac * (outerR - targetRingR)
                val alpha = (90 + ringFrac * 165f).toInt().coerceIn(90, 255)
                val ringCol = when {
                    nextB.isThunder -> Color.parseColor("#C084FC")
                    nextB.isPower -> Color.parseColor("#F59E0B")
                    else -> Color.parseColor("#FDE68A")
                }

                // Soft glowing halo intensifies during the final CATCH-wait countdown ("READY... PULL!")
                val haloWidth = if (nextB.isThunder) 16f else if (nextB.isPower) 13f else (7f + ringFrac * 7f)
                strokePaint.color = Color.argb((alpha * (0.28f + ringFrac * 0.28f)).toInt(), Color.red(ringCol), Color.green(ringCol), Color.blue(ringCol))
                strokePaint.strokeWidth = haloWidth
                canvas.drawCircle(drumCx, drumCy, ringR, strokePaint)

                strokePaint.color = Color.argb(alpha, Color.red(ringCol), Color.green(ringCol), Color.blue(ringCol))
                strokePaint.strokeWidth = if (nextB.isPower) 6f else (3.6f + ringFrac * 2.6f)
                canvas.drawCircle(drumCx, drumCy, ringR, strokePaint)

                if (nextB.isPower && ringFrac in 0.08f..0.92f) {
                    labelPaint.textSize = 13.5f
                    labelPaint.color = ringCol
                    val tag = if (nextB.isThunder) "⚡ THUNDER PULL (${currentStage.powerWattThreshold}W+)" else "🔥 POWER PULL (${currentStage.powerWattThreshold}W+)"
                    canvas.drawText(tag, drumCx, drumCy - ringR - 10f, labelPaint)
                }
            }

            // 2) TWIN PARALLEL CONCENTRIC CURVED BARS (Outer = PACE Guide, Inner = YOUR Live Handle)
            //    When both bars align in sync, the gap between them BRIDGES & IGNITES into one unified glow!
            val userR = drumRadius + 14f
            val guideR = drumRadius + 30f
            val midR = drumRadius + 22f
            val highlightGlide = runPhase == RunPhase.TUTORIAL && tutorialStep == 1

            // Ideal Guide position: crisp ~0.75s pull -> smooth return -> calm READY wait at CATCH
            val idealPos = when {
                inDrivePhase -> {
                    val d = (beatPhase / driveEnd).coerceIn(0f, 1f)
                    (d * d * (3f - 2f * d)).coerceIn(0f, 1f)
                }
                !inWaitPhase -> {
                    val easeOutRec = 1f - (1f - returnFrac) * (1f - returnFrac)
                    val shapedRec = 0.65f * easeOutRec + 0.35f * returnFrac
                    (1f - shapedRec).coerceIn(0f, 1f)
                }
                else -> 0f
            }
            val userPos = smoothHandlePos.coerceIn(0f, 1f)
            val guideSweep = idealPos * 250f
            val userSweep = userPos * 250f

            // Background channel rails (clearly separated tracks!)
            strokePaint.strokeCap = Paint.Cap.ROUND
            tempRect.set(drumCx - guideR, drumCy - guideR, drumCx + guideR, drumCy + guideR)
            strokePaint.color = Color.argb(62, 251, 191, 36)
            strokePaint.strokeWidth = 9.5f
            canvas.drawArc(tempRect, 145f, 250f, false, strokePaint)

            tempRect.set(drumCx - userR, drumCy - userR, drumCx + userR, drumCy + userR)
            strokePaint.color = Color.argb(58, 56, 189, 248)
            strokePaint.strokeWidth = 9.5f
            canvas.drawArc(tempRect, 145f, 250f, false, strokePaint)

            // MERGED SYNC GLOW BAND! Bridges BOTH tracks into ONE blazing luminous ribbon when synced!
            if (syncGlow > 0.04f) {
                val mergedSweep = max(min(guideSweep, userSweep), 6f)
                tempRect.set(drumCx - midR, drumCy - midR, drumCx + midR, drumCy + midR)
                // Wide soft radiant bloom
                strokePaint.color = Color.argb((syncGlow * 125f).toInt().coerceIn(0, 140), 74, 222, 128)
                strokePaint.strokeWidth = 34f
                canvas.drawArc(tempRect, 145f, mergedSweep, false, strokePaint)
                // Bright unified solid bridge filling the gap between both bars!
                strokePaint.color = Color.argb((syncGlow * 215f).toInt().coerceIn(0, 225), 167, 243, 208)
                strokePaint.strokeWidth = 24f
                canvas.drawArc(tempRect, 145f, mergedSweep, false, strokePaint)
            }

            // OUTER BAR: COMPUTER PACE GUIDE (Warm Gold / Amber, glowing emerald when READY at CATCH)
            tempRect.set(drumCx - guideR, drumCy - guideR, drumCx + guideR, drumCy + guideR)
            val guideCol = when {
                syncGlow > 0.6f -> Color.parseColor("#86EFAC")
                inWaitPhase -> Color.parseColor("#4ADE80")
                inDrivePhase -> Color.parseColor("#F59E0B")
                else -> Color.parseColor("#FDE047")
            }
            if (guideSweep > 1f) {
                strokePaint.color = guideCol
                strokePaint.strokeWidth = if (highlightGlide) 11f else 9.5f
                canvas.drawArc(tempRect, 145f, guideSweep, false, strokePaint)
            }

            // INNER BAR: YOUR LIVE 60 Hz HANDLE (Electric Cyan / White — unmistakable vs Gold outer bar!)
            tempRect.set(drumCx - userR, drumCy - userR, drumCx + userR, drumCy + userR)
            val userCol = when {
                syncGlow > 0.6f -> Color.parseColor("#FFFFFF")
                visualIsDriving -> Color.parseColor("#22D3EE")
                else -> Color.parseColor("#38BDF8")
            }
            if (userSweep > 1f) {
                strokePaint.color = userCol
                strokePaint.strokeWidth = if (highlightGlide) 11f else 9.5f
                canvas.drawArc(tempRect, 145f, userSweep, false, strokePaint)
            }
            strokePaint.strokeCap = Paint.Cap.BUTT

            // Leading tip markers + Sync Bridge Beam connecting the two tips when aligned!
            val guideRad = Math.toRadians((145f + guideSweep).toDouble())
            val gxTip = drumCx + (cos(guideRad) * guideR).toFloat()
            val gyTip = drumCy + (sin(guideRad) * guideR).toFloat()

            val userRad = Math.toRadians((145f + userSweep).toDouble())
            val uxTip = drumCx + (cos(userRad) * userR).toFloat()
            val uyTip = drumCy + (sin(userRad) * userR).toFloat()

            if (syncGlow > 0.25f) {
                // Luminous radial beam visually linking YOUR tip to the PACE tip!
                strokePaint.color = Color.argb((syncGlow * 245f).toInt(), 254, 249, 195)
                strokePaint.strokeWidth = 6f + syncGlow * 4f
                strokePaint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(uxTip, uyTip, gxTip, gyTip, strokePaint)
                strokePaint.strokeCap = Paint.Cap.BUTT

                // Shared bright star burst right between the two tips
                val mx = (uxTip + gxTip) * 0.5f
                val my = (uyTip + gyTip) * 0.5f
                fillPaint.color = Color.argb((syncGlow * 170f).toInt(), 253, 224, 71)
                canvas.drawCircle(mx, my, 15f, fillPaint)
                fillPaint.color = Color.argb((syncGlow * 255f).toInt(), 255, 255, 255)
                canvas.drawCircle(mx, my, 6.5f, fillPaint)
            }

            // Outer Gold Guide Tip Cap
            fillPaint.color = guideCol
            canvas.drawCircle(gxTip, gyTip, if (inWaitPhase) 8.5f else 7f, fillPaint)

            // Inner Bright White-Rimmed Cyan Handle Tip Cap
            fillPaint.color = userCol
            canvas.drawCircle(uxTip, uyTip, 7.5f, fillPaint)
            strokePaint.color = Color.WHITE
            strokePaint.strokeWidth = 2.2f
            canvas.drawCircle(uxTip, uyTip, 7.5f, strokePaint)

            // CATCH / READY & FINISH endpoint labels + clear PACE / YOU track labels!
            val catchRad = Math.toRadians(145.0)
            val catchOuterX = drumCx + (cos(catchRad) * (guideR + 12f)).toFloat()
            val catchOuterY = drumCy + (sin(catchRad) * (guideR + 12f)).toFloat()
            val finishRad = Math.toRadians(395.0)
            val finishOuterX = drumCx + (cos(finishRad) * (guideR + 12f)).toFloat()
            val finishOuterY = drumCy + (sin(finishRad) * (guideR + 12f)).toFloat()

            // Pulse CATCH readiness glow while Guide sits poised at CATCH waiting for the ring
            if (inWaitPhase) {
                val waitPulse = ((beatPhase - returnEnd) / (1f - returnEnd)).coerceIn(0f, 1f)
                val cxDot = drumCx + (cos(catchRad) * midR).toFloat()
                val cyDot = drumCy + (sin(catchRad) * midR).toFloat()
                fillPaint.color = Color.argb((110 + waitPulse * 125f).toInt(), 74, 222, 128)
                canvas.drawCircle(cxDot, cyDot, 12f + waitPulse * 9f, fillPaint)
            }

            labelPaint.textSize = 11.5f
            labelPaint.color = if (inWaitPhase) Color.parseColor("#4ADE80") else Color.parseColor("#FDE047")
            canvas.drawText(if (inWaitPhase) "READY" else "CATCH", catchOuterX - 24f, catchOuterY + 14f, labelPaint)
            labelPaint.textSize = 10f
            labelPaint.color = Color.parseColor("#FBBF24")
            canvas.drawText("OUTER: PACE", catchOuterX - 30f, catchOuterY + 28f, labelPaint)
            labelPaint.color = Color.parseColor("#38BDF8")
            canvas.drawText("INNER: YOU", catchOuterX - 30f, catchOuterY + 41f, labelPaint)

            labelPaint.textSize = 11.5f
            labelPaint.color = Color.parseColor("#94A3B8")
            canvas.drawText("FINISH", finishOuterX + 24f, finishOuterY + 14f, labelPaint)

            // Crisp floating "✦ IN SYNC ✦" glow badge right at the apex of the bars when merged!
            if (syncGlow > 0.45f) {
                val syncA = (((syncGlow - 0.45f) / 0.55f) * 255f).toInt().coerceIn(0, 255)
                labelPaint.textSize = 13f
                labelPaint.color = Color.argb(syncA, 134, 239, 172)
                canvas.drawText("✦  IN SYNC  ✦", drumCx, drumCy - guideR - 14f, labelPaint)
            }

            // Drum Rim Glow on Hit
            if (drumGlow > 0.02f) {
                fillPaint.color = Color.argb((drumGlow * 120f).toInt(), Color.red(drumGlowColor), Color.green(drumGlowColor), Color.blue(drumGlowColor))
                canvas.drawCircle(drumCx, drumCy, r + 22f, fillPaint)
            }

            // Rawhide Drum Body & Cedar Rim
            fillPaint.shader = drumSkinShader
            canvas.drawCircle(drumCx, drumCy, r, fillPaint)
            fillPaint.shader = null

            strokePaint.color = Color.argb(85, 92, 45, 22)
            strokePaint.strokeWidth = 2.4f
            canvas.drawCircle(drumCx, drumCy, r * 0.78f, strokePaint)
            strokePaint.color = Color.argb(65, 20, 118, 128)
            strokePaint.strokeWidth = 3f
            canvas.drawCircle(drumCx, drumCy, r * 0.86f, strokePaint)

            fillPaint.color = Color.argb(120, 120, 53, 15)
            for (i in 0 until 8) {
                val a = (i * PI / 4.0)
                val ix = drumCx + (cos(a) * r * 0.82f).toFloat()
                val iy = drumCy + (sin(a) * r * 0.82f).toFloat()
                canvas.drawCircle(ix, iy, 3.6f, fillPaint)
            }

            strokePaint.color = Color.parseColor("#5C3317")
            strokePaint.strokeWidth = 8.5f
            canvas.drawCircle(drumCx, drumCy, r, strokePaint)

            strokePaint.color = Color.parseColor("#FEF3C7")
            strokePaint.strokeWidth = 2.5f
            canvas.drawCircle(drumCx, drumCy, r + 4f, strokePaint)

            // Center Readout inside the Drum
            labelPaint.color = Color.parseColor("#3B1F0E")
            labelPaint.textSize = 13f
            canvas.drawText("TARGET BEAT", drumCx, drumCy - 34f, labelPaint)

            titlePaint.color = Color.parseColor("#2A1308")
            titlePaint.textSize = 40f
            canvas.drawText("${activeTargetSpm.toInt()}", drumCx, drumCy + 6f, titlePaint)

            labelPaint.color = Color.parseColor("#5C3317")
            labelPaint.textSize = 12.5f
            canvas.drawText("STROKES / MIN", drumCx, drumCy + 24f, labelPaint)

            // Live Grade Pill directly below the drum
            val gradeY = drumCy + r + 42f
            if (lastGradeTimer > 0f || !isActivelyRowing) {
                val msg = if (!isActivelyRowing && lastGradeTimer <= 0f) {
                    if (runPhase == RunPhase.TUTORIAL) "PULL HANDLE (OR TAP DRUM) TO TRY IT" else "PULL HANDLE TO START BEAT"
                } else {
                    lastGradeText
                }
                val col = if (!isActivelyRowing && lastGradeTimer <= 0f) Color.parseColor("#FDE68A") else lastGradeColor
                labelPaint.textSize = 17f
                labelPaint.color = Color.argb(190, 0, 0, 0)
                canvas.drawText(msg, drumCx + 2f, gradeY + 2f, labelPaint)
                labelPaint.color = col
                canvas.drawText(msg, drumCx, gradeY, labelPaint)
            }

            // Bottom-left Flow Ring + Compact Glide/Drag Badge (leaving bottom-right clear for big FINISH ROW button!)
            drawFlowRing(canvas, 64f, height - 60f)

            val gx = 216f
            val gy = height - 48f
            fillPaint.color = Color.argb(175, 12, 18, 30)
            canvas.drawRoundRect(gx - 98f, gy - 25f, gx + 102f, gy + 25f, 14f, 14f, fillPaint)
            labelPaint.textSize = 11.5f
            labelPaint.color = Color.parseColor("#CBD5E1")
            val drStr = if (liveDrRatio > 0.2) "1:%.1f".format(liveDrRatio) else "1:2.0"
            canvas.drawText("GLIDE D:R  $drStr", gx + 2f, gy - 4f, labelPaint)
            labelPaint.textSize = 10.5f
            labelPaint.color = if (currentStage.dynamicDragAllowed && advancedDragEnabled) {
                Color.parseColor("#E9D5FF")
            } else {
                Color.parseColor("#94A3B8")
            }
            val dragFooter = if (currentStage.dynamicDragAllowed && advancedDragEnabled) {
                "⚡ STAGE 4 DYNAMIC DRAG"
            } else {
                "DRAG FIXED (STG 4 ADV)"
            }
            canvas.drawText(dragFooter, gx + 2f, gy + 14f, labelPaint)
        }

        private fun drawFlowRing(canvas: Canvas, cx: Float, cy: Float) {
            val radius = 34f
            fillPaint.color = Color.argb(175, 14, 18, 30)
            canvas.drawCircle(cx, cy, radius + 5f, fillPaint)

            val col = when (flowMultiplier) {
                5 -> Color.parseColor("#FDE047")
                4 -> Color.parseColor("#34D399")
                3 -> Color.parseColor("#38BDF8")
                2 -> Color.parseColor("#FDBA74")
                else -> Color.parseColor("#94A3B8")
            }
            strokePaint.color = Color.argb(65, 226, 232, 240)
            strokePaint.strokeWidth = 3.5f
            canvas.drawCircle(cx, cy, radius, strokePaint)

            strokePaint.color = col
            strokePaint.strokeWidth = 4.5f
            tempRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawArc(tempRect, -90f, (flowEnergy / 100f) * 360f, false, strokePaint)

            titlePaint.color = Color.WHITE
            titlePaint.textSize = 22f
            canvas.drawText("${flowMultiplier}×", cx, cy + 5f, titlePaint)
            labelPaint.color = col
            labelPaint.textSize = 9.5f
            canvas.drawText("FLOW", cx, cy + 19f, labelPaint)
        }

        private fun drawStageHeader(canvas: Canvas, wf: Float) {
            val cx = wf * 0.5f
            val pal = palettes[currentStage.index]
            val accent = Color.parseColor(pal.accentHex)

            // Prominent Timer / Mode line right on top
            val timerStr = if (selectedDuration.seconds > 0) {
                val rem = (selectedDuration.seconds - sessionElapsedSec).coerceAtLeast(0f).toDouble()
                val clock = formatClock(rem)
                if (!sessionTimerStarted) "⏱ $clock  (${selectedDuration.shortLabel} • PULL TO START)" else "⏱ $clock LEFT  •  ${selectedDuration.title}"
            } else {
                "♾ OPEN ENDED  •  ${formatClock(sessionElapsedSec.toDouble())}"
            }

            titlePaint.color = Color.argb(245, 255, 250, 240)
            titlePaint.textSize = 23f
            val advTag = if (currentStage.dynamicDragAllowed) "  •  ADVANCED" else ""
            canvas.drawText("Stage ${currentStage.index + 1}: ${currentStage.title}$advTag", cx, 32f, titlePaint)

            labelPaint.color = Color.parseColor("#FDE047")
            labelPaint.textSize = 13.5f
            canvas.drawText(timerStr, cx, 50f, labelPaint)

            // 4-stage node progress bar
            val halfW = min(wf * 0.19f, 185f)
            val x0 = cx - halfW
            val xEnd = cx + halfW
            val trackY = 66f

            strokePaint.color = Color.argb(80, 226, 232, 240)
            strokePaint.strokeWidth = 2.6f
            canvas.drawLine(x0, trackY, xEnd, trackY, strokePaint)

            val totalProg = if (selectedDuration.seconds > 0) {
                (sessionElapsedSec / selectedDuration.seconds).coerceIn(0f, 1f)
            } else {
                val curStageProg = (stageMetersProgress / currentStage.stageMetersTarget).coerceIn(0f, 1f)
                ((currentStage.index + curStageProg) / 3f).coerceIn(0f, 1f)
            }
            val fillX = x0 + totalProg * (xEnd - x0)
            strokePaint.color = accent
            strokePaint.strokeWidth = 3.5f
            canvas.drawLine(x0, trackY, fillX, trackY, strokePaint)

            val stageSpan = (xEnd - x0) / 3f
            val stageLabels = arrayOf("DAWN", "CANYON", "RAPIDS", "⚡ THUNDER")
            labelPaint.textSize = 10.5f
            for (i in 0..3) {
                val nx = x0 + i * stageSpan
                val reached = i <= currentStage.index
                val isCurrent = i == currentStage.index
                val nr = if (isCurrent) 7f else if (reached) 5.5f else 4.5f
                fillPaint.color = when {
                    i == 3 && reached -> Color.parseColor("#C084FC")
                    reached -> accent
                    else -> Color.argb(135, 148, 163, 184)
                }
                canvas.drawCircle(nx, trackY, nr, fillPaint)
                labelPaint.color = if (isCurrent) accent else if (reached) Color.parseColor("#E2E8F0") else Color.argb(140, 148, 163, 184)
                canvas.drawText(stageLabels[i], nx, trackY + 18f, labelPaint)
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "rowdeck_river_drum"
        private const val KEY_AUDIO_SYNC_MS = "river_drum_audio_sync_ms"
        private const val SPEAKER_AUTO_LEAD_MS = 45
        private const val BT_AUTO_LEAD_MS = 220
    }
}
