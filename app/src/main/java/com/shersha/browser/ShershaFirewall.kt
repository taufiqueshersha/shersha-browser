package com.shersha.browser

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceResponse
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shersha Firewall — In-App Network & Web Security Shield.
 * Play-Store safe (no VPN service, no root, no hidden permissions).
 */
object ShershaFirewall {
    private const val PREFS_NAME = "shersha_firewall_prefs"
    private const val KEY_ENABLED = "fw_enabled"
    private const val KEY_PHISHING = "fw_phishing"
    private const val KEY_MINERS = "fw_miners"
    private const val KEY_FINGERPRINT = "fw_fingerprint"
    private const val KEY_DRIVEBY = "fw_driveby"
    private const val KEY_AUTO_HTTPS = "fw_auto_https"
    private const val KEY_THREATS = "fw_threats_count"
    private const val KEY_TRACKERS = "fw_trackers_count"
    private const val KEY_UPGRADES = "fw_https_upgrades"
    private const val KEY_LOG = "fw_event_log"
    private const val MAX_LOG_ITEMS = 60

    private val minerHosts = setOf(
        "coinhive.com", "coin-hive.com", "cryptoloot.pro", "crypto-loot.com",
        "jsecoin.com", "authedmine.com", "miner.pr0gramm.com", "webminepool.com",
        "moneroocean.stream", "deepminer.net", "coinerra.com", "minemytraffic.com",
        "cryptonoter.com", "papoto.com", "webminerpool.com", "hashunited.com"
    )

    private val threatHosts = setOf(
        "malware-test.example", "phishing.test", "grabify.link", "iplogger.org",
        "iplogger.com", "2no.co", "yip.su", "blasze.com", "blasze.tk",
        "ezstat.ru", "ps3cfw.com", "lovebird.guru", "trulove.guru",
        "dateing.club", "otherhalf.life", "shrekis.life", "headshot.monster",
        "gaming-at-my.best", "progaming.monster", "yourmy.monster",
        "imageshare.best", "screenshot.best", "gamingfun.me", "catsnthing.com",
        "curiouscat.club", "joinmy.site", "fortnitechat.site", "fortnight.space"
    )

    private val fingerprintKeywords = listOf(
        "/fp.js", "/fingerprint2", "/fingerprintjs", "clientjs",
        "/canvas-fp", "evercookie", "supercookie", "threatmetrix",
        "/iovation", "perimeterx", "datadome-beacon", "fullstory.com/s/fs.js",
        "hotjar.com/c/hotjar", "mouseflow.com", "smartlook.com", "inspectlet.com"
    )

    private val dangerousExts = listOf(
        ".exe", ".bat", ".cmd", ".scr", ".vbs", ".msi", ".ps1", ".hta", ".pif", ".jar"
    )

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = p(ctx).getBoolean(KEY_ENABLED, true)
    fun setEnabled(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean(KEY_ENABLED, v).apply() }

    fun isPhishingEnabled(ctx: Context): Boolean = p(ctx).getBoolean(KEY_PHISHING, true)
    fun isMinersEnabled(ctx: Context): Boolean = p(ctx).getBoolean(KEY_MINERS, true)
    fun isFingerprintEnabled(ctx: Context): Boolean = p(ctx).getBoolean(KEY_FINGERPRINT, true)
    fun isDriveByEnabled(ctx: Context): Boolean = p(ctx).getBoolean(KEY_DRIVEBY, true)
    fun isAutoHttpsEnabled(ctx: Context): Boolean = p(ctx).getBoolean(KEY_AUTO_HTTPS, true)

    fun threatsCount(ctx: Context): Int = p(ctx).getInt(KEY_THREATS, 0)
    fun trackersCount(ctx: Context): Int = p(ctx).getInt(KEY_TRACKERS, 0)
    fun httpsUpgradesCount(ctx: Context): Int = p(ctx).getInt(KEY_UPGRADES, 0)

    private fun isLocalOrGov(url: String, host: String): Boolean {
        if (url.startsWith("file://") || url.startsWith("about:") || url.startsWith("data:") || url.startsWith("blob:")) return true
        if (host.isBlank()) return true
        val h = host.lowercase(Locale.ROOT)
        return h == "localhost" || h.startsWith("127.") || h.startsWith("192.168.") ||
            h.startsWith("10.") || h.startsWith("172.16.") ||
            h.endsWith(".gov.in") || h.endsWith(".nic.in")
    }

    private fun hostMatches(host: String, blockSet: Set<String>): Boolean {
        var h = host.lowercase(Locale.ROOT)
        if (blockSet.contains(h)) return true
        while (h.contains(".")) {
            h = h.substringAfter(".")
            if (blockSet.contains(h)) return true
        }
        return false
    }

    private fun recordEvent(ctx: Context, category: String, target: String, isTracker: Boolean = false, isUpgrade: Boolean = false) {
        try {
            val sp = p(ctx)
            val ed = sp.edit()
            when {
                isUpgrade -> ed.putInt(KEY_UPGRADES, sp.getInt(KEY_UPGRADES, 0) + 1)
                isTracker -> ed.putInt(KEY_TRACKERS, sp.getInt(KEY_TRACKERS, 0) + 1)
                else -> ed.putInt(KEY_THREATS, sp.getInt(KEY_THREATS, 0) + 1)
            }
            val arr = try { JSONArray(sp.getString(KEY_LOG, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            val obj = JSONObject().apply {
                put("t", ts)
                put("c", category)
                put("h", target.take(64))
            }
            val next = JSONArray()
            next.put(obj)
            val limit = minOf(arr.length(), MAX_LOG_ITEMS - 1)
            for (i in 0 until limit) {
                next.put(arr.get(i))
            }
            ed.putString(KEY_LOG, next.toString()).apply()
        } catch (_: Exception) {}
    }

    fun getEvents(ctx: Context): List<Triple<String, String, String>> {
        return try {
            val arr = JSONArray(p(ctx).getString(KEY_LOG, "[]") ?: "[]")
            val out = mutableListOf<Triple<String, String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Triple(o.optString("t"), o.optString("c"), o.optString("h")))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearLog(ctx: Context) {
        p(ctx).edit().putString(KEY_LOG, "[]").apply()
    }

    fun upgradeToHttpsIfSafe(ctx: Context, url: String): String {
        if (!isEnabled(ctx) || !isAutoHttpsEnabled(ctx)) return url
        if (!url.startsWith("http://", ignoreCase = true)) return url
        val uri = try { Uri.parse(url) } catch (_: Exception) { return url }
        val host = uri.host ?: return url
        if (isLocalOrGov(url, host)) return url
        recordEvent(ctx, "HTTPS Upgrade", host, isUpgrade = true)
        return "https://" + url.substring(7)
    }

    /**
     * Returns a blocking WebResourceResponse if a request is a threat, otherwise null.
     */
    fun checkAndBlockRequest(ctx: Context, url: String?, isMainFrame: Boolean): WebResourceResponse? {
        if (url.isNullOrBlank() || !isEnabled(ctx)) return null
        val uri = try { Uri.parse(url) } catch (_: Exception) { return null }
        val host = (uri.host ?: "").lowercase(Locale.ROOT)
        if (isLocalOrGov(url, host)) return null
        val low = url.lowercase(Locale.ROOT)

        // 1. Phishing / IP-logger / Punycode homograph protection
        if (isPhishingEnabled(ctx)) {
            if (hostMatches(host, threatHosts) || (isMainFrame && host.contains("xn--"))) {
                val label = if (host.contains("xn--")) "Homograph / Punycode" else "Phishing / IP Logger"
                recordEvent(ctx, label, host)
                val body = if (isMainFrame) {
                    "<html><body style='background:#070914;color:#fff;font-family:sans-serif;text-align:center;padding:60px 24px;'>" +
                        "<div style='max-width:420px;margin:auto;background:#111827;border:1px solid #ef4444;border-radius:18px;padding:28px;'>" +
                        "<h2 style='color:#f87171;margin:0 0 10px;'>Blocked by Shersha Firewall</h2>" +
                        "<p style='color:#cbd5e1;font-size:14px;'>$label threat detected on <b>$host</b>.</p>" +
                        "<p style='color:#94a3b8;font-size:12px;'>Your data and device are protected.</p></div></body></html>"
                } else ""
                return WebResourceResponse(
                    if (isMainFrame) "text/html" else "text/plain",
                    "UTF-8",
                    if (isMainFrame) 403 else 200,
                    "Blocked by Shersha Firewall",
                    emptyMap(),
                    ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
                )
            }
        }

        // 2. Cryptominer protection
        if (isMinersEnabled(ctx) && (hostMatches(host, minerHosts) || low.contains("coinhive.min.js") || low.contains("cryptonight"))) {
            recordEvent(ctx, "Cryptominer", host)
            return emptyBlockResponse()
        }

        // 3. Anti-Fingerprinting / Spyware script guard
        if (isFingerprintEnabled(ctx) && !isMainFrame && fingerprintKeywords.any { low.contains(it) }) {
            recordEvent(ctx, "Fingerprint / Spyware", host, isTracker = true)
            return emptyBlockResponse()
        }

        // 4. Drive-by dangerous executable background guard
        if (isDriveByEnabled(ctx) && !isMainFrame) {
            val cleanPath = (uri.path ?: "").lowercase(Locale.ROOT)
            if (dangerousExts.any { cleanPath.endsWith(it) }) {
                recordEvent(ctx, "Drive-By Payload", host + cleanPath.takeLast(18))
                return emptyBlockResponse()
            }
        }

        return null
    }

    private fun emptyBlockResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            200,
            "Blocked",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    fun showFirewallDashboard(activity: Activity) {
        val sp = p(activity)
        val scroll = ScrollView(activity).apply {
            setBackgroundColor(Color.parseColor("#070914"))
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(42, 42, 42, 36)
        }
        scroll.addView(root)

        val dialog = AlertDialog.Builder(activity)
            .setView(scroll)
            .create()
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            setColor(Color.parseColor("#070914"))
            cornerRadius = 48f
            setStroke(2, Color.parseColor("#10B981"))
        })

        fun cardBg(strokeHex: String, fillHex: String = "#10162B") = GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = 32f
            setStroke(2, Color.parseColor(strokeHex))
        }

        val active = isEnabled(activity)

        // Hero Status Card
        val hero = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(if (active) "#10B981" else "#F59E0B", if (active) "#0B1F22" else "#1F1A10")
            setPadding(36, 32, 36, 32)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val tvBadge = TextView(activity).apply {
            text = if (active) "SHERSHA FIREWALL • ACTIVE" else "SHERSHA FIREWALL • PAUSED"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (active) "#34D399" else "#FBBF24"))
            letterSpacing = 0.08f
        }
        val tvHeroTitle = TextView(activity).apply {
            text = if (active) "Real-Time Protection ON" else "Firewall Paused"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 8, 0, 4)
        }
        val tvHeroSub = TextView(activity).apply {
            text = "Phishing • Cryptominer • Anti-Fingerprint • Drive-By Guard"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
        }
        hero.addView(tvBadge)
        hero.addView(tvHeroTitle)
        hero.addView(tvHeroSub)
        root.addView(hero)

        // KPI Row
        val kpiRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = 24
            layoutParams = lp
        }
        fun addKpi(value: String, label: String, colorHex: String, leftMargin: Int) {
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = cardBg("#26304D", "#0E1426")
                setPadding(16, 22, 16, 22)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(leftMargin, 0, 0, 0)
                }
            }
            box.addView(TextView(activity).apply {
                text = value
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(colorHex))
            })
            box.addView(TextView(activity).apply {
                text = label
                textSize = 10.5f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
            })
            kpiRow.addView(box)
        }
        addKpi(threatsCount(activity).toString(), "Threats\nBlocked", "#F87171", 0)
        addKpi(trackersCount(activity).toString(), "Trackers\nStopped", "#38BDF8", 14)
        addKpi(httpsUpgradesCount(activity).toString(), "HTTPS\nUpgrades", "#34D399", 14)
        root.addView(kpiRow)

        // Toggles section
        val togglesCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#26304D", "#0F1528")
            setPadding(30, 18, 30, 18)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 24
            }
        }
        fun addToggle(title: String, sub: String, key: String, defaultVal: Boolean, isMaster: Boolean = false) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 16, 0, 16)
            }
            val txtCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            txtCol.addView(TextView(activity).apply {
                text = title
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            txtCol.addView(TextView(activity).apply {
                text = sub
                textSize = 11f
                setTextColor(Color.parseColor("#94A3B8"))
            })
            val sw = Switch(activity).apply {
                isChecked = sp.getBoolean(key, defaultVal)
                setOnCheckedChangeListener { _, checked ->
                    sp.edit().putBoolean(key, checked).apply()
                    if (isMaster) {
                        tvBadge.text = if (checked) "SHERSHA FIREWALL • ACTIVE" else "SHERSHA FIREWALL • PAUSED"
                        tvBadge.setTextColor(Color.parseColor(if (checked) "#34D399" else "#FBBF24"))
                        tvHeroTitle.text = if (checked) "Real-Time Protection ON" else "Firewall Paused"
                        hero.background = cardBg(if (checked) "#10B981" else "#F59E0B", if (checked) "#0B1F22" else "#1F1A10")
                    }
                }
            }
            row.addView(txtCol)
            row.addView(sw)
            togglesCard.addView(row)
        }
        addToggle("Master Firewall Shield", "Enable real-time network threat inspection", KEY_ENABLED, true, isMaster = true)
        addToggle("Phishing & Homograph Guard", "Block IP loggers, phishing & fake xn-- domains", KEY_PHISHING, true)
        addToggle("Cryptominer Shield", "Stop hidden browser mining scripts", KEY_MINERS, true)
        addToggle("Anti-Fingerprint Mode", "Block spyware & canvas fingerprint beacons", KEY_FINGERPRINT, true)
        addToggle("Drive-By Payload Guard", "Block silent background .exe/.bat/.scr downloads", KEY_DRIVEBY, true)
        addToggle("Auto HTTPS Upgrade", "Upgrade plain HTTP websites to HTTPS safely", KEY_AUTO_HTTPS, true)
        root.addView(togglesCard)

        // Security Event Log
        val logHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 26
            }
        }
        logHeader.addView(TextView(activity).apply {
            text = "Recent Security Events"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val logBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#26304D", "#0B1020")
            setPadding(24, 18, 24, 18)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10
            }
        }
        fun renderLogs() {
            logBox.removeAllViews()
            val evs = getEvents(activity)
            if (evs.isEmpty()) {
                logBox.addView(TextView(activity).apply {
                    text = "No threats detected yet — browsing clean!"
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                })
            } else {
                evs.take(12).forEach { (t, c, h) ->
                    logBox.addView(TextView(activity).apply {
                        text = "[$t]  $c  •  $h"
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#CBD5E1"))
                        setPadding(0, 6, 0, 6)
                    })
                }
            }
        }
        renderLogs()

        val btnClear = TextView(activity).apply {
            text = "Clear Log"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F87171"))
            setPadding(16, 8, 8, 8)
            setOnClickListener {
                clearLog(activity)
                renderLogs()
                Toast.makeText(activity, "Firewall log cleared", Toast.LENGTH_SHORT).show()
            }
        }
        logHeader.addView(btnClear)
        root.addView(logHeader)
        root.addView(logBox)

        // Close Button
        val btnClose = Button(activity).apply {
            text = "Close Firewall"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#10B981"))
                cornerRadius = 28f
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 26
            }
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(btnClose)

        dialog.show()
    }
}

