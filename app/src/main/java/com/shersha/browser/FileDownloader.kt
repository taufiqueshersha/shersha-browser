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
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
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
            cleanName = record.title,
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
            .ifBlank { "Shersha_${System.currentTimeMillis()}.mp4" }
        val dlId = System.currentTimeMillis().toString()
        pauseFlags[dlId] = false

        prefs.upsertDownload(
            DownloadRecord(
                id = dlId,
                title = cleanName,
                url = url,
                mimeType = mimeType,
                uriString = "",
                status = "Starting…",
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
            cleanName = cleanName,
            url = url,
            mimeType = mimeType,
            userAgent = userAgent,
            referer = referer,
            existingUri = "",
            resumeFromBytes = 0L
        )
    }

    private fun runDownloadThread(
        context: Context,
        prefs: PrivacyPrefs,
        dlId: String,
        cleanName: String,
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
                            put(MediaStore.Downloads.MIME_TYPE, mimeType)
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

                val input = conn.inputStream
                val buffer = ByteArray(32 * 1024)
                var downloaded = if (isPartial) resumeFromBytes else 0L
                var lastUiTime = 0L
                var bytesSinceLast = 0L

                outStream?.use { out ->
                    while (true) {
                        if (pauseFlags[dlId] == true) {
                            val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt() else 0
                            val mb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
                            prefs.upsertDownload(
                                DownloadRecord(
                                    id = dlId,
                                    title = cleanName,
                                    url = url,
                                    mimeType = mimeType,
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
                                    mimeType = mimeType,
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
                        mimeType = mimeType,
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
                        title = cleanName,
                        url = url,
                        mimeType = mimeType,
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
