package com.shersha.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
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
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object ShershaAiAssistant {
    private const val PREF_NAME = "shersha_ai_prefs"
    private const val KEY_CHAT_STORE = "saved_chat_messages_v2"
    private const val KEY_AUTO_SPEAK = "auto_speak_enabled"
    private const val KEY_VOICE_LANG = "voice_input_lang_tag"

    fun getVoiceLang(context: Context): String =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_VOICE_LANG, "hi-IN") ?: "hi-IN"

    private const val KEY_TTS_VOICE_NAME = "tts_selected_voice_name"
    private const val KEY_TTS_PITCH = "tts_pitch_float"
    private const val KEY_TTS_RATE = "tts_rate_float"
    private const val KEY_TTS_PRESET = "tts_preset_name"

    val REGIONAL_VOICE_LANGS = listOf(
        "hi-IN" to "Hindi (हिन्दी)",
        "ur-IN" to "Urdu (اردو)",
        "bho-IN" to "Bhojpuri (भोजपुरी)",
        "ta-IN" to "Tamil (தமிழ்)",
        "bn-IN" to "Bengali (বাংলা)",
        "mr-IN" to "Marathi (मराठी)",
        "en-IN" to "English (India)",
        "auto" to "System Auto"
    )

    fun setVoiceLang(context: Context, tag: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_VOICE_LANG, tag).apply()
    }

    fun getVoiceLangLabel(context: Context): String = when (getVoiceLang(context)) {
        "ur-IN" -> "UR"
        "bho-IN" -> "BHO"
        "ta-IN" -> "TA"
        "bn-IN" -> "BN"
        "mr-IN" -> "MR"
        "en-IN" -> "EN"
        "auto" -> "AUTO"
        else -> "HI"
    }

    fun cycleVoiceLang(context: Context): String {
        val order = listOf("hi-IN", "ur-IN", "bho-IN", "ta-IN", "bn-IN", "mr-IN", "en-IN", "auto")
        val cur = getVoiceLang(context)
        val idx = order.indexOf(cur)
        val next = order[(idx + 1) % order.size]
        setVoiceLang(context, next)
        return next
    }

    fun getTtsPitch(ctx: Context): Float = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getFloat(KEY_TTS_PITCH, 0.96f)
    fun getTtsRate(ctx: Context): Float = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getFloat(KEY_TTS_RATE, 0.98f)
    fun getTtsVoiceName(ctx: Context): String = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(KEY_TTS_VOICE_NAME, "") ?: ""
    fun getTtsPreset(ctx: Context): String = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(KEY_TTS_PRESET, "Pro Anchor") ?: "Pro Anchor"

    private fun saveTtsSettings(ctx: Context, preset: String, pitch: Float, rate: Float, voiceName: String = getTtsVoiceName(ctx)) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_TTS_PRESET, preset)
            .putFloat(KEY_TTS_PITCH, pitch.coerceIn(0.7f, 1.35f))
            .putFloat(KEY_TTS_RATE, rate.coerceIn(0.7f, 1.8f))
            .putString(KEY_TTS_VOICE_NAME, voiceName)
            .apply()
    }

    private fun applyBestVoice(context: Context, engine: TextToSpeech, targetLocale: Locale) {
        try {
            val savedName = getTtsVoiceName(context)
            val available = engine.voices?.filter { !it.isNetworkConnectionRequired || it.quality >= 300 }.orEmpty()
            val explicit = if (savedName.isNotBlank()) available.firstOrNull { it.name == savedName } else null
            if (explicit != null) {
                engine.voice = explicit
                return
            }
            val langMatches = available.filter { it.locale.language.equals(targetLocale.language, ignoreCase = true) }
            val best = langMatches.sortedWith(
                compareByDescending<android.speech.tts.Voice> { it.quality }
                    .thenByDescending { it.locale.country.equals("IN", ignoreCase = true) }
                    .thenBy { it.isNetworkConnectionRequired }
            ).firstOrNull()
            if (best != null) {
                engine.voice = best
            } else {
                engine.language = targetLocale
            }
        } catch (_: Exception) {
            try { engine.language = targetLocale } catch (_: Exception) {}
        }
    }

    fun showVoiceStudioDialog(activity: Activity, onLangChanged: ((String) -> Unit)? = null) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val cfg = ShershaThemeEngine.resolveTheme(activity)
        val dlg = android.app.Dialog(activity)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(16), d(16), d(16))
            background = ShershaThemeEngine.makeGlassDrawable(cfg.glassSurfaceColor, cfg.accentColor, d(22).toFloat(), 3)
        }
        root.addView(TextView(activity).apply {
            text = "🎙 Professional Voice Studio"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.textPrimary)
        })
        root.addView(TextView(activity).apply {
            text = "Preset: ${getTtsPreset(activity)} • Mic: ${getVoiceLangLabel(activity)}"
            textSize = 11.5f
            setTextColor(cfg.accentColor)
            setPadding(0, d(2), 0, d(10))
        })

        val scroll = android.widget.ScrollView(activity)
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(col)

        col.addView(TextView(activity).apply {
            text = "1. STUDIO VOICE PRESETS (Tone & Clarity)"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.accentColor)
            setPadding(0, 0, 0, d(6))
        })
        val presets = listOf(
            Triple("Pro Anchor", 0.96f, 0.98f),
            Triple("Deep Male / Calm", 0.84f, 0.92f),
            Triple("Warm Natural", 1.04f, 0.96f),
            Triple("Crisp Assistant", 1.08f, 1.08f)
        )
        presets.forEach { (name, pitch, rate) ->
            val active = getTtsPreset(activity) == name
            col.addView(Button(activity).apply {
                text = if (active) "✓ $name (Pitch $pitch • Speed ${rate}x)" else "$name (Pitch $pitch • Speed ${rate}x)"
                textSize = 12f
                isAllCaps = false
                setTextColor(if (active) Color.parseColor("#0B1120") else cfg.textPrimary)
                background = ShershaThemeEngine.makeGlassDrawable(
                    if (active) cfg.accentColor else cfg.cardSurfaceColor,
                    cfg.strokeColor,
                    d(12).toFloat(),
                    1
                )
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(38)).apply { bottomMargin = d(5) }
                setOnClickListener {
                    saveTtsSettings(activity, name, pitch, rate)
                    Toast.makeText(activity, "Voice Preset: $name", Toast.LENGTH_SHORT).show()
                    speakText(activity, "Namaste! Main Shersha AI hoon. Aapki selected voice bilkul ready hai.")
                    dlg.dismiss()
                    showVoiceStudioDialog(activity, onLangChanged)
                }
            })
        }

        col.addView(TextView(activity).apply {
            text = "2. REGIONAL VOICE LANGUAGE (Mic & Reply)"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.accentColor)
            setPadding(0, d(10), 0, d(6))
        })
        REGIONAL_VOICE_LANGS.forEach { (tag, label) ->
            val active = getVoiceLang(activity) == tag
            col.addView(Button(activity).apply {
                text = if (active) "✓ $label" else label
                textSize = 12f
                isAllCaps = false
                setTextColor(if (active) Color.parseColor("#0B1120") else cfg.textPrimary)
                background = ShershaThemeEngine.makeGlassDrawable(
                    if (active) Color.parseColor("#34D399") else cfg.cardSurfaceColor,
                    cfg.strokeColor,
                    d(12).toFloat(),
                    1
                )
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(36)).apply { bottomMargin = d(5) }
                setOnClickListener {
                    setVoiceLang(activity, tag)
                    onLangChanged?.invoke(getVoiceLangLabel(activity))
                    Toast.makeText(activity, "Voice Language: $label", Toast.LENGTH_SHORT).show()
                    dlg.dismiss()
                    showVoiceStudioDialog(activity, onLangChanged)
                }
            })
        }

        val testBtn = Button(activity).apply {
            text = "🔊 Test Voice Now"
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#0B1120"))
            background = ShershaThemeEngine.makeGlassDrawable(Color.parseColor("#38BDF8"), Color.parseColor("#38BDF8"), d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(40)).apply { topMargin = d(8); bottomMargin = d(6) }
            setOnClickListener {
                speakText(activity, "Namaste! Main Shersha AI Studio hoon. Ab aap Hindi, Urdu, Bhojpuri, Tamil, Bengali aur Marathi mein bol kar search kar sakte hain.")
            }
        }
        col.addView(testBtn)

        val sysVoiceBtn = Button(activity).apply {
            text = "🎚 Pick Specific Installed Voice"
            isAllCaps = false
            textSize = 12f
            setTextColor(cfg.textPrimary)
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(38))
            setOnClickListener {
                ensureTts(activity) {
                    mainHandler.post {
                        val voices = tts?.voices?.sortedWith(
                            compareByDescending<android.speech.tts.Voice> { it.quality }
                                .thenBy { it.locale.displayLanguage }
                        )?.take(40).orEmpty()
                        if (voices.isEmpty()) {
                            Toast.makeText(activity, "No extra voices found on device", Toast.LENGTH_SHORT).show()
                        } else {
                            val labels = listOf("✨ Auto Best HD Voice") + voices.map { v ->
                                val q = if (v.quality >= 400) "★ HD" else if (v.quality >= 300) "Natural" else "Std"
                                "${v.locale.displayLanguage} (${v.locale.country}) • $q • ${v.name.take(18)}"
                            }
                            AlertDialog.Builder(activity)
                                .setTitle("Select Device TTS Voice")
                                .setItems(labels.toTypedArray()) { _, which ->
                                    val chosen = if (which == 0) "" else voices[which - 1].name
                                    saveTtsSettings(activity, getTtsPreset(activity), getTtsPitch(activity), getTtsRate(activity), chosen)
                                    Toast.makeText(activity, "Voice updated!", Toast.LENGTH_SHORT).show()
                                    speakText(activity, "Voice changed successfully!")
                                }
                                .show()
                        }
                    }
                }
            }
        }
        col.addView(sysVoiceBtn)

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Button(activity).apply {
            text = "Done"
            isAllCaps = false
            setTextColor(cfg.textPrimary)
            background = ShershaThemeEngine.makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(12).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(40)).apply { topMargin = d(8) }
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setContentView(root)
        val dm = activity.resources.displayMetrics
        dlg.window?.setLayout((dm.widthPixels * 0.92).toInt(), (dm.heightPixels * 0.80).toInt())
        dlg.show()
    }
    // Locked server proxy URL (zero API key inside APK, settings permanently hidden)
    private const val DEFAULT_PROXY_URL = "https://script.google.com/macros/s/AKfycbwAYKKkHc07OvzdVZjo1SiT9-hgNHO2garAtgEezFU56SRyOGbBkEW7DFKhVv_ecHVQ/exec"
    private const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val executor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cachedBitmaps = ConcurrentHashMap<String, Bitmap>()
    private var pendingAttachmentCallback: ((uri: Uri, name: String, mime: String, preview: String) -> Unit)? = null
    private var pendingVoiceCallback: ((String) -> Unit)? = null
    private var promptInputRef: EditText? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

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

    // ── Multi-Language Voice TTS Helper ──
    private fun ensureTts(context: Context, onReady: (() -> Unit)? = null) {
        if (tts != null && ttsReady) {
            onReady?.invoke()
            return
        }
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                ttsReady = (status == TextToSpeech.SUCCESS)
                if (ttsReady) onReady?.invoke()
            }
        } catch (_: Exception) {}
    }

    private var podcastSpeed = 1.0f

    fun speakExternal(context: Context, rawText: String) = speakText(context, rawText, podcastSpeed)

    fun stopSpeakingExternal() = stopSpeaking()

    private fun speakText(context: Context, rawText: String, rate: Float = podcastSpeed) {
        val clean = rawText
            .replace(Regex("[✨🖼🎨🎬📝🌐📄📎✅❌⚡🔊👍👎↻🎧🔖🔎✍📚]"), "")
            .trim()
            .take(3600)
        if (clean.isEmpty()) return
        ensureTts(context) {
            try {
                val hasDevanagari = clean.any { it in '\u0900'..'\u097F' }
                val savedTag = getVoiceLang(context)
                val locale = when {
                    hasDevanagari -> Locale("hi", "IN")
                    savedTag == "ur-IN" -> Locale("ur", "IN")
                    savedTag == "ta-IN" -> Locale("ta", "IN")
                    savedTag == "bn-IN" -> Locale("bn", "IN")
                    savedTag == "mr-IN" -> Locale("mr", "IN")
                    savedTag == "en-IN" -> Locale("en", "IN")
                    savedTag == "hi-IN" || savedTag == "bho-IN" -> Locale("hi", "IN")
                    else -> Locale.getDefault()
                }
                tts?.let { engine ->
                    applyBestVoice(context, engine, locale)
                    engine.setPitch(getTtsPitch(context))
                    val effectiveRate = if (rate == 1.0f) getTtsRate(context) else rate
                    engine.setSpeechRate(effectiveRate.coerceIn(0.65f, 2.2f))
                    engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "shersha_ai_${System.currentTimeMillis()}")
                }
            } catch (_: Exception) {}
        }
    }

    private fun stopSpeaking() {
        try { tts?.stop() } catch (_: Exception) {}
    }

    fun deliverVoiceResult(data: Intent?) {
        val cb = pendingVoiceCallback
        pendingVoiceCallback = null
        val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (!spoken.isNullOrEmpty() && cb != null) {
            cb(spoken)
        }
    }

    // ── Local Persistence ──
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

    // ── On-Device ML Kit OCR (Image & PDF Document Reader) ──
    private fun ocrBitmapSync(bmp: Bitmap): String {
        val latch = CountDownLatch(1)
        var resultText = ""
        try {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val input = InputImage.fromBitmap(bmp, 0)
            recognizer.process(input)
                .addOnSuccessListener { visionText ->
                    resultText = visionText.text.orEmpty()
                    latch.countDown()
                }
                .addOnFailureListener {
                    latch.countDown()
                }
            latch.await(12, TimeUnit.SECONDS)
        } catch (_: Exception) {}
        return resultText.trim()
    }

    private fun extractPdfTextViaOcr(context: Context, uri: Uri): String {
        val sb = StringBuilder()
        try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return ""
            pfd.use {
                val renderer = PdfRenderer(it)
                val pages = renderer.pageCount.coerceAtMost(3)
                for (i in 0 until pages) {
                    val page = renderer.openPage(i)
                    val w = (page.width * 2).coerceAtMost(1800)
                    val h = (page.height * 2).coerceAtMost(2400)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()
                    val pageText = ocrBitmapSync(bmp)
                    if (pageText.isNotBlank()) {
                        if (sb.isNotEmpty()) sb.append("\n\n--- Page ${i + 1} ---\n")
                        sb.append(pageText)
                    }
                    bmp.recycle()
                }
                renderer.close()
            }
        } catch (_: Exception) {}
        return sb.toString().take(4500)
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
        Toast.makeText(activity, "📄 Reading $name...", Toast.LENGTH_SHORT).show()
        executor.execute {
            var contentSnippet = ""
            try {
                val lowName = name.lowercase()
                when {
                    mime.startsWith("image/") || lowName.endsWith(".jpg") || lowName.endsWith(".jpeg") || lowName.endsWith(".png") || lowName.endsWith(".webp") -> {
                        val bmp = activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                        if (bmp != null) contentSnippet = ocrBitmapSync(bmp).take(3800)
                    }
                    mime == "application/pdf" || lowName.endsWith(".pdf") -> {
                        contentSnippet = extractPdfTextViaOcr(activity, uri)
                    }
                    mime.startsWith("text/") || listOf(".txt", ".csv", ".json", ".md", ".html", ".js", ".py", ".kt").any { lowName.endsWith(it) } -> {
                        activity.contentResolver.openInputStream(uri)?.use { ins ->
                            contentSnippet = ins.bufferedReader().readText().take(3800)
                        }
                    }
                }
            } catch (_: Exception) {}
            mainHandler.post { cb(uri, name, mime, contentSnippet) }
        }
    }

    // ── Smart Offline AI Mode (Math, Date/Time, Page Summary, Chat Search, Drafts) ──
    private fun evalSafeMath(exprRaw: String): Double? {
        val expr = exprRaw.replace(" ", "").replace("×", "*").replace("÷", "/")
        if (!expr.matches(Regex("[0-9.+\\-*/()%]+")) || expr.length < 3) return null
        if (!expr.any { it in "+-*/%" }) return null
        return try {
            val parser = object {
                var pos = 0
                fun peek() = if (pos < expr.length) expr[pos] else '\u0000'
                fun consume() = expr[pos++]
                fun parseExpr(): Double {
                    var v = parseTerm()
                    while (true) {
                        when (peek()) {
                            '+' -> { consume(); v += parseTerm() }
                            '-' -> { consume(); v -= parseTerm() }
                            else -> return v
                        }
                    }
                }
                fun parseTerm(): Double {
                    var v = parseFactor()
                    while (true) {
                        when (peek()) {
                            '*' -> { consume(); v *= parseFactor() }
                            '/' -> { consume(); val d = parseFactor(); if (d == 0.0) throw ArithmeticException(); v /= d }
                            '%' -> { consume(); v /= 100.0 }
                            else -> return v
                        }
                    }
                }
                fun parseFactor(): Double {
                    if (peek() == '(') {
                        consume()
                        val v = parseExpr()
                        if (peek() == ')') consume()
                        return v
                    }
                    if (peek() == '-') { consume(); return -parseFactor() }
                    val start = pos
                    while (peek().isDigit() || peek() == '.') consume()
                    return expr.substring(start, pos).toDouble()
                }
            }
            val res = parser.parseExpr()
            if (parser.pos != expr.length) null else res
        } catch (_: Exception) {
            null
        }
    }

    private fun buildOfflineReply(
        prompt: String,
        pageTitle: String,
        pageBody: String,
        fileSnippet: String,
        savedMessages: List<AiMsg>
    ): String {
        val qLow = prompt.lowercase().trim()

        // 1. Math calculator
        val mathCandidate = prompt.replace(Regex("(?i)(calculate|what is|kitna hoga|=|\\?)"), "").trim()
        evalSafeMath(mathCandidate)?.let { ans ->
            val formatted = if (ans % 1.0 == 0.0) ans.toLong().toString() else String.format(Locale.US, "%.4f", ans).trimEnd('0').trimEnd('.')
            return "⚡ Offline Mode (Calculator)\n\n$mathCandidate = **$formatted**"
        }

        // 2. Date / Time / Day
        if (listOf("date", "tarikh", "time", "samay", "today", "aaj", "din").any { qLow.contains(it) } && qLow.length < 40) {
            val now = Date()
            val dStr = SimpleDateFormat("EEEE, dd MMMM yyyy", Locale.getDefault()).format(now)
            val tStr = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(now)
            return "⚡ Offline Mode\n\n📅 Date: $dStr\n⏰ Time: $tStr"
        }

        // 3. Local saved chat search
        if (qLow.startsWith("search:") || qLow.startsWith("find:")) {
            val kw = prompt.substringAfter(":").trim().lowercase()
            val hits = savedMessages.filter { it.text.lowercase().contains(kw) }.takeLast(4)
            return if (hits.isEmpty()) "⚡ Offline Mode\n\nSaved chat me '$kw' se koi match nahi mila."
            else "⚡ Offline Mode — Local Search ('$kw'):\n\n" + hits.joinToString("\n\n") { "• ${it.text.take(180)}" }
        }

        // 4. Attached Document / OCR offline reader
        if (fileSnippet.isNotBlank()) {
            val preview = fileSnippet.take(900)
            return "⚡ Offline Mode (OCR / Document Reader)\n\n📄 Extracted Text:\n$preview"
        }

        // 5. Offline Webpage Summarizer
        if (pageBody.isNotBlank() && listOf("summari", "short", "brief", "explain", "samjh", "kya likha", "page").any { qLow.contains(it) }) {
            val sentences = pageBody.split(Regex("(?<=[.।!?])\\s+")).filter { it.length > 25 }.take(5)
            val bullets = if (sentences.isEmpty()) pageBody.take(450) else sentences.joinToString("\n") { "• ${it.trim()}" }
            return "⚡ Offline Mode (Smart Page Summary)\n\n📄 $pageTitle\n\n$bullets"
        }

        // 6. Quick Offline Drafts
        if (qLow.contains("leave") && (qLow.contains("application") || qLow.contains("letter") || qLow.contains("draft"))) {
            return "⚡ Offline Mode (Quick Draft)\n\nSubject: Leave Application\n\nRespected Sir/Madam,\nI respectfully request leave for [1/2] days due to personal work. Kindly grant my request.\n\nSincerely,\n[Your Name]"
        }

        // 7. Greetings
        if (listOf("hi", "hello", "hey", "namaste", "salam", "kaise ho", "how are you").any { qLow == it || qLow.startsWith("$it ") }) {
            return "⚡ Offline Mode\n\nHi! Abhi internet slow/offline lag raha hai, lekin main offline bhi madad kar sakta hoon:\n• Math calculator (jaise `125*8`)\n• Date & Time (`aaj date kya hai`)\n• Photo/PDF OCR reading\n• Open webpage quick summary\n• Saved chat search (`search: keyword`)"
        }

        return if (pageBody.isNotBlank()) {
            "⚡ Offline Mode\n\nInternet busy hai, par active page mil gaya:\n📄 $pageTitle\n\n${pageBody.take(450)}"
        } else {
            "⚡ Offline Mode\n\nNetwork abhi available nahi hai. Internet on karke dobara try karein — tab tak calculator, date/time, OCR reader aur offline drafts chalenge!"
        }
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
        val cropH = (src.height * 0.935f).toInt().coerceAtLeast(100)
        val cropped = Bitmap.createBitmap(src, 0, 0, src.width, cropH)
        val out = cropped.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)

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
                    Toast.makeText(context, "Image server busy — tap Retry or try again", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun show(
        activity: Activity,
        webView: WebView?,
        currentUrl: String,
        onLoadUrl: (String) -> Unit,
        onRequestFilePick: (() -> Unit)? = null,
        onRequestVoiceInput: (() -> Unit)? = null,
        onSmartGroupTabs: (() -> Unit)? = null,
        onCollectTabsSummary: (() -> String)? = null,
        onBrowserCommand: ((String) -> Boolean)? = null,
        onEcoMode: (() -> Unit)? = null,
        onSwitchPersona: (() -> Unit)? = null
    ) {
        val prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        var autoSpeak = prefs.getBoolean(KEY_AUTO_SPEAK, false)
        val theme = AmbitionTheme.getCurrent(activity)
        val accent = theme.accent
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val messages = loadMessages(activity)
        ShershaUltimateSuite.captureCurrentClipboard(activity)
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
            setOnClickListener { stopSpeaking(); dialog.dismiss() }
        }

        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox("#F5070D1D", accent, 24 * dp, d(2))
            setPadding(d(14), d(14), d(14), d(12))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.86f).toInt()
            )
        }

        // Header (settings/key/proxy permanently hidden!)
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
            text = "● ONLINE • VOICE + OCR + OFFLINE READY"
            textSize = 9.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#34D399"))
        })

        val btnAutoSpeak = TextView(activity).apply {
            text = if (autoSpeak) "🔊 ON" else "🔇"
            textSize = 11f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(if (autoSpeak) "#030712" else "#CBD5E1"))
            background = if (autoSpeak) roundedBox("#34D399", "#34D399", 16 * dp, 1)
                         else roundedBox("#111B33", "#334155", 16 * dp, d(1))
            setPadding(d(8), d(5), d(8), d(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = d(6) }
            setOnClickListener {
                autoSpeak = !autoSpeak
                prefs.edit().putBoolean(KEY_AUTO_SPEAK, autoSpeak).apply()
                text = if (autoSpeak) "🔊 ON" else "🔇"
                setTextColor(Color.parseColor(if (autoSpeak) "#030712" else "#CBD5E1"))
                background = if (autoSpeak) roundedBox("#34D399", "#34D399", 16 * dp, 1)
                             else roundedBox("#111B33", "#334155", 16 * dp, d(1))
                if (!autoSpeak) stopSpeaking()
            }
        }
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
            ).apply { rightMargin = d(6) }
        }
        val btnClose = TextView(activity).apply {
            text = "✕"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundedBox("#1E293B", "#334155", 16 * dp, d(1))
            setPadding(d(10), d(5), d(10), d(5))
            setOnClickListener { stopSpeaking(); dialog.dismiss() }
        }
        val btnVault = TextView(activity).apply {
            text = "📚"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = roundedBox("#111B33", "#38BDF8", 16 * dp, d(1))
            setPadding(d(8), d(5), d(8), d(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = d(5) }
        }
        header.addView(titleCol)
        header.addView(btnVault)
        header.addView(btnAutoSpeak)
        header.addView(btnNewChat)
        header.addView(btnClose)
        sheet.addView(header)

        // #2 AI Article Podcast Player Bar (with 0.75x - 2x speed controls)
        val podcastBar = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = roundedBox("#0E1D38", "#FBBF24", 14 * dp, d(1))
            setPadding(d(10), d(7), d(10), d(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(6) }
        }
        val podcastTitleTv = TextView(activity).apply {
            text = "🎧 Podcast Mode"
            textSize = 11.5f
            maxLines = 1
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#FBBF24"))
        }
        val podcastControls = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(5), 0, 0)
        }
        val speedButtons = mutableListOf<Pair<Float, TextView>>()
        var lastPodcastText = ""
        fun refreshSpeedUi() {
            speedButtons.forEach { (rate, tv) ->
                val active = (rate == podcastSpeed)
                tv.setTextColor(Color.parseColor(if (active) "#030712" else "#CBD5E1"))
                tv.background = if (active) roundedBox("#FBBF24", "#FBBF24", 10 * dp, 1)
                                else roundedBox("#111B33", "#334155", 10 * dp, 1)
            }
        }
        for (rate in listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)) {
            val lbl = if (rate % 1f == 0f) "${rate.toInt()}x" else "${rate}x"
            val spTv = TextView(activity).apply {
                text = lbl
                textSize = 10f
                setTypeface(Typeface.DEFAULT_BOLD)
                setPadding(d(7), d(3), d(7), d(3))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = d(4) }
                setOnClickListener {
                    podcastSpeed = rate
                    refreshSpeedUi()
                    if (lastPodcastText.isNotBlank()) speakText(activity, lastPodcastText, rate)
                }
            }
            speedButtons.add(rate to spTv)
            podcastControls.addView(spTv)
        }
        refreshSpeedUi()
        val podcastStop = TextView(activity).apply {
            text = "■ Stop"
            textSize = 10.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#F87171"))
            background = roundedBox("#2A1215", "#7F1D1D", 10 * dp, 1)
            setPadding(d(8), d(3), d(8), d(3))
            setOnClickListener {
                stopSpeaking()
                podcastBar.visibility = View.GONE
            }
        }
        podcastControls.addView(podcastStop)
        podcastBar.addView(podcastTitleTv)
        podcastBar.addView(podcastControls)
        sheet.addView(podcastBar)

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
                    setPadding(0, 0, d(10), 0)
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
                    setPadding(0, 0, d(10), 0)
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
                val speakTv = TextView(activity).apply {
                    text = "🔊 Speak"
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#FBBF24"))
                    setPadding(0, 0, d(10), 0)
                    setOnClickListener { speakText(activity, msg.text) }
                }
                val copyTv = TextView(activity).apply {
                    text = "Copy"
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor(accent))
                    setPadding(0, 0, d(10), 0)
                    setOnClickListener {
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Shersha AI", msg.text.ifBlank { msg.imageUrl }))
                        Toast.makeText(activity, "Copied!", Toast.LENGTH_SHORT).show()
                    }
                }
                val vaultSaveTv = TextView(activity).apply {
                    text = "🔖"
                    textSize = 11f
                    setPadding(0, 0, d(9), 0)
                    setOnClickListener {
                        val t = try { webView?.title ?: "" } catch (_: Exception) { "" }
                        val u = try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
                        ShershaKnowledgeVault.saveSnippet(activity, t.ifBlank { "AI Note" }, msg.text, u)
                        Toast.makeText(activity, "🔖 Saved to AI Knowledge Vault!", Toast.LENGTH_SHORT).show()
                    }
                }
                val dlTv = TextView(activity).apply {
                    text = if (msg.imageUrl.isNotBlank()) "⬇ Photo" else "⬇ Save"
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
                actRow.addView(speakTv)
                actRow.addView(vaultSaveTv)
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
            if (role == "model" && autoSpeak && text.isNotBlank()) {
                speakText(activity, text)
            }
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

        fun triggerFilePicker() {
            if (onRequestFilePick != null) {
                pendingAttachmentCallback = { uri, name, mime, snippet ->
                    attachedUri = uri
                    attachedName = name
                    attachedMime = mime
                    attachedContent = snippet
                    val ocrTag = if (snippet.isNotBlank()) " • ✅ ${snippet.length} chars read" else ""
                    attachBanner.text = "📎 $name$ocrTag  (tap to remove)"
                    attachBanner.visibility = View.VISIBLE
                }
                onRequestFilePick()
            } else {
                Toast.makeText(activity, "File picker unavailable", Toast.LENGTH_SHORT).show()
            }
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
                "✨ ${if (isLogo) "Logo" else "Photo"} ready: $base\n(Save karne ke liye '⬇ Photo' dabayein)",
                imgUrl,
                enhanced
            )
        }

        fun sendPrompt(userPrompt: String) {
            val qLow = userPrompt.lowercase().trim()

            // #4 Voice-to-Action Command Automation
            val liveUrlNow = try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
            if (listOf("group tabs", "organize tabs", "tab organize", "sort tabs").any { qLow.contains(it) }) {
                if (onSmartGroupTabs != null) { stopSpeaking(); dialog.dismiss(); onSmartGroupTabs(); return }
            }
            if (listOf("search history", "neural memory", "find page", "history search").any { qLow.contains(it) }) {
                ShershaSciFiSuite.showNeuralMemoryDialog(activity) { u -> stopSpeaking(); dialog.dismiss(); onLoadUrl(u) }
                return
            }
            if (listOf("fill form", "auto fill", "cv filler", "autofill form").any { qLow.contains(it) }) {
                ShershaAutoFormFiller.showDialog(activity, webView)
                return
            }
            // v4.3.0 Guided AI Task Runner (Flipkart / Amazon / Meesho / YouTube / Wikipedia)
            val agentTask = ShershaFinalTouch.parseAgentTask(userPrompt)
            if (agentTask != null) {
                pushMessage("model", "🤖 Task Runner → ${agentTask.siteLabel}\n${agentTask.note}")
                stopSpeaking()
                dialog.dismiss()
                onLoadUrl(agentTask.url)
                return
            }
            if (onBrowserCommand != null && onBrowserCommand(userPrompt)) {
                pushMessage("model", "🎙️ Done: $userPrompt")
                stopSpeaking()
                dialog.dismiss()
                return
            }
            if (listOf("open budget", "fin bot", "expense tracker", "my budget", "kharch").any { qLow.contains(it) }) {
                ShershaSciFiSuite.showFinBotDialog(activity)
                return
            }
            if (listOf("open vault", "knowledge vault", "show vault", "my notes").any { qLow.contains(it) }) {
                val t = try { webView?.title ?: "" } catch (_: Exception) { "" }
                ShershaKnowledgeVault.show(activity, t, liveUrlNow, { u -> stopSpeaking(); dialog.dismiss(); onLoadUrl(u) }, { p -> sendPrompt(p) })
                return
            }
            if (listOf("focus mode on", "zen mode on", "start focus", "enable focus").any { qLow.contains(it) }) {
                ShershaGuardAndZen.setFocusMode(activity, true)
                pushMessage("model", "🎯 Shersha Zen Focus Mode ON! Distracting sites ab limit rahenge.")
                return
            }
            if (listOf("focus mode off", "zen mode off", "stop focus", "disable focus").any { qLow.contains(it) }) {
                ShershaGuardAndZen.setFocusMode(activity, false)
                pushMessage("model", "🎯 Shersha Zen Focus Mode OFF.")
                return
            }
            if (listOf("scan site", "security check", "shersha guard", "check safe", "is this safe").any { qLow.contains(it) }) {
                ShershaGuardAndZen.showSecurityScanDialog(activity, liveUrlNow)
                return
            }
            if (listOf("podcast mode", "read aloud", "padh kar sunao", "article sunao").any { qLow.contains(it) }) {
                extractPageText { title, body ->
                    if (body.isBlank()) {
                        pushMessage("model", "Pehle koi article ya webpage kholein, phir Podcast Mode bolein!")
                    } else {
                        lastPodcastText = "${title.ifBlank { "Article" }}. $body"
                        podcastTitleTv.text = "🎧 Playing: ${title.ifBlank { "Active Page" }.take(34)}"
                        podcastBar.visibility = View.VISIBLE
                        speakText(activity, lastPodcastText, podcastSpeed)
                    }
                }
                return
            }

            // Real Image -> PDF Conversion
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

            // Photo / Logo detection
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

            val savedFileSnippet = attachedContent
            val fileNote = if (attachedName.isNotBlank()) "\n[Attached file: $attachedName]" + (if (attachedContent.isNotBlank()) "\nExtracted OCR/Text:\n$attachedContent" else "") else ""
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

                    // Smart Offline AI fallback
                    if (reply.isBlank()) {
                        reply = buildOfflineReply(userPrompt, title, body, savedFileSnippet, messages)
                    }
                    mainHandler.post {
                        chatList.removeView(thinkingTv)
                        pushMessage("model", reply)
                    }
                }
            }
        }

        // #1 Smart Contextual Copilot — auto-suggest chip based on active screen/website
        val liveLow = (try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }).lowercase()
        when {
            listOf("amazon", "flipkart", "meesho", "myntra", "ajio", "shop", "cart").any { liveLow.contains(it) } -> {
                addChip("🛒 Compare & Coupons") {
                    sendPrompt("I am on this shopping page. Summarize the product, list key pros/cons, and give smart tips to find the best price or coupons.")
                }
            }
            listOf(".gov.in", ".nic.in", "smartpds", "epos", "aadhaar", "csc", "form", "apply", "login").any { liveLow.contains(it) } -> {
                addChip("🏛 Form Helper") {
                    sendPrompt("Explain step-by-step how to fill or complete this government/online form safely and list required documents.")
                }
            }
        }
        // #2 Article Podcast Mode
        addChip("🎧 Podcast") {
            extractPageText { title, body ->
                if (body.isBlank()) {
                    Toast.makeText(activity, "Open an article or webpage first", Toast.LENGTH_SHORT).show()
                } else {
                    lastPodcastText = "${title.ifBlank { "Article" }}. $body"
                    podcastTitleTv.text = "🎧 Playing: ${title.ifBlank { "Active Page" }.take(34)}"
                    podcastBar.visibility = View.VISIBLE
                    speakText(activity, lastPodcastText, podcastSpeed)
                }
            }
        }
        // #4 Cross-Tab Research & Comparison
        addChip("🔎 Compare Tabs") {
            val summary = onCollectTabsSummary?.invoke().orEmpty()
            if (summary.isBlank()) {
                Toast.makeText(activity, "Open 2+ tabs to compare", Toast.LENGTH_SHORT).show()
            } else {
                sendPrompt("Analyze all my open browser tabs below and create a clear comparison summary and table:\n\n$summary")
            }
        }
        // #5 Built-in Smart Grammar Fixer & Translator
        // #1 Shersha Guard & #3 Shersha Zen quick chips
        // v4.0.0 Ultimate Suite Chips: Scholar, Clipboard, Continuum QR Handoff, Pay & Bills
        // v4.1.0 Sci-Fi Suite Chips: Neural Memory, Smart Fin-Bot, Vision OCR Translate
        addChip("🌌 Zen Space") {
            stopSpeaking(); dialog.dismiss()
            ShershaThemeEngine.showZenSpaceDashboard(
                activity = activity,
                openTabsCount = 1,
                onSearch = { q -> onLoadUrl(if (q.startsWith("http")) q else "https://www.google.com/search?q=" + android.net.Uri.encode(q)) },
                onVoice = { Toast.makeText(activity, "Tap the mic button in Shersha AI", Toast.LENGTH_SHORT).show() },
                onFinBot = { ShershaSciFiSuite.showFinBotDialog(activity) },
                onFormFiller = { ShershaAutoFormFiller.showDialog(activity, webView) },
                onEcoMode = { if (onEcoMode != null) onEcoMode() else ShershaFinalTouch.showEcoModeDialog(activity, 1) { 0 } },
                onSecurityScan = { ShershaGuardAndZen.showSecurityScanDialog(activity, try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }) }
            )
        }
        addChip("📖 Reader") {
            ShershaReaderAndDownloads.showReadingModeDialog(
                activity,
                webView,
                try { webView?.title ?: "" } catch (_: Exception) { "" },
                try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
            )
        }
        addChip("📂 Downloads") {
            ShershaReaderAndDownloads.showSmartDownloadsDialog(activity)
        }
        addChip("🗂 Workspaces") {
            val liveU = try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
            ShershaReaderAndDownloads.showWorkspacesDialog(activity, listOf(liveU)) { u -> stopSpeaking(); dialog.dismiss(); onLoadUrl(u) }
        }
        addChip("⧉ Split") {
            ShershaSplitAndOffline.showSplitScreenDialog(activity, try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl })
        }
        addChip("📥 Offline") {
            ShershaSplitAndOffline.showOfflineLibraryDialog(activity, webView, try { webView?.title ?: "" } catch (_: Exception) { "" }, try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }) { u -> stopSpeaking(); dialog.dismiss(); onLoadUrl(u) }
        }
        addChip("🎨 Theme") {
            ShershaThemeEngine.showThemeStudioDialog(activity)
        }
        addChip("🔋 Eco") {
            if (onEcoMode != null) { stopSpeaking(); dialog.dismiss(); onEcoMode() }
            else ShershaFinalTouch.showEcoModeDialog(activity, 1) { 0 }
        }
        addChip("👥 Profile") {
            if (onSwitchPersona != null) { stopSpeaking(); dialog.dismiss(); onSwitchPersona() }
            else ShershaFinalTouch.showPersonaDialog(activity) {}
        }
        addChip("📝 Fill Form") {
            ShershaAutoFormFiller.showDialog(activity, webView)
        }
        addChip("🧠 Memory") {
            ShershaSciFiSuite.showNeuralMemoryDialog(activity) { u ->
                stopSpeaking()
                dialog.dismiss()
                onLoadUrl(u)
            }
        }
        addChip("📊 Budget") {
            ShershaSciFiSuite.showFinBotDialog(activity)
        }
        addChip("👁 Vision") {
            if (onRequestFilePick != null) {
                pendingAttachmentCallback = { _, name, _, snippet ->
                    if (snippet.isBlank()) {
                        Toast.makeText(activity, "No readable text detected in $name", Toast.LENGTH_SHORT).show()
                    } else {
                        val langs = arrayOf("Hindi (हिन्दी)", "English", "Hinglish", "Urdu (اردو)", "Bengali (বাংলা)")
                        androidx.appcompat.app.AlertDialog.Builder(activity)
                            .setTitle("👁 Vision OCR Translate To")
                            .setItems(langs) { _, idx ->
                                sendPrompt("Shersha Vision OCR read this text from '$name'. Translate it cleanly into ${langs[idx]} and summarize the key message:\n\n$snippet")
                            }
                            .show()
                    }
                }
                onRequestFilePick()
            } else {
                Toast.makeText(activity, "File picker unavailable", Toast.LENGTH_SHORT).show()
            }
        }
        addChip("🎓 Scholar") {
            val opts = arrayOf("🃏 Generate Flashcards (Q&A)", "🧠 Generate Mind Map Outline", "📘 Exam Key Points")
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("🎓 Shersha Scholar")
                .setItems(opts) { _, idx ->
                    when (idx) {
                        0 -> sendPrompt("Create 6 clear Study Flashcards (Q: / A: format) from this page or topic so I can revise easily.")
                        1 -> sendPrompt("Create a clean hierarchical Mind Map outline with main topic, subtopics, and bullet points for this page.")
                        else -> sendPrompt("List the most important exam/revision key points and definitions from this page.")
                    }
                }
                .show()
        }
        addChip("📋 Clipboard") {
            ShershaUltimateSuite.showSmartClipboardDialog(activity) { pasted ->
                promptInputRef?.setText(pasted)
                promptInputRef?.setSelection(pasted.length)
            }
        }
        addChip("🔄 Handoff") {
            val t = try { webView?.title ?: "" } catch (_: Exception) { "" }
            val u = try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
            val lastSummary = messages.lastOrNull { it.role == "model" }?.text.orEmpty()
            ShershaUltimateSuite.showContinuumHandoffDialog(activity, t, u, lastSummary)
        }
        addChip("🪙 Bills") {
            val u = try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
            ShershaUltimateSuite.showPayAndBillsDialog(activity, u)
        }
        addChip("🛡️ Guard") {
            val u = try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
            ShershaGuardAndZen.showSecurityScanDialog(activity, u)
        }
        addChip("🎯 Zen") {
            ShershaGuardAndZen.showZenControlDialog(activity)
        }
        // #2 Tone Changer (Style Editor)
        addChip("🎭 Tone") {
            val typed = promptInputRef?.text?.toString()?.trim().orEmpty()
            val targetText = typed.ifBlank { messages.lastOrNull { it.role == "user" }?.text.orEmpty() }
            if (targetText.isBlank()) {
                Toast.makeText(activity, "Type or paste a message in box first", Toast.LENGTH_SHORT).show()
            } else {
                val tones = arrayOf("Formal", "Casual", "Professional", "Concise (Short)")
                androidx.appcompat.app.AlertDialog.Builder(activity)
                    .setTitle("🎭 Rewrite Tone")
                    .setItems(tones) { _, idx ->
                        promptInputRef?.setText("")
                        sendPrompt("Rewrite the following message in a ${tones[idx]} tone (keep the same language):\n\n$targetText")
                    }
                    .show()
            }
        }
        addChip("✍ Fix Grammar") {
            val typed = promptInputRef?.text?.toString()?.trim().orEmpty()
            if (typed.isEmpty()) {
                Toast.makeText(activity, "Type or paste text in box first", Toast.LENGTH_SHORT).show()
            } else {
                promptInputRef?.setText("")
                sendPrompt("Fix the grammar, spelling, and tone of this message to sound clean and professional (keep the same language):\n\n$typed")
            }
        }
        addChip("🌐 Translate") {
            val typed = promptInputRef?.text?.toString()?.trim().orEmpty()
            val langs = arrayOf("Hindi (हिन्दी)", "English", "Hinglish", "Urdu (اردو)", "Bengali (বাংলা)", "Tamil", "Telugu")
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("🌐 Translate To")
                .setItems(langs) { _, idx ->
                    val targetLang = langs[idx]
                    if (typed.isNotEmpty()) {
                        promptInputRef?.setText("")
                        sendPrompt("Translate the following text accurately into $targetLang:\n\n$typed")
                    } else {
                        sendPrompt("Translate and explain this active webpage clearly into $targetLang.")
                    }
                }
                .show()
        }
        addChip("📄 Read Doc / OCR") { triggerFilePicker() }
        addChip("🗂 Group Tabs") {
            if (onSmartGroupTabs != null) {
                stopSpeaking()
                dialog.dismiss()
                onSmartGroupTabs()
            } else {
                Toast.makeText(activity, "Tab organizer unavailable", Toast.LENGTH_SHORT).show()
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
        addChip("📝 Summarize Page") { sendPrompt("Summarize this page in 5 clear bullet points") }
        addChip("🌐 Hindi Explain") { sendPrompt("Explain this page simply in Hindi") }
        addChip("🎬 Video Script") { sendPrompt("Create a short 15-second cinematic video storyboard script with 3 scenes") }
        chipsScroll.addView(chipsRow)
        sheet.addView(chipsScroll)

        // Restore saved history OR show welcome
        if (messages.isEmpty()) {
            pushMessage("model", "Hi! Main Shersha AI Studio hoon ✨\n• 🎤 Mic dabakar Hindi/English/regional language me bolein\n• 📄 Photo/PDF attach karke OCR se text read karein\n• 🗂 'Group Tabs' se open tabs auto-organize karein\n• ⚡ Offline Mode: bina internet bhi calculator, OCR, drafts & page summary!\n• Chat auto-save hota hai!")
        } else {
            messages.forEach { renderMessageBubble(it) }
        }

        btnVault.setOnClickListener {
            val t = try { webView?.title ?: "" } catch (_: Exception) { "" }
            val u = try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
            ShershaKnowledgeVault.show(
                activity = activity,
                currentTitle = t,
                currentUrl = u,
                onOpenUrl = { target ->
                    stopSpeaking()
                    dialog.dismiss()
                    onLoadUrl(target)
                },
                onAskAi = { prompt -> sendPrompt(prompt) }
            )
        }

        btnNewChat.setOnClickListener {
            stopSpeaking()
            messages.clear()
            saveMessages(activity, messages)
            chatList.removeAllViews()
            pushMessage("model", "New chat started! Bolkar ya likhkar poochhein ✨")
        }

        sheet.addView(chatScroll)
        sheet.addView(attachBanner)

        // Input row: 📎 Upload + 🎤 Voice + EditText + Send
        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(8), 0, 0)
        }
        val uploadBtn = TextView(activity).apply {
            text = "📎"
            textSize = 17f
            gravity = Gravity.CENTER
            background = roundedBox("#111B33", "#3B4A75", 20 * dp, d(1))
            setPadding(d(9), d(8), d(9), d(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = d(5) }
            setOnClickListener { triggerFilePicker() }
        }
        val promptEt = EditText(activity).apply {
            hint = "Ask AI, voice, OCR doc, logo..."
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = roundedBox("#0F172A", "#3B4A75", 20 * dp, d(1))
            setPadding(d(12), d(10), d(12), d(10))
            maxLines = 3
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(5) }
        }
        val micBtn = TextView(activity).apply {
            text = "🎤"
            textSize = 18f
            gravity = Gravity.CENTER
            background = roundedBox("#1E293B", "#FBBF24", 21 * dp, d(2))
            layoutParams = LinearLayout.LayoutParams(d(42), d(42)).apply { rightMargin = d(5) }
            setOnClickListener {
                if (onRequestVoiceInput != null) {
                    stopSpeaking()
                    pendingVoiceCallback = { spoken ->
                        promptEt.setText(spoken)
                        promptEt.setSelection(spoken.length)
                        sendPrompt(spoken)
                    }
                    onRequestVoiceInput()
                } else {
                    Toast.makeText(activity, "Voice input unavailable on this device", Toast.LENGTH_SHORT).show()
                }
            }
        }
        promptInputRef = promptEt
        val sendBtn = Button(activity).apply {
            text = "Send"
            isAllCaps = false
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712"))
            background = roundedBox(accent, accent, 20 * dp, 1)
            setPadding(d(12), d(8), d(12), d(8))
            setOnClickListener {
                val q = promptEt.text.toString().trim()
                if (q.isNotEmpty()) {
                    promptEt.setText("")
                    sendPrompt(q)
                }
            }
        }
        val voiceLangBtn = TextView(activity).apply {
            text = getVoiceLangLabel(activity)
            textSize = 10.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#FBBF24"))
            gravity = Gravity.CENTER
            background = roundedBox("#111B33", "#FBBF24", 16 * dp, d(1))
            setPadding(d(7), d(8), d(7), d(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = d(4) }
            setOnClickListener {
                showVoiceStudioDialog(activity) { newLbl ->
                    text = newLbl
                }
            }
        }
        inputRow.addView(uploadBtn)
        inputRow.addView(micBtn)
        inputRow.addView(voiceLangBtn)
        inputRow.addView(promptEt)
        inputRow.addView(sendBtn)
        val voiceBannerBtn = Button(activity).apply {
            text = "🎤 Tap to Speak (Voice Control • ${getVoiceLangLabel(activity)})"
            textSize = 12f
            isAllCaps = false
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#0B1120"))
            background = roundedBox("#FBBF24", "#F59E0B", 18 * dp, d(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(36)).apply {
                leftMargin = d(10); rightMargin = d(10); bottomMargin = d(6)
            }
            setOnClickListener { micBtn.performClick() }
        }
        sheet.addView(voiceBannerBtn)
        sheet.addView(inputRow)

        overlay.addView(sheet)
        dialog.setContentView(overlay)
        dialog.setOnDismissListener {
            stopSpeaking()
            promptInputRef = null
        }
        dialog.show()
    }
}
