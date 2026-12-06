package com.shersha.browser

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

object AdBlocker {

    private val blockedHosts = hashSetOf(
        "doubleclick.net", "adservice.google.com", "googlesyndication.com",
        "googleadservices.com", "google-analytics.com", "googletagmanager.com",
        "googletagservices.com", "pagead2.googlesyndication.com",
        "adnxs.com", "ads.yahoo.com", "advertising.com", "admob.com",
        "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
        "scorecardresearch.com", "quantserve.com", "pubmatic.com",
        "rubiconproject.com", "openx.net", "casalemedia.com",
        "amazon-adsystem.com", "media.net", "moatads.com",
        "facebook.net", "connect.facebook.net", "pixel.facebook.com",
        "analytics.twitter.com", "ads-twitter.com", "ads.linkedin.com",
        "hotjar.com", "mixpanel.com", "segment.io", "segment.com",
        "amplitude.com", "appsflyer.com", "branch.io", "adjust.com",
        "chartbeat.com", "newrelic.com", "sentry.io", "bugsnag.com",
        "propellerads.com", "popads.net", "popcash.net", "adsterra.com",
        "exoclick.com", "juicyads.com", "mgid.com", "revcontent.com",
        "zedo.com", "bidswitch.net", "smartadserver.com", "yieldmo.com",
        "2mdn.net", "doubleverify.com", "adsafeprotected.com", "adroll.com",
        "buysellads.com", "carbonads.com", "inmobi.com", "applovin.com",
        "vungle.com", "adcolony.com", "hilltopads.net", "a-ads.com",
        "trafficjunky.net", "onclickalgo.com"
    )

    private val blockedKeywords = listOf(
        "/ads/", "/adserver", "/pagead/", "/get_midroll_",
        "/popunder", "doubleclick", "googlesyndication", "adsystem",
        "analytics.js", "gtag/js", "fbevents.js", "pagead/viewthroughconversion"
    )

    private val whitelistedHosts = hashSetOf(
        "admob.google.com", "apps.admob.com", "adssettings.google.com"
    )

    fun isBlocked(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        val host = try {
            Uri.parse(lower).host ?: ""
        } catch (_: Exception) {
            ""
        }

        if (host.isNotEmpty()) {
            if (whitelistedHosts.contains(host)) return false
            if (blockedHosts.contains(host)) return true
            val parts = host.split(".")
            for (i in 1 until parts.size - 1) {
                val parent = parts.subList(i, parts.size).joinToString(".")
                if (blockedHosts.contains(parent)) return true
            }
        }

        return blockedKeywords.any { lower.contains(it) }
    }

    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            ByteArrayInputStream(ByteArray(0))
        )
    }

    const val COSMETIC_HIDE_JS = "" +
        "(function(){" +
        "try{" +
        "if(navigator){try{Object.defineProperty(navigator,'doNotTrack',{get:function(){return '1';}});}catch(e){}}" +
        "if(!document.getElementById('__shershaAdStyle')){" +
        "  var st=document.createElement('style');" +
        "  st.id='__shershaAdStyle';" +
        "  st.textContent='[id*=google_ads],[class*=adsbygoogle],ins.adsbygoogle,[id^=ad_],[id^=ad-],[class*=-ad-],div[data-ad],[class*=ad-banner],[id*=taboola],[id*=outbrain],iframe[src*=doubleclick],iframe[src*=googlesyndication],ytd-ad-slot-renderer,ytm-ad-slot-renderer,ytm-companion-slot-renderer,ytm-promoted-sparkles-web-renderer,ytd-promoted-sparkles-web-renderer,.ytp-ad-overlay-container,ytm-mealbar-promo-renderer,ytm-open-app-dialog{display:none!important;}';" +
        "  (document.head||document.documentElement).appendChild(st);" +
        "}" +
        "if(!window.__shershaAdSkipper){" +
        "  window.__shershaAdSkipper=setInterval(function(){" +
        "    try{" +
        "      var skip=document.querySelector('.ytp-ad-skip-button,.ytp-skip-ad-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-text');" +
        "      if(skip){skip.click();}" +
        "      var ad=document.querySelector('.ad-showing video');" +
        "      if(ad){ad.muted=true;ad.playbackRate=16.0;if(isFinite(ad.duration)&&ad.duration>1&&ad.currentTime<ad.duration-0.3){ad.currentTime=ad.duration-0.2;}}" +
        "    }catch(e){}" +
        "  },1000);" +
        "}" +
        "}catch(e){}})();"
}
