package com.shersha.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Environment
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.webkit.MimeTypeMap
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ShershaReaderAndDownloads {

    private const val PREF_WS = "shersha_tab_workspaces_prefs"
    private const val KEY_WS = "saved_workspaces_json"

    private fun wsPrefs(ctx: Context) = ctx.getSharedPreferences(PREF_WS, Context.MODE_PRIVATE)

    // ── 1. Distraction-Free AI Reading Mode + 4-Bullet Summary + Voice Studio TTS ──
    fun showReadingModeDialog(
        activity: Activity,
        webView: WebView?,
        fallbackTitle: String = "",
        fallbackUrl: String = ""
    ) {
        if (webView == null) {
            Toast.makeText(activity, "Open an article webpage first", Toast.LENGTH_SHORT).show()
            return
        }
        val js = "(function(){var a=document.querySelector('article')||document.querySelector('main')||document.body;var t=(a&&a.innerText?a.innerText:'').replace(/\\n{3,}/g,'\\n\\n').trim();return JSON.stringify({title:document.title||'',text:t.slice(0,12000)});})();"
        webView.evaluateJavascript(js) { raw ->
            activity.runOnUiThread {
                var title = fallbackTitle.ifBlank { "Article Reader" }
                var bodyText = ""
                try {
                    val unquoted = if (raw != null && raw.startsWith("\"")) {
                        org.json.JSONTokener(raw).nextValue().toString()
                    } else raw ?: "{}"
                    val obj = JSONObject(unquoted)
                    title = obj.optString("title", title).ifBlank { title }
                    bodyText = obj.optString("text", "").trim()
                } catch (_: Exception) {}

                if (bodyText.length < 40) {
                    Toast.makeText(activity, "Is page par readable article text nahi mila", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                openReaderSheet(activity, title, fallbackUrl, bodyText)
            }
        }
    }

    private fun buildFourBulletSummary(text: String): String {
        val sentences = text
            .replace("\n", " ")
            .split(Regex("(?<=[.!?।])\\s+"))
            .map { it.trim() }
            .filter { it.length in 35..240 }
        if (sentences.isEmpty()) return "• " + text.take(220)
        val picked = mutableListOf<String>()
        picked.add(sentences.first())
        val step = (sentences.size / 4).coerceAtLeast(1)
        var i = step
        while (i < sentences.size && picked.size < 4) {
            val s = sentences[i]
            if (s !in picked) picked.add(s)
            i += step
        }
        return picked.joinToString("\n\n") { "• $it" }
    }

    private fun openReaderSheet(activity: Activity, title: String, url: String, fullText: String) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val cfg = ShershaThemeEngine.resolveTheme(activity)

        var fontSizeSp = 15.5f
        var readerBgHex = "#0B1120"
        var readerFgHex = "#E2E8F0"
        var showingSummary = false

        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(16), d(16), d(14))
            background = ShershaThemeEngine.makeGlassDrawable(Color.parseColor(readerBgHex), cfg.accentColor, d(22).toFloat(), 3)
        }

        val titleTv = TextView(activity).apply {
            text = title
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(readerFgHex))
            maxLines = 2
        }
        val metaTv = TextView(activity).apply {
            val wordCount = fullText.split(Regex("\\s+")).size
            val mins = (wordCount / 200).coerceAtLeast(1)
            text = "📖 Reading Mode • ~$mins min read ($wordCount words)"
            textSize = 11.5f
            setTextColor(cfg.accentColor)
            setPadding(0, d(2), 0, d(8))
        }
        root.addView(titleTv)
        root.addView(metaTv)

        val bodyTv = TextView(activity).apply {
            text = fullText
            textSize = fontSizeSp
            setLineSpacing(d(4).toFloat(), 1.2f)
            setTextColor(Color.parseColor(readerFgHex))
            setTextIsSelectable(true)
        }

        fun applyReaderPalette(bg: String, fg: String) {
            readerBgHex = bg
            readerFgHex = fg
            root.background = ShershaThemeEngine.makeGlassDrawable(Color.parseColor(bg), cfg.accentColor, d(22).toFloat(), 3)
            titleTv.setTextColor(Color.parseColor(fg))
            bodyTv.setTextColor(Color.parseColor(fg))
        }

        val controls = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, d(8))
        }
        fun mkChip(label: String, onClick: () -> Unit) = Button(activity).apply {
            text = label
            textSize = 10.5f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(10).toFloat(), 1)
            setPadding(d(8), d(2), d(8), d(2))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, d(32)).apply { marginEnd = d(5) }
            setOnClickListener { onClick() }
        }
        controls.addView(mkChip("🌙") { applyReaderPalette("#0B1120", "#E2E8F0") })
        controls.addView(mkChip("📜") { applyReaderPalette("#F4ECD8", "#3B2F2F") })
        controls.addView(mkChip("☀") { applyReaderPalette("#FFFFFF", "#0F172A") })
        controls.addView(mkChip("A-") {
            fontSizeSp = (fontSizeSp - 1.5f).coerceAtLeast(12f)
            bodyTv.textSize = fontSizeSp
        })
        controls.addView(mkChip("A+") {
            fontSizeSp = (fontSizeSp + 1.5f).coerceAtMost(24f)
            bodyTv.textSize = fontSizeSp
        })
        val sumBtn = mkChip("⚡ 4-Bullet Summary") {
            showingSummary = !showingSummary
            bodyTv.text = if (showingSummary) buildFourBulletSummary(fullText) else fullText
        }
        controls.addView(sumBtn)
        val hs = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        hs.addView(controls)
        root.addView(hs)

        val scroll = ScrollView(activity)
        scroll.addView(bodyTv)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottomRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, d(10), 0, 0)
        }
        bottomRow.addView(Button(activity).apply {
            text = "🔊 Listen (Pro Voice)"
            textSize = 12f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#0B1120"))
            background = ShershaThemeEngine.makeGlassDrawable(Color.parseColor("#34D399"), Color.parseColor("#34D399"), d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(0, d(40), 1f).apply { marginEnd = d(6) }
            setOnClickListener {
                val speakSource = if (showingSummary) buildFourBulletSummary(fullText) else "$title. $fullText"
                ShershaAiAssistant.speakExternal(activity, speakSource)
                Toast.makeText(activity, "🔊 Playing with ${ShershaAiAssistant.getTtsPreset(activity)} voice", Toast.LENGTH_SHORT).show()
            }
        })
        bottomRow.addView(Button(activity).apply {
            text = "⏹ Stop"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(d(76), d(40)).apply { marginEnd = d(6) }
            setOnClickListener { ShershaAiAssistant.stopSpeakingExternal() }
        })
        bottomRow.addView(Button(activity).apply {
            text = "Close"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(d(74), d(40))
            setOnClickListener { dlg.dismiss() }
        })
        root.addView(bottomRow)

        dlg.setOnDismissListener { ShershaAiAssistant.stopSpeakingExternal() }
        dlg.setContentView(root)
        val dm = activity.resources.displayMetrics
        dlg.window?.setLayout((dm.widthPixels * 0.94).toInt(), (dm.heightPixels * 0.86).toInt())
        dlg.show()
    }

    // ── 2. Smart Download Manager with Auto-Categorization ──
    private fun categorizeFile(f: File): String {
        val ext = f.extension.lowercase(Locale.US)
        return when (ext) {
            "pdf" -> "PDFs"
            "jpg", "jpeg", "png", "webp", "gif", "bmp" -> "Images"
            "mp4", "mkv", "avi", "mov", "webm", "3gp" -> "Videos"
            "doc", "docx", "txt", "xls", "xlsx", "csv", "ppt", "pptx", "mht" -> "Docs"
            "zip", "rar", "7z", "tar", "gz", "apk" -> "Archives"
            else -> "Others"
        }
    }

    private fun humanSize(bytes: Long): String {
        val df = DecimalFormat("#.##")
        return when {
            bytes >= 1024L * 1024L -> "${df.format(bytes / (1024.0 * 1024.0))} MB"
            bytes >= 1024L -> "${df.format(bytes / 1024.0)} KB"
            else -> "$bytes B"
        }
    }

    private fun collectDownloadedFiles(): List<File> {
        val found = mutableListOf<File>()
        val roots = listOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ShershaAI"),
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "ShershaAI")
        )
        roots.forEach { dir ->
            try {
                if (dir.exists() && dir.isDirectory) {
                    dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.let { found.addAll(it) }
                }
            } catch (_: Exception) {}
        }
        return found.distinctBy { it.absolutePath }.sortedByDescending { it.lastModified() }.take(120)
    }

    fun showSmartDownloadsDialog(activity: Activity, initialCategory: String = "All") {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val cfg = ShershaThemeEngine.resolveTheme(activity)
        val allFiles = collectDownloadedFiles()
        val categories = listOf("All", "PDFs", "Images", "Videos", "Docs", "Archives")

        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(16), d(16), d(14))
            background = ShershaThemeEngine.makeGlassDrawable(cfg.glassSurfaceColor, cfg.accentColor, d(22).toFloat(), 3)
        }
        root.addView(TextView(activity).apply {
            text = "📂 Smart Downloads (Auto-Sorted)"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.textPrimary)
        })
        root.addView(TextView(activity).apply {
            text = "${allFiles.size} file(s) sorted into PDFs, Images, Videos, Docs & Archives"
            textSize = 11.5f
            setTextColor(cfg.accentColor)
            setPadding(0, d(2), 0, d(8))
        })

        val catRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val hs = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        hs.addView(catRow)
        categories.forEach { cat ->
            val cnt = if (cat == "All") allFiles.size else allFiles.count { categorizeFile(it) == cat }
            val active = initialCategory == cat
            catRow.addView(Button(activity).apply {
                text = "$cat ($cnt)"
                textSize = 11f
                isAllCaps = false
                setTextColor(if (active) Color.parseColor("#0B1120") else Color.WHITE)
                background = ShershaThemeEngine.makeGlassDrawable(
                    if (active) cfg.accentColor else cfg.cardSurfaceColor,
                    cfg.strokeColor,
                    d(12).toFloat(),
                    1
                )
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, d(32)).apply { marginEnd = d(5) }
                setOnClickListener {
                    dlg.dismiss()
                    showSmartDownloadsDialog(activity, cat)
                }
            })
        }
        root.addView(hs)

        val scroll = ScrollView(activity).apply { setPadding(0, d(8), 0, 0) }
        val listCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listCol)

        val filtered = if (initialCategory == "All") allFiles else allFiles.filter { categorizeFile(it) == initialCategory }
        if (filtered.isEmpty()) {
            listCol.addView(TextView(activity).apply {
                text = "Is category mein abhi koi file nahi mili."
                textSize = 12.5f
                setTextColor(cfg.textSecondary)
                setPadding(d(8), d(18), d(8), d(18))
                gravity = Gravity.CENTER
            })
        } else {
            val sdf = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
            filtered.forEach { file ->
                val cat = categorizeFile(file)
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(d(12), d(10), d(12), d(10))
                    background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(14).toFloat(), 1)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = d(7)
                    }
                }
                card.addView(TextView(activity).apply {
                    text = file.name
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(cfg.textPrimary)
                    maxLines = 2
                })
                card.addView(TextView(activity).apply {
                    text = "$cat • ${humanSize(file.length())} • ${sdf.format(Date(file.lastModified()))}"
                    textSize = 11f
                    setTextColor(cfg.textSecondary)
                    setPadding(0, d(2), 0, d(6))
                })
                val act = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                act.addView(Button(activity).apply {
                    text = "Open"
                    textSize = 11f
                    isAllCaps = false
                    setTextColor(Color.parseColor("#0B1120"))
                    background = ShershaThemeEngine.makeGlassDrawable(Color.parseColor("#34D399"), Color.parseColor("#34D399"), d(10).toFloat(), 1)
                    layoutParams = LinearLayout.LayoutParams(0, d(32), 1f).apply { marginEnd = d(6) }
                    setOnClickListener {
                        try {
                            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
                            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.US)) ?: "*/*"
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, mime)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            activity.startActivity(intent)
                        } catch (_: Exception) {
                            Toast.makeText(activity, "No app available to open this file", Toast.LENGTH_SHORT).show()
                        }
                    }
                })
                act.addView(Button(activity).apply {
                    text = "Share"
                    textSize = 11f
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    background = ShershaThemeEngine.makeGlassDrawable(cfg.glassSurfaceColor, cfg.strokeColor, d(10).toFloat(), 1)
                    layoutParams = LinearLayout.LayoutParams(0, d(32), 1f)
                    setOnClickListener {
                        try {
                            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
                            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.US)) ?: "*/*"
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = mime
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            activity.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
                        } catch (_: Exception) {
                            Toast.makeText(activity, "Could not share file", Toast.LENGTH_SHORT).show()
                        }
                    }
                })
                card.addView(act)
                listCol.addView(card)
            }
        }

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(40)).apply { topMargin = d(8) }
            setOnClickListener { dlg.dismiss() }
        })

        dlg.setContentView(root)
        val dm = activity.resources.displayMetrics
        dlg.window?.setLayout((dm.widthPixels * 0.94).toInt(), (dm.heightPixels * 0.82).toInt())
        dlg.show()
    }

    // ── 3. Saved Tab Workspaces ──
    fun showWorkspacesDialog(
        activity: Activity,
        currentUrls: List<String>,
        onOpenUrl: (String) -> Unit
    ) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val cfg = ShershaThemeEngine.resolveTheme(activity)
        val raw = wsPrefs(activity).getString(KEY_WS, "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }

        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(16), d(16), d(14))
            background = ShershaThemeEngine.makeGlassDrawable(cfg.glassSurfaceColor, cfg.accentColor, d(22).toFloat(), 3)
        }
        root.addView(TextView(activity).apply {
            text = "🗂 Saved Tab Workspaces"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.textPrimary)
        })
        root.addView(TextView(activity).apply {
            text = "Save tab groups like 'Study' or 'SmartPDS / Work' & restore anytime"
            textSize = 11.5f
            setTextColor(cfg.accentColor)
            setPadding(0, d(2), 0, d(10))
        })

        root.addView(Button(activity).apply {
            text = "+ Save Current Tab(s) as Workspace"
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#0B1120"))
            background = ShershaThemeEngine.makeGlassDrawable(cfg.accentColor, cfg.accentColor, d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(40)).apply { bottomMargin = d(10) }
            setOnClickListener {
                val clean = currentUrls.filter { it.startsWith("http") }.distinct()
                if (clean.isEmpty()) {
                    Toast.makeText(activity, "Open a website tab first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val et = EditText(activity).apply { hint = "Workspace name (e.g. Study / Office)" }
                AlertDialog.Builder(activity)
                    .setTitle("Save Workspace (${clean.size} tab)")
                    .setView(et)
                    .setPositiveButton("Save") { _, _ ->
                        val name = et.text.toString().trim().ifEmpty { "Workspace ${arr.length() + 1}" }
                        val obj = JSONObject().apply {
                            put("name", name)
                            put("urls", JSONArray(clean))
                        }
                        arr.put(obj)
                        wsPrefs(activity).edit().putString(KEY_WS, arr.toString()).apply()
                        Toast.makeText(activity, "Workspace '$name' saved!", Toast.LENGTH_SHORT).show()
                        dlg.dismiss()
                        showWorkspacesDialog(activity, currentUrls, onOpenUrl)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })

        val scroll = ScrollView(activity)
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(col)

        if (arr.length() == 0) {
            col.addView(TextView(activity).apply {
                text = "Abhi koi saved workspace nahi hai."
                textSize = 12.5f
                setTextColor(cfg.textSecondary)
                gravity = Gravity.CENTER
                setPadding(d(8), d(16), d(8), d(16))
            })
        } else {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name", "Workspace")
                val urls = o.optJSONArray("urls") ?: JSONArray()
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(d(12), d(10), d(12), d(10))
                    background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(14).toFloat(), 1)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = d(8)
                    }
                }
                card.addView(TextView(activity).apply {
                    text = "$name (${urls.length()} tabs)"
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(cfg.textPrimary)
                })
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, d(6), 0, 0) }
                row.addView(Button(activity).apply {
                    text = "Open"
                    textSize = 11.5f
                    isAllCaps = false
                    setTextColor(Color.parseColor("#0B1120"))
                    background = ShershaThemeEngine.makeGlassDrawable(Color.parseColor("#34D399"), Color.parseColor("#34D399"), d(10).toFloat(), 1)
                    layoutParams = LinearLayout.LayoutParams(0, d(34), 1f).apply { marginEnd = d(6) }
                    setOnClickListener {
                        if (urls.length() > 0) {
                            dlg.dismiss()
                            onOpenUrl(urls.optString(0))
                        }
                    }
                })
                row.addView(Button(activity).apply {
                    text = "Delete"
                    textSize = 11.5f
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    background = ShershaThemeEngine.makeGlassDrawable(Color.parseColor("#F87171"), Color.parseColor("#F87171"), d(10).toFloat(), 1)
                    layoutParams = LinearLayout.LayoutParams(0, d(34), 1f)
                    setOnClickListener {
                        val next = JSONArray()
                        for (j in 0 until arr.length()) if (j != i) next.put(arr.get(j))
                        wsPrefs(activity).edit().putString(KEY_WS, next.toString()).apply()
                        dlg.dismiss()
                        showWorkspacesDialog(activity, currentUrls, onOpenUrl)
                    }
                })
                card.addView(row)
                col.addView(card)
            }
        }

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(40)).apply { topMargin = d(8) }
            setOnClickListener { dlg.dismiss() }
        })

        dlg.setContentView(root)
        val dm = activity.resources.displayMetrics
        dlg.window?.setLayout((dm.widthPixels * 0.92).toInt(), (dm.heightPixels * 0.72).toInt())
        dlg.show()
    }
}
