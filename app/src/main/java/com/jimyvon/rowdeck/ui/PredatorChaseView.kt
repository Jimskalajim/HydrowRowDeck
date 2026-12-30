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
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Native OpenGL ES 2.0 3D Rocket Fighter Chase game.
 * Soar through a bright sunlit floating-island skyworld with your signature
 * multi-stage wattage-reactive rocket exhaust, snatch Mario Kart-style floating
 * item cubes, and blast pursuing crimson interceptor fighters behind you.
 */
class PredatorChaseView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    enum class Difficulty(val label: String, val baseWatts: Float, val surgeBoost: Float) {
        CRUISE("CRUISE", 85f, 30f),
        HUNT("HUNT", 125f, 40f),
        APEX("APEX", 165f, 52f)
    }

    enum class PickupType(val icon: String, val title: String, val bgHex: String, val strokeHex: String) {
        NONE("?", "ITEM SLOT", "#0F172A", "#475569"),
        TRIPLE_LASER("🔫", "TRIPLE LASER", "#0F766E", "#2DD4BF"),
        HOMING_MISSILE("🚀", "HOMING ROCKET", "#B91C1C", "#FCA5A5"),
        EMP_BLAST("⚡", "EMP SHOCKWAVE", "#0369A1", "#38BDF8"),
        SHIELD("🛡", "DEFLECTOR SHIELD", "#6D28D9", "#C4B5FD")
    }

    var onRequestDrag: ((Int) -> Unit)? = null
    var onDynamicDragToggled: ((Boolean) -> Unit)? = null

    private val glView: GLSurfaceView
    private val renderer: RocketFighterRenderer

    private val scoreText: TextView
    private val subText: TextView
    private val itemBtn: TextView
    private val diffBtn: TextView
    private val dragBtn: TextView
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
        setBackgroundColor(Color.parseColor("#0B2A4A"))

        renderer = RocketFighterRenderer()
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
                setColor(Color.argb(185, 8, 24, 46))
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
            text = "BEST 0  •  WAVE 1  •  💥 0 HITS"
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

        // Mario Kart-style Item Slot button (also auto-fires hands-free on strong pull!)
        itemBtn = hudPill("[ ? ]  ITEM SLOT", "#0F172A", "#475569") {
            renderer.requestManualFire()
        }
        topHud.addView(itemBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 10 })

        var diffRef: TextView? = null
        diffBtn = hudPill("MODE: HUNT", "#C2410C", "#FDBA74") {
            val vals = Difficulty.values()
            difficulty = vals[(difficulty.ordinal + 1) % vals.size]
            renderer.difficulty = difficulty
            diffRef?.text = "MODE: ${difficulty.label}"
            renderer.showBanner("DIFFICULTY: ${difficulty.label} (${difficulty.baseWatts.toInt()}W)", false)
        }
        diffRef = diffBtn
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
            text = "🚀 ROCKET FIGHTER CHASE — PULL HANDLE OR TAP SIM"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(24, 9, 24, 9)
            background = GradientDrawable().apply {
                setColor(Color.argb(210, 8, 24, 48))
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
            text = "🛸 32.0 m LEAD   •   0 W"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#4ADE80"))
            setPadding(20, 7, 20, 7)
            background = GradientDrawable().apply {
                setColor(Color.argb(190, 8, 24, 48))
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
                setColor(Color.argb(240, 8, 20, 42))
                cornerRadius = 22f
                setStroke(3, Color.parseColor("#F97316"))
            }
            visibility = View.GONE
        }
        val goTitle = TextView(context).apply {
            text = "💥 INTERCEPTED!"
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
            text = "0 m • Peak 0 W • 0 Hits"
            textSize = 14f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 18)
        }
        val retryBtn = hudPill("↻  FLY AGAIN", "#EA580C", "#FDBA74") {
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
        val shieldStr = if (renderer.hasShield) "🛡 ACTIVE" else "💥 ${renderer.hitsLanded} HITS"
        subText.text = "BEST ${renderer.bestScore}  •  WAVE ${renderer.wave}  •  $shieldStr"

        // Update Mario Kart-style item slot pill
        val item = renderer.heldItem
        val itemBg = itemBtn.background as? GradientDrawable
        if (item == PickupType.NONE) {
            itemBtn.text = "[ ? ]  ITEM SLOT"
            itemBg?.setColor(Color.parseColor("#0F172A"))
            itemBg?.setStroke(2, Color.parseColor("#475569"))
        } else {
            itemBtn.text = "${item.icon} ${item.title}  •  FIRE!"
            itemBg?.setColor(Color.parseColor(item.bgHex))
            itemBg?.setStroke(2, Color.parseColor(item.strokeHex))
        }

        val lead = renderer.leadMeters
        val exhaustTag = when {
            renderer.watts >= 250f || renderer.boostActive > 0f -> "BLUE PLASMA"
            renderer.watts >= 150f -> "AFTERBURNER"
            else -> "${renderer.watts.toInt()} W"
        }
        gapPill.text = "🛸 %.1f m LEAD   •   %d W  •  %s".format(lead, renderer.watts.toInt(), exhaustTag)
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
                bg?.setColor(Color.argb(210, 8, 28, 56))
                bg?.setStroke(2, Color.parseColor("#38BDF8"))
            }
        } else if (!renderer.running && !renderer.caught) {
            bannerText.visibility = View.VISIBLE
            bannerText.text = "🚀 ROCKET FIGHTER CHASE — PULL HANDLE OR TAP SIM"
        } else {
            bannerText.visibility = View.GONE
        }

        if (renderer.caught) {
            if (gameOverBox.visibility != View.VISIBLE) {
                goStatsText.text = "SCORE $sc  •  BEST ${renderer.bestScore}  •  WAVE ${renderer.wave}"
                goSubText.text = "%.0f m  •  Peak %d W  •  %d Enemy Hits".format(
                    renderer.runDistanceM, renderer.peakWatts, renderer.hitsLanded
                )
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

    private fun bestKey(name: String): String = "fighter_best_${name.lowercase()}"

    // =========================================================================
    // OpenGL ES 2.0 3D Rocket Fighter Sky-Island Chase Engine
    // =========================================================================
    private class RocketFighterRenderer : GLSurfaceView.Renderer {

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
        @Volatile var hitsLanded = 0
        @Volatile var runDistanceM = 0f
        @Volatile var hasShield = false
        @Volatile var boostActive = 0f
        @Volatile var heldItem = PickupType.NONE
        @Volatile var desiredDrag = DRAG_NORMAL
        @Volatile var bannerMsg = "🚀 ROCKET FIGHTER CHASE — PULL TO LAUNCH!"
        @Volatile var bannerSec = 3f
        @Volatile var bannerDanger = false

        @Volatile private var manualFireQueued = false

        private var widthPx = 1
        private var heightPx = 1
        private var lastFrameNs = 0L
        private var animTime = 0f
        private var worldDist = 0f
        private var surgeCooldown = 17f
        private var surgeWarn = 0f
        private var surgeActive = 0f
        private var enemyStunSec = 0f
        private var enemyHitFlash = 0f

        // Boost Rings
        private var ringTimer = 5.5f
        private var ringActive = false
        private var ringZ = -55f
        private var ringTargetWatts = 115f

        // Mario Kart-style floating Item Cubes
        private var itemTimer = 4.0f
        private var itemCubeActive = false
        private var itemCubeZ = -55f
        private var itemCubeX = 0f
        private var itemAutoFireTimer = 0f

        // Expanding EMP Shockwave Ring
        private var empActive = false
        private var empZ = -0.5f
        private var empRadius = 0.6f
        private var empLife = 0f

        // Enemy warning laser cooldown
        private var enemyFireTimer = 2.5f

        private var bgProg = 0
        private var meshProg = 0
        private lateinit var quadBuf: FloatBuffer

        // Sculpted 3D Meshes
        private lateinit var mSphere: Mesh
        private lateinit var mCylinder: Mesh
        private lateinit var mCone: Mesh
        private lateinit var mBox: Mesh
        private lateinit var mTorus: Mesh
        private lateinit var mOctahedron: Mesh
        private lateinit var mFighterHull: Mesh
        private lateinit var mSweptWing: Mesh
        private lateinit var mEnemyHull: Mesh
        private lateinit var mEnemyWing: Mesh
        private lateinit var mFlameCone: Mesh

        private val projMat = FloatArray(16)
        private val viewMat = FloatArray(16)
        private val modelMat = FloatArray(16)

        private data class SkyIsland(
            var x: Float, var y: Float, var z: Float,
            val scale: Float, val rot: Float,
            val crystalR: Float, val crystalG: Float, val crystalB: Float
        )
        private data class SkyRock(
            var x: Float, var y: Float, var z: Float,
            val scale: Float, val rotSpeed: Float,
            val r: Float, val g: Float, val b: Float
        )
        private data class Projectile(
            var active: Boolean = false,
            var isEnemy: Boolean = false,
            var isMissile: Boolean = false,
            var x: Float = 0f, var y: Float = 0f, var z: Float = 0f,
            var vx: Float = 0f, var vy: Float = 0f, var vz: Float = 0f,
            var r: Float = 0.2f, var g: Float = 1.0f, var b: Float = 0.9f
        )
        private data class Particle(
            var x: Float = 0f, var y: Float = -20f, var z: Float = 0f,
            var vx: Float = 0f, var vy: Float = 0f, var vz: Float = 0f,
            var life: Float = 0f, var size: Float = 0.08f,
            var r: Float = 1f, var g: Float = 0.8f, var b: Float = 0.2f
        )

        private val islands = mutableListOf<SkyIsland>()
        private val skyRocks = mutableListOf<SkyRock>()
        private val projectiles = Array(18) { Projectile() }
        private val particles = Array(72) { Particle() }
        private var pCursor = 0

        init {
            val crystalColors = arrayOf(
                floatArrayOf(0.14f, 0.92f, 0.98f), // Sky Cyan
                floatArrayOf(0.20f, 0.96f, 0.68f), // Mint Emerald
                floatArrayOf(0.98f, 0.78f, 0.20f), // Solar Gold
                floatArrayOf(0.82f, 0.42f, 1.00f)  // Aether Violet
            )
            val rng = Random(42)
            for (i in 0 until 14) {
                val side = if (i % 2 == 0) -1f else 1f
                val cc = crystalColors[i % crystalColors.size]
                islands.add(
                    SkyIsland(
                        x = side * (6.8f + rng.nextFloat() * 10.5f),
                        y = -1.6f + rng.nextFloat() * 4.4f,
                        z = -6f - i * 6.2f,
                        scale = 0.85f + rng.nextFloat() * 1.15f,
                        rot = rng.nextFloat() * 360f,
                        crystalR = cc[0], crystalG = cc[1], crystalB = cc[2]
                    )
                )
            }
            for (i in 0 until 28) {
                val side = if (i % 2 == 0) -1f else 1f
                val cc = crystalColors[(i + 1) % crystalColors.size]
                val isCrystal = i % 3 == 0
                skyRocks.add(
                    SkyRock(
                        x = side * (4.4f + rng.nextFloat() * 11.5f),
                        y = -1.2f + rng.nextFloat() * 5.2f,
                        z = -rng.nextFloat() * 78f,
                        scale = 0.28f + rng.nextFloat() * 0.55f,
                        rotSpeed = 25f + rng.nextFloat() * 65f,
                        r = if (isCrystal) cc[0] else 0.54f,
                        g = if (isCrystal) cc[1] else 0.58f,
                        b = if (isCrystal) cc[2] else 0.66f
                    )
                )
            }
        }

        fun showBanner(msg: String, danger: Boolean) {
            bannerMsg = msg
            bannerDanger = danger
            bannerSec = 2.6f
        }

        fun requestManualFire() {
            manualFireQueued = true
        }

        fun resetRun() {
            running = false
            caught = false
            leadMeters = 32f
            score = 0f
            wave = 1
            peakWatts = 0
            hitsLanded = 0
            runDistanceM = 0f
            surgeCooldown = 17f
            surgeWarn = 0f
            surgeActive = 0f
            enemyStunSec = 0f
            enemyHitFlash = 0f
            boostActive = 0f
            ringTimer = 5.5f
            ringActive = false
            ringZ = -55f
            itemTimer = 3.5f
            itemCubeActive = false
            itemCubeZ = -55f
            heldItem = PickupType.NONE
            itemAutoFireTimer = 0f
            manualFireQueued = false
            empActive = false
            empLife = 0f
            hasShield = false
            desiredDrag = DRAG_NORMAL
            for (pr in projectiles) pr.active = false
            showBanner("🚀 ROCKET FIGHTER CHASE — PULL TO LAUNCH!", false)
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glClearColor(0.05f, 0.26f, 0.48f, 1f)
            bgProg = createProgram(BG_VS, BG_FS)
            meshProg = createProgram(MESH_VS, MESH_FS)
            quadBuf = toFloatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            mSphere = buildSmoothSphere(12, 16)
            mCylinder = buildSmoothCylinder(12)
            mCone = buildSmoothCone(12)
            mBox = buildBox()
            mTorus = buildSmoothTorus(1.85f, 0.16f, 28, 12)
            mOctahedron = buildOctahedron()
            mFighterHull = buildFighterHull()
            mSweptWing = buildSweptWing()
            mEnemyHull = buildEnemyHull()
            mEnemyWing = buildEnemyWing()
            mFlameCone = buildFlameCone(14)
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

        private fun spawnParticle(
            x: Float, y: Float, z: Float,
            vx: Float, vy: Float, vz: Float,
            life: Float, size: Float,
            r: Float, g: Float, b: Float
        ) {
            val p = particles[pCursor++ % particles.size]
            p.x = x; p.y = y; p.z = z
            p.vx = vx; p.vy = vy; p.vz = vz
            p.life = life; p.size = size
            p.r = r; p.g = g; p.b = b
        }

        private fun spawnExplosion(cx: Float, cy: Float, cz: Float, r: Float, g: Float, b: Float, count: Int) {
            for (i in 0 until count) {
                val a1 = Random.nextFloat() * 6.283f
                val a2 = (Random.nextFloat() - 0.5f) * 3.14f
                val spd = 2.2f + Random.nextFloat() * 4.8f
                spawnParticle(
                    cx, cy, cz,
                    cos(a1) * cos(a2) * spd,
                    sin(a2) * spd,
                    sin(a1) * cos(a2) * spd,
                    life = 0.75f + Random.nextFloat() * 0.45f,
                    size = 0.12f + Random.nextFloat() * 0.14f,
                    r = r, g = g, b = b
                )
            }
        }

        private fun currentShipZ(): Float {
            val leadFrac = (leadMeters / 60f).coerceIn(0f, 1f)
            return 1.45f - leadFrac * 9.45f
        }

        private fun currentEnemyZ(): Float =
            2.75f + if (enemyStunSec > 0f) 0.45f else 0f

        private fun fireHeldItem(shipX: Float, shipZ: Float, enemyX: Float, enemyZ: Float) {
            val item = heldItem
            if (item == PickupType.NONE) return
            heldItem = PickupType.NONE
            itemAutoFireTimer = 0f
            manualFireQueued = false
            val launchZ = shipZ + 1.15f
            val travelZ = max(1.5f, enemyZ - launchZ)

            when (item) {
                PickupType.TRIPLE_LASER -> {
                    showBanner("🔫 REAR TRIPLE LASER FIRED!", false)
                    val vz = 22.0f
                    val flightT = travelZ / vz
                    for (k in -1..1) {
                        val startX = shipX + k * 0.44f
                        spawnProjectile(
                            isEnemy = false, isMissile = false,
                            x = startX, y = 0.68f, z = launchZ,
                            vx = (enemyX - startX) / max(0.18f, flightT) + k * 1.1f, vy = 0f, vz = vz,
                            r = 0.18f, g = 1.0f, b = 0.78f
                        )
                    }
                }
                PickupType.HOMING_MISSILE -> {
                    showBanner("🚀 HOMING ROCKET LOCKED ON!", false)
                    spawnProjectile(
                        isEnemy = false, isMissile = true,
                        x = shipX, y = 0.66f, z = launchZ,
                        vx = 0f, vy = 0f, vz = 16.0f,
                        r = 1.0f, g = 0.42f, b = 0.12f
                    )
                }
                PickupType.EMP_BLAST -> {
                    empActive = true
                    empZ = launchZ
                    empRadius = 0.7f
                    empLife = 1.0f
                    boostActive = max(boostActive, 3.8f)
                    enemyStunSec = max(enemyStunSec, 2.8f)
                    enemyHitFlash = 1.0f
                    surgeActive = 0f
                    leadMeters = min(60f, leadMeters + 10f)
                    score += 250f
                    hitsLanded++
                    spawnExplosion(enemyX, 0.55f, enemyZ, 0.25f, 0.92f, 1.0f, 18)
                    showBanner("⚡ EMP SHOCKWAVE! SQUAD ZAPPED +250", false)
                }
                PickupType.SHIELD -> {
                    hasShield = true
                    showBanner("🛡 DEFLECTOR SHIELD ONLINE!", false)
                }
                PickupType.NONE -> {}
            }
        }

        private fun spawnProjectile(
            isEnemy: Boolean, isMissile: Boolean,
            x: Float, y: Float, z: Float,
            vx: Float, vy: Float, vz: Float,
            r: Float, g: Float, b: Float
        ) {
            val slot = projectiles.firstOrNull { !it.active } ?: projectiles[0]
            slot.active = true
            slot.isEnemy = isEnemy
            slot.isMissile = isMissile
            slot.x = x; slot.y = y; slot.z = z
            slot.vx = vx; slot.vy = vy; slot.vz = vz
            slot.r = r; slot.g = g; slot.b = b
        }

        private fun stepGame(dt: Float) {
            animTime += dt
            if (bannerSec > 0f) bannerSec = max(0f, bannerSec - dt)
            if (enemyStunSec > 0f) enemyStunSec = max(0f, enemyStunSec - dt)
            if (enemyHitFlash > 0f) enemyHitFlash = max(0f, enemyHitFlash - dt * 2.8f)

            val scrollStep = (if (running) max(7.5f, mps * 4.8f + if (boostActive > 0f) 10f else 0f) else 4.0f) * dt
            for (isl in islands) {
                isl.z += scrollStep * 0.92f
                if (isl.z > 12f) {
                    isl.z = -74f - Random.nextFloat() * 14f
                    val side = if (isl.x < 0f) -1f else 1f
                    isl.x = side * (6.8f + Random.nextFloat() * 10.5f)
                    isl.y = -1.6f + Random.nextFloat() * 4.4f
                }
            }
            for (rk in skyRocks) {
                rk.z += scrollStep * 1.15f
                if (rk.z > 10f) {
                    rk.z = -72f - Random.nextFloat() * 12f
                    val side = if (rk.x < 0f) -1f else 1f
                    rk.x = side * (4.4f + Random.nextFloat() * 11.5f)
                    rk.y = -1.2f + Random.nextFloat() * 5.2f
                }
            }

            // Update particles
            for (p in particles) {
                if (p.life > 0f) {
                    p.x += p.vx * dt; p.y += p.vy * dt; p.z += p.vz * dt
                    p.life -= dt * 1.5f
                }
            }

            // Update EMP shockwave ring
            if (empActive) {
                empZ += 16f * dt
                empRadius += 9.5f * dt
                empLife -= dt * 1.4f
                if (empLife <= 0f) empActive = false
            }

            val shipX = sin(animTime * 1.6f) * 0.34f
            val shipZ = currentShipZ()
            val enemyZ = currentEnemyZ()
            val enemyX = sin(animTime * (if (surgeActive > 0f) 5.8f else 2.8f)) * 0.65f

            // Update projectiles (player rear-fire weapons & enemy warning bolts)
            for (pr in projectiles) {
                if (!pr.active) continue
                if (!pr.isEnemy && pr.isMissile) {
                    // Homing Red-Shell missile steers right into the lead interceptor!
                    pr.vx += (enemyX - pr.x) * 14f * dt
                    pr.vy += (0.58f - pr.y) * 12f * dt
                    spawnParticle(pr.x, pr.y, pr.z - 0.2f, (Random.nextFloat() - 0.5f) * 0.6f, (Random.nextFloat() - 0.5f) * 0.6f, -2.5f, 0.45f, 0.08f, 1.0f, 0.72f, 0.22f)
                }
                pr.x += pr.vx * dt
                pr.y += pr.vy * dt
                pr.z += pr.vz * dt

                if (!pr.isEnemy) {
                    // Check impact on pursuing interceptor squadron
                    if (abs(pr.z - enemyZ) < 1.35f && abs(pr.x - enemyX) < 1.85f) {
                        pr.active = false
                        hitsLanded++
                        enemyHitFlash = 1.0f
                        if (pr.isMissile) {
                            enemyStunSec = max(enemyStunSec, 3.2f)
                            surgeActive = 0f
                            leadMeters = min(60f, leadMeters + 14f)
                            score += 350f
                            spawnExplosion(enemyX, 0.58f, enemyZ, 1.0f, 0.52f, 0.12f, 22)
                            showBanner("💥 DIRECT ROCKET HIT! +14m LEAD  +350", false)
                        } else {
                            enemyStunSec = max(enemyStunSec, 1.4f)
                            surgeActive = max(0f, surgeActive - 3.5f)
                            leadMeters = min(60f, leadMeters + 3.2f)
                            score += 90f
                            spawnExplosion(pr.x, pr.y, pr.z, 0.22f, 1.0f, 0.80f, 10)
                        }
                    } else if (pr.z > 12f) {
                        pr.active = false
                    }
                } else {
                    if (pr.z < -28f) pr.active = false
                }
            }

            if (caught) {
                worldDist += dt * 1.6f
                return
            }
            if (!running) {
                worldDist += dt * 2.8f
                if (watts >= 15f || isRacing) {
                    running = true
                    showBanner("🚀 OUTRUN THE INTERCEPTORS & GRAB ITEM CUBES!", false)
                }
                return
            }

            val w = watts
            if (w > peakWatts) peakWatts = w.toInt()
            val shipSpeed = max(2.8f, mps * 2.7f + if (boostActive > 0f) 5.5f else 0f)
            worldDist += shipSpeed * dt
            runDistanceM += max(0f, mps) * dt

            // Signature Rocket Exhaust sparks streaming back across the gap!
            if (w >= 110f || boostActive > 0f) {
                val isBluePlasma = w >= 250f || boostActive > 0f
                val spawnChance = if (isBluePlasma) 0.95f else 0.75f
                if (Random.nextFloat() < spawnChance) {
                    val engineSide = if (Random.nextBoolean()) -0.28f else 0.28f
                    spawnParticle(
                        x = shipX + engineSide + (Random.nextFloat() - 0.5f) * 0.14f,
                        y = 0.65f + (Random.nextFloat() - 0.5f) * 0.10f,
                        z = shipZ + 1.25f,
                        vx = (Random.nextFloat() - 0.5f) * 0.9f,
                        vy = (Random.nextFloat() - 0.5f) * 0.7f,
                        vz = 6.5f + Random.nextFloat() * 5.0f,
                        life = 0.65f + Random.nextFloat() * 0.40f,
                        size = if (isBluePlasma) 0.09f else 0.075f,
                        r = if (isBluePlasma) 0.55f else 1.0f,
                        g = if (isBluePlasma) 0.90f else 0.82f,
                        b = if (isBluePlasma) 1.0f else 0.24f
                    )
                }
            }

            // Interceptor Surge Waves
            if (surgeActive > 0f) {
                surgeActive -= dt
                if (surgeActive <= 0f) {
                    wave++
                    score += 250f
                    surgeCooldown = max(13f, 22f - wave * 1.1f)
                    showBanner("⭐ WAVE ${wave - 1} CLEARED! +250", false)
                }
            } else if (surgeWarn > 0f) {
                surgeWarn -= dt
                if (surgeWarn <= 0f) {
                    surgeActive = 8.5f
                    showBanner("⚠ INTERCEPTORS SURGING — FULL THRUST!", true)
                }
            } else {
                surgeCooldown -= dt
                if (surgeCooldown <= 0f) {
                    surgeWarn = 2.8f
                    showBanner("⚠ ENEMY SQUADRON LOCKING ON!", true)
                }
            }

            // Enemy warning plasma fire when surging or close
            enemyFireTimer -= dt
            if (enemyFireTimer <= 0f && (surgeActive > 0f || leadMeters < 22f) && enemyStunSec <= 0f) {
                enemyFireTimer = if (surgeActive > 0f) 0.95f else 1.9f
                val sideOffset = if (Random.nextBoolean()) -1.25f else 1.25f
                spawnProjectile(
                    isEnemy = true, isMissile = false,
                    x = enemyX + sideOffset * 0.35f, y = 0.58f, z = enemyZ - 0.8f,
                    vx = sideOffset * 0.65f, vy = (Random.nextFloat() - 0.5f) * 0.3f, vz = -22f,
                    r = 1.0f, g = 0.16f, b = 0.24f
                )
            }

            // Turbo Boost Rings
            if (boostActive > 0f) boostActive = max(0f, boostActive - dt)
            if (ringActive) {
                ringZ += (shipSpeed * 2.1f + 6.5f) * dt
                if (abs(ringZ - shipZ) < 1.8f && w >= ringTargetWatts) {
                    ringActive = false
                    boostActive = 4.5f
                    score += 150f
                    leadMeters = min(60f, leadMeters + 5.5f)
                    showBanner("⚡ BLUE PLASMA OVERDRIVE! +150", false)
                }
                if (ringZ > 8f) ringActive = false
            } else {
                ringTimer -= dt
                if (ringTimer <= 0f) {
                    ringActive = true
                    ringZ = -58f
                    ringTargetWatts = min(210f, difficulty.baseWatts * 0.9f + wave * 5f)
                    ringTimer = 13.5f
                }
            }

            // Mario Kart-style floating Item Cubes
            if (itemCubeActive) {
                itemCubeZ += (shipSpeed * 1.85f + 5.5f) * dt
                if (abs(itemCubeZ - shipZ) < 2.1f && w >= 40f) {
                    itemCubeActive = false
                    val roll = Random.nextInt(4)
                    val picked = when (roll) {
                        0 -> PickupType.TRIPLE_LASER
                        1 -> PickupType.HOMING_MISSILE
                        2 -> PickupType.EMP_BLAST
                        else -> if (!hasShield) PickupType.SHIELD else PickupType.HOMING_MISSILE
                    }
                    if (picked == PickupType.SHIELD) {
                        hasShield = true
                        score += 100f
                        showBanner("📦 PICKUP: 🛡 DEFLECTOR SHIELD ONLINE!", false)
                    } else {
                        heldItem = picked
                        itemAutoFireTimer = 1.65f
                        score += 75f
                        showBanner("📦 PICKUP: ${picked.icon} ${picked.title}!", false)
                    }
                    spawnExplosion(shipX, 0.95f, shipZ, 1.0f, 0.90f, 0.25f, 14)
                }
                if (itemCubeZ > 8f) itemCubeActive = false
            } else if (heldItem == PickupType.NONE) {
                itemTimer -= dt
                if (itemTimer <= 0f) {
                    itemCubeActive = true
                    itemCubeZ = -58f
                    itemCubeX = (Random.nextFloat() - 0.5f) * 1.1f
                    itemTimer = 7.5f + Random.nextFloat() * 3.0f
                }
            }

            // Fire held weapon (manual tap, strong pull, or smooth hands-free auto-fire!)
            if (heldItem != PickupType.NONE) {
                itemAutoFireTimer -= dt
                val strongPullFire = itemAutoFireTimer < 1.05f && w >= difficulty.baseWatts * 1.12f
                if (manualFireQueued || strongPullFire || itemAutoFireTimer <= 0f) {
                    fireHeldItem(shipX, shipZ, enemyX, enemyZ)
                }
            } else {
                manualFireQueued = false
            }

            // Pursuit gap physics
            val predW = difficulty.baseWatts + (wave - 1) * 7f +
                (if (surgeActive > 0f) difficulty.surgeBoost else 0f) -
                (if (enemyStunSec > 0f) 75f else 0f)
            val effW = w + (if (boostActive > 0f) 52f else 0f) + (if (spm >= 26) 8f else 0f)
            val rate = ((effW - predW) / 22f).coerceIn(-6.5f, 6.0f)
            leadMeters = (leadMeters + rate * dt).coerceIn(0f, 60f)

            val mult = when {
                leadMeters >= 42f -> 2.0f
                leadMeters >= 24f -> 1.4f
                else -> 1.0f
            }
            if (w > 10f) score += w * 0.14f * mult * dt

            if (leadMeters <= 0.1f) {
                if (hasShield) {
                    hasShield = false
                    leadMeters = 24f
                    surgeActive = 0f
                    enemyStunSec = 2.5f
                    spawnExplosion(shipX, 0.7f, shipZ + 0.5f, 0.25f, 0.90f, 1.0f, 20)
                    showBanner("🛡 DEFLECTOR SHIELD BLASTED ATTACKERS BACK!", false)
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
        }

        private fun renderScene() {
            val aspect = widthPx.toFloat() / max(1, heightPx)
            val surgeAmt = when {
                surgeActive > 0f -> 1.0f
                surgeWarn > 0f -> 0.45f
                else -> 0.0f
            }
            val isBluePlasma = watts >= 250f || boostActive > 0f

            // 1. Bright Sunlit Skyworld & Cloud Sea Backdrop
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glUseProgram(bgProg)
            val aPosBg = GLES20.glGetAttribLocation(bgProg, "aPos")
            GLES20.glEnableVertexAttribArray(aPosBg)
            GLES20.glVertexAttribPointer(aPosBg, 2, GLES20.GL_FLOAT, false, 0, quadBuf)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uTime"), animTime)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uDist"), worldDist)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uAspect"), aspect)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uSurge"), surgeAmt)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uBoost"), if (isBluePlasma) 1f else 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uHorizon"), 0.56f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // 2. Smooth-Shaded 3D Flight World
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glUseProgram(meshProg)

            val fov = if (isBluePlasma) 63f else 54f
            Matrix.perspectiveM(projMat, 0, fov, aspect, 0.2f, 110f)
            val thrustShake = if (watts >= 150f || surgeActive > 0f) sin(animTime * 38f) * 0.045f else 0f
            val camSway = sin(animTime * 1.15f) * 0.20f
            Matrix.setLookAtM(viewMat, 0, 0.35f + camSway + thrustShake, 2.85f + thrustShake * 0.4f, 6.6f, 0f, 0.65f, -9.5f, 0f, 1f, 0f)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProg, "uProj"), 1, false, projMat, 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProg, "uView"), 1, false, viewMat, 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(meshProg, "uSurge"), surgeAmt)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(meshProg, "uTime"), animTime)

            // Lush Floating Sky Islands
            for (isl in islands) {
                val s = isl.scale
                val bobY = isl.y + sin(animTime * 1.3f + isl.rot) * 0.22f
                // Inverted rocky cone underside
                drawMesh(mCone, trs(isl.x, bobY - 0.1f * s, isl.z, 180f, isl.rot, 0f, s * 2.2f, s * 2.6f, s * 2.0f), 0.46f, 0.50f, 0.58f, matType = 1f)
                // Emerald grassy island mesa cap
                drawMesh(mSphere, trs(isl.x, bobY + 0.05f * s, isl.z, 0f, isl.rot, 0f, s * 2.35f, s * 0.65f, s * 2.15f), 0.16f, 0.72f, 0.36f, matType = 1f)
                // Glowing energy crystal spire rising from the island
                drawMesh(mCone, trs(isl.x + s * 0.35f, bobY + 0.45f * s, isl.z, 8f, isl.rot, -10f, s * 0.32f, s * 1.85f, s * 0.32f), isl.crystalR, isl.crystalG, isl.crystalB, isl.crystalR * 0.45f, isl.crystalG * 0.45f, isl.crystalB * 0.45f, matType = 2f)
                drawMesh(mCone, trs(isl.x - s * 0.55f, bobY + 0.38f * s, isl.z + s * 0.2f, -10f, isl.rot + 60f, 14f, s * 0.22f, s * 1.15f, s * 0.22f), isl.crystalR, isl.crystalG, isl.crystalB, isl.crystalR * 0.35f, isl.crystalG * 0.35f, isl.crystalB * 0.35f, matType = 2f)
                // Small floating satellite rock below island
                drawMesh(mOctahedron, trs(isl.x + s * 1.1f, bobY - 1.45f * s, isl.z + s * 0.4f, animTime * 20f, isl.rot, 0f, s * 0.42f, s * 0.55f, s * 0.42f), 0.48f, 0.52f, 0.60f, matType = 1f)
            }

            // Drifting Sky Rocks & Crystal Shards
            for (rk in skyRocks) {
                drawMesh(mOctahedron, trs(rk.x, rk.y, rk.z, animTime * rk.rotSpeed * 0.4f, animTime * rk.rotSpeed, 0f, rk.scale, rk.scale * 1.3f, rk.scale), rk.r, rk.g, rk.b, rk.r * 0.15f, rk.g * 0.15f, rk.b * 0.15f, matType = 1f)
            }

            // Spinning 3D Boost Ring
            if (ringActive) {
                val ready = watts >= ringTargetWatts
                if (ready) {
                    drawMesh(mTorus, trs(0f, 1.05f, ringZ, 0f, 0f, animTime * 95f, 1.15f, 1.15f, 1.15f), 0.14f, 0.96f, 1.0f, 0.20f, 0.68f, 0.85f, matType = 2f)
                } else {
                    drawMesh(mTorus, trs(0f, 1.05f, ringZ, 0f, 0f, animTime * 95f, 1.15f, 1.15f, 1.15f), 1.0f, 0.78f, 0.18f, 0.48f, 0.30f, 0.05f, matType = 2f)
                }
            }

            // Mario Kart-Style Rainbow-Gold Spinning Item Cube!
            if (itemCubeActive) {
                val hueR = 0.55f + 0.45f * sin(animTime * 4.5f)
                val hueG = 0.55f + 0.45f * sin(animTime * 4.5f + 2.09f)
                val hueB = 0.55f + 0.45f * sin(animTime * 4.5f + 4.18f)
                val cubeY = 0.95f + sin(animTime * 5.0f) * 0.18f
                // Outer glowing rainbow glass cube
                drawMesh(mBox, trs(itemCubeX, cubeY, itemCubeZ, animTime * 65f, animTime * 95f, 25f, 0.46f, 0.46f, 0.46f), hueR, hueG, hueB, hueR * 0.55f, hueG * 0.55f, hueB * 0.55f, alpha = 0.72f, matType = 2f)
                // Inner golden star/octahedron core
                drawMesh(mOctahedron, trs(itemCubeX, cubeY, itemCubeZ, -animTime * 90f, animTime * 110f, 0f, 0.32f, 0.32f, 0.32f), 1.0f, 0.94f, 0.35f, 0.85f, 0.72f, 0.15f, matType = 2f)
            }

            // =================================================================
            // Player's 3D Rocket Fighter — pulls AWAY forward as lead grows!
            // =================================================================
            val shipX = sin(animTime * 1.6f) * 0.34f
            val shipY = 0.68f + sin(animTime * 2.8f) * 0.08f
            val shipZ = currentShipZ()
            val shipScale = 1.12f
            val shipBank = -cos(animTime * 1.6f) * 10.5f
            val shipPitch = (watts / 240f).coerceIn(0f, 1f) * 4.5f

            // Main sculpted aerospace white/silver fuselage
            drawMesh(mFighterHull, trs(shipX, shipY, shipZ, shipPitch, 0f, shipBank, shipScale, shipScale, shipScale), 0.95f, 0.97f, 1.0f, 0.04f, 0.05f, 0.07f, matType = 2f)
            // Coral-orange racing nose stripe
            drawMesh(mBox, trs(shipX, shipY + 0.16f * shipScale, shipZ - 0.80f * shipScale, shipPitch + 3f, 0f, shipBank, 0.07f * shipScale, 0.03f * shipScale, 0.58f * shipScale), 0.98f, 0.42f, 0.16f, 0.15f, 0.05f, 0.02f, matType = 2f)
            // Glossy tinted glass cockpit canopy
            drawMesh(mSphere, trs(shipX, shipY + 0.20f * shipScale, shipZ - 0.10f * shipScale, shipPitch, 0f, shipBank, 0.22f * shipScale, 0.15f * shipScale, 0.55f * shipScale), 0.08f, 0.34f, 0.56f, 0.06f, 0.26f, 0.42f, matType = 2f)
            // Swept delta wings (left & right)
            drawMesh(mSweptWing, trs(shipX, shipY - 0.02f * shipScale, shipZ + 0.15f * shipScale, shipPitch, 0f, shipBank, shipScale, shipScale, shipScale), 0.90f, 0.94f, 0.98f, 0.03f, 0.04f, 0.06f, matType = 2f)
            drawMesh(mSweptWing, trs(shipX, shipY - 0.02f * shipScale, shipZ + 0.15f * shipScale, shipPitch, 0f, shipBank, -shipScale, shipScale, shipScale), 0.90f, 0.94f, 0.98f, 0.03f, 0.04f, 0.06f, matType = 2f)
            // Glowing cyan wingtip beacons
            drawMesh(mSphere, trs(shipX - 1.55f * shipScale, shipY - 0.02f * shipScale, shipZ + 0.67f * shipScale, 0f, 0f, 0f, 0.075f * shipScale, 0.075f * shipScale, 0.18f * shipScale), 0.22f, 0.95f, 1.0f, 0.25f, 0.85f, 1.0f, matType = 2f)
            drawMesh(mSphere, trs(shipX + 1.55f * shipScale, shipY - 0.02f * shipScale, shipZ + 0.67f * shipScale, 0f, 0f, 0f, 0.075f * shipScale, 0.075f * shipScale, 0.18f * shipScale), 0.22f, 0.95f, 1.0f, 0.25f, 0.85f, 1.0f, matType = 2f)
            // Twin angled vertical tail stabilizers
            drawMesh(mBox, trs(shipX - 0.36f * shipScale, shipY + 0.28f * shipScale, shipZ + 0.80f * shipScale, -14f, 0f, shipBank + 18f, 0.035f * shipScale, 0.28f * shipScale, 0.34f * shipScale), 0.98f, 0.42f, 0.16f, 0.12f, 0.04f, 0.02f, matType = 2f)
            drawMesh(mBox, trs(shipX + 0.36f * shipScale, shipY + 0.28f * shipScale, shipZ + 0.80f * shipScale, -14f, 0f, shipBank - 18f, 0.035f * shipScale, 0.28f * shipScale, 0.34f * shipScale), 0.98f, 0.42f, 0.16f, 0.12f, 0.04f, 0.02f, matType = 2f)
            // Twin gunmetal rear thruster bells
            drawMesh(mCylinder, trs(shipX - 0.24f * shipScale, shipY - 0.02f * shipScale, shipZ + 1.11f * shipScale, 90f, 0f, 0f, 0.15f * shipScale, 0.28f * shipScale, 0.15f * shipScale), 0.20f, 0.24f, 0.30f, matType = 2f)
            drawMesh(mCylinder, trs(shipX + 0.24f * shipScale, shipY - 0.02f * shipScale, shipZ + 1.11f * shipScale, 90f, 0f, 0f, 0.15f * shipScale, 0.28f * shipScale, 0.15f * shipScale), 0.20f, 0.24f, 0.30f, matType = 2f)

            // SIGNATURE MULTI-STAGE ROCKET EXHAUST (driven by live watts!)
            val effExhaustW = if (running) max(30f, watts) else 45f
            val flicker = 0.86f + 0.24f * sin(animTime * 28f)
            val powerFactor = (effExhaustW / 180f).toDouble().pow(1.35).toFloat().coerceIn(0.20f, 2.35f)
            val flameLen = (0.65f + powerFactor * 1.55f + if (boostActive > 0f) 0.95f else 0f) * flicker * shipScale
            val flameRad = (0.15f + (effExhaustW / 260f).coerceIn(0f, 1f) * 0.09f) * shipScale

            val outerR: Float; val outerG: Float; val outerB: Float
            val innerR: Float; val innerG: Float; val innerB: Float
            when {
                isBluePlasma -> { // 250+ W or Turbo Boost: Signature Electric Blue Plasma!
                    outerR = 0.22f; outerG = 0.74f; outerB = 0.98f
                    innerR = 0.94f; innerG = 0.98f; innerB = 1.00f
                }
                effExhaustW >= 150f -> { // 150–249 W: Intense Solar Orange + Yellow-White Core
                    outerR = 0.98f; outerG = 0.45f; outerB = 0.09f
                    innerR = 1.00f; innerG = 0.94f; innerB = 0.54f
                }
                effExhaustW >= 80f -> { // 80–149 W: Blazing Orange
                    outerR = 0.92f; outerG = 0.35f; outerB = 0.05f
                    innerR = 0.99f; innerG = 0.73f; innerB = 0.45f
                }
                else -> { // Cruise Amber/Gold
                    outerR = 0.85f; outerG = 0.47f; outerB = 0.03f
                    innerR = 0.99f; innerG = 0.90f; innerB = 0.54f
                }
            }
            for (engX in floatArrayOf(-0.24f * shipScale, 0.24f * shipScale)) {
                // Outer glowing exhaust plume
                drawMesh(mFlameCone, trs(shipX + engX, shipY - 0.02f * shipScale, shipZ + 1.23f * shipScale, 0f, 0f, 0f, flameRad, flameRad, flameLen), outerR, outerG, outerB, outerR * 0.95f, outerG * 0.95f, outerB * 0.95f, alpha = 0.84f)
                // White-hot inner core
                drawMesh(mFlameCone, trs(shipX + engX, shipY - 0.02f * shipScale, shipZ + 1.23f * shipScale, 0f, 0f, 0f, flameRad * 0.52f, flameRad * 0.52f, flameLen * 0.58f), innerR, innerG, innerB, innerR, innerG, innerB, alpha = 0.96f)
            }

            // Deflector Shield Bubble
            if (hasShield) {
                drawMesh(mSphere, trs(shipX, shipY + 0.05f, shipZ + 0.10f * shipScale, 0f, animTime * 55f, 0f, 1.85f * shipScale, 0.90f * shipScale, 2.05f * shipScale), 0.24f, 0.92f, 1.0f, 0.16f, 0.48f, 0.68f, alpha = 0.22f)
            }

            // Expanding EMP Shockwave Ring
            if (empActive) {
                drawMesh(mTorus, trs(shipX, shipY, empZ, 0f, 0f, animTime * 120f, empRadius, empRadius, 0.6f), 0.22f, 0.96f, 1.0f, 0.35f, 0.92f, 1.0f, alpha = empLife.coerceIn(0f, 1f) * 0.85f)
            }

            // =================================================================
            // Pursuing Crimson Interceptor Squadron — anchored at bottom of screen
            // =================================================================
            val enemyZ = currentEnemyZ()
            val enemyX = sin(animTime * (if (surgeActive > 0f) 5.8f else 2.8f)) * 0.65f
            val stunRoll = if (enemyStunSec > 0f) sin(animTime * 22f) * 55f else -enemyX * 18f

            drawInterceptor(enemyX, 0.56f, enemyZ, stunRoll, 0.92f)
            drawInterceptor(enemyX - 1.55f, 0.72f + sin(animTime * 3.1f) * 0.10f, enemyZ + 0.65f, stunRoll * 0.8f - 10f, 0.68f)
            drawInterceptor(enemyX + 1.55f, 0.72f - sin(animTime * 3.1f) * 0.10f, enemyZ + 0.65f, stunRoll * 0.8f + 10f, 0.68f)

            // Active Laser Bolts & Homing Missiles
            for (pr in projectiles) {
                if (!pr.active) continue
                if (pr.isMissile) {
                    drawMesh(mCone, trs(pr.x, pr.y, pr.z, 90f, 0f, 0f, 0.14f, 0.55f, 0.14f), 1.0f, 0.32f, 0.14f, 0.95f, 0.40f, 0.10f)
                    drawMesh(mSphere, trs(pr.x, pr.y, pr.z - 0.15f, 0f, 0f, 0f, 0.14f, 0.14f, 0.22f), 1.0f, 0.92f, 0.35f, 1.0f, 0.85f, 0.25f)
                } else {
                    drawMesh(mCylinder, trs(pr.x, pr.y, pr.z, 90f, 0f, 0f, 0.055f, 1.15f, 0.055f), pr.r, pr.g, pr.b, pr.r, pr.g, pr.b)
                }
            }

            // Sparks & Explosion Particles
            for (p in particles) {
                if (p.life > 0f) {
                    val ps = p.size * (0.4f + p.life * 0.8f)
                    drawMesh(mSphere, trs(p.x, p.y, p.z, 0f, 0f, 0f, ps, ps, ps), p.r, p.g, p.b, p.r * 0.85f, p.g * 0.85f, p.b * 0.85f, alpha = p.life.coerceIn(0f, 1f))
                }
            }
        }

        private fun drawInterceptor(cx: Float, cy: Float, cz: Float, rollDeg: Float, sc: Float) {
            val flash = enemyHitFlash
            val hullR = 0.20f + flash * 0.78f
            val hullG = 0.22f + flash * 0.65f
            val hullB = 0.28f + flash * 0.45f
            val wingR = if (surgeActive > 0f) 0.96f else 0.78f + flash * 0.22f
            val wingG = 0.14f + flash * 0.72f
            val wingB = 0.18f + flash * 0.55f

            drawMesh(mEnemyHull, trs(cx, cy, cz, 0f, 0f, rollDeg, sc, sc, sc), hullR, hullG, hullB, flash * 0.6f, flash * 0.35f, flash * 0.1f, matType = 2f)
            drawMesh(mEnemyWing, trs(cx, cy, cz, 0f, 0f, rollDeg, sc, sc, sc), wingR, wingG, wingB, if (surgeActive > 0f) 0.25f else 0.05f, 0.02f, 0.03f, matType = 2f)
            drawMesh(mEnemyWing, trs(cx, cy, cz, 0f, 0f, rollDeg, -sc, sc, sc), wingR, wingG, wingB, if (surgeActive > 0f) 0.25f else 0.05f, 0.02f, 0.03f, matType = 2f)
            // Glowing crimson cockpit visor
            drawMesh(mSphere, trs(cx, cy + 0.12f * sc, cz - 0.32f * sc, 0f, 0f, rollDeg, 0.16f * sc, 0.09f * sc, 0.32f * sc), 1.0f, 0.16f, 0.22f, 0.95f, 0.14f, 0.18f)
            // Enemy red-orange ion exhaust glow
            val efLen = (0.45f + if (surgeActive > 0f) 0.45f else 0f) * sc * (0.85f + 0.25f * sin(animTime * 24f + cx))
            drawMesh(mFlameCone, trs(cx, cy, cz + 0.62f * sc, 0f, 0f, 0f, 0.12f * sc, 0.12f * sc, efLen), 1.0f, 0.22f, 0.12f, 0.95f, 0.28f, 0.08f, alpha = 0.80f)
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

        /** Rocket exhaust flame cone extending along +Z (backward out of engine) */
        private fun buildFlameCone(segs: Int): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val tip = floatArrayOf(0f, 0f, 1.0f)
            val tipN = floatArrayOf(0f, 0f, 1f)
            for (i in 0 until segs) {
                val a0 = (i.toDouble() / segs) * 2.0 * PI; val a1 = ((i + 1).toDouble() / segs) * 2.0 * PI
                val x0 = cos(a0).toFloat(); val y0 = sin(a0).toFloat()
                val x1 = cos(a1).toFloat(); val y1 = sin(a1).toFloat()
                val b0 = floatArrayOf(x0, y0, 0f); val b1 = floatArrayOf(x1, y1, 0f)
                val m0 = floatArrayOf(x0 * 0.72f, y0 * 0.72f, 0.35f)
                val m1 = floatArrayOf(x1 * 0.72f, y1 * 0.72f, 0.35f)
                val n0 = floatArrayOf(x0, y0, 0.3f); val n1 = floatArrayOf(x1, y1, 0.3f)
                pushSmoothTri(v, n, b0, m0, m1, n0, n0, n1)
                pushSmoothTri(v, n, b0, m1, b1, n0, n1, n1)
                pushSmoothTri(v, n, m0, tip, m1, n0, tipN, n1)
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

        private fun buildOctahedron(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val top = floatArrayOf(0f, 1f, 0f); val bot = floatArrayOf(0f, -1f, 0f)
            val px = floatArrayOf(1f, 0f, 0f); val nx = floatArrayOf(-1f, 0f, 0f)
            val pz = floatArrayOf(0f, 0f, 1f); val nz = floatArrayOf(0f, 0f, -1f)
            pushFlatTri(v, n, top, pz, px); pushFlatTri(v, n, top, px, nz)
            pushFlatTri(v, n, top, nz, nx); pushFlatTri(v, n, top, nx, pz)
            pushFlatTri(v, n, bot, px, pz); pushFlatTri(v, n, bot, nz, px)
            pushFlatTri(v, n, bot, nx, nz); pushFlatTri(v, n, bot, pz, nx)
            return makeMesh(v, n)
        }

        /** Sleek multi-station sculpted player starfighter fuselage */
        private fun buildFighterHull(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            // (z, halfWidth, height, centerY)
            val stations = arrayOf(
                floatArrayOf(-1.65f, 0.02f, 0.02f, 0.00f),
                floatArrayOf(-1.05f, 0.22f, 0.14f, 0.02f),
                floatArrayOf(-0.35f, 0.36f, 0.22f, 0.04f),
                floatArrayOf( 0.45f, 0.42f, 0.22f, 0.02f),
                floatArrayOf( 1.05f, 0.38f, 0.18f, 0.00f),
                floatArrayOf( 1.12f, 0.04f, 0.04f, 0.00f)
            )
            val segs = 12
            fun ringPt(st: FloatArray, k: Int): Pair<FloatArray, FloatArray> {
                val ang = (k.toDouble() / segs) * 2.0 * PI
                val ca = cos(ang).toFloat(); val sa = sin(ang).toFloat()
                return floatArrayOf(ca * st[1], st[3] + sa * st[2], st[0]) to floatArrayOf(ca, sa, 0f)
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

        /** Right swept delta wing (mirror scale X = -1 for left wing) */
        private fun buildSweptWing(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val rF = floatArrayOf(0.28f, 0.04f, -0.52f)
            val rB = floatArrayOf(0.32f, 0.03f,  0.62f)
            val tF = floatArrayOf(1.58f, -0.02f, 0.22f)
            val tB = floatArrayOf(1.52f, -0.03f, 0.65f)
            val rFb = floatArrayOf(0.28f, -0.05f, -0.52f)
            val rBb = floatArrayOf(0.32f, -0.05f,  0.62f)
            // Top & bottom surfaces + leading/trailing edges
            pushFlatTri(v, n, rF, rB, tB); pushFlatTri(v, n, rF, tB, tF)
            pushFlatTri(v, n, rFb, tB, rBb); pushFlatTri(v, n, rFb, tF, tB)
            pushFlatTri(v, n, rF, tF, rFb); pushFlatTri(v, n, rB, rBb, tB)
            return makeMesh(v, n)
        }

        /** Aggressive angular crimson interceptor hull */
        private fun buildEnemyHull(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val stations = arrayOf(
                floatArrayOf(-1.15f, 0.02f, 0.02f, 0.00f),
                floatArrayOf(-0.45f, 0.34f, 0.19f, 0.02f),
                floatArrayOf( 0.25f, 0.42f, 0.22f, 0.01f),
                floatArrayOf( 0.72f, 0.24f, 0.16f, 0.00f),
                floatArrayOf( 0.76f, 0.02f, 0.02f, 0.00f)
            )
            val segs = 8
            fun ringPt(st: FloatArray, k: Int): Pair<FloatArray, FloatArray> {
                val ang = (k.toDouble() / segs) * 2.0 * PI
                val ca = cos(ang).toFloat(); val sa = sin(ang).toFloat()
                return floatArrayOf(ca * st[1], st[3] + sa * st[2], st[0]) to floatArrayOf(ca, sa, 0f)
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

        /** Forward-swept menacing interceptor wing */
        private fun buildEnemyWing(): Mesh {
            val v = mutableListOf<Float>(); val n = mutableListOf<Float>()
            val rF = floatArrayOf(0.24f, 0.04f, -0.35f)
            val rB = floatArrayOf(0.26f, 0.02f,  0.48f)
            val tF = floatArrayOf(1.28f, -0.10f, -0.58f)
            val tB = floatArrayOf(1.18f, -0.08f,  0.12f)
            val rFb = floatArrayOf(0.24f, -0.05f, -0.35f)
            val rBb = floatArrayOf(0.26f, -0.05f,  0.48f)
            pushFlatTri(v, n, rF, rB, tB); pushFlatTri(v, n, rF, tB, tF)
            pushFlatTri(v, n, rFb, tB, rBb); pushFlatTri(v, n, rFb, tF, tB)
            pushFlatTri(v, n, rF, tF, rFb); pushFlatTri(v, n, rB, rBb, tB)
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
                    vec3 skyTop = mix(vec3(0.03, 0.24, 0.66), vec3(0.24, 0.08, 0.28), uSurge * 0.55);
                    vec3 skyMid = mix(vec3(0.18, 0.68, 0.96), vec3(0.62, 0.24, 0.36), uSurge * 0.50);
                    vec3 skyHor = mix(vec3(0.76, 0.96, 1.00), vec3(0.98, 0.52, 0.36), uSurge * 0.50);
                    vec3 col = mix(skyHor, mix(skyMid, skyTop, smoothstep(0.10, 0.92, sy)), smoothstep(0.0, 0.60, sy));

                    // Radiant sun & atmospheric halo
                    vec2 sunPos = vec2(0.70, h + 0.24);
                    vec2 dSun = (uv - sunPos) * vec2(uAspect, 1.0);
                    float sunDist = length(dSun);
                    col += vec3(1.0, 0.94, 0.76) * exp(-sunDist * 6.0) * 0.75;
                    col += vec3(1.0, 0.99, 0.94) * smoothstep(0.052, 0.028, sunDist);

                    // Layered sunlit sky clouds
                    vec2 cUv = vec2((uv.x - 0.5) * uAspect * 1.3 + uTime * 0.015, sy * 2.5);
                    float cl = fbm(cUv * vec2(1.4, 2.5));
                    float clShade = fbm((cUv + vec2(0.04, 0.08)) * vec2(1.4, 2.5));
                    float cloudMask = smoothstep(0.47, 0.73, cl) * smoothstep(0.02, 0.22, sy) * smoothstep(0.96, 0.40, sy);
                    vec3 cloudBright = mix(vec3(1.0, 0.99, 0.96), vec3(1.0, 0.78, 0.68), uSurge * 0.45);
                    vec3 cloudDark = mix(vec3(0.64, 0.84, 0.96), vec3(0.56, 0.34, 0.44), uSurge * 0.50);
                    col = mix(col, mix(cloudDark, cloudBright, smoothstep(0.35, 0.72, clShade)), cloudMask * 0.84);

                    // Subtle high-altitude stars near zenith
                    float starMask = smoothstep(0.55, 0.95, sy);
                    float st = smoothstep(0.985, 0.998, hash(floor(uv * vec2(220.0, 140.0))));
                    col += vec3(0.90, 0.96, 1.0) * st * starMask * 0.55;

                    gl_FragColor = vec4(col, 1.0);
                    return;
                }

                // Sunlit High-Altitude Cloud Sea & Glowing Flight Corridor below
                float depth = max(0.006, h - uv.y);
                float z = 0.48 / depth;
                float x = (uv.x - 0.5) * uAspect * z;
                vec2 wPos = vec2(x, z + uDist * 0.70);

                float clouds = fbm(wPos * 0.32 + vec2(0.0, uTime * 0.15));
                vec3 deepSkySea = mix(vec3(0.06, 0.42, 0.76), vec3(0.28, 0.14, 0.32), uSurge * 0.45);
                vec3 cloudTop = mix(vec3(0.86, 0.96, 1.00), vec3(0.98, 0.74, 0.66), uSurge * 0.40);
                vec3 seaCol = mix(deepSkySea, cloudTop, smoothstep(0.32, 0.78, clouds) * 0.78);

                // Subtle holographic cyan skyway lane markers down the center
                float laneEdge = smoothstep(0.18, 0.0, abs(abs(x) - 2.3)) * smoothstep(26.0, 1.8, z);
                float dash = smoothstep(0.2, 0.8, sin(wPos.y * 1.4));
                seaCol += vec3(0.20, 0.88, 1.0) * laneEdge * dash * 0.36;

                // Blue plasma warp streaks when boosting or 250+ W
                if (uBoost > 0.01) {
                    float streak = smoothstep(0.62, 0.98, sin(x * 7.0) * sin(wPos.y * 1.1 - uTime * 11.0));
                    seaCol += vec3(0.22, 0.92, 1.0) * streak * uBoost * 0.45;
                }

                float fog = smoothstep(0.0, 0.15, depth);
                vec3 horCol = mix(vec3(0.76, 0.96, 1.00), vec3(0.98, 0.52, 0.36), uSurge * 0.50);
                seaCol = mix(horCol, seaCol, fog);
                gl_FragColor = vec4(seaCol, 1.0);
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
            uniform float uTime;
            uniform float uMatType;

            void main() {
                vec3 N = normalize(vNorm);
                vec3 L = normalize(vec3(0.55, 0.85, -0.45));
                vec3 V = normalize(vec3(0.55, 2.35, 6.2) - vWorld);
                vec3 H = normalize(L + V);

                vec3 baseCol = uColor;
                // Procedural rocky/grassy surface micro-texture on islands (matType == 1)
                if (uMatType > 0.5 && uMatType < 1.5) {
                    float p = sin(vWorld.x * 6.5 + vWorld.z * 5.5) * cos(vWorld.y * 8.0 + vWorld.x * 4.5);
                    baseCol *= (0.86 + 0.18 * p);
                }

                float diff = max(dot(N, L), 0.0);
                float hemi = N.y * 0.5 + 0.5;
                vec3 cloudBounce = vec3(0.28, 0.72, 0.94) * (1.0 - hemi) * 0.48;
                vec3 skyFill = vec3(0.84, 0.96, 1.00) * hemi * 0.44;
                vec3 col = baseCol * (cloudBounce + skyFill + vec3(1.0, 0.96, 0.88) * diff * 0.86) + uEmissive;

                // Metallic spacecraft sheen & Fresnel rim highlight
                float shininess = (uMatType > 1.5) ? 56.0 : 18.0;
                float specAmt = (uMatType > 1.5) ? 0.72 : 0.22;
                float spec = pow(max(dot(N, H), 0.0), shininess);
                float rim = pow(1.0 - max(dot(N, V), 0.0), 3.0);
                col += vec3(1.0, 0.98, 0.92) * spec * specAmt;
                col += vec3(0.38, 0.88, 1.00) * rim * 0.24;

                float dist = length(vWorld.xz);
                float fog = smoothstep(20.0, 74.0, dist);
                vec3 fogCol = mix(vec3(0.76, 0.96, 1.00), vec3(0.98, 0.52, 0.36), uSurge * 0.50);
                col = mix(col, fogCol, fog);
                gl_FragColor = vec4(col, uAlpha);
            }
        """
    }
}
