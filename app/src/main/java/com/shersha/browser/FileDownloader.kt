package com.shersha.browser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

object FileDownloader {

    private const val DL_CHANNEL_ID = "shersha_downloads"
    private val pauseFlags = ConcurrentHashMap<String, Boolean>()

    fun pauseDownload(prefs: PrivacyPrefs, id: String) {
        pauseFlags[id] = true
        val rec = prefs.getDownloads().firstOrNull { it.id == id } ?: return
        val mb = String.format("%.1f MB", rec.bytesDownloaded / (1024.0 * 1024.0))
        prefs.upsertDownload(
            rec.copy(
                isPaused = true,
                status = "Paused (${rec.progress}% • $mb)"
            )
        )
    }

    fun resumeDownload(
        context: Context,
        prefs: PrivacyPrefs,
        record: DownloadRecord,
        userAgent: String
    ) {
        pauseFlags[record.id] = false
        runDownloadThread(
            context = context,
            prefs = prefs,
            dlId = record.id,
            initialName = record.title,
            url = record.url,
            mimeType = record.mimeType,
            userAgent = userAgent,
            referer = "",
            existingUri = record.uriString,
            resumeFromBytes = record.bytesDownloaded
        )
    }

    fun startDownload(
        context: Context,
        prefs: PrivacyPrefs,
        url: String,
        filename: String,
        mimeType: String,
        userAgent: String,
        referer: String = ""
    ) {
        val cleanName = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "Shersha_${System.currentTimeMillis()}" }
        val dlId = System.currentTimeMillis().toString()
        pauseFlags[dlId] = false

        prefs.upsertDownload(
            DownloadRecord(
                id = dlId,
                title = cleanName,
                url = url,
                mimeType = mimeType,
                uriString = "",
                status = "Connecting…",
                progress = 0,
                bytesDownloaded = 0L,
                totalBytes = 0L,
                isPaused = false,
                isDone = false,
                timestamp = System.currentTimeMillis()
            )
        )

        runDownloadThread(
            context = context,
            prefs = prefs,
            dlId = dlId,
            initialName = cleanName,
            url = url,
            mimeType = mimeType,
            userAgent = userAgent,
            referer = referer,
            existingUri = "",
            resumeFromBytes = 0L
        )
    }

    private fun resolveRealFilename(
        conn: HttpURLConnection,
        fallbackName: String,
        fallbackMime: String
    ): Pair<String, String> {
        var name = fallbackName
        val headerMime = conn.contentType?.substringBefore(";")?.trim()?.lowercase()
        val mime = if (!headerMime.isNullOrBlank() && headerMime != "application/octet-stream") {
            headerMime
        } else {
            fallbackMime
        }

        // 1. Check Content-Disposition header for original filename
        val disp = conn.getHeaderField("Content-Disposition") ?: ""
        if (disp.isNotBlank()) {
            val utf8Match = Regex("filename\\*=UTF-8''([^;\\r\\n]+)", RegexOption.IGNORE_CASE).find(disp)
            val stdMatch = Regex("filename=\"?([^\";\\r\\n]+)\"?", RegexOption.IGNORE_CASE).find(disp)
            val rawName = utf8Match?.groupValues?.getOrNull(1) ?: stdMatch?.groupValues?.getOrNull(1)
            if (!rawName.isNullOrBlank()) {
                name = try {
                    URLDecoder.decode(rawName.trim(), "UTF-8")
                } catch (_: Exception) {
                    rawName.trim()
                }
            }
        } else {
            // 2. Check final redirected URL path
            val finalPath = conn.url?.path ?: ""
            val seg = finalPath.substringAfterLast("/").substringBefore("?")
            if (seg.contains(".") && seg.length in 4..120) {
                name = try { URLDecoder.decode(seg, "UTF-8") } catch (_: Exception) { seg }
            }
        }

        name = name.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim()
        if (name.endsWith(".bin", ignoreCase = true) || !name.contains(".")) {
            val base = name.removeSuffix(".bin")
            val ext = when {
                mime.contains("matroska") -> "mkv"
                mime.contains("mp4") -> "mp4"
                mime.contains("webm") -> "webm"
                mime.contains("mpeg") || mime.contains("mp3") -> "mp3"
                mime.contains("mp4a") || mime.contains("m4a") -> "m4a"
                mime.contains("pdf") -> "pdf"
                mime.contains("zip") -> "zip"
                mime.contains("android.package-archive") -> "apk"
                else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "mp4"
            }
            name = "$base.$ext"
        }
        return name to mime
    }

    private fun runDownloadThread(
        context: Context,
        prefs: PrivacyPrefs,
        dlId: String,
        initialName: String,
        url: String,
        mimeType: String,
        userAgent: String,
        referer: String,
        existingUri: String,
        resumeFromBytes: Long
    ) {
        Thread {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureChannel(nm)
            val notifId = (dlId.takeLast(6).toIntOrNull() ?: 2001)

            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", userAgent)
                    if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                    val cookie = CookieManager.getInstance().getCookie(url)
                    if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
                    if (resumeFromBytes > 0L) {
                        setRequestProperty("Range", "bytes=$resumeFromBytes-")
                    }
                }

                val code = conn.responseCode
                if (code !in 200..299 && code != 206) {
                    throw Exception("HTTP $code")
                }

                val isPartial = (code == 206 && resumeFromBytes > 0L && existingUri.isNotBlank())
                val (cleanName, resolvedMime) = if (isPartial) {
                    initialName to mimeType
                } else {
                    resolveRealFilename(conn, initialName, mimeType)
                }

                val contentLen = conn.contentLengthLong
                val totalBytes = when {
                    isPartial && contentLen > 0 -> resumeFromBytes + contentLen
                    contentLen > 0 -> contentLen
                    else -> 0L
                }

                var savedUriString = if (isPartial) existingUri else ""
                var outStream: OutputStream? = null

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver = context.contentResolver
                    if (isPartial) {
                        outStream = resolver.openOutputStream(Uri.parse(savedUriString), "wa")
                    } else {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                            put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                            put(MediaStore.Downloads.IS_PENDING, 1)
                        }
                        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: throw Exception("Cannot create file in Downloads")
                        savedUriString = uri.toString()
                        outStream = resolver.openOutputStream(uri)
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (!dir.exists()) dir.mkdirs()
                    val outFile = File(dir, cleanName)
                    savedUriString = Uri.fromFile(outFile).toString()
                    outStream = FileOutputStream(outFile, isPartial)
                }

                // High-speed 256 KB buffered streams
                val input = BufferedInputStream(conn.inputStream, 256 * 1024)
                val bufferedOut = BufferedOutputStream(outStream, 256 * 1024)
                val buffer = ByteArray(256 * 1024)
                var downloaded = if (isPartial) resumeFromBytes else 0L
                var lastUiTime = 0L
                var bytesSinceLast = 0L

                bufferedOut.use { out ->
                    while (true) {
                        if (pauseFlags[dlId] == true) {
                            out.flush()
                            val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt() else 0
                            val mb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
                            prefs.upsertDownload(
                                DownloadRecord(
                                    id = dlId,
                                    title = cleanName,
                                    url = url,
                                    mimeType = resolvedMime,
                                    uriString = savedUriString,
                                    status = "Paused ($pct% • $mb)",
                                    progress = pct,
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    isPaused = true,
                                    isDone = false,
                                    timestamp = System.currentTimeMillis()
                                )
                            )
                            nm.cancel(notifId)
                            return@Thread
                        }

                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        bytesSinceLast += read

                        val now = System.currentTimeMillis()
                        if (now - lastUiTime >= 900) {
                            val elapsedSec = ((now - lastUiTime).coerceAtLeast(1)) / 1000.0
                            val speedMb = if (lastUiTime > 0) (bytesSinceLast / (1024.0 * 1024.0)) / elapsedSec else 0.0
                            lastUiTime = now
                            bytesSinceLast = 0L

                            val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 99) else 0
                            val dlMb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
                            val totStr = if (totalBytes > 0) " / ${String.format("%.1f MB", totalBytes / (1024.0 * 1024.0))}" else ""
                            val spdStr = String.format("%.1f MB/s", speedMb)
                            val statusText = if (totalBytes > 0) "$pct% • $dlMb$totStr ($spdStr)" else "$dlMb ($spdStr)"

                            prefs.upsertDownload(
                                DownloadRecord(
                                    id = dlId,
                                    title = cleanName,
                                    url = url,
                                    mimeType = resolvedMime,
                                    uriString = savedUriString,
                                    status = statusText,
                                    progress = pct,
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    isPaused = false,
                                    isDone = false,
                                    timestamp = System.currentTimeMillis()
                                )
                            )

                            val notif = NotificationCompat.Builder(context, DL_CHANNEL_ID)
                                .setSmallIcon(R.drawable.ic_download)
                                .setContentTitle(cleanName)
                                .setContentText(statusText)
                                .setProgress(100, pct, totalBytes <= 0)
                                .setOngoing(true)
                                .build()
                            nm.notify(notifId, notif)
                        }
                    }
                    out.flush()
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && savedUriString.isNotBlank()) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    context.contentResolver.update(Uri.parse(savedUriString), values, null, null)
                }

                val finalMb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId,
                        title = cleanName,
                        url = url,
                        mimeType = resolvedMime,
                        uriString = savedUriString,
                        status = "Saved in Downloads ($finalMb)",
                        progress = 100,
                        bytesDownloaded = downloaded,
                        totalBytes = totalBytes,
                        isPaused = false,
                        isDone = true,
                        timestamp = System.currentTimeMillis()
                    )
                )

                val doneNotif = NotificationCompat.Builder(context, DL_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_download)
                    .setContentTitle("Download Complete")
                    .setContentText("$cleanName ($finalMb)")
                    .setAutoCancel(true)
                    .build()
                nm.notify(notifId, doneNotif)
            } catch (e: Exception) {
                val prev = prefs.getDownloads().firstOrNull { it.id == dlId }
                val bytes = prev?.bytesDownloaded ?: resumeFromBytes
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId,
                        title = prev?.title ?: initialName,
                        url = url,
                        mimeType = prev?.mimeType ?: mimeType,
                        uriString = prev?.uriString ?: existingUri,
                        status = "Paused/Error (${e.message}) - Tap Resume",
                        progress = prev?.progress ?: 0,
                        bytesDownloaded = bytes,
                        totalBytes = prev?.totalBytes ?: 0L,
                        isPaused = true,
                        isDone = false,
                        timestamp = System.currentTimeMillis()
                    )
                )
                nm.cancel(notifId)
            }
        }.start()
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                DL_CHANNEL_ID,
                "Shersha Downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }
}
