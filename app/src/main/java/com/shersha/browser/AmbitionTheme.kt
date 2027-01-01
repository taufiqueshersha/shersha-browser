package com.shersha.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.cos
import kotlin.math.sin

object AmbitionTheme {
    private const val PREF_NAME = "shersha_theme_prefs"
    private const val KEY_THEME = "active_theme_id"
    const val STYLE_COSMIC = "COSMIC"
    const val STYLE_FUTURISTIC = "FUTURISTIC"
    const val STYLE_AURORA = "AURORA"

    data class ThemePreset(
        val id: String,
        val name: String,
        val subtitle: String,
        val baseTop: String,
        val baseBottom: String,
        val orb1: String,
        val orb2: String,
        val orb3: String,
        val accent: String,
        val style: String = STYLE_AURORA,
        val badge: String = ""
    )

    val PRESETS = listOf(
        // 3 Animated Space / Cosmic Themes (Antariksh)
        ThemePreset(
            id = "deep_space_nebula",
            name = "Deep Space Nebula",
            subtitle = "Twinkling Stars, Ringed Planet, Nebula & Shooting Stars",
            baseTop = "#030414",
            baseBottom = "#010108",
            orb1 = "#7C3AED",
            orb2 = "#06B6D4",
            orb3 = "#EC4899",
            accent = "#38BDF8",
            style = STYLE_COSMIC,
            badge = "SPACE"
        ),
        ThemePreset(
            id = "interstellar_cosmos",
            name = "Interstellar Cosmos",
            subtitle = "Black Hole Horizon, Golden Accretion Ring & Starfield",
            baseTop = "#06040A",
            baseBottom = "#010103",
            orb1 = "#F59E0B",
            orb2 = "#7C2D12",
            orb3 = "#38BDF8",
            accent = "#FBBF24",
            style = STYLE_COSMIC,
            badge = "SPACE"
        ),
        ThemePreset(
            id = "orbital_station_hud",
            name = "Orbital Station HUD",
            subtitle = "Earth Orbit Blue Glow, Rotating Rings & Space Dust",
            baseTop = "#020B1C",
            baseBottom = "#01040B",
            orb1 = "#0EA5E9",
            orb2 = "#1D4ED8",
            orb3 = "#22D3EE",
            accent = "#22D3EE",
            style = STYLE_COSMIC,
            badge = "SPACE"
        ),
        // 8 Brand-New Full Futuristic Themes
        ThemePreset(
            id = "quantum_cyber",
            name = "Quantum Cyber HUD",
            subtitle = "Neon Cyan Grid, Laser Scanline & HUD Corners",
            baseTop = "#030A18",
            baseBottom = "#02050D",
            orb1 = "#00F0FF",
            orb2 = "#6366F1",
            orb3 = "#0EA5E9",
            accent = "#00F0FF",
            style = STYLE_FUTURISTIC,
            badge = "FEATURED"
        ),
        ThemePreset(
            id = "hologram_matrix",
            name = "Hologram Matrix 2099",
            subtitle = "Bio-Teal Hologram Grid & Emerald Pulse",
            baseTop = "#02110E",
            baseBottom = "#010706",
            orb1 = "#00FF9D",
            orb2 = "#06B6D4",
            orb3 = "#10B981",
            accent = "#00FF9D",
            style = STYLE_FUTURISTIC,
            badge = "FUTURISTIC"
        ),
        ThemePreset(
            id = "hyperion_nova",
            name = "Hyperion Nova",
            subtitle = "Plasma Magenta, Hyper Cyan & Void Nebula",
            baseTop = "#0D041A",
            baseBottom = "#05020C",
            orb1 = "#FF2E93",
            orb2 = "#00E5FF",
            orb3 = "#8B5CF6",
            accent = "#FF2E93",
            style = STYLE_FUTURISTIC,
            badge = "FUTURISTIC"
        ),
        ThemePreset(
            id = "iron_reactor",
            name = "Iron Reactor MK-X",
            subtitle = "Arc-Reactor Blue, Tungsten Steel & Amber Core",
            baseTop = "#070C14",
            baseBottom = "#03060B",
            orb1 = "#38BDF8",
            orb2 = "#F59E0B",
            orb3 = "#0284C7",
            accent = "#38BDF8",
            style = STYLE_FUTURISTIC,
            badge = "FUTURISTIC"
        ),
        ThemePreset(
            id = "synthwave_vapor",
            name = "Synthwave Vapor 84",
            subtitle = "Retro Laser Pink, Sunset Violet & Cyan Grid",
            baseTop = "#140624",
            baseBottom = "#070312",
            orb1 = "#F472B6",
            orb2 = "#A855F7",
            orb3 = "#22D3EE",
            accent = "#F472B6",
            style = STYLE_FUTURISTIC,
            badge = "FUTURISTIC"
        ),
        ThemePreset(
            id = "plasma_void",
            name = "Plasma Void AI",
            subtitle = "Ultraviolet Neural Core & Icy Cyber Halo",
            baseTop = "#080416",
            baseBottom = "#03020A",
            orb1 = "#C084FC",
            orb2 = "#3B82F6",
            orb3 = "#E879F9",
            accent = "#C084FC",
            style = STYLE_FUTURISTIC,
            badge = "FUTURISTIC"
        ),
        ThemePreset(
            id = "orbital_stealth",
            name = "Orbital Stealth",
            subtitle = "Tactical Carbon, Ice-Blue Radar & Silver Glint",
            baseTop = "#06090F",
            baseBottom = "#020305",
            orb1 = "#60A5FA",
            orb2 = "#2DD4BF",
            orb3 = "#94A3B8",
            accent = "#60A5FA",
            style = STYLE_FUTURISTIC,
            badge = "FUTURISTIC"
        ),
        ThemePreset(
            id = "solar_overdrive",
            name = "Solar Overdrive",
            subtitle = "Molten Plasma Gold, Laser Orange & Flare Red",
            baseTop = "#140702",
            baseBottom = "#080301",
            orb1 = "#FF6B00",
            orb2 = "#FACC15",
            orb3 = "#EF4444",
            accent = "#FF8C00",
            style = STYLE_FUTURISTIC,
            badge = "FUTURISTIC"
        ),
        // 6 Classic Aurora Themes
        ThemePreset(
            id = "royal_ambition",
            name = "Royal Ambition",
            subtitle = "Purple, Cyan & Solar Amber Aurora",
            baseTop = "#09071A",
            baseBottom = "#050712",
            orb1 = "#7C3AED",
            orb2 = "#06B6D4",
            orb3 = "#F59E0B",
            accent = "#A855F7",
            style = STYLE_AURORA
        ),
        ThemePreset(
            id = "cyber_neon",
            name = "Cyber Neon",
            subtitle = "Electric Cyan, Blue & Magenta Glow",
            baseTop = "#050A18",
            baseBottom = "#03050C",
            orb1 = "#00F5D4",
            orb2 = "#3B82F6",
            orb3 = "#EC4899",
            accent = "#22D3EE",
            style = STYLE_AURORA
        ),
        ThemePreset(
            id = "golden_lion",
            name = "Golden Lion",
            subtitle = "Royal Gold, Ember & Champagne Aura",
            baseTop = "#120B05",
            baseBottom = "#080503",
            orb1 = "#F59E0B",
            orb2 = "#EA580C",
            orb3 = "#FDE68A",
            accent = "#FBBF24",
            style = STYLE_AURORA
        ),
        ThemePreset(
            id = "emerald_matrix",
            name = "Emerald Matrix",
            subtitle = "Deep Forest, Teal & Mint Energy",
            baseTop = "#04120D",
            baseBottom = "#020806",
            orb1 = "#10B981",
            orb2 = "#14B8A6",
            orb3 = "#34D399",
            accent = "#10B981",
            style = STYLE_AURORA
        ),
        ThemePreset(
            id = "crimson_flame",
            name = "Crimson Flame",
            subtitle = "Midnight Wine, Ruby & Violet Glow",
            baseTop = "#14050B",
            baseBottom = "#080306",
            orb1 = "#F43F5E",
            orb2 = "#FB7185",
            orb3 = "#8B5CF6",
            accent = "#FB7185",
            style = STYLE_AURORA
        ),
        ThemePreset(
            id = "amoled_stealth",
            name = "AMOLED Stealth",
            subtitle = "Pure OLED Black & Subtle Indigo",
            baseTop = "#000000",
            baseBottom = "#000000",
            orb1 = "#4F46E5",
            orb2 = "#1E293B",
            orb3 = "#334155",
            accent = "#818CF8",
            style = STYLE_AURORA
        ),
        ThemePreset(
            id = "black_hole_singularity",
            name = "Black Hole Singularity",
            subtitle = "Event Horizon Gold & Deep Space Violet",
            baseTop = "#03010A",
            baseBottom = "#090418",
            orb1 = "#F59E0B",
            orb2 = "#7C3AED",
            orb3 = "#1E1B4B",
            accent = "#FBBF24",
            style = STYLE_COSMIC
        ),
        ThemePreset(
            id = "anti_gravity_nebula",
            name = "Anti-Gravity Nebula",
            subtitle = "Zero-G Floating Cyan & Neon Magenta",
            baseTop = "#020817",
            baseBottom = "#0B1026",
            orb1 = "#06B6D4",
            orb2 = "#EC4899",
            orb3 = "#3B82F6",
            accent = "#22D3EE",
            style = STYLE_COSMIC
        ),
        ThemePreset(
            id = "supernova_galaxy",
            name = "Supernova Galaxy",
            subtitle = "Pulsing Starfield Coral & Electric Indigo",
            baseTop = "#060312",
            baseBottom = "#140724",
            orb1 = "#F43F5E",
            orb2 = "#6366F1",
            orb3 = "#0EA5E9",
            accent = "#FB7185",
            style = STYLE_COSMIC
        ),
        ThemePreset(
            id = "event_horizon_2050",
            name = "Event Horizon 2050",
            subtitle = "Animated Accretion Ring & Lensing Void",
            baseTop = "#010006",
            baseBottom = "#0D0420",
            orb1 = "#FF6B00",
            orb2 = "#9333EA",
            orb3 = "#FACC15",
            accent = "#FB923C",
            style = STYLE_COSMIC
        ),
        ThemePreset(
            id = "warp_drive_hyperjump",
            name = "Warp Drive 2050",
            subtitle = "Hyperspace Cyan Trails & Quantum Grid",
            baseTop = "#010612",
            baseBottom = "#04162E",
            orb1 = "#00F5FF",
            orb2 = "#2563EB",
            orb3 = "#7C3AED",
            accent = "#00F5FF",
            style = STYLE_FUTURISTIC
        ),
        ThemePreset(
            id = "quantum_neural_matrix",
            name = "Quantum Neural Matrix",
            subtitle = "2050 Holo Emerald & Synaptic Violet",
            baseTop = "#020B0A",
            baseBottom = "#061C1B",
            orb1 = "#10B981",
            orb2 = "#06B6D4",
            orb3 = "#8B5CF6",
            accent = "#34D399",
            style = STYLE_FUTURISTIC
        ),
        ThemePreset(
            id = "cyber_aurora_nebula",
            name = "Cyber Aurora Nebula",
            subtitle = "Holographic Teal Ribbons & Deep Cosmos",
            baseTop = "#030414",
            baseBottom = "#0E1032",
            orb1 = "#2DD4BF",
            orb2 = "#E879F9",
            orb3 = "#38BDF8",
            accent = "#2DD4BF",
            style = STYLE_COSMIC
        ),
        ThemePreset(
            id = "dyson_sphere_orbit",
            name = "Dyson Sphere 2050",
            subtitle = "Solar Megastructure Gold & Void Indigo",
            baseTop = "#040308",
            baseBottom = "#160D1E",
            orb1 = "#FBBF24",
            orb2 = "#F97316",
            orb3 = "#4F46E5",
            accent = "#FCD34D",
            style = STYLE_COSMIC
        )
    )

    fun getCurrent(context: Context): ThemePreset {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val id = prefs.getString(KEY_THEME, "quantum_cyber") ?: "quantum_cyber"
        return PRESETS.firstOrNull { it.id == id } ?: PRESETS.first()
    }

    fun setCurrent(context: Context, id: String): ThemePreset {
        val preset = PRESETS.firstOrNull { it.id == id } ?: PRESETS.first()
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, preset.id)
            .apply()
        return preset
    }

    fun applyWindowChrome(activity: Activity, preset: ThemePreset = getCurrent(activity)) {
        try {
            val topColor = Color.parseColor(preset.baseTop)
            val botColor = Color.parseColor(preset.baseBottom)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                activity.window.statusBarColor = topColor
                activity.window.navigationBarColor = botColor
            }
        } catch (_: Exception) {
        }
    }

    fun apply(context: Context, target: View) {
        val preset = getCurrent(context)
        if (context is Activity) {
            applyWindowChrome(context, preset)
        }
        val prev = target.background
        if (prev is AmbientThemeDrawable && prev.preset.id == preset.id) {
            return
        }
        (prev as? AmbientThemeDrawable)?.stop()
        val drawable = AmbientThemeDrawable(preset)
        target.background = drawable
        target.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (v.background is AmbientThemeDrawable) {
                    (v.background as AmbientThemeDrawable).start()
                }
            }
            override fun onViewDetachedFromWindow(v: View) {
                if (v.background is AmbientThemeDrawable) {
                    (v.background as AmbientThemeDrawable).stop()
                }
            }
        })
        if (target.isAttachedToWindow) drawable.start()
    }

    fun makePill(strokeHex: String, fillHex: String = "#550E1326", radiusPx: Float = 40f): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(fillHex))
            setStroke(2, Color.parseColor(strokeHex))
        }
    }

    fun makeGlassCard(strokeHex: String, fillHex: String = "#B30B1224", radiusPx: Float = 40f, strokeWidth: Int = 2): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(fillHex))
            setStroke(strokeWidth, Color.parseColor(strokeHex))
        }
    }

    fun showThemePicker(context: Context, onSelected: (ThemePreset) -> Unit) {
        val current = getCurrent(context)
        val dp = context.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        var activeFilter = "ALL"

        val dlg = AlertDialog.Builder(context).create()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeGlassCard(current.accent, "#F5070D1D", 24 * dp, d(2))
            setPadding(d(16), d(18), d(16), d(16))
        }

        val title = TextView(context).apply {
            text = "⚡ Futuristic Theme Studio"
            textSize = 20f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(current.accent))
            setPadding(d(4), 0, d(4), d(2))
        }
        val sub = TextView(context).apply {
            text = "3 Animated Space + 8 Futuristic HUD + 6 Aurora • Instant Sync"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(d(4), 0, d(4), d(12))
        }
        root.addView(title)
        root.addView(sub)

        val filterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(12) }
        }

        val scroll = ScrollView(context)
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)

        fun styleFilterTab(tab: TextView, selected: Boolean) {
            tab.setTextColor(if (selected) Color.parseColor("#030712") else Color.parseColor("#CBD5E1"))
            tab.background = if (selected) {
                makeGlassCard(current.accent, current.accent, 20 * dp, 1)
            } else {
                makeGlassCard("#334155", "#111A30", 20 * dp, 1)
            }
        }

        fun renderPresets() {
            list.removeAllViews()
            val shown = when (activeFilter) {
                STYLE_COSMIC -> PRESETS.filter { it.style == STYLE_COSMIC }
                STYLE_FUTURISTIC -> PRESETS.filter { it.style == STYLE_FUTURISTIC }
                STYLE_AURORA -> PRESETS.filter { it.style == STYLE_AURORA }
                else -> PRESETS
            }
            shown.forEach { preset ->
                val isActive = preset.id == current.id
                val isCosmic = preset.style == STYLE_COSMIC
                val isFuturistic = preset.style == STYLE_FUTURISTIC
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = makeGlassCard(
                        strokeHex = if (isActive) preset.accent else if (isFuturistic) "#3B4A75" else "#2A3252",
                        fillHex = if (isActive) "#1B2547" else if (isFuturistic) "#0E162E" else "#12172B",
                        radiusPx = 16 * dp,
                        strokeWidth = if (isActive) d(2) else d(1)
                    )
                    setPadding(d(12), d(11), d(12), d(11))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = d(9) }
                    setOnClickListener {
                        val saved = setCurrent(context, preset.id)
                        if (context is Activity) applyWindowChrome(context, saved)
                        Toast.makeText(context, "⚡ Theme Applied: ${saved.name}", Toast.LENGTH_SHORT).show()
                        dlg.dismiss()
                        onSelected(saved)
                    }
                }

                // Live mini preview swatch
                val swatch = View(context).apply {
                    background = MiniThemeSwatchDrawable(preset)
                    layoutParams = LinearLayout.LayoutParams(d(46), d(46)).apply {
                        rightMargin = d(12)
                    }
                }

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val nameRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val tvName = TextView(context).apply {
                    text = when { isCosmic -> "🌌 ${preset.name}"; isFuturistic -> "⚡ ${preset.name}"; else -> preset.name }
                    textSize = 14f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                }
                nameRow.addView(tvName)

                if (preset.badge.isNotBlank() && !isActive) {
                    val tagBadge = TextView(context).apply {
                        text = preset.badge
                        textSize = 8.5f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(Color.parseColor(preset.accent))
                        background = makePill(preset.accent, "#26000000", 12 * dp)
                        setPadding(d(6), d(2), d(6), d(2))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { leftMargin = d(6) }
                    }
                    nameRow.addView(tagBadge)
                }

                val tvDesc = TextView(context).apply {
                    text = preset.subtitle
                    textSize = 11f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, d(2), 0, 0)
                }
                textCol.addView(nameRow)
                textCol.addView(tvDesc)

                card.addView(swatch)
                card.addView(textCol)

                if (isActive) {
                    val badge = TextView(context).apply {
                        text = "✓ ACTIVE"
                        textSize = 10f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(Color.parseColor("#030712"))
                        background = makeGlassCard(preset.accent, preset.accent, 20 * dp, 1)
                        setPadding(d(8), d(4), d(8), d(4))
                    }
                    card.addView(badge)
                }
                list.addView(card)
            }
        }

        val cosmicCount = PRESETS.count { it.style == STYLE_COSMIC }
        val futuristicCount = PRESETS.count { it.style == STYLE_FUTURISTIC }
        val auroraCount = PRESETS.count { it.style == STYLE_AURORA }
        val tabDefs = listOf(
            "ALL" to "All (${PRESETS.size})",
            STYLE_COSMIC to "🌌 Space ($cosmicCount)",
            STYLE_FUTURISTIC to "⚡ HUD ($futuristicCount)",
            STYLE_AURORA to "✨ Aurora ($auroraCount)"
        )
        val tabViews = mutableListOf<Pair<String, TextView>>()
        tabDefs.forEachIndexed { idx, (key, label) ->
            val tv = TextView(context).apply {
                text = label
                textSize = 11.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setPadding(d(10), d(7), d(10), d(7))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    if (idx < tabDefs.lastIndex) rightMargin = d(6)
                }
                setOnClickListener {
                    activeFilter = key
                    tabViews.forEach { (k, v) -> styleFilterTab(v, k == activeFilter) }
                    renderPresets()
                }
            }
            tabViews.add(key to tv)
            styleFilterTab(tv, key == activeFilter)
            filterRow.addView(tv)
        }
        root.addView(filterRow)
        renderPresets()

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.56f).toInt()
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            maxScrollH
        ))

        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(10) }
        }

        val randomBtn = TextView(context).apply {
            text = "🎲 Random Futuristic"
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712"))
            gravity = Gravity.CENTER
            background = makeGlassCard(current.accent, current.accent, 14 * dp, 1)
            setPadding(d(10), d(10), d(10), d(10))
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { rightMargin = d(8) }
            setOnClickListener {
                val pool = PRESETS.filter { (it.style == STYLE_COSMIC || it.style == STYLE_FUTURISTIC) && it.id != current.id }
                val pick = pool.randomOrNull() ?: PRESETS.first()
                val saved = setCurrent(context, pick.id)
                if (context is Activity) applyWindowChrome(context, saved)
                Toast.makeText(context, "🎲 Applied: ${saved.name}", Toast.LENGTH_SHORT).show()
                dlg.dismiss()
                onSelected(saved)
            }
        }

        val closeBtn = TextView(context).apply {
            text = "Close"
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            background = makePill("#334155", "#1E293B", 14 * dp)
            setPadding(d(16), d(10), d(16), d(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { dlg.dismiss() }
        }

        bottomRow.addView(randomBtn)
        bottomRow.addView(closeBtn)
        root.addView(bottomRow)

        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    private class MiniThemeSwatchDrawable(private val preset: ThemePreset) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val r = w * 0.28f
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(
                    Color.parseColor(preset.orb1),
                    Color.parseColor(preset.baseTop),
                    Color.parseColor(preset.orb2)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(0f, 0f, w, h, r, r, p)
            p.shader = null

            if (preset.style == STYLE_COSMIC) {
                p.style = Paint.Style.FILL
                p.color = Color.WHITE
                canvas.drawCircle(w * 0.24f, h * 0.26f, 2.2f, p)
                canvas.drawCircle(w * 0.78f, h * 0.22f, 1.8f, p)
                canvas.drawCircle(w * 0.68f, h * 0.74f, 1.5f, p)
                // Mini ringed planet
                p.color = Color.parseColor(preset.orb1)
                canvas.drawCircle(w * 0.50f, h * 0.52f, w * 0.16f, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.0f
                p.color = Color.parseColor(preset.accent)
                canvas.drawOval(w * 0.18f, h * 0.44f, w * 0.82f, h * 0.60f, p)
            } else if (preset.style == STYLE_FUTURISTIC) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f
                p.color = Color.argb(120, 255, 255, 255)
                val step = w / 3f
                canvas.drawLine(step, 4f, step, h - 4f, p)
                canvas.drawLine(step * 2f, 4f, step * 2f, h - 4f, p)
                canvas.drawLine(4f, h * 0.5f, w - 4f, h * 0.5f, p)
                // Glowing neon corner bracket accent
                p.strokeWidth = 3f
                p.color = Color.parseColor(preset.accent)
                canvas.drawLine(5f, 12f, 5f, 5f, p)
                canvas.drawLine(5f, 5f, 12f, 5f, p)
                canvas.drawLine(w - 5f, h - 12f, w - 5f, h - 5f, p)
                canvas.drawLine(w - 5f, h - 5f, w - 12f, h - 5f, p)
            }
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2.5f
            p.color = Color.parseColor(preset.accent)
            canvas.drawRoundRect(1.5f, 1.5f, w - 1.5f, h - 1.5f, r, r, p)
        }
        override fun setAlpha(alpha: Int) { p.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: ColorFilter?) { p.colorFilter = colorFilter; invalidateSelf() }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    class AmbientThemeDrawable(val preset: ThemePreset) : Drawable() {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val handler = Handler(Looper.getMainLooper())
        private var phase = 0f
        private var running = false
        private val isCosmic = preset.style == STYLE_COSMIC
        private val isFuturistic = preset.style == STYLE_FUTURISTIC
        private val baseTopInt = Color.parseColor(preset.baseTop)
        private val baseBottomInt = Color.parseColor(preset.baseBottom)
        private val orb1Int = Color.parseColor(preset.orb1)
        private val orb2Int = Color.parseColor(preset.orb2)
        private val orb3Int = Color.parseColor(preset.orb3)
        private val accentInt = Color.parseColor(preset.accent)

        // Deterministic particle seeds for zero-GC animation
        private val particleX = FloatArray(14) { i -> ((i * 37 + 13) % 100) / 100f }
        private val particleY = FloatArray(14) { i -> ((i * 53 + 29) % 100) / 100f }
        private val particleSpeed = FloatArray(14) { i -> 0.002f + (i % 4) * 0.0009f }
        private val starX = FloatArray(48) { i -> ((i * 73 + 17) % 1000) / 1000f }
        private val starY = FloatArray(48) { i -> ((i * 41 + 83) % 1000) / 1000f }
        private val starSize = FloatArray(48) { i -> 1.1f + (i % 5) * 0.58f }
        private val starPhase = FloatArray(48) { i -> i * 0.67f }

        private val ticker = object : Runnable {
            override fun run() {
                if (!running) return
                phase += if (isCosmic) 0.026f else if (isFuturistic) 0.028f else 0.024f
                invalidateSelf()
                handler.postDelayed(this, 33L)
            }
        }

        fun start() {
            if (running) return
            running = true
            handler.post(ticker)
        }

        fun stop() {
            running = false
            handler.removeCallbacks(ticker)
        }

        private fun withAlpha(color: Int, alpha: Int): Int {
            return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return

            bgPaint.shader = LinearGradient(
                0f, 0f, w, h,
                baseTopInt, baseBottomInt,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(b, bgPaint)

            // 1. Flowing Radial Plasma / Aurora Orbs
            val r1 = (maxOf(w, h) * 0.56f).coerceAtLeast(100f)
            val x1 = w * (0.22f + 0.14f * sin(phase.toDouble()).toFloat())
            val y1 = h * (0.18f + 0.10f * cos((phase * 0.8f).toDouble()).toFloat())
            orbPaint.shader = RadialGradient(
                x1, y1, r1,
                intArrayOf(withAlpha(orb1Int, if (isFuturistic) 110 else 92), withAlpha(orb1Int, 32), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x1, y1, r1, orbPaint)

            val r2 = (maxOf(w, h) * 0.52f).coerceAtLeast(100f)
            val x2 = w * (0.82f - 0.15f * cos((phase * 0.7f).toDouble()).toFloat())
            val y2 = h * (0.45f + 0.12f * sin((phase * 0.9f).toDouble()).toFloat())
            orbPaint.shader = RadialGradient(
                x2, y2, r2,
                intArrayOf(withAlpha(orb2Int, if (isFuturistic) 92 else 78), withAlpha(orb2Int, 26), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x2, y2, r2, orbPaint)

            val r3 = (maxOf(w, h) * 0.48f).coerceAtLeast(100f)
            val x3 = w * (0.45f + 0.18f * sin((phase * 0.6f + 1.8f).toDouble()).toFloat())
            val y3 = h * (0.86f - 0.08f * cos((phase * 1.1f).toDouble()).toFloat())
            orbPaint.shader = RadialGradient(
                x3, y3, r3,
                intArrayOf(withAlpha(orb3Int, if (isFuturistic) 84 else 66), withAlpha(orb3Int, 20), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x3, y3, r3, orbPaint)

            // 1.5. Animated Space / Cosmic Layer (Twinkling Starfield, Ringed Planet, Shooting Stars)
            if (isCosmic) {
                fxPaint.shader = null
                // Twinkling starfield
                fxPaint.style = Paint.Style.FILL
                for (i in starX.indices) {
                    val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin((phase * 1.8f + starPhase[i]).toDouble()).toFloat())
                    val driftX = (starX[i] + phase * (0.0012f + (i % 3) * 0.0006f)) % 1f
                    val sx = w * driftX
                    val sy = h * starY[i]
                    val col = when (i % 6) {
                        0 -> accentInt
                        1 -> orb3Int
                        else -> Color.WHITE
                    }
                    fxPaint.color = withAlpha(col, (tw * 235).toInt())
                    canvas.drawCircle(sx, sy, starSize[i], fxPaint)
                }

                // Glowing Saturn-like ringed planet / cosmic horizon
                val planetX = w * 0.74f
                val planetY = h * 0.23f
                val planetR = minOf(w, h) * 0.115f
                orbPaint.shader = RadialGradient(
                    planetX - planetR * 0.3f, planetY - planetR * 0.3f, planetR * 1.65f,
                    intArrayOf(withAlpha(accentInt, 130), withAlpha(orb1Int, 95), withAlpha(baseTopInt, 210), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.38f, 0.65f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(planetX, planetY, planetR * 1.65f, orbPaint)

                // Back orbital ring arc
                canvas.save()
                canvas.rotate(-18f, planetX, planetY)
                fxPaint.style = Paint.Style.STROKE
                fxPaint.strokeWidth = 3.0f
                fxPaint.color = withAlpha(accentInt, 140)
                canvas.drawOval(
                    planetX - planetR * 2.15f, planetY - planetR * 0.42f,
                    planetX + planetR * 2.15f, planetY + planetR * 0.42f,
                    fxPaint
                )
                fxPaint.strokeWidth = 1.4f
                fxPaint.color = withAlpha(orb3Int, 95)
                canvas.drawOval(
                    planetX - planetR * 2.55f, planetY - planetR * 0.56f,
                    planetX + planetR * 2.55f, planetY + planetR * 0.56f,
                    fxPaint
                )
                canvas.restore()

                // Shooting star streaks
                val stProg1 = (phase * 0.16f) % 1f
                if (stProg1 < 0.32f) {
                    val t = stProg1 / 0.32f
                    val hx = w * (0.12f + t * 0.85f)
                    val hy = h * (0.08f + t * 0.46f)
                    val alpha = (sin(t * Math.PI) * 210).toInt().coerceIn(0, 255)
                    fxPaint.shader = LinearGradient(
                        hx - 120f, hy - 66f, hx, hy,
                        intArrayOf(Color.TRANSPARENT, withAlpha(accentInt, alpha), withAlpha(Color.WHITE, alpha)),
                        floatArrayOf(0f, 0.72f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    fxPaint.style = Paint.Style.STROKE
                    fxPaint.strokeWidth = 2.6f
                    canvas.drawLine(hx - 120f, hy - 66f, hx, hy, fxPaint)
                    fxPaint.shader = null
                }
                val stProg2 = ((phase * 0.11f) + 0.55f) % 1f
                if (stProg2 < 0.28f) {
                    val t = stProg2 / 0.28f
                    val hx = w * (0.85f - t * 0.78f)
                    val hy = h * (0.35f + t * 0.40f)
                    val alpha = (sin(t * Math.PI) * 180).toInt().coerceIn(0, 255)
                    fxPaint.shader = LinearGradient(
                        hx + 100f, hy - 52f, hx, hy,
                        intArrayOf(Color.TRANSPARENT, withAlpha(orb3Int, alpha), withAlpha(Color.WHITE, alpha)),
                        floatArrayOf(0f, 0.72f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    fxPaint.style = Paint.Style.STROKE
                    fxPaint.strokeWidth = 2.0f
                    canvas.drawLine(hx + 100f, hy - 52f, hx, hy, fxPaint)
                    fxPaint.shader = null
                }
            }

            // 2. Full Futuristic HUD Layer (Grid + Radar + Scanline + Particles + Brackets)
            if (isFuturistic) {
                // Perspective-feel glowing cyber grid
                fxPaint.shader = null
                fxPaint.style = Paint.Style.STROKE
                fxPaint.strokeWidth = 1.2f
                fxPaint.color = withAlpha(accentInt, 28)
                val gridStep = (minOf(w, h) / 7f).coerceAtLeast(64f)
                val driftY = ((phase * 18f) % gridStep)
                var gx = 0f
                while (gx <= w) {
                    canvas.drawLine(gx, 0f, gx, h, fxPaint)
                    gx += gridStep
                }
                var gy = driftY - gridStep
                while (gy <= h) {
                    canvas.drawLine(0f, gy, w, gy, fxPaint)
                    gy += gridStep
                }

                // Pulsing concentric radar ring
                val pulse = 0.5f + 0.5f * sin((phase * 1.6f).toDouble()).toFloat()
                val ringBase = minOf(w, h) * 0.28f
                fxPaint.strokeWidth = 1.8f
                fxPaint.color = withAlpha(accentInt, (24 + pulse * 36).toInt())
                canvas.drawCircle(w * 0.5f, h * 0.42f, ringBase + pulse * 26f, fxPaint)
                fxPaint.color = withAlpha(orb2Int, (18 + (1f - pulse) * 28).toInt())
                canvas.drawCircle(w * 0.5f, h * 0.42f, ringBase * 1.42f - pulse * 14f, fxPaint)

                // Drifting horizontal laser scanline
                val scanY = ((phase * 0.14f) % 1.0f) * h
                fxPaint.shader = LinearGradient(
                    0f, scanY - 36f, 0f, scanY + 6f,
                    intArrayOf(Color.TRANSPARENT, withAlpha(accentInt, 65), withAlpha(accentInt, 115)),
                    floatArrayOf(0f, 0.78f, 1f),
                    Shader.TileMode.CLAMP
                )
                fxPaint.style = Paint.Style.FILL
                canvas.drawRect(0f, scanY - 36f, w, scanY + 2f, fxPaint)
                fxPaint.shader = null

                // Luminous floating plasma particles
                for (i in particleX.indices) {
                    val px = w * ((particleX[i] + 0.04f * sin((phase * 0.7f + i).toDouble()).toFloat()) % 1f)
                    val pyNorm = (particleY[i] - phase * particleSpeed[i] * 8f) % 1f
                    val py = h * (if (pyNorm < 0f) pyNorm + 1f else pyNorm)
                    val alpha = (70 + 75 * (0.5f + 0.5f * sin((phase * 2.1f + i * 1.3f).toDouble()).toFloat())).toInt()
                    fxPaint.color = withAlpha(if (i % 2 == 0) accentInt else orb2Int, alpha)
                    canvas.drawCircle(px, py, 2.2f + (i % 3) * 1.1f, fxPaint)
                }

                // Futuristic HUD Corner Brackets
                fxPaint.style = Paint.Style.STROKE
                fxPaint.strokeWidth = 3.2f
                fxPaint.color = withAlpha(accentInt, 130)
                val pad = 20f
                val arm = 34f
                // Top-Left
                canvas.drawLine(pad, pad, pad + arm, pad, fxPaint)
                canvas.drawLine(pad, pad, pad, pad + arm, fxPaint)
                // Top-Right
                canvas.drawLine(w - pad - arm, pad, w - pad, pad, fxPaint)
                canvas.drawLine(w - pad, pad, w - pad, pad + arm, fxPaint)
                // Bottom-Left
                canvas.drawLine(pad, h - pad, pad + arm, h - pad, fxPaint)
                canvas.drawLine(pad, h - pad - arm, pad, h - pad, fxPaint)
                // Bottom-Right
                canvas.drawLine(w - pad - arm, h - pad, w - pad, h - pad, fxPaint)
                canvas.drawLine(w - pad, h - pad - arm, w - pad, h - pad - arm + arm, fxPaint)
            }
        }

        override fun setAlpha(alpha: Int) {
            bgPaint.alpha = alpha
            orbPaint.alpha = alpha
            fxPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            bgPaint.colorFilter = colorFilter
            orbPaint.colorFilter = colorFilter
            fxPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}

