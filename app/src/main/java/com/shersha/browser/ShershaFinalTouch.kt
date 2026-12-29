package com.shersha.browser

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

object ShershaFinalTouch {
    private const val PREF_NAME = "shersha_final_touch_prefs"
    private const val KEY_ECO_MODE = "eco_mode_enabled"
    private const val KEY_PERSONA = "active_persona_id"

    const val PERSONA_PERSONAL = "personal"
    const val PERSONA_WORK = "work"
    const val PERSONA_PRIVATE = "private"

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

    fun isEcoModeEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ECO_MODE, false)

    fun setEcoMode(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ECO_MODE, enabled).apply()
    }

    fun getActivePersona(ctx: Context): String = prefs(ctx).getString(KEY_PERSONA, PERSONA_PERSONAL) ?: PERSONA_PERSONAL

    fun getPersonaLabel(ctx: Context): String = when (getActivePersona(ctx)) {
        PERSONA_WORK -> "💼 Work / Study"
        PERSONA_PRIVATE -> "🕶 Private"
        else -> "👤 Personal"
    }

    // ── #1 Guided AI Task Runner (safe multi-site navigation) ──
    data class AgentTask(val siteLabel: String, val url: String, val note: String)

    fun parseAgentTask(rawPrompt: String): AgentTask? {
        val low = rawPrompt.lowercase().trim()
        fun extractAfter(keywords: List<String>): String {
            var q = rawPrompt
            for (k in keywords) {
                q = q.replace(Regex("(?i)\\b$k\\b"), " ")
            }
            return q.replace(Regex("\\s+"), " ").trim()
        }
        val stripCommon = listOf(
            "par", "pe", "on", "mein", "me", "dhoondo", "dhundo", "search",
            "kro", "karo", "play", "open", "kholo", "sabse", "saste", "cheapest",
            "find", "show", "dikhao", "mujhe", "shersha", "ai", "aur", "review", "check"
        )
        return when {
            low.contains("flipkart") && (low.contains("search") || low.contains("dhoondo") || low.contains("dhundo") || low.contains("find") || low.contains("par") || low.contains("pe")) -> {
                val q = extractAfter(stripCommon + "flipkart").ifBlank { "deals" }
                AgentTask("Flipkart", "https://www.flipkart.com/search?q=${Uri.encode(q)}", "Opening Flipkart search for '$q'. Tip: Sort by Price Low-to-High & check ratings.")
            }
            low.contains("amazon") && (low.contains("search") || low.contains("dhoondo") || low.contains("dhundo") || low.contains("find") || low.contains("par") || low.contains("pe")) -> {
                val q = extractAfter(stripCommon + "amazon").ifBlank { "deals" }
                AgentTask("Amazon India", "https://www.amazon.in/s?k=${Uri.encode(q)}", "Opening Amazon India search for '$q'. Tip: Check seller rating & verified reviews.")
            }
            low.contains("meesho") && (low.contains("search") || low.contains("dhoondo") || low.contains("dhundo") || low.contains("find") || low.contains("par") || low.contains("pe")) -> {
                val q = extractAfter(stripCommon + "meesho").ifBlank { "trending" }
                AgentTask("Meesho", "https://www.meesho.com/search?q=${Uri.encode(q)}", "Opening Meesho search for '$q'.")
            }
            low.contains("youtube") && (low.contains("search") || low.contains("dhoondo") || low.contains("play") || low.contains("par") || low.contains("pe")) -> {
                val q = extractAfter(stripCommon + "youtube")
                if (q.isNotBlank()) AgentTask("YouTube", "https://m.youtube.com/results?search_query=${Uri.encode(q)}", "Opening YouTube search for '$q'.")
                else null
            }
            low.contains("wikipedia") && (low.contains("search") || low.contains("dhoondo") || low.contains("par") || low.contains("pe")) -> {
                val q = extractAfter(stripCommon + "wikipedia")
                if (q.isNotBlank()) AgentTask("Wikipedia", "https://en.wikipedia.org/wiki/Special:Search?search=${Uri.encode(q)}", "Opening Wikipedia for '$q'.")
                else null
            }
            else -> null
        }
    }

    // ── #2 Battery & RAM Optimizer (Eco-Mode AI) ──
    fun showEcoModeDialog(
        activity: Activity,
        totalTabs: Int,
        onFreezeBackgroundTabs: () -> Int
    ) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val ecoOn = isEcoModeEnabled(activity)

        val memInfo = ActivityManager.MemoryInfo()
        try {
            val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.getMemoryInfo(memInfo)
        } catch (_: Exception) {}
        val availMb = memInfo.availMem / (1024 * 1024)
        val totalMb = (memInfo.totalMem / (1024 * 1024)).coerceAtLeast(1)

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(18), d(16), d(18), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "🔋 Battery & RAM Optimizer"
            textSize = 18f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor("#34D399"))
        })
        root.addView(TextView(activity).apply {
            text = "Eco-Mode AI: ${if (ecoOn) "ON ● Saving Battery" else "OFF"}"
            textSize = 11.5f; setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(if (ecoOn) "#34D399" else "#94A3B8"))
            setPadding(0, d(4), 0, d(10))
        })
        root.addView(TextView(activity).apply {
            text = "Open Tabs: $totalTabs\nAvailable RAM: ${availMb} MB / ${totalMb} MB"
            textSize = 13f; setTextColor(Color.WHITE)
            background = cardBg("#0F1A33", "#2A395F", 14 * dp, d(1))
            setPadding(d(12), d(10), d(12), d(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(12) }
        })
        root.addView(Button(activity).apply {
            text = "⚡ Freeze Background Tabs & Boost RAM"
            isAllCaps = false; textSize = 12.5f; setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712")); background = btnBg("#34D399", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(8) }
            setOnClickListener {
                val frozen = onFreezeBackgroundTabs()
                ShershaThemeEngine.recordTabsFrozen(activity, frozen)
                Toast.makeText(activity, "⚡ Froze $frozen background tab(s) to save RAM & battery!", Toast.LENGTH_LONG).show()
                dlg.dismiss()
            }
        })
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(activity).apply {
            text = if (ecoOn) "Eco-Mode OFF" else "Enable Eco-Mode"
            isAllCaps = false; textSize = 12f; setTextColor(Color.WHITE)
            background = btnBg(if (ecoOn) "#475569" else "#0EA5E9", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(6) }
            setOnClickListener {
                setEcoMode(activity, !ecoOn)
                Toast.makeText(activity, "Eco-Mode: ${if (!ecoOn) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
                dlg.dismiss()
            }
        })
        row.addView(Button(activity).apply {
            text = "Close"; isAllCaps = false; textSize = 12f; setTextColor(Color.WHITE)
            background = btnBg("#1E293B", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { dlg.dismiss() }
        })
        root.addView(row)
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    // ── #3 Multi-Persona Profiles (Personal / Work & Study / Private) ──
    fun showPersonaDialog(activity: Activity, onOpenPrivateTab: () -> Unit) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val active = getActivePersona(activity)

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(16), d(16), d(16), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "👥 Multi-Persona Profiles"
            textSize = 18f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = "Active Profile: ${getPersonaLabel(activity)}"
            textSize = 11.5f; setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(3), 0, d(12))
        })

        val options = listOf(
            Triple(PERSONA_PERSONAL, "👤 Personal", "Everyday browsing, videos & shopping (Focus Mode OFF)"),
            Triple(PERSONA_WORK, "💼 Work / Study", "Productivity mode (auto-enables Shersha Zen Focus Shield)"),
            Triple(PERSONA_PRIVATE, "🕶 Private / Isolated", "Launches isolated Incognito tab with no history tracking")
        )
        for ((id, title, desc) in options) {
            val isOn = active == id
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg(if (isOn) "#172547" else "#0F1A33", if (isOn) theme.accent else "#2A395F", 15 * dp, if (isOn) d(2) else d(1))
                setPadding(d(12), d(10), d(12), d(10))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(8) }
                setOnClickListener {
                    prefs(activity).edit().putString(KEY_PERSONA, id).apply()
                    when (id) {
                        PERSONA_WORK -> ShershaGuardAndZen.setFocusMode(activity, true)
                        PERSONA_PERSONAL -> ShershaGuardAndZen.setFocusMode(activity, false)
                        PERSONA_PRIVATE -> onOpenPrivateTab()
                    }
                    Toast.makeText(activity, "Switched to $title", Toast.LENGTH_SHORT).show()
                    dlg.dismiss()
                }
            }
            card.addView(TextView(activity).apply {
                text = title + (if (isOn) "  ✓ ACTIVE" else "")
                textSize = 13.5f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.WHITE)
            })
            card.addView(TextView(activity).apply {
                text = desc; textSize = 11f; setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(0, d(2), 0, 0)
            })
            root.addView(card)
        }
        root.addView(Button(activity).apply {
            text = "Close"; isAllCaps = false; setTextColor(Color.WHITE); background = btnBg("#1E293B", 14 * dp)
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }
}
