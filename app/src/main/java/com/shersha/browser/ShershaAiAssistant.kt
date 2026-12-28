package com.shersha.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.math.max

object ShershaAiAssistant {
    private const val PREF_NAME = "shersha_ai_prefs"
    private const val KEY_API = "gemini_api_key"
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun getApiKey(context: Context): String {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_API, "")?.trim() ?: ""
    }

    private fun saveApiKey(context: Context, key: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_API, key.trim())
            .apply()
    }

    private fun roundedBox(fill: String, stroke: String, radiusPx: Float, strokeW: Int = 2): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(fill))
            setStroke(strokeW, Color.parseColor(stroke))
        }
    }

    fun show(
        activity: Activity,
        webView: WebView?,
        currentUrl: String,
        onLoadUrl: (String) -> Unit
    ) {
        val theme = AmbitionTheme.getCurrent(activity)
        val accent = theme.accent
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val overlay = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setBackgroundColor(Color.parseColor("#99000000"))
            setPadding(d(8), d(24), d(8), d(10))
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
                (activity.resources.displayMetrics.heightPixels * 0.78f).toInt()
            )
        }

        // Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(2), 0, d(2), d(8))
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(activity).apply {
            text = "✨ Shersha AI Copilot"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(accent))
        }
        val modeBadge = TextView(activity).apply {
            val hasKey = getApiKey(activity).isNotBlank()
            text = if (hasKey) "● GEMINI CLOUD CONNECTED" else "● SMART LOCAL AI • ZERO KEY NEEDED"
            textSize = 10f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(if (hasKey) "#34D399" else "#38BDF8"))
        }
        titleCol.addView(titleTv)
        titleCol.addView(modeBadge)

        val btnKey = TextView(activity).apply {
            text = "⚙ Key"
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = roundedBox("#111B33", "#3B4A75", 16 * dp, d(1))
            setPadding(d(10), d(6), d(10), d(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = d(8) }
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
        header.addView(btnKey)
        header.addView(btnClose)
        sheet.addView(header)

        // Key setup dialog
        btnKey.setOnClickListener {
            val input = EditText(activity).apply {
                hint = "Paste Gemini API Key (optional)"
                setText(getApiKey(activity))
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#64748B"))
                background = roundedBox("#0F172A", accent, 12 * dp, d(1))
                setPadding(d(12), d(10), d(12), d(10))
            }
            val wrap = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(d(16), d(10), d(16), d(6))
                addView(TextView(activity).apply {
                    text = "Local AI bina key ke kaam karta hai. Full Gemini 2.0 Flash chat ke liye apni free Google AI Studio key daalein (sirf phone me save hogi)."
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, 0, 0, d(10))
                })
                addView(input)
            }
            AlertDialog.Builder(activity)
                .setTitle("⚙ AI Engine Settings")
                .setView(wrap)
                .setPositiveButton("Save") { _, _ ->
                    saveApiKey(activity, input.text.toString())
                    val hasKey = getApiKey(activity).isNotBlank()
                    modeBadge.text = if (hasKey) "● GEMINI CLOUD CONNECTED" else "● SMART LOCAL AI • ZERO KEY NEEDED"
                    modeBadge.setTextColor(Color.parseColor(if (hasKey) "#34D399" else "#38BDF8"))
                    Toast.makeText(activity, if (hasKey) "Gemini Cloud AI enabled!" else "Switched to Smart Local AI", Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton("Clear Key") { _, _ ->
                    saveApiKey(activity, "")
                    modeBadge.text = "● SMART LOCAL AI • ZERO KEY NEEDED"
                    modeBadge.setTextColor(Color.parseColor("#38BDF8"))
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // Chat Transcript Scroll
        val chatScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val chatList = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(2), d(6), d(2), d(8))
        }
        chatScroll.addView(chatList)

        fun scrollToBottom() {
            chatScroll.post { chatScroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }

        fun addBubble(text: String, isUser: Boolean, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (isUser) Gravity.END else Gravity.START
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = d(8) }
            }
            val bubble = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = if (isUser) {
                    roundedBox("#1B2D52", accent, 16 * dp, d(1))
                } else {
                    roundedBox("#0F172A", "#2B3A63", 16 * dp, d(1))
                }
                setPadding(d(12), d(9), d(12), d(9))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (isUser) leftMargin = d(40) else rightMargin = d(24)
                }
            }
            val msgTv = TextView(activity).apply {
                this.text = text
                textSize = 13f
                setTextColor(if (isUser) Color.WHITE else Color.parseColor("#E2E8F0"))
                setLineSpacing(2f * dp, 1f)
            }
            bubble.addView(msgTv)
            if (!isUser) {
                val actions = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, d(6), 0, 0)
                }
                val copyBtn = TextView(activity).apply {
                    this.text = "Copy"
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor(accent))
                    setPadding(0, d(2), d(12), 0)
                    setOnClickListener {
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Shersha AI", text))
                        Toast.makeText(activity, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                    }
                }
                actions.addView(copyBtn)
                if (actionLabel != null && onAction != null) {
                    val actBtn = TextView(activity).apply {
                        this.text = actionLabel
                        textSize = 10.5f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(Color.parseColor("#34D399"))
                        setPadding(0, d(2), 0, 0)
                        setOnClickListener { onAction() }
                    }
                    actions.addView(actBtn)
                }
                bubble.addView(actions)
            }
            row.addView(bubble)
            chatList.addView(row)
            scrollToBottom()
        }

        // Helper to extract current page title + visible text safely
        fun extractPageText(callback: (title: String, body: String) -> Unit) {
            if (webView == null || currentUrl.isBlank() || currentUrl.startsWith("about:")) {
                callback("", "")
                return
            }
            val js = """
                (function(){
                  var t = document.title || '';
                  var h = Array.from(document.querySelectorAll('h1,h2')).slice(0,8).map(function(e){return e.innerText.trim();}).filter(Boolean).join(' • ');
                  var p = (document.body && document.body.innerText ? document.body.innerText : '').replace(/\s+/g,' ').trim().slice(0,5500);
                  return JSON.stringify({title:t, headings:h, text:p});
                })();
            """.trimIndent()
            try {
                webView.evaluateJavascript(js) { raw ->
                    try {
                        val clean = if (raw != null && raw != "null") {
                            org.json.JSONTokener(raw).nextValue().toString()
                        } else "{}"
                        val obj = JSONObject(clean)
                        val title = obj.optString("title", "")
                        val headings = obj.optString("headings", "")
                        val body = obj.optString("text", "")
                        val merged = if (headings.isNotBlank()) "Headings: $headings\n\n$body" else body
                        callback(title, merged)
                    } catch (_: Exception) {
                        callback("", "")
                    }
                }
            } catch (_: Exception) {
                callback("", "")
            }
        }

        fun localSummarize(title: String, body: String): String {
            if (body.isBlank()) {
                return "Abhi koi webpage open nahi hai. Kisi bhi website ko khol kar 'Summarize' dabayein, ya mujhse kuch bhi poochhein!"
            }
            val words = body.split(Regex("\\s+")).filter { it.isNotBlank() }
            val readMin = max(1, words.size / 200)
            val sentences = body.split(Regex("(?<=[.!?।])\\s+"))
                .map { it.trim() }
                .filter { it.length in 35..260 }
                .distinct()
            val top = if (sentences.isNotEmpty()) sentences.take(5) else listOf(body.take(260))
            val sb = StringBuilder()
            if (title.isNotBlank()) sb.append("📄 $title\n")
            sb.append("⏱ Approx read: $readMin min (${words.size} words)\n\n")
            top.forEachIndexed { i, s -> sb.append("${i + 1}. $s\n") }
            return sb.toString().trim()
        }

        fun localAnswer(query: String, title: String, body: String): String {
            val q = query.lowercase()
            if (q.contains("email") || q.contains("mail") || q.contains("draft") || q.contains("letter")) {
                return "✍️ Professional Email Draft:\n\nSubject: Regarding $query\n\nDear Sir/Madam,\n\nI hope you are doing well. I am writing regarding $query. Please let me know the next steps and required details at your earliest convenience.\n\nBest regards,\n[Your Name]"
            }
            if (q.contains("summar") || q.contains("summary") || q.contains("short")) {
                return localSummarize(title, body)
            }
            if (body.isBlank()) {
                return "⚡ Local AI Mode: Kisi webpage ke baare mein sawaal poochhne ke liye pehle woh site open karein. Full general AI chat ke liye upar '⚙ Key' button se apni Gemini API key add kar sakte hain."
            }
            val keywords = q.split(Regex("[^a-zA-Z0-9\\u0900-\\u097F]+"))
                .filter { it.length >= 3 && it !in setOf("the", "and", "for", "this", "that", "what", "about", "kya", "hai", "aur", "mein", "karo") }
            val sentences = body.split(Regex("(?<=[.!?।])\\s+"))
                .map { it.trim() }
                .filter { it.length >= 25 }
            val ranked = sentences.map { s ->
                val sl = s.lowercase()
                val score = keywords.count { sl.contains(it) }
                s to score
            }.filter { it.second > 0 }
                .sortedByDescending { it.second }
                .take(4)
                .map { it.first }
            return if (ranked.isNotEmpty()) {
                "🔍 Page se sabse relevant jawab:\n\n" + ranked.joinToString("\n\n") { "• $it" }
            } else {
                "Is page par exact match nahi mila. Niche short summary di hai:\n\n" + localSummarize(title, body)
            }
        }

        fun runGeminiOrLocal(userPrompt: String, includePage: Boolean = true) {
            addBubble(userPrompt, isUser = true)
            val apiKey = getApiKey(activity)
            extractPageText { title, body ->
                if (apiKey.isBlank()) {
                    addBubble(localAnswer(userPrompt, title, body), isUser = false)
                    return@extractPageText
                }
                addBubble("Thinking with Gemini AI...", isUser = false)
                val thinkingIdx = chatList.childCount - 1
                executor.execute {
                    val reply = try {
                        val ctx = if (includePage && body.isNotBlank()) {
                            "\n\nActive Webpage Title: $title\nURL: $currentUrl\nContent:\n${body.take(4500)}"
                        } else ""
                        val payload = JSONObject().apply {
                            put("contents", JSONArray().put(
                                JSONObject().put("parts", JSONArray().put(
                                    JSONObject().put("text", "You are Shersha AI Copilot inside Shersha Browser. Answer concisely and clearly (match Hindi/Hinglish/English to user's prompt).\n\nUser: $userPrompt$ctx")
                                ))
                            ))
                        }
                        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=${URLEncoder.encode(apiKey, "UTF-8")}")
                        val conn = (url.openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            connectTimeout = 15000
                            readTimeout = 25000
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json")
                        }
                        OutputStreamWriter(conn.outputStream, "UTF-8").use { it.write(payload.toString()) }
                        val code = conn.responseCode
                        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                        val respText = BufferedReader(InputStreamReader(stream, "UTF-8")).use { it.readText() }
                        if (code in 200..299) {
                            val json = JSONObject(respText)
                            json.getJSONArray("candidates")
                                .getJSONObject(0)
                                .getJSONObject("content")
                                .getJSONArray("parts")
                                .getJSONObject(0)
                                .optString("text", "No response.")
                        } else {
                            "⚠️ Gemini API error ($code). Key check karein ya local mode use karein."
                        }
                    } catch (e: Exception) {
                        "⚠️ Network/AI error: ${e.message}\n\n" + localAnswer(userPrompt, title, body)
                    }
                    mainHandler.post {
                        if (thinkingIdx in 0 until chatList.childCount) {
                            chatList.removeViewAt(thinkingIdx)
                        }
                        addBubble(reply, isUser = false)
                    }
                }
            }
        }

        // Quick Action Chips
        val chipsScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, d(2), 0, d(8))
        }
        val chipsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun addChip(label: String, onClick: () -> Unit) {
            val chip = TextView(activity).apply {
                text = label
                textSize = 11.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#111A30", accent, 18 * dp, d(1))
                setPadding(d(12), d(7), d(12), d(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = d(7) }
                setOnClickListener { onClick() }
            }
            chipsRow.addView(chip)
        }
        addChip("📝 Summarize Page") { runGeminiOrLocal("Summarize this page in 5 clear bullet points") }
        addChip("🔍 Key Points") { runGeminiOrLocal("Extract the key points and headings from this page") }
        addChip("🌐 Hindi Explain") {
            if (currentUrl.isNotBlank() && currentUrl.startsWith("http")) {
                val enc = URLEncoder.encode(currentUrl, "UTF-8")
                addBubble(
                    "Is webpage ko Hindi mein padhne ke liye niche 'Translate Now' dabayein, ya chat mein apna sawaal poochhein.",
                    isUser = false,
                    actionLabel = "🌐 Translate Now",
                    onAction = {
                        dialog.dismiss()
                        onLoadUrl("https://translate.google.com/translate?sl=auto&tl=hi&u=$enc")
                    }
                )
            } else {
                addBubble("Pehle koi website open karein, phir Hindi Explain dabayein.", isUser = false)
            }
        }
        addChip("✍️ Draft Email") { runGeminiOrLocal("Draft a professional email template") }
        chipsScroll.addView(chipsRow)
        sheet.addView(chipsScroll)

        // Welcome message
        addBubble(
            if (currentUrl.isNotBlank() && currentUrl.startsWith("http"))
                "Hi! Main Shersha AI Copilot hoon ✨\nIs page ko 1-tap summarize karein, Hindi mein samjhein, ya neeche kuch bhi poochhein."
            else
                "Hi! Main Shersha AI Copilot hoon ✨\nKoi bhi webpage open karke uski summary nikalein, ya neeche email/message draft ya sawaal likhein.",
            isUser = false
        )

        sheet.addView(chatScroll)

        // Input row
        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(8), 0, 0)
        }
        val promptEt = EditText(activity).apply {
            hint = "Ask AI about this page or write anything..."
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = roundedBox("#0F172A", "#3B4A75", 20 * dp, d(1))
            setPadding(d(14), d(10), d(14), d(10))
            maxLines = 3
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = d(8)
            }
        }
        val sendBtn = Button(activity).apply {
            text = "Send"
            isAllCaps = false
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712"))
            background = roundedBox(accent, accent, 20 * dp, 1)
            setPadding(d(16), d(8), d(16), d(8))
            setOnClickListener {
                val q = promptEt.text.toString().trim()
                if (q.isNotEmpty()) {
                    promptEt.setText("")
                    runGeminiOrLocal(q)
                }
            }
        }
        inputRow.addView(promptEt)
        inputRow.addView(sendBtn)
        sheet.addView(inputRow)

        overlay.addView(sheet)
        dialog.setContentView(overlay)
        dialog.show()
    }
}
