package com.jimyvon.hydrowrowdeck.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jimyvon.hydrowrowdeck.model.IntervalLiveState
import com.jimyvon.hydrowrowdeck.model.RowingMetrics
import com.jimyvon.hydrowrowdeck.model.formatClock
import com.jimyvon.hydrowrowdeck.model.formatSplit

/**
 * Full-screen embedded YouTube IFrame Player with a translucent live RowDeck HUD
 * that locks Circuit phase timing and Hydrow electromagnetic drag directly to
 * YouTube's real playback timestamp (even across pause, buffer, or scrub).
 */
class VideoWorkoutPlayerView(
    context: Context,
    private val onVideoClockUpdate: (videoSec: Double, isPlaying: Boolean) -> Unit,
    private val onTapDrag: () -> Unit,
    private val onOpenSmartTube: (videoId: String, currentSec: Int) -> Unit,
    private val onExitVideo: () -> Unit
) : FrameLayout(context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val webView: WebView
    private val phaseBadge: TextView
    private val countdownText: TextView
    private val cueText: TextView
    private val syncChip: TextView
    private val hudSplit: TextView
    private val hudWatts: TextView
    private val hudSpm: TextView
    private val hudDist: TextView
    private val hudDrag: TextView
    private val errorBanner: TextView

    private var activeVideoId: String = ""
    private var lastVideoSec: Double = 0.0
    private var isPlayingNow: Boolean = false

    init {
        setBackgroundColor(Color.BLACK)

        webView = createWebView(context)
        addView(
            webView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        // Compact translucent top HUD bar over the video
        val topHud = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 10, 16, 10)
            setBackgroundColor(Color.parseColor("#B8060E1A"))
        }

        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        phaseBadge = TextView(context).apply {
            text = "LOADING VIDEO..."
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
        }
        row1.addView(phaseBadge, wrapEnd(12))

        countdownText = TextView(context).apply {
            text = "00:00"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.WHITE)
        }
        row1.addView(countdownText, wrapEnd(14))

        cueText = TextView(context).apply {
            text = "Syncing to YouTube playhead..."
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            maxLines = 1
        }
        row1.addView(cueText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 10 })

        syncChip = pill("⏳ LOADING", Color.parseColor("#1E293B"), Color.parseColor("#FDE047")) {}
        row1.addView(syncChip, wrapEnd(8))

        val stBtn = pill("SMARTTUBE", Color.parseColor("#1E293B"), Color.parseColor("#38BDF8")) {
            if (activeVideoId.isNotBlank()) {
                onOpenSmartTube(activeVideoId, lastVideoSec.toInt().coerceAtLeast(0))
            }
        }
        row1.addView(stBtn, wrapEnd(8))

        val exitBtn = pill("✕ EXIT VIDEO", Color.parseColor("#B91C1C"), Color.WHITE) {
            stopVideo()
            onExitVideo()
        }
        row1.addView(exitBtn)

        topHud.addView(row1)

        // Compact live telemetry strip directly beneath phase row
        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 6, 0, 0)
        }
        hudSplit = hudStat(row2, "SPLIT --:--", "#FBBF24")
        hudWatts = hudStat(row2, "0 W", "#4ADE80")
        hudSpm = hudStat(row2, "0 s/m", "#E2E8F0")
        hudDist = hudStat(row2, "0 m", "#38BDF8")
        hudDrag = pill("DRAG 104 ▾", Color.parseColor("#162844"), Color.parseColor("#38BDF8")) {
            onTapDrag()
        }
        row2.addView(hudDrag)

        topHud.addView(row2)

        errorBanner = TextView(context).apply {
            text = "Embed blocked by YouTube — tap SMARTTUBE above to launch ad-free."
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#991B1B"))
            setPadding(14, 8, 14, 8)
            visibility = View.GONE
        }
        topHud.addView(
            errorBanner,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 8 }
        )

        addView(
            topHud,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP)
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(context: Context): WebView {
        return WebView(context).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
            addJavascriptInterface(JsBridge(), "RowDeckBridge")
        }
    }

    fun loadWorkoutVideo(videoId: String, startSec: Int) {
        activeVideoId = videoId
        lastVideoSec = startSec.toDouble()
        isPlayingNow = false
        errorBanner.visibility = View.GONE
        syncChip.text = "⏳ LOADING"
        syncChip.setTextColor(Color.parseColor("#FDE047"))
        (syncChip.background as? GradientDrawable)?.setColor(Color.parseColor("#1E293B"))

        val html = """
            <!DOCTYPE html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
              <style>
                html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #000; overflow: hidden; }
                #player { width: 100%; height: 100%; }
              </style>
            </head>
            <body>
              <div id="player"></div>
              <script src="https://www.youtube.com/iframe_api"></script>
              <script>
                var player = null;
                var pollId = null;
                function onYouTubeIframeAPIReady() {
                  player = new YT.Player('player', {
                    width: '100%',
                    height: '100%',
                    videoId: '$videoId',
                    playerVars: {
                      autoplay: 1,
                      controls: 1,
                      playsinline: 1,
                      rel: 0,
                      modestbranding: 1,
                      start: $startSec,
                      enablejsapi: 1,
                      origin: 'https://www.youtube.com'
                    },
                    events: {
                      onReady: function(e) {
                        try { e.target.playVideo(); } catch (err) {}
                        if (pollId) clearInterval(pollId);
                        pollId = setInterval(function() {
                          try {
                            if (player && typeof player.getCurrentTime === 'function') {
                              var t = player.getCurrentTime();
                              var s = player.getPlayerState();
                              RowDeckBridge.onVideoTime(t, s);
                            }
                          } catch (err) {}
                        }, 250);
                      },
                      onStateChange: function(e) {
                        try {
                          var t = player.getCurrentTime();
                          RowDeckBridge.onVideoTime(t, e.data);
                        } catch (err) {}
                      },
                      onError: function(e) {
                        try { RowDeckBridge.onVideoError(e.data); } catch (err) {}
                      }
                    }
                  });
                }
              </script>
            </body>
            </html>
        """.trimIndent()

        webView.loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "UTF-8", null)
    }

    fun stopVideo() {
        isPlayingNow = false
        webView.loadUrl("about:blank")
    }

    fun destroyPlayer() {
        stopVideo()
        webView.removeJavascriptInterface("RowDeckBridge")
        webView.destroy()
    }

    fun updateHud(interval: IntervalLiveState?, metrics: RowingMetrics, liveDrag: Double, targetDrag: Int) {
        if (interval != null) {
            val zoneColor = Color.parseColor(interval.zoneColorHex)
            phaseBadge.text = "⚡ ${interval.phaseLabel} (${interval.phaseIndex + 1}/${interval.totalPhases})"
            phaseBadge.setTextColor(zoneColor)
            countdownText.text = formatClock(interval.phaseRemainingSec)
            val (fb, _) = interval.cadenceFeedback(metrics.spm)
            cueText.text = "${interval.targetSpmText} • D${interval.targetDrag} • $fb • ${interval.cue}"
        }
        hudSplit.text = "SPLIT ${formatSplit(metrics.splitSecondsPer500m)}"
        hudWatts.text = "${metrics.watts} W"
        hudSpm.text = "${metrics.spm} s/m"
        hudDist.text = "%.0f m".format(metrics.distanceMeters)
        val shownDrag = if (liveDrag > 0.0) liveDrag.toInt() else targetDrag
        hudDrag.text = "DRAG $shownDrag ▾"
    }

    private inner class JsBridge {
        @JavascriptInterface
        fun onVideoTime(seconds: Double, playerState: Int) {
            // YT.PlayerState: 1 = PLAYING, 2 = PAUSED, 3 = BUFFERING, 0 = ENDED
            val playing = playerState == 1
            lastVideoSec = seconds
            isPlayingNow = playing
            mainHandler.post {
                when (playerState) {
                    1 -> {
                        syncChip.text = "🔗 VIDEO SYNCED"
                        syncChip.setTextColor(Color.parseColor("#4ADE80"))
                        (syncChip.background as? GradientDrawable)?.setColor(Color.parseColor("#064E3B"))
                    }
                    2 -> {
                        syncChip.text = "⏸ PAUSED"
                        syncChip.setTextColor(Color.parseColor("#FDE047"))
                        (syncChip.background as? GradientDrawable)?.setColor(Color.parseColor("#78350F"))
                    }
                    3 -> {
                        syncChip.text = "⏳ BUFFERING"
                        syncChip.setTextColor(Color.parseColor("#38BDF8"))
                        (syncChip.background as? GradientDrawable)?.setColor(Color.parseColor("#1E293B"))
                    }
                }
                onVideoClockUpdate(seconds, playing)
            }
        }

        @JavascriptInterface
        fun onVideoError(errorCode: Int) {
            mainHandler.post {
                errorBanner.text = "YouTube embed error ($errorCode) — tap SMARTTUBE above to open in SmartTube."
                errorBanner.visibility = View.VISIBLE
                syncChip.text = "⚠ EMBED BLOCKED"
                syncChip.setTextColor(Color.WHITE)
                (syncChip.background as? GradientDrawable)?.setColor(Color.parseColor("#991B1B"))
            }
        }
    }

    private fun hudStat(parent: LinearLayout, initial: String, colorHex: String): TextView {
        val tv = TextView(context).apply {
            text = initial
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor(colorHex))
        }
        parent.addView(tv, wrapEnd(18))
        return tv
    }

    private fun pill(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
            gravity = Gravity.CENTER
            setPadding(12, 6, 12, 6)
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
}
