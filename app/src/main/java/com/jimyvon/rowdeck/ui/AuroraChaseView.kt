package com.jimyvon.rowdeck.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jimyvon.rowdeck.model.GhostState
import com.jimyvon.rowdeck.telemetry.LiveTelemetryBus
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Aurora Chase — Side-scrolling atmospheric rowing chase game inspired by
 * layered twilight/aurora vector landscapes with live mirror-water reflections.
 *
 * Features:
 * - Left-to-right side-scrolling parallax world with 4 seamless biomes
 *   (Harbor Lights -> Polar Sound -> Astral Eclipse -> Golden Dawn)
 * - Real-time mirrored water reflections, undulating Aurora Borealis curtains,
 *   moonbeam shimmer path, glowing landmarks (lighthouses, cabins, piers),
 *   warm bokeh fireflies, and fast-scrolling foreground reeds
 * - 3-stage evolving craft synced 1:1 with live /dev/ttyS1 rowing strokes:
 *     Stage 1: Wooden Racing Scull (0-250 m)
 *     Stage 2: Hydro-Skimmer (250-600 m)
 *     Stage 3: Apex Plasma Craft (600 m+)
 * - Floating glowing diamond pickups + 4 power-ups (auto-fire on strong pull or tap)
 * - Rhythm Flow combo multiplier (1x-5x) with glowing radial Flow Ring
 * - Hands-free rowing + optional tap-to-hop (snatch high Prism diamonds & dodge bolts)
 */
class AuroraChaseView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    enum class Difficulty(val label: String, val baseWatts: Float, val surgeBoost: Float) {
        CRUISE("CRUISE", 80f, 26f),
        HUNT("HUNT", 120f, 38f),
        APEX("APEX", 160f, 50f)
    }

    enum class CraftStage(val title: String, val shortLabel: String, val unlockLevel: Int) {
        SCULL("Wooden Scull", "SCULL", 1),
        SKIMMER("Hydro-Skimmer", "SKIMMER", 2),
        PLASMA("Apex Plasma", "PLASMA", 3)
    }

    enum class GamePhase {
        STAGE_CRUISE,
        BOSS_BATTLE,
        VICTORY_GLIDE
    }

    enum class PowerUp(
        val icon: String,
        val label: String,
        val bgHex: String,
        val strokeHex: String,
        val glowColor: Int
    ) {
        NONE("◇", "DIAMONDS 0/3", "#111A2E", "#475569", Color.parseColor("#F59E0B")),
        LANTERN_FLARE("☀", "LANTERN FLARE", "#9A3412", "#FDE047", Color.parseColor("#FBBF24")),
        TIDAL_SURGE("⚡", "TIDAL SURGE", "#0F766E", "#5EEAD4", Color.parseColor("#2DD4BF")),
        AURORA_SHIELD("🛡", "AURORA SHIELD", "#065F46", "#34D399", Color.parseColor("#34D399")),
        ARC_BARRAGE("🚀", "ARC BARRAGE", "#6D28D9", "#C4B5FD", Color.parseColor("#A78BFA"))
    }

    private data class BiomePalette(
        val name: String,
        val subtitle: String,
        val skyTop: Int,
        val skyMid: Int,
        val skyLow: Int,
        val skyHorizon: Int,
        val mountainFarLit: Int,
        val mountainFarDark: Int,
        val snowCapAlpha: Float,
        val mountainMid: Int,
        val shoreSilhouette: Int,
        val waterTop: Int,
        val waterBottom: Int,
        val auroraPrimary: Int,
        val auroraSecondary: Int,
        val auroraAlpha: Float,
        val bokehColor: Int,
        val moonColor: Int
    )

    private val biomes = arrayOf(
        // 0: Harbor Lights (Warm dusk indigo -> violet -> peach-gold horizon)
        BiomePalette(
            name = "Harbor Lights",
            subtitle = "WILLOW PIER  •  MOONRISE BEND  •  LANTERN BAY",
            skyTop = Color.parseColor("#0D152E"),
            skyMid = Color.parseColor("#28244D"),
            skyLow = Color.parseColor("#6B3B5E"),
            skyHorizon = Color.parseColor("#DB8569"),
            mountainFarLit = Color.parseColor("#8D556E"),
            mountainFarDark = Color.parseColor("#442B4F"),
            snowCapAlpha = 0.08f,
            mountainMid = Color.parseColor("#312042"),
            shoreSilhouette = Color.parseColor("#1A132B"),
            waterTop = Color.parseColor("#69446B"),
            waterBottom = Color.parseColor("#1A193A"),
            auroraPrimary = Color.parseColor("#F59E0B"),
            auroraSecondary = Color.parseColor("#F472B6"),
            auroraAlpha = 0.12f,
            bokehColor = Color.parseColor("#FDE68A"),
            moonColor = Color.parseColor("#FCE7C8")
        ),
        // 1: Polar Sound (Arctic midnight -> teal + vibrant green/cyan Aurora + snowy peaks)
        BiomePalette(
            name = "Polar Sound",
            subtitle = "FROST FJORD  •  AURORA PASS  •  GLACIER CABINS",
            skyTop = Color.parseColor("#051426"),
            skyMid = Color.parseColor("#0A2B45"),
            skyLow = Color.parseColor("#104D61"),
            skyHorizon = Color.parseColor("#25737D"),
            mountainFarLit = Color.parseColor("#8DB6CE"),
            mountainFarDark = Color.parseColor("#203B59"),
            snowCapAlpha = 0.72f,
            mountainMid = Color.parseColor("#122B45"),
            shoreSilhouette = Color.parseColor("#0A1A2E"),
            waterTop = Color.parseColor("#164366"),
            waterBottom = Color.parseColor("#07152B"),
            auroraPrimary = Color.parseColor("#34F5B5"),
            auroraSecondary = Color.parseColor("#38BDF8"),
            auroraAlpha = 0.62f,
            bokehColor = Color.parseColor("#A7F3D0"),
            moonColor = Color.parseColor("#E0F2FE")
        ),
        // 2: Astral Eclipse (Deep cosmic ultraviolet -> crimson-amber horizon + violet aurora)
        BiomePalette(
            name = "Astral Eclipse",
            subtitle = "ECLIPSE RIDGE  •  CRIMSON WAKE  •  APEX HORIZON",
            skyTop = Color.parseColor("#08081C"),
            skyMid = Color.parseColor("#24113D"),
            skyLow = Color.parseColor("#652056"),
            skyHorizon = Color.parseColor("#D45B56"),
            mountainFarLit = Color.parseColor("#A24E72"),
            mountainFarDark = Color.parseColor("#331742"),
            snowCapAlpha = 0.18f,
            mountainMid = Color.parseColor("#231136"),
            shoreSilhouette = Color.parseColor("#120922"),
            waterTop = Color.parseColor("#542254"),
            waterBottom = Color.parseColor("#100A24"),
            auroraPrimary = Color.parseColor("#C084FC"),
            auroraSecondary = Color.parseColor("#FB7185"),
            auroraAlpha = 0.50f,
            bokehColor = Color.parseColor("#FDBA74"),
            moonColor = Color.parseColor("#FFE4E6")
        ),
        // 3: Golden Dawn (Radiant sunrise gold & soft alpine violet)
        BiomePalette(
            name = "Golden Dawn",
            subtitle = "SUNRISE STRAIT  •  MIRROR COVE  •  OVERDRIVE",
            skyTop = Color.parseColor("#122340"),
            skyMid = Color.parseColor("#3B4070"),
            skyLow = Color.parseColor("#9C586C"),
            skyHorizon = Color.parseColor("#F5B067"),
            mountainFarLit = Color.parseColor("#D9947A"),
            mountainFarDark = Color.parseColor("#473963"),
            snowCapAlpha = 0.35f,
            mountainMid = Color.parseColor("#2E2A4F"),
            shoreSilhouette = Color.parseColor("#191A33"),
            waterTop = Color.parseColor("#8A5B73"),
            waterBottom = Color.parseColor("#1A2342"),
            auroraPrimary = Color.parseColor("#FCD34D"),
            auroraSecondary = Color.parseColor("#FB923C"),
            auroraAlpha = 0.22f,
            bokehColor = Color.parseColor("#FEF08A"),
            moonColor = Color.parseColor("#FEF3C7")
        )
    )

    var onRequestDrag: ((Int) -> Unit)? = null
    var onDynamicDragToggled: ((Boolean) -> Unit)? = null

    private val gameCanvas: AuroraCanvasView
    private val audioEngine = AuroraAudioEngine()
    private val scoreText: TextView
    private val subText: TextView
    private val itemBtn: TextView
    private val diffBtn: TextView
    private val dragBtn: TextView
    private val soundBtn: TextView
    private val gapPill: TextView
    private val bannerText: TextView
    private val gameOverBox: LinearLayout
    private val goTitleText: TextView
    private val goStatsText: TextView
    private val goSubText: TextView

    private var profileName = "Rower 1"
    private var difficulty = Difficulty.HUNT
    private var dynamicDragEnabled = true
    private var lastRequestedDrag = -1
    private var lastDragWriteMs = 0L
    private var lastHudUpdateMs = 0L

    private val prefs by lazy {
        context.getSharedPreferences("rowdeck_aurora_scores", Context.MODE_PRIVATE)
    }

    init {
        setBackgroundColor(Color.parseColor("#0D152E"))

        gameCanvas = AuroraCanvasView(context)
        addView(gameCanvas, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Top HUD row — minimal dark-glass pills keeping the horizon artwork wide open
        val topHud = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(16, 12, 16, 0)
        }

        val scoreCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
            background = GradientDrawable().apply {
                setColor(Color.argb(175, 10, 18, 36))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#F59E0B"))
            }
        }
        scoreText = TextView(context).apply {
            text = "SCORE 0"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        subText = TextView(context).apply {
            text = "BEST 0  •  STAGE 1  •  1× FLOW"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE68A"))
        }
        scoreCard.addView(scoreText)
        scoreCard.addView(subText)
        topHud.addView(scoreCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        topHud.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        itemBtn = hudPill("◇  DIAMONDS 0/3", "#111A2E", "#475569") {
            gameCanvas.requestManualFire()
        }
        topHud.addView(itemBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 10 })

        var diffRef: TextView? = null
        diffBtn = hudPill("MODE: HUNT", "#9A3412", "#FDBA74") {
            val vals = Difficulty.values()
            difficulty = vals[(difficulty.ordinal + 1) % vals.size]
            gameCanvas.difficulty = difficulty
            diffRef?.text = "MODE: ${difficulty.label}"
            gameCanvas.showBanner("DIFFICULTY: ${difficulty.label} (${difficulty.baseWatts.toInt()}W)", false)
        }
        diffRef = diffBtn
        topHud.addView(diffBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 10 })

        dragBtn = hudPill("DRAG: AUTO (104)", "#0F766E", "#5EEAD4") {
            dynamicDragEnabled = !dynamicDragEnabled
            lastRequestedDrag = -1
            updateDragBtnStyle(104)
            onDynamicDragToggled?.invoke(dynamicDragEnabled)
            gameCanvas.showBanner(
                if (dynamicDragEnabled) "DYNAMIC DRAG: ON — FEEL SURGES & BOOSTS!" else "DYNAMIC DRAG: MANUAL LOCK",
                false
            )
        }
        topHud.addView(dragBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 10 })

        var soundRef: TextView? = null
        soundBtn = hudPill("🔊", "#1E293B", "#FDE68A") {
            audioEngine.muted = !audioEngine.muted
            soundRef?.text = if (audioEngine.muted) "🔇" else "🔊"
            (soundRef?.background as? GradientDrawable)?.setStroke(
                2,
                Color.parseColor(if (audioEngine.muted) "#64748B" else "#FDE68A")
            )
            gameCanvas.showBanner(
                if (audioEngine.muted) "AUDIO MUTED" else "🔊 432 Hz SOUNDTRACK & SFX ON",
                false
            )
        }
        soundRef = soundBtn
        topHud.addView(soundBtn)

        addView(topHud, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))

        bannerText = TextView(context).apply {
            text = "ROW TO BEGIN  •  TAP WATER TO HOP"
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(22, 7, 22, 7)
            background = GradientDrawable().apply {
                setColor(Color.argb(195, 11, 20, 40))
                cornerRadius = 99f
                setStroke(2, Color.parseColor("#F59E0B"))
            }
        }
        addView(bannerText, LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = 54 })

        gapPill = TextView(context).apply {
            text = "🚣 SCULL  •  34 m LEAD  •  0 W"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#A7F3D0"))
            setPadding(18, 6, 18, 6)
            background = GradientDrawable().apply {
                setColor(Color.argb(180, 10, 18, 36))
                cornerRadius = 99f
                setStroke(2, Color.argb(115, 255, 255, 255))
            }
        }
        addView(gapPill, LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = 14 })

        // Caught / Continue-or-Quit Arcade Overlay
        gameOverBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(38, 28, 38, 28)
            background = GradientDrawable().apply {
                setColor(Color.argb(238, 10, 18, 38))
                cornerRadius = 24f
                setStroke(3, Color.parseColor("#FB7185"))
            }
            visibility = View.GONE
        }
        goTitleText = TextView(context).apply {
            text = "CAUGHT BY THE PURSUERS!"
            textSize = 26f
            typeface = Typeface.SERIF
            setTextColor(Color.parseColor("#FDE68A"))
            gravity = Gravity.CENTER
        }
        goStatsText = TextView(context).apply {
            text = "LEVEL 1  •  SCORE 0  •  BEST 0"
            textSize = 18.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 6)
        }
        goSubText = TextView(context).apply {
            text = "Bosses Defeated: 0 • 0 Diamonds • Max Flow 1×"
            textSize = 13.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 20)
        }
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val continueBtn = hudPill("▶  CONTINUE", "#0F766E", "#5EEAD4") {
            continueRun()
        }.apply {
            textSize = 16f
            setPadding(30, 13, 30, 13)
        }
        val quitBtn = hudPill("✕  QUIT", "#7F1D1D", "#FCA5A5") {
            resetRun()
        }.apply {
            textSize = 16f
            setPadding(30, 13, 30, 13)
        }
        btnRow.addView(continueBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 16 })
        btnRow.addView(quitBtn)

        gameOverBox.addView(goTitleText)
        gameOverBox.addView(goStatsText)
        gameOverBox.addView(goSubText)
        gameOverBox.addView(btnRow)
        addView(gameOverBox, LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
    }

    private fun hudPill(text: String, bgHex: String, strokeHex: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            this.text = text
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(16, 9, 16, 9)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 99f
                setStroke(2, Color.parseColor(strokeHex))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun updateDragBtnStyle(dragVal: Int) {
        val bg = dragBtn.background as? GradientDrawable
        if (dynamicDragEnabled) {
            dragBtn.text = "DRAG: AUTO ($dragVal)"
            when {
                dragVal <= 90 -> {
                    bg?.setColor(Color.parseColor("#0369A1"))
                    bg?.setStroke(2, Color.parseColor("#67E8F9"))
                }
                dragVal >= 132 -> {
                    bg?.setColor(Color.parseColor("#9A3412"))
                    bg?.setStroke(2, Color.parseColor("#FB7185"))
                }
                else -> {
                    bg?.setColor(Color.parseColor("#0F766E"))
                    bg?.setStroke(2, Color.parseColor("#5EEAD4"))
                }
            }
        } else {
            dragBtn.text = "DRAG: MANUAL"
            bg?.setColor(Color.parseColor("#334155"))
            bg?.setStroke(2, Color.parseColor("#94A3B8"))
        }
    }

    fun isDynamicDragEnabled(): Boolean = dynamicDragEnabled

    fun setProfile(name: String) {
        profileName = name.trim().ifEmpty { "Rower 1" }
        gameCanvas.bestScore = loadBestScore()
        gameCanvas.bestLevel = loadBestLevel()
    }

    fun resetRun() {
        gameCanvas.bestScore = loadBestScore()
        gameCanvas.bestLevel = loadBestLevel()
        gameCanvas.resetGame()
        gameOverBox.visibility = View.GONE
        lastRequestedDrag = -1
        if (dynamicDragEnabled) {
            updateDragBtnStyle(104)
            onRequestDrag?.invoke(104)
            lastRequestedDrag = 104
        }
        syncHudNow()
    }

    private fun continueRun() {
        gameCanvas.continueFromCaught()
        gameOverBox.visibility = View.GONE
        lastRequestedDrag = -1
        syncHudNow()
    }

    fun updateState(newState: GhostState, currentDrag: Int = 104) {
        gameCanvas.setLiveTelemetry(newState, currentDrag, dynamicDragEnabled)
        val now = System.currentTimeMillis()
        if (now - lastHudUpdateMs >= 80L) {
            lastHudUpdateMs = now
            syncHudNow()
        }
    }

    fun pauseLoop() {
        gameCanvas.setLoopActive(false)
        audioEngine.pause()
    }

    fun resumeLoop() {
        val show = visibility == View.VISIBLE
        gameCanvas.setLoopActive(show)
        if (show) audioEngine.resume() else audioEngine.pause()
    }

    fun releaseAudio() {
        audioEngine.release()
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        val show = visibility == View.VISIBLE
        gameCanvas.setLoopActive(show)
        if (show) audioEngine.resume() else audioEngine.pause()
    }

    override fun onDetachedFromWindow() {
        audioEngine.pause()
        super.onDetachedFromWindow()
    }

    private fun syncHudNow() {
        val snap = gameCanvas.snapshot()
        if (snap.score > snap.bestScore) {
            saveBestScore(snap.score)
            gameCanvas.bestScore = snap.score
        }
        if (snap.level > snap.bestLevel) {
            saveBestLevel(snap.level)
            gameCanvas.bestLevel = snap.level
        }
        val best = max(snap.bestScore, snap.score)
        val bestLvl = max(snap.bestLevel, snap.level)
        scoreText.text = "SCORE ${snap.score}"
        subText.text = "BEST $best  •  LVL ${snap.level} (MAX $bestLvl)  •  ${snap.flowMultiplier}× FLOW  •  ◆ ${snap.diamonds}"

        val item = snap.heldPowerUp
        if (item == PowerUp.NONE) {
            itemBtn.text = "◇  CHARGE ${snap.diamondCharge}/3"
            (itemBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor(PowerUp.NONE.bgHex))
                setStroke(2, Color.parseColor(if (snap.diamondCharge >= 2) "#F59E0B" else "#475569"))
            }
        } else {
            itemBtn.text = "${item.icon}  ${item.label}  (PULL / TAP)"
            (itemBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor(item.bgHex))
                setStroke(2, Color.parseColor(item.strokeHex))
            }
        }

        val stageIcon = when (snap.stage) {
            CraftStage.SCULL -> "🚣"
            CraftStage.SKIMMER -> "🚤"
            CraftStage.PLASMA -> "🚀"
        }
        val shieldTag = if (snap.shieldActive) "  •  🛡 SHIELD" else ""
        val surgeTag = if (snap.surgeSec > 0f) "  •  ⚡ SURGE" else ""
        val phaseTag = when (snap.phase) {
            GamePhase.BOSS_BATTLE -> "  •  ☠ BOSS ${snap.bossHpPct}%"
            GamePhase.VICTORY_GLIDE -> "  •  ✨ RECOVERY ${snap.victorySecLeft}s"
            GamePhase.STAGE_CRUISE -> ""
        }
        val leadStr = "%.1f".format(snap.leadMeters)
        gapPill.text = "$stageIcon LVL ${snap.level} ${snap.stage.shortLabel}  •  $leadStr m LEAD  •  ${snap.watts} W$phaseTag$shieldTag$surgeTag"
        val gapColor = when {
            snap.phase == GamePhase.VICTORY_GLIDE -> "#67E8F9"
            snap.surgeSec > 0f -> "#5EEAD4"
            snap.leadMeters < 11f || snap.phase == GamePhase.BOSS_BATTLE -> "#FB7185"
            snap.leadMeters < 22f -> "#FDE047"
            else -> "#A7F3D0"
        }
        gapPill.setTextColor(Color.parseColor(gapColor))

        if (dynamicDragEnabled) {
            val targetDrag = snap.desiredDrag
            val nowMs = System.currentTimeMillis()
            val bigShift = lastRequestedDrag < 0 || abs(targetDrag - lastRequestedDrag) >= 40
            val holdElapsed = (nowMs - lastDragWriteMs) >= 2400L
            if (bigShift || (holdElapsed && abs(targetDrag - lastRequestedDrag) >= 8)) {
                lastRequestedDrag = targetDrag
                lastDragWriteMs = nowMs
                onRequestDrag?.invoke(targetDrag)
            }
            updateDragBtnStyle(if (lastRequestedDrag > 0) lastRequestedDrag else targetDrag)
        }

        if (snap.bannerMessage.isNotEmpty() && snap.bannerAlpha > 0.05f) {
            bannerText.text = snap.bannerMessage
            bannerText.alpha = snap.bannerAlpha
            bannerText.visibility = View.VISIBLE
            (bannerText.background as? GradientDrawable)?.setStroke(
                2,
                Color.parseColor(if (snap.bannerUrgent) "#FB7185" else "#F59E0B")
            )
        } else {
            bannerText.visibility = View.INVISIBLE
        }

        if (snap.gameOver) {
            if (gameOverBox.visibility != View.VISIBLE) {
                goTitleText.text = if (snap.phase == GamePhase.BOSS_BATTLE) {
                    "☠ ${snap.bossName} CAUGHT YOU!"
                } else {
                    "CAUGHT ON LEVEL ${snap.level}!"
                }
                goStatsText.text = "LEVEL ${snap.level} (BEST $bestLvl)   •   SCORE ${snap.score} (BEST $best)"
                goSubText.text = "Bosses Defeated: ${snap.bossesDefeated}  •  ◆ ${snap.diamonds} Diamonds  •  Max ${snap.maxFlow}× Flow  •  Continues: ${snap.continuesUsed}"
                gameOverBox.visibility = View.VISIBLE
            }
        } else if (gameOverBox.visibility == View.VISIBLE) {
            gameOverBox.visibility = View.GONE
        }
    }

    private fun bestKey(): String = "best_${profileName.lowercase().replace(Regex("[^a-z0-9]"), "_")}"
    private fun bestLevelKey(): String = "best_lvl_${profileName.lowercase().replace(Regex("[^a-z0-9]"), "_")}"
    private fun loadBestScore(): Int = prefs.getInt(bestKey(), 0)
    private fun loadBestLevel(): Int = prefs.getInt(bestLevelKey(), 1)
    private fun saveBestScore(score: Int) {
        prefs.edit().putInt(bestKey(), score).apply()
    }
    private fun saveBestLevel(level: Int) {
        prefs.edit().putInt(bestLevelKey(), level).apply()
    }

    private data class HudSnapshot(
        val score: Int,
        val bestScore: Int,
        val level: Int,
        val bestLevel: Int,
        val phase: GamePhase,
        val bossName: String,
        val bossHpPct: Int,
        val bossesDefeated: Int,
        val continuesUsed: Int,
        val victorySecLeft: Int,
        val stage: CraftStage,
        val flowMultiplier: Int,
        val maxFlow: Int,
        val diamonds: Int,
        val diamondCharge: Int,
        val heldPowerUp: PowerUp,
        val shieldActive: Boolean,
        val surgeSec: Float,
        val leadMeters: Float,
        val watts: Int,
        val pursuerHits: Int,
        val bannerMessage: String,
        val bannerAlpha: Float,
        val bannerUrgent: Boolean,
        val desiredDrag: Int,
        val gameOver: Boolean
    )

    private data class Star(val xNorm: Float, val yNorm: Float, val radius: Float, val phase: Float)
    private data class MountainPeak(val x: Float, val width: Float, val heightFrac: Float)
    private data class PineTree(val x: Float, val height: Float, val width: Float, val tiers: Int)
    private data class Landmark(val x: Float, val type: Int) // 0=Lighthouse, 1=Cabin, 2=Pier+Lantern
    private data class ReedBlade(val x: Float, val height: Float, val lean: Float, val hasCattail: Boolean)
    private data class BokehOrb(var x: Float, var yNorm: Float, val r: Float, val speed: Float, val phase: Float)
    private data class Bird(var x: Float, var yNorm: Float, val size: Float, val speed: Float, val phase: Float)

    private data class DiamondPickup(
        var active: Boolean = false,
        var x: Float = 0f,
        var yOffset: Float = 0f,
        var isPrism: Boolean = false,
        var phase: Float = 0f
    )
    private data class EnergyBolt(
        var active: Boolean = false,
        var fromPlayer: Boolean = true,
        var x: Float = 0f,
        var y: Float = 0f,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var color: Int = Color.CYAN
    )
    private data class WakeRipple(
        var active: Boolean = false,
        var x: Float = 0f,
        var y: Float = 0f,
        var rx: Float = 8f,
        var life: Float = 0f,
        var maxLife: Float = 1f,
        var color: Int = Color.WHITE
    )
    private data class SparkParticle(
        var active: Boolean = false,
        var x: Float = 0f,
        var y: Float = 0f,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var size: Float = 4f,
        var life: Float = 0f,
        var maxLife: Float = 1f,
        var color: Int = Color.YELLOW
    )
    private data class FloatingCallout(
        var active: Boolean = false,
        var text: String = "",
        var x: Float = 0f,
        var y: Float = 0f,
        var life: Float = 0f,
        var color: Int = Color.WHITE
    )

    /**
     * Hardware-accelerated 60 FPS layered atmospheric vector & mirror-reflection renderer.
     * Pre-allocates paints, paths, and pools to maintain silky frame pacing on Android 10.
     */
    private inner class AuroraCanvasView(context: Context) : View(context), Choreographer.FrameCallback {

        @Volatile var difficulty: Difficulty = Difficulty.HUNT
        @Volatile var bestScore: Int = 0
        @Volatile var bestLevel: Int = 1

        // Live telemetry inputs
        @Volatile private var liveWatts = 0f
        @Volatile private var liveSpm = 0
        @Volatile private var liveSpeedMps = 0f
        @Volatile private var liveHandlePos = 0f
        @Volatile private var liveIsDriving = false
        @Volatile private var isRowingActive = false
        @Volatile private var liveManualDrag = 104f
        @Volatile private var liveDynamicDragOn = true

        // Frame loop
        private var loopActive = false
        private var lastFrameNanos = 0L
        private var animTime = 0f
        private var worldScroll = 0f
        private var viewW = 1f
        private var viewH = 1f
        private var horizonY = 1f

        // Core HIIT Level & Boss progression state
        private var runActive = false
        private var gameOver = false
        private var gameOverTimer = 0f
        private var runDistanceM = 0f
        private var stageDistanceM = 0f
        private val stageCruiseTargetM = 210f
        private var scoreFloat = 0f
        private var level = 1
        private var phase = GamePhase.STAGE_CRUISE
        private var bossHp = 100f
        private var bossAttackTimer = 4.5f
        private var bossHitFlash = 0f
        private var bossesDefeated = 0
        private var continuesUsed = 0
        private var victoryGlideSec = 0f
        private var craftStage = CraftStage.SCULL
        private var leadMeters = 34f
        private var visualLeadMeters = 34f
        private var pursuerRetreatOffset = 0f
        private var rollingWatts = 95f
        private var prevWatts = 0f
        private var surgeCooldown = 0f

        // Evolution flash & transition
        private var evolutionFlash = 0f
        private var evolutionRingRadius = 0f
        private var currentBiomePos = 0f

        // Player motion & handle-synced stroke animation
        private var strokeAnimPhase = 0f
        private var smoothHandlePos = 0f
        private var oarBladeDepth = 0f       // 0 = feathered above water, 1 = buried in water on drive
        private var strokeSurgeX = 0f        // subtle boat lunge on every power pull
        private var lastBusHandlePos = -1f
        private var busHandleActiveSec = 0f
        private var wasBladeSubmerged = false
        private var fallbackDrivePos = 0f
        private var oarDipCooldown = 0f
        private var hopY = 0f
        private var hopVel = 0f
        private var hopCooldown = 0f
        private var craftBob = 0f
        private var craftPitch = 0f
        private var smoothDragNorm = 0.29f   // 0=light boost (75), 0.29=normal (104), 1=heavy (175+)
        private var smoothSpeedNorm = 0f     // 0=idle/slow, 1=fast sprint/surge
        private var skimmerFoilLift = 0f     // 0=hull down in water, 1=risen up onto hydrofoil legs
        private var plasmaHoverHeight = 14f  // px above water surface (10..56 px with speed!)
        private var craftRideOffsetY = 0f    // vertical offset from waterLineY (+sinks, -lifts)
        private var screenShake = 0f
        private var damageFlash = 0f

        // Rhythm Flow combo system
        private var flowEnergy = 0f       // 0..100
        private var flowMultiplier = 1    // 1..5
        private var maxFlowReached = 1
        private var steadyRowSec = 0f
        private var flowPulse = 0f

        // Diamonds & Power-Ups
        private var diamondsCollected = 0
        private var diamondCharge = 0     // 0..3 -> grants power-up
        private var heldPowerUp = PowerUp.NONE
        private var shieldActive = false
        private var surgeSec = 0f
        private var flareWaveRadius = 0f
        private var flareWaveAlpha = 0f
        private var pursuerHits = 0
        private var manualFireRequested = false
        private var manualHopRequested = false

        // Pursuer state
        private var pursuerSurgeTimer = 7.5f
        private var pursuerSurgeActiveSec = 0f
        private var pursuerKnockback = 0f
        private var pursuerBoltCooldown = 5.5f
        private var searchlightSweep = 0f

        // Banner state
        private var bannerMsg = "ROW TO BEGIN  •  TAP WATER TO HOP"
        private var bannerTimer = 6f
        private var bannerUrgent = false

        private val stars = Array(72) {
            Star(Random.nextFloat(), Random.nextFloat() * 0.44f, 1.1f + Random.nextFloat() * 1.9f, Random.nextFloat() * 6.28f)
        }
        private val farSpan = 2600f
        private val farPeaks = Array(14) { i ->
            MountainPeak(
                x = i * (2600f / 14f) + Random.nextFloat() * 60f,
                width = 240f + Random.nextFloat() * 220f,
                heightFrac = 0.21f + Random.nextFloat() * 0.17f
            )
        }
        private val midSpan = 2400f
        private val midPeaks = Array(18) { i ->
            MountainPeak(
                x = i * (2400f / 18f) + Random.nextFloat() * 55f,
                width = 180f + Random.nextFloat() * 180f,
                heightFrac = 0.11f + Random.nextFloat() * 0.11f
            )
        }
        private val shoreSpan = 3200f
        private val pines = Array(125) { i ->
            PineTree(
                x = i * (3200f / 125f) + Random.nextFloat() * 18f,
                height = 24f + Random.nextFloat() * 64f,
                width = 14f + Random.nextFloat() * 18f,
                tiers = 3 + Random.nextInt(3)
            )
        }
        private val landmarks = arrayOf(
            Landmark(520f, 0),   // Striped Lighthouse + bunting
            Landmark(1280f, 1),  // Cozy glowing Cabin
            Landmark(1980f, 2),  // Pier + hanging lanterns
            Landmark(2680f, 1)   // Second lakeside Cabin
        )
        private val reedSpan = 2200f
        private val reeds = Array(68) { i ->
            ReedBlade(
                x = i * (2200f / 68f) + Random.nextFloat() * 24f,
                height = 38f + Random.nextFloat() * 68f,
                lean = -16f + Random.nextFloat() * 32f,
                hasCattail = i % 4 == 0
            )
        }
        private val bokehOrbs = Array(34) {
            BokehOrb(
                x = Random.nextFloat() * 2000f,
                yNorm = 0.26f + Random.nextFloat() * 0.56f,
                r = 6f + Random.nextFloat() * 22f,
                speed = 14f + Random.nextFloat() * 34f,
                phase = Random.nextFloat() * 6.28f
            )
        }
        private val birds = Array(7) { i ->
            Bird(
                x = 200f + i * 38f + Random.nextFloat() * 30f,
                yNorm = 0.11f + (i % 3) * 0.032f,
                size = 8f + (i % 3) * 3f,
                speed = 26f + Random.nextFloat() * 12f,
                phase = i * 0.9f
            )
        }

        private val diamonds = Array(14) { DiamondPickup() }
        private val bolts = Array(12) { EnergyBolt() }
        private val wakes = Array(28) { WakeRipple() }
        private val sparks = Array(72) { SparkParticle() }
        private val callouts = Array(10) { FloatingCallout() }
        private var diamondSpawnTimer = 1.4f

        // Reusable Paints & Paths (zero allocations in onDraw)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val serifPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.SERIF
        }
        private val tempPath = Path()
        private val tempPath2 = Path()
        private val tempRect = RectF()
        private val skyColors = IntArray(4)
        private val skyStops = floatArrayOf(0f, 0.36f, 0.74f, 1f)
        private val waterColors = IntArray(2)
        private val auroraColors = IntArray(3)
        private val auroraStops = floatArrayOf(0f, 0.55f, 1f)

        // Cached interpolated biome colors for current frame
        private var cSkyTop = 0
        private var cSkyMid = 0
        private var cSkyLow = 0
        private var cSkyHorizon = 0
        private var cMtnFarLit = 0
        private var cMtnFarDark = 0
        private var cSnowCapAlpha = 0f
        private var cMtnMid = 0
        private var cShore = 0
        private var cWaterTop = 0
        private var cWaterBot = 0
        private var cAurora1 = 0
        private var cAurora2 = 0
        private var cAuroraAlpha = 0f
        private var cBokeh = 0
        private var cMoon = 0

        init {
            setLayerType(LAYER_TYPE_HARDWARE, null)
            isClickable = true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN) {
                if (!gameOver) {
                    manualHopRequested = true
                }
                return true
            }
            return super.onTouchEvent(event)
        }

        fun setLiveTelemetry(state: GhostState, currentDrag: Int = 104, dynamicDragOn: Boolean = true) {
            val m = state.metrics
            liveWatts = m.watts.toFloat()
            liveSpm = m.spm
            liveSpeedMps = m.metersPerSecond.toFloat()
            liveHandlePos = m.handlePosNorm
            liveIsDriving = m.isDriving
            liveManualDrag = currentDrag.toFloat().coerceIn(50f, 300f)
            liveDynamicDragOn = dynamicDragOn
            isRowingActive = state.isRacing || m.watts >= 12 || m.spm > 0
        }

        fun requestManualFire() {
            manualFireRequested = true
        }

        fun showBanner(msg: String, urgent: Boolean) {
            bannerMsg = msg
            bannerTimer = if (urgent) 3.4f else 2.8f
            bannerUrgent = urgent
        }

        fun setLoopActive(active: Boolean) {
            if (loopActive == active) return
            loopActive = active
            if (active && isAttachedToWindow) {
                lastFrameNanos = 0L
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                Choreographer.getInstance().removeFrameCallback(this)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (loopActive) {
                lastFrameNanos = 0L
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        override fun onDetachedFromWindow() {
            Choreographer.getInstance().removeFrameCallback(this)
            super.onDetachedFromWindow()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            viewW = w.toFloat().coerceAtLeast(1f)
            viewH = h.toFloat().coerceAtLeast(1f)
            horizonY = viewH * 0.50f
        }

        private fun currentBossName(): String {
            val tier = (level - 1) / 3 + 1
            val roman = when (tier) {
                1 -> ""
                2 -> " MK II"
                3 -> " MK III"
                else -> " MK $tier"
            }
            return when ((level - 1) % 3) {
                0 -> "IRON DREADNOUGHT$roman"
                1 -> "GLACIER CARRIER$roman"
                else -> "ECLIPSE MOTHERSHIP$roman"
            }
        }

        private fun craftStageForLevel(lvl: Int): CraftStage = when {
            lvl >= 3 -> CraftStage.PLASMA
            lvl == 2 -> CraftStage.SKIMMER
            else -> CraftStage.SCULL
        }

        fun resetGame() {
            runActive = false
            gameOver = false
            gameOverTimer = 0f
            runDistanceM = 0f
            stageDistanceM = 0f
            scoreFloat = 0f
            level = 1
            phase = GamePhase.STAGE_CRUISE
            bossHp = 100f
            bossAttackTimer = 4.8f
            bossHitFlash = 0f
            bossesDefeated = 0
            continuesUsed = 0
            victoryGlideSec = 0f
            craftStage = CraftStage.SCULL
            leadMeters = 34f
            visualLeadMeters = 34f
            pursuerRetreatOffset = 0f
            rollingWatts = difficulty.baseWatts
            prevWatts = 0f
            surgeCooldown = 0f
            evolutionFlash = 0f
            evolutionRingRadius = 0f
            currentBiomePos = 0f
            hopY = 0f
            hopVel = 0f
            hopCooldown = 0f
            oarBladeDepth = 0f
            strokeSurgeX = 0f
            wasBladeSubmerged = false
            fallbackDrivePos = 0f
            screenShake = 0f
            damageFlash = 0f
            flowEnergy = 0f
            flowMultiplier = 1
            maxFlowReached = 1
            steadyRowSec = 0f
            diamondsCollected = 0
            diamondCharge = 0
            heldPowerUp = PowerUp.NONE
            shieldActive = false
            surgeSec = 0f
            flareWaveAlpha = 0f
            pursuerHits = 0
            pursuerSurgeTimer = 9.0f
            pursuerSurgeActiveSec = 0f
            pursuerKnockback = 0f
            pursuerBoltCooldown = 6.0f
            diamondSpawnTimer = 1.2f
            for (d in diamonds) d.active = false
            for (b in bolts) b.active = false
            for (w in wakes) w.active = false
            for (s in sparks) s.active = false
            for (c in callouts) c.active = false
            showBanner("LEVEL 1: HARBOR LIGHTS  •  ROW TO LAUNCH!", false)
        }

        fun continueFromCaught() {
            continuesUsed++
            gameOver = false
            gameOverTimer = 0f
            leadMeters = 30f
            shieldActive = true
            pursuerSurgeActiveSec = 0f
            pursuerKnockback = 12f
            for (b in bolts) {
                if (!b.fromPlayer) b.active = false
            }
            if (phase == GamePhase.BOSS_BATTLE) {
                bossHp = max(bossHp, 35f)
                bossAttackTimer = 4.5f
                showBanner("▶ CONTINUED! SHIELD UP — BREAK ${currentBossName()}!", false)
            } else {
                showBanner("▶ CONTINUED ON LEVEL $level WITH AURORA SHIELD!", false)
            }
        }

        private fun computeDesiredDrag(): Int {
            if (!runActive || gameOver) return 104
            if (phase == GamePhase.VICTORY_GLIDE) return 65
            if (surgeSec > 0f) return 70

            // Bold HIIT resistance curve across the console's 50-300 electromagnetic scale:
            // Cruise: 104 (Lv1) -> 125 (Lv2) -> 145 (Lv3) -> +18/lvl (cap 210)
            // Pursuer Surge: +65 heavy pull (e.g. 169 on Lv1, 190 on Lv2)
            // Stage Boss: 185 (Lv1) -> 215 (Lv2) -> 245 (Lv3) -> +25/lvl (cap 285)
            val aerobicBase = (104 + (level - 1) * 20).coerceAtMost(210)
            val d = when {
                phase == GamePhase.BOSS_BATTLE -> (185 + (level - 1) * 28).coerceAtMost(285)
                pursuerSurgeActiveSec > 0f -> (aerobicBase + 65).coerceAtMost(265)
                leadMeters < 11f -> (aerobicBase + 32).coerceAtMost(250)
                else -> aerobicBase
            }
            return d.coerceIn(60, 285)
        }

        fun snapshot(): HudSnapshot {
            val alpha = when {
                bannerTimer <= 0f -> 0f
                bannerTimer < 0.6f -> (bannerTimer / 0.6f).coerceIn(0f, 1f)
                else -> 1f
            }
            val desiredDrag = computeDesiredDrag()
            return HudSnapshot(
                score = scoreFloat.toInt(),
                bestScore = bestScore,
                level = level,
                bestLevel = bestLevel,
                phase = phase,
                bossName = currentBossName(),
                bossHpPct = bossHp.toInt().coerceIn(0, 100),
                bossesDefeated = bossesDefeated,
                continuesUsed = continuesUsed,
                victorySecLeft = victoryGlideSec.toInt().coerceAtLeast(0),
                stage = craftStage,
                flowMultiplier = flowMultiplier,
                maxFlow = maxFlowReached,
                diamonds = diamondsCollected,
                diamondCharge = diamondCharge,
                heldPowerUp = heldPowerUp,
                shieldActive = shieldActive,
                surgeSec = surgeSec,
                leadMeters = leadMeters,
                watts = liveWatts.toInt(),
                pursuerHits = pursuerHits,
                bannerMessage = bannerMsg,
                bannerAlpha = alpha,
                bannerUrgent = bannerUrgent,
                desiredDrag = desiredDrag,
                gameOver = gameOver
            )
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!loopActive || !isAttachedToWindow) return
            val dt = if (lastFrameNanos == 0L) {
                0.016f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0.004f, 0.05f)
            }
            lastFrameNanos = frameTimeNanos
            stepSimulation(dt)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }

        private fun stepSimulation(dt: Float) {
            animTime += dt
            searchlightSweep += dt * 1.45f
            if (bannerTimer > 0f) bannerTimer = max(0f, bannerTimer - dt)
            if (surgeCooldown > 0f) surgeCooldown = max(0f, surgeCooldown - dt)
            if (hopCooldown > 0f) hopCooldown = max(0f, hopCooldown - dt)
            if (oarDipCooldown > 0f) oarDipCooldown = max(0f, oarDipCooldown - dt)
            if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 2.8f)
            if (damageFlash > 0f) damageFlash = max(0f, damageFlash - dt * 2.2f)
            if (evolutionFlash > 0f) {
                evolutionFlash = max(0f, evolutionFlash - dt * 0.9f)
                evolutionRingRadius += dt * viewW * 0.85f
            }
            if (flareWaveAlpha > 0f) {
                flareWaveAlpha = max(0f, flareWaveAlpha - dt * 1.45f)
                flareWaveRadius += dt * viewW * 1.1f
            }

            val watts = liveWatts
            val activePull = watts >= 16f || liveSpm > 0

            // Auto-start when rower pulls handle
            if (!runActive && !gameOver && watts >= 18f) {
                runActive = true
                showBanner("LEVEL $level: ${biomes[(level - 1) % biomes.size].name.uppercase()}  •  BUILD FLOW FOR THE BOSS!", false)
            }
            if (gameOver) {
                gameOverTimer += dt
            }
            if (bossHitFlash > 0f) {
                bossHitFlash = max(0f, bossHitFlash - dt * 3.5f)
            }

            // High-frequency (60 Hz) handle & oar sync directly from LiveTelemetryBus (/dev/ttyS1 or SIM)
            val nowMs = System.currentTimeMillis()
            val busFresh = (nowMs - LiveTelemetryBus.handleUpdatedAtMs) < 1200L
            val busPos = if (busFresh) LiveTelemetryBus.handlePosNorm else liveHandlePos
            val busDriving = if (busFresh) LiveTelemetryBus.handleIsDriving else liveIsDriving
            val busDriveWatts = if (busFresh) LiveTelemetryBus.handleDriveWatts else 0f

            if (busFresh && lastBusHandlePos >= 0f && abs(busPos - lastBusHandlePos) > 0.004f) {
                busHandleActiveSec = 3.0f
            } else if (busHandleActiveSec > 0f) {
                busHandleActiveSec = max(0f, busHandleActiveSec - dt)
            }
            if (busFresh) lastBusHandlePos = busPos

            val pullingHard = busDriving || busDriveWatts >= 2.5f || (watts > prevWatts + 5f && watts >= 14f)
            val handleMovingForward = busFresh && (busPos > smoothHandlePos + 0.012f)
            val activelyStrokingDrive: Boolean

            if (busHandleActiveSec > 0f) {
                // Direct 1:1 physical handle tracking (instant crisp response)
                smoothHandlePos += (busPos - smoothHandlePos) * min(1f, dt * 22f)
                activelyStrokingDrive = busDriving || handleMovingForward
                strokeAnimPhase = smoothHandlePos
            } else if (pullingHard) {
                // Drive-force fallback: sweeps oars smoothly 0 -> 1 whenever handle is pulled
                fallbackDrivePos = (fallbackDrivePos + dt * 1.95f).coerceAtMost(1f)
                smoothHandlePos += (fallbackDrivePos - smoothHandlePos) * min(1f, dt * 18f)
                activelyStrokingDrive = true
            } else if (fallbackDrivePos > 0.01f) {
                // Smooth feathered recovery back to catch after a pull
                fallbackDrivePos = (fallbackDrivePos - dt * 1.05f).coerceAtLeast(0f)
                smoothHandlePos += (fallbackDrivePos - smoothHandlePos) * min(1f, dt * 14f)
                activelyStrokingDrive = false
            } else if (activePull && liveSpm > 0) {
                // Cadence-driven fallback if only SPM/watts present
                val cadence = (liveSpm.coerceIn(14, 42) / 60f)
                strokeAnimPhase = (strokeAnimPhase + dt * cadence) % 1f
                activelyStrokingDrive = strokeAnimPhase < 0.40f
                val targetP = if (activelyStrokingDrive) {
                    strokeAnimPhase / 0.40f
                } else {
                    1f - (strokeAnimPhase - 0.40f) / 0.60f
                }
                smoothHandlePos += (targetP - smoothHandlePos) * min(1f, dt * 16f)
            } else {
                // Idle at catch ready position
                smoothHandlePos += (0.08f - smoothHandlePos) * min(1f, dt * 3.5f)
                activelyStrokingDrive = false
            }

            // Oar blade depth (snaps deep into water on drive, lifts high & feathered on recovery)
            val targetDepth = if (activelyStrokingDrive && hopY < 6f) 1f else 0f
            val depthRate = if (targetDepth > oarBladeDepth) 18f else 11f
            oarBladeDepth += (targetDepth - oarBladeDepth) * min(1f, dt * depthRate)

            // Subtle boat surge forward on every power pull
            val targetSurge = if (activelyStrokingDrive) {
                (6f + (watts / 25f).coerceAtMost(14f))
            } else {
                0f
            }
            strokeSurgeX += (targetSurge - strokeSurgeX) * min(1f, dt * 7f)

            // Forward scroll speed scales with watts, craft stage, and Tidal Surge
            val stageSpeedBonus = when (craftStage) {
                CraftStage.SCULL -> 1.0f
                CraftStage.SKIMMER -> 1.32f
                CraftStage.PLASMA -> 1.65f
            }
            val surgeBoostMult = if (surgeSec > 0f) 1.52f else 1.0f
            val baseAmbientScroll = if (runActive && !gameOver) 90f else 42f
            val wattDriveScroll = if (!gameOver) {
                (watts / 140f).coerceIn(0f, 2.2f) * 235f * stageSpeedBonus * surgeBoostMult
            } else {
                18f
            }
            val scrollSpeedPx = baseAmbientScroll + wattDriveScroll
            worldScroll += scrollSpeedPx * dt

            // Smooth physical drag draft & speed lift kinematics (scaled across bold 65-285 HIIT drag range)
            val activeDragForVisuals = if (liveDynamicDragOn) computeDesiredDrag().toFloat() else liveManualDrag
            val targetDragNorm = ((activeDragForVisuals - 65f) / 185f).coerceIn(0f, 1.25f)
            smoothDragNorm += (targetDragNorm - smoothDragNorm) * min(1f, dt * 4.5f)

            val targetSpeedNorm = if (!gameOver) {
                ((watts / 195f) + (if (surgeSec > 0f) 0.45f else 0f)).coerceIn(0f, 1f)
            } else {
                0f
            }
            smoothSpeedNorm += (targetSpeedNorm - smoothSpeedNorm) * min(1f, dt * 3.8f)

            val targetFoilLift = (smoothSpeedNorm * 1.25f - smoothDragNorm * 0.25f).coerceIn(0f, 1f)
            skimmerFoilLift += (targetFoilLift - skimmerFoilLift) * min(1f, dt * 3.2f)

            val targetPlasmaHover = (10f + smoothSpeedNorm * 46f - smoothDragNorm * 9f).coerceIn(8f, 58f)
            plasmaHoverHeight += (targetPlasmaHover - plasmaHoverHeight) * min(1f, dt * 3.4f)

            // Craft ride height relative to waterline (+ = sits lower in water, - = lifts higher above water!)
            // Smoothly eased so Scull -> Skimmer -> Plasma evolutions glide gracefully with zero vertical snap!
            val targetRideOffsetY = when (craftStage) {
                CraftStage.SCULL -> -4f + smoothDragNorm * 15f
                CraftStage.SKIMMER -> (5f + smoothDragNorm * 7f) * (1f - skimmerFoilLift) - skimmerFoilLift * 23f
                CraftStage.PLASMA -> -plasmaHoverHeight
            }
            craftRideOffsetY += (targetRideOffsetY - craftRideOffsetY) * min(1f, dt * 4.5f)

            // Smooth horizontal visual lead & pursuer entrance/retreat (eliminates all scene-change jumps!)
            visualLeadMeters += (leadMeters - visualLeadMeters) * min(1f, dt * 2.8f)
            val targetRetreat = if (phase == GamePhase.VICTORY_GLIDE) -360f else 0f
            pursuerRetreatOffset += (targetRetreat - pursuerRetreatOffset) * min(1f, dt * 2.4f)

            // Craft position on screen (spreads widely right as lead grows; chaser stays visible on left!)
            val playerX = computePlayerX()
            val waterLineY = horizonY + viewH * 0.145f

            // Optional Hydro-Hop physics (tap canvas to leap for high Prism diamonds / dodge bolts)
            if (manualHopRequested) {
                manualHopRequested = false
                if (hopY <= 2f && hopCooldown <= 0f && !gameOver) {
                    hopVel = 430f
                    hopCooldown = 0.55f
                    audioEngine.play(AuroraAudioEngine.Sfx.HOP)
                    spawnWake(playerX - 10f, waterLineY + 6f, 24f, Color.parseColor("#FDE68A"))
                    spawnBurst(playerX, waterLineY + 4f, 10, Color.parseColor("#BAE6FD"))
                }
            }
            if (hopY > 0f || hopVel > 0f) {
                hopY += hopVel * dt
                hopVel -= 1180f * dt
                if (hopY <= 0f) {
                    hopY = 0f
                    hopVel = 0f
                    audioEngine.play(AuroraAudioEngine.Sfx.LAND_SPLASH)
                    spawnWake(playerX, waterLineY + 6f, 34f, Color.parseColor("#E0F2FE"))
                    spawnBurst(playerX, waterLineY + 4f, 12, Color.parseColor("#E0F2FE"))
                }
            }
            craftBob = sin(animTime * (2.6f + stageSpeedBonus)) * (if (craftStage == CraftStage.PLASMA) 5.5f else 3.0f)
            craftPitch = if (hopY > 1f) {
                (-hopVel * 0.032f).coerceIn(-14f, 12f)
            } else {
                val speedPitch = when (craftStage) {
                    CraftStage.SCULL -> if (activelyStrokingDrive) -3.2f else 0.8f
                    CraftStage.SKIMMER -> -1.5f - skimmerFoilLift * 3.8f
                    CraftStage.PLASMA -> -1.0f - smoothSpeedNorm * 3.5f
                }
                speedPitch + sin(animTime * 2.1f) * 0.9f
            }
            val playerY = waterLineY + craftRideOffsetY - hopY + craftBob

            // Emit oar-blade splashes, wakes, hydro spray & plasma rings
            val bladeLocalX = 58f - smoothHandlePos * 124f
            val bladeSubmergedNow = craftStage == CraftStage.SCULL && oarBladeDepth > 0.55f && hopY < 6f
            if (bladeSubmergedNow && !wasBladeSubmerged) {
                // Crisp catch entry splash right where blade drops into the lake!
                val splashX = playerX + bladeLocalX
                audioEngine.play(AuroraAudioEngine.Sfx.OAR_CATCH)
                spawnWake(splashX, waterLineY + 12f, 14f, Color.parseColor("#FEF08A"))
                for (k in 0 until 6) {
                    spawnSpark(
                        splashX, waterLineY + 8f,
                        -45f + Random.nextFloat() * 70f, -55f - Random.nextFloat() * 55f,
                        2.6f + Random.nextFloat() * 2f, 0.38f, Color.parseColor("#E0F2FE")
                    )
                }
            } else if (!bladeSubmergedNow && wasBladeSubmerged) {
                // Crisp finish extraction splash as blade lifts out of the water!
                val splashX = playerX + bladeLocalX
                audioEngine.play(AuroraAudioEngine.Sfx.OAR_FINISH)
                spawnWake(splashX, waterLineY + 12f, 18f, Color.parseColor("#FDE68A"))
                for (k in 0 until 7) {
                    spawnSpark(
                        splashX, waterLineY + 8f,
                        -90f - Random.nextFloat() * 60f, -65f - Random.nextFloat() * 60f,
                        2.8f + Random.nextFloat() * 2f, 0.42f, Color.parseColor("#FEF08A")
                    )
                }
            }
            wasBladeSubmerged = bladeSubmergedNow

            if (hopY < 8f && oarDipCooldown <= 0f && (activePull || runActive || bladeSubmergedNow)) {
                when (craftStage) {
                    CraftStage.SCULL -> {
                        if (bladeSubmergedNow) {
                            val splashX = playerX + bladeLocalX
                            spawnWake(splashX, waterLineY + 12f, 12f, Color.parseColor("#FDE68A"))
                            spawnSpark(
                                splashX, waterLineY + 10f,
                                -80f - Random.nextFloat() * 60f, -35f - Random.nextFloat() * 40f,
                                2.4f, 0.32f, Color.parseColor("#E0F2FE")
                            )
                            oarDipCooldown = 0.11f
                        }
                    }
                    CraftStage.SKIMMER -> {
                        spawnWake(playerX - 44f, waterLineY + 7f, 20f, Color.parseColor("#38BDF8"))
                        spawnSpark(
                            playerX - 52f, waterLineY + 2f,
                            -120f - Random.nextFloat() * 90f, -35f - Random.nextFloat() * 55f,
                            3.5f, 0.45f, Color.parseColor("#67E8F9")
                        )
                        oarDipCooldown = if (activelyStrokingDrive) 0.08f else 0.16f
                    }
                    CraftStage.PLASMA -> {
                        spawnWake(playerX - 36f, waterLineY + 10f, 26f, if (surgeSec > 0f) Color.parseColor("#FDE047") else Color.parseColor("#A78BFA"))
                        spawnSpark(
                            playerX - 66f, playerY + 4f,
                            -220f - Random.nextFloat() * 140f, -20f + Random.nextFloat() * 40f,
                            4.5f, 0.38f, if (surgeSec > 0f) Color.parseColor("#FDE047") else Color.parseColor("#38BDF8")
                        )
                        oarDipCooldown = if (activelyStrokingDrive) 0.06f else 0.11f
                    }
                }
            }

            if (runActive && !gameOver) {
                // Real-feeling distance accrual (use live speed or proportional fallback)
                val effectiveMps = if (liveSpeedMps > 0.3f) {
                    liveSpeedMps * (if (surgeSec > 0f) 1.35f else 1.0f)
                } else if (watts >= 15f) {
                    (watts / 42f).coerceIn(0.8f, 5.8f) * (if (surgeSec > 0f) 1.35f else 1.0f)
                } else {
                    0f
                }
                runDistanceM += effectiveMps * dt

                // Smooth biome crossfade driven by current Level
                val targetBiomePos = (level - 1).toFloat()
                currentBiomePos += (targetBiomePos - currentBiomePos) * min(1f, dt * 1.1f)

                // Rhythm Combo / Flow system
                if (watts >= difficulty.baseWatts * 0.62f || liveSpm >= 16) {
                    steadyRowSec += dt
                    val gainRate = 6.5f + ((watts - difficulty.baseWatts * 0.6f) / 30f).coerceIn(0f, 8f)
                    flowEnergy = (flowEnergy + gainRate * dt).coerceAtMost(100f)
                } else if (phase != GamePhase.VICTORY_GLIDE) {
                    steadyRowSec = max(0f, steadyRowSec - dt * 1.5f)
                    flowEnergy = max(0f, flowEnergy - dt * 9.5f)
                }
                val newFlow = when {
                    flowEnergy >= 88f -> 5
                    flowEnergy >= 64f -> 4
                    flowEnergy >= 40f -> 3
                    flowEnergy >= 18f -> 2
                    else -> 1
                }
                if (newFlow > flowMultiplier) {
                    flowPulse = 1f
                    spawnCallout("${newFlow}× FLOW!", playerX + 20f, playerY - 52f, Color.parseColor("#5EEAD4"))
                }
                flowMultiplier = newFlow
                if (flowMultiplier > maxFlowReached) maxFlowReached = flowMultiplier
                flowPulse = max(0f, flowPulse - dt * 2.4f)

                // Rolling watt baseline & power-stroke auto-fire detection
                rollingWatts += (watts - rollingWatts) * min(1f, dt * 0.55f)
                val powerStrokeSurge = (watts - prevWatts > 22f && watts >= rollingWatts + 18f && watts >= difficulty.baseWatts * 0.9f)
                val strongPowerPull = (watts >= difficulty.baseWatts + 28f && liveIsDriving)
                prevWatts = watts

                if (heldPowerUp != PowerUp.NONE && phase != GamePhase.VICTORY_GLIDE &&
                    (manualFireRequested || ((powerStrokeSurge || strongPowerPull) && surgeCooldown <= 0f))
                ) {
                    manualFireRequested = false
                    fireHeldPowerUp(playerX, playerY)
                    surgeCooldown = 1.6f
                } else if (manualFireRequested) {
                    manualFireRequested = false
                }

                if (surgeSec > 0f) {
                    surgeSec = max(0f, surgeSec - dt)
                }
                if (pursuerKnockback > 0f) {
                    pursuerKnockback = max(0f, pursuerKnockback - dt * 18f)
                }

                // Base distance score ticks continuously
                val basePointsPerSec = (14f + (watts / 10f).coerceAtMost(35f)) * flowMultiplier
                scoreFloat += basePointsPerSec * dt

                val pursuerX = computePursuerX(playerX)

                // HIIT Phase Machine: STAGE_CRUISE -> BOSS_BATTLE -> VICTORY_GLIDE -> Next Level!
                when (phase) {
                    GamePhase.STAGE_CRUISE -> {
                        stageDistanceM += effectiveMps * dt

                        // Periodic mini-surges during Stage Cruise
                        pursuerSurgeTimer -= dt
                        if (pursuerSurgeTimer <= 0f) {
                            pursuerSurgeActiveSec = 3.5f
                            pursuerSurgeTimer = (13.0f - level * 0.6f).coerceAtLeast(7.0f)
                            audioEngine.play(AuroraAudioEngine.Sfx.WARNING_SURGE)
                            showBanner("⚠ PURSUER SURGE! HOLD YOUR LEAD!", true)
                        }
                        if (pursuerSurgeActiveSec > 0f) {
                            pursuerSurgeActiveSec = max(0f, pursuerSurgeActiveSec - dt)
                        }

                        // Aerobic cruise pace ramps steadily with Level
                        val levelRampWatts = (level - 1) * 16f
                        val surgeThreatWatts = if (pursuerSurgeActiveSec > 0f) difficulty.surgeBoost else 0f
                        val targetWatts = difficulty.baseWatts + levelRampWatts + surgeThreatWatts
                        val effectivePlayerWatts = watts + (if (surgeSec > 0f) 95f else 0f) + (flowMultiplier - 1) * 5f
                        val wattDelta = effectivePlayerWatts - targetWatts
                        leadMeters = (leadMeters + (wattDelta / 22f) * dt + pursuerKnockback * dt * 0.4f).coerceIn(0f, 65f)

                        // Stage 2+ regular pursuers fire occasional bolts
                        if (craftStage != CraftStage.SCULL && leadMeters < 42f) {
                            pursuerBoltCooldown -= dt
                            if (pursuerBoltCooldown <= 0f) {
                                pursuerBoltCooldown = (6.4f - level * 0.3f).coerceAtLeast(3.2f)
                                spawnEnemyBolt(pursuerX + 34f, waterLineY - 12f)
                            }
                        }

                        // Trigger Stage Boss Showdown! (No sudden lead snap — Boss glides in smoothly!)
                        if (stageDistanceM >= stageCruiseTargetM) {
                            phase = GamePhase.BOSS_BATTLE
                            bossHp = 100f
                            bossAttackTimer = 3.8f
                            pursuerSurgeActiveSec = 0f
                            pursuerRetreatOffset = -280f // Boss glides dramatically in from left edge!
                            screenShake = 0.45f
                            audioEngine.play(AuroraAudioEngine.Sfx.BOSS_ENTER)
                            spawnCallout("☠ BOSS INCOMING!", viewW * 0.5f, horizonY - 26f, Color.parseColor("#FB7185"))
                            showBanner("☠ LEVEL $level BOSS: ${currentBossName()} — DIG IN TO BREAK ITS SHIELD!", true)
                        }
                    }

                    GamePhase.BOSS_BATTLE -> {
                        // HIIT high-intensity Boss interval — target watts escalate relentlessly every Level!
                        val bossTargetWatts = difficulty.baseWatts + 18f + (level - 1) * 22f
                        val effectivePlayerWatts = watts + (if (surgeSec > 0f) 100f else 0f) + (flowMultiplier - 1) * 6f
                        val wattDelta = effectivePlayerWatts - bossTargetWatts
                        val maxBossLead = 54f
                        val rawLead = (leadMeters + (wattDelta / 24f) * dt + pursuerKnockback * dt * 0.38f).coerceIn(0f, 65f)
                        leadMeters = if (rawLead > maxBossLead) {
                            max(maxBossLead, rawLead - 6f * dt) // Smoothly tighten excess lead without teleporting
                        } else {
                            rawLead
                        }

                        // Rowing above Boss threshold steadily drains Boss HP (tougher on higher levels!)
                        val bossToughness = 1f + (level - 1) * 0.16f
                        val powerThreshold = bossTargetWatts - 16f
                        if (effectivePlayerWatts > powerThreshold) {
                            val drainRate = (2.4f + ((effectivePlayerWatts - powerThreshold) / 16f).coerceAtMost(7.5f)) *
                                (if (surgeSec > 0f) 1.75f else 1f) / bossToughness
                            bossHp = max(0f, bossHp - drainRate * dt)
                        }

                        // Boss signature attacks (Wake Wave / Cryo-Bolts / Twin Plasma Volley)
                        bossAttackTimer -= dt
                        if (bossAttackTimer <= 0f) {
                            bossAttackTimer = (5.0f - (level - 1) * 0.35f).coerceAtLeast(2.3f)
                            when ((level - 1) % 3) {
                                0 -> {
                                    // Iron Dreadnought rolling crimson-gold Wake Wave!
                                    audioEngine.play(AuroraAudioEngine.Sfx.WAVE_ATTACK)
                                    spawnEnemyBolt(pursuerX + 54f, waterLineY - 6f, Color.parseColor("#F59E0B"), 340f + level * 22f)
                                }
                                1 -> {
                                    // Glacier Carrier Cryo-Bolt!
                                    audioEngine.play(AuroraAudioEngine.Sfx.ARC_BOLT)
                                    spawnEnemyBolt(pursuerX + 56f, waterLineY - 14f, Color.parseColor("#38BDF8"), 380f + level * 24f)
                                }
                                else -> {
                                    // Eclipse Mothership double plasma volley!
                                    audioEngine.play(AuroraAudioEngine.Sfx.ARC_BOLT)
                                    spawnEnemyBolt(pursuerX + 58f, waterLineY - 16f, Color.parseColor("#F43F5E"), 400f + level * 24f)
                                    spawnEnemyBolt(pursuerX + 24f, waterLineY - 58f, Color.parseColor("#FB7185"), 360f + level * 22f)
                                }
                            }
                        }

                        // BOSS DEFEATED -> Enter 12-Second HIIT Active Recovery Glide & Level Up!
                        if (bossHp <= 0f) {
                            onBossDefeated(playerX, playerY, pursuerX, waterLineY)
                        }
                    }

                    GamePhase.VICTORY_GLIDE -> {
                        // 12-second light-drag HIIT active recovery breather (smooth lead easing, zero jump!)
                        victoryGlideSec -= dt
                        val targetRecoveryLead = if (victoryGlideSec > 2.5f) 50f else 42f
                        leadMeters += (targetRecoveryLead - leadMeters) * min(1f, dt * 1.4f)
                        if (victoryGlideSec <= 0f) {
                            victoryGlideSec = 0f
                            phase = GamePhase.STAGE_CRUISE
                            stageDistanceM = 0f
                            pursuerSurgeTimer = 9.5f
                            val nextBiome = biomes[(level - 1) % biomes.size].name.uppercase()
                            showBanner("✦ LEVEL $level: $nextBiome  •  STAGE BEGINS!", false)
                        }
                    }
                }

                // Spawn glowing floating diamond pickups (also during Boss for tactical power-ups!)
                diamondSpawnTimer -= dt
                if (diamondSpawnTimer <= 0f) {
                    spawnDiamond()
                    diamondSpawnTimer = when (phase) {
                        GamePhase.BOSS_BATTLE -> 1.85f + Random.nextFloat() * 0.7f
                        GamePhase.VICTORY_GLIDE -> 1.45f + Random.nextFloat() * 0.5f
                        GamePhase.STAGE_CRUISE -> (2.05f - min(0.75f, level * 0.08f)) + Random.nextFloat() * 0.85f
                    }
                }

                // Update diamonds & magnet/collection
                val magnetActive = surgeSec > 0f || flowMultiplier >= 4 || phase == GamePhase.VICTORY_GLIDE
                for (d in diamonds) {
                    if (!d.active) continue
                    d.x -= scrollSpeedPx * 0.92f * dt
                    d.phase += dt * 3.4f
                    val dy = waterLineY - d.yOffset + sin(d.phase) * 7f
                    if (magnetActive && d.x < playerX + 180f && d.x > playerX - 60f) {
                        d.x += (playerX - d.x) * min(1f, dt * 8f)
                        d.yOffset += ((waterLineY - playerY) - d.yOffset) * min(1f, dt * 7f)
                    }
                    val dist = hypot(d.x - playerX, dy - playerY)
                    if (dist < 56f) {
                        d.active = false
                        onCollectDiamond(d.isPrism, d.x, dy)
                    } else if (d.x < -80f) {
                        d.active = false
                    }
                }

                // Update projectiles (both player Arc Barrage & enemy/boss attacks)
                for (b in bolts) {
                    if (!b.active) continue
                    b.x += b.vx * dt
                    b.y += b.vy * dt
                    if (b.fromPlayer) {
                        if (abs(b.x - pursuerX) < 62f) {
                            b.active = false
                            pursuerHits++
                            leadMeters = (leadMeters + 6.5f).coerceAtMost(65f)
                            pursuerKnockback = 10f
                            val pts = 160 * flowMultiplier
                            scoreFloat += pts
                            screenShake = 0.28f
                            if (phase == GamePhase.BOSS_BATTLE) {
                                bossHp = max(0f, bossHp - (11f / (1f + (level - 1) * 0.12f)))
                                bossHitFlash = 1f
                                audioEngine.play(AuroraAudioEngine.Sfx.BOSS_HIT)
                                spawnCallout("BOSS HIT! +$pts", b.x + 28f, b.y - 30f, Color.parseColor("#FDE047"))
                                if (bossHp <= 0f) {
                                    onBossDefeated(playerX, playerY, pursuerX, waterLineY)
                                }
                            } else {
                                audioEngine.play(AuroraAudioEngine.Sfx.PURSUER_HIT)
                                spawnCallout("HIT! +$pts", b.x + 20f, b.y - 26f, Color.parseColor("#C4B5FD"))
                            }
                            spawnBurst(b.x, b.y, 18, b.color)
                        }
                    } else {
                        // Enemy/Boss bolt or Wake Wave moving right toward player
                        if (hypot(b.x - playerX, b.y - playerY) < 42f) {
                            b.active = false
                            if (shieldActive) {
                                shieldActive = false
                                leadMeters = (leadMeters + 10f).coerceAtMost(65f)
                                val pts = 200 * flowMultiplier
                                scoreFloat += pts
                                audioEngine.play(AuroraAudioEngine.Sfx.SHIELD_BLOCK)
                                spawnBurst(playerX, playerY, 22, Color.parseColor("#34D399"))
                                spawnCallout("SHIELD BLOCK! +$pts", playerX, playerY - 46f, Color.parseColor("#34D399"))
                                showBanner("🛡 AURORA SHIELD DEFLECTED ATTACK!", false)
                            } else if (surgeSec <= 0f && phase != GamePhase.VICTORY_GLIDE) {
                                leadMeters = max(2f, leadMeters - 6.5f)
                                flowEnergy = max(0f, flowEnergy - 22f)
                                damageFlash = 0.85f
                                screenShake = 0.45f
                                audioEngine.play(AuroraAudioEngine.Sfx.DAMAGE)
                                spawnBurst(playerX, playerY, 16, Color.parseColor("#FB7185"))
                                spawnCallout("TAP TO HOP!", playerX, playerY - 44f, Color.parseColor("#FB7185"))
                            }
                        }
                    }
                    if (b.x < -100f || b.x > viewW + 120f) b.active = false
                }

                // Captured check -> triggers Continue / Quit overlay!
                if (phase != GamePhase.VICTORY_GLIDE && leadMeters <= 0.2f) {
                    if (shieldActive) {
                        shieldActive = false
                        leadMeters = 24f
                        pursuerKnockback = 18f
                        screenShake = 0.5f
                        audioEngine.play(AuroraAudioEngine.Sfx.SHIELD_BLOCK)
                        spawnBurst(playerX, playerY, 28, Color.parseColor("#34D399"))
                        showBanner("🛡 AURORA SHIELD REPELLED PURSUERS!", false)
                    } else {
                        gameOver = true
                        gameOverTimer = 0f
                        screenShake = 0.7f
                        damageFlash = 1f
                        audioEngine.play(AuroraAudioEngine.Sfx.GAME_OVER)
                        showBanner("CAUGHT! CHOOSE CONTINUE OR QUIT", true)
                    }
                }
            }

            // Feed live gameplay state into distinct Stage / Boss / Victory 432 Hz soundtrack engine
            audioEngine.musicMode = when {
                gameOver -> AuroraAudioEngine.MusicMode.PAUSED_CAUGHT
                phase == GamePhase.BOSS_BATTLE -> AuroraAudioEngine.MusicMode.BOSS_BATTLE
                phase == GamePhase.VICTORY_GLIDE -> AuroraAudioEngine.MusicMode.VICTORY_GLIDE
                else -> AuroraAudioEngine.MusicMode.STAGE_TRANQUIL
            }
            audioEngine.biomeIndex = (level - 1) % biomes.size
            audioEngine.levelNumber = level
            audioEngine.flowMultiplier = flowMultiplier
            audioEngine.rowingIntensity = (watts / 220f).coerceIn(0f, 1f)
            audioEngine.threatProximity = if (runActive && !gameOver && phase == GamePhase.STAGE_CRUISE) {
                (1f - (leadMeters / 40f)).coerceIn(0f, 1f)
            } else {
                0f
            }
            audioEngine.surgeWarning = pursuerSurgeActiveSec > 0f || (leadMeters < 11f && runActive && !gameOver)

            // Animate ambient bokeh fireflies & birds
            for (orb in bokehOrbs) {
                orb.x -= (orb.speed + scrollSpeedPx * 0.16f) * dt
                if (orb.x < -60f) orb.x = viewW + 60f + Random.nextFloat() * 140f
            }
            for (bird in birds) {
                bird.x += bird.speed * dt
                if (bird.x > viewW + 80f) bird.x = -80f - Random.nextFloat() * 200f
            }

            // Update wakes, sparks, and floating callouts
            for (w in wakes) {
                if (!w.active) continue
                w.life += dt
                w.x -= scrollSpeedPx * 0.85f * dt
                w.rx += 54f * dt
                if (w.life >= w.maxLife) w.active = false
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
        }

        private fun onBossDefeated(playerX: Float, playerY: Float, pursuerX: Float, waterLineY: Float) {
            val defeatedName = currentBossName()
            bossesDefeated++
            val bonus = 1000 * flowMultiplier * level
            scoreFloat += bonus
            level++
            phase = GamePhase.VICTORY_GLIDE
            victoryGlideSec = 12.0f
            stageDistanceM = 0f
            bossHp = 100f
            evolutionFlash = 1.0f
            evolutionRingRadius = 26f
            screenShake = 0.75f
            for (b in bolts) {
                if (!b.fromPlayer) b.active = false
            }

            val nextCraft = craftStageForLevel(level)
            val evolvedNow = nextCraft != craftStage
            craftStage = nextCraft

            audioEngine.play(AuroraAudioEngine.Sfx.BOSS_DEFEATED)
            spawnBurst(pursuerX, waterLineY - 24f, 44, Color.parseColor("#FDE047"))
            spawnBurst(pursuerX, waterLineY - 24f, 28, Color.parseColor("#FB7185"))
            spawnBurst(playerX, playerY, 28, Color.parseColor("#67E8F9"))

            if (evolvedNow) {
                audioEngine.play(AuroraAudioEngine.Sfx.EVOLVE)
                spawnCallout("EVOLVED: ${craftStage.title.uppercase()}!", playerX, playerY - 68f, Color.parseColor("#FDE047"))
                showBanner("✦ $defeatedName DEFEATED (+$bonus)! EVOLVED TO ${craftStage.title.uppercase()} • 12s RECOVERY", false)
            } else {
                spawnCallout("BOSS CLEARED! +$bonus", viewW * 0.5f, horizonY - 34f, Color.parseColor("#67E8F9"))
                showBanner("✦ $defeatedName DEFEATED (+$bonus)! 12s LIGHT-DRAG RECOVERY GLIDE", false)
            }
        }

        private fun computePlayerX(): Float {
            // Player spreads smoothly across the wide display using damped visualLeadMeters (zero teleports!)
            val leadNorm = (visualLeadMeters / 65f).coerceIn(0f, 1f)
            return viewW * (0.35f + leadNorm * 0.32f) + strokeSurgeX
        }

        private fun computePursuerX(playerX: Float): Float {
            // Chaser stays smoothly visible on left, gliding cleanly off/on screen during Victory Glide transitions
            val leadNorm = (visualLeadMeters / 65f).coerceIn(0f, 1f)
            val farLeftX = viewW * 0.105f
            val caughtX = (playerX - 86f).coerceAtLeast(farLeftX + 18f)
            return caughtX - leadNorm * (caughtX - farLeftX) + pursuerRetreatOffset
        }

        private fun onCollectDiamond(isPrism: Boolean, x: Float, y: Float) {
            diamondsCollected++
            val basePts = if (isPrism) 180 else 75
            val pts = basePts * flowMultiplier
            scoreFloat += pts
            flowEnergy = (flowEnergy + (if (isPrism) 22f else 11f)).coerceAtMost(100f)
            leadMeters = (leadMeters + (if (isPrism) 3.5f else 1.4f)).coerceAtMost(65f)

            val burstCol = if (isPrism) Color.parseColor("#67E8F9") else Color.parseColor("#FDE047")
            audioEngine.play(
                if (isPrism) AuroraAudioEngine.Sfx.PRISM_DIAMOND else AuroraAudioEngine.Sfx.DIAMOND,
                flowMultiplier
            )
            spawnBurst(x, y, if (isPrism) 20 else 12, burstCol)
            spawnCallout("+$pts${if (flowMultiplier > 1) " ×$flowMultiplier" else ""}", x, y - 22f, burstCol)

            if (heldPowerUp == PowerUp.NONE) {
                diamondCharge += if (isPrism) 3 else 1
                if (diamondCharge >= 3) {
                    diamondCharge = 0
                    val roll = arrayOf(
                        PowerUp.LANTERN_FLARE,
                        PowerUp.TIDAL_SURGE,
                        PowerUp.AURORA_SHIELD,
                        PowerUp.ARC_BARRAGE
                    )
                    heldPowerUp = roll[Random.nextInt(roll.size)]
                    audioEngine.play(AuroraAudioEngine.Sfx.POWERUP_READY)
                    showBanner("${heldPowerUp.icon} ${heldPowerUp.label} READY — PULL HARD OR TAP!", false)
                }
            }
        }

        private fun fireHeldPowerUp(playerX: Float, playerY: Float) {
            val item = heldPowerUp
            heldPowerUp = PowerUp.NONE
            when (item) {
                PowerUp.LANTERN_FLARE -> {
                    flareWaveRadius = 20f
                    flareWaveAlpha = 1f
                    leadMeters = (leadMeters + 16f).coerceAtMost(65f)
                    pursuerKnockback = 24f
                    pursuerHits++
                    val pts = 320 * flowMultiplier
                    scoreFloat += pts
                    screenShake = 0.45f
                    audioEngine.play(AuroraAudioEngine.Sfx.FLARE)
                    spawnBurst(playerX, playerY, 34, Color.parseColor("#FDE047"))
                    if (phase == GamePhase.BOSS_BATTLE) {
                        val dmg = 28f / (1f + (level - 1) * 0.14f)
                        bossHp = max(0f, bossHp - dmg)
                        bossHitFlash = 1f
                        audioEngine.play(AuroraAudioEngine.Sfx.BOSS_HIT)
                        spawnCallout("☀ BOSS BLAST! +$pts", playerX, playerY - 54f, Color.parseColor("#FDE047"))
                        showBanner("☀ LANTERN FLARE SHATTERED BOSS SHIELD! +$pts", false)
                        if (bossHp <= 0f) {
                            onBossDefeated(playerX, playerY, computePursuerX(playerX), horizonY + viewH * 0.145f)
                        }
                    } else {
                        spawnCallout("☀ FLARE! +$pts", playerX, playerY - 54f, Color.parseColor("#FDE047"))
                        showBanner("☀ LANTERN FLARE BLASTED PURSUERS BACK! +$pts", false)
                    }
                }
                PowerUp.TIDAL_SURGE -> {
                    surgeSec = 4.6f
                    leadMeters = (leadMeters + 10f).coerceAtMost(65f)
                    val pts = 220 * flowMultiplier
                    scoreFloat += pts
                    audioEngine.play(AuroraAudioEngine.Sfx.SURGE)
                    spawnBurst(playerX, playerY, 26, Color.parseColor("#5EEAD4"))
                    spawnCallout("⚡ TIDAL SURGE!", playerX, playerY - 54f, Color.parseColor("#5EEAD4"))
                    showBanner("⚡ TIDAL SURGE OVERDRIVE + DIAMOND MAGNET!", false)
                }
                PowerUp.AURORA_SHIELD -> {
                    shieldActive = true
                    val pts = 180 * flowMultiplier
                    scoreFloat += pts
                    audioEngine.play(AuroraAudioEngine.Sfx.SHIELD_UP)
                    spawnBurst(playerX, playerY, 22, Color.parseColor("#34D399"))
                    spawnCallout("🛡 SHIELD UP!", playerX, playerY - 54f, Color.parseColor("#34D399"))
                    showBanner("🛡 AURORA SHIELD ACTIVE!", false)
                }
                PowerUp.ARC_BARRAGE -> {
                    audioEngine.play(AuroraAudioEngine.Sfx.ARC_BOLT)
                    for (i in 0 until 3) {
                        spawnPlayerBolt(playerX - 24f - i * 18f, playerY - 10f + (i - 1) * 14f)
                    }
                    showBanner("🚀 ARC BARRAGE LAUNCHED!", false)
                }
                PowerUp.NONE -> {}
            }
        }

        private fun spawnDiamond() {
            val slot = diamonds.firstOrNull { !it.active } ?: return
            val isPrism = Random.nextFloat() < 0.28f
            slot.active = true
            slot.x = viewW + 60f
            slot.isPrism = isPrism
            slot.yOffset = if (isPrism) {
                72f + Random.nextFloat() * 34f // High golden prism for tap-hop or magnet
            } else {
                12f + Random.nextFloat() * 24f // Water-level hands-free diamond
            }
            slot.phase = Random.nextFloat() * 6.28f
        }

        private fun spawnPlayerBolt(x: Float, y: Float) {
            val slot = bolts.firstOrNull { !it.active } ?: return
            slot.active = true
            slot.fromPlayer = true
            slot.x = x
            slot.y = y
            slot.vx = -640f
            slot.vy = 0f
            slot.color = Color.parseColor("#C4B5FD")
        }

        private fun spawnEnemyBolt(
            x: Float,
            y: Float,
            color: Int = Color.parseColor("#FB7185"),
            speed: Float = 360f + level * 20f
        ) {
            val slot = bolts.firstOrNull { !it.active } ?: return
            slot.active = true
            slot.fromPlayer = false
            slot.x = x
            slot.y = y
            slot.vx = speed
            slot.vy = 0f
            slot.color = color
        }

        private fun spawnWake(x: Float, y: Float, startRx: Float, color: Int) {
            val slot = wakes.firstOrNull { !it.active } ?: return
            slot.active = true
            slot.x = x
            slot.y = y
            slot.rx = startRx
            slot.life = 0f
            slot.maxLife = 0.95f
            slot.color = color
        }

        private fun spawnSpark(x: Float, y: Float, vx: Float, vy: Float, size: Float, maxLife: Float, color: Int) {
            val slot = sparks.firstOrNull { !it.active } ?: return
            slot.active = true
            slot.x = x
            slot.y = y
            slot.vx = vx
            slot.vy = vy
            slot.size = size
            slot.life = 0f
            slot.maxLife = maxLife
            slot.color = color
        }

        private fun spawnBurst(x: Float, y: Float, count: Int, color: Int) {
            for (i in 0 until count) {
                val ang = Random.nextFloat() * 6.283f
                val spd = 65f + Random.nextFloat() * 210f
                spawnSpark(x, y, cos(ang) * spd, sin(ang) * spd - 35f, 3f + Random.nextFloat() * 3.5f, 0.55f + Random.nextFloat() * 0.4f, color)
            }
        }

        private fun spawnCallout(text: String, x: Float, y: Float, color: Int) {
            val slot = callouts.firstOrNull { !it.active } ?: return
            slot.active = true
            slot.text = text
            slot.x = x
            slot.y = y
            slot.life = 0f
            slot.color = color
        }

        private fun updateInterpolatedPalette() {
            val idxA = currentBiomePos.toInt() % biomes.size
            val idxB = (idxA + 1) % biomes.size
            val t = (currentBiomePos - currentBiomePos.toInt()).coerceIn(0f, 1f)
            val a = biomes[idxA]
            val b = biomes[idxB]
            cSkyTop = lerpColor(a.skyTop, b.skyTop, t)
            cSkyMid = lerpColor(a.skyMid, b.skyMid, t)
            cSkyLow = lerpColor(a.skyLow, b.skyLow, t)
            cSkyHorizon = lerpColor(a.skyHorizon, b.skyHorizon, t)
            cMtnFarLit = lerpColor(a.mountainFarLit, b.mountainFarLit, t)
            cMtnFarDark = lerpColor(a.mountainFarDark, b.mountainFarDark, t)
            cSnowCapAlpha = a.snowCapAlpha + (b.snowCapAlpha - a.snowCapAlpha) * t
            cMtnMid = lerpColor(a.mountainMid, b.mountainMid, t)
            cShore = lerpColor(a.shoreSilhouette, b.shoreSilhouette, t)
            cWaterTop = lerpColor(a.waterTop, b.waterTop, t)
            cWaterBot = lerpColor(a.waterBottom, b.waterBottom, t)
            cAurora1 = lerpColor(a.auroraPrimary, b.auroraPrimary, t)
            cAurora2 = lerpColor(a.auroraSecondary, b.auroraSecondary, t)
            cAuroraAlpha = a.auroraAlpha + (b.auroraAlpha - a.auroraAlpha) * t
            cBokeh = lerpColor(a.bokehColor, b.bokehColor, t)
            cMoon = lerpColor(a.moonColor, b.moonColor, t)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (viewW <= 1f || viewH <= 1f) return
            updateInterpolatedPalette()

            canvas.save()
            if (screenShake > 0.01f) {
                val mag = screenShake * 11f
                canvas.translate(
                    sin(animTime * 57f) * mag,
                    cos(animTime * 49f) * mag * 0.6f
                )
            }

            // 1. Rich twilight / aurora sky gradient
            skyColors[0] = cSkyTop
            skyColors[1] = cSkyMid
            skyColors[2] = cSkyLow
            skyColors[3] = cSkyHorizon
            fillPaint.shader = LinearGradient(0f, 0f, 0f, horizonY, skyColors, skyStops, Shader.TileMode.CLAMP)
            fillPaint.alpha = 255
            canvas.drawRect(0f, 0f, viewW, horizonY + 2f, fillPaint)
            fillPaint.shader = null

            // 2. Twinkling Starfield & Aurora Borealis Curtains
            drawStars(canvas)
            drawAuroraCurtains(canvas, isReflection = false)

            // 3. Full Moon + Halo + Bird Flock
            val moonX = viewW * 0.80f
            val moonY = horizonY * 0.36f
            val moonR = min(viewW, viewH) * 0.075f
            drawMoon(canvas, moonX, moonY, moonR)
            drawBirds(canvas)

            // 4. Layered Atmospheric Skyline (Far Faceted Mountains -> Mid Hills -> Pine Forest & Landmarks)
            drawSkylineLayers(canvas, isReflection = false)

            // 5. MIRROR WATER SURFACE + LIVE SKYLINE REFLECTION
            drawWaterBaseAndReflection(canvas, moonX, moonY, moonR)

            // 6. Gameplay Entities (Wakes, Diamonds, Pursuers, Player Craft, Bolts, Shockwaves)
            val playerX = computePlayerX()
            val waterLineY = horizonY + viewH * 0.145f
            val playerY = waterLineY + craftRideOffsetY - hopY + craftBob
            val pursuerX = computePursuerX(playerX)

            drawWakeRipples(canvas)
            drawDiamonds(canvas, waterLineY)
            drawPursuers(canvas, pursuerX, waterLineY)
            drawPlayerCraftAndReflection(canvas, playerX, playerY, waterLineY)
            drawProjectiles(canvas)
            drawShockwaves(canvas, playerX, playerY)
            drawSparks(canvas)

            // 7. Drifting Warm Bokeh Fireflies & Fast Foreground Reeds
            drawBokehOrbs(canvas)
            drawForegroundReeds(canvas)

            // 8. Elegant Harbor-Lights-Inspired Stage Milestone Track & Polar Flow Ring
            drawTopMilestoneTrack(canvas)
            drawFlowRingIndicator(canvas)
            drawCallouts(canvas)

            // Danger / Evolution full-screen edge glow
            if (damageFlash > 0.02f || (leadMeters < 11f && runActive && !gameOver)) {
                val dangerA = max(damageFlash * 0.42f, if (leadMeters < 11f) (0.14f + 0.10f * sin(animTime * 8f)) else 0f)
                fillPaint.color = Color.argb((dangerA * 255).toInt().coerceIn(0, 140), 225, 29, 72)
                canvas.drawRect(0f, 0f, viewW, viewH, fillPaint)
            }
            if (evolutionFlash > 0.02f) {
                fillPaint.color = Color.argb((evolutionFlash * 115f).toInt().coerceIn(0, 150), 254, 240, 138)
                canvas.drawRect(0f, 0f, viewW, viewH, fillPaint)
            }

            canvas.restore()
        }

        private fun drawStars(canvas: Canvas) {
            for (s in stars) {
                val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin(animTime * 1.9f + s.phase))
                fillPaint.color = Color.argb((twinkle * 185f).toInt(), 240, 249, 255)
                canvas.drawCircle(s.xNorm * viewW, s.yNorm * viewH, s.radius, fillPaint)
            }
        }

        private fun drawAuroraCurtains(canvas: Canvas, isReflection: Boolean) {
            if (cAuroraAlpha <= 0.03f) return
            val bandCount = 7
            val maxAlpha = (cAuroraAlpha * (if (isReflection) 0.52f else 1.0f) * (1f + (flowMultiplier - 1) * 0.08f)).coerceAtMost(0.85f)
            for (i in 0 until bandCount) {
                val t = i / bandCount.toFloat()
                val cx = viewW * (0.10f + t * 0.82f) + sin(animTime * (0.45f + i * 0.09f) + i * 1.7f) * viewW * 0.045f
                val bandW = viewW * (0.09f + (i % 3) * 0.035f)
                val topY = horizonY * (0.04f + (i % 2) * 0.09f)
                val botY = horizonY * (0.68f + 0.14f * sin(animTime * 0.6f + i))
                val col = if (i % 2 == 0) cAurora1 else cAurora2
                val aPeak = (maxAlpha * (0.55f + 0.45f * sin(animTime * 0.9f + i * 1.3f)) * 145f).toInt().coerceIn(0, 180)
                auroraColors[0] = Color.argb(0, Color.red(col), Color.green(col), Color.blue(col))
                auroraColors[1] = Color.argb(aPeak, Color.red(col), Color.green(col), Color.blue(col))
                auroraColors[2] = Color.argb(0, Color.red(col), Color.green(col), Color.blue(col))
                fillPaint.shader = LinearGradient(cx, topY, cx, botY, auroraColors, auroraStops, Shader.TileMode.CLAMP)
                tempPath.reset()
                val sway = sin(animTime * 0.8f + i) * 24f
                tempPath.moveTo(cx - bandW * 0.45f + sway, topY)
                tempPath.lineTo(cx + bandW * 0.45f + sway, topY)
                tempPath.lineTo(cx + bandW * 0.65f - sway * 0.5f, botY)
                tempPath.lineTo(cx - bandW * 0.65f - sway * 0.5f, botY)
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)
            }
            fillPaint.shader = null
        }

        private fun drawMoon(canvas: Canvas, mx: Float, my: Float, r: Float) {
            // Soft radial atmospheric glow
            fillPaint.shader = RadialGradient(
                mx, my, r * 3.1f,
                intArrayOf(
                    Color.argb(115, Color.red(cMoon), Color.green(cMoon), Color.blue(cMoon)),
                    Color.argb(35, Color.red(cMoon), Color.green(cMoon), Color.blue(cMoon)),
                    Color.argb(0, Color.red(cMoon), Color.green(cMoon), Color.blue(cMoon))
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(mx, my, r * 3.1f, fillPaint)
            fillPaint.shader = null

            // Moon disc
            fillPaint.color = Color.argb(235, Color.red(cMoon), Color.green(cMoon), Color.blue(cMoon))
            canvas.drawCircle(mx, my, r, fillPaint)

            // Subtle moon craters
            fillPaint.color = Color.argb(28, 30, 58, 95)
            canvas.drawCircle(mx - r * 0.25f, my - r * 0.16f, r * 0.22f, fillPaint)
            canvas.drawCircle(mx + r * 0.28f, my + r * 0.18f, r * 0.15f, fillPaint)
            canvas.drawCircle(mx + r * 0.08f, my - r * 0.34f, r * 0.11f, fillPaint)
        }

        private fun drawBirds(canvas: Canvas) {
            strokePaint.color = Color.argb(165, 15, 23, 42)
            strokePaint.strokeWidth = 2.2f
            for (b in birds) {
                val bx = b.x
                val by = b.yNorm * viewH + sin(animTime * 2.5f + b.phase) * 4f
                val flap = sin(animTime * 6.5f + b.phase) * b.size * 0.45f
                tempPath.reset()
                tempPath.moveTo(bx - b.size, by + flap)
                tempPath.quadTo(bx - b.size * 0.4f, by - b.size * 0.4f, bx, by)
                tempPath.quadTo(bx + b.size * 0.4f, by - b.size * 0.4f, bx + b.size, by + flap)
                canvas.drawPath(tempPath, strokePaint)
            }
        }

        private fun drawSkylineLayers(canvas: Canvas, isReflection: Boolean) {
            // Far faceted alpine mountains (0.07x scroll)
            val farOffset = (worldScroll * 0.07f) % farSpan
            for (peak in farPeaks) {
                var px = peak.x - farOffset
                if (px < -peak.width) px += farSpan
                if (px > viewW + peak.width) continue
                val peakH = viewH * peak.heightFrac
                val peakY = horizonY - peakH
                val halfW = peak.width * 0.5f

                // Left sunlit/moonlit facet
                tempPath.reset()
                tempPath.moveTo(px - halfW, horizonY + 1f)
                tempPath.lineTo(px, peakY)
                tempPath.lineTo(px + halfW * 0.08f, horizonY + 1f)
                tempPath.close()
                fillPaint.color = cMtnFarLit
                canvas.drawPath(tempPath, fillPaint)

                // Right shadow facet
                tempPath.reset()
                tempPath.moveTo(px, peakY)
                tempPath.lineTo(px + halfW, horizonY + 1f)
                tempPath.lineTo(px + halfW * 0.08f, horizonY + 1f)
                tempPath.close()
                fillPaint.color = cMtnFarDark
                canvas.drawPath(tempPath, fillPaint)

                // Crisp snow cap highlight in Polar Sound & Dawn
                if (cSnowCapAlpha > 0.05f) {
                    val capH = peakH * 0.34f
                    val capW = halfW * 0.34f
                    tempPath.reset()
                    tempPath.moveTo(px, peakY)
                    tempPath.lineTo(px - capW, peakY + capH)
                    tempPath.lineTo(px - capW * 0.2f, peakY + capH * 0.82f)
                    tempPath.lineTo(px + capW * 0.12f, peakY + capH * 1.05f)
                    tempPath.lineTo(px + capW * 0.78f, peakY + capH * 0.86f)
                    tempPath.close()
                    fillPaint.color = Color.argb((cSnowCapAlpha * 205f).toInt(), 224, 242, 254)
                    canvas.drawPath(tempPath, fillPaint)
                }
            }

            // Mid-distance hills (0.19x scroll)
            val midOffset = (worldScroll * 0.19f) % midSpan
            fillPaint.color = cMtnMid
            for (hill in midPeaks) {
                var hx = hill.x - midOffset
                if (hx < -hill.width) hx += midSpan
                if (hx > viewW + hill.width) continue
                val hh = viewH * hill.heightFrac
                tempPath.reset()
                tempPath.moveTo(hx - hill.width * 0.6f, horizonY + 2f)
                tempPath.quadTo(hx, horizonY - hh * 1.45f, hx + hill.width * 0.6f, horizonY + 2f)
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)
            }

            // Shoreline pine forest & iconic landmarks (0.44x scroll)
            val shoreOffset = (worldScroll * 0.44f) % shoreSpan
            fillPaint.color = cShore
            canvas.drawRect(0f, horizonY - 12f, viewW, horizonY + 2f, fillPaint)

            // Draw landmarks behind/amidst pines
            for (lm in landmarks) {
                var lx = lm.x - shoreOffset
                if (lx < -180f) lx += shoreSpan
                if (lx > viewW + 180f) continue
                when (lm.type) {
                    0 -> drawLighthouse(canvas, lx, horizonY, isReflection)
                    1 -> drawLakesideCabin(canvas, lx, horizonY)
                    2 -> drawLanternPier(canvas, lx, horizonY)
                }
            }

            // Jagged multi-tier spruce tree silhouettes
            fillPaint.color = cShore
            for (tree in pines) {
                var tx = tree.x - shoreOffset
                if (tx < -40f) tx += shoreSpan
                if (tx > viewW + 40f) continue
                val base = horizonY + 1f
                val top = base - tree.height
                tempPath.reset()
                tempPath.moveTo(tx, top)
                val stepH = tree.height / tree.tiers
                for (t in 1..tree.tiers) {
                    val yTier = top + t * stepH
                    val wTier = tree.width * (0.35f + 0.65f * (t / tree.tiers.toFloat()))
                    tempPath.lineTo(tx + wTier * 0.5f, yTier)
                    if (t < tree.tiers) tempPath.lineTo(tx + wTier * 0.22f, yTier - stepH * 0.25f)
                }
                for (t in tree.tiers downTo 1) {
                    val yTier = top + t * stepH
                    val wTier = tree.width * (0.35f + 0.65f * (t / tree.tiers.toFloat()))
                    if (t < tree.tiers) tempPath.lineTo(tx - wTier * 0.22f, yTier - stepH * 0.25f)
                    tempPath.lineTo(tx - wTier * 0.5f, yTier)
                }
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)
            }
        }

        private fun drawLighthouse(canvas: Canvas, x: Float, baseY: Float, isReflection: Boolean) {
            val h = 104f
            val topY = baseY - h

            // Rotating warm lighthouse beam cone (upper sky only for crisp silhouette)
            if (!isReflection) {
                val beamAngle = sin(animTime * 0.75f) * 0.45f
                val beamLen = 260f
                val bx = x + cos(beamAngle) * beamLen
                val by = (topY + 14f) + sin(beamAngle) * beamLen * 0.35f
                fillPaint.shader = LinearGradient(
                    x, topY + 14f, bx, by,
                    Color.argb(82, 254, 240, 138),
                    Color.argb(0, 254, 240, 138),
                    Shader.TileMode.CLAMP
                )
                tempPath.reset()
                tempPath.moveTo(x, topY + 10f)
                tempPath.lineTo(bx, by - 36f)
                tempPath.lineTo(bx, by + 36f)
                tempPath.lineTo(x, topY + 18f)
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)
                fillPaint.shader = null
            }

            // Tapered tower silhouette
            tempPath.reset()
            tempPath.moveTo(x - 16f, baseY)
            tempPath.lineTo(x - 10f, topY + 22f)
            tempPath.lineTo(x + 10f, topY + 22f)
            tempPath.lineTo(x + 16f, baseY)
            tempPath.close()
            fillPaint.color = cShore
            canvas.drawPath(tempPath, fillPaint)

            // Subtle warm horizontal stripes on tower
            fillPaint.color = Color.argb(45, 253, 224, 71)
            canvas.drawRect(x - 12f, topY + 36f, x + 12f, topY + 46f, fillPaint)
            canvas.drawRect(x - 14f, topY + 60f, x + 14f, topY + 70f, fillPaint)

            // Lantern room + cupola dome
            fillPaint.color = Color.parseColor("#FEF08A")
            canvas.drawRect(x - 8f, topY + 8f, x + 8f, topY + 22f, fillPaint)
            fillPaint.color = cShore
            tempPath.reset()
            tempPath.moveTo(x - 11f, topY + 8f)
            tempPath.lineTo(x, topY - 4f)
            tempPath.lineTo(x + 11f, topY + 8f)
            tempPath.close()
            canvas.drawPath(tempPath, fillPaint)

            // Warm lit keeper windows
            fillPaint.color = Color.parseColor("#FDE68A")
            canvas.drawRect(x - 2.5f, topY + 48f, x + 2.5f, topY + 55f, fillPaint)
            canvas.drawRect(x + 22f, baseY - 18f, x + 27f, baseY - 11f, fillPaint)
            canvas.drawRect(x + 31f, baseY - 18f, x + 36f, baseY - 11f, fillPaint)

            // Festive harbor bunting string lights draped to nearby tree
            strokePaint.color = Color.argb(145, 253, 224, 71)
            strokePaint.strokeWidth = 1.5f
            tempPath.reset()
            tempPath.moveTo(x - 11f, topY + 38f)
            tempPath.quadTo(x - 42f, topY + 58f, x - 74f, baseY - 34f)
            canvas.drawPath(tempPath, strokePaint)
            for (k in 1..4) {
                val ft = k / 5f
                val lx = (x - 11f) - ft * 63f
                val ly = (topY + 38f) + ft * 28f + sin(ft * PI.toFloat()) * 14f
                fillPaint.color = if (k % 2 == 0) Color.parseColor("#FDE047") else Color.parseColor("#FB923C")
                canvas.drawCircle(lx, ly, 2.5f, fillPaint)
            }
        }

        private fun drawLakesideCabin(canvas: Canvas, x: Float, baseY: Float) {
            val w = 44f
            val h = 28f
            val roofY = baseY - h

            // Cabin body
            fillPaint.color = cShore
            canvas.drawRect(x - w * 0.5f, roofY, x + w * 0.5f, baseY + 1f, fillPaint)

            // Pitched roof (+ snow cap rim in Polar Sound)
            tempPath.reset()
            tempPath.moveTo(x - w * 0.62f, roofY + 2f)
            tempPath.lineTo(x, roofY - 19f)
            tempPath.lineTo(x + w * 0.62f, roofY + 2f)
            tempPath.close()
            canvas.drawPath(tempPath, fillPaint)

            if (cSnowCapAlpha > 0.1f) {
                strokePaint.color = Color.argb((cSnowCapAlpha * 230f).toInt(), 224, 242, 254)
                strokePaint.strokeWidth = 3.2f
                canvas.drawLine(x - w * 0.62f, roofY + 1f, x, roofY - 19f, strokePaint)
                canvas.drawLine(x, roofY - 19f, x + w * 0.62f, roofY + 1f, strokePaint)
            }

            // Warm glowing fireplace windows + soft radial halo
            fillPaint.shader = RadialGradient(
                x, baseY - 13f, 34f,
                Color.argb(110, 251, 191, 36),
                Color.argb(0, 251, 191, 36),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x, baseY - 13f, 34f, fillPaint)
            fillPaint.shader = null

            fillPaint.color = Color.parseColor("#FCD34D")
            canvas.drawRect(x - 12f, baseY - 19f, x - 3f, baseY - 9f, fillPaint)
            canvas.drawRect(x + 3f, baseY - 19f, x + 12f, baseY - 9f, fillPaint)
            canvas.drawRect(x - 3f, roofY - 9f, x + 3f, roofY - 4f, fillPaint)
        }

        private fun drawLanternPier(canvas: Canvas, x: Float, baseY: Float) {
            fillPaint.color = cShore
            canvas.drawRect(x - 36f, baseY - 8f, x + 36f, baseY - 3f, fillPaint)
            canvas.drawRect(x - 28f, baseY - 8f, x - 24f, baseY + 2f, fillPaint)
            canvas.drawRect(x + 24f, baseY - 8f, x + 28f, baseY + 2f, fillPaint)
            // Lantern post + warm hanging light
            canvas.drawRect(x + 18f, baseY - 32f, x + 21f, baseY - 8f, fillPaint)
            fillPaint.shader = RadialGradient(
                x + 24f, baseY - 27f, 24f,
                Color.argb(135, 253, 224, 71),
                Color.argb(0, 253, 224, 71),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x + 24f, baseY - 27f, 24f, fillPaint)
            fillPaint.shader = null
            fillPaint.color = Color.parseColor("#FEF08A")
            canvas.drawCircle(x + 24f, baseY - 27f, 3.2f, fillPaint)
        }

        private fun drawWaterBaseAndReflection(canvas: Canvas, moonX: Float, moonY: Float, moonR: Float) {
            // 1. Water gradient base
            waterColors[0] = cWaterTop
            waterColors[1] = cWaterBot
            fillPaint.shader = LinearGradient(0f, horizonY, 0f, viewH, waterColors, null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, horizonY, viewW, viewH, fillPaint)
            fillPaint.shader = null

            // 2. TRUE MIRRORED SKYLINE PASS clipped to the water half
            canvas.save()
            canvas.clipRect(0f, horizonY, viewW, viewH)

            canvas.save()
            canvas.translate(0f, horizonY * 2f)
            canvas.scale(1f, -0.78f)
            drawAuroraCurtains(canvas, isReflection = true)
            // Soft mirrored moon glow in water
            fillPaint.color = Color.argb(65, Color.red(cMoon), Color.green(cMoon), Color.blue(cMoon))
            canvas.drawCircle(moonX, moonY, moonR * 1.15f, fillPaint)
            drawSkylineLayers(canvas, isReflection = true)
            canvas.restore()

            // Translucent water surface tint over reflection to give glassy lake depth
            fillPaint.shader = LinearGradient(
                0f, horizonY, 0f, viewH,
                Color.argb(72, Color.red(cWaterTop), Color.green(cWaterTop), Color.blue(cWaterTop)),
                Color.argb(195, Color.red(cWaterBot), Color.green(cWaterBot), Color.blue(cWaterBot)),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, horizonY, viewW, viewH, fillPaint)
            fillPaint.shader = null

            // 3. Signature shimmering moonbeam reflection path straight down the water
            val shimmerSteps = 22
            for (i in 0 until shimmerSteps) {
                val frac = i / shimmerSteps.toFloat()
                val sy = horizonY + 8f + frac * (viewH - horizonY) * 0.88f
                val sway = sin(animTime * 2.4f + i * 0.85f) * (5f + frac * 14f)
                val barW = moonR * (1.7f - frac * 0.9f) * (0.6f + 0.4f * sin(animTime * 3.1f + i * 1.4f))
                val barH = 2.2f + frac * 3.2f
                val alpha = ((1f - frac * 0.72f) * 165f).toInt().coerceIn(18, 175)
                fillPaint.color = Color.argb(alpha, Color.red(cMoon), Color.green(cMoon), Color.blue(cMoon))
                tempRect.set(moonX + sway - barW, sy, moonX + sway + barW, sy + barH)
                canvas.drawRoundRect(tempRect, barH, barH, fillPaint)
            }

            // 4. Subtle animated horizontal water-ripple highlights across the lake
            val rippleOffset = (worldScroll * 0.65f) % 240f
            for (row in 0 until 9) {
                val ry = horizonY + 18f + row * ((viewH - horizonY) / 9.5f)
                val alpha = (28 + (row % 3) * 14)
                fillPaint.color = Color.argb(alpha, 224, 242, 254)
                var rx = -rippleOffset + (row * 73f) % 240f
                while (rx < viewW + 120f) {
                    val rw = 36f + (row % 4) * 18f
                    canvas.drawRoundRect(rx, ry, rx + rw, ry + 2.2f, 2f, 2f, fillPaint)
                    rx += 240f
                }
            }

            // Subtle horizon mist glow line
            fillPaint.color = Color.argb(75, Color.red(cSkyHorizon), Color.green(cSkyHorizon), Color.blue(cSkyHorizon))
            canvas.drawRect(0f, horizonY - 1f, viewW, horizonY + 3f, fillPaint)

            canvas.restore()
        }

        private fun drawWakeRipples(canvas: Canvas) {
            for (w in wakes) {
                if (!w.active) continue
                val t = w.life / w.maxLife
                val a = ((1f - t) * 155f).toInt().coerceIn(0, 180)
                strokePaint.color = Color.argb(a, Color.red(w.color), Color.green(w.color), Color.blue(w.color))
                strokePaint.strokeWidth = 2.6f * (1f - t * 0.5f)
                val ry = w.rx * 0.22f
                tempRect.set(w.x - w.rx, w.y - ry, w.x + w.rx, w.y + ry)
                canvas.drawOval(tempRect, strokePaint)
            }
        }

        private fun drawDiamonds(canvas: Canvas, waterLineY: Float) {
            for (d in diamonds) {
                if (!d.active) continue
                val dy = waterLineY - d.yOffset + sin(d.phase) * 7f
                val size = if (d.isPrism) 20f else 15f
                val outerCol = if (d.isPrism) Color.parseColor("#38BDF8") else Color.parseColor("#F59E0B")
                val coreCol = if (d.isPrism) Color.parseColor("#E0F2FE") else Color.parseColor("#FEF08A")

                // Water reflection of the diamond
                val refY = waterLineY + (waterLineY - dy) * 0.55f + 16f
                fillPaint.shader = RadialGradient(
                    d.x, refY, size * 1.9f,
                    Color.argb(65, Color.red(outerCol), Color.green(outerCol), Color.blue(outerCol)),
                    Color.argb(0, Color.red(outerCol), Color.green(outerCol), Color.blue(outerCol)),
                    Shader.TileMode.CLAMP
                )
                canvas.drawOval(d.x - size * 1.8f, refY - size * 0.45f, d.x + size * 1.8f, refY + size * 0.45f, fillPaint)
                fillPaint.shader = null

                // Outer luminous halo
                fillPaint.shader = RadialGradient(
                    d.x, dy, size * 2.5f,
                    Color.argb(125, Color.red(outerCol), Color.green(outerCol), Color.blue(outerCol)),
                    Color.argb(0, Color.red(outerCol), Color.green(outerCol), Color.blue(outerCol)),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(d.x, dy, size * 2.5f, fillPaint)
                fillPaint.shader = null

                // Outer crisp diamond
                tempPath.reset()
                tempPath.moveTo(d.x, dy - size)
                tempPath.lineTo(d.x + size * 0.68f, dy)
                tempPath.lineTo(d.x, dy + size)
                tempPath.lineTo(d.x - size * 0.68f, dy)
                tempPath.close()
                fillPaint.color = outerCol
                canvas.drawPath(tempPath, fillPaint)

                // White-gold radiant inner facet
                tempPath.reset()
                tempPath.moveTo(d.x, dy - size * 0.58f)
                tempPath.lineTo(d.x + size * 0.36f, dy)
                tempPath.lineTo(d.x, dy + size * 0.58f)
                tempPath.lineTo(d.x - size * 0.36f, dy)
                tempPath.close()
                fillPaint.color = coreCol
                canvas.drawPath(tempPath, fillPaint)
            }
        }

        private fun drawPursuers(canvas: Canvas, pursuerX: Float, waterLineY: Float) {
            if (pursuerX < -220f) return
            val isBoss = phase == GamePhase.BOSS_BATTLE || phase == GamePhase.VICTORY_GLIDE
            val py = waterLineY + sin(animTime * (if (isBoss) 2.6f else 3.8f)) * (if (isBoss) 4.5f else 3.5f)

            // Volumetric searchlight / targeting beam reaching toward player
            val beamColor = when {
                isBoss -> Color.parseColor("#F43F5E")
                pursuerSurgeActiveSec > 0f -> Color.parseColor("#FB7185")
                craftStage == CraftStage.SCULL -> Color.parseColor("#FDE047")
                craftStage == CraftStage.SKIMMER -> Color.parseColor("#38BDF8")
                else -> Color.parseColor("#F43F5E")
            }
            val beamLen = (if (isBoss) 310f else 210f) + sin(searchlightSweep) * 28f
            val beamY = py - (if (isBoss) 42f else 24f) + sin(searchlightSweep * 0.9f) * 26f
            fillPaint.shader = LinearGradient(
                pursuerX + 34f, py - (if (isBoss) 38f else 18f), pursuerX + beamLen, beamY,
                Color.argb(if (isBoss) 120 else 95, Color.red(beamColor), Color.green(beamColor), Color.blue(beamColor)),
                Color.argb(0, Color.red(beamColor), Color.green(beamColor), Color.blue(beamColor)),
                Shader.TileMode.CLAMP
            )
            tempPath.reset()
            tempPath.moveTo(pursuerX + 34f, py - (if (isBoss) 46f else 22f))
            tempPath.lineTo(pursuerX + beamLen, beamY - (if (isBoss) 56f else 38f))
            tempPath.lineTo(pursuerX + beamLen, beamY + (if (isBoss) 46f else 34f))
            tempPath.lineTo(pursuerX + 34f, py - (if (isBoss) 30f else 14f))
            tempPath.close()
            canvas.drawPath(tempPath, fillPaint)
            fillPaint.shader = null

            // Mirror reflection in water
            canvas.save()
            canvas.translate(pursuerX, waterLineY + 14f)
            canvas.scale(1f, -0.55f)
            if (isBoss) drawBossSilhouette(canvas, isReflection = true) else drawPursuerSilhouette(canvas, isReflection = true)
            canvas.restore()

            // Main chaser or towering Stage Boss
            canvas.save()
            canvas.translate(pursuerX, py)
            if (isBoss) drawBossSilhouette(canvas, isReflection = false) else drawPursuerSilhouette(canvas, isReflection = false)
            canvas.restore()
        }

        private fun drawBossSilhouette(canvas: Canvas, isReflection: Boolean) {
            val alpha = if (isReflection) 82 else 255
            val hitTint = if (!isReflection && bossHitFlash > 0.05f) (bossHitFlash * 160f).toInt() else 0
            val darkHull = Color.argb(alpha, (14 + hitTint).coerceAtMost(255), (18 + hitTint / 2).coerceAtMost(255), 34)
            val bossType = (level - 1) % 3

            when (bossType) {
                0 -> {
                    // STAGE 1 BOSS: IRON DREADNOUGHT (towering twin-smokestack harbor cruiser)
                    tempPath.reset()
                    tempPath.moveTo(-104f, -14f)
                    tempPath.lineTo(78f, -24f)
                    tempPath.lineTo(106f, -34f)
                    tempPath.lineTo(72f, 10f)
                    tempPath.lineTo(-92f, 10f)
                    tempPath.close()
                    fillPaint.color = darkHull
                    canvas.drawPath(tempPath, fillPaint)

                    // Armored deck superstructure & twin smokestacks
                    canvas.drawRect(-56f, -54f, 32f, -16f, fillPaint)
                    canvas.drawRect(-38f, -86f, -22f, -52f, fillPaint)
                    canvas.drawRect(-8f, -82f, 8f, -52f, fillPaint)
                    canvas.drawRect(18f, -68f, 44f, -22f, fillPaint)

                    // Glowing molten-amber boiler ports & bridge
                    fillPaint.color = Color.argb(alpha, 251, 146, 60)
                    canvas.drawRect(22f, -60f, 40f, -50f, fillPaint)
                    for (k in 0..3) {
                        canvas.drawCircle(-44f + k * 24f, -32f, 4.5f, fillPaint)
                    }
                    // Pulsing furnace core
                    val pulse = 0.65f + 0.35f * sin(animTime * 8f)
                    fillPaint.color = Color.argb((alpha * pulse).toInt(), 253, 224, 71)
                    canvas.drawCircle(52f, -14f, 8f, fillPaint)
                }
                1 -> {
                    // STAGE 2 BOSS: GLACIER CARRIER (massive arctic twin-hull icebreaker + drones)
                    tempPath.reset()
                    tempPath.moveTo(-112f, -8f)
                    tempPath.lineTo(94f, -32f)
                    tempPath.lineTo(116f, -20f)
                    tempPath.lineTo(74f, 10f)
                    tempPath.lineTo(-98f, 10f)
                    tempPath.close()
                    fillPaint.color = darkHull
                    canvas.drawPath(tempPath, fillPaint)

                    // Angular arctic bridge tower
                    tempPath.reset()
                    tempPath.moveTo(-48f, -16f)
                    tempPath.lineTo(-26f, -78f)
                    tempPath.lineTo(28f, -66f)
                    tempPath.lineTo(44f, -20f)
                    tempPath.close()
                    canvas.drawPath(tempPath, fillPaint)

                    // Glowing icy-cyan reactor slits & cryo-cannon nose
                    fillPaint.color = Color.argb(alpha, 56, 189, 248)
                    canvas.drawRect(-18f, -64f, 24f, -52f, fillPaint)
                    canvas.drawRect(-40f, -36f, 34f, -28f, fillPaint)
                    val pulse = 0.65f + 0.35f * sin(animTime * 9f)
                    fillPaint.color = Color.argb((alpha * pulse).toInt(), 103, 232, 249)
                    canvas.drawCircle(86f, -20f, 9f, fillPaint)

                    // Escort hover drones flanking the carrier
                    if (!isReflection) {
                        for (d in 0..1) {
                            val dy = -92f - d * 24f + sin(animTime * 4.5f + d * 2f) * 6f
                            val dx = -30f + d * 46f
                            fillPaint.color = darkHull
                            canvas.drawOval(dx - 18f, dy - 7f, dx + 18f, dy + 7f, fillPaint)
                            fillPaint.color = Color.parseColor("#38BDF8")
                            canvas.drawCircle(dx + 12f, dy, 3.8f, fillPaint)
                        }
                    }
                }
                else -> {
                    // STAGE 3 BOSS: ECLIPSE MOTHERSHIP (colossal hovering sky-dreadnought)
                    val hoverY = -44f + sin(animTime * 3.2f) * 7f
                    tempPath.reset()
                    tempPath.moveTo(-116f, hoverY + 6f)
                    tempPath.lineTo(-42f, hoverY - 38f)
                    tempPath.lineTo(44f, hoverY - 26f)
                    tempPath.lineTo(114f, hoverY + 2f)
                    tempPath.lineTo(54f, hoverY + 22f)
                    tempPath.lineTo(-86f, hoverY + 22f)
                    tempPath.close()
                    fillPaint.color = darkHull
                    canvas.drawPath(tempPath, fillPaint)

                    // Twin blazing crimson engine plumes
                    fillPaint.color = Color.argb(alpha, 244, 63, 94)
                    val flame = 46f + sin(animTime * 26f) * 14f
                    tempPath.reset()
                    tempPath.moveTo(-98f, hoverY + 4f)
                    tempPath.lineTo(-98f - flame, hoverY + 12f)
                    tempPath.lineTo(-98f, hoverY + 20f)
                    tempPath.close()
                    canvas.drawPath(tempPath, fillPaint)

                    // Glowing crimson energy visor & pulsing core
                    canvas.drawRect(-14f, hoverY - 20f, 52f, hoverY - 10f, fillPaint)
                    val pulse = 0.65f + 0.35f * sin(animTime * 11f)
                    fillPaint.color = Color.argb((alpha * pulse).toInt(), 253, 224, 71)
                    canvas.drawCircle(76f, hoverY + 2f, 10f, fillPaint)
                }
            }
        }

        private fun drawPursuerSilhouette(canvas: Canvas, isReflection: Boolean) {
            val alpha = if (isReflection) 82 else 255
            val darkHull = Color.argb(alpha, 15, 23, 42)
            val accent = if (pursuerSurgeActiveSec > 0f) Color.parseColor("#FB7185") else Color.parseColor("#F97316")

            when (craftStage) {
                CraftStage.SCULL -> {
                    // Shadow Patrol Cutter
                    tempPath.reset()
                    tempPath.moveTo(-58f, -6f)
                    tempPath.lineTo(44f, -12f)
                    tempPath.lineTo(62f, -18f)
                    tempPath.lineTo(36f, 6f)
                    tempPath.lineTo(-50f, 6f)
                    tempPath.close()
                    fillPaint.color = darkHull
                    canvas.drawPath(tempPath, fillPaint)

                    // Cabin superstructure
                    canvas.drawRect(-22f, -28f, 16f, -9f, fillPaint)
                    fillPaint.color = Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent))
                    canvas.drawRect(-14f, -24f, 10f, -16f, fillPaint)
                }
                CraftStage.SKIMMER -> {
                    // Frost Raider Interceptor + Hover Drone
                    tempPath.reset()
                    tempPath.moveTo(-64f, -4f)
                    tempPath.lineTo(54f, -16f)
                    tempPath.lineTo(34f, 5f)
                    tempPath.lineTo(-52f, 5f)
                    tempPath.close()
                    fillPaint.color = darkHull
                    canvas.drawPath(tempPath, fillPaint)

                    fillPaint.color = Color.argb(alpha, 56, 189, 248)
                    canvas.drawOval(-10f, -22f, 22f, -10f, fillPaint)
                    // Twin rear glowing engine exhaust
                    fillPaint.color = Color.argb(alpha, 251, 113, 133)
                    canvas.drawOval(-88f, -10f, -56f, 2f, fillPaint)

                    // Companion hover drone above
                    if (!isReflection) {
                        val dy = -56f + sin(animTime * 4.5f) * 6f
                        fillPaint.color = darkHull
                        canvas.drawOval(-42f, dy - 8f, -12f, dy + 8f, fillPaint)
                        fillPaint.color = Color.parseColor("#FB7185")
                        canvas.drawCircle(-16f, dy, 4f, fillPaint)
                    }
                }
                CraftStage.PLASMA -> {
                    // Crimson Interceptor Wing (2 sleek starfighters)
                    for (idx in 0..1) {
                        val ox = if (idx == 0) 0f else -46f
                        val oy = if (idx == 0) -24f else -54f + sin(animTime * 5f) * 5f
                        tempPath.reset()
                        tempPath.moveTo(ox + 48f, oy)
                        tempPath.lineTo(ox - 18f, oy - 14f)
                        tempPath.lineTo(ox - 42f, oy - 4f)
                        tempPath.lineTo(ox - 34f, oy + 8f)
                        tempPath.lineTo(ox + 22f, oy + 6f)
                        tempPath.close()
                        fillPaint.color = darkHull
                        canvas.drawPath(tempPath, fillPaint)

                        // Glowing crimson afterburner & cockpit slit
                        fillPaint.color = Color.argb(alpha, 244, 63, 94)
                        tempPath.reset()
                        tempPath.moveTo(ox - 36f, oy - 4f)
                        tempPath.lineTo(ox - 78f - sin(animTime * 28f + idx) * 14f, oy + 1f)
                        tempPath.lineTo(ox - 36f, oy + 6f)
                        tempPath.close()
                        canvas.drawPath(tempPath, fillPaint)
                        canvas.drawOval(ox + 2f, oy - 6f, ox + 22f, oy + 1f, fillPaint)
                    }
                }
            }
        }

        private fun drawPlayerCraftAndReflection(canvas: Canvas, x: Float, y: Float, waterLineY: Float) {
            // Soft golden/cyan water reflection beneath craft
            val refY = waterLineY + (waterLineY - y) * 0.42f + 16f
            canvas.save()
            canvas.translate(x, refY)
            canvas.scale(1f, -0.52f)
            canvas.rotate(-craftPitch * 0.6f)
            when (craftStage) {
                CraftStage.SCULL -> drawWoodenScull(canvas, isReflection = true)
                CraftStage.SKIMMER -> drawHydroSkimmer(canvas, isReflection = true)
                CraftStage.PLASMA -> drawApexPlasmaCraft(canvas, isReflection = true)
            }
            canvas.restore()

            // Main craft
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(craftPitch)

            // Subtle Flow / Surge aura glow around craft
            if (surgeSec > 0f || flowMultiplier >= 3) {
                val glowCol = if (surgeSec > 0f) Color.parseColor("#5EEAD4") else Color.parseColor("#FDE68A")
                val glowA = if (surgeSec > 0f) 95 else (28 + flowMultiplier * 10)
                fillPaint.shader = RadialGradient(
                    0f, -6f, 88f,
                    Color.argb(glowA, Color.red(glowCol), Color.green(glowCol), Color.blue(glowCol)),
                    Color.argb(0, Color.red(glowCol), Color.green(glowCol), Color.blue(glowCol)),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(0f, -6f, 88f, fillPaint)
                fillPaint.shader = null
            }

            when (craftStage) {
                CraftStage.SCULL -> drawWoodenScull(canvas, isReflection = false)
                CraftStage.SKIMMER -> drawHydroSkimmer(canvas, isReflection = false)
                CraftStage.PLASMA -> drawApexPlasmaCraft(canvas, isReflection = false)
            }

            // Aurora Shield luminous ring
            if (shieldActive) {
                strokePaint.color = Color.argb(200, 52, 211, 153)
                strokePaint.strokeWidth = 3.5f
                val pulse = 1f + sin(animTime * 6f) * 0.04f
                tempRect.set(-86f * pulse, -46f * pulse, 86f * pulse, 26f * pulse)
                canvas.drawOval(tempRect, strokePaint)
                fillPaint.color = Color.argb(32, 52, 211, 153)
                canvas.drawOval(tempRect, fillPaint)
            }

            canvas.restore()
        }

        private fun drawWoodenScull(canvas: Canvas, isReflection: Boolean) {
            val a = if (isReflection) 86 else 255
            val p = smoothHandlePos.coerceIn(0f, 1f)   // 0 = Catch (forward), 1 = Finish (pulled back)
            val dip = oarBladeDepth.coerceIn(0f, 1f)   // 0 = Feathered in air, 1 = Buried deep in water

            // Oar geometry (pivots through outrigger oarlock so pulling hands RIGHT sweeps blades powerfully RIGHT -> LEFT!)
            val oarlockX = -4f
            val oarlockY = -5f
            val bladeX = 58f - p * 124f                // Big unmistakable 124 px sweep across the lake!
            val bladeY = -12f + dip * 31f              // -12f (clearly lifted above water) -> +19f (buried in water!)

            // Biomechanical rower coordinates (facing LEFT toward stern, propelling boat RIGHT)
            val footX = -26f
            val footY = -1f
            val seatX = -6f + p * 26f                  // Seat slides cleanly along rail on every pull!
            val seatY = -4f
            val kneeX = (seatX + footX) * 0.5f - 1f
            val kneeY = -6f - (1f - p) * 15f           // Knees bend high at catch, press straight on drive!
            val leanAngle = -28f + p * 54f             // -28 deg forward catch -> +26 deg finish layback
            val rad = Math.toRadians(leanAngle.toDouble()).toFloat()
            val shoulderX = seatX + sin(rad) * 28f
            val shoulderY = seatY - cos(rad) * 28f

            // Hands extend forward toward stern at catch, pull back cleanly to chest at finish
            val handX = shoulderX - 24f + p * 19f
            val handY = shoulderY + 10f - dip * 3f
            val elbowX = (shoulderX + handX) * 0.5f + p * 8f
            val elbowY = (shoulderY + handY) * 0.5f + 5f

            // 1. Far-side sculling oar (drawn behind hull for true twin-oar depth)
            if (!isReflection) {
                val farBladeX = bladeX - 8f
                val farBladeY = bladeY - 6f
                strokePaint.color = Color.argb(160, 148, 163, 184)
                strokePaint.strokeWidth = 2.4f
                canvas.drawLine(handX - 4f, handY - 3f, farBladeX, farBladeY, strokePaint)
                fillPaint.color = Color.argb(175, 217, 119, 6)
                val farBladeH = 2.5f + dip * 3.5f
                canvas.drawOval(farBladeX - 13f, farBladeY - farBladeH, farBladeX + 11f, farBladeY + farBladeH, fillPaint)
            }

            // Glowing golden water streak behind stern
            if (!isReflection) {
                val wakeLen = 95f + dip * 55f
                fillPaint.shader = LinearGradient(
                    -75f - wakeLen, 6f, -60f, 6f,
                    Color.argb(0, 253, 224, 71),
                    Color.argb((105 + dip * 65).toInt(), 253, 224, 71),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(-75f - wakeLen, 2f, -60f, 9f, 4f, 4f, fillPaint)
                fillPaint.shader = null
            }

            // 2. Sleek curved cedar racing hull (modeled directly on Screenshot 1)
            tempPath.reset()
            tempPath.moveTo(-82f, -8f)
            tempPath.quadTo(-68f, 10f, -10f, 11f)
            tempPath.quadTo(58f, 11f, 88f, -9f)
            tempPath.quadTo(58f, -1f, 0f, -1f)
            tempPath.quadTo(-58f, -1f, -82f, -8f)
            tempPath.close()
            fillPaint.color = Color.argb(a, 154, 78, 36)
            canvas.drawPath(tempPath, fillPaint)

            // Dark keel bottom shadow
            tempPath2.reset()
            tempPath2.moveTo(-64f, 4f)
            tempPath2.quadTo(0f, 12f, 70f, 2f)
            tempPath2.quadTo(0f, 8f, -64f, 4f)
            tempPath2.close()
            fillPaint.color = Color.argb(a, 82, 38, 18)
            canvas.drawPath(tempPath2, fillPaint)

            // Cream-gold trim pinstripe along gunwale
            strokePaint.color = Color.argb(a, 253, 230, 138)
            strokePaint.strokeWidth = 2.1f
            tempPath.reset()
            tempPath.moveTo(-78f, -6f)
            tempPath.quadTo(0f, 2f, 84f, -7f)
            canvas.drawPath(tempPath, strokePaint)

            // Visible metallic outrigger rigger & oarlock pivot
            strokePaint.color = Color.argb(a, 203, 213, 225)
            strokePaint.strokeWidth = 2.2f
            canvas.drawLine(oarlockX - 10f, 0f, oarlockX, oarlockY, strokePaint)
            canvas.drawLine(oarlockX + 10f, 0f, oarlockX, oarlockY, strokePaint)
            fillPaint.color = Color.argb(a, 248, 250, 252)
            canvas.drawCircle(oarlockX, oarlockY, 3.2f, fillPaint)

            // 3. Articulated Rower (sliding seat, bending knees, rocking torso, scarf, articulated arm)
            // Thigh + shin
            strokePaint.color = Color.argb(a, 30, 41, 59)
            strokePaint.strokeWidth = 6.5f
            canvas.drawLine(seatX, seatY, kneeX, kneeY, strokePaint)
            canvas.drawLine(kneeX, kneeY, footX, footY, strokePaint)

            // Fluttering golden scarf trailing in the wind (whips faster on drive!)
            if (!isReflection) {
                strokePaint.color = Color.argb(240, 253, 224, 71)
                strokePaint.strokeWidth = 4.2f
                val wave1 = sin(animTime * (9f + dip * 5f)) * (4.5f + dip * 2f)
                val wave2 = cos(animTime * (11f + dip * 5f)) * (5.5f + dip * 2f)
                tempPath.reset()
                tempPath.moveTo(shoulderX - 2f, shoulderY + 2f)
                tempPath.quadTo(shoulderX - 18f, shoulderY - 3f + wave1, shoulderX - 34f, shoulderY + 1f + wave2)
                canvas.drawPath(tempPath, strokePaint)
            }

            // Orange-red vest torso
            strokePaint.color = Color.argb(a, 234, 88, 12)
            strokePaint.strokeWidth = 11.5f
            canvas.drawLine(seatX, seatY - 2f, shoulderX, shoulderY, strokePaint)

            // Head + cap
            val headX = shoulderX + sin(rad) * 10f
            val headY = shoulderY - cos(rad) * 10f
            fillPaint.color = Color.argb(a, 253, 213, 177)
            canvas.drawCircle(headX, headY, 7f, fillPaint)
            fillPaint.color = Color.argb(a, 249, 115, 22)
            canvas.drawArc(headX - 7.8f, headY - 8.8f, headX + 7.8f, headY + 4f, 180f, 185f, true, fillPaint)
            strokePaint.color = Color.argb(a, 249, 115, 22)
            strokePaint.strokeWidth = 2.8f
            canvas.drawLine(headX - 2f, headY - 2f, headX - 11.5f, headY - 2f, strokePaint)

            // Upper arm + forearm pulling handle
            strokePaint.color = Color.argb(a, 249, 115, 22)
            strokePaint.strokeWidth = 4.8f
            canvas.drawLine(shoulderX, shoulderY + 3f, elbowX, elbowY, strokePaint)
            canvas.drawLine(elbowX, elbowY, handX, handY, strokePaint)
            fillPaint.color = Color.argb(a, 253, 213, 177)
            canvas.drawCircle(handX, handY, 3.2f, fillPaint)

            // 4. Near-side sculling oar (pivoted clearly through the oarlock with wide hatchet blade!)
            // Inboard handle grip -> oarlock -> outboard shaft -> blade
            strokePaint.color = Color.argb(a, 241, 245, 249)
            strokePaint.strokeWidth = 3.2f
            canvas.drawLine(handX, handY, oarlockX, oarlockY, strokePaint)
            canvas.drawLine(oarlockX, oarlockY, bladeX, bladeY, strokePaint)

            // Painted gold-and-amber hatchet oar blade (squares vertically in water on pull, feathers flat in air on recovery!)
            val bladeH = 2.8f + dip * 5.2f
            fillPaint.color = Color.argb(a, 253, 224, 71)
            canvas.drawOval(bladeX - 16f, bladeY - bladeH, bladeX + 12f, bladeY + bladeH, fillPaint)
            strokePaint.color = Color.argb(a, 217, 119, 6)
            strokePaint.strokeWidth = 1.6f
            canvas.drawOval(bladeX - 16f, bladeY - bladeH, bladeX + 12f, bladeY + bladeH, strokePaint)

            // Bright white foam churn right around submerged blade on pull!
            if (!isReflection && dip > 0.5f) {
                val foamA = ((dip - 0.5f) * 2f * 200f).toInt().coerceIn(0, 210)
                fillPaint.color = Color.argb(foamA, 224, 242, 254)
                canvas.drawOval(bladeX - 20f, 9f - craftRideOffsetY * 0.4f, bladeX + 14f, 16f - craftRideOffsetY * 0.4f, fillPaint)
            }

            // Visible waterline seam across hull (rises up the hull sides when heavy drag sinks the boat!)
            if (!isReflection && hopY < 4f) {
                val waterSurfaceLocalY = 8f - craftRideOffsetY * 0.72f
                fillPaint.color = Color.argb(125, Color.red(cWaterTop), Color.green(cWaterTop), Color.blue(cWaterTop))
                canvas.drawRect(-84f, waterSurfaceLocalY, 90f, 16f, fillPaint)
                strokePaint.color = Color.argb((120 + smoothDragNorm * 85f).toInt().coerceIn(90, 220), 224, 242, 254)
                strokePaint.strokeWidth = 2.0f + smoothDragNorm * 1.4f
                canvas.drawLine(-78f, waterSurfaceLocalY, 84f, waterSurfaceLocalY, strokePaint)
            }
        }

        private fun drawHydroSkimmer(canvas: Canvas, isReflection: Boolean) {
            val a = if (isReflection) 82 else 255
            val lift = skimmerFoilLift.coerceIn(0f, 1f)
            val jetLen = 36f + (liveWatts / 180f).coerceIn(0f, 1.4f) * 64f + (if (surgeSec > 0f) 46f else 0f)

            // Luminous cyan hydro-jet plume
            if (!isReflection) {
                fillPaint.shader = LinearGradient(
                    -58f - jetLen, 0f, -52f, 0f,
                    Color.argb(0, 56, 189, 248),
                    Color.argb((150 + lift * 85).toInt(), 103, 232, 249),
                    Shader.TileMode.CLAMP
                )
                tempPath.reset()
                tempPath.moveTo(-54f, -6f)
                tempPath.lineTo(-58f - jetLen, 2f + sin(animTime * 30f) * 3f)
                tempPath.lineTo(-54f, 8f)
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)
                fillPaint.shader = null
            }

            // Dynamic Hydrofoil Legs & Submerged Fins!
            // Retracted when hull sits in the water at slow speed; extends dramatically down into the lake as speed rises!
            val foilDepth = 6f + lift * 24f
            strokePaint.color = Color.argb(a, 56, 189, 248)
            strokePaint.strokeWidth = 3.2f + lift * 1.0f
            // Rear & front swept hydrofoil struts
            canvas.drawLine(-28f, 3f, -38f, foilDepth, strokePaint)
            canvas.drawLine(28f, 3f, 20f, foilDepth, strokePaint)
            // Horizontal glowing hydrofoil wing-fins skimming the water surface
            strokePaint.color = Color.argb(a, 103, 232, 249)
            strokePaint.strokeWidth = 3.4f
            canvas.drawLine(-48f, foilDepth, -24f, foilDepth, strokePaint)
            canvas.drawLine(10f, foilDepth, 36f, foilDepth, strokePaint)

            // Glowing aqua surface spray at the foil legs when flying on fins!
            if (!isReflection && lift > 0.25f && hopY < 4f) {
                val sprayA = (lift * 190f).toInt().coerceIn(0, 210)
                fillPaint.color = Color.argb(sprayA, 165, 243, 252)
                canvas.drawOval(-56f, foilDepth - 3f, -18f, foilDepth + 4f, fillPaint)
                canvas.drawOval(6f, foilDepth - 3f, 38f, foilDepth + 4f, fillPaint)
            }

            // Sleek white-silver hydro-skimmer hull
            tempPath.reset()
            tempPath.moveTo(-58f, -4f)
            tempPath.lineTo(-32f, -15f)
            tempPath.lineTo(36f, -12f)
            tempPath.lineTo(84f, -2f)
            tempPath.lineTo(54f, 6f)
            tempPath.lineTo(-52f, 5f)
            tempPath.close()
            fillPaint.color = Color.argb(a, 226, 232, 240)
            canvas.drawPath(tempPath, fillPaint)

            // Underbelly dark slate & neon cyan accent stripe
            fillPaint.color = Color.argb(a, 30, 41, 59)
            canvas.drawRect(-46f, 0f, 52f, 5f, fillPaint)
            strokePaint.color = Color.argb(a, 45, 212, 191)
            strokePaint.strokeWidth = 2.6f
            canvas.drawLine(-50f, -2f, 76f, -2f, strokePaint)

            // Aerodynamic glowing gold-cyan canopy
            tempPath.reset()
            tempPath.moveTo(-12f, -13f)
            tempPath.quadTo(12f, -26f, 40f, -11f)
            tempPath.close()
            fillPaint.color = Color.argb(a, 56, 189, 248)
            canvas.drawPath(tempPath, fillPaint)
            fillPaint.color = Color.argb(a, 224, 242, 254)
            canvas.drawOval(4f, -20f, 24f, -13f, fillPaint)

            // When moving slowly (in water), show water displacement line hugging the hull!
            if (!isReflection && lift < 0.45f && hopY < 4f) {
                val hullWaterA = ((1f - lift / 0.45f) * 165f).toInt().coerceIn(0, 175)
                strokePaint.color = Color.argb(hullWaterA, 224, 242, 254)
                strokePaint.strokeWidth = 2.4f
                canvas.drawLine(-56f, 4f, 76f, 4f, strokePaint)
            }
        }

        private fun drawApexPlasmaCraft(canvas: Canvas, isReflection: Boolean) {
            val a = if (isReflection) 78 else 255
            val flameLen = 58f + (liveWatts / 150f).coerceIn(0f, 1.8f) * 85f + (if (surgeSec > 0f) 56f else 0f)
            val flicker = sin(animTime * 36f) * 6f

            // Vertical plasma anti-grav downwash beams reaching down to the lake surface as craft rises higher!
            if (!isReflection && hopY < 10f) {
                val downDist = (plasmaHoverHeight + 8f).coerceAtLeast(14f)
                val beamCol = if (surgeSec > 0f) Color.parseColor("#FDE047") else Color.parseColor("#38BDF8")
                fillPaint.shader = LinearGradient(
                    0f, 8f, 0f, downDist,
                    Color.argb((95 + smoothSpeedNorm * 85).toInt().coerceIn(70, 195), Color.red(beamCol), Color.green(beamCol), Color.blue(beamCol)),
                    Color.argb(0, Color.red(beamCol), Color.green(beamCol), Color.blue(beamCol)),
                    Shader.TileMode.CLAMP
                )
                // Rear & forward hover-thruster cones
                tempPath.reset()
                tempPath.moveTo(-34f, 7f)
                tempPath.lineTo(-46f, downDist)
                tempPath.lineTo(-16f, downDist)
                tempPath.lineTo(-22f, 7f)
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)

                tempPath.reset()
                tempPath.moveTo(16f, 7f)
                tempPath.lineTo(8f, downDist)
                tempPath.lineTo(34f, downDist)
                tempPath.lineTo(28f, 7f)
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)
                fillPaint.shader = null

                // Glowing plasma pressure ring rippling the mirror lake directly underneath
                val ringW = 46f + smoothSpeedNorm * 28f + sin(animTime * 16f) * 5f
                strokePaint.color = Color.argb((125 + smoothSpeedNorm * 95).toInt().coerceIn(90, 220), Color.red(beamCol), Color.green(beamCol), Color.blue(beamCol))
                strokePaint.strokeWidth = 2.6f
                canvas.drawOval(-ringW, downDist - 6f, ringW, downDist + 6f, strokePaint)
            }

            // Multi-stage wattage-reactive plasma afterburner cone
            if (!isReflection) {
                val outerCol = if (surgeSec > 0f) Color.parseColor("#FDE047") else Color.parseColor("#A855F7")
                val innerCol = if (surgeSec > 0f) Color.parseColor("#FFFFFF") else Color.parseColor("#38BDF8")
                fillPaint.shader = LinearGradient(
                    -60f - flameLen, 0f, -54f, 0f,
                    Color.argb(0, Color.red(outerCol), Color.green(outerCol), Color.blue(outerCol)),
                    Color.argb(225, Color.red(outerCol), Color.green(outerCol), Color.blue(outerCol)),
                    Shader.TileMode.CLAMP
                )
                tempPath.reset()
                tempPath.moveTo(-54f, -11f)
                tempPath.lineTo(-60f - flameLen - flicker, 0f)
                tempPath.lineTo(-54f, 11f)
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)

                fillPaint.shader = LinearGradient(
                    -56f - flameLen * 0.65f, 0f, -52f, 0f,
                    Color.argb(0, Color.red(innerCol), Color.green(innerCol), Color.blue(innerCol)),
                    Color.argb(245, Color.red(innerCol), Color.green(innerCol), Color.blue(innerCol)),
                    Shader.TileMode.CLAMP
                )
                tempPath.reset()
                tempPath.moveTo(-54f, -5.5f)
                tempPath.lineTo(-56f - flameLen * 0.65f - flicker * 0.5f, 0f)
                tempPath.lineTo(-54f, 5.5f)
                tempPath.close()
                canvas.drawPath(tempPath, fillPaint)
                fillPaint.shader = null
            }

            // Swept tail fin
            tempPath.reset()
            tempPath.moveTo(-56f, -6f)
            tempPath.lineTo(-68f, -26f)
            tempPath.lineTo(-36f, -12f)
            tempPath.close()
            fillPaint.color = Color.argb(a, 51, 65, 85)
            canvas.drawPath(tempPath, fillPaint)

            // Main razor-sleek fuselage
            tempPath.reset()
            tempPath.moveTo(-58f, -8f)
            tempPath.lineTo(-10f, -14f)
            tempPath.lineTo(88f, -1f)
            tempPath.lineTo(44f, 9f)
            tempPath.lineTo(-52f, 8f)
            tempPath.close()
            fillPaint.color = Color.argb(a, 241, 245, 249)
            canvas.drawPath(tempPath, fillPaint)

            // Swept wing silhouette + glowing gold-cyan trim
            tempPath.reset()
            tempPath.moveTo(-36f, 2f)
            tempPath.lineTo(-52f, 16f)
            tempPath.lineTo(14f, 10f)
            tempPath.lineTo(28f, 2f)
            tempPath.close()
            fillPaint.color = Color.argb(a, 30, 41, 59)
            canvas.drawPath(tempPath, fillPaint)

            strokePaint.color = Color.argb(a, 253, 224, 71)
            strokePaint.strokeWidth = 2.6f
            canvas.drawLine(-50f, -1f, 82f, -1f, strokePaint)

            // Radiant golden-cyan starfighter cockpit visor
            tempPath.reset()
            tempPath.moveTo(-4f, -13f)
            tempPath.quadTo(22f, -25f, 50f, -7f)
            tempPath.close()
            fillPaint.color = Color.argb(a, 56, 189, 248)
            canvas.drawPath(tempPath, fillPaint)
            fillPaint.color = Color.argb(a, 254, 249, 195)
            canvas.drawOval(10f, -18f, 34f, -10f, fillPaint)
        }

        private fun drawProjectiles(canvas: Canvas) {
            for (b in bolts) {
                if (!b.active) continue
                fillPaint.shader = RadialGradient(
                    b.x, b.y, 20f,
                    Color.argb(190, Color.red(b.color), Color.green(b.color), Color.blue(b.color)),
                    Color.argb(0, Color.red(b.color), Color.green(b.color), Color.blue(b.color)),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(b.x, b.y, 20f, fillPaint)
                fillPaint.shader = null

                fillPaint.color = Color.WHITE
                canvas.drawRoundRect(b.x - 16f, b.y - 4f, b.x + 16f, b.y + 4f, 4f, 4f, fillPaint)
            }
        }

        private fun drawShockwaves(canvas: Canvas, playerX: Float, playerY: Float) {
            if (flareWaveAlpha > 0.02f) {
                strokePaint.color = Color.argb((flareWaveAlpha * 235f).toInt(), 253, 224, 71)
                strokePaint.strokeWidth = 7f * flareWaveAlpha + 2f
                canvas.drawCircle(playerX, playerY, flareWaveRadius, strokePaint)
            }
            if (evolutionFlash > 0.02f) {
                strokePaint.color = Color.argb((evolutionFlash * 240f).toInt(), 103, 232, 249)
                strokePaint.strokeWidth = 8f * evolutionFlash + 2f
                canvas.drawCircle(playerX, playerY, evolutionRingRadius, strokePaint)
            }
        }

        private fun drawSparks(canvas: Canvas) {
            for (s in sparks) {
                if (!s.active) continue
                val t = s.life / s.maxLife
                val a = ((1f - t) * 235f).toInt().coerceIn(0, 255)
                fillPaint.color = Color.argb(a, Color.red(s.color), Color.green(s.color), Color.blue(s.color))
                canvas.drawCircle(s.x, s.y, s.size * (1f - t * 0.5f), fillPaint)
            }
        }

        private fun drawBokehOrbs(canvas: Canvas) {
            val flowBoost = 0.85f + (flowMultiplier - 1) * 0.14f
            for (orb in bokehOrbs) {
                val oy = orb.yNorm * viewH + sin(animTime * 1.1f + orb.phase) * 14f
                val pulse = 0.45f + 0.55f * (0.5f + 0.5f * sin(animTime * 1.6f + orb.phase))
                val a = (pulse * 95f * flowBoost).toInt().coerceIn(12, 135)
                fillPaint.shader = RadialGradient(
                    orb.x, oy, orb.r,
                    Color.argb(a, Color.red(cBokeh), Color.green(cBokeh), Color.blue(cBokeh)),
                    Color.argb(0, Color.red(cBokeh), Color.green(cBokeh), Color.blue(cBokeh)),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(orb.x, oy, orb.r, fillPaint)
            }
            fillPaint.shader = null
        }

        private fun drawForegroundReeds(canvas: Canvas) {
            val reedOffset = (worldScroll * 1.55f) % reedSpan
            val base = viewH + 6f
            strokePaint.color = Color.argb(230, 8, 12, 26)
            fillPaint.color = Color.argb(235, 8, 12, 26)

            for (r in reeds) {
                var rx = r.x - reedOffset
                if (rx < -40f) rx += reedSpan
                if (rx > viewW + 40f) continue
                val sway = sin(animTime * 2.2f + r.x * 0.03f) * 8f
                val tipX = rx + r.lean + sway
                val tipY = base - r.height
                strokePaint.strokeWidth = 3.2f
                tempPath.reset()
                tempPath.moveTo(rx, base)
                tempPath.quadTo(rx + r.lean * 0.3f, base - r.height * 0.55f, tipX, tipY)
                canvas.drawPath(tempPath, strokePaint)

                if (r.hasCattail) {
                    canvas.drawOval(tipX - 3.8f, tipY + 6f, tipX + 3.8f, tipY + 24f, fillPaint)
                }
            }
        }

        /**
         * Dynamic top-center HIIT HUD track:
         * - STAGE_CRUISE: Harbor Lights–inspired biome title + glowing diamond track leading to Boss node
         * - BOSS_BATTLE: Dramatic glowing crimson-gold Boss Shield HP bar
         * - VICTORY_GLIDE: Tranquil emerald-cyan 12s Active Recovery countdown bar
         */
        private fun drawTopMilestoneTrack(canvas: Canvas) {
            val cx = viewW * 0.5f
            val biomeIdx = (level - 1) % biomes.size
            val biome = biomes[biomeIdx]
            val halfSpan = min(viewW * 0.20f, 220f)
            val x0 = cx - halfSpan
            val x2 = cx + halfSpan

            when (phase) {
                GamePhase.BOSS_BATTLE -> {
                    // Dramatic Boss Title + Glowing Shield Health Bar!
                    serifPaint.color = Color.parseColor("#FDA4AF")
                    serifPaint.textSize = 25f
                    canvas.drawText("☠  ${currentBossName()}  •  LVL $level", cx, 40f, serifPaint)

                    val barTop = 54f
                    val barBot = 70f
                    fillPaint.color = Color.argb(185, 15, 23, 42)
                    canvas.drawRoundRect(x0, barTop, x2, barBot, 8f, 8f, fillPaint)

                    val hpFrac = (bossHp / 100f).coerceIn(0f, 1f)
                    val fillRight = x0 + hpFrac * (halfSpan * 2f)
                    fillPaint.shader = LinearGradient(
                        x0, barTop, x2, barTop,
                        Color.parseColor("#E11D48"),
                        Color.parseColor("#F59E0B"),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRoundRect(x0, barTop, fillRight, barBot, 8f, 8f, fillPaint)
                    fillPaint.shader = null

                    strokePaint.color = Color.parseColor("#FDA4AF")
                    strokePaint.strokeWidth = 2f
                    canvas.drawRoundRect(x0, barTop, x2, barBot, 8f, 8f, strokePaint)

                    textPaint.color = Color.WHITE
                    textPaint.textSize = 11.5f
                    canvas.drawText("BOSS SHIELD ${bossHp.toInt()}%  •  PULL HARD OR FIRE POWER-UPS!", cx, 88f, textPaint)
                }

                GamePhase.VICTORY_GLIDE -> {
                    // Radiant Recovery Breather Bar
                    serifPaint.color = Color.parseColor("#A7F3D0")
                    serifPaint.textSize = 26f
                    canvas.drawText("✦  Recovery Glide  •  Next: Level $level  ✦", cx, 40f, serifPaint)

                    val barTop = 54f
                    val barBot = 68f
                    fillPaint.color = Color.argb(165, 10, 24, 42)
                    canvas.drawRoundRect(x0, barTop, x2, barBot, 8f, 8f, fillPaint)

                    val recFrac = (victoryGlideSec / 12f).coerceIn(0f, 1f)
                    fillPaint.color = Color.parseColor("#34D399")
                    canvas.drawRoundRect(x0, barTop, x0 + recFrac * (halfSpan * 2f), barBot, 8f, 8f, fillPaint)

                    textPaint.color = Color.parseColor("#A7F3D0")
                    textPaint.textSize = 11.5f
                    canvas.drawText("ACTIVE RECOVERY (LIGHT DRAG 65)  •  ${victoryGlideSec.toInt()}s", cx, 86f, textPaint)
                }

                GamePhase.STAGE_CRUISE -> {
                    // Harbor Lights–inspired serif title + glowing diamond progress line toward Boss!
                    serifPaint.color = Color.argb(235, 255, 255, 255)
                    serifPaint.textSize = 26f
                    canvas.drawText("Level $level  •  ${biome.name}", cx, 42f, serifPaint)

                    val trackY = 64f
                    val x1 = cx

                    strokePaint.color = Color.argb(85, 226, 232, 240)
                    strokePaint.strokeWidth = 2.4f
                    canvas.drawLine(x0, trackY, x2, trackY, strokePaint)

                    val prog = (stageDistanceM / stageCruiseTargetM).coerceIn(0f, 1f)
                    val fillEndX = x0 + prog * (halfSpan * 2f)
                    strokePaint.color = Color.parseColor("#FDE68A")
                    strokePaint.strokeWidth = 3.2f
                    canvas.drawLine(x0, trackY, fillEndX, trackY, strokePaint)

                    val nodes = arrayOf(
                        Triple(x0, craftStage.shortLabel, true),
                        Triple(x1, "SURGE", prog >= 0.5f),
                        Triple(x2, "☠ BOSS", prog >= 0.96f)
                    )
                    textPaint.textSize = 11.5f
                    for (idx in nodes.indices) {
                        val (nx, lbl, reached) = nodes[idx]
                        val isBossNode = idx == 2
                        val r = if (isBossNode) 8.5f else if (reached) 7.5f else 5.5f
                        val nodeCol = if (isBossNode) Color.parseColor("#FB7185") else Color.parseColor("#FDE68A")
                        if (reached || isBossNode) {
                            fillPaint.shader = RadialGradient(
                                nx, trackY, 20f,
                                Color.argb(125, Color.red(nodeCol), Color.green(nodeCol), Color.blue(nodeCol)),
                                Color.argb(0, Color.red(nodeCol), Color.green(nodeCol), Color.blue(nodeCol)),
                                Shader.TileMode.CLAMP
                            )
                            canvas.drawCircle(nx, trackY, 20f, fillPaint)
                            fillPaint.shader = null
                        }
                        tempPath.reset()
                        tempPath.moveTo(nx, trackY - r)
                        tempPath.lineTo(nx + r * 0.72f, trackY)
                        tempPath.lineTo(nx, trackY + r)
                        tempPath.lineTo(nx - r * 0.72f, trackY)
                        tempPath.close()
                        fillPaint.color = if (reached || isBossNode) nodeCol else Color.argb(145, 203, 213, 225)
                        canvas.drawPath(tempPath, fillPaint)

                        textPaint.color = if (isBossNode) Color.parseColor("#FDA4AF") else if (reached) Color.parseColor("#FDE68A") else Color.argb(150, 226, 232, 240)
                        canvas.drawText(lbl, nx, trackY + 20f, textPaint)
                    }
                }
            }
        }

        /**
         * Polar Sound–inspired circular Rhythm Flow Ring on bottom-left corner.
         */
        private fun drawFlowRingIndicator(canvas: Canvas) {
            val rx = 64f
            val ry = viewH - 64f
            val radius = 34f + flowPulse * 6f

            // Subtle dark translucent ring disc
            fillPaint.color = Color.argb(155, 8, 18, 36)
            canvas.drawCircle(rx, ry, radius + 4f, fillPaint)

            // Outer tick ring (echoing the circular visualizer in Screenshot 2!)
            val ringCol = when (flowMultiplier) {
                5 -> Color.parseColor("#FDE047")
                4 -> Color.parseColor("#5EEAD4")
                3 -> Color.parseColor("#38BDF8")
                2 -> Color.parseColor("#A7F3D0")
                else -> Color.parseColor("#94A3B8")
            }
            strokePaint.color = Color.argb(75, 226, 232, 240)
            strokePaint.strokeWidth = 3f
            canvas.drawCircle(rx, ry, radius, strokePaint)

            // Active flow progress arc
            strokePaint.color = ringCol
            strokePaint.strokeWidth = 4.5f
            tempRect.set(rx - radius, ry - radius, rx + radius, ry + radius)
            canvas.drawArc(tempRect, -90f, (flowEnergy / 100f) * 360f, false, strokePaint)

            // Reactive radial equalizer ticks around ring
            strokePaint.strokeWidth = 1.8f
            val ticks = 24
            for (i in 0 until ticks) {
                val ang = (i / ticks.toFloat()) * 6.28318f
                val pulseLen = 3f + (flowEnergy / 100f) * (5f + 5f * abs(sin(animTime * 4f + i * 0.7f)))
                val x1 = rx + cos(ang) * (radius + 3f)
                val y1 = ry + sin(ang) * (radius + 3f)
                val x2 = rx + cos(ang) * (radius + 3f + pulseLen)
                val y2 = ry + sin(ang) * (radius + 3f + pulseLen)
                strokePaint.color = Color.argb(145, Color.red(ringCol), Color.green(ringCol), Color.blue(ringCol))
                canvas.drawLine(x1, y1, x2, y2, strokePaint)
            }

            // Multiplier text inside ring
            serifPaint.color = Color.WHITE
            serifPaint.textSize = 22f
            canvas.drawText("${flowMultiplier}×", rx, ry + 5f, serifPaint)
            textPaint.color = ringCol
            textPaint.textSize = 9.5f
            canvas.drawText("FLOW", rx, ry + 18f, textPaint)
        }

        private fun drawCallouts(canvas: Canvas) {
            textPaint.textSize = 18f
            for (c in callouts) {
                if (!c.active) continue
                val a = ((1f - c.life / 1.25f) * 255f).toInt().coerceIn(0, 255)
                textPaint.color = Color.argb(a, 0, 0, 0)
                canvas.drawText(c.text, c.x + 2f, c.y + 2f, textPaint)
                textPaint.color = Color.argb(a, Color.red(c.color), Color.green(c.color), Color.blue(c.color))
                canvas.drawText(c.text, c.x, c.y, textPaint)
            }
        }

        private fun lerpColor(c1: Int, c2: Int, t: Float): Int {
            val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t).toInt().coerceIn(0, 255)
            val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t).toInt().coerceIn(0, 255)
            val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t).toInt().coerceIn(0, 255)
            return Color.rgb(r, g, b)
        }

        private fun hypot(dx: Float, dy: Float): Float = sqrt(dx * dx + dy * dy)
    }
}
