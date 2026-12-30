package com.shersha.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ShershaSplitAndOffline {

    private const val PREF_NAME = "shersha_offline_pages_prefs"
    private const val KEY_PAGES = "saved_offline_pages_json"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun glassBg(fill: String, stroke: String, radiusPx: Float, strokeW: Int = 2) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(fill))
            setStroke(strokeW, Color.parseColor(stroke))
        }

    private fun loadPages(ctx: Context): JSONArray {
        val raw = prefs(ctx).getString(KEY_PAGES, "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun savePages(ctx: Context, arr: JSONArray) {
        prefs(ctx).edit().putString(KEY_PAGES, arr.toString()).apply()
    }

    private fun offlineDir(ctx: Context): File {
        val dir = File(ctx.filesDir, "offline_pages")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    // ── 1. Offline Web Page Saving (.mht) ──
    fun saveCurrentPageOffline(
        activity: Activity,
        webView: WebView?,
        pageTitle: String,
        pageUrl: String,
        onDone: (() -> Unit)? = null
    ) {
        if (webView == null || pageUrl.isBlank() || (!pageUrl.startsWith("http://") && !pageUrl.startsWith("https://"))) {
            Toast.makeText(activity, "Pehle koi website open karein", Toast.LENGTH_SHORT).show()
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(offlineDir(activity), "shersha_$stamp.mht")
        try {
            webView.saveWebArchive(file.absolutePath, false) { savedPath ->
                activity.runOnUiThread {
                    if (savedPath.isNullOrBlank()) {
                        Toast.makeText(activity, "Offline save fail hua — page reload karke try karein", Toast.LENGTH_SHORT).show()
                    } else {
                        val arr = loadPages(activity)
                        val obj = JSONObject().apply {
                            put("id", "pg_$stamp")
                            put("title", pageTitle.ifBlank { pageUrl })
                            put("url", pageUrl)
                            put("path", savedPath)
                            put("date", SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date()))
                            put("note", "")
                        }
                        val next = JSONArray()
                        next.put(obj)
                        for (i in 0 until arr.length()) next.put(arr.get(i))
                        savePages(activity, next)
                        Toast.makeText(activity, "📥 Offline page saved! Bina internet padh sakte hain.", Toast.LENGTH_LONG).show()
                        onDone?.invoke()
                    }
                }
            }
        } catch (e: Exception) {
            Toast.makeText(activity, "Offline save error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // ── 2. Offline Library & Smart AI Notepad ──
    fun showOfflineLibraryDialog(
        activity: Activity,
        webView: WebView?,
        currentTitle: String,
        currentUrl: String,
        onOpenUrl: (String) -> Unit
    ) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val cfg = ShershaThemeEngine.resolveTheme(activity)

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(16), d(16), d(16))
            background = ShershaThemeEngine.makeGlassDrawable(cfg.glassSurfaceColor, cfg.accentColor, d(22).toFloat(), 3)
        }

        root.addView(TextView(activity).apply {
            text = "📥 Offline Pages & AI Notepad"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.textPrimary)
        })
        root.addView(TextView(activity).apply {
            text = "Bina internet padhein + har page ke liye important AI notes rakhein"
            textSize = 11.5f
            setTextColor(cfg.accentColor)
            setPadding(0, d(2), 0, d(10))
        })

        val saveBtn = Button(activity).apply {
            text = "📥 Save Current Page Offline (.mht)"
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#0B1120"))
            background = ShershaThemeEngine.makeGlassDrawable(cfg.accentColor, cfg.accentColor, d(14).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(42)).apply {
                bottomMargin = d(10)
            }
            setOnClickListener {
                saveCurrentPageOffline(activity, webView, currentTitle, currentUrl) {
                    dialog.dismiss()
                    showOfflineLibraryDialog(activity, webView, currentTitle, currentUrl, onOpenUrl)
                }
            }
        }
        ShershaThemeEngine.attachSpringPress(activity, saveBtn)
        root.addView(saveBtn)

        val scroll = ScrollView(activity)
        val listCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listCol)

        val arr = loadPages(activity)
        if (arr.length() == 0) {
            listCol.addView(TextView(activity).apply {
                text = "Abhi koi offline page saved nahi hai. Upar 'Save Current Page Offline' button dabayein!"
                textSize = 12.5f
                setTextColor(cfg.textSecondary)
                setPadding(d(8), d(16), d(8), d(16))
                gravity = Gravity.CENTER
            })
        } else {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title", "Saved Page")
                val path = obj.optString("path", "")
                val date = obj.optString("date", "")
                val note = obj.optString("note", "")

                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(d(12), d(10), d(12), d(10))
                    background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(14).toFloat(), 2)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = d(8)
                    }
                }
                card.addView(TextView(activity).apply {
                    text = title
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(cfg.textPrimary)
                    maxLines = 2
                })
                card.addView(TextView(activity).apply {
                    text = date + (if (note.isNotBlank()) " • 📝 Note saved" else "")
                    textSize = 11f
                    setTextColor(cfg.textSecondary)
                    setPadding(0, d(2), 0, d(6))
                })
                if (note.isNotBlank()) {
                    card.addView(TextView(activity).apply {
                        text = note
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#CBD5E1"))
                        maxLines = 3
                        setPadding(0, 0, 0, d(6))
                    })
                }
                val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                fun mkBtn(label: String, hex: String, onClick: () -> Unit) = Button(activity).apply {
                    text = label
                    textSize = 11.5f
                    isAllCaps = false
                    setTextColor(Color.parseColor("#0B1120"))
                    background = glassBg(hex, hex, d(10).toFloat(), 1)
                    layoutParams = LinearLayout.LayoutParams(0, d(34), 1f).apply { marginEnd = d(5) }
                    setOnClickListener { onClick() }
                }
                btnRow.addView(mkBtn("Open Offline", "#34D399") {
                    val f = File(path)
                    if (f.exists()) {
                        dialog.dismiss()
                        onOpenUrl("file://${f.absolutePath}")
                    } else {
                        Toast.makeText(activity, "Offline file missing", Toast.LENGTH_SHORT).show()
                    }
                })
                btnRow.addView(mkBtn("📝 AI Notes", "#38BDF8") {
                    val et = EditText(activity).apply {
                        setText(note)
                        hint = "Important points, summary, or study notes..."
                        minLines = 4
                    }
                    AlertDialog.Builder(activity)
                        .setTitle("📝 Notes: ${title.take(28)}")
                        .setView(et)
                        .setPositiveButton("Save") { _, _ ->
                            val updated = loadPages(activity)
                            updated.optJSONObject(i)?.put("note", et.text.toString().trim())
                            savePages(activity, updated)
                            Toast.makeText(activity, "AI note saved!", Toast.LENGTH_SHORT).show()
                            dialog.dismiss()
                            showOfflineLibraryDialog(activity, webView, currentTitle, currentUrl, onOpenUrl)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                })
                btnRow.addView(mkBtn("Delete", "#F87171") {
                    try { File(path).delete() } catch (_: Exception) {}
                    val next = JSONArray()
                    for (j in 0 until arr.length()) if (j != i) next.put(arr.get(j))
                    savePages(activity, next)
                    dialog.dismiss()
                    showOfflineLibraryDialog(activity, webView, currentTitle, currentUrl, onOpenUrl)
                })
                card.addView(btnRow)
                listCol.addView(card)
            }
        }

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(cfg.textPrimary)
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(40)).apply { topMargin = d(10) }
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(root)
        val dm = activity.resources.displayMetrics
        dialog.window?.setLayout((dm.widthPixels * 0.94).toInt(), (dm.heightPixels * 0.80).toInt())
        dialog.show()
    }

    // ── 3. Multi-Tasking Split Screen (Dual Live WebViews) ──
    @SuppressLint("SetJavaScriptEnabled")
    fun showSplitScreenDialog(
        activity: Activity,
        topInitialUrl: String,
        bottomInitialUrl: String = "https://www.google.com"
    ) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val cfg = ShershaThemeEngine.resolveTheme(activity)

        val safeTop = if (topInitialUrl.startsWith("http")) topInitialUrl else "https://en.wikipedia.org"
        val safeBottom = if (bottomInitialUrl.startsWith("http")) bottomInitialUrl else "https://www.google.com"

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#070B14"))
            setPadding(d(6), d(6), d(6), d(6))
        }

        fun makeWv(url: String) = WebView(activity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webViewClient = WebViewClient()
            loadUrl(url)
        }

        val topWv = makeWv(safeTop)
        val botWv = makeWv(safeBottom)
        var topWeight = 1f
        var botWeight = 1f

        val topLP = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, topWeight)
        val botLP = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, botWeight)

        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(d(6), d(4), d(6), d(4))
        }
        fun mkSmall(txt: String, onClick: () -> Unit) = Button(activity).apply {
            text = txt
            textSize = 10.5f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(8).toFloat(), 1)
            setPadding(d(8), d(2), d(8), d(2))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, d(30)).apply { marginEnd = d(4) }
            setOnClickListener { onClick() }
        }
        topBar.addView(TextView(activity).apply {
            text = "Split Screen"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.accentColor)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBar.addView(mkSmall("50/50") {
            topWeight = 1f; botWeight = 1f
            topLP.weight = topWeight; botLP.weight = botWeight
            topWv.layoutParams = topLP; botWv.layoutParams = botLP
        })
        topBar.addView(mkSmall("65/35") {
            topWeight = 1.85f; botWeight = 1f
            topLP.weight = topWeight; botLP.weight = botWeight
            topWv.layoutParams = topLP; botWv.layoutParams = botLP
        })
        topBar.addView(mkSmall("⇅ Swap") {
            val u1 = topWv.url ?: safeTop
            val u2 = botWv.url ?: safeBottom
            topWv.loadUrl(u2)
            botWv.loadUrl(u1)
        })
        topBar.addView(mkSmall("✕") { dialog.dismiss() })

        val midBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(d(6), d(4), d(6), d(4))
        }
        midBar.addView(mkSmall("Google") { botWv.loadUrl("https://www.google.com") })
        midBar.addView(mkSmall("YouTube") { botWv.loadUrl("https://m.youtube.com") })
        midBar.addView(mkSmall("Wiki") { botWv.loadUrl("https://en.wikipedia.org") })
        val botUrlInput = EditText(activity).apply {
            hint = "Bottom URL / search"
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            textSize = 11.5f
            isSingleLine = true
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(8).toFloat(), 1)
            setPadding(d(8), d(2), d(8), d(2))
            layoutParams = LinearLayout.LayoutParams(0, d(30), 1f).apply { marginEnd = d(4) }
        }
        midBar.addView(botUrlInput)
        midBar.addView(mkSmall("Go") {
            val q = botUrlInput.text.toString().trim()
            if (q.isNotEmpty()) {
                val u = if (q.startsWith("http")) q else if (q.contains(".") && !q.contains(" ")) "https://$q" else "https://www.google.com/search?q=" + android.net.Uri.encode(q)
                botWv.loadUrl(u)
            }
        })

        root.addView(topBar)
        root.addView(topWv, topLP)
        root.addView(midBar)
        root.addView(botWv, botLP)

        dialog.setOnDismissListener {
            try { topWv.destroy() } catch (_: Exception) {}
            try { botWv.destroy() } catch (_: Exception) {}
        }

        dialog.setContentView(root)
        val dm = activity.resources.displayMetrics
        dialog.window?.setLayout(dm.widthPixels, (dm.heightPixels * 0.94).toInt())
        dialog.show()
    }
}
