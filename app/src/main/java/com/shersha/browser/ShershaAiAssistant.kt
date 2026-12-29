package com.shersha.browser

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfDocument
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object ShershaAiAssistant {
    private const val PREF_NAME = "shersha_ai_prefs"
    private const val KEY_CHAT_STORE = "saved_chat_messages_v2"
    // Locked server proxy URL (zero API key inside APK, settings permanently hidden)
    private const val DEFAULT_PROXY_URL = "https://script.google.com/macros/s/AKfycbwAYKKkHc07OvzdVZjo1SiT9-hgNHO2garAtgEezFU56SRyOGbBkEW7DFKhVv_ecHVQ/exec"
    private const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val executor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cachedBitmaps = ConcurrentHashMap<String, Bitmap>()
    private var pendingAttachmentCallback: ((uri: Uri, name: String, mime: String, preview: String) -> Unit)? = null
    private var promptInputRef: EditText? = null

    data class AiMsg(
        val id: String,
        val role: String,       // "user" or "model"
        val text: String,
        val imageUrl: String = "",
        val imagePrompt: String = "",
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
                        imagePrompt = o.optString("imagePrompt", ""),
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
                    put("imagePrompt", m.imagePrompt)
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

        val mime = try { activity.contentResolver.getType(uri) ?: "" } catch (_: Exception) { "" }
        var contentSnippet = ""
        try {
            if (mime.startsWith("text/") || name.endsWith(".txt") || name.endsWith(".csv") || name.endsWith(".json") || name.endsWith(".md") || name.endsWith(".html") || name.endsWith(".js") || name.endsWith(".py") || name.endsWith(".kt")) {
                activity.contentResolver.openInputStream(uri)?.use { ins ->
                    contentSnippet = ins.bufferedReader().readText().take(3500)
                }
            }
        } catch (_: Exception) {}
        cb(uri, name, mime, contentSnippet)
    }

    private fun saveTextToDownloads(context: Context, content: String) {
        try {
            val fileName = "ShershaAI_${System.currentTimeMillis()}.txt"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ShershaAI")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw Exception("Insert failed")
                context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                Toast.makeText(context, "Saved: Downloads/ShershaAI/$fileName", Toast.LENGTH_LONG).show()
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ShershaAI")
                dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { it.write(content.toByteArray(Charsets.UTF_8)) }
                Toast.makeText(context, "Saved: Download/ShershaAI/${file.name}", Toast.LENGTH_LONG).show()
            }
        } catch (_: Exception) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Shersha AI", content))
            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
        }
    }

    private fun convertImageUriToPdf(context: Context, imgUri: Uri, onDone: (Boolean, String) -> Unit) {
        executor.execute {
            try {
                val bmp = context.contentResolver.openInputStream(imgUri)?.use {
                    BitmapFactory.decodeStream(it)
                } ?: throw Exception("Could not read attached image")

                val doc = PdfDocument()
                val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, 1).create()
                val page = doc.startPage(pageInfo)
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                doc.finishPage(page)

                val fileName = "ShershaAI_PDF_${System.currentTimeMillis()}.pdf"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ShershaAI")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val outUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw Exception("MediaStore insert failed")
                    resolver.openOutputStream(outUri)?.use { doc.writeTo(it) }
                        ?: throw Exception("Failed to open PDF output stream")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(outUri, values, null, null)
                    doc.close()
                    mainHandler.post { onDone(true, "PDF saved in Downloads / ShershaAI / $fileName") }
                } else {
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ShershaAI")
                    dir.mkdirs()
                    val file = File(dir, fileName)
                    FileOutputStream(file).use { doc.writeTo(it) }
                    doc.close()
                    MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("application/pdf"), null)
                    mainHandler.post { onDone(true, "PDF saved: Downloads/ShershaAI/$fileName") }
                }
            } catch (e: Exception) {
                mainHandler.post { onDone(false, "PDF conversion failed: ${e.message ?: "error"}") }
            }
        }
    }

    private fun brandWithShershaWatermark(src: Bitmap): Bitmap {
        // 1. Cleanly trim bottom 6.5% where upstream watermark strip appears
        val cropH = (src.height * 0.935f).toInt().coerceAtLeast(100)
        val cropped = Bitmap.createBitmap(src, 0, 0, src.width, cropH)
        val out = cropped.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)

        // 2. Draw sleek translucent pill badge with "✨ Shersha AI" in bottom-right
        val text = "✨ Shersha AI"
        val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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
        val rect = RectF(
            out.width - tw - padX * 2f - margin,
            out.height - th - padY * 2f - margin,
            out.width - margin,
            out.height - margin
        )
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(165, 5, 11, 24)
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 0, 240, 255)
            style = Paint.Style.STROKE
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

    private fun buildCandidateImageUrls(prompt: String, seed: Long): List<String> {
        val enc = URLEncoder.encode(prompt.trim(), "UTF-8")
        return listOf(
            "https://image.pollinations.ai/prompt/$enc?width=1024&height=1024&nologo=true&model=flux&seed=$seed",
            "https://image.pollinations.ai/prompt/$enc?width=768&height=768&nologo=true&model=turbo&seed=$seed",
            "https://image.pollinations.ai/prompt/$enc?width=768&height=768&nologo=true&seed=$seed",
            "https://pollinations.ai/p/$enc?width=768&height=768&nologo=true&seed=$seed"
        )
    }

    private fun fetchBitmapWithFallbacks(primaryUrl: String, promptForFallback: String): Bitmap? {
        cachedBitmaps[primaryUrl]?.let { return it }
        val seed = (System.currentTimeMillis() % 99999)
        val urls = mutableListOf(primaryUrl)
        if (promptForFallback.isNotBlank()) {
            urls.addAll(buildCandidateImageUrls(promptForFallback, seed))
        }
        for (candidate in urls.distinct()) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(candidate).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20000
                    readTimeout = 45000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", BROWSER_UA)
                    setRequestProperty("Accept", "image/webp,image/png,image/jpeg,image/*,*/*;q=0.8")
                }
                val code = conn.responseCode
                if (code !in 200..299) continue
                val ct = (conn.contentType ?: "").lowercase()
                if (ct.contains("text/html") || ct.contains("application/json")) continue
                val raw = conn.inputStream.use { BitmapFactory.decodeStream(it) } ?: continue
                if (raw.width < 64 || raw.height < 64) continue
                val branded = brandWithShershaWatermark(raw)
                cachedBitmaps[primaryUrl] = branded
                return branded
            } catch (_: Exception) {
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
        return null
    }

    private fun saveBitmapToGallery(context: Context, bmp: Bitmap, onDone: (Boolean, String) -> Unit) {
        executor.execute {
            try {
                val fileName = "ShershaAI_${System.currentTimeMillis()}.jpg"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ShershaAI")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw Exception("MediaStore insert returned null")
                    resolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    } ?: throw Exception("Failed to open output stream")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    mainHandler.post { onDone(true, "Saved in Gallery / Pictures / ShershaAI") }
                } else {
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "ShershaAI")
                    dir.mkdirs()
                    val file = File(dir, fileName)
                    FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                    MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
                    mainHandler.post { onDone(true, "Saved: Pictures/ShershaAI/$fileName") }
                }
            } catch (e: Exception) {
                mainHandler.post { onDone(false, "Save failed: ${e.message ?: "error"}") }
            }
        }
    }

    private fun downloadImage(context: Context, imgUrl: String, imgPrompt: String) {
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
            val branded = fetchBitmapWithFallbacks(imgUrl, imgPrompt)
            if (branded != null) {
                saveBitmapToGallery(context, branded) { _, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            } else {
                mainHandler.post {
                    Toast.makeText(context, "Image server busy — tap Retry or try again in a few seconds", Toast.LENGTH_LONG).show()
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
        var attachedUri: Uri? = null
        var attachedName = ""
        var attachedMime = ""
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
                (activity.resources.displayMetrics.heightPixels * 0.85f).toInt()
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
            isSmoothScrollingEnabled = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val chatList = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(2), d(6), d(2), d(10))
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
                val imgFrame = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = roundedBox("#070E1F", "#24355B", 14 * dp, d(1))
                    setPadding(d(6), d(6), d(6), d(6))
                    layoutParams = LinearLayout.LayoutParams(d(236), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = d(8)
                    }
                }
                val loaderBox = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(d(12), d(28), d(12), d(28))
                }
                val spinner = ProgressBar(activity).apply {
                    isIndeterminate = true
                    layoutParams = LinearLayout.LayoutParams(d(30), d(30)).apply { bottomMargin = d(8) }
                }
                val statusTv = TextView(activity).apply {
                    text = "✨ Generating HD image..."
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#93C5FD"))
                }
                val retryBtn = TextView(activity).apply {
                    text = "↻ Retry Image"
                    textSize = 11.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#030712"))
                    background = roundedBox(accent, accent, 14 * dp, 1)
                    setPadding(d(12), d(6), d(12), d(6))
                    visibility = View.GONE
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = d(10) }
                }
                loaderBox.addView(spinner)
                loaderBox.addView(statusTv)
                loaderBox.addView(retryBtn)

                val iv = ImageView(activity).apply {
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    visibility = View.GONE
                    layoutParams = LinearLayout.LayoutParams(d(224), d(224))
                }

                imgFrame.addView(loaderBox)
                imgFrame.addView(iv)
                bubble.addView(imgFrame)

                fun startLoadImage() {
                    loaderBox.visibility = View.VISIBLE
                    spinner.visibility = View.VISIBLE
                    retryBtn.visibility = View.GONE
                    statusTv.text = "✨ Generating HD image..."
                    iv.visibility = View.GONE

                    executor.execute {
                        val bmp = fetchBitmapWithFallbacks(msg.imageUrl, msg.imagePrompt)
                        mainHandler.post {
                            if (bmp != null) {
                                loaderBox.visibility = View.GONE
                                iv.setImageBitmap(bmp)
                                iv.visibility = View.VISIBLE
                                scrollToBottom()
                            } else {
                                spinner.visibility = View.GONE
                                statusTv.text = "Image server slow/busy hai.\nRetry dabayein — dobara try hoga."
                                retryBtn.visibility = View.VISIBLE
                                scrollToBottom()
                            }
                        }
                    }
                }
                retryBtn.setOnClickListener {
                    cachedBitmaps.remove(msg.imageUrl)
                    startLoadImage()
                }
                startLoadImage()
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
                        if (msg.imageUrl.isNotBlank()) downloadImage(activity, msg.imageUrl, msg.imagePrompt)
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

        fun pushMessage(role: String, text: String, imageUrl: String = "", imagePrompt: String = ""): AiMsg {
            val m = AiMsg(
                id = "${System.currentTimeMillis()}_${messages.size}",
                role = role,
                text = text,
                imageUrl = imageUrl,
                imagePrompt = imagePrompt
            )
            messages.add(m)
            saveMessages(activity, messages)
            renderMessageBubble(m)
            return m
        }

        // Attachment chip bar
        val attachBanner = TextView(activity).apply {
            visibility = View.GONE
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            background = roundedBox("#0E1D38", "#38BDF8", 12 * dp, d(1))
            setPadding(d(10), d(5), d(10), d(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(6) }
            setOnClickListener {
                attachedUri = null
                attachedName = ""
                attachedMime = ""
                attachedContent = ""
                visibility = View.GONE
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
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = d(7) }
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

        fun generatePhoto(promptText: String, isLogo: Boolean = false) {
            val base = promptText.trim().ifBlank { "futuristic glowing cyber city at night" }
            val enhanced = if (isLogo) {
                "$base, modern minimalist vector emblem logo design, centered icon, vibrant neon glow on dark background, clean sharp edges, professional branding"
            } else {
                base
            }
            pushMessage("user", if (isLogo) "🎨 Logo: $base" else "🖼 Photo: $base")
            val seed = System.currentTimeMillis() % 99999
            val enc = URLEncoder.encode(enhanced, "UTF-8")
            val imgUrl = "https://image.pollinations.ai/prompt/$enc?width=1024&height=1024&nologo=true&model=flux&seed=$seed"
            pushMessage(
                "model",
                "✨ ${if (isLogo) "Logo" else "Photo"} ready: $base\n(Save karne ke liye '⬇ Download Photo' dabayein)",
                imgUrl,
                enhanced
            )
        }

        fun sendPrompt(userPrompt: String) {
            val qLow = userPrompt.lowercase()

            // Real Image -> PDF Conversion (no fake AI link!)
            val isAttachedImage = attachedUri != null && (
                attachedMime.startsWith("image/") ||
                    attachedName.lowercase().endsWith(".jpg") ||
                    attachedName.lowercase().endsWith(".jpeg") ||
                    attachedName.lowercase().endsWith(".png") ||
                    attachedName.lowercase().endsWith(".webp")
                )
            val wantsPdf = qLow.contains("pdf") && listOf("convert", "bana", "bnao", "create", "make", "change").any { qLow.contains(it) }
            if (isAttachedImage && wantsPdf) {
                val targetUri = attachedUri!!
                val displayName = attachedName
                pushMessage("user", "$userPrompt  📎 $displayName")
                attachedUri = null; attachedName = ""; attachedMime = ""; attachedContent = ""
                attachBanner.visibility = View.GONE
                val progressTv = TextView(activity).apply {
                    text = "📄 Converting $displayName to high-quality PDF..."
                    textSize = 12f
                    setTextColor(Color.parseColor("#93C5FD"))
                    setPadding(d(6), d(4), d(6), d(6))
                }
                chatList.addView(progressTv)
                scrollToBottom()
                convertImageUriToPdf(activity, targetUri) { ok, msg ->
                    chatList.removeView(progressTv)
                    pushMessage("model", if (ok) "✅ $msg" else "❌ $msg")
                }
                return
            }

            // Photo / Logo detection (English + Hindi/Hinglish)
            val isLogo = qLow.contains("logo") || qLow.contains("लोगो")
            val wantsVisual = isLogo || listOf("photo", "image", "pic", "picture", "banner", "poster", "wallpaper", "draw", "sketch", "फोटो", "इमेज").any { qLow.contains(it) }
            val hasAction = listOf("bana", "banak", "bnao", "create", "generate", "make", "design", "draw", "बना").any { qLow.contains(it) }
            if (qLow.startsWith("photo:") || qLow.startsWith("logo:") || (wantsVisual && hasAction)) {
                val cleaned = userPrompt
                    .replace(Regex("(?i)\\b(mujhe|ek|achcha|acha|sa|ka|naam|se|banakar do|bana kar do|banake do|bana ke do|banao|bana do|banaa do|banaa|bana|bnao|generate|create|make|design|kar do|photo:|logo:)\\b"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                generatePhoto(cleaned.ifBlank { userPrompt }, isLogo = isLogo)
                return
            }

            val fileNote = if (attachedName.isNotBlank()) "\n[Attached file: $attachedName]" + (if (attachedContent.isNotBlank()) "\nFile content:\n$attachedContent" else "") else ""
            val finalPrompt = userPrompt + fileNote
            pushMessage("user", userPrompt + (if (attachedName.isNotBlank()) "  📎 $attachedName" else ""))
            attachedUri = null; attachedName = ""; attachedMime = ""; attachedContent = ""
            attachBanner.visibility = View.GONE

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
                                setRequestProperty("User-Agent", BROWSER_UA)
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
            generatePhoto(p.ifBlank { "futuristic glowing cyber city at night 4k" }, isLogo = false)
        }
        addChip("🎨 Logo Maker") {
            val p = promptInputRef?.text?.toString()?.trim().orEmpty()
            promptInputRef?.setText("")
            generatePhoto(p.ifBlank { "Shersha AI neon lion emblem" }, isLogo = true)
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
            pushMessage("model", "Hi! Main Shersha AI Studio hoon ✨\n• Koi bhi sawaal poochhein (All Languages)\n• '🖼 Create Photo' ya '🎨 Logo Maker' se HD photo/logo banayein\n• Image attach karke 'Convert to PDF' bole toh real high-quality PDF banega!\n• Chat auto-save hota hai — jahan chhoda tha wahin se start karein!")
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
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = d(7) }
            setOnClickListener {
                if (onRequestFilePick != null) {
                    pendingAttachmentCallback = { uri, name, mime, snippet ->
                        attachedUri = uri
                        attachedName = name
                        attachedMime = mime
                        attachedContent = snippet
                        attachBanner.text = "📎 Attached: $name  (tap to remove)"
                        attachBanner.visibility = View.VISIBLE
                    }
                    onRequestFilePick()
                } else {
                    Toast.makeText(activity, "File picker unavailable", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val promptEt = EditText(activity).apply {
            hint = "Ask AI, logo, photo, or image to PDF..."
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
}
