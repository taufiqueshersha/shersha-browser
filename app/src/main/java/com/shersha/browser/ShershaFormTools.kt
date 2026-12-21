package com.shersha.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ShershaFormTools {

    const val HIGHLIGHT_REQUIRED_JS: String = """
        (function() {
            try {
                const selectors = 'input[required], select[required], textarea[required], [aria-required="true"], input[type="file"][required]';
                const els = Array.from(document.querySelectorAll(selectors));
                const seenRadioGroups = new Set();
                let missingCount = 0;
                let firstMissing = null;

                els.forEach(el => {
                    if (el.disabled) return;
                    const type = (el.getAttribute('type') || '').toLowerCase();
                    if (type === 'hidden') return;
                    const rect = el.getBoundingClientRect();
                    const style = window.getComputedStyle(el);
                    if (style.display === 'none' || style.visibility === 'hidden' || (rect.width === 0 && rect.height === 0 && type !== 'file')) {
                        return;
                    }

                    let isMissing = false;
                    if (type === 'file') {
                        isMissing = !el.files || el.files.length === 0;
                    } else if (type === 'checkbox') {
                        isMissing = !el.checked;
                    } else if (type === 'radio') {
                        const name = el.name || '';
                        if (name) {
                            if (seenRadioGroups.has(name)) return;
                            seenRadioGroups.add(name);
                            const checked = document.querySelector('input[type="radio"][name="' + name.replace(/"/g, '\\"') + '"]:checked');
                            isMissing = !checked;
                        } else {
                            isMissing = !el.checked;
                        }
                    } else {
                        const val = (el.value == null ? '' : String(el.value)).trim();
                        isMissing = val === '';
                    }

                    if (isMissing) {
                        if (!el.dataset.shershaOrigOutline) {
                            el.dataset.shershaOrigOutline = el.style.outline || '__none__';
                            el.dataset.shershaOrigBg = el.style.backgroundColor || '__none__';
                            el.dataset.shershaOrigBoxShadow = el.style.boxShadow || '__none__';
                        }
                        el.style.outline = '3px solid #ef4444';
                        el.style.outlineOffset = '2px';
                        el.style.backgroundColor = 'rgba(239, 68, 68, 0.14)';
                        el.style.boxShadow = '0 0 0 4px rgba(239, 68, 68, 0.25)';
                        el.dataset.shershaMissing = '1';
                        missingCount++;
                        if (!firstMissing) firstMissing = el;
                    }
                });

                if (firstMissing && typeof firstMissing.scrollIntoView === 'function') {
                    firstMissing.scrollIntoView({ behavior: 'smooth', block: 'center' });
                }
                return missingCount;
            } catch (e) {
                return -1;
            }
        })();
    """

    const val CLEAR_HIGHLIGHT_JS: String = """
        (function() {
            try {
                const els = document.querySelectorAll('[data-shersha-missing="1"]');
                let count = 0;
                els.forEach(el => {
                    el.style.outline = el.dataset.shershaOrigOutline === '__none__' ? '' : (el.dataset.shershaOrigOutline || '');
                    el.style.backgroundColor = el.dataset.shershaOrigBg === '__none__' ? '' : (el.dataset.shershaOrigBg || '');
                    el.style.boxShadow = el.dataset.shershaOrigBoxShadow === '__none__' ? '' : (el.dataset.shershaOrigBoxShadow || '');
                    delete el.dataset.shershaOrigOutline;
                    delete el.dataset.shershaOrigBg;
                    delete el.dataset.shershaOrigBoxShadow;
                    delete el.dataset.shershaMissing;
                    count++;
                });
                return count;
            } catch (e) {
                return -1;
            }
        })();
    """

    const val SAVE_DRAFT_JS: String = """
        (function() {
            try {
                const key = 'shersha_draft:' + location.pathname;
                const data = {};
                const fields = document.querySelectorAll('input, textarea, select');
                let saved = 0;
                const skipTypes = new Set(['password', 'file', 'hidden', 'submit', 'button', 'reset', 'image']);

                fields.forEach((el, idx) => {
                    const tag = el.tagName.toLowerCase();
                    const type = (el.getAttribute('type') || 'text').toLowerCase();
                    if (tag === 'input' && skipTypes.has(type)) return;
                    const idKey = el.id ? ('id:' + el.id) : (el.name ? ('name:' + el.name + ':' + (type === 'radio' ? el.value : idx)) : ('idx:' + idx));
                    if (type === 'checkbox' || type === 'radio') {
                        data[idKey] = { t: type, checked: !!el.checked, val: el.value || '' };
                    } else {
                        data[idKey] = { t: tag, val: el.value == null ? '' : String(el.value) };
                    }
                    saved++;
                });
                localStorage.setItem(key, JSON.stringify({ ts: Date.now(), fields: data }));
                return saved;
            } catch (e) {
                return -1;
            }
        })();
    """

    const val RESTORE_DRAFT_JS: String = """
        (function() {
            try {
                const key = 'shersha_draft:' + location.pathname;
                const raw = localStorage.getItem(key);
                if (!raw) return 0;
                const parsed = JSON.parse(raw);
                const data = parsed && parsed.fields ? parsed.fields : {};
                const fields = document.querySelectorAll('input, textarea, select');
                let restored = 0;
                const skipTypes = new Set(['password', 'file', 'hidden', 'submit', 'button', 'reset', 'image']);

                fields.forEach((el, idx) => {
                    const tag = el.tagName.toLowerCase();
                    const type = (el.getAttribute('type') || 'text').toLowerCase();
                    if (tag === 'input' && skipTypes.has(type)) return;
                    const idKey = el.id ? ('id:' + el.id) : (el.name ? ('name:' + el.name + ':' + (type === 'radio' ? el.value : idx)) : ('idx:' + idx));
                    const rec = data[idKey];
                    if (!rec) return;
                    if (type === 'checkbox' || type === 'radio') {
                        el.checked = !!rec.checked;
                    } else {
                        el.value = rec.val == null ? '' : String(rec.val);
                    }
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                    restored++;
                });
                return restored;
            } catch (e) {
                return -1;
            }
        })();
    """

    const val CLEAR_DRAFT_JS: String = """
        (function() {
            try {
                const key = 'shersha_draft:' + location.pathname;
                localStorage.removeItem(key);
                return 1;
            } catch (e) {
                return 0;
            }
        })();
    """

    private fun roundRect(colorHex: String, radiusDp: Float, ctx: Context, strokeHex: String? = null): GradientDrawable {
        val d = ctx.resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = radiusDp * d
            if (strokeHex != null) {
                setStroke((1 * d).toInt(), Color.parseColor(strokeHex))
            }
        }
    }

    private fun makeBtn(ctx: Context, label: String, bgHex: String, textHex: String = "#FFFFFF", onClick: () -> Unit): Button {
        val d = ctx.resources.displayMetrics.density
        return Button(ctx).apply {
            text = label
            isAllCaps = false
            textSize = 13.5f
            setTextColor(Color.parseColor(textHex))
            typeface = Typeface.DEFAULT_BOLD
            background = roundRect(bgHex, 10f, ctx)
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (8 * d).toInt()
            }
            setOnClickListener { onClick() }
        }
    }

    fun showDashboard(
        activity: Activity,
        tab: BrowserTab?,
        selectedTargetKb: Int = 100,
        onPickFileForCompress: (targetKb: Int) -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        val dialog = AlertDialog.Builder(activity).create()
        var currentTargetKb = selectedTargetKb

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect("#0F172A", 16f, activity, "#334155")
            setPadding((18 * d).toInt(), (18 * d).toInt(), (18 * d).toInt(), (16 * d).toInt())
        }

        val title = TextView(activity).apply {
            text = "Shersha Form Tools"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
        }
        val subtitle = TextView(activity).apply {
            text = "Missing field highlighter, form draft save/restore & image/PDF compressor."
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, (4 * d).toInt(), 0, (14 * d).toInt())
        }
        root.addView(title)
        root.addView(subtitle)

        val canRunJs = tab != null && !tab.isHome && !tab.isGeckoMode
        val runJsOrWarn: (String, (String?) -> Unit) -> Unit = { js, cb ->
            if (!canRunJs || tab == null) {
                val msg = when {
                    tab == null || tab.isHome -> "Pehle koi form website open karo."
                    tab.isGeckoMode -> "Ye tool abhi standard WebView tab par kaam karta hai."
                    else -> "Page ready nahi hai."
                }
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            } else {
                tab.webView.evaluateJavascript(js) { res -> cb(res) }
            }
        }

        // Section 1: Highlighter
        val sec1 = TextView(activity).apply {
            text = "1. MISSING REQUIRED FIELDS"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F87171"))
            setPadding(0, 0, 0, (6 * d).toInt())
        }
        root.addView(sec1)
        root.addView(makeBtn(activity, "Highlight Missing Required Fields", "#DC2626") {
            runJsOrWarn(HIGHLIGHT_REQUIRED_JS) { res ->
                val count = res?.trim()?.toIntOrNull() ?: -1
                val msg = when {
                    count > 0 -> "$count khali required field(s) highlight kiye."
                    count == 0 -> "Sabhi required fields bhare hue hain!"
                    else -> "Highlight check nahi ho paya."
                }
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                if (count >= 0) dialog.dismiss()
            }
        })
        root.addView(makeBtn(activity, "Clear Field Highlights", "#334155", "#E2E8F0") {
            runJsOrWarn(CLEAR_HIGHLIGHT_JS) {
                Toast.makeText(activity, "Highlights hata diye gaye.", Toast.LENGTH_SHORT).show()
            }
        })

        // Section 2: Form Auto-Save Draft
        val sec2 = TextView(activity).apply {
            text = "2. FORM AUTO-SAVE DRAFT (LOCAL)"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, (8 * d).toInt(), 0, (6 * d).toInt())
        }
        root.addView(sec2)
        root.addView(makeBtn(activity, "Save Form Draft", "#0284C7") {
            runJsOrWarn(SAVE_DRAFT_JS) { res ->
                val count = res?.trim()?.toIntOrNull() ?: -1
                val msg = if (count >= 0) "Draft saved ($count fields)." else "Draft save nahi ho paya."
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(makeBtn(activity, "Restore Saved Draft", "#059669") {
            runJsOrWarn(RESTORE_DRAFT_JS) { res ->
                val count = res?.trim()?.toIntOrNull() ?: -1
                val msg = when {
                    count > 0 -> "Draft restored ($count fields)."
                    count == 0 -> "Is page ke liye koi saved draft nahi mila."
                    else -> "Draft restore nahi ho paya."
                }
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                if (count > 0) dialog.dismiss()
            }
        })
        root.addView(makeBtn(activity, "Clear Page Draft", "#334155", "#E2E8F0") {
            runJsOrWarn(CLEAR_DRAFT_JS) {
                Toast.makeText(activity, "Page draft clear ho gaya.", Toast.LENGTH_SHORT).show()
            }
        })

        // Section 3: Image / PDF Compressor
        val sec3 = TextView(activity).apply {
            text = "3. IMAGE / PDF COMPRESSOR"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FBBF24"))
            setPadding(0, (8 * d).toInt(), 0, (6 * d).toInt())
        }
        root.addView(sec3)

        val chipRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (8 * d).toInt()
            }
        }
        val presets = listOf(50, 100, 200, 500)
        var isCustomSelected = !presets.contains(currentTargetKb)
        val chipButtons = mutableListOf<Pair<Int, Button>>()
        val customInput = android.widget.EditText(activity).apply {
            hint = "Custom target KB (e.g. 1024)"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 13.5f
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(if (isCustomSelected) currentTargetKb.toString() else "1024")
            background = roundRect("#0F172A", 10f, activity, "#FBBF24")
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
            visibility = if (isCustomSelected) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (8 * d).toInt()
            }
        }
        fun refreshChips() {
            chipButtons.forEach { (kb, b) ->
                val active = if (kb == -1) isCustomSelected else (!isCustomSelected && kb == currentTargetKb)
                b.background = roundRect(if (active) "#D97706" else "#1E293B", 8f, activity, if (active) "#FBBF24" else "#475569")
                b.setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
            }
            customInput.visibility = if (isCustomSelected) View.VISIBLE else View.GONE
        }
        presets.forEach { kb ->
            val cb = Button(activity).apply {
                text = "${kb}K"
                isAllCaps = false
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2 * d).toInt(), 0, (2 * d).toInt(), 0)
                }
                setOnClickListener {
                    isCustomSelected = false
                    currentTargetKb = kb
                    refreshChips()
                }
            }
            chipButtons.add(kb to cb)
            chipRow.addView(cb)
        }
        val customChip = Button(activity).apply {
            text = "Custom"
            isAllCaps = false
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f).apply {
                setMargins((2 * d).toInt(), 0, (2 * d).toInt(), 0)
            }
            setOnClickListener {
                isCustomSelected = true
                refreshChips()
                customInput.requestFocus()
            }
        }
        chipButtons.add(-1 to customChip)
        chipRow.addView(customChip)
        refreshChips()
        root.addView(chipRow)
        root.addView(customInput)

        root.addView(makeBtn(activity, "Pick Image or PDF & Compress", "#B45309") {
            val resolvedKb = if (isCustomSelected) {
                val parsed = customInput.text.toString().trim().toIntOrNull()
                if (parsed == null || parsed < 10 || parsed > 50000) {
                    Toast.makeText(activity, "Valid KB enter karo (10 – 50000 KB)", Toast.LENGTH_SHORT).show()
                    return@makeBtn
                }
                parsed
            } else {
                currentTargetKb
            }
            currentTargetKb = resolvedKb
            dialog.dismiss()
            onPickFileForCompress(resolvedKb)
        })

        val closeBtn = makeBtn(activity, "Close", "#1E293B", "#94A3B8") {
            dialog.dismiss()
        }
        root.addView(closeBtn)

        val scroll = ScrollView(activity).apply { addView(root) }
        dialog.setView(scroll)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) ?: "file" else "file"
            } ?: "file"
        } catch (_: Exception) {
            "file"
        }
    }

    private fun queryFileSize(ctx: Context, uri: Uri): Long {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
            } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
        return String.format(Locale.US, "%.2f MB", kb / 1024.0)
    }

    private fun saveBytesToDownloads(ctx: Context, fileName: String, mimeType: String, bytes: ByteArray): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Shersha")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = ctx.contentResolver
                val outUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(outUri)?.use { it.write(bytes) } ?: return null
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(outUri, values, null, null)
                "Downloads/Shersha/$fileName"
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Shersha")
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, fileName)
                FileOutputStream(outFile).use { it.write(bytes) }
                outFile.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    fun compressSelectedUri(activity: Activity, uri: Uri, targetKb: Int) {
        val ctx = activity.applicationContext
        val mime = ctx.contentResolver.getType(uri) ?: ""
        val origName = queryDisplayName(ctx, uri)
        val origSize = queryFileSize(ctx, uri)
        val baseName = origName.substringBeforeLast(".").replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "shersha_doc" }

        Toast.makeText(activity, "Compressing to ~${targetKb} KB...", Toast.LENGTH_SHORT).show()

        thread(name = "ShershaCompressor") {
            try {
                val isPdf = mime.equals("application/pdf", ignoreCase = true) || origName.lowercase(Locale.US).endsWith(".pdf")
                val result: Pair<String, ByteArray> = if (isPdf) {
                    val outBytes = compressPdfBytes(ctx, uri, targetKb)
                    "${baseName}_${targetKb}kb.pdf" to outBytes
                } else {
                    val outBytes = compressImageBytes(ctx, uri, targetKb)
                    "${baseName}_${targetKb}kb.jpg" to outBytes
                }
                val outMime = if (isPdf) "application/pdf" else "image/jpeg"
                val savedPath = saveBytesToDownloads(ctx, result.first, outMime, result.second)

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (savedPath != null) {
                        val summary = if (origSize > 0L) {
                            "${formatSize(origSize)} -> ${formatSize(result.second.size.toLong())}"
                        } else {
                            formatSize(result.second.size.toLong())
                        }
                        AlertDialog.Builder(activity)
                            .setTitle("Compression Complete")
                            .setMessage("Size: $summary\nSaved to:\n$savedPath\n\nAb portal upload button se ye compressed file choose karo.")
                            .setPositiveButton("OK", null)
                            .show()
                    } else {
                        Toast.makeText(activity, "File save karne me error aaya.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(activity, "Compress failed: ${e.message ?: "Error"}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun compressImageBytes(ctx: Context, uri: Uri, targetKb: Int): ByteArray {
        val targetBytes = max(10, targetKb) * 1024
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

        var sample = 1
        val maxDim = if (targetKb >= 500) 3400 else 2400
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IllegalStateException("Image decode nahi ho payi.")

        val baos = ByteArrayOutputStream()
        var bestFit: ByteArray? = null
        var smallestAttempt = ByteArray(0)

        // Binary search JPEG quality at current resolution to hit as close as possible UNDER targetBytes (e.g. 1024KB -> ~1010KB)
        for (scaleStep in 0 until 8) {
            var lo = 20
            var hi = 98
            var stepBest: ByteArray? = null
            for (iter in 0 until 9) {
                val mid = (lo + hi) / 2
                baos.reset()
                bmp.compress(Bitmap.CompressFormat.JPEG, mid, baos)
                val cur = baos.toByteArray()
                if (smallestAttempt.isEmpty() || cur.size < smallestAttempt.size) {
                    smallestAttempt = cur
                }
                if (cur.size <= targetBytes) {
                    stepBest = cur
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            if (stepBest != null) {
                bestFit = stepBest
                break
            }
            val newW = max(180, (bmp.width * 0.85f).roundToInt())
            val newH = max(180, (bmp.height * 0.85f).roundToInt())
            val scaled = Bitmap.createScaledBitmap(bmp, newW, newH, true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        bmp.recycle()
        return bestFit ?: smallestAttempt
    }

    private fun compressPdfBytes(ctx: Context, uri: Uri, targetKb: Int): ByteArray {
        val pfd: ParcelFileDescriptor = ctx.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("PDF open nahi ho payi.")
        val renderer = PdfRenderer(pfd)
        val pageCount = max(1, renderer.pageCount)
        val perPageBudgetKb = max(18, (targetKb.toFloat() / pageCount.toFloat()).roundToInt())

        val doc = PdfDocument()
        try {
            val scaleFactor = when {
                perPageBudgetKb <= 45 -> 1.25f
                perPageBudgetKb <= 120 -> 1.75f
                perPageBudgetKb <= 300 -> 2.2f
                else -> 2.6f
            }
            val perPageTargetBytes = max(12 * 1024, (perPageBudgetKb * 1024 * 0.94f).roundToInt())

            for (i in 0 until renderer.pageCount) {
                val page = renderer.openPage(i)
                val maxW = if (perPageBudgetKb >= 300) 2000 else 1500
                val maxH = if (perPageBudgetKb >= 300) 2800 else 2150
                val w = min(maxW, max(400, (page.width * scaleFactor).roundToInt()))
                val h = min(maxH, max(500, (page.height * scaleFactor).roundToInt()))
                val rawBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(rawBmp)
                canvas.drawColor(Color.WHITE)
                page.render(rawBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()

                // Binary search JPEG quality per page to match target KB closely without losing sharpness
                val jpgStream = ByteArrayOutputStream()
                var lo = 28
                var hi = 95
                var bestPageJpg: ByteArray? = null
                var fallbackJpg = ByteArray(0)
                for (iter in 0 until 8) {
                    val mid = (lo + hi) / 2
                    jpgStream.reset()
                    rawBmp.compress(Bitmap.CompressFormat.JPEG, mid, jpgStream)
                    val cur = jpgStream.toByteArray()
                    if (fallbackJpg.isEmpty() || cur.size < fallbackJpg.size) fallbackJpg = cur
                    if (cur.size <= perPageTargetBytes) {
                        bestPageJpg = cur
                        lo = mid + 1
                    } else {
                        hi = mid - 1
                    }
                }
                rawBmp.recycle()
                val jpgBytes = bestPageJpg ?: fallbackJpg
                val compressedBmp = BitmapFactory.decodeByteArray(jpgBytes, 0, jpgBytes.size)

                val pageInfo = PdfDocument.PageInfo.Builder(w, h, i + 1).create()
                val pdfPage = doc.startPage(pageInfo)
                pdfPage.canvas.drawColor(Color.WHITE)
                pdfPage.canvas.drawBitmap(compressedBmp, 0f, 0f, null)
                doc.finishPage(pdfPage)
                compressedBmp.recycle()
            }

            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            return out.toByteArray()
        } finally {
            doc.close()
            renderer.close()
            pfd.close()
        }
    }
}

