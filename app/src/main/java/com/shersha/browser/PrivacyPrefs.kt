package com.shersha.browser

import android.content.Context
import android.content.MutableContextWrapper
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import org.json.JSONArray
import org.json.JSONObject

data class DownloadRecord(
    val id: String,
    val title: String,
    val url: String,
    val mimeType: String,
    val uriString: String,
    val status: String,
    val progress: Int,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val isPaused: Boolean,
    val isDone: Boolean,
    val timestamp: Long,
    val pageUrl: String = "",
    val audioUrl: String = ""
)

class PrivacyPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("shersha_prefs", Context.MODE_PRIVATE)

    var shieldsEnabled: Boolean
        get() = prefs.getBoolean("shields_enabled", false)
        set(value) = prefs.edit().putBoolean("shields_enabled", value).apply()

    var unlockRightClickCopy: Boolean
        get() = prefs.getBoolean("unlock_right_click_copy", true)
        set(value) = prefs.edit().putBoolean("unlock_right_click_copy", value).apply()

    var adBlockUnlockUntilMs: Long
        get() = prefs.getLong("adblock_unlock_until_ms", 0L)
        set(value) = prefs.edit().putLong("adblock_unlock_until_ms", value).apply()

    var premiumAdCount: Int
        get() = prefs.getInt("premium_ad_count", 0)
        set(value) = prefs.edit().putInt("premium_ad_count", value).apply()

    var hadActivePass: Boolean
        get() = prefs.getBoolean("had_active_adblock_pass", false)
        set(value) = prefs.edit().putBoolean("had_active_adblock_pass", value).apply()

    var lastCrashLog: String
        get() = prefs.getString("last_crash_log", "") ?: ""
        set(value) = prefs.edit().putString("last_crash_log", value).apply()

    var lastLaunchClean: Boolean
        get() = prefs.getBoolean("last_launch_clean", true)
        set(value) { prefs.edit().putBoolean("last_launch_clean", value).commit() }

    var couponRedeemed: String
        get() = prefs.getString("coupon_redeemed", "") ?: ""
        set(value) = prefs.edit().putString("coupon_redeemed", value).apply()

    var httpsOnly: Boolean
        get() = prefs.getBoolean("https_only", true)
        set(value) = prefs.edit().putBoolean("https_only", value).apply()

    var blockThirdPartyCookies: Boolean
        get() = prefs.getBoolean("block_3p_cookies", false)
        set(value) = prefs.edit().putBoolean("block_3p_cookies", value).apply()

    var clearOnExit: Boolean
        get() = prefs.getBoolean("clear_on_exit", false)
        set(value) = prefs.edit().putBoolean("clear_on_exit", value).apply()

    var perTabCookieContainers: Boolean
        get() = prefs.getBoolean("per_tab_cookie_containers", true)
        set(value) = prefs.edit().putBoolean("per_tab_cookie_containers", value).apply()

    var keepAppAliveInBackground: Boolean
        get() = prefs.getBoolean("keep_app_alive_bg", true)
        set(value) = prefs.edit().putBoolean("keep_app_alive_bg", value).apply()

    var forceDarkPages: Boolean
        get() = prefs.getBoolean("force_dark", true)
        set(value) = prefs.edit().putBoolean("force_dark", value).apply()

    var desktopMode: Boolean
        get() = prefs.getBoolean("desktop_mode", true)
        set(value) = prefs.edit().putBoolean("desktop_mode", value).apply()

    var backgroundPlayEnabled: Boolean
        get() = prefs.getBoolean("background_play", true)
        set(value) = prefs.edit().putBoolean("background_play", value).apply()

    var vpnProxyMode: Boolean
        get() = prefs.getBoolean("vpn_proxy_mode", false)
        set(value) = prefs.edit().putBoolean("vpn_proxy_mode", value).apply()

    var searchEngine: String
        get() = prefs.getString("search_engine", "brave") ?: "brave"
        set(value) = prefs.edit().putString("search_engine", value).apply()

    var totalAdsBlocked: Long
        get() = prefs.getLong("total_ads_blocked", 0L)
        set(value) = prefs.edit().putLong("total_ads_blocked", value).apply()

    var totalHttpsUpgrades: Long
        get() = prefs.getLong("total_https_upgrades", 0L)
        set(value) = prefs.edit().putLong("total_https_upgrades", value).apply()

    fun getSearchUrl(query: String): String {
        val encoded = android.net.Uri.encode(query)
        return when (searchEngine) {
            "duckduckgo" -> "https://duckduckgo.com/?q=$encoded"
            "startpage" -> "https://www.startpage.com/do/search?q=$encoded"
            "google" -> "https://www.google.com/search?q=$encoded"
            else -> "https://search.brave.com/search?q=$encoded"
        }
    }

    fun getBookmarks(): MutableList<Pair<String, String>> {
        val raw = prefs.getString("bookmarks_json", "[]") ?: "[]"
        val list = mutableListOf<Pair<String, String>>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(obj.getString("title") to obj.getString("url"))
        }
        return list
    }

    fun addBookmark(title: String, url: String) {
        val list = getBookmarks()
        if (list.none { it.second == url }) {
            list.add(0, title.ifBlank { url } to url)
            val arr = JSONArray()
            list.forEach { (t, u) ->
                arr.put(JSONObject().apply {
                    put("title", t)
                    put("url", u)
                })
            }
            prefs.edit().putString("bookmarks_json", arr.toString()).apply()
        }
    }

    @Synchronized
    fun addHistory(title: String, url: String) {
        if (url.isBlank() || !url.startsWith("http")) return
        val list = getHistory()
        list.removeAll { it.second == url }
        list.add(0, title.ifBlank { url } to url)
        val arr = JSONArray()
        list.take(1000).forEach { (t, u) ->
            arr.put(JSONObject().apply {
                put("title", t)
                put("url", u)
            })
        }
        prefs.edit().putString("history_json", arr.toString()).apply()
    }

    fun getHistory(): MutableList<Pair<String, String>> {
        val raw = prefs.getString("history_json", "[]") ?: "[]"
        val out = mutableListOf<Pair<String, String>>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(o.optString("title", "Page") to o.optString("url", ""))
        }
        return out
    }

    fun removeBookmark(url: String) {
        val list = getBookmarks()
        list.removeAll { it.second == url }
        val arr = JSONArray()
        list.forEach { (t, u) ->
            arr.put(JSONObject().apply {
                put("title", t)
                put("url", u)
            })
        }
        prefs.edit().putString("bookmarks_json", arr.toString()).apply()
    }

    fun removeHistoryItem(url: String) {
        val list = getHistory()
        list.removeAll { it.second == url }
        val arr = JSONArray()
        list.forEach { (t, u) ->
            arr.put(JSONObject().apply {
                put("title", t)
                put("url", u)
            })
        }
        prefs.edit().putString("history_json", arr.toString()).apply()
    }

    fun clearHistory() {
        prefs.edit().remove("history_json").apply()
    }

    data class SavedTabRecord(
        val id: Long,
        val url: String,
        val title: String,
        val isHome: Boolean,
        val scrollX: Int,
        val scrollY: Int,
        val isPrivate: Boolean,
        val videoTimeSec: Double = 0.0,
        val containerId: String = ""
    )

    fun saveSessionTabRecords(items: List<SavedTabRecord>, activeIndex: Int) {
        val arr = JSONArray()
        items.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("url", r.url)
                put("title", r.title)
                put("home", r.isHome)
                put("scrollX", r.scrollX)
                put("scrollY", r.scrollY)
                put("private", r.isPrivate)
                put("videoTimeSec", r.videoTimeSec)
                put("containerId", r.containerId)
            })
        }
        prefs.edit()
            .putString("session_tabs_json", arr.toString())
            .putInt("session_active_idx", activeIndex)
            .commit()
    }

    fun getSessionTabRecords(): List<SavedTabRecord> {
        val raw = prefs.getString("session_tabs_json", "[]") ?: "[]"
        val out = mutableListOf<SavedTabRecord>()
        try {
            val arr = JSONArray(raw)
            val usedIds = mutableSetOf<Long>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                var tid = obj.optLong("id", 0L)
                if (tid <= 0L || !usedIds.add(tid)) {
                    tid = System.nanoTime() + i
                    usedIds.add(tid)
                }
                val u = obj.optString("url", "")
                val h = obj.optBoolean("home", u.isBlank())
                val t = obj.optString("title", if (h) "New Tab" else u)
                val sx = obj.optInt("scrollX", 0).coerceAtLeast(0)
                val sy = obj.optInt("scrollY", 0).coerceAtLeast(0)
                val priv = obj.optBoolean("private", true)
                val vt = obj.optDouble("videoTimeSec", 0.0).let { if (it.isNaN() || it < 0.0) 0.0 else it }
                val cid = obj.optString("containerId", "")
                out.add(SavedTabRecord(tid, u, t, h, sx, sy, priv, vt, cid))
            }
        } catch (_: Exception) {}
        return out
    }

    fun saveSessionTabs(items: List<Pair<String, Boolean>>, activeIndex: Int) {
        val arr = JSONArray()
        items.forEachIndexed { idx, (u, isHome) ->
            arr.put(JSONObject().apply {
                put("id", System.nanoTime() + idx)
                put("url", u)
                put("title", if (isHome) "New Tab" else u)
                put("home", isHome)
                put("scrollX", 0)
                put("scrollY", 0)
                put("private", true)
            })
        }
        prefs.edit()
            .putString("session_tabs_json", arr.toString())
            .putInt("session_active_idx", activeIndex)
            .commit()
    }

    fun getSessionTabs(): List<Pair<String, Boolean>> {
        return getSessionTabRecords().map { it.url to it.isHome }
    }

    fun getSessionActiveIndex(): Int = prefs.getInt("session_active_idx", 0)

    fun clearSessionTabs() {
        prefs.edit()
            .remove("session_tabs_json")
            .remove("session_active_idx")
            .commit()
    }

    fun getDownloads(): MutableList<DownloadRecord> {
        val raw = prefs.getString("downloads_v3_json", "[]") ?: "[]"
        val list = mutableListOf<DownloadRecord>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(
                DownloadRecord(
                    id = obj.getString("id"),
                    title = obj.getString("title"),
                    url = obj.getString("url"),
                    mimeType = obj.optString("mime", "application/octet-stream"),
                    uriString = obj.optString("uri", ""),
                    status = obj.optString("status", "Completed"),
                    progress = obj.optInt("progress", 100),
                    bytesDownloaded = obj.optLong("bytes", 0L),
                    totalBytes = obj.optLong("total", 0L),
                    isPaused = obj.optBoolean("paused", false),
                    isDone = obj.optBoolean("done", false),
                    timestamp = obj.getLong("ts"),
                    pageUrl = obj.optString("pageUrl", ""),
                    audioUrl = obj.optString("audioUrl", "")
                )
            )
        }
        return list
    }

    @Synchronized
    fun upsertDownload(record: DownloadRecord) {
        val list = getDownloads()
        val idx = list.indexOfFirst { it.id == record.id }
        if (idx >= 0) {
            list[idx] = record
        } else {
            list.add(0, record)
        }
        val arr = JSONArray()
        list.take(50).forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("title", r.title)
                put("url", r.url)
                put("mime", r.mimeType)
                put("uri", r.uriString)
                put("status", r.status)
                put("progress", r.progress)
                put("bytes", r.bytesDownloaded)
                put("total", r.totalBytes)
                put("paused", r.isPaused)
                put("done", r.isDone)
                put("ts", r.timestamp)
                put("pageUrl", r.pageUrl)
                put("audioUrl", r.audioUrl)
            })
        }
        prefs.edit().putString("downloads_v3_json", arr.toString()).apply()
    }

    @Synchronized
    fun removeDownload(id: String) {
        val list = getDownloads().filterNot { it.id == id }
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("title", r.title)
                put("url", r.url)
                put("mime", r.mimeType)
                put("uri", r.uriString)
                put("status", r.status)
                put("progress", r.progress)
                put("bytes", r.bytesDownloaded)
                put("total", r.totalBytes)
                put("paused", r.isPaused)
                put("done", r.isDone)
                put("ts", r.timestamp)
                put("pageUrl", r.pageUrl)
                put("audioUrl", r.audioUrl)
            })
        }
        prefs.edit().putString("downloads_v3_json", arr.toString()).apply()
    }

    var admobRewardedId: String
        get() = prefs.getString("admob_rewarded_id", "") ?: ""
        set(value) = prefs.edit().putString("admob_rewarded_id", value.trim()).apply()

    var geckoEngineDefault: Boolean
        get() = prefs.getBoolean("gecko_engine_default", false)
        set(value) = prefs.edit().putBoolean("gecko_engine_default", value).apply()

    var admobInterstitialId: String
        get() = prefs.getString("admob_interstitial_id", "") ?: ""
        set(value) = prefs.edit().putString("admob_interstitial_id", value.trim()).apply()

    var wifiOnlyDownloads: Boolean
        get() = prefs.getBoolean("wifi_only_downloads", false)
        set(value) = prefs.edit().putBoolean("wifi_only_downloads", value).apply()

    var smartClipboardDownload: Boolean
        get() = prefs.getBoolean("smart_clipboard_download", true)
        set(value) = prefs.edit().putBoolean("smart_clipboard_download", value).apply()

    var lastClipboardPromptUrl: String
        get() = prefs.getString("last_clipboard_prompt_url", "") ?: ""
        set(value) = prefs.edit().putString("last_clipboard_prompt_url", value).apply()

    fun saveAllDownloads(list: List<DownloadRecord>) {
        val arr = JSONArray()
        list.forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("title", d.title)
                    .put("url", d.url)
                    .put("mimeType", d.mimeType)
                    .put("uriString", d.uriString)
                    .put("status", d.status)
                    .put("progress", d.progress)
                    .put("bytesDownloaded", d.bytesDownloaded)
                    .put("totalBytes", d.totalBytes)
                    .put("isPaused", d.isPaused)
                    .put("isDone", d.isDone)
                    .put("timestamp", d.timestamp)
                    .put("pageUrl", d.pageUrl)
                    .put("audioUrl", d.audioUrl)
            )
        }
        prefs.edit().putString("downloads_v3_json", arr.toString()).apply()
    }

    fun clearDownloads() {
        prefs.edit().putString("downloads_v3_json", "[]").apply()
    }
}
