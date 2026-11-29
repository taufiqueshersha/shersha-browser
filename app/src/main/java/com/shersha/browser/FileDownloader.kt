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

object FileDownloader {

    private const val DL_CHANNEL_ID = "shersha_downloads"

    fun startDownload(
        context: Context,
        prefs: PrivacyPrefs,
        url: String,
        filename: String,
        mimeType: String,
        userAgent: String,
        referer: String = "",
        onUpdate: () -> Unit
    ) {
        val cleanName = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "Shersha_${System.currentTimeMillis()}.mp4" }
        val dlId = System.currentTimeMillis().toString()

        prefs.upsertDownload(
            DownloadRecord(
                id = dlId,
                title = cleanName,
                url = url,
                uriString = "",
                status = "Downloading (0%)",
                progress = 0,
                sizeText = "",
                timestamp = System.currentTimeMillis()
            )
        )
        onUpdate()

        Thread {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureChannel(nm)
            val notifId = (dlId.takeLast(6).toIntOrNull() ?: 2001)

            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", userAgent)
                    if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                    val cookie = CookieManager.getInstance().getCookie(url)
                    if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
                }

                val code = conn.responseCode
                if (code !in 200..299) {
                    throw Exception("HTTP $code")
                }

                val totalBytes = conn.contentLengthLong
                var savedUriString = ""
                var outStream: OutputStream? = null

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw Exception("Cannot create file in Downloads")
                    savedUriString = uri.toString()
                    outStream = resolver.openOutputStream(uri)
                } else {
                    @Suppress("DEPRECATION")
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (!dir.exists()) dir.mkdirs()
                    val outFile = File(dir, cleanName)
                    savedUriString = Uri.fromFile(outFile).toString()
                    outStream = FileOutputStream(outFile)
                }

                val input = conn.inputStream
                val buffer = ByteArray(16 * 1024)
                var downloaded = 0L
                var lastPct = -1

                outStream?.use { out ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read

                        val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt() else 0
                        if (pct != lastPct && (pct % 5 == 0 || totalBytes <= 0)) {
                            lastPct = pct
                            val mb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
                            prefs.upsertDownload(
                                DownloadRecord(
                                    id = dlId,
                                    title = cleanName,
                                    url = url,
                                    uriString = savedUriString,
                                    status = if (totalBytes > 0) "Downloading $pct% ($mb)" else "Downloading ($mb)",
                                    progress = pct,
                                    sizeText = mb,
                                    timestamp = System.currentTimeMillis()
                                )
                            )
                            val notif = NotificationCompat.Builder(context, DL_CHANNEL_ID)
                                .setSmallIcon(R.drawable.ic_download)
                                .setContentTitle(cleanName)
                                .setContentText(if (totalBytes > 0) "$pct% • $mb" else mb)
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
                        uriString = savedUriString,
                        status = "Saved in Downloads ($finalMb)",
                        progress = 100,
                        sizeText = finalMb,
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
                onUpdate()
            } catch (e: Exception) {
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId,
                        title = cleanName,
                        url = url,
                        uriString = "",
                        status = "Failed: ${e.message}",
                        progress = 0,
                        sizeText = "",
                        timestamp = System.currentTimeMillis()
                    )
                )
                nm.cancel(notifId)
                onUpdate()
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
