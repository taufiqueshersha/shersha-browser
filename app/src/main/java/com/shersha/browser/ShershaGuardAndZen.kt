package com.shersha.browser

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

object ShershaGuardAndZen {
    private const val PREF_NAME = "shersha_guard_zen_prefs"
    private const val KEY_ZEN_ON = "zen_focus_enabled"
    private const val KEY_ZEN_PAUSE_UNTIL = "zen_pause_until_ms"
    private const val KEY_CUSTOM_BLOCK = "zen_custom_domains_csv"

    private val allowedThisSession = mutableSetOf<String>()
    private val defaultDistractions = listOf(
        "instagram.com", "facebook.com", "fb.com", "snapchat.com",
        "twitter.com", "x.com", "reddit.com", "tiktok.com",
        "netflix.com", "hotstar.com", "miniclip.com", "poki.com"
    )
    private val suspiciousTlds = listOf(".tk", ".ml", ".ga", ".cf", ".gq", ".zip", ".mov", ".top", ".click")
    private val brandKeywords = listOf(
        "sbi", "hdfc", "icici", "axisbank", "paytm", "phonepe", "gpay",
        "google", "whatsapp", "amazon", "flipkart", "aadhaar", "uidai", "npci", "kyc"
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun cardBg(fill: String, stroke: String, radius: Float, strokeW: Int = 2) = GradientDrawable().apply {
        setColor(Color.parseColor(fill))
        cornerRadius = radius
        setStroke(strokeW, Color.parseColor(stroke))
    }

    private fun btnBg(fill: String, radius: Float) = GradientDrawable().apply {
        setColor(Color.parseColor(fill))
        cornerRadius = radius
    }

    fun isFocusModeActive(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (!p.getBoolean(KEY_ZEN_ON, false)) return false
        val pauseUntil = p.getLong(KEY_ZEN_PAUSE_UNTIL, 0L)
        return System.currentTimeMillis() >= pauseUntil
    }

    fun setFocusMode(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit()
            .putBoolean(KEY_ZEN_ON, enabled)
            .putLong(KEY_ZEN_PAUSE_UNTIL, 0L)
            .apply()
    }

    fun pauseFocusMinutes(ctx: Context, minutes: Int) {
        val until = System.currentTimeMillis() + minutes * 60_000L
        prefs(ctx).edit().putLong(KEY_ZEN_PAUSE_UNTIL, until).apply()
    }

    data class GuardReport(
        val riskLevel: String, // "SAFE", "WARN", "HIGH"
        val score: Int,        // 0..100 (100 = safest)
        val reasons: List<String>
    )

    fun analyzeUrl(rawUrl: String): GuardReport {
        if (rawUrl.isBlank() || rawUrl.startsWith("about:") || rawUrl.startsWith("file:")) {
            return GuardReport("SAFE", 100, listOf("Local or internal page"))
        }
        val uri = try { Uri.parse(rawUrl) } catch (_: Exception) { return GuardReport("SAFE", 100, emptyList()) }
        val scheme = (uri.scheme ?: "").lowercase()
        val host = (uri.host ?: "").lowercase()
        val path = (uri.path ?: "").lowercase()
        val reasons = mutableListOf<String>()
        var penalty = 0

        if (host.endsWith(".gov.in") || host.endsWith(".nic.in")) {
            return GuardReport("SAFE", 98, listOf("Verified official Indian government domain"))
        }
        if (rawUrl.contains("@") && rawUrl.indexOf("@") < rawUrl.indexOf("/", 8).let { if (it < 0) rawUrl.length else it }) {
            reasons.add("URL contains '@' spoofing pattern")
            penalty += 55
        }
        if (host.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))) {
            reasons.add("Website uses raw IP address instead of domain")
            penalty += 40
        }
        val isSensitivePath = listOf("login", "signin", "bank", "pay", "kyc", "otp", "aadhaar", "upi", "password").any { path.contains(it) || host.contains(it) }
        if (scheme == "http" && isSensitivePath) {
            reasons.add("Unencrypted HTTP connection on a sensitive/login page")
            penalty += 45
        } else if (scheme == "http") {
            reasons.add("Connection is not HTTPS encrypted")
            penalty += 15
        }
        val hasBrand = brandKeywords.any { host.contains(it) }
        val hasRiskyTld = suspiciousTlds.any { host.endsWith(it) }
        if (hasBrand && hasRiskyTld) {
            reasons.add("Possible phishing lookalike domain combining brand name with risky TLD")
            penalty += 60
        } else if (hasRiskyTld) {
            reasons.add("Domain uses a frequently abused TLD")
            penalty += 25
        }
        if (host.count { it == '-' } >= 3 && hasBrand) {
            reasons.add("Suspicious multi-hyphen lookalike domain")
            penalty += 35
        }
        // v4.2.0 Anti-Scam APK / Fake Shopping / Shortener checks
        val fullLow = rawUrl.lowercase()
        val trustedApkHosts = listOf("play.google.com", "github.com", "f-droid.org", "apkmirror.com")
        if (path.endsWith(".apk") && trustedApkHosts.none { host == it || host.endsWith(".$it") }) {
            val riskyApk = listOf("mod", "hack", "crack", "vip", "pro", "free", "gift", "reward", "kyc", "loan").any { fullLow.contains(it) }
            reasons.add(if (riskyApk) "High-risk modified/scam APK download detected outside official stores" else "Unverified direct APK download outside official stores")
            penalty += if (riskyApk) 60 else 35
        }
        val scamKeywords = listOf("free-iphone", "claim-prize", "lottery", "99-off", "urgent-kyc", "account-blocked", "double-money", "mega-giveaway", "lucky-winner")
        if (scamKeywords.any { fullLow.contains(it) }) {
            reasons.add("URL contains common scam/phishing giveaway or urgent-KYC lure keywords")
            penalty += 55
        }
        val shorteners = listOf("bit.ly", "tinyurl.com", "is.gd", "rb.gy", "cutt.ly", "shorturl.at")
        if (shorteners.any { host == it || host.endsWith(".$it") }) {
            reasons.add("Shortened link hides the real destination domain")
            penalty += 25
        }
        val score = (100 - penalty).coerceIn(5, 100)
        val level = when {
            score <= 55 -> "HIGH"
            score <= 80 -> "WARN"
            else -> "SAFE"
        }
        if (reasons.isEmpty()) reasons.add("HTTPS encrypted & no phishing patterns detected")
        return GuardReport(level, score, reasons)
    }

    private fun isDistractingHost(ctx: Context, host: String): Boolean {
        val h = host.lowercase().removePrefix("www.")
        if (h.isEmpty()) return false
        val custom = (prefs(ctx).getString(KEY_CUSTOM_BLOCK, "") ?: "")
            .split(",")
            .map { it.trim().lowercase().removePrefix("www.") }
            .filter { it.isNotEmpty() }
        val all = defaultDistractions + custom
        return all.any { h == it || h.endsWith(".$it") }
    }

    fun onPageLoadCheck(activity: Activity, webView: WebView?, url: String?) {
        if (webView == null || url.isNullOrBlank() || !url.startsWith("http")) return
        val host = try { (Uri.parse(url).host ?: "").lowercase() } catch (_: Exception) { "" }
        if (host.isEmpty()) return

        // 1. Shersha Guard Phishing/Risk Alert (only on HIGH risk & not dismissed this session)
        val report = analyzeUrl(url)
        if (report.riskLevel == "HIGH" && !allowedThisSession.contains("guard:$host")) {
            ShershaThemeEngine.recordScamBlocked(activity)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val dp = activity.resources.displayMetrics.density
                fun d(v: Int) = (v * dp).toInt()
                val dlg = AlertDialog.Builder(activity).create()
                val root = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg("#F514070B", "#F43F5E", 22 * dp, d(2))
                    setPadding(d(18), d(16), d(18), d(14))
                }
                root.addView(TextView(activity).apply {
                    text = "🛡️ Shersha Guard Warning"
                    textSize = 18f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#FB7185"))
                })
                root.addView(TextView(activity).apply {
                    text = "Safety Score: ${report.score}/100 • $host"
                    textSize = 12f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#FDE68A"))
                    setPadding(0, d(4), 0, d(8))
                })
                root.addView(TextView(activity).apply {
                    text = report.reasons.joinToString("\n") { "• $it" }
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#E2E8F0"))
                    setPadding(0, 0, 0, d(12))
                })
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(Button(activity).apply {
                    text = "Go Back Safe"
                    isAllCaps = false
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                    background = btnBg("#E11D48", 14 * dp)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(8) }
                    setOnClickListener {
                        dlg.dismiss()
                        if (webView.canGoBack()) webView.goBack() else webView.loadUrl("about:blank")
                    }
                })
                row.addView(Button(activity).apply {
                    text = "Proceed"
                    isAllCaps = false
                    setTextColor(Color.parseColor("#CBD5E1"))
                    background = btnBg("#1E293B", 14 * dp)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        allowedThisSession.add("guard:$host")
                        dlg.dismiss()
                    }
                })
                root.addView(row)
                dlg.setView(root)
                dlg.show()
                dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
            }
            return
        }

        // 2. Shersha Zen Focus Shield
        if (isFocusModeActive(activity) && isDistractingHost(activity, host) && !allowedThisSession.contains("zen:$host")) {
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val theme = AmbitionTheme.getCurrent(activity)
                val dp = activity.resources.displayMetrics.density
                fun d(v: Int) = (v * dp).toInt()
                val dlg = AlertDialog.Builder(activity).create()
                val root = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
                    setPadding(d(18), d(16), d(18), d(14))
                }
                root.addView(TextView(activity).apply {
                    text = "🎯 Shersha Zen — Focus Mode"
                    textSize = 18f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor(theme.accent))
                })
                root.addView(TextView(activity).apply {
                    text = "$host ek distracting site hai.\nKaam par focus banaye rakhne ke liye isse limit kiya gaya hai."
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#E2E8F0"))
                    setPadding(0, d(8), 0, d(12))
                })
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(Button(activity).apply {
                    text = "Stay Focused"
                    isAllCaps = false
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#030712"))
                    background = btnBg(theme.accent, 14 * dp)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(8) }
                    setOnClickListener {
                        dlg.dismiss()
                        if (webView.canGoBack()) webView.goBack() else webView.loadUrl("about:blank")
                    }
                })
                row.addView(Button(activity).apply {
                    text = "Pause 5 min"
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    background = btnBg("#1E293B", 14 * dp)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        pauseFocusMinutes(activity, 5)
                        Toast.makeText(activity, "🎯 Focus Mode paused for 5 minutes", Toast.LENGTH_SHORT).show()
                        dlg.dismiss()
                    }
                })
                root.addView(row)
                dlg.setView(root)
                dlg.show()
                dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
            }
        }
    }

    fun showSecurityScanDialog(activity: Activity, currentUrl: String) {
        val report = analyzeUrl(currentUrl)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val colorHex = when (report.riskLevel) {
            "HIGH" -> "#FB7185"
            "WARN" -> "#FBBF24"
            else -> "#34D399"
        }
        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", colorHex, 22 * dp, d(2))
            setPadding(d(18), d(16), d(18), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "🛡️ Shersha Guard Scan"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(colorHex))
        })
        root.addView(TextView(activity).apply {
            text = "Status: ${report.riskLevel} • Safety Score: ${report.score}/100"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, d(6), 0, d(8))
        })
        root.addView(TextView(activity).apply {
            text = report.reasons.joinToString("\n") { "• $it" }
            textSize = 12.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 0, 0, d(12))
        })
        root.addView(Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = btnBg("#1E293B", 14 * dp)
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    fun showZenControlDialog(activity: Activity) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val active = isFocusModeActive(activity)
        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(18), d(16), d(18), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "🎯 Shersha Zen (Focus Mode)"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = if (active) "● FOCUS MODE ACTIVE — Distracting sites limited" else "● FOCUS MODE OFF"
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(if (active) "#34D399" else "#94A3B8"))
            setPadding(0, d(4), 0, d(10))
        })
        root.addView(TextView(activity).apply {
            text = "Extra blocked domains (comma-separated):"
            textSize = 11.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 0, 0, d(4))
        })
        val etCustom = EditText(activity).apply {
            hint = "e.g. youtube.com, cricbuzz.com"
            setText(prefs(activity).getString(KEY_CUSTOM_BLOCK, ""))
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#0F1A33", "#334155", 12 * dp, d(1))
            setPadding(d(10), d(8), d(10), d(8))
            setSingleLine(true)
        }
        root.addView(etCustom)

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, d(12), 0, 0)
        }
        row.addView(Button(activity).apply {
            text = if (active) "Turn OFF" else "Turn ON Focus"
            isAllCaps = false
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712"))
            background = btnBg(if (active) "#F87171" else theme.accent, 14 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(8) }
            setOnClickListener {
                prefs(activity).edit().putString(KEY_CUSTOM_BLOCK, etCustom.text.toString().trim()).apply()
                setFocusMode(activity, !active)
                Toast.makeText(activity, if (!active) "🎯 Focus Mode ON" else "Focus Mode OFF", Toast.LENGTH_SHORT).show()
                dlg.dismiss()
            }
        })
        row.addView(Button(activity).apply {
            text = "Save List"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = btnBg("#1E293B", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                prefs(activity).edit().putString(KEY_CUSTOM_BLOCK, etCustom.text.toString().trim()).apply()
                Toast.makeText(activity, "Saved Zen focus list", Toast.LENGTH_SHORT).show()
                dlg.dismiss()
            }
        })
        root.addView(row)
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }
}
