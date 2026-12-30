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
 * Smooth-shaded sculpted 3D meshes (racing shell with riggers & oar blades,
 * articulated tiger/reef shark with dorsal/pectoral/forked tail fins,
 * palm islets, multi-tier coral reefs, V-wake foam ribbons, and procedural shaders).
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
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        addView(glView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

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
    // High-Polish OpenGL ES 2.0 3D Coral Reef Engine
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

        // Smooth sculpted 3D meshes
        private lateinit var mSphere: Mesh
        private lateinit var mCylinder: Mesh
        private lateinit var mCone: Mesh
        private lateinit var mBox: Mesh
        private lateinit var mTorus: Mesh
        private lateinit var mBoatHull: Mesh
        private lateinit var mSharkBody: Mesh
        private lateinit var mSharkDorsal: Mesh
        private lateinit var mSharkTail: Mesh
        private lateinit var mPalmFrond: Mesh
        private lateinit var mWake: Mesh

        private val projMat = FloatArray(16)
        private val viewMat = FloatArray(16)
        private val modelMat = FloatArray(16)

        private data class CoralCluster(
            var x: Float, var z: Float, val scale: Float,
            val r: Float, val g: Float, val b: Float,
            val r2: Float, val g2: Float, val b2: Float,
            val kind: Int, val rot: Float
        )
        private data class PalmIslet(var x: Float, var z: Float, val scale: Float, val rot: Float)
        private data class ReefFish(var x: Float, var y: Float, var z: Float, val speed: Float, val r: Float, val g: Float, val b: Float)
        private data class Particle(var x: Float, var y: Float, var z: Float, var vx: Float, var vy: Float, var vz: Float, var life: Float)

        private val corals = mutableListOf<CoralCluster>()
        private val islets = mutableListOf<PalmIslet>()
        private val fishes = mutableListOf<ReefFish>()
        private val particles = Array(44) { Particle(0f, -5f, 0f, 0f, 0f, 0f, 0f) }
        private var pCursor = 0

        init {
            val palette = arrayOf(
                floatArrayOf(1.00f, 0.34f, 0.52f), // Hot Reef Pink
                floatArrayOf(1.00f, 0.54f, 0.18f), // Tangerine Staghorn
                floatArrayOf(0.70f, 0.32f, 0.96f), // Reef Orchid
                floatArrayOf(0.14f, 0.86f, 0.74f), // Seafoam Aqua
                floatArrayOf(0.99f, 0.80f, 0.22f), // Sunburst Gold
                floatArrayOf(0.96f, 0.30f, 0.36f)  // Crimson Coral
            )
            val rng = Random(77)
            for (i in 0 until 44) {
                val side = if (i % 2 == 0) -1f else 1f
                val c1 = palette[i % palette.size]
                val c2 = palette[(i + 2) % palette.size]
                corals.add(
                    CoralCluster(
                        x = side * (4.3f + rng.nextFloat() * 8.5f),
                        z = -rng.nextFloat() * 62f,
                        scale = 0.85f + rng.nextFloat() * 1.45f,
                        r = c1[0], g = c1[1], b = c1[2],
                        r2 = c2[0], g2 = c2[1], b2 = c2[2],
                        kind = i % 3,
                        rot = rng.nextFloat() * 360f
                    )
                )
            }
            for (i in 0 until 8) {
                val side = if (i % 2 == 0) -1f else 1f
                islets.add(
                    PalmIslet(
                        x = side * (11.5f + rng.nextFloat() * 6.5f),
                        z = -8f - i * 8.5f,
                        scale = 0.9f + rng.nextFloat() * 0.55f,
                        rot = rng.nextFloat() * 360f
                    )
                )
            }
            for (i in 0 until 18) {
                val col = when (i % 3) {
                    0 -> floatArrayOf(1.0f, 0.86f, 0.10f) // Yellow Tang
                    1 -> floatArrayOf(1.0f, 0.45f, 0.12f) // Clownfish Orange
                    else -> floatArrayOf(0.18f, 0.72f, 1.0f) // Blue Tang
                }
                fishes.add(
                    ReefFish(
                        x = (rng.nextFloat() - 0.5f) * 10f,
                        y = -0.14f - rng.nextFloat() * 0.15f,
                        z = -rng.nextFloat() * 46f,
                        speed = 2.2f + rng.nextFloat() * 3.0f,
                        r = col[0], g = col[1], b = col[2]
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
            mSphere = buildSmoothSphere(12, 16)
            mCylinder = buildSmoothCylinder(12)
            mCone = buildSmoothCone(12)
            mBox = buildBox()
            mTorus = buildSmoothTorus(1.85f, 0.17f, 28, 12)
            mBoatHull = buildSculptedBoatHull()
            mSharkBody = buildSculptedSharkBody()
            mSharkDorsal = buildSculptedFin(1.35f, 0.55f, 0.11f)
            mSharkTail = buildForkedTail()
            mPalmFrond = buildPalmFrond()
            mWake = buildWakeRibbon()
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
                if (c.z > 9f) {
                    c.z = -58f - Random.nextFloat() * 10f
                    val side = if (c.x < 0f) -1f else 1f
                    c.x = side * (4.3f + Random.nextFloat() * 8.5f)
                }
            }
            for (isl in islets) {
                isl.z += scrollStep * 0.85f
                if (isl.z > 10f) {
                    isl.z = -62f - Random.nextFloat() * 12f
                }
            }
            for (f in fishes) {
                f.z += scrollStep * 0.75f + f.speed * dt
                f.x += sin(animTime * 2.5f + f.z) * dt * 0.8f
                if (f.z > 7f) {
                    f.z = -46f - Random.nextFloat() * 8f
                    f.x = (Random.nextFloat() - 0.5f) * 10f
                }
            }
            for (p in particles) {
                if (p.life > 0f) {
                    p.x += p.vx * dt; p.y += p.vy * dt; p.z += p.vz * dt
                    p.vy -= 5.2f * dt
                    p.life -= dt * 1.7f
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

            // Oar splash + stern spray particles
            if (Random.nextFloat() < 0.85f) {
                val side = if (Random.nextBoolean()) -1f else 1f
                val p = particles[pCursor++ % particles.size]
                p.x = side * (0.45f + Random.nextFloat() * 1.1f)
                p.y = 0.08f
                p.z = -0.3f + Random.nextFloat() * 1.2f
                p.vx = side * (0.7f + Random.nextFloat() * 0.9f)
                p.vy = 1.2f + Random.nextFloat() * 1.1f
                p.vz = 2.6f + Random.nextFloat()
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

            // 1. Tropical Coral Lagoon Sky, Cumulus Clouds & Caustic Ocean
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
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uHorizon"), 0.57f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // 2. Smooth-Shaded 3D World
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glUseProgram(meshProg)

            val fov = if (boostActive > 0f) 63f else 54f
            Matrix.perspectiveM(projMat, 0, fov, aspect, 0.2f, 95f)
            val shake = if (surgeActive > 0f) sin(animTime * 34f) * 0.055f else 0f
            val camSway = sin(animTime * 1.4f) * 0.14f
            Matrix.setLookAtM(viewMat, 0, 0.85f + camSway + shake, 2.35f + shake * 0.4f, 6.1f, 0f, 0.40f, -11f, 0f, 1f, 0f)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProg, "uProj"), 1, false, projMat, 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProg, "uView"), 1, false, viewMat, 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(meshProg, "uSurge"), surgeAmt)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(meshProg, "uTime"), animTime)

            // Tropical Sandy Palm Islets along outer lagoon
            for (isl in islets) {
                val s = isl.scale
                // Golden sandbar mound
                drawMesh(mSphere, trs(isl.x, -0.55f, isl.z, 0f, isl.rot, 0f, s * 2.9f, s * 0.85f, s * 2.6f), 0.96f, 0.88f, 0.66f, matType = 1f)
                // Lush tropical greenery mound
                drawMesh(mSphere, trs(isl.x, 0.05f, isl.z, 0f, isl.rot, 0f, s * 1.9f, s * 0.55f, s * 1.7f), 0.18f, 0.66f, 0.32f, matType = 1f)
                // Curved palm trunk (3 segments)
                val lean = if (isl.x < 0f) 14f else -14f
                drawMesh(mCylinder, trs(isl.x, 0.85f * s, isl.z, 0f, isl.rot, lean, s * 0.14f, s * 1.5f, s * 0.14f), 0.58f, 0.40f, 0.24f, matType = 1f)
                val topX = isl.x - sin(lean * PI / 180.0).toFloat() * 0.95f * s
                val topY = 1.65f * s
                // Swaying crown of 6 palm fronds
                val sway = sin(animTime * 2.2f + isl.z) * 5f
                for (f in 0 until 6) {
                    val ang = f * 60f + isl.rot
                    drawMesh(mPalmFrond, trs(topX, topY, isl.z, 18f + sway, ang, 0f, s * 1.35f, s * 0.9f, s * 1.35f), 0.14f, 0.72f, 0.28f, matType = 1f)
                }
            }

            // Lush Multi-Tier 3D Coral Reef Formations
            for (c in corals) {
                val s = c.scale
                // Textured reef limestone base
                drawMesh(mSphere, trs(c.x, -0.40f, c.z, 0f, c.rot, 0f, s * 1.35f, s * 0.62f, s * 1.25f), 0.82f, 0.76f, 0.64f, matType = 1f)
                when (c.kind) {
                    0 -> { // Staghorn Coral Cluster
                        drawMesh(mCone, trs(c.x, -0.05f, c.z, 12f, c.rot, 14f, s * 0.34f, s * 1.55f, s * 0.34f), c.r, c.g, c.b, c.r * 0.12f, c.g * 0.12f, c.b * 0.12f, matType = 1f)
                        drawMesh(mCone, trs(c.x + s * 0.34f, -0.08f, c.z + 0.18f, -14f, c.rot + 55f, -18f, s * 0.26f, s * 1.22f, s * 0.26f), c.r, c.g, c.b, c.r * 0.10f, c.g * 0.10f, c.b * 0.10f, matType = 1f)
                        drawMesh(mCone, trs(c.x - s * 0.28f, -0.10f, c.z - 0.15f, 10f, c.rot + 130f, -20f, s * 0.22f, s * 1.05f, s * 0.22f), c.r2, c.g2, c.b2, matType = 1f)
                    }
                    1 -> { // Stacked Table Coral + Brain Coral
                        drawMesh(mCylinder, trs(c.x, 0.22f * s, c.z, 4f, c.rot, 0f, s * 0.92f, s * 0.16f, s * 0.92f), c.r, c.g, c.b, c.r * 0.10f, c.g * 0.10f, c.b * 0.10f, matType = 1f)
                        drawMesh(mCylinder, trs(c.x + s * 0.25f, 0.48f * s, c.z - 0.1f, -5f, c.rot + 40f, 5f, s * 0.62f, s * 0.13f, s * 0.62f), c.r2, c.g2, c.b2, c.r2 * 0.10f, c.g2 * 0.10f, c.b2 * 0.10f, matType = 1f)
                        drawMesh(mSphere, trs(c.x - s * 0.45f, 0.08f * s, c.z + 0.35f, 0f, 0f, 0f, s * 0.55f, s * 0.42f, s * 0.55f), c.r2, c.g2, c.b2, matType = 1f)
                    }
                    else -> { // Sea Anemone & Spires
                        drawMesh(mSphere, trs(c.x, 0.15f * s, c.z, 0f, c.rot, 0f, s * 0.78f, s * 0.52f, s * 0.78f), c.r, c.g, c.b, c.r * 0.14f, c.g * 0.14f, c.b * 0.14f, matType = 1f)
                        drawMesh(mCone, trs(c.x + s * 0.28f, -0.05f, c.z - 0.2f, 14f, c.rot, -16f, s * 0.24f, s * 1.45f, s * 0.24f), c.r2, c.g2, c.b2, matType = 1f)
                    }
                }
            }

            // Darting Tropical Reef Fish
            for (f in fishes) {
                val wag = sin(animTime * 16f + f.z) * 16f
                drawMesh(mSphere, trs(f.x, f.y, f.z, 0f, wag, 0f, 0.11f, 0.18f, 0.32f), f.r, f.g, f.b, 0.14f, 0.10f, 0.02f)
            }

            // Spinning 3D Golden/Aqua Boost Gate
            if (ringActive) {
                val ready = watts >= ringTargetWatts
                if (ready) {
                    drawMesh(mTorus, trs(0f, 1.42f, ringZ, 0f, 0f, animTime * 85f, 1f, 1f, 1f), 0.12f, 0.98f, 0.98f, 0.18f, 0.60f, 0.70f, matType = 2f)
                } else {
                    drawMesh(mTorus, trs(0f, 1.42f, ringZ, 0f, 0f, animTime * 85f, 1f, 1f, 1f), 1.0f, 0.80f, 0.18f, 0.45f, 0.28f, 0.04f, matType = 2f)
                }
            }

            // V-Shaped Foam Wake Trails (behind Boat & Shark)
            val strokePhase = animTime * (3.2f + spm * 0.14f)
            val bob = sin(strokePhase) * 0.06f
            val pitchDeg = cos(strokePhase) * 2.2f
            drawMesh(mWake, trs(0f, 0.02f, -0.2f, 0f, 0f, 0f, 1.1f, 1f, if (boostActive > 0f) 1.55f else 1.15f), 0.92f, 0.99f, 1.0f, 0.22f, 0.36f, 0.42f, alpha = 0.42f)

            // Player Sculpted 3D Racing Shell + Cockpit + Riggers + Rower + Oar Blades
            val hullColR = if (boostActive > 0f) 0.24f else 0.97f
            val hullColG = if (boostActive > 0f) 0.93f else 0.98f
            val hullColB = 1.0f
            drawMesh(mBoatHull, trs(0f, 0.06f + bob, -1.2f, pitchDeg, 0f, 0f, 1.0f, 1.0f, 1.0f), hullColR, hullColG, hullColB, 0.04f, 0.06f, 0.08f, matType = 2f)
            // Recessed dark carbon cockpit
            drawMesh(mBox, trs(0f, 0.24f + bob, -1.15f, pitchDeg, 0f, 0f, 0.22f, 0.05f, 0.68f), 0.09f, 0.13f, 0.18f)
            // Coral racing deck stripe
            drawMesh(mBox, trs(0f, 0.25f + bob, -2.25f, pitchDeg, 0f, 0f, 0.07f, 0.03f, 0.58f), 1.0f, 0.38f, 0.34f)
            // Carbon rigger arms
            drawMesh(mBox, trs(-0.56f, 0.26f + bob, -1.12f, 0f, 12f, 0f, 0.32f, 0.025f, 0.035f), 0.16f, 0.20f, 0.26f)
            drawMesh(mBox, trs( 0.56f, 0.26f + bob, -1.12f, 0f, -12f, 0f, 0.32f, 0.025f, 0.035f), 0.16f, 0.20f, 0.26f)

            // Articulated Rower (torso, shoulders, head, cap)
            val leanDeg = sin(strokePhase) * 18f
            val leanZ = sin(strokePhase) * 0.18f
            drawMesh(mCylinder, trs(0f, 0.64f + bob, -1.15f + leanZ, leanDeg, 0f, 0f, 0.19f, 0.34f, 0.13f), 0.06f, 0.58f, 0.78f)
            drawMesh(mSphere, trs(0f, 0.88f + bob, -1.12f + leanZ * 1.4f, 0f, 0f, 0f, 0.24f, 0.11f, 0.14f), 0.06f, 0.58f, 0.78f)
            drawMesh(mSphere, trs(0f, 1.12f + bob, -1.10f + leanZ * 1.8f, 0f, 0f, 0f, 0.14f, 0.16f, 0.14f), 0.94f, 0.75f, 0.62f)
            // White sun visor cap
            drawMesh(mSphere, trs(0f, 1.21f + bob, -1.12f + leanZ * 1.8f, -10f, 0f, 0f, 0.15f, 0.07f, 0.18f), 0.98f, 0.98f, 0.99f)

            // Twin Sweeping Oars with Painted Coral/Gold Blades
            val oarYawDeg = sin(strokePhase) * 34f
            val oarDipDeg = cos(strokePhase) * 8f
            val oarZOff = sin(strokePhase) * 0.22f
            drawMesh(mCylinder, trs(-1.20f, 0.25f + bob, -1.10f + oarZOff, 0f, oarYawDeg, 90f + 8f + oarDipDeg, 0.028f, 1.15f, 0.028f), 0.15f, 0.18f, 0.22f)
            drawMesh(mCylinder, trs( 1.20f, 0.25f + bob, -1.10f - oarZOff, 0f, -oarYawDeg, -90f - 8f - oarDipDeg, 0.028f, 1.15f, 0.028f), 0.15f, 0.18f, 0.22f)
            drawMesh(mBox, trs(-2.22f, 0.10f + bob, -1.10f + oarZOff * 2.1f, 0f, oarYawDeg, 8f, 0.28f, 0.08f, 0.02f), 1.0f, 0.42f, 0.30f)
            drawMesh(mBox, trs( 2.22f, 0.10f + bob, -1.10f - oarZOff * 2.1f, 0f, -oarYawDeg, -8f, 0.28f, 0.08f, 0.02f), 1.0f, 0.42f, 0.30f)

            // Shield bubble
            if (hasShield) {
                drawMesh(mSphere, trs(0f, 0.55f + bob, -1.2f, 0f, animTime * 45f, 0f, 1.48f, 0.92f, 2.65f), 0.22f, 0.94f, 1.0f, 0.12f, 0.44f, 0.55f, alpha = 0.22f)
            }

            // Sculpted 3D Tiger / Reef Shark pursuing behind stern
            val leadFrac = (leadMeters / 60f).coerceIn(0f, 1f)
            val sharkZ = 1.10f + leadFrac * 3.45f
            val sharkWeave = sin(animTime * (if (surgeActive > 0f) 7.5f else 3.6f)) * (0.45f - leadFrac * 0.15f)
            val sharkYaw = -sharkWeave * 15f
            val sR = if (surgeActive > 0f) 0.78f else 0.18f
            val sG = if (surgeActive > 0f) 0.20f else 0.36f
            val sB = if (surgeActive > 0f) 0.24f else 0.48f
            val eR = if (surgeActive > 0f) 0.28f else 0.01f
            val eG = if (surgeActive > 0f) 0.03f else 0.05f
            val eB = if (surgeActive > 0f) 0.04f else 0.08f

            // Shark wake foam
            drawMesh(mWake, trs(sharkWeave, 0.01f, sharkZ + 0.7f, 0f, sharkYaw, 0f, 0.75f, 1f, 0.85f), 0.92f, 0.99f, 1.0f, 0.15f, 0.28f, 0.34f, alpha = 0.36f)
            // Sculpted shark fuselage (matType = 3 -> wet glossy tiger-stripe + white belly shader!)
            drawMesh(mSharkBody, trs(sharkWeave, -0.06f, sharkZ, 0f, sharkYaw, 0f, 1.05f, 1.05f, 1.05f), sR, sG, sB, eR, eG, eB, matType = 3f)
            // Curved dorsal fin
            drawMesh(mSharkDorsal, trs(sharkWeave, 0.18f, sharkZ - 0.05f, 0f, sharkYaw, 0f, 0.85f, 0.78f, 0.85f), sR, sG, sB, eR, eG, eB, matType = 3f)
            // Twin pectoral fins
            drawMesh(mSharkDorsal, trs(sharkWeave - 0.38f, -0.14f, sharkZ - 0.25f, 10f, sharkYaw - 15f, 74f, 0.48f, 0.65f, 0.48f), sR, sG, sB, eR, eG, eB, matType = 3f)
            drawMesh(mSharkDorsal, trs(sharkWeave + 0.38f, -0.14f, sharkZ - 0.25f, 10f, sharkYaw + 15f, -74f, 0.48f, 0.65f, 0.48f), sR, sG, sB, eR, eG, eB, matType = 3f)
            // Sweeping forked crescent tail fin
            val tailWag = sin(animTime * (if (surgeActive > 0f) 16f else 8.5f)) * 26f
            drawMesh(mSharkTail, trs(sharkWeave + sin(animTime * 8.5f) * 0.14f, -0.02f, sharkZ + 1.55f, 0f, sharkYaw + tailWag, 0f, 0.85f, 0.85f, 0.85f), sR, sG, sB, eR, eG, eB, matType = 3f)

            // Sparkling wake spray droplets
            for (p in particles) {
                if (p.life > 0f) {
                    val ps = 0.045f + p.life * 0.065f
                    drawMesh(mSphere, trs(p.x, p.y, p.z, 0f, 0f, 0f, ps, ps, ps), 0.96f, 0.99f, 1.0f, 0.25f, 0.35f, 0.40f, alpha = p.life * 0.85f)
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
            alpha: Float = 1f,
            matType: Float = 0f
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
            GLES20.glUniform1f(GLES20.glGetUniformLocation(meshProg, "uMatType"), matType)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.count)
        }

        private class Mesh(val vBuf: FloatBuffer, val nBuf: FloatBuffer, val count: Int)

        private fun toFloatBuffer(arr: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(arr)
                position(0)
            }

        private fun pushSmoothTri(
            v: MutableList<Float>, n: MutableList<Float>,
            a: FloatArray, b: FloatArray, c: FloatArray,
            na: FloatArray, nb: FloatArray, nc: FloatArray
        ) {
            v.add(a[0]); v.add(a[1]); v.add(a[2])
            v.add(b[0]); v.add(b[1]); v.add(b[2])
            v.add(c[0]); v.add(c[1]); v.add(c[2])
            n.add(na[0]); n.add(na[1]); n.add(na[2])
            n.add(nb[0]); n.add(nb[1]); n.add(nb[2])
            n.add(nc[0]); n.add(nc[1]); n.add(nc[2])
        }

        private fun pushFlatTri(v: MutableList<Float>, n: MutableList<Float>, a: FloatArray, b: FloatArray, c: FloatArray) {
            val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
            val vx = c[0] - a[0]; val vy = c[1] - a[1]; val vz = c[2] - a[2]
            var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
            val len = sqrt((nx * nx + ny * ny + nz * nz).toDouble()).toFloat().coerceAtLeast(1e-5f)
            nx /= len; ny /= len; nz /= len
            val fn = floatArrayOf(nx, ny, nz)
            pushSmoothTri(v, n, a, b, c, fn, fn, fn)
        }

        private fun makeMesh(v: List<Float>, n: List<Float>) =
            Mesh(toFloatBuffer(v.toFloatArray()), toFloatBuffer(n.toFloatArray()), v.size / 3)

        private fun buildSmoothSphere(lat: Int, lon: Int): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            fun pt(t: Double, p: Double) = floatArrayOf((sin(t) * cos(p)).toFloat(), cos(t).toFloat(), (sin(t) * sin(p)).toFloat())
            for (i in 0 until lat) {
                val t0 = (i.toDouble() / lat) * PI; val t1 = ((i + 1).toDouble() / lat) * PI
                for (j in 0 until lon) {
                    val p0 = (j.toDouble() / lon) * 2.0 * PI; val p1 = ((j + 1).toDouble() / lon) * 2.0 * PI
                    val a = pt(t0, p0); val b = pt(t1, p0); val c = pt(t1, p1); val d = pt(t0, p1)
                    pushSmoothTri(v, n, a, b, c, a, b, c)
                    pushSmoothTri(v, n, a, c, d, a, c, d)
                }
            }
            return makeMesh(v, n)
        }

        private fun buildSmoothCylinder(segs: Int): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val up = floatArrayOf(0f, 1f, 0f); val dn = floatArrayOf(0f, -1f, 0f)
            for (i in 0 until segs) {
                val a0 = (i.toDouble() / segs) * 2.0 * PI; val a1 = ((i + 1).toDouble() / segs) * 2.0 * PI
                val x0 = cos(a0).toFloat(); val z0 = sin(a0).toFloat()
                val x1 = cos(a1).toFloat(); val z1 = sin(a1).toFloat()
                val b0 = floatArrayOf(x0, -0.5f, z0); val b1 = floatArrayOf(x1, -0.5f, z1)
                val t0 = floatArrayOf(x0, 0.5f, z0); val t1 = floatArrayOf(x1, 0.5f, z1)
                val n0 = floatArrayOf(x0, 0f, z0); val n1 = floatArrayOf(x1, 0f, z1)
                pushSmoothTri(v, n, b0, t0, t1, n0, n0, n1)
                pushSmoothTri(v, n, b0, t1, b1, n0, n1, n1)
                pushSmoothTri(v, n, floatArrayOf(0f, 0.5f, 0f), t1, t0, up, up, up)
                pushSmoothTri(v, n, floatArrayOf(0f, -0.5f, 0f), b0, b1, dn, dn, dn)
            }
            return makeMesh(v, n)
        }

        private fun buildSmoothCone(segs: Int): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val apex = floatArrayOf(0f, 1f, 0f)
            val apexN = floatArrayOf(0f, 1f, 0f)
            for (i in 0 until segs) {
                val a0 = (i.toDouble() / segs) * 2.0 * PI; val a1 = ((i + 1).toDouble() / segs) * 2.0 * PI
                val x0 = cos(a0).toFloat(); val z0 = sin(a0).toFloat()
                val x1 = cos(a1).toFloat(); val z1 = sin(a1).toFloat()
                pushSmoothTri(v, n, apex, floatArrayOf(x1, 0f, z1), floatArrayOf(x0, 0f, z0), apexN, floatArrayOf(x1, 0.4f, z1), floatArrayOf(x0, 0.4f, z0))
            }
            return makeMesh(v, n)
        }

        private fun buildSmoothTorus(R: Float, r: Float, maj: Int, minS: Int): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            fun pt(u: Double, w: Double) = floatArrayOf(
                ((R + r * cos(w)) * cos(u)).toFloat(),
                ((R + r * cos(w)) * sin(u)).toFloat(),
                (r * sin(w)).toFloat()
            )
            fun nm(u: Double, w: Double) = floatArrayOf(
                (cos(w) * cos(u)).toFloat(),
                (cos(w) * sin(u)).toFloat(),
                sin(w).toFloat()
            )
            for (i in 0 until maj) {
                val u0 = (i.toDouble() / maj) * 2.0 * PI; val u1 = ((i + 1).toDouble() / maj) * 2.0 * PI
                for (j in 0 until minS) {
                    val w0 = (j.toDouble() / minS) * 2.0 * PI; val w1 = ((j + 1).toDouble() / minS) * 2.0 * PI
                    pushSmoothTri(v, n, pt(u0, w0), pt(u1, w0), pt(u1, w1), nm(u0, w0), nm(u1, w0), nm(u1, w1))
                    pushSmoothTri(v, n, pt(u0, w0), pt(u1, w1), pt(u0, w1), nm(u0, w0), nm(u1, w1), nm(u0, w1))
                }
            }
            return makeMesh(v, n)
        }

        /** Smooth multi-station lofted racing shell hull */
        private fun buildSculptedBoatHull(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            // Stations: (z, halfWidth, topY, botY)
            val stations = arrayOf(
                floatArrayOf(-2.85f, 0.01f, 0.24f, 0.14f),
                floatArrayOf(-2.10f, 0.24f, 0.24f, -0.06f),
                floatArrayOf(-1.00f, 0.44f, 0.24f, -0.22f),
                floatArrayOf( 0.10f, 0.46f, 0.22f, -0.24f),
                floatArrayOf( 1.25f, 0.30f, 0.19f, -0.14f),
                floatArrayOf( 2.35f, 0.02f, 0.15f, 0.06f)
            )
            val segs = 12
            fun ringPt(st: FloatArray, k: Int): Pair<FloatArray, FloatArray> {
                val ang = (k.toDouble() / segs) * 2.0 * PI
                val ca = cos(ang).toFloat(); val sa = sin(ang).toFloat()
                val x = ca * st[1]
                val y = if (sa >= 0f) st[2] - (1f - sa) * 0.03f else (st[2] + st[3]) * 0.5f + sa * ((st[2] - st[3]) * 0.5f)
                val nx = ca; val ny = if (sa >= 0f) 0.9f else sa
                val nl = sqrt((nx * nx + ny * ny).toDouble()).toFloat().coerceAtLeast(1e-4f)
                return floatArrayOf(x, y, st[0]) to floatArrayOf(nx / nl, ny / nl, 0f)
            }
            for (s in 0 until stations.lastIndex) {
                for (k in 0 until segs) {
                    val (a, na) = ringPt(stations[s], k)
                    val (b, nb) = ringPt(stations[s + 1], k)
                    val (c, nc) = ringPt(stations[s + 1], (k + 1) % segs)
                    val (d, nd) = ringPt(stations[s], (k + 1) % segs)
                    pushSmoothTri(v, n, a, b, c, na, nb, nc)
                    pushSmoothTri(v, n, a, c, d, na, nc, nd)
                }
            }
            return makeMesh(v, n)
        }

        /** Smooth multi-station sculpted shark fuselage */
        private fun buildSculptedSharkBody(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            // (z, halfWidth, height, centerY)
            val stations = arrayOf(
                floatArrayOf(-1.65f, 0.02f, 0.02f, -0.02f),
                floatArrayOf(-1.25f, 0.28f, 0.19f, 0.00f),
                floatArrayOf(-0.65f, 0.48f, 0.34f, 0.02f),
                floatArrayOf( 0.00f, 0.52f, 0.38f, 0.02f),
                floatArrayOf( 0.70f, 0.34f, 0.26f, 0.00f),
                floatArrayOf( 1.45f, 0.10f, 0.12f, -0.01f)
            )
            val segs = 14
            fun ringPt(st: FloatArray, k: Int): Pair<FloatArray, FloatArray> {
                val ang = (k.toDouble() / segs) * 2.0 * PI
                val ca = cos(ang).toFloat(); val sa = sin(ang).toFloat()
                val p = floatArrayOf(ca * st[1], st[3] + sa * st[2], st[0])
                val nm = floatArrayOf(ca, sa, 0f)
                return p to nm
            }
            for (s in 0 until stations.lastIndex) {
                for (k in 0 until segs) {
                    val (a, na) = ringPt(stations[s], k)
                    val (b, nb) = ringPt(stations[s + 1], k)
                    val (c, nc) = ringPt(stations[s + 1], (k + 1) % segs)
                    val (d, nd) = ringPt(stations[s], (k + 1) % segs)
                    pushSmoothTri(v, n, a, b, c, na, nb, nc)
                    pushSmoothTri(v, n, a, c, d, na, nc, nd)
                }
            }
            return makeMesh(v, n)
        }

        private fun buildSculptedFin(height: Float, sweep: Float, thick: Float): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val tip = floatArrayOf(0f, height, sweep)
            val midF = floatArrayOf(0f, height * 0.55f, -0.18f)
            val fL = floatArrayOf(-thick, 0f, -0.58f); val fR = floatArrayOf(thick, 0f, -0.58f)
            val bL = floatArrayOf(-thick * 0.7f, 0f, 0.48f); val bR = floatArrayOf(thick * 0.7f, 0f, 0.48f)
            pushFlatTri(v, n, midF, fL, bL); pushFlatTri(v, n, tip, midF, bL)
            pushFlatTri(v, n, midF, bR, fR); pushFlatTri(v, n, tip, bR, midF)
            pushFlatTri(v, n, tip, fR, fL); pushFlatTri(v, n, tip, bL, bR)
            return makeMesh(v, n)
        }

        private fun buildForkedTail(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val rootL = floatArrayOf(-0.07f, 0f, 0f); val rootR = floatArrayOf(0.07f, 0f, 0f)
            val topTip = floatArrayOf(0f, 0.92f, 0.82f)
            val botTip = floatArrayOf(0f, -0.52f, 0.58f)
            val notch = floatArrayOf(0f, 0.05f, 0.36f)
            pushFlatTri(v, n, rootL, topTip, notch); pushFlatTri(v, n, rootR, notch, topTip)
            pushFlatTri(v, n, rootL, notch, botTip); pushFlatTri(v, n, rootR, botTip, notch)
            return makeMesh(v, n)
        }

        private fun buildPalmFrond(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val r = floatArrayOf(0f, 0f, 0f)
            val mL = floatArrayOf(-0.34f, 0.22f, 0.65f); val mR = floatArrayOf(0.34f, 0.22f, 0.65f)
            val tip = floatArrayOf(0f, -0.18f, 1.45f)
            pushFlatTri(v, n, r, mL, tip)
            pushFlatTri(v, n, r, tip, mR)
            return makeMesh(v, n)
        }

        private fun buildWakeRibbon(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val up = floatArrayOf(0f, 1f, 0f)
            // Left and right V-wake arms
            val a0 = floatArrayOf(-0.22f, 0f, 0f); val a1 = floatArrayOf(-1.65f, 0f, 5.2f)
            val a2 = floatArrayOf(-1.10f, 0f, 5.2f); val a3 = floatArrayOf(-0.08f, 0f, 0f)
            pushSmoothTri(v, n, a0, a1, a2, up, up, up); pushSmoothTri(v, n, a0, a2, a3, up, up, up)
            val b0 = floatArrayOf(0.08f, 0f, 0f); val b1 = floatArrayOf(1.10f, 0f, 5.2f)
            val b2 = floatArrayOf(1.65f, 0f, 5.2f); val b3 = floatArrayOf(0.22f, 0f, 0f)
            pushSmoothTri(v, n, b0, b1, b2, up, up, up); pushSmoothTri(v, n, b0, b2, b3, up, up, up)
            return makeMesh(v, n)
        }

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
            for (f in faces) { pushFlatTri(v, n, f[0], f[1], f[2]); pushFlatTri(v, n, f[0], f[2], f[3]) }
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
                for (int i = 0; i < 4; i++) {
                    v += a * noise(p);
                    p *= 2.03;
                    a *= 0.5;
                }
                return v;
            }

            void main() {
                vec2 uv = vUv;
                float h = uHorizon;
                if (uv.y >= h) {
                    float sy = (uv.y - h) / (1.0 - h);
                    vec3 skyTop = mix(vec3(0.02, 0.44, 0.88), vec3(0.18, 0.14, 0.34), uSurge * 0.5);
                    vec3 skyMid = mix(vec3(0.24, 0.78, 0.98), vec3(0.56, 0.30, 0.42), uSurge * 0.45);
                    vec3 skyHor = mix(vec3(0.78, 0.98, 0.98), vec3(0.96, 0.54, 0.44), uSurge * 0.45);
                    vec3 col = mix(skyHor, mix(skyMid, skyTop, smoothstep(0.12, 0.92, sy)), smoothstep(0.0, 0.62, sy));

                    // Warm sunlit halo & solar disc
                    vec2 sunPos = vec2(0.68, h + 0.23);
                    vec2 dSun = (uv - sunPos) * vec2(uAspect, 1.0);
                    float sunDist = length(dSun);
                    col += vec3(1.0, 0.94, 0.74) * exp(-sunDist * 6.5) * 0.72;
                    col += vec3(1.0, 0.99, 0.92) * smoothstep(0.052, 0.028, sunDist);

                    // Layered tropical cumulus clouds with sunlit tops & soft shadows
                    vec2 cUv = vec2((uv.x - 0.5) * uAspect * 1.35 + uTime * 0.012, sy * 2.4);
                    float cl = fbm(cUv * vec2(1.4, 2.6));
                    float clShade = fbm((cUv + vec2(0.04, 0.08)) * vec2(1.4, 2.6));
                    float cloudMask = smoothstep(0.46, 0.72, cl) * smoothstep(0.03, 0.24, sy) * smoothstep(0.96, 0.38, sy);
                    vec3 cloudBright = mix(vec3(1.0, 0.99, 0.96), vec3(0.98, 0.78, 0.74), uSurge * 0.4);
                    vec3 cloudDark = mix(vec3(0.68, 0.86, 0.94), vec3(0.54, 0.38, 0.46), uSurge * 0.45);
                    vec3 cloudCol = mix(cloudDark, cloudBright, smoothstep(0.35, 0.72, clShade));
                    col = mix(col, cloudCol, cloudMask * 0.85);

                    // Distant tropical volcanic islands
                    float isl1 = exp(-pow((uv.x - 0.20) * 7.8, 2.0)) * 0.085 + exp(-pow((uv.x - 0.27) * 13.0, 2.0)) * 0.048;
                    float isl2 = exp(-pow((uv.x - 0.83) * 7.0, 2.0)) * 0.072 + exp(-pow((uv.x - 0.76) * 14.0, 2.0)) * 0.038;
                    float islH = max(isl1, isl2);
                    if (sy < islH) {
                        float shade = smoothstep(0.0, islH, sy);
                        vec3 islCol = mix(vec3(0.09, 0.50, 0.48), vec3(0.20, 0.70, 0.44), shade);
                        col = mix(islCol, skyHor, 0.28);
                    }
                    gl_FragColor = vec4(col, 1.0);
                    return;
                }

                // Crystal-clear tropical coral lagoon water
                float depth = max(0.005, h - uv.y);
                float z = 0.42 / depth;
                float x = (uv.x - 0.5) * uAspect * z;
                vec2 wPos = vec2(x, z + uDist * 0.55);

                float w1 = sin(wPos.x * 2.0 + uTime * 2.3) * cos(wPos.y * 1.5 - uTime * 1.8);
                float w2 = sin((wPos.x * 3.4 - wPos.y * 2.8) + uTime * 3.2) * 0.5;
                float wave = (w1 + w2) * 0.5;

                // Crisp animated underwater caustics on sandy seabed
                float c1 = abs(sin(wPos.x * 2.5 + sin(wPos.y * 1.9 + uTime * 1.7)) * cos(wPos.y * 2.2 - uTime * 1.4));
                float c2 = abs(sin(wPos.x * 3.9 - uTime * 2.0 + cos(wPos.y * 3.0)));
                float caustics = pow(1.0 - min(c1, c2), 4.5) * smoothstep(28.0, 1.8, z);

                // Shallow aqua center vs turquoise/cobalt reef drop-off
                float channelMask = smoothstep(5.8, 1.1, abs(x));
                vec3 deepCol = vec3(0.01, 0.34, 0.58);
                vec3 shallowCol = vec3(0.03, 0.82, 0.86);
                vec3 sandGlow = vec3(0.36, 0.94, 0.84);
                vec3 waterCol = mix(deepCol, shallowCol, channelMask * 0.80 + 0.14);
                waterCol = mix(waterCol, sandGlow, caustics * 0.44);

                // Colorful submerged reef shimmer along sides
                float reefEdge = smoothstep(2.0, 5.2, abs(x)) * smoothstep(16.0, 2.2, z);
                float reefPatch = smoothstep(0.42, 0.84, fbm(wPos * 0.45));
                vec3 reefGlow = mix(vec3(0.98, 0.38, 0.56), vec3(0.99, 0.68, 0.24), sin(wPos.y * 0.45) * 0.5 + 0.5);
                waterCol = mix(waterCol, reefGlow, reefEdge * reefPatch * 0.36);

                // Fresnel sky reflection & sparkling solar path
                float fresnel = pow(1.0 - clamp(depth * 2.2, 0.0, 1.0), 3.0);
                waterCol = mix(waterCol, vec3(0.62, 0.94, 0.98), fresnel * 0.35);

                float glint = exp(-abs(uv.x - 0.68) * 13.0) * smoothstep(0.28, 0.86, wave * 0.5 + 0.5) * smoothstep(0.0, 0.22, depth);
                waterCol += vec3(1.0, 0.98, 0.84) * glint * 0.82;

                float foam = smoothstep(0.64, 0.95, wave * 0.5 + 0.5) * smoothstep(18.0, 1.4, z);
                waterCol = mix(waterCol, vec3(0.94, 0.99, 1.0), foam * 0.28);

                if (uBoost > 0.01) {
                    float streak = smoothstep(0.65, 0.98, sin(x * 7.5) * sin(wPos.y * 0.9 - uTime * 9.5));
                    waterCol += vec3(0.22, 0.94, 1.0) * streak * uBoost * 0.38;
                }

                float fog = smoothstep(0.0, 0.13, depth);
                vec3 horCol = mix(vec3(0.72, 0.96, 0.98), vec3(0.94, 0.56, 0.46), uSurge * 0.4);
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
            varying vec3 vLocal;
            void main() {
                vLocal = aPos;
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
            varying vec3 vLocal;
            uniform vec3 uColor;
            uniform vec3 uEmissive;
            uniform float uAlpha;
            uniform float uSurge;
            uniform float uTime;
            uniform float uMatType;

            void main() {
                vec3 N = normalize(vNorm);
                vec3 L = normalize(vec3(0.55, 0.85, -0.45));
                vec3 V = normalize(vec3(0.85, 2.35, 6.1) - vWorld);
                vec3 H = normalize(L + V);

                vec3 baseCol = uColor;

                // Procedural organic micro-detail for coral/sand/foliage (matType == 1)
                if (uMatType > 0.5 && uMatType < 1.5) {
                    float p = sin(vWorld.x * 7.5 + vWorld.z * 6.5) * cos(vWorld.y * 9.0 + vWorld.x * 5.0);
                    baseCol *= (0.88 + 0.18 * p);
                }
                // Wet tiger-shark stripes + crisp white underbelly (matType == 3)
                if (uMatType > 2.5) {
                    float belly = smoothstep(0.05, -0.22, vLocal.y);
                    float stripes = smoothstep(0.25, 0.85, sin(vLocal.z * 11.0 + vLocal.y * 3.0)) * (1.0 - belly);
                    baseCol = mix(baseCol, baseCol * 0.62, stripes * 0.55);
                    baseCol = mix(baseCol, vec3(0.92, 0.96, 0.98), belly * 0.92);
                }

                float diff = max(dot(N, L), 0.0);
                float hemi = N.y * 0.5 + 0.5;
                // Bright turquoise bounce light from lagoon water below + warm sunlight above
                vec3 waterBounce = vec3(0.08, 0.68, 0.76) * (1.0 - hemi) * 0.55;
                vec3 skyFill = vec3(0.78, 0.95, 1.0) * hemi * 0.42;
                vec3 col = baseCol * (waterBounce + skyFill + vec3(1.0, 0.96, 0.86) * diff * 0.88) + uEmissive;

                // Glossy wet Fresnel rim + sharp sun specular
                float shininess = (uMatType > 1.5) ? 48.0 : 18.0;
                float specAmt = (uMatType > 1.5) ? 0.68 : 0.25;
                float spec = pow(max(dot(N, H), 0.0), shininess);
                float rim = pow(1.0 - max(dot(N, V), 0.0), 3.0);
                col += vec3(1.0, 0.98, 0.90) * spec * specAmt;
                col += vec3(0.35, 0.92, 0.98) * rim * 0.22;

                // Underwater caustic shimmer near waterline
                if (vWorld.y < 0.45) {
                    float caust = pow(abs(sin(vWorld.x * 4.5 + uTime * 2.5) * cos(vWorld.z * 4.0 - uTime * 2.0)), 3.0);
                    col += vec3(0.25, 0.95, 0.92) * caust * smoothstep(0.45, -0.25, vWorld.y) * 0.28;
                }

                float dist = length(vWorld.xz);
                float fog = smoothstep(16.0, 60.0, dist);
                vec3 fogCol = mix(vec3(0.72, 0.96, 0.98), vec3(0.94, 0.56, 0.46), uSurge * 0.4);
                col = mix(col, fogCol, fog);
                gl_FragColor = vec4(col, uAlpha);
            }
        """
    }
}
