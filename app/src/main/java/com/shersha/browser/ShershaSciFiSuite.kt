package com.shersha.browser

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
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
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ShershaSciFiSuite {
    private const val PREF_NAME = "shersha_scifi_prefs"
    private const val KEY_MEMORY = "neural_memory_v1"
    private const val KEY_BUDGET_LIMIT = "finbot_budget_limit"
    private const val KEY_EXPENSES = "finbot_expenses_v1"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun cardBg(fill: String, stroke: String, radius: Float, strokeW: Int = 2) = GradientDrawable().apply {
        setColor(Color.parseColor(fill))
        cornerRadius = radius
        setStroke(strokeW, Color.parseColor(stroke))
    }

    private fun btnBg(fill: String, radius: Float) = GradientDrawable().apply {
        setColor(Color.parseColor(fill))
        cornerRadius = radius
    }

    // ── #1 Shersha Neural Memory (Smart Semantic Web History Search) ──
    fun recordVisit(ctx: Context, title: String, url: String) {
        if (url.isBlank() || !url.startsWith("http")) return
        try {
            val host = (Uri.parse(url).host ?: "").removePrefix("www.").lowercase()
            val arr = try { JSONArray(prefs(ctx).getString(KEY_MEMORY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            if (arr.length() > 0 && arr.optJSONObject(0)?.optString("url") == url) return
            val out = JSONArray()
            out.put(JSONObject().apply {
                put("title", title.ifBlank { host }.take(100))
                put("url", url)
                put("host", host)
                put("ts", System.currentTimeMillis())
            })
            val cap = arr.length().coerceAtMost(240)
            for (i in 0 until cap) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("url") != url) out.put(o)
            }
            prefs(ctx).edit().putString(KEY_MEMORY, out.toString()).apply()
        } catch (_: Exception) {}
    }

    fun showNeuralMemoryDialog(activity: Activity, onOpenUrl: (String) -> Unit) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val dateFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(16), d(16), d(16), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "🧠 Shersha Neural Memory"
            textSize = 18f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = "Smart history search — try 'today', 'yesterday', 'last week', 'pds', 'shoe'"
            textSize = 11f; setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(3), 0, d(10))
        })
        val etSearch = EditText(activity).apply {
            hint = "Describe the page you visited..."
            textSize = 12.5f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#0F1A33", "#334155", 14 * dp, d(1))
            setPadding(d(12), d(8), d(12), d(8)); setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(10) }
        }
        root.addView(etSearch)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isSmoothScrollingEnabled = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (activity.resources.displayMetrics.heightPixels * 0.45f).toInt())
            addView(listBox)
        }

        fun render(rawQuery: String) {
            listBox.removeAllViews()
            val arr = try { JSONArray(prefs(activity).getString(KEY_MEMORY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            val qLow = rawQuery.trim().lowercase()
            val now = System.currentTimeMillis()
            val dayMs = 86_400_000L

            val stopWords = setOf("the", "a", "an", "maine", "tha", "thi", "ka", "ki", "ke", "ek", "dekha", "page", "site", "website", "last", "week", "yesterday", "today", "aaj", "kal", "pichle", "hafte", "mein", "par")
            val tokens = qLow.split(Regex("\\s+")).filter { it.length >= 2 && it !in stopWords }

            val filterMinTs = when {
                qLow.contains("today") || qLow.contains("aaj") -> now - dayMs
                qLow.contains("yesterday") || qLow.contains("kal") -> now - 2 * dayMs
                qLow.contains("last week") || qLow.contains("pichle hafte") -> now - 8 * dayMs
                else -> 0L
            }

            data class Scored(val obj: JSONObject, val score: Int)
            val results = mutableListOf<Scored>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ts = o.optLong("ts", 0L)
                if (ts < filterMinTs) continue
                val hay = "${o.optString("title")} ${o.optString("host")} ${o.optString("url")}".lowercase()
                var sc = if (qLow.isEmpty()) 10 else 0
                if (tokens.isEmpty() && filterMinTs > 0L) sc = 10
                for (tk in tokens) {
                    if (o.optString("title").lowercase().contains(tk)) sc += 5
                    else if (o.optString("host").lowercase().contains(tk)) sc += 4
                    else if (hay.contains(tk)) sc += 2
                }
                if (sc > 0) results.add(Scored(o, sc))
            }
            val sorted = results.sortedWith(compareByDescending<Scored> { it.score }.thenByDescending { it.obj.optLong("ts", 0L) }).take(40)

            if (sorted.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = if (arr.length() == 0) "Abhi Neural Memory khali hai.\nWebsites browse karte hi automatic index ho jayengi!"
                           else "Koi matching page nahi mila '$rawQuery' ke liye."
                    textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(d(10), d(24), d(10), d(24))
                })
                return
            }
            for (s in sorted) {
                val o = s.obj
                val url = o.optString("url")
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg("#0F1A33", "#2A395F", 13 * dp, d(1))
                    setPadding(d(11), d(8), d(11), d(8))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(7) }
                    setOnClickListener { dlg.dismiss(); onOpenUrl(url) }
                }
                row.addView(TextView(activity).apply {
                    text = o.optString("title", "Page")
                    textSize = 12.5f; maxLines = 1; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.WHITE)
                })
                row.addView(TextView(activity).apply {
                    text = "${dateFmt.format(Date(o.optLong("ts", 0L)))} • ${o.optString("host")}"
                    textSize = 10.5f; maxLines = 1; setTextColor(Color.parseColor(theme.accent))
                })
                listBox.addView(row)
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: Editable?) {}
        })
        render("")
        root.addView(scroll)
        root.addView(Button(activity).apply {
            text = "Close"; isAllCaps = false; setTextColor(Color.WHITE); background = btnBg("#1E293B", 14 * dp)
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    // ── #3 Smart Fin-Bot (Local Monthly Budget & Neon Expense Graph) ──
    private class BudgetGraphView(
        ctx: Context,
        private val spent: Double,
        private val limit: Double,
        private val catTotals: Map<String, Double>,
        private val accentHex: String
    ) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val accent = Color.parseColor(accentHex)

            // Progress bar track
            val barRect = RectF(10f, 18f, w - 10f, 44f)
            p.color = Color.parseColor("#1E293B")
            canvas.drawRoundRect(barRect, 14f, 14f, p)

            val ratio = if (limit > 0) (spent / limit).toFloat().coerceIn(0f, 1f) else 0f
            val fillColor = when {
                ratio >= 0.9f -> Color.parseColor("#F43F5E")
                ratio >= 0.7f -> Color.parseColor("#FBBF24")
                else -> Color.parseColor("#34D399")
            }
            if (ratio > 0f) {
                p.color = fillColor
                canvas.drawRoundRect(RectF(10f, 18f, 10f + (w - 20f) * ratio, 44f), 14f, 14f, p)
            }

            // Category bars
            val entries = catTotals.entries.toList().sortedByDescending { it.value }.take(4)
            val maxVal = (entries.maxOfOrNull { it.value } ?: 1.0).coerceAtLeast(1.0)
            var y = 70f
            val barColors = listOf(accent, Color.parseColor("#A855F7"), Color.parseColor("#38BDF8"), Color.parseColor("#FBBF24"))
            entries.forEachIndexed { idx, (cat, v) ->
                p.color = Color.parseColor("#CBD5E1")
                p.textSize = 24f
                canvas.drawText(cat, 10f, y + 18f, p)
                val barStart = w * 0.34f
                val maxBarW = w - barStart - 110f
                val bw = (v / maxVal * maxBarW).toFloat().coerceAtLeast(8f)
                p.color = barColors[idx % barColors.size]
                canvas.drawRoundRect(RectF(barStart, y + 2f, barStart + bw, y + 22f), 8f, 8f, p)
                p.color = Color.WHITE
                canvas.drawText("₹${v.toInt()}", barStart + bw + 12f, y + 19f, p)
                y += 38f
            }
        }
    }

    fun showFinBotDialog(activity: Activity) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val cats = arrayOf("Shopping", "Bills", "Food", "Travel", "Other")
        var selectedCat = cats[0]

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(16), d(16), d(16), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "📊 Smart Fin-Bot Budget"
            textSize = 18f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor(theme.accent))
        })
        val summaryTv = TextView(activity).apply {
            textSize = 12f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.WHITE)
            setPadding(0, d(4), 0, d(6))
        }
        root.addView(summaryTv)

        val graphHolder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(graphHolder)

        val limitRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, d(6), 0, d(6))
        }
        val etLimit = EditText(activity).apply {
            hint = "Monthly Budget ₹"
            setText(prefs(activity).getFloat(KEY_BUDGET_LIMIT, 15000f).toInt().toString())
            textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#0F1A33", "#334155", 10 * dp, d(1)); setPadding(d(10), d(6), d(10), d(6)); setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(6) }
        }
        val btnSetLimit = Button(activity).apply {
            text = "Set Limit"; isAllCaps = false; textSize = 11.5f; setTextColor(Color.parseColor("#030712")); background = btnBg(theme.accent, 10 * dp)
        }
        limitRow.addView(etLimit); limitRow.addView(btnSetLimit)
        root.addView(limitRow)

        val etTitle = EditText(activity).apply {
            hint = "Expense item (e.g. Shoes, Electricity)"
            textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#0F1A33", "#334155", 10 * dp, d(1)); setPadding(d(10), d(6), d(10), d(6)); setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(6) }
        }
        val addRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val etAmt = EditText(activity).apply {
            hint = "Amount ₹"
            textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#0F1A33", "#334155", 10 * dp, d(1)); setPadding(d(10), d(6), d(10), d(6)); setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(6) }
        }
        val btnCat = Button(activity).apply {
            text = selectedCat; isAllCaps = false; textSize = 11.5f; setTextColor(Color.WHITE); background = btnBg("#1E293B", 10 * dp)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = d(6) }
            setOnClickListener {
                val next = (cats.indexOf(selectedCat) + 1) % cats.size
                selectedCat = cats[next]
                text = selectedCat
            }
        }
        val btnAdd = Button(activity).apply {
            text = "+ Add"; isAllCaps = false; textSize = 11.5f; setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712")); background = btnBg("#34D399", 10 * dp)
        }
        addRow.addView(etAmt); addRow.addView(btnCat); addRow.addView(btnAdd)
        root.addView(etTitle); root.addView(addRow)

        fun renderGraph() {
            val limit = prefs(activity).getFloat(KEY_BUDGET_LIMIT, 15000f).toDouble()
            val arr = try { JSONArray(prefs(activity).getString(KEY_EXPENSES, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            var total = 0.0
            val catMap = linkedMapOf<String, Double>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val amt = o.optDouble("amt", 0.0)
                val cat = o.optString("cat", "Other")
                total += amt
                catMap[cat] = (catMap[cat] ?: 0.0) + amt
            }
            val rem = (limit - total).coerceAtLeast(0.0)
            summaryTv.text = "Spent: ₹${total.toInt()} / ₹${limit.toInt()}  •  Remaining: ₹${rem.toInt()}"
            graphHolder.removeAllViews()
            graphHolder.addView(BudgetGraphView(activity, total, limit, catMap, theme.accent).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(105))
            })
        }

        btnSetLimit.setOnClickListener {
            val v = etLimit.text.toString().toFloatOrNull() ?: 15000f
            prefs(activity).edit().putFloat(KEY_BUDGET_LIMIT, v.coerceAtLeast(100f)).apply()
            renderGraph()
        }
        btnAdd.setOnClickListener {
            val amt = etAmt.text.toString().toDoubleOrNull() ?: 0.0
            if (amt <= 0.0) { Toast.makeText(activity, "Valid amount daalein", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            val arr = try { JSONArray(prefs(activity).getString(KEY_EXPENSES, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            arr.put(JSONObject().apply {
                put("title", etTitle.text.toString().trim().ifEmpty { selectedCat })
                put("amt", amt)
                put("cat", selectedCat)
                put("ts", System.currentTimeMillis())
            })
            prefs(activity).edit().putString(KEY_EXPENSES, arr.toString()).apply()
            etTitle.setText(""); etAmt.setText("")
            renderGraph()
        }
        renderGraph()

        val bottomRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, d(8), 0, 0) }
        bottomRow.addView(Button(activity).apply {
            text = "Reset Month"; isAllCaps = false; textSize = 11.5f; setTextColor(Color.parseColor("#F87171")); background = btnBg("#2A1215", 12 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(8) }
            setOnClickListener {
                prefs(activity).edit().putString(KEY_EXPENSES, "[]").apply()
                renderGraph()
            }
        })
        bottomRow.addView(Button(activity).apply {
            text = "Close"; isAllCaps = false; textSize = 11.5f; setTextColor(Color.WHITE); background = btnBg("#1E293B", 12 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { dlg.dismiss() }
        })
        root.addView(bottomRow)
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }
}
