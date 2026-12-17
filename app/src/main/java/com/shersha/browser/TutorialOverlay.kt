package com.shersha.browser

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView

object TutorialOverlay {
    private const val PREFS_NAME = "shersha_tutorial_prefs"

    data class Slide(
        val icon: String,
        val badge: String,
        val title: String,
        val body: String,
        val highlight: String
    )

    private val BROWSER_SLIDES = listOf(
        Slide(
            icon = "🦁",
            badge = "WELCOME • BY MD TAUFIQUE",
            title = "Shersha Browser",
            body = "Fast, private, and powerful browsing built with built-in AdBlock, Shields, Private Tabs, and synced Ambition Themes across all 3 apps.",
            highlight = "Tip: Tap '🎨 Theme' anytime to switch between 6 animated aurora themes."
        ),
        Slide(
            icon = "⚡",
            badge = "32x TURBO DOWNLOADER",
            title = "Play Store-Speed Downloads",
            body = "Every file over 256 KB automatically uses parallel segmented downloading (4x / 16x / 32x Turbo) with 64-connection pooling, pause/resume, and auto-retry.",
            highlight = "Works for APKs, PDFs, ZIPs, videos, and large documents."
        ),
        Slide(
            icon = "📄",
            badge = "HD PDF + OCR COPY",
            title = "Crisp PDF Viewer & Text Copy",
            body = "Open any PDF from WhatsApp or storage in sharp high-DPI quality. Long-press directly on any word to select & copy, or tap '📝 Select Text' / '📋 Copy' above any page.",
            highlight = "PDFs always open in a clean front tab — never stuck behind portals."
        ),
        Slide(
            icon = "🔓",
            badge = "SMART PORTAL TOOLS",
            title = "Right-Click Unlock & Gecko",
            body = "Automatically unlocks disabled right-click and hold-to-copy on locked websites. Switch to built-in Firefox Gecko engine anytime for complex portals.",
            highlight = "Also includes AI Captcha Auto-Fill and full scrollable History."
        ),
        Slide(
            icon = "🛡",
            badge = "3-IN-1 SUITE",
            title = "Browser + Player + Share",
            body = "Your install includes Shersha Browser, Shersha Player (with Private PIN Vault), and Shersha Share (32x Turbo offline transfer) — all built by MD TAUFIQUE.",
            highlight = "You can replay this guide anytime from the Home Screen '❓' button."
        )
    )

    private val PLAYER_SLIDES = listOf(
        Slide(
            icon = "🎬",
            badge = "WELCOME • BY MD TAUFIQUE",
            title = "Shersha Player",
            body = "A clean, fast HD offline video player designed to organize all your device videos by folder with smooth playback and animated branding.",
            highlight = "Switch between Folders, All Videos, and your secure Private Vault."
        ),
        Slide(
            icon = "🔍",
            badge = "SMART ORGANIZATION",
            title = "Search, Sort & Rename",
            body = "Instantly find any clip with live search. Sort videos by Newest, Name, Size, or Duration, and rename, copy, or move files directly inside the app.",
            highlight = "Tap '↻' anytime to refresh newly downloaded videos."
        ),
        Slide(
            icon = "🔒",
            badge = "PRIVATE VAULT",
            title = "PIN-Protected Hidden Videos",
            body = "Keep private videos safely hidden behind your custom PIN. Tap '🔑 PIN' in the top bar to set up or change your Vault lock anytime.",
            highlight = "All hidden videos stay strictly local on your device."
        ),
        Slide(
            icon = "⚡",
            badge = "ULTRA-FAST SHARING",
            title = "1-Tap Shersha Share & Themes",
            body = "Tap '⚡ Share' in the header or '⚡ Send via Shersha Share' in any video menu to transfer videos at 32x Turbo speed. Tap '🎨' to change your Ambition Theme.",
            highlight = "Replay this guide anytime by tapping the '❓' icon."
        )
    )

    private val SHARE_SLIDES = listOf(
        Slide(
            icon = "⚡",
            badge = "WELCOME • BY MD TAUFIQUE",
            title = "Shersha Share",
            body = "Ultra-fast, zero-internet offline file sharing for videos, APKs, photos, PDFs, and documents across phones and PCs.",
            highlight = "No mobile data required — works over Hotspot, Wi-Fi Direct, or same Wi-Fi."
        ),
        Slide(
            icon = "📡",
            badge = "SMART DISCOVERY",
            title = "Connect in 1 Tap",
            body = "Uses BLE discovery, mDNS radar, UDP Beacon, QR codes, and 5 GHz Wi-Fi Direct (P2P) to pair devices automatically in seconds.",
            highlight = "Tap SEND to start hosting or RECEIVE to scan & pull files."
        ),
        Slide(
            icon = "🚀",
            badge = "32x TURBO ENGINE",
            title = "Zero-Copy Parallel Transfer",
            body = "Splits large files into chunks across up to 32 parallel sockets with 16 MB TCP buffers and OS zero-copy FileChannel.transferTo().",
            highlight = "Includes per-chunk SHA-256 verification and automatic resume."
        ),
        Slide(
            icon = "🔐",
            badge = "SECURE & CROSS-DEVICE",
            title = "Encrypted & PC Compatible",
            body = "Protected with AES-256-GCM encryption for direct peer transfers. Receive files on any other phone or PC browser on the same Wi-Fi/Hotspot.",
            highlight = "Tap '🎨 Change Theme' for Ambition Themes or '❓' to replay this guide."
        )
    )

    fun showIfFirstTime(activity: Activity, appKey: String) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val flag = "seen_v1_$appKey"
        if (prefs.getBoolean(flag, false)) return
        prefs.edit().putBoolean(flag, true).apply()
        show(activity, appKey)
    }

    fun show(activity: Activity, appKey: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        val slides = when (appKey) {
            "player" -> PLAYER_SLIDES
            "share" -> SHARE_SLIDES
            else -> BROWSER_SLIDES
        }
        val theme = AmbitionTheme.getCurrent(activity)
        val accentColor = Color.parseColor(theme.accent)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val dlg = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setCancelable(true)

        val backdrop = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#D9040611"))
            setPadding(d(20), d(24), d(20), d(24))
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#131830"), Color.parseColor("#0B0E1D"))
            ).apply {
                cornerRadius = 26 * dp
                setStroke(d(2), accentColor)
            }
            setPadding(d(22), d(22), d(22), d(20))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val tvBadge = TextView(activity).apply {
            textSize = 10.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(accentColor)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnSkip = TextView(activity).apply {
            text = "Skip"
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(d(10), d(4), d(4), d(4))
            setOnClickListener { dlg.dismiss() }
        }
        topRow.addView(tvBadge)
        topRow.addView(btnSkip)
        card.addView(topRow)

        val iconCircle = TextView(activity).apply {
            textSize = 40f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1C2242"))
                setStroke(d(2), Color.parseColor("#44FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(d(82), d(82)).apply {
                topMargin = d(18)
                bottomMargin = d(16)
            }
        }
        card.addView(iconCircle)

        val tvTitle = TextView(activity).apply {
            textSize = 22f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        card.addView(tvTitle)

        val tvBody = TextView(activity).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setLineSpacing(4 * dp, 1.0f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = d(10)
                bottomMargin = d(14)
            }
        }
        card.addView(tvBody)

        val tvTip = TextView(activity).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = 12 * dp
                setColor(Color.parseColor("#1E2542"))
                setStroke(1, Color.parseColor("#334155"))
            }
            setPadding(d(12), d(9), d(12), d(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(18) }
        }
        card.addView(tvTip)

        val dotsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(18) }
        }
        val dots = mutableListOf<View>()
        slides.forEach { _ ->
            val dot = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(d(8), d(8)).apply {
                    leftMargin = d(4)
                    rightMargin = d(4)
                }
            }
            dots.add(dot)
            dotsRow.addView(dot)
        }
        card.addView(dotsRow)

        val btnNext = TextView(activity).apply {
            textSize = 14.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(accentColor, Color.parseColor(theme.orb2))
            ).apply {
                cornerRadius = 16 * dp
            }
            setPadding(d(16), d(13), d(16), d(13))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        card.addView(btnNext)

        val footerCredit = TextView(activity).apply {
            text = "Developed by MD TAUFIQUE"
            textSize = 11f
            setTextColor(Color.parseColor("#64748B"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(12) }
        }
        card.addView(footerCredit)

        var idx = 0
        fun renderSlide() {
            val s = slides[idx]
            tvBadge.text = s.badge
            iconCircle.text = s.icon
            tvTitle.text = s.title
            tvBody.text = s.body
            tvTip.text = s.highlight
            btnNext.text = if (idx == slides.lastIndex) "Get Started 🚀" else "Next →"
            dots.forEachIndexed { i, v ->
                val active = i == idx
                val lp = v.layoutParams as LinearLayout.LayoutParams
                lp.width = if (active) d(22) else d(8)
                lp.height = d(8)
                v.layoutParams = lp
                v.background = GradientDrawable().apply {
                    cornerRadius = 8 * dp
                    setColor(if (active) accentColor else Color.parseColor("#334155"))
                }
            }
        }

        btnNext.setOnClickListener {
            if (idx < slides.lastIndex) {
                idx++
                renderSlide()
            } else {
                dlg.dismiss()
            }
        }

        renderSlide()
        backdrop.addView(card)
        dlg.setContentView(backdrop)
        dlg.show()
    }
}
