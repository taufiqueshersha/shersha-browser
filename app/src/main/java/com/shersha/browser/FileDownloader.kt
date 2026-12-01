package com.shersha.browser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.MutableContextWrapper
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object FileDownloader {

    private const val DL_CHANNEL_ID = "shersha_downloads"
    private const val THREAD_COUNT = 8
    private const val CHUNK_BUFFER_BYTES = 2 * 1024 * 1024 // 2 MB per thread (8x = 16MB)
    private const val SINGLE_BUFFER_BYTES = 4 * 1024 * 1024 // 4 MB direct stream buffer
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
            referer = record.pageUrl,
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

        val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: ""
        prefs.upsertDownload(
            DownloadRecord(
                id = dlId,
                title = cleanName,
                url = url,
                mimeType = mimeType,
                uriString = "",
                status = "Connecting (8x Turbo)…",
                progress = 0,
                bytesDownloaded = 0L,
                totalBytes = 0L,
                isPaused = false,
                isDone = false,
                timestamp = System.currentTimeMillis(),
                pageUrl = referer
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

    private fun openConn(
        url: String,
        userAgent: String,
        referer: String,
        rangeHeader: String? = null
    ): HttpURLConnection {
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", userAgent)
            val isGoogleVideo = url.contains("googlevideo.com", ignoreCase = true)
            if (!isGoogleVideo) {
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                val cookie = CookieManager.getInstance().getCookie(url)
                if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
            }
            if (!rangeHeader.isNullOrBlank()) setRequestProperty("Range", rangeHeader)
        }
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
                var activeInitUrl = url
                var activeInitUa = userAgent
                var probeConn = openConn(
                    activeInitUrl, activeInitUa, referer,
                    if (resumeFromBytes > 0L) "bytes=$resumeFromBytes-" else "bytes=0-0"
                )
                var code = probeConn.responseCode
                if (code == 403 && referer.isNotBlank()) {
                    val ytId = VideoDetector.extractYouTubeId(referer)
                    if (ytId != null) {
                        try { probeConn.disconnect() } catch (_: Exception) {}
                        val itag = Regex("itag=([0-9]+)").find(url)?.groupValues?.getOrNull(1)
                        val wantExt = when {
                            initialName.endsWith(".webm", true) || mimeType.contains("webm") -> "webm"
                            initialName.endsWith(".m4a", true) || mimeType.contains("mp4a") -> "m4a"
                            else -> "mp4"
                        }
                        val refreshed = VideoDetector.fetchYouTubeStreams(ytId, null, resumeFromBytes)
                        val match = (if (itag != null) refreshed.firstOrNull { it.url.contains("itag=$itag") } else null)
                            ?: refreshed.firstOrNull { it.ext.equals(wantExt, true) }
                            ?: refreshed.firstOrNull()
                        if (match != null) {
                            activeInitUrl = match.url
                            activeInitUa = match.userAgent ?: activeInitUa
                            probeConn = openConn(
                                activeInitUrl, activeInitUa, referer,
                                if (resumeFromBytes > 0L) "bytes=$resumeFromBytes-" else "bytes=0-0"
                            )
                            code = probeConn.responseCode
                        }
                    }
                }
                if (code !in 200..299 && code != 206) {
                    throw Exception("HTTP $code")
                }

                val isPartialResume = (code == 206 && resumeFromBytes > 0L && existingUri.isNotBlank())
                val (cleanName, resolvedMime) = if (isPartialResume) {
                    initialName to mimeType
                } else {
                    resolveRealFilename(probeConn, initialName, mimeType)
                }

                val finalUrl = probeConn.url?.toString() ?: activeInitUrl
                val acceptRanges = probeConn.getHeaderField("Accept-Ranges")?.lowercase() ?: ""
                val contentRange = probeConn.getHeaderField("Content-Range") ?: ""
                val rangeTotal = Regex("/([0-9]+)").find(contentRange)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val contentLen = probeConn.contentLengthLong
                val totalBytes = when {
                    isPartialResume && contentLen > 0 -> resumeFromBytes + contentLen
                    rangeTotal > 0 -> rangeTotal
                    contentLen > 0 -> contentLen
                    else -> 0L
                }

                // Use 8-thread segmented parallel download for new files > 4MB when server supports Range (206 or Accept-Ranges)
                val supportsRange = (code == 206 || acceptRanges.contains("bytes"))
                val isGoogleVideo = finalUrl.contains("googlevideo.com", ignoreCase = true)
                val useMultiThread = (!isGoogleVideo && !isPartialResume && totalBytes > 4L * 1024L * 1024L && supportsRange)

                // Always close probe connection before starting actual download (probe used Range: bytes=0-0)
                if (!isPartialResume) {
                    try { probeConn.disconnect() } catch (_: Exception) {}
                }

                if (useMultiThread) {
                    val ok = runMultiThreadDownload(
                        context, prefs, nm, notifId, dlId, cleanName, finalUrl,
                        resolvedMime, userAgent, referer, totalBytes
                    )
                    if (ok) return@Thread
                }

                // For googlevideo.com (YouTube), download sequentially in 4MB Range chunks
                // because YouTube CDN returns HTTP 403 on full un-ranged GETs and drops 8 concurrent sockets.
                if (isGoogleVideo && totalBytes > 0L) {
                    if (isPartialResume) {
                        try { probeConn.disconnect() } catch (_: Exception) {}
                    }
                    val okChunked = runSequentialRangeDownload(
                        context, prefs, nm, notifId, dlId, cleanName, finalUrl, activeInitUrl,
                        resolvedMime, activeInitUa, referer, totalBytes,
                        existingUri = if (isPartialResume) existingUri else "",
                        startFrom = if (isPartialResume) resumeFromBytes else 0L
                    )
                    if (okChunked) return@Thread
                }

                // Open a fresh full-stream connection for single-stream download / fallback
                val streamConn = if (isPartialResume) {
                    probeConn
                } else {
                    openConn(finalUrl, userAgent, referer, null).also { sc ->
                        val scCode = sc.responseCode
                        if (scCode !in 200..299 && scCode != 206) {
                            throw Exception("HTTP $scCode")
                        }
                    }
                }

                // Fast 4MB-buffered single-stream direct-to-disk fallback / resume
                var savedUriString = if (isPartialResume) existingUri else ""
                var outStream: OutputStream? = null

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver = context.contentResolver
                    if (isPartialResume) {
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
                    outStream = FileOutputStream(outFile, isPartialResume)
                }

                val input = BufferedInputStream(streamConn.inputStream, SINGLE_BUFFER_BYTES)
                val bufferedOut = BufferedOutputStream(outStream, SINGLE_BUFFER_BYTES)
                val buffer = ByteArray(SINGLE_BUFFER_BYTES)
                var downloaded = if (isPartialResume) resumeFromBytes else 0L
                var lastUiTime = 0L
                var bytesSinceLast = 0L

                bufferedOut.use { out ->
                    while (true) {
                        if (pauseFlags[dlId] == true) {
                            out.flush()
                            savePaused(prefs, nm, notifId, dlId, cleanName, finalUrl, resolvedMime, savedUriString, downloaded, totalBytes)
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
                            updateProgressUi(context, prefs, nm, notifId, dlId, cleanName, finalUrl, resolvedMime, savedUriString, downloaded, totalBytes, speedMb, "4MB Stream")
                        }
                    }
                    out.flush()
                }

                finishMediaStore(context, prefs, nm, notifId, dlId, cleanName, finalUrl, resolvedMime, savedUriString, downloaded, totalBytes)
            } catch (e: Exception) {
                val prev = prefs.getDownloads().firstOrNull { it.id == dlId }
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId,
                        title = prev?.title ?: initialName,
                        url = url,
                        mimeType = prev?.mimeType ?: mimeType,
                        uriString = prev?.uriString ?: existingUri,
                        status = "Paused/Error (${e.message}) - Tap Resume",
                        progress = prev?.progress ?: 0,
                        bytesDownloaded = prev?.bytesDownloaded ?: resumeFromBytes,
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

    private fun runSequentialRangeDownload(
        context: Context,
        prefs: PrivacyPrefs,
        nm: NotificationManager,
        notifId: Int,
        dlId: String,
        cleanName: String,
        finalUrl: String,
        origUrl: String,
        mime: String,
        userAgent: String,
        referer: String,
        totalBytes: Long,
        existingUri: String,
        startFrom: Long
    ): Boolean {
        var savedUriString = existingUri
        var outStream: OutputStream? = null
        try {
            val isResume = (startFrom > 0L && existingUri.isNotBlank())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                if (isResume) {
                    outStream = resolver.openOutputStream(Uri.parse(savedUriString), "wa")
                } else {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: return false
                    savedUriString = uri.toString()
                    outStream = resolver.openOutputStream(uri)
                }
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, cleanName)
                savedUriString = Uri.fromFile(outFile).toString()
                outStream = FileOutputStream(outFile, isResume)
            }
            if (outStream == null) return false

            var chunkSize = 64L * 1024L * 1024L
            val buf = ByteArray(256 * 1024)
            var downloaded = startFrom
            var lastUiTime = 0L
            var bytesSinceLast = 0L
            var activeUrl = finalUrl
            var activeUa = userAgent
            var refreshCount = 0

            BufferedOutputStream(outStream, 1024 * 1024).use { out ->
                while (downloaded < totalBytes) {
                    if (pauseFlags[dlId] == true) {
                        out.flush()
                        savePaused(prefs, nm, notifId, dlId, cleanName, origUrl, mime, savedUriString, downloaded, totalBytes)
                        return true
                    }

                    val endByte = minOf(downloaded + chunkSize - 1L, totalBytes - 1L)
                    var c = openConn(activeUrl, activeUa, referer, "bytes=$downloaded-$endByte")
                    var code = c.responseCode
                    if (code !in 200..299 && code != 206) {
                        c.disconnect()
                        if (activeUrl != origUrl) {
                            activeUrl = origUrl
                            c = openConn(activeUrl, activeUa, referer, "bytes=$downloaded-$endByte")
                            code = c.responseCode
                        }
                        if (code == 403 && chunkSize > 16L * 1024L * 1024L) {
                            chunkSize = 16L * 1024L * 1024L
                            val smallerEnd = minOf(downloaded + chunkSize - 1L, totalBytes - 1L)
                            c = openConn(activeUrl, activeUa, referer, "bytes=$downloaded-$smallerEnd")
                            code = c.responseCode
                        }
                        if (code == 403 && refreshCount < 5) {
                            val ytId = VideoDetector.extractYouTubeId(referer)
                            if (ytId != null) {
                                refreshCount++
                                val itag = Regex("itag=([0-9]+)").find(origUrl)?.groupValues?.getOrNull(1)
                                val wantExt = when {
                                    cleanName.endsWith(".webm", true) -> "webm"
                                    cleanName.endsWith(".m4a", true) -> "m4a"
                                    else -> "mp4"
                                }
                                val refreshed = VideoDetector.fetchYouTubeStreams(ytId, null, downloaded)
                                val match = (if (itag != null) refreshed.firstOrNull { it.url.contains("itag=$itag") } else null)
                                    ?: refreshed.firstOrNull { it.ext.equals(wantExt, true) }
                                    ?: refreshed.firstOrNull()
                                if (match != null) {
                                    activeUrl = match.url
                                    activeUa = match.userAgent ?: activeUa
                                    val rEnd = minOf(downloaded + chunkSize - 1L, totalBytes - 1L)
                                    c = openConn(activeUrl, activeUa, referer, "bytes=$downloaded-$rEnd")
                                    code = c.responseCode
                                }
                            }
                        }
                        if (code !in 200..299 && code != 206) {
                            throw Exception("HTTP $code")
                        }
                    }

                    val inp = BufferedInputStream(c.inputStream, 256 * 1024)
                    while (true) {
                        if (pauseFlags[dlId] == true) {
                            out.flush()
                            c.disconnect()
                            savePaused(prefs, nm, notifId, dlId, cleanName, origUrl, mime, savedUriString, downloaded, totalBytes)
                            return true
                        }
                        val read = inp.read(buf)
                        if (read == -1) break
                        out.write(buf, 0, read)
                        downloaded += read
                        bytesSinceLast += read

                        val now = System.currentTimeMillis()
                        if (now - lastUiTime > 650) {
                            val sec = ((now - lastUiTime).coerceAtLeast(1)) / 1000.0
                            val spd = (bytesSinceLast / (1024.0 * 1024.0)) / sec
                            lastUiTime = now
                            bytesSinceLast = 0L
                            updateProgressUi(context, prefs, nm, notifId, dlId, cleanName, origUrl, mime, savedUriString, downloaded, totalBytes, spd, "Turbo Range")
                        }
                    }
                    c.disconnect()
                    out.flush()
                }
                out.flush()
            }

            finishMediaStore(context, prefs, nm, notifId, dlId, cleanName, origUrl, mime, savedUriString, downloaded, totalBytes)
            return true
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && savedUriString.isNotBlank() && startFrom == 0L) {
                try { context.contentResolver.delete(Uri.parse(savedUriString), null, null) } catch (_: Exception) {}
            }
            throw e
        }
    }

    private fun runMultiThreadDownload(
        context: Context,
        prefs: PrivacyPrefs,
        nm: NotificationManager,
        notifId: Int,
        dlId: String,
        cleanName: String,
        url: String,
        mime: String,
        userAgent: String,
        referer: String,
        totalBytes: Long
    ): Boolean {
        var pfd: ParcelFileDescriptor? = null
        var raf: RandomAccessFile? = null
        var savedUriString = ""
        val channel: FileChannel

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                savedUriString = uri.toString()
                pfd = context.contentResolver.openFileDescriptor(uri, "rw") ?: return false
                channel = FileOutputStream(pfd.fileDescriptor).channel
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, cleanName)
                savedUriString = Uri.fromFile(outFile).toString()
                raf = RandomAccessFile(outFile, "rw")
                raf.setLength(totalBytes)
                channel = raf.channel
            }

            val downloadedTotal = AtomicLong(0L)
            val failed = AtomicBoolean(false)
            val latch = CountDownLatch(THREAD_COUNT)
            val partSize = totalBytes / THREAD_COUNT

            // Progress monitor thread
            val monitorDone = AtomicBoolean(false)
            Thread {
                var lastBytes = 0L
                var lastTime = System.currentTimeMillis()
                while (!monitorDone.get()) {
                    try { Thread.sleep(900) } catch (_: Exception) {}
                    if (monitorDone.get()) break
                    val cur = downloadedTotal.get()
                    val now = System.currentTimeMillis()
                    val sec = ((now - lastTime).coerceAtLeast(1)) / 1000.0
                    val speedMb = ((cur - lastBytes) / (1024.0 * 1024.0)) / sec
                    lastBytes = cur
                    lastTime = now
                    updateProgressUi(context, prefs, nm, notifId, dlId, cleanName, url, mime, savedUriString, cur, totalBytes, speedMb, "8x Parallel")
                }
            }.start()

            for (i in 0 until THREAD_COUNT) {
                val start = i * partSize
                val end = if (i == THREAD_COUNT - 1) totalBytes - 1 else (start + partSize - 1)
                Thread {
                    try {
                        val c = openConn(url, userAgent, referer, "bytes=$start-$end")
                        if (c.responseCode !in 200..299 && c.responseCode != 206) {
                            failed.set(true)
                            return@Thread
                        }
                        val inp = BufferedInputStream(c.inputStream, CHUNK_BUFFER_BYTES)
                        val buf = ByteArray(CHUNK_BUFFER_BYTES)
                        var writePos = start
                        while (true) {
                            if (pauseFlags[dlId] == true || failed.get()) break
                            val read = inp.read(buf)
                            if (read == -1) break
                            val bb = ByteBuffer.wrap(buf, 0, read)
                            while (bb.hasRemaining()) {
                                writePos += channel.write(bb, writePos)
                            }
                            downloadedTotal.addAndGet(read.toLong())
                        }
                        c.disconnect()
                    } catch (_: Exception) {
                        failed.set(true)
                    } finally {
                        latch.countDown()
                    }
                }.start()
            }

            latch.await()
            monitorDone.set(true)
            channel.force(true)
            channel.close()
            pfd?.close()
            raf?.close()

            if (pauseFlags[dlId] == true) {
                savePaused(prefs, nm, notifId, dlId, cleanName, url, mime, savedUriString, downloadedTotal.get(), totalBytes)
                return true
            }

            if (failed.get()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && savedUriString.isNotBlank()) {
                    try { context.contentResolver.delete(Uri.parse(savedUriString), null, null) } catch (_: Exception) {}
                }
                return false
            }

            finishMediaStore(context, prefs, nm, notifId, dlId, cleanName, url, mime, savedUriString, totalBytes, totalBytes)
            return true
        } catch (_: Exception) {
            try { pfd?.close() } catch (_: Exception) {}
            try { raf?.close() } catch (_: Exception) {}
            return false
        }
    }

    private fun updateProgressUi(
        context: Context,
        prefs: PrivacyPrefs,
        nm: NotificationManager,
        notifId: Int,
        dlId: String,
        cleanName: String,
        url: String,
        mime: String,
        savedUriString: String,
        downloaded: Long,
        totalBytes: Long,
        speedMb: Double,
        modeTag: String
    ) {
        val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 99) else 0
        val dlMb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
        val totStr = if (totalBytes > 0) " / ${String.format("%.1f MB", totalBytes / (1024.0 * 1024.0))}" else ""
        val spdStr = String.format("%.1f MB/s", speedMb)
        val statusText = if (totalBytes > 0) "$pct% • $dlMb$totStr • $spdStr [$modeTag]" else "$dlMb • $spdStr [$modeTag]"

        val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: ""
        prefs.upsertDownload(
            DownloadRecord(
                id = dlId,
                title = cleanName,
                url = url,
                mimeType = mime,
                uriString = savedUriString,
                status = statusText,
                progress = pct,
                bytesDownloaded = downloaded,
                totalBytes = totalBytes,
                isPaused = false,
                isDone = false,
                timestamp = System.currentTimeMillis(),
                pageUrl = prevPageUrl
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

    private fun savePaused(
        prefs: PrivacyPrefs,
        nm: NotificationManager,
        notifId: Int,
        dlId: String,
        cleanName: String,
        url: String,
        mime: String,
        savedUriString: String,
        downloaded: Long,
        totalBytes: Long
    ) {
        val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt() else 0
        val mb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
        val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: ""
        prefs.upsertDownload(
            DownloadRecord(
                id = dlId,
                title = cleanName,
                url = url,
                mimeType = mime,
                uriString = savedUriString,
                status = "Paused ($pct% • $mb)",
                progress = pct,
                bytesDownloaded = downloaded,
                totalBytes = totalBytes,
                isPaused = true,
                isDone = false,
                timestamp = System.currentTimeMillis(),
                pageUrl = prevPageUrl
            )
        )
        nm.cancel(notifId)
    }

    private fun finishMediaStore(
        context: Context,
        prefs: PrivacyPrefs,
        nm: NotificationManager,
        notifId: Int,
        dlId: String,
        cleanName: String,
        url: String,
        mime: String,
        savedUriString: String,
        downloaded: Long,
        totalBytes: Long
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && savedUriString.isNotBlank()) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            context.contentResolver.update(Uri.parse(savedUriString), values, null, null)
        }

        val finalMb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
        val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: ""
        prefs.upsertDownload(
            DownloadRecord(
                id = dlId,
                title = cleanName,
                url = url,
                mimeType = mime,
                uriString = savedUriString,
                status = "Saved in Downloads ($finalMb)",
                progress = 100,
                bytesDownloaded = downloaded,
                totalBytes = totalBytes,
                isPaused = false,
                isDone = true,
                timestamp = System.currentTimeMillis(),
                pageUrl = prevPageUrl
            )
        )

        val doneNotif = NotificationCompat.Builder(context, DL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle("Download Complete")
            .setContentText("$cleanName ($finalMb)")
            .setAutoCancel(true)
            .build()
        nm.notify(notifId, doneNotif)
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
