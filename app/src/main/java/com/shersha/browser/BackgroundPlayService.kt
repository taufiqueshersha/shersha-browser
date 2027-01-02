package com.shersha.browser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.MutableContextWrapper
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat

object MediaKeepAlive {
    val activeTabs = mutableListOf<BrowserTab>()
    var activeIndex: Int = -1
}

class BackgroundPlayService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var isPlaying = true
    private var currentTitle = "Shersha Background Audio"
    private val mainHandler = Handler(Looper.getMainLooper())

    companion object {
        const val CHANNEL_ID = "shersha_bg_play"
        const val NOTIF_ID = 1001
        const val ACTION_PREV = "com.shersha.browser.BG_PREV"
        const val ACTION_PLAY_PAUSE = "com.shersha.browser.BG_PLAY_PAUSE"
        const val ACTION_NEXT = "com.shersha.browser.BG_NEXT"
        const val ACTION_STOP = "com.shersha.browser.STOP_BG_PLAY"

        fun start(context: Context, title: String = "Media playing in background") {
            try {
                val intent = Intent(context, BackgroundPlayService::class.java).apply {
                    putExtra("title", title)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {}
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BackgroundPlayService::class.java))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                MediaKeepAlive.activeTabs.forEach { it.webView.destroy() }
                MediaKeepAlive.activeTabs.clear()
                MediaKeepAlive.activeIndex = -1
                releaseLocks()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PREV -> {
                runWebJs("var v=document.querySelector('video,audio');var p=document.querySelector('.ytp-prev-button,button[aria-label*=Previous],a[aria-label*=Previous]');if(v&&v.currentTime>8){v.currentTime=Math.max(0,v.currentTime-15);}else if(p){p.click();}else if(window.history.length>1){window.history.back();}else if(v){v.currentTime=0;}")
                scheduleTitleSync()
                return START_STICKY
            }
            ACTION_PLAY_PAUSE -> {
                isPlaying = !isPlaying
                if (isPlaying) {
                    runWebJs("window.__shershaForcePause=false;var v=document.querySelector('video,audio');if(v){v.muted=false;v.play().catch(function(){});}")
                } else {
                    runWebJs("window.__shershaForcePause=true;var v=document.querySelector('video,audio');if(v)v.pause();")
                }
                refreshNotification()
                return START_STICKY
            }
            ACTION_NEXT -> {
                runWebJs("var n=document.querySelector('.ytp-next-button,a.ytp-next-button,button[aria-label*=Next],a[aria-label*=Next],ytm-playlist-panel-video-renderer[selected]+ytm-playlist-panel-video-renderer a,ytm-compact-autoplay-renderer a');if(n){n.click();}else{var v=document.querySelector('video,audio');if(v)v.currentTime+=15;}")
                scheduleTitleSync()
                return START_STICKY
            }
        }

        acquireLocks()
        createChannel()
        isPlaying = true
        currentTitle = intent?.getStringExtra("title") ?: "Shersha Background Audio"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    buildNotification(currentTitle),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIF_ID, buildNotification(currentTitle))
            }
        } catch (_: Throwable) {
            releaseLocks()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun runWebJs(js: String) {
        mainHandler.post {
            val tab = MediaKeepAlive.activeTabs.getOrNull(MediaKeepAlive.activeIndex)
            tab?.webView?.let { wv ->
                wv.onResume()
                wv.resumeTimers()
                wv.evaluateJavascript(js, null)
            }
        }
    }

    private fun refreshNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(currentTitle))
    }

    private fun scheduleTitleSync() {
        refreshNotification()
        mainHandler.postDelayed({
            val tab = MediaKeepAlive.activeTabs.getOrNull(MediaKeepAlive.activeIndex)
            val t = tab?.webView?.title
            if (!t.isNullOrBlank()) {
                currentTitle = t
                refreshNotification()
            }
        }, 1600)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShershaBrowser::BgPlayLock")
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(4 * 60 * 60 * 1000L)
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ShershaBrowser::BgWifiLock")
        }
        if (wifiLock?.isHeld == false) {
            wifiLock?.acquire()
        }
    }

    private fun releaseLocks() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Throwable) {}
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    private fun actionPending(action: String, reqCode: Int): PendingIntent {
        val i = Intent(this, BackgroundPlayService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this, reqCode, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(title: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("Shersha Browser • Background Audio")
            .setContentText(title)
            .setContentIntent(openPending)
            .addAction(0, "⏮ Prev", actionPending(ACTION_PREV, 10))
            .addAction(0, if (isPlaying) "⏸ Pause" else "▶ Play", actionPending(ACTION_PLAY_PAUSE, 11))
            .addAction(0, "⏭ Next", actionPending(ACTION_NEXT, 12))
            .addAction(0, "⏹ Stop", actionPending(ACTION_STOP, 13))
            .setOngoing(true)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Shersha Background Play",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
