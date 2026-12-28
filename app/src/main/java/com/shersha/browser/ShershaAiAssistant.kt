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
    private const val KEY_PROXY = "gemini_proxy_url"
    // Optional: paste your deployed Apps Script Web App or Cloudflare Worker URL here once for all users
    private const val DEFAULT_PROXY_URL = "https://script.google.com/macros/s/AKfycbwAYKKkHc07OvzdVZjo1SiT9-hgNHO2garAtgEezFU56SRyOGbBkEW7DFKhVv_ecHVQ/exec"
    private val conversationHistory = mutableListOf<Pair<String, String>>() // (role, text)

    private fun getProxyUrl(context: Context): String {
        return DEFAULT_PROXY_URL
    }

    private fun saveProxyUrl(context: Context, url: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROXY, url.trim())
            .apply()
    }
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
            val hasKey = getApiKey(activity).isNotBlank() || getProxyUrl(activity).isNotBlank()
            text = "● SHERSHA AI ONLINE"
            textSize = 10f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(if (hasKey) "#34D399" else "#38BDF8"))
        }
        titleCol.addView(titleTv)
        titleCol.addView(modeBadge)

        val btnKey = TextView(activity).apply {
            visibility = android.view.View.GONE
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
        val btnClearChat = TextView(activity).apply {
            text = "🗑"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            background = roundedBox("#111B33", "#334155", 16 * dp, d(1))
            setPadding(d(9), d(5), d(9), d(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = d(7) }
        }
        header.addView(titleCol)
        header.addView(btnClearChat)
        header.addView(btnClose)
        sheet.addView(header)

        // Key setup dialog
        btnKey.setOnClickListener {
            val proxyInput = EditText(activity).apply {
                hint = "Proxy URL (Apps Script / Cloudflare Worker)"
                setText(getProxyUrl(activity))
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#64748B"))
                background = roundedBox("#0F172A", "#38BDF8", 12 * dp, d(1))
                setPadding(d(12), d(10), d(12), d(10))
            }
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
                    text = "Local AI bina key ke kaam karta hai. Full Gemini 3.5 Flash-Lite / 3.6 Flash chat ke liye apni free Google AI Studio key daalein (sirf phone me save hogi)."
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, 0, 0, d(10))
                })
                addView(TextView(activity).apply {
                    text = "🔒 Server Proxy URL (Recommended — zero key in APK):"
                    textSize = 11f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#38BDF8"))
                    setPadding(0, 0, 0, d(4))
                })
                addView(proxyInput)
                addView(TextView(activity).apply {
                    text = "OR Personal Gemini API Key (optional):"
                    textSize = 11f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, d(10), 0, d(4))
                })
                addView(input)
                addView(TextView(activity).apply {
                    text = "🔗 Get Free Gemini API Key (Google AI Studio)"
                    textSize = 11.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#38BDF8"))
                    setPadding(0, d(10), 0, d(2))
                    setOnClickListener {
                        dialog.dismiss()
                        onLoadUrl("https://aistudio.google.com/app/apikey")
                    }
                })
            }
            AlertDialog.Builder(activity)
                .setTitle("⚙ AI Engine Settings")
                .setView(wrap)
                .setPositiveButton("Save") { _, _ ->
                    saveProxyUrl(activity, proxyInput.text.toString())
                    saveApiKey(activity, input.text.toString())
                    val hasKey = getApiKey(activity).isNotBlank() || getProxyUrl(activity).isNotBlank()
                    modeBadge.text = "● SHERSHA AI ONLINE"
                    modeBadge.setTextColor(Color.parseColor(if (hasKey) "#34D399" else "#38BDF8"))
                    Toast.makeText(activity, if (hasKey) "Gemini Cloud AI enabled!" else "Switched to Smart Local AI", Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton("Clear All") { _, _ ->
                    saveProxyUrl(activity, "")
                    saveApiKey(activity, "")
                    modeBadge.text = "● FREE CLOUD AI ACTIVE • NO KEY NEEDED"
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
        btnClearChat.setOnClickListener {
            conversationHistory.clear()
            chatList.removeAllViews()
            Toast.makeText(activity, "New chat started", Toast.LENGTH_SHORT).show()
        }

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

        // Helper to extract current page title + visible text safely (ASCII-encoded, zero quote/newline crashes)
        fun extractPageText(callback: (title: String, body: String) -> Unit) {
            val liveUrl = try { webView?.url ?: currentUrl } catch (_: Exception) { currentUrl }
            if (webView == null || liveUrl.isBlank() || liveUrl.startsWith("about:") || liveUrl.startsWith("file:")) {
                callback("", "")
                return
            }
            val js = "(function(){try{" +
                "var t=document.title||'';" +
                "var hs=[];var els=document.querySelectorAll('h1,h2,h3');" +
                "for(var i=0;i<els.length&&hs.length<10;i++){var x=(els[i].innerText||els[i].textContent||'').replace(/\\s+/g,' ').trim();if(x.length>2)hs.push(x);}" +
                "var rawTxt=(document.body&&(document.body.innerText||document.body.textContent))||(document.documentElement&&(document.documentElement.innerText||document.documentElement.textContent))||'';" +
                "var p=rawTxt.replace(/\\s+/g,' ').trim().slice(0,6000);" +
                "return encodeURIComponent(JSON.stringify({title:t,headings:hs.join(' • '),text:p}));" +
                "}catch(e){return '';}})();"
            try {
                webView.evaluateJavascript(js) { raw ->
                    try {
                        if (raw.isNullOrBlank() || raw == "null") {
                            callback(webView.title ?: "", "")
                            return@evaluateJavascript
                        }
                        var s = raw.trim()
                        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
                            s = s.substring(1, s.length - 1)
                        }
                        val decoded = java.net.URLDecoder.decode(s, "UTF-8")
                        val obj = JSONObject(decoded)
                        val title = obj.optString("title", webView.title ?: "")
                        val headings = obj.optString("headings", "")
                        val body = obj.optString("text", "")
                        val merged = if (headings.isNotBlank()) "Headings: $headings\n\n$body" else body
                        callback(title, merged)
                    } catch (_: Exception) {
                        callback(webView.title ?: "", "")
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

        fun trySimpleMath(raw: String): String? {
            val expr = raw.replace(" ", "").replace("×", "*").replace("÷", "/")
            val m = Regex("^(-?\\d+(?:\\.\\d+)?)([+\\-*/])(-?\\d+(?:\\.\\d+)?)$").find(expr) ?: return null
            val a = m.groupValues[1].toDoubleOrNull() ?: return null
            val op = m.groupValues[2]
            val b = m.groupValues[3].toDoubleOrNull() ?: return null
            val res = when (op) {
                "+" -> a + b
                "-" -> a - b
                "*" -> a * b
                "/" -> if (b != 0.0) a / b else return "Zero se divide nahi kar sakte."
                else -> return null
            }
            val fmt = if (res % 1.0 == 0.0) res.toLong().toString() else String.format("%.4f", res).trimEnd('0').trimEnd('.')
            return "🧮 $a $op $b = $fmt"
        }

        fun localAnswer(query: String, title: String, body: String): String {
            val q = query.trim().lowercase()
            // 1. Friendly conversational greetings
            if (q in setOf("hi", "hello", "hey", "hii", "hiii", "namaste", "salam", "assalam", "hola", "yo")) {
                return "Hello! 😊 Main Shersha AI Copilot hoon.\n\nAap mujhse yeh sab karwa sakte hain:\n• 📝 Open webpage ka Summary / Key Points\n• 🧮 Quick math (jaise 125*8)\n• ⏰ Date & Time\n• ✍️ Email / Application draft\n• 🌐 Hindi translation\n\nKoi bhi sawaal, summary ya draft likh kar bhejein — Shersha AI madad ke liye ready hai! ✨"
            }
            if (q.contains("kaise ho") || q.contains("how are you") || q.contains("kya haal")) {
                return "Main bilkul badhiya hoon! 🚀 Aaj main aapki kya madad karun?"
            }
            if (q.contains("who are you") || q.contains("tum kaun") || q.contains("your name") || q.contains("naam kya")) {
                return "Main **Shersha AI Copilot** hoon — Shersha Browser ka built-in smart assistant. Page summaries, Q&A, math, drafts, aur optional Gemini 3.5 Flash-Lite / 3.6 Flash cloud chat ke liye bana hoon! ✨"
            }
            if (q.contains("thank") || q.contains("shukriya") || q.contains("dhanyawad") || q == "thx") {
                return "Welcome! 😊 Jab bhi zaroorat ho bas poochh lena."
            }
            // 2. Date / Time
            if (q.contains("time") || q.contains("kitne baje") || q.contains("samay")) {
                val fmt = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
                return "⏰ Abhi time hai: $fmt"
            }
            if (q.contains("date") || q.contains("tareekh") || q.contains("aaj kya din")) {
                val fmt = java.text.SimpleDateFormat("EEEE, dd MMMM yyyy", java.util.Locale.getDefault()).format(java.util.Date())
                return "📅 Aaj ki date: $fmt"
            }
            // 3. Simple math calculator
            trySimpleMath(q)?.let { return it }
            // 4. Draft / Email / Application
            if (q.contains("email") || q.contains("mail") || q.contains("draft") || q.contains("letter") || q.contains("application")) {
                return "✍️ Professional Email / Application Draft:\n\nSubject: Regarding $query\n\nDear Sir/Madam,\n\nI hope you are doing well. I am writing regarding $query. Please let me know the next steps and required details at your earliest convenience.\n\nBest regards,\n[Your Name]"
            }
            // 5. Page summarize / key points
            if (q.contains("summar") || q.contains("summary") || q.contains("short") || q.contains("key point") || q.contains("heading")) {
                return localSummarize(title, body)
            }
            // 6. Smart webpage Q&A if a page is open
            if (body.isNotBlank()) {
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
                    "Is page par '$query' ka exact match nahi mila. Niche short summary di hai:\n\n" + localSummarize(title, body)
                }
            }
            // 7. Helpful fallback for unrecognized offline text
            return "Samjha nahi: \"$query\" 🤔\n\nLocal AI mode mein aap yeh try kar sakte hain:\n• 'hi', 'time', 'date', ya math (e.g. '450*12')\n• 'draft email for leave'\n• Kisi website par jaakar 'Summarize Page'\n\nKisi website par jaakar 'Summarize Page' dabayein ya apna sawaal thoda aur detail mein likhein! ✨"
        }

        fun runGeminiOrLocal(userPrompt: String, includePage: Boolean = true) {
            addBubble(userPrompt, isUser = true)
            val apiKey = getApiKey(activity)
            val proxyUrl = getProxyUrl(activity)
            extractPageText { title, body ->
                // If user asked pure quick math / time / date, answer instantaneously
                val qLow = userPrompt.trim().lowercase()
                if (apiKey.isBlank() && (trySimpleMath(qLow) != null || qLow in setOf("time", "date", "kitne baje", "aaj kya din"))) {
                    addBubble(localAnswer(userPrompt, title, body), isUser = false)
                    return@extractPageText
                }
                addBubble("✨ Thinking with Shersha AI...", isUser = false)
                val thinkingIdx = chatList.childCount - 1
                executor.execute {
                    val reply = try {
                        val ctx = if (includePage && body.isNotBlank()) {
                            "\n\nWebpage Title: $title\nContent: ${body.take(1800)}"
                        } else ""
                        if (proxyUrl.isNotBlank()) {
                            val histArr = JSONArray()
                            val recent = synchronized(conversationHistory) { conversationHistory.takeLast(12).toList() }
                            for ((role, msg) in recent) {
                                histArr.put(JSONObject().apply {
                                    put("role", role)
                                    put("text", msg.take(1800))
                                })
                            }
                            val pBody = JSONObject().apply {
                                put("prompt", userPrompt)
                                put("title", title)
                                put("content", if (includePage) body.take(4500) else "")
                                put("history", histArr)
                            }
                            val pUrl = URL(proxyUrl)
                            val pConn = (pUrl.openConnection() as HttpURLConnection).apply {
                                requestMethod = "POST"
                                connectTimeout = 15000
                                readTimeout = 30000
                                instanceFollowRedirects = true
                                doOutput = true
                                setRequestProperty("Content-Type", "application/json")
                            }
                            pConn.instanceFollowRedirects = false
                            OutputStreamWriter(pConn.outputStream, "UTF-8").use { it.write(pBody.toString()) }
                            var finalConn = pConn
                            var pCode = finalConn.responseCode
                            var redirects = 0
                            while (pCode in listOf(301, 302, 303, 307, 308) && redirects < 4) {
                                val loc = finalConn.getHeaderField("Location") ?: break
                                finalConn = (URL(loc).openConnection() as HttpURLConnection).apply {
                                    requestMethod = "GET"
                                    connectTimeout = 15000
                                    readTimeout = 30000
                                    instanceFollowRedirects = false
                                }
                                pCode = finalConn.responseCode
                                redirects++
                            }
                            val pStream = if (pCode in 200..299) finalConn.inputStream else finalConn.errorStream
                            val pResp = BufferedReader(InputStreamReader(pStream, "UTF-8")).use { it.readText() }
                            val pJson = JSONObject(pResp)
                            if (pJson.optBoolean("ok", false)) {
                                pJson.optString("text", "").trim().ifBlank { localAnswer(userPrompt, title, body) }
                            } else {
                                "⚠️ Proxy error: ${pJson.optString("error", "HTTP $pCode")}\n\n" + localAnswer(userPrompt, title, body)
                            }
                        } else if (apiKey.isNotBlank()) {
                            val payload = JSONObject().apply {
                                put("contents", JSONArray().put(
                                    JSONObject().put("parts", JSONArray().put(
                                        JSONObject().put("text", "You are Shersha AI Copilot inside Shersha Browser. Answer concisely and clearly (match Hindi/Hinglish/English to user's prompt).\n\nUser: $userPrompt$ctx")
                                    ))
                                ))
                            }
                            val models = listOf(
                                "gemini-3.5-flash-lite",
                                "gemini-3.6-flash",
                                "gemini-3.1-flash-lite",
                                "gemini-3.8-flash"
                            )
                            var successText: String? = null
                            var lastCode = 0
                            for (model in models) {
                                try {
                                    val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                                    val conn = (url.openConnection() as HttpURLConnection).apply {
                                        requestMethod = "POST"
                                        connectTimeout = 12000
                                        readTimeout = 25000
                                        doOutput = true
                                        setRequestProperty("Content-Type", "application/json")
                                        setRequestProperty("x-goog-api-key", apiKey)
                                    }
                                    OutputStreamWriter(conn.outputStream, "UTF-8").use { it.write(payload.toString()) }
                                    val code = conn.responseCode
                                    lastCode = code
                                    if (code in 200..299) {
                                        val respText = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8")).use { it.readText() }
                                        val json = JSONObject(respText)
                                        val t = json.getJSONArray("candidates")
                                            .getJSONObject(0)
                                            .getJSONObject("content")
                                            .getJSONArray("parts")
                                            .getJSONObject(0)
                                            .optString("text", "")
                                            .trim()
                                        if (t.isNotBlank()) {
                                            successText = t
                                            break
                                        }
                                    } else if (code == 401 || code == 403) {
                                        break
                                    }
                                } catch (_: Exception) {
                                    // Try next active Gemini model
                                }
                            }
                            successText ?: run {
                                // Smooth fallback to Free No-Key Cloud AI before Local AI
                                try {
                                    val fullPrompt = "You are Shersha AI Copilot, a warm, intelligent assistant. Always reply in the EXACT same language & script the user wrote in (Hindi, Hinglish, English, Urdu, Bengali, Tamil, Telugu, Marathi, Gujarati, Punjabi, Bhojpuri, Arabic, Spanish, etc.). Answer accurately and conversationally.\nUser: $userPrompt$ctx".take(1900)
                                    val enc = URLEncoder.encode(fullPrompt, "UTF-8")
                                    val pUrl = URL("https://gen.pollinations.ai/text/$enc")
                                    val pConn = (pUrl.openConnection() as HttpURLConnection).apply {
                                        requestMethod = "GET"
                                        connectTimeout = 10000
                                        readTimeout = 20000
                                        setRequestProperty("User-Agent", "ShershaBrowser/3.4")
                                    }
                                    if (pConn.responseCode in 200..299) {
                                        val pTxt = BufferedReader(InputStreamReader(pConn.inputStream, "UTF-8")).use { it.readText() }.trim()
                                        if (pTxt.isNotBlank()) return@run pTxt
                                    }
                                } catch (_: Exception) {}
                                if (lastCode == 401 || lastCode == 403) {
                                    "⚠️ API Key invalid/blocked ($lastCode). Nayi key dalein ya key clear karke Free Cloud AI use karein.\n\n" + localAnswer(userPrompt, title, body)
                                } else {
                                    localAnswer(userPrompt, title, body)
                                }
                            }
                        } else {
                            // Free No-Key Cloud AI via Pollinations (https://gen.pollinations.ai/text/...)
                            val fullPrompt = "You are Shersha AI Copilot, a warm, intelligent assistant. Always reply in the EXACT same language & script the user wrote in (Hindi, Hinglish, English, Urdu, Bengali, Tamil, Telugu, Marathi, Gujarati, Punjabi, Bhojpuri, Arabic, Spanish, etc.). Answer accurately and conversationally.\nUser: $userPrompt$ctx".take(1900)
                            val enc = URLEncoder.encode(fullPrompt, "UTF-8")
                            val url = URL("https://gen.pollinations.ai/text/$enc")
                            val conn = (url.openConnection() as HttpURLConnection).apply {
                                requestMethod = "GET"
                                connectTimeout = 12000
                                readTimeout = 25000
                                setRequestProperty("User-Agent", "ShershaBrowser/3.4")
                            }
                            val code = conn.responseCode
                            if (code in 200..299) {
                                val text = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8")).use { it.readText() }.trim()
                                if (text.isNotBlank()) text else localAnswer(userPrompt, title, body)
                            } else {
                                localAnswer(userPrompt, title, body)
                            }
                        }
                    } catch (_: Exception) {
                        localAnswer(userPrompt, title, body)
                    }
                    mainHandler.post {
                        if (thinkingIdx in 0 until chatList.childCount) {
                            chatList.removeViewAt(thinkingIdx)
                        }
                        synchronized(conversationHistory) {
                            conversationHistory.add("user" to userPrompt)
                            conversationHistory.add("model" to reply)
                            while (conversationHistory.size > 24) {
                                conversationHistory.removeAt(0)
                            }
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
