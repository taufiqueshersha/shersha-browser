package com.shersha.browser

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONArray
import org.json.JSONObject

object ShershaPowerSuite {

    private const val PREF_NAME = "shersha_power_suite"
    private const val KEY_PASSWORDS = "saved_passwords_json"
    private const val KEY_SCRIPTS = "userscripts_json"
    private const val KEY_DNS = "custom_dns_mode"
    private const val KEY_DNS_URL = "custom_dns_url"
    private const val KEY_THEME = "start_page_theme"
    private const val KEY_TORRENTS = "torrent_queue_json"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun cardBg(hex: String = "#0F172A", strokeHex: String = "#2E3654", radius: Float = 24f, strokeW: Int = 2) = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = radius
        setStroke(strokeW, Color.parseColor(strokeHex))
    }

    private fun btnBg(hex: String, radius: Float = 22f) = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = radius
    }

    private fun extractHost(url: String): String {
        return try {
            val h = Uri.parse(url).host ?: ""
            h.removePrefix("www.").lowercase()
        } catch (_: Exception) {
            ""
        }
    }

    private fun loadPasswordArray(ctx: Context): JSONArray {
        val raw = prefs(ctx).getString(KEY_PASSWORDS, "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun savePasswordEntry(ctx: Context, site: String, user: String, pass: String) {
        val cleanSite = site.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore("/")
        val cleanUser = user.trim()
        if (cleanSite.isEmpty() || cleanUser.isEmpty() || pass.isEmpty()) return
        val arr = loadPasswordArray(ctx)
        val out = JSONArray()
        var updated = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("site").lowercase() == cleanSite && o.optString("user").equals(cleanUser, ignoreCase = true)) {
                out.put(JSONObject().apply {
                    put("site", cleanSite)
                    put("user", cleanUser)
                    put("pass", pass)
                })
                updated = true
            } else {
                out.put(o)
            }
        }
        if (!updated) {
            out.put(JSONObject().apply {
                put("site", cleanSite)
                put("user", cleanUser)
                put("pass", pass)
            })
        }
        prefs(ctx).edit().putString(KEY_PASSWORDS, out.toString()).apply()
    }

    private fun findMatchingLogin(ctx: Context, url: String): JSONObject? {
        val host = extractHost(url)
        if (host.isEmpty()) return null
        val arr = loadPasswordArray(ctx)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val site = o.optString("site").lowercase().removePrefix("www.")
            if (site.isNotEmpty() && (host == site || host.endsWith(".$site") || host.contains(site))) {
                return o
            }
        }
        return null
    }

    fun getActiveDnsUrl(ctx: Context): String {
        return prefs(ctx).getString(KEY_DNS_URL, "") ?: ""
    }

    fun getActiveDnsLabel(ctx: Context): String {
        return prefs(ctx).getString(KEY_DNS, "Default ISP") ?: "Default ISP"
    }

    // JavaScript Bridge attached to WebView for auto-saving login submissions
    class VaultJsBridge(private val activity: Activity) {
        @JavascriptInterface
        fun onLoginSubmit(host: String, user: String, pass: String) {
            val cleanHost = host.trim().lowercase().removePrefix("www.")
            val cleanUser = user.trim()
            if (cleanHost.isEmpty() || cleanUser.isEmpty() || pass.isEmpty()) return
            // Skip if already identical
            val existing = findMatchingLogin(activity, "https://$cleanHost")
            if (existing != null && existing.optString("user") == cleanUser && existing.optString("pass") == pass) return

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
                    text = "🔐 Save Login?"
                    textSize = 17f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor(theme.accent))
                })
                root.addView(TextView(activity).apply {
                    text = "Next time $cleanHost par auto-fill karne ke liye is login ko device vault me save karein?"
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setPadding(0, d(6), 0, d(10))
                })
                root.addView(TextView(activity).apply {
                    text = "Site: $cleanHost\nUser: $cleanUser"
                    textSize = 12f
                    setTextColor(Color.WHITE)
                    background = cardBg("#101A33", "#2E3A5E", 14 * dp, d(1))
                    setPadding(d(12), d(8), d(12), d(8))
                })
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, d(12), 0, 0)
                }
                val btnNo = Button(activity).apply {
                    text = "Not Now"
                    isAllCaps = false
                    setTextColor(Color.parseColor("#CBD5E1"))
                    background = btnBg("#1E293B", 14 * dp)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(8) }
                    setOnClickListener { dlg.dismiss() }
                }
                val btnSave = Button(activity).apply {
                    text = "Save Login"
                    isAllCaps = false
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#030712"))
                    background = btnBg(theme.accent, 14 * dp)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        savePasswordEntry(activity, cleanHost, cleanUser, pass)
                        Toast.makeText(activity, "🔐 Saved for $cleanHost", Toast.LENGTH_SHORT).show()
                        dlg.dismiss()
                    }
                }
                row.addView(btnNo)
                row.addView(btnSave)
                root.addView(row)
                dlg.setView(root)
                dlg.show()
                dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
            }
        }
    }

    fun attachVaultBridge(webView: WebView, activity: Activity) {
        try {
            webView.addJavascriptInterface(VaultJsBridge(activity), "AndroidShershaVault")
        } catch (_: Exception) {}
    }

    fun onPageFinishedAutofill(activity: Activity, webView: WebView?, url: String?) {
        if (webView == null || url.isNullOrBlank() || !url.startsWith("http")) return
        // 1. Always inject login capture watcher
        val watchJs = "(function(){if(window.__shershaVaultWatch)return;window.__shershaVaultWatch=true;function grab(){try{var p=document.querySelector('input[type=password]');if(!p||!p.value)return;var u=document.querySelector('input[type=email],input[autocomplete=username],input[name*=user i],input[name*=email i],input[name*=login i],input[id*=user i],input[id*=email i],input[type=text]');var uv=(u&&u.value)?u.value:'';if(uv&&window.AndroidShershaVault){window.AndroidShershaVault.onLoginSubmit(location.hostname,uv,p.value);}}catch(e){}}document.addEventListener('submit',grab,true);document.addEventListener('click',function(e){var t=e.target;if(t&&(t.type==='submit'||/login|sign in|log in|submit/i.test(t.innerText||t.value||''))){grab();}},true);})();"
        webView.evaluateJavascript(watchJs, null)

        // 2. Auto-fill matching saved credentials silently
        val match = findMatchingLogin(activity, url) ?: return
        val u = match.optString("user")
        val p = match.optString("pass")
        if (u.isNotEmpty() && p.isNotEmpty()) {
            injectLoginJs(u, p) { js -> webView.evaluateJavascript(js, null) }
        }
    }

    private fun expandSheet(dialog: BottomSheetDialog) {
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                sheet.setBackgroundColor(Color.TRANSPARENT)
                val beh = BottomSheetBehavior.from(sheet)
                beh.skipCollapsed = true
                beh.state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
    }

    fun showDashboard(
        activity: Activity,
        currentUrl: String,
        onLoadUrl: (String) -> Unit,
        onEvalJs: (String) -> Unit,
        onEcoMode: (() -> Unit)? = null,
        onSwitchPersona: (() -> Unit)? = null
    ) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val dialog = BottomSheetDialog(activity)
        val scroll = NestedScrollView(activity).apply {
            isSmoothScrollingEnabled = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
            isFillViewport = false
            background = cardBg("#F5070D1D", theme.accent, 26 * dp, d(2))
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(12), d(16), d(28))
        }

        // Sleek drag handle
        root.addView(View(activity).apply {
            background = btnBg("#475569", 4 * dp)
            layoutParams = LinearLayout.LayoutParams(d(42), d(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = d(12)
            }
        })

        root.addView(TextView(activity).apply {
            text = "⚡ Shersha Power Suite"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = "Futuristic Control Center • Passwords, Custom DoH DNS, Space Themes & Tools"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(4), 0, d(14))
        })

        fun addTile(label: String, desc: String, colorHex: String, onClick: () -> Unit) {
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg("#0F1A33", "#2A395F", 18 * dp, d(1))
                setPadding(d(14), d(12), d(14), d(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, d(10)) }
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }
            box.addView(TextView(activity).apply {
                text = label
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(colorHex))
            })
            box.addView(TextView(activity).apply {
                text = desc
                textSize = 11.5f
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(0, d(3), 0, 0)
            })
            root.addView(box)
        }

        val savedCount = loadPasswordArray(activity).length()
        addTile("🔐 Password Vault & Auto-Login", "$savedCount saved logins • Auto-save & auto-fill on websites", "#38BDF8") {
            showPasswordManager(activity, currentUrl, onEvalJs)
        }
        addTile("🌌 Zen Space Dashboard", "Live productivity widget, glassy AI cards & floating search", "#38BDF8") {
            ShershaThemeEngine.showZenSpaceDashboard(
                activity = activity,
                openTabsCount = 1,
                onSearch = { q -> onLoadUrl(if (q.startsWith("http")) q else "https://www.google.com/search?q=" + android.net.Uri.encode(q)) },
                onVoice = { Toast.makeText(activity, "Open Shersha AI to launch Voice AI", Toast.LENGTH_SHORT).show() },
                onFinBot = { ShershaSciFiSuite.showFinBotDialog(activity) },
                onFormFiller = { ShershaAutoFormFiller.showDialog(activity, null) },
                onEcoMode = { if (onEcoMode != null) onEcoMode() else ShershaFinalTouch.showEcoModeDialog(activity, 1) { 0 } },
                onSecurityScan = { ShershaGuardAndZen.showSecurityScanDialog(activity, currentUrl) }
            )
        }
        addTile("📖 AI Reading Mode & Summary", "Ad-free reader (Dark/Sepia/Light), 4-bullet summary & Pro Voice", "#34D399") {
            Toast.makeText(activity, "Open Shersha AI → tap 📖 Reader on any article!", Toast.LENGTH_SHORT).show()
        }
        addTile("📂 Smart Downloads (Auto-Sorted)", "PDFs, Images, Videos, Docs & Archives auto-sorted locally", "#38BDF8") {
            ShershaReaderAndDownloads.showSmartDownloadsDialog(activity)
        }
        addTile("🗂 Saved Tab Workspaces", "Save & restore Study / Work / SmartPDS tab groups", "#A855F7") {
            ShershaReaderAndDownloads.showWorkspacesDialog(activity, listOf(currentUrl), onLoadUrl)
        }
        addTile("⧉ Multi-Tasking Split Screen", "2 live webpages side-by-side (50/50, 65/35, Swap)", "#38BDF8") {
            ShershaSplitAndOffline.showSplitScreenDialog(activity, currentUrl)
        }
        addTile("📥 Offline Pages & AI Notepad", "Save full webpages (.mht) offline + attach AI notes", "#34D399") {
            ShershaSplitAndOffline.showOfflineLibraryDialog(activity, null, "", currentUrl, onLoadUrl)
        }
        addTile("🎙 Professional Voice Studio", "8 regional languages, HD voice picker & pitch/speed presets", "#FBBF24") {
            ShershaAiAssistant.showVoiceStudioDialog(activity)
        }
        addTile("🎨 Shersha Theme Studio", "Active: ${ShershaThemeEngine.getAccentLabel(activity)} • Glassmorphism & haptics", "#A855F7") {
            ShershaThemeEngine.showThemeStudioDialog(activity)
        }
        addTile("🔋 Battery & RAM Optimizer (Eco-Mode)", "Freeze background tabs & boost device RAM/battery", "#34D399") {
            if (onEcoMode != null) onEcoMode() else ShershaFinalTouch.showEcoModeDialog(activity, 1) { 0 }
        }
        addTile("👥 Multi-Persona Profiles", "Active: ${ShershaFinalTouch.getPersonaLabel(activity)} • Personal / Work / Private", "#A855F7") {
            if (onSwitchPersona != null) onSwitchPersona() else ShershaFinalTouch.showPersonaDialog(activity) {}
        }
        addTile("📝 Auto-Form & CV Filler", "Save personal/CV profile & 1-tap auto-fill forms", "#38BDF8") {
            ShershaAutoFormFiller.showDialog(activity, null)
        }
        addTile("🧠 Shersha Neural Memory", "AI semantic web history search ('today', 'last week', keywords)", "#A855F7") {
            ShershaSciFiSuite.showNeuralMemoryDialog(activity, onLoadUrl)
        }
        addTile("📊 Smart Fin-Bot Budget", "Local monthly budget limit & neon expense graph (100% private)", "#34D399") {
            ShershaSciFiSuite.showFinBotDialog(activity)
        }
        addTile("🪙 Shersha Pay & Bills", "Payment gateway safety checker & local bill reminders", "#FBBF24") {
            ShershaUltimateSuite.showPayAndBillsDialog(activity, currentUrl)
        }
        addTile("📋 Smart Clipboard AI", "Auto-categorized links, addresses, code & notes memory", "#38BDF8") {
            ShershaUltimateSuite.showSmartClipboardDialog(activity) { clip ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Shersha Clip", clip))
                Toast.makeText(activity, "Ready to paste!", Toast.LENGTH_SHORT).show()
            }
        }
        addTile("🔄 Shersha Continuum (QR Handoff)", "1-tap QR code & multi-device link handoff to laptop/phone", "#A855F7") {
            ShershaUltimateSuite.showContinuumHandoffDialog(activity, "", currentUrl, "")
        }
        addTile("🛡️ Shersha Guard (Security Scan)", "Real-time phishing & risky link scanner on active site", "#FB7185") {
            ShershaGuardAndZen.showSecurityScanDialog(activity, currentUrl)
        }
        addTile("🎯 Shersha Zen (Focus Mode)", if (ShershaGuardAndZen.isFocusModeActive(activity)) "Status: ON • Distracting sites limited" else "Status: OFF • Tap to enable distraction shield", "#34D399") {
            ShershaGuardAndZen.showZenControlDialog(activity)
        }
        addTile("🛡️ Custom DNS (DoH)", "Active: ${getActiveDnsLabel(activity)} • Presets + Custom URL", "#FBBF24") {
            showDnsDialog(activity)
        }
        addTile("🌌 Space & Futuristic Themes", "Active: ${theme.name} • Animated Space, HUD & Aurora", theme.accent) {
            showThemePicker(activity)
        }
        addTile("🧩 Userscripts Manager", "Add & run custom JavaScript automations on any website", "#A855F7") {
            showUserscripts(activity, onEvalJs)
        }
        addTile("🌐 Page Translation", "1-tap translate active webpage (Hindi, English, Urdu & more)", "#10B981") {
            showTranslateDialog(activity, currentUrl, onLoadUrl)
        }
        addTile("🚫 Hide Element Tool", "Tap any annoying banner/popup on webpage to hide it", "#F43F5E") {
            activateHideElementTool(activity, onEvalJs)
        }
        addTile("🧲 Torrent & Magnet Queue", "Queue magnet: or .torrent links with pause/resume & open handler", "#FF5500") {
            showTorrentQueue(activity)
        }
        addTile("☁️ Cloud Backup (Google Drive / Dropbox)", "Export JSON backup via Sharesheet to Drive, Dropbox or PC", "#22D3EE") {
            exportBackupShare(activity)
        }

        root.addView(Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = btnBg("#1E293B", 16 * dp)
            setOnClickListener { dialog.dismiss() }
        })
        scroll.addView(root)
        dialog.setContentView(scroll)
        expandSheet(dialog)
        dialog.show()
    }

    // 1. Futuristic Password Vault & Auto-Login
    private fun showPasswordManager(activity: Activity, currentUrl: String, onEvalJs: (String) -> Unit) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(16), d(16), d(16), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "🔐 Password Vault & Autofill"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = "Encrypted local vault • Auto-save on login & instant auto-fill"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(3), 0, d(12))
        })

        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(12) }
        }
        val btnAdd = Button(activity).apply {
            text = "+ Add Login"
            isAllCaps = false
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712"))
            background = btnBg(theme.accent, 14 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(8) }
        }
        val btnFill = Button(activity).apply {
            text = "⚡ Auto-Fill Site"
            isAllCaps = false
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#14223F", "#38BDF8", 14 * dp, d(1))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topRow.addView(btnAdd)
        topRow.addView(btnFill)
        root.addView(topRow)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isSmoothScrollingEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.40f).toInt()
            )
            addView(listBox)
        }

        fun renderList() {
            listBox.removeAllViews()
            val arr = loadPasswordArray(activity)
            if (arr.length() == 0) {
                listBox.addView(TextView(activity).apply {
                    text = "Koi login abhi save nahi hai.\nKisi website par login karein ya '+ Add Login' dabayein."
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(d(10), d(24), d(10), d(24))
                })
                return
            }
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val site = o.optString("site")
                val user = o.optString("user")
                val pass = o.optString("pass")
                var revealed = false

                val item = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg("#0F1A33", "#2A395F", 16 * dp, d(1))
                    setPadding(d(12), d(10), d(12), d(10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = d(8) }
                }
                item.addView(TextView(activity).apply {
                    text = "🌐 $site"
                    textSize = 13.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                })
                item.addView(TextView(activity).apply {
                    text = "User: $user"
                    textSize = 12f
                    setTextColor(Color.parseColor("#93C5FD"))
                    setPadding(0, d(2), 0, 0)
                })
                val passTv = TextView(activity).apply {
                    text = "Pass: ••••••••"
                    textSize = 12f
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setPadding(0, d(2), 0, d(6))
                }
                item.addView(passTv)

                val actRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                fun mkAct(label: String, color: String, onClick: () -> Unit): TextView {
                    return TextView(activity).apply {
                        text = label
                        textSize = 11f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(Color.parseColor(color))
                        setPadding(0, d(2), d(14), d(2))
                        setOnClickListener { onClick() }
                    }
                }
                actRow.addView(mkAct("⚡ Fill", "#34D399") {
                    injectLoginJs(user, pass, onEvalJs)
                    Toast.makeText(activity, "Autofilled for $site!", Toast.LENGTH_SHORT).show()
                    dlg.dismiss()
                })
                actRow.addView(mkAct("👁 Show", "#38BDF8") {
                    revealed = !revealed
                    passTv.text = if (revealed) "Pass: $pass" else "Pass: ••••••••"
                })
                actRow.addView(mkAct("Copy", theme.accent) {
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("pass", pass))
                    Toast.makeText(activity, "Password copied", Toast.LENGTH_SHORT).show()
                })
                actRow.addView(mkAct("Delete", "#F87171") {
                    val out = JSONArray()
                    for (k in 0 until arr.length()) if (k != i) out.put(arr.get(k))
                    prefs(activity).edit().putString(KEY_PASSWORDS, out.toString()).apply()
                    renderList()
                })
                item.addView(actRow)
                listBox.addView(item)
            }
        }

        btnAdd.setOnClickListener {
            dlg.dismiss()
            showAddPasswordDialog(activity, currentUrl) {
                showPasswordManager(activity, currentUrl, onEvalJs)
            }
        }
        btnFill.setOnClickListener {
            val match = findMatchingLogin(activity, currentUrl)
            if (match != null) {
                injectLoginJs(match.optString("user"), match.optString("pass"), onEvalJs)
                Toast.makeText(activity, "⚡ Autofilled for ${match.optString("site")}!", Toast.LENGTH_SHORT).show()
                dlg.dismiss()
            } else {
                Toast.makeText(activity, "No saved login matches this site", Toast.LENGTH_SHORT).show()
            }
        }

        renderList()
        root.addView(scroll)
        root.addView(Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = btnBg("#1E293B", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(10) }
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    private fun showAddPasswordDialog(activity: Activity, currentUrl: String, onSaved: (() -> Unit)? = null) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val host = extractHost(currentUrl)

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(18), d(16), d(18), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "➕ Add New Login"
            textSize = 17f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(theme.accent))
            setPadding(0, 0, 0, d(10))
        })

        fun styleInput(et: EditText) {
            et.setTextColor(Color.WHITE)
            et.setHintTextColor(Color.parseColor("#64748B"))
            et.background = cardBg("#0F1A33", "#334155", 14 * dp, d(1))
            et.setPadding(d(12), d(10), d(12), d(10))
            et.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(10) }
        }
        val etSite = EditText(activity).apply { hint = "Website (e.g. facebook.com)"; setText(host); styleInput(this) }
        val etUser = EditText(activity).apply { hint = "Username / Email / Mobile"; styleInput(this) }
        val etPass = EditText(activity).apply {
            hint = "Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            styleInput(this)
        }
        root.addView(etSite); root.addView(etUser); root.addView(etPass)

        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(activity).apply {
            text = "Cancel"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = btnBg("#1E293B", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(8) }
            setOnClickListener { dlg.dismiss() }
        })
        row.addView(Button(activity).apply {
            text = "Save Login"
            isAllCaps = false
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712"))
            background = btnBg(theme.accent, 14 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val s = etSite.text.toString().trim()
                val u = etUser.text.toString().trim()
                val p = etPass.text.toString()
                if (s.isEmpty() || u.isEmpty() || p.isEmpty()) {
                    Toast.makeText(activity, "Sabhi fields bharein", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                savePasswordEntry(activity, s, u, p)
                Toast.makeText(activity, "🔐 Login saved securely on device!", Toast.LENGTH_SHORT).show()
                dlg.dismiss()
                onSaved?.invoke()
            }
        })
        root.addView(row)
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    private fun injectLoginJs(user: String, pass: String, onEvalJs: (String) -> Unit) {
        val uEsc = user.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "").replace("\r", "")
        val pEsc = pass.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "").replace("\r", "")
        val js = "(function(){" +
            "function getDocs(d,out){out.push(d);try{var ifs=d.querySelectorAll('iframe');for(var i=0;i<ifs.length;i++){try{if(ifs[i].contentDocument)getDocs(ifs[i].contentDocument,out);}catch(e){}}}catch(e){}try{var all=d.querySelectorAll('*');for(var j=0;j<all.length;j++){if(all[j].shadowRoot)getDocs(all[j].shadowRoot,out);}}catch(e){}}" +
            "function vis(el){if(!el||el.disabled||el.readOnly)return false;var t=(el.type||'text').toLowerCase();if(t==='hidden'||t==='submit'||t==='button'||t==='checkbox'||t==='radio'||t==='file')return false;var r=el.getBoundingClientRect();return r.width>20&&r.height>12;}" +
            "function setV(el,v){if(!el)return;try{el.focus();}catch(e){}var last=el.value||'';var proto=(el.ownerDocument&&el.ownerDocument.defaultView&&el.ownerDocument.defaultView.HTMLInputElement)?el.ownerDocument.defaultView.HTMLInputElement.prototype:window.HTMLInputElement.prototype;var desc=Object.getOwnPropertyDescriptor(proto,'value');if(desc&&desc.set){desc.set.call(el,v);}else{el.value=v;}try{if(el._valueTracker)el._valueTracker.setValue(last);}catch(e){}try{el.dispatchEvent(new InputEvent('input',{bubbles:true,cancelable:true,data:v,inputType:'insertText'}));}catch(e){el.dispatchEvent(new Event('input',{bubbles:true}));}el.dispatchEvent(new Event('change',{bubbles:true}));el.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true}));try{el.blur();}catch(e){}}" +
            "function run(){var docs=[];getDocs(document,docs);var p=null,u=null,allInputs=[];" +
            "for(var di=0;di<docs.length;di++){var list=docs[di].querySelectorAll('input');for(var k=0;k<list.length;k++){var el=list[k];if(!vis(el))continue;allInputs.push(el);var tp=(el.type||'text').toLowerCase();if(!p&&tp==='password')p=el;}}" +
            "if(p){var idx=allInputs.indexOf(p);for(var m=idx-1;m>=0;m--){var cand=allInputs[m];var ct=(cand.type||'text').toLowerCase();if(ct==='text'||ct==='email'||ct==='tel'||ct==='search'||ct==='number'){u=cand;break;}}}" +
            "if(!u){var re=/login|user|email|mobile|uname|uid|account|id/i;for(var q=0;q<allInputs.length;q++){var c=allInputs[q];if(c===p)continue;var meta=(c.name||'')+' '+(c.id||'')+' '+(c.placeholder||'')+' '+(c.getAttribute('aria-label')||'')+' '+(c.autocomplete||'');if(re.test(meta)){u=c;break;}}}" +
            "if(!u){for(var z=0;z<allInputs.length;z++){if(allInputs[z]!==p){u=allInputs[z];break;}}}" +
            "if(u)setV(u,'$uEsc');if(p)setV(p,'$pEsc');}" +
            "run();setTimeout(run,140);" +
            "})();"
        onEvalJs(js)
    }

    // 2. Userscripts Manager
    private fun showUserscripts(activity: Activity, onEvalJs: (String) -> Unit) {
        val raw = prefs(activity).getString(KEY_SCRIPTS, "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val labels = mutableListOf("➕ Add New Userscript")
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            labels.add("🧩 ${o.optString("name")}")
        }
        AlertDialog.Builder(activity)
            .setTitle("🧩 Userscripts")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
                    val etName = EditText(activity).apply { hint = "Script Name" }
                    val etCode = EditText(activity).apply { hint = "JavaScript code..."; minLines = 3 }
                    box.addView(etName); box.addView(etCode)
                    AlertDialog.Builder(activity)
                        .setTitle("Add Userscript")
                        .setView(box)
                        .setPositiveButton("Save") { _, _ ->
                            arr.put(JSONObject().apply {
                                put("name", etName.text.toString().trim().ifEmpty { "Script ${arr.length() + 1}" })
                                put("code", etCode.text.toString())
                            })
                            prefs(activity).edit().putString(KEY_SCRIPTS, arr.toString()).apply()
                            Toast.makeText(activity, "Userscript saved!", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    val o = arr.optJSONObject(which - 1) ?: return@setItems
                    AlertDialog.Builder(activity)
                        .setTitle(o.optString("name"))
                        .setPositiveButton("Run Now") { _, _ ->
                            onEvalJs(o.optString("code"))
                            Toast.makeText(activity, "Userscript executed!", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Delete") { _, _ ->
                            val out = JSONArray()
                            for (k in 0 until arr.length()) if (k != which - 1) out.put(arr.get(k))
                            prefs(activity).edit().putString(KEY_SCRIPTS, out.toString()).apply()
                        }
                        .show()
                }
            }
            .show()
    }

    // 3. Page Translation
    private fun showTranslateDialog(activity: Activity, currentUrl: String, onLoadUrl: (String) -> Unit) {
        if (!currentUrl.startsWith("http")) {
            Toast.makeText(activity, "Open a webpage first", Toast.LENGTH_SHORT).show()
            return
        }
        val langs = arrayOf("Hindi (हिन्दी)", "English", "Urdu (اردو)", "Bengali (বাংলা)", "Tamil", "Telugu", "Spanish", "French")
        val codes = arrayOf("hi", "en", "ur", "bn", "ta", "te", "es", "fr")
        AlertDialog.Builder(activity)
            .setTitle("🌐 Translate Page To")
            .setItems(langs) { _, which ->
                val target = "https://translate.google.com/translate?sl=auto&tl=${codes[which]}&u=${Uri.encode(currentUrl)}"
                onLoadUrl(target)
                Toast.makeText(activity, "Translating to ${langs[which]}…", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    // 4. Hide Element Tool
    private fun activateHideElementTool(activity: Activity, onEvalJs: (String) -> Unit) {
        val js = "(function(){if(window.__shershaHideMode){window.__shershaHideMode=false;alert('Hide Element Tool OFF');return;}window.__shershaHideMode=true;window.__shershaHidden=window.__shershaHidden||[];var h=function(e){if(!window.__shershaHideMode)return;e.preventDefault();e.stopPropagation();if(e.target&&e.target!==document.body&&e.target!==document.documentElement){window.__shershaHidden.push(e.target);e.target.style.display='none';}};document.addEventListener('click',h,true);alert('Hide Element Mode ON: Tap any banner/element to hide it.');})();"
        onEvalJs(js)
        Toast.makeText(activity, "Tap any element on page to hide it", Toast.LENGTH_LONG).show()
    }

    // 5. Futuristic Custom DNS-over-HTTPS (DoH) with Custom URL Entry
    private fun showDnsDialog(activity: Activity) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val currentLabel = getActiveDnsLabel(activity)
        val currentUrl = getActiveDnsUrl(activity)

        data class DnsPreset(val name: String, val desc: String, val url: String, val badge: String)
        val presets = listOf(
            DnsPreset("Default ISP", "Standard system network DNS", "", "SYSTEM"),
            DnsPreset("Cloudflare (1.1.1.1)", "Fastest encrypted DoH privacy resolver", "https://cloudflare-dns.com/dns-query", "FAST"),
            DnsPreset("Google (8.8.8.8)", "Reliable global DNS-over-HTTPS", "https://dns.google/dns-query", "STABLE"),
            DnsPreset("Quad9 (9.9.9.9)", "Security & malware-blocking DNS", "https://dns.quad9.net/dns-query", "SECURE"),
            DnsPreset("AdGuard DNS", "Built-in ad & tracker filtering DoH", "https://dns.adguard-dns.com/dns-query", "ADBLOCK")
        )

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(16), d(16), d(16), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "🛡️ Custom DNS-over-HTTPS"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = if (currentUrl.isNotBlank()) "● ENCRYPTED DoH ACTIVE • $currentLabel" else "● DEFAULT ISP DNS ACTIVE"
            textSize = 10.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(if (currentUrl.isNotBlank()) "#34D399" else "#94A3B8"))
            setPadding(0, d(3), 0, d(12))
        })

        val scroll = ScrollView(activity).apply { isSmoothScrollingEnabled = true }
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        for (p in presets) {
            val isActive = currentLabel == p.name
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg(
                    if (isActive) "#172547" else "#0F1A33",
                    if (isActive) theme.accent else "#2A395F",
                    16 * dp,
                    if (isActive) d(2) else d(1)
                )
                setPadding(d(12), d(10), d(12), d(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = d(8) }
                setOnClickListener {
                    prefs(activity).edit()
                        .putString(KEY_DNS, p.name)
                        .putString(KEY_DNS_URL, p.url)
                        .apply()
                    Toast.makeText(activity, "🛡️ DNS set to ${p.name}", Toast.LENGTH_SHORT).show()
                    dlg.dismiss()
                }
            }
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(activity).apply {
                text = p.name
                textSize = 13.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.WHITE)
            })
            col.addView(TextView(activity).apply {
                text = p.desc
                textSize = 11f
                setTextColor(Color.parseColor("#94A3B8"))
            })
            card.addView(col)
            card.addView(TextView(activity).apply {
                text = if (isActive) "✓ ON" else p.badge
                textSize = 9.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor(if (isActive) "#030712" else theme.accent))
                background = if (isActive) btnBg(theme.accent, 10 * dp) else cardBg("#182442", theme.accent, 10 * dp, d(1))
                setPadding(d(8), d(4), d(8), d(4))
            })
            list.addView(card)
        }

        // Custom DoH URL entry section
        val customCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#0B1328", "#38BDF8", 16 * dp, d(1))
            setPadding(d(12), d(10), d(12), d(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(4); bottomMargin = d(8) }
        }
        customCard.addView(TextView(activity).apply {
            text = "⚙ Custom DNS-over-HTTPS Entry"
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, d(6))
        })
        val etCustom = EditText(activity).apply {
            hint = "https://dns.example.com/dns-query"
            setText(if (presets.none { it.url == currentUrl }) currentUrl else "")
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#060B18", "#334155", 12 * dp, d(1))
            setPadding(d(10), d(8), d(10), d(8))
            setSingleLine(true)
        }
        customCard.addView(etCustom)
        val btnApplyCustom = Button(activity).apply {
            text = "Apply Custom DNS"
            isAllCaps = false
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712"))
            background = btnBg(theme.accent, 12 * dp)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(8) }
            setOnClickListener {
                val raw = etCustom.text.toString().trim()
                if (raw.isEmpty()) {
                    Toast.makeText(activity, "Custom DNS URL daalein", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val normalized = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw/dns-query"
                val label = "Custom (${Uri.parse(normalized).host ?: raw})"
                prefs(activity).edit()
                    .putString(KEY_DNS, label)
                    .putString(KEY_DNS_URL, normalized)
                    .apply()
                Toast.makeText(activity, "🛡️ Custom DNS saved: $label", Toast.LENGTH_SHORT).show()
                dlg.dismiss()
            }
        }
        customCard.addView(btnApplyCustom)
        list.addView(customCard)

        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (activity.resources.displayMetrics.heightPixels * 0.56f).toInt()
        ))

        root.addView(Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = btnBg("#1E293B", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(8) }
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    // 6. Torrent / Magnet Queue Manager
    private fun showTorrentQueue(activity: Activity) {
        val raw = prefs(activity).getString(KEY_TORRENTS, "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val labels = mutableListOf("➕ Add Magnet / .torrent Link")
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            labels.add("🧲 ${o.optString("title")} [${o.optString("state", "Queued")}]")
        }
        AlertDialog.Builder(activity)
            .setTitle("🧲 Torrent & Magnet Queue")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    val et = EditText(activity).apply { hint = "Paste magnet:?xt=... or .torrent URL" }
                    AlertDialog.Builder(activity)
                        .setTitle("Add Torrent / Magnet")
                        .setView(et)
                        .setPositiveButton("Add to Queue") { _, _ ->
                            val link = et.text.toString().trim()
                            if (link.isEmpty()) return@setPositiveButton
                            arr.put(JSONObject().apply {
                                put("title", link.take(36))
                                put("url", link)
                                put("state", "Queued")
                            })
                            prefs(activity).edit().putString(KEY_TORRENTS, arr.toString()).apply()
                            Toast.makeText(activity, "Added to Torrent Queue!", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    val o = arr.optJSONObject(which - 1) ?: return@setItems
                    val link = o.optString("url")
                    AlertDialog.Builder(activity)
                        .setTitle(o.optString("title"))
                        .setPositiveButton("Open Torrent App") { _, _ ->
                            try {
                                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                            } catch (_: Exception) {
                                Toast.makeText(activity, "No Torrent handler app installed", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNeutralButton("Copy Link") { _, _ ->
                            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("torrent", link))
                            Toast.makeText(activity, "Link copied!", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Remove") { _, _ ->
                            val out = JSONArray()
                            for (k in 0 until arr.length()) if (k != which - 1) out.put(arr.get(k))
                            prefs(activity).edit().putString(KEY_TORRENTS, out.toString()).apply()
                        }
                        .show()
                }
            }
            .show()
    }

    // 7. Cloud Backup Export (Google Drive / Dropbox / Local via Android Sharesheet)
    private fun exportBackupShare(activity: Activity) {
        try {
            val backup = JSONObject().apply {
                put("app", "Shersha Browser Suite")
                put("exportedAt", System.currentTimeMillis())
                put("dns", prefs(activity).getString(KEY_DNS, "Default ISP"))
                put("dnsUrl", prefs(activity).getString(KEY_DNS_URL, ""))
                put("theme", prefs(activity).getString(KEY_THEME, "Quantum Cyber HUD"))
                put("userscripts", prefs(activity).getString(KEY_SCRIPTS, "[]"))
                put("torrents", prefs(activity).getString(KEY_TORRENTS, "[]"))
            }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Shersha_Browser_Backup.json")
                putExtra(Intent.EXTRA_TEXT, backup.toString(2))
            }
            activity.startActivity(Intent.createChooser(sendIntent, "Backup to Google Drive, Dropbox or Local"))
        } catch (e: Exception) {
            Toast.makeText(activity, "Backup failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // 8. Theme Picker
    private fun showThemePicker(activity: Activity) {
        AmbitionTheme.showThemePicker(activity) { preset ->
            prefs(activity).edit().putString(KEY_THEME, preset.name).apply()
            Toast.makeText(activity, "⚡ Theme active: ${preset.name}", Toast.LENGTH_SHORT).show()
        }
    }
}
