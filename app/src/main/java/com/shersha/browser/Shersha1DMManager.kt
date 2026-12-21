package com.shersha.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONArray
import java.util.Locale

data class GrabbedItem(
    val url: String,
    val label: String,
    val category: String,
    val ext: String
)

object Shersha1DMManager {

    private val DIRECT_LINK_RE = Regex(
        """^https?://[^\s]+\.(mp4|webm|mkv|mov|m4v|avi|flv|m3u8|mp3|m4a|aac|ogg|opus|pdf|zip|rar|7z|apk|docx?|xlsx?|pptx?)(\?.*|#.*)?$""",
        RegexOption.IGNORE_CASE
    )

    const val GRAB_PAGE_MEDIA_JS: String = "(function(){" +
        "try{" +
        "var out=[];var seen={};" +
        "function add(raw,label,cat,ext){" +
        "if(!raw||typeof raw!=='string')return;" +
        "if(raw.indexOf('blob:')===0||raw.indexOf('data:')===0)return;" +
        "var u=raw;try{u=new URL(raw,location.href).href;}catch(e){return;}" +
        "if(u.indexOf('http')!==0)return;" +
        "if(seen[u])return;seen[u]=1;" +
        "out.push({url:u,label:(label||u.split('/').pop().split('?')[0]||'file').slice(0,58),cat:cat,ext:ext});" +
        "}" +
        "function extOf(u){var p=u.split('?')[0].split('#')[0];var i=p.lastIndexOf('.');return i>=0?p.slice(i+1).toLowerCase():'';}" +
        "document.querySelectorAll('video').forEach(function(v){add(v.currentSrc||v.src,'Video ('+(v.videoHeight||'?')+'p)','video',extOf(v.currentSrc||v.src||'mp4')||'mp4');v.querySelectorAll('source').forEach(function(s){add(s.src,'Video Source','video',extOf(s.src)||'mp4');});});" +
        "document.querySelectorAll('audio').forEach(function(a){add(a.currentSrc||a.src,'Audio','audio',extOf(a.currentSrc||a.src||'mp3')||'mp3');a.querySelectorAll('source').forEach(function(s){add(s.src,'Audio Source','audio',extOf(s.src)||'mp3');});});" +
        "document.querySelectorAll('a[href]').forEach(function(a){" +
        "var h=a.getAttribute('href')||'';var e=extOf(h);var t=(a.innerText||'').trim();" +
        "if(/^(mp4|webm|mkv|mov|m4v|avi|flv|m3u8)$/.test(e))add(h,t||'Video','video',e);" +
        "else if(/^(mp3|m4a|aac|ogg|opus|wav)$/.test(e))add(h,t||'Audio','audio',e);" +
        "else if(/^(pdf|docx?|xlsx?|pptx?|txt|csv)$/.test(e))add(h,t||'Document','docs',e);" +
        "else if(/^(zip|rar|7z|tar|gz|apk)$/.test(e))add(h,t||'Archive','zip',e);" +
        "});" +
        "document.querySelectorAll('img[src]').forEach(function(im){" +
        "var w=im.naturalWidth||im.width||0;var h=im.naturalHeight||im.height||0;" +
        "if(w>=180&&h>=120){var e=extOf(im.src)||'jpg';add(im.src,im.alt||('Image '+w+'x'+h),'images',e);}" +
        "});" +
        "return JSON.stringify(out.slice(0,80));" +
        "}catch(e){return '[]';}" +
        "})();"

    fun isWifiConnected(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val net = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(net) ?: return false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } else {
                @Suppress("DEPRECATION")
                val info = cm.activeNetworkInfo ?: return false
                @Suppress("DEPRECATION")
                info.isConnected && info.type == ConnectivityManager.TYPE_WIFI
            }
        } catch (_: Exception) {
            true
        }
    }

    private fun makeBg(ctx: Context, hex: String, radiusDp: Float, strokeHex: String? = null): GradientDrawable {
        val d = ctx.resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(hex))
            cornerRadius = radiusDp * d
            if (strokeHex != null) setStroke((1 * d).toInt(), Color.parseColor(strokeHex))
        }
    }

    private fun categoryOf(rec: DownloadRecord): String {
        val lowName = rec.title.lowercase(Locale.US)
        val lowMime = rec.mimeType.lowercase(Locale.US)
        return when {
            lowMime.startsWith("video/") || Regex("""\.(mp4|webm|mkv|mov|m4v|avi|flv|m3u8|ts)$""").containsMatchIn(lowName) -> "video"
            lowMime.startsWith("audio/") || Regex("""\.(mp3|m4a|aac|ogg|opus|wav)$""").containsMatchIn(lowName) -> "audio"
            lowMime.startsWith("image/") || Regex("""\.(jpg|jpeg|png|webp|gif|svg)$""").containsMatchIn(lowName) -> "images"
            Regex("""\.(pdf|docx?|xlsx?|pptx?|txt|csv)$""").containsMatchIn(lowName) || lowMime.contains("pdf") -> "docs"
            Regex("""\.(zip|rar|7z|tar|gz|apk)$""").containsMatchIn(lowName) -> "zip"
            else -> "other"
        }
    }

    private fun mimeForExt(ext: String): String {
        return when (ext.lowercase(Locale.US)) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "ogg", "opus" -> "audio/ogg"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "application/octet-stream"
        }
    }

    private fun formatBytes(b: Long): String {
        if (b <= 0L) return "0 B"
        val kb = b / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun checkClipboardForSmartDownload(
        activity: Activity,
        prefs: PrivacyPrefs,
        onStartDownload: (url: String, filename: String, mime: String, referer: String) -> Unit
    ) {
        if (!prefs.smartClipboardDownload) return
        try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            val clip = cm.primaryClip ?: return
            if (clip.itemCount <= 0) return
            val raw = clip.getItemAt(0).text?.toString()?.trim() ?: return
            if (raw.length > 1000 || raw == prefs.lastClipboardPromptUrl) return
            if (!DIRECT_LINK_RE.matches(raw)) return
            prefs.lastClipboardPromptUrl = raw

            val uri = Uri.parse(raw)
            val guessName = uri.lastPathSegment?.takeIf { it.isNotBlank() }?.take(60) ?: "Shersha_Download"
            val ext = guessName.substringAfterLast(".", "mp4").lowercase(Locale.US)

            AlertDialog.Builder(activity)
                .setTitle("1DM Smart Download")
                .setMessage("Clipboard me downloadable link mila:\n\n$guessName\n\nKya aap 32x Turbo download shuru karna chahte hain?")
                .setPositiveButton("Download") { _, _ ->
                    onStartDownload(raw, guessName, mimeForExt(ext), "")
                }
                .setNegativeButton("Ignore", null)
                .show()
        } catch (_: Exception) {
        }
    }

    fun showAddUrlDialog(
        activity: Activity,
        referer: String,
        onStartDownload: (url: String, filename: String, mime: String, referer: String) -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * d).toInt(), (12 * d).toInt(), (18 * d).toInt(), (6 * d).toInt())
        }
        val etUrl = EditText(activity).apply {
            hint = "https://example.com/video.mp4"
            setSingleLine(true)
        }
        val etName = EditText(activity).apply {
            hint = "Optional file name (e.g. movie.mp4)"
            setSingleLine(true)
        }
        box.addView(etUrl)
        box.addView(etName)

        // Pre-fill from clipboard if it's an http link
        try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
            if (clipText.startsWith("http://") || clipText.startsWith("https://")) {
                etUrl.setText(clipText)
            }
        } catch (_: Exception) {}

        AlertDialog.Builder(activity)
            .setTitle("+ Add Download URL (32x Turbo)")
            .setView(box)
            .setPositiveButton("Start Download") { _, _ ->
                val rawUrl = etUrl.text?.toString()?.trim() ?: ""
                if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) {
                    Toast.makeText(activity, "Valid http:// ya https:// URL daalo", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val customName = etName.text?.toString()?.trim().orEmpty()
                val guessed = try { Uri.parse(rawUrl).lastPathSegment } catch (_: Exception) { null }
                val finalName = customName.ifBlank { guessed?.takeIf { it.isNotBlank() } ?: "Shersha_${System.currentTimeMillis()}.mp4" }
                    .replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
                val ext = finalName.substringAfterLast(".", "mp4")
                onStartDownload(rawUrl, finalName, mimeForExt(ext), referer)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showWebsiteGrabber(
        activity: Activity,
        tab: BrowserTab?,
        onStartDownload: (url: String, filename: String, mime: String, referer: String) -> Unit
    ) {
        if (tab == null || tab.isHome) {
            Toast.makeText(activity, "Pehle koi website open karo.", Toast.LENGTH_SHORT).show()
            return
        }
        if (tab.isGeckoMode) {
            Toast.makeText(activity, "Website Grabber Standard WebView mode me kaam karta hai.", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(activity, "Scanning webpage for videos, audio, docs & images…", Toast.LENGTH_SHORT).show()
        tab.webView.evaluateJavascript(GRAB_PAGE_MEDIA_JS) { raw ->
            val items = mutableListOf<GrabbedItem>()
            // Also include any sniffed videos already found in tab.detectedVideos
            tab.detectedVideos.forEach { v ->
                val cat = if (v.ext in listOf("mp3", "m4a", "aac", "ogg", "opus")) "audio" else "video"
                items.add(GrabbedItem(v.url, v.quality, cat, if (v.ext == "m3u8") "mp4" else v.ext))
            }
            try {
                val cleaned = raw?.trim()?.removePrefix("\"")?.removeSuffix("\"")
                    ?.replace("\\\"", "\"")?.replace("\\\\", "\\") ?: "[]"
                val arr = JSONArray(cleaned)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val u = o.optString("url")
                    if (u.isNotBlank() && items.none { it.url == u }) {
                        items.add(
                            GrabbedItem(
                                url = u,
                                label = o.optString("label", "file"),
                                category = o.optString("cat", "other"),
                                ext = o.optString("ext", "mp4")
                            )
                        )
                    }
                }
            } catch (_: Exception) {}

            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (items.isEmpty()) {
                    AlertDialog.Builder(activity)
                        .setTitle("Website Grabber")
                        .setMessage("Is webpage par abhi koi video, audio, PDF, ya high-res image nahi mila.\n\nAgar video site hai to video ko ek baar Play karke dobara scan karo.")
                        .setPositiveButton("OK", null)
                        .show()
                    return@runOnUiThread
                }
                presentGrabberSheet(activity, tab.title, tab.url, items, onStartDownload)
            }
        }
    }

    private fun presentGrabberSheet(
        activity: Activity,
        pageTitle: String,
        referer: String,
        items: List<GrabbedItem>,
        onStartDownload: (url: String, filename: String, mime: String, referer: String) -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        val dialog = BottomSheetDialog(activity)
        val selected = mutableSetOf<Int>()
        items.indices.forEach { if (items[it].category == "video" || items[it].category == "audio") selected.add(it) }
        if (selected.isEmpty()) items.indices.take(5).forEach { selected.add(it) }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = makeBg(activity, "#0F111A", 20f, "#2C3147")
            setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (18 * d).toInt())
        }
        root.addView(TextView(activity).apply {
            text = "Website Grabber (${items.size} items)"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
        })
        root.addView(TextView(activity).apply {
            text = pageTitle.take(48)
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, (3 * d).toInt(), 0, (10 * d).toInt())
        })

        val btnDlSelected = Button(activity).apply {
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = makeBg(activity, "#FF5500", 10f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (42 * d).toInt()).apply {
                topMargin = (10 * d).toInt()
            }
        }
        fun refreshBtnText() {
            btnDlSelected.text = "Download Selected (${selected.size})"
        }
        refreshBtnText()

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val checkBoxes = mutableListOf<Pair<Int, CheckBox>>()
        items.forEachIndexed { idx, it ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeBg(activity, "#1C2032", 10f, "#2C3147")
                setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (6 * d).toInt()
                }
            }
            val cb = CheckBox(activity).apply {
                isChecked = selected.contains(idx)
                setOnCheckedChangeListener { _, chk ->
                    if (chk) selected.add(idx) else selected.remove(idx)
                    refreshBtnText()
                }
            }
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(activity).apply {
                text = it.label
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#F1F5F9"))
                maxLines = 1
            })
            col.addView(TextView(activity).apply {
                text = "${it.category.uppercase(Locale.US)} • .${it.ext.uppercase(Locale.US)}"
                textSize = 10.5f
                setTextColor(Color.parseColor("#38BDF8"))
            })
            row.addView(cb)
            row.addView(col)
            row.setOnClickListener { cb.toggle() }
            checkBoxes.add(idx to cb)
            listBox.addView(row)
        }

        val topBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).toInt()
            }
        }
        topBtns.addView(Button(activity).apply {
            text = "Select All"
            isAllCaps = false
            textSize = 11.5f
            setTextColor(Color.WHITE)
            background = makeBg(activity, "#1E293B", 8f, "#475569")
            layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f).apply { marginEnd = (6 * d).toInt() }
            setOnClickListener {
                checkBoxes.forEach { (i, cb) -> cb.isChecked = true; selected.add(i) }
                refreshBtnText()
            }
        })
        topBtns.addView(Button(activity).apply {
            text = "Clear All"
            isAllCaps = false
            textSize = 11.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = makeBg(activity, "#1E293B", 8f, "#475569")
            layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f)
            setOnClickListener {
                checkBoxes.forEach { (_, cb) -> cb.isChecked = false }
                selected.clear()
                refreshBtnText()
            }
        })
        root.addView(topBtns)

        root.addView(ScrollView(activity).apply {
            addView(listBox)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (300 * d).toInt())
        })

        btnDlSelected.setOnClickListener {
            if (selected.isEmpty()) {
                Toast.makeText(activity, "Kam se kam 1 item select karo", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            dialog.dismiss()
            selected.forEach { idx ->
                val it = items[idx]
                val safe = it.label.replace(Regex("""[^a-zA-Z0-9._-]"""), "_").take(36).ifBlank { "shersha_item" }
                val fname = if (safe.lowercase(Locale.US).endsWith(".${it.ext.lowercase(Locale.US)}")) safe else "${safe}.${it.ext}"
                onStartDownload(it.url, fname, mimeForExt(it.ext), referer)
            }
            Toast.makeText(activity, "Queued ${selected.size} download(s)!", Toast.LENGTH_SHORT).show()
        }
        root.addView(btnDlSelected)
        dialog.setContentView(root)
        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.show()
    }

    fun showDashboard(
        activity: Activity,
        prefs: PrivacyPrefs,
        tab: BrowserTab?,
        userAgent: String,
        onStartDownload: (url: String, filename: String, mime: String, referer: String) -> Unit,
        onRefreshExpiredLink: (pageUrl: String) -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        val dialog = BottomSheetDialog(activity)
        var currentCat = "all"

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = makeBg(activity, "#0F111A", 20f, "#2C3147")
            setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (18 * d).toInt())
        }

        // Header
        root.addView(TextView(activity).apply {
            text = "Shersha 1DM Command Center"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
        })
        root.addView(TextView(activity).apply {
            text = "Smart +URL • Batch Grabber • Categories • Wi-Fi Only • Expired Link Refresh"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, (3 * d).toInt(), 0, (10 * d).toInt())
        })

        // Top quick actions: +URL | Grab Page Media
        val actionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).toInt()
            }
        }
        actionRow.addView(Button(activity).apply {
            text = "+ Add URL"
            isAllCaps = false
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = makeBg(activity, "#FF5500", 10f)
            layoutParams = LinearLayout.LayoutParams(0, (38 * d).toInt(), 1f).apply { marginEnd = (6 * d).toInt() }
            setOnClickListener {
                dialog.dismiss()
                showAddUrlDialog(activity, tab?.url.orEmpty(), onStartDownload)
            }
        })
        actionRow.addView(Button(activity).apply {
            text = "Website Grabber"
            isAllCaps = false
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = makeBg(activity, "#0284C7", 10f)
            layoutParams = LinearLayout.LayoutParams(0, (38 * d).toInt(), 1f)
            setOnClickListener {
                dialog.dismiss()
                showWebsiteGrabber(activity, tab, onStartDownload)
            }
        })
        root.addView(actionRow)

        // Switches row: Wi-Fi Only + Smart Clipboard
        val togglesCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = makeBg(activity, "#1C2032", 12f, "#2C3147")
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (10 * d).toInt()
            }
        }
        val swWifi = Switch(activity).apply {
            text = "Wi-Fi Only Downloads"
            textSize = 12.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = prefs.wifiOnlyDownloads
            setOnCheckedChangeListener { _, chk -> prefs.wifiOnlyDownloads = chk }
        }
        val swClip = Switch(activity).apply {
            text = "Smart Clipboard Link Detect"
            textSize = 12.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = prefs.smartClipboardDownload
            setOnCheckedChangeListener { _, chk -> prefs.smartClipboardDownload = chk }
        }
        togglesCard.addView(swWifi)
        togglesCard.addView(swClip)
        root.addView(togglesCard)

        // Category chips
        val catRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).toInt()
            }
        }
        val cats = listOf("all" to "All", "video" to "Video", "audio" to "Audio", "docs" to "Docs", "images" to "Img", "zip" to "ZIP")
        val catBtns = mutableListOf<Pair<String, Button>>()
        val dlListBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        fun renderDownloads() {
            dlListBox.removeAllViews()
            val all = prefs.getDownloads().sortedByDescending { it.timestamp }
            val filtered = if (currentCat == "all") all else all.filter { categoryOf(it) == currentCat }
            if (filtered.isEmpty()) {
                dlListBox.addView(TextView(activity).apply {
                    text = "Is category me koi download nahi hai."
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    background = makeBg(activity, "#1C2032", 10f, "#334155")
                    setPadding((12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt())
                })
                return
            }

            filtered.forEach { rec ->
                val cat = categoryOf(rec).uppercase(Locale.US)
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = makeBg(activity, "#1C2032", 12f, "#2C3147")
                    setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (8 * d).toInt()
                    }
                }
                val top = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(TextView(activity).apply {
                    text = cat.take(5)
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = makeBg(activity, when (cat) {
                        "VIDEO" -> "#FF5500"
                        "AUDIO" -> "#6366F1"
                        "DOCS" -> "#0284C7"
                        "IMAGES" -> "#059669"
                        "ZIP" -> "#D97706"
                        else -> "#334155"
                    }, 6f)
                    layoutParams = LinearLayout.LayoutParams((46 * d).toInt(), (26 * d).toInt()).apply { marginEnd = (8 * d).toInt() }
                })
                val col = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(activity).apply {
                    text = rec.title
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#F1F5F9"))
                    maxLines = 1
                })
                val sizeStr = if (rec.totalBytes > 0) "${formatBytes(rec.bytesDownloaded)} / ${formatBytes(rec.totalBytes)}" else formatBytes(rec.bytesDownloaded)
                col.addView(TextView(activity).apply {
                    text = "${rec.status} • $sizeStr"
                    textSize = 10.5f
                    setTextColor(Color.parseColor(if (rec.isDone) "#34D399" else "#FBBF24"))
                    maxLines = 1
                })
                top.addView(col)
                card.addView(top)

                val pb = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = rec.progress.coerceIn(0, 100)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (6 * d).toInt()).apply {
                        topMargin = (6 * d).toInt()
                        bottomMargin = (6 * d).toInt()
                    }
                }
                card.addView(pb)

                val btns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                if (!rec.isDone) {
                    btns.addView(Button(activity).apply {
                        text = if (rec.isPaused) "Resume" else "Pause"
                        isAllCaps = false
                        textSize = 11f
                        setTextColor(Color.WHITE)
                        background = makeBg(activity, if (rec.isPaused) "#059669" else "#334155", 8f)
                        layoutParams = LinearLayout.LayoutParams(0, (32 * d).toInt(), 1f).apply { marginEnd = (6 * d).toInt() }
                        setOnClickListener {
                            if (rec.isPaused) {
                                FileDownloader.resumeDownload(activity.applicationContext, prefs, rec, userAgent)
                            } else {
                                FileDownloader.pauseDownload(prefs, rec.id)
                            }
                            renderDownloads()
                        }
                    })
                }
                if (!rec.isDone && rec.pageUrl.startsWith("http")) {
                    btns.addView(Button(activity).apply {
                        text = "Refresh Link"
                        isAllCaps = false
                        textSize = 11f
                        setTextColor(Color.WHITE)
                        background = makeBg(activity, "#0284C7", 8f)
                        layoutParams = LinearLayout.LayoutParams(0, (32 * d).toInt(), 1f)
                        setOnClickListener {
                            dialog.dismiss()
                            onRefreshExpiredLink(rec.pageUrl)
                        }
                    })
                }
                val isVideoFile = rec.mimeType.startsWith("video/") ||
                    Regex("\\.(mp4|mkv|webm|mov|m4v|ts|flv)$", RegexOption.IGNORE_CASE).containsMatchIn(rec.title)
                if (rec.isDone && isVideoFile && rec.uriString.isNotBlank()) {
                    btns.addView(Button(activity).apply {
                        text = "Fix / Remux (Audio+Video)"
                        isAllCaps = false
                        textSize = 11f
                        setTextColor(Color.WHITE)
                        background = makeBg(activity, "#7C3AED", 8f)
                        layoutParams = LinearLayout.LayoutParams(0, (32 * d).toInt(), 1f)
                        setOnClickListener {
                            Toast.makeText(activity, "Remuxing video for smooth playback & audio…", Toast.LENGTH_SHORT).show()
                            FileDownloader.remuxExistingDownload(activity.applicationContext, prefs, rec) { ok, msg ->
                                activity.runOnUiThread {
                                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                                    renderDownloads()
                                }
                            }
                            renderDownloads()
                        }
                    })
                }
                if (btns.childCount > 0) card.addView(btns)
                dlListBox.addView(card)
            }
        }

        fun refreshCats() {
            catBtns.forEach { (k, b) ->
                val act = k == currentCat
                b.background = makeBg(activity, if (act) "#FF5500" else "#1E2235", 99f, if (act) "#FF7A33" else "#334155")
                b.setTextColor(if (act) Color.WHITE else Color.parseColor("#CBD5E1"))
            }
        }
        cats.forEach { (k, lbl) ->
            val b = Button(activity).apply {
                text = lbl
                isAllCaps = false
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, (30 * d).toInt(), 1f).apply { marginEnd = (4 * d).toInt() }
                setOnClickListener {
                    currentCat = k
                    refreshCats()
                    renderDownloads()
                }
            }
            catBtns.add(k to b)
            catRow.addView(b)
        }
        refreshCats()
        root.addView(catRow)

        root.addView(ScrollView(activity).apply {
            isNestedScrollingEnabled = true
            isSmoothScrollingEnabled = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
            isVerticalScrollBarEnabled = true
            addView(dlListBox)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (300 * d).toInt()).apply {
                bottomMargin = (8 * d).toInt()
            }
        })

        // Batch controls: Pause All | Resume All | Clear Done
        val batchRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        batchRow.addView(Button(activity).apply {
            text = "Pause All"
            isAllCaps = false
            textSize = 11.5f
            setTextColor(Color.WHITE)
            background = makeBg(activity, "#334155", 8f)
            layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f).apply { marginEnd = (6 * d).toInt() }
            setOnClickListener {
                prefs.getDownloads().filter { !it.isDone && !it.isPaused }.forEach {
                    FileDownloader.pauseDownload(prefs, it.id)
                }
                renderDownloads()
            }
        })
        batchRow.addView(Button(activity).apply {
            text = "Resume All"
            isAllCaps = false
            textSize = 11.5f
            setTextColor(Color.WHITE)
            background = makeBg(activity, "#059669", 8f)
            layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f).apply { marginEnd = (6 * d).toInt() }
            setOnClickListener {
                prefs.getDownloads().filter { !it.isDone && it.isPaused }.forEach {
                    FileDownloader.resumeDownload(activity.applicationContext, prefs, it, userAgent)
                }
                renderDownloads()
            }
        })
        batchRow.addView(Button(activity).apply {
            text = "Clear Done"
            isAllCaps = false
            textSize = 11.5f
            setTextColor(Color.parseColor("#F87171"))
            background = makeBg(activity, "#1E2235", 8f, "#334155")
            layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f)
            setOnClickListener {
                val keep = prefs.getDownloads().filter { !it.isDone }
                prefs.saveAllDownloads(keep)
                renderDownloads()
            }
        })
        root.addView(batchRow)

        renderDownloads()
        dialog.setContentView(root)
        dialog.show()
    }
}

