package com.shersha.browser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.MutableContextWrapper
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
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
    private const val THREAD_COUNT = 16
    private const val MAX_THREAD_COUNT = 32
    private const val MIN_MULTI_BYTES = 256L * 1024L // 256 KB+: parallel turbo for all files!
    private const val CHUNK_BUFFER_BYTES = 1024 * 1024 // 1 MB per part (zero OOM/GC lag on 1GB+ downloads)
    private const val SINGLE_BUFFER_BYTES = 8 * 1024 * 1024 // 8 MB direct stream buffer

    init {
        try {
            System.setProperty("http.keepAlive", "true")
            System.setProperty("http.maxConnections", "64")
        } catch (_: Throwable) {}
    }
    private val pauseFlags = ConcurrentHashMap<String, Boolean>()
    private val activeRunTokens = ConcurrentHashMap<String, Long>()
    private val tokenSeq = AtomicLong(0L)

    private fun startNewRun(dlId: String): Long {
        val token = tokenSeq.incrementAndGet()
        activeRunTokens[dlId] = token
        pauseFlags[dlId] = false
        return token
    }

    private fun isCancelled(dlId: String, runToken: Long): Boolean {
        return pauseFlags[dlId] == true || activeRunTokens[dlId] != runToken
    }

    private fun isSuperseded(dlId: String, runToken: Long): Boolean {
        val cur = activeRunTokens[dlId]
        return cur != null && cur != runToken
    }

    private fun clearRunToken(dlId: String, runToken: Long) {
        activeRunTokens.remove(dlId, runToken)
    }

    fun pauseDownload(prefs: PrivacyPrefs, id: String) {
        pauseFlags[id] = true
        activeRunTokens.remove(id)
        val rec = prefs.getDownloads().firstOrNull { it.id == id } ?: return
        val mb = String.format("%.1f MB", rec.bytesDownloaded / (1024.0 * 1024.0))
        val pausedStatus = if (rec.totalBytes > 0L) "Paused (${rec.progress}% • $mb)" else "Paused ($mb)"
        prefs.upsertDownload(
            rec.copy(
                isPaused = true,
                status = pausedStatus
            )
        )
    }

    private fun canResumeUri(context: Context, uriStr: String): Boolean {
        if (uriStr.isBlank()) return false
        return try {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "file") {
                val p = uri.path ?: return false
                java.io.File(p).let { it.exists() && it.canWrite() }
            } else {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun resumeDownload(
        context: Context,
        prefs: PrivacyPrefs,
        record: DownloadRecord,
        userAgent: String
    ) {
        if (activeRunTokens.containsKey(record.id) && pauseFlags[record.id] != true) {
            return
        }
        val runToken = startNewRun(record.id)
        prefs.upsertDownload(
            record.copy(
                isPaused = false,
                status = "Resuming…",
                timestamp = System.currentTimeMillis()
            )
        )
        runDownloadThread(
            context = context,
            prefs = prefs,
            dlId = record.id,
            initialName = record.title,
            url = record.url,
            mimeType = record.mimeType,
            userAgent = userAgent,
            referer = record.pageUrl,
            existingUri = if (canResumeUri(context, record.uriString)) record.uriString else "",
            resumeFromBytes = if (canResumeUri(context, record.uriString)) record.bytesDownloaded else 0L,
            audioUrl = record.audioUrl.ifBlank { null },
            runToken = runToken
        )
    }

    fun saveStreamDownload(
        context: Context,
        prefs: PrivacyPrefs,
        inputStream: java.io.InputStream,
        filename: String,
        mimeType: String,
        totalBytes: Long = -1L,
        pageUrl: String = ""
    ) {
        val cleanName = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "Shersha_${System.currentTimeMillis()}" }
        val dlId = System.currentTimeMillis().toString()
        val runToken = startNewRun(dlId)
        prefs.upsertDownload(
            DownloadRecord(
                id = dlId,
                title = cleanName,
                url = pageUrl,
                mimeType = mimeType,
                uriString = "",
                status = "Downloading (Ultra Stream)…",
                progress = 0,
                bytesDownloaded = 0L,
                totalBytes = if (totalBytes > 0) totalBytes else 0L,
                isPaused = false,
                isDone = false,
                timestamp = System.currentTimeMillis(),
                pageUrl = pageUrl,
                audioUrl = ""
            )
        )
        Thread {
            try {
                val resolver = context.contentResolver
                val destUri: Uri
                val outStream: OutputStream
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ShershaBrowser")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    destUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("MediaStore insert failed")
                    outStream = resolver.openOutputStream(destUri)
                        ?: throw IllegalStateException("OutputStream open failed")
                } else {
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "ShershaBrowser"
                    ).apply { mkdirs() }
                    val f = File(dir, cleanName)
                    destUri = Uri.fromFile(f)
                    outStream = FileOutputStream(f)
                }

                var downloaded = 0L
                val buf = ByteArray(256 * 1024)
                var lastUpdate = 0L
                outStream.use { os ->
                    inputStream.use { inp ->
                        while (true) {
                            if (isCancelled(dlId, runToken)) {
                                os.flush()
                                if (!isSuperseded(dlId, runToken)) {
                                    val mb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
                                    val pct = if (totalBytes > 0) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99) else 0
                                    prefs.upsertDownload(
                                        DownloadRecord(
                                            id = dlId,
                                            title = cleanName,
                                            url = pageUrl,
                                            mimeType = mimeType,
                                            uriString = destUri.toString(),
                                            status = if (totalBytes > 0) "Paused ($pct% • $mb)" else "Paused ($mb)",
                                            progress = pct,
                                            bytesDownloaded = downloaded,
                                            totalBytes = if (totalBytes > 0) totalBytes else 0L,
                                            isPaused = true,
                                            isDone = false,
                                            timestamp = System.currentTimeMillis(),
                                            pageUrl = pageUrl,
                                            audioUrl = ""
                                        )
                                    )
                                }
                                return@Thread
                            }
                            val r = inp.read(buf)
                            if (r == -1) break
                            os.write(buf, 0, r)
                            downloaded += r
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate > 300L && !isCancelled(dlId, runToken)) {
                                lastUpdate = now
                                val pct = if (totalBytes > 0) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99) else 0
                                val mb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
                                prefs.upsertDownload(
                                    DownloadRecord(
                                        id = dlId,
                                        title = cleanName,
                                        url = pageUrl,
                                        mimeType = mimeType,
                                        uriString = destUri.toString(),
                                        status = "Downloading ($mb)",
                                        progress = pct,
                                        bytesDownloaded = downloaded,
                                        totalBytes = if (totalBytes > 0) totalBytes else 0L,
                                        isPaused = false,
                                        isDone = false,
                                        timestamp = System.currentTimeMillis(),
                                        pageUrl = pageUrl,
                                        audioUrl = ""
                                    )
                                )
                            }
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val doneVals = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    resolver.update(destUri, doneVals, null, null)
                }
                val finalMb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId,
                        title = cleanName,
                        url = pageUrl,
                        mimeType = mimeType,
                        uriString = destUri.toString(),
                        status = "Completed • $finalMb",
                        progress = 100,
                        bytesDownloaded = downloaded,
                        totalBytes = downloaded,
                        isPaused = false,
                        isDone = true,
                        timestamp = System.currentTimeMillis(),
                        pageUrl = pageUrl,
                        audioUrl = ""
                    )
                )
            } catch (e: Exception) {
                try { inputStream.close() } catch (_: Exception) {}
                if (!isCancelled(dlId, runToken)) {
                    prefs.upsertDownload(
                        DownloadRecord(
                            id = dlId,
                            title = cleanName,
                            url = pageUrl,
                            mimeType = mimeType,
                            uriString = "",
                            status = "Failed: ${e.message?.take(40) ?: "Error"}",
                            progress = 0,
                            bytesDownloaded = 0L,
                            totalBytes = 0L,
                            isPaused = false,
                            isDone = false,
                            timestamp = System.currentTimeMillis(),
                            pageUrl = pageUrl,
                            audioUrl = ""
                        )
                    )
                }
            } finally {
                clearRunToken(dlId, runToken)
            }
        }.start()
    }

    fun startDownload(
        context: Context,
        prefs: PrivacyPrefs,
        url: String,
        filename: String,
        mimeType: String,
        userAgent: String,
        referer: String = "",
        audioUrl: String? = null
    ) {
        val cleanName = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "Shersha_${System.currentTimeMillis()}" }
        val activeSameUrl = prefs.getDownloads().firstOrNull {
            !it.isDone && !it.isPaused && it.url == url && activeRunTokens.containsKey(it.id)
        }
        if (activeSameUrl != null) return

        val dlId = System.currentTimeMillis().toString()
        val runToken = startNewRun(dlId)

        prefs.upsertDownload(
            DownloadRecord(
                id = dlId,
                title = cleanName,
                url = url,
                mimeType = mimeType,
                uriString = "",
                status = "Connecting (16x Ultra Turbo)…",
                progress = 0,
                bytesDownloaded = 0L,
                totalBytes = 0L,
                isPaused = false,
                isDone = false,
                timestamp = System.currentTimeMillis(),
                pageUrl = referer,
                audioUrl = audioUrl ?: ""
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
            resumeFromBytes = 0L,
            audioUrl = audioUrl,
            runToken = runToken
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
            connectTimeout = 10000
            readTimeout = 12000
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Connection", "keep-alive")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Cache-Control", "no-transform")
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
        resumeFromBytes: Long,
        audioUrl: String? = null,
        runToken: Long
    ) {
        Thread {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureChannel(nm)
            val notifId = (dlId.takeLast(6).toIntOrNull() ?: 2001)

            try {
                if (isCancelled(dlId, runToken)) return@Thread
                if (url.contains(".m3u8", ignoreCase = true) || url.contains("/hls_playlist", ignoreCase = true)) {
                    runHlsSegmentedDownload(
                        context, prefs, nm, notifId, dlId, initialName, url, audioUrl, mimeType, userAgent, referer, runToken
                    )
                    return@Thread
                }
                if (!audioUrl.isNullOrBlank()) {
                    runDashMuxedDownload(
                        context, prefs, nm, notifId, dlId, initialName, url, audioUrl, mimeType, userAgent, referer, runToken
                    )
                    return@Thread
                }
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

                val isPartialResume = (code == 206 && resumeFromBytes > 0L && existingUri.isNotBlank() && canResumeUri(context, existingUri))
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
                val hasSavedParts = hasSavedPartDir(context, dlId)
                val useMultiThread = (!isGoogleVideo && totalBytes >= MIN_MULTI_BYTES && supportsRange && (!isPartialResume || hasSavedParts))

                // Always close probe connection before starting actual download (probe used Range: bytes=0-0)
                if (!isPartialResume) {
                    try { probeConn.disconnect() } catch (_: Exception) {}
                }

                if (isCancelled(dlId, runToken)) return@Thread

                if (useMultiThread) {
                    val ok = runMultiThreadDownload(
                        context, prefs, nm, notifId, dlId, cleanName, finalUrl,
                        resolvedMime, userAgent, referer, totalBytes, runToken
                    )
                    if (ok || isCancelled(dlId, runToken)) return@Thread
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
                        startFrom = if (isPartialResume) resumeFromBytes else 0L,
                        runToken = runToken
                    )
                    if (okChunked || isCancelled(dlId, runToken)) return@Thread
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
                val buffer = ByteArray(256 * 1024)
                var downloaded = if (isPartialResume) resumeFromBytes else 0L
                var lastUiTime = 0L
                var bytesSinceLast = 0L

                bufferedOut.use { out ->
                    while (true) {
                        if (isCancelled(dlId, runToken)) {
                            out.flush()
                            try { streamConn.disconnect() } catch (_: Exception) {}
                            if (!isSuperseded(dlId, runToken)) {
                                savePaused(prefs, nm, notifId, dlId, cleanName, finalUrl, resolvedMime, savedUriString, downloaded, totalBytes, runToken)
                            }
                            return@Thread
                        }

                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        bytesSinceLast += read

                        val now = System.currentTimeMillis()
                        if (now - lastUiTime >= 750 && !isCancelled(dlId, runToken)) {
                            val elapsedSec = ((now - lastUiTime).coerceAtLeast(1)) / 1000.0
                            val speedMb = if (lastUiTime > 0) (bytesSinceLast / (1024.0 * 1024.0)) / elapsedSec else 0.0
                            lastUiTime = now
                            bytesSinceLast = 0L
                            updateProgressUi(context, prefs, nm, notifId, dlId, cleanName, finalUrl, resolvedMime, savedUriString, downloaded, totalBytes, speedMb, "4MB Stream", runToken)
                        }
                    }
                    out.flush()
                }

                if (!isCancelled(dlId, runToken)) {
                    finishMediaStore(context, prefs, nm, notifId, dlId, cleanName, finalUrl, resolvedMime, savedUriString, downloaded, totalBytes, runToken)
                }
            } catch (e: Exception) {
                if (!isCancelled(dlId, runToken)) {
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
                            timestamp = System.currentTimeMillis(),
                            pageUrl = prev?.pageUrl ?: referer,
                            audioUrl = prev?.audioUrl ?: (audioUrl ?: "")
                        )
                    )
                    nm.cancel(notifId)
                }
            } finally {
                clearRunToken(dlId, runToken)
            }
        }.start()
    }

    private data class HlsPlaylistResult(
        val initUrl: String?,
        val segs: List<String>,
        val autoAudioUrl: String? = null
    )

    private fun fetchPlaylistSegments(
        playlistUrl: String,
        ua: String,
        referer: String = "",
        depth: Int = 0
    ): HlsPlaylistResult {
        val conn = openConn(playlistUrl, ua, referer, null)
        if (conn.responseCode !in 200..299) {
            conn.disconnect()
            throw Exception("HTTP ${conn.responseCode}")
        }
        val body = conn.inputStream.bufferedReader().readText()
        conn.disconnect()

        if (Regex("(SAMPLE-AES|cbcs|widevine|fairplay|playready|streamingkeydelivery)", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
            throw Exception("DRM protected stream cannot be downloaded")
        }

        // If this is a master playlist, pick best quality variant + matching audio track
        if (depth < 2 && body.contains("#EXT-X-STREAM-INF")) {
            val variants = VideoDetector.parseHlsVariants(playlistUrl, ua, referer)
            val best = variants.firstOrNull()
            if (best != null && best.url != playlistUrl) {
                val sub = fetchPlaylistSegments(best.url, ua, referer, depth + 1)
                return sub.copy(autoAudioUrl = sub.autoAudioUrl ?: best.audioUrl)
            }
        }

        val baseObj = URL(playlistUrl)
        var initUrl: String? = null
        val segs = mutableListOf<String>()
        for (rawLine in body.lineSequence()) {
            val t = rawLine.trim()
            if (t.startsWith("#EXT-X-MAP")) {
                val u = Regex("URI=\"([^\"]+)\"").find(t)?.groupValues?.getOrNull(1)
                if (!u.isNullOrBlank()) {
                    initUrl = try { URL(baseObj, u).toString() } catch (_: Exception) { u }
                }
            } else if (t.isNotEmpty() && !t.startsWith("#")) {
                val abs = try { URL(baseObj, t).toString() } catch (_: Exception) { t }
                segs.add(abs)
            }
        }
        return HlsPlaylistResult(initUrl, segs, null)
    }

    private fun downloadSegmentsToFile(
        segsDir: File,
        prefix: String,
        initUrl: String?,
        segs: List<String>,
        outFile: File,
        ua: String,
        referer: String,
        dlId: String,
        runToken: Long,
        onPartProgress: (Int, Int, Long, Double) -> Unit
    ): Boolean {
        val total = segs.size
        var totalBytesWritten = 0L
        val buf = ByteArray(128 * 1024)
        var lastUi = 0L
        var bytesSince = 0L

        if (initUrl != null) {
            val initPart = File(segsDir, "seg_${prefix}_init.part")
            val initTmp = File(segsDir, "seg_${prefix}_init.tmp")
            if (!initPart.exists() || initPart.length() == 0L) {
                if (initTmp.exists()) initTmp.delete()
                val c = openConn(initUrl, ua, referer, null)
                if (c.responseCode in 200..299) {
                    FileOutputStream(initTmp).use { fos ->
                        c.inputStream.copyTo(fos)
                    }
                    initTmp.renameTo(initPart)
                }
                c.disconnect()
            }
        }

        for (i in segs.indices) {
            if (isCancelled(dlId, runToken)) return false
            val partFile = File(segsDir, "seg_${prefix}_${i}.part")
            val tmpFile = File(segsDir, "seg_${prefix}_${i}.tmp")
            if (!partFile.exists() || partFile.length() == 0L) {
                var completed = false
                var lastErr: Exception? = null
                for (attempt in 1..3) {
                    if (isCancelled(dlId, runToken)) return false
                    if (tmpFile.exists()) tmpFile.delete()
                    var segBytes = 0L
                    try {
                        val c = openConn(segs[i], ua, referer, null)
                        val code = c.responseCode
                        if (code !in 200..299) {
                            c.disconnect()
                            throw Exception("Part ${i + 1} HTTP $code")
                        }
                        FileOutputStream(tmpFile).use { fos ->
                            val inp = BufferedInputStream(c.inputStream, 128 * 1024)
                            while (true) {
                                if (isCancelled(dlId, runToken)) {
                                    c.disconnect()
                                    if (tmpFile.exists()) tmpFile.delete()
                                    return false
                                }
                                val r = inp.read(buf)
                                if (r == -1) {
                                    completed = true
                                    break
                                }
                                fos.write(buf, 0, r)
                                segBytes += r
                            }
                            fos.flush()
                        }
                        c.disconnect()
                        if (completed && tmpFile.length() > 0L) {
                            bytesSince += segBytes
                            totalBytesWritten += segBytes
                            tmpFile.renameTo(partFile)
                            break
                        } else {
                            completed = false
                            if (tmpFile.exists()) tmpFile.delete()
                        }
                    } catch (e: Exception) {
                        lastErr = e
                        if (tmpFile.exists()) tmpFile.delete()
                        if (attempt < 3) try { Thread.sleep(250L * attempt) } catch (_: Exception) {}
                    }
                }
                if (!completed) {
                    throw (lastErr ?: Exception("Part ${i + 1} failed"))
                }
            } else {
                totalBytesWritten += partFile.length()
            }

            val now = System.currentTimeMillis()
            if (now - lastUi > 600 || i == total - 1) {
                val sec = ((now - lastUi).coerceAtLeast(1)) / 1000.0
                val spd = (bytesSince / (1024.0 * 1024.0)) / sec
                lastUi = now
                bytesSince = 0L
                onPartProgress(i + 1, total, totalBytesWritten, spd)
            }
        }

        BufferedOutputStream(FileOutputStream(outFile), 1024 * 1024).use { out ->
            val initPart = File(segsDir, "seg_${prefix}_init.part")
            if (initPart.exists() && initPart.length() > 0L) {
                initPart.inputStream().use { it.copyTo(out) }
            }
            for (i in segs.indices) {
                val partFile = File(segsDir, "seg_${prefix}_${i}.part")
                if (partFile.exists()) {
                    partFile.inputStream().use { it.copyTo(out) }
                }
            }
            out.flush()
        }
        return true
    }

    private fun copyTrackMonotonic(ext: MediaExtractor, trackIdx: Int, muxer: MediaMuxer, defaultStepUs: Long) {
        val buf = ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()
        var basePts = -1L
        var ptsOffset = 0L
        var prevRawPts = -1L
        var lastWrittenPts = -1L

        while (true) {
            val size = ext.readSampleData(buf, 0)
            if (size < 0) break
            val rawPts = ext.sampleTime
            if (rawPts >= 0L) {
                if (basePts < 0L) {
                    basePts = rawPts
                }
                val normalizedPts = rawPts - basePts
                // Detect PTS reset (e.g. segment reset to 0) vs continuous PTS
                if (prevRawPts >= 0L && (rawPts < prevRawPts || (normalizedPts + ptsOffset) <= lastWrittenPts)) {
                    ptsOffset = (lastWrittenPts + defaultStepUs) - normalizedPts
                }
                val safePts = (normalizedPts + ptsOffset).coerceAtLeast(lastWrittenPts + 1L)
                info.offset = 0
                info.size = size
                info.presentationTimeUs = safePts
                info.flags = ext.sampleFlags
                muxer.writeSampleData(trackIdx, buf, info)
                prevRawPts = rawPts
                lastWrittenPts = safePts
            }
            ext.advance()
        }
    }

    private fun isSupportedMp4VideoMime(mime: String): Boolean {
        return mime == "video/avc" || mime == "video/hevc" || mime == "video/mp4v-es"
    }

    private fun isSupportedMp4AudioMime(mime: String): Boolean {
        return mime == "audio/mp4a-latm"
    }

    private fun isMpegTsFile(file: File): Boolean {
        return try {
            if (!file.exists() || file.length() < 377L) return false
            file.inputStream().use { inp ->
                val head = ByteArray(377)
                val n = inp.read(head)
                n >= 377 && head[0] == 0x47.toByte() && head[188] == 0x47.toByte() && head[376] == 0x47.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    private class PtsNormalizer(private val defaultStepUs: Long) {
        var basePts = -1L
        var ptsOffset = 0L
        var prevRawPts = -1L
        var lastWrittenPts = -1L

        fun next(rawPts: Long, sharedBase: Long = -1L): Long {
            if (rawPts < 0L) {
                val safe = (lastWrittenPts + defaultStepUs).coerceAtLeast(0L)
                lastWrittenPts = safe
                return safe
            }
            if (basePts < 0L) {
                basePts = if (sharedBase >= 0L) sharedBase else rawPts
            }
            val normalized = rawPts - basePts
            if (prevRawPts >= 0L && (rawPts < prevRawPts || (normalized + ptsOffset) <= lastWrittenPts)) {
                ptsOffset = (lastWrittenPts + defaultStepUs) - normalized
            }
            val safe = (normalized + ptsOffset).coerceAtLeast(lastWrittenPts + 1L)
            prevRawPts = rawPts
            lastWrittenPts = safe
            return safe
        }
    }

    private fun muxVideoAndAudioToFd(
        videoFile: File,
        audioFile: File?,
        outFd: java.io.FileDescriptor?,
        outFileFallback: File?
    ): Boolean {
        var muxer: MediaMuxer? = null
        var vExt: MediaExtractor? = null
        var aExt: MediaExtractor? = null
        var muxStarted = false
        var wroteVideoSamples = 0
        return try {
            muxer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && outFd != null) {
                MediaMuxer(outFd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            } else {
                MediaMuxer(outFileFallback!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            }

            vExt = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
            var vTrackIn = -1
            var vTrack = -1
            var aTrackInSame = -1
            var aTrackInV = -1
            for (i in 0 until vExt.trackCount) {
                val fmt = vExt.getTrackFormat(i)
                val mimeStr = fmt.getString(MediaFormat.KEY_MIME)?.lowercase() ?: ""
                if (vTrack < 0 && isSupportedMp4VideoMime(mimeStr)) {
                    vExt.selectTrack(i)
                    vTrackIn = i
                    vTrack = muxer.addTrack(fmt)
                } else if (audioFile == null && aTrackInV < 0 && isSupportedMp4AudioMime(mimeStr)) {
                    vExt.selectTrack(i)
                    aTrackInSame = i
                    aTrackInV = muxer.addTrack(fmt)
                }
            }

            var aTrack = -1
            if (audioFile != null && audioFile.exists() && audioFile.length() > 0L) {
                aExt = MediaExtractor().apply { setDataSource(audioFile.absolutePath) }
                for (i in 0 until aExt.trackCount) {
                    val fmt = aExt.getTrackFormat(i)
                    val mimeStr = fmt.getString(MediaFormat.KEY_MIME)?.lowercase() ?: ""
                    if (isSupportedMp4AudioMime(mimeStr)) {
                        aExt.selectTrack(i)
                        aTrack = muxer.addTrack(fmt)
                        break
                    }
                }
            }

            if (vTrack < 0) return false

            muxer.start()
            muxStarted = true

            val buf = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            val vPts = PtsNormalizer(33333L)
            val aPts = PtsNormalizer(21333L)

            if (audioFile == null && aTrackInV >= 0) {
                // Single container (e.g. HLS MPEG-TS with video + audio): share common base PTS to keep A/V locked in sync
                var commonBase = -1L
                while (true) {
                    val trackIdx = vExt.sampleTrackIndex
                    if (trackIdx < 0) break
                    val size = vExt.readSampleData(buf, 0)
                    if (size < 0) break
                    val rawPts = vExt.sampleTime
                    if (commonBase < 0L && rawPts >= 0L) {
                        commonBase = rawPts
                    }
                    val isVideo = (trackIdx == vTrackIn)
                    val outTrack = if (isVideo) vTrack else aTrackInV
                    val safePts = if (isVideo) vPts.next(rawPts, commonBase) else aPts.next(rawPts, commonBase)
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = safePts
                    info.flags = vExt.sampleFlags
                    muxer.writeSampleData(outTrack, buf, info)
                    if (isVideo) wroteVideoSamples++
                    vExt.advance()
                }
            } else if (aExt != null && aTrack >= 0) {
                // Separate video + audio streams (HLS/DASH): interleave samples chronologically for smooth playback
                var vDone = false
                var aDone = false
                while (!vDone || !aDone) {
                    val vTime = if (!vDone && vExt.sampleTrackIndex >= 0) vExt.sampleTime else Long.MAX_VALUE
                    val aTime = if (!aDone && aExt.sampleTrackIndex >= 0) aExt.sampleTime else Long.MAX_VALUE
                    if (vTime == Long.MAX_VALUE && aTime == Long.MAX_VALUE) break
                    if (vTime <= aTime) {
                        val size = vExt.readSampleData(buf, 0)
                        if (size < 0) {
                            vDone = true
                        } else {
                            info.offset = 0
                            info.size = size
                            info.presentationTimeUs = vPts.next(vTime)
                            info.flags = vExt.sampleFlags
                            muxer.writeSampleData(vTrack, buf, info)
                            wroteVideoSamples++
                            if (!vExt.advance()) vDone = true
                        }
                    } else {
                        val size = aExt.readSampleData(buf, 0)
                        if (size < 0) {
                            aDone = true
                        } else {
                            info.offset = 0
                            info.size = size
                            info.presentationTimeUs = aPts.next(aTime)
                            info.flags = aExt.sampleFlags
                            muxer.writeSampleData(aTrack, buf, info)
                            if (!aExt.advance()) aDone = true
                        }
                    }
                }
            } else {
                while (true) {
                    val size = vExt.readSampleData(buf, 0)
                    if (size < 0) break
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = vPts.next(vExt.sampleTime)
                    info.flags = vExt.sampleFlags
                    muxer.writeSampleData(vTrack, buf, info)
                    wroteVideoSamples++
                    if (!vExt.advance()) break
                }
            }
            wroteVideoSamples > 0
        } catch (_: Exception) {
            false
        } finally {
            if (muxStarted) {
                try { muxer?.stop() } catch (_: Exception) {}
            }
            try { muxer?.release() } catch (_: Exception) {}
            try { vExt?.release() } catch (_: Exception) {}
            try { aExt?.release() } catch (_: Exception) {}
        }
    }

    private fun saveMuxedOrCopyToDownloads(
        context: Context,
        cleanName: String,
        mime: String,
        videoFile: File,
        audioFile: File?
    ): Triple<String, Long, String> {
        val baseTitle = cleanName.substringBeforeLast(".")
        val mp4Name = "$baseTitle.mp4"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, mp4Name)
                put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("Cannot create file in Downloads")
            val uriStr = uri.toString()
            var muxOk = false
            try {
                resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    muxOk = muxVideoAndAudioToFd(videoFile, audioFile, pfd.fileDescriptor, null)
                }
                if (!muxOk) {
                    // If raw MPEG-TS could not be remuxed into MP4, save as honest .ts instead of broken fake .mp4
                    if (isMpegTsFile(videoFile)) {
                        try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                        val tsName = "$baseTitle.ts"
                        val tsVals = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, tsName)
                            put(MediaStore.Downloads.MIME_TYPE, "video/mp2t")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                            put(MediaStore.Downloads.IS_PENDING, 1)
                        }
                        val tsUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, tsVals)
                            ?: throw Exception("Cannot create TS file in Downloads")
                        resolver.openOutputStream(tsUri, "wt")?.use { os ->
                            videoFile.inputStream().use { it.copyTo(os) }
                        }
                        val tsSize = resolver.openAssetFileDescriptor(tsUri, "r")?.use { it.length }?.takeIf { it > 0L }
                            ?: videoFile.length()
                        return Triple(tsUri.toString(), tsSize, tsName)
                    }
                    resolver.openOutputStream(uri, "wt")?.use { os ->
                        videoFile.inputStream().use { it.copyTo(os) }
                    }
                }
                val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }?.takeIf { it > 0L }
                    ?: videoFile.length()
                return Triple(uriStr, size, mp4Name)
            } catch (e: Exception) {
                try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, mp4Name)
            val muxOk = muxVideoAndAudioToFd(videoFile, audioFile, null, outFile)
            if (!muxOk || !outFile.exists() || outFile.length() == 0L) {
                if (isMpegTsFile(videoFile)) {
                    val tsName = "$baseTitle.ts"
                    val tsFile = File(dir, tsName)
                    videoFile.copyTo(tsFile, overwrite = true)
                    return Triple(Uri.fromFile(tsFile).toString(), tsFile.length(), tsName)
                }
                videoFile.copyTo(outFile, overwrite = true)
            }
            return Triple(Uri.fromFile(outFile).toString(), outFile.length(), mp4Name)
        }
    }

    fun remuxExistingDownload(
        context: Context,
        prefs: PrivacyPrefs,
        record: DownloadRecord,
        onDone: ((Boolean, String) -> Unit)? = null
    ) {
        if (record.uriString.isBlank()) {
            onDone?.invoke(false, "File path not found")
            return
        }
        val runToken = startNewRun(record.id)
        prefs.upsertDownload(record.copy(status = "Remuxing Audio+Video (MP4)…", isPaused = false))
        Thread {
            val tmpIn = File(context.cacheDir, "remux_in_${record.id}.bin")
            try {
                val srcUri = Uri.parse(record.uriString)
                context.contentResolver.openInputStream(srcUri)?.use { inp ->
                    FileOutputStream(tmpIn).use { fos -> inp.copyTo(fos) }
                } ?: throw Exception("Cannot read downloaded file")

                if (isCancelled(record.id, runToken)) return@Thread
                val fixedBase = record.title.substringBeforeLast(".").removeSuffix("_fixed") + "_fixed.mp4"
                val (savedUri, finalSize, savedName) = saveMuxedOrCopyToDownloads(
                    context, fixedBase, "video/mp4", tmpIn, null
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && savedUri.isNotBlank()) {
                    val vals = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    context.contentResolver.update(Uri.parse(savedUri), vals, null, null)
                }
                val mb = String.format("%.1f MB", finalSize / (1024.0 * 1024.0))
                val label = if (savedName.endsWith(".ts", true)) "Saved TS ($mb) • Play in Shersha Player" else "Remuxed • Smooth MP4 ($mb)"
                prefs.upsertDownload(
                    record.copy(
                        title = savedName,
                        mimeType = if (savedName.endsWith(".ts", true)) "video/mp2t" else "video/mp4",
                        uriString = savedUri,
                        status = label,
                        progress = 100,
                        bytesDownloaded = finalSize,
                        totalBytes = finalSize,
                        isPaused = false,
                        isDone = true,
                        timestamp = System.currentTimeMillis()
                    )
                )
                onDone?.invoke(true, label)
            } catch (e: Exception) {
                prefs.upsertDownload(
                    record.copy(
                        status = "Remux failed: ${e.message?.take(36) ?: "Error"}",
                        isDone = true
                    )
                )
                onDone?.invoke(false, e.message ?: "Remux failed")
            } finally {
                try { if (tmpIn.exists()) tmpIn.delete() } catch (_: Exception) {}
                clearRunToken(record.id, runToken)
            }
        }.start()
    }

    private fun downloadUrlToLocalFile(
        fileUrl: String,
        destFile: File,
        ua: String,
        dlId: String,
        referer: String,
        isAudioTrack: Boolean,
        runToken: Long,
        onProgress: (Long, Long, Double) -> Unit
    ): Boolean {
        var activeUrl = fileUrl
        var activeUa = ua
        var downloaded = if (destFile.exists()) destFile.length() else 0L

        var probe = openConn(activeUrl, activeUa, "", "bytes=$downloaded-$downloaded")
        var pCode = probe.responseCode
        if (pCode == 403 && referer.isNotBlank()) {
            val ytId = VideoDetector.extractYouTubeId(referer)
            if (ytId != null) {
                probe.disconnect()
                val itag = Regex("itag=([0-9]+)").find(fileUrl)?.groupValues?.getOrNull(1)
                val refreshed = VideoDetector.fetchYouTubeStreams(ytId, null, downloaded)
                val match = if (isAudioTrack) {
                    refreshed.firstOrNull { it.ext == "m4a" }
                        ?: refreshed.firstOrNull { !it.audioUrl.isNullOrBlank() }?.let { it.audioUrl?.let { aUrl -> DetectedVideo(aUrl, "Audio", "m4a", it.userAgent) } }
                } else {
                    (if (itag != null) refreshed.firstOrNull { it.url.contains("itag=$itag") } else null)
                        ?: refreshed.firstOrNull { it.ext == "mp4" && !it.quality.contains("Video+Audio") }
                        ?: refreshed.firstOrNull()
                }
                if (match != null) {
                    activeUrl = match.url
                    activeUa = match.userAgent ?: activeUa
                    probe = openConn(activeUrl, activeUa, "", "bytes=$downloaded-$downloaded")
                    pCode = probe.responseCode
                }
            }
        }
        if (pCode !in 200..299 && pCode != 206) {
            probe.disconnect()
            throw Exception("HTTP $pCode")
        }
        val contentRange = probe.getHeaderField("Content-Range") ?: ""
        val total = Regex("/([0-9]+)").find(contentRange)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?: (downloaded + probe.contentLengthLong.coerceAtLeast(0L))
        activeUrl = probe.url?.toString() ?: activeUrl
        probe.disconnect()

        if (total > 0L && downloaded >= total) return true

        var lastUi = 0L
        var bytesSince = 0L
        var chunkSize = 32L * 1024L * 1024L
        val buf = ByteArray(256 * 1024)
        var refreshCount = 0
        val triedClients = mutableSetOf<String>().apply {
            if (activeUa.contains("PlayStation")) add("85")
            else if (activeUa.contains("Oculus")) add("28")
            else if (activeUa.contains("iPhone")) add("5")
        }
        val isYtStream = activeUrl.contains("googlevideo.com", ignoreCase = true)

        fun openStreamPart(baseU: String, uaStr: String, startB: Long, endB: Long): HttpURLConnection {
            val cleanU = if (isYtStream) baseU.replace(Regex("&range=[^&]+"), "") else baseU
            return openConn(cleanU, uaStr, "", "bytes=$startB-$endB")
        }

        BufferedOutputStream(FileOutputStream(destFile, downloaded > 0L), 1024 * 1024).use { out ->
            if (total > 0L) {
                while (downloaded < total) {
                    if (isCancelled(dlId, runToken)) { out.flush(); return false }
                    var endByte = minOf(downloaded + chunkSize - 1L, total - 1L)
                    var c = openStreamPart(activeUrl, activeUa, downloaded, endByte)
                    var code = c.responseCode
                    while (code == 403 && refreshCount < 8 && referer.isNotBlank()) {
                        c.disconnect()
                        val ytId = VideoDetector.extractYouTubeId(referer) ?: break
                        refreshCount++
                        if (chunkSize > 8L * 1024L * 1024L) chunkSize = 8L * 1024L * 1024L
                        endByte = minOf(downloaded + chunkSize - 1L, total - 1L)
                        try { Thread.sleep(500) } catch (_: Exception) {}
                        val itag = Regex("itag=([0-9]+)").find(fileUrl)?.groupValues?.getOrNull(1)
                        val refreshed = VideoDetector.fetchYouTubeStreams(ytId, null, downloaded, triedClients, true)
                            .ifEmpty {
                                triedClients.clear()
                                VideoDetector.fetchYouTubeStreams(ytId, null, downloaded, emptySet(), true)
                            }
                        val match = if (isAudioTrack) {
                            refreshed.firstOrNull { it.ext == "m4a" }
                                ?: refreshed.firstOrNull { !it.audioUrl.isNullOrBlank() }?.let { it.audioUrl?.let { aUrl -> DetectedVideo(aUrl, "Audio", "m4a", it.userAgent) } }
                        } else {
                            (if (itag != null) refreshed.firstOrNull { it.url.contains("itag=$itag") } else null)
                                ?: refreshed.firstOrNull { it.ext == "mp4" && !it.quality.contains("Video+Audio") }
                                ?: refreshed.firstOrNull()
                        }
                        if (match != null) {
                            activeUrl = match.url
                            activeUa = match.userAgent ?: activeUa
                            if (activeUa.contains("PlayStation")) triedClients.add("85")
                            else if (activeUa.contains("Oculus")) triedClients.add("28")
                            else if (activeUa.contains("iPhone")) triedClients.add("5")
                            else triedClients.add("3")
                            c = openStreamPart(activeUrl, activeUa, downloaded, endByte)
                            code = c.responseCode
                        } else {
                            break
                        }
                    }
                    if (code !in 200..299 && code != 206) {
                        c.disconnect()
                        throw Exception("HTTP $code")
                    }
                    val inp = BufferedInputStream(c.inputStream, 256 * 1024)
                    while (true) {
                        if (isCancelled(dlId, runToken)) { out.flush(); c.disconnect(); return false }
                        val r = inp.read(buf)
                        if (r == -1) break
                        out.write(buf, 0, r)
                        downloaded += r
                        bytesSince += r
                        val now = System.currentTimeMillis()
                        if (now - lastUi > 600) {
                            val sec = ((now - lastUi).coerceAtLeast(1)) / 1000.0
                            val spd = (bytesSince / (1024.0 * 1024.0)) / sec
                            lastUi = now
                            bytesSince = 0L
                            onProgress(downloaded, total, spd)
                        }
                    }
                    c.disconnect()
                    out.flush()
                    if (isYtStream && downloaded < total) {
                        try { Thread.sleep(50) } catch (_: Exception) {}
                    }
                }
            } else {
                val c = openConn(activeUrl, activeUa, "", null)
                if (c.responseCode !in 200..299) {
                    c.disconnect()
                    throw Exception("HTTP ${c.responseCode}")
                }
                val inp = BufferedInputStream(c.inputStream, 256 * 1024)
                while (true) {
                    if (isCancelled(dlId, runToken)) { c.disconnect(); return false }
                    val r = inp.read(buf)
                    if (r == -1) break
                    out.write(buf, 0, r)
                    downloaded += r
                }
                c.disconnect()
            }
            out.flush()
        }
        return true
    }

    private fun runDashMuxedDownload(
        context: Context,
        prefs: PrivacyPrefs,
        nm: NotificationManager,
        notifId: Int,
        dlId: String,
        cleanName: String,
        videoUrl: String,
        audioUrl: String,
        mime: String,
        userAgent: String,
        referer: String,
        runToken: Long
    ) {
        val dashDir = File(context.cacheDir, "dash_parts/$dlId").apply { mkdirs() }
        var keepCache = false
        try {
            val vFile = File(dashDir, "video.mp4")
            val aFile = File(dashDir, "audio.m4a")
            val okV = downloadUrlToLocalFile(videoUrl, vFile, userAgent, dlId, referer, false, runToken) { dl, tot, spd ->
                if (isCancelled(dlId, runToken)) return@downloadUrlToLocalFile
                val pct = if (tot > 0) ((dl * 80) / tot).toInt().coerceIn(1, 80) else 40
                val mb = String.format("%.1f MB", dl / (1024.0 * 1024.0))
                val spdStr = String.format("%.1f MB/s", spd)
                val status = "$pct% • Video ($mb) • $spdStr [DASH]"
                val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: referer
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId, title = cleanName, url = videoUrl, mimeType = mime, uriString = "",
                        status = status, progress = pct, bytesDownloaded = dl, totalBytes = tot,
                        isPaused = false, isDone = false, timestamp = System.currentTimeMillis(),
                        pageUrl = prevPageUrl, audioUrl = audioUrl
                    )
                )
            }
            if (!okV) {
                keepCache = true
                if (!isSuperseded(dlId, runToken)) {
                    savePaused(prefs, nm, notifId, dlId, cleanName, videoUrl, mime, "", vFile.length(), 0L, runToken)
                }
                return
            }

            val okA = downloadUrlToLocalFile(audioUrl, aFile, userAgent, dlId, referer, true, runToken) { dl, tot, spd ->
                if (isCancelled(dlId, runToken)) return@downloadUrlToLocalFile
                val pct = 80 + if (tot > 0) ((dl * 15) / tot).toInt().coerceIn(1, 15) else 10
                val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: referer
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId, title = cleanName, url = videoUrl, mimeType = mime, uriString = "",
                        status = "$pct% • Downloading Audio Track…", progress = pct,
                        bytesDownloaded = vFile.length(), totalBytes = 0L, isPaused = false, isDone = false,
                        timestamp = System.currentTimeMillis(), pageUrl = prevPageUrl, audioUrl = audioUrl
                    )
                )
            }
            if (!okA) {
                keepCache = true
                if (!isSuperseded(dlId, runToken)) {
                    savePaused(prefs, nm, notifId, dlId, cleanName, videoUrl, mime, "", vFile.length(), 0L, runToken)
                }
                return
            }

            if (!isCancelled(dlId, runToken)) {
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId, title = cleanName, url = videoUrl, mimeType = mime, uriString = "",
                        status = "96% • Remuxing Video + Audio (MP4)…", progress = 96,
                        bytesDownloaded = vFile.length() + aFile.length(), totalBytes = 0L, isPaused = false, isDone = false,
                        timestamp = System.currentTimeMillis(), pageUrl = referer, audioUrl = audioUrl
                    )
                )
            }
            val (savedUriString, finalSize, savedName) = saveMuxedOrCopyToDownloads(context, cleanName, mime, vFile, aFile)
            if (!isCancelled(dlId, runToken)) {
                val finalMime = if (savedName.endsWith(".ts", true)) "video/mp2t" else "video/mp4"
                finishMediaStore(context, prefs, nm, notifId, dlId, savedName, videoUrl, finalMime, savedUriString, finalSize, finalSize, runToken)
            }
        } catch (e: Exception) {
            keepCache = true
            throw e
        } finally {
            if (!keepCache) {
                try { dashDir.deleteRecursively() } catch (_: Exception) {}
            }
        }
    }

    private fun runHlsSegmentedDownload(
        context: Context,
        prefs: PrivacyPrefs,
        nm: NotificationManager,
        notifId: Int,
        dlId: String,
        cleanName: String,
        m3u8Url: String,
        audioM3u8Url: String?,
        mime: String,
        userAgent: String,
        referer: String,
        runToken: Long
    ) {
        val partsDir = File(context.cacheDir, "hls_parts/$dlId").apply { mkdirs() }
        var isPausedNow = false
        try {
            val vPlaylist = fetchPlaylistSegments(m3u8Url, userAgent, referer)
            val vInit = vPlaylist.initUrl
            val vSegs = vPlaylist.segs
            val effectiveAudioUrl = audioM3u8Url?.ifBlank { null } ?: vPlaylist.autoAudioUrl
            if (vSegs.isEmpty()) throw Exception("No video parts found")

            val rawVideoFile = File(partsDir, "video_merged.mp4")
            val okVideo = downloadSegmentsToFile(partsDir, "v", vInit, vSegs, rawVideoFile, userAgent, referer, dlId, runToken) { done, tot, bytes, spd ->
                if (isCancelled(dlId, runToken)) return@downloadSegmentsToFile
                val pct = ((done * 85) / tot.coerceAtLeast(1)).coerceIn(1, 85)
                val mb = String.format("%.1f MB", bytes / (1024.0 * 1024.0))
                val spdStr = String.format("%.1f MB/s", spd)
                val status = "$pct% • Part $done/$tot ($mb) • $spdStr [Parts]"
                val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: referer
                val prevAudio = prefs.getDownloads().firstOrNull { it.id == dlId }?.audioUrl ?: (audioM3u8Url ?: "")
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId, title = cleanName, url = m3u8Url, mimeType = mime, uriString = "",
                        status = status, progress = pct, bytesDownloaded = bytes, totalBytes = 0L,
                        isPaused = false, isDone = false, timestamp = System.currentTimeMillis(),
                        pageUrl = prevPageUrl, audioUrl = prevAudio
                    )
                )
                val notif = NotificationCompat.Builder(context, DL_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_download).setContentTitle(cleanName).setContentText(status)
                    .setProgress(100, pct, false).setOngoing(true).build()
                nm.notify(notifId, notif)
            }
            if (!okVideo) {
                isPausedNow = true
                if (!isSuperseded(dlId, runToken)) {
                    savePaused(prefs, nm, notifId, dlId, cleanName, m3u8Url, mime, "", rawVideoFile.length(), 0L, runToken)
                }
                return
            }

            var rawAudioFile: File? = null
            var audioSuffix = ""
            if (!effectiveAudioUrl.isNullOrBlank()) {
                var audioOk = false
                for (aAttempt in 1..2) {
                    if (isCancelled(dlId, runToken)) {
                        isPausedNow = true
                        return
                    }
                    try {
                        val aPlaylist = fetchPlaylistSegments(effectiveAudioUrl, userAgent, referer)
                        val aInit = aPlaylist.initUrl
                        val aSegs = aPlaylist.segs
                        if (aSegs.isNotEmpty()) {
                            val af = File(partsDir, "audio_merged.m4a")
                            val okAudio = downloadSegmentsToFile(partsDir, "a", aInit, aSegs, af, userAgent, referer, dlId, runToken) { done, tot, _, _ ->
                                if (isCancelled(dlId, runToken)) return@downloadSegmentsToFile
                                val pct = 85 + ((done * 10) / tot.coerceAtLeast(1)).coerceIn(0, 10)
                                val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: referer
                                prefs.upsertDownload(
                                    DownloadRecord(
                                        id = dlId, title = cleanName, url = m3u8Url, mimeType = mime, uriString = "",
                                        status = "$pct% • Downloading Audio Parts ($done/$tot)…", progress = pct,
                                        bytesDownloaded = rawVideoFile.length(), totalBytes = 0L, isPaused = false,
                                        isDone = false, timestamp = System.currentTimeMillis(), pageUrl = prevPageUrl,
                                        audioUrl = effectiveAudioUrl
                                    )
                                )
                            }
                            if (!okAudio) {
                                isPausedNow = true
                                if (!isSuperseded(dlId, runToken)) {
                                    savePaused(prefs, nm, notifId, dlId, cleanName, m3u8Url, mime, "", rawVideoFile.length(), 0L, runToken)
                                }
                                return
                            }
                            if (af.exists() && af.length() > 0L) {
                                rawAudioFile = af
                                audioOk = true
                                break
                            }
                        }
                    } catch (_: Exception) {
                        if (aAttempt < 2) try { Thread.sleep(300L) } catch (_: Exception) {}
                    }
                }
                if (!audioOk) {
                    audioSuffix = " • No Audio"
                }
            }

            if (!isCancelled(dlId, runToken)) {
                val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: referer
                prefs.upsertDownload(
                    DownloadRecord(
                        id = dlId, title = cleanName, url = m3u8Url, mimeType = mime, uriString = "",
                        status = "96% • Remuxing Video + Audio (MP4)…", progress = 96,
                        bytesDownloaded = rawVideoFile.length(), totalBytes = 0L, isPaused = false,
                        isDone = false, timestamp = System.currentTimeMillis(), pageUrl = prevPageUrl,
                        audioUrl = effectiveAudioUrl ?: ""
                    )
                )
            }
            val (savedUriString, finalSize, savedName) = saveMuxedOrCopyToDownloads(context, cleanName, mime, rawVideoFile, rawAudioFile)
            if (!isCancelled(dlId, runToken)) {
                val finalMime = if (savedName.endsWith(".ts", true)) "video/mp2t" else "video/mp4"
                finishMediaStore(context, prefs, nm, notifId, dlId, savedName, m3u8Url, finalMime, savedUriString, finalSize, finalSize, runToken, audioSuffix)
            }
        } finally {
            if (!isPausedNow) {
                try { partsDir.deleteRecursively() } catch (_: Exception) {}
            }
        }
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
        startFrom: Long,
        runToken: Long
    ): Boolean {
        var savedUriString = existingUri
        var outStream: OutputStream? = null
        try {
            val isResume = (startFrom > 0L && existingUri.isNotBlank() && canResumeUri(context, existingUri))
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
                    if (isCancelled(dlId, runToken)) {
                        out.flush()
                        if (!isSuperseded(dlId, runToken)) {
                            savePaused(prefs, nm, notifId, dlId, cleanName, origUrl, mime, savedUriString, downloaded, totalBytes, runToken)
                        }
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
                        if (isCancelled(dlId, runToken)) {
                            out.flush()
                            c.disconnect()
                            if (!isSuperseded(dlId, runToken)) {
                                savePaused(prefs, nm, notifId, dlId, cleanName, origUrl, mime, savedUriString, downloaded, totalBytes, runToken)
                            }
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
                            updateProgressUi(context, prefs, nm, notifId, dlId, cleanName, origUrl, mime, savedUriString, downloaded, totalBytes, spd, "Turbo Range", runToken)
                        }
                    }
                    c.disconnect()
                    out.flush()
                }
                out.flush()
            }

            if (!isCancelled(dlId, runToken)) {
                finishMediaStore(context, prefs, nm, notifId, dlId, cleanName, origUrl, mime, savedUriString, downloaded, totalBytes, runToken)
            }
            return true
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && savedUriString.isNotBlank() && startFrom == 0L) {
                try { context.contentResolver.delete(Uri.parse(savedUriString), null, null) } catch (_: Exception) {}
            }
            throw e
        }
    }

    private fun safePartDir(context: Context, dlId: String): File {
        val safe = dlId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(File(context.filesDir, "shersha_parts"), safe)
    }

    private fun hasSavedPartDir(context: Context, dlId: String): Boolean {
        return try {
            val meta = File(safePartDir(context, dlId), "meta.txt")
            meta.exists() && meta.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    private fun cleanupPartDir(dir: File) {
        try {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        } catch (_: Exception) {}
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
        totalBytes: Long,
        runToken: Long
    ): Boolean {
        val partDir = safePartDir(context, dlId)
        val metaFile = File(partDir, "meta.txt")

        try {
            if (!partDir.exists()) partDir.mkdirs()

            // Reuse saved partCount if resuming existing partial parts for same totalBytes
            var activeThreads = when {
                totalBytes >= 256L * 1024L * 1024L -> MAX_THREAD_COUNT // 32 parts for 256MB / 1GB+
                totalBytes >= 32L * 1024L * 1024L -> 24
                totalBytes >= 4L * 1024L * 1024L -> THREAD_COUNT // 16 parts
                else -> 8
            }
            if (metaFile.exists()) {
                try {
                    val lines = metaFile.readLines()
                    val savedTotal = lines.getOrNull(0)?.toLongOrNull() ?: 0L
                    val savedParts = lines.getOrNull(1)?.toIntOrNull() ?: 0
                    if (savedTotal == totalBytes && savedParts in 2..MAX_THREAD_COUNT) {
                        activeThreads = savedParts
                    } else {
                        // File size changed — start clean parts
                        partDir.listFiles()?.forEach { it.delete() }
                    }
                } catch (_: Exception) {}
            }
            try {
                metaFile.writeText("$totalBytes\n$activeThreads\n$cleanName\n")
            } catch (_: Exception) {}

            val partSize = totalBytes / activeThreads
            val partFiles = Array(activeThreads) { i -> File(partDir, "part_${i}.part") }
            val initialDone = partFiles.sumOf { f -> if (f.exists()) f.length() else 0L }.coerceAtMost(totalBytes)
            val downloadedTotal = AtomicLong(initialDone)
            val failed = AtomicBoolean(false)
            val activeParts = java.util.concurrent.atomic.AtomicInteger(0)
            val latch = CountDownLatch(activeThreads)

            // Progress monitor thread with EMA-smoothed speed, active-parts count & ETA
            val monitorDone = AtomicBoolean(false)
            Thread {
                var lastBytes = initialDone
                var lastTime = System.currentTimeMillis()
                var smoothSpeed = 0.0
                while (!monitorDone.get() && !isCancelled(dlId, runToken)) {
                    try { Thread.sleep(600) } catch (_: Exception) {}
                    if (monitorDone.get() || isCancelled(dlId, runToken)) break
                    val cur = downloadedTotal.get().coerceAtMost(totalBytes)
                    val now = System.currentTimeMillis()
                    val sec = ((now - lastTime).coerceAtLeast(1)) / 1000.0
                    val instSpeed = ((cur - lastBytes) / (1024.0 * 1024.0)) / sec
                    smoothSpeed = if (smoothSpeed <= 0.01) instSpeed else (smoothSpeed * 0.6 + instSpeed * 0.4)
                    lastBytes = cur
                    lastTime = now
                    val liveParts = activeParts.get().coerceAtLeast(0)
                    val modeTxt = "${liveParts}/${activeThreads} Parts"
                    updateProgressUi(
                        context, prefs, nm, notifId, dlId, cleanName, url, mime, "",
                        cur, totalBytes, smoothSpeed.coerceAtLeast(0.0), modeTxt, runToken
                    )
                }
            }.start()

            // Download each part into its own .part file with exact byte-level append resume
            for (i in 0 until activeThreads) {
                val start = i * partSize
                val end = if (i == activeThreads - 1) totalBytes - 1 else (start + partSize - 1)
                val expectedLen = end - start + 1
                val partFile = partFiles[i]

                Thread {
                    var segDone = false
                    var attempt = 0
                    val initAlready = if (partFile.exists()) partFile.length() else 0L
                    if (initAlready >= expectedLen) {
                        latch.countDown()
                        return@Thread
                    }
                    activeParts.incrementAndGet()
                    try {
                        while (!segDone && attempt < 10 && !isCancelled(dlId, runToken)) {
                            attempt++
                            val already = if (partFile.exists()) partFile.length() else 0L
                            if (already >= expectedLen) {
                                segDone = true
                                break
                            }
                            val reqStart = start + already
                            var fos: FileOutputStream? = null
                            var conn: java.net.HttpURLConnection? = null
                            try {
                                conn = openConn(url, userAgent, referer, "bytes=$reqStart-$end")
                                if (attempt >= 2) {
                                    // Force a brand-new TCP socket on retry to escape stalled keep-alive pipes
                                    try { conn.setRequestProperty("Connection", "close") } catch (_: Exception) {}
                                }
                                val code = conn.responseCode
                                if (code != 206 && !(code in 200..299 && reqStart == 0L)) {
                                    conn.disconnect()
                                    if (attempt >= 10) failed.set(true)
                                    else try { Thread.sleep((300L * attempt).coerceAtMost(2000L)) } catch (_: Exception) {}
                                    continue
                                }
                                fos = FileOutputStream(partFile, already > 0L)
                                val inp = BufferedInputStream(conn.inputStream, CHUNK_BUFFER_BYTES)
                                val buf = ByteArray(CHUNK_BUFFER_BYTES)
                                var writtenPart = already
                                while (true) {
                                    if (isCancelled(dlId, runToken)) break
                                    val read = inp.read(buf)
                                    if (read == -1) break
                                    val allowed = (expectedLen - writtenPart).coerceAtMost(read.toLong()).toInt()
                                    if (allowed <= 0) break
                                    fos.write(buf, 0, allowed)
                                    writtenPart += allowed
                                    downloadedTotal.addAndGet(allowed.toLong())
                                    if (writtenPart >= expectedLen) break
                                }
                                fos.flush()
                                fos.close(); fos = null
                                conn.disconnect(); conn = null
                                if (writtenPart >= expectedLen || isCancelled(dlId, runToken)) {
                                    segDone = true
                                }
                            } catch (_: Exception) {
                                try { fos?.flush() } catch (_: Exception) {}
                                try { fos?.close() } catch (_: Exception) {}
                                try { conn?.disconnect() } catch (_: Exception) {}
                                if (attempt >= 10) failed.set(true)
                                else try { Thread.sleep((300L * attempt).coerceAtMost(2000L)) } catch (_: Exception) {}
                            }
                        }
                    } finally {
                        activeParts.decrementAndGet()
                        latch.countDown()
                    }
                }.start()
            }

            latch.await()
            monitorDone.set(true)

            if (isCancelled(dlId, runToken)) {
                // Keep all .part files intact on disk so Resume picks up from exact paused byte!
                val savedBytes = partFiles.sumOf { f -> if (f.exists()) f.length() else 0L }.coerceAtMost(totalBytes)
                if (!isSuperseded(dlId, runToken)) {
                    savePaused(prefs, nm, notifId, dlId, cleanName, url, mime, "", savedBytes, totalBytes, runToken)
                }
                return true
            }

            if (failed.get()) {
                // Leave parts intact for manual retry/resume if some bytes were already fetched
                val savedBytes = partFiles.sumOf { f -> if (f.exists()) f.length() else 0L }.coerceAtMost(totalBytes)
                if (savedBytes > 0L) {
                    savePaused(prefs, nm, notifId, dlId, cleanName, url, mime, "", savedBytes, totalBytes, runToken)
                    return true
                }
                return false
            }

            // All parts verified complete -> Auto-merge sequentially into ONE single final file in Downloads!
            updateProgressUi(context, prefs, nm, notifId, dlId, cleanName, url, mime, "", totalBytes, totalBytes, 0.0, "Merging ${activeThreads} parts…", runToken)

            var savedUriString = ""
            var outStream: java.io.OutputStream? = null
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
                    outStream = context.contentResolver.openOutputStream(uri) ?: return false
                } else {
                    @Suppress("DEPRECATION")
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (!dir.exists()) dir.mkdirs()
                    val outFile = File(dir, cleanName)
                    savedUriString = Uri.fromFile(outFile).toString()
                    outStream = FileOutputStream(outFile, false)
                }

                val mergeBuf = ByteArray(SINGLE_BUFFER_BYTES)
                var mergedBytes = 0L
                outStream.use { out ->
                    for (i in 0 until activeThreads) {
                        val pf = partFiles[i]
                        if (!pf.exists()) throw java.io.IOException("Missing part $i")
                        BufferedInputStream(java.io.FileInputStream(pf), SINGLE_BUFFER_BYTES).use { inp ->
                            while (true) {
                                val n = inp.read(mergeBuf)
                                if (n == -1) break
                                out.write(mergeBuf, 0, n)
                                mergedBytes += n
                            }
                        }
                    }
                    out.flush()
                }
                cleanupPartDir(partDir)
                if (!isCancelled(dlId, runToken)) {
                    finishMediaStore(context, prefs, nm, notifId, dlId, cleanName, url, mime, savedUriString, mergedBytes, totalBytes, runToken)
                }
                return true
            } catch (_: Exception) {
                try { outStream?.close() } catch (_: Exception) {}
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && savedUriString.isNotBlank()) {
                    try { context.contentResolver.delete(Uri.parse(savedUriString), null, null) } catch (_: Exception) {}
                }
                return false
            }
        } catch (_: Exception) {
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
        modeTag: String,
        runToken: Long
    ) {
        if (isCancelled(dlId, runToken)) return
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
        totalBytes: Long,
        runToken: Long
    ) {
        if (isSuperseded(dlId, runToken)) return
        val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 99) else 0
        val mb = String.format("%.1f MB", downloaded / (1024.0 * 1024.0))
        val prevPageUrl = prefs.getDownloads().firstOrNull { it.id == dlId }?.pageUrl ?: ""
        val statusText = if (totalBytes > 0L) "Paused ($pct% • $mb)" else "Paused ($mb)"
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
        totalBytes: Long,
        runToken: Long,
        statusSuffix: String = ""
    ) {
        if (isCancelled(dlId, runToken)) return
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
                status = "Saved in Downloads ($finalMb)$statusSuffix",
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
