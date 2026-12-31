package com.jimyvon.rowdeck.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.jimyvon.rowdeck.MainActivity
import com.jimyvon.rowdeck.model.RowGoal
import com.jimyvon.rowdeck.model.formatClock
import com.jimyvon.rowdeck.model.formatSplit
import com.jimyvon.rowdeck.telemetry.LiveTelemetryBus
import com.jimyvon.rowdeck.ui.StrokeIqSidePanelView
import com.jimyvon.rowdeck.ui.VerticalRocketView

/**
 * Ultra-lightweight translucent Ghost Rocket HUD floating on top of full-screen
 * streaming apps (Netflix, Prime Video, Disney+, Paramount+, Brave, SmartTube).
 *
 * Uses TWO windows:
 *   1) Touch-through Ghost Rocket strip along the right edge (FLAG_NOT_TOUCHABLE)
 *      so you can still tap play/pause/skip right underneath it.
 *   2) Tappable top-right pill ([GHOST 55%] [✕ CLOSE & HOME]) to cycle opacity
 *      or cleanly close the active media app and return to the single RowDeck Home screen.
 */
class MediaGhostOverlayService : Service() {

    private lateinit var wm: WindowManager
    private var ghostStripRoot: LinearLayout? = null
    private var controlPillRoot: LinearLayout? = null
    private var stripLayoutParams: WindowManager.LayoutParams? = null
    private var rocketView: VerticalRocketView? = null
    private var strokeIqDock: StrokeIqSidePanelView? = null
    private var metricsLine1: TextView? = null
    private var metricsLine2: TextView? = null
    private var hrLine: TextView? = null
    private var intervalLine: TextView? = null
    private var syncBtn: TextView? = null
    private var dataDockBtn: TextView? = null
    private var opacityBtn: TextView? = null
    private var activeMediaPackage: String? = null
    private var showDataDock = true

    private val handler = Handler(Looper.getMainLooper())
    private var lastBannerTimestamp = 0L

    // Opacity levels: Ghost 55% -> Vivid 85% -> Dim 28% -> Hidden 0%
    private val opacityModes = listOf(
        0.55f to "GHOST 55%",
        0.85f to "VIVID 85%",
        0.28f to "DIM 28%",
        0.00f to "HUD OFF"
    )
    private var opacityIdx = 0

    private val tick = object : Runnable {
        override fun run() {
            val state = LiveTelemetryBus.ghostState.value
            val goal = LiveTelemetryBus.activeGoal.value
            val interval = LiveTelemetryBus.intervalState.value
            val waitingForPull = LiveTelemetryBus.waitingForFirstPull.value
            val m = state.metrics

            val header = when {
                waitingForPull -> "⚡ PULL TO START"
                interval != null -> "${interval.phaseLabel} • ${formatClock(interval.phaseRemainingSec)}"
                goal.type == RowGoal.GoalType.DISTANCE -> "GOAL ${goal.label}"
                goal.type == RowGoal.GoalType.TIME -> {
                    val rem = (goal.targetSeconds - m.elapsedSeconds).coerceAtLeast(0.0)
                    "LEFT ${formatClock(rem)}"
                }
                else -> "JUST ROW"
            }
            rocketView?.setGoalHeader(header)
            rocketView?.updateState(state)

            // Forward any new mid-row award banner straight onto the floating ghost canvas
            val banner = LiveTelemetryBus.latestBanner.value
            if (banner != null && banner.createdAtMs > lastBannerTimestamp) {
                lastBannerTimestamp = banner.createdAtMs
                rocketView?.triggerCelebration(banner)
            }

            if (waitingForPull) {
                metricsLine1?.text = "⚡ PULL TO START"
                metricsLine2?.text = goal.label
            } else {
                metricsLine1?.text = "%.0f m  •  %s".format(m.distanceMeters, formatSplit(m.splitSecondsPer500m))
                metricsLine2?.text = "${m.spm} s/m  •  ${m.watts} W"
            }
            val hr = LiveTelemetryBus.heartRate.value
            val hrAnalytics = LiveTelemetryBus.hrAnalytics.value
            val iq = LiveTelemetryBus.strokeIq.value
            val diag = LiveTelemetryBus.diagnostics.value
            hrLine?.apply {
                if (!showDataDock && hr.bpm > 0) {
                    visibility = View.VISIBLE
                    val zLbl = hrAnalytics.zoneLabel.ifEmpty { hr.zoneLabel }
                    val zCol = if (hrAnalytics.zoneLabel.isNotEmpty()) hrAnalytics.zoneColorHex else hr.zoneColorHex
                    text = "♥ ${hr.bpm} bpm  $zLbl"
                    setTextColor(Color.parseColor(zCol))
                } else {
                    visibility = View.GONE
                }
            }
            if (showDataDock) {
                strokeIqDock?.update(m, iq, hrAnalytics, diag)
            }
            intervalLine?.apply {
                if (interval != null) {
                    visibility = View.VISIBLE
                    text = "${interval.phaseLabel} ${formatClock(interval.phaseRemainingSec)} • D${interval.targetDrag}"
                    setTextColor(Color.parseColor(interval.zoneColorHex))
                } else {
                    visibility = View.GONE
                }
            }
            syncBtn?.visibility = if (interval != null) View.VISIBLE else View.GONE

            handler.postDelayed(this, 160L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HIDE) {
            stopSelf()
            return START_NOT_STICKY
        }
        intent?.getStringExtra(EXTRA_MEDIA_PACKAGE)?.takeIf { it.isNotBlank() }?.let {
            activeMediaPackage = it
        }
        startForegroundCompat()
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "SYSTEM_ALERT_WINDOW not granted; stopping overlay")
            stopSelf()
            return START_NOT_STICKY
        }
        if (ghostStripRoot == null) {
            attachOverlays()
        }
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        detachOverlays()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "RowDeck Ghost HUD",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notif = builder
            .setContentTitle("RowDeck Ghost HUD")
            .setContentText("Floating translucent pacer over full-screen media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    private fun attachOverlays() {
        val dm = resources.displayMetrics
        val stripWidth = if (showDataDock) 256 else 216
        val stripHeight = (dm.heightPixels * (if (showDataDock) 0.85f else 0.74f)).toInt().coerceIn(420, 920)

        // 1) Touch-through Ghost Rocket + Stroke IQ Telemetry Strip (right edge)
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            alpha = opacityModes[opacityIdx].first
            background = GradientDrawable().apply {
                setColor(Color.argb(120, 6, 14, 26))
                cornerRadius = 16f
                setStroke(2, Color.argb(120, 56, 189, 248))
            }
            clipToOutline = true
        }

        val headerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(8, 8, 8, 6)
            setBackgroundColor(Color.argb(150, 8, 20, 38))
        }
        metricsLine1 = TextView(this).apply {
            text = "0 m  •  --:--"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }
        metricsLine2 = TextView(this).apply {
            text = "0 s/m  •  0 W"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#FDE047"))
            gravity = Gravity.CENTER
        }
        hrLine = TextView(this).apply {
            text = ""
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        intervalLine = TextView(this).apply {
            text = ""
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        headerBox.addView(metricsLine1)
        headerBox.addView(metricsLine2)
        headerBox.addView(hrLine)
        headerBox.addView(intervalLine)
        strip.addView(headerBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        rocketView = VerticalRocketView(this).apply {
            ghostMode = true
        }
        strip.addView(rocketView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        // Right-hand Stroke IQ, Force Curve, Mechanics & Pro HR dock directly below Yesterday & Average
        strokeIqDock = StrokeIqSidePanelView(this, overlayCompact = true).apply {
            visibility = if (showDataDock) View.VISIBLE else View.GONE
        }
        strip.addView(strokeIqDock, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(6, 4, 6, 6)
        })

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val stripParams = WindowManager.LayoutParams(
            stripWidth,
            stripHeight,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = 12
            y = 28
        }
        stripLayoutParams = stripParams

        // 2) Easy-to-tap corner control pill (top-right): DATA+ + Opacity + 1-tap Close Media & Home
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 6, 8, 6)
            background = GradientDrawable().apply {
                setColor(Color.argb(215, 10, 22, 40))
                cornerRadius = 16f
                setStroke(2, Color.argb(170, 56, 189, 248))
            }
        }
        syncBtn = makePill("⏱ SYNC NOW", Color.parseColor("#0F766E"), Color.WHITE) {
            LiveTelemetryBus.triggerCircuitSync()
            syncBtn?.text = "✓ SYNCED"
            handler.postDelayed({ syncBtn?.text = "⏱ SYNC NOW" }, 1500L)
        }.apply {
            visibility = if (LiveTelemetryBus.intervalState.value != null) View.VISIBLE else View.GONE
        }
        dataDockBtn = makePill(
            if (showDataDock) "📊 DATA+" else "📊 SLIM",
            Color.parseColor(if (showDataDock) "#0284C7" else "#1E293B"),
            Color.WHITE
        ) {
            toggleDataDock()
        }
        opacityBtn = makePill(opacityModes[opacityIdx].second, Color.parseColor("#1E293B"), Color.parseColor("#E2E8F0")) {
            cycleOpacity()
        }
        val closeHomeBtn = makePill("✕ CLOSE & HOME", Color.parseColor("#DC2626"), Color.WHITE) {
            closeMediaAndReturnHome()
        }
        controls.addView(syncBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 8 })
        controls.addView(dataDockBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 8 })
        controls.addView(opacityBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 8 })
        controls.addView(closeHomeBtn)

        val pillParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 12
            y = 12
        }

        try {
            wm.addView(strip, stripParams)
            wm.addView(controls, pillParams)
            ghostStripRoot = strip
            controlPillRoot = controls
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach ghost overlay", e)
            detachOverlays()
            stopSelf()
        }
    }

    private fun toggleDataDock() {
        showDataDock = !showDataDock
        strokeIqDock?.visibility = if (showDataDock) View.VISIBLE else View.GONE
        dataDockBtn?.text = if (showDataDock) "📊 DATA+" else "📊 SLIM"
        (dataDockBtn?.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (showDataDock) "#0284C7" else "#1E293B")
        )
        val lp = stripLayoutParams
        val root = ghostStripRoot
        if (lp != null && root != null) {
            val dm = resources.displayMetrics
            lp.width = if (showDataDock) 256 else 216
            lp.height = (dm.heightPixels * (if (showDataDock) 0.85f else 0.74f)).toInt().coerceIn(420, 920)
            try {
                wm.updateViewLayout(root, lp)
            } catch (_: Exception) {
            }
        }
    }

    private fun cycleOpacity() {
        opacityIdx = (opacityIdx + 1) % opacityModes.size
        val (alphaVal, label) = opacityModes[opacityIdx]
        opacityBtn?.text = label
        ghostStripRoot?.apply {
            if (alphaVal <= 0.01f) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                alpha = alphaVal
            }
        }
    }

    private fun closeMediaAndReturnHome() {
        val pkgToClose = activeMediaPackage
        activeMediaPackage = null

        // Bring the single RowDeck Home task cleanly to the front
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        startActivity(intent)

        // Force-stop the active media app via Magisk su so audio/video/PiP stop immediately
        if (!pkgToClose.isNullOrBlank() && pkgToClose != packageName) {
            Thread {
                try {
                    Runtime.getRuntime().exec(arrayOf("su", "-c", "am force-stop $pkgToClose"))
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to force-stop $pkgToClose", e)
                }
            }.start()
        }
        stopSelf()
    }

    private fun detachOverlays() {
        ghostStripRoot?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        controlPillRoot?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        ghostStripRoot = null
        controlPillRoot = null
        stripLayoutParams = null
        rocketView = null
        strokeIqDock = null
    }

    private fun makePill(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
            setPadding(14, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = 12f
            }
            setOnClickListener { onClick() }
        }

    companion object {
        private const val TAG = "RowDeckGhostHUD"
        private const val CHANNEL_ID = "rowdeck_ghost_hud"
        private const val NOTIF_ID = 1042
        const val ACTION_SHOW = "com.jimyvon.rowdeck.SHOW_GHOST_HUD"
        const val ACTION_HIDE = "com.jimyvon.rowdeck.HIDE_GHOST_HUD"
        const val EXTRA_MEDIA_PACKAGE = "extra_media_package"

        fun show(context: Context, mediaPackage: String? = null) {
            val intent = Intent(context, MediaGhostOverlayService::class.java).apply {
                action = ACTION_SHOW
                if (!mediaPackage.isNullOrBlank()) {
                    putExtra(EXTRA_MEDIA_PACKAGE, mediaPackage)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun hide(context: Context) {
            val intent = Intent(context, MediaGhostOverlayService::class.java).apply {
                action = ACTION_HIDE
            }
            try {
                context.stopService(intent)
            } catch (_: Exception) {
            }
        }
    }
}
