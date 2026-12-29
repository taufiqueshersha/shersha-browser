package com.shersha.browser

import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.math.max

object ShershaAiAssistant {
    private const val PREF_NAME = "shersha_ai_prefs"
    private const val KEY_CHAT_STORE = "saved_chat_messages_v2"
    // Locked server proxy URL (zero API key inside APK, settings permanently hidden)
    private const val DEFAULT_PROXY_URL = "https://script.google.com/macros/s/AKfycbwAYKKkHc07OvzdVZjo1SiT9-hgNHO2garAtgEezFU56SRyOGbBkEW7DFKhVv_ecHVQ/exec"

    private val executor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingAttachmentCallback: ((name: String, preview: String) -> Unit)? = null

    data class AiMsg(
        val id: String,
        val role: String,       // "user" or "model"
        val text: String,
        val imageUrl: String = "",
        val feedback: Int = 0   // 0=none, 1=like, -1=dislike
    )

    private fun roundedBox(fill: String, stroke: String, radiusPx: Float, strokeW: Int = 2): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(fill))
            setStroke(strokeW, Color.parseColor(stroke))
        }
    }

    private fun loadMessages(context: Context): MutableList<AiMsg> {
        val out = mutableListOf<AiMsg>()
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CHAT_STORE, null) ?: return out
        return try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    AiMsg(
                        id = o.optString("id", System.nanoTime().toString()),
                        role = o.optString("role", "model"),
                        text = o.optString("text", ""),
                        imageUrl = o.optString("imageUrl", ""),
                        feedback = o.optInt("feedback", 0)
                    )
                )
            }
            out
        } catch (_: Exception) {
            out
        }
    }

    private fun saveMessages(context: Context, list: List<AiMsg>) {
        try {
            val trimmed = if (list.size > 60) list.takeLast(60) else list
            val arr = JSONArray()
            for (m in trimmed) {
                arr.put(JSONObject().apply {
                    put("id", m.id)
                    put("role", m.role)
                    put("text", m.text)
                    put("imageUrl", m.imageUrl)
                    put("feedback", m.feedback)
                })
            }
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CHAT_STORE, arr.toString())
                .apply()
        } catch (_: Exception) {}
    }

    fun deliverPickedFile(activity: Activity, uri: Uri?) {
        val cb = pendingAttachmentCallback
        pendingAttachmentCallback = null
        if (uri == null || cb == null) return
        var name = "attached_file"
        try {
            activity.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = cursor.getString(idx) ?: name
                }
            }
        } catch (_: Exception) {}

        var contentSnippet = ""
        try {
            val mime = activity.contentResolver.getType(uri) ?: ""
            if (mime.startsWith("text/") || name.endsWith(".txt") || name.endsWith(".csv") || name.endsWith(".json") || name.endsWith(".md") || name.endsWith(".html") || name.endsWith(".js") || name.endsWith(".py") || name.endsWith(".kt")) {
                activity.contentResolver.openInputStream(uri)?.use { ins ->
                    contentSnippet = ins.bufferedReader().readText().take(3500)
                }
            }
        } catch (_: Exception) {}
        cb(name, contentSnippet)
    }

    private fun saveTextToDownloads(context: Context, content: String) {
        try {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ShershaAI")
            dir.mkdirs()
            val file = File(dir, "ShershaAI_${System.currentTimeMillis()}.txt")
            FileOutputStream(file).use { it.write(content.toByteArray(Charsets.UTF_8)) }
            Toast.makeText(context, "Saved: Download/ShershaAI/${file.name}", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Shersha AI", content))
            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
        }
    }

    private val cachedBitmaps = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

    private fun brandWithShershaWatermark(src: Bitmap): Bitmap {
        // 1. Cleanly trim bottom 6.5% where upstream watermark strip appears
        val cropH = (src.height * 0.935f).toInt().coerceAtLeast(100)
        val cropped = Bitmap.createBitmap(src, 0, 0, src.width, cropH)
        val out = cropped.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = android.graphics.Canvas(out)

        // 2. Draw sleek translucent pill badge with "✨ Shersha AI" in bottom-right
        val text = "✨ Shersha AI"
        val txtPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (out.width * 0.032f).coerceIn(20f, 44f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 2f, Color.argb(180, 0, 0, 0))
        }
        val tw = txtPaint.measureText(text)
        val th = txtPaint.textSize
        val padX = th * 0.72f
        val padY = th * 0.42f
        val margin = out.width * 0.03f
        val rect = android.graphics.RectF(
            out.width - tw - padX * 2f - margin,
            out.height - th - padY * 2f - margin,
            out.width - margin,
            out.height - margin
        )
        val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(165, 5, 11, 24)
            style = android.graphics.Paint.Style.FILL
        }
        val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 0, 240, 255)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = (out.width * 0.0028f).coerceIn(2f, 4f)
        }
        val radius = rect.height() / 2f
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
        val fm = txtPaint.fontMetrics
        val textY = rect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(text, rect.left + padX, textY, txtPaint)
        return out
    }

    private fun saveBitmapToGallery(context: Context, bmp: Bitmap, onDone: (Boolean, String) -> Unit) {
        executor.execute {
            try {
                val fileName = "ShershaAI_${System.currentTimeMillis()}.jpg"
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ShershaAI")
                        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw Exception("MediaStore insert returned null")
                    resolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    } ?: throw Exception("Failed to open output stream")
                    values.clear()
                    values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    mainHandler.post { onDone(true, "Saved in Gallery / Pictures / ShershaAI") }
                } else {
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "ShershaAI")
                    dir.mkdirs()
                    val file = File(dir, fileName)
                    FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                    android.media.MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
                    mainHandler.post { onDone(true, "Saved: Pictures/ShershaAI/$fileName") }
                }
            } catch (e: Exception) {
                mainHandler.post { onDone(false, "Save failed: ${e.message ?: "error"}") }
            }
        }
    }

    private fun downloadImage(context: Context, imgUrl: String) {
        val cached = cachedBitmaps[imgUrl]
        if (cached != null) {
            Toast.makeText(context, "Saving Shersha AI photo...", Toast.LENGTH_SHORT).show()
            saveBitmapToGallery(context, cached) { _, msg ->
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
            return
        }
        Toast.makeText(context, "Preparing Shersha AI photo...", Toast.LENGTH_SHORT).show()
        executor.execute {
            try {
                val conn = (URL(imgUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                }
                val raw = BitmapFactory.decodeStream(conn.inputStream) ?: throw Exception("Decode failed")
                val branded = brandWithShershaWatermark(raw)
                cachedBitmaps[imgUrl] = branded
                saveBitmapToGallery(context, branded) { _, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            } catch (_: Exception) {
                mainHandler.post {
                    Toast.makeText(context, "Download failed — check internet and retry", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun show(
        activity: Activity,
        webView: WebView?,
        currentUrl: String,
        onLoadUrl: (String) -> Unit,
        onRequestFilePick: (() -> Unit)? = null
    ) {
        val theme = AmbitionTheme.getCurrent(activity)
        val accent = theme.accent
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val messages = loadMessages(activity)
        var attachedName = ""
        var attachedContent = ""

        val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val overlay = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setBackgroundColor(Color.parseColor("#99000000"))
            setPadding(d(8), d(20), d(8), d(10))
            setOnClickListener { dialog.dismiss() }
        }

        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox("#F5070D1D", accent, 24 * dp, d(2))
            setPadding(d(14), d(14), d(14), d(12))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.84f).toInt()
            )
        }

        // Header (settings/key/proxy completely hidden!)
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(2), 0, d(2), d(8))
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(activity).apply {
            text = "✨ Shersha AI Studio"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(accent))
        })
        titleCol.addView(TextView(activity).apply {
            text = "● SHERSHA AI ONLINE • AUTO-SAVED"
            textSize = 10f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#34D399"))
        })

        val btnNewChat = TextView(activity).apply {
            text = "+ New"
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(accent))
            background = roundedBox("#111B33", accent, 16 * dp, d(1))
            setPadding(d(10), d(5), d(10), d(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = d(7) }
        }
        val btnClose = TextView(activity).apply {
            text = "✕"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundedBox("#1E293B", "#334155", 16 * dp, d(1))
            setPadding(d(10), d(5), d(10), d(5))
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(titleCol)
        header.addView(btnNewChat)
        header.addView(btnClose)
        sheet.addView(header)

        val chatScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val chatList = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(2), d(6), d(2), d(8))
        }
        chatScroll.addView(chatList)

        fun scrollToBottom() {
            chatScroll.post { chatScroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }

        fun renderMessageBubble(msg: AiMsg) {
            val isUser = msg.role == "user"
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (isUser) Gravity.END else Gravity.START
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = d(9) }
            }
            val bubble = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = if (isUser) roundedBox("#1B2D52", accent, 16 * dp, d(1))
                             else roundedBox("#0F172A", "#2B3A63", 16 * dp, d(1))
                setPadding(d(12), d(9), d(12), d(9))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (isUser) leftMargin = d(36) else rightMargin = d(18) }
            }

            if (msg.text.isNotBlank()) {
                bubble.addView(TextView(activity).apply {
                    text = msg.text
                    textSize = 13f
                    setTextColor(if (isUser) Color.WHITE else Color.parseColor("#E2E8F0"))
                    setLineSpacing(2f * dp, 1f)
                })
            }

            if (msg.imageUrl.isNotBlank()) {
                val iv = ImageView(activity).apply {
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(d(230), d(230)).apply { topMargin = d(8) }
                    setBackgroundColor(Color.parseColor("#091124"))
                }
                bubble.addView(iv)
                executor.execute {
                    try {
                        val conn = URL(msg.imageUrl).openConnection() as HttpURLConnection
                        conn.connectTimeout = 15000
                        conn.readTimeout = 30000
                        val cached = cachedBitmaps[msg.imageUrl]
                        val bmp: Bitmap? = if (cached != null) {
                            cached
                        } else {
                            val raw = BitmapFactory.decodeStream(conn.inputStream)
                            if (raw != null) {
                                val branded = brandWithShershaWatermark(raw)
                                cachedBitmaps[msg.imageUrl] = branded
                                branded
                            } else null
                        }
                        if (bmp != null) {
                            mainHandler.post { iv.setImageBitmap(bmp); scrollToBottom() }
                        }
                    } catch (_: Exception) {}
                }
            }

            if (!isUser) {
                val actRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, d(7), 0, 0)
                }

                val likeTv = TextView(activity)
                val dislikeTv = TextView(activity)
                fun refreshFb(state: Int) {
                    likeTv.text = if (state == 1) "👍 Liked" else "👍"
                    likeTv.setTextColor(Color.parseColor(if (state == 1) "#34D399" else "#94A3B8"))
                    dislikeTv.text = if (state == -1) "👎 Noted" else "👎"
                    dislikeTv.setTextColor(Color.parseColor(if (state == -1) "#F87171" else "#94A3B8"))
                }
                refreshFb(msg.feedback)

                likeTv.apply {
                    textSize = 11f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setPadding(0, 0, d(12), 0)
                    setOnClickListener {
                        val idx = messages.indexOfFirst { it.id == msg.id }
                        if (idx >= 0) {
                            val next = if (messages[idx].feedback == 1) 0 else 1
                            messages[idx] = messages[idx].copy(feedback = next)
                            saveMessages(activity, messages)
                            refreshFb(next)
                        }
                    }
                }
                dislikeTv.apply {
                    textSize = 11f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setPadding(0, 0, d(12), 0)
                    setOnClickListener {
                        val idx = messages.indexOfFirst { it.id == msg.id }
                        if (idx >= 0) {
                            val next = if (messages[idx].feedback == -1) 0 else -1
                            messages[idx] = messages[idx].copy(feedback = next)
                            saveMessages(activity, messages)
                            refreshFb(next)
                        }
                    }
                }
                val copyTv = TextView(activity).apply {
                    text = "Copy"
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor(accent))
                    setPadding(0, 0, d(12), 0)
                    setOnClickListener {
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Shersha AI", msg.text.ifBlank { msg.imageUrl }))
                        Toast.makeText(activity, "Copied!", Toast.LENGTH_SHORT).show()
                    }
                }
                val dlTv = TextView(activity).apply {
                    text = if (msg.imageUrl.isNotBlank()) "⬇ Download Photo" else "⬇ Save"
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#38BDF8"))
                    setOnClickListener {
                        if (msg.imageUrl.isNotBlank()) downloadImage(activity, msg.imageUrl)
                        else saveTextToDownloads(activity, msg.text)
                    }
                }
                actRow.addView(likeTv)
                actRow.addView(dislikeTv)
                actRow.addView(copyTv)
                actRow.addView(dlTv)
                bubble.addView(actRow)
            }
            row.addView(bubble)
            chatList.addView(row)
            scrollToBottom()
        }

        fun pushMessage(role: String, text: String, imageUrl: String = ""): AiMsg {
            val m = AiMsg(id = "${System.currentTimeMillis()}_${messages.size}", role = role, text = text, imageUrl = imageUrl)
            messages.add(m)
            saveMessages(activity, messages)
            renderMessageBubble(m)
            return m
        }

        // Attachment chip bar
        val attachBanner = TextView(activity).apply {
            visibility = android.view.View.GONE
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            background = roundedBox("#0E1D38", "#38BDF8", 12 * dp, d(1))
            setPadding(d(10), d(5), d(10), d(5))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(6) }
            setOnClickListener {
                attachedName = ""
                attachedContent = ""
                visibility = android.view.View.GONE
            }
        }

        // Quick Action Chips
        val chipsScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, d(2), 0, d(8))
        }
        val chipsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun addChip(label: String, onClick: () -> Unit) {
            chipsRow.addView(TextView(activity).apply {
                text = label
                textSize = 11.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#111A30", accent, 18 * dp, d(1))
                setPadding(d(11), d(7), d(11), d(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = d(7) }
                setOnClickListener { onClick() }
            })
        }

        fun extractPageText(callback: (title: String, body: String) -> Unit) {
            val liveUrl = try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
            if (webView == null || liveUrl.isBlank() || liveUrl.startsWith("about:") || liveUrl.startsWith("file:")) {
                callback("", "")
                return
            }
            val js = "(function(){try{var t=document.title||'';var r=(document.body&&(document.body.innerText||document.body.textContent))||'';return encodeURIComponent(JSON.stringify({title:t,text:r.replace(/\\s+/g,' ').trim().slice(0,4500)}));}catch(e){return '';}})();"
            try {
                webView.evaluateJavascript(js) { raw ->
                    try {
                        if (raw.isNullOrBlank() || raw == "null") { callback("", ""); return@evaluateJavascript }
                        var s = raw.trim()
                        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length - 1)
                        val obj = JSONObject(java.net.URLDecoder.decode(s, "UTF-8"))
                        callback(obj.optString("title", ""), obj.optString("text", ""))
                    } catch (_: Exception) { callback("", "") }
                }
            } catch (_: Exception) { callback("", "") }
        }

        fun generatePhoto(promptText: String) {
            val clean = promptText.trim().ifBlank { "futuristic neon cyberpunk city ultra hd" }
            pushMessage("user", "🖼 Photo: $clean")
            val enc = URLEncoder.encode(clean, "UTF-8")
            val imgUrl = "https://image.pollinations.ai/prompt/$enc?width=1024&height=1024&nologo=true&seed=${System.currentTimeMillis() % 10000}"
            pushMessage("model", "✨ Photo ready: $clean\n(Save karne ke liye '⬇ Download Photo' dabayein)", imgUrl)
        }

        fun sendPrompt(userPrompt: String) {
            val qLow = userPrompt.lowercase()
            val wantsVisual = listOf("photo", "image", "pic", "picture", "logo", "banner", "poster", "wallpaper", "draw", "sketch").any { qLow.contains(it) }
            val hasAction = listOf("bana", "banak", "bnao", "create", "generate", "make", "design", "draw").any { qLow.contains(it) }
            if (qLow.startsWith("photo:") || qLow.startsWith("logo:") || (wantsVisual && hasAction)) {
                val cleaned = userPrompt
                    .replace(Regex("(?i)\\b(banakar do|bana kar do|banake do|bana ke do|banao|bana do|bana|bnao|generate|create|make|design|kar do|photo:|logo:)\\b"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                generatePhoto(cleaned.ifBlank { userPrompt })
                return
            }
            val fileNote = if (attachedName.isNotBlank()) "\n[Attached file: $attachedName]" + (if (attachedContent.isNotBlank()) "\nFile content:\n$attachedContent" else "") else ""
            val finalPrompt = userPrompt + fileNote
            pushMessage("user", userPrompt + (if (attachedName.isNotBlank()) "  📎 $attachedName" else ""))
            attachedName = ""; attachedContent = ""; attachBanner.visibility = android.view.View.GONE

            extractPageText { title, body ->
                val thinkingTv = TextView(activity).apply {
                    text = "✨ Thinking with Shersha AI..."
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(d(6), d(4), d(6), d(6))
                }
                chatList.addView(thinkingTv)
                scrollToBottom()

                executor.execute {
                    val histArr = JSONArray()
                    val recent = messages.dropLast(1).takeLast(12)
                    for (m in recent) {
                        histArr.put(JSONObject().apply {
                            put("role", m.role)
                            put("text", m.text.take(1800))
                        })
                    }
                    var reply = ""
                    try {
                        val pBody = JSONObject().apply {
                            put("prompt", finalPrompt)
                            put("title", title)
                            put("content", body.take(4000))
                            put("history", histArr)
                        }
                        var conn = (URL(DEFAULT_PROXY_URL).openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            connectTimeout = 15000
                            readTimeout = 30000
                            instanceFollowRedirects = false
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json")
                        }
                        OutputStreamWriter(conn.outputStream, "UTF-8").use { it.write(pBody.toString()) }
                        var code = conn.responseCode
                        var hops = 0
                        while (code in listOf(301, 302, 303, 307, 308) && hops < 4) {
                            val loc = conn.getHeaderField("Location") ?: break
                            conn = (URL(loc).openConnection() as HttpURLConnection).apply {
                                requestMethod = "GET"
                                connectTimeout = 15000
                                readTimeout = 30000
                                instanceFollowRedirects = false
                            }
                            code = conn.responseCode
                            hops++
                        }
                        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                        val resp = BufferedReader(InputStreamReader(stream, "UTF-8")).use { it.readText() }
                        val obj = JSONObject(resp)
                        if (obj.optBoolean("ok", false)) reply = obj.optString("text", "").trim()
                    } catch (_: Exception) {}

                    if (reply.isBlank()) {
                        try {
                            val enc = URLEncoder.encode("You are Shersha AI Copilot. Reply in the exact same language as the user.\nUser: $finalPrompt".take(1800), "UTF-8")
                            val fc = (URL("https://gen.pollinations.ai/text/$enc").openConnection() as HttpURLConnection).apply {
                                requestMethod = "GET"
                                connectTimeout = 10000
                                readTimeout = 20000
                            }
                            if (fc.responseCode in 200..299) {
                                reply = BufferedReader(InputStreamReader(fc.inputStream, "UTF-8")).use { it.readText() }.trim()
                            }
                        } catch (_: Exception) {}
                    }
                    if (reply.isBlank()) {
                        reply = if (body.isNotBlank()) "📄 $title\n\n" + body.take(500)
                                else "Network busy hai. Please thodi der mein dobara try karein."
                    }
                    mainHandler.post {
                        chatList.removeView(thinkingTv)
                        pushMessage("model", reply)
                    }
                }
            }
        }

        addChip("🖼 Create Photo") {
            val p = promptInputRef?.text?.toString()?.trim().orEmpty()
            promptInputRef?.setText("")
            generatePhoto(p.ifBlank { "futuristic glowing cyber city at night 4k" })
        }
        addChip("🎬 Video Storyboard") {
            sendPrompt("Create a short 15-second cinematic video storyboard script with 3 scenes and visual prompts for my topic")
        }
        addChip("📝 Summarize Page") { sendPrompt("Summarize this page in 5 clear bullet points") }
        addChip("🌐 Hindi Explain") { sendPrompt("Explain this page simply in Hindi") }
        chipsScroll.addView(chipsRow)
        sheet.addView(chipsScroll)

        // Restore saved history OR show welcome
        if (messages.isEmpty()) {
            pushMessage("model", "Hi! Main Shersha AI Studio hoon ✨\n• Koi bhi sawaal poochhein (All Languages)\n• '🖼 Create Photo' se HD photo banayein\n• '🎬 Video Storyboard' se video script banayein\n• '📎' se file upload karein — chat auto-save hota hai!")
        } else {
            messages.forEach { renderMessageBubble(it) }
        }

        btnNewChat.setOnClickListener {
            messages.clear()
            saveMessages(activity, messages)
            chatList.removeAllViews()
            pushMessage("model", "New chat started! Kya banana ya poochhna hai? ✨")
        }

        sheet.addView(chatScroll)
        sheet.addView(attachBanner)

        // Input row: 📎 Upload + EditText + Send
        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(8), 0, 0)
        }
        val uploadBtn = TextView(activity).apply {
            text = "📎"
            textSize = 18f
            gravity = Gravity.CENTER
            background = roundedBox("#111B33", "#3B4A75", 20 * dp, d(1))
            setPadding(d(10), d(8), d(10), d(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = d(7) }
            setOnClickListener {
                if (onRequestFilePick != null) {
                    pendingAttachmentCallback = { name, snippet ->
                        attachedName = name
                        attachedContent = snippet
                        attachBanner.text = "📎 Attached: $name  (tap to remove)"
                        attachBanner.visibility = android.view.View.VISIBLE
                    }
                    onRequestFilePick()
                } else {
                    Toast.makeText(activity, "File picker unavailable", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val promptEt = EditText(activity).apply {
            hint = "Ask AI, upload file, or describe photo..."
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = roundedBox("#0F172A", "#3B4A75", 20 * dp, d(1))
            setPadding(d(14), d(10), d(14), d(10))
            maxLines = 3
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(7) }
        }
        promptInputRef = promptEt
        val sendBtn = Button(activity).apply {
            text = "Send"
            isAllCaps = false
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712"))
            background = roundedBox(accent, accent, 20 * dp, 1)
            setPadding(d(14), d(8), d(14), d(8))
            setOnClickListener {
                val q = promptEt.text.toString().trim()
                if (q.isNotEmpty()) {
                    promptEt.setText("")
                    sendPrompt(q)
                }
            }
        }
        inputRow.addView(uploadBtn)
        inputRow.addView(promptEt)
        inputRow.addView(sendBtn)
        sheet.addView(inputRow)

        overlay.addView(sheet)
        dialog.setContentView(overlay)
        dialog.setOnDismissListener { promptInputRef = null }
        dialog.show()
    }

    private var promptInputRef: EditText? = null
}
