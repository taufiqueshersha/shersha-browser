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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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

    private fun cardBg(hex: String = "#1C2135", radius: Float = 26f) = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = radius
        setStroke(2, Color.parseColor("#2E3654"))
    }

    private fun btnBg(hex: String, radius: Float = 24f) = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = radius
    }

    fun showDashboard(
        activity: Activity,
        currentUrl: String,
        onLoadUrl: (String) -> Unit,
        onEvalJs: (String) -> Unit
    ) {
        val dialog = BottomSheetDialog(activity)
        val scroll = ScrollView(activity).apply {
            setBackgroundColor(Color.parseColor("#111524"))
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 48)
        }

        val title = TextView(activity).apply {
            text = "⚡ Shersha Power Suite"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val sub = TextView(activity).apply {
            text = "Passwords • Userscripts • Translate • Hide Element • Custom DNS • Torrent Queue • Cloud Backup • Themes"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 6, 0, 22)
        }
        root.addView(title)
        root.addView(sub)

        fun addTile(label: String, desc: String, colorHex: String, onClick: () -> Unit) {
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg("#1A1F33", 24f)
                setPadding(28, 22, 28, 22)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, 16) }
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }
            val tv1 = TextView(activity).apply {
                text = label
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(colorHex))
            }
            val tv2 = TextView(activity).apply {
                text = desc
                textSize = 12f
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(0, 4, 0, 0)
            }
            box.addView(tv1)
            box.addView(tv2)
            root.addView(box)
        }

        addTile("🔐 Password Manager & Autofill", "Save logins locally & 1-tap autofill on current website", "#38BDF8") {
            showPasswordManager(activity, currentUrl, onEvalJs)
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
        addTile("🛡️ Custom DNS (DoH)", "Current: ${prefs(activity).getString(KEY_DNS, "Default ISP")}", "#FBBF24") {
            showDnsDialog(activity)
        }
        addTile("☁️ Cloud Backup (Google Drive / Dropbox)", "Export JSON backup via Sharesheet to Drive, Dropbox or PC", "#22D3EE") {
            exportBackupShare(activity)
        }
        addTile("🎨 Start Page & 5 App Icon Themes", "Active preset: ${prefs(activity).getString(KEY_THEME, "Shersha Fire")}", "#EC4899") {
            showThemePicker(activity)
        }

        val closeBtn = Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = btnBg("#334155")
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(closeBtn)
        scroll.addView(root)
        dialog.setContentView(scroll)
        dialog.show()
    }

    // 1. Password Manager with Autofill
    private fun showPasswordManager(activity: Activity, currentUrl: String, onEvalJs: (String) -> Unit) {
        val raw = prefs(activity).getString(KEY_PASSWORDS, "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val labels = mutableListOf("➕ Save New Login", "⚡ Auto-Fill Matching Login")
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            labels.add("🔑 ${o.optString("site")} (${o.optString("user")})")
        }
        AlertDialog.Builder(activity)
            .setTitle("🔐 Password Manager")
            .setItems(labels.toTypedArray()) { _, which ->
                when (which) {
                    0 -> showAddPasswordDialog(activity, currentUrl)
                    1 -> autofillMatchingLogin(activity, currentUrl, arr, onEvalJs)
                    else -> {
                        val o = arr.optJSONObject(which - 2) ?: return@setItems
                        AlertDialog.Builder(activity)
                            .setTitle(o.optString("site"))
                            .setMessage("Username: ${o.optString("user")}\nPassword: ${o.optString("pass")}")
                            .setPositiveButton("Autofill") { _, _ ->
                                injectLoginJs(o.optString("user"), o.optString("pass"), onEvalJs)
                                Toast.makeText(activity, "Autofilled!", Toast.LENGTH_SHORT).show()
                            }
                            .setNeutralButton("Copy Pass") { _, _ ->
                                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("pass", o.optString("pass")))
                                Toast.makeText(activity, "Password copied", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Delete") { _, _ ->
                                val out = JSONArray()
                                for (k in 0 until arr.length()) if (k != which - 2) out.put(arr.get(k))
                                prefs(activity).edit().putString(KEY_PASSWORDS, out.toString()).apply()
                                Toast.makeText(activity, "Deleted", Toast.LENGTH_SHORT).show()
                            }
                            .show()
                    }
                }
            }
            .show()
    }

    private fun showAddPasswordDialog(activity: Activity, currentUrl: String) {
        val host = try { Uri.parse(currentUrl).host ?: "" } catch (_: Exception) { "" }
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        val etSite = EditText(activity).apply { hint = "Website (e.g. example.com)"; setText(host) }
        val etUser = EditText(activity).apply { hint = "Username / Email" }
        val etPass = EditText(activity).apply { hint = "Password" }
        box.addView(etSite); box.addView(etUser); box.addView(etPass)
        AlertDialog.Builder(activity)
            .setTitle("Save Login")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val raw = prefs(activity).getString(KEY_PASSWORDS, "[]") ?: "[]"
                val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
                arr.put(JSONObject().apply {
                    put("site", etSite.text.toString().trim())
                    put("user", etUser.text.toString().trim())
                    put("pass", etPass.text.toString())
                })
                prefs(activity).edit().putString(KEY_PASSWORDS, arr.toString()).apply()
                Toast.makeText(activity, "Login saved securely on device!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun autofillMatchingLogin(activity: Activity, currentUrl: String, arr: JSONArray, onEvalJs: (String) -> Unit) {
        val host = (try { Uri.parse(currentUrl).host ?: "" } catch (_: Exception) { "" }).lowercase()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val site = o.optString("site").lowercase()
            if (site.isNotEmpty() && host.contains(site)) {
                injectLoginJs(o.optString("user"), o.optString("pass"), onEvalJs)
                Toast.makeText(activity, "Autofilled for $site!", Toast.LENGTH_SHORT).show()
                return
            }
        }
        Toast.makeText(activity, "No saved login matches this site", Toast.LENGTH_SHORT).show()
    }

    private fun injectLoginJs(user: String, pass: String, onEvalJs: (String) -> Unit) {
        val uEsc = user.replace("\\", "\\\\").replace("'", "\\'")
        val pEsc = pass.replace("\\", "\\\\").replace("'", "\\'")
        val js = "(function(){var p=document.querySelector('input[type=password]');var u=document.querySelector('input[type=email],input[name*=user i],input[name*=email i],input[type=text]');if(u){u.value='$uEsc';u.dispatchEvent(new Event('input',{bubbles:true}));}if(p){p.value='$pEsc';p.dispatchEvent(new Event('input',{bubbles:true}));}})();"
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

    // 5. Custom DNS (DoH)
    private fun showDnsDialog(activity: Activity) {
        val opts = arrayOf("Default ISP", "Cloudflare (1.1.1.1)", "Google (8.8.8.8)", "Quad9 (9.9.9.9)", "AdGuard DNS")
        val urls = arrayOf("", "https://cloudflare-dns.com/dns-query", "https://dns.google/dns-query", "https://dns.quad9.net/dns-query", "https://dns.adguard-dns.com/dns-query")
        AlertDialog.Builder(activity)
            .setTitle("🛡️ Custom DNS-over-HTTPS")
            .setItems(opts) { _, which ->
                prefs(activity).edit()
                    .putString(KEY_DNS, opts[which])
                    .putString(KEY_DNS_URL, urls[which])
                    .apply()
                Toast.makeText(activity, "DNS set to ${opts[which]}", Toast.LENGTH_SHORT).show()
            }
            .show()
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
                put("theme", prefs(activity).getString(KEY_THEME, "Shersha Fire"))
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

    // 8. Start Page & 5 App Icon Theme Presets
    private fun showThemePicker(activity: Activity) {
        val themes = arrayOf("🔥 Shersha Fire", "⚡ Cyber Neon", "🟣 Royal Purple", "🟢 Emerald Privacy", "🟡 Obsidian Gold")
        AlertDialog.Builder(activity)
            .setTitle("🎨 Select Start Page & Icon Theme")
            .setItems(themes) { _, which ->
                prefs(activity).edit().putString(KEY_THEME, themes[which]).apply()
                Toast.makeText(activity, "Theme saved: ${themes[which]}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }
}
