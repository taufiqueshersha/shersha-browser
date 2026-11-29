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
        "zedo.com", "bidswitch.net", "smartadserver.com", "yieldmo.com"
    )

    private val blockedKeywords = listOf(
        "/ads/", "/adserver", "/pagead/", "/ptracking", "/api/stats/ads",
        "/popunder", "doubleclick", "googlesyndication", "adsystem",
        "analytics.js", "gtag/js", "fbevents.js", "ad_type="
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
        "var sel='[id*=google_ads],[class*=adsbygoogle],[class*=ad-banner],[id*=taboola],[id*=outbrain],iframe[src*=doubleclick],iframe[src*=googlesyndication],ytd-ad-slot-renderer,ytm-promoted-sparkles-web-renderer,.ytp-ad-overlay-container';" +
        "var els=document.querySelectorAll(sel);" +
        "for(var i=0;i<els.length;i++){els[i].style.setProperty('display','none','important');}" +
        "if(!window.__shershaAdSkipper){" +
        "  window.__shershaAdSkipper=setInterval(function(){" +
        "    try{" +
        "      var skip=document.querySelector('.ytp-ad-skip-button,.ytp-skip-ad-button,.ytp-ad-skip-button-modern');" +
        "      if(skip){skip.click();}" +
        "      var ad=document.querySelector('.ad-showing video');" +
        "      if(ad&&isFinite(ad.duration)&&ad.duration>0){ad.muted=true;ad.currentTime=ad.duration;}" +
        "    }catch(e){}" +
        "  },700);" +
        "}" +
        "}catch(e){}})();"
}
