package com.shersha.browser

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject

object ShershaUltimateSuite {
    private const val PREF_NAME = "shersha_ultimate_prefs"
    private const val KEY_BILLS = "bill_reminders_v1"
    private const val KEY_CLIPBOARD = "smart_clipboard_v1"

    private val verifiedGateways = listOf(
        "razorpay.com", "paytm.com", "phonepe.com", "billdesk.com", "payu.in",
        "ccavenue.com", "stripe.com", "paypal.com", "onlinesbi.sbi", "sbi.co.in",
        "hdfcbank.com", "icicibank.com", "axisbank.com", "npci.org.in",
        "amazon.in", "flipkart.com", "bharatbillpay.com", "bhimupi.org.in"
    )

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

    // ── #1 Shersha Pay & Bills (Gateway Safety Check + Local Bill Reminders) ──
    private fun checkGatewaySafety(url: String): Pair<Boolean, String> {
        if (!url.startsWith("http")) return true to "Not a web checkout page"
        val uri = try { Uri.parse(url) } catch (_: Exception) { return false to "Invalid URL" }
        val scheme = (uri.scheme ?: "").lowercase()
        val host = (uri.host ?: "").lowercase().removePrefix("www.")
        if (scheme != "https") return false to "Warning: Unencrypted HTTP ($host) — avoid entering payment details!"
        val matched = verifiedGateways.firstOrNull { host == it || host.endsWith(".$it") }
        return if (matched != null) true to "Verified HTTPS Gateway ($matched)"
               else true to "HTTPS Encrypted ($host) — double-check merchant name before paying"
    }

    fun showPayAndBillsDialog(activity: Activity, currentUrl: String) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val (safe, msg) = checkGatewaySafety(currentUrl)

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(16), d(16), d(16), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "🪙 Shersha Pay & Bills"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = (if (safe) "✅ " else "⚠️ ") + msg
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(if (safe) "#34D399" else "#FB7185"))
            background = cardBg(if (safe) "#0A201A" else "#2A1215", if (safe) "#10B981" else "#F43F5E", 12 * dp, d(1))
            setPadding(d(10), d(7), d(10), d(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(8); bottomMargin = d(10) }
        })

        // Add Bill form (local reminder only — zero card/UPI data!)
        val etName = EditText(activity).apply {
            hint = "Bill name (e.g. Electricity, Fiber, Recharge)"
            textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#0F1A33", "#334155", 12 * dp, d(1))
            setPadding(d(10), d(7), d(10), d(7)); setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(6) }
        }
        val rowIn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(8) }
        }
        val etAmt = EditText(activity).apply {
            hint = "Amount (₹)"
            textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#0F1A33", "#334155", 12 * dp, d(1))
            setPadding(d(10), d(7), d(10), d(7)); setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(6) }
        }
        val etDue = EditText(activity).apply {
            hint = "Due Date (e.g. 05 Jan)"
            textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg("#0F1A33", "#334155", 12 * dp, d(1))
            setPadding(d(10), d(7), d(10), d(7)); setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        rowIn.addView(etAmt); rowIn.addView(etDue)
        root.addView(etName); root.addView(rowIn)

        val btnAdd = Button(activity).apply {
            text = "+ Add Bill Reminder"
            isAllCaps = false; textSize = 12f; setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712")); background = btnBg(theme.accent, 12 * dp)
        }
        root.addView(btnAdd)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, d(8), 0, 0) }
        val scroll = ScrollView(activity).apply {
            isSmoothScrollingEnabled = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (activity.resources.displayMetrics.heightPixels * 0.30f).toInt())
            addView(listBox)
        }

        fun loadBills(): JSONArray = try { JSONArray(prefs(activity).getString(KEY_BILLS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        fun renderBills() {
            listBox.removeAllViews()
            val arr = loadBills()
            if (arr.length() == 0) {
                listBox.addView(TextView(activity).apply {
                    text = "Koi bill reminder abhi saved nahi hai."
                    textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(d(8), d(16), d(8), d(16))
                })
                return
            }
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val paid = o.optBoolean("paid", false)
                val item = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = cardBg("#0F1A33", if (paid) "#10B981" else "#2A395F", 12 * dp, d(1))
                    setPadding(d(10), d(8), d(10), d(8))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(6) }
                }
                val col = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(activity).apply {
                    text = (if (paid) "✅ " else "⏳ ") + o.optString("name") + " • ₹" + o.optString("amount", "0")
                    textSize = 12.5f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.WHITE)
                })
                col.addView(TextView(activity).apply {
                    text = "Due: ${o.optString("due", "N/A")}"
                    textSize = 10.5f; setTextColor(Color.parseColor("#94A3B8"))
                })
                item.addView(col)
                item.addView(TextView(activity).apply {
                    text = if (paid) "Done" else "Mark Paid"
                    textSize = 10.5f; setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor(if (paid) "#34D399" else "#FBBF24"))
                    setPadding(d(6), d(2), d(8), d(2))
                    setOnClickListener {
                        o.put("paid", !paid)
                        prefs(activity).edit().putString(KEY_BILLS, arr.toString()).apply()
                        renderBills()
                    }
                })
                item.addView(TextView(activity).apply {
                    text = "✕"
                    textSize = 12f; setTextColor(Color.parseColor("#F87171"))
                    setPadding(d(6), d(2), d(2), d(2))
                    setOnClickListener {
                        val out = JSONArray()
                        for (k in 0 until arr.length()) if (k != i) out.put(arr.get(k))
                        prefs(activity).edit().putString(KEY_BILLS, out.toString()).apply()
                        renderBills()
                    }
                })
                listBox.addView(item)
            }
        }

        btnAdd.setOnClickListener {
            val nm = etName.text.toString().trim()
            if (nm.isEmpty()) { Toast.makeText(activity, "Bill name likhein", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            val arr = loadBills()
            arr.put(JSONObject().apply {
                put("name", nm)
                put("amount", etAmt.text.toString().trim().ifEmpty { "0" })
                put("due", etDue.text.toString().trim().ifEmpty { "Soon" })
                put("paid", false)
            })
            prefs(activity).edit().putString(KEY_BILLS, arr.toString()).apply()
            etName.setText(""); etAmt.setText(""); etDue.setText("")
            renderBills()
        }

        renderBills()
        root.addView(scroll)
        root.addView(Button(activity).apply {
            text = "Close"; isAllCaps = false; setTextColor(Color.WHITE); background = btnBg("#1E293B", 14 * dp)
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    // ── #3 Smart Clipboard AI (Privacy-First: Skips Passwords/OTPs/Cards) ──
    private fun classifyClip(text: String): String {
        val low = text.lowercase()
        return when {
            text.startsWith("http://") || text.startsWith("https://") -> "🔗 Link"
            listOf("fun ", "function ", "class ", "import ", "const ", "def ", "{").any { low.contains(it) } -> "💻 Code"
            listOf("pin", "bihar", "purnia", "road", "nagar", "ward", "dist", "address", "@", "+91").any { low.contains(it) } -> "📍 Address/Info"
            else -> "📝 Note"
        }
    }

    fun captureCurrentClipboard(ctx: Context) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim().orEmpty()
            if (text.length < 3 || text.length > 2000) return
            val low = text.lowercase()
            // Skip sensitive strings (OTPs, password labels, 16-digit card numbers)
            if (low.contains("password") || low.contains("otp:") || text.replace(" ", "").matches(Regex("\\d{12,19}"))) return
            val arr = try { JSONArray(prefs(ctx).getString(KEY_CLIPBOARD, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            if (arr.length() > 0 && arr.optJSONObject(0)?.optString("text") == text) return
            val out = JSONArray()
            out.put(JSONObject().apply {
                put("text", text)
                put("cat", classifyClip(text))
                put("ts", System.currentTimeMillis())
            })
            val limit = arr.length().coerceAtMost(24)
            for (i in 0 until limit) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("text") != text) out.put(o)
            }
            prefs(ctx).edit().putString(KEY_CLIPBOARD, out.toString()).apply()
        } catch (_: Exception) {}
    }

    fun showSmartClipboardDialog(activity: Activity, onPasteToAi: (String) -> Unit) {
        captureCurrentClipboard(activity)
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
            text = "📋 Smart Clipboard AI"
            textSize = 18f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = "Auto-categorized links, addresses, code & notes (passwords skipped)"
            textSize = 11f; setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(3), 0, d(10))
        })

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isSmoothScrollingEnabled = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (activity.resources.displayMetrics.heightPixels * 0.44f).toInt())
            addView(listBox)
        }

        fun loadClips(): JSONArray = try { JSONArray(prefs(activity).getString(KEY_CLIPBOARD, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        fun renderClips() {
            listBox.removeAllViews()
            val arr = loadClips()
            if (arr.length() == 0) {
                listBox.addView(TextView(activity).apply {
                    text = "Abhi koi clipboard snippet saved nahi hai.\nKuch copy karke yeh kholein!"
                    textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(d(10), d(24), d(10), d(24))
                })
                return
            }
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val txt = o.optString("text")
                val cat = o.optString("cat", "📝 Note")
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg("#0F1A33", "#2A395F", 14 * dp, d(1))
                    setPadding(d(12), d(8), d(12), d(8))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(7) }
                }
                card.addView(TextView(activity).apply {
                    text = cat; textSize = 10f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor(theme.accent))
                })
                card.addView(TextView(activity).apply {
                    text = txt.take(180); textSize = 12f; maxLines = 3; setTextColor(Color.WHITE)
                    setPadding(0, d(2), 0, d(5))
                })
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(TextView(activity).apply {
                    text = "Copy"; textSize = 11f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor("#38BDF8"))
                    setPadding(0, d(2), d(14), d(2))
                    setOnClickListener {
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Shersha Clip", txt))
                        Toast.makeText(activity, "Copied!", Toast.LENGTH_SHORT).show()
                    }
                })
                row.addView(TextView(activity).apply {
                    text = "✨ Paste to AI"; textSize = 11f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor("#34D399"))
                    setPadding(0, d(2), d(14), d(2))
                    setOnClickListener { dlg.dismiss(); onPasteToAi(txt) }
                })
                row.addView(TextView(activity).apply {
                    text = "Delete"; textSize = 11f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor("#F87171"))
                    setOnClickListener {
                        val out = JSONArray()
                        for (k in 0 until arr.length()) if (k != i) out.put(arr.get(k))
                        prefs(activity).edit().putString(KEY_CLIPBOARD, out.toString()).apply()
                        renderClips()
                    }
                })
                card.addView(row)
                listBox.addView(card)
            }
        }
        renderClips()
        root.addView(scroll)
        root.addView(Button(activity).apply {
            text = "Close"; isAllCaps = false; setTextColor(Color.WHITE); background = btnBg("#1E293B", 14 * dp)
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    // ── #4 Shersha Continuum (QR Code Multi-Device Handoff + Summary Share) ──
    private fun generateQrBitmap(content: String, sizePx: Int = 520): Bitmap? {
        return try {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
                }
            }
            bmp
        } catch (_: Exception) {
            null
        }
    }

    fun showContinuumHandoffDialog(activity: Activity, title: String, url: String, summarySnippet: String = "") {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val safeUrl = url.ifBlank { "https://google.com" }

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(18), d(16), d(18), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "🔄 Shersha Continuum"
            textSize = 18f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = "Scan QR from your laptop/phone to continue reading instantly"
            textSize = 11.5f; gravity = Gravity.CENTER; setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(4), 0, d(12))
        })
        val qrBmp = generateQrBitmap(safeUrl, (210 * dp).toInt())
        if (qrBmp != null) {
            root.addView(ImageView(activity).apply {
                setImageBitmap(qrBmp)
                background = cardBg("#FFFFFF", theme.accent, 14 * dp, d(2))
                setPadding(d(8), d(8), d(8), d(8))
                layoutParams = LinearLayout.LayoutParams((210 * dp).toInt(), (210 * dp).toInt()).apply { bottomMargin = d(10) }
            })
        }
        root.addView(TextView(activity).apply {
            text = title.ifBlank { safeUrl }
            textSize = 12f; maxLines = 2; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setPadding(0, 0, 0, d(10))
        })
        root.addView(Button(activity).apply {
            text = "📤 Share Link + AI Summary"
            isAllCaps = false; textSize = 12.5f; setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712")); background = btnBg(theme.accent, 14 * dp)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(8) }
            setOnClickListener {
                val shareText = buildString {
                    if (title.isNotBlank()) append("$title\n")
                    append("$safeUrl\n")
                    if (summarySnippet.isNotBlank()) append("\nAI Summary:\n${summarySnippet.take(600)}")
                }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, title.ifBlank { "Shersha Handoff" })
                    putExtra(Intent.EXTRA_TEXT, shareText)
                }
                activity.startActivity(Intent.createChooser(intent, "Send to Laptop or Device"))
            }
        })
        root.addView(Button(activity).apply {
            text = "Close"; isAllCaps = false; setTextColor(Color.WHITE); background = btnBg("#1E293B", 14 * dp)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }
}
