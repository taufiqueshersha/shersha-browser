package com.shersha.browser

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

object ShershaTabOrganizer {

    data class TabEntry(
        val index: Int,
        val title: String,
        val url: String,
        val isHome: Boolean,
        val isPrivate: Boolean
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

    fun categorize(entry: TabEntry): String {
        val hay = "${entry.title} ${entry.url}".lowercase()
        return when {
            entry.isHome -> "🏠 Home"
            listOf(".gov.in", ".nic.in", "smartpds", "epos", "aadhaar", "csc", "parivahan", "uidai", "rtps", "bihar").any { hay.contains(it) } -> "🏛 Gov & PDS"
            listOf("youtube", "youtu.be", "vimeo", "twitch", "netflix", "hotstar", "jio", "mp4", "video", "music", "spotify").any { hay.contains(it) } -> "🎬 Video & Media"
            listOf("whatsapp", "instagram", "facebook", "fb.com", "twitter", "x.com", "telegram", "linkedin", "reddit", "snapchat").any { hay.contains(it) } -> "💬 Social"
            listOf("amazon", "flipkart", "meesho", "myntra", "ajio", "shop", "cart", "buy", "price", "store").any { hay.contains(it) } -> "🛒 Shopping"
            listOf(".pdf", "docs.google", "drive.google", "sheet", "slide", "notion", "office", "resume").any { hay.contains(it) } -> "📄 Documents"
            listOf("google.", "bing.", "brave", "duckduckgo", "wikipedia", "news", "ndtv", "bbc", "timesofindia", "hindustan", "dainik").any { hay.contains(it) } -> "🔍 Search & News"
            else -> "🌐 General"
        }
    }

    fun show(
        activity: Activity,
        entries: List<TabEntry>,
        onSelectTab: (Int) -> Unit,
        onCloseTabs: (List<Int>) -> Unit
    ) {
        if (entries.isEmpty()) {
            Toast.makeText(activity, "No open tabs to organize", Toast.LENGTH_SHORT).show()
            return
        }
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val grouped = linkedMapOf<String, MutableList<TabEntry>>()
        for (e in entries) {
            val cat = categorize(e)
            grouped.getOrPut(cat) { mutableListOf() }.add(e)
        }

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(16), d(16), d(16), d(14))
        }

        root.addView(TextView(activity).apply {
            text = "🗂 Smart Tab Organizer (AI)"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = "${entries.size} open tabs sorted into ${grouped.size} smart categories"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(3), 0, d(12))
        })

        val scroll = ScrollView(activity).apply {
            isSmoothScrollingEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.56f).toInt()
            )
        }
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        for ((cat, items) in grouped) {
            val groupCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg("#0F1A33", "#2A395F", 16 * dp, d(1))
                setPadding(d(12), d(10), d(12), d(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = d(10) }
            }

            val headerRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, d(6))
            }
            headerRow.addView(TextView(activity).apply {
                text = "$cat (${items.size})"
                textSize = 13.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor(theme.accent))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (cat != "🏠 Home" && items.size >= 1) {
                headerRow.addView(TextView(activity).apply {
                    text = "Close Group"
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#F87171"))
                    background = cardBg("#2A1215", "#7F1D1D", 10 * dp, d(1))
                    setPadding(d(8), d(3), d(8), d(3))
                    setOnClickListener {
                        val indices = items.map { it.index }.sortedDescending()
                        onCloseTabs(indices)
                        Toast.makeText(activity, "Closed $cat (${items.size})", Toast.LENGTH_SHORT).show()
                        dlg.dismiss()
                    }
                })
            }
            groupCard.addView(headerRow)

            for (t in items) {
                val tabRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg("#091124", "#1E293B", 12 * dp, d(1))
                    setPadding(d(10), d(7), d(10), d(7))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = d(5) }
                    setOnClickListener {
                        onSelectTab(t.index)
                        dlg.dismiss()
                    }
                }
                val prefix = if (t.isPrivate) "🕶 " else ""
                tabRow.addView(TextView(activity).apply {
                    text = prefix + t.title.ifBlank { "Untitled Tab" }
                    textSize = 12.5f
                    maxLines = 1
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                })
                if (t.url.isNotBlank() && !t.isHome) {
                    tabRow.addView(TextView(activity).apply {
                        text = t.url
                        textSize = 10.5f
                        maxLines = 1
                        setTextColor(Color.parseColor("#64748B"))
                    })
                }
                groupCard.addView(tabRow)
            }
            list.addView(groupCard)
        }

        scroll.addView(list)
        root.addView(scroll)

        root.addView(Button(activity).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = btnBg("#1E293B", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(10) }
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }
}
