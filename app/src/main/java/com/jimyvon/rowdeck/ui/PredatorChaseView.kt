package com.jimyvon.rowdeck.ui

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
import android.view.MotionEvent
import android.view.View
import com.jimyvon.rowdeck.model.GhostState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Predator Chase: native 60fps arcade rowing game driven directly by /dev/ttyS1 watts & SPM,
 * with optional dynamic electromagnetic drag feedback (heavier storm wake during surges,
 * lighter glide through boost rings).
 */
class PredatorChaseView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Difficulty(val label: String, val baseWatts: Float, val surgeBoost: Float) {
        CRUISE("CRUISE", 85f, 32f),
        HUNT("HUNT", 125f, 42f),
        APEX("APEX", 165f, 52f)
    }

    var onRequestDrag: ((Int) -> Unit)? = null
    var onDynamicDragToggled: ((Boolean) -> Unit)? = null

    private var dynamicDragEnabled = true
    private var difficulty = Difficulty.HUNT
    private var profileName = "Rower 1"
    private var lastRequestedDrag = -1

    // Game physics state
    private var running = false
    private var caught = false
    private var leadMeters = 32f          // 0 = caught, 60 = max lead
    private var score = 0f
    private var bestScore = 0
    private var wave = 1
    private var peakWatts = 0
    private var runDistanceM = 0f
    private var runElapsedSec = 0f
    private var animTime = 0f
    private var scrollPx = 0f

    // Surge cycle
    private var surgeCooldownSec = 18f
    private var surgeWarnSec = 0f
    private var surgeActiveSec = 0f

    // Boost ring & shield
    private var boostActiveSec = 0f
    private var ringSpawnTimerSec = 9f
    private var ringActive = false
    private var ringXNorm = 1.15f         // 1.15 -> -0.15 across screen
    private var ringTargetWatts = 115f
    private var shieldCharge = 0f         // 0..100; at 100 grants 1 bite shield
    private var hasShield = false
    private var flashAlpha = 0f
    private var flashColor = Color.parseColor("#38BDF8")
    private var statusToast = ""
    private var statusToastSec = 0f

    private var lastTickMs = 0L
    private var latestState: GhostState = GhostState()

    // Touch hitboxes for in-game HUD controls
    private val dragToggleRect = RectF()
    private val diffToggleRect = RectF()
    private val restartRect = RectF()

    // Pre-allocated paints & paths (zero per-frame GC churn)
    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val waterPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(55, 56, 189, 248)
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }
    private val wakePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 186, 230, 253)
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }
    private val sharkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sharkGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boatPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shieldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.parseColor("#38BDF8")
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f
    }
    private val hudCardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hudStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        typeface = Typeface.DEFAULT_BOLD
    }
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private val prefs by lazy {
        context.getSharedPreferences("rowdeck_chase_scores", Context.MODE_PRIVATE)
    }

    fun setProfile(name: String) {
        profileName = name
        bestScore = prefs.getInt(bestKey(name), 0)
        invalidate()
    }

    fun isDynamicDragEnabled(): Boolean = dynamicDragEnabled

    fun resetRun() {
        running = false
        caught = false
        leadMeters = 32f
        score = 0f
        wave = 1
        peakWatts = 0
        runDistanceM = 0f
        runElapsedSec = 0f
        surgeCooldownSec = 18f
        surgeWarnSec = 0f
        surgeActiveSec = 0f
        boostActiveSec = 0f
        ringSpawnTimerSec = 8f
        ringActive = false
        ringXNorm = 1.15f
        shieldCharge = 0f
        hasShield = false
        flashAlpha = 0f
        statusToast = "PULL TO ESCAPE!"
        statusToastSec = 2.5f
        lastTickMs = System.currentTimeMillis()
        requestGameDrag(DRAG_NORMAL)
        invalidate()
    }

    fun updateState(state: GhostState) {
        latestState = state
        val now = System.currentTimeMillis()
        val dt = if (lastTickMs == 0L) 0.1f else ((now - lastTickMs) / 1000f).coerceIn(0.01f, 0.25f)
        lastTickMs = now

        stepGame(state, dt)
        invalidate()
    }

    private fun stepGame(state: GhostState, dt: Float) {
        val watts = state.metrics.watts.toFloat()
        val spm = state.metrics.spm
        animTime += dt

        if (flashAlpha > 0f) flashAlpha = max(0f, flashAlpha - dt * 1.6f)
        if (statusToastSec > 0f) statusToastSec = max(0f, statusToastSec - dt)

        if (caught) {
            scrollPx += 22f * dt
            return
        }

        // Start automatically once the rower pulls or starts a session/sim
        if (!running) {
            scrollPx += 35f * dt
            if (watts >= 15f || state.isRacing) {
                running = true
                statusToast = "OUTRUN THE APEX SHARK!"
                statusToastSec = 2.2f
            } else {
                return
            }
        }

        runElapsedSec += dt
        if (watts > peakWatts) peakWatts = watts.toInt()
        val speedMps = max(0f, state.metrics.metersPerSecond.toFloat())
        runDistanceM += speedMps * dt
        scrollPx += (75f + speedMps * 48f + if (boostActiveSec > 0f) 90f else 0f) * dt

        // 1. Surge state machine
        if (surgeActiveSec > 0f) {
            surgeActiveSec -= dt
            if (surgeActiveSec <= 0f) {
                wave++
                score += 250f
                surgeCooldownSec = (24f - min(8f, wave * 1.2f)).coerceAtLeast(14f)
                triggerFlash("#22C55E", 0.35f)
                showBanner("WAVE ${wave - 1} SURVIVED! +250")
            }
        } else if (surgeWarnSec > 0f) {
            surgeWarnSec -= dt
            if (surgeWarnSec <= 0f) {
                surgeActiveSec = 8.5f
                triggerFlash("#EF4444", 0.45f)
                showBanner("⚡ SHARK SURGE! SPRINT!")
            }
        } else {
            surgeCooldownSec -= dt
            if (surgeCooldownSec <= 0f) {
                surgeWarnSec = 3.0f
                showBanner("⚠ SURGE INCOMING — GET READY!")
            }
        }

        // 2. Boost ring spawning & collection
        if (boostActiveSec > 0f) {
            boostActiveSec = max(0f, boostActiveSec - dt)
        }
        if (ringActive) {
            ringXNorm -= dt * 0.24f
            // Player boat sits around xNorm = 0.62
            if (abs(ringXNorm - 0.62f) < 0.045f) {
                if (watts >= ringTargetWatts) {
                    ringActive = false
                    boostActiveSec = 4.5f
                    score += 150f
                    leadMeters = min(MAX_LEAD_M, leadMeters + 5.5f)
                    triggerFlash("#38BDF8", 0.45f)
                    showBanner("⚡ TURBO BOOST! LIGHT WATER +150")
                }
            }
            if (ringXNorm < -0.15f) {
                ringActive = false
            }
        } else {
            ringSpawnTimerSec -= dt
            if (ringSpawnTimerSec <= 0f) {
                ringActive = true
                ringXNorm = 1.12f
                ringTargetWatts = (difficulty.baseWatts * 0.9f + wave * 5f).coerceAtMost(210f)
                ringSpawnTimerSec = 13f
            }
        }

        // 3. Predator speed vs player power
        val escalationWatts = (wave - 1) * 7f
        val surgeWatts = if (surgeActiveSec > 0f) difficulty.surgeBoost else 0f
        val predatorWatts = difficulty.baseWatts + escalationWatts + surgeWatts
        val effectivePlayerWatts = watts + (if (boostActiveSec > 0f) 48f else 0f) + (if (spm >= 26) 8f else 0f)

        // Translate watts delta into meters/sec lead change
        val deltaWatts = effectivePlayerWatts - predatorWatts
        val leadRateMps = (deltaWatts / 22f).coerceIn(-6.5f, 5.5f)
        leadMeters = (leadMeters + leadRateMps * dt).coerceIn(0f, MAX_LEAD_M)

        // 4. Shield charging when holding a strong lead
        if (!hasShield && leadMeters >= 42f && watts >= difficulty.baseWatts) {
            shieldCharge = min(100f, shieldCharge + dt * 14f)
            if (shieldCharge >= 100f) {
                hasShield = true
                triggerFlash("#38BDF8", 0.35f)
                showBanner("🛡 SHIELD READY!")
            }
        }

        // 5. Score accumulation
        val leadMult = when {
            leadMeters >= 42f -> 2.0f
            leadMeters >= 24f -> 1.4f
            else -> 1.0f
        }
        if (watts > 10f) {
            score += (watts * 0.14f * leadMult) * dt
        }
        val intScore = score.toInt()
        if (intScore > bestScore) {
            bestScore = intScore
            prefs.edit().putInt(bestKey(profileName), bestScore).apply()
        }

        // 6. Bite / Shield check
        if (leadMeters <= 0.1f) {
            if (hasShield) {
                hasShield = false
                shieldCharge = 0f
                leadMeters = 22f
                surgeActiveSec = 0f
                triggerFlash("#38BDF8", 0.65f)
                showBanner("🛡 SHIELD BLOCKED BITE! PUSH BACK!")
            } else {
                caught = true
                running = false
                triggerFlash("#EF4444", 0.75f)
                showBanner("CHOMPED! TAP PLAY AGAIN")
                requestGameDrag(DRAG_NORMAL)
                return
            }
        }

        // 7. Dynamic electromagnetic drag feedback
        val desiredDrag = when {
            boostActiveSec > 0f -> DRAG_BOOST
            surgeActiveSec > 0f || leadMeters < 14f -> DRAG_STORM
            else -> DRAG_NORMAL
        }
        requestGameDrag(desiredDrag)
    }

    private fun requestGameDrag(targetDrag: Int) {
        if (!dynamicDragEnabled) return
        if (targetDrag != lastRequestedDrag) {
            lastRequestedDrag = targetDrag
            onRequestDrag?.invoke(targetDrag)
        }
    }

    private fun triggerFlash(hex: String, alpha: Float) {
        flashColor = Color.parseColor(hex)
        flashAlpha = alpha
    }

    private fun showBanner(msg: String) {
        statusToast = msg
        statusToastSec = 2.6f
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val x = event.x
            val y = event.y
            if (dragToggleRect.contains(x, y)) {
                dynamicDragEnabled = !dynamicDragEnabled
                lastRequestedDrag = -1
                onDynamicDragToggled?.invoke(dynamicDragEnabled)
                showBanner(if (dynamicDragEnabled) "DYNAMIC DRAG: ON" else "DYNAMIC DRAG: MANUAL LOCK")
                invalidate()
                return true
            }
            if (diffToggleRect.contains(x, y)) {
                val vals = Difficulty.values()
                difficulty = vals[(difficulty.ordinal + 1) % vals.size]
                showBanner("DIFFICULTY: ${difficulty.label} (${difficulty.baseWatts.toInt()}W)")
                invalidate()
                return true
            }
            if (caught && restartRect.contains(x, y)) {
                resetRun()
                return true
            }
        }
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val horizonY = h * 0.34f
        skyPaint.shader = LinearGradient(
            0f, 0f, 0f, horizonY,
            intArrayOf(
                Color.parseColor("#040914"),
                Color.parseColor("#0F172A"),
                Color.parseColor("#1E293B")
            ),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP
        )
        waterPaint.shader = LinearGradient(
            0f, horizonY, 0f, h.toFloat(),
            intArrayOf(
                Color.parseColor("#0B253A"),
                Color.parseColor("#071829"),
                Color.parseColor("#030A14")
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val horizonY = h * 0.34f
        val laneY = horizonY + (h - horizonY) * 0.54f

        // 1. Stormy sky & ocean
        canvas.drawRect(0f, 0f, w, horizonY, skyPaint)
        canvas.drawRect(0f, horizonY, w, h, waterPaint)

        // Subtle red danger vignette when shark is close or surging
        if (surgeActiveSec > 0f || (running && leadMeters < 14f)) {
            val pulse = (0.14f + 0.10f * sin(animTime * 8f)).toFloat()
            flashPaint.color = Color.argb((pulse * 255).toInt().coerceIn(0, 120), 239, 68, 68)
            canvas.drawRect(0f, 0f, w, h, flashPaint)
        }

        // 2. Parallax storm waves
        for (i in 0 until 9) {
            val y = horizonY + 20f + i * ((h - horizonY) / 9f)
            val spacing = 220f
            val offset = (scrollPx * (0.7f + i * 0.14f)) % spacing
            wavePaint.color = if (boostActiveSec > 0f) {
                Color.argb(95, 56, 189, 248)
            } else if (surgeActiveSec > 0f) {
                Color.argb(75, 248, 113, 113)
            } else {
                Color.argb(48, 148, 163, 184)
            }
            var x = -offset
            while (x < w + spacing) {
                canvas.drawLine(x, y, x + 70f + i * 4f, y, wavePaint)
                x += spacing
            }
        }

        // 3. Boost Ring on the water
        if (ringActive) {
            val rx = w * ringXNorm
            val ry = laneY
            val ready = latestState.metrics.watts >= ringTargetWatts
            ringPaint.color = if (ready) Color.parseColor("#22D3EE") else Color.parseColor("#F59E0B")
            canvas.drawOval(rx - 22f, ry - 52f, rx + 22f, ry + 34f, ringPaint)
            subTextPaint.textSize = 18f
            subTextPaint.textAlign = Paint.Align.CENTER
            subTextPaint.color = ringPaint.color
            canvas.drawText("⚡ ${ringTargetWatts.toInt()}W+ BOOST", rx, ry - 64f, subTextPaint)
        }

        // 4. Player boat & wake (anchored right-of-center)
        val playerX = w * 0.64f
        val bob = sin(animTime * (4f + latestState.metrics.spm * 0.12f)).toFloat() * 4f
        drawPlayerBoat(canvas, playerX, laneY + bob)

        // 5. Predator shark positioned by leadMeters
        val leadFrac = (leadMeters / MAX_LEAD_M).coerceIn(0f, 1f)
        val sharkX = (playerX - 72f - leadFrac * (w * 0.48f)).coerceIn(w * 0.08f, playerX - 58f)
        val sharkBob = sin(animTime * 5.2f).toFloat() * 5f
        drawShark(canvas, sharkX, laneY + sharkBob)

        // Distance gap indicator between shark & player
        if (running) {
            val midX = (sharkX + playerX) * 0.5f
            subTextPaint.textSize = 20f
            subTextPaint.textAlign = Paint.Align.CENTER
            subTextPaint.color = when {
                leadMeters < 14f -> Color.parseColor("#F87171")
                leadMeters < 26f -> Color.parseColor("#FBBF24")
                else -> Color.parseColor("#4ADE80")
            }
            canvas.drawText("◄  %.1f m GAP  ►".format(leadMeters), midX, laneY + 62f, subTextPaint)
        }

        // 6. Top HUD Bar (Score, Wave, Best, Shield + Interactive Toggles)
        drawTopHud(canvas, w)

        // 7. Center status banner (Surge warnings, Boosts, Wave bonuses)
        if (statusToastSec > 0f && statusToast.isNotEmpty() && !caught) {
            drawBannerPill(canvas, w * 0.5f, horizonY - 26f, statusToast)
        } else if (!running && !caught) {
            drawBannerPill(canvas, w * 0.5f, horizonY - 26f, "🦈 PREDATOR CHASE — PULL HANDLE OR TAP SIM TO START")
        }

        // 8. Screen flash feedback
        if (flashAlpha > 0f) {
            flashPaint.color = Color.argb(
                (flashAlpha * 160).toInt().coerceIn(0, 160),
                Color.red(flashColor),
                Color.green(flashColor),
                Color.blue(flashColor)
            )
            canvas.drawRect(0f, 0f, w, h, flashPaint)
        }

        // 9. Game Over overlay (non-blocking to workout)
        if (caught) {
            drawCaughtOverlay(canvas, w, h)
        }
    }

    private fun drawPlayerBoat(canvas: Canvas, cx: Float, cy: Float) {
        // Wake trail
        val wakeLen = if (boostActiveSec > 0f) 150f else 85f
        wakePaint.color = if (boostActiveSec > 0f) {
            Color.argb(190, 56, 189, 248)
        } else {
            Color.argb(110, 226, 232, 240)
        }
        canvas.drawLine(cx - 56f, cy + 4f, cx - 56f - wakeLen, cy + 16f, wakePaint)
        canvas.drawLine(cx - 56f, cy - 2f, cx - 56f - wakeLen * 0.85f, cy - 10f, wakePaint)

        // Shield aura
        if (hasShield) {
            shieldPaint.color = Color.argb(185, 56, 189, 248)
            canvas.drawOval(cx - 78f, cy - 34f, cx + 78f, cy + 28f, shieldPaint)
        }

        // Hull
        boatPaint.color = if (boostActiveSec > 0f) Color.parseColor("#38BDF8") else Color.WHITE
        path.reset()
        path.moveTo(cx - 64f, cy)
        path.lineTo(cx - 44f, cy - 13f)
        path.lineTo(cx + 50f, cy - 9f)
        path.lineTo(cx + 70f, cy)
        path.lineTo(cx + 48f, cy + 8f)
        path.lineTo(cx - 44f, cy + 8f)
        path.close()
        canvas.drawPath(path, boatPaint)

        // Rower + neon oar stroke
        canvas.drawCircle(cx + 4f, cy - 24f, 7.5f, boatPaint)
        val oarSweep = sin(animTime * (6f + latestState.metrics.spm * 0.18f)).toFloat() * 24f
        wakePaint.color = Color.parseColor("#38BDF8")
        canvas.drawLine(cx + 4f, cy - 14f, cx - 12f + oarSweep, cy + 14f, wakePaint)

        subTextPaint.textSize = 18f
        subTextPaint.textAlign = Paint.Align.CENTER
        subTextPaint.color = Color.WHITE
        canvas.drawText(
            if (boostActiveSec > 0f) "⚡ BOOST! ${latestState.metrics.watts}W" else "YOU • ${latestState.metrics.watts}W",
            cx,
            cy - 40f,
            subTextPaint
        )
    }

    private fun drawShark(canvas: Canvas, cx: Float, cy: Float) {
        val surging = surgeActiveSec > 0f
        // Glowing red danger aura when surging
        if (surging) {
            sharkGlowPaint.color = Color.argb(90, 239, 68, 68)
            canvas.drawCircle(cx, cy - 6f, 62f, sharkGlowPaint)
        }

        // Dorsal fin + menacing body silhouette
        sharkPaint.color = if (surging) Color.parseColor("#DC2626") else Color.parseColor("#475569")
        path.reset()
        path.moveTo(cx - 64f, cy + 10f)
        path.lineTo(cx - 48f, cy - 14f)
        path.lineTo(cx - 18f, cy - 12f)
        // Tall dorsal fin
        path.lineTo(cx - 4f, cy - 52f)
        path.lineTo(cx + 18f, cy - 16f)
        // Snout
        path.lineTo(cx + 58f, cy - 4f)
        path.lineTo(cx + 38f, cy + 12f)
        path.lineTo(cx - 64f, cy + 10f)
        path.close()
        canvas.drawPath(path, sharkPaint)

        // Glowing eye
        sharkPaint.color = if (surging) Color.parseColor("#FEF08A") else Color.parseColor("#F87171")
        canvas.drawCircle(cx + 34f, cy - 5f, 4.5f, sharkPaint)

        // Churning wake behind fin
        wakePaint.color = if (surging) Color.argb(180, 248, 113, 113) else Color.argb(110, 148, 163, 184)
        canvas.drawLine(cx - 64f, cy + 6f, cx - 126f, cy + 14f, wakePaint)

        subTextPaint.textSize = 17f
        subTextPaint.textAlign = Paint.Align.CENTER
        subTextPaint.color = if (surging) Color.parseColor("#FCA5A5") else Color.parseColor("#94A3B8")
        canvas.drawText(if (surging) "🦈 SURGING!" else "APEX SHARK", cx, cy - 60f, subTextPaint)
    }

    private fun drawTopHud(canvas: Canvas, w: Float) {
        val pad = 18f
        val top = 14f

        // Left stats block: Score / Best / Wave / Shield
        textPaint.textSize = 26f
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        canvas.drawText("SCORE ${score.toInt()}", pad, top + 26f, textPaint)

        subTextPaint.textSize = 16f
        subTextPaint.textAlign = Paint.Align.LEFT
        subTextPaint.color = Color.parseColor("#FDE047")
        val shieldTxt = if (hasShield) "🛡 SHIELD READY" else "🛡 ${shieldCharge.toInt()}%"
        canvas.drawText("BEST $bestScore  •  WAVE $wave  •  $shieldTxt", pad, top + 50f, subTextPaint)

        // Right interactive toggles: [DIFFICULTY] and [DRAG: AUTO / MANUAL]
        val btnH = 42f
        val dragW = 210f
        val diffW = 165f

        dragToggleRect.set(w - pad - dragW, top, w - pad, top + btnH)
        diffToggleRect.set(dragToggleRect.left - 12f - diffW, top, dragToggleRect.left - 12f, top + btnH)

        // Drag toggle pill
        val dragBg = if (dynamicDragEnabled) "#0F766E" else "#334155"
        val dragStroke = if (dynamicDragEnabled) "#2DD4BF" else "#64748B"
        val dragLabel = if (dynamicDragEnabled) {
            val modeTag = when {
                boostActiveSec > 0f -> "75"
                surgeActiveSec > 0f || leadMeters < 14f -> "155"
                else -> "104"
            }
            "DRAG: AUTO ($modeTag)"
        } else {
            "DRAG: MANUAL"
        }
        drawHudPill(canvas, dragToggleRect, dragBg, dragStroke, dragLabel)

        // Difficulty pill
        val diffBg = when (difficulty) {
            Difficulty.CRUISE -> "#1E3A5F"
            Difficulty.HUNT -> "#7C2D12"
            Difficulty.APEX -> "#7F1D1D"
        }
        drawHudPill(canvas, diffToggleRect, diffBg, "#F97316", "MODE: ${difficulty.label}")
    }

    private fun drawHudPill(canvas: Canvas, rect: RectF, bgHex: String, strokeHex: String, label: String) {
        hudCardPaint.color = Color.parseColor(bgHex)
        hudStrokePaint.color = Color.parseColor(strokeHex)
        canvas.drawRoundRect(rect, 12f, 12f, hudCardPaint)
        canvas.drawRoundRect(rect, 12f, 12f, hudStrokePaint)
        subTextPaint.textSize = 15f
        subTextPaint.textAlign = Paint.Align.CENTER
        subTextPaint.color = Color.WHITE
        canvas.drawText(label, rect.centerX(), rect.centerY() + 6f, subTextPaint)
    }

    private fun drawBannerPill(canvas: Canvas, cx: Float, cy: Float, text: String) {
        textPaint.textSize = 22f
        textPaint.textAlign = Paint.Align.CENTER
        val tw = textPaint.measureText(text)
        val rect = RectF(cx - tw * 0.5f - 28f, cy - 26f, cx + tw * 0.5f + 28f, cy + 16f)
        hudCardPaint.color = Color.argb(215, 15, 23, 42)
        hudStrokePaint.color = Color.parseColor("#38BDF8")
        canvas.drawRoundRect(rect, 16f, 16f, hudCardPaint)
        canvas.drawRoundRect(rect, 16f, 16f, hudStrokePaint)
        textPaint.color = Color.WHITE
        canvas.drawText(text, cx, cy + 3f, textPaint)
    }

    private fun drawCaughtOverlay(canvas: Canvas, w: Float, h: Float) {
        hudCardPaint.color = Color.argb(200, 6, 14, 26)
        canvas.drawRect(0f, 0f, w, h, hudCardPaint)

        val cx = w * 0.5f
        val cy = h * 0.45f
        textPaint.textSize = 44f
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.parseColor("#F87171")
        canvas.drawText("🦈 CHOMPED!", cx, cy - 36f, textPaint)

        subTextPaint.textSize = 24f
        subTextPaint.color = Color.WHITE
        canvas.drawText(
            "SCORE: ${score.toInt()}   •   BEST: $bestScore   •   WAVES: $wave",
            cx,
            cy + 12f,
            subTextPaint
        )

        subTextPaint.textSize = 18f
        subTextPaint.color = Color.parseColor("#CBD5E1")
        canvas.drawText(
            "Distance: %.0f m   •   Peak Power: %d W".format(runDistanceM, peakWatts),
            cx,
            cy + 46f,
            subTextPaint
        )

        restartRect.set(cx - 140f, cy + 72f, cx + 140f, cy + 128f)
        drawHudPill(canvas, restartRect, "#0284C7", "#38BDF8", "↻  PLAY AGAIN")
    }

    private fun bestKey(name: String): String = "best_${name.lowercase()}"

    companion object {
        private const val MAX_LEAD_M = 60f
        private const val DRAG_BOOST = 75
        private const val DRAG_NORMAL = 104
        private const val DRAG_STORM = 155
    }
}
