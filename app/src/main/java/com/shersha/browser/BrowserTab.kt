package com.shersha.browser

import android.webkit.WebView
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

data class BrowserTab(
    var id: Long = System.nanoTime(),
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
    val detectedVideos: MutableList<DetectedVideo> = mutableListOf(),
    var isGeckoMode: Boolean = false,
    var geckoView: GeckoView? = null,
    var geckoSession: GeckoSession? = null,
    var geckoCanGoBack: Boolean = false,
    var geckoCanGoForward: Boolean = false,
    var isVault: Boolean = false,
    var savedScrollX: Int = 0,
    var savedScrollY: Int = 0,
    var needsStateRestore: Boolean = false,
    var lastVideoTimeSec: Double = 0.0,
    var geckoSavedState: GeckoSession.SessionState? = null,
    var containerId: String = ""
)
