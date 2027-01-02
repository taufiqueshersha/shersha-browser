package com.shersha.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.MutableContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.MediaStore
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebResponse
import org.mozilla.geckoview.WebExtension
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAd
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAdLoadCallback
import com.google.android.material.switchmaterial.SwitchMaterial
import com.shersha.browser.databinding.ActivityMainBinding
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrivacyPrefs
    private var lastStatsUiMs = 0L
    private var pendingSnapYtUrl: String? = null
    private var isExpiryAdShowing = false
    private var isActivityForeground = false
    private var wasNetworkConnected = true
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var lastAutoAdShownMs = System.currentTimeMillis()
    private var appOpenShownThisSession = false
    private var bannerAdView: AdView? = null
    private var activeNativeAd: NativeAd? = null
    private val passHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val passTickerRunnable = object : Runnable {
        override fun run() {
            syncAdBlockPassState(triggerExpiryAd = true)
            val now = System.currentTimeMillis()
            val adBlockActive = prefs.shieldsEnabled && prefs.adBlockUnlockUntilMs > now
            if (isActivityForeground && !adBlockActive && !isExpiryAdShowing && (now - lastAutoAdShownMs >= 60_000L)) {
                lastAutoAdShownMs = now
                showAutoMinuteInterstitialAd()
            }
            passHandler.postDelayed(this, 15_000L)
        }
    }
    private val tabs = MediaKeepAlive.activeTabs
    private var currentTabIndex: Int
        get() = MediaKeepAlive.activeIndex
        set(value) { MediaKeepAlive.activeIndex = value }

    private lateinit var mobileUa: String
    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var customFullscreenView: View? = null
    private var customFullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var customFullscreenContainer: FrameLayout? = null
    private var prevRequestedOrientation: Int = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var isCssFullscreenActive = false

    private var fsSpeechRecognizer: android.speech.SpeechRecognizer? = null
    private var fsZoomResetAction: (() -> Unit)? = null

    private fun applyVideoObjectFitCss(fitMode: String) {
        val wv = currentTab()?.webView ?: return
        val cssFit = when (fitMode) {
            "crop" -> "cover"
            "stretch" -> "fill"
            else -> "contain"
        }
        val js = """
            (function(){
              try {
                var id = 'shersha_fs_fit_style';
                var el = document.getElementById(id);
                if (!el) {
                  el = document.createElement('style');
                  el.id = id;
                  (document.head || document.documentElement).appendChild(el);
                }
                el.textContent = 'video, .html5-main-video { object-fit: $cssFit !important; width: 100vw !important; height: 100vh !important; max-width: 100vw !important; max-height: 100vh !important; left: 0 !important; top: 0 !important; background: #000 !important; }';
                document.querySelectorAll('video').forEach(function(v){
                  v.style.setProperty('object-fit', '$cssFit', 'important');
                });
              } catch(e){}
            })();
        """.trimIndent()
        try { wv.evaluateJavascript(js, null) } catch (_: Exception) {}
    }

    private fun clearVideoObjectFitCss() {
        val wv = currentTab()?.webView ?: return
        val js = """
            (function(){
              try {
                var el = document.getElementById('shersha_fs_fit_style');
                if (el) el.remove();
                document.querySelectorAll('video').forEach(function(v){
                  v.style.removeProperty('object-fit');
                });
              } catch(e){}
            })();
        """.trimIndent()
        try { wv.evaluateJavascript(js, null) } catch (_: Exception) {}
    }

    private fun controlActiveVideoJs(cmd: String, value: Double = 0.0) {
        val wv = currentTab()?.webView ?: return
        val js = when (cmd) {
            "seek_rel" -> "(function(){var v=document.querySelector('video');if(v){v.currentTime=Math.max(0,(v.currentTime||0)+($value));}})();"
            "play" -> "(function(){var v=document.querySelector('video');if(v)v.play();})();"
            "pause" -> "(function(){var v=document.querySelector('video');if(v)v.pause();})();"
            else -> ""
        }
        if (js.isNotEmpty()) {
            try { wv.evaluateJavascript(js, null) } catch (_: Exception) {}
        }
    }

    private fun applyImmersiveFullscreenChrome(enable: Boolean) {
        try {
            if (enable) {
                binding.topBar.visibility = View.GONE
                binding.bottomBar.visibility = View.GONE
                binding.progressBar.visibility = View.GONE
                binding.btnDownloadVideo.visibility = View.GONE
                binding.adBannerContainer.visibility = View.GONE
                binding.root.setPadding(0, 0, 0, 0)
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val lp = window.attributes
                    lp.layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    window.attributes = lp
                }
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    window.setDecorFitsSystemWindows(false)
                    window.insetsController?.let { ic ->
                        ic.hide(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars())
                        ic.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                } else {
                    @Suppress("DEPRECATION")
                    window.decorView.systemUiVisibility = (
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    )
                }
            } else {
                clearVideoObjectFitCss()
                binding.topBar.visibility = View.VISIBLE
                binding.bottomBar.visibility = View.VISIBLE
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val lp = window.attributes
                    lp.layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                    window.attributes = lp
                }
                // Snap cleanly back to portrait first so Vivo/FuntouchOS never leaves tilted/gapped chrome
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    window.insetsController?.show(
                        android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars()
                    )
                } else {
                    @Suppress("DEPRECATION")
                    window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
                }
                // Keep setDecorFitsSystemWindows consistent with initial launch to avoid double inset padding!
                val refreshInsets = Runnable {
                    try {
                        androidx.core.view.ViewCompat.requestApplyInsets(binding.root)
                        window.decorView.requestApplyInsets()
                        binding.root.requestLayout()
                        binding.webViewContainer.requestLayout()
                        updateVideoButtonUi()
                    } catch (_: Exception) {}
                }
                refreshInsets.run()
                binding.root.postDelayed(refreshInsets, 160L)
                binding.root.postDelayed(refreshInsets, 450L)
                binding.root.postDelayed({
                    try {
                        if (customFullscreenContainer == null && !isCssFullscreenActive) {
                            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            refreshInsets.run()
                        }
                    } catch (_: Exception) {}
                }, 650L)
            }
        } catch (_: Exception) {}
    }

    private fun enterWebFullscreen(view: View, callback: WebChromeClient.CustomViewCallback?) {
        if (customFullscreenView != null) {
            try { callback?.onCustomViewHidden() } catch (_: Exception) {}
            return
        }
        prevRequestedOrientation = requestedOrientation
        customFullscreenView = view
        customFullscreenCallback = callback
        val decor = window.decorView as? FrameLayout ?: return
        val dp = resources.displayMetrics.density

        val videoWrap = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        videoWrap.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        var currentScale = 1.0f
        var panX = 0f
        var panY = 0f
        var fitMode = "fit" // fit | crop | stretch

        val hudTv = TextView(this).apply {
            visibility = View.GONE
            textSize = 15f
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            setPadding((18 * dp).toInt(), (9 * dp).toInt(), (18 * dp).toInt(), (9 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 20 * dp
                setColor(Color.argb(205, 10, 15, 28))
                setStroke((1.5f * dp).toInt(), Color.parseColor("#38BDF8"))
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER
            )
        }
        val hideHudRunnable = Runnable { hudTv.visibility = View.GONE }
        fun showHud(msg: String, durationMs: Long = 950L) {
            hudTv.text = msg
            hudTv.visibility = View.VISIBLE
            hudTv.removeCallbacks(hideHudRunnable)
            hudTv.postDelayed(hideHudRunnable, durationMs)
        }

        // Floating MX Player-style top bar (Exit + Fit/Crop/Stretch + Mic Voice Control + 1x Reset)
        val topHudBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(185, 0, 0, 0), Color.TRANSPARENT)
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP
            )
        }
        val hideBarRunnable = Runnable { topHudBar.visibility = View.GONE }
        fun showTopBarBriefly() {
            topHudBar.visibility = View.VISIBLE
            topHudBar.removeCallbacks(hideBarRunnable)
            topHudBar.postDelayed(hideBarRunnable, 3800L)
        }

        fun makePillBtn(label: String, strokeHex: String): Button {
            return Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 11.5f
                setTextColor(Color.WHITE)
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 16 * dp
                    setColor(Color.argb(190, 15, 23, 42))
                    setStroke((1 * dp).toInt(), Color.parseColor(strokeHex))
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    (34 * dp).toInt()
                ).apply { rightMargin = (8 * dp).toInt() }
            }
        }

        val btnExit = makePillBtn("← Exit", "#EF4444").apply {
            setOnClickListener { exitWebFullscreen() }
        }
        val btnFit = makePillBtn("Fit Screen", "#38BDF8")
        val btnReset = makePillBtn("1x Reset", "#A855F7").apply { visibility = View.GONE }
        val btnVoice = makePillBtn("🎤 Voice", "#FBBF24")

        fun applyScaleTransform(scale: Float) {
            currentScale = scale.coerceIn(1.0f, 3.5f)
            videoWrap.scaleX = currentScale
            videoWrap.scaleY = currentScale
            if (currentScale <= 1.02f) {
                panX = 0f
                panY = 0f
                videoWrap.translationX = 0f
                videoWrap.translationY = 0f
                btnReset.visibility = View.GONE
            } else {
                val maxTx = (videoWrap.width * (currentScale - 1f)) / 2f
                val maxTy = (videoWrap.height * (currentScale - 1f)) / 2f
                panX = panX.coerceIn(-maxTx, maxTx)
                panY = panY.coerceIn(-maxTy, maxTy)
                videoWrap.translationX = panX
                videoWrap.translationY = panY
                btnReset.visibility = View.VISIBLE
            }
        }

        fun cycleFitMode(target: String? = null) {
            fitMode = target ?: when (fitMode) {
                "fit" -> "crop"
                "crop" -> "stretch"
                else -> "fit"
            }
            when (fitMode) {
                "crop" -> {
                    btnFit.text = "Crop (Full)"
                    applyVideoObjectFitCss("crop")
                    applyScaleTransform(1.28f)
                    showHud("Fill Screen (No Sidebars)")
                }
                "stretch" -> {
                    btnFit.text = "Stretch"
                    applyVideoObjectFitCss("stretch")
                    applyScaleTransform(1.0f)
                    showHud("Stretch Mode")
                }
                else -> {
                    btnFit.text = "Fit Screen"
                    applyVideoObjectFitCss("fit")
                    applyScaleTransform(1.0f)
                    showHud("Fit Mode")
                }
            }
            showTopBarBriefly()
        }

        btnFit.setOnClickListener { cycleFitMode() }
        btnReset.setOnClickListener {
            fitMode = "fit"
            btnFit.text = "Fit Screen"
            applyVideoObjectFitCss("fit")
            applyScaleTransform(1.0f)
            showHud("Zoom 1.0x Reset")
            showTopBarBriefly()
        }
        fsZoomResetAction = { btnReset.performClick() }

        val audioMgr = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        val maxVol = audioMgr.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)

        fun handleFullscreenVoiceCommand(rawText: String) {
            val t = rawText.lowercase(java.util.Locale.ROOT)
            when {
                t.contains("exit") || t.contains("bahar") || t.contains("band") || t.contains("close") -> {
                    showHud("Exiting Fullscreen")
                    exitWebFullscreen()
                }
                t.contains("mute") || t.contains("chup") || t.contains("silent") -> {
                    audioMgr.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0)
                    showHud("Muted 🔇")
                }
                t.contains("unmute") -> {
                    val v = (maxVol * 0.6f).toInt().coerceIn(1, maxVol)
                    audioMgr.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v, 0)
                    showHud("Unmuted 🔊")
                }
                t.contains("volume") || t.contains("awaaz") || t.contains("awaz") || t.contains("sound") -> {
                    val cur = audioMgr.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                    val down = t.contains("kam") || t.contains("down") || t.contains("low") || t.contains("ghata")
                    val step = (maxVol * 0.2f).toInt().coerceAtLeast(1)
                    val nv = if (down) (cur - step).coerceAtLeast(0) else (cur + step).coerceAtMost(maxVol)
                    audioMgr.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, nv, 0)
                    showHud("🔊 Volume ${((nv * 100f) / maxVol).toInt()}%")
                }
                t.contains("brightness") || t.contains("light") || t.contains("roshni") -> {
                    val cur = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
                    val down = t.contains("kam") || t.contains("down") || t.contains("low") || t.contains("ghata")
                    val nb = if (down) (cur - 0.2f).coerceAtLeast(0.05f) else (cur + 0.2f).coerceAtMost(1.0f)
                    val lp = window.attributes
                    lp.screenBrightness = nb
                    window.attributes = lp
                    showHud("☀ Brightness ${(nb * 100).toInt()}%")
                }
                t.contains("zoom out") || t.contains("fit") || t.contains("normal") || t.contains("chhota") -> {
                    cycleFitMode("fit")
                }
                t.contains("zoom") || t.contains("bada") || t.contains("crop") || t.contains("fill") || t.contains("full") -> {
                    cycleFitMode("crop")
                }
                t.contains("aage") || t.contains("forward") || t.contains("skip") || t.contains("next") -> {
                    controlActiveVideoJs("seek_rel", 15.0)
                    showHud("⏩ +15s")
                }
                t.contains("peeche") || t.contains("piche") || t.contains("back") || t.contains("rewind") -> {
                    controlActiveVideoJs("seek_rel", -15.0)
                    showHud("⏪ -15s")
                }
                t.contains("pause") || t.contains("roko") || t.contains("stop") || t.contains("ruk") -> {
                    controlActiveVideoJs("pause")
                    showHud("⏸ Paused")
                }
                t.contains("play") || t.contains("chalao") || t.contains("resume") -> {
                    controlActiveVideoJs("play")
                    showHud("▶ Playing")
                }
                else -> showHud("Heard: $rawText", 1500L)
            }
        }

        btnVoice.setOnClickListener {
            showTopBarBriefly()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                showHud("Grant Mic permission in Settings")
                return@setOnClickListener
            }
            try {
                fsSpeechRecognizer?.destroy()
                val sr = android.speech.SpeechRecognizer.createSpeechRecognizer(this)
                fsSpeechRecognizer = sr
                sr.setRecognitionListener(object : android.speech.RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { showHud("🎤 Listening…", 2500L) }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) { showHud("Voice: try again") }
                    override fun onResults(results: Bundle?) {
                        val list = results?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)
                        val cmd = list?.firstOrNull().orEmpty()
                        if (cmd.isNotBlank()) handleFullscreenVoiceCommand(cmd)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                }
                sr.startListening(intent)
            } catch (_: Exception) {
                showHud("Voice unavailable")
            }
        }

        topHudBar.addView(btnExit)
        topHudBar.addView(btnFit)
        topHudBar.addView(btnReset)
        topHudBar.addView(btnVoice)

        val scaleDetector = android.view.ScaleGestureDetector(
            this,
            object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                    applyScaleTransform(currentScale * detector.scaleFactor)
                    showHud(String.format(java.util.Locale.US, "Zoom %.1fx", currentScale))
                    return true
                }
            }
        )

        var downX = 0f
        var downY = 0f
        var lastX = 0f
        var lastY = 0f
        var dragMode = 0 // 0=none, 1=bright, 2=vol, 3=seek, 4=pan
        var startBright = 0.5f
        var startVol = 0
        var lastTapTime = 0L
        var lastTapX = 0f

        // Custom FrameLayout that PROPERLY intercepts Pinch, Brightness, Volume, Seek & Pan without breaking single-tap YouTube controls!
        val container = object : FrameLayout(this) {
            override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
                scaleDetector.onTouchEvent(ev)
                if (ev.pointerCount >= 2 || scaleDetector.isInProgress) {
                    return true
                }
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = ev.x
                        downY = ev.y
                        lastX = ev.x
                        lastY = ev.y
                        dragMode = 0
                        startBright = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
                        startVol = audioMgr.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 280L && kotlin.math.abs(ev.x - lastTapX) < 120 * dp) {
                            lastTapTime = 0L
                            if (ev.x < width / 2f) {
                                controlActiveVideoJs("seek_rel", -10.0)
                                showHud("⏪ -10s")
                            } else {
                                controlActiveVideoJs("seek_rel", 10.0)
                                showHud("⏩ +10s")
                            }
                            return true
                        }
                        lastTapTime = now
                        lastTapX = ev.x
                        showTopBarBriefly()
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx = ev.x - downX
                        val dy = downY - ev.y
                        if (kotlin.math.abs(dx) > 16 * dp || kotlin.math.abs(dy) > 16 * dp) {
                            val inLeftEdge = downX < width * 0.22f
                            val inRightEdge = downX > width * 0.78f
                            val inBottomSeek = downY > height * 0.78f
                            dragMode = when {
                                currentScale > 1.08f && inLeftEdge && kotlin.math.abs(dy) > kotlin.math.abs(dx) -> 1
                                currentScale > 1.08f && inRightEdge && kotlin.math.abs(dy) > kotlin.math.abs(dx) -> 2
                                currentScale > 1.08f && inBottomSeek && kotlin.math.abs(dx) > kotlin.math.abs(dy) -> 3
                                currentScale > 1.08f -> 4
                                kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.15f -> if (downX < width / 2f) 1 else 2
                                kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.15f -> 3
                                else -> 0
                            }
                            if (dragMode != 0) return true
                        }
                    }
                }
                return super.onInterceptTouchEvent(ev)
            }

            override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
                scaleDetector.onTouchEvent(ev)
                if (ev.pointerCount >= 2 || scaleDetector.isInProgress) return true
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val h = height.coerceAtLeast(1).toFloat()
                        val w = width.coerceAtLeast(1).toFloat()
                        val dyTotal = downY - ev.y
                        val dxStep = ev.x - lastX
                        val dyStep = ev.y - lastY
                        lastX = ev.x
                        lastY = ev.y
                        when (dragMode) {
                            1 -> {
                                val nb = (startBright + (dyTotal / (h * 0.65f))).coerceIn(0.05f, 1.0f)
                                val lp = window.attributes
                                lp.screenBrightness = nb
                                window.attributes = lp
                                showHud("☀ Brightness ${(nb * 100).toInt()}%")
                            }
                            2 -> {
                                val nv = (startVol + kotlin.math.round((dyTotal / (h * 0.55f)) * maxVol).toInt()).coerceIn(0, maxVol)
                                audioMgr.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, nv, 0)
                                showHud("🔊 Volume ${((nv * 100f) / maxVol).toInt()}%")
                            }
                            3 -> {
                                val deltaSec = ((ev.x - downX) / w) * 60.0
                                showHud(String.format(java.util.Locale.US, "%s %.0fs", if (deltaSec >= 0) "⏩ +" else "⏪ ", deltaSec))
                            }
                            4 -> {
                                panX += dxStep
                                panY += dyStep
                                applyScaleTransform(currentScale)
                            }
                        }
                        return true
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        if (dragMode == 3) {
                            val w = width.coerceAtLeast(1).toFloat()
                            val deltaSec = ((ev.x - downX) / w) * 60.0
                            if (kotlin.math.abs(deltaSec) >= 2.0) {
                                controlActiveVideoJs("seek_rel", deltaSec)
                                showHud(String.format(java.util.Locale.US, "%s %.0fs", if (deltaSec >= 0) "⏩ +" else "⏪ ", deltaSec))
                            }
                        }
                        dragMode = 0
                        return true
                    }
                }
                return true
            }
        }.apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            keepScreenOn = true
        }

        container.addView(videoWrap)
        container.addView(topHudBar)
        container.addView(hudTv)
        customFullscreenContainer = container
        decor.addView(container)
        applyImmersiveFullscreenChrome(true)
        showTopBarBriefly()
    }

    private fun exitWebFullscreen() {
        try { fsSpeechRecognizer?.destroy() } catch (_: Exception) {}
        fsSpeechRecognizer = null
        fsZoomResetAction = null
        val hadCustom = customFullscreenContainer != null
        val container = customFullscreenContainer
        val decor = window.decorView as? FrameLayout
        if (container != null) {
            try { container.removeAllViews() } catch (_: Exception) {}
            try { decor?.removeView(container) } catch (_: Exception) {}
        }
        customFullscreenContainer = null
        customFullscreenView = null
        isCssFullscreenActive = false
        try { customFullscreenCallback?.onCustomViewHidden() } catch (_: Exception) {}
        customFullscreenCallback = null
        if (hadCustom || requestedOrientation != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            applyImmersiveFullscreenChrome(false)
        }
    }

    private inner class ShershaFullscreenBridge {
        @JavascriptInterface
        fun setFullscreen(active: Boolean) {
            runOnUiThread {
                if (active) {
                    isCssFullscreenActive = true
                    applyImmersiveFullscreenChrome(true)
                } else {
                    isCssFullscreenActive = false
                    if (customFullscreenView == null) {
                        applyImmersiveFullscreenChrome(false)
                    }
                }
            }
        }
    }

    private fun openOnlineInShershaPlayer(url: String, title: String) {
        if (url.isBlank()) {
            Toast.makeText(this, "No playable stream URL found", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(this, VideoPlayerActivity::class.java).apply {
                putExtra("video_uri", url)
                putExtra("video_title", title.ifBlank { "Shersha Online Player" })
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not launch Shersha Player: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    private var pendingGeckoFilePrompt: Pair<GeckoSession.PromptDelegate.FilePrompt, GeckoResult<GeckoSession.PromptDelegate.PromptResponse>>? = null
    private var cameraPhotoUri: Uri? = null
    private var pendingWebPermission: PermissionRequest? = null

    private val localFileOpenLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            openLocalMediaUri(uri)
        }
    }

    private var pendingCompressTargetKb: Int = 100
    private val aiFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        ShershaAiAssistant.deliverPickedFile(this, uri)
    }

    private val aiVoiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            ShershaAiAssistant.deliverVoiceResult(result.data)
        }
    }

    private fun launchAiVoiceInput() {
        try {
            val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                val savedLang = ShershaAiAssistant.getVoiceLang(this@MainActivity)
                val langTag = if (savedLang == "auto") java.util.Locale.getDefault().toLanguageTag() else savedLang
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                putExtra(
                    android.speech.RecognizerIntent.EXTRA_PROMPT,
                    if (savedLang == "en-IN") "Speak in English" else "Bolein — Hindi / Hinglish (hi-IN)"
                )
            }
            aiVoiceLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Voice recognition not available on this device", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleVoiceBrowserCommand(raw: String): Boolean {
        val q = raw.lowercase().trim()
        val tab = currentTab()
        return when {
            q.contains("new tab") || q.contains("naya tab") -> {
                createNewTab(isPrivate = false); true
            }
            q.contains("next tab") || q.contains("agla tab") -> {
                if (tabs.size > 1) switchToTab((currentTabIndex + 1) % tabs.size); true
            }
            q.contains("previous tab") || q.contains("pichla tab") -> {
                if (tabs.size > 1) switchToTab((currentTabIndex - 1 + tabs.size) % tabs.size); true
            }
            q.contains("go back") || q.contains("peeche jao") || q == "back" -> {
                if (tab != null && tab.webView.canGoBack()) tab.webView.goBack(); true
            }
            q.contains("reload") || q.contains("refresh") -> {
                tab?.webView?.reload(); true
            }
            q.contains("scroll down") || q.contains("neeche jao") -> {
                tab?.webView?.evaluateJavascript("window.scrollBy({top:650,behavior:'smooth'});", null); true
            }
            q.contains("scroll up") || q.contains("upar jao") -> {
                tab?.webView?.evaluateJavascript("window.scrollBy({top:-650,behavior:'smooth'});", null); true
            }
            q.contains("open youtube") || q.contains("youtube kholo") -> {
                loadInput("https://m.youtube.com"); true
            }
            q.startsWith("search ") -> {
                val query = raw.substring(7).trim()
                if (query.isNotEmpty()) loadInput(query)
                true
            }
            else -> false
        }
    }

    private fun freezeBackgroundTabs(): Int {
        var count = 0
        tabs.forEachIndexed { idx, t ->
            if (idx != currentTabIndex) {
                try {
                    t.webView.onPause()
                    count++
                } catch (_: Exception) {}
            }
        }
        return count
    }

    private fun openEcoModeDialog() {
        ShershaFinalTouch.showEcoModeDialog(this, tabs.size) { freezeBackgroundTabs() }
    }

    private fun openPersonaDialog() {
        ShershaFinalTouch.showPersonaDialog(this) { createNewTab(isPrivate = true) }
    }

    private fun openSmartTabOrganizer() {
        val entries = tabs.mapIndexed { idx, t ->
            ShershaTabOrganizer.TabEntry(
                index = idx,
                title = t.title,
                url = t.url,
                isHome = t.isHome,
                isPrivate = t.isPrivate
            )
        }.filter { VaultBrowserManager.isUnlocked || !tabs[it.index].isVault }

        ShershaTabOrganizer.show(
            activity = this,
            entries = entries,
            onSelectTab = { idx ->
                if (idx in tabs.indices) switchToTab(idx)
            },
            onCloseTabs = { descIndices ->
                for (i in descIndices) {
                    if (i in tabs.indices && tabs.size > 1) {
                        val removed = tabs.removeAt(i)
                        deleteTabStateFile(removed.id)
                        try {
                            removed.webView.destroy()
                            removed.geckoSession?.close()
                        } catch (_: Exception) {}
                    }
                }
                if (currentTabIndex >= tabs.size) currentTabIndex = (tabs.size - 1).coerceAtLeast(0)
                if (tabs.isNotEmpty()) switchToTab(currentTabIndex)
                binding.tvTabCount.text = tabs.size.toString()
            }
        )
    }

    private val formCompressPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            ShershaFormTools.compressSelectedUri(this, uri, pendingCompressTargetKb)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        pendingWebPermission?.let { req ->
            req.grant(req.resources)
            pendingWebPermission = null
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val gPrompt = pendingGeckoFilePrompt
        if (gPrompt != null) {
            pendingGeckoFilePrompt = null
            if (result.resultCode != Activity.RESULT_OK) {
                gPrompt.second.complete(gPrompt.first.dismiss())
                return@registerForActivityResult
            }
            val data = result.data
            val uris = mutableListOf<Uri>()
            if (data?.clipData != null) {
                val cd = data.clipData
                if (cd != null) { for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
            } else if (data?.data != null) {
                data.data?.let { uris.add(it) }
            } else if (cameraPhotoUri != null) {
                cameraPhotoUri?.let { uris.add(it) }
            }
            if (uris.isNotEmpty()) {
                gPrompt.second.complete(gPrompt.first.confirm(applicationContext, uris.toTypedArray()))
            } else {
                gPrompt.second.complete(gPrompt.first.dismiss())
            }
            return@registerForActivityResult
        }
        val cb = fileUploadCallback ?: return@registerForActivityResult
        fileUploadCallback = null
        if (result.resultCode != Activity.RESULT_OK) {
            cb.onReceiveValue(null)
            return@registerForActivityResult
        }
        val data = result.data
        val uris = mutableListOf<Uri>()
        if (data?.clipData != null) {
            val count = data.clipData!!.itemCount
            for (i in 0 until count) {
                uris.add(data.clipData!!.getItemAt(i).uri)
            }
        } else if (data?.data != null) {
            data.data?.let { uris.add(it) }
        } else if (cameraPhotoUri != null) {
            cameraPhotoUri?.let { uris.add(it) }
        }
        cb.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
    }

    private val unlockRightClickCopyJs: String = "(function(){try{function u(doc,win){if(!doc)return;var id='shersha-unlock-copy-css';if(!doc.getElementById(id)){var s=doc.createElement('style');s.id=id;s.textContent='*,*::before,*::after{-webkit-user-select:text!important;-moz-user-select:text!important;-ms-user-select:text!important;user-select:text!important;-webkit-touch-callout:default!important;}';(doc.head||doc.documentElement).appendChild(s);}var evs=['oncontextmenu','onselectstart','oncopy','oncut','ondragstart','onmousedown'];function cl(el){if(!el)return;evs.forEach(function(k){try{el[k]=null;}catch(e){}try{if(el.removeAttribute)el.removeAttribute(k);}catch(e){}});}cl(win);cl(doc);cl(doc.documentElement);cl(doc.body);if(doc.querySelectorAll){doc.querySelectorAll('[oncontextmenu],[onselectstart],[oncopy],[oncut],[ondragstart]').forEach(cl);}if(win&&!win.__shershaUnlockActive){win.__shershaUnlockActive=true;['contextmenu','selectstart','copy','cut','dragstart'].forEach(function(t){win.addEventListener(t,function(e){e.stopPropagation();},true);});['mousedown','mouseup'].forEach(function(t){win.addEventListener(t,function(e){if(e.button===2)e.stopPropagation();},true);});win.addEventListener('keydown',function(e){if((e.ctrlKey||e.metaKey)&&['c','x','a','u'].indexOf((e.key||'').toLowerCase())!==-1){e.stopPropagation();}},true);try{if(doc.body){new MutationObserver(function(ms){ms.forEach(function(m){if(m.addedNodes){m.addedNodes.forEach(function(n){if(n&&n.nodeType===1){cl(n);if(n.querySelectorAll)n.querySelectorAll('[oncontextmenu],[onselectstart],[oncopy]').forEach(cl);}});}});}).observe(doc.body,{childList:true,subtree:true});}}catch(e){}}}u(document,window);document.querySelectorAll('iframe').forEach(function(f){try{u(f.contentDocument,f.contentWindow);}catch(e){}});}catch(e){}})();"

    private fun loadAnimatedLogo(iv: ImageView, cornerPx: Float) {
        iv.clipToOutline = true
        iv.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val src = android.graphics.ImageDecoder.createSource(assets, "shersha_browser_anim.gif")
                val drawable = android.graphics.ImageDecoder.decodeDrawable(src)
                iv.setImageDrawable(drawable)
                (drawable as? android.graphics.drawable.AnimatedImageDrawable)?.start()
                return
            } catch (_: Throwable) {}
        }
        iv.setImageResource(R.drawable.shersha_logo)
    }

    private fun startTitleShimmer(tv: TextView) {
        tv.post {
            val w = tv.paint.measureText(tv.text.toString()).coerceAtLeast(320f)
            val colors = intArrayOf(
                Color.WHITE,
                Color.parseColor("#FFB74D"),
                Color.parseColor("#FF9800"),
                Color.parseColor("#C084FC"),
                Color.WHITE
            )
            val anim = android.animation.ValueAnimator.ofFloat(-w, w * 2f).apply {
                duration = 2600L
                repeatCount = android.animation.ValueAnimator.INFINITE
                repeatMode = android.animation.ValueAnimator.RESTART
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { va ->
                    val dx = va.animatedValue as Float
                    tv.paint.shader = android.graphics.LinearGradient(
                        dx, 0f, dx + w, 0f,
                        colors, null, android.graphics.Shader.TileMode.CLAMP
                    )
                    tv.invalidate()
                }
            }
            anim.start()
        }
    }

    private fun applyFullThemeChrome(preset: AmbitionTheme.ThemePreset) {
        try {
            AmbitionTheme.apply(this, binding.homeDashboard)
            AmbitionTheme.applyWindowChrome(this, preset)
            val topCol = Color.parseColor(preset.baseTop)
            val botCol = Color.parseColor(preset.baseBottom)
            val accCol = Color.parseColor(preset.accent)
            binding.topBar.setBackgroundColor(topCol)
            binding.bottomBar.setBackgroundColor(botCol)
            binding.progressBar.progressTintList = android.content.res.ColorStateList.valueOf(accCol)
            val dp = resources.displayMetrics.density
            binding.tvTabCount.setTextColor(accCol)
            binding.etUrl.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 18 * dp
                setColor(Color.argb(185, 11, 16, 32))
                setStroke((1.3f * dp).toInt(), accCol)
            }
        } catch (_: Exception) {}
    }

    private fun setupAnimatedBranding() {
        val dp = resources.displayMetrics.density
        loadAnimatedLogo(binding.ivSplashLogo, 28f * dp)
        loadAnimatedLogo(binding.ivHomeLogo, 22f * dp)
        startTitleShimmer(binding.tvSplashTitle)
        startTitleShimmer(binding.tvHomeTitle)
        val activeTheme = AmbitionTheme.getCurrent(this)
        applyFullThemeChrome(activeTheme)
        // Add sleek floating ⚡ Theme button on top-right of Home Screen
        if (binding.homeDashboard.findViewWithTag<View>("ambition_theme_btn") == null) {
            val themeBtn = TextView(this).apply {
                tag = "ambition_theme_btn"
                text = if (activeTheme.style == AmbitionTheme.STYLE_FUTURISTIC) "⚡ Themes" else "🎨 Themes"
                textSize = 11.5f
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor(activeTheme.accent))
                background = AmbitionTheme.makePill(activeTheme.accent, "#80050B18", 40f * dp)
                setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
                setOnClickListener {
                    AmbitionTheme.showThemePicker(this@MainActivity) { preset ->
                        applyFullThemeChrome(preset)
                        text = if (preset.style == AmbitionTheme.STYLE_FUTURISTIC) "⚡ Themes" else "🎨 Themes"
                        setTextColor(Color.parseColor(preset.accent))
                        background = AmbitionTheme.makePill(preset.accent, "#80050B18", 40f * dp)
                        binding.homeDashboard.findViewWithTag<View>("shersha_ai_btn")?.background = AmbitionTheme.makeGlassCard(preset.accent, preset.accent, 40f * dp, 1)
                        binding.homeDashboard.findViewWithTag<View>("shersha_voice_btn")?.background = AmbitionTheme.makePill(preset.accent, "#80151C32", 40f * dp)
                    }
                }
            }
            val helpBtn = TextView(this).apply {
                tag = "ambition_help_btn"
                text = "❓ Guide"
                textSize = 11.5f
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor("#38BDF8"))
                background = AmbitionTheme.makePill("#0284C7", "#660E1326", 40f * dp)
                setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
                setOnClickListener { TutorialOverlay.show(this@MainActivity, "browser") }
            }
            val aiBtn = TextView(this).apply {
                tag = "shersha_ai_btn"
                text = "✨ AI"
                textSize = 11.5f
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor("#030712"))
                background = AmbitionTheme.makeGlassCard(activeTheme.accent, activeTheme.accent, 40f * dp, 1)
                setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
                setOnClickListener {
                    val tab = currentTab()
                    ShershaAiAssistant.show(
                        activity = this@MainActivity,
                        webView = tab?.webView,
                        currentUrl = tab?.webView?.url ?: tab?.url ?: "",
                        onLoadUrl = { u -> loadInput(u) },
                        onRequestFilePick = { aiFilePickerLauncher.launch(arrayOf("*/*")) },
                        onRequestVoiceInput = { launchAiVoiceInput() },
                        onSmartGroupTabs = { openSmartTabOrganizer() },
                        onCollectTabsSummary = {
                            tabs.filter { (VaultBrowserManager.isUnlocked || !it.isVault) && !it.isHome }
                                .take(10)
                                .mapIndexed { i, t -> "${i + 1}. ${t.title.ifBlank { "Untitled" }} — ${t.url}" }
                                .joinToString("\n")
                        },
                        onBrowserCommand = { cmd -> handleVoiceBrowserCommand(cmd) },
                        onEcoMode = { openEcoModeDialog() },
                        onSwitchPersona = { openPersonaDialog() }
                    )
                }
            }
            val voiceBtn = TextView(this).apply {
                tag = "shersha_voice_btn"
                text = "🎤 Voice"
                textSize = 11.5f
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor("#FBBF24"))
                background = AmbitionTheme.makePill("#FBBF24", "#80151C32", 40f * dp)
                setPadding((11 * dp).toInt(), (6 * dp).toInt(), (11 * dp).toInt(), (6 * dp).toInt())
                setOnClickListener { launchAiVoiceInput() }
            }
            val topBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
                addView(voiceBtn, LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = (7 * dp).toInt() })
                addView(aiBtn, LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (8 * dp).toInt() })
                addView(helpBtn, LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (8 * dp).toInt() })
                addView(themeBtn, LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }
            val inner = binding.homeDashboard.getChildAt(0)
            if (inner is LinearLayout) {
                inner.addView(topBar, 0, LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (6 * dp).toInt()
                })
            }
            binding.homeDashboard.postDelayed({ TutorialOverlay.showIfFirstTime(this@MainActivity, "browser") }, 600L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_ShershaBrowser)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            if (customFullscreenContainer != null || isCssFullscreenActive) {
                v.setPadding(0, 0, 0, 0)
                return@setOnApplyWindowInsetsListener insets
            }
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout() or
                androidx.core.view.WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setupAnimatedBranding()
        binding.splashOverlay.postDelayed({
            binding.splashOverlay.animate()
                .alpha(0f)
                .setDuration(300)
                .withEndAction { binding.splashOverlay.visibility = View.GONE }
                .start()
        }, 1150)

        mobileUa = WebSettings.getDefaultUserAgent(this).replace("; wv)", ")").replace("; wv", "")
        prefs = PrivacyPrefs(this)
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                prefs.lastCrashLog = android.util.Log.getStackTraceString(e).take(3500)
            } catch (_: Exception) {}
            prevHandler?.uncaughtException(t, e)
        }
        val wasCleanLaunch = prefs.lastLaunchClean
        prefs.lastLaunchClean = false
        passHandler.postDelayed({ prefs.lastLaunchClean = true }, 3500L)

        val crashLog = prefs.lastCrashLog
        if (crashLog.isNotBlank()) {
            prefs.lastCrashLog = ""
            try {
                AlertDialog.Builder(this)
                    .setTitle("Last Crash Report")
                    .setMessage(crashLog.take(1200))
                    .setPositiveButton("Copy") { _, _ ->
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Crash", crashLog))
                    }
                    .setNegativeButton("Close", null)
                    .show()
            } catch (_: Throwable) {}
        }
        try {
            val sw = android.webkit.ServiceWorkerController.getInstance().serviceWorkerWebSettings
            sw.allowContentAccess = true
            sw.allowFileAccess = true
            sw.blockNetworkLoads = false
            sw.cacheMode = WebSettings.LOAD_DEFAULT
        } catch (_: Throwable) {}
        try { MobileAds.initialize(this) {} } catch (_: Throwable) {}
        try { requestAppPermissions() } catch (_: Throwable) {}
        setupListeners()
        try { syncAdBlockPassState(triggerExpiryAd = false) } catch (_: Throwable) {}
        wasNetworkConnected = isNetworkConnected()
        try { registerNetworkMonitor() } catch (_: Throwable) {}
        try { setupHomeBannerAndNativeAds() } catch (_: Throwable) {}
        try { loadAndShowAppOpenAdIfEligible() } catch (_: Throwable) {}
        refreshStatsUi()
        passHandler.postDelayed(passTickerRunnable, 15_000L)

        val incomingUri = intent?.data
        val incomingUrl = intent?.dataString
        if (incomingUri != null && (incomingUri.scheme == "content" || incomingUri.scheme == "file")) {
            createNewTab(isPrivate = false, initialUrl = null)
            openLocalMediaUri(incomingUri, intent?.type)
        } else if (tabs.isNotEmpty() && currentTabIndex in tabs.indices) {
            switchToTab(currentTabIndex)
            if (!incomingUrl.isNullOrBlank()) {
                createNewTab(isPrivate = true, initialUrl = incomingUrl)
            }
        } else if (!incomingUrl.isNullOrBlank()) {
            createNewTab(isPrivate = true, initialUrl = incomingUrl)
        } else {
            val savedTabs = if (!prefs.clearOnExit) prefs.getSessionTabRecords() else emptyList()
            if (savedTabs.isNotEmpty()) {
                val targetIdx = prefs.getSessionActiveIndex().coerceIn(0, savedTabs.size - 1)
                savedTabs.forEach { rec ->
                    val (_, t) = createConfiguredWebView(rec.isPrivate)
                    t.id = rec.id
                    t.isHome = rec.isHome || rec.url.isBlank()
                    t.url = rec.url
                    t.title = rec.title.ifBlank { if (t.isHome) "New Tab" else rec.url }
                    t.savedScrollX = rec.scrollX
                    t.savedScrollY = rec.scrollY
                    t.lastVideoTimeSec = rec.videoTimeSec
                    t.containerId = rec.containerId
                    t.isGeckoMode = !t.isHome && !isEciPortal(rec.url) && (rec.url.contains("smartpds.nic.in", true) || prefs.geckoEngineDefault)
                    t.needsStateRestore = !t.isHome && !t.isGeckoMode && rec.url.startsWith("http")
                    tabs.add(t)
                }
                switchToTab(targetIdx)
            } else {
                createNewTab(isPrivate = true, initialUrl = null)
            }
        }
    }

    private fun requestAppPermissions() {
        val needed = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val uri = intent.data
        val url = intent.dataString
        if (uri != null && (uri.scheme == "content" || uri.scheme == "file")) {
            createNewTab(isPrivate = false, initialUrl = null)
            openLocalMediaUri(uri, intent.type)
        } else if (!url.isNullOrBlank()) {
            createNewTab(isPrivate = true, initialUrl = url)
        }
    }

    private fun setupListeners() {
        binding.etUrl.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                loadInput(binding.etUrl.text.toString().trim())
                true
            } else {
                false
            }
        }

        binding.btnShields.setOnClickListener { showShieldsBottomSheet() }
        binding.btnShields.setOnLongClickListener { ShershaFirewall.showFirewallDashboard(this); true }
        binding.btnVpnToggle.setOnClickListener { toggleVpnMode() }
        binding.btnBurnData.setOnClickListener { shredAllData() }
        binding.btnReload.setOnClickListener {
            val tab = currentTab() ?: return@setOnClickListener
            if (!tab.isHome) {
                if (tab.isGeckoMode) tab.geckoSession?.reload() else tab.webView.reload()
                Toast.makeText(this, "Reloading page…", Toast.LENGTH_SHORT).show()
            } else {
                refreshStatsUi()
            }
        }
        binding.btnDownloadVideo.setOnClickListener { showVideoDownloadDialog() }

        binding.btnBack.setOnClickListener {
            val tab = currentTab() ?: return@setOnClickListener
            if (!tab.isHome && tab.isGeckoMode && tab.geckoCanGoBack) {
                tab.geckoSession?.goBack()
            } else if (!tab.isHome && !tab.isGeckoMode && tab.webView.canGoBack()) {
                tab.webView.goBack()
            } else if (!tab.isHome) {
                showHomeForCurrentTab()
            }
        }

        binding.btnForward.setOnClickListener {
            val tab = currentTab() ?: return@setOnClickListener
            if (tab.isHome && tab.url.startsWith("http")) {
                tab.isHome = false
                switchToTab(currentTabIndex)
            } else if (tab.isGeckoMode && tab.geckoSession != null) {
                tab.isHome = false
                binding.homeDashboard.visibility = View.GONE
                tab.geckoSession?.goForward()
            } else if (!tab.isGeckoMode && tab.webView.canGoForward()) {
                tab.isHome = false
                binding.homeDashboard.visibility = View.GONE
                tab.webView.goForward()
            }
        }

        binding.btnHome.setOnClickListener { showHomeForCurrentTab() }
        binding.btnTabs.setOnClickListener { showTabsBottomSheet() }
        binding.btnMenu.setOnClickListener { showMainMenuBottomSheet() }
        setupFloatingCaptchaPill()
        ensureGeckoCaptchaExtension()
        checkForAppUpdate(manual = false)

        binding.swipeRefresh.isEnabled = false
        binding.swipeRefresh.isRefreshing = false

        binding.btnQuickBrave.setOnClickListener { loadInput("https://search.brave.com") }
        binding.btnQuickDdg.setOnClickListener { loadInput("https://epos.bihar.gov.in/") }
        binding.btnQuickWiki.setOnClickListener { loadInput("https://br.smartpds.nic.in/login") }
        binding.btnQuickYt.setOnClickListener { loadInput("https://m.youtube.com") }
        binding.btnQuickGoogle.setOnClickListener { loadInput("https://www.google.com") }
        binding.btnQuickGithub.setOnClickListener { loadInput("https://myaadhaar.uidai.gov.in/en_IN") }
        binding.btnWatchGoogleAd.setOnClickListener { showOnDemandGoogleAd() }
    }

    private fun toggleVpnMode() {
        prefs.vpnProxyMode = !prefs.vpnProxyMode
        refreshStatsUi()
        val tab = currentTab()
        if (prefs.vpnProxyMode) {
            Toast.makeText(this, "VPN / Unblock Proxy: ON", Toast.LENGTH_SHORT).show()
            if (tab != null && !tab.isHome && tab.url.startsWith("http")) {
                openViaVpnProxy(tab, tab.url)
            }
        } else {
            Toast.makeText(this, "VPN / Unblock Proxy: OFF", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openViaVpnProxy(tab: BrowserTab, targetUrl: String) {
        val proxyUrl = "https://www.croxyproxy.com/#shersha_u=" + Uri.encode(targetUrl)
        tab.isHome = false
        tab.url = targetUrl
        binding.homeDashboard.visibility = View.GONE
        // Load Google Translate / CroxyProxy web tunnel
        val tunnelUrl = "https://translate.google.com/translate?sl=auto&tl=en&u=${Uri.encode(targetUrl)}"
        tab.webView.loadUrl(tunnelUrl)
        Toast.makeText(this, "Opening via Shersha VPN Proxy…", Toast.LENGTH_SHORT).show()
    }

    inner class ShershaVideoBridge(private val tabRef: BrowserTab) {
        @JavascriptInterface
        fun onMediaStateChanged(playing: Boolean) {
            tabRef.isMediaPlaying = playing
        }

        @JavascriptInterface
        fun copyPdfText(text: String) {
            runOnUiThread {
                val clean = text.trim()
                if (clean.isEmpty()) {
                    Toast.makeText(this@MainActivity, "No text found to copy", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("PDF Text", clean))
                Toast.makeText(this@MainActivity, "PDF text copied!", Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun extractPdfPageText(imgPath: String, pageIdx: Int, copyImmediately: Boolean) {
            Thread {
                try {
                    val file = java.io.File(imgPath)
                    if (!file.exists()) {
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, "Page image not found", Toast.LENGTH_SHORT).show()
                        }
                        return@Thread
                    }
                    val bmp = android.graphics.BitmapFactory.decodeFile(file.absolutePath) ?: return@Thread
                    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    recognizer.process(InputImage.fromBitmap(bmp, 0))
                        .addOnSuccessListener { visionText ->
                            val out = StringBuilder()
                            visionText.textBlocks.forEach { block ->
                                block.lines.forEach { line ->
                                    val t = line.text.trim()
                                    if (t.isNotEmpty()) out.append(t).append('\n')
                                }
                            }
                            val resultText = out.toString().trim()
                            try { recognizer.close() } catch (_: Throwable) {}
                            bmp.recycle()
                            runOnUiThread {
                                if (copyImmediately) {
                                    if (resultText.isEmpty()) {
                                        Toast.makeText(this@MainActivity, "No text found on Page ${pageIdx + 1}", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        cm.setPrimaryClip(android.content.ClipData.newPlainText("PDF Page Text", resultText))
                                        Toast.makeText(this@MainActivity, "Page ${pageIdx + 1} text copied!", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    val safe = resultText.ifEmpty { "No selectable text detected on this page." }
                                    val jsText = org.json.JSONObject.quote(safe)
                                    tabRef.webView.evaluateJavascript(
                                        "(function(){var e=document.getElementById('txt_${pageIdx}');if(e){e.innerText=$jsText;e.style.display='block';}})();",
                                        null
                                    )
                                }
                            }
                        }
                        .addOnFailureListener {
                            try { recognizer.close() } catch (_: Throwable) {}
                            bmp.recycle()
                            runOnUiThread {
                                Toast.makeText(this@MainActivity, "Could not read text on Page ${pageIdx + 1}", Toast.LENGTH_SHORT).show()
                            }
                        }
                } catch (_: Throwable) {}
            }.start()
        }

        @JavascriptInterface
        fun saveBase64File(base64Data: String, filename: String, mimeType: String) {
            try {
                val bytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
                FileDownloader.saveStreamDownload(
                    context = applicationContext,
                    prefs = prefs,
                    inputStream = java.io.ByteArrayInputStream(bytes),
                    filename = filename,
                    mimeType = mimeType,
                    totalBytes = bytes.size.toLong(),
                    pageUrl = currentTab()?.url ?: ""
                )
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun ocrCaptchaScreenFallback() {
            runOnUiThread { triggerAutoCaptchaFill(silent = true) }
        }

        @JavascriptInterface
        fun ocrCaptchaAndFill(base64Png: String) {
            runOnUiThread {
                recognizeCaptchaFromBase64(base64Png)
            }
        }

        @JavascriptInterface
        fun onVideoFound(url: String, width: Int, height: Int) {
            if (url.isBlank() || url.startsWith("blob:")) return
            val cleaned = VideoDetector.cleanStreamUrl(url)
            val quality = VideoDetector.inferQuality(cleaned, width, height)
            val ext = VideoDetector.inferExt(cleaned)
            runOnUiThread {
                if (tabRef.detectedVideos.none { it.url == cleaned }) {
                    tabRef.detectedVideos.add(DetectedVideo(cleaned, quality, ext))
                    updateVideoButtonUi()
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(isPrivate: Boolean): Pair<WebView, BrowserTab> {
        val wv = WebView(MutableContextWrapper(this))
        val tab = BrowserTab(
            webView = wv,
            title = if (isPrivate) "Private Tab" else "Standard Tab",
            isPrivate = isPrivate,
            isHome = true
        )

        applyWebViewModeSettings(wv, isPrivate)
        wv.addJavascriptInterface(ShershaVideoBridge(tab), "ShershaVideoBridge")
        wv.addJavascriptInterface(ShershaFullscreenBridge(), "AndroidShershaFullscreen")
        ShershaPowerSuite.attachVaultBridge(wv, this)

        wv.setOnLongClickListener {
            val curUrl = wv.url ?: ""
            if (curUrl.contains("/cache/media_view/pdf_")) {
                return@setOnLongClickListener false
            }
            val result = wv.hitTestResult
            when (result.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                    val linkUrl = result.extra
                    if (!linkUrl.isNullOrBlank()) {
                        showLinkContextSheet(linkUrl, null)
                        return@setOnLongClickListener true
                    }
                }
                WebView.HitTestResult.IMAGE_TYPE -> {
                    val imgUrl = result.extra
                    if (!imgUrl.isNullOrBlank()) {
                        showLinkContextSheet(null, imgUrl)
                        return@setOnLongClickListener true
                    }
                }
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val imgUrl = result.extra
                    val msg = Handler(Looper.getMainLooper()).obtainMessage()
                    wv.requestFocusNodeHref(msg)
                    val hrefUrl = msg.data?.getString("url")
                    showLinkContextSheet(hrefUrl ?: imgUrl, imgUrl)
                    return@setOnLongClickListener true
                }
            }
            false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)
        ) {
            WebSettingsCompat.setSafeBrowsingEnabled(wv.settings, true)
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, prefs.forceDarkPages)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(wv.settings, emptySet())
        }

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, !prefs.blockThirdPartyCookies)

        wv.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            val filename = URLUtil.guessFileName(url, contentDisposition, mimetype)
            if (url.startsWith("blob:", ignoreCase = true)) {
                val safeName = filename.replace("'", "")
                val safeMime = mimetype.ifBlank { "application/octet-stream" }.replace("'", "")
                val js = "(function(){fetch('" + url.replace("'", "") + "').then(function(r){return r.blob();}).then(function(b){var fr=new FileReader();fr.onloadend=function(){var b64=fr.result.split(',')[1]||'';if(window.ShershaVideoBridge&&window.ShershaVideoBridge.saveBase64File){window.ShershaVideoBridge.saveBase64File(b64,'$safeName','$safeMime');}};fr.readAsDataURL(b);});})();"
                wv.evaluateJavascript(js, null)
                Toast.makeText(this, "Saving $safeName…", Toast.LENGTH_SHORT).show()
                return@setDownloadListener
            }
            val lowerMime = mimetype.lowercase()
            val lowerName = filename.lowercase()
            val isDirectAttachment = url.contains("snapyt.app", true) ||
                url.contains("admin-ajax.php", true) ||
                (contentDisposition?.contains("attachment", true) == true)
            val isViewableMedia = !isDirectAttachment && (
                lowerMime.contains("pdf") || lowerName.endsWith(".pdf") ||
                lowerMime.startsWith("image/") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") || lowerName.endsWith(".png") || lowerName.endsWith(".webp") ||
                lowerMime.startsWith("video/") || lowerName.endsWith(".mp4") || lowerName.endsWith(".webm") || lowerName.endsWith(".mkv")
            )
            if (isViewableMedia) {
                AlertDialog.Builder(this)
                    .setTitle(filename)
                    .setMessage("Kya aap ise browser mein open karna chahte hain ya phone mein download?")
                    .setPositiveButton("Open in Browser") { _, _ ->
                        openRemoteMediaInBrowser(url, filename, mimetype, userAgent, tab.url)
                    }
                    .setNegativeButton("Download") { _, _ ->
                        startRealDownload(url, filename, mimetype, userAgent, tab.url)
                    }
                    .show()
            } else {
                startRealDownload(url, filename, mimetype, userAgent, tab.url)
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view != null) enterWebFullscreen(view, callback)
                else super.onShowCustomView(view, callback)
            }

            override fun onHideCustomView() {
                if (customFullscreenView != null) exitWebFullscreen()
                else super.onHideCustomView()
            }

            override fun onConsoleMessage(cm: android.webkit.ConsoleMessage?): Boolean {
                return super.onConsoleMessage(cm)
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message?
            ): Boolean {
                resultMsg ?: return false
                showPopupWebViewDialog(null, resultMsg)
                return true
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (tabs.getOrNull(currentTabIndex)?.webView == view) {
                    binding.progressBar.progress = newProgress
                    binding.progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                    if (newProgress >= 95) {
                        binding.swipeRefresh.isRefreshing = false
                    }
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank() && title != "about:blank" && !title.startsWith("file://")) {
                    tab.title = title
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread {
                    val missing = mutableListOf<String>()
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA)
                        != PackageManager.PERMISSION_GRANTED
                    ) missing.add(Manifest.permission.CAMERA)
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED
                    ) missing.add(Manifest.permission.RECORD_AUDIO)

                    if (missing.isEmpty()) {
                        request.grant(request.resources)
                    } else {
                        pendingWebPermission = request
                        permissionLauncher.launch(missing.toTypedArray())
                    }
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback

                val photoFile = File(cacheDir, "shersha_cam_${System.currentTimeMillis()}.jpg")
                cameraPhotoUri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "${packageName}.fileprovider",
                    photoFile
                )
                val camIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    putExtra(MediaStore.EXTRA_OUTPUT, cameraPhotoUri)
                }

                val contentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }

                val chooser = Intent(Intent.ACTION_CHOOSER).apply {
                    putExtra(Intent.EXTRA_INTENT, contentIntent)
                    putExtra(Intent.EXTRA_TITLE, "Select File or Camera")
                    putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(camIntent))
                }
                fileChooserLauncher.launch(chooser)
                return true
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                var targetUrl = request?.url?.toString() ?: return false
                val isGet = (request?.method ?: "GET").equals("GET", ignoreCase = true)
                val isGov = targetUrl.contains(".gov.in", true) || targetUrl.contains(".nic.in", true)
                if (prefs.httpsOnly && isGet && !isGov && targetUrl.startsWith("http://")) {
                    targetUrl = targetUrl.replaceFirst("http://", "https://")
                    prefs.totalHttpsUpgrades++
                    view?.loadUrl(targetUrl)
                    return true
                }
                if (!targetUrl.startsWith("http://") && !targetUrl.startsWith("https://") && !targetUrl.startsWith("file://")) {
                    return true
                }
                if (isGet && isPreviewableMediaUrl(targetUrl) && request?.isForMainFrame == true) {
                    runOnUiThread {
                        showMediaPopupMiniTab(targetUrl, guessMediaTitle(targetUrl))
                    }
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString()
                val isGovReq = reqUrl?.contains(".gov.in", true) == true || reqUrl?.contains(".nic.in", true) == true
                if (false && request?.isForMainFrame == true && reqUrl != null && reqUrl.contains("smartpds.nic.in", true) && (request.method ?: "GET").equals("GET", true)) {
                    try {
                        val conn = (java.net.URL(reqUrl).openConnection() as java.net.HttpURLConnection).apply {
                            connectTimeout = 8000
                            readTimeout = 8000
                            instanceFollowRedirects = true
                            setRequestProperty("User-Agent", desktopUa)
                            CookieManager.getInstance().getCookie(reqUrl)?.let { setRequestProperty("Cookie", it) }
                        }
                        val code = conn.responseCode
                        val ctype = conn.contentType ?: ""
                        if (code in 200..299 && ctype.contains("text/html", true)) {
                            conn.headerFields["Set-Cookie"]?.forEach { sc ->
                                CookieManager.getInstance().setCookie(reqUrl, sc)
                            }
                            var html = conn.inputStream.bufferedReader().readText()
                            val pcHeadShim = "<script>(function(){try{Object.defineProperty(navigator,'platform',{get:function(){return 'Win32';}});Object.defineProperty(navigator,'maxTouchPoints',{get:function(){return 0;}});Object.defineProperty(screen,'width',{get:function(){return 1280;}});Object.defineProperty(screen,'availWidth',{get:function(){return 1280;}});Object.defineProperty(screen,'height',{get:function(){return 800;}});Object.defineProperty(screen,'availHeight',{get:function(){return 800;}});}catch(e){}})();</script>"
                            val vpTag = "<meta name='viewport' content='width=1280, user-scalable=yes'>$pcHeadShim"
                            html = html.replace(
                                Regex("<meta[^>]*viewport[^>]*>", RegexOption.IGNORE_CASE),
                                vpTag
                            )
                            if (!html.contains("width=1280", true)) {
                                html = html.replaceFirst(
                                    Regex("<head[^>]*>", RegexOption.IGNORE_CASE),
                                    "<head>$vpTag"
                                )
                            }
                            return WebResourceResponse("text/html", "UTF-8", java.io.ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
                        }
                    } catch (_: Throwable) {}
                }
                ShershaFirewall.checkAndBlockRequest(this@MainActivity, reqUrl, request?.isForMainFrame == true)?.let { fwResp ->
                    tab.blockedCount++
                    return fwResp
                }
                if ((prefs.shieldsEnabled || tab.isVault) && !isGovReq && AdBlocker.isBlocked(reqUrl)) {
                    prefs.totalAdsBlocked++
                    tab.blockedCount++
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastStatsUiMs > 350L) {
                        lastStatsUiMs = nowMs
                        runOnUiThread {
                            if (currentTab() == tab) {
                                binding.tvBlockedBadge.text = tab.blockedCount.toString()
                                refreshStatsUi()
                            }
                        }
                    }
                    return AdBlocker.emptyResponse()
                }

                if (reqUrl != null && (reqUrl.startsWith("http://") || reqUrl.startsWith("https://"))) {
                    val lowReq = reqUrl.lowercase()
                    val isStaticSkip = lowReq.contains(".js?") || lowReq.endsWith(".js") ||
                        lowReq.contains(".css?") || lowReq.endsWith(".css") ||
                        lowReq.contains(".woff") || lowReq.contains(".ttf") ||
                        lowReq.contains(".png") || lowReq.contains(".jpg") ||
                        lowReq.contains(".jpeg") || lowReq.contains(".webp") ||
                        lowReq.contains(".svg") || lowReq.contains(".gif") ||
                        lowReq.contains(".ts?") || lowReq.endsWith(".ts") ||
                        lowReq.contains(".m4s?") || lowReq.endsWith(".m4s")
                    val hasRangeMedia = !isStaticSkip && request?.requestHeaders?.entries?.any {
                        it.key.equals("Range", ignoreCase = true) && it.value.startsWith("bytes=")
                    } == true
                    val acceptVideo = !isStaticSkip && request?.requestHeaders?.entries?.any {
                        it.key.equals("Accept", ignoreCase = true) && (it.value.contains("video/") || it.value.contains("audio/"))
                    } == true

                    if (VideoDetector.isVideoUrl(reqUrl) || hasRangeMedia || acceptVideo) {
                        val cleaned = VideoDetector.cleanStreamUrl(reqUrl)
                        val quality = VideoDetector.inferQuality(cleaned)
                        val ext = VideoDetector.inferExt(cleaned)
                        runOnUiThread {
                            if (tab.detectedVideos.none { it.url == cleaned }) {
                                tab.detectedVideos.add(DetectedVideo(cleaned, quality, ext))
                                updateVideoButtonUi()
                            }
                        }
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: android.webkit.SslErrorHandler?,
                error: android.net.http.SslError?
            ) {
                val errUrl = error?.url ?: tab.url
                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        handler?.cancel()
                        return@runOnUiThread
                    }
                    if (BuildConfig.IS_PLAY_STORE) {
                        handler?.cancel()
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Secure Connection Error")
                            .setMessage("Is website ($errUrl) ka SSL certificate verify nahi ho paya. Security ke liye connection block kar diya gaya hai.")
                            .setPositiveButton("OK", null)
                            .show()
                    } else {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("SSL Certificate Notice")
                            .setMessage("Is website ($errUrl) ka SSL certificate verify nahi ho paya. Kya aap phir bhi open karna chahte hain?")
                            .setPositiveButton("Continue Anyway") { _, _ -> handler?.proceed() }
                            .setNegativeButton("Cancel") { _, _ -> handler?.cancel() }
                            .show()
                    }
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                val code = errorResponse?.statusCode ?: 0
                val rUrl = request?.url?.toString() ?: ""
                if (code >= 400 && (request?.isForMainFrame == true || rUrl.contains("smartpds.nic.in", true))) {
                    runOnUiThread {
                        Toast.makeText(
                            this@MainActivity,
                            "HTTP $code: ${rUrl.take(80)}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: android.webkit.RenderProcessGoneDetail?
            ): Boolean {
                runOnUiThread {
                    val idx = tabs.indexOf(tab)
                    if (idx == -1) return@runOnUiThread
                    val wasCurrent = (currentTab() == tab)
                    val savedUrl = tab.url
                    val savedHome = tab.isHome
                    val isPriv = tab.isPrivate
                    try {
                        (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
                        tab.webView.destroy()
                    } catch (_: Exception) {}
                    val (_, freshTab) = createConfiguredWebView(isPriv)
                    freshTab.title = tab.title
                    freshTab.url = savedUrl
                    freshTab.isHome = savedHome
                    freshTab.isGeckoMode = tab.isGeckoMode
                    freshTab.geckoView = tab.geckoView
                    freshTab.geckoSession = tab.geckoSession
                    tabs[idx] = freshTab
                    if (wasCurrent) {
                        switchToTab(idx)
                        if (!savedHome && savedUrl.startsWith("http") && !freshTab.isGeckoMode) {
                            freshTab.webView.loadUrl(savedUrl, mapOf("DNT" to "1"))
                        }
                    }
                }
                return true
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    val code = error?.errorCode ?: 0
                    val desc = error?.description?.toString() ?: ""
                    if (code == -1 || desc.contains("ERR_ABORTED", ignoreCase = true)) return
                    val failedUrl = request.url?.toString() ?: tab.url
                    val isOffline = !isNetworkConnected() ||
                        desc.contains("ERR_INTERNET_DISCONNECTED", ignoreCase = true) ||
                        desc.contains("ERR_ADDRESS_UNREACHABLE", ignoreCase = true) ||
                        desc.contains("ERR_NETWORK_CHANGED", ignoreCase = true)
                    runOnUiThread {
                        binding.swipeRefresh.isRefreshing = false
                        if (isOffline) {
                            launchOfflineGame(failedUrl, autoTriggered = true)
                            return@runOnUiThread
                        }
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Website Open Nahi Ho Rahi")
                            .setMessage("$failedUrl load nahi ho payi. Kya aap Shersha VPN / Proxy se kholna chahte hain?")
                            .setPositiveButton("Open with VPN Proxy") { _, _ ->
                                openViaVpnProxy(tab, failedUrl)
                            }
                            .setNeutralButton("CroxyProxy") { _, _ ->
                                tab.webView.loadUrl("https://www.croxyproxy.com/")
                            }
                            .setNegativeButton("Retry") { _, _ ->
                                tab.webView.loadUrl(failedUrl)
                            }
                            .show()
                    }
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (!url.isNullOrBlank()) {
                    tab.url = url
                    if (currentTab() == tab) {
                        binding.etUrl.setText(tab.url)
                        updateHttpsIcon(tab.url)
                        updateVideoButtonUi()
                    }
                    persistSession()
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url?.startsWith("file://") == true || url == "about:blank") return
                val prevBase = tab.url.substringBefore("#")
                tab.url = url ?: ""
                val newBase = tab.url.substringBefore("#")
                val sameBasePage = prevBase.isNotBlank() && prevBase == newBase
                val isGovPage = tab.url.contains(".gov.in", true) || tab.url.contains(".nic.in", true)
                if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                    WebSettingsCompat.setAlgorithmicDarkeningAllowed(
                        view?.settings ?: tab.webView.settings,
                        if (isGovPage) false else prefs.forceDarkPages
                    )
                }
                view?.setBackgroundColor(if (isGovPage) Color.WHITE else Color.TRANSPARENT)
                view?.evaluateJavascript(
                    "(function(){if(window.__shFsHooked)return;window.__shFsHooked=true;" +
                    "function notify(){try{var fs=!!(document.fullscreenElement||document.webkitFullscreenElement||document.querySelector('.ytp-fullscreen,.fullscreen-icon[aria-pressed=true]'));" +
                    "if(window.AndroidShershaFullscreen)window.AndroidShershaFullscreen.setFullscreen(fs);}catch(e){}}" +
                    "document.addEventListener('fullscreenchange',notify,true);" +
                    "document.addEventListener('webkitfullscreenchange',notify,true);" +
                    "document.addEventListener('click',function(e){setTimeout(notify,220);setTimeout(notify,650);},true);})();",
                    null
                )
                val vipActive = prefs.shieldsEnabled && prefs.adBlockUnlockUntilMs > System.currentTimeMillis()
                if (vipActive && (url ?: "").contains("youtube.com", ignoreCase = true)) {
                    view?.evaluateJavascript(
                        "(function(){if(window.__shYtAdShield)return;window.__shYtAdShield=true;" +
                        "var st=document.createElement('style');st.textContent='ytd-ad-slot-renderer,ytm-promoted-sparkles-web-renderer,.ytp-ad-overlay-container,.ytp-ad-module,ytm-companion-ad-renderer,ad-slot-renderer{display:none!important;}';document.head.appendChild(st);" +
                        "setInterval(function(){try{var sk=document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button');if(sk)sk.click();" +
                        "var v=document.querySelector('video');var ad=document.querySelector('.ad-showing,.ad-interrupting');if(v&&ad&&isFinite(v.duration)&&v.duration>0){v.currentTime=v.duration;v.muted=false;}}catch(e){}},600);})();",
                        null
                    )
                }
                if (!isGovPage && (prefs.desktopMode || isAutoDesktopSite(tab.url))) {
                    view?.evaluateJavascript(VideoDetector.PC_CHROME_SHIM_JS, null)
                }
                if (isEciPortal(tab.url)) {
                    view?.settings?.userAgentString = mobileUa
                    if (!tab.isVault && view != null) {
                        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
                    }
                } else if (isAutoDesktopSite(tab.url) || prefs.desktopMode) {
                    view?.evaluateJavascript(VideoDetector.DESKTOP_VIEWPORT_JS, null)
                }
                tab.isMediaPlaying = false
                if (!sameBasePage) {
                    tab.detectedVideos.clear()
                }
                view?.postDelayed({
                    if (!isFinishing && !isDestroyed && !tab.isHome && !tab.isGeckoMode) {
                        view.evaluateJavascript(VideoDetector.VIDEO_SCAN_JS, null)
                    }
                }, 600L)
                if (currentTab() == tab) {
                    binding.etUrl.setText(tab.url)
                    updateHttpsIcon(tab.url)
                    updateVideoButtonUi()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                binding.swipeRefresh.isRefreshing = false
                syncAdBlockPassState(triggerExpiryAd = true)
                if (!url.isNullOrBlank() && !tab.isHome) {
                        if (tab.isVault) VaultBrowserManager.addHistory(this@MainActivity, tab.title, url)
                        else prefs.addHistory(tab.title, url)
                        if (!tab.isPrivate && !tab.isVault) ShershaSciFiSuite.recordVisit(this@MainActivity, tab.title, url)
                    }
                if (url?.contains("snapyt.app", ignoreCase = true) == true && !pendingSnapYtUrl.isNullOrBlank()) {
                    val ytTarget = pendingSnapYtUrl ?: return
                    pendingSnapYtUrl = null
                    val escaped = ytTarget.replace("'", "\'")
                    val js = "(function(){var inp=document.querySelector('input[type=text],input[type=url],input');if(inp){inp.value='$escaped';inp.dispatchEvent(new Event('input',{bubbles:true}));var btn=document.querySelector('button[type=submit],button');if(btn){setTimeout(function(){btn.click();},350);}}})();"
                    view?.postDelayed({ view.evaluateJavascript(js, null) }, 700)
                }
                try { CookieManager.getInstance().flush() } catch (_: Exception) {}
                if (prefs.unlockRightClickCopy) {
                    view?.evaluateJavascript(unlockRightClickCopyJs, null)
                }
                val isGovSite = url?.contains(".gov.in", true) == true || url?.contains(".nic.in", true) == true
                if (prefs.shieldsEnabled && !isGovSite) {
                    view?.evaluateJavascript(AdBlocker.COSMETIC_HIDE_JS, null)
                }
                if (!isGovSite && prefs.backgroundPlayEnabled) {
                    view?.evaluateJavascript(VideoDetector.BACKGROUND_PLAY_JS, null)
                }
                if (prefs.desktopMode || isAutoDesktopSite(url)) {
                    if (!isGovSite) {
                        view?.evaluateJavascript(VideoDetector.PC_CHROME_SHIM_JS, null)
                    }
                    if (url?.contains("smartpds.nic.in", true) != true && !isEciPortal(url)) {
                        view?.evaluateJavascript(VideoDetector.DESKTOP_VIEWPORT_JS, null)
                    }
                }
                if (!isGovSite) {
                    view?.evaluateJavascript(VideoDetector.VIDEO_SCAN_JS, null)
                }
                view?.evaluateJavascript(AUTO_CAPTCHA_JS, null)
                ShershaPowerSuite.onPageFinishedAutofill(this@MainActivity, view, url)
                ShershaGuardAndZen.onPageLoadCheck(this@MainActivity, view, url)
                if (currentTab() == tab) updateVideoButtonUi()
            }
        }

        return wv to tab
    }

    private fun showLinkContextSheet(linkUrl: String?, imgUrl: String?) {
        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_search_engine, null)
        dialog.setContentView(view)

        val container = view.findViewById<LinearLayout>(R.id.seContainer)
        val parent = container.parent as? LinearLayout
        parent?.let { p ->
            val headerRow = p.getChildAt(1) as? LinearLayout
            val titleCol = headerRow?.getChildAt(1) as? LinearLayout
            (titleCol?.getChildAt(0) as? TextView)?.text = if (imgUrl != null && linkUrl == null) "Image Options" else "Link Options"
            (titleCol?.getChildAt(1) as? TextView)?.text = (linkUrl ?: imgUrl ?: "").take(52)
            (headerRow?.getChildAt(0) as? ImageView)?.setImageResource(R.drawable.ic_shield)
        }

        val targetUrl = linkUrl ?: imgUrl ?: return
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions.add("Open in Popup Window" to { showPopupWebViewDialog(targetUrl, null) })
        actions.add("Open in New Tab" to { val ct = currentTab(); createNewTab(isPrivate = ct?.isPrivate ?: true, initialUrl = targetUrl, isVault = ct?.isVault == true) })
        actions.add("Copy Link Address" to {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("URL", targetUrl))
            Toast.makeText(this, "Link copied!", Toast.LENGTH_SHORT).show()
        })
        if (imgUrl != null) {
            actions.add("Open Picture in Browser" to { openRemoteMediaInBrowser(imgUrl, "image_${System.currentTimeMillis()}.png", "image/png", mobileUa, targetUrl) })
            actions.add("Download / Save Picture" to {
                val fn = URLUtil.guessFileName(imgUrl, null, "image/jpeg")
                startRealDownload(imgUrl, fn, "image/jpeg", null, currentTab()?.url ?: "")
            })
        } else {
            actions.add("Download Link" to {
                val fn = URLUtil.guessFileName(targetUrl, null, null)
                startRealDownload(targetUrl, fn, "application/octet-stream", null, currentTab()?.url ?: "")
            })
        }
        actions.add("Share Link" to {
            val s = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, targetUrl) }
            startActivity(Intent.createChooser(s, "Share Link"))
        })

        actions.forEach { (label, act) ->
            val card = LayoutInflater.from(this).inflate(R.layout.item_tab_card, container, false)
            val root = card.findViewById<LinearLayout>(R.id.tabCardRoot)
            val badge = card.findViewById<ImageView>(R.id.ivTabBadge)
            val titleTv = card.findViewById<TextView>(R.id.tvTabTitle)
            val subTv = card.findViewById<TextView>(R.id.tvTabUrl)
            val closeBtn = card.findViewById<ImageButton>(R.id.btnCloseThisTab)
            root.setBackgroundResource(R.drawable.bg_tab_card)
            badge.setImageResource(R.drawable.ic_search)
            badge.setColorFilter(ContextCompat.getColor(this, R.color.accent_orange))
            titleTv.text = label
            subTv.visibility = View.GONE
            closeBtn.visibility = View.GONE
            root.setOnClickListener {
                dialog.dismiss()
                act()
            }
            container.addView(card)
        }
        dialog.show()
    }

    private fun showImageOptionsDialog(imgUrl: String) {
        val options = arrayOf("Download / Save Picture", "Open Picture in New Tab")
        AlertDialog.Builder(this)
            .setTitle("Picture Options")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val fileName = URLUtil.guessFileName(imgUrl, null, "image/jpeg")
                            .let { if (it.contains(".")) it else "Shersha_Image_${System.currentTimeMillis()}.jpg" }
                        startRealDownload(imgUrl, fileName, "image/*", null, currentTab()?.url ?: "")
                    }
                    1 -> { val ct = currentTab(); createNewTab(isPrivate = ct?.isPrivate ?: true, initialUrl = imgUrl, isVault = ct?.isVault == true) }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun applyWebViewModeSettings(wv: WebView, isPrivate: Boolean) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = true
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            loadsImagesAutomatically = true
            blockNetworkImage = false
            blockNetworkLoads = false
            cacheMode = WebSettings.LOAD_DEFAULT
            textZoom = 100
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                offscreenPreRaster = true
            }
            userAgentString = if (prefs.desktopMode) desktopUa else mobileUa
            @Suppress("DEPRECATION")
            saveFormData = false
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(wv.settings, emptySet())
        }
        try {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, !prefs.blockThirdPartyCookies)
        } catch (_: Exception) {}
        wv.setInitialScale(0)
    }

    private fun startRealDownload(
        url: String,
        filename: String,
        mimeType: String = "video/mp4",
        userAgent: String? = null,
        referer: String = "",
        audioUrl: String? = null
    ) {
        if (prefs.wifiOnlyDownloads && !Shersha1DMManager.isWifiConnected(this)) {
            AlertDialog.Builder(this)
                .setTitle("Wi-Fi Only Mode Active")
                .setMessage("Abhi phone mobile data par hai. Kya aap phir bhi ye download shuru karna chahte hain?")
                .setPositiveButton("Download Anyway") { _, _ ->
                    Toast.makeText(this, "High-speed download started…", Toast.LENGTH_SHORT).show()
                    FileDownloader.startDownload(
                        context = applicationContext,
                        prefs = prefs,
                        url = url,
                        filename = filename,
                        mimeType = mimeType,
                        userAgent = userAgent ?: if (prefs.desktopMode) desktopUa else mobileUa,
                        referer = referer,
                        audioUrl = audioUrl
                    )
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        Toast.makeText(this, "High-speed download started…", Toast.LENGTH_SHORT).show()
        FileDownloader.startDownload(
            context = applicationContext,
            prefs = prefs,
            url = url,
            filename = filename,
            mimeType = mimeType,
            userAgent = userAgent ?: if (prefs.desktopMode) desktopUa else mobileUa,
            referer = referer,
            audioUrl = audioUrl
        )
    }

    private fun showDownloadsBottomSheet() {
        val dialog = BottomSheetDialog(this)
        val sheetView = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_downloads, null)
        dialog.setContentView(sheetView)

        val titleTv = sheetView.findViewById<TextView>(R.id.tvDownloadsTitle)
        val container = sheetView.findViewById<LinearLayout>(R.id.downloadsListContainer)
        val btnSelectAll = sheetView.findViewById<Button>(R.id.btnSelectAllDl)
        val btnClear = sheetView.findViewById<Button>(R.id.btnClearDownloads)
        val btnFolder = sheetView.findViewById<Button>(R.id.btnOpenSystemDownloads)
        val multiBar = sheetView.findViewById<View>(R.id.dlMultiBar)
        val btnShareSel = sheetView.findViewById<Button>(R.id.btnShareSelectedDl)
        val btnDeleteSel = sheetView.findViewById<Button>(R.id.btnDeleteSelectedDl)
        val selectedIds = mutableSetOf<String>()

        fun updateMultiBar() {
            val count = selectedIds.size
            multiBar.visibility = if (count > 0) View.VISIBLE else View.GONE
            btnShareSel.text = "Share ($count)"
            btnDeleteSel.text = "Delete ($count)"
        }

        val handler = Handler(Looper.getMainLooper())

        fun renderList() {
            val list = prefs.getDownloads()
            titleTv.text = "Downloads (${list.size})"
            container.removeAllViews()

            if (list.isEmpty()) {
                val emptyTv = TextView(this).apply {
                    text = "Abhi koi file download nahi hui hai."
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                    setPadding(8, 24, 8, 24)
                }
                container.addView(emptyTv)
                return
            }

            list.forEach { rec ->
                val card = LayoutInflater.from(this).inflate(R.layout.item_download_card, container, false)
                val tvName = card.findViewById<TextView>(R.id.tvDlName)
                val tvStatus = card.findViewById<TextView>(R.id.tvDlStatus)
                val pb = card.findViewById<ProgressBar>(R.id.pbDlProgress)
                val btnPauseResume = card.findViewById<Button>(R.id.btnPauseResumeDl)
                val btnOpen = card.findViewById<Button>(R.id.btnOpenDl)

                tvName.text = rec.title
                tvStatus.text = rec.status
                tvStatus.setTextColor(
                    ContextCompat.getColor(
                        this,
                        when {
                            rec.isDone -> R.color.shield_green
                            rec.isPaused -> R.color.danger_red
                            else -> R.color.accent_orange
                        }
                    )
                )

                if (!rec.isDone) {
                    pb.visibility = View.VISIBLE
                    pb.progress = rec.progress
                    btnPauseResume.visibility = View.VISIBLE
                    btnPauseResume.text = if (rec.isPaused) "Resume" else "Pause"
                    btnPauseResume.setOnClickListener {
                        if (rec.isPaused) {
                            FileDownloader.resumeDownload(
                                applicationContext,
                                prefs,
                                rec,
                                if (prefs.desktopMode) desktopUa else mobileUa
                            )
                        } else {
                            FileDownloader.pauseDownload(prefs, rec.id)
                        }
                        renderList()
                    }
                } else {
                    pb.visibility = View.GONE
                    btnPauseResume.visibility = View.GONE
                }

                btnOpen.setOnClickListener {
                    if (rec.uriString.isNotBlank()) {
                        val lower = rec.title.lowercase()
                        val mLower = rec.mimeType.lowercase()
                        when {
                            mLower.startsWith("video/") || lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm") || lower.endsWith(".mov") || lower.endsWith(".avi") -> {
                                dialog.dismiss()
                                val vp = Intent(this@MainActivity, VideoPlayerActivity::class.java).apply {
                                    putExtra("video_uri", rec.uriString)
                                    putExtra("video_title", rec.title)
                                }
                                startActivity(vp)
                            }
                            mLower.contains("pdf") || lower.endsWith(".pdf") || mLower.startsWith("image/") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp") -> {
                                dialog.dismiss()
                                openLocalMediaUri(Uri.parse(rec.uriString), rec.mimeType, rec.title)
                            }
                            else -> {
                                try {
                                    val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(Uri.parse(rec.uriString), "*/*")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    startActivity(Intent.createChooser(openIntent, "Open File"))
                                } catch (_: Exception) {
                                    openPhoneDownloadsFolder()
                                }
                            }
                        }
                    } else {
                        openPhoneDownloadsFolder()
                    }
                }
                val cbSelect = card.findViewById<CheckBox>(R.id.cbDlSelect)
                cbSelect.setOnCheckedChangeListener(null)
                cbSelect.isChecked = selectedIds.contains(rec.id)
                cbSelect.setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) selectedIds.add(rec.id) else selectedIds.remove(rec.id)
                    updateMultiBar()
                }
                val actionRow = card.findViewById<View>(R.id.dlActionRow)
                val btnShareDl = card.findViewById<Button>(R.id.btnShareDl)
                val btnRenameDl = card.findViewById<Button>(R.id.btnRenameDl)
                val btnDeleteDl = card.findViewById<Button>(R.id.btnDeleteDl)

                actionRow.visibility = if (rec.isDone || rec.isPaused) View.VISIBLE else View.GONE
                btnShareDl.visibility = if (rec.isDone && rec.uriString.isNotBlank()) View.VISIBLE else View.GONE
                btnRenameDl.visibility = if (rec.isDone && rec.uriString.isNotBlank()) View.VISIBLE else View.GONE

                btnShareDl.setOnClickListener {
                    try {
                        val fileUri = Uri.parse(rec.uriString)
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = rec.mimeType.ifBlank { "*/*" }
                            putExtra(Intent.EXTRA_STREAM, fileUri)
                            putExtra(Intent.EXTRA_SUBJECT, rec.title)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(shareIntent, "Share ${rec.title}"))
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity, "Share failed: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }

                btnRenameDl.setOnClickListener {
                    val input = EditText(this@MainActivity).apply {
                        setText(rec.title)
                        setSelection(rec.title.length)
                        setPadding(40, 28, 40, 28)
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Rename File")
                        .setView(input)
                        .setPositiveButton("Rename") { _, _ ->
                            val rawNew = input.text.toString().trim().replace(Regex("[^a-zA-Z0-9._ -]"), "_")
                            if (rawNew.isBlank()) return@setPositiveButton
                            val oldExt = rec.title.substringAfterLast(".", "")
                            val finalNewName = if (!rawNew.contains(".") && oldExt.isNotBlank()) "$rawNew.$oldExt" else rawNew
                            var updatedUriStr = rec.uriString
                            var renamedOk = false
                            try {
                                val u = Uri.parse(rec.uriString)
                                if (u.scheme == "content" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    val cv = android.content.ContentValues().apply {
                                        put(android.provider.MediaStore.Downloads.DISPLAY_NAME, finalNewName)
                                    }
                                    val rows = contentResolver.update(u, cv, null, null)
                                    renamedOk = rows > 0
                                } else if (u.scheme == "file" && u.path != null) {
                                    val oldF = java.io.File(u.path!!)
                                    val newF = java.io.File(oldF.parentFile!!, finalNewName)
                                    if (oldF.renameTo(newF)) {
                                        updatedUriStr = Uri.fromFile(newF).toString()
                                        renamedOk = true
                                    }
                                }
                            } catch (e: Exception) {
                                Toast.makeText(this@MainActivity, "Rename error: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                            if (renamedOk) {
                                prefs.upsertDownload(rec.copy(title = finalNewName, uriString = updatedUriStr))
                                Toast.makeText(this@MainActivity, "Renamed to $finalNewName", Toast.LENGTH_SHORT).show()
                                renderList()
                            } else {
                                Toast.makeText(this@MainActivity, "Could not rename file", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }

                btnDeleteDl.setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Permanent Delete?")
                        .setMessage("Kya aap '${rec.title}' ko phone storage se hamesha ke liye delete karna chahte hain?")
                        .setPositiveButton("Delete Permanently") { _, _ ->
                            FileDownloader.pauseDownload(prefs, rec.id)
                            if (rec.uriString.isNotBlank()) {
                                try {
                                    val u = Uri.parse(rec.uriString)
                                    if (u.scheme == "content") {
                                        contentResolver.delete(u, null, null)
                                    } else if (u.scheme == "file" && u.path != null) {
                                        u.path?.let { java.io.File(it).delete() }
                                    }
                                } catch (_: Exception) {}
                            }
                            try { java.io.File(cacheDir, "hls_parts/${rec.id}").deleteRecursively() } catch (_: Exception) {}
                            try { java.io.File(cacheDir, "dash_parts/${rec.id}").deleteRecursively() } catch (_: Exception) {}
                            prefs.removeDownload(rec.id)
                            Toast.makeText(this@MainActivity, "File permanently deleted", Toast.LENGTH_SHORT).show()
                            renderList()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }

                container.addView(card)
            }
        }

        val ticker = object : Runnable {
            override fun run() {
                if (dialog.isShowing) {
                    renderList()
                    handler.postDelayed(this, 1000)
                }
            }
        }

        btnSelectAll.setOnClickListener {
            val all = prefs.getDownloads()
            if (selectedIds.size == all.size && all.isNotEmpty()) {
                selectedIds.clear()
                btnSelectAll.text = "Select All"
            } else {
                selectedIds.clear()
                all.forEach { selectedIds.add(it.id) }
                btnSelectAll.text = "Unselect"
            }
            updateMultiBar()
            renderList()
        }

        btnShareSel.setOnClickListener {
            val uris = ArrayList<Uri>()
            prefs.getDownloads().filter { selectedIds.contains(it.id) && it.isDone && it.uriString.isNotBlank() }
                .forEach { uris.add(Uri.parse(it.uriString)) }
            if (uris.isEmpty()) {
                Toast.makeText(this, "Select completed files to share", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            try {
                val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(shareIntent, "Share ${uris.size} Files"))
            } catch (e: Exception) {
                Toast.makeText(this, "Share failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        btnDeleteSel.setOnClickListener {
            val targets = prefs.getDownloads().filter { selectedIds.contains(it.id) }
            if (targets.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Permanent Delete (${targets.size} files)?")
                .setMessage("Kya aap selected ${targets.size} files ko phone storage se hamesha ke liye delete karna chahte hain?")
                .setPositiveButton("Delete All") { _, _ ->
                    targets.forEach { rec ->
                        FileDownloader.pauseDownload(prefs, rec.id)
                        if (rec.uriString.isNotBlank()) {
                            try {
                                val u = Uri.parse(rec.uriString)
                                if (u.scheme == "content") contentResolver.delete(u, null, null)
                                else if (u.scheme == "file" && u.path != null) u.path?.let { java.io.File(it).delete() }
                            } catch (_: Exception) {}
                        }
                        try { java.io.File(cacheDir, "hls_parts/${rec.id}").deleteRecursively() } catch (_: Exception) {}
                        try { java.io.File(cacheDir, "dash_parts/${rec.id}").deleteRecursively() } catch (_: Exception) {}
                        prefs.removeDownload(rec.id)
                    }
                    selectedIds.clear()
                    updateMultiBar()
                    renderList()
                    Toast.makeText(this, "Selected files permanently deleted", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        btnClear.setOnClickListener {
            prefs.clearDownloads()
            renderList()
            Toast.makeText(this, "Download list cleared", Toast.LENGTH_SHORT).show()
        }

        btnFolder.setOnClickListener {
            openPhoneDownloadsFolder()
        }

        dialog.setOnDismissListener { handler.removeCallbacks(ticker) }
        renderList()
        handler.postDelayed(ticker, 1000)
        dialog.show()
    }

    private fun openPhoneDownloadsFolder() {
        val candidates = mutableListOf<Intent>()
        candidates.add(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        val downloadDocUri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload")
        candidates.add(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(downloadDocUri, "vnd.android.document/directory")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        candidates.add(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, downloadDocUri)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        for (intent in candidates) {
            try {
                if (intent.resolveActivity(packageManager) != null) {
                    startActivity(intent)
                    return
                }
            } catch (_: Exception) {
                // Try next fallback
            }
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
                // Try next fallback
            }
        }
        Toast.makeText(
            this,
            "Downloads saved in internal storage / Download folder",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun updateVideoButtonUi() {
        val tab = currentTab()
        val liveUrl = tab?.webView?.url ?: tab?.url ?: ""
        val isYtUrl = tab != null && !tab.isHome && VideoDetector.isYouTubeWatchUrl(liveUrl)
        if (BuildConfig.IS_PLAY_STORE && isYtUrl) {
            binding.btnDownloadVideo.visibility = View.GONE
            return
        }
        val isYt = !BuildConfig.IS_PLAY_STORE && isYtUrl
        val count = tab?.detectedVideos?.size ?: 0
        if (tab != null && !tab.isHome && (count > 0 || isYt)) {
            val wasHidden = binding.btnDownloadVideo.visibility != View.VISIBLE
            binding.btnDownloadVideo.visibility = View.VISIBLE
            binding.btnDownloadVideo.bringToFront()
            binding.btnDownloadVideo.text = if (isYt && count == 0) "Download YT" else "Download ($count)"
            if (wasHidden) {
                binding.btnDownloadVideo.alpha = 0f
                binding.btnDownloadVideo.scaleX = 0.85f
                binding.btnDownloadVideo.scaleY = 0.85f
                binding.btnDownloadVideo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220L).start()
            }
        } else {
            binding.btnDownloadVideo.visibility = View.GONE
        }
    }

    private fun showVideoDownloadDialog() {
        val tab = currentTab() ?: return
        tab.webView.evaluateJavascript(VideoDetector.VIDEO_SCAN_JS, null)
        val liveUrl = tab.webView.url ?: tab.url
        tab.url = liveUrl

        if (VideoDetector.isYouTubeWatchUrl(liveUrl)) {
            if (BuildConfig.IS_PLAY_STORE) {
                Toast.makeText(this, "YouTube video downloads are disabled in the Play Store edition.", Toast.LENGTH_SHORT).show()
                return
            }
            openInSnapYt(liveUrl)
            return
        }

        val videos = tab.detectedVideos.toList()
        if (videos.isEmpty()) {
            Toast.makeText(this, "Pehle website par video play karo (DRM protected streams supported nahi hain)", Toast.LENGTH_SHORT).show()
            return
        }

        val hlsItems = videos.filter { it.ext == "m3u8" }.take(6)
        if (hlsItems.isNotEmpty()) {
            Toast.makeText(this, "Checking all available video qualities…", Toast.LENGTH_SHORT).show()
            val ua = tab.webView.settings.userAgentString ?: "Mozilla/5.0"
            Thread {
                val parsedVariants = mutableListOf<DetectedVideo>()
                hlsItems.forEach { h ->
                    parsedVariants.addAll(VideoDetector.parseHlsVariants(h.url, ua, tab.url))
                }
                val combined = (videos.filter { it.ext != "m3u8" } + parsedVariants)
                    .distinctBy { it.url }
                    .ifEmpty { videos }
                val sorted = combined.sortedByDescending { v ->
                    when {
                        v.quality.contains("8K") || v.quality.contains("4320") -> 8000
                        v.quality.contains("4K") || v.quality.contains("2160") -> 4000
                        v.quality.contains("2K") || v.quality.contains("1440") -> 2000
                        v.quality.contains("1080") -> 1080
                        v.quality.contains("720") -> 720
                        v.quality.contains("480") -> 480
                        v.quality.contains("360") -> 360
                        v.ext in listOf("m4a", "mp3", "aac", "ogg", "opus") -> 50
                        else -> 200
                    }
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        presentQualityPicker(tab.title, sorted, tab.url)
                    }
                }
            }.start()
        } else {
            presentQualityPicker(tab.title, videos, tab.url)
        }
    }

    private fun presentQualityPicker(pageTitle: String, rawOptions: List<DetectedVideo>, referer: String) {
        val d = resources.displayMetrics.density
        val dialog = BottomSheetDialog(this)
        val audioExts = setOf("m4a", "mp3", "aac", "ogg", "opus")
        val junkRe = Regex("(/init\\.mp4|\\.(html|htm|json|xml|txt|js|css)(\\?|#|$))", RegexOption.IGNORE_CASE)
        val options = LinkedHashMap<String, DetectedVideo>().let { map ->
            rawOptions.forEach { v ->
                if (!junkRe.containsMatchIn(v.url)) {
                    val key = "${v.quality.trim().lowercase()}|${v.ext.trim().lowercase()}"
                    val existing = map[key]
                    if (existing == null || (existing.audioUrl.isNullOrBlank() && !v.audioUrl.isNullOrBlank())) {
                        map[key] = v
                    }
                }
            }
            map.values.toList()
        }
        var currentFilter = "all"

        fun makeBg(hex: String, radiusDp: Float, strokeHex: String? = null): android.graphics.drawable.GradientDrawable {
            return android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor(hex))
                cornerRadius = radiusDp * d
                if (strokeHex != null) setStroke((1 * d).toInt(), Color.parseColor(strokeHex))
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeBg("#0F111A", 20f, "#2C3147")
            setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (18 * d).toInt())
        }
        if (options.isNotEmpty()) {
            val bestStream = options.first()
            root.addView(Button(this).apply {
                text = "▶ Play Online in Shersha Player (${bestStream.quality})"
                isAllCaps = false
                textSize = 13f
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor("#0B1120"))
                background = makeBg("#34D399", 14f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (44 * d).toInt()
                ).apply { bottomMargin = (10 * d).toInt() }
                setOnClickListener {
                    dialog.dismiss()
                    openOnlineInShershaPlayer(bestStream.url, pageTitle)
                }
            })
        }

        // Top handle
        val handle = View(this).apply {
            background = makeBg("#475569", 99f)
            layoutParams = LinearLayout.LayoutParams((42 * d).toInt(), (4 * d).toInt()).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                bottomMargin = (12 * d).toInt()
            }
        }
        root.addView(handle)

        // Header
        val host = try { android.net.Uri.parse(referer).host ?: "" } catch (_: Exception) { "" }
        val header = TextView(this).apply {
            text = "Detected Media & Qualities (${options.size})"
            textSize = 17f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
        }
        val sub = TextView(this).apply {
            text = "${if (host.isNotBlank()) "$host • " else ""}${pageTitle.take(44)}"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, (3 * d).toInt(), 0, (10 * d).toInt())
        }
        root.addView(header)
        root.addView(sub)

        // Filter & Action Row
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (10 * d).toInt()
            }
        }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val chipDefs = listOf("all" to "All", "video" to "Video", "hls" to "HLS", "audio" to "Audio")
        val chipButtons = mutableListOf<Pair<String, Button>>()

        fun renderList() {
            listContainer.removeAllViews()

            if (!BuildConfig.IS_PLAY_STORE && VideoDetector.isYouTubeWatchUrl(referer)) {
                val snapRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    background = makeBg("#1C2032", 12f, "#FF5500")
                    setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (8 * d).toInt()
                    }
                    setOnClickListener {
                        dialog.dismiss()
                        openInSnapYt(referer)
                    }
                }
                val txt = TextView(this).apply {
                    text = "Fast 8K / 4K / MP3 via SnapYT (No 403)"
                    textSize = 13f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#FF8A4C"))
                }
                snapRow.addView(txt)
                listContainer.addView(snapRow)
            }

            val filtered = options.filter { v ->
                val isAudio = audioExts.contains(v.ext.lowercase())
                val isHls = v.ext.equals("m3u8", ignoreCase = true)
                when (currentFilter) {
                    "video" -> !isAudio && !isHls
                    "hls" -> isHls
                    "audio" -> isAudio
                    else -> true
                }
            }

            if (filtered.isEmpty()) {
                val empty = TextView(this).apply {
                    text = "Is filter me koi stream nahi mila."
                    textSize = 13f
                    gravity = android.view.Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    background = makeBg("#1C2032", 12f, "#334155")
                    setPadding((14 * d).toInt(), (18 * d).toInt(), (14 * d).toInt(), (18 * d).toInt())
                }
                listContainer.addView(empty)
                return
            }

            filtered.forEach { chosen ->
                val isAudio = audioExts.contains(chosen.ext.lowercase())
                val isHls = chosen.ext.equals("m3u8", ignoreCase = true)
                val qUp = chosen.quality.uppercase()
                val badgeHex = when {
                    isAudio -> "#4F46E5"
                    qUp.contains("8K") || qUp.contains("4K") || qUp.contains("2K") -> "#9333EA"
                    qUp.contains("1080") -> "#0284C7"
                    qUp.contains("720") -> "#059669"
                    isHls -> "#D97706"
                    else -> "#334155"
                }
                val badgeText = when {
                    isAudio -> "AUDIO"
                    qUp.contains("8K") -> "8K"
                    qUp.contains("4K") -> "4K"
                    qUp.contains("2K") -> "2K"
                    qUp.contains("1080") -> "1080p"
                    qUp.contains("720") -> "720p"
                    qUp.contains("480") -> "480p"
                    qUp.contains("360") -> "360p"
                    isHls -> "HLS"
                    else -> chosen.ext.uppercase().take(5)
                }

                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    background = makeBg("#1C2032", 12f, "#2C3147")
                    setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (8 * d).toInt()
                    }
                }

                val badgeTv = TextView(this).apply {
                    text = badgeText
                    textSize = 11f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = android.view.Gravity.CENTER
                    background = makeBg(badgeHex, 8f)
                    layoutParams = LinearLayout.LayoutParams((50 * d).toInt(), (34 * d).toInt()).apply {
                        marginEnd = (8 * d).toInt()
                    }
                }
                card.addView(badgeTv)

                val infoCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val titleTv = TextView(this).apply {
                    text = chosen.quality
                    textSize = 12f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#F1F5F9"))
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val outExtLabel = if (isHls) "MP4 (HLS Parts)" else chosen.ext.uppercase()
                val subTv = TextView(this).apply {
                    text = "$outExtLabel • Fast Parallel Download"
                    textSize = 11f
                    setTextColor(Color.parseColor("#34D399"))
                }
                infoCol.addView(titleTv)
                infoCol.addView(subTv)
                card.addView(infoCol)

                val btnCopy = Button(this).apply {
                    text = "Copy"
                    isAllCaps = false
                    textSize = 11f
                    setTextColor(Color.parseColor("#CBD5E1"))
                    background = makeBg("#2C3147", 8f)
                    setPadding((8 * d).toInt(), 0, (8 * d).toInt(), 0)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (34 * d).toInt()).apply {
                        marginEnd = (6 * d).toInt()
                    }
                    setOnClickListener {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Stream URL", chosen.url))
                        Toast.makeText(this@MainActivity, "Stream URL copied!", Toast.LENGTH_SHORT).show()
                    }
                }
                card.addView(btnCopy)

                val btnDl = Button(this).apply {
                    text = "DL"
                    isAllCaps = false
                    textSize = 12f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    background = makeBg("#FF5500", 8f)
                    setPadding((12 * d).toInt(), 0, (12 * d).toInt(), 0)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (34 * d).toInt())
                    setOnClickListener {
                        dialog.dismiss()
                        val safeTitle = pageTitle.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(36).ifBlank { "Shersha_Video" }
                        val qTag = chosen.quality.substringBefore(" ").replace(Regex("[^a-zA-Z0-9]"), "")
                        val outExt = if (isHls) "mp4" else chosen.ext
                        val fileName = "${safeTitle}_${qTag}.$outExt"
                        val mime = if (isAudio) "audio/${if (outExt == "m4a") "mp4" else outExt}" else "video/$outExt"
                        startRealDownload(chosen.url, fileName, mime, chosen.userAgent, referer, chosen.audioUrl)
                    }
                }
                card.addView(btnDl)

                card.setOnClickListener { btnDl.performClick() }
                listContainer.addView(card)
            }
        }

        fun refreshChips() {
            chipButtons.forEach { (key, b) ->
                val active = key == currentFilter
                b.background = makeBg(if (active) "#FF5500" else "#1E2235", 99f, if (active) "#FF7A33" else "#334155")
                b.setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
            }
        }

        chipDefs.forEach { (key, label) ->
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 11.5f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setPadding((10 * d).toInt(), (4 * d).toInt(), (10 * d).toInt(), (4 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(0, (32 * d).toInt(), 1f).apply {
                    marginEnd = (6 * d).toInt()
                }
                setOnClickListener {
                    currentFilter = key
                    refreshChips()
                    renderList()
                }
            }
            chipButtons.add(key to b)
            filterRow.addView(b)
        }
        refreshChips()
        root.addView(filterRow)

        val scroll = android.widget.ScrollView(this).apply {
            addView(listContainer)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (10 * d).toInt()
            }
        }
        root.addView(scroll)

        // Bottom actions row: Rescan / Clear / Close
        val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnClear = Button(this).apply {
            text = "Clear List"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.parseColor("#F87171"))
            background = makeBg("#1E2235", 10f, "#334155")
            layoutParams = LinearLayout.LayoutParams(0, (38 * d).toInt(), 1f).apply { marginEnd = (8 * d).toInt() }
            setOnClickListener {
                currentTab()?.detectedVideos?.clear()
                updateVideoButtonUi()
                dialog.dismiss()
                Toast.makeText(this@MainActivity, "Detected list cleared", Toast.LENGTH_SHORT).show()
            }
        }
        val btnClose = Button(this).apply {
            text = "Close"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            background = makeBg("#2C3147", 10f)
            layoutParams = LinearLayout.LayoutParams(0, (38 * d).toInt(), 1f)
            setOnClickListener { dialog.dismiss() }
        }
        bottomRow.addView(btnClear)
        bottomRow.addView(btnClose)
        root.addView(bottomRow)

        renderList()
        dialog.setContentView(root)
        dialog.show()
    }

    private fun createNewTab(isPrivate: Boolean = true, initialUrl: String? = null, isVault: Boolean = false) {
        val (_, tab) = createConfiguredWebView(if (isVault) true else isPrivate)
        tab.isVault = isVault
        if (isVault) {
            tab.title = "Vault Tab"
            tab.webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            tab.webView.settings.setGeolocationEnabled(false)
            CookieManager.getInstance().setAcceptThirdPartyCookies(tab.webView, false)
        }
        tab.isHome = initialUrl.isNullOrBlank()
        tabs.add(tab)
        switchToTab(tabs.size - 1)
        if (!initialUrl.isNullOrBlank()) {
            loadInput(initialUrl)
        }
        persistSession()
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        currentTabIndex = index
        val tab = tabs[index]
        if (tab.isVault && !VaultBrowserManager.isUnlocked) {
            VaultBrowserManager.requireUnlocked(this@MainActivity) {
                switchToTab(index)
            }
            return
        }
        if (tab.isVault) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        (tab.webView.context as? MutableContextWrapper)?.baseContext = this
        if (prefs.backgroundPlayEnabled) {
            try {
                tab.webView.onResume()
                tab.webView.resumeTimers()
            } catch (_: Exception) {}
        }

        if (tab.webView.parent == null) {
            binding.webViewContainer.addView(
                tab.webView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        } else if (tab.webView.parent != binding.webViewContainer) {
            (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
            binding.webViewContainer.addView(
                tab.webView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        tabs.forEach { other ->
            if (other != tab) {
                other.webView.visibility = View.INVISIBLE
                other.geckoView?.visibility = View.INVISIBLE
            }
        }
        try { CookieManager.getInstance().flush() } catch (_: Exception) {}

        if (isEciPortal(tab.url)) { tab.isGeckoMode = false }
        if (tab.isGeckoMode && (tab.geckoSession == null || tab.geckoSession?.isOpen != true) && !tab.isHome && tab.url.startsWith("http")) {
            tab.geckoSession = null
            loadIntoGeckoTab(tab, tab.url, makeVisible = true)
            return
        }
        if (!tab.isGeckoMode && !tab.isHome && tab.needsStateRestore) {
            val restored = restoreWebViewStateFromDisk(tab)
            tab.needsStateRestore = false
            if (!restored && tab.url.startsWith("http") && tab.webView.url.isNullOrBlank()) {
                tab.webView.loadUrl(tab.url)
            }
        } else if (!tab.isGeckoMode && !tab.isHome && tab.url.startsWith("http") && tab.webView.url.isNullOrBlank()) {
            tab.webView.loadUrl(tab.url)
        }
        if (tab.isGeckoMode && tab.geckoSession != null && !tab.isHome) {
            val gv = getOrCreateGeckoViewForTab(tab)
            tab.webView.visibility = View.GONE
            gv.visibility = View.VISIBLE
            gv.bringToFront()
            gv.requestLayout()
            gv.invalidate()
            try { tab.geckoSession?.let { sess -> if (gv.session != sess) gv.setSession(sess) } } catch (_: Exception) {}
            tab.geckoSession?.setActive(true)
        } else {
            tab.geckoView?.visibility = View.INVISIBLE
            tab.webView.visibility = View.VISIBLE
            tab.webView.bringToFront()
            tab.webView.onResume()
            tab.webView.resumeTimers()
            tab.webView.requestLayout()
            tab.webView.invalidate()
        }

        binding.homeDashboard.visibility = if (tab.isHome) View.VISIBLE else View.GONE
        binding.etUrl.setText(if (tab.isHome) "" else tab.url)
        binding.tvBlockedBadge.text = tab.blockedCount.toString()
        binding.tvTabCount.text = tabs.size.toString()

        val topBg = if (tab.isPrivate) R.color.private_bg else R.color.bg_surface
        binding.topBar.setBackgroundColor(ContextCompat.getColor(this, topBg))
        val desktopTag = if (prefs.desktopMode || isAutoDesktopSite(tab.url)) " • PC Mode" else ""
        val engineTag = if (tab.isGeckoMode || prefs.geckoEngineDefault) " • Firefox Gecko" else ""
        binding.tvModeBadge.text = if (tab.isPrivate) {
            "Private$desktopTag$engineTag • Shields ${if (prefs.shieldsEnabled) "ON" else "OFF"}"
        } else {
            "Standard$desktopTag$engineTag • Shields ${if (prefs.shieldsEnabled) "ON" else "OFF"}"
        }
        updateHttpsIcon(tab.url)
        updateFloatingCaptchaVisibility(tab)
        updateVideoButtonUi()
        refreshStatsUi()
    }

    private fun isPreviewableMediaUrl(url: String?): Boolean {
        if (url.isNullOrBlank() || !url.startsWith("http")) return false
        val clean = url.substringBefore("?").substringBefore("#").lowercase(java.util.Locale.ROOT)
        return clean.endsWith(".pdf") ||
            clean.endsWith(".jpg") || clean.endsWith(".jpeg") ||
            clean.endsWith(".png") || clean.endsWith(".webp") ||
            clean.endsWith(".gif") || clean.endsWith(".bmp")
    }

    private fun guessMediaTitle(url: String): String {
        return try {
            val clean = url.substringBefore("?").substringBefore("#")
            val last = clean.substringAfterLast("/").ifBlank { "Document" }
            java.net.URLDecoder.decode(last, "UTF-8")
        } catch (_: Exception) { "Preview" }
    }

    private fun showGeckoPopupMiniTab(parentTab: BrowserTab, childSession: GeckoSession, initialUri: String) {
        val dp = resources.displayMetrics.density
        val activeTheme = AmbitionTheme.getCurrent(this)
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 20 * dp
                setColor(Color.parseColor("#0B1020"))
                setStroke((1.5f * dp).toInt(), Color.parseColor(activeTheme.accent))
            }
            setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((6 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt())
        }
        val tvTitle = TextView(this).apply {
            text = if (initialUri.startsWith("blob:", true)) "📄 PDF Document Preview" else "🖼 Document / Image Preview"
            textSize = 13.5f
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun mkBtn(lbl: String, strokeHex: String): TextView = TextView(this).apply {
            text = lbl
            textSize = 11f
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = AmbitionTheme.makePill(strokeHex, "#1A2238", 16f * dp)
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = (6 * dp).toInt()
            }
        }
        val btnPromote = mkBtn("↗ Tab", "#38BDF8")
        val btnClose = mkBtn("✕", "#EF4444")

        val popupGv = GeckoView(this).apply {
            setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        var promotedToTab = false
        var liveTitle = tvTitle.text.toString()

        childSession.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(s: GeckoSession, title: String?) {
                if (!title.isNullOrBlank() && title.length <= 60) {
                    liveTitle = title
                    runOnUiThread {
                        tvTitle.text = if (title.contains("PDF", true) || initialUri.startsWith("blob:", true)) "📄 $title" else "🖼 $title"
                    }
                }
            }
            override fun onExternalResponse(s: GeckoSession, response: WebResponse) {
                val dlUrl = response.uri
                val cDisp = response.headers["Content-Disposition"] ?: response.headers["content-disposition"]
                val mime = response.headers["Content-Type"] ?: response.headers["content-type"] ?: "application/octet-stream"
                val cLen = (response.headers["Content-Length"] ?: response.headers["content-length"])?.toLongOrNull() ?: -1L
                val fname = URLUtil.guessFileName(dlUrl, cDisp, mime)
                val bodyStream = response.body
                if (bodyStream != null) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "Downloading $fname…", Toast.LENGTH_SHORT).show() }
                    FileDownloader.saveStreamDownload(applicationContext, prefs, bodyStream, fname, mime, cLen, parentTab.url)
                } else {
                    runOnUiThread { startRealDownload(dlUrl, fname, mime, desktopUa, parentTab.url) }
                }
            }
        }

        try {
            popupGv.setSession(childSession)
            childSession.setActive(true)
        } catch (_: Exception) {}

        val hintTv = TextView(this).apply {
            text = "Pinch to zoom • Close (✕) to return straight to your logged-in tab"
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = android.view.Gravity.CENTER
            setPadding(0, (6 * dp).toInt(), 0, (2 * dp).toInt())
        }

        btnPromote.setOnClickListener {
            promotedToTab = true
            try { popupGv.releaseSession() } catch (_: Exception) {}
            dialog.dismiss()
            createNewTab(isPrivate = parentTab.isPrivate, initialUrl = null, isVault = parentTab.isVault)
            val newTab = currentTab() ?: return@setOnClickListener
            newTab.isHome = false
            newTab.isGeckoMode = true
            newTab.containerId = parentTab.containerId
            newTab.title = liveTitle
            newTab.url = if (initialUri.startsWith("http")) initialUri else parentTab.url
            newTab.geckoSession = childSession
            val gv = getOrCreateGeckoViewForTab(newTab)
            newTab.webView.visibility = View.GONE
            gv.visibility = View.VISIBLE
            gv.bringToFront()
            childSession.setActive(true)
            persistSession()
        }
        btnClose.setOnClickListener { dialog.dismiss() }

        dialog.setOnDismissListener {
            if (!promotedToTab) {
                try { popupGv.releaseSession() } catch (_: Exception) {}
                try { if (childSession.isOpen) childSession.close() } catch (_: Exception) {}
            }
        }

        header.addView(tvTitle)
        header.addView(btnPromote)
        header.addView(btnClose)
        root.addView(header)
        root.addView(popupGv)
        root.addView(hintTv)

        dialog.setContentView(root)
        val dm = resources.displayMetrics
        dialog.window?.setLayout((dm.widthPixels * 0.94).toInt(), (dm.heightPixels * 0.84).toInt())
        dialog.show()
    }

    private fun showMediaPopupMiniTab(url: String, titleHint: String) {
        val isPdf = url.substringBefore("?").substringBefore("#").lowercase(java.util.Locale.ROOT).endsWith(".pdf")
        val dp = resources.displayMetrics.density
        val activeTheme = AmbitionTheme.getCurrent(this)
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 20 * dp
                setColor(Color.parseColor("#0B1020"))
                setStroke((1.5f * dp).toInt(), Color.parseColor(activeTheme.accent))
            }
            setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((6 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt())
        }
        val tvTitle = TextView(this).apply {
            text = "${if (isPdf) "📄" else "🖼"} ${titleHint.take(28)}"
            textSize = 13.5f
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun mkBtn(lbl: String, strokeHex: String): TextView = TextView(this).apply {
            text = lbl
            textSize = 11f
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = AmbitionTheme.makePill(strokeHex, "#1A2238", 16f * dp)
            setPadding((9 * dp).toInt(), (5 * dp).toInt(), (9 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = (5 * dp).toInt()
            }
        }
        val btnSave = mkBtn("⬇ Save", "#22C55E")
        val btnOpenTab = mkBtn("↗ Tab", "#38BDF8")
        val btnClose = mkBtn("✕", "#EF4444")

        val popupWeb = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }
            webViewClient = object : WebViewClient() {}
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        try {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(popupWeb, true)
        } catch (_: Exception) {}

        val loadTarget = if (isPdf && !url.contains("smartpds.nic.in", true)) {
            "https://docs.google.com/gview?embedded=true&url=${java.net.URLEncoder.encode(url, "UTF-8")}"
        } else {
            url
        }
        popupWeb.loadUrl(loadTarget)

        val hintTv = TextView(this).apply {
            text = "Pinch to zoom • Current tab login safe underneath"
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = android.view.Gravity.CENTER
            setPadding(0, (6 * dp).toInt(), 0, (2 * dp).toInt())
        }

        btnSave.setOnClickListener {
            startRealDownload(url, titleHint, if (isPdf) "application/pdf" else "image/*", desktopUa, currentTab()?.url ?: "")
        }
        btnOpenTab.setOnClickListener {
            dialog.dismiss()
            createNewTab(isPrivate = false, initialUrl = url)
        }
        btnClose.setOnClickListener { dialog.dismiss() }

        dialog.setOnDismissListener {
            try {
                popupWeb.stopLoading()
                popupWeb.destroy()
            } catch (_: Exception) {}
        }

        header.addView(tvTitle)
        header.addView(btnSave)
        header.addView(btnOpenTab)
        header.addView(btnClose)
        root.addView(header)
        root.addView(popupWeb)
        root.addView(hintTv)

        dialog.setContentView(root)
        val dm = resources.displayMetrics
        dialog.window?.setLayout((dm.widthPixels * 0.94).toInt(), (dm.heightPixels * 0.82).toInt())
        dialog.show()
    }

    private fun openRemoteMediaInBrowser(
        url: String,
        filename: String,
        mimeType: String,
        userAgent: String,
        referer: String
    ) {
        Toast.makeText(this, "Opening $filename…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val outDir = java.io.File(cacheDir, "media_view").apply { mkdirs() }
                val cleanName = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val outFile = java.io.File(outDir, "${System.currentTimeMillis()}_$cleanName")
                val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", userAgent)
                    if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                    val cookie = CookieManager.getInstance().getCookie(url)
                    if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
                }
                conn.inputStream.use { inp ->
                    java.io.FileOutputStream(outFile).use { fos -> inp.copyTo(fos) }
                }
                conn.disconnect()
                runOnUiThread {
                    val lower = filename.lowercase()
                    val mLower = mimeType.lowercase()
                    val isVid = mLower.startsWith("video/") || lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm")
                    if (!isVid) {
                        createNewTab(isPrivate = false, initialUrl = null)
                    }
                    openLocalMediaUri(Uri.fromFile(outFile), mimeType, filename)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Open failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun openLocalMediaUri(uri: Uri, forcedMime: String? = null, titleHint: String? = null) {
        val mime = (forcedMime ?: contentResolver.getType(uri) ?: "").lowercase()
        val name = titleHint ?: uri.lastPathSegment?.substringAfterLast("/") ?: "File"
        val lowerName = name.lowercase()
        val isVideo = mime.startsWith("video/") || lowerName.endsWith(".mp4") || lowerName.endsWith(".mkv") ||
            lowerName.endsWith(".webm") || lowerName.endsWith(".mov") || lowerName.endsWith(".avi") ||
            lowerName.endsWith(".3gp") || uri.toString().contains("/video", ignoreCase = true)
        if (isVideo) {
            val vp = Intent(this, VideoPlayerActivity::class.java).apply {
                putExtra("video_uri", uri.toString())
                putExtra("video_title", name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(vp)
            return
        }
        // Always switch to a clean WebView tab so PDF is never hidden behind GeckoView
        val cur = currentTab()
        val tab = if (cur == null || cur.isGeckoMode || (!cur.isHome && cur.url.startsWith("http"))) {
            createNewTab(isPrivate = false, initialUrl = null)
            currentTab() ?: return
        } else {
            cur
        }
        tab.isHome = false
        tab.isGeckoMode = false
        tab.geckoView?.visibility = View.GONE
        binding.homeDashboard.visibility = View.GONE
        tab.webView.visibility = View.VISIBLE
        tab.webView.bringToFront()

        tab.title = name
        tab.url = name
        binding.etUrl.setText(name)
        updateHttpsIcon("https://local")
        Toast.makeText(this, "Loading $name…", Toast.LENGTH_SHORT).show()

        Thread {
            try {
                val viewDir = java.io.File(cacheDir, "media_view").apply { mkdirs() }
                val ts = System.currentTimeMillis()
                when {
                    mime.contains("pdf") || lowerName.endsWith(".pdf") -> {
                        val tmpPdf = java.io.File(viewDir, "doc_$ts.pdf")
                        contentResolver.openInputStream(uri)?.use { inp ->
                            java.io.FileOutputStream(tmpPdf).use { fos -> inp.copyTo(fos) }
                        }
                        if (!tmpPdf.exists() || tmpPdf.length() == 0L) {
                            throw java.io.IOException("PDF file is empty or unreadable")
                        }
                        val pfd = android.os.ParcelFileDescriptor.open(tmpPdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                        val renderer = PdfRenderer(pfd)
                        val sb = StringBuilder()
                        sb.append("<!DOCTYPE html><html><head><meta charset='UTF-8'>")
                        sb.append("<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=10,user-scalable=yes'>")
                        sb.append("<style>")
                        sb.append("*{box-sizing:border-box;} body{margin:0;padding:10px;background:#090B14;color:#E8ECF4;font-family:sans-serif;}")
                        sb.append(".hdr{display:flex;align-items:center;justify-content:space-between;gap:8px;background:#13172B;border:1px solid #262D47;border-radius:10px;padding:10px 12px;margin-bottom:12px;position:sticky;top:4px;z-index:20;}")
                        sb.append(".hdr-title{font-size:13px;font-weight:700;color:#FF7722;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;flex:1;}")
                        sb.append(".btn{background:#1D4ED8;color:#fff;border:none;border-radius:8px;padding:7px 10px;font-size:11.5px;font-weight:700;cursor:pointer;white-space:nowrap;}")
                        sb.append(".btn-sec{background:#1E293B;color:#38BDF8;border:1px solid #334155;}")
                        sb.append(".pg{margin-bottom:14px;background:#111526;border:1px solid #1E2540;border-radius:10px;padding:8px;}")
                        sb.append(".pg-bar{display:flex;align-items:center;justify-content:space-between;margin-bottom:7px;gap:6px;}")
                        sb.append(".lbl{font-size:12px;color:#94A3B8;font-weight:600;}")
                        sb.append(".pg-wrap{position:relative;width:100%;background:#fff;border-radius:6px;overflow:hidden;box-shadow:0 3px 12px rgba(0,0,0,0.55);}")
                        sb.append(".ocr-layer{position:absolute;inset:0;z-index:5;}")
                        sb.append(".ocr-line{position:absolute;color:rgba(0,0,0,0.004);-webkit-user-select:text;user-select:text;line-height:1.0;white-space:pre;overflow:hidden;-webkit-touch-callout:default;}")
                        sb.append(".ocr-line::selection{background:rgba(56,189,248,0.38);color:transparent;}")
                        sb.append(".pg-wrap img{width:100%;height:auto;display:block;image-rendering:-webkit-optimize-contrast;}")
                        sb.append(".txt-box{display:none;margin-top:8px;background:#0B0E1A;border:1px solid #334155;border-radius:8px;padding:10px;color:#E2E8F0;font-size:13px;line-height:1.5;white-space:pre-wrap;word-break:break-word;-webkit-user-select:text;user-select:text;text-align:left;}")
                        sb.append("</style></head><body>")
                        sb.append("<div class='hdr'><div class='hdr-title'>" + android.text.TextUtils.htmlEncode(name) + " (" + renderer.pageCount + " pages)</div></div>")
                        val pageCount = minOf(renderer.pageCount, 60)
                        val renderedPages = mutableListOf<String>()
                        for (i in 0 until pageCount) {
                            val page = renderer.openPage(i)
                            val maxDim = if (i < 25) 3200f else 2400f
                            val fitScale = minOf(if (i < 25) 3.5f else 2.6f, maxDim / maxOf(page.width, page.height).toFloat())
                            val w = (page.width * fitScale).toInt().coerceAtLeast(900)
                            val h = (page.height * fitScale).toInt().coerceAtLeast(900)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            page.close()
                            val imgFile = java.io.File(viewDir, "p_${ts}_$i.png")
                            java.io.FileOutputStream(imgFile).use { fos -> bmp.compress(Bitmap.CompressFormat.PNG, 100, fos) }
                            bmp.recycle()
                            renderedPages.add(imgFile.absolutePath)
                            val safePath = imgFile.absolutePath.replace(Regex("[^a-zA-Z0-9/_.-]"), "")
                            sb.append("<div class='pg'>")
                            sb.append("<div class='pg-bar'><span class='lbl'>Page ${i + 1} / ${renderer.pageCount}</span><div>")
                            sb.append("<button class='btn btn-sec' style='margin-right:6px;' onclick=\"readTxt('$safePath',$i,false)\">📝 Select Text</button>")
                            sb.append("<button class='btn' onclick=\"readTxt('$safePath',$i,true)\">📋 Copy</button>")
                            sb.append("</div></div>")
                            sb.append("<div class='pg-wrap'><img src='${imgFile.name}' alt='Page ${i + 1}'/><div id='ocr_$i' class='ocr-layer'></div></div>")
                            sb.append("<pre id='txt_$i' class='txt-box'></pre>")
                            sb.append("</div>")
                        }
                        renderer.close()
                        pfd.close()
                        sb.append("<script>")
                        sb.append("function readTxt(p,i,copyNow){var e=document.getElementById('txt_'+i);if(!copyNow&&e&&e.style.display==='block'){e.style.display='none';return;}if(!copyNow&&e){e.innerText='Extracting text...';e.style.display='block';}if(window.ShershaVideoBridge&&ShershaVideoBridge.extractPdfPageText){ShershaVideoBridge.extractPdfPageText(p,i,copyNow);}}")
                        sb.append("</script></body></html>")
                        val htmlFile = java.io.File(viewDir, "pdf_${ts}.html")
                        htmlFile.writeText(sb.toString(), Charsets.UTF_8)
                        runOnUiThread {
                            tab.isHome = false
                            tab.isGeckoMode = false
                            tab.geckoView?.visibility = View.GONE
                            binding.homeDashboard.visibility = View.GONE
                            tab.webView.visibility = View.VISIBLE
                            tab.webView.bringToFront()
                            tab.webView.loadUrl("file://${htmlFile.absolutePath}")
                            // Asynchronously inject invisible selectable text overlay over each PDF page
                            Thread {
                                try {
                                    Thread.sleep(700L)
                                    val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                                    renderedPages.forEachIndexed { idx, imgPath ->
                                        try {
                                            val f = java.io.File(imgPath)
                                            if (!f.exists()) return@forEachIndexed
                                            val b = android.graphics.BitmapFactory.decodeFile(f.absolutePath) ?: return@forEachIndexed
                                            val bw = b.width.coerceAtLeast(1)
                                            val bh = b.height.coerceAtLeast(1)
                                            val latch = java.util.concurrent.CountDownLatch(1)
                                            val layerSb = StringBuilder()
                                            val plainSb = StringBuilder()
                                            rec.process(InputImage.fromBitmap(b, 0))
                                                .addOnSuccessListener { vt ->
                                                    vt.textBlocks.forEach { block ->
                                                        block.lines.forEach { line ->
                                                            val r = line.boundingBox
                                                            val t = line.text.trim()
                                                            if (r != null && t.isNotEmpty()) {
                                                                val lPct = (r.left * 100f / bw).coerceIn(0f, 99f)
                                                                val tPct = (r.top * 100f / bh).coerceIn(0f, 99f)
                                                                val wPct = (r.width() * 100f / bw).coerceIn(1f, 100f - lPct)
                                                                val hPct = (r.height() * 100f / bh).coerceIn(0.8f, 100f - tPct)
                                                                val fPx = maxOf(8f, (r.height() * 340f / bw))
                                                                val enc = android.text.TextUtils.htmlEncode(t)
                                                                layerSb.append("<span class='ocr-line' style='left:")
                                                                    .append(String.format(java.util.Locale.US, "%.2f", lPct)).append("%;top:")
                                                                    .append(String.format(java.util.Locale.US, "%.2f", tPct)).append("%;width:")
                                                                    .append(String.format(java.util.Locale.US, "%.2f", wPct)).append("%;height:")
                                                                    .append(String.format(java.util.Locale.US, "%.2f", hPct)).append("%;font-size:")
                                                                    .append(String.format(java.util.Locale.US, "%.1f", fPx)).append("px;'>")
                                                                    .append(enc).append("</span>")
                                                                plainSb.append(t).append('\n')
                                                            }
                                                        }
                                                    }
                                                    latch.countDown()
                                                }
                                                .addOnFailureListener { latch.countDown() }
                                            latch.await(6, java.util.concurrent.TimeUnit.SECONDS)
                                            b.recycle()
                                            val htmlFrag = layerSb.toString()
                                            if (htmlFrag.isNotEmpty()) {
                                                val jsHtml = org.json.JSONObject.quote(htmlFrag)
                                                val jsPlain = org.json.JSONObject.quote(plainSb.toString().trim())
                                                runOnUiThread {
                                                    if (!isFinishing && !isDestroyed && currentTab() == tab) {
                                                        tab.webView.evaluateJavascript(
                                                            "(function(){var l=document.getElementById('ocr_$idx');if(l)l.innerHTML=$jsHtml;var p=document.getElementById('txt_$idx');if(p&&!p.innerText)p.innerText=$jsPlain;})();",
                                                            null
                                                        )
                                                    }
                                                }
                                            }
                                        } catch (_: Throwable) {}
                                    }
                                    try { rec.close() } catch (_: Throwable) {}
                                } catch (_: Throwable) {}
                            }.start()
                        }
                    }
                    mime.startsWith("image/") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") || lowerName.endsWith(".png") || lowerName.endsWith(".webp") -> {
                        val imgFile = java.io.File(viewDir, "img_$ts.png")
                        contentResolver.openInputStream(uri)?.use { inp ->
                            java.io.FileOutputStream(imgFile).use { fos -> inp.copyTo(fos) }
                        }
                        val html = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=6,user-scalable=yes'><style>body{margin:0;background:#0F111A;display:flex;justify-content:center;align-items:center;min-height:100vh;}img{max-width:100%;height:auto;}</style></head><body><img src='${imgFile.name}'/></body></html>"
                        val imgHtmlFile = java.io.File(viewDir, "img_${ts}.html")
                        imgHtmlFile.writeText(html, Charsets.UTF_8)
                        runOnUiThread {
                            tab.webView.visibility = View.VISIBLE
                            tab.webView.bringToFront()
                            tab.webView.loadUrl("file://${imgHtmlFile.absolutePath}")
                        }
                    }
                    else -> {
                        runOnUiThread {
                            val vp = Intent(this, VideoPlayerActivity::class.java).apply {
                                putExtra("video_uri", uri.toString())
                                putExtra("video_title", name)
                            }
                            startActivity(vp)
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Cannot open file: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun openInSnapYt(ytUrl: String) {
        if (BuildConfig.IS_PLAY_STORE) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("YouTube URL", ytUrl))
        pendingSnapYtUrl = ytUrl
        Toast.makeText(this, "Opening SnapYT Downloader…", Toast.LENGTH_SHORT).show()
        showPopupWebViewDialog("https://www.snapyt.app/", null)
    }

    private fun showPopupWebViewDialog(initialUrl: String?, resultMsg: android.os.Message?) {
        val dlg = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val dm = resources.displayMetrics
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(24, 20, 20, 20)
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bg_surface))
        }
        val tvTitle = TextView(this).apply {
            text = "Popup Tab"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val btnReloadPop = TextView(this).apply {
            text = "↻"
            setTextColor(Color.WHITE)
            textSize = 18f
            setPadding(24, 8, 24, 8)
        }
        val btnFullTab = TextView(this).apply {
            text = "Full Tab"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.accent_orange))
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(20, 10, 20, 10)
        }
        val btnClosePop = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(24, 8, 16, 8)
        }
        header.addView(tvTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(btnReloadPop)
        header.addView(btnFullTab)
        header.addView(btnClosePop)
        root.addView(header)

        val popProgress = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.VISIBLE
        }
        root.addView(popProgress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 6))

        val parentIsPrivate = currentTab()?.isPrivate ?: false
        val popWv = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
        }
        applyWebViewModeSettings(popWv, parentIsPrivate)
        popWv.onResume()
        popWv.resumeTimers()
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(popWv, !prefs.blockThirdPartyCookies)

        btnReloadPop.setOnClickListener { popWv.reload() }
        btnClosePop.setOnClickListener {
            try { popWv.destroy() } catch (_: Exception) {}
            dlg.dismiss()
        }
        btnFullTab.setOnClickListener {
            val u = popWv.url
            if (u.isNullOrBlank() || u == "about:blank") {
                Toast.makeText(this, "Page is still loading…", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            try { popWv.destroy() } catch (_: Exception) {}
            dlg.dismiss()
            createNewTab(isPrivate = parentIsPrivate, initialUrl = u, isVault = currentTab()?.isVault == true)
        }

        popWv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) {
                    tvTitle.text = url
                    if (isAutoDesktopSite(url)) {
                        view?.settings?.userAgentString = desktopUa
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                try { CookieManager.getInstance().flush() } catch (_: Exception) {}
                if (!view?.title.isNullOrBlank()) tvTitle.text = view?.title
                if (prefs.unlockRightClickCopy) {
                    view?.evaluateJavascript(unlockRightClickCopyJs, null)
                }
                if (prefs.desktopMode || isAutoDesktopSite(url)) {
                    view?.evaluateJavascript(VideoDetector.DESKTOP_VIEWPORT_JS, null)
                }
                if (url?.contains("snapyt.app", true) == true && !pendingSnapYtUrl.isNullOrBlank()) {
                    val ytTarget = pendingSnapYtUrl ?: return
                    pendingSnapYtUrl = null
                    val escaped = ytTarget.replace("'", "\'")
                    val js = "(function(){var inp=document.querySelector('input[type=text],input[type=url],input');if(inp){inp.value='$escaped';inp.dispatchEvent(new Event('input',{bubbles:true}));var btn=document.querySelector('button[type=submit],button');if(btn){setTimeout(function(){btn.click();},350);}}})();"
                    view?.postDelayed({ view.evaluateJavascript(js, null) }, 700)
                }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: android.webkit.SslErrorHandler?,
                error: android.net.http.SslError?
            ) {
                val errUrl = error?.url ?: ""
                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        handler?.cancel()
                        return@runOnUiThread
                    }
                    if (BuildConfig.IS_PLAY_STORE) {
                        handler?.cancel()
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Secure Connection Error")
                            .setMessage("Is website ($errUrl) ka SSL certificate verify nahi ho paya. Security ke liye connection block kar diya gaya hai.")
                            .setPositiveButton("OK", null)
                            .show()
                    } else {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("SSL Certificate Notice")
                            .setMessage("Is website ($errUrl) ka SSL certificate verify nahi ho paya. Kya aap phir bhi open karna chahte hain?")
                            .setPositiveButton("Continue Anyway") { _, _ -> handler?.proceed() }
                            .setNegativeButton("Cancel") { _, _ -> handler?.cancel() }
                            .show()
                    }
                }
            }
        }

        popWv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                popProgress.progress = newProgress
                popProgress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onCloseWindow(window: WebView?) {
                try { popWv.destroy() } catch (_: Exception) {}
                dlg.dismiss()
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                childMsg: android.os.Message?
            ): Boolean {
                childMsg ?: return false
                showPopupWebViewDialog(null, childMsg)
                return true
            }
        }

        popWv.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            val filename = URLUtil.guessFileName(url, contentDisposition, mimetype)
            startRealDownload(url, filename, mimetype, userAgent, popWv.url ?: "")
            if (popWv.url.isNullOrBlank() || popWv.url == "about:blank") {
                try { popWv.destroy() } catch (_: Exception) {}
                dlg.dismiss()
            }
        }

        root.addView(popWv, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        dlg.setContentView(root)
        dlg.window?.setLayout(
            (dm.widthPixels * 0.94).toInt(),
            (dm.heightPixels * 0.88).toInt()
        )
        dlg.setOnDismissListener {
            try { popWv.destroy() } catch (_: Exception) {}
        }
        dlg.show()

        if (resultMsg != null) {
            val transport = resultMsg.obj as? WebView.WebViewTransport
            if (transport != null) {
                transport.webView = popWv
                resultMsg.sendToTarget()
            }
        } else if (!initialUrl.isNullOrBlank()) {
            popWv.loadUrl(initialUrl, mapOf("DNT" to "1"))
        }
    }

    private fun createGeckoPromptDelegate(): GeckoSession.PromptDelegate {
        return object : GeckoSession.PromptDelegate {
            override fun onChoicePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ChoicePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                runOnUiThread {
                    val flat = mutableListOf<GeckoSession.PromptDelegate.ChoicePrompt.Choice>()
                    fun collect(arr: Array<GeckoSession.PromptDelegate.ChoicePrompt.Choice>?) {
                        arr?.forEach { c ->
                            flat.add(c)
                            collect(c.items)
                        }
                    }
                    collect(prompt.choices)
                    if (flat.isEmpty()) {
                        res.complete(prompt.dismiss())
                        return@runOnUiThread
                    }
                    val labels = flat.map { it.label ?: "" }.toTypedArray()
                    val builder = AlertDialog.Builder(this@MainActivity)
                    if (!prompt.title.isNullOrBlank()) builder.setTitle(prompt.title)
                    else if (!prompt.message.isNullOrBlank()) builder.setTitle(prompt.message)

                    if (prompt.type == GeckoSession.PromptDelegate.ChoicePrompt.Type.MULTIPLE) {
                        val checked = BooleanArray(flat.size) { flat[it].selected }
                        builder.setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                            checked[which] = isChecked
                        }
                        builder.setPositiveButton("OK") { _, _ ->
                            val picked = flat.filterIndexed { idx, _ -> checked[idx] }.toTypedArray()
                            res.complete(prompt.confirm(picked))
                        }
                        builder.setNegativeButton("Cancel") { _, _ ->
                            res.complete(prompt.dismiss())
                        }
                    } else {
                        val preIdx = flat.indexOfFirst { it.selected }
                        builder.setSingleChoiceItems(labels, preIdx) { dlg, which ->
                            dlg.dismiss()
                            res.complete(prompt.confirm(flat[which]))
                        }
                        builder.setNegativeButton("Cancel") { _, _ ->
                            res.complete(prompt.dismiss())
                        }
                    }
                    builder.setOnCancelListener { res.complete(prompt.dismiss()) }
                    builder.show()
                }
                return res
            }

            override fun onAlertPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.AlertPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                runOnUiThread {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(prompt.title ?: "Alert")
                        .setMessage(prompt.message ?: "")
                        .setPositiveButton("OK") { _, _ -> res.complete(prompt.dismiss()) }
                        .setOnCancelListener { res.complete(prompt.dismiss()) }
                        .show()
                }
                return res
            }

            override fun onButtonPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ButtonPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                runOnUiThread {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(prompt.title ?: "Confirm")
                        .setMessage(prompt.message ?: "")
                        .setPositiveButton("OK") { _, _ ->
                            res.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE))
                        }
                        .setNegativeButton("Cancel") { _, _ ->
                            res.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE))
                        }
                        .setOnCancelListener { res.complete(prompt.dismiss()) }
                        .show()
                }
                return res
            }

            override fun onFilePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.FilePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                runOnUiThread {
                    pendingGeckoFilePrompt = prompt to res
                    val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = prompt.mimeTypes?.firstOrNull()?.takeIf { it.isNotBlank() } ?: "*/*"
                        if (prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE) {
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        }
                    }
                    try {
                        fileChooserLauncher.launch(Intent.createChooser(intent, "Select File"))
                    } catch (_: Exception) {
                        pendingGeckoFilePrompt = null
                        res.complete(prompt.dismiss())
                    }
                }
                return res
            }

            override fun onTextPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.TextPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                runOnUiThread {
                    val input = EditText(this@MainActivity).apply {
                        setText(prompt.defaultValue ?: "")
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(prompt.title ?: "Input")
                        .setMessage(prompt.message ?: "")
                        .setView(input)
                        .setPositiveButton("OK") { _, _ -> res.complete(prompt.confirm(input.text.toString())) }
                        .setNegativeButton("Cancel") { _, _ -> res.complete(prompt.dismiss()) }
                        .setOnCancelListener { res.complete(prompt.dismiss()) }
                        .show()
                }
                return res
            }
        }
    }

    private var floatingCaptchaBtn: TextView? = null
    private fun getOrCreateGeckoViewForTab(tab: BrowserTab): GeckoView {
        tab.geckoView?.let { existing ->
            if (existing.parent == null) {
                binding.webViewContainer.addView(
                    existing,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
            }
            tab.geckoSession?.let { sess ->
                if (existing.session != sess) existing.setSession(sess)
            }
            return existing
        }
        val gv = GeckoView(this).apply {
            setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
            setBackgroundColor(Color.WHITE)
        }
        binding.webViewContainer.addView(
            gv,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        tab.geckoSession?.let { sess ->
            gv.setSession(sess)
        }
        tab.geckoView = gv
        return gv
    }

    private fun setupFloatingCaptchaPill() {
        val pill = TextView(this).apply {
            text = "⚡ Captcha"
            setTextColor(Color.WHITE)
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#7C3AED"), Color.parseColor("#EC4899"))
            ).apply {
                cornerRadius = 40f
                setStroke(2, Color.parseColor("#06B6D4"))
            }
            setPadding(26, 14, 26, 14)
            elevation = 12f
            visibility = View.GONE
            setOnClickListener { triggerAutoCaptchaFill() }
        }
        val lp = android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.BOTTOM or android.view.Gravity.END
        ).apply {
            setMargins(0, 0, 24, 24)
        }
        binding.webViewContainer.addView(pill, lp)
        floatingCaptchaBtn = pill
    }

    private fun updateFloatingCaptchaVisibility(tab: BrowserTab?) {
        floatingCaptchaBtn?.visibility = if (tab != null && !tab.isHome) View.VISIBLE else View.GONE
        floatingCaptchaBtn?.bringToFront()
    }

    private val AUTO_CAPTCHA_JS = "(function(){ if(window.__shershaCaptchaHooked){ if(window.__shershaAutoScanCaptcha) window.__shershaAutoScanCaptcha(false); return; } window.__shershaCaptchaHooked=true; var lastCaptchaInput=null; function isVisible(el){ return !!(el && (el.offsetParent!==null || el.getClientRects().length>0)); } function labelHint(el){ try{ if(el.id){ var lb=document.querySelector('label[for='+JSON.stringify(el.id)+']'); if(lb) return lb.innerText||''; } if(el.parentElement) return (el.parentElement.innerText||'').slice(0,80); }catch(e){} return ''; } function isCaptchaInput(el){ if(!el||el.tagName!=='INPUT'||!isVisible(el)) return false; var t=(el.type||'text').toLowerCase(); if(t==='hidden'||t==='submit'||t==='button'||t==='checkbox'||t==='radio'||t==='password'||t==='file'||t==='email') return false; var s=((el.id||'')+' '+(el.name||'')+' '+(el.placeholder||'')+' '+(el.className||'')+' '+(el.getAttribute('aria-label')||'')+' '+labelHint(el)).toLowerCase(); return /captcha|sec_?code|verif|imgcode|txtcode|security|kaptcha|chapcha/.test(s); } function findFirstCaptchaInput(){ var inputs=document.querySelectorAll('input'); for(var i=0;i<inputs.length;i++){ if(isCaptchaInput(inputs[i])) return inputs[i]; } return null; } function findCaptchaMedia(nearEl){ var imgs=Array.prototype.slice.call(document.querySelectorAll('img, canvas, svg')); var best=null, bestScore=-1; for(var i=0;i<imgs.length;i++){ var m=imgs[i]; if(!isVisible(m)) continue; var r=m.getBoundingClientRect(); var w=m.naturalWidth||m.width||r.width||0; var h=m.naturalHeight||m.height||r.height||0; if(w<20||h<12||w>500||h>250) continue; var s=((m.id||'')+' '+(m.name||'')+' '+(m.alt||'')+' '+(m.className||'')+' '+(m.src||'')).toLowerCase(); var score=0; if(/captcha|seccode|verif|code|rand|kaptcha|ashx|jcaptcha|chapcha/.test(s)) score+=100; if(m.tagName==='CANVAS') score+=15; if(nearEl){ var r1=nearEl.getBoundingClientRect(); var dist=Math.abs(r1.top-r.top)+Math.abs(r1.left-r.left); if(dist<400) score+=(400-dist)/10; } if(score>bestScore){ bestScore=score; best=m; } } return bestScore>=15 ? best : null; } function captureAndSend(nearEl, force){ var target=nearEl||lastCaptchaInput||findFirstCaptchaInput(); if(!target) return false; lastCaptchaInput=target; var media=findCaptchaMedia(target); if(!media) return false; if(media.tagName==='IMG' && (!media.complete || !media.naturalWidth)){ media.addEventListener('load', function(){ captureAndSend(target, force); }, {once:true}); return true; } var sig=(media.src||'canvas')+'|'+(media.naturalWidth||media.width||0); if(!force && target.dataset.shershaLastSig===sig && target.value) return false; target.dataset.shershaLastSig=sig; try{ var w=media.naturalWidth||media.width||media.clientWidth||180; var h=media.naturalHeight||media.height||media.clientHeight||50; var c=document.createElement('canvas'); c.width=w*3; c.height=h*3; var ctx=c.getContext('2d'); ctx.fillStyle='#FFFFFF'; ctx.fillRect(0,0,c.width,c.height); ctx.drawImage(media,0,0,c.width,c.height); var dataUrl=c.toDataURL('image/png'); if(window.ShershaVideoBridge&&window.ShershaVideoBridge.ocrCaptchaAndFill){ window.ShershaVideoBridge.ocrCaptchaAndFill(dataUrl); return true; } }catch(e){ if(window.ShershaVideoBridge&&window.ShershaVideoBridge.ocrCaptchaScreenFallback){ window.ShershaVideoBridge.ocrCaptchaScreenFallback(); return true; } } return false; } window.__shershaFillCaptcha=function(code){ var target=lastCaptchaInput||findFirstCaptchaInput(); if(!target) return false; var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set; if(setter) setter.call(target,code); else target.value=code; target.dataset.shershaAutoFilled='1'; target.dispatchEvent(new Event('input',{bubbles:true})); target.dispatchEvent(new Event('change',{bubbles:true})); return true; }; window.__shershaScanCaptcha=function(){ return captureAndSend(lastCaptchaInput, true); }; window.__shershaAutoScanCaptcha=function(force){ var t=findFirstCaptchaInput(); if(!t) return false; if(!force && t.value && t.value.trim().length>0) return false; return captureAndSend(t, force); }; function handleTrigger(e){ if(isCaptchaInput(e.target)){ lastCaptchaInput=e.target; if(!e.target.value){ captureAndSend(e.target, true); } } } document.addEventListener('focusin', handleTrigger, true); document.addEventListener('click', handleTrigger, true); document.addEventListener('load', function(e){ var m=e.target; if(m && m.tagName==='IMG'){ var t=lastCaptchaInput||findFirstCaptchaInput(); if(t && (!t.value || t.dataset.shershaAutoFilled==='1')){ var curMedia=findCaptchaMedia(t); if(curMedia===m){ t.value=''; captureAndSend(t, true); } } } }, true); window.__shershaAutoScanCaptcha(false); setTimeout(function(){ window.__shershaAutoScanCaptcha(false); }, 600); setTimeout(function(){ window.__shershaAutoScanCaptcha(false); }, 1600); })();"

    private fun preprocessCaptchaBitmap(src: Bitmap, invert: Boolean): Bitmap {
        val scaled = if (src.width < 360) {
            Bitmap.createScaledBitmap(src, (src.width * 3).coerceAtLeast(360), (src.height * 3).coerceAtLeast(100), true)
        } else src
        val out = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = android.graphics.Paint()
        val cm = android.graphics.ColorMatrix().apply { setSaturation(0f) }
        if (invert) {
            cm.postConcat(android.graphics.ColorMatrix(floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )))
        }
        val contrast = 1.8f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        cm.postConcat(android.graphics.ColorMatrix(floatArrayOf(
            contrast, 0f, 0f, 0f, translate,
            0f, contrast, 0f, 0f, translate,
            0f, 0f, contrast, 0f, translate,
            0f, 0f, 0f, 1f, 0f
        )))
        paint.colorFilter = android.graphics.ColorMatrixColorFilter(cm)
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        return out
    }

    private var geckoCaptchaExtension: WebExtension? = null

    private val geckoCaptchaMessageDelegate = object : WebExtension.MessageDelegate {
        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender
        ): GeckoResult<Any>? {
            if (nativeApp != "shershaCaptcha") return null
            val json = message as? org.json.JSONObject ?: return null
            val type = json.optString("type", "")
            val result = GeckoResult<Any>()
            if (type == "OCR") {
                val dataUrl = json.optString("dataUrl", "")
                val cleanB64 = dataUrl.substringAfter("base64,", dataUrl)
                val bytes = try { android.util.Base64.decode(cleanB64, android.util.Base64.DEFAULT) } catch (_: Exception) { null }
                val bmp = if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else null
                if (bmp == null) {
                    result.complete(org.json.JSONObject())
                    return result
                }
                recognizeCroppedCaptchaBitmap(bmp) { code ->
                    val resp = org.json.JSONObject()
                    if (!code.isNullOrBlank()) {
                        resp.put("code", code)
                        runOnUiThread {

                        }
                    }
                    result.complete(resp)
                }
                return result
            } else if (type == "FALLBACK") {
                val rx = json.optDouble("rx", -1.0)
                val ry = json.optDouble("ry", -1.0)
                val rw = json.optDouble("rw", -1.0)
                val rh = json.optDouble("rh", -1.0)
                val hasMedia = json.optBoolean("hasMedia", false)
                runOnUiThread {
                    val gv = currentTab()?.geckoView
                    if (gv == null) {
                        result.complete(org.json.JSONObject())
                    } else {
                        gv.capturePixels().then(GeckoResult.OnValueListener<Bitmap, Void> { bmp ->
                            if (bmp == null) {
                                result.complete(org.json.JSONObject())
                            } else if (rx >= 0.0 && ry >= 0.0 && rw > 0.0 && rh > 0.0) {
                                val padX = if (hasMedia) 12 else (bmp.width * 0.25).toInt()
                                val padY = if (hasMedia) 12 else (bmp.height * 0.08).toInt()
                                val x1 = ((rx * bmp.width).toInt() - padX).coerceIn(0, bmp.width - 1)
                                val y1 = ((ry * bmp.height).toInt() - padY).coerceIn(0, bmp.height - 1)
                                val x2 = (((rx + rw) * bmp.width).toInt() + padX).coerceIn(x1 + 1, bmp.width)
                                val y2 = (((ry + rh) * bmp.height).toInt() + padY).coerceIn(y1 + 1, bmp.height)
                                val cropped = Bitmap.createBitmap(bmp, x1, y1, x2 - x1, y2 - y1)
                                if (hasMedia) {
                                    recognizeCroppedCaptchaBitmap(cropped) { code ->
                                        val resp = org.json.JSONObject()
                                        if (!code.isNullOrBlank()) {
                                            resp.put("code", code)
                                            runOnUiThread {

                                            }
                                        }
                                        result.complete(resp)
                                    }
                                } else {
                                    scanBitmapForCaptchaCandidates(cropped) { candidates ->
                                        val resp = org.json.JSONObject()
                                        val code = candidates.firstOrNull()
                                        if (!code.isNullOrBlank()) {
                                            resp.put("code", code)
                                            runOnUiThread {

                                            }
                                        }
                                        result.complete(resp)
                                    }
                                }
                            } else {
                                scanBitmapForCaptchaCandidates(bmp) { candidates ->
                                    val resp = org.json.JSONObject()
                                    val code = candidates.firstOrNull()
                                    if (!code.isNullOrBlank()) {
                                        resp.put("code", code)
                                        runOnUiThread {

                                        }
                                    }
                                    result.complete(resp)
                                }
                            }
                            null
                        })
                    }
                }
                return result
            }
            return null
        }
    }

    private fun ensureGeckoCaptchaExtension() {
        geckoCaptchaExtension?.let { ext ->
            try { ext.setMessageDelegate(geckoCaptchaMessageDelegate, "shershaCaptcha") } catch (_: Exception) {}
            tabs.forEach { t ->
                try { t.geckoSession?.webExtensionController?.setMessageDelegate(ext, geckoCaptchaMessageDelegate, "shershaCaptcha") } catch (_: Exception) {}
            }
            return
        }
        val runtime = GeckoBrowserActivity.getRuntime(this)
        runtime.webExtensionController
            .ensureBuiltIn("resource://android/assets/gecko_captcha/", "captcha@shersha.browser")
            .then(GeckoResult.OnValueListener<WebExtension, Void> { ext ->
                if (ext != null) {
                    geckoCaptchaExtension = ext
                    runOnUiThread {
                        try { ext.setMessageDelegate(geckoCaptchaMessageDelegate, "shershaCaptcha") } catch (_: Exception) {}
                        tabs.forEach { t ->
                            try { t.geckoSession?.webExtensionController?.setMessageDelegate(ext, geckoCaptchaMessageDelegate, "shershaCaptcha") } catch (_: Exception) {}
                        }
                    }
                }
                null
            })
    }

    private fun extractOrderedText(res: com.google.mlkit.vision.text.Text): String {
        val sortedBlocks = res.textBlocks.sortedBy { it.boundingBox?.left ?: 0 }
        val sb = StringBuilder()
        for (b in sortedBlocks) {
            val sortedLines = b.lines.sortedBy { it.boundingBox?.left ?: 0 }
            for (l in sortedLines) {
                val sortedEls = l.elements.sortedBy { it.boundingBox?.left ?: 0 }
                for (el in sortedEls) {
                    sb.append(el.text)
                }
            }
        }
        val joined = sb.toString().replace(Regex("[^A-Za-z0-9]"), "")
        return if (joined.isNotBlank()) joined else res.text.replace(Regex("[^A-Za-z0-9]"), "")
    }

    private fun cleanWhiteOnBlackCaptchaBitmap(src: Bitmap): Bitmap? {
        val scaled = if (src.width < 420) {
            Bitmap.createScaledBitmap(src, (src.width * 3).coerceAtLeast(420), (src.height * 3).coerceAtLeast(120), true)
        } else src
        val w = scaled.width
        val h = scaled.height
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        var darkCount = 0
        for (i in pixels.indices step 4) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            if (r < 75 && g < 75 && b < 75) darkCount++
        }
        val sampled = (pixels.size + 3) / 4
        if (sampled == 0 || darkCount.toFloat() / sampled < 0.28f) return null
        val fg = BooleanArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            fg[i] = minC > 135 && (maxC - minC) < 55
        }
        // 3x3 despeckle + find tight foreground bounds
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                if (!fg[idx]) {
                    pixels[idx] = Color.WHITE
                    continue
                }
                var neighbors = 0
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until h) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx in 0 until w && fg[ny * w + nx]) neighbors++
                    }
                }
                if (neighbors >= 2) {
                    pixels[idx] = Color.BLACK
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                } else {
                    pixels[idx] = Color.WHITE
                }
            }
        }
        val rawOut = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        if (maxX <= minX || maxY <= minY) return rawOut
        val cw = (maxX - minX + 1).coerceAtLeast(1)
        val ch = (maxY - minY + 1).coerceAtLeast(1)
        val pad = 24
        val padded = Bitmap.createBitmap(cw + pad * 2, ch + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(padded)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(rawOut, android.graphics.Rect(minX, minY, maxX + 1, maxY + 1), android.graphics.Rect(pad, pad, pad + cw, pad + ch), null)
        return padded
    }

    private fun recognizeCroppedCaptchaBitmap(bmp: Bitmap, onDone: (String?) -> Unit) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val cleanDarkBmp = cleanWhiteOnBlackCaptchaBitmap(bmp)
        if (cleanDarkBmp != null) {
            recognizer.process(InputImage.fromBitmap(cleanDarkBmp, 0))
                .addOnSuccessListener { cleanRes ->
                    val cleanCode = extractOrderedText(cleanRes).take(10)
                    if (cleanCode.length in 4..8) {
                        onDone(cleanCode)
                    } else {
                        recognizeCroppedDualPass(recognizer, bmp, cleanCode, onDone)
                    }
                }
                .addOnFailureListener {
                    recognizeCroppedDualPass(recognizer, bmp, "", onDone)
                }
        } else {
            recognizeCroppedDualPass(recognizer, bmp, "", onDone)
        }
    }

    private fun recognizeCroppedDualPass(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        bmp: Bitmap,
        cleanHint: String,
        onDone: (String?) -> Unit
    ) {
        val invertedBmp = preprocessCaptchaBitmap(bmp, invert = true)
        val normalBmp = preprocessCaptchaBitmap(bmp, invert = false)

        recognizer.process(InputImage.fromBitmap(invertedBmp, 0))
            .addOnSuccessListener { invRes ->
                val invCode = extractOrderedText(invRes).take(10)
                recognizer.process(InputImage.fromBitmap(normalBmp, 0))
                    .addOnSuccessListener { normRes ->
                        val normCode = extractOrderedText(normRes).take(10)
                        val best = when {
                            invCode.length in 4..8 && normCode.length !in 4..8 -> invCode
                            normCode.length in 4..8 && invCode.length !in 4..8 -> normCode
                            invCode.length in 4..8 && invCode.any { it.isDigit() } && invCode.any { it.isLetter() } -> invCode
                            normCode.length in 4..8 && normCode.any { it.isDigit() } && normCode.any { it.isLetter() } -> normCode
                            cleanHint.length >= 3 -> cleanHint
                            invCode.length >= normCode.length && invCode.length >= 3 -> invCode
                            normCode.length >= 3 -> normCode
                            invCode.isNotBlank() -> invCode
                            else -> normCode
                        }
                        onDone(best.ifBlank { null })
                    }
                    .addOnFailureListener {
                        onDone(invCode.ifBlank { null })
                    }
            }
            .addOnFailureListener {
                recognizer.process(InputImage.fromBitmap(normalBmp, 0))
                    .addOnSuccessListener { normRes ->
                        val normCode = extractOrderedText(normRes).take(10)
                        onDone(normCode.ifBlank { null })
                    }
                    .addOnFailureListener { onDone(null) }
            }
    }

    private fun recognizeCaptchaFromBase64(dataUrl: String) {
        try {
            val cleanB64 = dataUrl.substringAfter("base64,", dataUrl)
            val bytes = android.util.Base64.decode(cleanB64, android.util.Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
            recognizeCroppedCaptchaBitmap(bmp) { best ->
                if (!best.isNullOrBlank()) {
                    applyRecognizedWebViewCaptcha(best)
                }
            }
        } catch (_: Exception) {}
    }

    private fun applyRecognizedWebViewCaptcha(code: String) {
        val esc = code.replace("'", "")
        currentTab()?.webView?.evaluateJavascript("window.__shershaFillCaptcha('$esc');", null)

    }

    private fun typeTextIntoGeckoView(gv: GeckoView, code: String) {
        gv.requestFocus()
        val tNow = android.os.SystemClock.uptimeMillis()
        gv.dispatchKeyEvent(KeyEvent(tNow, tNow, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, 0, KeyEvent.META_CTRL_ON))
        gv.dispatchKeyEvent(KeyEvent(tNow, tNow, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A, 0, KeyEvent.META_CTRL_ON))
        gv.dispatchKeyEvent(KeyEvent(tNow, tNow, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0, 0))
        gv.dispatchKeyEvent(KeyEvent(tNow, tNow, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0, 0))
        code.forEach { ch ->
            val keyCode = when {
                ch in 'a'..'z' -> KeyEvent.KEYCODE_A + (ch - 'a')
                ch in 'A'..'Z' -> KeyEvent.KEYCODE_A + (ch - 'A')
                ch in '0'..'9' -> KeyEvent.KEYCODE_0 + (ch - '0')
                else -> -1
            }
            if (keyCode != -1) {
                val meta = if (ch in 'A'..'Z') KeyEvent.META_SHIFT_ON else 0
                val now = android.os.SystemClock.uptimeMillis()
                gv.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
                gv.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta))
            }
        }
        Toast.makeText(this, "⚡ Captcha Filled & Copied: $code", Toast.LENGTH_LONG).show()
    }

    private val CAPTCHA_UI_STOPWORDS = setOf(
        "login", "password", "captcha", "enter", "submit", "search", "forgot", "audio",
        "play", "home", "help", "about", "bihar", "portal", "month", "year", "back",
        "print", "allotment", "details", "report", "select", "december", "november",
        "october", "january", "february", "march", "april", "june", "july", "august",
        "september", "ration", "card", "number", "status", "active", "total", "cards",
        "portability", "today", "impds", "rcno", "userid", "aadhaar", "uidai", "annavitran",
        "epos", "smart", "pds", "govt", "india", "beneficiary", "distribution", "food",
        "civil", "supplies", "department", "sitemap", "national", "hosted", "designed",
        "developed", "fields", "marked", "with", "required", "must", "registered", "your",
        "account", "signin", "sign", "close", "tabs", "open", "standard", "private",
        "aboutus", "ushelp", "kalyan", "loginid", "fback", "uidaiv", "repe", "smartpds",
        "fsa2013", "inid", "cember", "cemberv", "december", "nfsa", "verified", "yojana", "ecinet", "signup", "signup2", "appstore", "getiton", "getit", "googleplay", "playstore", "titon", "requestotp", "citizen", "service", "services", "overseas", "elector", "resident", "updates", "mobile", "email", "epic", "epicno", "donothave", "download", "from"
    )

    private fun isValidCaptchaCandidate(s: String): Boolean {
        if (s.length !in 4..8) return false
        val low = s.lowercase()
        if (low in CAPTCHA_UI_STOPWORDS) return false
        if (low.endsWith("cr") || low.startsWith("202") || low.startsWith("199")) return false
        if (s.all { it.isDigit() }) return false
        return true
    }

    private fun scanBitmapForCaptchaCandidates(bmp: Bitmap, onResult: (List<String>) -> Unit) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val inverted = preprocessCaptchaBitmap(bmp, invert = true)
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { normRes ->
                recognizer.process(InputImage.fromBitmap(inverted, 0))
                    .addOnSuccessListener { invRes ->
                        val normCandidates = (normRes.textBlocks.flatMap { it.lines }.map { it.text } + normRes.textBlocks.map { it.text })
                            .map { it.replace(Regex("[^A-Za-z0-9]"), "") }
                            .filter { isValidCaptchaCandidate(it) }
                            .distinct()
                        val invCandidates = (invRes.textBlocks.flatMap { it.lines }.map { it.text } + invRes.textBlocks.map { it.text })
                            .map { it.replace(Regex("[^A-Za-z0-9]"), "") }
                            .filter { isValidCaptchaCandidate(it) }
                            .distinct()
                        val normSet = normCandidates.map { it.lowercase() }.toSet()
                        val invOnly = invCandidates.filter { it.lowercase() !in normSet }
                        val combined = (invOnly + invCandidates + normCandidates).distinct()
                        val ranked = combined.sortedByDescending { c ->
                            val hasDigit = c.any { it.isDigit() }
                            val hasLetter = c.any { it.isLetter() }
                            val goodLen = c.length in 5..6
                            (if (hasDigit && hasLetter) 100 else 0) + (if (goodLen) 20 else 0)
                        }
                        onResult(ranked)
                    }
                    .addOnFailureListener {
                        val normLines = (normRes.textBlocks.flatMap { it.lines }.map { it.text } + normRes.textBlocks.map { it.text })
                            .map { it.replace(Regex("[^A-Za-z0-9]"), "") }
                            .filter { isValidCaptchaCandidate(it) }
                            .distinct()
                        onResult(normLines)
                    }
            }
    }

    private fun triggerAutoCaptchaFill(silent: Boolean = false) {
        val tab = currentTab() ?: return
        if (tab.isHome) {
            if (!silent) Toast.makeText(this, "Pehle koi website open karein", Toast.LENGTH_SHORT).show()
            return
        }
        if (tab.isGeckoMode && tab.geckoView != null) {
            val gv = tab.geckoView ?: return
            gv.capturePixels().then(GeckoResult.OnValueListener<Bitmap, Void> { bmp ->
                if (bmp != null) {
                    scanBitmapForCaptchaCandidates(bmp) { candidates ->
                        runOnUiThread {
                            if (candidates.isEmpty()) {
                                if (!silent) Toast.makeText(this, "Screen par captcha code detect nahi hua", Toast.LENGTH_SHORT).show()
                            } else if (candidates.size == 1 || silent) {
                                typeTextIntoGeckoView(gv, candidates[0])
                            } else {
                                AlertDialog.Builder(this)
                                    .setTitle("⚡ Select Captcha Code")
                                    .setItems(candidates.toTypedArray()) { _, which ->
                                        typeTextIntoGeckoView(gv, candidates[which])
                                    }
                                    .show()
                            }
                        }
                    }
                }
                null
            })
        } else {
            tab.webView.evaluateJavascript(AUTO_CAPTCHA_JS, null)
            tab.webView.evaluateJavascript("window.__shershaScanCaptcha();") { res ->
                if (res != "true") {
                    try {
                        val wv = tab.webView
                        if (wv.width > 0 && wv.height > 0) {
                            val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
                            wv.draw(Canvas(bmp))
                            scanBitmapForCaptchaCandidates(bmp) { candidates ->
                                runOnUiThread {
                                    if (candidates.isEmpty()) {
                                        if (!silent) Toast.makeText(this, "Captcha code screen par nahi mila", Toast.LENGTH_SHORT).show()
                                    } else if (candidates.size == 1 || silent) {
                                        applyRecognizedWebViewCaptcha(candidates[0])
                                    } else {
                                        AlertDialog.Builder(this)
                                            .setTitle("⚡ Select Captcha Code")
                                            .setItems(candidates.toTypedArray()) { _, which ->
                                                applyRecognizedWebViewCaptcha(candidates[which])
                                            }
                                            .show()
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    }

    private fun openInGeckoEngine(url: String) {
        val tab = currentTab() ?: return
        loadIntoGeckoTab(tab, url, makeVisible = true)
    }

    private fun loadIntoGeckoTab(tab: BrowserTab, url: String, makeVisible: Boolean = true) {
        val useDesktop = isAutoDesktopSite(url) || prefs.desktopMode
        tab.isGeckoMode = true
        tab.isHome = false
        tab.isOfflineGame = false
        tab.autoOfflineTriggered = false
        tab.url = url

        if (tab.geckoSession == null) {
            val settings = GeckoSessionSettings.Builder()
                .userAgentMode(
                    if (useDesktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                    else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                )
                .viewportMode(
                    if (useDesktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                    else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                )
                .allowJavascript(true)
                .useTrackingProtection(false)
                .usePrivateMode(tab.isVault)
                .suspendMediaWhenInactive(false)
                .apply {
                    if (prefs.perTabCookieContainers && !tab.isVault) {
                        val cid = tab.containerId.ifBlank {
                            if (url.contains("smartpds.nic.in", true)) "shersha_smartpds_vault"
                            else "shersha_tab_${tab.id}"
                        }
                        tab.containerId = cid
                        contextId(cid)
                    }
                }
                .build()
            val session = GeckoSession(settings)
            session.progressDelegate = object : GeckoSession.ProgressDelegate {
                override fun onPageStart(s: GeckoSession, pageUrl: String) {
                    runOnUiThread {
                        if (pageUrl.startsWith("http")) {
                            tab.url = pageUrl
                            if (currentTab() == tab) {
                                binding.etUrl.setText(pageUrl)
                                updateHttpsIcon(pageUrl)
                            }
                        }
                        if (currentTab() == tab) binding.progressBar.visibility = View.VISIBLE
                    }
                }

                override fun onProgressChange(s: GeckoSession, progress: Int) {
                    runOnUiThread {
                        if (currentTab() == tab) {
                            binding.progressBar.progress = progress
                            binding.progressBar.visibility = if (progress in 1..99) View.VISIBLE else View.GONE
                        }
                    }
                }

                override fun onSessionStateChange(s: GeckoSession, state: GeckoSession.SessionState) {
                    tab.geckoSavedState = state
                    if (!tab.isVault) {
                        try {
                            val sf = java.io.File(tabStateDir(), "gecko_${tab.id}.json")
                            sf.writeText(state.toString())
                        } catch (_: Exception) {}
                    }
                }

                override fun onPageStop(s: GeckoSession, success: Boolean) {
                    runOnUiThread {
                        if (currentTab() == tab && !tab.isHome && tab.isGeckoMode) {
                            tab.geckoView?.let { gv ->
                                gv.visibility = View.VISIBLE
                                gv.bringToFront()
                                gv.requestLayout()
                                gv.invalidate()
                            }
                            tab.geckoSession?.setActive(true)
                        }
                        if (success && tab.url.startsWith("http") && !tab.isHome) {
                            if (tab.isVault) VaultBrowserManager.addHistory(this@MainActivity, tab.title, tab.url) else prefs.addHistory(tab.title, tab.url)
                        }
                        persistSession()
                    }
                }
            }
            session.contentDelegate = object : GeckoSession.ContentDelegate {
                override fun onTitleChange(s: GeckoSession, title: String?) {
                    if (!title.isNullOrBlank()) {
                        tab.title = title
                        runOnUiThread { persistSession() }
                    }
                }

                override fun onExternalResponse(s: GeckoSession, response: WebResponse) {
                    val dlUrl = response.uri
                    val cDisp = response.headers["Content-Disposition"] ?: response.headers["content-disposition"]
                    val mime = response.headers["Content-Type"] ?: response.headers["content-type"] ?: "application/octet-stream"
                    val cLen = (response.headers["Content-Length"] ?: response.headers["content-length"])?.toLongOrNull() ?: -1L
                    val fname = URLUtil.guessFileName(dlUrl, cDisp, mime)
                    val bodyStream = response.body
                    if (bodyStream != null) {
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, "32x Turbo Download: $fname", Toast.LENGTH_SHORT).show()
                        }
                        FileDownloader.saveStreamDownload(
                            context = applicationContext,
                            prefs = prefs,
                            inputStream = bodyStream,
                            filename = fname,
                            mimeType = mime,
                            totalBytes = cLen,
                            pageUrl = tab.url
                        )
                    } else {
                        runOnUiThread {
                            startRealDownload(dlUrl, fname, mime, desktopUa, tab.url)
                        }
                    }
                }
            }
            session.navigationDelegate = object : GeckoSession.NavigationDelegate {
                override fun onLocationChange(
                    s: GeckoSession,
                    url: String?,
                    perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                    hasUserGesture: Boolean
                ) {
                    if (!url.isNullOrBlank() && url.startsWith("http")) {
                        runOnUiThread {
                            tab.url = url
                            if (currentTab() == tab && !tab.isHome) {
                                binding.etUrl.setText(url)
                                updateHttpsIcon(url)
                            }
                            persistSession()
                        }
                    }
                }

                override fun onLoadRequest(
                    s: GeckoSession,
                    request: GeckoSession.NavigationDelegate.LoadRequest
                ): GeckoResult<org.mozilla.geckoview.AllowOrDeny> {
                    val reqUri = request.uri
                    if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT && isPreviewableMediaUrl(reqUri)) {
                        runOnUiThread {
                            showMediaPopupMiniTab(reqUri, guessMediaTitle(reqUri))
                        }
                        return GeckoResult.fromValue(org.mozilla.geckoview.AllowOrDeny.DENY)
                    }
                    return GeckoResult.fromValue(org.mozilla.geckoview.AllowOrDeny.ALLOW)
                }

                override fun onCanGoBack(s: GeckoSession, canGoBack: Boolean) {
                    tab.geckoCanGoBack = canGoBack
                }

                override fun onCanGoForward(s: GeckoSession, canGoForward: Boolean) {
                    tab.geckoCanGoForward = canGoForward
                }

                override fun onNewSession(s: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                    val result = GeckoResult<GeckoSession>()
                    runOnUiThread {
                        try {
                            val isSmartPdsChild = tab.url.contains("smartpds.nic.in", true) || uri.contains("smartpds.nic.in", true)
                            val openAsPopup = uri.startsWith("blob:", true) || isPreviewableMediaUrl(uri) || isSmartPdsChild
                            val childSettings = GeckoSessionSettings.Builder()
                                .userAgentMode(
                                    if (useDesktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                                    else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                                )
                                .viewportMode(
                                    if (useDesktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                                    else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                                )
                                .allowJavascript(true)
                                .useTrackingProtection(false)
                                .usePrivateMode(tab.isVault)
                                .apply {
                                    if (prefs.perTabCookieContainers && !tab.isVault && tab.containerId.isNotBlank()) {
                                        contextId(tab.containerId)
                                    }
                                }
                                .build()
                            val childSession = GeckoSession(childSettings)
                            childSession.promptDelegate = createGeckoPromptDelegate()
                            if (openAsPopup) {
                                showGeckoPopupMiniTab(tab, childSession, uri)
                                result.complete(childSession)
                                return@runOnUiThread
                            }
                            childSession.contentDelegate = s.contentDelegate
                            childSession.navigationDelegate = s.navigationDelegate
                            createNewTab(
                                isPrivate = tab.isPrivate,
                                initialUrl = null,
                                isVault = tab.isVault
                            )
                            val childTab = currentTab() ?: throw IllegalStateException("No child tab")
                            childTab.isHome = false
                            childTab.isGeckoMode = true
                            childTab.containerId = tab.containerId
                            childTab.url = if (uri.startsWith("http")) uri else tab.url
                            childTab.geckoSession = childSession
                            val gv = getOrCreateGeckoViewForTab(childTab)
                            gv.setBackgroundColor(Color.WHITE)
                            childTab.webView.visibility = View.GONE
                            gv.visibility = View.VISIBLE
                            gv.bringToFront()
                            tabs.forEach { other ->
                                if (other != childTab) {
                                    other.webView.visibility = View.INVISIBLE
                                    other.geckoView?.visibility = View.INVISIBLE
                                }
                            }
                            binding.homeDashboard.visibility = View.GONE
                            binding.etUrl.setText(childTab.url)
                            updateHttpsIcon(childTab.url)
                            result.complete(childSession)
                        } catch (_: Exception) {
                            if (uri.startsWith("http")) s.loadUri(uri)
                            result.complete(null)
                        }
                    }
                    return result
                }
            }
            session.promptDelegate = createGeckoPromptDelegate()
            session.setPriorityHint(GeckoSession.PRIORITY_HIGH)
            session.open(GeckoBrowserActivity.getRuntime(this))
            tab.geckoSession = session
            ensureGeckoCaptchaExtension()
            session.setActive(makeVisible && currentTab() == tab)
        } else {
            tab.geckoSession?.settings?.userAgentMode = if (useDesktop) {
                GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
            } else {
                GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            }
            tab.geckoSession?.settings?.viewportMode = if (useDesktop) {
                GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
            } else {
                GeckoSessionSettings.VIEWPORT_MODE_MOBILE
            }
        }

        if (makeVisible && currentTab() == tab) {
            val gv = getOrCreateGeckoViewForTab(tab)
            tab.webView.visibility = View.INVISIBLE
            binding.homeDashboard.visibility = View.GONE
            gv.visibility = View.VISIBLE
            gv.bringToFront()
            gv.requestLayout()
            gv.invalidate()
            try { tab.geckoSession?.let { sess -> if (gv.session != sess) gv.setSession(sess) } } catch (_: Exception) {}
            tab.geckoSession?.setActive(true)
            gv.post {
                if (currentTab() == tab && !tab.isHome && tab.isGeckoMode) {
                    gv.visibility = View.VISIBLE
                    gv.bringToFront()
                    gv.requestLayout()
                    gv.invalidate()
                    tab.geckoSession?.setActive(true)
                }
            }
            updateFloatingCaptchaVisibility(tab)
            binding.etUrl.setText(url)
            updateHttpsIcon(url)
            val desktopTag = if (useDesktop) " • PC Mode" else ""
            binding.tvModeBadge.text = "${if (tab.isPrivate) "Private" else "Standard"}$desktopTag • Firefox Gecko"
        }

        val saved = tab.geckoSavedState ?: try {
            val sf = java.io.File(tabStateDir(), "gecko_${tab.id}.json")
            if (sf.exists() && sf.length() > 2L) GeckoSession.SessionState.fromString(sf.readText()) else null
        } catch (_: Exception) { null }
        if (saved != null && tab.geckoSession?.isOpen == true && tab.needsStateRestore) {
            tab.needsStateRestore = false
            try {
                tab.geckoSession?.restoreState(saved)
            } catch (_: Exception) {
                tab.geckoSession?.loadUri(url)
            }
        } else {
            tab.geckoSession?.loadUri(url)
        }
    }

    private fun openInCustomTab(url: String) {
        try {
            val params = androidx.browser.customtabs.CustomTabColorSchemeParams.Builder()
                .setToolbarColor(ContextCompat.getColor(this, R.color.bg_surface))
                .build()
            val cti = androidx.browser.customtabs.CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(params)
                .setShowTitle(true)
                .build()
            cti.launchUrl(this, Uri.parse(url))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Exception) {
                Toast.makeText(this, "Browser nahi mila", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun isEciPortal(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.contains("eci.gov.in", ignoreCase = true)
    }

    private fun isAutoDesktopSite(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.contains("serviceonline.bihar.gov.in", ignoreCase = true) ||
            url.contains("smartpds.nic.in", ignoreCase = true)
    }

    private fun isNetworkConnected(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun registerNetworkMonitor() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    passHandler.postDelayed({ restoreFromAutoOfflineIfNeeded() }, 900L)
                }
                override fun onCapabilitiesChanged(
                    network: android.net.Network,
                    caps: android.net.NetworkCapabilities
                ) {
                    if (caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        passHandler.postDelayed({ restoreFromAutoOfflineIfNeeded() }, 900L)
                    }
                }
                override fun onLost(network: android.net.Network) {
                    passHandler.postDelayed({ handleNetworkLostIfNeeded() }, 600L)
                }
                override fun onUnavailable() {
                    passHandler.postDelayed({ handleNetworkLostIfNeeded() }, 600L)
                }
            }
            networkCallback = cb
            cm.registerDefaultNetworkCallback(cb)
        } catch (_: Exception) {}
    }

    private fun handleNetworkLostIfNeeded() {
        if (isNetworkConnected()) return
        wasNetworkConnected = false
        val tab = currentTab() ?: return
        if (!tab.isHome && !tab.isOfflineGame && isActivityForeground) {
            val resumeUrl = tab.url.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: ""
            launchOfflineGame(resumeUrl, autoTriggered = true)
            Toast.makeText(this, "Internet band ho gaya — Shersha Lion Runner shuru!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun restoreFromAutoOfflineIfNeeded() {
        if (!isNetworkConnected()) return
        wasNetworkConnected = true
        val tab = currentTab() ?: return
        if (tab.isOfflineGame && tab.autoOfflineTriggered) {
            tab.isOfflineGame = false
            tab.autoOfflineTriggered = false
            val target = tab.lastOnlineUrl
            tab.lastOnlineUrl = ""
            if (target.isNotBlank()) {
                Toast.makeText(this, "Internet wapas aa gaya! Browser resume ho raha hai…", Toast.LENGTH_SHORT).show()
                loadInput(target)
            } else {
                showHomeForCurrentTab()
            }
        }
    }

    private fun launchOfflineGame(retryUrl: String, autoTriggered: Boolean = false) {
        val tab = currentTab() ?: return
        tab.isHome = false
        tab.isOfflineGame = true
        tab.autoOfflineTriggered = autoTriggered
        if (retryUrl.startsWith("http://") || retryUrl.startsWith("https://")) {
            tab.lastOnlineUrl = retryUrl
        }
        binding.homeDashboard.visibility = View.GONE
        tab.title = "Shersha Lion Runner"
        binding.etUrl.setText(if (retryUrl.isNotBlank()) retryUrl else "Shersha Offline Game")
        tab.webView.loadDataWithBaseURL("https://shersha.offline/", OfflineGame.buildHtml(retryUrl), "text/html", "UTF-8", null)
    }

    private fun grantAdBlockReward() {
        val now = System.currentTimeMillis()
        val nextCount = prefs.premiumAdCount + 1
        lastAutoAdShownMs = now
        if (nextCount >= 240) {
            prefs.premiumAdCount = 0
            prefs.adBlockUnlockUntilMs = now + 24L * 60L * 60L * 1000L
            prefs.shieldsEnabled = true
            prefs.hadActivePass = true
            Toast.makeText(this, "Premium Unlocked! 24 Hours ke liye AdBlocker ON!", Toast.LENGTH_LONG).show()
        } else {
            prefs.premiumAdCount = nextCount
            val base = maxOf(now, prefs.adBlockUnlockUntilMs)
            prefs.adBlockUnlockUntilMs = base + 5L * 60L * 1000L
            prefs.shieldsEnabled = true
            prefs.hadActivePass = true
            Toast.makeText(this, "AdBlocker ON (5 Min) • Premium: $nextCount/240 Ads", Toast.LENGTH_LONG).show()
        }
        refreshStatsUi()
        currentTab()?.let { if (!it.isHome) it.webView.reload() }
    }

    private fun syncAdBlockPassState(triggerExpiryAd: Boolean) {
        val now = System.currentTimeMillis()
        val until = prefs.adBlockUnlockUntilMs
        if (until > now) {
            if (!prefs.shieldsEnabled || !prefs.hadActivePass) {
                prefs.shieldsEnabled = true
                prefs.hadActivePass = true
                refreshStatsUi()
            }
        } else if (prefs.hadActivePass || prefs.shieldsEnabled || until > 0L) {
            val expiredNow = prefs.hadActivePass
            prefs.hadActivePass = false
            prefs.shieldsEnabled = false
            prefs.adBlockUnlockUntilMs = 0L
            refreshStatsUi()
            if (expiredNow && triggerExpiryAd && !isExpiryAdShowing) {
                Toast.makeText(this, "AdBlocker time khatam! Ads wapas chalu ho gaye.", Toast.LENGTH_LONG).show()
                showExpiryInterstitialAd()
            }
        }
    }

    private fun rotatedPool(items: List<String>, shift: Int): List<String> {
        val clean = items.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return emptyList()
        val off = ((shift % clean.size) + clean.size) % clean.size
        return clean.drop(off) + clean.take(off)
    }

    private fun loadAndShowAppOpenAdIfEligible() {
        if (appOpenShownThisSession) return
        if (prefs.shieldsEnabled && prefs.adBlockUnlockUntilMs > System.currentTimeMillis()) return
        val units = rotatedPool(
            listOf(getString(R.string.admob_app_open_id), getString(R.string.admob_app_open_id_2)),
            prefs.premiumAdCount
        )
        tryAppOpenUnits(units, 0)
    }

    private fun tryAppOpenUnits(units: List<String>, idx: Int) {
        if (idx >= units.size || appOpenShownThisSession) return
        AppOpenAd.load(this, units[idx], AdRequest.Builder().build(), object : AppOpenAd.AppOpenAdLoadCallback() {
            override fun onAdLoaded(ad: AppOpenAd) {
                if (appOpenShownThisSession || isFinishing || isDestroyed) return
                if (prefs.shieldsEnabled && prefs.adBlockUnlockUntilMs > System.currentTimeMillis()) return
                appOpenShownThisSession = true
                ad.show(this@MainActivity)
            }
            override fun onAdFailedToLoad(err: LoadAdError) {
                tryAppOpenUnits(units, idx + 1)
            }
        })
    }

    private fun setupHomeBannerAndNativeAds() {
        try {
            val adView = AdView(this).apply {
                adUnitId = getString(R.string.admob_banner_id)
                setAdSize(AdSize.BANNER)
            }
            bannerAdView = adView
            binding.adBannerContainer.removeAllViews()
            binding.adBannerContainer.addView(adView)
            adView.loadAd(AdRequest.Builder().build())
        } catch (_: Exception) {}

        val nativeUnits = rotatedPool(
            listOf(getString(R.string.admob_native_id), getString(R.string.admob_native_id_2)),
            prefs.premiumAdCount
        )
        tryNativeUnits(nativeUnits, 0)
    }

    private fun tryNativeUnits(units: List<String>, idx: Int) {
        if (idx >= units.size || isDestroyed) return
        try {
            val adLoader = AdLoader.Builder(this, units[idx])
                .forNativeAd { nativeAd ->
                    if (isDestroyed) {
                        nativeAd.destroy()
                        return@forNativeAd
                    }
                    activeNativeAd?.destroy()
                    activeNativeAd = nativeAd
                    val adView = LayoutInflater.from(this@MainActivity)
                        .inflate(R.layout.native_ad_card, binding.adNativeContainer, false) as NativeAdView
                    val headline = adView.findViewById<TextView>(R.id.ad_headline)
                    val body = adView.findViewById<TextView>(R.id.ad_body)
                    val cta = adView.findViewById<Button>(R.id.ad_call_to_action)
                    val icon = adView.findViewById<ImageView>(R.id.ad_app_icon)
                    val media = adView.findViewById<MediaView>(R.id.ad_media)

                    headline.text = nativeAd.headline ?: ""
                    body.text = nativeAd.body ?: ""
                    cta.text = nativeAd.callToAction ?: "Open"
                    if (nativeAd.icon != null) {
                        icon.setImageDrawable(nativeAd.icon?.drawable)
                        icon.visibility = View.VISIBLE
                    } else {
                        icon.visibility = View.GONE
                    }
                    adView.headlineView = headline
                    adView.bodyView = body
                    adView.callToActionView = cta
                    adView.iconView = icon
                    adView.mediaView = media
                    adView.setNativeAd(nativeAd)

                    binding.adNativeContainer.removeAllViews()
                    binding.adNativeContainer.addView(adView)
                    refreshHomeAdContainersVisibility()
                }
                .withAdListener(object : AdListener() {
                    override fun onAdFailedToLoad(err: LoadAdError) {
                        tryNativeUnits(units, idx + 1)
                    }
                })
                .build()
            adLoader.loadAd(AdRequest.Builder().build())
        } catch (_: Exception) {}
    }

    private fun refreshHomeAdContainersVisibility() {
        val passActive = prefs.shieldsEnabled && prefs.adBlockUnlockUntilMs > System.currentTimeMillis()
        binding.adBannerContainer.visibility = if (!passActive && binding.adBannerContainer.childCount > 0) View.VISIBLE else View.GONE
        binding.adNativeContainer.visibility = if (!passActive && binding.adNativeContainer.childCount > 0) View.VISIBLE else View.GONE
    }

    private fun showAutoMinuteInterstitialAd() {
        if (isExpiryAdShowing || !isActivityForeground) return
        isExpiryAdShowing = true
        val interUnits = rotatedPool(
            listOf(
                prefs.admobInterstitialId.ifBlank { getString(R.string.admob_interstitial_id) },
                getString(R.string.admob_interstitial_id_2),
                getString(R.string.admob_interstitial_id_3)
            ),
            (System.currentTimeMillis() / 60_000L).toInt()
        )
        tryInterstitialUnits(interUnits, 0, grantRewardOnDismiss = false, isExpiry = true, reloadOnDismiss = false)
    }

    private fun showExpiryInterstitialAd() {
        if (isExpiryAdShowing) return
        isExpiryAdShowing = true
        lastAutoAdShownMs = System.currentTimeMillis()
        val interUnits = rotatedPool(
            listOf(
                prefs.admobInterstitialId.ifBlank { getString(R.string.admob_interstitial_id) },
                getString(R.string.admob_interstitial_id_2),
                getString(R.string.admob_interstitial_id_3)
            ),
            prefs.premiumAdCount
        )
        tryInterstitialUnits(interUnits, 0, grantRewardOnDismiss = false, isExpiry = true, reloadOnDismiss = true)
    }

    private fun showOnDemandGoogleAd() {
        Toast.makeText(this, "Loading Google Ad…", Toast.LENGTH_SHORT).show()
        val shift = prefs.premiumAdCount
        val rewardedUnits = rotatedPool(
            listOf(
                prefs.admobRewardedId.ifBlank { getString(R.string.admob_rewarded_id) },
                getString(R.string.admob_rewarded_id_2),
                getString(R.string.admob_rewarded_id_3)
            ),
            shift
        )
        val rewInterUnits = rotatedPool(
            listOf(
                getString(R.string.admob_rewarded_interstitial_id),
                getString(R.string.admob_rewarded_interstitial_id_2)
            ),
            shift
        )
        val interUnits = rotatedPool(
            listOf(
                prefs.admobInterstitialId.ifBlank { getString(R.string.admob_interstitial_id) },
                getString(R.string.admob_interstitial_id_2),
                getString(R.string.admob_interstitial_id_3)
            ),
            shift
        )
        tryRewardedUnits(rewardedUnits, 0) {
            tryRewardedInterstitialUnits(rewInterUnits, 0) {
                tryInterstitialUnits(interUnits, 0, grantRewardOnDismiss = true, isExpiry = false, reloadOnDismiss = false)
            }
        }
    }

    private fun tryRewardedUnits(units: List<String>, idx: Int, onExhausted: () -> Unit) {
        if (idx >= units.size) {
            onExhausted()
            return
        }
        RewardedAd.load(this, units[idx], AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedAd) {
                var rewarded = false
                ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdFailedToShowFullScreenContent(err: AdError) {
                        Toast.makeText(this@MainActivity, "Ad error: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                    override fun onAdDismissedFullScreenContent() {
                        if (rewarded) refreshStatsUi()
                    }
                }
                ad.show(this@MainActivity) {
                    rewarded = true
                    grantAdBlockReward()
                }
            }
            override fun onAdFailedToLoad(err: LoadAdError) {
                tryRewardedUnits(units, idx + 1, onExhausted)
            }
        })
    }

    private fun tryRewardedInterstitialUnits(units: List<String>, idx: Int, onExhausted: () -> Unit) {
        if (idx >= units.size) {
            onExhausted()
            return
        }
        RewardedInterstitialAd.load(this, units[idx], AdRequest.Builder().build(), object : RewardedInterstitialAdLoadCallback() {
            override fun onAdLoaded(riAd: RewardedInterstitialAd) {
                var rewarded = false
                riAd.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdDismissedFullScreenContent() {
                        if (rewarded) refreshStatsUi()
                    }
                }
                riAd.show(this@MainActivity) {
                    rewarded = true
                    grantAdBlockReward()
                }
            }
            override fun onAdFailedToLoad(err: LoadAdError) {
                tryRewardedInterstitialUnits(units, idx + 1, onExhausted)
            }
        })
    }

    private fun tryInterstitialUnits(
        units: List<String>,
        idx: Int,
        grantRewardOnDismiss: Boolean,
        isExpiry: Boolean,
        reloadOnDismiss: Boolean
    ) {
        if (idx >= units.size) {
            if (isExpiry) isExpiryAdShowing = false
            else Toast.makeText(this, "Ad abhi ready nahi hai, thodi der baad try karein", Toast.LENGTH_SHORT).show()
            return
        }
        InterstitialAd.load(this, units[idx], AdRequest.Builder().build(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(iAd: InterstitialAd) {
                iAd.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdDismissedFullScreenContent() {
                        lastAutoAdShownMs = System.currentTimeMillis()
                        if (isExpiry) {
                            isExpiryAdShowing = false
                            if (reloadOnDismiss) currentTab()?.let { if (!it.isHome) it.webView.reload() }
                        } else if (grantRewardOnDismiss) {
                            grantAdBlockReward()
                        }
                    }
                    override fun onAdFailedToShowFullScreenContent(err: AdError) {
                        if (isExpiry) isExpiryAdShowing = false
                    }
                }
                iAd.show(this@MainActivity)
            }
            override fun onAdFailedToLoad(err: LoadAdError) {
                tryInterstitialUnits(units, idx + 1, grantRewardOnDismiss, isExpiry, reloadOnDismiss)
            }
        })
    }

    private fun formatCountdown(remMs: Long): String {
        val totalSec = (remMs / 1000L).coerceAtLeast(0L)
        val days = totalSec / 86400L
        val hours = (totalSec % 86400L) / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return String.format(java.util.Locale.US, "%dd %02dh %02dm %02ds", days, hours, mins, secs)
    }

    private fun showCouponRedeemDialog() {
        val oneYearMs = 365L * 24L * 60L * 60L * 1000L
        val now = System.currentTimeMillis()
        if (prefs.adBlockUnlockUntilMs > now + oneYearMs) {
            prefs.adBlockUnlockUntilMs = now + oneYearMs
        }
        val isAlreadyActive = prefs.couponRedeemed.isNotBlank() && prefs.adBlockUnlockUntilMs > now
        val dp = resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).toInt()

        if (isAlreadyActive) {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpPx(20), dpPx(18), dpPx(20), dpPx(12))
                setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bg_primary))
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpPx(16), dpPx(16), dpPx(16), dpPx(16))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#141B2D"))
                    cornerRadius = 16f * dp
                    setStroke(dpPx(1), Color.parseColor("#22C55E"))
                }
            }
            val badge = TextView(this).apply {
                text = "✓  VIP COUPON ALREADY REDEEMED"
                setTextColor(Color.parseColor("#22C55E"))
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            val tvName = TextView(this).apply {
                text = prefs.couponRedeemed
                setTextColor(Color.WHITE)
                textSize = 17f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, dpPx(6), 0, dpPx(4))
            }
            val tvCountdown = TextView(this).apply {
                setTextColor(Color.parseColor("#F59E0B"))
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, dpPx(6), 0, dpPx(4))
            }
            val expFmt = java.text.SimpleDateFormat("dd MMM yyyy, hh:mm a", java.util.Locale.getDefault())
                .format(java.util.Date(prefs.adBlockUnlockUntilMs))
            val tvExpiry = TextView(this).apply {
                text = "Valid Until: $expFmt\nMax Validity: 1 Year (365 Days) • All Ads Blocked"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                setPadding(0, dpPx(4), 0, 0)
            }
            card.addView(badge)
            card.addView(tvName)
            card.addView(tvCountdown)
            card.addView(tvExpiry)
            wrap.addView(card)

            val tickHandler = Handler(Looper.getMainLooper())
            val ticker = object : Runnable {
                override fun run() {
                    val rem = (prefs.adBlockUnlockUntilMs - System.currentTimeMillis()).coerceIn(0L, oneYearMs)
                    tvCountdown.text = "⏳ Time Remaining: ${formatCountdown(rem)}"
                    if (rem > 0L) tickHandler.postDelayed(this, 1000L)
                }
            }
            ticker.run()

            val dlg = AlertDialog.Builder(this)
                .setTitle("1 Year VIP Pass Active")
                .setView(wrap)
                .setPositiveButton("OK", null)
                .create()
            dlg.setOnDismissListener { tickHandler.removeCallbacks(ticker) }
            dlg.show()
            return
        }

        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(20), dpPx(16), dpPx(20), dpPx(8))
        }
        val tvNote = TextView(this).apply {
            text = "Coupon Code daalein — verify hone par strictly 1 Year (365 Days) ke liye sabhi Ads block ho jayenge."
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            textSize = 12f
            setPadding(0, 0, 0, dpPx(12))
        }
        val etCoupon = EditText(this).apply {
            hint = "Enter Coupon Code"
        }
        wrap.addView(tvNote)
        wrap.addView(etCoupon)

        AlertDialog.Builder(this)
            .setTitle("Redeem Coupon Code")
            .setView(wrap)
            .setPositiveButton("Verify & Activate") { _, _ ->
                val code = etCoupon.text.toString().trim()
                if (code.equals("Taufique Shersha 2027", ignoreCase = true)) {
                    val actNow = System.currentTimeMillis()
                    prefs.couponRedeemed = "Taufique Shersha 2027"
                    prefs.adBlockUnlockUntilMs = actNow + oneYearMs
                    prefs.shieldsEnabled = true
                    prefs.hadActivePass = true
                    lastAutoAdShownMs = actNow
                    refreshStatsUi()
                    currentTab()?.let { if (!it.isHome) it.webView.reload() }
                    Toast.makeText(this, "Coupon Verified! 1 Year (365 Days) VIP Pass Activated!", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Invalid Coupon Code!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAdMobSettingsDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 28, 48, 12)
        }
        val tvNote = TextView(this).apply {
            text = "Apna AdMob Rewarded aur Interstitial Ad Unit ID yahan daalein (khali chhodne par test ad chalega). App ID ke liye strings.xml update karein."
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            textSize = 12f
            setPadding(0, 0, 0, 16)
        }
        val etRew = EditText(this).apply {
            hint = "Rewarded Ad Unit ID (ca-app-pub-...)"
            setText(prefs.admobRewardedId)
        }
        val etInt = EditText(this).apply {
            hint = "Interstitial Ad Unit ID (ca-app-pub-...)"
            setText(prefs.admobInterstitialId)
        }
        wrap.addView(tvNote)
        wrap.addView(etRew)
        wrap.addView(etInt)

        AlertDialog.Builder(this)
            .setTitle("AdMob Earning IDs")
            .setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                prefs.admobRewardedId = etRew.text.toString()
                prefs.admobInterstitialId = etInt.text.toString()
                Toast.makeText(this, "AdMob IDs saved!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showHomeForCurrentTab() {
        val tab = currentTab() ?: return
        tab.isHome = true
        tab.geckoView?.visibility = View.GONE
        tab.geckoSession?.setActive(false)
        tab.webView.visibility = View.VISIBLE
        tab.isOfflineGame = false
        tab.autoOfflineTriggered = false
        tab.isMediaPlaying = false
        binding.homeDashboard.visibility = View.VISIBLE
        binding.etUrl.setText("")
        val desktopTagH = if (prefs.desktopMode) " • PC Mode" else ""
        val engineTagH = if (prefs.geckoEngineDefault) " • Firefox Gecko" else ""
        binding.tvModeBadge.text = "${if (tab.isPrivate) "Private" else "Standard"}$desktopTagH$engineTagH • Shields ${if (prefs.shieldsEnabled) "ON" else "OFF"}"
        updateFloatingCaptchaVisibility(tab)
        updateVideoButtonUi()
        refreshStatsUi()
        persistSession()
    }

    private fun loadInput(raw: String) {
        val tab = currentTab() ?: return
        if (raw.isBlank()) return
        hideKeyboard()
        if (raw.startsWith("content://") || raw.startsWith("file://")) {
            openLocalMediaUri(Uri.parse(raw))
            return
        }

        var url = if (raw.contains(".") && !raw.contains(" ")) {
            if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        } else {
            prefs.getSearchUrl(raw)
        }

        if (prefs.httpsOnly && url.startsWith("http://") && !url.contains(".gov.in", true) && !url.contains(".nic.in", true)) {
            url = url.replaceFirst("http://", "https://")
            prefs.totalHttpsUpgrades++
        }

        if (prefs.desktopMode && url.contains("://m.")) {
            url = url.replace("://m.", "://www.")
        }

        tab.isOfflineGame = false
        tab.autoOfflineTriggered = false

        if (!isNetworkConnected()) {
            launchOfflineGame(url, autoTriggered = true)
            return
        }

        if (!isEciPortal(url) && (url.contains("smartpds.nic.in", true) || prefs.geckoEngineDefault || tab.isGeckoMode)) {
            loadIntoGeckoTab(tab, url, makeVisible = true)
            return
        }

        if (prefs.vpnProxyMode && url.startsWith("http")) {
            openViaVpnProxy(tab, url)
            return
        }

        tab.isHome = false
        tab.isGeckoMode = false
        tab.url = url
        tab.geckoView?.visibility = View.GONE
        tab.webView.visibility = View.VISIBLE
        tab.webView.bringToFront()
        binding.homeDashboard.visibility = View.GONE
        binding.etUrl.setText(url)
        updateHttpsIcon(url)
        val desktopTag2 = if (isAutoDesktopSite(url) || prefs.desktopMode) " • PC Mode" else ""
        binding.tvModeBadge.text = "${if (tab.isPrivate) "Private" else "Standard"}$desktopTag2 • Shields ${if (prefs.shieldsEnabled) "ON" else "OFF"}"
        updateFloatingCaptchaVisibility(tab)
        val eciSite = isEciPortal(url)
        val useDesktop = !eciSite && (isAutoDesktopSite(url) || prefs.desktopMode)
        tab.webView.settings.userAgentString = if (useDesktop) desktopUa else mobileUa
        if (eciSite && !tab.isVault) {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(tab.webView, true)
            tab.webView.settings.cacheMode = WebSettings.LOAD_DEFAULT
        }
        tab.webView.settings.useWideViewPort = true
        tab.webView.settings.loadWithOverviewMode = true
        tab.webView.settings.textZoom = 100
        tab.webView.setInitialScale(0)
        val isGovLoad = url.contains(".gov.in", true) || url.contains(".nic.in", true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(
                tab.webView.settings,
                if (isGovLoad) false else prefs.forceDarkPages
            )
        }
        tab.webView.setBackgroundColor(if (isGovLoad) Color.WHITE else Color.TRANSPARENT)
        if (isGovLoad) {
            tab.webView.loadUrl(url)
        } else {
            tab.webView.loadUrl(url, mapOf("DNT" to "1"))
        }
    }

    private fun updateHttpsIcon(url: String) {
        val isSecure = url.startsWith("https://") || url.isBlank()
        val color = if (isSecure) R.color.shield_green else R.color.danger_red
        binding.ivHttpsStatus.setColorFilter(ContextCompat.getColor(this, color))
    }

    private fun refreshStatsUi() {
        val ads = prefs.totalAdsBlocked
        val https = prefs.totalHttpsUpgrades
        val savedMb = String.format("%.1f MB", ads * 0.08)
        binding.tvStatAds.text = ads.toString()
        binding.tvStatHttps.text = https.toString()
        binding.tvStatData.text = savedMb
        val shieldTint = if (prefs.shieldsEnabled) R.color.accent_orange else R.color.text_secondary
        binding.btnShields.setColorFilter(ContextCompat.getColor(this, shieldTint))
        val vpnTint = if (prefs.vpnProxyMode) R.color.shield_green else R.color.text_secondary
        binding.btnVpnToggle.setColorFilter(ContextCompat.getColor(this, vpnTint))
        val now = System.currentTimeMillis()
        val until = prefs.adBlockUnlockUntilMs
        binding.btnWatchGoogleAd.text = if (until > now && prefs.shieldsEnabled) {
            val remMin = ((until - now) / 60000L).coerceAtLeast(1L)
            if (remMin >= 60L * 24L) {
                val days = (remMin / (60L * 24L)).coerceAtLeast(1L)
                "AdBlock ON (${days.coerceAtMost(365L)}d ${(remMin / 60L) % 24L}h) • 1 Year VIP Pass Active"
            } else if (remMin >= 60L) {
                "AdBlock ON (${remMin / 60L}h ${remMin % 60L}m) • Premium ${prefs.premiumAdCount}/240"
            } else {
                "AdBlock ON (${remMin}m) • Watch Ad (${prefs.premiumAdCount}/240)"
            }
        } else {
            "Watch Ad • 5m AdBlock | 240 Ads = 24h (${prefs.premiumAdCount}/240)"
        }
        refreshHomeAdContainersVisibility()
    }

    private fun showShieldsBottomSheet() {
        val tab = currentTab()
        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_shields, null)
        dialog.setContentView(view)

        view.findViewById<TextView>(R.id.tvShieldBlockedSub).text =
            "${tab?.blockedCount ?: 0} ads & trackers blocked on this tab"

        val swAd = view.findViewById<SwitchMaterial>(R.id.swAdBlock)
        val swHttps = view.findViewById<SwitchMaterial>(R.id.swHttpsOnly)
        val sw3p = view.findViewById<SwitchMaterial>(R.id.swBlock3p)
        val swDark = view.findViewById<SwitchMaterial>(R.id.swForceDark)
        val swExit = view.findViewById<SwitchMaterial>(R.id.swClearExit)

        swAd.isChecked = prefs.shieldsEnabled
        swHttps.isChecked = prefs.httpsOnly
        sw3p.isChecked = prefs.blockThirdPartyCookies
        swDark.isChecked = prefs.forceDarkPages
        swExit.isChecked = prefs.clearOnExit

        swAd.setOnCheckedChangeListener { _, checked ->
            if (checked && prefs.adBlockUnlockUntilMs <= System.currentTimeMillis()) {
                swAd.isChecked = false
                prefs.shieldsEnabled = false
                refreshStatsUi()
                Toast.makeText(this, "AdBlocker ON karne ke liye 1 Rewarded Ad dekhen (5 Min)", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                showOnDemandGoogleAd()
                return@setOnCheckedChangeListener
            }
            prefs.shieldsEnabled = checked
            refreshStatsUi()
            tab?.let { if (!it.isHome) it.webView.reload() }
        }
        swHttps.setOnCheckedChangeListener { _, checked -> prefs.httpsOnly = checked }
        sw3p.setOnCheckedChangeListener { _, checked -> prefs.blockThirdPartyCookies = checked }
        swDark.setOnCheckedChangeListener { _, checked ->
            prefs.forceDarkPages = checked
            tab?.let { if (!it.isHome) it.webView.reload() }
        }
        swExit.setOnCheckedChangeListener { _, checked -> prefs.clearOnExit = checked }

        if (view is ViewGroup) {
            val targetParent = (view.getChildAt(0) as? LinearLayout) ?: view
            val fwBtn = Button(this).apply {
                text = if (ShershaFirewall.isEnabled(this@MainActivity)) "Open Shersha Firewall (ACTIVE)" else "Open Shersha Firewall (PAUSED)"
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#059669"))
                    cornerRadius = 28f
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(32, 18, 32, 24)
                }
                setOnClickListener {
                    dialog.dismiss()
                    ShershaFirewall.showFirewallDashboard(this@MainActivity)
                }
            }
            targetParent.addView(fwBtn)
            val formBtn = Button(this).apply {
                text = "Form Tools (Highlight / Draft / Compress)"
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#B45309"))
                    cornerRadius = 28f
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(32, 0, 32, 24)
                }
                setOnClickListener {
                    dialog.dismiss()
                    ShershaFormTools.showDashboard(this@MainActivity, currentTab(), pendingCompressTargetKb) { kb ->
                        pendingCompressTargetKb = kb
                        formCompressPickerLauncher.launch(arrayOf("image/*", "application/pdf"))
                    }
                }
            }
            targetParent.addView(formBtn)
            val idmBtn = Button(this).apply {
                text = "1DM Manager (+URL / Grabber / Queue)"
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#FF5500"))
                    cornerRadius = 28f
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(32, 0, 32, 24)
                }
                setOnClickListener {
                    dialog.dismiss()
                    Shersha1DMManager.showDashboard(
                        activity = this@MainActivity,
                        prefs = prefs,
                        tab = currentTab(),
                        userAgent = if (prefs.desktopMode) desktopUa else mobileUa,
                        onStartDownload = { u, f, m, ref -> startRealDownload(u, f, m, null, ref, null) },
                        onRefreshExpiredLink = { pageUrl -> loadInput(pageUrl) }
                    )
                }
            }
            targetParent.addView(idmBtn)
            val powerBtn = Button(this).apply {
                text = "⚡ Power Suite (Passwords / Translate / DNS / Backup)"
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#7C3AED"))
                    cornerRadius = 28f
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(32, 0, 32, 24)
                }
                setOnClickListener {
                    dialog.dismiss()
                    ShershaPowerSuite.showDashboard(
                        activity = this@MainActivity,
                        currentUrl = currentTab()?.url ?: "",
                        onLoadUrl = { u -> loadInput(u) },
                        onEvalJs = { js -> currentTab()?.webView?.evaluateJavascript(js, null) },
                        onEcoMode = { openEcoModeDialog() },
                        onSwitchPersona = { openPersonaDialog() }
                    )
                }
            }
            val aiMenuBtn = Button(this).apply {
                text = "✨ Shersha AI Copilot (Summarize • Ask • Draft)"
                isAllCaps = false
                setTextColor(Color.parseColor("#030712"))
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor(AmbitionTheme.getCurrent(this@MainActivity).accent))
                    cornerRadius = 28f
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(32, 0, 32, 16)
                }
                setOnClickListener {
                    dialog.dismiss()
                    val tab = currentTab()
                    ShershaAiAssistant.show(
                        activity = this@MainActivity,
                        webView = tab?.webView,
                        currentUrl = tab?.webView?.url ?: tab?.url ?: "",
                        onLoadUrl = { u -> loadInput(u) },
                        onRequestFilePick = { aiFilePickerLauncher.launch(arrayOf("*/*")) },
                        onRequestVoiceInput = { launchAiVoiceInput() },
                        onSmartGroupTabs = { openSmartTabOrganizer() },
                        onCollectTabsSummary = {
                            tabs.filter { (VaultBrowserManager.isUnlocked || !it.isVault) && !it.isHome }
                                .take(10)
                                .mapIndexed { i, t -> "${i + 1}. ${t.title.ifBlank { "Untitled" }} — ${t.url}" }
                                .joinToString("\n")
                        },
                        onBrowserCommand = { cmd -> handleVoiceBrowserCommand(cmd) },
                        onEcoMode = { openEcoModeDialog() },
                        onSwitchPersona = { openPersonaDialog() }
                    )
                }
            }
            targetParent.addView(aiMenuBtn)
            targetParent.addView(powerBtn)
        }

        dialog.show()
    }

    private fun showTabsBottomSheet() {
        val dialog = BottomSheetDialog(this)
        val sheetView = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_tabs, null)
        dialog.setContentView(sheetView)

        val tvTitle = sheetView.findViewById<TextView>(R.id.tvSheetTitle)
        val container = sheetView.findViewById<LinearLayout>(R.id.tabsListContainer)
        val btnCloseAll = sheetView.findViewById<Button>(R.id.btnCloseAllTabs)
        val btnAddPrivate = sheetView.findViewById<Button>(R.id.btnAddPrivateTab)
        val btnAddNormal = sheetView.findViewById<Button>(R.id.btnAddNormalTab)
        val btnAddVault = sheetView.findViewById<Button>(R.id.btnAddVaultTab)

        val vaultTabsCount = tabs.count { it.isVault }
        val visibleCount = if (VaultBrowserManager.isUnlocked) tabs.size else tabs.count { !it.isVault } + if (vaultTabsCount > 0) 1 else 0
        tvTitle.text = "Open Tabs ($visibleCount)"
        if (visibleCount >= 2) {
            val dpOrg = resources.displayMetrics.density
            val orgAccent = AmbitionTheme.getCurrent(this).accent
            val orgPill = TextView(this).apply {
                text = "🗂  Smart Group Tabs (AI) — Auto-Sort by Category"
                textSize = 12.5f
                gravity = android.view.Gravity.CENTER
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor("#030712"))
                background = AmbitionTheme.makeGlassCard(orgAccent, orgAccent, 14 * dpOrg, 1)
                setPadding((12 * dpOrg).toInt(), (9 * dpOrg).toInt(), (12 * dpOrg).toInt(), (9 * dpOrg).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * dpOrg).toInt() }
                setOnClickListener {
                    dialog.dismiss()
                    openSmartTabOrganizer()
                }
            }
            container.addView(orgPill)
        }

        if (vaultTabsCount > 0 && !VaultBrowserManager.isUnlocked) {
            val lockedCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_tab_card)
                val dp = resources.displayMetrics.density
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
                addView(TextView(this@MainActivity).apply {
                    text = "🔒  Locked Vault ($vaultTabsCount hidden tab${if (vaultTabsCount > 1) "s" else ""}) — Tap to Unlock"
                    textSize = 13.5f
                    setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#FBBF24"))
                })
                setOnClickListener {
                    dialog.dismiss()
                    VaultBrowserManager.requireUnlocked(this@MainActivity) {
                        showTabsBottomSheet()
                    }
                }
            }
            container.addView(lockedCard)
        } else if (VaultBrowserManager.isUnlocked) {
            val dp = resources.displayMetrics.density
            val vaultBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, (10 * dp).toInt())
            }
            fun mkMiniBtn(label: String, colorHex: String, onTap: () -> Unit): TextView {
                return TextView(this).apply {
                    text = label
                    textSize = 11f
                    setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor(colorHex))
                    background = AmbitionTheme.makePill(colorHex, "#181E36", 20f * dp)
                    setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = (6 * dp).toInt() }
                    setOnClickListener { onTap() }
                }
            }
            vaultBar.addView(mkMiniBtn("📜 History", "#FBBF24") {
                dialog.dismiss()
                VaultBrowserManager.showVaultHistoryDialog(this@MainActivity) { url ->
                    val existing = tabs.indexOfFirst { it.isVault }
                    if (existing >= 0) {
                        switchToTab(existing)
                        loadInput(url)
                    } else {
                        createNewTab(isPrivate = true, initialUrl = url, isVault = true)
                    }
                }
            })
            vaultBar.addView(mkMiniBtn("🔑 PIN", "#38BDF8") {
                dialog.dismiss()
                VaultBrowserManager.showSetPinDialog(this@MainActivity, isChange = true)
            })
            vaultBar.addView(mkMiniBtn("🔒 Lock", "#F87171") {
                VaultBrowserManager.lock()
                val cur = currentTab()
                if (cur?.isVault == true) {
                    val safeIdx = tabs.indexOfFirst { !it.isVault }
                    if (safeIdx >= 0) switchToTab(safeIdx)
                    else createNewTab(isPrivate = true)
                }
                dialog.dismiss()
                Toast.makeText(this, "Vault Locked!", Toast.LENGTH_SHORT).show()
            })
            container.addView(vaultBar)
        }

        tabs.forEachIndexed { idx, tab ->
            if (tab.isVault && !VaultBrowserManager.isUnlocked) return@forEachIndexed
            val card = LayoutInflater.from(this).inflate(R.layout.item_tab_card, container, false)
            val root = card.findViewById<LinearLayout>(R.id.tabCardRoot)
            val badge = card.findViewById<ImageView>(R.id.ivTabBadge)
            val titleTv = card.findViewById<TextView>(R.id.tvTabTitle)
            val urlTv = card.findViewById<TextView>(R.id.tvTabUrl)
            val closeBtn = card.findViewById<ImageButton>(R.id.btnCloseThisTab)

            root.setBackgroundResource(
                if (idx == currentTabIndex) R.drawable.bg_tab_card_active else R.drawable.bg_tab_card
            )
            badge.setColorFilter(
                if (tab.isVault) Color.parseColor("#F59E0B")
                else ContextCompat.getColor(
                    this,
                    if (tab.isPrivate) R.color.accent_purple else R.color.accent_orange
                )
            )
            titleTv.text = (when {
                tab.isVault -> "🔒 [Vault] "
                tab.isPrivate -> "[Private] "
                else -> ""
            }) + tab.title
            urlTv.text = if (tab.isHome || tab.url.isBlank()) "shersha://home" else tab.url

            root.setOnClickListener {
                switchToTab(idx)
                dialog.dismiss()
            }

            closeBtn.setOnClickListener {
                if (tabs.size > 1) {
                    val removed = tabs.removeAt(idx)
                    deleteTabStateFile(removed.id)
                    removed.geckoView?.let { gv ->
                        try { gv.releaseSession() } catch (_: Exception) {}
                        binding.webViewContainer.removeView(gv)
                    }
                    try { removed.geckoSession?.close() } catch (_: Exception) {}
                    binding.webViewContainer.removeView(removed.webView)
                    removed.webView.destroy()
                    if (currentTabIndex >= tabs.size) currentTabIndex = tabs.size - 1
                    switchToTab(currentTabIndex)
                    persistSession()
                } else {
                    showHomeForCurrentTab()
                }
                dialog.dismiss()
            }

            container.addView(card)
        }

        btnCloseAll.setOnClickListener {
            while (tabs.size > 1) {
                val rem = tabs.removeAt(tabs.size - 1)
                deleteTabStateFile(rem.id)
                rem.geckoView?.let { gv ->
                    try { gv.releaseSession() } catch (_: Exception) {}
                    binding.webViewContainer.removeView(gv)
                }
                try { rem.geckoSession?.close() } catch (_: Exception) {}
                binding.webViewContainer.removeView(rem.webView)
                rem.webView.destroy()
            }
            showHomeForCurrentTab()
            dialog.dismiss()
        }

        btnAddPrivate.setOnClickListener {
            createNewTab(isPrivate = true)
            dialog.dismiss()
        }

        btnAddNormal.setOnClickListener {
            createNewTab(isPrivate = false)
            dialog.dismiss()
        }

        btnAddVault.setOnClickListener {
            dialog.dismiss()
            VaultBrowserManager.requireUnlocked(this@MainActivity) {
                createNewTab(isPrivate = true, isVault = true)
            }
        }

        dialog.show()
    }

    private fun showMainMenuBottomSheet() {
        val tab = currentTab()
        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_menu, null)
        dialog.setContentView(view)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                val beh = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                beh.skipCollapsed = true
                beh.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            }
        }

        view.findViewById<View>(R.id.menuQuickBookmark).setOnClickListener {
            dialog.dismiss()
            if (tab != null && !tab.isHome && tab.url.isNotBlank()) {
                prefs.addBookmark(tab.title, tab.url)
                Toast.makeText(this, "Bookmarked!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Open a webpage first", Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<View>(R.id.menuQuickDownloads).setOnClickListener {
            dialog.dismiss()
            showDownloadsBottomSheet()
        }
        view.findViewById<View>(R.id.menuQuickReader).setOnClickListener {
            dialog.dismiss()
            if (tab != null && !tab.isHome) {
                tab.webView.evaluateJavascript(VideoDetector.READER_MODE_JS, null)
            } else {
                Toast.makeText(this, "Open an article or webpage first", Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<View>(R.id.menuQuickPrint).setOnClickListener {
            dialog.dismiss()
            if (tab != null && !tab.isHome) {
                val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
                val jobName = tab.title.ifBlank { "Shersha_Page" }
                if (tab.isGeckoMode && tab.geckoSession != null) {
                    Toast.makeText(this, "Generating PDF...", Toast.LENGTH_SHORT).show()
                    tab.geckoSession?.saveAsPdf()?.then(
                        GeckoResult.OnValueListener<java.io.InputStream, Void> { pdfStream ->
                            try {
                                val pdfFile = File(cacheDir, "shersha_print_${System.currentTimeMillis()}.pdf")
                                pdfStream?.use { input ->
                                    pdfFile.outputStream().use { out -> input.copyTo(out) }
                                }
                                runOnUiThread {
                                    if (!isFinishing && !isDestroyed && pdfFile.exists() && pdfFile.length() > 0L) {
                                        val safeName = jobName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                        val pdfAdapter = object : android.print.PrintDocumentAdapter() {
                                            override fun onLayout(
                                                oldAttributes: PrintAttributes?,
                                                newAttributes: PrintAttributes,
                                                cancellationSignal: android.os.CancellationSignal?,
                                                callback: LayoutResultCallback,
                                                extras: Bundle?
                                            ) {
                                                if (cancellationSignal?.isCanceled == true) {
                                                    callback.onLayoutCancelled()
                                                    return
                                                }
                                                val info = android.print.PrintDocumentInfo.Builder("$safeName.pdf")
                                                    .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                                                    .build()
                                                callback.onLayoutFinished(info, true)
                                            }
                                            override fun onWrite(
                                                pages: Array<out android.print.PageRange>?,
                                                destination: android.os.ParcelFileDescriptor,
                                                cancellationSignal: android.os.CancellationSignal?,
                                                callback: WriteResultCallback
                                            ) {
                                                try {
                                                    pdfFile.inputStream().use { input ->
                                                        java.io.FileOutputStream(destination.fileDescriptor).use { output ->
                                                            input.copyTo(output)
                                                        }
                                                    }
                                                    callback.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
                                                } catch (e: Exception) {
                                                    callback.onWriteFailed(e.message)
                                                }
                                            }
                                        }
                                        pm.print(jobName, pdfAdapter, PrintAttributes.Builder().build())
                                    } else {
                                        Toast.makeText(this, "Could not generate PDF", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            } catch (e: Exception) {
                                runOnUiThread {
                                    Toast.makeText(this, "Print failed: ${e.message}", Toast.LENGTH_SHORT).show()
                                }
                            }
                            null
                        },
                        GeckoResult.OnExceptionListener<Void> { err ->
                            runOnUiThread {
                                Toast.makeText(this, "Print failed: ${err?.message ?: "error"}", Toast.LENGTH_SHORT).show()
                            }
                            null
                        }
                    )
                } else {
                    val adapter = tab.webView.createPrintDocumentAdapter(jobName)
                    pm.print(jobName, adapter, PrintAttributes.Builder().build())
                }
            } else {
                Toast.makeText(this, "Open a webpage first to print/save PDF", Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<View>(R.id.menuQuickShare).setOnClickListener {
            dialog.dismiss()
            if (tab != null && !tab.isHome && tab.url.isNotBlank()) {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, tab.title)
                    putExtra(Intent.EXTRA_TEXT, tab.url)
                }
                startActivity(Intent.createChooser(share, "Share Page"))
            }
        }

        val swVpn = view.findViewById<SwitchMaterial>(R.id.swVpnMode)
        val swDesktop = view.findViewById<SwitchMaterial>(R.id.swDesktopMode)
        val swBg = view.findViewById<SwitchMaterial>(R.id.swBgPlay)
        swVpn.isChecked = prefs.vpnProxyMode
        swDesktop.isChecked = prefs.desktopMode
        swBg.isChecked = prefs.backgroundPlayEnabled

        swVpn.setOnCheckedChangeListener { _, checked ->
            prefs.vpnProxyMode = checked
            refreshStatsUi()
            if (checked && tab != null && !tab.isHome && tab.url.startsWith("http")) {
                openViaVpnProxy(tab, tab.url)
            }
            dialog.dismiss()
        }

        swDesktop.setOnCheckedChangeListener { _, checked ->
            prefs.desktopMode = checked
            tabs.forEach { t -> applyWebViewModeSettings(t.webView, t.isPrivate) }
            if (tab != null && !tab.isHome && tab.isGeckoMode) {
                tab.geckoSession?.settings?.userAgentMode = if (checked) {
                    GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                }
                tab.geckoSession?.settings?.viewportMode = if (checked) {
                    GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                }
                tab.geckoSession?.reload()
            } else if (tab != null && !tab.isHome) {
                var u = tab.url
                if (prefs.desktopMode && u.contains("://m.")) {
                    u = u.replace("://m.", "://www.")
                    tab.webView.loadUrl(u, mapOf("DNT" to "1"))
                } else if (!prefs.desktopMode && u.contains("://www.youtube.com")) {
                    u = u.replace("://www.", "://m.")
                    tab.webView.loadUrl(u, mapOf("DNT" to "1"))
                } else {
                    tab.webView.reload()
                }
            }
            dialog.dismiss()
        }

        swBg.setOnCheckedChangeListener { _, checked ->
            prefs.backgroundPlayEnabled = checked
            if (!checked) BackgroundPlayService.stop(this)
            Toast.makeText(this, "Background Audio: ${if (checked) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
        }

        view.findViewById<View>(R.id.menuRowShortcut).setOnClickListener {
            dialog.dismiss()
            createHomeShortcut()
        }
        view.findViewById<View>(R.id.menuRowVideoDl).setOnClickListener {
            dialog.dismiss()
            showVideoDownloadDialog()
        }
        view.findViewById<View>(R.id.menuQuickFind).setOnClickListener {
            dialog.dismiss()
            showFindInPageDialog()
        }
        view.findViewById<View>(R.id.menuRowOpenFile).setOnClickListener {
            dialog.dismiss()
            localFileOpenLauncher.launch(arrayOf("application/pdf", "image/*", "video/*"))
        }
        view.findViewById<View>(R.id.menuRowWatchAd).setOnClickListener {
            dialog.dismiss()
            showOnDemandGoogleAd()
        }
        view.findViewById<View>(R.id.menuRowCoupon).setOnClickListener {
            dialog.dismiss()
            showCouponRedeemDialog()
        }
        view.findViewById<View>(R.id.menuRowOfflineGame).setOnClickListener {
            dialog.dismiss()
            launchOfflineGame("")
        }
        view.findViewById<View>(R.id.menuRowAutoCaptcha).setOnClickListener {
            dialog.dismiss()
            triggerAutoCaptchaFill()
        }
        val swUnlockCopy = view.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.swUnlockCopy)
        swUnlockCopy.isChecked = prefs.unlockRightClickCopy
        swUnlockCopy.setOnCheckedChangeListener { _, checked ->
            prefs.unlockRightClickCopy = checked
            if (checked) {
                currentTab()?.webView?.evaluateJavascript(unlockRightClickCopyJs, null)
                Toast.makeText(this, "Right-Click & Text Copy Unlocked!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Right-Click & Copy Unlock OFF (Reload page)", Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<View>(R.id.menuRowUnlockCopy).setOnClickListener {
            swUnlockCopy.toggle()
        }
        view.findViewById<View>(R.id.menuRowShershaShare).setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, ShershaShareActivity::class.java))
        }
        val swGeckoDefault = view.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.swGeckoDefault)
        swGeckoDefault.isChecked = prefs.geckoEngineDefault
        swGeckoDefault.setOnCheckedChangeListener { _, checked ->
            prefs.geckoEngineDefault = checked
            Toast.makeText(
                this,
                if (checked) "Firefox Gecko Engine ON for all searches" else "Firefox Gecko Engine: Auto (SmartPDS)",
                Toast.LENGTH_SHORT
            ).show()
            if (checked && tab != null && !tab.isHome && tab.url.startsWith("http") && !tab.isGeckoMode) {
                loadIntoGeckoTab(tab, tab.url, makeVisible = true)
            }
        }
        view.findViewById<View>(R.id.menuRowFirefoxEngine).setOnClickListener {
            dialog.dismiss()
            val target = if (tab != null && !tab.isHome && tab.url.startsWith("http")) {
                tab.url
            } else {
                "https://br.smartpds.nic.in/login"
            }
            openInGeckoEngine(target)
        }
        view.findViewById<View>(R.id.menuRowChromeEngine).setOnClickListener {
            dialog.dismiss()
            if (tab != null && !tab.isHome && tab.url.startsWith("http")) {
                openInCustomTab(tab.url)
            } else {
                Toast.makeText(this, "Pehle koi website open karein", Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<View>(R.id.menuRowSavePage).setOnClickListener {
            dialog.dismiss()
            if (tab != null && !tab.isHome) {
                val safeName = tab.title.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(32).ifBlank { "SavedPage" }
                val outDir = java.io.File(getExternalFilesDir(null) ?: cacheDir, "saved_pages").apply { mkdirs() }
                val outFile = java.io.File(outDir, "${safeName}_${System.currentTimeMillis()}.mht")
                tab.webView.saveWebArchive(outFile.absolutePath, false) { savedPath ->
                    runOnUiThread {
                        if (!savedPath.isNullOrBlank()) {
                            Toast.makeText(this, "Page saved offline!", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "Could not save page", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } else {
                Toast.makeText(this, "Open a webpage first", Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<View>(R.id.menuRowHistory).setOnClickListener {
            dialog.dismiss()
            showHistoryBottomSheet()
        }
        view.findViewById<View>(R.id.menuRowCopyLink).setOnClickListener {
            dialog.dismiss()
            if (tab != null && !tab.isHome && tab.url.isNotBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("URL", tab.url))
                Toast.makeText(this, "Link copied!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Open a webpage first", Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<View>(R.id.menuRowBookmarks).setOnClickListener {
            dialog.dismiss()
            showBookmarksDialog()
        }
        val pkgVer = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "2.6.6" } catch (_: Exception) { "2.6.6" }
        view.findViewById<TextView>(R.id.tvMenuCheckUpdate).text = "Check for App Update (v$pkgVer)"
        view.findViewById<View>(R.id.menuRowCheckUpdate).setOnClickListener {
            dialog.dismiss()
            checkForAppUpdate(manual = true)
        }
        view.findViewById<View>(R.id.menuRowPrivacyPolicy).setOnClickListener {
            dialog.dismiss()
            val wv = WebView(this).apply {
                settings.javaScriptEnabled = false
                loadUrl("file:///android_asset/privacy_policy.html")
            }
            AlertDialog.Builder(this)
                .setTitle("Privacy Policy")
                .setView(wv)
                .setPositiveButton("Close", null)
                .show()
        }
        view.findViewById<View>(R.id.menuRowSettings).setOnClickListener {
            dialog.dismiss()
            showSettingsDialog()
        }
        view.findViewById<View>(R.id.menuRowShred).setOnClickListener {
            dialog.dismiss()
            shredAllData()
        }
        val menuShredParent = view.findViewById<View>(R.id.menuRowShred)?.parent as? LinearLayout
        if (menuShredParent != null) {
            val formToolsBtn = Button(this).apply {
                text = "Shersha Form Tools (Highlight / Draft / Compress)"
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#B45309"))
                    cornerRadius = 24f
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(28, 12, 28, 18)
                }
                setOnClickListener {
                    dialog.dismiss()
                    ShershaFormTools.showDashboard(this@MainActivity, currentTab(), pendingCompressTargetKb) { kb ->
                        pendingCompressTargetKb = kb
                        formCompressPickerLauncher.launch(arrayOf("image/*", "application/pdf"))
                    }
                }
            }
            menuShredParent.addView(formToolsBtn, 0)
            val idmMenuBtn = Button(this).apply {
                text = "Shersha 1DM Manager (+URL / Grabber / Queue)"
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#FF5500"))
                    cornerRadius = 24f
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(28, 12, 28, 4)
                }
                setOnClickListener {
                    dialog.dismiss()
                    Shersha1DMManager.showDashboard(
                        activity = this@MainActivity,
                        prefs = prefs,
                        tab = currentTab(),
                        userAgent = if (prefs.desktopMode) desktopUa else mobileUa,
                        onStartDownload = { u, f, m, ref -> startRealDownload(u, f, m, null, ref, null) },
                        onRefreshExpiredLink = { pageUrl -> loadInput(pageUrl) }
                    )
                }
            }
            menuShredParent.addView(idmMenuBtn, 0)
        }

        dialog.show()
    }


    @Volatile
    private var isUpdateDownloading = false

    private fun getCachedUpdateFile(ctx: Context, remoteCode: Long): java.io.File {
        val dir = java.io.File(ctx.filesDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return java.io.File(dir, "shersha-update-b${remoteCode}.apk")
    }

    private fun buildApkInstallIntent(ctx: Context, apkFile: java.io.File): Intent {
        val apkUri = androidx.core.content.FileProvider.getUriForFile(
            ctx,
            "${ctx.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun launchApkInstaller(apkFile: java.io.File) {
        try {
            startActivity(buildApkInstallIntent(applicationContext, apkFile))
        } catch (e: Exception) {
            Toast.makeText(this, "Install open failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun checkForAppUpdate(manual: Boolean) {
        if (BuildConfig.IS_PLAY_STORE) {
            if (manual) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName")))
                }
            }
            return
        }
        if (manual) {
            Toast.makeText(this, "Checking for Shersha Browser updates…", Toast.LENGTH_SHORT).show()
        }
        Thread {
            try {
                val conn = (java.net.URL("https://api.github.com/repos/taufiqueshersha/shersha-browser/releases/latest").openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "ShershaBrowser-Updater")
                }
                if (conn.responseCode != 200) {
                    if (manual) runOnUiThread {
                        Toast.makeText(this, "No published release found yet (${conn.responseCode})", Toast.LENGTH_SHORT).show()
                    }
                    return@Thread
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = org.json.JSONObject(body)
                val tag = json.optString("tag_name", "")
                val title = json.optString("name", tag)
                val notes = json.optString("body", "Bug fixes and improvements.")
                val remoteCode = Regex("-b([0-9]+)").find(tag)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val localCode = try {
                    val pi = packageManager.getPackageInfo(packageName, 0)
                    if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
                } catch (_: Exception) { 0L }

                var apkUrl = ""
                var assetSize = -1L
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = a.optString("browser_download_url", "")
                            assetSize = a.optLong("size", -1L)
                            break
                        }
                    }
                }

                val cachedApk = getCachedUpdateFile(applicationContext, remoteCode)
                val alreadyDownloaded = remoteCode > localCode &&
                    cachedApk.exists() &&
                    cachedApk.length() > 1_000_000L &&
                    (assetSize <= 0L || cachedApk.length() == assetSize)

                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (remoteCode > localCode && apkUrl.isNotBlank()) {
                        if (alreadyDownloaded) {
                            AlertDialog.Builder(this)
                                .setTitle("Update Ready: $title")
                                .setMessage("$notes\n\nUpdate APK pehle se downloaded hai. Seedha Install Now dabayein (dubara download nahi hoga).")
                                .setPositiveButton("Install Now") { _, _ ->
                                    launchApkInstaller(cachedApk)
                                }
                                .setNeutralButton("Re-download") { _, _ ->
                                    try { cachedApk.delete() } catch (_: Exception) {}
                                    downloadAndInstallUpdateApk(apkUrl, title, remoteCode, assetSize)
                                }
                                .setNegativeButton("Later", null)
                                .show()
                        } else {
                            AlertDialog.Builder(this)
                                .setTitle("New Update Available: $title")
                                .setMessage("$notes\n\nTap Update Now to download and install automatically.")
                                .setPositiveButton("Update Now") { _, _ ->
                                    downloadAndInstallUpdateApk(apkUrl, title, remoteCode, assetSize)
                                }
                                .setNegativeButton("Later", null)
                                .show()
                        }
                    } else if (manual) {
                        Toast.makeText(this, "You are on the latest version!", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                if (manual) runOnUiThread {
                    Toast.makeText(this, "Update check failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun downloadAndInstallUpdateApk(
        apkUrl: String,
        label: String,
        remoteCode: Long,
        expectedSize: Long = -1L
    ) {
        val appCtx = applicationContext
        val finalFile = getCachedUpdateFile(appCtx, remoteCode)
        if (finalFile.exists() && finalFile.length() > 1_000_000L &&
            (expectedSize <= 0L || finalFile.length() == expectedSize)
        ) {
            Toast.makeText(this, "Update already downloaded — opening installer…", Toast.LENGTH_SHORT).show()
            launchApkInstaller(finalFile)
            return
        }
        if (isUpdateDownloading) {
            Toast.makeText(this, "Update already downloading in background…", Toast.LENGTH_SHORT).show()
            return
        }
        isUpdateDownloading = true

        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val chId = "shersha_update_channel"
        val notifId = 9042
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val ch = android.app.NotificationChannel(
                chId,
                "App Updates",
                android.app.NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
        val nb = androidx.core.app.NotificationCompat.Builder(appCtx, chId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Updating Shersha Browser")
            .setContentText("Downloading $label in background...")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, 0, true)
        try { nm.notify(notifId, nb.build()) } catch (_: Exception) {}
        Toast.makeText(this, "Downloading $label in background...", Toast.LENGTH_SHORT).show()

        Thread {
            val partFile = java.io.File(finalFile.parentFile, "${finalFile.name}.part")
            try {
                finalFile.parentFile?.listFiles()?.forEach { f ->
                    if (f.name != finalFile.name && f.name != partFile.name && f.name.startsWith("shersha-update-")) {
                        try { f.delete() } catch (_: Exception) {}
                    }
                }
                var currentUrl = apkUrl
                var conn: java.net.HttpURLConnection? = null
                for (hop in 0..6) {
                    conn = (java.net.URL(currentUrl).openConnection() as java.net.HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 15000
                        readTimeout = 45000
                        setRequestProperty("User-Agent", "ShershaBrowser-Updater")
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location") ?: break
                        conn.disconnect()
                        currentUrl = loc
                    } else break
                }
                val activeConn = conn ?: throw IllegalStateException("Connection failed")
                val total = activeConn.contentLengthLong.let { if (it > 0L) it else expectedSize }
                var lastNotifMs = 0L
                var readTotal = 0L
                activeConn.inputStream.use { inp ->
                    java.io.FileOutputStream(partFile).use { out ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            readTotal += n
                            val now = android.os.SystemClock.uptimeMillis()
                            if (now - lastNotifMs > 450L) {
                                lastNotifMs = now
                                if (total > 0L) {
                                    val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 100)
                                    nb.setProgress(100, pct, false)
                                        .setContentText("Downloading $label ($pct%)")
                                } else {
                                    val mb = readTotal / (1024L * 1024L)
                                    nb.setProgress(100, 0, true)
                                        .setContentText("Downloading $label (${mb} MB)")
                                }
                                try { nm.notify(notifId, nb.build()) } catch (_: Exception) {}
                            }
                        }
                    }
                }
                if (readTotal < 1_000_000L || (total > 0L && readTotal != total)) {
                    throw java.io.IOException("Incomplete download ($readTotal / $total bytes)")
                }
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                val installIntent = buildApkInstallIntent(appCtx, finalFile)
                val piFlags = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                } else {
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
                }
                val tapPendingIntent = android.app.PendingIntent.getActivity(appCtx, 9042, installIntent, piFlags)

                nb.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Update Ready: $label")
                    .setContentText("Tap here anytime to install (no re-download needed)")
                    .setContentIntent(tapPendingIntent)
                    .setOngoing(false)
                    .setAutoCancel(false)
                    .setProgress(0, 0, false)
                try { nm.notify(notifId, nb.build()) } catch (_: Exception) {}

                appCtx.startActivity(installIntent)
            } catch (e: Exception) {
                try { partFile.delete() } catch (_: Exception) {}
                try { nm.cancel(notifId) } catch (_: Exception) {}
                runOnUiThread {
                    Toast.makeText(appCtx, "Update download failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                isUpdateDownloading = false
            }
        }.start()
    }

    private fun createHomeShortcut() {
        val tab = currentTab()
        val targetUrl = if (tab != null && !tab.isHome && tab.url.startsWith("http")) tab.url else "https://search.brave.com"
        val defaultName = if (tab != null && !tab.isHome && tab.title.isNotBlank()) tab.title.take(24) else "Shersha Search"

        val input = EditText(this).apply { setText(defaultName) }
        val box = LinearLayout(this).apply {
            setPadding(48, 24, 48, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Install / Create Home Shortcut")
            .setView(box)
            .setPositiveButton("Add to Home") { _, _ ->
                val label = input.text.toString().ifBlank { defaultName }
                if (ShortcutManagerCompat.isRequestPinShortcutSupported(this)) {
                    val launchIntent = Intent(this, MainActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse(targetUrl)
                    }
                    val shortcut = ShortcutInfoCompat.Builder(this, "shersha_${System.currentTimeMillis()}")
                        .setShortLabel(label)
                        .setLongLabel(label)
                        .setIcon(IconCompat.createWithResource(this, R.drawable.shersha_logo))
                        .setIntent(launchIntent)
                        .build()
                    ShortcutManagerCompat.requestPinShortcut(this, shortcut, null)
                    Toast.makeText(this, "Shortcut added: $label", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Launcher does not support pinned shortcuts", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSettingsDialog() {
        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_settings, null)
        dialog.setContentView(view)

        val tvSearch = view.findViewById<TextView>(R.id.tvSetSearchVal)
        tvSearch.text = "Search Engine: ${prefs.searchEngine.uppercase()}"
        view.findViewById<View>(R.id.setRowSearch).setOnClickListener {
            dialog.dismiss()
            showSearchEngineDialog()
        }
        view.findViewById<View>(R.id.setRowShields).setOnClickListener {
            dialog.dismiss()
            showShieldsBottomSheet()
        }

        val swBg = view.findViewById<SwitchMaterial>(R.id.swSetBgPlay)
        val swDesktop = view.findViewById<SwitchMaterial>(R.id.swSetDesktop)
        val swDark = view.findViewById<SwitchMaterial>(R.id.swSetDark)
        val swExit = view.findViewById<SwitchMaterial>(R.id.swSetAutoClear)

        swBg.isChecked = prefs.backgroundPlayEnabled
        swDesktop.isChecked = prefs.desktopMode
        swDark.isChecked = prefs.forceDarkPages
        swExit.isChecked = prefs.clearOnExit

        swBg.setOnCheckedChangeListener { _, c ->
            prefs.backgroundPlayEnabled = c
            if (!c) BackgroundPlayService.stop(this)
        }
        swDesktop.setOnCheckedChangeListener { _, c -> prefs.desktopMode = c }
        swDark.setOnCheckedChangeListener { _, c ->
            prefs.forceDarkPages = c
            currentTab()?.let { if (!it.isHome) it.webView.reload() }
        }
        swExit.setOnCheckedChangeListener { _, c -> prefs.clearOnExit = c }

        view.findViewById<View>(R.id.setRowClearData).setOnClickListener {
            dialog.dismiss()
            shredAllData()
        }

        dialog.show()
    }

    private fun createScrollableSheet(
        titleText: String,
        subText: String,
        iconRes: Int
    ): Triple<BottomSheetDialog, LinearLayout, TextView> {
        val dp = resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).toInt()
        val dialog = BottomSheetDialog(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bg_primary))
            setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(16))
        }
        val handle = View(this).apply {
            setBackgroundResource(R.drawable.bg_sheet_handle)
        }
        root.addView(handle, LinearLayout.LayoutParams(dpPx(40), dpPx(4)).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            bottomMargin = dpPx(12)
        })

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dpPx(10))
        }
        val ivIcon = ImageView(this).apply {
            setImageResource(iconRes)
            setColorFilter(ContextCompat.getColor(this@MainActivity, R.color.accent_orange))
        }
        headerRow.addView(ivIcon, LinearLayout.LayoutParams(dpPx(24), dpPx(24)).apply {
            marginEnd = dpPx(10)
        })
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tvTitle = TextView(this).apply {
            text = titleText
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val tvSub = TextView(this).apply {
            text = subText
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            textSize = 12f
        }
        titleCol.addView(tvTitle)
        titleCol.addView(tvSub)
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(headerRow)

        val scroll = androidx.core.widget.NestedScrollView(this).apply {
            isFillViewport = true
            isNestedScrollingEnabled = true
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(container, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val maxH = (resources.displayMetrics.heightPixels * 0.72f).toInt()
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH))

        dialog.setContentView(root)
        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        return Triple(dialog, container, tvTitle)
    }

    private fun showHistoryBottomSheet() {
        val allItems = prefs.getHistory()
        val (dialog, container, tvTitle) = createScrollableSheet(
            "Browsing History (${allItems.size})",
            "Full history • Tap any site to open",
            R.drawable.ic_tabs
        )
        val dp = resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).toInt()

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dpPx(10))
        }
        val etSearch = EditText(this).apply {
            hint = "Search history..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            textSize = 13f
            setSingleLine(true)
            setPadding(dpPx(12), dpPx(8), dpPx(12), dpPx(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#131728"))
                cornerRadius = 10f * dp
                setStroke(dpPx(1), Color.parseColor("#2A3352"))
            }
        }
        val clearBtn = Button(this).apply {
            text = "Clear All"
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.danger_red))
        }
        topBar.addView(etSearch, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpPx(8)
        })
        topBar.addView(clearBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        container.addView(topBar)

        val listHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(listHolder)

        fun renderHistory(query: String) {
            listHolder.removeAllViews()
            val cur = prefs.getHistory()
            val q = query.trim()
            val filtered = if (q.isEmpty()) cur else cur.filter {
                it.first.contains(q, true) || it.second.contains(q, true)
            }
            tvTitle.text = "Browsing History (${cur.size})"
            if (filtered.isEmpty()) {
                val empty = TextView(this).apply {
                    text = if (cur.isEmpty()) "No browsing history yet" else "No matching history found"
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                    textSize = 13f
                    setPadding(dpPx(8), dpPx(20), dpPx(8), dpPx(20))
                    gravity = android.view.Gravity.CENTER
                }
                listHolder.addView(empty)
                return
            }
            filtered.forEach { (hTitle, hUrl) ->
                val card = LayoutInflater.from(this).inflate(R.layout.item_tab_card, listHolder, false)
                val root = card.findViewById<LinearLayout>(R.id.tabCardRoot)
                val badge = card.findViewById<ImageView>(R.id.ivTabBadge)
                val titleTv = card.findViewById<TextView>(R.id.tvTabTitle)
                val subTv = card.findViewById<TextView>(R.id.tvTabUrl)
                val closeBtn = card.findViewById<ImageButton>(R.id.btnCloseThisTab)
                root.setBackgroundResource(R.drawable.bg_tab_card)
                badge.setImageResource(R.drawable.ic_lock)
                badge.setColorFilter(ContextCompat.getColor(this, R.color.shield_green))
                titleTv.text = hTitle.ifBlank { hUrl }
                subTv.text = hUrl
                closeBtn.visibility = View.VISIBLE
                closeBtn.setOnClickListener {
                    prefs.removeHistoryItem(hUrl)
                    renderHistory(etSearch.text.toString())
                }
                root.setOnClickListener {
                    dialog.dismiss()
                    loadInput(hUrl)
                }
                listHolder.addView(card)
            }
        }

        clearBtn.setOnClickListener {
            prefs.clearHistory()
            renderHistory("")
            Toast.makeText(this@MainActivity, "History cleared", Toast.LENGTH_SHORT).show()
        }
        etSearch.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                renderHistory(s?.toString() ?: "")
            }
        })

        renderHistory("")
        dialog.show()
    }

    private fun showAddBookmarkPrompt(onSaved: () -> Unit) {
        val tab = currentTab()
        val curUrl = if (tab != null && !tab.isHome && tab.url.startsWith("http")) tab.url else ""
        val curTitle = if (tab != null && !tab.isHome) tab.title else ""
        val dp = resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).toInt()

        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(20), dpPx(14), dpPx(20), dpPx(6))
        }
        val etTitle = EditText(this).apply {
            hint = "Bookmark Name (e.g. SmartPDS)"
            setText(curTitle)
        }
        val etUrl = EditText(this).apply {
            hint = "Website URL (https://...)"
            setText(curUrl)
        }
        wrap.addView(etTitle)
        wrap.addView(etUrl)

        AlertDialog.Builder(this)
            .setTitle("Save Bookmark")
            .setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                var u = etUrl.text.toString().trim()
                if (u.isBlank()) {
                    Toast.makeText(this, "URL daalein", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
                val t = etTitle.text.toString().trim().ifBlank { u }
                prefs.addBookmark(t, u)
                Toast.makeText(this, "Bookmark saved!", Toast.LENGTH_SHORT).show()
                onSaved()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showBookmarksDialog() {
        val list = prefs.getBookmarks()
        val (dialog, container, tvTitle) = createScrollableSheet(
            "Saved Bookmarks (${list.size})",
            "Save, organize & open your favorite sites",
            R.drawable.ic_bookmark
        )
        val dp = resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).toInt()

        val btnAdd = Button(this).apply {
            val tab = currentTab()
            text = if (tab != null && !tab.isHome && tab.url.startsWith("http")) {
                "+ Save Current Page to Bookmarks"
            } else {
                "+ Add New Bookmark"
            }
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#7C3AED"))
                cornerRadius = 10f * dp
            }
        }
        container.addView(btnAdd, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(12) })

        val listHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(listHolder)

        fun renderBookmarks() {
            listHolder.removeAllViews()
            val cur = prefs.getBookmarks()
            tvTitle.text = "Saved Bookmarks (${cur.size})"
            if (cur.isEmpty()) {
                val empty = TextView(this).apply {
                    text = "No bookmarks saved yet. Tap '+ Add New Bookmark' above."
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                    textSize = 13f
                    setPadding(dpPx(8), dpPx(20), dpPx(8), dpPx(20))
                    gravity = android.view.Gravity.CENTER
                }
                listHolder.addView(empty)
                return
            }
            cur.forEach { (bTitle, bUrl) ->
                val card = LayoutInflater.from(this).inflate(R.layout.item_tab_card, listHolder, false)
                val root = card.findViewById<LinearLayout>(R.id.tabCardRoot)
                val badge = card.findViewById<ImageView>(R.id.ivTabBadge)
                val titleTv = card.findViewById<TextView>(R.id.tvTabTitle)
                val subTv = card.findViewById<TextView>(R.id.tvTabUrl)
                val closeBtn = card.findViewById<ImageButton>(R.id.btnCloseThisTab)
                root.setBackgroundResource(R.drawable.bg_tab_card)
                badge.setImageResource(R.drawable.ic_bookmark)
                badge.setColorFilter(ContextCompat.getColor(this, R.color.accent_orange))
                titleTv.text = bTitle.ifBlank { bUrl }
                subTv.text = bUrl
                closeBtn.visibility = View.VISIBLE
                closeBtn.setOnClickListener {
                    prefs.removeBookmark(bUrl)
                    renderBookmarks()
                }
                root.setOnClickListener {
                    dialog.dismiss()
                    loadInput(bUrl)
                }
                listHolder.addView(card)
            }
        }

        btnAdd.setOnClickListener {
            showAddBookmarkPrompt { renderBookmarks() }
        }

        renderBookmarks()
        dialog.show()
    }

    private fun showSearchEngineDialog() {
        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_search_engine, null)
        dialog.setContentView(view)

        val container = view.findViewById<LinearLayout>(R.id.seContainer)
        val engines = listOf(
            Triple("brave", "Brave Search", "Private & independent search"),
            Triple("duckduckgo", "DuckDuckGo", "No tracking, clean results"),
            Triple("startpage", "Startpage", "Google results with privacy"),
            Triple("google", "Google", "Standard Google web search")
        )

        engines.forEach { (key, name, desc) ->
            val card = LayoutInflater.from(this).inflate(R.layout.item_tab_card, container, false)
            val root = card.findViewById<LinearLayout>(R.id.tabCardRoot)
            val badge = card.findViewById<ImageView>(R.id.ivTabBadge)
            val titleTv = card.findViewById<TextView>(R.id.tvTabTitle)
            val subTv = card.findViewById<TextView>(R.id.tvTabUrl)
            val closeBtn = card.findViewById<ImageButton>(R.id.btnCloseThisTab)

            val isSelected = prefs.searchEngine == key
            root.setBackgroundResource(if (isSelected) R.drawable.bg_tab_card_active else R.drawable.bg_tab_card)
            badge.setImageResource(R.drawable.ic_search)
            badge.setColorFilter(
                ContextCompat.getColor(
                    this,
                    if (isSelected) R.color.accent_orange else R.color.text_secondary
                )
            )
            titleTv.text = if (isSelected) "$name  ✓" else name
            subTv.text = desc
            closeBtn.visibility = View.GONE

            root.setOnClickListener {
                prefs.searchEngine = key
                Toast.makeText(this, "Default Search: $name", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            container.addView(card)
        }

        dialog.show()
    }

    private fun showFindInPageDialog() {
        val input = EditText(this)
        input.hint = "Text to find…"
        val container = LinearLayout(this).apply {
            setPadding(48, 24, 48, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Find in Page")
            .setView(container)
            .setPositiveButton("Find") { _, _ ->
                currentTab()?.webView?.findAllAsync(input.text.toString())
            }
            .setNegativeButton("Clear") { _, _ ->
                currentTab()?.webView?.clearMatches()
            }
            .show()
    }

    private fun shredAllData() {
        prefs.clearSessionTabs()
        prefs.clearHistory()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        tabs.forEach {
            it.webView.clearCache(true)
            it.webView.clearHistory()
            it.webView.clearFormData()
            it.blockedCount = 0
            it.detectedVideos.clear()
            it.isHome = true
            it.url = ""
        }
        showHomeForCurrentTab()
        Toast.makeText(this, "All cookies, cache & history shredded!", Toast.LENGTH_SHORT).show()
    }

    private fun currentTab(): BrowserTab? = tabs.getOrNull(currentTabIndex)

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.etUrl.windowToken, 0)
    }

    private fun tabStateDir(): java.io.File {
        return java.io.File(filesDir, "tab_states").apply { if (!exists()) mkdirs() }
    }

    private fun tabStateFile(tabId: Long): java.io.File {
        return java.io.File(tabStateDir(), "tab_${tabId}.state")
    }

    private fun deleteTabStateFile(tabId: Long) {
        try {
            val f = tabStateFile(tabId)
            if (f.exists()) f.delete()
        } catch (_: Exception) {}
    }

    private fun clearAllTabStateFiles() {
        try {
            tabStateDir().listFiles()?.forEach { it.delete() }
        } catch (_: Exception) {}
    }

    private fun saveWebViewStateToDisk(tab: BrowserTab) {
        if (tab.isHome || tab.isVault || tab.isGeckoMode || tab.needsStateRestore) return
        val liveUrl = try { tab.webView.url } catch (_: Exception) { null }
        if (liveUrl.isNullOrBlank() || !liveUrl.startsWith("http")) return
        var parcel: Parcel? = null
        try {
            tab.url = liveUrl
            val lt = try { tab.webView.title } catch (_: Exception) { null }
            if (!lt.isNullOrBlank()) tab.title = lt
            try {
                tab.webView.evaluateJavascript("(function(){var v=document.querySelector('video');return v?(v.currentTime||0):0;})();") { res ->
                    val parsed = res?.trim()?.trim('"')?.toDoubleOrNull() ?: 0.0
                    if (parsed >= 0.0 && !parsed.isNaN()) tab.lastVideoTimeSec = parsed
                }
            } catch (_: Exception) {}
            tab.savedScrollX = tab.webView.scrollX.coerceAtLeast(0)
            tab.savedScrollY = tab.webView.scrollY.coerceAtLeast(0)
            val bundle = Bundle()
            val savedList = tab.webView.saveState(bundle)
            if (savedList != null) {
                parcel = Parcel.obtain()
                bundle.writeToParcel(parcel, 0)
                val bytes = parcel.marshall()
                if (bytes.isNotEmpty() && bytes.size <= 5 * 1024 * 1024) {
                    val target = tabStateFile(tab.id)
                    val tmp = java.io.File(target.parentFile, "${target.name}.tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(target)) {
                        target.writeBytes(bytes)
                        tmp.delete()
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { parcel?.recycle() } catch (_: Exception) {}
        }
    }

    private fun restoreWebViewStateFromDisk(tab: BrowserTab): Boolean {
        val f = tabStateFile(tab.id)
        if (!f.exists() || f.length() <= 0L) return false
        var parcel: Parcel? = null
        return try {
            val bytes = f.readBytes()
            parcel = Parcel.obtain()
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            val bundle = try { Bundle.CREATOR.createFromParcel(parcel) } catch (_: Exception) { parcel.setDataPosition(0); parcel.readBundle(javaClass.classLoader) }
            val ok = bundle != null && tab.webView.restoreState(bundle) != null
            if (ok) {
                val vt = tab.lastVideoTimeSec
                if (vt >= 3.0) {
                    tab.webView.postDelayed({
                        try {
                            tab.webView.evaluateJavascript("(function(){var v=document.querySelector('video');if(v&&Math.abs((v.currentTime||0)-$vt)>2){v.currentTime=$vt;}})();", null)
                        } catch (_: Exception) {}
                    }, 1200L)
                }
                val sx = tab.savedScrollX
                val sy = tab.savedScrollY
                if (sx > 0 || sy > 0) {
                    tab.webView.postDelayed({
                        try { tab.webView.scrollTo(sx, sy) } catch (_: Exception) {}
                    }, 220L)
                    tab.webView.postDelayed({
                        try {
                            if (tab.webView.scrollY == 0 && sy > 0) {
                                tab.webView.scrollTo(sx, sy)
                            }
                        } catch (_: Exception) {}
                    }, 700L)
                }
            }
            ok
        } catch (_: Exception) {
            false
        } finally {
            try { parcel?.recycle() } catch (_: Exception) {}
        }
    }

    private var lastFullStateSaveMs: Long = 0L

    private fun persistSession(saveFullWebViewState: Boolean = false) {
        if (!::prefs.isInitialized) return
        if (prefs.clearOnExit) {
            prefs.clearSessionTabs()
            clearAllTabStateFiles()
            return
        }
        val activeNonVault = tabs.filter { !it.isVault }
        if (activeNonVault.isEmpty()) return
        val activeIds = mutableSetOf<Long>()
        val records = mutableListOf<PrivacyPrefs.SavedTabRecord>()
        val nowMs = System.currentTimeMillis()
        val doFullSave = saveFullWebViewState && (nowMs - lastFullStateSaveMs >= 3000L || saveFullWebViewState)
        if (doFullSave) lastFullStateSaveMs = nowMs
        activeNonVault.forEach { tab ->
            activeIds.add(tab.id)
            if (doFullSave) {
                try { saveWebViewStateToDisk(tab) } catch (_: Throwable) {}
            }
            records.add(
                PrivacyPrefs.SavedTabRecord(
                    id = tab.id,
                    url = tab.url,
                    title = tab.title.ifBlank { if (tab.isHome) "New Tab" else tab.url },
                    isHome = tab.isHome,
                    scrollX = tab.savedScrollX,
                    scrollY = tab.savedScrollY,
                    isPrivate = tab.isPrivate,
                    videoTimeSec = tab.lastVideoTimeSec,
                    containerId = tab.containerId
                )
            )
        }
        try {
            tabStateDir().listFiles()?.forEach { file ->
                val keep = activeIds.any { file.name == "tab_${it}.state" }
                if (!keep && !file.name.endsWith(".tmp")) file.delete()
            }
        } catch (_: Exception) {}
        val safeIdx = currentTabIndex.coerceIn(0, (records.size - 1).coerceAtLeast(0))
        prefs.saveSessionTabRecords(records, safeIdx)
        try { CookieManager.getInstance().flush() } catch (_: Exception) {}
    }

    override fun onPause() {
        isActivityForeground = false
        if (tabs.any { it.isVault }) {
            VaultBrowserManager.lock()
        }
        prefs.lastLaunchClean = true
        persistSession(saveFullWebViewState = true)
        super.onPause()
        val mediaTab = tabs.firstOrNull { !it.isHome && it.isMediaPlaying }
        val activeOpenCount = tabs.count { !it.isHome && it.url.startsWith("http") }
        if (prefs.backgroundPlayEnabled && mediaTab != null) {
            try {
                mediaTab.webView.onResume()
                mediaTab.webView.resumeTimers()
                mediaTab.webView.evaluateJavascript(VideoDetector.BACKGROUND_PLAY_JS, null)
            } catch (_: Exception) {}
            BackgroundPlayService.start(this, mediaTab.title.ifBlank { "Playing in background" })
        } else {
            try { CookieManager.getInstance().flush() } catch (_: Exception) {}
            BackgroundPlayService.stop(this)
        }
        // Non-media keep-alive uses persisted cookies + tab/session state (avoids Android 14-16 mediaPlayback FGS kills)
    }

    override fun onStop() {
        persistSession(saveFullWebViewState = true)
        super.onStop()
        try { CookieManager.getInstance().flush() } catch (_: Exception) {}
        tabs.filter { !it.isHome && it.isMediaPlaying }.forEach { t ->
            if (prefs.backgroundPlayEnabled) {
                try {
                    t.webView.onResume()
                    t.webView.resumeTimers()
                } catch (_: Exception) {}
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityForeground = true
        BackgroundPlayService.stop(this)
        syncAdBlockPassState(triggerExpiryAd = true)
        restoreFromAutoOfflineIfNeeded()
        Shersha1DMManager.checkClipboardForSmartDownload(this, prefs) { u, f, m, ref ->
            startRealDownload(u, f, m, null, ref, null)
        }
        currentTab()?.let { t ->
            if (t.isGeckoMode && !t.isHome) {
                if (t.geckoSession == null || t.geckoSession?.isOpen != true) {
                    if (t.url.startsWith("http")) {
                        t.needsStateRestore = (t.geckoSavedState != null || java.io.File(tabStateDir(), "gecko_${t.id}.json").exists())
                        t.geckoSession = null
                        loadIntoGeckoTab(t, t.url, makeVisible = true)
                    }
                } else {
                    val gv = getOrCreateGeckoViewForTab(t)
                    t.webView.visibility = View.GONE
                    gv.visibility = View.VISIBLE
                    gv.bringToFront()
                    t.geckoSession?.setPriorityHint(GeckoSession.PRIORITY_HIGH)
                    t.geckoSession?.setActive(true)
                    gv.requestLayout()
                    gv.invalidate()
                }
                updateFloatingCaptchaVisibility(t)
            } else if (!t.isHome) {
                t.webView.onResume()
                t.webView.resumeTimers()
                t.webView.visibility = View.VISIBLE
                t.webView.bringToFront()
                t.webView.requestLayout()
                t.webView.invalidate()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        currentTab()?.let { t ->
            if (t.isGeckoMode && !t.isHome && t.geckoSession?.isOpen == true) {
                t.geckoView?.let { gv ->
                    gv.visibility = View.VISIBLE
                    gv.bringToFront()
                    gv.requestLayout()
                    gv.invalidate()
                }
                t.geckoSession?.setPriorityHint(GeckoSession.PRIORITY_HIGH)
                t.geckoSession?.setActive(true)
            } else if (!t.isHome) {
                t.webView.onResume()
                t.webView.resumeTimers()
                t.webView.invalidate()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customFullscreenView != null || isCssFullscreenActive) {
            try { currentTab()?.webView?.evaluateJavascript("if(document.exitFullscreen)document.exitFullscreen();if(document.webkitExitFullscreen)document.webkitExitFullscreen();", null) } catch (_: Exception) {}
            exitWebFullscreen()
            return
        }
        val tab = currentTab()
        if (tab != null && !tab.isHome && tab.isGeckoMode && tab.geckoCanGoBack) {
            tab.geckoSession?.goBack()
        } else if (tab != null && !tab.isHome && !tab.isGeckoMode && tab.webView.canGoBack()) {
            tab.webView.goBack()
        } else if (tab != null && !tab.isHome) {
            showHomeForCurrentTab()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        passHandler.removeCallbacks(passTickerRunnable)
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            networkCallback?.let { cm.unregisterNetworkCallback(it) }
        } catch (_: Exception) {}
        try { bannerAdView?.destroy() } catch (_: Exception) {}
        try { activeNativeAd?.destroy() } catch (_: Exception) {}
        persistSession(saveFullWebViewState = true)
        val tab = tabs.firstOrNull { !it.isHome && it.isMediaPlaying } ?: currentTab()
        val keepPlaying = prefs.backgroundPlayEnabled && tab != null && !tab.isHome && tab.isMediaPlaying
        if (keepPlaying) {
            tabs.forEach { (it.webView.context as? MutableContextWrapper)?.baseContext = applicationContext }
            binding.webViewContainer.removeAllViews()
            BackgroundPlayService.start(applicationContext, tab?.title ?: "Playing in background")
        } else {
            BackgroundPlayService.stop(this)
            if (prefs.clearOnExit) {
                CookieManager.getInstance().removeAllCookies(null)
                WebStorage.getInstance().deleteAllData()
            }
            tabs.forEach {
                try { it.geckoSession?.close() } catch (_: Exception) {}
                it.webView.destroy()
            }
            tabs.clear()
            currentTabIndex = -1
        }
        super.onDestroy()
    }
}
