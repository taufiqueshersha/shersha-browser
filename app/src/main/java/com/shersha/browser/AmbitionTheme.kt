package com.shersha.browser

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
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.sin

object AmbitionTheme {
    private const val PREF_NAME = "shersha_theme_prefs"
    private const val KEY_THEME = "active_theme_id"

    data class ThemePreset(
        val id: String,
        val name: String,
        val subtitle: String,
        val baseTop: String,
        val baseBottom: String,
        val orb1: String,
        val orb2: String,
        val orb3: String,
        val accent: String
    )

    val PRESETS = listOf(
        ThemePreset(
            id = "royal_ambition",
            name = "Royal Ambition",
            subtitle = "Purple, Cyan & Solar Amber Aurora",
            baseTop = "#09071A",
            baseBottom = "#050712",
            orb1 = "#7C3AED",
            orb2 = "#06B6D4",
            orb3 = "#F59E0B",
            accent = "#A855F7"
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
            accent = "#22D3EE"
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
            accent = "#FBBF24"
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
            accent = "#10B981"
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
            accent = "#FB7185"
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
            accent = "#818CF8"
        )
    )

    fun getCurrent(context: Context): ThemePreset {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val id = prefs.getString(KEY_THEME, "royal_ambition") ?: "royal_ambition"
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

    fun apply(context: Context, target: View) {
        val preset = getCurrent(context)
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

    fun showThemePicker(context: Context, onSelected: (ThemePreset) -> Unit) {
        val current = getCurrent(context)
        val dp = context.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val dlg = AlertDialog.Builder(context).create()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1020"))
            setPadding(d(16), d(18), d(16), d(16))
        }
        val title = TextView(context).apply {
            text = "🎨 Ambition Themes"
            textSize = 19f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            setPadding(d(4), 0, d(4), d(4))
        }
        val sub = TextView(context).apply {
            text = "Browser, Player aur Share teeno apps me sync hoga"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(d(4), 0, d(4), d(14))
        }
        root.addView(title)
        root.addView(sub)

        val scroll = ScrollView(context)
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)

        PRESETS.forEach { preset ->
            val isActive = preset.id == current.id
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makePill(
                    strokeHex = if (isActive) preset.accent else "#2A3252",
                    fillHex = if (isActive) "#1B213D" else "#12172B",
                    radiusPx = 16 * dp
                )
                setPadding(d(14), d(12), d(14), d(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = d(10) }
                setOnClickListener {
                    val saved = setCurrent(context, preset.id)
                    dlg.dismiss()
                    onSelected(saved)
                }
            }

            val swatch = View(context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        Color.parseColor(preset.orb1),
                        Color.parseColor(preset.orb2),
                        Color.parseColor(preset.orb3)
                    )
                ).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(d(2), Color.parseColor("#44FFFFFF"))
                }
                layoutParams = LinearLayout.LayoutParams(d(36), d(36)).apply {
                    rightMargin = d(12)
                }
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvName = TextView(context).apply {
                text = preset.name
                textSize = 15f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.WHITE)
            }
            val tvDesc = TextView(context).apply {
                text = preset.subtitle
                textSize = 11.5f
                setTextColor(Color.parseColor("#94A3B8"))
            }
            textCol.addView(tvName)
            textCol.addView(tvDesc)

            card.addView(swatch)
            card.addView(textCol)

            if (isActive) {
                val badge = TextView(context).apply {
                    text = "✓ ACTIVE"
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor(preset.accent))
                    background = makePill(preset.accent, "#26000000", 20 * dp)
                    setPadding(d(8), d(4), d(8), d(4))
                }
                card.addView(badge)
            }
            list.addView(card)
        }

        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val closeBtn = TextView(context).apply {
            text = "Close"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            background = makePill("#334155", "#1E293B", 14 * dp)
            setPadding(d(12), d(10), d(12), d(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(8) }
            setOnClickListener { dlg.dismiss() }
        }
        root.addView(closeBtn)

        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    class AmbientThemeDrawable(val preset: ThemePreset) : Drawable() {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val handler = Handler(Looper.getMainLooper())
        private var phase = 0f
        private var running = false
        private val baseTopInt = Color.parseColor(preset.baseTop)
        private val baseBottomInt = Color.parseColor(preset.baseBottom)
        private val orb1Int = Color.parseColor(preset.orb1)
        private val orb2Int = Color.parseColor(preset.orb2)
        private val orb3Int = Color.parseColor(preset.orb3)

        private val ticker = object : Runnable {
            override fun run() {
                if (!running) return
                phase += 0.024f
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

            val r1 = (maxOf(w, h) * 0.56f).coerceAtLeast(100f)
            val x1 = w * (0.22f + 0.14f * sin(phase.toDouble()).toFloat())
            val y1 = h * (0.18f + 0.10f * cos((phase * 0.8f).toDouble()).toFloat())
            orbPaint.shader = RadialGradient(
                x1, y1, r1,
                intArrayOf(withAlpha(orb1Int, 92), withAlpha(orb1Int, 30), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x1, y1, r1, orbPaint)

            val r2 = (maxOf(w, h) * 0.52f).coerceAtLeast(100f)
            val x2 = w * (0.82f - 0.15f * cos((phase * 0.7f).toDouble()).toFloat())
            val y2 = h * (0.45f + 0.12f * sin((phase * 0.9f).toDouble()).toFloat())
            orbPaint.shader = RadialGradient(
                x2, y2, r2,
                intArrayOf(withAlpha(orb2Int, 78), withAlpha(orb2Int, 24), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x2, y2, r2, orbPaint)

            val r3 = (maxOf(w, h) * 0.48f).coerceAtLeast(100f)
            val x3 = w * (0.45f + 0.18f * sin((phase * 0.6f + 1.8f).toDouble()).toFloat())
            val y3 = h * (0.86f - 0.08f * cos((phase * 1.1f).toDouble()).toFloat())
            orbPaint.shader = RadialGradient(
                x3, y3, r3,
                intArrayOf(withAlpha(orb3Int, 66), withAlpha(orb3Int, 18), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x3, y3, r3, orbPaint)
        }

        override fun setAlpha(alpha: Int) {
            bgPaint.alpha = alpha
            orbPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            bgPaint.colorFilter = colorFilter
            orbPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
