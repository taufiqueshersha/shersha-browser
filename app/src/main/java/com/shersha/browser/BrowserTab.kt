package com.shersha.browser

import android.webkit.WebView

data class BrowserTab(
    val id: Long = System.currentTimeMillis(),
    val webView: WebView,
    var title: String = "New Tab",
    var url: String = "",
    var isPrivate: Boolean = true,
    var isHome: Boolean = true,
    var isOfflineGame: Boolean = false,
    var autoOfflineTriggered: Boolean = false,
    var lastOnlineUrl: String = "",
    var blockedCount: Int = 0,
    var isMediaPlaying: Boolean = false,
    val detectedVideos: MutableList<DetectedVideo> = mutableListOf()
)
