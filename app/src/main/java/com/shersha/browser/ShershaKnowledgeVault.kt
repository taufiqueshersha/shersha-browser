package com.shersha.browser

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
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

object ShershaKnowledgeVault {
    private const val PREF_NAME = "shersha_knowledge_vault"
    private const val KEY_ITEMS = "vault_items_v1"

    data class VaultItem(
        val id: String,
        val title: String,
        val snippet: String,
        val url: String,
        val createdAt: Long
    )

    private fun cardBg(fill: String, stroke: String, radius: Float, strokeW: Int = 2) = GradientDrawable().apply {
        setColor(Color.parseColor(fill))
        cornerRadius = radius
        setStroke(strokeW, Color.parseColor(stroke))
    }

    private fun btnBg(fill: String, radius: Float) = GradientDrawable().apply {
        setColor(Color.parseColor(fill))
        cornerRadius = radius
    }

    fun loadItems(context: Context): MutableList<VaultItem> {
        val out = mutableListOf<VaultItem>()
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    VaultItem(
                        id = o.optString("id", System.nanoTime().toString()),
                        title = o.optString("title", "Saved Note"),
                        snippet = o.optString("snippet", ""),
                        url = o.optString("url", ""),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
            out
        } catch (_: Exception) {
            out
        }
    }

    private fun persistItems(context: Context, list: List<VaultItem>) {
        val trimmed = if (list.size > 100) list.takeLast(100) else list
        val arr = JSONArray()
        for (it in trimmed) {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("snippet", it.snippet)
                put("url", it.url)
                put("createdAt", it.createdAt)
            })
        }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, arr.toString())
            .apply()
    }

    fun saveSnippet(context: Context, title: String, snippet: String, url: String) {
        val cleanSnippet = snippet.trim()
        if (cleanSnippet.isEmpty() && url.isBlank()) return
        val list = loadItems(context)
        list.add(
            0,
            VaultItem(
                id = "${System.currentTimeMillis()}_${list.size}",
                title = title.trim().ifBlank { "AI Knowledge Snippet" }.take(80),
                snippet = cleanSnippet.take(2500),
                url = url.trim(),
                createdAt = System.currentTimeMillis()
            )
        )
        persistItems(context, list)
    }

    fun show(
        activity: Activity,
        currentTitle: String,
        currentUrl: String,
        onOpenUrl: (String) -> Unit,
        onAskAi: (String) -> Unit
    ) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(16), d(16), d(16), d(14))
        }

        root.addView(TextView(activity).apply {
            text = "📚 AI Knowledge Vault"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = "Saved bookmarks, AI answers & snippets — search or ask AI anytime"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(3), 0, d(10))
        })

        val etSearch = EditText(activity).apply {
            hint = "Search saved notes, links or snippets..."
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#0F1A33", "#334155", 14 * dp, d(1))
            setPadding(d(12), d(8), d(12), d(8))
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(8) }
        }
        root.addView(etSearch)

        val btnSavePage = Button(activity).apply {
            text = "+ Save Current Webpage"
            isAllCaps = false
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712"))
            background = btnBg(theme.accent, 14 * dp)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(10) }
        }
        root.addView(btnSavePage)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isSmoothScrollingEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.44f).toInt()
            )
            addView(listBox)
        }
        val dateFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

        fun render(query: String) {
            listBox.removeAllViews()
            val q = query.trim().lowercase()
            val all = loadItems(activity)
            val filtered = if (q.isEmpty()) all else all.filter {
                it.title.lowercase().contains(q) || it.snippet.lowercase().contains(q) || it.url.lowercase().contains(q)
            }
            if (filtered.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = if (q.isEmpty()) "Vault abhi khali hai.\nAI message par '🔖 Save' dabayein ya upar se current page save karein."
                           else "Koi saved snippet '$query' se match nahi hua."
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(d(12), d(24), d(12), d(24))
                })
                return
            }
            for (item in filtered) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg("#0F1A33", "#2A395F", 14 * dp, d(1))
                    setPadding(d(12), d(9), d(12), d(9))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = d(8) }
                }
                card.addView(TextView(activity).apply {
                    text = item.title
                    textSize = 13f
                    maxLines = 1
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                })
                card.addView(TextView(activity).apply {
                    text = dateFmt.format(Date(item.createdAt)) + (if (item.url.isNotBlank()) " • ${item.url.take(36)}" else "")
                    textSize = 10f
                    maxLines = 1
                    setTextColor(Color.parseColor("#64748B"))
                    setPadding(0, d(1), 0, d(4))
                })
                if (item.snippet.isNotBlank()) {
                    card.addView(TextView(activity).apply {
                        text = item.snippet.take(180)
                        textSize = 11.5f
                        maxLines = 3
                        setTextColor(Color.parseColor("#CBD5E1"))
                        setPadding(0, 0, 0, d(6))
                    })
                }
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                fun mkBtn(lbl: String, hex: String, onClick: () -> Unit): TextView {
                    return TextView(activity).apply {
                        text = lbl
                        textSize = 11f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(Color.parseColor(hex))
                        setPadding(0, d(2), d(12), d(2))
                        setOnClickListener { onClick() }
                    }
                }
                row.addView(mkBtn("✨ Ask AI", "#34D399") {
                    dlg.dismiss()
                    onAskAi("Using this saved note from my Knowledge Vault:\nTitle: ${item.title}\n${item.snippet.take(1200)}\n\nPlease summarize key insights and next steps.")
                })
                if (item.url.startsWith("http")) {
                    row.addView(mkBtn("🌐 Open", "#38BDF8") {
                        dlg.dismiss()
                        onOpenUrl(item.url)
                    })
                }
                row.addView(mkBtn("Copy", theme.accent) {
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Vault", item.snippet.ifBlank { item.url }))
                    Toast.makeText(activity, "Copied!", Toast.LENGTH_SHORT).show()
                })
                row.addView(mkBtn("Delete", "#F87171") {
                    val updated = loadItems(activity).filter { it.id != item.id }
                    persistItems(activity, updated)
                    render(etSearch.text.toString())
                })
                card.addView(row)
                listBox.addView(card)
            }
        }

        btnSavePage.setOnClickListener {
            if (currentUrl.startsWith("http")) {
                saveSnippet(activity, currentTitle.ifBlank { currentUrl }, "Saved webpage bookmark: $currentUrl", currentUrl)
                Toast.makeText(activity, "🔖 Saved to Knowledge Vault!", Toast.LENGTH_SHORT).show()
                render(etSearch.text.toString())
            } else {
                Toast.makeText(activity, "Open a webpage first to save", Toast.LENGTH_SHORT).show()
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                render(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        render("")
        root.addView(scroll)
        root.addView(Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = btnBg("#1E293B", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(10) }
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }
}
