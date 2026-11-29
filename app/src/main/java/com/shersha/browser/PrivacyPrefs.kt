package com.shersha.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class DownloadRecord(
    val id: Long,
    val title: String,
    val url: String,
    val timestamp: Long
)

class PrivacyPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("shersha_prefs", Context.MODE_PRIVATE)

    var shieldsEnabled: Boolean
        get() = prefs.getBoolean("shields_enabled", true)
        set(value) = prefs.edit().putBoolean("shields_enabled", value).apply()

    var httpsOnly: Boolean
        get() = prefs.getBoolean("https_only", true)
        set(value) = prefs.edit().putBoolean("https_only", value).apply()

    var blockThirdPartyCookies: Boolean
        get() = prefs.getBoolean("block_3p_cookies", true)
        set(value) = prefs.edit().putBoolean("block_3p_cookies", value).apply()

    var clearOnExit: Boolean
        get() = prefs.getBoolean("clear_on_exit", true)
        set(value) = prefs.edit().putBoolean("clear_on_exit", value).apply()

    var forceDarkPages: Boolean
        get() = prefs.getBoolean("force_dark", true)
        set(value) = prefs.edit().putBoolean("force_dark", value).apply()

    var desktopMode: Boolean
        get() = prefs.getBoolean("desktop_mode", false)
        set(value) = prefs.edit().putBoolean("desktop_mode", value).apply()

    var backgroundPlayEnabled: Boolean
        get() = prefs.getBoolean("background_play", true)
        set(value) = prefs.edit().putBoolean("background_play", value).apply()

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

    fun getDownloads(): MutableList<DownloadRecord> {
        val raw = prefs.getString("downloads_json", "[]") ?: "[]"
        val list = mutableListOf<DownloadRecord>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(
                DownloadRecord(
                    id = obj.getLong("id"),
                    title = obj.getString("title"),
                    url = obj.getString("url"),
                    timestamp = obj.getLong("ts")
                )
            )
        }
        return list
    }

    fun addDownload(record: DownloadRecord) {
        val list = getDownloads()
        list.add(0, record)
        val arr = JSONArray()
        list.take(50).forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("title", r.title)
                put("url", r.url)
                put("ts", r.timestamp)
            })
        }
        prefs.edit().putString("downloads_json", arr.toString()).apply()
    }

    fun clearDownloads() {
        prefs.edit().putString("downloads_json", "[]").apply()
    }
}
