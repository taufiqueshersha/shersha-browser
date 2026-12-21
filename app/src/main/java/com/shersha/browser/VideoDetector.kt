package com.shersha.browser

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class DetectedVideo(
    val url: String,
    val quality: String,
    val ext: String = "mp4",
    val userAgent: String? = null,
    val audioUrl: String? = null
)

object VideoDetector {

    private val videoExtensions = listOf(
        ".mp4", ".webm", ".mkv", ".mov", ".m4v", ".avi", ".flv", ".m3u8",
        ".mp3", ".m4a", ".aac", ".ogg", ".opus"
    )

    fun isVideoUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        if (lower.contains(".ts?") || lower.endsWith(".ts") || lower.contains(".m4s?") || lower.endsWith(".m4s")) return false
        val cleanCheck = lower.substringBefore("?").substringBefore("#")
        if (cleanCheck.endsWith("/init.mp4") || cleanCheck == "init.mp4" || cleanCheck.endsWith(".html") || cleanCheck.endsWith(".htm") || cleanCheck.endsWith(".json") || cleanCheck.endsWith(".xml") || cleanCheck.endsWith(".txt") || cleanCheck.endsWith(".js") || cleanCheck.endsWith(".css")) return false
        val clean = lower.substringBefore("?").substringBefore("#")
        if (videoExtensions.any { clean.endsWith(it) }) return true
        return lower.contains(".mp4?") ||
            lower.contains(".webm?") ||
            lower.contains(".mkv?") ||
            lower.contains(".m3u8?") ||
            lower.contains(".mp3?") ||
            lower.contains(".m4a?") ||
            lower.contains("m3u8") && lower.contains("http") ||
            lower.contains("/hls_playlist") ||
            lower.contains("mime=video") ||
            lower.contains("mime%3dvideo") ||
            lower.contains("mime=audio") ||
            lower.contains("mime%3daudio") ||
            lower.contains("type=video")
    }

    fun isYouTubeWatchUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        return (lower.contains("youtube.com/watch") || lower.contains("youtube.com/shorts/") || lower.contains("youtu.be/"))
    }

    fun extractYouTubeId(url: String): String? {
        val uri = try { android.net.Uri.parse(url) } catch (_: Exception) { null } ?: return null
        uri.getQueryParameter("v")?.let { if (it.isNotBlank()) return it }
        val segs = uri.pathSegments
        val shortsIdx = segs.indexOf("shorts")
        if (shortsIdx >= 0 && shortsIdx + 1 < segs.size) return segs[shortsIdx + 1]
        if (uri.host?.contains("youtu.be") == true && segs.isNotEmpty()) return segs[0]
        return null
    }

    private fun fetchVisitorData(videoId: String): String? {
        return try {
            val conn = (URL("https://www.youtube.com/embed/$videoId").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
            }
            val html = conn.inputStream.bufferedReader().readText()
            Regex("\"visitorData\":\"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1)
        } catch (_: Exception) {
            null
        }
    }

    private fun probeStreamOk(streamUrl: String, ua: String, probeOffset: Long = 0L): Boolean {
        return try {
            val end = probeOffset + 1023L
            val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", ua)
                setRequestProperty("Range", "bytes=$probeOffset-$end")
            }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299 || code == 206
        } catch (_: Exception) {
            false
        }
    }

    private fun fetchFromCobalt(videoId: String): List<DetectedVideo> {
        val out = mutableListOf<DetectedVideo>()
        try {
            val conn = (URL("https://api.cobalt.tools/").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "ShershaBrowser/2.2")
            }
            val bodyJson = "{\"url\":\"https://www.youtube.com/watch?v=$videoId\",\"videoQuality\":\"max\"}"
            conn.outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) {
                val res = JSONObject(conn.inputStream.bufferedReader().readText())
                val u = res.optString("url", "")
                if (u.startsWith("http")) {
                    out.add(DetectedVideo(u, "HD/Max Quality (MP4)", "mp4", null))
                }
                val picker = res.optJSONArray("picker")
                if (picker != null) {
                    for (i in 0 until picker.length()) {
                        val p = picker.getJSONObject(i)
                        val pu = p.optString("url", "")
                        if (pu.startsWith("http")) {
                            out.add(DetectedVideo(pu, "Stream ${i + 1}", "mp4", null))
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun fetchYouTubeStreams(videoId: String, cookies: String? = null, probeOffset: Long = 0L, skipClientIds: Set<String> = emptySet(), excludeHls: Boolean = false): List<DetectedVideo> {
        val visitor = fetchVisitorData(videoId)
        val vdField = if (!visitor.isNullOrBlank()) ",\"visitorData\":\"$visitor\"" else ""
        data class YtClient(val id: String, val ver: String, val payload: String, val ua: String)
        val clients = listOf(
            YtClient(
                "5", "19.45.4",
                "{\"context\":{\"client\":{\"clientName\":\"IOS\",\"clientVersion\":\"19.45.4\",\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\",\"osName\":\"iPhone\",\"osVersion\":\"18.1.1.22B91\",\"hl\":\"en\",\"gl\":\"IN\"$vdField}},\"videoId\":\"$videoId\",\"contentCheckOk\":true,\"racyCheckOk\":true}",
                "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_1 like Mac OS X)"
            ),
            YtClient(
                "85", "2.0",
                "{\"context\":{\"client\":{\"clientName\":\"TVHTML5_SIMPLY_EMBEDDED_PLAYER\",\"clientVersion\":\"2.0\",\"hl\":\"en\",\"gl\":\"IN\"$vdField},\"thirdParty\":{\"embedUrl\":\"https://www.youtube.com/\"}},\"videoId\":\"$videoId\",\"contentCheckOk\":true,\"racyCheckOk\":true}",
                "Mozilla/5.0 (PlayStation; PlayStation 5/6.02) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.4 Safari/605.1.15"
            ),
            YtClient(
                "28", "1.60.19",
                "{\"context\":{\"client\":{\"clientName\":\"ANDROID_VR\",\"clientVersion\":\"1.60.19\",\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\",\"osName\":\"Android\",\"osVersion\":\"12\",\"hl\":\"en\",\"gl\":\"IN\"$vdField}},\"videoId\":\"$videoId\",\"contentCheckOk\":true,\"racyCheckOk\":true}",
                "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12; en_IN; Quest 3; Build/SQ3A.220605.009.A1)"
            ),
            YtClient(
                "3", "20.10.38",
                "{\"context\":{\"client\":{\"clientName\":\"ANDROID\",\"clientVersion\":\"20.10.38\",\"androidSdkVersion\":35,\"hl\":\"en\",\"gl\":\"IN\"$vdField}},\"videoId\":\"$videoId\",\"contentCheckOk\":true,\"racyCheckOk\":true}",
                "com.google.android.youtube/20.10.38 (Linux; U; Android 15) gzip"
            )
        )

        for (c in clients) {
            if (c.id in skipClientIds) continue
            val ua = c.ua
            val payload = c.payload
            val out = mutableListOf<DetectedVideo>()
            try {
                val conn = (URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("User-Agent", ua)
                    setRequestProperty("X-YouTube-Client-Name", c.id)
                    setRequestProperty("X-YouTube-Client-Version", c.ver)
                    setRequestProperty("Origin", "https://www.youtube.com")
                    if (!visitor.isNullOrBlank()) setRequestProperty("X-Goog-Visitor-Id", visitor)
                    if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
                }
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().readText()
                    val json = JSONObject(body)
                    val streaming = json.optJSONObject("streamingData") ?: continue

                    // 1. Progressive formats (Video + Audio together, ready to play anywhere)
                    val formats = streaming.optJSONArray("formats")
                    if (formats != null) {
                        for (i in 0 until formats.length()) {
                            val f = formats.getJSONObject(i)
                            val u = f.optString("url", "")
                            if (u.startsWith("http")) {
                                val q = f.optString("qualityLabel", "360p")
                                val bytes = f.optString("contentLength", "0").toLongOrNull() ?: 0L
                                val sizeStr = if (bytes > 0) " • ${String.format("%.1f MB", bytes / (1024.0 * 1024.0))}" else ""
                                out.add(DetectedVideo(u, "$q (Video+Audio$sizeStr)", "mp4", ua))
                            }
                        }
                    }

                    // 2. Adaptive DASH formats (8K 4320p, 4K 2160p, 2K 1440p, 1080p, 720p MP4/WebM + Audio)
                    val adaptive = streaming.optJSONArray("adaptiveFormats")
                    if (adaptive != null) {
                        var bestAudioUrl: String? = null
                        for (i in 0 until adaptive.length()) {
                            val f = adaptive.getJSONObject(i)
                            val u = f.optString("url", "")
                            val mime = f.optString("mimeType", "")
                            if (u.startsWith("http") && mime.startsWith("audio/mp4")) {
                                bestAudioUrl = u
                                break
                            }
                        }
                        var addedAudio = false
                        val seenQualities = HashSet<String>()
                        for (i in 0 until adaptive.length()) {
                            val f = adaptive.getJSONObject(i)
                            val u = f.optString("url", "")
                            val mime = f.optString("mimeType", "")
                            if (!u.startsWith("http")) continue
                            val bytes = f.optString("contentLength", "0").toLongOrNull() ?: 0L
                            val sizeStr = if (bytes > 0) " • ${String.format("%.1f MB", bytes / (1024.0 * 1024.0))}" else ""

                            if (mime.startsWith("video/mp4") || mime.startsWith("video/webm")) {
                                val ext = if (mime.startsWith("video/webm")) "webm" else "mp4"
                                val q = f.optString("qualityLabel", "")
                                val h = f.optInt("height", 0)
                                val tag = when {
                                    h >= 4320 || q.contains("4320") -> "8K UHD ($q)"
                                    h >= 2160 || q.contains("2160") -> "4K UHD ($q)"
                                    h >= 1440 || q.contains("1440") -> "2K QHD ($q)"
                                    h >= 1080 || q.contains("1080") -> "Full HD ($q)"
                                    else -> q
                                }
                                val attachAudio = if (ext == "mp4") bestAudioUrl else null
                                if (q.isNotBlank() && seenQualities.add("$q-$ext")) {
                                    out.add(DetectedVideo(u, "$tag$sizeStr", ext, ua, attachAudio))
                                }
                            } else if (!addedAudio && mime.startsWith("audio/mp4")) {
                                addedAudio = true
                                out.add(DetectedVideo(u, "Audio Only (M4A$sizeStr)", "m4a", ua))
                            }
                        }
                    }

                    if (!excludeHls && c.id == "5") {
                        val hlsUrl = streaming.optString("hlsManifestUrl", "")
                        if (!excludeHls && hlsUrl.startsWith("http")) {
                            val hlsVariants = parseHlsVariants(hlsUrl, ua)
                            if (hlsVariants.isNotEmpty()) {
                                val audioItem = out.firstOrNull { it.ext == "m4a" }
                                return if (audioItem != null) hlsVariants + audioItem else hlsVariants
                            }
                        }
                    }

                    val hdMp4 = out.firstOrNull {
                        it.ext == "mp4" && (it.quality.contains("2160") || it.quality.contains("1440") ||
                        it.quality.contains("1080") || it.quality.contains("720")) && !it.quality.contains("Video+Audio")
                    }
                    val hdWebm = out.firstOrNull {
                        it.ext == "webm" && (it.quality.contains("2160") || it.quality.contains("1440") ||
                        it.quality.contains("1080") || it.quality.contains("720"))
                    }
                    val mp4Ok = hdMp4 == null || probeStreamOk(hdMp4.url, ua, probeOffset)
                    val webmOk = hdWebm == null || probeStreamOk(hdWebm.url, ua, probeOffset)
                    val filteredOut = out.filter { item ->
                        when {
                            item.ext == "mp4" && !item.quality.contains("Video+Audio") -> mp4Ok
                            item.ext == "webm" -> webmOk
                            else -> true
                        }
                    }
                    val anySample = filteredOut.firstOrNull()
                    if (filteredOut.isNotEmpty() && anySample != null && (mp4Ok || webmOk || probeStreamOk(anySample.url, ua, probeOffset))) {
                        return filteredOut.sortedByDescending { v ->
                            when {
                                v.quality.contains("4320") || v.quality.contains("8K") -> 8000
                                v.quality.contains("2160") || v.quality.contains("4K") -> 4000
                                v.quality.contains("1440") || v.quality.contains("2K") -> 2000
                                v.quality.contains("1080") -> 1080
                                v.quality.contains("720") -> 720
                                v.quality.contains("480") -> 480
                                v.quality.contains("360") -> 360
                                v.ext == "m4a" -> 100
                                else -> 200
                            }
                        }
                    }

                    val hlsUrl = streaming.optString("hlsManifestUrl", "")
                    if (hlsUrl.startsWith("http")) {
                        val hlsVariants = parseHlsVariants(hlsUrl, ua)
                        if (hlsVariants.isNotEmpty()) {
                            val audioItem = out.firstOrNull { it.ext == "m4a" }
                            return if (audioItem != null) hlsVariants + audioItem else hlsVariants
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        return fetchFromCobalt(videoId)
    }

    fun cleanStreamUrl(url: String): String {
        if (url.contains("googlevideo.com/videoplayback")) {
            return url.replace(Regex("&range=[^&]+"), "")
        }
        return url
    }

    fun inferQuality(url: String, width: Int = 0, height: Int = 0): String {
        if (height >= 4320 || url.contains("4320")) return "8K UHD (4320p)"
        if (height >= 2160 || url.contains("2160")) return "4K UHD (2160p)"
        if (height >= 1080 || url.contains("1080")) return "1080p (Full HD)"
        if (height >= 720 || url.contains("720")) return "720p (HD)"
        if (height >= 480 || url.contains("480")) return "480p (SD)"
        if (height >= 360 || url.contains("360") || url.contains("itag=18")) return "360p (MP4)"
        if (height >= 240 || url.contains("240")) return "240p"
        if (url.lowercase().contains(".m3u8")) return "HLS Adaptive Stream"
        return if (width > 0 && height > 0) "${height}p" else "Original Quality"
    }

    fun inferExt(url: String): String {
        val clean = url.lowercase().substringBefore("?")
        return when {
            clean.endsWith(".webm") || url.lowercase().contains("video%2fwebm") -> "webm"
            clean.endsWith(".mkv") -> "mkv"
            clean.endsWith(".m3u8") -> "m3u8"
            else -> "mp4"
        }
    }

    fun parseHlsVariants(masterUrl: String, ua: String = "Mozilla/5.0", referer: String = ""): List<DetectedVideo> {
        val result = mutableListOf<DetectedVideo>()
        try {
            val baseObj = URL(masterUrl)
            val conn = (baseObj.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", ua)
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
            }
            val body = conn.inputStream.bufferedReader().readText()
            if (Regex("(SAMPLE-AES|cbcs|widevine|fairplay|playready|streamingkeydelivery)", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                return emptyList()
            }
            val lines = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val audioGroups = HashMap<String, String>()
            val audioGroupDefault = HashSet<String>()
            var defaultAudioUrl: String? = null
            for (line in lines) {
                if (line.startsWith("#EXT-X-MEDIA") && line.contains("TYPE=AUDIO")) {
                    val uriMatch = Regex("URI=\"([^\"]+)\"").find(line)
                    val rawA = uriMatch?.groupValues?.getOrNull(1)
                    if (!rawA.isNullOrBlank()) {
                        val absA = try { URL(baseObj, rawA).toString() } catch (_: Exception) { rawA }
                        val gid = Regex("GROUP-ID=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
                        val isDef = line.contains("DEFAULT=YES", ignoreCase = true)
                        if (gid != null) {
                            if (isDef || !audioGroups.containsKey(gid)) {
                                audioGroups[gid] = absA
                                if (isDef) audioGroupDefault.add(gid)
                            }
                        }
                        if (defaultAudioUrl == null || isDef) {
                            defaultAudioUrl = absA
                        }
                    }
                }
            }
            var pendingQuality: String? = null
            var pendingAudioUrl: String? = null
            val seen = HashSet<String>()
            for (line in lines) {
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    val resMatch = Regex("RESOLUTION=\\d+x(\\d+)").find(line)
                    val bwMatch = Regex("BANDWIDTH=(\\d+)").find(line)
                    val audioGroupMatch = Regex("AUDIO=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
                    pendingAudioUrl = if (audioGroupMatch != null) {
                        audioGroups[audioGroupMatch] ?: defaultAudioUrl
                    } else {
                        defaultAudioUrl
                    }
                    val h = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                    val bwMbps = bwMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.div(1_000_000.0) ?: 0.0
                    val bwTag = if (bwMbps >= 0.2) String.format(java.util.Locale.US, " • %.1f Mbps", bwMbps) else ""
                    pendingQuality = when {
                        h >= 4320 -> "8K UHD (${h}p$bwTag)"
                        h >= 2160 -> "4K UHD (${h}p$bwTag)"
                        h >= 1440 -> "2K QHD (${h}p$bwTag)"
                        h >= 1080 -> "Full HD (${h}p$bwTag)"
                        h >= 720 -> "HD (${h}p$bwTag)"
                        h >= 480 -> "SD (${h}p$bwTag)"
                        h > 0 -> "${h}p$bwTag"
                        else -> "HLS Stream$bwTag"
                    }
                } else if (!line.startsWith("#") && line.isNotBlank() && pendingQuality != null) {
                    val fullUrl = try { URL(baseObj, line).toString() } catch (_: Exception) { line }
                    val key = "$pendingQuality|$fullUrl"
                    if (seen.add(key)) {
                        result.add(DetectedVideo(fullUrl, pendingQuality, "m3u8", ua, pendingAudioUrl))
                    }
                    pendingQuality = null
                    pendingAudioUrl = null
                }
            }
        } catch (_: Exception) {
        }
        return result.sortedByDescending { v ->
            when {
                v.quality.contains("4320") || v.quality.contains("8K") -> 8000
                v.quality.contains("2160") || v.quality.contains("4K") -> 4000
                v.quality.contains("1440") || v.quality.contains("2K") -> 2000
                v.quality.contains("1080") -> 1080
                v.quality.contains("720") -> 720
                v.quality.contains("480") -> 480
                v.quality.contains("360") -> 360
                else -> 200
            }
        }
    }

    const val VIDEO_SCAN_JS = "(function(){\n" +
        "try{\n" +
        "  var B=window.ShershaVideoBridge;\n" +
        "  if(!B)return;\n" +
        "  var MEDIA_RE=/\\.(mp4|webm|mkv|mov|m4v|avi|flv|m3u8|mp3|m4a|aac|ogg|opus)(\\?|#|$)|\\/hls_playlist|mime=video|mime%3dvideo|mime=audio/i;\n" +
        "  var SKIP_RE=/(\\/init\\.mp4|\\.(ts|m4s|cmfv|cmfa|html|htm|json|xml|txt|js|css|png|jpg|jpeg|gif|webp|svg|woff|woff2|ico))(\\?|#|$)/i;\n" +
        "  function send(u,w,h){\n" +
        "    try{\n" +
        "      if(!u||typeof u!=='string')return;\n" +
        "      if(u.indexOf('blob:')===0||u.indexOf('data:')===0)return;\n" +
        "      if(u.indexOf('http')!==0){\n" +
        "        try{u=new URL(u,location.href).href;}catch(e){return;}\n" +
        "      }\n" +
        "      if(SKIP_RE.test(u))return;\n" +
        "      B.onVideoFound(u,w||0,h||0);\n" +
        "    }catch(e){}\n" +
        "  }\n" +
        "  function checkUrl(u){\n" +
        "    try{\n" +
        "      if(!u||typeof u!=='string')return;\n" +
        "      if(SKIP_RE.test(u))return;\n" +
        "      if(MEDIA_RE.test(u))send(u,0,0);\n" +
        "    }catch(e){}\n" +
        "  }\n" +
        "  function reportEl(el){\n" +
        "    if(!el)return;\n" +
        "    var s=el.currentSrc||el.src||'';\n" +
        "    if(s&&s.indexOf('blob:')!==0)send(s,el.videoWidth||0,el.videoHeight||0);\n" +
        "    if(el.querySelectorAll){\n" +
        "      var ss=el.querySelectorAll('source');\n" +
        "      for(var i=0;i<ss.length;i++){\n" +
        "        var src=ss[i].src||'';\n" +
        "        if(src&&src.indexOf('blob:')!==0)send(src,el.videoWidth||0,el.videoHeight||0);\n" +
        "      }\n" +
        "    }\n" +
        "  }\n" +
        "  function scanDoc(doc){\n" +
        "    if(!doc||!doc.querySelectorAll)return;\n" +
        "    var els=doc.querySelectorAll('video,audio');\n" +
        "    for(var i=0;i<els.length;i++)reportEl(els[i]);\n" +
        "    var ifr=doc.querySelectorAll('iframe');\n" +
        "    for(var j=0;j<ifr.length;j++){\n" +
        "      try{if(ifr[j].contentDocument)scanDoc(ifr[j].contentDocument);}catch(e){}\n" +
        "    }\n" +
        "  }\n" +
        "  if(window.ytInitialPlayerResponse&&window.ytInitialPlayerResponse.streamingData){\n" +
        "    var fmts=window.ytInitialPlayerResponse.streamingData.formats||[];\n" +
        "    for(var k=0;k<fmts.length;k++){\n" +
        "      if(fmts[k].url)send(fmts[k].url,fmts[k].width||0,fmts[k].height||0);\n" +
        "    }\n" +
        "  }\n" +
        "  scanDoc(document);\n" +
        "  if(!window.__shershaSniffHooked){\n" +
        "    window.__shershaSniffHooked=true;\n" +
        "    ['play','playing','loadedmetadata','canplay'].forEach(function(ev){\n" +
        "      document.addEventListener(ev,function(e){\n" +
        "        var t=e&&e.target;\n" +
        "        if(t&&(t.tagName==='VIDEO'||t.tagName==='AUDIO')){reportEl(t);}\n" +
        "      },true);\n" +
        "    });\n" +
        "    if(window.fetch){\n" +
        "      var origFetch=window.fetch;\n" +
        "      window.fetch=function(input,init){\n" +
        "        try{\n" +
        "          var u=(typeof input==='string')?input:(input&&input.url?input.url:'');\n" +
        "          checkUrl(u);\n" +
        "        }catch(e){}\n" +
        "        return origFetch.apply(this,arguments);\n" +
        "      };\n" +
        "    }\n" +
        "    if(window.XMLHttpRequest&&window.XMLHttpRequest.prototype){\n" +
        "      var origOpen=window.XMLHttpRequest.prototype.open;\n" +
        "      window.XMLHttpRequest.prototype.open=function(method,url){\n" +
        "        try{checkUrl(url);}catch(e){}\n" +
        "        return origOpen.apply(this,arguments);\n" +
        "      };\n" +
        "    }\n" +
        "    setInterval(function(){scanDoc(document);},2000);\n" +
        "  }\n" +
        "}catch(e){}})();\n"

    const val BACKGROUND_PLAY_JS = "" +
        "(function(){" +
        "try{" +
        "if(window.__shershaBgInstalled)return;" +
        "window.__shershaBgInstalled=true;" +
        "Object.defineProperty(document,'hidden',{get:function(){return false;},configurable:true});" +
        "Object.defineProperty(document,'webkitHidden',{get:function(){return false;},configurable:true});" +
        "Object.defineProperty(document,'visibilityState',{get:function(){return 'visible';},configurable:true});" +
        "document.hasFocus=function(){return true;};" +
        "var lastTouch=0;" +
        "var markTouch=function(){lastTouch=Date.now();};" +
        "window.addEventListener('touchstart',markTouch,true);" +
        "window.addEventListener('pointerdown',markTouch,true);" +
        "window.addEventListener('click',markTouch,true);" +
        "var stopEv=function(e){e.stopImmediatePropagation();};" +
        "window.addEventListener('visibilitychange',stopEv,true);" +
        "document.addEventListener('visibilitychange',stopEv,true);" +
        "window.addEventListener('webkitvisibilitychange',stopEv,true);" +
        "document.addEventListener('webkitvisibilitychange',stopEv,true);" +
        "window.addEventListener('pagehide',stopEv,true);" +
        "window.addEventListener('blur',stopEv,true);" +
        "var origPause=HTMLMediaElement.prototype.pause;" +
        "HTMLMediaElement.prototype.pause=function(){" +
        "  if(window.__shershaForcePause){window.__shershaForcePause=false;return origPause.apply(this,arguments);}" +
        "  if(Date.now()-lastTouch>1500){return;}" +
        "  return origPause.apply(this,arguments);" +
        "};" +
        "var syncState=function(){" +
        "  try{" +
        "    var ms=document.querySelectorAll('video,audio');" +
        "    var playing=false;" +
        "    for(var i=0;i<ms.length;i++){if(!ms[i].paused&&!ms[i].ended&&ms[i].readyState>1){playing=true;break;}}" +
        "    if(window.ShershaVideoBridge&&window.ShershaVideoBridge.onMediaStateChanged){" +
        "      window.ShershaVideoBridge.onMediaStateChanged(playing);" +
        "    }" +
        "  }catch(e){}" +
        "};" +
        "document.addEventListener('playing',syncState,true);" +
        "document.addEventListener('play',syncState,true);" +
        "document.addEventListener('pause',syncState,true);" +
        "document.addEventListener('ended',syncState,true);" +
        "setTimeout(syncState,400);" +
        "}catch(e){}})();"

    const val READER_MODE_JS = "(function(){try{if(document.getElementById('__shershaReader')){document.getElementById('__shershaReader').remove();return;}var title=document.title||'Reading Mode';var src=document.querySelector('article')||document.querySelector('main')||document.body;var paras=src.querySelectorAll('h1,h2,h3,p,li,blockquote');var wrap=document.createElement('div');wrap.id='__shershaReader';wrap.style.cssText='position:fixed;inset:0;z-index:999999;background:#0F111A;color:#E8ECF4;overflow-y:auto;padding:24px 20px 80px;font-family:Georgia,serif;font-size:18px;line-height:1.7;';var bar=document.createElement('div');bar.style.cssText='display:flex;justify-content:space-between;align-items:center;margin-bottom:18px;padding-bottom:10px;border-bottom:1px solid #2C3147;font-family:sans-serif;font-size:13px;';var lbl=document.createElement('span');lbl.style.cssText='color:#FF5500;font-weight:bold;';lbl.textContent='Shersha Reading Mode';var btn=document.createElement('button');btn.textContent='Exit';btn.style.cssText='background:#222638;color:#fff;border:none;padding:6px 14px;border-radius:16px;';btn.onclick=function(){wrap.remove();};bar.appendChild(lbl);bar.appendChild(btn);wrap.appendChild(bar);var h1=document.createElement('h1');h1.style.cssText='color:#FF5500;font-size:24px;line-height:1.3;margin-bottom:16px;';h1.textContent=title;wrap.appendChild(h1);var count=0;for(var i=0;i<paras.length;i++){var t=(paras[i].innerText||'').trim();if(t.length>25){var p=document.createElement('p');p.style.marginBottom='14px';p.textContent=t;wrap.appendChild(p);count++;}}if(count===0){var p0=document.createElement('p');p0.textContent=src.innerText.slice(0,8000);wrap.appendChild(p0);}document.body.appendChild(wrap);}catch(e){}})();"

    const val PC_CHROME_SHIM_JS = "" +
        "(function(){" +
        "try{" +
        "if(!window.chrome){window.chrome={runtime:{}};}" +
        "try{Object.defineProperty(navigator,'platform',{get:function(){return 'Win32';}});}catch(e){}" +
        "try{Object.defineProperty(navigator,'maxTouchPoints',{get:function(){return 0;}});}catch(e){}" +
        "try{Object.defineProperty(navigator,'webdriver',{get:function(){return false;}});}catch(e){}" +
        "try{Object.defineProperty(navigator,'userAgentData',{get:function(){return {brands:[{brand:'Google Chrome',version:'131'},{brand:'Chromium',version:'131'},{brand:'Not_A Brand',version:'24'}],mobile:false,platform:'Windows',getHighEntropyValues:function(h){return Promise.resolve({platform:'Windows',platformVersion:'15.0.0',architecture:'x86',bitness:'64',model:'',mobile:false,uaFullVersion:'131.0.0.0'});}};}});}catch(e){}" +
        "}catch(e){}})();"

    const val DESKTOP_VIEWPORT_JS = "" +
        "(function(){" +
        "try{" +
        "if(document.querySelector('frameset')||!document.head)return;" +
        "var m=document.querySelector('meta[name=viewport]');" +
        "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}" +
        "m.content='width=1280, user-scalable=yes';" +
        "}catch(e){}})();"
}
