package com.shersha.browser

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ShershaThemeEngine {

    private const val PREF_NAME = "shersha_theme_engine_prefs"
    private const val KEY_GLASS_ENABLED = "glass_enabled"
    private const val KEY_BLUR_INTENSITY = "blur_intensity_dp"
    private const val KEY_HAPTICS_ENABLED = "haptics_enabled"
    private const val KEY_BREATHING_GLOW = "breathing_glow_enabled"
    private const val KEY_SPRING_ANIM = "spring_anim_enabled"
    private const val KEY_ACCENT_MODE = "accent_mode"
    private const val KEY_SCAMS_BLOCKED_DAY = "scams_blocked_day"
    private const val KEY_SCAMS_BLOCKED_COUNT = "scams_blocked_count"
    private const val KEY_TABS_FROZEN_DAY = "tabs_frozen_day"
    private const val KEY_TABS_FROZEN_COUNT = "tabs_frozen_count"

    const val ACCENT_AUTO = "auto"
    const val ACCENT_NEON_BLUE = "neon_blue"
    const val ACCENT_ELECTRIC_VIOLET = "electric_violet"
    const val ACCENT_CYBER_EMERALD = "cyber_emerald"

    data class ThemeConfig(
        val baseColor: Int,
        val glassSurfaceColor: Int,
        val cardSurfaceColor: Int,
        val accentColor: Int,
        val secondaryAccentColor: Int,
        val strokeColor: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val blurIntensityDp: Int,
        val isGlassmorphic: Boolean,
        val isDarkMode: Boolean,
        val accentMode: String,
        val hapticsEnabled: Boolean,
        val breathingGlowEnabled: Boolean,
        val springAnimEnabled: Boolean
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun isGlassEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_GLASS_ENABLED, true)
    fun setGlassEnabled(ctx: Context, enabled: Boolean) = prefs(ctx).edit().putBoolean(KEY_GLASS_ENABLED, enabled).apply()

    fun getBlurIntensity(ctx: Context): Int = prefs(ctx).getInt(KEY_BLUR_INTENSITY, 20).coerceIn(0, 28)
    fun setBlurIntensity(ctx: Context, dp: Int) = prefs(ctx).edit().putInt(KEY_BLUR_INTENSITY, dp.coerceIn(0, 28)).apply()

    fun isHapticsEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_HAPTICS_ENABLED, true)
    fun setHapticsEnabled(ctx: Context, enabled: Boolean) = prefs(ctx).edit().putBoolean(KEY_HAPTICS_ENABLED, enabled).apply()

    fun isBreathingGlowEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_BREATHING_GLOW, true)
    fun setBreathingGlowEnabled(ctx: Context, enabled: Boolean) = prefs(ctx).edit().putBoolean(KEY_BREATHING_GLOW, enabled).apply()

    fun isSpringAnimEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SPRING_ANIM, true)
    fun setSpringAnimEnabled(ctx: Context, enabled: Boolean) = prefs(ctx).edit().putBoolean(KEY_SPRING_ANIM, enabled).apply()

    fun getAccentMode(ctx: Context): String = prefs(ctx).getString(KEY_ACCENT_MODE, ACCENT_AUTO) ?: ACCENT_AUTO
    fun setAccentMode(ctx: Context, mode: String) = prefs(ctx).edit().putString(KEY_ACCENT_MODE, mode).apply()

    fun getAccentLabel(ctx: Context): String = when (getAccentMode(ctx)) {
        ACCENT_NEON_BLUE -> "Neon Blue"
        ACCENT_ELECTRIC_VIOLET -> "Electric Violet"
        ACCENT_CYBER_EMERALD -> "Cyber Emerald"
        else -> "Auto (Adaptive)"
    }

    fun recordScamBlocked(ctx: Context) {
        val p = prefs(ctx)
        val day = todayKey()
        val prevDay = p.getString(KEY_SCAMS_BLOCKED_DAY, "")
        val count = if (prevDay == day) p.getInt(KEY_SCAMS_BLOCKED_COUNT, 0) + 1 else 1
        p.edit()
            .putString(KEY_SCAMS_BLOCKED_DAY, day)
            .putInt(KEY_SCAMS_BLOCKED_COUNT, count)
            .apply()
    }

    fun getScamsBlockedToday(ctx: Context): Int {
        val p = prefs(ctx)
        return if (p.getString(KEY_SCAMS_BLOCKED_DAY, "") == todayKey()) p.getInt(KEY_SCAMS_BLOCKED_COUNT, 0) else 0
    }

    fun recordTabsFrozen(ctx: Context, frozenCount: Int) {
        if (frozenCount <= 0) return
        val p = prefs(ctx)
        val day = todayKey()
        val prevDay = p.getString(KEY_TABS_FROZEN_DAY, "")
        val count = if (prevDay == day) p.getInt(KEY_TABS_FROZEN_COUNT, 0) + frozenCount else frozenCount
        p.edit()
            .putString(KEY_TABS_FROZEN_DAY, day)
            .putInt(KEY_TABS_FROZEN_COUNT, count)
            .apply()
    }

    fun getTabsFrozenToday(ctx: Context): Int {
        val p = prefs(ctx)
        return if (p.getString(KEY_TABS_FROZEN_DAY, "") == todayKey()) p.getInt(KEY_TABS_FROZEN_COUNT, 0) else 0
    }

    fun isSystemDarkMode(ctx: Context): Boolean {
        val mode = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun resolveWallpaperAccent(ctx: Context, dark: Boolean): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try {
                val wm = WallpaperManager.getInstance(ctx)
                val colors = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                if (colors != null) {
                    val primary = colors.primaryColor.toArgb()
                    val hsv = FloatArray(3)
                    Color.colorToHSV(primary, hsv)
                    // Adapt saturation & brightness for crisp futuristic neon contrast
                    val hue = hsv[0]
                    val sat = if (dark) 0.78f else 0.72f
                    val valBright = if (dark) 0.98f else 0.75f
                    val accent = Color.HSVToColor(floatArrayOf(hue, sat, valBright))
                    val secondary = Color.HSVToColor(floatArrayOf((hue + 48f) % 360f, sat, valBright))
                    return accent to secondary
                }
            } catch (_: Exception) {
                // Safely fall back to system dark/light adaptive palette without extra permissions
            }
        }
        return if (dark) {
            Color.parseColor("#38BDF8") to Color.parseColor("#A855F7")
        } else {
            Color.parseColor("#0284C7") to Color.parseColor("#7C3AED")
        }
    }

    fun resolveTheme(ctx: Context): ThemeConfig {
        val dark = isSystemDarkMode(ctx)
        val glass = isGlassEnabled(ctx)
        val mode = getAccentMode(ctx)
        val (accent, secondary) = when (mode) {
            ACCENT_NEON_BLUE -> Color.parseColor("#38BDF8") to Color.parseColor("#0EA5E9")
            ACCENT_ELECTRIC_VIOLET -> Color.parseColor("#A855F7") to Color.parseColor("#6366F1")
            ACCENT_CYBER_EMERALD -> Color.parseColor("#34D399") to Color.parseColor("#06B6D4")
            else -> resolveWallpaperAccent(ctx, dark)
        }
        val base = if (dark) Color.parseColor("#070B14") else Color.parseColor("#0F172A")
        val glassFill = if (glass) {
            if (dark) Color.argb(214, 15, 23, 42) else Color.argb(224, 22, 33, 56)
        } else {
            Color.parseColor("#0F172A")
        }
        val cardFill = if (glass) {
            Color.argb(190, 30, 41, 59)
        } else {
            Color.parseColor("#1E293B")
        }
        val stroke = Color.argb(140, Color.red(accent), Color.green(accent), Color.blue(accent))
        return ThemeConfig(
            baseColor = base,
            glassSurfaceColor = glassFill,
            cardSurfaceColor = cardFill,
            accentColor = accent,
            secondaryAccentColor = secondary,
            strokeColor = stroke,
            textPrimary = Color.parseColor("#F8FAFC"),
            textSecondary = Color.parseColor("#94A3B8"),
            blurIntensityDp = getBlurIntensity(ctx),
            isGlassmorphic = glass,
            isDarkMode = dark,
            accentMode = mode,
            hapticsEnabled = isHapticsEnabled(ctx),
            breathingGlowEnabled = isBreathingGlowEnabled(ctx),
            springAnimEnabled = isSpringAnimEnabled(ctx)
        )
    }

    fun makeGlassDrawable(
        fillColor: Int,
        strokeColor: Int,
        cornerRadiusPx: Float,
        strokeWidthPx: Int = 2
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fillColor)
        setStroke(strokeWidthPx, strokeColor)
        cornerRadius = cornerRadiusPx
    }

    fun applyAdaptiveBlur(view: View, blurDp: Int, enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                if (enabled && blurDp > 0) {
                    val px = (blurDp * view.resources.displayMetrics.density).coerceAtMost(36f)
                    view.setRenderEffect(RenderEffect.createBlurEffect(px, px, Shader.TileMode.CLAMP))
                } else {
                    view.setRenderEffect(null)
                }
            } catch (_: Exception) {}
        }
    }

    fun performHaptic(ctx: Context, view: View?, strong: Boolean = false) {
        if (!isHapticsEnabled(ctx) || view == null) return
        try {
            val flag = if (strong) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.VIRTUAL_KEY
            view.performHapticFeedback(flag)
        } catch (_: Exception) {}
    }

    fun attachSpringPress(ctx: Context, view: View) {
        view.setOnTouchListener { v, event ->
            if (!isSpringAnimEnabled(ctx)) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate()
                        .scaleX(0.95f)
                        .scaleY(0.95f)
                        .setDuration(90L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    performHaptic(ctx, v, strong = false)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(220L)
                        .setInterpolator(OvershootInterpolator(1.6f))
                        .start()
                }
            }
            false
        }
    }

    fun startBreathingGlow(
        ctx: Context,
        view: View,
        baseFillColor: Int,
        accentColor: Int,
        cornerRadiusPx: Float
    ): ValueAnimator? {
        if (!isBreathingGlowEnabled(ctx)) {
            view.background = makeGlassDrawable(baseFillColor, accentColor, cornerRadiusPx, 3)
            return null
        }
        val dimColor = Color.argb(65, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        val brightColor = Color.argb(235, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        val animator = ValueAnimator.ofObject(ArgbEvaluator(), dimColor, brightColor).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { va ->
                val c = va.animatedValue as Int
                view.background = makeGlassDrawable(baseFillColor, c, cornerRadiusPx, 3)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    view.background = makeGlassDrawable(baseFillColor, dimColor, cornerRadiusPx, 2)
                }
            })
        }
        animator.start()
        return animator
    }

    fun showThemeStudioDialog(activity: Activity) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val cfg = resolveTheme(activity)

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(18), d(18), d(18), d(18))
            background = makeGlassDrawable(cfg.glassSurfaceColor, cfg.accentColor, d(22).toFloat(), 3)
        }
        var glowAnim: ValueAnimator? = startBreathingGlow(activity, root, cfg.glassSurfaceColor, cfg.accentColor, d(22).toFloat())

        val header = TextView(activity).apply {
            text = "Shersha Theme Studio"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.textPrimary)
        }
        val sub = TextView(activity).apply {
            text = "Dynamic Glassmorphism • Adaptive Blur • Tactile Haptics"
            textSize = 11.5f
            setTextColor(cfg.accentColor)
            setPadding(0, d(2), 0, d(12))
        }
        root.addView(header)
        root.addView(sub)

        val scroll = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(col)

        fun addToggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(12), d(10), d(12), d(10))
                background = makeGlassDrawable(cfg.cardSurfaceColor, Color.argb(70, 255, 255, 255), d(14).toFloat(), 1)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = d(8)
                }
            }
            val tv = TextView(activity).apply {
                text = title
                textSize = 13f
                setTextColor(cfg.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val sw = Switch(activity).apply {
                isChecked = checked
                setOnCheckedChangeListener { buttonView, isChecked ->
                    performHaptic(activity, buttonView, strong = false)
                    onChange(isChecked)
                }
            }
            row.addView(tv)
            row.addView(sw)
            col.addView(row)
        }

        addToggle("Dynamic Glassmorphism UI", cfg.isGlassmorphic) { setGlassEnabled(activity, it) }
        addToggle("Tactile Haptic Feedback", cfg.hapticsEnabled) { setHapticsEnabled(activity, it) }
        addToggle("Spring Micro-Animations", cfg.springAnimEnabled) { setSpringAnimEnabled(activity, it) }
        addToggle("AI Breathing Border Glow", cfg.breathingGlowEnabled) {
            setBreathingGlowEnabled(activity, it)
            glowAnim?.cancel()
            glowAnim = startBreathingGlow(activity, root, cfg.glassSurfaceColor, cfg.accentColor, d(22).toFloat())
        }

        val blurLabel = TextView(activity).apply {
            text = "Adaptive Blur Intensity: ${cfg.blurIntensityDp} dp"
            textSize = 12.5f
            setTextColor(cfg.textPrimary)
            setPadding(d(4), d(6), 0, d(4))
        }
        val blurSeek = SeekBar(activity).apply {
            max = 28
            progress = cfg.blurIntensityDp
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    blurLabel.text = "Adaptive Blur Intensity: $progress dp"
                    if (fromUser) setBlurIntensity(activity, progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    performHaptic(activity, seekBar, strong = false)
                }
            })
        }
        col.addView(blurLabel)
        col.addView(blurSeek)

        val accentHeader = TextView(activity).apply {
            text = "Adaptive Accent Mode (Wallpaper-Aware)"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.textPrimary)
            setPadding(d(4), d(12), 0, d(6))
        }
        col.addView(accentHeader)

        val modes = listOf(
            ACCENT_AUTO to "Auto (Wallpaper-Aware)",
            ACCENT_NEON_BLUE to "Neon Blue",
            ACCENT_ELECTRIC_VIOLET to "Electric Violet",
            ACCENT_CYBER_EMERALD to "Cyber Emerald"
        )
        modes.forEach { (id, label) ->
            val selected = cfg.accentMode == id
            val chip = Button(activity).apply {
                text = if (selected) "✓ $label" else label
                textSize = 12.5f
                isAllCaps = false
                setTextColor(if (selected) Color.parseColor("#0B1120") else cfg.textPrimary)
                background = makeGlassDrawable(
                    if (selected) cfg.accentColor else cfg.cardSurfaceColor,
                    if (selected) cfg.accentColor else cfg.strokeColor,
                    d(12).toFloat(),
                    2
                )
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(40)).apply {
                    bottomMargin = d(6)
                }
                setOnClickListener {
                    performHaptic(activity, it, strong = false)
                    setAccentMode(activity, id)
                    Toast.makeText(activity, "Theme accent set: $label", Toast.LENGTH_SHORT).show()
                    glowAnim?.cancel()
                    dialog.dismiss()
                    showThemeStudioDialog(activity)
                }
            }
            attachSpringPress(activity, chip)
            col.addView(chip)
        }

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val closeBtn = Button(activity).apply {
            text = "Done"
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#0B1120"))
            background = makeGlassDrawable(cfg.accentColor, cfg.accentColor, d(14).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(44)).apply {
                topMargin = d(12)
            }
            setOnClickListener {
                performHaptic(activity, it, strong = false)
                glowAnim?.cancel()
                dialog.dismiss()
            }
        }
        attachSpringPress(activity, closeBtn)
        root.addView(closeBtn)

        dialog.setOnDismissListener { glowAnim?.cancel() }
        dialog.setContentView(root)
        val width = (activity.resources.displayMetrics.widthPixels * 0.92).toInt()
        val height = (activity.resources.displayMetrics.heightPixels * 0.78).toInt()
        dialog.window?.setLayout(width, height)
        dialog.show()
    }

    fun showZenSpaceDashboard(
        activity: Activity,
        openTabsCount: Int,
        onSearch: (String) -> Unit,
        onVoice: () -> Unit,
        onFinBot: () -> Unit,
        onFormFiller: () -> Unit,
        onEcoMode: () -> Unit,
        onSecurityScan: () -> Unit
    ) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val cfg = resolveTheme(activity)

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(16), d(16), d(16))
            background = makeGlassDrawable(cfg.glassSurfaceColor, cfg.accentColor, d(24).toFloat(), 3)
        }
        var glowAnim: ValueAnimator? = startBreathingGlow(activity, root, cfg.glassSurfaceColor, cfg.accentColor, d(24).toFloat())

        // Header
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, d(10))
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(activity).apply {
            text = "Zen Space Dashboard"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.textPrimary)
        })
        titleCol.addView(TextView(activity).apply {
            text = "${getAccentLabel(activity)} • ${ShershaFinalTouch.getPersonaLabel(activity)}"
            textSize = 11.5f
            setTextColor(cfg.accentColor)
        })
        val themeBtn = Button(activity).apply {
            text = "🎨 Theme"
            textSize = 11.5f
            isAllCaps = false
            setTextColor(cfg.textPrimary)
            background = makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(12).toFloat(), 2)
            setOnClickListener {
                performHaptic(activity, it, strong = false)
                glowAnim?.cancel()
                dialog.dismiss()
                showThemeStudioDialog(activity)
            }
        }
        attachSpringPress(activity, themeBtn)
        titleRow.addView(titleCol)
        titleRow.addView(themeBtn)
        root.addView(titleRow)

        val scroll = ScrollView(activity)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(content)

        // Live Productivity Widget
        val scamsBlocked = getScamsBlockedToday(activity)
        val tabsFrozen = getTabsFrozenToday(activity)
        val estBatteryMins = tabsFrozen * 6
        val widgetCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(14), d(12), d(14), d(12))
            background = makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(16).toFloat(), 2)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = d(12)
            }
        }
        widgetCard.addView(TextView(activity).apply {
            text = "LIVE PRODUCTIVITY TODAY"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cfg.accentColor)
            setPadding(0, 0, 0, d(8))
        })
        val statsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 3f
        }
        fun addStat(label: String, value: String, colorHex: String) {
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            box.addView(TextView(activity).apply {
                text = value
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor(colorHex))
                gravity = Gravity.CENTER
            })
            box.addView(TextView(activity).apply {
                text = label
                textSize = 10.5f
                setTextColor(cfg.textSecondary)
                gravity = Gravity.CENTER
            })
            statsRow.addView(box)
        }
        addStat("Battery Saved", "${estBatteryMins}m", "#34D399")
        addStat("Scams Blocked", "$scamsBlocked", "#F87171")
        addStat("Open Tabs", "$openTabsCount", "#38BDF8")
        widgetCard.addView(statsRow)
        content.addView(widgetCard)

        // Glassy AI Cards 2x2 Grid
        fun makeGridCard(title: String, subtitle: String, accentHex: String, onClick: () -> Unit): LinearLayout {
            val aColor = Color.parseColor(accentHex)
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(d(12), d(12), d(12), d(12))
                background = makeGlassDrawable(cfg.cardSurfaceColor, Color.argb(120, Color.red(aColor), Color.green(aColor), Color.blue(aColor)), d(16).toFloat(), 2)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = d(6)
                    marginStart = d(6)
                }
                setOnClickListener {
                    performHaptic(activity, it, strong = false)
                    glowAnim?.cancel()
                    dialog.dismiss()
                    onClick()
                }
            }
            card.addView(TextView(activity).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(aColor)
            })
            card.addView(TextView(activity).apply {
                text = subtitle
                textSize = 11f
                setTextColor(cfg.textSecondary)
                setPadding(0, d(4), 0, 0)
            })
            attachSpringPress(activity, card)
            return card
        }

        val row1 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = d(10)
            }
        }
        row1.addView(makeGridCard("📊 Fin-Bot", "Budget & expense tracker", "#34D399", onFinBot))
        row1.addView(makeGridCard("📝 Form Filler", "1-tap CV & details fill", "#38BDF8", onFormFiller))
        content.addView(row1)

        val row2 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = d(12)
            }
        }
        row2.addView(makeGridCard("🎙 Voice AI", "Hands-free control", "#A855F7", onVoice))
        row2.addView(makeGridCard("🛡 Guard Scan", "Phishing & scam shield", "#F59E0B", onSecurityScan))
        content.addView(row2)

        val ecoTile = Button(activity).apply {
            text = "🔋 Eco-Mode Optimizer ($tabsFrozen tabs frozen today)"
            textSize = 12.5f
            isAllCaps = false
            setTextColor(Color.parseColor("#34D399"))
            background = makeGlassDrawable(cfg.cardSurfaceColor, Color.parseColor("#34D399"), d(14).toFloat(), 2)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(44)).apply {
                bottomMargin = d(10)
            }
            setOnClickListener {
                performHaptic(activity, it, strong = false)
                glowAnim?.cancel()
                dialog.dismiss()
                onEcoMode()
            }
        }
        attachSpringPress(activity, ecoTile)
        content.addView(ecoTile)

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Minimalist Floating Search Bar (fluidly expands on focus)
        val searchBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(14), d(4), d(6), d(4))
            background = makeGlassDrawable(cfg.cardSurfaceColor, cfg.strokeColor, d(24).toFloat(), 2)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(48)).apply {
                topMargin = d(10)
            }
        }
        val searchInput = EditText(activity).apply {
            hint = "Search or enter URL..."
            setHintTextColor(cfg.textSecondary)
            setTextColor(cfg.textPrimary)
            textSize = 13.5f
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnFocusChangeListener { _, hasFocus ->
                val targetHeight = if (hasFocus) d(56) else d(48)
                val va = ValueAnimator.ofInt(searchBox.layoutParams.height, targetHeight)
                va.duration = 200L
                va.addUpdateListener { anim ->
                    val lp = searchBox.layoutParams
                    lp.height = anim.animatedValue as Int
                    searchBox.layoutParams = lp
                }
                va.start()
                searchBox.background = makeGlassDrawable(
                    cfg.cardSurfaceColor,
                    if (hasFocus) cfg.accentColor else cfg.strokeColor,
                    d(24).toFloat(),
                    if (hasFocus) 3 else 2
                )
            }
            setOnEditorActionListener { v, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH) {
                    val q = text?.toString()?.trim().orEmpty()
                    if (q.isNotEmpty()) {
                        performHaptic(activity, v, strong = false)
                        glowAnim?.cancel()
                        dialog.dismiss()
                        onSearch(q)
                    }
                    true
                } else false
            }
        }
        val goBtn = Button(activity).apply {
            text = "Go"
            textSize = 12f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#0B1120"))
            background = makeGlassDrawable(cfg.accentColor, cfg.accentColor, d(18).toFloat(), 1)
            layoutParams = LinearLayout.LayoutParams(d(56), d(36))
            setOnClickListener {
                val q = searchInput.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty()) {
                    performHaptic(activity, it, strong = false)
                    glowAnim?.cancel()
                    dialog.dismiss()
                    onSearch(q)
                } else {
                    Toast.makeText(activity, "Type a search or URL", Toast.LENGTH_SHORT).show()
                }
            }
        }
        attachSpringPress(activity, goBtn)
        searchBox.addView(searchInput)
        searchBox.addView(goBtn)
        root.addView(searchBox)

        dialog.setOnDismissListener { glowAnim?.cancel() }
        dialog.setContentView(root)
        val width = (activity.resources.displayMetrics.widthPixels * 0.94).toInt()
        val height = (activity.resources.displayMetrics.heightPixels * 0.80).toInt()
        dialog.window?.setLayout(width, height)
        dialog.show()
    }
}
