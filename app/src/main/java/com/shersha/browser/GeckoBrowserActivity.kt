package com.shersha.browser

import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView

class GeckoBrowserActivity : AppCompatActivity() {

    companion object {
        @Volatile
        private var sharedRuntime: GeckoRuntime? = null

        fun getRuntime(ctx: android.content.Context): GeckoRuntime {
            return sharedRuntime ?: synchronized(this) {
                sharedRuntime ?: run {
                    val rtSettings = org.mozilla.geckoview.GeckoRuntimeSettings.Builder()
                        .javaScriptEnabled(true)
                        .automaticFontSizeAdjustment(true)
                        .consoleOutput(false)
                        .build()
                    rtSettings.contentBlocking.setCookieBehavior(
                        org.mozilla.geckoview.ContentBlocking.CookieBehavior.ACCEPT_ALL
                    )
                    rtSettings.contentBlocking.setEnhancedTrackingProtectionLevel(
                        org.mozilla.geckoview.ContentBlocking.EtpLevel.NONE
                    )
                    GeckoRuntime.create(ctx.applicationContext, rtSettings).also {
                        sharedRuntime = it
                    }
                }
            }
        }
    }

    private lateinit var geckoView: GeckoView
    private lateinit var session: GeckoSession
    private lateinit var etUrl: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var btnDesktop: TextView
    private var canGoBackFlag = false
    private var desktopMode = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@GeckoBrowserActivity, R.color.bg_primary))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 20, 16, 16)
            setBackgroundColor(ContextCompat.getColor(this@GeckoBrowserActivity, R.color.bg_surface))
        }

        val btnBack = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(12, 12, 12, 12)
            setOnClickListener {
                if (canGoBackFlag) session.goBack() else finish()
            }
        }

        etUrl = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(ContextCompat.getColor(this@GeckoBrowserActivity, R.color.text_secondary))
            hint = "Firefox Engine URL..."
            textSize = 13f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            imeOptions = EditorInfo.IME_ACTION_GO
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(ContextCompat.getColor(this@GeckoBrowserActivity, R.color.bg_card))
                cornerRadius = 36f
            }
            setPadding(24, 14, 24, 14)
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                ) {
                    val raw = text.toString().trim()
                    if (raw.isNotBlank()) {
                        val u = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
                        session.loadUri(u)
                    }
                    true
                } else false
            }
        }

        btnDesktop = TextView(this).apply {
            text = "PC"
            setTextColor(ContextCompat.getColor(this@GeckoBrowserActivity, R.color.accent_orange))
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(18, 12, 14, 12)
            setOnClickListener {
                desktopMode = !desktopMode
                session.settings.userAgentMode = if (desktopMode) {
                    GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                }
                session.settings.viewportMode = if (desktopMode) {
                    GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                }
                text = if (desktopMode) "PC" else "MOB"
                Toast.makeText(
                    this@GeckoBrowserActivity,
                    if (desktopMode) "Firefox PC Mode ON" else "Firefox Mobile Mode ON",
                    Toast.LENGTH_SHORT
                ).show()
                session.reload()
            }
        }

        val btnReload = TextView(this).apply {
            text = "↻"
            setTextColor(Color.WHITE)
            textSize = 18f
            setPadding(14, 8, 14, 8)
            setOnClickListener { session.reload() }
        }

        val btnClose = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(16, 8, 12, 8)
            setOnClickListener { finish() }
        }

        topBar.addView(btnBack)
        topBar.addView(etUrl, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(btnDesktop)
        topBar.addView(btnReload)
        topBar.addView(btnClose)
        root.addView(topBar)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        root.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 6))

        geckoView = GeckoView(this)
        root.addView(geckoView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        val startUrl = intent.getStringExtra("url") ?: "https://br.smartpds.nic.in/login"
        etUrl.setText(startUrl)

        val settings = GeckoSessionSettings.Builder()
            .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
            .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP)
            .allowJavascript(true)
            .useTrackingProtection(false)
            .build()

        session = GeckoSession(settings)
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                runOnUiThread {
                    if (url.startsWith("http")) etUrl.setText(url)
                    progressBar.visibility = View.VISIBLE
                }
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                runOnUiThread {
                    progressBar.progress = progress
                    progressBar.visibility = if (progress in 1..99) View.VISIBLE else View.GONE
                }
            }
        }
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                canGoBackFlag = canGoBack
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                session.loadUri(uri)
                return null
            }
        }

        session.open(getRuntime(this))
        geckoView.setSession(session)
        session.loadUri(startUrl)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (canGoBackFlag) {
            session.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        try { session.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
