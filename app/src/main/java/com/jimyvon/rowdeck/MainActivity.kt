package com.jimyvon.rowdeck

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.jimyvon.rowdeck.ble.BleHeartRateClient
import com.jimyvon.rowdeck.data.FamilyProfile
import com.jimyvon.rowdeck.data.LauncherPrefs
import com.jimyvon.rowdeck.data.ProfileSex
import com.jimyvon.rowdeck.data.ProfileStore
import com.jimyvon.rowdeck.data.PullToStartMode
import com.jimyvon.rowdeck.data.WallpaperTheme
import com.jimyvon.rowdeck.data.WorkoutDatabase
import com.jimyvon.rowdeck.engine.GhostPacerEngine
import com.jimyvon.rowdeck.engine.StrokeIqEngine
import com.jimyvon.rowdeck.model.CircuitIntensity
import com.jimyvon.rowdeck.model.GhostState
import com.jimyvon.rowdeck.model.IntervalLiveState
import com.jimyvon.rowdeck.model.IntervalWorkout
import com.jimyvon.rowdeck.model.LiveAwardBanner
import com.jimyvon.rowdeck.model.RowGoal
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.model.SerialDiagnostics
import com.jimyvon.rowdeck.model.WorkoutSummary
import com.jimyvon.rowdeck.model.formatClock
import com.jimyvon.rowdeck.model.formatSplit
import com.jimyvon.rowdeck.overlay.MediaGhostOverlayService
import com.jimyvon.rowdeck.serial.RowerSerialClient
import com.jimyvon.rowdeck.system.ConsoleSetupManager
import com.jimyvon.rowdeck.telemetry.LiveTelemetryBus
import com.jimyvon.rowdeck.ui.AuroraChaseView
import com.jimyvon.rowdeck.ui.ForceCurveMiniView
import com.jimyvon.rowdeck.ui.HomeCardItem
import com.jimyvon.rowdeck.ui.HomeDashboardView
import com.jimyvon.rowdeck.ui.HrZoneBarView
import com.jimyvon.rowdeck.ui.RowerCalibrationView
import com.jimyvon.rowdeck.ui.PerformanceIndexRingView
import com.jimyvon.rowdeck.ui.PredatorChaseView
import com.jimyvon.rowdeck.ui.ProfilePickerView
import com.jimyvon.rowdeck.ui.RiverDrumView
import com.jimyvon.rowdeck.ui.ScenicWallpaperView
import com.jimyvon.rowdeck.ui.ScenicWaterView
import com.jimyvon.rowdeck.ui.ScreensaverOverlayView
import com.jimyvon.rowdeck.ui.StrokeCoachView
import com.jimyvon.rowdeck.ui.StrokeIqSidePanelView
import com.jimyvon.rowdeck.ui.VerticalRocketView
import com.jimyvon.rowdeck.ui.VideoWorkoutPlayerView
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * RowDeck: ultra-lean native Kotlin Views dashboard & launcher reading /dev/ttyS1 directly.
 * Features a 3-screen flow over a live-animated scenic water wallpaper:
 *  1. Wake-Up Profile Picker ("Who's Rowing?") after configurable idle timeout
 *  2. Projectivy-style Personal Start Page with 4 per-user MRU card rows
 *  3. Clean, distraction-free Active Row Screen (Rocket Fighter Chase, Vertical Rocket, Scenic Water)
 * Plus full-screen streaming app launcher with translucent touch-through Ghost Rocket HUD overlay.
 */
class MainActivity : AppCompatActivity() {

    private enum class ScreenMode {
        PROFILE_PICKER,
        HOME,
        ACTIVE_ROW
    }

    private data class AppCandidate(
        val label: String,
        val pkg: String,
        val icon: String,
        val accentHex: String,
        val desc: String
    )

    private lateinit var db: WorkoutDatabase
    private lateinit var profileStore: ProfileStore
    private lateinit var launcherPrefs: LauncherPrefs
    private lateinit var engine: GhostPacerEngine
    private lateinit var strokeIqEngine: StrokeIqEngine
    private lateinit var serial: RowerSerialClient
    private lateinit var hrClient: BleHeartRateClient

    private lateinit var wallpaperView: ScenicWallpaperView
    private lateinit var profilePickerView: ProfilePickerView
    private lateinit var homeDashboardView: HomeDashboardView
    private lateinit var activeRowRoot: LinearLayout
    private lateinit var screensaverOverlay: ScreensaverOverlayView

    private lateinit var rocketView: VerticalRocketView
    private lateinit var waterView: ScenicWaterView
    private lateinit var chaseView: PredatorChaseView
    private lateinit var auroraView: AuroraChaseView
    private lateinit var coachView: StrokeCoachView
    private lateinit var drumView: RiverDrumView
    private lateinit var profileBtn: TextView
    private lateinit var statusChip: TextView
    private lateinit var streakChip: TextView
    private lateinit var goalBtn: TextView
    private lateinit var circuitBtn: TextView
    private lateinit var intervalStrip: LinearLayout
    private lateinit var intervalPhaseText: TextView
    private lateinit var intervalCountdownText: TextView
    private lateinit var intervalTargetText: TextView
    private lateinit var intervalFeedbackText: TextView
    private lateinit var intervalNextText: TextView
    private lateinit var intervalVideoBtn: TextView
    private lateinit var videoPlayerView: VideoWorkoutPlayerView
    private lateinit var rawDebugPanel: LinearLayout
    private lateinit var rawDiagText: TextView
    private lateinit var rawRecBtn: TextView
    private lateinit var rawReplayBtn: TextView
    private lateinit var rawSerialBox: TextView
    private lateinit var metricWatts: TextView
    private lateinit var metricSplit: TextView
    private lateinit var metricDist: TextView
    private lateinit var metricSpm: TextView
    private lateinit var metricDrag: TextView
    private lateinit var metricHr: TextView
    private lateinit var metricHrLabel: TextView
    private lateinit var metricClock: TextView
    private lateinit var metricClockLabel: TextView
    private lateinit var startStopBtn: TextView
    private lateinit var rocketBtn: TextView
    private lateinit var waterBtn: TextView
    private lateinit var chaseBtn: TextView
    private lateinit var auroraBtn: TextView
    private lateinit var coachBtn: TextView
    private lateinit var drumBtn: TextView
    private lateinit var iqBtn: TextView
    private lateinit var simBtn: TextView
    private lateinit var activeIqPanel: StrokeIqSidePanelView

    private val handler = Handler(Looper.getMainLooper())
    private var screenMode: ScreenMode = ScreenMode.PROFILE_PICKER
    private var currentProfile: FamilyProfile = FamilyProfile("Rower 1", "#38BDF8", true)
    private var latestRowerStatus: String = "Connecting /dev/ttyS1..."
    private var activeGoal: RowGoal = RowGoal.DEFAULT
    private var activeCircuit: IntervalWorkout? = null
    private var circuitIntensity: CircuitIntensity = CircuitIntensity.MEDIUM
    private var lastIntervalPhaseIdx: Int = -1
    private var videoWorkoutActive = false
    private var videoPlaybackSec = -1.0
    private var videoIsPlaying = false
    private var circuitWallClockStartMs = 0L
    private var lastCircuitSyncSeenMs = 0L
    private var verticalMode = true
    private var chaseMode = false
    private var auroraMode = false
    private var coachMode = false
    private var drumMode = false
    private var isInForeground = false
    private var ghostOverlayActive = false
    private var calibrationTunerOpen = false
    private var setupPromptChecked = false
    private var armedForFirstPull = false
    private var pendingSummary: WorkoutSummary? = null
    private var showIqPanel = true
    private var showRaw = false
    private var simEnabled = false
    private var simElapsedSec = 0.0
    private var simDistM = 0.0
    private var lastDrag = 0.0
    private var manualTargetDrag = 104
    private var lastStrokeCount = 0
    private var lastRowActivityMs = 0L
    private var screenHeldAwake = false
    private var lastClockTickMs = 0L
    private var lastUiTickMonoMs = 0L
    private var lastUserInteractionMs = System.currentTimeMillis()
    private var lastScreensaverShiftMs = 0L
    private var telemetryPausedForSleep = false
    @Volatile private var hardwareBacklightOff = false
    @Volatile private var savedBacklightLevel = 255
    private var currentBrightnessOverride = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

    // Per-row award & HR tracking state
    private var latestMetrics: RowingMetrics = RowingMetrics()
    private var peakWattsThisRow = 0
    private var hrSumThisRow = 0L
    private var hrSamplesThisRow = 0
    private var maxHrThisRow = 0
    private var lastHrSampleMs = 0L
    private var wasAheadOfAvg = false
    private var wasAheadOfYest = false
    private var lastAvgBannerMs = 0L
    private var lastYestBannerMs = 0L
    private var surpassedYestDist = false
    private var surpassedAvgDist = false
    private var lastMilestone500 = 0
    private var goalCompletedThisRow = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    pauseTelemetryForSleep()
                    if (launcherPrefs.getLoginTimeoutMinutes() >= 0) {
                        launcherPrefs.setPendingLoginOnWake(true)
                    }
                    if (::wallpaperView.isInitialized) {
                        wallpaperView.pauseWallpaper()
                    }
                    if (::auroraView.isInitialized) {
                        auroraView.pauseLoop()
                    }
                    if (::drumView.isInitialized) {
                        drumView.pauseLoop()
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    resumeTelemetryAfterWake()
                    setHardwareBacklightOff(false)
                    lastUserInteractionMs = System.currentTimeMillis()
                    if (::screensaverOverlay.isInitialized && screensaverOverlay.getStage() > 0) {
                        screensaverOverlay.setStage(0)
                    }
                    setWindowBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
                    val forceLogin = launcherPrefs.consumePendingLoginOnWake()
                    if (forceLogin || launcherPrefs.shouldShowProfilePickerOnWake(false)) {
                        showScreen(ScreenMode.PROFILE_PICKER)
                    } else if (screenMode != ScreenMode.ACTIVE_ROW && isInForeground) {
                        wallpaperView.resumeWallpaper()
                    }
                }
            }
        }
    }

    private val uiTick = object : Runnable {
        override fun run() {
            val tickMs = when {
                isInForeground && screenMode == ScreenMode.ACTIVE_ROW && (chaseMode || auroraMode || coachMode || drumMode) -> 33L
                isInForeground && screenMode == ScreenMode.ACTIVE_ROW -> 100L
                isInForeground -> 250L
                else -> 160L
            }
            val nowMono = android.os.SystemClock.elapsedRealtime()
            val dtSec = if (lastUiTickMonoMs > 0L) {
                ((nowMono - lastUiTickMonoMs) / 1000.0).coerceIn(0.01, 0.5)
            } else {
                tickMs / 1000.0
            }
            lastUiTickMonoMs = nowMono
            val base = if (simEnabled) {
                simElapsedSec += dtSec
                val sim = engine.stepSimulator(simElapsedSec, simDistM, dtSec)
                simDistM = sim.distanceMeters
                sim
            } else {
                LiveTelemetryBus.liveMetrics.value
            }

            val live = base.copy(
                profileName = currentProfile.name,
                goalDistanceMeters = if (activeGoal.type == RowGoal.GoalType.DISTANCE) {
                    activeGoal.targetMeters
                } else {
                    0.0
                }
            )
            latestMetrics = live
            val effectivePeak = maxOf(live.watts, live.peakWatts)
            if (effectivePeak > peakWattsThisRow) peakWattsThisRow = effectivePeak

            // Start armed streaming-app workout cleanly on the user's very first handle pull
            if (armedForFirstPull && !engine.isRacing && (live.watts >= 20 || live.spm > 0)) {
                armedForFirstPull = false
                LiveTelemetryBus.setWaitingForFirstPull(false)
                serial.resetMetrics()
                strokeIqEngine.resetSession()
                resetAwardTrackers()
                simElapsedSec = 0.0
                simDistM = 0.0
                engine.startSession(currentProfile.name)
                if (activeCircuit != null) {
                    circuitWallClockStartMs = System.currentTimeMillis()
                    lastIntervalPhaseIdx = -1
                }
                styleStartStopButton(isRunning = true)
                fireBanner("🚀 ROW STARTED!", "${activeGoal.label} — let's go!", "#10B981")
            }

            val state = engine.computeState(live, LiveTelemetryBus.serviceConnected.value)
            LiveTelemetryBus.publishGhostState(state)

            val syncTrigger = LiveTelemetryBus.circuitSyncTrigger.value
            if (syncTrigger > lastCircuitSyncSeenMs) {
                lastCircuitSyncSeenMs = syncTrigger
                circuitWallClockStartMs = System.currentTimeMillis()
                lastIntervalPhaseIdx = -1
            }

            val circuit = activeCircuit
            val intervalState: IntervalLiveState? = if (circuit != null) {
                val elapsed = when {
                    videoWorkoutActive && videoPlaybackSec >= 0.0 ->
                        (videoPlaybackSec - circuit.videoStartSec).coerceAtLeast(0.0)
                    circuitWallClockStartMs > 0L ->
                        ((System.currentTimeMillis() - circuitWallClockStartMs) / 1000.0).coerceAtLeast(0.0)
                    engine.isRacing -> live.elapsedSeconds
                    else -> 0.0
                }
                circuit.evaluate(elapsed, circuitIntensity)
            } else {
                null
            }
            LiveTelemetryBus.publishIntervalState(intervalState)

            if ((engine.isRacing || videoWorkoutActive) && intervalState != null) {
                if (intervalState.phaseIndex != lastIntervalPhaseIdx) {
                    lastIntervalPhaseIdx = intervalState.phaseIndex
                    serial.setDrag(intervalState.targetDrag)
                    fireBanner(
                        "⏱ ${intervalState.phaseLabel}",
                        "${intervalState.targetSpmText} • Drag ${intervalState.targetDrag} — ${intervalState.cue}",
                        intervalState.zoneColorHex
                    )
                }
            }

            val hr = LiveTelemetryBus.heartRate.value
            val (iqState, hrAnalytics) = strokeIqEngine.onTick(
                metrics = live,
                hr = hr,
                profile = currentProfile,
                isRacing = engine.isRacing,
                dtSec = dtSec
            )
            LiveTelemetryBus.publishStrokeIq(iqState)
            LiveTelemetryBus.publishHrAnalytics(hrAnalytics)

            val nowSampleMs = System.currentTimeMillis()
            if (engine.isRacing) {
                evaluateLiveAwards(state)
                if (hr.bpm > 0 && nowSampleMs - lastHrSampleMs >= 1000L) {
                    lastHrSampleMs = nowSampleMs
                    hrSumThisRow += hr.bpm
                    hrSamplesThisRow++
                    if (hr.bpm > maxHrThisRow) maxHrThisRow = hr.bpm
                }
            }

            if (isInForeground) {
                val diag = LiveTelemetryBus.diagnostics.value
                val displayDrag = when {
                    lastDrag > 0.0 -> lastDrag.toInt()
                    diag.confirmedDrag > 0 -> diag.confirmedDrag
                    else -> manualTargetDrag
                }

                // Pull-to-Start detection on Home screen (paused while Calibration Tuner or Serial Recording is active!)
                if (screenMode == ScreenMode.HOME && !engine.isRacing && !calibrationTunerOpen && !serial.isRecording() && live.watts >= 20) {
                    val pts = launcherPrefs.getPullToStart(currentProfile.name)
                    if (pts != PullToStartMode.OFF) {
                        val targetMode = resolvePullToStartMode(pts)
                        launchGameView(targetMode, autoStart = true)
                    }
                }

                when (screenMode) {
                    ScreenMode.PROFILE_PICKER -> {
                        if (nowSampleMs - lastClockTickMs >= 10_000L) {
                            lastClockTickMs = nowSampleMs
                            profilePickerView.updateClock()
                        }
                    }
                    ScreenMode.HOME -> {
                        homeDashboardView.updateLiveStatus(latestRowerStatus, displayDrag, hr)
                    }
                    ScreenMode.ACTIVE_ROW -> {
                        when {
                            drumMode -> drumView.updateState(state, displayDrag)
                            coachMode -> coachView.updateState(state.metrics, iqState, hrAnalytics)
                            auroraMode -> auroraView.updateState(state, displayDrag)
                            chaseMode -> chaseView.updateState(state)
                            verticalMode -> rocketView.updateState(state)
                            else -> waterView.updateState(state)
                        }

                        val m = state.metrics
                        metricWatts.text = "${m.watts} W"
                        metricSplit.text = formatSplit(m.splitSecondsPer500m)
                        metricDist.text = "%.0f m".format(m.distanceMeters)
                        metricSpm.text = "${m.spm} s/m"
                        metricDrag.text = "$displayDrag ▾"
                        if (showIqPanel && ::activeIqPanel.isInitialized) {
                            activeIqPanel.update(m, iqState, hrAnalytics, diag)
                        }
                        if (showRaw) {
                            updateRawDiagnosticsStrip(m, diag)
                        }
                        if (hr.bpm > 0) {
                            val zLbl = hrAnalytics.zoneLabel.ifEmpty { hr.zoneLabel }
                            val zCol = if (hrAnalytics.zoneLabel.isNotEmpty()) hrAnalytics.zoneColorHex else hr.zoneColorHex
                            metricHrLabel.text = if (zLbl.isNotEmpty()) "♥ HR • $zLbl ${hrAnalytics.pctMaxHr}%" else "♥ HR"
                            metricHr.text = "${hr.bpm} ▾"
                            metricHr.setTextColor(Color.parseColor(zCol))
                        } else if (hr.connected) {
                            metricHrLabel.text = "♥ HR (LINKED)"
                            metricHr.text = "-- ▾"
                            metricHr.setTextColor(Color.parseColor("#38BDF8"))
                        } else {
                            metricHrLabel.text = "♥ HR (TAP)"
                            metricHr.text = "-- ▾"
                            metricHr.setTextColor(Color.parseColor("#94A3B8"))
                        }

                        if (activeGoal.type == RowGoal.GoalType.TIME) {
                            val rem = (activeGoal.targetSeconds - m.elapsedSeconds).coerceAtLeast(0.0)
                            metricClockLabel.text = "TIME LEFT"
                            metricClock.text = formatClock(rem)
                        } else {
                            metricClockLabel.text = "TIME"
                            metricClock.text = formatClock(m.elapsedSeconds)
                        }

                        renderIntervalStrip(intervalState, m.spm)
                        if (videoWorkoutActive) {
                            videoPlayerView.updateHud(
                                intervalState,
                                m,
                                lastDrag,
                                intervalState?.targetDrag ?: manualTargetDrag
                            )
                        }
                    }
                }

                // Option 1: 2-stage hardware-backlight screensaver (zero UARTIRQ bounce, instant tap-or-pull wake!)
                // Stage 0 (0-5 min idle): Normal screen
                // Stage 1 (5-15 min idle): Dimmed drifting ambient clock + pause game/wallpaper loops
                // Stage 2 (15+ min idle): Pure #000000 black + hardware LED backlight PWM = 0 (zero glow,
                //   zero panel wear, ~75-85% power drop) while keeping touch & serial alive so either
                //   tapping the screen OR pulling the rower handle wakes instantaneously into Login!
                // FLAG_KEEP_SCREEN_ON stays held while RowDeck is foreground so Android's SetPowerMode(0)
                // never arms the noisy UARTIRQ pin that flashes the screen back on 10 us later.
                val nowMs = System.currentTimeMillis()
                val handlePulled = (nowMs - LiveTelemetryBus.handleUpdatedAtMs) < 1500L && LiveTelemetryBus.handleIsDriving
                val activelyRowing = state.metrics.watts >= 10 || state.metrics.spm > 0 || handlePulled
                val activeMotion = videoIsPlaying || activelyRowing
                if (activeMotion) {
                    lastRowActivityMs = nowMs
                    lastUserInteractionMs = nowMs
                    if (screensaverOverlay.getStage() > 0 || hardwareBacklightOff) {
                        wakeFromScreensaver()
                    }
                }
                val idleMs = nowMs - lastUserInteractionMs
                val screensaverDelayMs = 5 * 60_000L
                val stage2BlackDelayMs = 15 * 60_000L

                if (videoIsPlaying || ghostOverlayActive || activelyRowing) {
                    if (hardwareBacklightOff) setHardwareBacklightOff(false)
                    if (screensaverOverlay.getStage() != 0) screensaverOverlay.setStage(0)
                    setWindowBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
                } else if (idleMs >= stage2BlackDelayMs) {
                    if (screensaverOverlay.getStage() != 2) {
                        pauseLoopsForScreensaver()
                        screensaverOverlay.setStage(2)
                        setWindowBrightness(0.01f)
                        setHardwareBacklightOff(true)
                    }
                    if (launcherPrefs.getLoginTimeoutMinutes() >= 0) {
                        launcherPrefs.setPendingLoginOnWake(true)
                    }
                } else if (idleMs >= screensaverDelayMs) {
                    if (hardwareBacklightOff) setHardwareBacklightOff(false)
                    if (screensaverOverlay.getStage() != 1) {
                        pauseLoopsForScreensaver()
                        screensaverOverlay.setStage(1)
                        setWindowBrightness(0.18f)
                        lastScreensaverShiftMs = nowMs
                    } else if (nowMs - lastScreensaverShiftMs >= 60_000L) {
                        lastScreensaverShiftMs = nowMs
                        screensaverOverlay.updateClock(shiftPosition = true)
                    }
                } else {
                    if (hardwareBacklightOff) setHardwareBacklightOff(false)
                    if (screensaverOverlay.getStage() != 0) screensaverOverlay.setStage(0)
                    setWindowBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
                }

                // Always keep FLAG_KEEP_SCREEN_ON while RowDeck manages hardware LED backlight directly
                if (!screenHeldAwake) {
                    screenHeldAwake = true
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            if (isInForeground || ghostOverlayActive || engine.isRacing) {
                handler.postDelayed(this, tickMs)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        db = WorkoutDatabase(this)
        profileStore = ProfileStore(this)
        launcherPrefs = LauncherPrefs(this)
        currentProfile = profileStore.getActiveProfile()

        engine = GhostPacerEngine(db)
        strokeIqEngine = StrokeIqEngine()
        applyCalibrationPrefsToEngine()
        LiveTelemetryBus.onDriveForceSample = { posNorm, force, driveWatts, isDriving, strokeCount, nowMs, rawPosM ->
            strokeIqEngine.onForceSample(posNorm, force, driveWatts, isDriving, strokeCount, nowMs, rawPosM)
        }
        if (db.getRecentSessions(null, 1).isEmpty()) {
            db.seedDemoHistoryIfEmpty(currentProfile.name)
        }
        engine.reloadGhosts(currentProfile.name)
        LiveTelemetryBus.publishRollingIndex(db.getRolling30DayIndex(currentProfile.name))

        serial = RowerSerialClient(
            onStatus = { msg ->
                latestRowerStatus = msg
                runOnUiThread {
                    if (::statusChip.isInitialized) statusChip.text = msg
                    if (::profilePickerView.isInitialized) profilePickerView.updateStatus(msg)
                }
            },
            onRawLine = { line ->
                if (showRaw) {
                    runOnUiThread { rawSerialBox.text = line }
                }
            },
            onDragFactor = { drag -> lastDrag = drag },
            onStrokeCount = { cnt -> lastStrokeCount = cnt },
            recordingsDir = File(filesDir, "serial_logs")
        )

        hrClient = BleHeartRateClient(this)

        setContentView(buildRoot())
        enableImmersiveFullscreen()
        @Suppress("DEPRECATION")
        window.decorView.setOnSystemUiVisibilityChangeListener { visibility ->
            if ((visibility and View.SYSTEM_UI_FLAG_FULLSCREEN) == 0 ||
                (visibility and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0
            ) {
                handler.postDelayed({ enableImmersiveFullscreen() }, 2500L)
            }
        }
        applyProfile(currentProfile, showToast = false)
        applyGoal(activeGoal)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        registerReceiver(screenReceiver, filter)

        val initialScreen = if (launcherPrefs.shouldShowProfilePickerOnWake(false)) {
            ScreenMode.PROFILE_PICKER
        } else {
            ScreenMode.HOME
        }
        showScreen(initialScreen)

        serial.start(currentProfile.name)
        hrClient.autoReconnectSavedIfReady()
        ensureNativeSleepSettingsViaSu()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastUserInteractionMs = System.currentTimeMillis()
        resumeTelemetryAfterWake()
        if (::screensaverOverlay.isInitialized && (screensaverOverlay.getStage() > 0 || hardwareBacklightOff)) {
            if (ev.action == MotionEvent.ACTION_DOWN) {
                wakeFromScreensaver()
            }
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun pauseTelemetryForSleep() {
        if (telemetryPausedForSleep) return
        telemetryPausedForSleep = true
        if (::serial.isInitialized) {
            serial.pauseTelemetryStream()
        }
    }

    private fun resumeTelemetryAfterWake() {
        if (!telemetryPausedForSleep) return
        telemetryPausedForSleep = false
        if (::serial.isInitialized) {
            serial.resumeTelemetryStream()
        }
    }

    private fun pauseLoopsForScreensaver() {
        if (::wallpaperView.isInitialized) wallpaperView.pauseWallpaper()
        if (::auroraView.isInitialized) auroraView.pauseLoop()
        if (::drumView.isInitialized) drumView.pauseLoop()
    }

    private fun setHardwareBacklightOff(off: Boolean) {
        if (off) {
            if (hardwareBacklightOff) return
            hardwareBacklightOff = true
            Thread({
                try {
                    // Snapshot current brightness before blanking, wait for WindowManager brightness settle, then cut LED PWM to 0
                    val curProc = Runtime.getRuntime().exec(arrayOf("su", "-c", "cat /sys/class/leds/lcd-backlight/brightness"))
                    val curVal = curProc.inputStream.bufferedReader().readText().trim().toIntOrNull()
                    curProc.waitFor()
                    if (curVal != null && curVal >= 30) {
                        savedBacklightLevel = curVal.coerceIn(80, 255)
                    }
                    Thread.sleep(220L)
                    if (!hardwareBacklightOff) return@Thread
                    Runtime.getRuntime().exec(arrayOf("su", "-c", "echo 0 > /sys/class/leds/lcd-backlight/brightness")).waitFor()
                } catch (_: Throwable) {
                }
            }, "RowDeckBacklightOff").apply {
                isDaemon = true
                start()
            }
        } else {
            if (!hardwareBacklightOff) return
            hardwareBacklightOff = false
            val restoreLevel = savedBacklightLevel.coerceIn(120, 255)
            Thread({
                try {
                    Runtime.getRuntime().exec(arrayOf("su", "-c", "echo $restoreLevel > /sys/class/leds/lcd-backlight/brightness")).waitFor()
                } catch (_: Throwable) {
                }
            }, "RowDeckBacklightOn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun wakeFromScreensaver() {
        val wasBlackScreen = screensaverOverlay.getStage() >= 2 || hardwareBacklightOff || launcherPrefs.consumePendingLoginOnWake()
        resumeTelemetryAfterWake()
        setHardwareBacklightOff(false)
        screensaverOverlay.setStage(0)
        setWindowBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        enableImmersiveFullscreen()
        lastUserInteractionMs = System.currentTimeMillis()
        launcherPrefs.markActiveNow()
        if (wasBlackScreen && launcherPrefs.getLoginTimeoutMinutes() >= 0) {
            showScreen(ScreenMode.PROFILE_PICKER)
        } else if (screenMode == ScreenMode.ACTIVE_ROW) {
            if (auroraMode && ::auroraView.isInitialized) auroraView.resumeLoop()
            if (drumMode && ::drumView.isInitialized) drumView.resumeLoop()
        } else if (isInForeground) {
            wallpaperView.resumeWallpaper()
        }
    }

    /**
     * Ensures native Android sleep settings (stay_on_while_plugged_in=0 and 5-min screen_off_timeout)
     * so releasing FLAG_KEEP_SCREEN_ON at minute 10 cleanly sleeps the display at minute 15.
     */
    private fun ensureNativeSleepSettingsViaSu() {
        Thread({
            try {
                Runtime.getRuntime().exec(
                    arrayOf(
                        "su",
                        "-c",
                        "settings put global stay_on_while_plugged_in 0 && settings put system screen_off_timeout 300000"
                    )
                ).waitFor()
            } catch (_: Throwable) {
            }
        }, "RowDeckSleepSettings").apply {
            isDaemon = true
            start()
        }
    }

    private fun setWindowBrightness(brightness: Float) {
        if (currentBrightnessOverride == brightness) return
        currentBrightnessOverride = brightness
        val lp = window.attributes
        lp.screenBrightness = brightness
        window.attributes = lp
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveFullscreen()
        isInForeground = true
        resumeTelemetryAfterWake()
        setHardwareBacklightOff(false)
        lastUserInteractionMs = System.currentTimeMillis()
        if (::screensaverOverlay.isInitialized && screensaverOverlay.getStage() > 0) {
            screensaverOverlay.setStage(0)
        }
        setWindowBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        val returningFromOverlay = ghostOverlayActive
        if (ghostOverlayActive) {
            ghostOverlayActive = false
            armedForFirstPull = false
            LiveTelemetryBus.setWaitingForFirstPull(false)
            MediaGhostOverlayService.hide(this)
            launcherPrefs.markActiveNow()
        }

        val forceLogin = !returningFromOverlay && launcherPrefs.consumePendingLoginOnWake()
        if (!returningFromOverlay &&
            (forceLogin || (!engine.isRacing && launcherPrefs.shouldShowProfilePickerOnWake(false)))
        ) {
            showScreen(ScreenMode.PROFILE_PICKER)
        } else {
            if (screenMode != ScreenMode.ACTIVE_ROW) {
                wallpaperView.resumeWallpaper()
            }
            if (screenMode == ScreenMode.HOME) {
                refreshHomeDashboard()
            } else if (screenMode == ScreenMode.PROFILE_PICKER) {
                refreshProfilePicker()
            } else if (screenMode == ScreenMode.ACTIVE_ROW && auroraMode && ::auroraView.isInitialized) {
                auroraView.resumeLoop()
            } else if (screenMode == ScreenMode.ACTIVE_ROW && drumMode && ::drumView.isInitialized) {
                drumView.resumeLoop()
            }
        }

        handler.removeCallbacks(uiTick)
        handler.post(uiTick)

        pendingSummary?.let { summary ->
            pendingSummary = null
            showMissionSummaryDialog(summary)
        }
    }

    override fun onPause() {
        isInForeground = false
        if (::wallpaperView.isInitialized) {
            wallpaperView.pauseWallpaper()
        }
        if (::auroraView.isInitialized) {
            auroraView.pauseLoop()
        }
        if (::drumView.isInitialized) {
            drumView.pauseLoop()
        }
        if (!ghostOverlayActive && !engine.isRacing) {
            handler.removeCallbacks(uiTick)
        }
        super.onPause()
    }

    override fun onDestroy() {
        isInForeground = false
        ghostOverlayActive = false
        videoWorkoutActive = false
        setHardwareBacklightOff(false)
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Throwable) {
        }
        if (::videoPlayerView.isInitialized) {
            videoPlayerView.destroyPlayer()
        }
        if (::auroraView.isInitialized) {
            auroraView.releaseAudio()
        }
        if (::coachView.isInitialized) {
            coachView.releaseAudio()
        }
        if (::drumView.isInitialized) {
            drumView.releaseAudio()
        }
        MediaGhostOverlayService.hide(this)
        LiveTelemetryBus.onDriveForceSample = null
        handler.removeCallbacks(uiTick)
        serial.stop()
        if (::hrClient.isInitialized) {
            hrClient.shutdown()
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            videoWorkoutActive -> closeEmbeddedVideoWorkout()
            screenMode == ScreenMode.ACTIVE_ROW -> showScreen(ScreenMode.HOME)
            screenMode == ScreenMode.HOME -> showScreen(ScreenMode.PROFILE_PICKER)
            else -> super.onBackPressed()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_WALLPAPER && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val dest = launcherPrefs.getCustomWallpaperFile(currentProfile.name)
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output)
                    }
                }
                launcherPrefs.setWallpaper(currentProfile.name, WallpaperTheme.CUSTOM_PHOTO)
                applyCurrentWallpaper()
                refreshHomeDashboard()
                Toast.makeText(this, "Custom water wallpaper applied!", Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) {
                Toast.makeText(this, "Could not load selected image", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveFullscreen()
        }
    }

    @Suppress("DEPRECATION")
    private fun enableImmersiveFullscreen() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
        )
    }

    private fun showScreen(mode: ScreenMode) {
        enableImmersiveFullscreen()
        screenMode = mode
        when (mode) {
            ScreenMode.PROFILE_PICKER -> {
                if (::auroraView.isInitialized) auroraView.pauseLoop()
                if (::drumView.isInitialized) drumView.pauseLoop()
                if ((chaseMode || auroraMode || drumMode) && activeCircuit == null) serial.setDrag(manualTargetDrag)
                wallpaperView.visibility = View.VISIBLE
                profilePickerView.visibility = View.VISIBLE
                homeDashboardView.visibility = View.GONE
                activeRowRoot.visibility = View.GONE
                refreshProfilePicker()
                if (isInForeground) wallpaperView.resumeWallpaper()
            }
            ScreenMode.HOME -> {
                if (::auroraView.isInitialized) auroraView.pauseLoop()
                if (::drumView.isInitialized) drumView.pauseLoop()
                if ((chaseMode || auroraMode || drumMode) && activeCircuit == null) serial.setDrag(manualTargetDrag)
                launcherPrefs.markActiveNow()
                wallpaperView.visibility = View.VISIBLE
                profilePickerView.visibility = View.GONE
                homeDashboardView.visibility = View.VISIBLE
                activeRowRoot.visibility = View.GONE
                refreshHomeDashboard()
                if (isInForeground) wallpaperView.resumeWallpaper()
                maybeOfferFirstRunConsoleSetup()
            }
            ScreenMode.ACTIVE_ROW -> {
                launcherPrefs.markActiveNow()
                wallpaperView.pauseWallpaper()
                wallpaperView.visibility = View.GONE
                profilePickerView.visibility = View.GONE
                homeDashboardView.visibility = View.GONE
                activeRowRoot.visibility = View.VISIBLE
                if (auroraMode && ::auroraView.isInitialized) auroraView.resumeLoop()
                if (drumMode && ::drumView.isInitialized) drumView.resumeLoop()
            }
        }
    }

    private fun buildRoot(): View {
        val outer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#060E1A"))
        }

        // Layer 1: Shared full-bleed Scenic Water Wallpaper (for Profile Picker & Home)
        wallpaperView = ScenicWallpaperView(this)
        outer.addView(wallpaperView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Layer 2: Wake-Up Profile Picker ("Who's Rowing?")
        profilePickerView = ProfilePickerView(this).apply {
            onSelectProfile = { profile ->
                applyProfile(profile, showToast = false)
                showScreen(ScreenMode.HOME)
            }
            onAddProfile = { showAddProfileDialog(enterHomeOnCreate = true) }
            onTapTimeoutSetting = { showLoginTimeoutDialog() }
            visibility = View.GONE
        }
        outer.addView(profilePickerView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Layer 3: Projectivy-Style Personal Start Page
        homeDashboardView = HomeDashboardView(this).apply {
            onSwitchUser = { showScreen(ScreenMode.PROFILE_PICKER) }
            onTapDrag = {
                recordSettingsCard("set_drag")
                showDragControlDialog()
            }
            onTapHr = {
                recordSettingsCard("set_hr")
                openHeartRatePickerWithPermission()
            }
            onTapStreak = {
                recordSettingsCard("set_trophies")
                showHistoryDialog()
            }
            onTapPullToStart = {
                recordSettingsCard("set_pull_to_start")
                showPullToStartDialog()
            }
            visibility = View.GONE
        }
        outer.addView(homeDashboardView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Layer 4: Clean, Distraction-Free Active Row Screen
        activeRowRoot = buildActiveRowView().apply {
            visibility = View.GONE
        }
        outer.addView(activeRowRoot, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Layer 5: Embedded Video Workout Overlay
        videoPlayerView = VideoWorkoutPlayerView(
            context = this,
            onVideoClockUpdate = { sec, playing ->
                videoPlaybackSec = sec
                videoIsPlaying = playing
            },
            onTapDrag = { showDragControlDialog() },
            onOpenSmartTube = { vid, sec -> openVideoInSmartTube(vid, sec) },
            onExitVideo = { closeEmbeddedVideoWorkout() }
        ).apply { visibility = View.GONE }
        outer.addView(videoPlayerView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Layer 6: Two-stage Screensaver (5m ambient clock -> 20m black screen -> Login)
        screensaverOverlay = ScreensaverOverlayView(this).apply {
            onWakeTap = { wakeFromScreensaver() }
        }
        outer.addView(screensaverOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        return outer
    }

    private fun buildActiveRowView(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#060E1A"))
            setPadding(16, 10, 16, 12)
        }

        // Streamlined top bar: ← HOME | Profile | Status | View Switcher | Goal | Circuit | Start/Save | SIM | RAW | History
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8)
        }

        val homeBtn = pill("← HOME", Color.parseColor("#1E293B"), Color.parseColor("#38BDF8")) {
            showScreen(ScreenMode.HOME)
        }
        topBar.addView(homeBtn, wrapEnd(8))

        profileBtn = pill("👤 ${currentProfile.name} ▾", Color.parseColor("#1E293B"), Color.parseColor(currentProfile.accentHex)) {
            showProfileSwitcherDialog()
        }
        topBar.addView(profileBtn, wrapEnd(8))

        statusChip = pill(latestRowerStatus, Color.parseColor("#1E293B"), Color.parseColor("#E2E8F0")) {}
        topBar.addView(statusChip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 })

        rocketBtn = pill("🚀", Color.parseColor("#0284C7"), Color.WHITE) {
            launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_GAMES, "game_rocket")
            selectViewMode(0)
        }
        topBar.addView(rocketBtn, wrapEnd(4))

        waterBtn = pill("🌊", Color.parseColor("#1E293B"), Color.parseColor("#CBD5E1")) {
            launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_GAMES, "game_water")
            selectViewMode(1)
        }
        topBar.addView(waterBtn, wrapEnd(4))

        chaseBtn = pill("🛸", Color.parseColor("#1E293B"), Color.parseColor("#FDBA74")) {
            launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_GAMES, "game_fighter")
            selectViewMode(2)
        }
        topBar.addView(chaseBtn, wrapEnd(4))

        auroraBtn = pill("🌅", Color.parseColor("#1E293B"), Color.parseColor("#FDE68A")) {
            launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_GAMES, "game_aurora")
            selectViewMode(3)
        }
        topBar.addView(auroraBtn, wrapEnd(4))

        coachBtn = pill("🎓", Color.parseColor("#1E293B"), Color.parseColor("#7DD3FC")) {
            launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_GAMES, "game_coach")
            selectViewMode(4)
        }
        topBar.addView(coachBtn, wrapEnd(4))

        drumBtn = pill("🥁", Color.parseColor("#1E293B"), Color.parseColor("#FDE68A")) {
            launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_GAMES, "game_drum")
            selectViewMode(5)
        }
        topBar.addView(drumBtn, wrapEnd(8))

        streakChip = pill("🔥 0d", Color.parseColor("#172554"), Color.parseColor("#FDE047")) {
            showHistoryDialog()
        }
        topBar.addView(streakChip, wrapEnd(6))

        goalBtn = pill("GOAL: 2,000 m ▾", Color.parseColor("#0F766E"), Color.WHITE) { showGoalPicker() }
        topBar.addView(goalBtn, wrapEnd(6))

        circuitBtn = pill("CIRCUIT ▾", Color.parseColor("#4C1D95"), Color.WHITE) { showCircuitPicker() }
        topBar.addView(circuitBtn, wrapEnd(6))

        startStopBtn = pill("▶ START ROW", Color.parseColor("#059669"), Color.WHITE) { toggleRow() }.apply {
            textSize = 15f
            setPadding(22, 10, 22, 10)
            (background as? GradientDrawable)?.setStroke(2, Color.parseColor("#6EE7B7"))
        }
        topBar.addView(startStopBtn, wrapEnd(6))

        iqBtn = pill("📊 IQ", Color.parseColor("#0284C7"), Color.WHITE) { toggleIqPanel() }
        topBar.addView(iqBtn, wrapEnd(4))

        simBtn = pill("SIM", Color.parseColor("#334155"), Color.WHITE) { toggleSim() }
        topBar.addView(simBtn, wrapEnd(4))

        val rawBtn = pill("RAW", Color.parseColor("#334155"), Color.WHITE) { toggleRaw() }
        topBar.addView(rawBtn)

        root.addView(topBar)

        // Optional live raw serial diagnostics & record/replay panel
        rawDebugPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(12, 8, 12, 8)
            visibility = View.GONE
        }
        val rawHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 4)
        }
        rawDiagText = TextView(this).apply {
            text = "Proto: AUTO • Drag: -- • Phase: IDLE • Drop:0 Dup:0 OOO:0 Bad:0 Rst:0"
            textSize = 11f
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#38BDF8"))
        }
        rawHeaderRow.addView(rawDiagText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 })

        rawRecBtn = pill("● REC", Color.parseColor("#7F1D1D"), Color.WHITE) {
            toggleSerialRecording()
        }
        rawHeaderRow.addView(rawRecBtn, wrapEnd(6))

        rawReplayBtn = pill("▶ REPLAY", Color.parseColor("#1E3A5F"), Color.WHITE) {
            if (serial.isReplaying()) {
                serial.stopReplay()
                Toast.makeText(this, "Serial replay stopped", Toast.LENGTH_SHORT).show()
            } else {
                showSerialReplayDialog()
            }
        }
        rawHeaderRow.addView(rawReplayBtn)
        rawDebugPanel.addView(rawHeaderRow)

        rawSerialBox = TextView(this).apply {
            text = "Waiting for di2 / ds2 / Di / Ds / rl..."
            textSize = 12f
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#4ADE80"))
        }
        rawDebugPanel.addView(rawSerialBox)

        root.addView(rawDebugPanel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 8 })

        // Metrics strip
        val metricsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 8)
        }
        val clockPair = addMetricCardWithLabel(metricsRow, "TIME", "00:00", "#FFFFFF")
        metricClockLabel = clockPair.first
        metricClock = clockPair.second
        metricDist = addMetricCard(metricsRow, "DISTANCE", "0 m", "#38BDF8")
        metricSplit = addMetricCard(metricsRow, "SPLIT /500", "--:--", "#FBBF24")
        metricWatts = addMetricCard(metricsRow, "POWER", "0 W", "#4ADE80")
        metricSpm = addMetricCard(metricsRow, "RHYTHM (s/m)", "0 s/m", "#E2E8F0")
        metricDrag = addMetricCard(metricsRow, "DRAG (TAP)", "$manualTargetDrag ▾", "#38BDF8") {
            showDragControlDialog()
        }
        val hrPair = addMetricCardWithLabel(metricsRow, "♥ HR (TAP)", "-- ▾", "#94A3B8") {
            openHeartRatePickerWithPermission()
        }
        metricHrLabel = hrPair.first
        metricHr = hrPair.second
        root.addView(metricsRow)

        // Collapsible Circuit / Interval Trainer cue strip
        intervalStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 10, 16, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#162038"))
                cornerRadius = 12f
                setStroke(2, Color.parseColor("#F97316"))
            }
            visibility = View.GONE
        }
        intervalPhaseText = TextView(this).apply {
            text = "WARMUP"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
        }
        intervalStrip.addView(intervalPhaseText, wrapEnd(14))

        intervalCountdownText = TextView(this).apply {
            text = "02:00"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.WHITE)
        }
        intervalStrip.addView(intervalCountdownText, wrapEnd(16))

        intervalTargetText = TextView(this).apply {
            text = "TARGET 18-20 s/m"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE047"))
        }
        intervalStrip.addView(intervalTargetText, wrapEnd(14))

        intervalFeedbackText = TextView(this).apply {
            text = "ROW TO START"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#4ADE80"))
        }
        intervalStrip.addView(intervalFeedbackText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        intervalNextText = TextView(this).apply {
            text = "NEXT: SPRINT 1/6 (00:45)"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
        }
        intervalStrip.addView(intervalNextText, wrapEnd(10))

        intervalVideoBtn = pill("🎬 WATCH VIDEO", Color.parseColor("#0284C7"), Color.WHITE) {
            activeCircuit?.let { if (it.hasVideo) launchEmbeddedVideoWorkout(it) }
        }.apply { visibility = View.GONE }
        intervalStrip.addView(intervalVideoBtn)

        root.addView(intervalStrip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 8 })

        // Full-bleed race canvas (no bottom app bar clutter!)
        val canvasWrap = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B192C"))
                cornerRadius = 16f
                setStroke(2, Color.parseColor("#1E3A5F"))
            }
        }
        waterView = ScenicWaterView(this)
        rocketView = VerticalRocketView(this)
        chaseView = PredatorChaseView(this).apply {
            onRequestDrag = { targetDrag ->
                if (chaseMode && activeCircuit == null) {
                    serial.setDrag(targetDrag)
                }
            }
            onDynamicDragToggled = { enabled ->
                if (!enabled && activeCircuit == null) {
                    serial.setDrag(manualTargetDrag)
                }
            }
        }
        auroraView = AuroraChaseView(this).apply {
            onRequestDrag = { targetDrag ->
                if (auroraMode && activeCircuit == null) {
                    serial.setDrag(targetDrag)
                }
            }
            onDynamicDragToggled = { enabled ->
                if (!enabled && activeCircuit == null) {
                    serial.setDrag(manualTargetDrag)
                }
            }
        }
        coachView = StrokeCoachView(this)
        drumView = RiverDrumView(this).apply {
            onRequestDrag = { targetDrag ->
                if (drumMode && activeCircuit == null) {
                    serial.setDrag(targetDrag)
                }
            }
            onDynamicDragToggled = { enabled ->
                if (!enabled && activeCircuit == null) {
                    serial.setDrag(manualTargetDrag)
                }
            }
            onStartSessionRequested = { _, label ->
                if (activeCircuit == null) {
                    applyGoal(RowGoal(RowGoal.GoalType.OPEN, label = label), clearCircuit = false)
                }
                if (!engine.isRacing) {
                    toggleRow()
                }
            }
            onFinishSessionRequested = { goalCompleted ->
                if (engine.isRacing) {
                    finishRowAndShowSummary(goalCompletedOverride = goalCompleted)
                }
            }
        }
        canvasWrap.addView(waterView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        canvasWrap.addView(rocketView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        canvasWrap.addView(chaseView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        canvasWrap.addView(auroraView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        canvasWrap.addView(coachView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        canvasWrap.addView(drumView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        waterView.visibility = View.GONE
        rocketView.visibility = View.VISIBLE
        chaseView.visibility = View.GONE
        auroraView.visibility = View.GONE
        coachView.visibility = View.GONE
        drumView.visibility = View.GONE

        // Main arena row: full-bleed race canvas + collapsible right-hand Stroke IQ & Pro HR dock
        val arenaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        arenaRow.addView(canvasWrap, LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.MATCH_PARENT,
            1f
        ))

        activeIqPanel = StrokeIqSidePanelView(this, overlayCompact = false).apply {
            visibility = if (showIqPanel) View.VISIBLE else View.GONE
        }
        arenaRow.addView(activeIqPanel, LinearLayout.LayoutParams(
            272,
            LinearLayout.LayoutParams.MATCH_PARENT
        ).apply { marginStart = 10 })

        root.addView(arenaRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        return root
    }

    private fun refreshProfilePicker() {
        val profiles = profileStore.getProfiles()
        val withStats = profiles.map { p -> p to db.getProfileStats(p.name) }
        profilePickerView.refresh(
            profilesWithStats = withStats,
            activeProfileName = currentProfile.name,
            timeoutLabel = launcherPrefs.getLoginTimeoutLabel()
        )
        profilePickerView.updateStatus(latestRowerStatus)
    }

    private fun refreshHomeDashboard() {
        val name = currentProfile.name
        val stats = db.getProfileStats(name)
        val displayDrag = if (lastDrag > 0.0) lastDrag.toInt() else manualTargetDrag
        val pullToStart = launcherPrefs.getPullToStart(name)
        val wallpaper = launcherPrefs.getWallpaper(name)
        val hr = LiveTelemetryBus.heartRate.value

        homeDashboardView.updateHeader(currentProfile, stats, pullToStart, displayDrag)
        homeDashboardView.updateLiveStatus(latestRowerStatus, displayDrag, hr)

        // Row 1: Workouts & Circuits (on-screen goals & interval circuits)
        val workoutCards = mutableListOf(
            HomeCardItem(
                id = "wk_quick_2k",
                icon = "🏁",
                title = "Quick Row 2,000 m",
                subtitle = "Classic 2K race against your ghost",
                accentHex = "#10B981"
            ) {
                launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_WORKOUTS, "wk_quick_2k")
                applyGoal(RowGoal.DEFAULT, clearCircuit = true)
                launchPreferredGameFromWorkout()
            },
            HomeCardItem(
                id = "wk_goal_picker",
                icon = "🎯",
                title = "Choose Goal",
                subtitle = "Current: ${activeGoal.label}",
                accentHex = "#0F766E"
            ) {
                launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_WORKOUTS, "wk_goal_picker")
                showGoalPicker(openActiveRowOnSelect = true)
            }
        )
        for (workout in IntervalWorkout.PRESETS.filter { !it.hasVideo }) {
            val cardId = "wk_${workout.id}"
            workoutCards.add(
                HomeCardItem(
                    id = cardId,
                    icon = "⚡",
                    title = "${workout.name} (${workout.totalMinutesLabel})",
                    subtitle = workout.subtitle,
                    accentHex = "#F97316"
                ) {
                    launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_WORKOUTS, cardId)
                    applyCircuit(workout)
                    circuitWallClockStartMs = 0L
                    showBackdropPicker(
                        titleLabel = "${workout.name} (${workout.totalMinutesLabel})",
                        allowKeepCurrent = false
                    )
                }
            )
        }
        val sortedWorkouts = launcherPrefs.sortRowByRecent(name, LauncherPrefs.ROW_WORKOUTS, workoutCards) { it.id }

        // Row 2: Video Workouts (1-Tap SmartTube + Ghost HUD)
        val videoWorkoutCards = mutableListOf(
            HomeCardItem(
                id = "vid_just_row",
                icon = "🌊",
                title = "Just Row Scenic (60m)",
                subtitle = "Maligne Lake 4K video + Ghost HUD",
                accentHex = "#06B6D4"
            ) {
                launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_VIDEO_WORKOUTS, "vid_just_row")
                val openGoal = RowGoal.PRESETS.firstOrNull { it.type == RowGoal.GoalType.OPEN } ?: RowGoal.DEFAULT
                applyGoal(openGoal, clearCircuit = true)
                if (!engine.isRacing) toggleRow()
                openVideoInSmartTube(JUST_ROW_SCENIC_VIDEO_ID, JUST_ROW_SCENIC_START_SEC)
            }
        )
        for (workout in IntervalWorkout.PRESETS.filter { it.hasVideo }) {
            val cardId = "vid_${workout.id}"
            videoWorkoutCards.add(
                HomeCardItem(
                    id = cardId,
                    icon = "🎬",
                    title = "${workout.name} (${workout.totalMinutesLabel})",
                    subtitle = workout.subtitle,
                    accentHex = "#38BDF8"
                ) {
                    launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_VIDEO_WORKOUTS, cardId)
                    applyCircuit(workout)
                    if (!engine.isRacing) toggleRow()
                    circuitWallClockStartMs = System.currentTimeMillis()
                    lastIntervalPhaseIdx = -1
                    openVideoInSmartTube(workout.videoId!!, workout.videoStartSec)
                }
            )
        }
        val sortedVideoWorkouts = launcherPrefs.sortRowByRecent(name, LauncherPrefs.ROW_VIDEO_WORKOUTS, videoWorkoutCards) { it.id }

        // Row 2: Rowing Games
        val gameCards = listOf(
            HomeCardItem(
                id = "game_drum",
                icon = "🥁",
                title = "River Drum",
                subtitle = "Cedar drum rhythm • 4 river stages & 1:2 glide",
                accentHex = "#D97706"
            ) {
                launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_GAMES, "game_drum")
                launchGameView(5, autoStart = false)
            },
            HomeCardItem(
                id = "game_coach",
                icon = "🎓",
                title = "Stroke Coach",
                subtitle = "Rowing techniques • force curve, 1:2 rhythm & drills",
                accentHex = "#38BDF8"
            ) {
                launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_GAMES, "game_coach")
                launchGameView(4, autoStart = false)
            },
            HomeCardItem(
                id = "game_aurora",
                icon = "🌅",
                title = "Aurora Chase",
                subtitle = "Atmospheric side-scroller • evolving craft & flow",
                accentHex = "#F59E0B"
            ) {
                launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_GAMES, "game_aurora")
                launchGameView(3, autoStart = false)
            },
            HomeCardItem(
                id = "game_fighter",
                icon = "🛸",
                title = "Rocket Fighter Chase",
                subtitle = "3D sky islands, lasers & power-ups",
                accentHex = "#F97316"
            ) {
                launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_GAMES, "game_fighter")
                launchGameView(2, autoStart = false)
            },
            HomeCardItem(
                id = "game_rocket",
                icon = "🚀",
                title = "Vertical Rocket Race",
                subtitle = "Ghost pacer boosters vs your bests",
                accentHex = "#38BDF8"
            ) {
                launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_GAMES, "game_rocket")
                launchGameView(0, autoStart = false)
            },
            HomeCardItem(
                id = "game_water",
                icon = "🌊",
                title = "Scenic Water Pace",
                subtitle = "Calm water lanes & live pace splits",
                accentHex = "#06B6D4"
            ) {
                launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_GAMES, "game_water")
                launchGameView(1, autoStart = false)
            }
        )
        val sortedGames = launcherPrefs.sortRowByRecent(name, LauncherPrefs.ROW_GAMES, gameCards) { it.id }

        // Row 3: Streaming Apps (+ Ghost HUD)
        val candidates = listOf(
            AppCandidate("Netflix", "com.netflix.mediaclient", "🎬", "#E50914", "Full-screen + Ghost HUD"),
            AppCandidate("Prime Video", "com.amazon.avod.thirdpartyclient", "📺", "#00A8E1", "Full-screen + Ghost HUD"),
            AppCandidate("Disney+", "com.disney.disneyplus", "✨", "#2563EB", "Full-screen + Ghost HUD"),
            AppCandidate("Paramount+", "com.cbs.app", "⛰️", "#0284C7", "Full-screen + Ghost HUD"),
            AppCandidate("SmartTube", "org.smarttube.stable", "▶️", "#EF4444", "Ad-free YouTube + Ghost HUD"),
            AppCandidate("SmartTube", "org.smarttube.beta", "▶️", "#EF4444", "Ad-free YouTube + Ghost HUD"),
            AppCandidate("SmartTube", "com.teamsmart.videomanager.tv", "▶️", "#EF4444", "Ad-free YouTube + Ghost HUD"),
            AppCandidate("SmartTube", "com.liskovsoft.smarttubetv.beta", "▶️", "#EF4444", "Ad-free YouTube + Ghost HUD"),
            AppCandidate("YouTube", "com.google.android.youtube", "▶️", "#DC2626", "Full-screen + Ghost HUD"),
            AppCandidate("NewPipe", "org.schabi.newpipe", "📹", "#DC2626", "Full-screen + Ghost HUD"),
            AppCandidate("Plex", "com.plexapp.android", "🎞️", "#F59E0B", "Full-screen + Ghost HUD"),
            AppCandidate("Brave", "com.brave.browser", "🦁", "#F97316", "Browser + Ghost HUD"),
            AppCandidate("Aurora Store", "com.aurora.store", "🛍️", "#38BDF8", "Install Netflix, Prime, Disney+ & more"),
            AppCandidate("Catch", "app.catchrower.catch", "🚣", "#10B981", "Launch Catch Rower app")
        )
        val addedLabels = mutableSetOf<String>()
        val appCards = mutableListOf<HomeCardItem>()
        for (c in candidates) {
            if (c.label in addedLabels) continue
            val launchIntent = packageManager.getLaunchIntentForPackage(c.pkg)
                ?: packageManager.getLeanbackLaunchIntentForPackage(c.pkg)
            if (launchIntent != null) {
                addedLabels.add(c.label)
                val appId = "app_${c.label.lowercase().replace(" ", "_")}"
                val appIcon = try {
                    packageManager.getApplicationIcon(c.pkg)
                } catch (_: Throwable) {
                    null
                }
                appCards.add(
                    HomeCardItem(
                        id = appId,
                        icon = c.icon,
                        title = c.label,
                        subtitle = c.desc,
                        accentHex = c.accentHex,
                        iconDrawable = appIcon
                    ) {
                        launcherPrefs.recordCardUsed(name, LauncherPrefs.ROW_APPS, appId)
                        launchAppFullScreen(c.label, c.pkg)
                    }
                )
            }
        }
        val sortedApps = launcherPrefs.sortRowByRecent(name, LauncherPrefs.ROW_APPS, appCards) { it.id }

        // Row 4: Rower & Settings
        val hrSub = when {
            hr.bpm > 0 -> "${hr.deviceName} (${hr.bpm} bpm)"
            hr.connected -> "${hr.deviceName} connected"
            else -> "Pair Apple Watch or BLE strap"
        }
        val rolling = db.getRolling30DayIndex(name)
        LiveTelemetryBus.publishRollingIndex(rolling)
        val iqSub = if (rolling.overallIndex > 0) {
            "Index ${rolling.overallIndex} • P ${rolling.precision30d} • W ${rolling.power30d} • E ${rolling.endurance30d}"
        } else {
            "30-day Precision, Power & Endurance"
        }
        val settingsCards = listOf(
            HomeCardItem(
                id = "set_stroke_iq",
                icon = "📊",
                title = "Stroke IQ Index",
                subtitle = iqSub,
                accentHex = "#38BDF8"
            ) {
                recordSettingsCard("set_stroke_iq")
                showPerformanceIndexDialog()
            },
            HomeCardItem(
                id = "set_calibration",
                icon = "🎛️",
                title = "Calibration & Tuner",
                subtitle = if (launcherPrefs.hasSlideCalibration()) {
                    "Calibrated %.2fm • Peak %d%%".format(
                        launcherPrefs.getCalibratedEngagedSpanM(),
                        launcherPrefs.getTargetPeakPct()
                    )
                } else {
                    "Live force curve, clutch slip & BT sync"
                },
                accentHex = "#38BDF8"
            ) {
                recordSettingsCard("set_calibration")
                showCalibrationTunerDialog()
            },
            HomeCardItem(
                id = "set_console_setup",
                icon = "🛠️",
                title = "Console Setup & Apps",
                subtitle = run {
                    val st = ConsoleSetupManager.isSmartTubeInstalled(this)
                    val au = ConsoleSetupManager.isAuroraStoreInstalled(this)
                    when {
                        st && au -> "Permissions, SmartTube ✓ & Aurora ✓"
                        st -> "Permissions, SmartTube ✓ & Aurora Store"
                        else -> "1-tap permissions, SmartTube & Aurora"
                    }
                },
                accentHex = "#10B981"
            ) {
                recordSettingsCard("set_console_setup")
                showConsoleSetupDialog(isFirstRun = false)
            },
            HomeCardItem(
                id = "set_updates",
                icon = "⬇️",
                title = "Check for Updates",
                subtitle = "Installed v${getInstalledVersionName()} • GitHub Releases",
                accentHex = "#0EA5E9"
            ) {
                recordSettingsCard("set_updates")
                showRowDeckUpdaterDialog()
            },
            HomeCardItem(
                id = "set_wallpaper",
                icon = "🖼️",
                title = "Water Wallpaper",
                subtitle = wallpaper.title,
                accentHex = "#06B6D4"
            ) {
                recordSettingsCard("set_wallpaper")
                showWallpaperPickerDialog()
            },
            HomeCardItem(
                id = "set_pull_to_start",
                icon = "⚡",
                title = "Pull-to-Start",
                subtitle = pullToStart.label,
                accentHex = "#10B981"
            ) {
                recordSettingsCard("set_pull_to_start")
                showPullToStartDialog()
            },
            HomeCardItem(
                id = "set_login_timeout",
                icon = "⏱️",
                title = "Wake-Up Login",
                subtitle = launcherPrefs.getLoginTimeoutLabel(),
                accentHex = "#8B5CF6"
            ) {
                recordSettingsCard("set_login_timeout")
                showLoginTimeoutDialog()
            },
            HomeCardItem(
                id = "set_drag",
                icon = "🎚️",
                title = "Drag / Resistance",
                subtitle = "Current: $displayDrag ${dragFeelLabel(displayDrag)}",
                accentHex = "#38BDF8"
            ) {
                recordSettingsCard("set_drag")
                showDragControlDialog()
            },
            HomeCardItem(
                id = "set_hr",
                icon = "❤️",
                title = "Heart Rate (BLE)",
                subtitle = hrSub,
                accentHex = "#F43F5E"
            ) {
                recordSettingsCard("set_hr")
                openHeartRatePickerWithPermission()
            },
            HomeCardItem(
                id = "set_trophies",
                icon = "🏆",
                title = "Trophy Shelf & Board",
                subtitle = "${stats.totalRows} rows • 🔥 ${stats.streakDays}d streak",
                accentHex = "#F59E0B"
            ) {
                recordSettingsCard("set_trophies")
                showHistoryDialog()
            },
            HomeCardItem(
                id = "set_profiles",
                icon = "👥",
                title = "Manage Profiles",
                subtitle = "Switch, rename, or add rowers",
                accentHex = "#38BDF8"
            ) {
                recordSettingsCard("set_profiles")
                showProfileSwitcherDialog()
            },
            HomeCardItem(
                id = "set_wifi_adb",
                icon = "📡",
                title = "Wireless ADB",
                subtitle = wirelessAdbCardSubtitle(),
                accentHex = "#0EA5E9"
            ) {
                recordSettingsCard("set_wifi_adb")
                showWirelessAdbDialog()
            },
            HomeCardItem(
                id = "set_sim",
                icon = "🧪",
                title = "Simulator Mode",
                subtitle = "Test games without rowing",
                accentHex = "#0F766E"
            ) {
                recordSettingsCard("set_sim")
                launchPreferredGameFromWorkout()
                if (!simEnabled) toggleSim()
            },
            HomeCardItem(
                id = "set_raw",
                icon = "📟",
                title = "Raw Serial Debug",
                subtitle = "Live packets, integrity & drag echo",
                accentHex = "#64748B"
            ) {
                recordSettingsCard("set_raw")
                if (!showRaw) toggleRaw()
                launchPreferredGameFromWorkout()
            },
            HomeCardItem(
                id = "set_serial_replay",
                icon = "📼",
                title = "Serial Record & Replay",
                subtitle = when {
                    serial.isRecording() -> "● Recording live serial log..."
                    serial.isReplaying() -> "▶ Replaying saved log..."
                    else -> "${serial.listRecordings().size} saved log(s) • test games off-rower"
                },
                accentHex = "#8B5CF6"
            ) {
                recordSettingsCard("set_serial_replay")
                showSerialReplayDialog()
            }
        )
        val sortedSettings = launcherPrefs.sortRowByRecent(name, LauncherPrefs.ROW_SETTINGS, settingsCards) { it.id }

        homeDashboardView.renderRows(
            listOf(
                HomeDashboardView.RowSpec(
                    title = "Workouts & Circuits",
                    items = sortedWorkouts,
                    lastUsedId = launcherPrefs.getLastUsedCardId(name, LauncherPrefs.ROW_WORKOUTS)
                ),
                HomeDashboardView.RowSpec(
                    title = "Video Workouts (SmartTube)",
                    items = sortedVideoWorkouts,
                    lastUsedId = launcherPrefs.getLastUsedCardId(name, LauncherPrefs.ROW_VIDEO_WORKOUTS)
                ),
                HomeDashboardView.RowSpec(
                    title = "Rowing Games",
                    items = sortedGames,
                    lastUsedId = launcherPrefs.getLastUsedCardId(name, LauncherPrefs.ROW_GAMES)
                ),
                HomeDashboardView.RowSpec(
                    title = "Streaming Apps (+ Ghost HUD)",
                    items = sortedApps,
                    lastUsedId = launcherPrefs.getLastUsedCardId(name, LauncherPrefs.ROW_APPS)
                ),
                HomeDashboardView.RowSpec(
                    title = "Rower & Settings",
                    items = sortedSettings,
                    lastUsedId = launcherPrefs.getLastUsedCardId(name, LauncherPrefs.ROW_SETTINGS)
                )
            )
        )
    }

    private fun recordSettingsCard(cardId: String) {
        launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_SETTINGS, cardId)
    }

    private fun resolvePullToStartMode(mode: PullToStartMode): Int = when (mode) {
        PullToStartMode.RIVER_DRUM -> 5
        PullToStartMode.AURORA -> 3
        PullToStartMode.FIGHTER -> 2
        PullToStartMode.ROCKET -> 0
        PullToStartMode.WATER -> 1
        PullToStartMode.LAST_USED, PullToStartMode.OFF -> {
            when (launcherPrefs.getLastUsedCardId(currentProfile.name, LauncherPrefs.ROW_GAMES)) {
                "game_drum" -> 5
                "game_coach" -> 4
                "game_aurora" -> 3
                "game_fighter" -> 2
                "game_water" -> 1
                else -> 0
            }
        }
    }

    private fun launchPreferredGameFromWorkout() {
        val lastGame = launcherPrefs.getLastUsedCardId(currentProfile.name, LauncherPrefs.ROW_GAMES)
        val mode = when (lastGame) {
            "game_drum" -> 5
            "game_coach" -> 4
            "game_aurora" -> 3
            "game_fighter" -> 2
            "game_water" -> 1
            else -> 0
        }
        launchGameView(mode, autoStart = false)
    }

    private fun launchGameView(viewMode: Int, autoStart: Boolean) {
        selectViewMode(viewMode)
        showScreen(ScreenMode.ACTIVE_ROW)
        if (autoStart && !engine.isRacing) {
            toggleRow()
        }
    }

    private fun applyCurrentWallpaper() {
        val theme = launcherPrefs.getWallpaper(currentProfile.name)
        val customFile = if (theme == WallpaperTheme.CUSTOM_PHOTO) {
            launcherPrefs.getCustomWallpaperFile(currentProfile.name)
        } else {
            null
        }
        wallpaperView.setTheme(theme, customFile)
    }

    private fun showWallpaperPickerDialog() {
        val name = currentProfile.name
        val current = launcherPrefs.getWallpaper(name)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(24, 16, 24, 14)
        }

        val intro = TextView(this).apply {
            text = "Choose a static water photograph for $name's start page, or import your own photo."
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 12)
        }
        container.addView(intro)

        var dialog: AlertDialog? = null
        val builtIns = WallpaperTheme.values().filter { it != WallpaperTheme.CUSTOM_PHOTO }
        for (theme in builtIns) {
            val isSelected = theme == current
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16, 12, 16, 12)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (isSelected) "#162844" else "#0F172A"))
                    cornerRadius = 12f
                    setStroke(2, Color.parseColor(if (isSelected) theme.accentHex else "#1E3A5F"))
                }
                setOnClickListener {
                    launcherPrefs.setWallpaper(name, theme)
                    applyCurrentWallpaper()
                    refreshHomeDashboard()
                    dialog?.dismiss()
                }
            }
            val title = TextView(this).apply {
                text = if (isSelected) "✓  ${theme.title}" else "    ${theme.title}"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            }
            val sub = TextView(this).apply {
                text = theme.subtitle
                textSize = 12f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, 2, 0, 0)
            }
            card.addView(title)
            card.addView(sub)
            container.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 })
        }

        val customBtn = pill("📷 Choose Custom Photo from Storage", Color.parseColor("#0F766E"), Color.WHITE) {
            dialog?.dismiss()
            val pickIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(pickIntent, REQ_PICK_WALLPAPER)
            } catch (_: Throwable) {
                Toast.makeText(this, "No image picker available on device", Toast.LENGTH_LONG).show()
            }
        }
        container.addView(customBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 6 })

        dialog = AlertDialog.Builder(this)
            .setTitle("Water Wallpaper ($name)")
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun getInstalledVersionName(): String {
        return try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "0.5.0"
        } catch (_: Throwable) {
            "0.5.0"
        }
    }

    private fun maybeOfferFirstRunConsoleSetup() {
        if (setupPromptChecked || launcherPrefs.isSetupWizardDismissed()) return
        setupPromptChecked = true
        // Only auto-open on a fresh console missing overlay permission
        if (!ConsoleSetupManager.isOverlayGranted(this)) {
            handler.postDelayed({
                if (isInForeground && screenMode == ScreenMode.HOME && !calibrationTunerOpen) {
                    showConsoleSetupDialog(isFirstRun = true)
                }
            }, 600L)
        }
    }

    private fun showConsoleSetupDialog(isFirstRun: Boolean) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B192C"))
                cornerRadius = 22f
                setStroke(2, Color.parseColor("#1E3A5F"))
            }
            clipToOutline = true
            setPadding(28, 20, 28, 18)
        }

        val header = TextView(this).apply {
            text = if (isFirstRun) "🛠️  WELCOME TO ROWDECK — 1-TAP CONSOLE SETUP" else "🛠️  CONSOLE SETUP & COMPANION APPS"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }
        root.addView(header)

        val subtitle = TextView(this).apply {
            text = "Grant Magisk Superuser access once, then configure permissions, /dev/ttyS1 boot persistence, and optional media apps right from the screen."
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 6, 0, 14)
        }
        root.addView(subtitle)

        val statusBanner = TextView(this).apply {
            text = "Checking console status..."
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE047"))
            gravity = Gravity.CENTER
            setPadding(14, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#13233B"))
                cornerRadius = 12f
                setStroke(1, Color.parseColor("#1E3A5F"))
            }
        }
        root.addView(statusBanner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 14 })

        val cols = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }

        // Left column: Core Console Setup & Home Launcher
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 14, 16, 14)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1E36"))
                cornerRadius = 14f
                setStroke(1, Color.parseColor("#1E3A5F"))
            }
        }
        leftCol.addView(TextView(this).apply {
            text = "STEP 1: ROOTED CONSOLE PERMISSIONS & SERIAL"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#4ADE80"))
            setPadding(0, 0, 0, 8)
        })
        val coreChecklist = TextView(this).apply {
            text = "• Checking Magisk Root...\n• Checking Ghost HUD Overlay...\n• Checking BLE Heart Rate permission...\n• Checking /dev/ttyS1 boot script..."
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 0, 0, 12)
        }
        leftCol.addView(coreChecklist)

        val runSetupBtn = pill("⚡  RUN 1-TAP CONSOLE SETUP", Color.parseColor("#059669"), Color.WHITE) {}
        runSetupBtn.textSize = 14.5f
        runSetupBtn.gravity = Gravity.CENTER
        runSetupBtn.setPadding(18, 13, 18, 13)
        leftCol.addView(runSetupBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10 })

        val homeToggleBtn = pill("🏠  SET ROWDECK AS DEFAULT HOME", Color.parseColor("#1E3A5F"), Color.WHITE) {}
        homeToggleBtn.textSize = 13.5f
        homeToggleBtn.gravity = Gravity.CENTER
        homeToggleBtn.setPadding(18, 11, 18, 11)
        leftCol.addView(homeToggleBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // Right column: Optional Open-Source Media Companion Apps
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 14, 16, 14)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1E36"))
                cornerRadius = 14f
                setStroke(1, Color.parseColor("#1E3A5F"))
            }
        }
        rightCol.addView(TextView(this).apply {
            text = "STEP 2: OPTIONAL MEDIA APPS (1-TAP OFFICIAL RELEASES)"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, 8)
        })
        rightCol.addView(TextView(this).apply {
            text = "All RowDeck games, circuits, Stroke IQ & calibration work immediately. Add these free open-source apps for Video Workouts & streaming:"
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 0, 0, 12)
        })

        val smartTubeBtn = pill("▶️  INSTALL SMARTTUBE (VIDEO WORKOUTS)", Color.parseColor("#B91C1C"), Color.WHITE) {}
        smartTubeBtn.textSize = 13.5f
        smartTubeBtn.gravity = Gravity.CENTER
        smartTubeBtn.setPadding(16, 12, 16, 12)
        rightCol.addView(smartTubeBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10 })

        val auroraStoreBtn = pill("🛍️  INSTALL AURORA STORE (NETFLIX / PRIME / DISNEY+)", Color.parseColor("#0284C7"), Color.WHITE) {}
        auroraStoreBtn.textSize = 13.5f
        auroraStoreBtn.gravity = Gravity.CENTER
        auroraStoreBtn.setPadding(16, 12, 16, 12)
        rightCol.addView(auroraStoreBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10 })

        val companionNote = TextView(this).apply {
            text = "Installed streaming apps appear automatically on RowDeck's Streaming Apps (+ Ghost HUD) row."
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        rightCol.addView(companionNote)

        cols.addView(leftCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 14 })
        cols.addView(rightCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(cols, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 14 })

        var setupDialog: AlertDialog? = null
        var busy = false
        var latestStatus: ConsoleSetupManager.SetupStatus? = null

        fun setBanner(msg: String, colorHex: String = "#FDE047") {
            statusBanner.text = msg
            statusBanner.setTextColor(Color.parseColor(colorHex))
        }

        fun refreshStatus() {
            ConsoleSetupManager.inspectStatusAsync(this) { st ->
                runOnUiThread {
                    latestStatus = st
                    val mark = { ok: Boolean -> if (ok) "✅" else "⬜" }
                    coreChecklist.text =
                        "${mark(st.hasRoot)} Magisk Root (su)\n" +
                            "${mark(st.overlayGranted)} Ghost HUD Overlay Permission\n" +
                            "${mark(st.locationGranted)} BLE Heart Rate Permission\n" +
                            "${mark(st.serialBootScriptInstalled)} /dev/ttyS1 Boot Script\n" +
                            "${mark(st.isDefaultHome)} RowDeck Default Home Launcher"

                    homeToggleBtn.text = if (st.isDefaultHome) {
                        "🏠  DEFAULT HOME: ROWDECK ✓  (TAP TO CLEAR)"
                    } else {
                        "🏠  SET ROWDECK AS DEFAULT HOME LAUNCHER"
                    }
                    (homeToggleBtn.background as? GradientDrawable)?.setColor(
                        Color.parseColor(if (st.isDefaultHome) "#0F766E" else "#1E3A5F")
                    )

                    smartTubeBtn.text = if (st.smartTubeInstalled) {
                        "▶️  SMARTTUBE INSTALLED ✓  (TAP TO UPDATE)"
                    } else {
                        "▶️  INSTALL SMARTTUBE (AD-FREE VIDEO WORKOUTS)"
                    }
                    auroraStoreBtn.text = if (st.auroraStoreInstalled) {
                        "🛍️  AURORA STORE INSTALLED ✓  (TAP TO UPDATE)"
                    } else {
                        "🛍️  INSTALL AURORA STORE (NETFLIX / PRIME / DISNEY+)"
                    }

                    if (!busy) {
                        if (st.coreReady) {
                            setBanner("✅ Core console setup is complete! You can install companion apps or close anytime.", "#4ADE80")
                        } else if (!st.hasRoot) {
                            setBanner("⚠️ Tap 'RUN 1-TAP CONSOLE SETUP' and approve the Magisk Superuser prompt.", "#FACC15")
                        } else {
                            setBanner("Root detected! Tap 'RUN 1-TAP CONSOLE SETUP' to finish permissions & serial setup.", "#38BDF8")
                        }
                    }
                }
            }
        }

        runSetupBtn.setOnClickListener {
            if (busy) return@setOnClickListener
            busy = true
            setBanner("Running 1-tap console setup...", "#38BDF8")
            ConsoleSetupManager.runOneTapConsoleSetup(
                setAsHomeLauncher = true,
                onProgress = { msg -> runOnUiThread { setBanner(msg, "#38BDF8") } },
                onDone = { ok, msg ->
                    runOnUiThread {
                        busy = false
                        setBanner(if (ok) "✅ $msg" else "⚠️ $msg", if (ok) "#4ADE80" else "#FB7185")
                        if (ok) launcherPrefs.setSetupWizardDismissed(true)
                        refreshStatus()
                        if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
                    }
                }
            )
        }

        homeToggleBtn.setOnClickListener {
            if (busy) return@setOnClickListener
            val currentlyHome = latestStatus?.isDefaultHome == true
            busy = true
            setBanner(if (currentlyHome) "Clearing default Home launcher..." else "Setting RowDeck as default Home...", "#38BDF8")
            ConsoleSetupManager.setHomeLauncherAsync(!currentlyHome) { ok, msg ->
                runOnUiThread {
                    busy = false
                    setBanner(if (ok) "✅ $msg" else "⚠️ $msg", if (ok) "#4ADE80" else "#FB7185")
                    refreshStatus()
                }
            }
        }

        smartTubeBtn.setOnClickListener {
            if (busy) return@setOnClickListener
            busy = true
            setBanner("Starting SmartTube download...", "#38BDF8")
            ConsoleSetupManager.installSmartTubeAsync(
                context = this,
                onProgress = { msg -> runOnUiThread { setBanner(msg, "#38BDF8") } },
                onDone = { ok, msg ->
                    runOnUiThread {
                        busy = false
                        setBanner(if (ok) "✅ $msg" else "⚠️ $msg", if (ok) "#4ADE80" else "#FB7185")
                        refreshStatus()
                        if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
                    }
                }
            )
        }

        auroraStoreBtn.setOnClickListener {
            if (busy) return@setOnClickListener
            busy = true
            setBanner("Starting Aurora Store download...", "#38BDF8")
            ConsoleSetupManager.installAuroraStoreAsync(
                context = this,
                onProgress = { msg -> runOnUiThread { setBanner(msg, "#38BDF8") } },
                onDone = { ok, msg ->
                    runOnUiThread {
                        busy = false
                        setBanner(if (ok) "✅ $msg" else "⚠️ $msg", if (ok) "#4ADE80" else "#FB7185")
                        refreshStatus()
                        if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
                    }
                }
            )
        }

        val closeBtn = pill("✓  DONE", Color.parseColor("#334155"), Color.WHITE) {
            launcherPrefs.setSetupWizardDismissed(true)
            setupDialog?.dismiss()
        }
        closeBtn.textSize = 15f
        closeBtn.gravity = Gravity.CENTER
        closeBtn.setPadding(36, 12, 36, 12)
        root.addView(closeBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.END })

        setupDialog = AlertDialog.Builder(this)
            .setView(root)
            .create()
        setupDialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
        setupDialog.setOnDismissListener { enableImmersiveFullscreen() }
        setupDialog.show()
        val dm = resources.displayMetrics
        val targetWidth = (dm.widthPixels * 0.86f).toInt().coerceAtMost(1660)
        setupDialog.window?.apply {
            setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
        refreshStatus()
    }

    private fun showRowDeckUpdaterDialog() {
        val currentVer = getInstalledVersionName()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B192C"))
                cornerRadius = 22f
                setStroke(2, Color.parseColor("#1E3A5F"))
            }
            clipToOutline = true
            setPadding(28, 22, 28, 18)
        }

        root.addView(TextView(this).apply {
            text = "⬇️  ROWDECK UPDATES (GITHUB RELEASES)"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        })

        val statusTv = TextView(this).apply {
            text = "Installed: v$currentVer\nChecking github.com/Jimskalajim/RowDeck/releases..."
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 12)
        }
        root.addView(statusTv)

        val notesTv = TextView(this).apply {
            text = ""
            textSize = 12.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(16, 12, 16, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1E36"))
                cornerRadius = 12f
                setStroke(1, Color.parseColor("#1E3A5F"))
            }
            visibility = View.GONE
        }
        root.addView(notesTv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 14 })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        var updDialog: AlertDialog? = null
        var activeRelease: ConsoleSetupManager.ReleaseInfo? = null
        var updating = false

        val installBtn = pill("⬇️  DOWNLOAD & INSTALL UPDATE", Color.parseColor("#059669"), Color.WHITE) {
            val rel = activeRelease ?: return@pill
            if (updating) return@pill
            updating = true
            statusTv.text = "Downloading ${rel.apkName}..."
            statusTv.setTextColor(Color.parseColor("#38BDF8"))
            ConsoleSetupManager.downloadAndInstallRowDeckUpdateAsync(
                context = this,
                release = rel,
                onProgress = { msg -> runOnUiThread { statusTv.text = msg } },
                onDone = { ok, msg ->
                    runOnUiThread {
                        updating = false
                        statusTv.text = if (ok) "✅ $msg" else "⚠️ $msg"
                        statusTv.setTextColor(Color.parseColor(if (ok) "#4ADE80" else "#FB7185"))
                    }
                }
            )
        }
        installBtn.textSize = 14.5f
        installBtn.setPadding(24, 12, 24, 12)
        installBtn.visibility = View.GONE
        btnRow.addView(installBtn, wrapEnd(10))

        val closeBtn = pill("CLOSE", Color.parseColor("#334155"), Color.WHITE) {
            updDialog?.dismiss()
        }
        closeBtn.textSize = 14.5f
        closeBtn.setPadding(24, 12, 24, 12)
        btnRow.addView(closeBtn)
        root.addView(btnRow)

        updDialog = AlertDialog.Builder(this)
            .setView(root)
            .create()
        updDialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
        updDialog.setOnDismissListener { enableImmersiveFullscreen() }
        updDialog.show()
        val dm = resources.displayMetrics
        val targetWidth = (dm.widthPixels * 0.68f).toInt().coerceAtMost(1280)
        updDialog.window?.apply {
            setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }

        ConsoleSetupManager.checkRowDeckUpdateAsync(currentVer) { rel, err ->
            runOnUiThread {
                if (rel == null) {
                    statusTv.text = "Installed: v$currentVer\n${err ?: "No updates found."}"
                    statusTv.setTextColor(Color.parseColor("#FACC15"))
                } else {
                    activeRelease = rel
                    val mb = if (rel.apkSizeBytes > 0) " (%.1f MB)".format(rel.apkSizeBytes / (1024.0 * 1024.0)) else ""
                    if (rel.isNewer) {
                        statusTv.text = "🎉 New version available: ${rel.tagName}$mb  (installed v$currentVer)\nTap below to update in-place — all profiles & workouts are preserved!"
                        statusTv.setTextColor(Color.parseColor("#4ADE80"))
                        installBtn.text = "⬇️  INSTALL ${rel.tagName} NOW"
                    } else {
                        statusTv.text = "✅ You're up to date! Installed v$currentVer (latest release: ${rel.tagName}$mb)"
                        statusTv.setTextColor(Color.parseColor("#4ADE80"))
                        installBtn.text = "↻  REINSTALL ${rel.tagName}"
                    }
                    if (rel.releaseNotes.isNotBlank()) {
                        notesTv.text = rel.releaseNotes.take(900)
                        notesTv.visibility = View.VISIBLE
                    }
                    installBtn.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun applyCalibrationPrefsToEngine() {
        if (!::strokeIqEngine.isInitialized || !::launcherPrefs.isInitialized) return
        strokeIqEngine.forceEngageThresholdN = launcherPrefs.getForceEngageThresholdN()
        strokeIqEngine.targetPeakPct = launcherPrefs.getTargetPeakPct()
        strokeIqEngine.useCalibratedFullSlide = launcherPrefs.getUseCalibratedFullSlide()
        strokeIqEngine.calibratedCatchPosM = launcherPrefs.getCalibratedCatchM()
        strokeIqEngine.calibratedFinishPosM = launcherPrefs.getCalibratedFinishM()
        strokeIqEngine.calibratedEngagedSpanM = launcherPrefs.getCalibratedEngagedSpanM()
    }

    private fun showCalibrationTunerDialog() {
        applyCalibrationPrefsToEngine()
        calibrationTunerOpen = true
        var calDialog: AlertDialog? = null
        val calView = RowerCalibrationView(
            context = this,
            prefs = launcherPrefs,
            iqEngine = strokeIqEngine,
            onCalibrationChanged = {
                applyCalibrationPrefsToEngine()
                if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
            },
            onClose = { calDialog?.dismiss() }
        )

        calDialog = AlertDialog.Builder(this)
            .setView(calView)
            .create()
        calDialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
        calDialog.setOnDismissListener {
            calView.stopAndCleanup()
            calibrationTunerOpen = false
            applyCalibrationPrefsToEngine()
            if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
            enableImmersiveFullscreen()
        }
        calDialog.show()
        val dm = resources.displayMetrics
        val targetWidth = (dm.widthPixels * 0.92f).toInt().coerceAtMost(1780)
        calDialog.window?.apply {
            setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
    }

    private fun showPullToStartDialog() {
        val name = currentProfile.name
        val modes = PullToStartMode.values()
        val current = launcherPrefs.getPullToStart(name)
        val checkedIdx = modes.indexOf(current).coerceAtLeast(0)
        val labels = modes.map { it.label }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Pull-to-Start ($name)")
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val chosen = modes[which]
                launcherPrefs.setPullToStart(name, chosen)
                refreshHomeDashboard()
                Toast.makeText(this, "Pull-to-Start: ${chosen.label}", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showLoginTimeoutDialog() {
        val options = LauncherPrefs.TIMEOUT_OPTIONS
        val currentMin = launcherPrefs.getLoginTimeoutMinutes()
        val checkedIdx = options.indexOfFirst { it.first == currentMin }.let { if (it >= 0) it else 0 }
        val labels = options.map { it.second }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Wake-Up Profile Picker Timeout")
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val (mins, label) = options[which]
                launcherPrefs.setLoginTimeoutMinutes(mins)
                if (screenMode == ScreenMode.PROFILE_PICKER) {
                    refreshProfilePicker()
                } else if (screenMode == ScreenMode.HOME) {
                    refreshHomeDashboard()
                }
                Toast.makeText(this, "Login screen: $label", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun getLocalWifiIp(): String {
        return try {
            val ifaces = java.net.NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is java.net.Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress
                        if (!host.isNullOrBlank()) return host
                    }
                }
            }
            "No Wi-Fi IP"
        } catch (_: Throwable) {
            "No Wi-Fi IP"
        }
    }

    private fun readWirelessAdbPort(): Int {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("getprop", "service.adb.tcp.port"))
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor()
            out.toIntOrNull() ?: -1
        } catch (_: Throwable) {
            -1
        }
    }

    private fun wirelessAdbCardSubtitle(): String {
        val port = readWirelessAdbPort()
        val ip = getLocalWifiIp()
        return if (port > 0) {
            "ON • $ip:$port"
        } else {
            "Off • Tap for Wi-Fi updates ($ip)"
        }
    }

    private fun showWirelessAdbDialog() {
        val ip = getLocalWifiIp()
        val port = readWirelessAdbPort()
        val isOn = port > 0

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(24, 18, 24, 16)
        }

        val statusView = TextView(this).apply {
            text = if (isOn) {
                "Status: ENABLED (Port $port)\nConnect from your computer:\nadb connect $ip:$port"
            } else {
                "Status: DISABLED (USB only)\nConsole Wi-Fi IP: $ip\n\nEnable Wireless ADB to push RowDeck updates over your home Wi-Fi (persists across reboots)."
            }
            textSize = 14f
            setTextColor(if (isOn) Color.parseColor("#4ADE80") else Color.parseColor("#CBD5E1"))
            setPadding(0, 0, 0, 16)
        }
        container.addView(statusView)

        var dialog: AlertDialog? = null

        val enableBtn = pill("📡 ENABLE WIRELESS ADB (PORT 5555)", Color.parseColor("#0F766E"), Color.WHITE) {
            toggleWirelessAdbViaSu(enable = true) { ok ->
                runOnUiThread {
                    if (ok) {
                        Toast.makeText(this, "Wireless ADB ON — $ip:5555", Toast.LENGTH_LONG).show()
                        refreshHomeDashboard()
                        dialog?.dismiss()
                    } else {
                        Toast.makeText(this, "Could not enable Wireless ADB (check Magisk root)", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        container.addView(enableBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10 })

        val disableBtn = pill("🔒 DISABLE WIRELESS ADB (USB ONLY)", Color.parseColor("#991B1B"), Color.WHITE) {
            toggleWirelessAdbViaSu(enable = false) { ok ->
                runOnUiThread {
                    if (ok) {
                        Toast.makeText(this, "Wireless ADB disabled (USB only)", Toast.LENGTH_SHORT).show()
                        refreshHomeDashboard()
                        dialog?.dismiss()
                    } else {
                        Toast.makeText(this, "Could not disable Wireless ADB (check Magisk root)", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        container.addView(disableBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        dialog = AlertDialog.Builder(this)
            .setTitle("Wireless ADB (Wi-Fi Updates)")
            .setView(container)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun toggleWirelessAdbViaSu(enable: Boolean, onDone: (Boolean) -> Unit) {
        Thread({
            val ok = try {
                val cmd = if (enable) {
                    "mkdir -p /data/adb/service.d && " +
                        "printf '#!/system/bin/sh\\nsleep 8\\nsetprop service.adb.tcp.port 5555\\nstop adbd\\nstart adbd\\n' > /data/adb/service.d/98-rowdeck-adb-wifi.sh && " +
                        "chmod 755 /data/adb/service.d/98-rowdeck-adb-wifi.sh && " +
                        "setprop service.adb.tcp.port 5555 && stop adbd && start adbd"
                } else {
                    "rm -f /data/adb/service.d/98-rowdeck-adb-wifi.sh && " +
                        "setprop service.adb.tcp.port -1 && stop adbd && start adbd"
                }
                val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
                proc.waitFor() == 0
            } catch (_: Throwable) {
                false
            }
            onDone(ok)
        }, "RowDeckWifiAdb").apply {
            isDaemon = true
            start()
        }
    }

    private fun applyProfile(profile: FamilyProfile, showToast: Boolean = true) {
        currentProfile = profile
        profileStore.setActiveProfile(profile.name)
        profileBtn.text = "👤 ${profile.name} ▾"
        profileBtn.setTextColor(Color.parseColor(profile.accentHex))
        (profileBtn.background as? GradientDrawable)?.setStroke(2, Color.parseColor(profile.accentHex))
        serial.setProfile(profile.name)
        engine.reloadGhosts(profile.name)
        LiveTelemetryBus.publishRollingIndex(db.getRolling30DayIndex(profile.name))
        chaseView.setProfile(profile.name)
        auroraView.setProfile(profile.name)
        drumView.setProfile(profile.name)
        applyCurrentWallpaper()
        refreshStreakChip()
        if (screenMode == ScreenMode.HOME) {
            refreshHomeDashboard()
        } else if (screenMode == ScreenMode.PROFILE_PICKER) {
            refreshProfilePicker()
        }
        if (showToast) {
            Toast.makeText(this, "Switched to ${profile.name}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showProfileSwitcherDialog() {
        val profiles = profileStore.getProfiles()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(24, 18, 24, 14)
        }

        val subtitle = TextView(this).apply {
            text = "Tap a name to switch. Use ⚖️ for Age/Sex/Weight, ✎ to rename (keeps history), or ✕ to delete."
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 12)
        }
        container.addView(subtitle)

        var dialog: AlertDialog? = null
        for (p in profiles) {
            val isCurrent = p.name.equals(currentProfile.name, ignoreCase = true)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 6, 0, 6)
            }
            val bioTag = if (p.hasBiometrics) "\n${p.biometricsSummary()} • Max HR ${p.maxHrBpm}" else "\nTap ⚖️ to set Age/Sex/Weight"
            val selectBtn = TextView(this).apply {
                text = (if (isCurrent) "✓  ${p.name}" else "    ${p.name}") + bioTag
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(16, 10, 16, 10)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (isCurrent) "#162844" else "#0F172A"))
                    cornerRadius = 12f
                    setStroke(2, Color.parseColor(p.accentHex))
                }
                setOnClickListener {
                    applyProfile(p)
                    dialog?.dismiss()
                }
            }
            row.addView(selectBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 })

            val bioBtn = pill("⚖️", Color.parseColor("#0F766E"), Color.WHITE) {
                dialog?.dismiss()
                showEditBiometricsDialog(p)
            }
            row.addView(bioBtn, wrapEnd(6))

            val boardToggle = pill(
                if (p.showOnLeaderboard) "🏆 ON" else "Board OFF",
                Color.parseColor(if (p.showOnLeaderboard) "#0F766E" else "#1E293B"),
                Color.WHITE
            ) {
                profileStore.setLeaderboardOptIn(p.name, !p.showOnLeaderboard)
                if (p.name.equals(currentProfile.name, ignoreCase = true)) {
                    currentProfile = currentProfile.copy(showOnLeaderboard = !p.showOnLeaderboard)
                }
                dialog?.dismiss()
                showProfileSwitcherDialog()
            }
            row.addView(boardToggle, wrapEnd(6))

            val renameBtn = pill("✎", Color.parseColor("#1E293B"), Color.parseColor("#38BDF8")) {
                dialog?.dismiss()
                showRenameProfileDialog(p)
            }
            row.addView(renameBtn, wrapEnd(6))

            if (profiles.size > 1) {
                val delBtn = pill("✕", Color.parseColor("#7F1D1D"), Color.WHITE) {
                    dialog?.dismiss()
                    confirmDeleteProfile(p)
                }
                row.addView(delBtn)
            }
            container.addView(row)
        }

        dialog = AlertDialog.Builder(this)
            .setTitle("Who's Rowing?")
            .setView(ScrollView(this).apply { addView(container) })
            .setNeutralButton("+ Add Profile") { _, _ -> showAddProfileDialog(enterHomeOnCreate = false) }
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showRenameProfileDialog(profile: FamilyProfile) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 16, 28, 8)
        }
        val input = EditText(this).apply {
            setText(profile.name)
            setSelection(profile.name.length)
            hint = "New profile name"
            setSingleLine(true)
        }
        box.addView(input)

        AlertDialog.Builder(this)
            .setTitle("Rename ${profile.name}")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val newName = input.text.toString().trim()
                val renamed = profileStore.renameProfile(profile.name, newName)
                if (renamed != null) {
                    db.renameProfileSessions(profile.name, renamed.name)
                    if (profile.name.equals(currentProfile.name, ignoreCase = true)) {
                        applyProfile(renamed, showToast = false)
                    }
                    Toast.makeText(this, "Renamed to ${renamed.name}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Name is empty or already exists", Toast.LENGTH_SHORT).show()
                }
                showProfileSwitcherDialog()
            }
            .setNegativeButton("Cancel") { _, _ -> showProfileSwitcherDialog() }
            .show()
    }

    private fun confirmDeleteProfile(profile: FamilyProfile) {
        AlertDialog.Builder(this)
            .setTitle("Delete ${profile.name}?")
            .setMessage("This removes ${profile.name} and their saved workout history from RowDeck.")
            .setPositiveButton("Delete") { _, _ ->
                val wasCurrent = profile.name.equals(currentProfile.name, ignoreCase = true)
                if (profileStore.deleteProfile(profile.name)) {
                    db.clearAllSessions(profile.name)
                    if (wasCurrent) {
                        applyProfile(profileStore.getActiveProfile(), showToast = false)
                    }
                    Toast.makeText(this, "Deleted ${profile.name}", Toast.LENGTH_SHORT).show()
                }
                showProfileSwitcherDialog()
            }
            .setNegativeButton("Cancel") { _, _ -> showProfileSwitcherDialog() }
            .show()
    }

    private fun showEditBiometricsDialog(profile: FamilyProfile) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 16, 28, 8)
        }
        val info = TextView(this).apply {
            text = "Used to normalize Power & Endurance scores (0–1,000), calculate your Tanaka Max HR & Z1–Z5 zones, and compute HR-adjusted calories."
            textSize = 12f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, 0, 0, 12)
        }
        box.addView(info)

        val ageInput = EditText(this).apply {
            hint = "Age (years, e.g. 42)"
            inputType = InputType.TYPE_CLASS_NUMBER
            if (profile.age in 10..99) setText(profile.age.toString())
        }
        val weightInput = EditText(this).apply {
            hint = "Weight (lbs, e.g. 180)"
            inputType = InputType.TYPE_CLASS_NUMBER
            if (profile.weightLbs in 50..500) setText(profile.weightLbs.toString())
        }
        val sexGroup = RadioGroup(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 4)
        }
        val rbMale = RadioButton(this).apply { id = View.generateViewId(); text = "Male  " }
        val rbFemale = RadioButton(this).apply { id = View.generateViewId(); text = "Female  " }
        val rbUnspec = RadioButton(this).apply { id = View.generateViewId(); text = "Unspecified" }
        sexGroup.addView(rbMale)
        sexGroup.addView(rbFemale)
        sexGroup.addView(rbUnspec)
        when (profile.sex) {
            ProfileSex.MALE -> sexGroup.check(rbMale.id)
            ProfileSex.FEMALE -> sexGroup.check(rbFemale.id)
            ProfileSex.UNSPECIFIED -> sexGroup.check(rbUnspec.id)
        }

        box.addView(ageInput)
        box.addView(weightInput)
        box.addView(sexGroup)

        AlertDialog.Builder(this)
            .setTitle("Biometrics — ${profile.name}")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val age = ageInput.text.toString().trim().toIntOrNull() ?: 0
                val weight = weightInput.text.toString().trim().toIntOrNull() ?: 0
                val sex = when (sexGroup.checkedRadioButtonId) {
                    rbMale.id -> ProfileSex.MALE
                    rbFemale.id -> ProfileSex.FEMALE
                    else -> ProfileSex.UNSPECIFIED
                }
                val updated = profileStore.updateProfileBiometrics(profile.name, age, sex, weight)
                if (updated != null && updated.name.equals(currentProfile.name, ignoreCase = true)) {
                    currentProfile = updated
                    if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
                }
                Toast.makeText(
                    this,
                    "Saved biometrics (${updated?.biometricsSummary() ?: "updated"})",
                    Toast.LENGTH_SHORT
                ).show()
                showProfileSwitcherDialog()
            }
            .setNegativeButton("Cancel") { _, _ -> showProfileSwitcherDialog() }
            .show()
    }

    private fun showAddProfileDialog(enterHomeOnCreate: Boolean = false) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 16, 28, 8)
        }
        val input = EditText(this).apply {
            hint = "Name (e.g., Alex, Guest)"
            setSingleLine(true)
        }
        val ageInput = EditText(this).apply {
            hint = "Age (optional, for HR zones & Stroke IQ)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val weightInput = EditText(this).apply {
            hint = "Weight in lbs (optional)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val sexGroup = RadioGroup(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 6, 0, 6)
        }
        val rbMale = RadioButton(this).apply { id = View.generateViewId(); text = "Male  " }
        val rbFemale = RadioButton(this).apply { id = View.generateViewId(); text = "Female  " }
        val rbUnspec = RadioButton(this).apply { id = View.generateViewId(); text = "Unspecified" }
        sexGroup.addView(rbMale)
        sexGroup.addView(rbFemale)
        sexGroup.addView(rbUnspec)
        sexGroup.check(rbUnspec.id)

        val optInCheck = CheckBox(this).apply {
            text = "Include on Family Leaderboard"
            isChecked = true
        }
        box.addView(input)
        box.addView(ageInput)
        box.addView(weightInput)
        box.addView(sexGroup)
        box.addView(optInCheck)

        AlertDialog.Builder(this)
            .setTitle("Add Family Profile")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Add") { _, _ ->
                val age = ageInput.text.toString().trim().toIntOrNull() ?: 0
                val weight = weightInput.text.toString().trim().toIntOrNull() ?: 0
                val sex = when (sexGroup.checkedRadioButtonId) {
                    rbMale.id -> ProfileSex.MALE
                    rbFemale.id -> ProfileSex.FEMALE
                    else -> ProfileSex.UNSPECIFIED
                }
                val created = profileStore.addProfile(
                    name = input.text.toString(),
                    showOnLeaderboard = optInCheck.isChecked,
                    age = age,
                    sex = sex,
                    weightLbs = weight
                )
                if (created != null) {
                    applyProfile(created, showToast = !enterHomeOnCreate)
                    if (enterHomeOnCreate) {
                        showScreen(ScreenMode.HOME)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showFamilyLeaderboardDialog() {
        val optedIn = profileStore.getProfiles().filter { it.showOnLeaderboard }
        val ranked = optedIn.map { p -> p to db.getProfileStats(p.name) }
            .sortedByDescending { it.second.weeklyMeters }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(24, 18, 24, 16)
        }

        val header = TextView(this).apply {
            text = "OPT-IN FAMILY LEADERBOARD (7-DAY METERS)"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE047"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }
        container.addView(header)

        if (ranked.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No profiles opted in yet. Open Manage Profiles to turn Board ON."
                textSize = 14f
                setTextColor(Color.parseColor("#CBD5E1"))
                gravity = Gravity.CENTER
                setPadding(0, 12, 0, 12)
            }
            container.addView(empty)
        } else {
            val medals = listOf("🥇", "🥈", "🥉")
            ranked.forEachIndexed { idx, (p, st) ->
                val rankIcon = medals.getOrElse(idx) { "#${idx + 1}" }
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(16, 12, 16, 12)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#162844"))
                        cornerRadius = 12f
                        setStroke(2, Color.parseColor(p.accentHex))
                    }
                }
                val topLine = TextView(this).apply {
                    text = "$rankIcon  ${p.name}   —   %.0f m this week".format(st.weeklyMeters)
                    textSize = 16f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                }
                val subLine = TextView(this).apply {
                    text = "Best Split: %s   •   %d rows   •   Lifetime: %.0f m   •   🔥 %dd streak".format(
                        formatSplit(st.bestSplitSeconds),
                        st.totalRows,
                        st.lifetimeMeters,
                        st.streakDays
                    )
                    textSize = 12f
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setPadding(0, 4, 0, 0)
                }
                card.addView(topLine)
                card.addView(subLine)
                container.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 })
            }
        }

        AlertDialog.Builder(this)
            .setTitle("🏆 Family Board")
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun evaluateLiveAwards(state: GhostState) {
        val m = state.metrics
        val dist = m.distanceMeters
        val now = System.currentTimeMillis()

        if (!goalCompletedThisRow) {
            val hitDist = activeGoal.type == RowGoal.GoalType.DISTANCE &&
                activeGoal.targetMeters > 0.0 && dist >= activeGoal.targetMeters
            val hitTime = activeGoal.type == RowGoal.GoalType.TIME &&
                activeGoal.targetSeconds > 0.0 && m.elapsedSeconds >= activeGoal.targetSeconds
            if (hitDist || hitTime) {
                goalCompletedThisRow = true
                fireBanner("🏁 GOAL COMPLETE!", "${activeGoal.label} crushed — great row!", "#10B981")
                finishRowAndShowSummary()
                return
            }
        }

        if (dist < 30.0) {
            wasAheadOfAvg = state.deltaVsAvgMeters > 0.0
            wasAheadOfYest = state.deltaVsYesterdayMeters > 0.0
            return
        }

        val aheadYest = state.deltaVsYesterdayMeters > 2.0
        if (aheadYest && !wasAheadOfYest && now - lastYestBannerMs > 20_000L) {
            lastYestBannerMs = now
            fireBanner("🏆 PASSED YESTERDAY!", "You're ahead of yesterday's pace", "#F59E0B")
        }
        if (aheadYest) wasAheadOfYest = true
        else if (state.deltaVsYesterdayMeters < -3.0) wasAheadOfYest = false

        val aheadAvg = state.deltaVsAvgMeters > 2.0
        if (aheadAvg && !wasAheadOfAvg && now - lastAvgBannerMs > 20_000L) {
            lastAvgBannerMs = now
            fireBanner("⚡ PASSED AVERAGE!", "Faster than your rolling average", "#38BDF8")
        }
        if (aheadAvg) wasAheadOfAvg = true
        else if (state.deltaVsAvgMeters < -3.0) wasAheadOfAvg = false

        val yestTotal = engine.yesterdaySession?.totalDistanceMeters ?: 0.0
        if (!surpassedYestDist && yestTotal >= 100.0 && dist > yestTotal) {
            surpassedYestDist = true
            fireBanner(
                "🚀 BEAT YESTERDAY'S DISTANCE!",
                "Past %.0f m — keep rolling!".format(yestTotal),
                "#F97316"
            )
        }

        val avgTotal = engine.avgSessionDistanceMeters
        if (!surpassedAvgDist && avgTotal >= 100.0 && dist > avgTotal) {
            surpassedAvgDist = true
            fireBanner(
                "🔥 BEAT AVERAGE DISTANCE!",
                "Past your %.0f m average!".format(avgTotal),
                "#22C55E"
            )
        }

        if (activeGoal.type == RowGoal.GoalType.OPEN) {
            val bucket = (dist / 500.0).toInt()
            if (bucket > lastMilestone500 && bucket >= 1) {
                lastMilestone500 = bucket
                fireBanner("⭐ ${bucket * 500} m MILESTONE!", "Strong steady pace", "#A855F7")
            }
        }
    }

    private fun fireBanner(title: String, subtitle: String, colorHex: String) {
        val banner = LiveAwardBanner(
            title = title,
            subtitle = subtitle,
            accentColor = Color.parseColor(colorHex)
        )
        rocketView.triggerCelebration(banner)
        LiveTelemetryBus.publishBanner(banner)
    }

    private fun resetAwardTrackers() {
        peakWattsThisRow = 0
        hrSumThisRow = 0L
        hrSamplesThisRow = 0
        maxHrThisRow = 0
        lastHrSampleMs = 0L
        wasAheadOfAvg = false
        wasAheadOfYest = false
        lastAvgBannerMs = 0L
        lastYestBannerMs = 0L
        surpassedYestDist = false
        surpassedAvgDist = false
        lastMilestone500 = 0
        goalCompletedThisRow = false
        lastIntervalPhaseIdx = -1
    }

    private fun applyCircuit(workout: IntervalWorkout?) {
        activeCircuit = workout
        lastIntervalPhaseIdx = -1
        if (workout == null) {
            circuitBtn.text = "CIRCUIT ▾"
            (circuitBtn.background as? GradientDrawable)?.setColor(Color.parseColor("#4C1D95"))
            intervalStrip.visibility = View.GONE
            LiveTelemetryBus.publishIntervalState(null)
            serial.setDrag(manualTargetDrag)
        } else {
            circuitBtn.text = "⚡ ${workout.name} (${circuitIntensity.badge}) ▾"
            (circuitBtn.background as? GradientDrawable)?.setColor(Color.parseColor("#C2410C"))
            val goal = RowGoal(
                type = RowGoal.GoalType.TIME,
                targetSeconds = workout.totalSeconds.toDouble(),
                label = "${workout.name} (${workout.totalMinutesLabel})"
            )
            applyGoal(goal, clearCircuit = false)
            val preview = workout.evaluate(0.0, circuitIntensity)
            LiveTelemetryBus.publishIntervalState(preview)
            renderIntervalStrip(preview, latestMetrics.spm)
        }
    }

    private fun showCircuitPicker() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(24, 16, 24, 16)
        }

        val intensityLabel = TextView(this).apply {
            text = "DRAG INTENSITY (LIGHT / MED / HEAVY)"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 8)
        }
        container.addView(intensityLabel)

        val intensityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 14)
        }
        var dialog: AlertDialog? = null
        val intensityBtns = mutableListOf<Pair<CircuitIntensity, TextView>>()
        fun refreshIntensityButtons() {
            for ((level, btn) in intensityBtns) {
                val active = level == circuitIntensity
                val bg = when {
                    !active -> "#1E293B"
                    level == CircuitIntensity.LIGHT -> "#0F766E"
                    level == CircuitIntensity.MEDIUM -> "#0284C7"
                    else -> "#C2410C"
                }
                (btn.background as? GradientDrawable)?.apply {
                    setColor(Color.parseColor(bg))
                    setStroke(if (active) 2 else 0, Color.WHITE)
                }
            }
        }
        val levelSpecs = listOf(
            CircuitIntensity.LIGHT to "Light (70-125)",
            CircuitIntensity.MEDIUM to "Med (85-185)",
            CircuitIntensity.HEAVY to "Heavy (85-275)"
        )
        for ((idx, pair) in levelSpecs.withIndex()) {
            val (level, text) = pair
            val btn = pill(text, Color.parseColor("#1E293B"), Color.WHITE) {
                circuitIntensity = level
                refreshIntensityButtons()
                if (activeCircuit != null) {
                    applyCircuit(activeCircuit)
                }
            }
            intensityBtns.add(level to btn)
            intensityRow.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < levelSpecs.lastIndex) marginEnd = 8
            })
        }
        refreshIntensityButtons()
        container.addView(intensityRow)

        val offBtn = pill("Off (Standard Goal / Just Row)", Color.parseColor("#1E293B"), Color.parseColor("#CBD5E1")) {
            applyCircuit(null)
            applyGoal(RowGoal.DEFAULT, clearCircuit = true)
            Toast.makeText(this, "Circuit mode off", Toast.LENGTH_SHORT).show()
            dialog?.dismiss()
        }
        container.addView(offBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10 })

        for (workout in IntervalWorkout.PRESETS) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16, 12, 16, 12)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (activeCircuit?.id == workout.id) "#162844" else "#0F172A"))
                    cornerRadius = 12f
                    setStroke(2, Color.parseColor(if (activeCircuit?.id == workout.id) "#F97316" else "#1E3A5F"))
                }
                setOnClickListener {
                    if (workout.hasVideo) {
                        launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_VIDEO_WORKOUTS, "vid_${workout.id}")
                    } else {
                        launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_WORKOUTS, "wk_${workout.id}")
                    }
                    applyCircuit(workout)
                    dialog?.dismiss()
                    if (workout.hasVideo) {
                        if (!engine.isRacing) toggleRow()
                        circuitWallClockStartMs = System.currentTimeMillis()
                        lastIntervalPhaseIdx = -1
                        openVideoInSmartTube(workout.videoId!!, workout.videoStartSec)
                    } else {
                        circuitWallClockStartMs = 0L
                        showBackdropPicker(
                            titleLabel = "${workout.name} (${workout.totalMinutesLabel})",
                            allowKeepCurrent = (screenMode == ScreenMode.ACTIVE_ROW)
                        )
                    }
                }
            }
            val titleView = TextView(this).apply {
                text = if (workout.hasVideo) {
                    "🎬 ${workout.name}  (${workout.totalMinutesLabel})  •  1-TAP VIDEO SYNC"
                } else {
                    "⚡ ${workout.name}  (${workout.totalMinutesLabel})"
                }
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (workout.hasVideo) Color.parseColor("#38BDF8") else Color.WHITE)
            }
            val subView = TextView(this).apply {
                text = workout.subtitle
                textSize = 12f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, 2, 0, 0)
            }
            card.addView(titleView)
            card.addView(subView)
            container.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 })
        }

        dialog = AlertDialog.Builder(this)
            .setTitle("Circuit & Interval Trainer")
            .setView(ScrollView(this).apply { addView(container) })
            .setNegativeButton("Close", null)
            .show()
    }

    private fun renderIntervalStrip(state: IntervalLiveState?, currentSpm: Int) {
        if (state == null) {
            intervalStrip.visibility = View.GONE
            return
        }
        intervalStrip.visibility = View.VISIBLE
        val zoneColor = Color.parseColor(state.zoneColorHex)
        (intervalStrip.background as? GradientDrawable)?.setStroke(2, zoneColor)
        intervalPhaseText.text = "${state.phaseLabel} (${state.phaseIndex + 1}/${state.totalPhases})"
        intervalPhaseText.setTextColor(zoneColor)
        intervalCountdownText.text = formatClock(state.phaseRemainingSec)
        intervalTargetText.text = "TARGET ${state.targetSpmText} • DRAG ${state.targetDrag}"
        val (fbText, fbColor) = state.cadenceFeedback(currentSpm)
        intervalFeedbackText.text = "$fbText  •  ${state.cue}"
        intervalFeedbackText.setTextColor(Color.parseColor(fbColor))
        intervalNextText.text = "NEXT: ${state.nextPhaseLabel}"
        intervalVideoBtn.visibility = if (activeCircuit?.hasVideo == true) View.VISIBLE else View.GONE
    }

    private fun launchEmbeddedVideoWorkout(workout: IntervalWorkout) {
        val vid = workout.videoId ?: return
        circuitWallClockStartMs = System.currentTimeMillis()
        lastIntervalPhaseIdx = -1
        openVideoInSmartTube(vid, workout.videoStartSec)
    }

    private fun closeEmbeddedVideoWorkout() {
        videoWorkoutActive = false
        videoIsPlaying = false
        videoPlaybackSec = -1.0
        videoPlayerView.visibility = View.GONE
        if (activeCircuit != null && !engine.isRacing) {
            serial.setDrag(manualTargetDrag)
        }
    }

    private fun openVideoInSmartTube(videoId: String, startSec: Int) {
        videoPlayerView.stopVideo()
        closeEmbeddedVideoWorkout()
        val uri = Uri.Builder()
            .scheme("https")
            .authority("www.youtube.com")
            .appendPath("watch")
            .appendQueryParameter("v", videoId)
            .appendQueryParameter("t", "${startSec}s")
            .build()
        val smartTubePkgs = listOf(
            "org.smarttube.stable",
            "org.smarttube.beta",
            "com.teamsmart.videomanager.tv",
            "com.liskovsoft.smarttubetv.beta"
        )
        val installedPkg = smartTubePkgs.firstOrNull {
            packageManager.getLaunchIntentForPackage(it) != null ||
                packageManager.getLeanbackLaunchIntentForPackage(it) != null
        }
        if (installedPkg != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                ghostOverlayActive = true
                MediaGhostOverlayService.show(this, installedPkg)
            }
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage(installedPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (_: Throwable) {
            AlertDialog.Builder(this)
                .setTitle("Install SmartTube for Video Workouts?")
                .setMessage("SmartTube (free, open-source ad-free YouTube) powers RowDeck's Video Workouts and Scenic Rows. Install it now in 1 tap?")
                .setPositiveButton("Install SmartTube") { _, _ ->
                    showConsoleSetupDialog(isFirstRun = false)
                }
                .setNegativeButton("Not Now", null)
                .show()
        }
    }

    private fun applyGoal(goal: RowGoal, clearCircuit: Boolean = true) {
        if (clearCircuit && activeCircuit != null) {
            applyCircuit(null)
        }
        activeGoal = goal
        LiveTelemetryBus.setActiveGoal(goal)
        goalBtn.text = "GOAL: ${goal.label} ▾"
        val header = when (goal.type) {
            RowGoal.GoalType.DISTANCE -> "GOAL ${goal.label}"
            RowGoal.GoalType.TIME -> "TIME GOAL • ${goal.label}"
            RowGoal.GoalType.OPEN -> "JUST ROW • OPEN PACE"
        }
        rocketView.setGoalHeader(header)
    }

    private fun showGoalPicker(openActiveRowOnSelect: Boolean = false) {
        val labels = RowGoal.PRESETS.map { g ->
            when (g.type) {
                RowGoal.GoalType.DISTANCE -> "🏁 Distance: ${g.label}"
                RowGoal.GoalType.TIME -> "⏱ Time: ${g.label}"
                RowGoal.GoalType.OPEN -> "🌊 ${g.label} (Open Pace)"
            }
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Choose Row Goal")
            .setItems(labels) { _, which ->
                val chosen = RowGoal.PRESETS[which]
                applyGoal(chosen, clearCircuit = true)
                showBackdropPicker(
                    titleLabel = activeGoal.label,
                    allowKeepCurrent = !openActiveRowOnSelect && screenMode == ScreenMode.ACTIVE_ROW
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Secondary background chooser shown after selecting a Goal or non-video Interval Circuit.
     * Lets the rower pair any goal/circuit with either an in-app rowing game/pacer OR any
     * installed streaming app (with Ghost HUD + Stroke IQ armed to start on the first pull).
     */
    private fun showBackdropPicker(titleLabel: String, allowKeepCurrent: Boolean) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(24, 16, 24, 16)
        }

        val intro = TextView(this).apply {
            text = "Choose what to display on screen while rowing $titleLabel. Streaming apps show your Ghost HUD + Stroke IQ on the right and start the clock on your first handle pull."
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 12)
        }
        container.addView(intro)

        var dialog: AlertDialog? = null

        if (allowKeepCurrent) {
            val keepBtn = pill("✓ KEEP CURRENT VIEW", Color.parseColor("#0F766E"), Color.WHITE) {
                dialog?.dismiss()
                Toast.makeText(this, "Goal set: $titleLabel", Toast.LENGTH_SHORT).show()
            }
            container.addView(keepBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 })
        }

        val gamesHeader = TextView(this).apply {
            text = "ROWING GAMES & PACERS"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F59E0B"))
            setPadding(0, 2, 0, 6)
        }
        container.addView(gamesHeader)

        val gameChoices = listOf(
            Triple("🥁  River Drum (Cadence Rhythm)", "Cedar drumbeats, 4 river stages & Stage 4 dynamic drag", 5 to "game_drum"),
            Triple("🎓  Stroke Coach (Form Lab)", "Giant force curve, big coaching tips & guided drills", 4 to "game_coach"),
            Triple("🌅  Aurora Chase", "Atmospheric side-scroller • evolving craft & HIIT flow", 3 to "game_aurora"),
            Triple("🛸  Rocket Fighter Chase", "3D sky islands, lasers & dynamic drag", 2 to "game_fighter"),
            Triple("🚀  Vertical Rocket Race", "Ghost pacer boosters vs yesterday & average", 0 to "game_rocket"),
            Triple("🌊  Scenic Water Pace", "Calm water lanes & live split pacing", 1 to "game_water")
        )
        for ((title, sub, modePair) in gameChoices) {
            val (viewMode, cardId) = modePair
            val rowCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(14, 10, 14, 10)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#13233B"))
                    cornerRadius = 10f
                    setStroke(1, Color.parseColor("#1E3A5F"))
                }
                setOnClickListener {
                    dialog?.dismiss()
                    launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_GAMES, cardId)
                    launchGameView(viewMode, autoStart = false)
                }
            }
            rowCard.addView(TextView(this).apply {
                text = title
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
            rowCard.addView(TextView(this).apply {
                text = sub
                textSize = 11.5f
                setTextColor(Color.parseColor("#94A3B8"))
            })
            container.addView(rowCard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 6 })
        }

        val streamHeader = TextView(this).apply {
            text = "STREAMING & VIDEO (+ GHOST HUD • STARTS ON FIRST PULL)"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 10, 0, 6)
        }
        container.addView(streamHeader)

        // Built-in Maligne Lake Scenic 4K option
        val scenicCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F2438"))
                cornerRadius = 10f
                setStroke(1, Color.parseColor("#06B6D4"))
            }
            setOnClickListener {
                dialog?.dismiss()
                armStreamingRowAndOpenScenic()
            }
        }
        scenicCard.addView(TextView(this).apply {
            text = "🌊  Scenic 4K Water (Maligne Lake)"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        scenicCard.addView(TextView(this).apply {
            text = "SmartTube 4K scenic row + Ghost HUD • starts on first pull"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
        })
        container.addView(scenicCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 8 })

        // Installed streaming apps (Netflix, Prime Video, Disney+, SmartTube, etc.)
        val streamingApps = getInstalledStreamingApps()
        for (app in streamingApps) {
            val appCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(12, 9, 14, 9)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#13233B"))
                    cornerRadius = 10f
                    setStroke(1, Color.parseColor(app.accentHex))
                }
                setOnClickListener {
                    dialog?.dismiss()
                    val appId = "app_${app.label.lowercase().replace(" ", "_")}"
                    launcherPrefs.recordCardUsed(currentProfile.name, LauncherPrefs.ROW_APPS, appId)
                    armStreamingRowAndLaunch(app.label, app.pkg)
                }
            }
            val iconDrawable = try {
                packageManager.getApplicationIcon(app.pkg)
            } catch (_: Throwable) {
                null
            }
            if (iconDrawable != null) {
                val iv = ImageView(this).apply {
                    setImageDrawable(iconDrawable)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                appCard.addView(iv, LinearLayout.LayoutParams(38, 38).apply { marginEnd = 12 })
            } else {
                appCard.addView(TextView(this).apply {
                    text = app.icon
                    textSize = 20f
                }, wrapEnd(12))
            }
            val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            textCol.addView(TextView(this).apply {
                text = app.label
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
            textCol.addView(TextView(this).apply {
                text = "Ghost HUD + Stroke IQ • starts on first pull"
                textSize = 11.5f
                setTextColor(Color.parseColor("#94A3B8"))
            })
            appCard.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            container.addView(appCard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 6 })
        }

        dialog = AlertDialog.Builder(this)
            .setTitle("Background for $titleLabel")
            .setView(ScrollView(this).apply { addView(container) })
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun getInstalledStreamingApps(): List<AppCandidate> {
        val candidates = listOf(
            AppCandidate("Netflix", "com.netflix.mediaclient", "🎬", "#E50914", "Full-screen + Ghost HUD"),
            AppCandidate("Prime Video", "com.amazon.avod.thirdpartyclient", "📺", "#00A8E1", "Full-screen + Ghost HUD"),
            AppCandidate("Disney+", "com.disney.disneyplus", "✨", "#2563EB", "Full-screen + Ghost HUD"),
            AppCandidate("Paramount+", "com.cbs.app", "⛰️", "#0284C7", "Full-screen + Ghost HUD"),
            AppCandidate("SmartTube", "org.smarttube.stable", "▶️", "#EF4444", "Ad-free YouTube + Ghost HUD"),
            AppCandidate("SmartTube", "org.smarttube.beta", "▶️", "#EF4444", "Ad-free YouTube + Ghost HUD"),
            AppCandidate("SmartTube", "com.teamsmart.videomanager.tv", "▶️", "#EF4444", "Ad-free YouTube + Ghost HUD"),
            AppCandidate("SmartTube", "com.liskovsoft.smarttubetv.beta", "▶️", "#EF4444", "Ad-free YouTube + Ghost HUD"),
            AppCandidate("YouTube", "com.google.android.youtube", "▶️", "#DC2626", "Full-screen + Ghost HUD"),
            AppCandidate("NewPipe", "org.schabi.newpipe", "📹", "#DC2626", "Full-screen + Ghost HUD"),
            AppCandidate("Plex", "com.plexapp.android", "🎞️", "#F59E0B", "Full-screen + Ghost HUD"),
            AppCandidate("Brave", "com.brave.browser", "🦁", "#F97316", "Browser + Ghost HUD")
        )
        val addedLabels = mutableSetOf<String>()
        val result = mutableListOf<AppCandidate>()
        for (c in candidates) {
            if (c.label in addedLabels) continue
            val launchIntent = packageManager.getLaunchIntentForPackage(c.pkg)
                ?: packageManager.getLeanbackLaunchIntentForPackage(c.pkg)
            if (launchIntent != null) {
                addedLabels.add(c.label)
                result.add(c)
            }
        }
        return result
    }

    private fun armForStreamingFirstPull() {
        if (!engine.isRacing) {
            serial.resetMetrics()
            strokeIqEngine.resetSession()
            resetAwardTrackers()
            simElapsedSec = 0.0
            simDistM = 0.0
            armedForFirstPull = true
            LiveTelemetryBus.setWaitingForFirstPull(true)
        }
    }

    private fun armStreamingRowAndLaunch(label: String, pkg: String) {
        armForStreamingFirstPull()
        launchAppFullScreen(label, pkg)
    }

    private fun armStreamingRowAndOpenScenic() {
        armForStreamingFirstPull()
        openVideoInSmartTube(JUST_ROW_SCENIC_VIDEO_ID, JUST_ROW_SCENIC_START_SEC)
    }

    private fun refreshStreakChip() {
        val stats = db.getProfileStats(currentProfile.name)
        val wkStr = if (stats.weeklyMeters >= 1000.0) {
            "%.1fk/wk".format(stats.weeklyMeters / 1000.0)
        } else {
            "%.0fm/wk".format(stats.weeklyMeters)
        }
        streakChip.text = "🔥 ${stats.streakDays}d • $wkStr"
    }

    private fun launchAppFullScreen(label: String, pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
            ?: packageManager.getLeanbackLaunchIntentForPackage(pkg)
        if (intent == null) {
            Toast.makeText(this, "$label is not installed", Toast.LENGTH_SHORT).show()
            return
        }
        if (pkg == "app.catchrower.catch") {
            ghostOverlayActive = false
            MediaGhostOverlayService.hide(this)
            serial.stop()
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow 'Display over other apps' for RowDeck Ghost HUD", Toast.LENGTH_LONG).show()
            val permIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(permIntent)
            return
        }

        ghostOverlayActive = true
        MediaGhostOverlayService.show(this, pkg)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }

    private fun styleStartStopButton(isRunning: Boolean) {
        if (isRunning) {
            startStopBtn.text = "🏁 FINISH ROW"
            (startStopBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#DC2626"))
                setStroke(2, Color.parseColor("#FCA5A5"))
            }
        } else {
            startStopBtn.text = "▶ START ROW"
            (startStopBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#059669"))
                setStroke(2, Color.parseColor("#6EE7B7"))
            }
        }
    }

    private fun toggleRow() {
        if (engine.isRacing) {
            finishRowAndShowSummary()
        } else {
            armedForFirstPull = false
            LiveTelemetryBus.setWaitingForFirstPull(false)
            serial.resetMetrics()
            strokeIqEngine.resetSession()
            resetAwardTrackers()
            simElapsedSec = 0.0
            simDistM = 0.0
            engine.startSession(currentProfile.name)
            styleStartStopButton(isRunning = true)
        }
    }

    private fun finishRowAndShowSummary(goalCompletedOverride: Boolean = false) {
        armedForFirstPull = false
        LiveTelemetryBus.setWaitingForFirstPull(false)
        val finalIq = strokeIqEngine.latestStrokeIq
        val finalHr = strokeIqEngine.latestHrAnalytics
        strokeIqEngine.markRowEnded(finalHr.bpm)
        val avgHr = when {
            finalHr.avgHr > 0 -> finalHr.avgHr
            hrSamplesThisRow > 0 -> (hrSumThisRow / hrSamplesThisRow).toInt()
            else -> 0
        }
        val maxHrVal = maxOf(maxHrThisRow, finalHr.maxHrObserved)
        val summary = engine.stopAndSaveWithAwards(
            goal = activeGoal,
            peakWatts = peakWattsThisRow,
            finalMetrics = latestMetrics,
            avgHr = avgHr,
            maxHr = maxHrVal,
            strokeIq = finalIq,
            hrAnalytics = finalHr,
            goalCompletedOverride = goalCompletedOverride
        )
        summary?.rollingIndex?.let { LiveTelemetryBus.publishRollingIndex(it) }
        circuitWallClockStartMs = 0L
        if (activeCircuit != null) {
            serial.setDrag(manualTargetDrag)
        }
        styleStartStopButton(isRunning = false)
        if (simEnabled) {
            simEnabled = false
            simBtn.text = "SIM"
            (simBtn.background as? GradientDrawable)?.setColor(Color.parseColor("#334155"))
        }
        launcherPrefs.markActiveNow()
        refreshStreakChip()
        if (screenMode == ScreenMode.HOME) {
            refreshHomeDashboard()
        }
        if (summary != null && summary.distanceMeters >= 5.0) {
            if (isInForeground) {
                showMissionSummaryDialog(summary)
            } else {
                pendingSummary = summary
            }
        } else if (isInForeground) {
            Toast.makeText(this, "Row stopped", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showMissionSummaryDialog(summary: WorkoutSummary) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(28, 18, 28, 14)
        }

        val headline = TextView(this).apply {
            text = if (summary.badges.isNotEmpty()) "MISSION COMPLETE, ${currentProfile.name.uppercase()}!" else "ROW SAVED"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }
        body.addView(headline)

        val statsLine = TextView(this).apply {
            val avgWSuffix = if (summary.avgWatts > 0) "  •  Avg ${summary.avgWatts} W" else ""
            val calSuffix = if (summary.calories >= 1.0) "  •  %.0f kcal".format(summary.calories) else ""
            val hrSuffix = if (summary.avgHr > 0) "  •  ♥ ${summary.avgHr} avg / ${summary.maxHr} max" else ""
            text = "%.0f m  •  %s  •  Avg %s /500%s  •  Peak %d W%s%s".format(
                summary.distanceMeters,
                formatClock(summary.durationSeconds),
                formatSplit(summary.avgSplitSeconds),
                avgWSuffix,
                summary.peakWatts,
                calSuffix,
                hrSuffix
            )
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 14)
        }
        body.addView(statsLine)

        // Widescreen 2-column grid so all stats, HR, insights & awards fit cleanly with ZERO scrolling!
        val columnsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val rightColWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Stroke IQ 3-Arc Performance Index Ring + Average Force Curve vs. Ideal (Left Column Top)
        val iq = summary.strokeIq
        val rolling = summary.rollingIndex
        var hasLeftContent = false

        if (iq != null && iq.strokeSamplesCount >= 2) {
            hasLeftContent = true
            val iqRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(14, 12, 14, 12)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#0F1E36"))
                    cornerRadius = 14f
                    setStroke(2, Color.parseColor("#1E3A5F"))
                }
            }

            val ringOverall = if (rolling != null && rolling.overallIndex > 0) rolling.overallIndex else iq.overallScore
            val ringPrec = if (rolling != null && rolling.precision30d > 0) rolling.precision30d else iq.precisionScore
            val ringPow = if (rolling != null && rolling.power30d > 0) rolling.power30d else iq.powerScore
            val ringEnd = when {
                rolling != null && rolling.endurance30d > 0 -> rolling.endurance30d
                iq.enduranceScore > 0 -> iq.enduranceScore
                else -> iq.provisionalEndurance
            }
            val ringSub = if (rolling != null && rolling.overallIndex > 0) "30-DAY INDEX" else "SESSION IQ"
            val ringView = PerformanceIndexRingView(this).apply {
                setScores(ringOverall, ringPrec, ringPow, ringEnd, ringSub)
            }
            iqRow.addView(ringView, LinearLayout.LayoutParams(196, 196).apply { marginEnd = 16 })

            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val avgCurveView = ForceCurveMiniView(this).apply {
                updateCurve(
                    curve = iq.avgForceCurve,
                    peakPct = iq.peakForcePosPct,
                    label = "AVG FORCE CURVE (${iq.strokeSamplesCount} STROKES)"
                )
            }
            rightCol.addView(avgCurveView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                122
            ).apply { bottomMargin = 8 })

            val prTags = buildList {
                if (rolling?.powerPrHit == true) add("🔥 30d POWER PR!")
                if (rolling?.endurancePrHit == true) add("🔥 30d ENDURANCE PR!")
            }.joinToString("  •  ")
            val endLabel = if (iq.hasQualified5Min) {
                "Endurance ${iq.enduranceScore} (${"%.0f".format(iq.best5MinWatts)}W 5m)"
            } else {
                "Endurance ${iq.provisionalEndurance}* (row 5m to qualify)"
            }
            val breakdownText = TextView(this).apply {
                text = buildString {
                    if (prTags.isNotEmpty()) append("$prTags\n")
                    append("Session: Precision ${iq.precisionScore} • Power ${iq.powerScore}")
                    if (iq.best7StrokeWatts > 0) append(" (${"%.0f".format(iq.best7StrokeWatts)}W 7-str)")
                    append("\n$endLabel")
                    append("\nCatch RFD ${iq.catchRfdScore} • Rhythm ${iq.recoverySmoothnessScore} • Consist ${iq.consistencyScore}")
                    if (iq.formFatigueDelta != 0 || kotlin.math.abs(iq.paceDecouplingPct) >= 1.0) {
                        append("\nForm Fatigue ${"%+d".format(iq.formFatigueDelta)} • Pace Fade ${"%.1f".format(iq.paceDecouplingPct)}%")
                    }
                }
                textSize = 12f
                fontFeatureSettings = "tnum"
                setTextColor(Color.parseColor("#CBD5E1"))
            }
            rightCol.addView(breakdownText)

            iqRow.addView(rightCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            leftCol.addView(iqRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 })

            if (iq.coachingInsights.isNotEmpty()) {
                val insightsCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(16, 12, 16, 12)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#11223B"))
                        cornerRadius = 14f
                        setStroke(1, Color.parseColor("#38BDF8"))
                    }
                }
                val insHeader = TextView(this).apply {
                    text = "INSIGHTS ABOUT YOUR ROW"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#38BDF8"))
                    setPadding(0, 0, 0, 6)
                }
                insightsCard.addView(insHeader)
                for (tip in iq.coachingInsights) {
                    val tipView = TextView(this).apply {
                        text = "• $tip"
                        textSize = 13f
                        setTextColor(Color.WHITE)
                        setPadding(0, 3, 0, 3)
                    }
                    insightsCard.addView(tipView)
                }
                rightColWrap.addView(insightsCard, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 })
            }
        }

        // Pro Heart Rate Breakdown Card (Left Column Bottom)
        val hrA = summary.hrAnalytics
        if (hrA != null && (hrA.avgHr > 0 || hrA.totalZoneSeconds > 0)) {
            hasLeftContent = true
            val hrCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(14, 12, 14, 12)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1A1426"))
                    cornerRadius = 14f
                    setStroke(1, Color.parseColor("#F43F5E"))
                }
            }
            val hrTitle = TextView(this).apply {
                val maxPct = ((hrA.maxHrObserved * 100.0) / hrA.maxHr.coerceAtLeast(130)).toInt()
                text = "♥ HEART RATE ANALYTICS  •  Avg ${hrA.avgHr} / Max ${hrA.maxHrObserved} bpm (${maxPct}% of ${hrA.maxHr})"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#FDA4AF"))
                setPadding(0, 0, 0, 8)
            }
            hrCard.addView(hrTitle)

            val zBar = HrZoneBarView(this).apply {
                setZones(hrA.zoneSeconds, hrA.zoneIndex)
            }
            hrCard.addView(zBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                14
            ).apply { bottomMargin = 8 })

            val totZ = hrA.totalZoneSeconds.coerceAtLeast(1)
            val zonePctLine = (0 until 5).joinToString("  •  ") { idx ->
                val pct = (hrA.zoneSeconds[idx] * 100) / totZ
                "Z${idx + 1} ${pct}%"
            }
            val hrMeta = TextView(this).apply {
                val hrvTxt = if (hrA.hrvRmssdMs >= 3.0) "  •  HRV %.0f ms".format(hrA.hrvRmssdMs) else ""
                val driftTxt = if (kotlin.math.abs(hrA.cardiacDriftPct) >= 0.5) "  •  Drift %+.1f%%".format(hrA.cardiacDriftPct) else ""
                val effPart = "Efficiency %.2f W/bpm  •  Load %.0f TRIMP".format(hrA.wattsPerBeat, hrA.trimpScore)
                text = "$zonePctLine\n$effPart$driftTxt$hrvTxt"
                textSize = 12f
                fontFeatureSettings = "tnum"
                setTextColor(Color.parseColor("#E2E8F0"))
            }
            hrCard.addView(hrMeta)
            leftCol.addView(hrCard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        // Awards Earned Card (Right Column Bottom)
        val awardsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1E36"))
                cornerRadius = 14f
                setStroke(1, Color.parseColor("#1E3A5F"))
            }
        }
        if (summary.badges.isNotEmpty()) {
            val awardsTitle = TextView(this).apply {
                text = "AWARDS EARNED (${summary.badges.size})"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 8)
            }
            awardsCard.addView(awardsTitle)

            // Arrange badges cleanly in 2-column rows when there are 2+ awards so everything stays super compact
            val badgePairs = summary.badges.chunked(2)
            for (pair in badgePairs) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                for ((idx, badge) in pair.withIndex()) {
                    val chip = TextView(this).apply {
                        text = "${badge.icon}  ${badge.title}"
                        textSize = 14.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        setPadding(14, 10, 14, 10)
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#162844"))
                            cornerRadius = 12f
                            setStroke(2, Color.parseColor(badge.colorHex))
                        }
                    }
                    row.addView(chip, LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        if (idx == 0 && pair.size > 1) marginEnd = 8
                    })
                }
                awardsCard.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 8 })
            }
        } else {
            val encourager = TextView(this).apply {
                text = "Solid session logged! Keep pushing to unlock Beat Avg & Beat Yesterday medals."
                textSize = 13.5f
                setTextColor(Color.parseColor("#CBD5E1"))
                gravity = Gravity.CENTER
                setPadding(6, 10, 6, 10)
            }
            awardsCard.addView(encourager)
        }
        rightColWrap.addView(awardsCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        if (hasLeftContent) {
            columnsRow.addView(leftCol, LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1.15f
            ).apply { marginEnd = 16 })
            columnsRow.addView(rightColWrap, LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                0.85f
            ))
            body.addView(columnsRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        } else {
            body.addView(rightColWrap, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        // Wrap widescreen body + pinned bottom footer bar (Streak on left + AWESOME! button on right)
        var missionDialog: AlertDialog? = null
        val dialogRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B192C"))
                cornerRadius = 22f
                setStroke(2, Color.parseColor("#1E3A5F"))
            }
            clipToOutline = true
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            addView(body)
        }
        dialogRoot.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        val footerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#081324"))
            setPadding(28, 12, 28, 14)
        }
        val streakFooter = TextView(this).apply {
            text = "🔥 Streak: ${summary.streakDays} day(s)   •   7-Day Total: %.0f m".format(summary.weeklyMeters)
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE047"))
        }
        footerBar.addView(streakFooter, LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply { marginEnd = 16 })

        val awesomeBtn = TextView(this).apply {
            text = "AWESOME!"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(46, 13, 46, 13)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#059669"))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#6EE7B7"))
            }
            setOnClickListener { missionDialog?.dismiss() }
        }
        footerBar.addView(awesomeBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        dialogRoot.addView(footerBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        missionDialog = AlertDialog.Builder(this)
            .setView(dialogRoot)
            .create()
        missionDialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
        missionDialog.setOnDismissListener { enableImmersiveFullscreen() }
        missionDialog.show()
        // Expand dialog to 86% of the 22" widescreen width so everything fits in one view!
        val dm = resources.displayMetrics
        val targetWidth = (dm.widthPixels * 0.86f).toInt().coerceAtMost(1680)
        missionDialog.window?.apply {
            setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
    }

    private fun showPerformanceIndexDialog() {
        val name = currentProfile.name
        val rolling = db.getRolling30DayIndex(name)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(28, 22, 28, 20)
        }

        val ring = PerformanceIndexRingView(this).apply {
            setScores(
                overall = rolling.overallIndex,
                precision = rolling.precision30d,
                power = rolling.power30d,
                endurance = rolling.endurance30d,
                subtitleText = "30-DAY INDEX"
            )
        }
        body.addView(ring, LinearLayout.LayoutParams(230, 230).apply { bottomMargin = 14 })

        val details = TextView(this).apply {
            text = buildString {
                append("Rolling 30-Day Performance (${rolling.qualifiedRows30d} qualified rows)\n")
                append("• Precision (Form & Rhythm Avg): ${if (rolling.precision30d > 0) "${rolling.precision30d} / 1000" else "Row 2m+ to qualify"}\n")
                append("• Power (Best 7-Stroke Burst PR): ${if (rolling.power30d > 0) "${rolling.power30d} / 1000 (${"%.0f".format(rolling.best7StrokeWatts30d)} W)" else "Row 7+ strokes"}\n")
                append("• Endurance (Best 5-Min PR): ${if (rolling.endurance30d > 0) "${rolling.endurance30d} / 1000 (${"%.0f".format(rolling.best5MinWatts30d)} W)" else "Row 5m+ to qualify"}\n\n")
                append("Calibration (${currentProfile.name}): ${currentProfile.biometricsSummary()} • Max HR ${currentProfile.maxHrBpm} bpm")
            }
            textSize = 13f
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 0, 0, 12)
        }
        body.addView(details, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val note = TextView(this).apply {
            text = "Easy recovery rows never drag down your 30-day Power or Endurance PRs."
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
        }
        body.addView(note)

        AlertDialog.Builder(this)
            .setTitle("📊 Stroke IQ — $name")
            .setView(ScrollView(this).apply { addView(body) })
            .setNeutralButton("⚖️ Edit Age / Sex / Weight") { _, _ ->
                showEditBiometricsDialog(currentProfile)
            }
            .setPositiveButton("Close", null)
            .show()
    }

    private fun selectViewMode(mode: Int) {
        val wasDynamicGame = chaseMode || auroraMode || drumMode
        if (auroraMode && mode != 3 && ::auroraView.isInitialized) auroraView.pauseLoop()
        if (drumMode && mode != 5 && ::drumView.isInitialized) drumView.pauseLoop()
        when (mode) {
            0 -> {
                chaseMode = false
                auroraMode = false
                coachMode = false
                drumMode = false
                verticalMode = true
                rocketView.visibility = View.VISIBLE
                waterView.visibility = View.GONE
                chaseView.visibility = View.GONE
                auroraView.visibility = View.GONE
                coachView.visibility = View.GONE
                drumView.visibility = View.GONE
            }
            1 -> {
                chaseMode = false
                auroraMode = false
                coachMode = false
                drumMode = false
                verticalMode = false
                rocketView.visibility = View.GONE
                waterView.visibility = View.VISIBLE
                chaseView.visibility = View.GONE
                auroraView.visibility = View.GONE
                coachView.visibility = View.GONE
                drumView.visibility = View.GONE
            }
            2 -> {
                chaseMode = true
                auroraMode = false
                coachMode = false
                drumMode = false
                rocketView.visibility = View.GONE
                waterView.visibility = View.GONE
                chaseView.visibility = View.VISIBLE
                auroraView.visibility = View.GONE
                coachView.visibility = View.GONE
                drumView.visibility = View.GONE
                chaseView.setProfile(currentProfile.name)
                chaseView.resetRun()
            }
            3 -> {
                chaseMode = false
                auroraMode = true
                coachMode = false
                drumMode = false
                rocketView.visibility = View.GONE
                waterView.visibility = View.GONE
                chaseView.visibility = View.GONE
                auroraView.visibility = View.VISIBLE
                coachView.visibility = View.GONE
                drumView.visibility = View.GONE
                auroraView.setProfile(currentProfile.name)
                auroraView.resetRun()
                if (screenMode == ScreenMode.ACTIVE_ROW) auroraView.resumeLoop()
            }
            4 -> {
                chaseMode = false
                auroraMode = false
                coachMode = true
                drumMode = false
                rocketView.visibility = View.GONE
                waterView.visibility = View.GONE
                chaseView.visibility = View.GONE
                auroraView.visibility = View.GONE
                coachView.visibility = View.VISIBLE
                drumView.visibility = View.GONE
            }
            5 -> {
                chaseMode = false
                auroraMode = false
                coachMode = false
                drumMode = true
                rocketView.visibility = View.GONE
                waterView.visibility = View.GONE
                chaseView.visibility = View.GONE
                auroraView.visibility = View.GONE
                coachView.visibility = View.GONE
                drumView.visibility = View.VISIBLE
                drumView.setProfile(currentProfile.name)
                drumView.resetRun()
                if (screenMode == ScreenMode.ACTIVE_ROW) drumView.resumeLoop()
            }
        }
        if (::activeIqPanel.isInitialized) {
            // Stroke Coach already fills the 22" canvas with giant force curve & live biomechanics
            activeIqPanel.visibility = if (coachMode) View.GONE else if (showIqPanel) View.VISIBLE else View.GONE
        }
        if (wasDynamicGame && !chaseMode && !auroraMode && !drumMode && activeCircuit == null) {
            serial.setDrag(manualTargetDrag)
        }
        (rocketBtn.background as? GradientDrawable)?.setColor(Color.parseColor(if (mode == 0) "#0284C7" else "#1E293B"))
        rocketBtn.setTextColor(Color.parseColor(if (mode == 0) "#FFFFFF" else "#CBD5E1"))
        (waterBtn.background as? GradientDrawable)?.setColor(Color.parseColor(if (mode == 1) "#0284C7" else "#1E293B"))
        waterBtn.setTextColor(Color.parseColor(if (mode == 1) "#FFFFFF" else "#CBD5E1"))
        (chaseBtn.background as? GradientDrawable)?.setColor(Color.parseColor(if (mode == 2) "#EA580C" else "#1E293B"))
        chaseBtn.setTextColor(Color.parseColor(if (mode == 2) "#FFFFFF" else "#FDBA74"))
        (auroraBtn.background as? GradientDrawable)?.setColor(Color.parseColor(if (mode == 3) "#D97706" else "#1E293B"))
        auroraBtn.setTextColor(Color.parseColor(if (mode == 3) "#FFFFFF" else "#FDE68A"))
        (coachBtn.background as? GradientDrawable)?.setColor(Color.parseColor(if (mode == 4) "#0284C7" else "#1E293B"))
        coachBtn.setTextColor(Color.parseColor(if (mode == 4) "#FFFFFF" else "#7DD3FC"))
        (drumBtn.background as? GradientDrawable)?.setColor(Color.parseColor(if (mode == 5) "#B45309" else "#1E293B"))
        drumBtn.setTextColor(Color.parseColor(if (mode == 5) "#FFFFFF" else "#FDE68A"))
    }

    private fun toggleIqPanel() {
        showIqPanel = !showIqPanel
        if (::activeIqPanel.isInitialized) {
            activeIqPanel.visibility = if (showIqPanel) View.VISIBLE else View.GONE
        }
        (iqBtn.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (showIqPanel) "#0284C7" else "#334155")
        )
    }

    private fun toggleSim() {
        simEnabled = !simEnabled
        if (simEnabled) {
            simElapsedSec = 0.0
            simDistM = 0.0
            strokeIqEngine.resetSession()
            resetAwardTrackers()
            if (!engine.isRacing) {
                engine.startSession(currentProfile.name)
                styleStartStopButton(isRunning = true)
            }
        }
        simBtn.text = if (simEnabled) "SIM ON" else "SIM"
        (simBtn.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (simEnabled) "#0F766E" else "#334155")
        )
    }

    private fun toggleRaw() {
        showRaw = !showRaw
        rawDebugPanel.visibility = if (showRaw) View.VISIBLE else View.GONE
        if (showRaw) {
            updateRawDiagnosticsStrip(latestMetrics, LiveTelemetryBus.diagnostics.value)
        }
    }

    private fun updateRawDiagnosticsStrip(m: RowingMetrics, d: SerialDiagnostics) {
        val portShort = d.activePort.substringAfterLast('/').ifEmpty { "--" }
        val dragStr = when {
            d.confirmedDrag > 0 && d.dragConfirmed -> "${d.confirmedDrag}✓"
            d.pendingDrag > 0 -> "${d.pendingDrag}…"
            d.confirmedDrag > 0 -> "${d.confirmedDrag}"
            else -> "--"
        }
        val ratioStr = if (m.driveRecoveryRatio > 0.0) "1:%.1f".format(m.driveRecoveryRatio) else "--"
        val lenStr = if (m.strokeLengthM > 0.0) "%.2fm".format(m.strokeLengthM) else "--"
        val calStr = "%.0f".format(m.calories)
        val logTag = when {
            d.recording -> "  |  ● REC (${d.recordedLines})"
            d.replaying -> "  |  ▶ ${d.activeLogName}"
            else -> ""
        }
        rawDiagText.text =
            "${d.protocol.label} ($portShort) • rl:$dragStr • ${m.strokePhase.label} D:R $ratioStr Len:$lenStr • " +
                "Avg:${m.avgWatts}W Pk:${m.peakWatts}W ${calStr}kcal • " +
                "Drop:${d.droppedSamples} Dup:${d.duplicateSamples} OOO:${d.outOfOrderSamples} Bad:${d.corruptFrames} Rst:${d.distanceResets}$logTag"

        rawRecBtn.text = if (d.recording) "■ REC" else "● REC"
        (rawRecBtn.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (d.recording) "#DC2626" else "#7F1D1D")
        )
        rawReplayBtn.text = if (d.replaying) "■ STOP" else "▶ REPLAY"
        (rawReplayBtn.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (d.replaying) "#D97706" else "#1E3A5F")
        )
    }

    private fun toggleSerialRecording() {
        if (serial.isRecording()) {
            val saved = serial.stopRecording()
            val label = saved?.name ?: "serial log"
            Toast.makeText(this, "Saved $label", Toast.LENGTH_SHORT).show()
        } else {
            val started = serial.startRecording()
            if (started != null) {
                Toast.makeText(this, "Recording raw serial -> ${started.name}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Could not start serial recording", Toast.LENGTH_SHORT).show()
            }
        }
        if (showRaw) {
            updateRawDiagnosticsStrip(latestMetrics, LiveTelemetryBus.diagnostics.value)
        }
        if (screenMode == ScreenMode.HOME) {
            refreshHomeDashboard()
        }
    }

    private fun showSerialReplayDialog() {
        val recordings = serial.listRecordings()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(24, 16, 24, 16)
        }

        val intro = TextView(this).apply {
            text = "Record live serial sessions to local storage and replay them at real-time speed to test Aurora Chase, Rocket Fighter Chase, or pace views off the rower."
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 12)
        }
        container.addView(intro)

        var dialog: AlertDialog? = null

        val recToggleLabel = if (serial.isRecording()) "■ STOP RECORDING RAW SERIAL" else "● START RECORDING RAW SERIAL"
        val recToggleBg = if (serial.isRecording()) "#DC2626" else "#991B1B"
        val recBtn = pill(recToggleLabel, Color.parseColor(recToggleBg), Color.WHITE) {
            toggleSerialRecording()
            dialog?.dismiss()
        }
        container.addView(recBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10 })

        if (serial.isReplaying()) {
            val stopReplayBtn = pill("■ STOP ACTIVE REPLAY", Color.parseColor("#D97706"), Color.WHITE) {
                serial.stopReplay()
                Toast.makeText(this, "Replay stopped", Toast.LENGTH_SHORT).show()
                if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
                dialog?.dismiss()
            }
            container.addView(stopReplayBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 })
        }

        val listTitle = TextView(this).apply {
            text = "SAVED SERIAL LOGS (${recordings.size})"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 4, 0, 8)
        }
        container.addView(listTitle)

        if (recordings.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No recorded logs yet. Tap START RECORDING above (or ● REC inside RAW debug) during a row to capture one."
                textSize = 13f
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(4, 6, 4, 8)
            }
            container.addView(empty)
        } else {
            val sdf = SimpleDateFormat("MMM d, h:mm a", Locale.US)
            for (file in recordings) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 6, 0, 6)
                }
                val kb = (file.length() / 1024.0).coerceAtLeast(0.1)
                val info = TextView(this).apply {
                    text = "${file.name}\n${sdf.format(Date(file.lastModified()))} • %.1f KB".format(kb)
                    textSize = 13f
                    setTextColor(Color.WHITE)
                }
                row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 })

                val playBtn = pill("▶ PLAY", Color.parseColor("#0F766E"), Color.WHITE) {
                    dialog?.dismiss()
                    startSerialReplayIntoGame(file)
                }
                row.addView(playBtn, wrapEnd(6))

                val delBtn = pill("DEL", Color.parseColor("#7F1D1D"), Color.WHITE) {
                    file.delete()
                    dialog?.dismiss()
                    showSerialReplayDialog()
                }
                row.addView(delBtn)
                container.addView(row)
            }
        }

        dialog = AlertDialog.Builder(this)
            .setTitle("📼 Serial Record & Replay")
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun startSerialReplayIntoGame(file: File) {
        if (simEnabled) {
            simEnabled = false
            simBtn.text = "SIM"
            (simBtn.background as? GradientDrawable)?.setColor(Color.parseColor("#334155"))
        }
        if (screenMode != ScreenMode.ACTIVE_ROW) {
            launchPreferredGameFromWorkout()
        }
        val ok = serial.startReplay(file) {
            runOnUiThread {
                Toast.makeText(this, "Finished replay: ${file.name}", Toast.LENGTH_SHORT).show()
                if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
            }
        }
        if (ok) {
            Toast.makeText(this, "Replaying ${file.name} at 1x speed", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Could not open ${file.name}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showHistoryDialog() {
        val name = currentProfile.name
        val rows = db.getRecentSessions(name, 25)
        val stats = db.getProfileStats(name)
        val sdf = SimpleDateFormat("MMM d, h:mm a", Locale.US)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(24, 16, 24, 16)
        }

        val shelfHeader = TextView(this).apply {
            text = "🏆 ${stats.totalRows} Rows  •  %.0f m Total  •  Best %s  •  Max %.0f m  •  🔥 ${stats.streakDays}d".format(
                stats.lifetimeMeters,
                formatSplit(stats.bestSplitSeconds),
                stats.longestDistanceMeters
            )
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE047"))
            setPadding(12, 10, 12, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#162844"))
                cornerRadius = 10f
            }
        }
        container.addView(shelfHeader, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 12 })

        var dialog: AlertDialog? = null
        if (rows.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No saved rows for $name yet."
                textSize = 14f
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(4, 8, 4, 8)
            }
            container.addView(empty)
        } else {
            for (s in rows) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 8, 0, 8)
                }
                val badgeIcons = s.badges.joinToString(" ") { it.icon }
                val infoText = buildString {
                    append("${sdf.format(Date(s.startedAtMs))} • %.0fm • %s • %s".format(
                        s.totalDistanceMeters,
                        formatClock(s.durationSeconds),
                        formatSplit(s.avgSplitSecondsPer500m)
                    ))
                    if (s.avgHr > 0) append(" • ♥ ${s.avgHr}/${s.maxHr}")
                    if (badgeIcons.isNotEmpty()) append("   $badgeIcons")
                }
                val info = TextView(this).apply {
                    text = infoText
                    textSize = 13f
                    setTextColor(Color.WHITE)
                }
                row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                val del = pill("DEL", Color.parseColor("#991B1B"), Color.WHITE) {
                    db.deleteSession(s.id)
                    engine.reloadGhosts(name)
                    refreshStreakChip()
                    if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
                    dialog?.dismiss()
                    showHistoryDialog()
                }
                row.addView(del)
                container.addView(row)
            }
        }

        dialog = AlertDialog.Builder(this)
            .setTitle("$name's Trophy Shelf (${rows.size})")
            .setView(ScrollView(this).apply { addView(container) })
            .setNeutralButton("🏆 Family Board") { _, _ -> showFamilyLeaderboardDialog() }
            .setNegativeButton("Clear All") { _, _ ->
                db.clearAllSessions(name)
                engine.reloadGhosts(name)
                refreshStreakChip()
                if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
            }
            .setPositiveButton("Close", null)
            .show()
    }

    private fun openHeartRatePickerWithPermission() {
        if (!hrClient.hasBlePermissions()) {
            ActivityCompat.requestPermissions(this, hrClient.requiredPermissions(), REQ_BLE_PERMS)
            return
        }
        showHeartRateDialog()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BLE_PERMS) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                showHeartRateDialog()
            } else {
                Toast.makeText(this, "Bluetooth/Location permission needed to scan HR monitors", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showHeartRateDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(24, 18, 24, 16)
        }

        val hr = LiveTelemetryBus.heartRate.value
        val statusView = TextView(this).apply {
            text = when {
                hr.bpm > 0 -> "♥ Connected: ${hr.deviceName}  (${hr.bpm} bpm • ${hr.zoneLabel})"
                hr.connected -> "♥ Connected: ${hr.deviceName} (waiting for BPM...)"
                !hrClient.isBluetoothReady() -> "Bluetooth is OFF — turn Bluetooth on in Android Settings"
                else -> "Status: ${hr.status}"
            }
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(if (hr.bpm > 0) hr.zoneColorHex else "#38BDF8"))
            setPadding(0, 0, 0, 8)
        }
        container.addView(statusView)

        val tipView = TextView(this).apply {
            text = "Apple Watch? Open HeartCast or Echo on your Watch & iPhone and tap Start — it will appear below. Standard BLE chest straps & Garmin Broadcast also work automatically."
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 12)
        }
        container.addView(tipView)

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scanningText = TextView(this).apply {
            text = if (hrClient.isBluetoothReady()) "Scanning for Bluetooth Heart Rate monitors (0x180D)..." else "Enable Bluetooth to scan."
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(4, 10, 4, 10)
        }
        listContainer.addView(scanningText)
        container.addView(listContainer)

        var dialog: AlertDialog? = null

        fun startHrScan() {
            listContainer.removeAllViews()
            scanningText.text = if (hrClient.isBluetoothReady()) "Scanning for Bluetooth Heart Rate monitors (0x180D)..." else "Enable Bluetooth to scan."
            listContainer.addView(scanningText)
            hrClient.startScan { devices ->
                listContainer.removeAllViews()
                if (devices.isEmpty()) {
                    listContainer.addView(scanningText)
                    return@startScan
                }
                for (d in devices) {
                    val btn = TextView(this).apply {
                        val tag = if (d.hasHrServiceUuid) "BLE HR" else "Nearby"
                        text = "♥  ${d.name}   ($tag • ${d.rssi} dBm)"
                        textSize = 15f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        setPadding(16, 12, 16, 12)
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#162844"))
                            cornerRadius = 12f
                            setStroke(2, Color.parseColor("#F43F5E"))
                        }
                        setOnClickListener {
                            hrClient.connect(d.address, d.name)
                            Toast.makeText(this@MainActivity, "Connecting to ${d.name}...", Toast.LENGTH_SHORT).show()
                            dialog?.dismiss()
                        }
                    }
                    listContainer.addView(btn, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 8 })
                }
            }
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("♥ Heart Rate Monitor (BLE)")
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton("Close") { _, _ -> hrClient.stopScan() }
            .setNeutralButton("Rescan", null)

        if (hrClient.getSavedDeviceAddress() != null || hr.connected) {
            builder.setNegativeButton("Disconnect / Forget") { _, _ ->
                hrClient.disconnectAndForget()
                Toast.makeText(this, "Heart rate monitor disconnected", Toast.LENGTH_SHORT).show()
            }
        }

        dialog = builder.create()
        dialog.setOnDismissListener {
            hrClient.stopScan()
            if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            startHrScan()
        }
        startHrScan()
    }

    private fun showDragControlDialog() {
        val minDrag = 50
        val maxDrag = 300
        var selectedDrag = (if (lastDrag > 0.0) lastDrag.toInt() else manualTargetDrag).coerceIn(minDrag, maxDrag)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B192C"))
            setPadding(28, 20, 28, 18)
        }

        val valueLabel = TextView(this).apply {
            text = "DRAG: $selectedDrag  ${dragFeelLabel(selectedDrag)}"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 14)
        }
        container.addView(valueLabel)

        val seek = SeekBar(this).apply {
            max = maxDrag - minDrag
            progress = selectedDrag - minDrag
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    selectedDrag = minDrag + progress
                    valueLabel.text = "DRAG: $selectedDrag  ${dragFeelLabel(selectedDrag)}"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    applyManualDrag(selectedDrag)
                }
            })
        }
        container.addView(seek, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 16 })

        val stepRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 14)
        }
        stepRow.addView(pill("- 10", Color.parseColor("#1E293B"), Color.WHITE) {
            selectedDrag = (selectedDrag - 10).coerceIn(minDrag, maxDrag)
            seek.progress = selectedDrag - minDrag
            applyManualDrag(selectedDrag)
        }, wrapEnd(10))
        stepRow.addView(pill("- 5", Color.parseColor("#1E293B"), Color.WHITE) {
            selectedDrag = (selectedDrag - 5).coerceIn(minDrag, maxDrag)
            seek.progress = selectedDrag - minDrag
            applyManualDrag(selectedDrag)
        }, wrapEnd(16))
        stepRow.addView(pill("+ 5", Color.parseColor("#1E293B"), Color.WHITE) {
            selectedDrag = (selectedDrag + 5).coerceIn(minDrag, maxDrag)
            seek.progress = selectedDrag - minDrag
            applyManualDrag(selectedDrag)
        }, wrapEnd(10))
        stepRow.addView(pill("+ 10", Color.parseColor("#1E293B"), Color.WHITE) {
            selectedDrag = (selectedDrag + 10).coerceIn(minDrag, maxDrag)
            seek.progress = selectedDrag - minDrag
            applyManualDrag(selectedDrag)
        })
        container.addView(stepRow)

        val presets = listOf(
            "70 Light" to 70,
            "104 Water" to 104,
            "150 Firm" to 150,
            "220 Heavy" to 220,
            "300 Max" to 300
        )
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        for ((label, dragVal) in presets) {
            val bg = if (dragVal == 104) Color.parseColor("#0F766E") else Color.parseColor("#1E293B")
            presetRow.addView(pill(label, bg, Color.WHITE) {
                selectedDrag = dragVal
                seek.progress = selectedDrag - minDrag
                applyManualDrag(selectedDrag)
            }, wrapEnd(8))
        }
        container.addView(presetRow)

        val diag = LiveTelemetryBus.diagnostics.value
        val echoLine = when {
            diag.confirmedDrag > 0 && diag.dragConfirmed -> "Brake echo confirmed (rl ${diag.confirmedDrag} ✓)."
            diag.pendingDrag > 0 -> "Waiting for brake echo (Ql -> rl ${diag.pendingDrag})..."
            else -> "Verified via Ql -> rl echo."
        }
        val note = TextView(this).apply {
            text = "Sends Cl <drag> + Ql to the electromagnetic brake controller. $echoLine Circuits auto-adjust drag per phase."
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 14, 0, 0)
        }
        container.addView(note)

        AlertDialog.Builder(this)
            .setTitle("Rower Drag / Resistance")
            .setView(container)
            .setPositiveButton("Done") { _, _ ->
                if (screenMode == ScreenMode.HOME) refreshHomeDashboard()
            }
            .show()
    }

    private fun applyManualDrag(drag: Int) {
        manualTargetDrag = drag.coerceIn(50, 300)
        serial.setDrag(manualTargetDrag)
        metricDrag.text = "$manualTargetDrag ▾"
    }

    private fun dragFeelLabel(drag: Int): String = when {
        drag < 90 -> "(Light)"
        drag in 90..115 -> "(Water Feel)"
        drag in 116..140 -> "(Firm)"
        drag in 141..175 -> "(Heavy)"
        else -> "(Max Power)"
    }

    private fun addMetricCard(
        parent: LinearLayout,
        label: String,
        value: String,
        colorHex: String,
        onClick: (() -> Unit)? = null
    ): TextView = addMetricCardWithLabel(parent, label, value, colorHex, onClick).second

    private fun addMetricCardWithLabel(
        parent: LinearLayout,
        label: String,
        value: String,
        colorHex: String,
        onClick: (() -> Unit)? = null
    ): Pair<TextView, TextView> {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 8, 14, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                cornerRadius = 12f
                if (onClick != null) {
                    setStroke(2, Color.parseColor("#0284C7"))
                }
            }
            if (onClick != null) {
                setOnClickListener { onClick() }
            }
        }
        val lblView = TextView(this).apply {
            text = label
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
        }
        card.addView(lblView)
        val valView = TextView(this).apply {
            text = value
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor(colorHex))
        }
        card.addView(valView)
        parent.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 })
        return lblView to valView
    }

    private fun pill(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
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

    private fun wrapEnd(px: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = px }

    companion object {
        private const val REQ_BLE_PERMS = 4091
        private const val REQ_PICK_WALLPAPER = 4092
        private const val JUST_ROW_SCENIC_VIDEO_ID = "65PgS5EWgyY"
        private const val JUST_ROW_SCENIC_START_SEC = 10
    }
}
