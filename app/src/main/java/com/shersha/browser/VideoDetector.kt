package com.shersha.browser

import java.net.HttpURLConnection
import java.net.URL

data class DetectedVideo(
    val url: String,
    val quality: String,
    val ext: String = "mp4"
)

object VideoDetector {

    private val videoExtensions = listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v", ".m3u8")

    fun isVideoUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        val clean = lower.substringBefore("?")
        if (videoExtensions.any { clean.endsWith(it) }) return true
        return lower.contains(".mp4?") ||
            lower.contains(".m3u8?") ||
            lower.contains("mime=video") ||
            lower.contains("mime%3dvideo")
    }

    fun cleanStreamUrl(url: String): String {
        if (url.contains("googlevideo.com/videoplayback")) {
            return url.replace(Regex("&range=[^&]+"), "")
        }
        return url
    }

    fun inferQuality(url: String, width: Int = 0, height: Int = 0): String {
        if (height >= 2160 || url.contains("2160")) return "4K (2160p)"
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

    fun parseHlsVariants(masterUrl: String): List<DetectedVideo> {
        val result = mutableListOf<DetectedVideo>()
        try {
            val conn = (URL(masterUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            val lines = conn.inputStream.bufferedReader().readLines()
            val baseUrl = masterUrl.substringBeforeLast("/") + "/"
            var pendingQuality: String? = null
            for (line in lines) {
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    val resMatch = Regex("RESOLUTION=\\d+x(\\d+)").find(line)
                    val h = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                    pendingQuality = if (h > 0) "${h}p" else "HLS Variant"
                } else if (!line.startsWith("#") && line.isNotBlank() && pendingQuality != null) {
                    val fullUrl = if (line.startsWith("http")) line else baseUrl + line
                    result.add(DetectedVideo(fullUrl, pendingQuality, "m3u8"))
                    pendingQuality = null
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    const val VIDEO_SCAN_JS = "" +
        "(function(){" +
        "try{" +
        "if(window.ytInitialPlayerResponse&&window.ytInitialPlayerResponse.streamingData){" +
        "  var fmts=window.ytInitialPlayerResponse.streamingData.formats||[];" +
        "  for(var i=0;i<fmts.length;i++){" +
        "    if(fmts[i].url&&window.ShershaVideoBridge){" +
        "      window.ShershaVideoBridge.onVideoFound(fmts[i].url,fmts[i].width||0,fmts[i].height||0);" +
        "    }" +
        "  }" +
        "}" +
        "function report(v){" +
        "  if(!v)return;" +
        "  var s=v.currentSrc||v.src||'';" +
        "  if(s&&!s.startsWith('blob:')&&window.ShershaVideoBridge){" +
        "    window.ShershaVideoBridge.onVideoFound(s,v.videoWidth||0,v.videoHeight||0);" +
        "  }" +
        "  var sources=v.querySelectorAll('source');" +
        "  for(var i=0;i<sources.length;i++){" +
        "    var ss=sources[i].src||'';" +
        "    if(ss&&!ss.startsWith('blob:')&&window.ShershaVideoBridge){" +
        "      window.ShershaVideoBridge.onVideoFound(ss,v.videoWidth||0,v.videoHeight||0);" +
        "    }" +
        "  }" +
        "}" +
        "var vids=document.querySelectorAll('video');" +
        "for(var i=0;i<vids.length;i++){" +
        "  report(vids[i]);" +
        "  if(!vids[i].dataset.shershaHooked){" +
        "    vids[i].dataset.shershaHooked='1';" +
        "    vids[i].addEventListener('play',function(){report(this);});" +
        "    vids[i].addEventListener('loadedmetadata',function(){report(this);});" +
        "  }" +
        "}" +
        "}catch(e){}})();"

    const val BACKGROUND_PLAY_JS = "" +
        "(function(){" +
        "try{" +
        "if(window.__shershaBgInstalled)return;" +
        "window.__shershaBgInstalled=true;" +
        "Object.defineProperty(document,'hidden',{get:function(){return false;},configurable:true});" +
        "Object.defineProperty(document,'webkitHidden',{get:function(){return false;},configurable:true});" +
        "Object.defineProperty(document,'visibilityState',{get:function(){return 'visible';},configurable:true});" +
        "document.hasFocus=function(){return true;};" +
        "var lastHide=0;" +
        "var markHide=function(e){lastHide=Date.now();e.stopImmediatePropagation();};" +
        "window.addEventListener('visibilitychange',markHide,true);" +
        "document.addEventListener('visibilitychange',markHide,true);" +
        "window.addEventListener('webkitvisibilitychange',markHide,true);" +
        "document.addEventListener('webkitvisibilitychange',markHide,true);" +
        "window.addEventListener('pagehide',markHide,true);" +
        "window.addEventListener('blur',markHide,true);" +
        "var origPause=HTMLMediaElement.prototype.pause;" +
        "HTMLMediaElement.prototype.pause=function(){" +
        "  if(Date.now()-lastHide<2000){return;}" +
        "  return origPause.apply(this,arguments);" +
        "};" +
        "}catch(e){}})();"

    const val DESKTOP_VIEWPORT_JS = "" +
        "(function(){" +
        "try{" +
        "var m=document.querySelector('meta[name=viewport]');" +
        "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}" +
        "m.content='width=1280, initial-scale=0.35, user-scalable=yes';" +
        "}catch(e){}})();"
}
