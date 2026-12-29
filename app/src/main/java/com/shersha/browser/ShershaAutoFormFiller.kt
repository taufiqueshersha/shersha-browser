package com.shersha.browser

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.json.JSONObject

object ShershaAutoFormFiller {
    private const val PREF_NAME = "shersha_auto_form_prefs"
    private const val KEY_PROFILE = "user_cv_profile_v1"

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

    private fun loadProfile(ctx: Context): JSONObject {
        val raw = prefs(ctx).getString(KEY_PROFILE, "{}") ?: "{}"
        return try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
    }

    private fun escJs(s: String): String {
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "")
    }

    fun fillActiveForm(activity: Activity, webView: WebView?) {
        if (webView == null) {
            Toast.makeText(activity, "Open a form webpage first", Toast.LENGTH_SHORT).show()
            return
        }
        val p = loadProfile(activity)
        val name = escJs(p.optString("name"))
        val father = escJs(p.optString("father"))
        val email = escJs(p.optString("email"))
        val phone = escJs(p.optString("phone"))
        val address = escJs(p.optString("address"))
        val city = escJs(p.optString("city"))
        val state = escJs(p.optString("state"))
        val pin = escJs(p.optString("pin"))
        val qual = escJs(p.optString("qual"))
        val skills = escJs(p.optString("skills"))

        if (listOf(name, email, phone, address, city, pin).all { it.isBlank() }) {
            Toast.makeText(activity, "Pehle apni profile details save karein", Toast.LENGTH_SHORT).show()
            return
        }

        val js = "(function(){var filled=0;function setV(el,v){if(!el||!v)return;var proto=el.tagName==='TEXTAREA'?window.HTMLTextAreaElement.prototype:window.HTMLInputElement.prototype;var d=Object.getOwnPropertyDescriptor(proto,'value');if(d&&d.set){d.set.call(el,v);}else{el.value=v;}el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));el.dispatchEvent(new Event('blur',{bubbles:true}));filled++;}" +
            "var rules=[[/father|guardian|parent/i,'$father'],[/email|e-mail/i,'$email'],[/phone|mobile|tel|contact|whatsapp/i,'$phone'],[/pin|zip|postal/i,'$pin'],[/city|district|dist|town/i,'$city'],[/state|province/i,'$state'],[/address|street|village|locality/i,'$address'],[/qual|degree|education/i,'$qual'],[/skill|bio|about|summary|objective/i,'$skills'],[/name|full.?name|applicant|candidate/i,'$name']];" +
            "var els=document.querySelectorAll('input,textarea');for(var i=0;i<els.length;i++){var el=els[i];var t=(el.type||'').toLowerCase();if(t==='hidden'||t==='password'||t==='submit'||t==='button'||t==='checkbox'||t==='radio'||el.disabled||el.readOnly)continue;if(el.value&&el.value.trim().length>0)continue;var key=(el.name||'')+' '+(el.id||'')+' '+(el.placeholder||'')+' '+(el.getAttribute('aria-label')||'')+' '+(el.getAttribute('autocomplete')||'');for(var r=0;r<rules.length;r++){if(rules[r][1]&&rules[r][0].test(key)){setV(el,rules[r][1]);break;}}}return filled;})();"

        webView.evaluateJavascript(js) { res ->
            val n = res?.replace("\"", "")?.toIntOrNull() ?: 0
            Toast.makeText(
                activity,
                if (n > 0) "📝 Auto-filled $n form field(s)!" else "No empty matching form fields found",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun showDialog(activity: Activity, webView: WebView?) {
        val theme = AmbitionTheme.getCurrent(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()
        val profile = loadProfile(activity)

        val dlg = AlertDialog.Builder(activity).create()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F5070D1D", theme.accent, 22 * dp, d(2))
            setPadding(d(16), d(16), d(16), d(14))
        }
        root.addView(TextView(activity).apply {
            text = "📝 Auto-Form & CV Filler"
            textSize = 18f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor(theme.accent))
        })
        root.addView(TextView(activity).apply {
            text = "100% local & private • 1-tap auto-fill for job, gov & checkout forms"
            textSize = 11f; setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, d(3), 0, d(10))
        })

        val fields = linkedMapOf<String, EditText>()
        val defs = listOf(
            "name" to "Full Name",
            "father" to "Father's / Guardian Name",
            "email" to "Email Address",
            "phone" to "Mobile / Phone Number",
            "address" to "Address / Village / Street",
            "city" to "City / District",
            "state" to "State",
            "pin" to "PIN / Postal Code",
            "qual" to "Qualification / Degree",
            "skills" to "Skills / Short Bio"
        )
        val formBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        for ((key, hintText) in defs) {
            val et = EditText(activity).apply {
                hint = hintText
                setText(profile.optString(key, ""))
                textSize = 12f
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#64748B"))
                background = cardBg("#0F1A33", "#334155", 11 * dp, d(1))
                setPadding(d(11), d(8), d(11), d(8))
                setSingleLine(key != "skills")
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = d(7) }
            }
            fields[key] = et
            formBox.addView(et)
        }
        val scroll = ScrollView(activity).apply {
            isSmoothScrollingEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.44f).toInt()
            )
            addView(formBox)
        }
        root.addView(scroll)

        fun saveCurrent(): Boolean {
            val out = JSONObject()
            for ((k, et) in fields) out.put(k, et.text.toString().trim())
            prefs(activity).edit().putString(KEY_PROFILE, out.toString()).apply()
            return true
        }

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, d(10), 0, 0)
        }
        btnRow.addView(Button(activity).apply {
            text = "Save Profile"
            isAllCaps = false; textSize = 12f; setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE); background = btnBg("#1E293B", 12 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = d(6) }
            setOnClickListener {
                saveCurrent()
                Toast.makeText(activity, "Profile saved securely on device!", Toast.LENGTH_SHORT).show()
            }
        })
        btnRow.addView(Button(activity).apply {
            text = "⚡ Auto-Fill Form"
            isAllCaps = false; textSize = 12f; setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#030712")); background = btnBg(theme.accent, 12 * dp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                saveCurrent()
                dlg.dismiss()
                fillActiveForm(activity, webView)
            }
        })
        root.addView(btnRow)
        root.addView(Button(activity).apply {
            text = "Close"; isAllCaps = false; textSize = 11.5f; setTextColor(Color.parseColor("#CBD5E1"))
            background = btnBg("#0F172A", 12 * dp)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = d(6) }
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setView(root)
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }
}
