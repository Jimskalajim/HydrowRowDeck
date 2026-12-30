package com.jimyvon.rowdeck.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jimyvon.rowdeck.model.GhostState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Native OpenGL ES 2.0 3D Coral Reef Predator Chase game.
 * Zero WebView overhead, 100% hardware-accelerated on embedded Android 10 GPUs,
 * driven directly by live /dev/ttyS1 watts & SPM with toggleable dynamic drag.
 */
class PredatorChaseView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    enum class Difficulty(val label: String, val baseWatts: Float, val surgeBoost: Float) {
        CRUISE("CRUISE", 85f, 32f),
        HUNT("HUNT", 125f, 42f),
        APEX("APEX", 165f, 52f)
    }

    var onRequestDrag: ((Int) -> Unit)? = null
    var onDynamicDragToggled: ((Boolean) -> Unit)? = null

    private val glView: GLSurfaceView
    private val renderer: CoralReefRenderer

    // Native HUD views
    private val scoreText: TextView
    private val subText: TextView
    private lateinit var diffBtn: TextView
    private lateinit var dragBtn: TextView
    private val bannerText: TextView
    private val gapPill: TextView
    private val gameOverBox: LinearLayout
    private val goStatsText: TextView
    private val goSubText: TextView

    private var profileName = "Rower 1"
    private var dynamicDragEnabled = true
    private var difficulty = Difficulty.HUNT
    private var lastRequestedDrag = -1
    private var lastHudUpdateMs = 0L

    private val prefs by lazy {
        context.getSharedPreferences("rowdeck_chase_scores", Context.MODE_PRIVATE)
    }

    init {
        setBackgroundColor(Color.parseColor("#083B54"))

        renderer = CoralReefRenderer()
        glView = GLSurfaceView(context).apply {
            setEGLContextClientVersion(2)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        addView(glView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Top HUD bar
        val topHud = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(16, 12, 16, 0)
        }

        val scoreCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
            background = GradientDrawable().apply {
                setColor(Color.argb(175, 6, 36, 56))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
        }
        scoreText = TextView(context).apply {
            text = "SCORE 0"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        subText = TextView(context).apply {
            text = "BEST 0  •  WAVE 1  •  🛡 0%"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE047"))
        }
        scoreCard.addView(scoreText)
        scoreCard.addView(subText)
        topHud.addView(scoreCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        topHud.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        diffBtn = hudPill("MODE: HUNT", "#C2410C", "#FDBA74") {
            val vals = Difficulty.values()
            difficulty = vals[(difficulty.ordinal + 1) % vals.size]
            renderer.difficulty = difficulty
            diffBtn.text = "MODE: ${difficulty.label}"
            renderer.showBanner("DIFFICULTY: ${difficulty.label} (${difficulty.baseWatts.toInt()}W)", false)
        }
        topHud.addView(diffBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 10 })

        dragBtn = hudPill("DRAG: AUTO (104)", "#0F766E", "#5EEAD4") {
            dynamicDragEnabled = !dynamicDragEnabled
            lastRequestedDrag = -1
            renderer.dynamicDrag = dynamicDragEnabled
            updateDragBtnStyle(104)
            onDynamicDragToggled?.invoke(dynamicDragEnabled)
            renderer.showBanner(
                if (dynamicDragEnabled) "DYNAMIC DRAG: ON" else "DYNAMIC DRAG: MANUAL LOCK",
                false
            )
        }
        topHud.addView(dragBtn)
        addView(topHud, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // Center surge/status banner
        bannerText = TextView(context).apply {
            text = "🪸 CORAL REEF CHASE — PULL HANDLE OR TAP SIM"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(24, 9, 24, 9)
            background = GradientDrawable().apply {
                setColor(Color.argb(205, 6, 36, 56))
                cornerRadius = 99f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
        }
        addView(bannerText, LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = 84 })

        // Bottom gap + watts pill
        gapPill = TextView(context).apply {
            text = "🦈 32.0 m LEAD   •   0 W"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#4ADE80"))
            setPadding(20, 7, 20, 7)
            background = GradientDrawable().apply {
                setColor(Color.argb(185, 6, 36, 56))
                cornerRadius = 99f
                setStroke(2, Color.argb(120, 255, 255, 255))
            }
        }
        addView(gapPill, LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = 14 })

        // Game Over overlay card
        gameOverBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(44, 28, 44, 28)
            background = GradientDrawable().apply {
                setColor(Color.argb(238, 7, 35, 56))
                cornerRadius = 22f
                setStroke(3, Color.parseColor("#38BDF8"))
            }
            visibility = View.GONE
        }
        val goTitle = TextView(context).apply {
            text = "🦈 CHOMPED!"
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FB7185"))
            gravity = Gravity.CENTER
        }
        goStatsText = TextView(context).apply {
            text = "SCORE 0 • BEST 0 • WAVE 1"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE047"))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 4)
        }
        goSubText = TextView(context).apply {
            text = "0 m • Peak 0 W"
            textSize = 14f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 18)
        }
        val retryBtn = hudPill("↻  PLAY AGAIN", "#0284C7", "#67E8F9") {
            resetRun()
        }.apply {
            textSize = 16f
            setPadding(34, 12, 34, 12)
        }
        gameOverBox.addView(goTitle)
        gameOverBox.addView(goStatsText)
        gameOverBox.addView(goSubText)
        gameOverBox.addView(retryBtn)
        addView(gameOverBox, LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
    }

    private fun hudPill(label: String, bgHex: String, strokeHex: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(16, 10, 16, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 12f
                setStroke(2, Color.parseColor(strokeHex))
            }
            setOnClickListener { onClick() }
        }

    private fun updateDragBtnStyle(dragVal: Int) {
        val bg = dragBtn.background as? GradientDrawable
        if (dynamicDragEnabled) {
            dragBtn.text = "DRAG: AUTO ($dragVal)"
            bg?.setColor(Color.parseColor("#0F766E"))
            bg?.setStroke(2, Color.parseColor("#5EEAD4"))
        } else {
            dragBtn.text = "DRAG: MANUAL"
            bg?.setColor(Color.parseColor("#334155"))
            bg?.setStroke(2, Color.parseColor("#94A3B8"))
        }
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        glView.visibility = visibility
        if (visibility == View.VISIBLE) {
            glView.onResume()
        } else {
            glView.onPause()
        }
    }

    fun setProfile(name: String) {
        profileName = name
        renderer.bestScore = prefs.getInt(bestKey(name), 0)
    }

    fun isDynamicDragEnabled(): Boolean = dynamicDragEnabled

    fun resetRun() {
        gameOverBox.visibility = View.GONE
        lastRequestedDrag = -1
        renderer.resetRun()
        if (dynamicDragEnabled) {
            updateDragBtnStyle(DRAG_NORMAL)
            onRequestDrag?.invoke(DRAG_NORMAL)
        }
    }

    fun updateState(state: GhostState) {
        if (visibility != View.VISIBLE) return
        val m = state.metrics
        renderer.watts = m.watts.toFloat()
        renderer.spm = m.spm
        renderer.mps = m.metersPerSecond.toFloat()
        renderer.isRacing = state.isRacing

        // Sync HUD + drag callbacks cleanly on UI thread at ~12Hz
        val now = System.currentTimeMillis()
        if (now - lastHudUpdateMs >= 80L) {
            lastHudUpdateMs = now
            syncHudAndDrag()
        }
    }

    private fun syncHudAndDrag() {
        val sc = renderer.score.toInt()
        if (sc > renderer.bestScore) {
            renderer.bestScore = sc
            prefs.edit().putInt(bestKey(profileName), sc).apply()
        }
        scoreText.text = "SCORE $sc"
        val shieldStr = if (renderer.hasShield) "🛡 READY" else "🛡 ${renderer.shieldCharge.toInt()}%"
        subText.text = "BEST ${renderer.bestScore}  •  WAVE ${renderer.wave}  •  $shieldStr"

        val lead = renderer.leadMeters
        gapPill.text = "🦈 %.1f m LEAD   •   %d W".format(lead, renderer.watts.toInt())
        gapPill.setTextColor(
            when {
                lead < 14f -> Color.parseColor("#FB7185")
                lead < 26f -> Color.parseColor("#FDE047")
                else -> Color.parseColor("#4ADE80")
            }
        )

        if (renderer.bannerSec > 0f && !renderer.caught) {
            bannerText.visibility = View.VISIBLE
            bannerText.text = renderer.bannerMsg
            val bg = bannerText.background as? GradientDrawable
            if (renderer.bannerDanger) {
                bg?.setColor(Color.argb(225, 153, 27, 27))
                bg?.setStroke(2, Color.parseColor("#FCA5A5"))
            } else {
                bg?.setColor(Color.argb(205, 6, 36, 56))
                bg?.setStroke(2, Color.parseColor("#38BDF8"))
            }
        } else if (!renderer.running && !renderer.caught) {
            bannerText.visibility = View.VISIBLE
            bannerText.text = "🪸 CORAL REEF CHASE — PULL HANDLE OR TAP SIM"
        } else {
            bannerText.visibility = View.GONE
        }

        if (renderer.caught) {
            if (gameOverBox.visibility != View.VISIBLE) {
                goStatsText.text = "SCORE $sc  •  BEST ${renderer.bestScore}  •  WAVE ${renderer.wave}"
                goSubText.text = "%.0f m  •  Peak %d W".format(renderer.runDistanceM, renderer.peakWatts)
                gameOverBox.visibility = View.VISIBLE
            }
        } else if (gameOverBox.visibility == View.VISIBLE) {
            gameOverBox.visibility = View.GONE
        }

        if (dynamicDragEnabled) {
            val desired = renderer.desiredDrag
            if (desired != lastRequestedDrag) {
                lastRequestedDrag = desired
                updateDragBtnStyle(desired)
                onRequestDrag?.invoke(desired)
            }
        }
    }

    private fun bestKey(name: String): String = "best_${name.lowercase()}"

    // =========================================================================
    // OpenGL ES 2.0 3D Coral Reef Engine
    // =========================================================================
    private class CoralReefRenderer : GLSurfaceView.Renderer {

        @Volatile var watts = 0f
        @Volatile var spm = 0
        @Volatile var mps = 0f
        @Volatile var isRacing = false
        @Volatile var difficulty = Difficulty.HUNT
        @Volatile var dynamicDrag = true

        @Volatile var running = false
        @Volatile var caught = false
        @Volatile var leadMeters = 32f
        @Volatile var score = 0f
        @Volatile var bestScore = 0
        @Volatile var wave = 1
        @Volatile var peakWatts = 0
        @Volatile var runDistanceM = 0f
        @Volatile var shieldCharge = 0f
        @Volatile var hasShield = false
        @Volatile var desiredDrag = DRAG_NORMAL
        @Volatile var bannerMsg = "🪸 CORAL REEF CHASE — PULL TO ESCAPE!"
        @Volatile var bannerSec = 3f
        @Volatile var bannerDanger = false

        private var widthPx = 1
        private var heightPx = 1
        private var lastFrameNs = 0L
        private var animTime = 0f
        private var worldDist = 0f
        private var surgeCooldown = 18f
        private var surgeWarn = 0f
        private var surgeActive = 0f
        private var boostActive = 0f
        private var ringTimer = 6.5f
        private var ringActive = false
        private var ringZ = -48f
        private var ringTargetWatts = 115f

        private var bgProg = 0
        private var meshProg = 0
        private lateinit var quadBuf: FloatBuffer

        private lateinit var mBox: Mesh
        private lateinit var mHull: Mesh
        private lateinit var mCone: Mesh
        private lateinit var mSphere: Mesh
        private lateinit var mTorus: Mesh
        private lateinit var mFin: Mesh

        private val projMat = FloatArray(16)
        private val viewMat = FloatArray(16)
        private val modelMat = FloatArray(16)

        private data class Coral(var x: Float, var z: Float, val scale: Float, val r: Float, val g: Float, val b: Float, val kind: Int, val rot: Float)
        private data class Fish(var x: Float, val y: Float, var z: Float, val speed: Float, val r: Float, val g: Float, val b: Float)
        private data class Particle(var x: Float, var y: Float, var z: Float, var vx: Float, var vy: Float, var vz: Float, var life: Float)

        private val corals = mutableListOf<Coral>()
        private val fishes = mutableListOf<Fish>()
        private val particles = Array(32) { Particle(0f, -5f, 0f, 0f, 0f, 0f, 0f) }
        private var pCursor = 0

        init {
            val palette = arrayOf(
                floatArrayOf(1.00f, 0.36f, 0.52f), // Hot Reef Pink
                floatArrayOf(1.00f, 0.58f, 0.22f), // Tangerine Coral
                floatArrayOf(0.72f, 0.36f, 0.98f), // Orchid Purple
                floatArrayOf(0.18f, 0.88f, 0.76f), // Seafoam Aqua
                floatArrayOf(0.98f, 0.82f, 0.26f), // Sunburst Yellow
                floatArrayOf(0.96f, 0.32f, 0.32f)  // Crimson Brain Coral
            )
            val rng = Random(42)
            for (i in 0 until 40) {
                val side = if (i % 2 == 0) -1f else 1f
                val c = palette[i % palette.size]
                corals.add(
                    Coral(
                        x = side * (4.5f + rng.nextFloat() * 8.2f),
                        z = -rng.nextFloat() * 56f,
                        scale = 0.75f + rng.nextFloat() * 1.45f,
                        r = c[0], g = c[1], b = c[2],
                        kind = i % 3,
                        rot = rng.nextFloat() * 360f
                    )
                )
            }
            for (i in 0 until 14) {
                val isYellow = i % 2 == 0
                fishes.add(
                    Fish(
                        x = (rng.nextFloat() - 0.5f) * 10f,
                        y = -0.15f - rng.nextFloat() * 0.14f,
                        z = -rng.nextFloat() * 42f,
                        speed = 2f + rng.nextFloat() * 3f,
                        r = 1f, g = if (isYellow) 0.85f else 0.45f, b = if (isYellow) 0.12f else 0.15f
                    )
                )
            }
        }

        fun showBanner(msg: String, danger: Boolean) {
            bannerMsg = msg
            bannerDanger = danger
            bannerSec = 2.8f
        }

        fun resetRun() {
            running = false
            caught = false
            leadMeters = 32f
            score = 0f
            wave = 1
            peakWatts = 0
            runDistanceM = 0f
            surgeCooldown = 18f
            surgeWarn = 0f
            surgeActive = 0f
            boostActive = 0f
            ringTimer = 6.5f
            ringActive = false
            ringZ = -48f
            shieldCharge = 0f
            hasShield = false
            desiredDrag = DRAG_NORMAL
            showBanner("🪸 CORAL REEF CHASE — PULL TO ESCAPE!", false)
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glClearColor(0.03f, 0.25f, 0.36f, 1f)
            bgProg = createProgram(BG_VS, BG_FS)
            meshProg = createProgram(MESH_VS, MESH_FS)
            quadBuf = toFloatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            mBox = buildBox()
            mHull = buildHull()
            mCone = buildCone(7)
            mSphere = buildSphere(6, 9)
            mTorus = buildTorus(1.85f, 0.17f, 22, 8)
            mFin = buildFin()
            lastFrameNs = System.nanoTime()
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            widthPx = max(1, width)
            heightPx = max(1, height)
            GLES20.glViewport(0, 0, widthPx, heightPx)
        }

        override fun onDrawFrame(gl: GL10?) {
            val now = System.nanoTime()
            val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1e9f).coerceIn(0.004f, 0.05f)
            lastFrameNs = now

            stepGame(dt)
            renderScene()
        }

        private fun stepGame(dt: Float) {
            animTime += dt
            if (bannerSec > 0f) bannerSec = max(0f, bannerSec - dt)

            val scrollStep = (if (running) max(5.5f, mps * 3.8f + if (boostActive > 0f) 7f else 0f) else 3.0f) * dt
            for (c in corals) {
                c.z += scrollStep
                if (c.z > 8f) {
                    c.z = -54f - Random.nextFloat() * 10f
                    val side = if (c.x < 0f) -1f else 1f
                    c.x = side * (4.4f + Random.nextFloat() * 8.2f)
                }
            }
            for (f in fishes) {
                f.z += scrollStep * 0.75f + f.speed * dt
                f.x += sin(animTime * 2.4f + f.z) * dt * 0.75f
                if (f.z > 7f) {
                    f.z = -44f - Random.nextFloat() * 8f
                    f.x = (Random.nextFloat() - 0.5f) * 10f
                }
            }
            for (p in particles) {
                if (p.life > 0f) {
                    p.x += p.vx * dt; p.y += p.vy * dt; p.z += p.vz * dt
                    p.vy -= 4.8f * dt
                    p.life -= dt * 1.6f
                }
            }

            if (caught) {
                worldDist += dt * 1.4f
                return
            }

            if (!running) {
                worldDist += dt * 2.2f
                if (watts >= 15f || isRacing) {
                    running = true
                    showBanner("🦈 OUTRUN THE REEF SHARK!", false)
                }
                return
            }

            val w = watts
            if (w > peakWatts) peakWatts = w.toInt()
            val boatSpeed = max(2.2f, mps * 2.4f + if (boostActive > 0f) 4.5f else 0f)
            worldDist += boatSpeed * dt
            runDistanceM += max(0f, mps) * dt

            // Surge cycle
            if (surgeActive > 0f) {
                surgeActive -= dt
                if (surgeActive <= 0f) {
                    wave++
                    score += 250f
                    surgeCooldown = max(14f, 24f - wave * 1.2f)
                    showBanner("🌴 WAVE ${wave - 1} SURVIVED! +250", false)
                }
            } else if (surgeWarn > 0f) {
                surgeWarn -= dt
                if (surgeWarn <= 0f) {
                    surgeActive = 8.5f
                    showBanner("⚡ SHARK SURGE! SPRINT NOW!", true)
                }
            } else {
                surgeCooldown -= dt
                if (surgeCooldown <= 0f) {
                    surgeWarn = 3.0f
                    showBanner("⚠ REEF SHARK SURGING SOON!", true)
                }
            }

            // Boost rings
            if (boostActive > 0f) boostActive = max(0f, boostActive - dt)
            if (ringActive) {
                ringZ += (boatSpeed * 1.9f + 5.5f) * dt
                if (abs(ringZ - (-1.2f)) < 1.4f && w >= ringTargetWatts) {
                    ringActive = false
                    boostActive = 4.5f
                    score += 150f
                    leadMeters = min(60f, leadMeters + 5.5f)
                    showBanner("⚡ TURBO REEF BOOST! +150", false)
                }
                if (ringZ > 8f) ringActive = false
            } else {
                ringTimer -= dt
                if (ringTimer <= 0f) {
                    ringActive = true
                    ringZ = -52f
                    ringTargetWatts = min(210f, difficulty.baseWatts * 0.9f + wave * 5f)
                    ringTimer = 12.5f
                }
            }

            // Predator physics
            val predW = difficulty.baseWatts + (wave - 1) * 7f + if (surgeActive > 0f) difficulty.surgeBoost else 0f
            val effW = w + (if (boostActive > 0f) 48f else 0f) + (if (spm >= 26) 8f else 0f)
            val rate = ((effW - predW) / 22f).coerceIn(-6.5f, 5.5f)
            leadMeters = (leadMeters + rate * dt).coerceIn(0f, 60f)

            if (!hasShield && leadMeters >= 42f && w >= difficulty.baseWatts) {
                shieldCharge = min(100f, shieldCharge + dt * 15f)
                if (shieldCharge >= 100f) {
                    hasShield = true
                    showBanner("🛡 REEF SHIELD CHARGED!", false)
                }
            }

            val mult = when {
                leadMeters >= 42f -> 2.0f
                leadMeters >= 24f -> 1.4f
                else -> 1.0f
            }
            if (w > 10f) score += w * 0.14f * mult * dt

            if (leadMeters <= 0.1f) {
                if (hasShield) {
                    hasShield = false
                    shieldCharge = 0f
                    leadMeters = 22f
                    surgeActive = 0f
                    showBanner("🛡 SHIELD BLOCKED BITE!", false)
                } else {
                    caught = true
                    running = false
                    desiredDrag = DRAG_NORMAL
                    return
                }
            }

            desiredDrag = when {
                boostActive > 0f -> DRAG_BOOST
                surgeActive > 0f || leadMeters < 14f -> DRAG_STORM
                else -> DRAG_NORMAL
            }

            // Wake spray particles
            if (Random.nextFloat() < 0.72f) {
                val side = if (Random.nextBoolean()) -1f else 1f
                val p = particles[pCursor++ % particles.size]
                p.x = side * (0.45f + Random.nextFloat() * 0.3f)
                p.y = 0.12f
                p.z = 0.7f
                p.vx = side * (0.8f + Random.nextFloat())
                p.vy = 1.4f + Random.nextFloat()
                p.vz = 2.8f
                p.life = 1.0f
            }
        }

        private fun renderScene() {
            val aspect = widthPx.toFloat() / max(1, heightPx)
            val surgeAmt = when {
                surgeActive > 0f -> 1.0f
                surgeWarn > 0f -> 0.45f
                else -> 0.0f
            }

            // 1. Tropical Coral Lagoon Sky & Caustic Ocean Backdrop
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glUseProgram(bgProg)
            val aPosBg = GLES20.glGetAttribLocation(bgProg, "aPos")
            GLES20.glEnableVertexAttribArray(aPosBg)
            GLES20.glVertexAttribPointer(aPosBg, 2, GLES20.GL_FLOAT, false, 0, quadBuf)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uTime"), animTime)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uDist"), worldDist)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uAspect"), aspect)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uSurge"), surgeAmt)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uBoost"), if (boostActive > 0f) 1f else 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uHorizon"), 0.56f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // 2. 3D Lit Coral Reef, Boat, Shark & Rings
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glUseProgram(meshProg)

            val fov = if (boostActive > 0f) 64f else 56f
            Matrix.perspectiveM(projMat, 0, fov, aspect, 0.2f, 90f)
            val shake = if (surgeActive > 0f) sin(animTime * 34f) * 0.06f else 0f
            Matrix.setLookAtM(viewMat, 0, 0.65f + shake, 2.55f + shake * 0.5f, 6.2f, 0f, 0.45f, -10f, 0f, 1f, 0f)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProg, "uProj"), 1, false, projMat, 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProg, "uView"), 1, false, viewMat, 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(meshProg, "uSurge"), surgeAmt)

            // Corals
            for (c in corals) {
                val s = c.scale
                drawMesh(mSphere, trs(c.x, -0.35f, c.z, 0f, c.rot, 0f, s * 1.1f, s * 0.65f, s * 1.1f), 0.84f, 0.78f, 0.66f)
                when (c.kind) {
                    0 -> {
                        drawMesh(mCone, trs(c.x, 0f, c.z, 10f, c.rot, 12f, s * 0.42f, s * 1.55f, s * 0.42f), c.r, c.g, c.b, c.r * 0.12f, c.g * 0.12f, c.b * 0.12f)
                        drawMesh(mCone, trs(c.x + s * 0.35f, -0.05f, c.z + 0.2f, -12f, c.rot + 40f, -15f, s * 0.32f, s * 1.2f, s * 0.32f), c.r, c.g, c.b)
                    }
                    1 -> {
                        drawMesh(mSphere, trs(c.x, 0.25f * s, c.z, 0f, c.rot, 0f, s * 0.85f, s * 0.58f, s * 0.85f), c.r, c.g, c.b, c.r * 0.1f, c.g * 0.1f, c.b * 0.1f)
                    }
                    else -> {
                        drawMesh(mCone, trs(c.x, -0.05f, c.z, 12f, c.rot, -14f, s * 0.28f, s * 1.8f, s * 0.28f), c.r, c.g, c.b)
                        drawMesh(mCone, trs(c.x - s * 0.3f, -0.05f, c.z - 0.15f, -10f, c.rot + 80f, 16f, s * 0.25f, s * 1.4f, s * 0.25f), c.r, c.g, c.b)
                    }
                }
            }

            // Tropical Reef Fish
            for (f in fishes) {
                val wag = sin(animTime * 14f + f.z) * 14f
                drawMesh(mSphere, trs(f.x, f.y, f.z, 0f, wag, 0f, 0.12f, 0.16f, 0.34f), f.r, f.g, f.b, 0.15f, 0.10f, 0f)
            }

            // Spinning 3D Boost Gate
            if (ringActive) {
                val ready = watts >= ringTargetWatts
                if (ready) {
                    drawMesh(mTorus, trs(0f, 1.45f, ringZ, 0f, 0f, animTime * 80f, 1f, 1f, 1f), 0.15f, 0.98f, 0.98f, 0.15f, 0.55f, 0.65f)
                } else {
                    drawMesh(mTorus, trs(0f, 1.45f, ringZ, 0f, 0f, animTime * 80f, 1f, 1f, 1f), 1.0f, 0.78f, 0.18f, 0.45f, 0.28f, 0.02f)
                }
            }

            // Player 3D Racing Shell + Animated Rower + Sweeping Twin Oars
            val strokePhase = animTime * (3.2f + spm * 0.14f)
            val bob = sin(strokePhase) * 0.07f
            val pitchDeg = cos(strokePhase) * 2.5f
            if (boostActive > 0f) {
                drawMesh(mHull, trs(0f, 0.08f + bob, -1.2f, pitchDeg, 0f, 0f, 1.05f, 1f, 1.05f), 0.22f, 0.92f, 1.0f, 0.08f, 0.35f, 0.45f)
            } else {
                drawMesh(mHull, trs(0f, 0.08f + bob, -1.2f, pitchDeg, 0f, 0f, 1.05f, 1f, 1.05f), 0.98f, 0.99f, 1.0f, 0.02f, 0.04f, 0.06f)
            }
            // Coral racing stripe
            drawMesh(mBox, trs(0f, 0.26f + bob, -1.35f, pitchDeg, 0f, 0f, 0.12f, 0.05f, 1.35f), 1.0f, 0.42f, 0.35f)
            // Rower
            val leanDeg = sin(strokePhase) * 16f
            val leanRad = sin(strokePhase) * 0.28f
            drawMesh(mBox, trs(0f, 0.68f + bob, -1.15f + leanRad * 0.2f, leanDeg, 0f, 0f, 0.22f, 0.34f, 0.14f), 0.08f, 0.62f, 0.78f)
            drawMesh(mSphere, trs(0f, 1.16f + bob, -1.12f + leanRad * 0.32f, 0f, 0f, 0f, 0.16f, 0.18f, 0.16f), 0.96f, 0.78f, 0.66f)
            // Twin sweeping oars
            val oarYawDeg = sin(strokePhase) * 32f
            val oarZOff = sin(strokePhase) * 0.18f
            drawMesh(mBox, trs(-1.15f, 0.26f + bob, -1.1f + oarZOff, 0f, oarYawDeg, 9f, 1.15f, 0.035f, 0.05f), 0.98f, 0.85f, 0.35f)
            drawMesh(mBox, trs(1.15f, 0.26f + bob, -1.1f - oarZOff, 0f, -oarYawDeg, -9f, 1.15f, 0.035f, 0.05f), 0.98f, 0.85f, 0.35f)

            // Shield bubble
            if (hasShield) {
                drawMesh(mSphere, trs(0f, 0.55f + bob, -1.2f, 0f, animTime * 45f, 0f, 1.45f, 0.95f, 2.55f), 0.22f, 0.92f, 1.0f, 0.1f, 0.4f, 0.5f, 0.22f)
            }

            // 3D Reef Shark pursuing behind stern
            val leadFrac = (leadMeters / 60f).coerceIn(0f, 1f)
            val sharkZ = 1.05f + leadFrac * 3.45f
            val sharkWeave = sin(animTime * (if (surgeActive > 0f) 7.5f else 3.6f)) * (0.45f - leadFrac * 0.15f)
            val sR = if (surgeActive > 0f) 0.85f else 0.24f
            val sG = if (surgeActive > 0f) 0.22f else 0.38f
            val sB = if (surgeActive > 0f) 0.24f else 0.48f
            val eR = if (surgeActive > 0f) 0.35f else 0.02f
            val eG = if (surgeActive > 0f) 0.04f else 0.06f
            val eB = if (surgeActive > 0f) 0.04f else 0.10f
            drawMesh(mSphere, trs(sharkWeave, -0.10f, sharkZ, 0f, -sharkWeave * 14f, 0f, 0.52f, 0.36f, 1.45f), sR, sG, sB, eR, eG, eB)
            drawMesh(mFin, trs(sharkWeave, 0.12f, sharkZ + 0.1f, 0f, -sharkWeave * 14f, 0f, 0.82f, 0.72f, 0.82f), sR, sG, sB, eR, eG, eB)
            val tailWag = sin(animTime * (if (surgeActive > 0f) 15f else 8f)) * 24f
            drawMesh(mFin, trs(sharkWeave + sin(animTime * 8f) * 0.14f, 0.02f, sharkZ + 1.45f, 0f, tailWag, 0f, 0.42f, 0.58f, 0.42f), sR, sG, sB, eR, eG, eB)

            // Sparkling wake spray particles
            for (p in particles) {
                if (p.life > 0f) {
                    val ps = 0.06f + p.life * 0.08f
                    drawMesh(mSphere, trs(p.x, p.y, p.z, 0f, 0f, 0f, ps, ps, ps), 0.95f, 0.99f, 1.0f, 0.2f, 0.3f, 0.35f, p.life * 0.85f)
                }
            }
        }

        private fun trs(
            tx: Float, ty: Float, tz: Float,
            rxDeg: Float, ryDeg: Float, rzDeg: Float,
            sx: Float, sy: Float, sz: Float
        ): FloatArray {
            Matrix.setIdentityM(modelMat, 0)
            Matrix.translateM(modelMat, 0, tx, ty, tz)
            if (ryDeg != 0f) Matrix.rotateM(modelMat, 0, ryDeg, 0f, 1f, 0f)
            if (rxDeg != 0f) Matrix.rotateM(modelMat, 0, rxDeg, 1f, 0f, 0f)
            if (rzDeg != 0f) Matrix.rotateM(modelMat, 0, rzDeg, 0f, 0f, 1f)
            Matrix.scaleM(modelMat, 0, sx, sy, sz)
            return modelMat
        }

        private fun drawMesh(
            mesh: Mesh,
            model: FloatArray,
            r: Float, g: Float, b: Float,
            er: Float = 0f, eg: Float = 0f, eb: Float = 0f,
            alpha: Float = 1f
        ) {
            val aPos = GLES20.glGetAttribLocation(meshProg, "aPos")
            val aNorm = GLES20.glGetAttribLocation(meshProg, "aNorm")
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, mesh.vBuf)
            GLES20.glEnableVertexAttribArray(aNorm)
            GLES20.glVertexAttribPointer(aNorm, 3, GLES20.GL_FLOAT, false, 0, mesh.nBuf)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProg, "uModel"), 1, false, model, 0)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(meshProg, "uColor"), r, g, b)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(meshProg, "uEmissive"), er, eg, eb)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(meshProg, "uAlpha"), alpha)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.count)
        }

        private class Mesh(val vBuf: FloatBuffer, val nBuf: FloatBuffer, val count: Int)

        private fun toFloatBuffer(arr: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(arr)
                position(0)
            }

        private fun pushTri(v: MutableList<Float>, n: MutableList<Float>, a: FloatArray, b: FloatArray, c: FloatArray) {
            val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
            val vx = c[0] - a[0]; val vy = c[1] - a[1]; val vz = c[2] - a[2]
            var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
            val len = sqrt((nx * nx + ny * ny + nz * nz).toDouble()).toFloat().coerceAtLeast(1e-5f)
            nx /= len; ny /= len; nz /= len
            v.add(a[0]); v.add(a[1]); v.add(a[2])
            v.add(b[0]); v.add(b[1]); v.add(b[2])
            v.add(c[0]); v.add(c[1]); v.add(c[2])
            repeat(3) { n.add(nx); n.add(ny); n.add(nz) }
        }

        private fun makeMesh(v: List<Float>, n: List<Float>) =
            Mesh(toFloatBuffer(v.toFloatArray()), toFloatBuffer(n.toFloatArray()), v.size / 3)

        private fun buildBox(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val faces = arrayOf(
                arrayOf(floatArrayOf(-1f,-1f, 1f), floatArrayOf( 1f,-1f, 1f), floatArrayOf( 1f, 1f, 1f), floatArrayOf(-1f, 1f, 1f)),
                arrayOf(floatArrayOf( 1f,-1f,-1f), floatArrayOf(-1f,-1f,-1f), floatArrayOf(-1f, 1f,-1f), floatArrayOf( 1f, 1f,-1f)),
                arrayOf(floatArrayOf(-1f, 1f, 1f), floatArrayOf( 1f, 1f, 1f), floatArrayOf( 1f, 1f,-1f), floatArrayOf(-1f, 1f,-1f)),
                arrayOf(floatArrayOf(-1f,-1f,-1f), floatArrayOf( 1f,-1f,-1f), floatArrayOf( 1f,-1f, 1f), floatArrayOf(-1f,-1f, 1f)),
                arrayOf(floatArrayOf( 1f,-1f, 1f), floatArrayOf( 1f,-1f,-1f), floatArrayOf( 1f, 1f,-1f), floatArrayOf( 1f, 1f, 1f)),
                arrayOf(floatArrayOf(-1f,-1f,-1f), floatArrayOf(-1f,-1f, 1f), floatArrayOf(-1f, 1f, 1f), floatArrayOf(-1f, 1f,-1f))
            )
            for (f in faces) { pushTri(v, n, f[0], f[1], f[2]); pushTri(v, n, f[0], f[2], f[3]) }
            return makeMesh(v, n)
        }

        private fun buildHull(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val bow = floatArrayOf(0f, 0.22f, -2.5f)
            val stern = floatArrayOf(0f, 0.14f, 2.2f)
            val mTL = floatArrayOf(-0.46f, 0.22f, 0f); val mTR = floatArrayOf(0.46f, 0.22f, 0f)
            val mBL = floatArrayOf(-0.30f, -0.22f, 0f); val mBR = floatArrayOf(0.30f, -0.22f, 0f)
            pushTri(v, n, bow, mTL, mTR); pushTri(v, n, stern, mTR, mTL)
            pushTri(v, n, bow, mBL, mTL); pushTri(v, n, bow, mTR, mBR)
            pushTri(v, n, stern, mTL, mBL); pushTri(v, n, stern, mBR, mTR)
            pushTri(v, n, bow, mBR, mBL); pushTri(v, n, stern, mBL, mBR)
            return makeMesh(v, n)
        }

        private fun buildCone(segs: Int): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val apex = floatArrayOf(0f, 1f, 0f)
            for (i in 0 until segs) {
                val a0 = (i.toDouble() / segs) * 2.0 * PI
                val a1 = ((i + 1).toDouble() / segs) * 2.0 * PI
                pushTri(v, n, apex, floatArrayOf(cos(a1).toFloat(), 0f, sin(a1).toFloat()), floatArrayOf(cos(a0).toFloat(), 0f, sin(a0).toFloat()))
            }
            return makeMesh(v, n)
        }

        private fun buildSphere(lat: Int, lon: Int): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            fun pt(t: Double, p: Double) = floatArrayOf((sin(t) * cos(p)).toFloat(), cos(t).toFloat(), (sin(t) * sin(p)).toFloat())
            for (i in 0 until lat) {
                val t0 = (i.toDouble() / lat) * PI; val t1 = ((i + 1).toDouble() / lat) * PI
                for (j in 0 until lon) {
                    val p0 = (j.toDouble() / lon) * 2.0 * PI; val p1 = ((j + 1).toDouble() / lon) * 2.0 * PI
                    val a = pt(t0, p0); val b = pt(t1, p0); val c = pt(t1, p1); val d = pt(t0, p1)
                    pushTri(v, n, a, b, c); pushTri(v, n, a, c, d)
                }
            }
            return makeMesh(v, n)
        }

        private fun buildTorus(R: Float, r: Float, maj: Int, minS: Int): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            fun pt(u: Double, w: Double) = floatArrayOf(
                ((R + r * cos(w)) * cos(u)).toFloat(),
                ((R + r * cos(w)) * sin(u)).toFloat(),
                (r * sin(w)).toFloat()
            )
            for (i in 0 until maj) {
                val u0 = (i.toDouble() / maj) * 2.0 * PI; val u1 = ((i + 1).toDouble() / maj) * 2.0 * PI
                for (j in 0 until minS) {
                    val w0 = (j.toDouble() / minS) * 2.0 * PI; val w1 = ((j + 1).toDouble() / minS) * 2.0 * PI
                    val a = pt(u0, w0); val b = pt(u1, w0); val c = pt(u1, w1); val d = pt(u0, w1)
                    pushTri(v, n, a, b, c); pushTri(v, n, a, c, d)
                }
            }
            return makeMesh(v, n)
        }

        private fun buildFin(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val tip = floatArrayOf(0f, 1.45f, 0.35f)
            val fL = floatArrayOf(-0.14f, 0f, -0.7f); val fR = floatArrayOf(0.14f, 0f, -0.7f)
            val bL = floatArrayOf(-0.12f, 0f, 0.65f); val bR = floatArrayOf(0.12f, 0f, 0.65f)
            pushTri(v, n, tip, fL, bL); pushTri(v, n, tip, bR, fR)
            pushTri(v, n, tip, fR, fL); pushTri(v, n, tip, bL, bR)
            return makeMesh(v, n)
        }

        private fun compileShader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            return s
        }

        private fun createProgram(vs: String, fs: String): Int {
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, compileShader(GLES20.GL_VERTEX_SHADER, vs))
            GLES20.glAttachShader(p, compileShader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(p)
            return p
        }
    }

    companion object {
        private const val DRAG_BOOST = 75
        private const val DRAG_NORMAL = 104
        private const val DRAG_STORM = 155

        private const val BG_VS = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.999, 1.0);
            }
        """

        private const val BG_FS = """
            precision mediump float;
            varying vec2 vUv;
            uniform float uTime;
            uniform float uDist;
            uniform float uAspect;
            uniform float uSurge;
            uniform float uBoost;
            uniform float uHorizon;

            float hash(vec2 p) {
                return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
            }
            float noise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                f = f * f * (3.0 - 2.0 * f);
                return mix(
                    mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x),
                    mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x),
                    f.y
                );
            }
            float fbm(vec2 p) {
                float v = 0.0;
                float a = 0.5;
                for (int i = 0; i < 3; i++) {
                    v += a * noise(p);
                    p *= 2.02;
                    a *= 0.5;
                }
                return v;
            }

            void main() {
                vec2 uv = vUv;
                float h = uHorizon;
                if (uv.y >= h) {
                    float sy = (uv.y - h) / (1.0 - h);
                    vec3 skyTop = mix(vec3(0.04, 0.48, 0.88), vec3(0.20, 0.16, 0.34), uSurge * 0.5);
                    vec3 skyMid = mix(vec3(0.28, 0.80, 0.96), vec3(0.56, 0.32, 0.42), uSurge * 0.45);
                    vec3 skyHor = mix(vec3(0.76, 0.97, 0.98), vec3(0.95, 0.56, 0.46), uSurge * 0.45);
                    vec3 col = mix(skyHor, mix(skyMid, skyTop, smoothstep(0.15, 0.95, sy)), smoothstep(0.0, 0.65, sy));

                    vec2 sunPos = vec2(0.68, h + 0.24);
                    vec2 dSun = (uv - sunPos) * vec2(uAspect, 1.0);
                    float sunDist = length(dSun);
                    col += vec3(1.0, 0.95, 0.78) * exp(-sunDist * 7.5) * 0.65;
                    col += vec3(1.0, 0.99, 0.92) * smoothstep(0.055, 0.032, sunDist);

                    vec2 cUv = vec2((uv.x - 0.5) * uAspect * 1.4 + uTime * 0.015, sy * 2.2);
                    float cl = fbm(cUv * vec2(1.4, 2.5));
                    float cloudMask = smoothstep(0.48, 0.74, cl) * smoothstep(0.02, 0.25, sy) * smoothstep(0.95, 0.4, sy);
                    vec3 cloudCol = mix(vec3(1.0, 0.99, 0.97), vec3(0.98, 0.80, 0.78), uSurge * 0.4);
                    col = mix(col, cloudCol, cloudMask * 0.78);

                    float isl1 = exp(-pow((uv.x - 0.22) * 8.5, 2.0)) * 0.068 + exp(-pow((uv.x - 0.28) * 14.0, 2.0)) * 0.038;
                    float isl2 = exp(-pow((uv.x - 0.82) * 7.5, 2.0)) * 0.058 + exp(-pow((uv.x - 0.76) * 15.0, 2.0)) * 0.030;
                    float islH = max(isl1, isl2);
                    if (sy < islH) {
                        float shade = smoothstep(0.0, islH, sy);
                        vec3 islCol = mix(vec3(0.11, 0.54, 0.52), vec3(0.18, 0.68, 0.46), shade);
                        col = mix(islCol, skyHor, 0.30);
                    }
                    gl_FragColor = vec4(col, 1.0);
                    return;
                }

                float depth = max(0.006, h - uv.y);
                float z = 0.42 / depth;
                float x = (uv.x - 0.5) * uAspect * z;
                vec2 wPos = vec2(x, z + uDist * 0.55);

                float w1 = sin(wPos.x * 1.9 + uTime * 2.2) * cos(wPos.y * 1.4 - uTime * 1.7);
                float w2 = sin((wPos.x * 3.1 - wPos.y * 2.6) + uTime * 3.1) * 0.5;
                float wave = (w1 + w2) * 0.5;

                float c1 = abs(sin(wPos.x * 2.4 + sin(wPos.y * 1.8 + uTime * 1.6)) * cos(wPos.y * 2.1 - uTime * 1.3));
                float c2 = abs(sin(wPos.x * 3.7 - uTime * 1.9 + cos(wPos.y * 2.9)));
                float caustics = pow(1.0 - min(c1, c2), 4.0) * smoothstep(26.0, 2.0, z);

                float channelMask = smoothstep(5.5, 1.2, abs(x));
                vec3 deepCol = vec3(0.01, 0.38, 0.60);
                vec3 shallowCol = vec3(0.04, 0.80, 0.84);
                vec3 sandTint = vec3(0.30, 0.90, 0.82);
                vec3 waterCol = mix(deepCol, shallowCol, channelMask * 0.78 + 0.15);
                waterCol = mix(waterCol, sandTint, caustics * 0.40);

                float reefEdge = smoothstep(2.2, 5.2, abs(x)) * smoothstep(14.0, 2.5, z);
                float reefPatch = smoothstep(0.45, 0.85, fbm(wPos * 0.45));
                vec3 reefGlow = mix(vec3(0.96, 0.40, 0.56), vec3(0.98, 0.66, 0.25), sin(wPos.y * 0.4) * 0.5 + 0.5);
                waterCol = mix(waterCol, reefGlow, reefEdge * reefPatch * 0.32);

                float glint = exp(-abs(uv.x - 0.68) * 14.0) * smoothstep(0.32, 0.85, wave * 0.5 + 0.5) * smoothstep(0.0, 0.25, depth);
                waterCol += vec3(1.0, 0.98, 0.86) * glint * 0.75;

                float foam = smoothstep(0.62, 0.95, wave * 0.5 + 0.5) * smoothstep(18.0, 1.5, z);
                waterCol = mix(waterCol, vec3(0.92, 0.99, 1.0), foam * 0.26);

                if (uBoost > 0.01) {
                    float streak = smoothstep(0.65, 0.98, sin(x * 7.0) * sin(wPos.y * 0.9 - uTime * 9.0));
                    waterCol += vec3(0.2, 0.92, 1.0) * streak * uBoost * 0.35;
                }

                float fog = smoothstep(0.0, 0.14, depth);
                vec3 horCol = mix(vec3(0.68, 0.95, 0.97), vec3(0.92, 0.56, 0.48), uSurge * 0.4);
                waterCol = mix(horCol, waterCol, fog);
                gl_FragColor = vec4(waterCol, 1.0);
            }
        """

        private const val MESH_VS = """
            attribute vec3 aPos;
            attribute vec3 aNorm;
            uniform mat4 uProj;
            uniform mat4 uView;
            uniform mat4 uModel;
            varying vec3 vNorm;
            varying vec3 vWorld;
            void main() {
                vec4 wp = uModel * vec4(aPos, 1.0);
                vWorld = wp.xyz;
                vNorm = normalize((uModel * vec4(aNorm, 0.0)).xyz);
                gl_Position = uProj * uView * wp;
            }
        """

        private const val MESH_FS = """
            precision mediump float;
            varying vec3 vNorm;
            varying vec3 vWorld;
            uniform vec3 uColor;
            uniform vec3 uEmissive;
            uniform float uAlpha;
            uniform float uSurge;
            void main() {
                vec3 N = normalize(vNorm);
                vec3 L = normalize(vec3(0.55, 0.85, -0.45));
                float diff = max(dot(N, L), 0.0);
                float hemi = N.y * 0.5 + 0.5;
                vec3 skyAmb = mix(vec3(0.10, 0.48, 0.56), vec3(0.85, 0.96, 1.0), hemi);
                vec3 col = uColor * (skyAmb * 0.52 + vec3(1.0, 0.97, 0.88) * diff * 0.85) + uEmissive;

                vec3 V = normalize(vec3(0.65, 2.55, 6.2) - vWorld);
                vec3 H = normalize(L + V);
                float spec = pow(max(dot(N, H), 0.0), 24.0);
                col += vec3(1.0, 0.98, 0.90) * spec * 0.45;

                float dist = length(vWorld.xz);
                float fog = smoothstep(14.0, 56.0, dist);
                vec3 fogCol = mix(vec3(0.68, 0.95, 0.97), vec3(0.92, 0.56, 0.48), uSurge * 0.4);
                col = mix(col, fogCol, fog);
                gl_FragColor = vec4(col, uAlpha);
            }
        """
    }
}
