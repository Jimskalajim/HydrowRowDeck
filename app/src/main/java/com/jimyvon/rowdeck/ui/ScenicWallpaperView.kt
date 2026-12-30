package com.jimyvon.rowdeck.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.jimyvon.rowdeck.data.WallpaperTheme
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max

/**
 * High-detail, user-changeable scenic water wallpaper backdrop for the
 * Wake-Up Profile Picker and Projectivy-style Personal Start Page.
 * Renders 5 live-animated OpenGL ES 2.0 scenic water environments at native
 * resolution, or a custom full-bleed photo from device storage, with a sleek
 * dark gradient scrim so translucent glass cards stay razor-sharp.
 */
class ScenicWallpaperView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private val glView: GLSurfaceView
    private val renderer: WaterBackdropRenderer
    private val photoView: ImageView
    private val scrimView: View
    private var activeTheme: WallpaperTheme = WallpaperTheme.ALPINE_SUNRISE
    private var isResumed = false

    init {
        setBackgroundColor(Color.parseColor("#061322"))

        renderer = WaterBackdropRenderer()
        glView = GLSurfaceView(context).apply {
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 0, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        addView(glView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        photoView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        addView(photoView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Subtle dark gradient scrim (darker at top/bottom for crisp glass card contrast)
        scrimView = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(145, 4, 12, 24),
                    Color.argb(85, 5, 14, 28),
                    Color.argb(165, 4, 10, 20)
                )
            )
        }
        addView(scrimView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setTheme(theme: WallpaperTheme, customFile: File? = null) {
        activeTheme = theme
        if (theme == WallpaperTheme.CUSTOM_PHOTO && customFile != null && customFile.exists()) {
            val bmp = BitmapFactory.decodeFile(customFile.absolutePath)
            if (bmp != null) {
                photoView.setImageBitmap(bmp)
                photoView.visibility = View.VISIBLE
                glView.visibility = View.GONE
                if (isResumed) glView.onPause()
                return
            }
        }
        photoView.visibility = View.GONE
        glView.visibility = View.VISIBLE
        renderer.themeIndex = if (theme.shaderIndex >= 0) theme.shaderIndex else 0
        if (isResumed) glView.onResume()
    }

    fun resumeWallpaper() {
        isResumed = true
        if (glView.visibility == View.VISIBLE) {
            glView.onResume()
        }
    }

    fun pauseWallpaper() {
        isResumed = false
        glView.onPause()
    }

    private class WaterBackdropRenderer : GLSurfaceView.Renderer {
        @Volatile var themeIndex: Int = 0
        private var prog = 0
        private var widthPx = 1
        private var heightPx = 1
        private var animTime = 0f
        private var lastNs = 0L
        private lateinit var quadBuf: FloatBuffer

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glClearColor(0.02f, 0.08f, 0.16f, 1f)
            prog = createProgram(VS, FS)
            val verts = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
            quadBuf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(verts); position(0)
            }
            lastNs = System.nanoTime()
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            widthPx = max(1, width)
            heightPx = max(1, height)
            GLES20.glViewport(0, 0, widthPx, heightPx)
        }

        override fun onDrawFrame(gl: GL10?) {
            val now = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((now - lastNs) / 1e9f).coerceIn(0.004f, 0.05f)
            lastNs = now
            animTime += dt

            GLES20.glUseProgram(prog)
            val aPos = GLES20.glGetAttribLocation(prog, "aPos")
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quadBuf)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uTime"), animTime)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uAspect"), widthPx.toFloat() / max(1, heightPx))
            GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uTheme"), themeIndex.toFloat())
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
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
        private const val VS = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        private const val FS = """
            precision mediump float;
            varying vec2 vUv;
            uniform float uTime;
            uniform float uAspect;
            uniform float uTheme;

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
                    p *= 2.04;
                    a *= 0.5;
                }
                return v;
            }

            // Mountain / coastline height profile per theme
            float landHeight(float x, float theme) {
                if (theme < 0.5) {
                    // Alpine Lake Sunrise: dramatic jagged snow peaks
                    float m1 = 0.14 + 0.11 * sin(x * 3.2 + 0.4) + 0.06 * sin(x * 7.8) + 0.03 * cos(x * 16.0);
                    float m2 = 0.08 + 0.05 * sin(x * 5.1 + 2.2) + 0.025 * sin(x * 13.0);
                    return max(m1 * smoothstep(0.18, 0.65, abs(x - 0.48) + 0.25), m2);
                } else if (theme < 1.5) {
                    // Turquoise Tropical Lagoon: low palm island off center-right
                    return exp(-pow((x - 0.62) * 5.2, 2.0)) * 0.055 + exp(-pow((x - 0.56) * 10.0, 2.0)) * 0.025;
                } else if (theme < 2.5) {
                    // Golden Hour River: tree-lined banks framing a wide central river valley
                    float bank = smoothstep(0.12, 0.48, abs(x - 0.50));
                    return bank * (0.09 + 0.035 * sin(x * 19.0) + 0.02 * cos(x * 33.0));
                } else if (theme < 3.5) {
                    // Pacific Sunset Cove: dramatic coastal sea stacks & headlands
                    float stack1 = exp(-pow((x - 0.42) * 18.0, 2.0)) * 0.12;
                    float stack2 = exp(-pow((x - 0.52) * 24.0, 2.0)) * 0.08;
                    float headland = smoothstep(0.28, 0.52, abs(x - 0.48)) * (0.14 + 0.03 * sin(x * 14.0));
                    return max(max(stack1, stack2), headland);
                } else {
                    // Moonlit Midnight Bay: serene fjord mountain walls
                    float valley = smoothstep(0.06, 0.52, abs(x - 0.50));
                    return 0.04 + valley * (0.18 + 0.045 * sin(x * 8.5 + 1.1) + 0.02 * cos(x * 19.0));
                }
            }

            vec3 renderSkyAndLand(vec2 uv, float h, float theme) {
                float sy = clamp((uv.y - h) / (1.0 - h), 0.0, 1.0);
                vec3 topCol; vec3 midCol; vec3 horCol;
                vec2 sunPos; vec3 sunCol;
                vec3 landDark; vec3 landLit;

                if (theme < 0.5) {
                    // 0: Alpine Lake Sunrise
                    topCol = vec3(0.12, 0.28, 0.56);
                    midCol = vec3(0.48, 0.62, 0.78);
                    horCol = vec3(0.98, 0.78, 0.58);
                    sunPos = vec2(0.32, h + 0.18);
                    sunCol = vec3(1.0, 0.92, 0.72);
                    landDark = vec3(0.09, 0.16, 0.20);
                    landLit = vec3(0.74, 0.66, 0.60);
                } else if (theme < 1.5) {
                    // 1: Turquoise Lagoon
                    topCol = vec3(0.05, 0.42, 0.84);
                    midCol = vec3(0.26, 0.76, 0.96);
                    horCol = vec3(0.80, 0.97, 0.98);
                    sunPos = vec2(0.24, h + 0.26);
                    sunCol = vec3(1.0, 0.97, 0.86);
                    landDark = vec3(0.08, 0.34, 0.20);
                    landLit = vec3(0.24, 0.58, 0.28);
                } else if (theme < 2.5) {
                    // 2: Golden Hour River
                    topCol = vec3(0.14, 0.44, 0.58);
                    midCol = vec3(0.84, 0.74, 0.56);
                    horCol = vec3(1.00, 0.82, 0.48);
                    sunPos = vec2(0.46, h + 0.12);
                    sunCol = vec3(1.0, 0.90, 0.62);
                    landDark = vec3(0.16, 0.15, 0.10);
                    landLit = vec3(0.58, 0.38, 0.16);
                } else if (theme < 3.5) {
                    // 3: Pacific Sunset Cove
                    topCol = vec3(0.12, 0.14, 0.36);
                    midCol = vec3(0.52, 0.26, 0.42);
                    horCol = vec3(1.00, 0.58, 0.26);
                    sunPos = vec2(0.36, h + 0.14);
                    sunCol = vec3(1.0, 0.84, 0.48);
                    landDark = vec3(0.08, 0.08, 0.12);
                    landLit = vec3(0.32, 0.20, 0.18);
                } else {
                    // 4: Moonlit Midnight Bay
                    topCol = vec3(0.02, 0.05, 0.14);
                    midCol = vec3(0.06, 0.14, 0.28);
                    horCol = vec3(0.16, 0.28, 0.42);
                    sunPos = vec2(0.38, h + 0.28);
                    sunCol = vec3(0.86, 0.93, 1.00);
                    landDark = vec3(0.03, 0.07, 0.13);
                    landLit = vec3(0.11, 0.19, 0.30);
                }

                vec3 col = mix(horCol, mix(midCol, topCol, smoothstep(0.14, 0.92, sy)), smoothstep(0.0, 0.62, sy));

                // Sun or Crescent Moon + soft atmospheric glow
                vec2 dSun = (uv - sunPos) * vec2(uAspect, 1.0);
                float sd = length(dSun);
                col += sunCol * exp(-sd * 5.2) * (theme > 3.5 ? 0.36 : 0.68);
                if (theme > 3.5) {
                    // Crisp crescent moon + subtle starry sky
                    float disc = smoothstep(0.042, 0.036, sd);
                    float cut = smoothstep(0.038, 0.032, length(dSun - vec2(0.015, 0.008)));
                    col += vec3(0.95, 0.98, 1.0) * clamp(disc - cut, 0.0, 1.0);
                    float st = smoothstep(0.988, 0.999, hash(floor(uv * vec2(260.0, 150.0))));
                    col += vec3(0.82, 0.90, 1.0) * st * smoothstep(0.15, 0.85, sy) * 0.65;
                } else {
                    col += vec3(1.0, 0.98, 0.92) * smoothstep(0.044, 0.022, sd);
                }

                // Soft drifting clouds
                vec2 cUv = vec2((uv.x - 0.5) * uAspect * 1.2 + uTime * 0.006, sy * 2.4);
                float cl = fbm(cUv * vec2(1.5, 2.5));
                float cloudMask = smoothstep(0.46, 0.76, cl) * smoothstep(0.03, 0.28, sy) * smoothstep(0.96, 0.38, sy);
                vec3 cloudCol = mix(horCol, vec3(1.0, 0.98, 0.95), theme > 3.5 ? 0.20 : 0.65);
                col = mix(col, cloudCol, cloudMask * (theme > 3.5 ? 0.25 : 0.55));

                // Land / mountain silhouette with soft horizon mist
                float lh = landHeight(uv.x, theme);
                if (sy < lh) {
                    float ridge = smoothstep(0.0, lh, sy);
                    vec3 lCol = mix(landDark, landLit, ridge * 0.75);
                    float mist = smoothstep(lh, 0.0, sy) * 0.35;
                    col = mix(lCol, horCol, mist);
                }
                return col;
            }

            void main() {
                vec2 uv = vUv;
                float h = 0.48;
                float theme = uTheme;

                if (uv.y >= h) {
                    gl_FragColor = vec4(renderSkyAndLand(uv, h, theme), 1.0);
                    return;
                }

                // Perspective calm water plane with live animated ripples & mirrored reflections
                float depth = max(0.004, h - uv.y);
                float z = 0.32 / depth;
                float x = (uv.x - 0.5) * uAspect * z;

                float r1 = sin(x * 2.4 + z * 1.6 - uTime * 1.35) * cos(z * 2.2 - uTime * 0.95);
                float r2 = sin(x * 5.2 - z * 3.8 + uTime * 1.85) * 0.45;
                float ripple = (r1 + r2) * (0.012 + 0.018 * smoothstep(0.0, 0.35, depth));

                vec2 reflUv = vec2(clamp(uv.x + ripple * 0.65, 0.0, 1.0), clamp(h + (h - uv.y) * 1.05 + ripple * 0.4, h, 1.0));
                vec3 refl = renderSkyAndLand(reflUv, h, theme);

                // Base water tint per theme
                vec3 waterTint;
                if (theme < 0.5) {
                    waterTint = vec3(0.06, 0.22, 0.28);
                } else if (theme < 1.5) {
                    waterTint = vec3(0.02, 0.62, 0.70);
                } else if (theme < 2.5) {
                    waterTint = vec3(0.18, 0.24, 0.26);
                } else if (theme < 3.5) {
                    waterTint = vec3(0.08, 0.14, 0.26);
                } else {
                    waterTint = vec3(0.02, 0.08, 0.18);
                }

                float fresnel = pow(1.0 - clamp(depth * 2.0, 0.0, 1.0), 2.2);
                vec3 col = mix(waterTint, refl, 0.42 + fresnel * 0.52);

                // Turquoise Lagoon underwater caustics
                if (theme > 0.5 && theme < 1.5) {
                    float c1 = abs(sin(x * 2.8 + sin(z * 2.0 + uTime * 1.2)) * cos(z * 2.4 - uTime * 0.9));
                    float caust = pow(1.0 - c1, 4.5) * smoothstep(14.0, 1.2, z);
                    col += vec3(0.32, 0.96, 0.88) * caust * 0.36;
                }

                // Shimmering sun/moon glitter path across the water
                float sunX = (theme < 0.5) ? 0.32 : (theme < 1.5) ? 0.24 : (theme < 2.5) ? 0.46 : (theme < 3.5) ? 0.36 : 0.38;
                vec3 glintCol = (theme > 3.5) ? vec3(0.84, 0.92, 1.0) : vec3(1.0, 0.92, 0.70);
                float glint = exp(-abs(uv.x - sunX) * 10.5) * smoothstep(0.15, 0.92, r1 * 0.5 + 0.5) * smoothstep(0.0, 0.16, depth);
                col += glintCol * glint * (theme > 3.5 ? 0.55 : 0.72);

                // Soft horizon shoreline mist blend
                float horBlend = smoothstep(0.0, 0.045, depth);
                col = mix(refl, col, horBlend);

                gl_FragColor = vec4(col, 1.0);
            }
        """
    }
}
