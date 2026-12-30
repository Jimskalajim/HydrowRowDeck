package com.jimyvon.rowdeck.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.jimyvon.rowdeck.model.GhostState

/**
 * Hardware-accelerated 3D WebGL Coral Reef Predator Chase host.
 * Streams live /dev/ttyS1 watts, SPM, and velocity into assets/coral_chase.html
 * and bridges dynamic electromagnetic drag + per-profile high scores back to RowDeck.
 */
class PredatorChaseView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onRequestDrag: ((Int) -> Unit)? = null
    var onDynamicDragToggled: ((Boolean) -> Unit)? = null

    private var webView: WebView? = null
    private var pageReady = false
    private var profileName = "Rower 1"
    private var dynamicDragEnabled = true

    private val prefs by lazy {
        context.getSharedPreferences("rowdeck_chase_scores", Context.MODE_PRIVATE)
    }

    init {
        setBackgroundColor(Color.parseColor("#083B54"))
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val wv = WebView(context).apply {
            setBackgroundColor(Color.parseColor("#083B54"))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                allowFileAccess = true
                mediaPlaybackRequiresUserGesture = false
            }
            addJavascriptInterface(ChaseJsBridge(), "RowDeckBridge")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    pageReady = true
                    pushBestScore()
                }
            }
            loadUrl("file:///android_asset/coral_chase.html")
        }
        addView(wv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        webView = wv
        return wv
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        if (visibility == View.VISIBLE) {
            ensureWebView().onResume()
        } else {
            webView?.onPause()
        }
    }

    fun setProfile(name: String) {
        profileName = name
        pushBestScore()
    }

    fun isDynamicDragEnabled(): Boolean = dynamicDragEnabled

    fun resetRun() {
        ensureWebView()
        if (pageReady) {
            webView?.evaluateJavascript("window.resetChaseRun && window.resetChaseRun();", null)
            pushBestScore()
        }
    }

    fun updateState(state: GhostState) {
        if (!pageReady || visibility != View.VISIBLE) return
        val m = state.metrics
        val js = "window.updateTelemetry && window.updateTelemetry(${m.watts}, ${m.spm}, %.3f, ${state.isRacing});"
            .format(java.util.Locale.US, m.metersPerSecond)
        webView?.evaluateJavascript(js, null)
    }

    private fun pushBestScore() {
        if (!pageReady) return
        val best = prefs.getInt(bestKey(profileName), 0)
        webView?.evaluateJavascript("window.setBestScore && window.setBestScore($best);", null)
    }

    private fun bestKey(name: String): String = "best_${name.lowercase()}"

    private inner class ChaseJsBridge {
        @JavascriptInterface
        fun setDrag(targetDrag: Int) {
            post { onRequestDrag?.invoke(targetDrag) }
        }

        @JavascriptInterface
        fun onDynamicDragToggled(enabled: Boolean) {
            dynamicDragEnabled = enabled
            post { onDynamicDragToggled?.invoke(enabled) }
        }

        @JavascriptInterface
        fun saveBestScore(score: Int) {
            val key = bestKey(profileName)
            val prev = prefs.getInt(key, 0)
            if (score > prev) {
                prefs.edit().putInt(key, score).apply()
            }
        }
    }
}
