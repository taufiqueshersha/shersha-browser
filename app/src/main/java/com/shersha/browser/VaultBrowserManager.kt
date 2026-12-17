package com.shersha.browser

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object VaultBrowserManager {
    private const val PREF_NAME = "shersha_vault_browser_prefs"
    private const val KEY_PIN_HASH = "vault_pin_hash"
    private const val KEY_SALT = "vault_pin_salt"
    private const val KEY_HISTORY = "vault_history_json"
    private const val MAX_HISTORY = 500

    @Volatile
    var isUnlocked: Boolean = false

    data class VaultHistoryItem(
        val title: String,
        val url: String,
        val timeMs: Long
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun hasPin(context: Context): Boolean = !prefs(context).getString(KEY_PIN_HASH, null).isNullOrBlank()

    private fun sha256(input: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    private fun hashWithSalt(pin: String, salt: String): String = sha256("$salt::SHERSHA_VAULT::$pin")

    fun setPin(context: Context, pin: String) {
        val salt = java.util.UUID.randomUUID().toString()
        prefs(context).edit()
            .putString(KEY_SALT, salt)
            .putString(KEY_PIN_HASH, hashWithSalt(pin.trim(), salt))
            .apply()
        isUnlocked = true
    }

    fun verifyPin(context: Context, pin: String): Boolean {
        val p = prefs(context)
        val salt = p.getString(KEY_SALT, null) ?: return false
        val saved = p.getString(KEY_PIN_HASH, null) ?: return false
        val ok = hashWithSalt(pin.trim(), salt) == saved
        if (ok) isUnlocked = true
        return ok
    }

    fun lock() {
        isUnlocked = false
    }

    fun addHistory(context: Context, title: String, url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || cleanUrl.startsWith("shersha://") || cleanUrl.startsWith("about:")) return
        try {
            val arr = JSONArray(prefs(context).getString(KEY_HISTORY, "[]") ?: "[]")
            val next = JSONArray()
            val obj = JSONObject().apply {
                put("title", title.ifBlank { cleanUrl }.take(120))
                put("url", cleanUrl)
                put("time", System.currentTimeMillis())
            }
            next.put(obj)
            for (i in 0 until minOf(arr.length(), MAX_HISTORY - 1)) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("url") != cleanUrl) next.put(item)
            }
            prefs(context).edit().putString(KEY_HISTORY, next.toString()).apply()
        } catch (_: Throwable) {}
    }

    fun getHistory(context: Context): List<VaultHistoryItem> {
        val out = mutableListOf<VaultHistoryItem>()
        try {
            val arr = JSONArray(prefs(context).getString(KEY_HISTORY, "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                out.add(
                    VaultHistoryItem(
                        title = obj.optString("title", "Untitled"),
                        url = obj.optString("url", ""),
                        timeMs = obj.optLong("time", 0L)
                    )
                )
            }
        } catch (_: Throwable) {}
        return out
    }

    fun clearHistory(context: Context) {
        prefs(context).edit().remove(KEY_HISTORY).apply()
    }

    private fun cardBg(strokeHex: String = "#F59E0B", fillHex: String = "#0F1224", radiusPx: Float = 40f): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(fillHex))
            setStroke(2, Color.parseColor(strokeHex))
        }
    }

    fun requireUnlocked(context: Context, onUnlocked: () -> Unit) {
        if (isUnlocked && hasPin(context)) {
            onUnlocked()
            return
        }
        if (!hasPin(context)) {
            showSetPinDialog(context, isChange = false, onDone = onUnlocked)
        } else {
            showUnlockDialog(context, onUnlocked)
        }
    }

    fun showSetPinDialog(context: Context, isChange: Boolean, onDone: (() -> Unit)? = null) {
        val dp = context.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val dlg = AlertDialog.Builder(context).create()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F59E0B", "#0D1020", 20 * dp)
            setPadding(d(20), d(20), d(20), d(18))
        }
        root.addView(TextView(context).apply {
            text = if (isChange) "🔑 Change Vault PIN" else "🔒 Create Private Vault PIN"
            textSize = 19f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(context).apply {
            text = "Vault Browser tabs aur Vault History sirf is PIN se unlock honge. Anti-tracking & screenshot lock ON rahega."
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(6), 0, d(14))
        })
        val etPin = EditText(context).apply {
            hint = "Enter 4-8 digit PIN"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            filters = arrayOf(InputFilter.LengthFilter(8))
            background = cardBg("#334155", "#181E36", 12 * dp)
            setPadding(d(14), d(12), d(14), d(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(10) }
        }
        val etConfirm = EditText(context).apply {
            hint = "Confirm PIN"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            filters = arrayOf(InputFilter.LengthFilter(8))
            background = cardBg("#334155", "#181E36", 12 * dp)
            setPadding(d(14), d(12), d(14), d(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(16) }
        }
        root.addView(etPin)
        root.addView(etConfirm)
        val btnSave = TextView(context).apply {
            text = "🔒 Save PIN & Unlock Vault"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#0B0E1D"))
            gravity = Gravity.CENTER
            background = cardBg("#F59E0B", "#F59E0B", 14 * dp)
            setPadding(d(14), d(12), d(14), d(12))
            setOnClickListener {
                val p1 = etPin.text.toString().trim()
                val p2 = etConfirm.text.toString().trim()
                if (p1.length < 4) {
                    Toast.makeText(context, "PIN kam se kam 4 digits ka rakhein", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (p1 != p2) {
                    Toast.makeText(context, "Dono PIN match nahi hue", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                setPin(context, p1)
                dlg.dismiss()
                Toast.makeText(context, "Vault Browser PIN set & unlocked!", Toast.LENGTH_SHORT).show()
                onDone?.invoke()
            }
        }
        root.addView(btnSave)
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    fun showUnlockDialog(context: Context, onUnlocked: () -> Unit) {
        val dp = context.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val dlg = AlertDialog.Builder(context).create()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F59E0B", "#0D1020", 20 * dp)
            setPadding(d(20), d(20), d(20), d(18))
        }
        root.addView(TextView(context).apply {
            text = "🔒 Unlock Private Vault"
            textSize = 19f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(context).apply {
            text = "Hidden Vault tabs aur Vault History dekhne ke liye PIN daalein."
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(6), 0, d(14))
        })
        val etPin = EditText(context).apply {
            hint = "Enter Vault PIN"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            filters = arrayOf(InputFilter.LengthFilter(8))
            background = cardBg("#334155", "#181E36", 12 * dp)
            setPadding(d(14), d(12), d(14), d(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = d(14) }
        }
        root.addView(etPin)
        val btnUnlock = TextView(context).apply {
            text = "🔓 Unlock Vault"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#0B0E1D"))
            gravity = Gravity.CENTER
            background = cardBg("#F59E0B", "#F59E0B", 14 * dp)
            setPadding(d(14), d(12), d(14), d(12))
            setOnClickListener {
                val p = etPin.text.toString().trim()
                if (verifyPin(context, p)) {
                    dlg.dismiss()
                    onUnlocked()
                } else {
                    etPin.error = "Wrong PIN"
                    Toast.makeText(context, "Galat PIN!", Toast.LENGTH_SHORT).show()
                }
            }
        }
        root.addView(btnUnlock)
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    fun showVaultHistoryDialog(context: Context, onOpenUrl: (String) -> Unit) {
        if (!isUnlocked) {
            requireUnlocked(context) { showVaultHistoryDialog(context, onOpenUrl) }
            return
        }
        val items = getHistory(context)
        val dp = context.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

        val dlg = AlertDialog.Builder(context).create()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F59E0B", "#0D1020", 20 * dp)
            setPadding(d(18), d(18), d(18), d(16))
        }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, d(10))
        }
        top.addView(TextView(context).apply {
            text = "🔒 Vault History (${items.size})"
            textSize = 17f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (items.isNotEmpty()) {
            top.addView(TextView(context).apply {
                text = "Clear All"
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor("#F87171"))
                setPadding(d(8), d(4), d(4), d(4))
                setOnClickListener {
                    clearHistory(context)
                    dlg.dismiss()
                    Toast.makeText(context, "Vault History cleared!", Toast.LENGTH_SHORT).show()
                }
            })
        }
        root.addView(top)

        val scroll = ScrollView(context)
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)

        if (items.isEmpty()) {
            list.addView(TextView(context).apply {
                text = "No Vault browsing history yet."
                textSize = 13.5f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(0, d(28), 0, d(28))
            })
        } else {
            items.forEach { histItem ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg("#262D47", "#141930", 12 * dp)
                    setPadding(d(12), d(10), d(12), d(10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = d(8) }
                    setOnClickListener {
                        dlg.dismiss()
                        onOpenUrl(histItem.url)
                    }
                }
                row.addView(TextView(context).apply {
                    text = histItem.title
                    textSize = 13.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 1
                })
                row.addView(TextView(context).apply {
                    text = histItem.url
                    textSize = 11f
                    setTextColor(Color.parseColor("#FBBF24"))
                    maxLines = 1
                })
                if (histItem.timeMs > 0L) {
                    row.addView(TextView(context).apply {
                        text = fmt.format(Date(histItem.timeMs))
                        textSize = 10f
                        setTextColor(Color.parseColor("#64748B"))
                    })
                }
                list.addView(row)
            }
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, d(320)
        ))
        root.addView(TextView(context).apply {
            text = "Close"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            background = cardBg("#334155", "#1E293B", 12 * dp)
            setPadding(d(12), d(10), d(12), d(10))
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
