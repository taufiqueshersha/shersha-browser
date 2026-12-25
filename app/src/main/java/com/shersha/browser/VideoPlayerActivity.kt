package com.shersha.browser

import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs

class VideoPlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var controlsOverlay: FrameLayout
    private lateinit var hudText: TextView
    private lateinit var unlockBtn: TextView
    private lateinit var btnPlayPause: ImageButton
    private lateinit var tvPos: TextView
    private lateinit var tvDur: TextView
    private lateinit var tvSubMeta: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var btnSpeed: TextView
    private lateinit var btnAspect: TextView
    private lateinit var btnLoop: TextView
    private lateinit var btnBoost: TextView
    private lateinit var btnSleep: TextView
    private var zoomScale = 1.0f
    private var isMuted = false
    private var abPointA = -1L
    private var abPointB = -1L
    private var abRunnable: Runnable? = null
    private var currentUriStr = ""
    private var playlistUris = mutableListOf<String>()
    private var playlistTitles = mutableListOf<String>()
    private var playlistIndex = -1
    private var lastPosSaveMs = 0L
    private var resumeAppliedForUri = ""
    private var titleViewRef: TextView? = null

    private var isLocked = false
    private var controlsVisible = true
    private var speedIdx = 2
    private val speeds = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    private var aspectIdx = 0
    private val aspectModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_FILL,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH,
        AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
    )
    private val aspectLabels = arrayOf("Fit", "Fill", "Zoom", "16:9", "4:3")
    private var loopMode = 0 // 0=OFF, 1=ONE, 2=ALL
    private var boostEnabled = false
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var sleepMinutes = 0
    private var nightModeEnabled = false
    private var autoOriented = false
    private var userRotatedManually = false
    private lateinit var nightOverlay: View
    private var mediaTitle = "Shersha Player"

    private val handler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { setControlsVisible(false) }
    private val hudHideRunnable = Runnable { hudText.visibility = View.GONE }
    private val unlockHideRunnable = Runnable { unlockBtn.visibility = View.GONE }
    private val sleepRunnable = Runnable {
        player?.pause()
        Toast.makeText(this, "Sleep timer complete — playback paused", Toast.LENGTH_LONG).show()
        sleepMinutes = 0
        btnSleep.text = "⏱ Sleep"
    }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            val dur = p.duration.coerceAtLeast(0L)
            val pos = p.currentPosition.coerceAtLeast(0L)
            if (dur > 0L) {
                seekBar.max = 1000
                seekBar.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                tvPos.text = formatTime(pos)
                tvDur.text = formatTime(dur)
            }
            btnPlayPause.setImageResource(
                if (p.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            )
            val vs = p.videoSize
            if (vs.width > 0 && vs.height > 0) {
                tvSubMeta.text = "SHERSHA PLAYER • ${vs.width}×${vs.height} • ${speeds[speedIdx]}x"
            }
            handler.postDelayed(this, 400)
        }
    }

    private fun makeUnicornPill(strokeHex: String = "#7C3AED", bgHex: String = "#CC141830", radius: Float = 28f): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = radius
            setStroke(2, Color.parseColor(strokeHex))
        }
    }

    private fun makeUnicornButtonCircle(): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#7C3AED"), Color.parseColor("#EC4899"), Color.parseColor("#06B6D4"))
        ).apply {
            shape = GradientDrawable.OVAL
        }
    }

    private fun makeChip(label: String, strokeHex: String = "#4C3AED"): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            background = makeUnicornPill(strokeHex, "#B313172B", 36f)
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(8, 0, 8, 0) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val ctrl = WindowInsetsControllerCompat(window, window.decorView)
        ctrl.hide(WindowInsetsCompat.Type.systemBars())
        ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        val uriStr = intent.getStringExtra("video_uri") ?: intent.dataString ?: run {
            finish(); return
        }
        mediaTitle = intent.getStringExtra("video_title") ?: "Shersha Player"

        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#05070E")) }

        playerView = PlayerView(this).apply {
            useController = false
            keepScreenOn = true
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        root.addView(playerView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        nightOverlay = View(this).apply {
            setBackgroundColor(Color.argb(110, 18, 10, 0))
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        root.addView(nightOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        controlsOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#44090B14"))
        }

        // Top Unicorn Glass Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#E6090B14"), Color.parseColor("#00090B14"))
            )
            setPadding(24, 34, 24, 24)
        }

        val btnBack = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Color.WHITE)
            background = makeUnicornPill("#4C3AED", "#9915192E", 32f)
            setPadding(18, 18, 18, 18)
            setOnClickListener { finish() }
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 0, 12, 0)
        }
        val tvTitle = TextView(this).apply {
            text = mediaTitle
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        titleViewRef = tvTitle
        tvSubMeta = TextView(this).apply {
            text = "SHERSHA PLAYER • PRO ENGINE"
            setTextColor(Color.parseColor("#06B6D4"))
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
        }
        titleCol.addView(tvTitle)
        titleCol.addView(tvSubMeta)

        val btnPip = makeChip("📺 PiP", "#06B6D4").apply {
            setOnClickListener { enterPip() }
        }
        val btnTracksTop = makeChip("💬 Tracks", "#EC4899").apply {
            setOnClickListener { showTrackDialog() }
        }

        topBar.addView(btnBack)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(btnTracksTop)
        topBar.addView(btnPip)
        controlsOverlay.addView(topBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))

        // Bottom Unicorn Glass Control Dock
        val bottomBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.parseColor("#F0090B14"), Color.parseColor("#B3090B14"), Color.parseColor("#00090B14"))
            )
            setPadding(24, 24, 24, 28)
        }

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvPos = TextView(this).apply {
            text = "00:00"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
        }
        tvDur = TextView(this).apply {
            text = "00:00"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
        }
        seekBar = SeekBar(this).apply {
            val bgTrack = GradientDrawable().apply {
                setColor(Color.parseColor("#33FFFFFF"))
                cornerRadius = 8f
            }
            val progGradient = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#7C3AED"), Color.parseColor("#EC4899"), Color.parseColor("#06B6D4"))
            ).apply { cornerRadius = 8f }
            progressDrawable = LayerDrawable(arrayOf(
                bgTrack,
                ClipDrawable(progGradient, Gravity.LEFT, ClipDrawable.HORIZONTAL)
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#06B6D4"))
                setStroke(3, Color.WHITE)
                setSize(28, 28)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val p = player ?: return
                    if (fromUser && p.duration > 0) {
                        val target = (p.duration * progress) / 1000L
                        p.seekTo(target)
                        tvPos.text = formatTime(target)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { handler.removeCallbacks(hideRunnable) }
                override fun onStopTrackingTouch(sb: SeekBar?) { scheduleHide() }
            })
        }
        timeRow.addView(tvPos)
        timeRow.addView(seekBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(16, 0, 16, 0)
        })
        timeRow.addView(tvDur)
        bottomBox.addView(timeRow)

        // Professional Main Transport Row: [⏮ Prev] [⟲ -10s] [▶/⏸] [⟳ +10s] [Next ⏭]
        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 14, 0, 16)
        }
        val btnPrevMain = makeChip("⏮ Prev", "#0EA5E9").apply {
            setOnClickListener {
                playAdjacentVideo(-1)
                scheduleHide()
            }
        }
        val btnRew = makeChip("⟲ -10s", "#3B2F6B").apply {
            setOnClickListener { seekBy(-10_000L) }
        }
        btnPlayPause = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_media_pause)
            setColorFilter(Color.WHITE)
            background = makeUnicornButtonCircle()
            layoutParams = LinearLayout.LayoutParams(132, 132).apply { setMargins(20, 0, 20, 0) }
            setOnClickListener {
                val p = player ?: return@setOnClickListener
                if (p.isPlaying) p.pause() else p.play()
                scheduleHide()
            }
        }
        val btnFwd = makeChip("⟳ +10s", "#3B2F6B").apply {
            setOnClickListener { seekBy(10_000L) }
        }
        val btnNextMain = makeChip("Next ⏭", "#0EA5E9").apply {
            setOnClickListener {
                playAdjacentVideo(1)
                scheduleHide()
            }
        }
        val btnLock = makeChip("🔒 Lock", "#7C3AED").apply {
            setOnClickListener {
                isLocked = true
                setControlsVisible(false)
                unlockBtn.visibility = View.VISIBLE
                handler.removeCallbacks(unlockHideRunnable)
                handler.postDelayed(unlockHideRunnable, 3000L)
                showHud("🔒 Screen Locked")
            }
        }
        btnLoop = makeChip("🔁 Loop", "#3B2F6B").apply {
            setOnClickListener {
                loopMode = (loopMode + 1) % 3
                when (loopMode) {
                    1 -> {
                        player?.repeatMode = Player.REPEAT_MODE_ONE
                        background = makeUnicornPill("#10B981", "#B313172B", 36f)
                        text = "🔁 Loop One"
                        showHud("🔁 Repeat One ON")
                    }
                    2 -> {
                        player?.repeatMode = Player.REPEAT_MODE_OFF
                        background = makeUnicornPill("#38BDF8", "#B313172B", 36f)
                        text = "🔁 Loop All"
                        showHud("🔁 Repeat All ON")
                    }
                    else -> {
                        player?.repeatMode = Player.REPEAT_MODE_OFF
                        background = makeUnicornPill("#3B2F6B", "#B313172B", 36f)
                        text = "🔁 Loop"
                        showHud("🔁 Repeat OFF")
                    }
                }
                scheduleHide()
            }
        }
        transportRow.addView(btnPrevMain)
        transportRow.addView(btnRew)
        transportRow.addView(btnPlayPause)
        transportRow.addView(btnFwd)
        transportRow.addView(btnNextMain)
        bottomBox.addView(transportRow)

        // Scrollable Shersha Player Tools Row
        val toolsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val toolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, 4, 4, 0)
        }

        btnSpeed = makeChip("⚡ 1.0x", "#EC4899").apply {
            setOnClickListener {
                speedIdx = (speedIdx + 1) % speeds.size
                val spd = speeds[speedIdx]
                player?.playbackParameters = PlaybackParameters(spd)
                text = "⚡ ${spd}x"
                showHud("⚡ Speed ${spd}x")
                scheduleHide()
            }
        }
        btnAspect = makeChip("⛶ Fit", "#06B6D4").apply {
            setOnClickListener {
                aspectIdx = (aspectIdx + 1) % aspectModes.size
                playerView.resizeMode = aspectModes[aspectIdx]
                text = "⛶ ${aspectLabels[aspectIdx]}"
                showHud("⛶ ${aspectLabels[aspectIdx]}")
                scheduleHide()
            }
        }
        btnBoost = makeChip("🎚 Boost", "#F59E0B").apply {
            setOnClickListener {
                boostEnabled = !boostEnabled
                try {
                    loudnessEnhancer?.enabled = boostEnabled
                    loudnessEnhancer?.setTargetGain(if (boostEnabled) 1200 else 0)
                } catch (_: Exception) {}
                background = makeUnicornPill(if (boostEnabled) "#F59E0B" else "#4C3AED", "#B313172B", 36f)
                text = if (boostEnabled) "🎚 Boost ON" else "🎚 Boost"
                showHud(if (boostEnabled) "🎚 Shersha Audio Boost +200%" else "🎚 Audio Boost OFF")
                scheduleHide()
            }
        }
        val btnBgAudio = makeChip("🎧 BG Play", "#7C3AED").apply {
            setOnClickListener {
                BackgroundPlayService.start(applicationContext, mediaTitle)
                Toast.makeText(this@VideoPlayerActivity, "Background Audio Active", Toast.LENGTH_SHORT).show()
                moveTaskToBack(true)
            }
        }
        btnSleep = makeChip("⏱ Sleep", "#4C3AED").apply {
            setOnClickListener { showSleepTimerDialog() }
        }
        val btnNight = makeChip("🌙 Night", "#334155").apply {
            setOnClickListener {
                nightModeEnabled = !nightModeEnabled
                nightOverlay.visibility = if (nightModeEnabled) View.VISIBLE else View.GONE
                text = if (nightModeEnabled) "☀ Normal" else "🌙 Night"
                showHud(if (nightModeEnabled) "Night Mode ON" else "Normal Mode")
            }
        }
        val btnRotate = makeChip("⟳ Rotate", "#06B6D4").apply {
            setOnClickListener {
                userRotatedManually = true
                requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
                scheduleHide()
            }
        }

        toolsRow.addView(btnSpeed)
        toolsRow.addView(btnAspect)
        toolsRow.addView(btnBoost)
        toolsRow.addView(btnBgAudio)
        val btnMute = makeChip("🔊 Sound", "#0EA5E9").apply {
            setOnClickListener {
                val p = player ?: return@setOnClickListener
                isMuted = !isMuted
                p.volume = if (isMuted) 0f else 1f
                text = if (isMuted) "🔇 Muted" else "🔊 Sound"
                showHud(if (isMuted) "🔇 Audio Muted" else "🔊 Sound ON")
                scheduleHide()
            }
        }
        val btnAb = makeChip("A→B Repeat", "#A855F7").apply {
            setOnClickListener {
                val p = player ?: return@setOnClickListener
                when {
                    abPointA < 0L -> {
                        abPointA = p.currentPosition
                        abPointB = -1L
                        text = "A: ${formatTime(abPointA)}"
                        showHud("🔁 A set: ${formatTime(abPointA)}")
                    }
                    abPointB < 0L -> {
                        val pos = p.currentPosition
                        if (pos <= abPointA + 1000L) {
                            showHud("Tap B after A (+1s)")
                            return@setOnClickListener
                        }
                        abPointB = pos
                        text = "${formatTime(abPointA)}→${formatTime(abPointB)}"
                        showHud("🔁 A-B Loop: ${formatTime(abPointA)} → ${formatTime(abPointB)}")
                        abRunnable?.let { handler.removeCallbacks(it) }
                        val r = object : Runnable {
                            override fun run() {
                                val pl = player
                                if (pl != null && abPointA >= 0L && abPointB > abPointA) {
                                    if (pl.currentPosition >= abPointB) {
                                        pl.seekTo(abPointA)
                                    }
                                    handler.postDelayed(this, 250L)
                                }
                            }
                        }
                        abRunnable = r
                        handler.post(r)
                    }
                    else -> {
                        abPointA = -1L
                        abPointB = -1L
                        abRunnable?.let { handler.removeCallbacks(it) }
                        text = "A→B Repeat"
                        showHud("A-B Repeat OFF")
                    }
                }
                scheduleHide()
            }
        }
        val btnZoomReset = makeChip("🔍 100%", "#10B981").apply {
            setOnClickListener {
                zoomScale = 1.0f
                playerView.scaleX = 1.0f
                playerView.scaleY = 1.0f
                playerView.translationX = 0f
                playerView.translationY = 0f
                showHud("🔍 Zoom 100% (Reset)")
                scheduleHide()
            }
        }
        val btnRestartVid = makeChip("↺ 0:00", "#F59E0B").apply {
            setOnClickListener {
                player?.let {
                    it.seekTo(0L)
                    it.playWhenReady = true
                    savePlaybackPosition(true)
                    showHud("↺ Restarted 00:00")
                }
                scheduleHide()
            }
        }
        toolsRow.addView(btnLock)
        toolsRow.addView(btnLoop)
        toolsRow.addView(btnRestartVid)
        toolsRow.addView(btnMute)
        toolsRow.addView(btnAb)
        toolsRow.addView(btnZoomReset)
        toolsRow.addView(btnSleep)
        toolsRow.addView(btnNight)
        toolsRow.addView(btnRotate)
        toolsScroll.addView(toolsRow)
        bottomBox.addView(toolsScroll)

        controlsOverlay.addView(bottomBox, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))

        root.addView(controlsOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Center Unicorn HUD Pill
        hudText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            background = makeUnicornPill("#EC4899", "#DD141830", 36f)
            setPadding(36, 20, 36, 20)
            visibility = View.GONE
        }
        root.addView(hudText, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))

        // Floating Unlock Button
        unlockBtn = TextView(this).apply {
            text = "🔓 Unlock"
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            background = makeUnicornPill("#EC4899", "#CC141830", 36f)
            setPadding(28, 14, 28, 14)
            visibility = View.GONE
            setOnClickListener {
                isLocked = false
                handler.removeCallbacks(unlockHideRunnable)
                visibility = View.GONE
                setControlsVisible(true)
                showHud("🔓 Unlocked")
            }
        }
        root.addView(unlockBtn, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply { setMargins(24, 48, 24, 24) })

        currentUriStr = uriStr
        buildPlaylistFor(Uri.parse(uriStr))
        setContentView(root)
        setupGestures(root)
        initPlayer(Uri.parse(uriStr))
    }

    private fun initPlayer(uri: Uri) {
        val renderersFactory = androidx.media3.exoplayer.DefaultRenderersFactory(this)
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val exo = ExoPlayer.Builder(this, renderersFactory).build().apply {
            setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
        }
        player = exo
        playerView.player = exo
        exo.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (!autoOriented && !userRotatedManually && videoSize.width > 0 && videoSize.height > 0) {
                    autoOriented = true
                    requestedOrientation = if (videoSize.width >= videoSize.height) {
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    }
                }
            }
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                try {
                    loudnessEnhancer?.release()
                    loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                        enabled = boostEnabled
                        setTargetGain(if (boostEnabled) 1200 else 0)
                    }
                } catch (_: Exception) {}
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    if (currentUriStr.isNotEmpty() && resumeAppliedForUri != currentUriStr) {
                        resumeAppliedForUri = currentUriStr
                        val savedMs = getSavedPlaybackPosition(currentUriStr)
                        val durMs = exo.duration
                        if (savedMs > 2000L && (durMs <= 0L || savedMs < durMs - 4000L)) {
                            exo.seekTo(savedMs)
                            showHud("▶ Resumed ${formatTime(savedMs)}")
                        }
                    }
                } else if (playbackState == Player.STATE_ENDED) {
                    clearSavedPlaybackPosition(currentUriStr)
                    if (loopMode != 1) {
                        if (playlistIndex >= 0 && playlistIndex < playlistUris.size - 1) {
                            playAdjacentVideo(1)
                        } else if (loopMode == 2 && playlistUris.isNotEmpty()) {
                            playAdjacentVideo(-playlistIndex)
                        }
                    }
                }
            }
        })
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
        exo.playWhenReady = true
        handler.post(progressRunnable)
        scheduleHide()
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val vs = player?.videoSize
                val ratio = if (vs != null && vs.width > 0 && vs.height > 0) {
                    Rational(vs.width, vs.height)
                } else Rational(16, 9)
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder().setAspectRatio(ratio).build()
                )
            } catch (_: Exception) {
                Toast.makeText(this, "PiP not supported on this device", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, "PiP requires Android 8.0+", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        controlsOverlay.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        if (!isInPictureInPictureMode) scheduleHide()
    }

    private fun showSleepTimerDialog() {
        val options = arrayOf("Off", "15 Minutes", "30 Minutes", "45 Minutes", "60 Minutes")
        val mins = intArrayOf(0, 15, 30, 45, 60)
        AlertDialog.Builder(this)
            .setTitle("Shersha Sleep Timer")
            .setItems(options) { _, which ->
                handler.removeCallbacks(sleepRunnable)
                sleepMinutes = mins[which]
                if (sleepMinutes > 0) {
                    handler.postDelayed(sleepRunnable, sleepMinutes * 60_000L)
                    btnSleep.text = "⏱ ${sleepMinutes}m"
                    showHud("⏱ Sleep in ${sleepMinutes}m")
                } else {
                    btnSleep.text = "⏱ Sleep"
                    showHud("⏱ Sleep Timer OFF")
                }
            }
            .show()
    }

    private fun showTrackDialog() {
        val p = player ?: return
        val groups = p.currentTracks.groups
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        groups.forEachIndexed { _, g ->
            if (g.type == C.TRACK_TYPE_AUDIO || g.type == C.TRACK_TYPE_TEXT) {
                val kind = if (g.type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitle"
                for (i in 0 until g.length) {
                    val fmt = g.getTrackFormat(i)
                    val langCode = fmt.language ?: ""
                    val langName = if (langCode.isNotBlank() && langCode != "und") {
                        java.util.Locale.forLanguageTag(langCode).getDisplayLanguage(java.util.Locale.ENGLISH)
                            .ifBlank { langCode.uppercase() }
                    } else ""
                    val baseLbl = listOfNotNull(
                        langName.takeIf { it.isNotBlank() },
                        fmt.label?.takeIf { it.isNotBlank() && !it.equals(langName, true) }
                    ).joinToString(" - ").ifBlank { "Track ${i + 1}" }
                    val chInfo = if (g.type == C.TRACK_TYPE_AUDIO && fmt.channelCount > 0) " (${fmt.channelCount}ch)" else ""
                    val sel = if (g.isTrackSelected(i)) " ✓" else ""
                    labels.add("$kind: $baseLbl$chInfo$sel")
                    actions.add {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(g.type, false)
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                            .build()
                    }
                }
            }
        }
        labels.add("Disable Subtitles")
        actions.add {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }
        if (labels.isEmpty()) {
            Toast.makeText(this, "No alternate tracks found", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Audio & Subtitle Tracks")
            .setItems(labels.toTypedArray()) { _, which ->
                actions[which].invoke()
                showHud("Track updated")
            }
            .show()
    }

    private fun setupGestures(target: View) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        var startVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        var startBright = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
        var startPos = 0L
        var gestureMode = 0 // 0=none, 1=bright, 2=vol, 3=seek

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isLocked) {
                    unlockBtn.visibility = View.VISIBLE
                    handler.removeCallbacks(unlockHideRunnable)
                    handler.postDelayed(unlockHideRunnable, 3000L)
                    return true
                }
                setControlsVisible(!controlsVisible)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isLocked) return true
                val isLeft = e.x < target.width / 2f
                seekBy(if (isLeft) -10_000L else 10_000L)
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (isLocked || e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e1.y - e2.y
                if (gestureMode == 0) {
                    gestureMode = if (abs(dx) > abs(dy) && abs(dx) > 24f) 3
                    else if (abs(dy) > 24f) (if (e1.x < target.width / 2f) 1 else 2)
                    else 0
                }
                when (gestureMode) {
                    1 -> {
                        val delta = dy / (target.height * 0.65f)
                        val b = (startBright + delta).coerceIn(0.05f, 1.0f)
                        window.attributes = window.attributes.apply { screenBrightness = b }
                        showHud("☀ Brightness ${(b * 100).toInt()}%")
                    }
                    2 -> {
                        val delta = (dy / (target.height * 0.65f)) * maxVol
                        val v = (startVol + delta).toInt().coerceIn(0, maxVol)
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                        showHud("🔊 Volume ${(v * 100) / maxVol}%")
                    }
                    3 -> {
                        val p = player ?: return true
                        val dur = p.duration.coerceAtLeast(0L)
                        if (dur > 0L) {
                            val shiftMs = ((dx / target.width.coerceAtLeast(1)) * 90_000L).toLong()
                            val newPos = (startPos + shiftMs).coerceIn(0L, dur)
                            p.seekTo(newPos)
                            val sign = if (shiftMs >= 0) "+" else "-"
                            showHud("⏩ $sign${formatTime(abs(shiftMs))}  •  ${formatTime(newPos)}")
                        }
                    }
                }
                return true
            }
        })

        val scaleDetector = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detectorScale: android.view.ScaleGestureDetector): Boolean {
                if (isLocked) return false
                zoomScale = (zoomScale * detectorScale.scaleFactor).coerceIn(0.4f, 4.0f)
                playerView.scaleX = zoomScale
                playerView.scaleY = zoomScale
                val pct = (zoomScale * 100f).toInt()
                showHud("$pct%")
                return true
            }
        })

        target.setOnTouchListener { _, event ->
            if (!isLocked) {
                scaleDetector.onTouchEvent(event)
            }
            if (event.pointerCount >= 2 || scaleDetector.isInProgress) {
                gestureMode = -1
                return@setOnTouchListener true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    gestureMode = 0
                    startVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                    startBright = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
                    startPos = player?.currentPosition ?: 0L
                }
            }
            detector.onTouchEvent(event)
            true
        }
    }

    private fun seekBy(deltaMs: Long) {
        val p = player ?: return
        val dur = p.duration.coerceAtLeast(0L)
        val target = (p.currentPosition + deltaMs).coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
        p.seekTo(target)
        showHud(if (deltaMs < 0) "⟲ -10s" else "⟳ +10s")
        scheduleHide()
    }

    private fun showHud(msg: String) {
        hudText.text = msg
        hudText.visibility = View.VISIBLE
        handler.removeCallbacks(hudHideRunnable)
        handler.postDelayed(hudHideRunnable, 1100)
    }

    private fun setControlsVisible(show: Boolean) {
        controlsVisible = show
        controlsOverlay.visibility = if (show && !isLocked) View.VISIBLE else View.GONE
        if (show && !isLocked) scheduleHide()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 4000)
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    private fun posPrefs() = getSharedPreferences("shersha_player_pos", MODE_PRIVATE)

    private fun savePlaybackPosition(force: Boolean = false) {
        val p = player ?: return
        if (currentUriStr.isEmpty()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastPosSaveMs < 2000L) return
        lastPosSaveMs = now
        val pos = p.currentPosition
        val dur = p.duration
        val prefs = posPrefs()
        if (dur > 10_000L && pos >= dur - 4000L) {
            prefs.edit().remove(currentUriStr).apply()
        } else if (pos > 2000L) {
            prefs.edit().putLong(currentUriStr, pos).apply()
        }
    }

    private fun getSavedPlaybackPosition(uriKey: String): Long {
        return try { posPrefs().getLong(uriKey, 0L) } catch (_: Exception) { 0L }
    }

    private fun clearSavedPlaybackPosition(uriKey: String) {
        try { posPrefs().edit().remove(uriKey).apply() } catch (_: Exception) {}
    }

    private fun buildPlaylistFor(uri: Uri) {
        playlistUris.clear()
        playlistTitles.clear()
        playlistIndex = -1
        try {
            val extraUris = intent.getStringArrayListExtra("playlist_uris")
            val extraTitles = intent.getStringArrayListExtra("playlist_titles")
            if (!extraUris.isNullOrEmpty()) {
                playlistUris.addAll(extraUris)
                if (!extraTitles.isNullOrEmpty() && extraTitles.size == extraUris.size) {
                    playlistTitles.addAll(extraTitles)
                } else {
                    extraUris.forEach { playlistTitles.add(Uri.parse(it).lastPathSegment ?: "Video") }
                }
                playlistIndex = intent.getIntExtra("playlist_index", extraUris.indexOf(uri.toString())).coerceAtLeast(0)
                return
            }
            if (uri.scheme == "content") {
                val proj = arrayOf(
                    android.provider.MediaStore.Video.Media._ID,
                    android.provider.MediaStore.Video.Media.DISPLAY_NAME,
                    android.provider.MediaStore.Video.Media.BUCKET_ID
                )
                var bucketId: String? = null
                try {
                    contentResolver.query(uri, arrayOf(android.provider.MediaStore.Video.Media.BUCKET_ID), null, null, null)?.use { c ->
                        if (c.moveToFirst()) bucketId = c.getString(0)
                    }
                } catch (_: Exception) {}
                val sel = if (!bucketId.isNullOrEmpty()) "${android.provider.MediaStore.Video.Media.BUCKET_ID} = ?" else null
                val args = if (!bucketId.isNullOrEmpty()) arrayOf(bucketId!!) else null
                contentResolver.query(
                    android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    proj,
                    sel,
                    args,
                    "${android.provider.MediaStore.Video.Media.DISPLAY_NAME} ASC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(android.provider.MediaStore.Video.Media._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(android.provider.MediaStore.Video.Media.DISPLAY_NAME)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val name = cursor.getString(nameCol) ?: "Video"
                        val vUri = android.content.ContentUris.withAppendedId(
                            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id
                        )
                        playlistUris.add(vUri.toString())
                        playlistTitles.add(name)
                    }
                }
                val targetId = uri.lastPathSegment
                playlistIndex = playlistUris.indexOfFirst { it == uri.toString() || (targetId != null && Uri.parse(it).lastPathSegment == targetId) }
                if (playlistIndex >= 0) return
            }
            if (uri.scheme == "file" && uri.path != null) {
                val target = java.io.File(uri.path!!)
                val dir = target.parentFile
                val exts = setOf("mp4", "mkv", "webm", "mov", "avi", "ts", "m4v", "mp3", "m4a", "wav", "ogg")
                val siblings = dir?.listFiles()?.filter { it.isFile && it.extension.lowercase() in exts }
                    ?.sortedBy { it.name.lowercase() } ?: emptyList()
                siblings.forEach { f ->
                    playlistUris.add(Uri.fromFile(f).toString())
                    playlistTitles.add(f.name)
                }
                playlistIndex = siblings.indexOfFirst { it.absolutePath == target.absolutePath }
            }
        } catch (_: Exception) {}
        if (playlistUris.isEmpty()) {
            playlistUris.add(uri.toString())
            playlistTitles.add(mediaTitle)
            playlistIndex = 0
        }
    }

    private fun playAdjacentVideo(delta: Int) {
        val targetIdx = playlistIndex + delta
        if (targetIdx < 0 || targetIdx >= playlistUris.size) {
            showHud(if (delta > 0) "End of Playlist" else "First Video")
            return
        }
        savePlaybackPosition(true)
        playlistIndex = targetIdx
        val nextUriStr = playlistUris[targetIdx]
        val nextTitle = playlistTitles.getOrNull(targetIdx) ?: "Video"
        currentUriStr = nextUriStr
        mediaTitle = nextTitle
        titleViewRef?.text = nextTitle
        resumeAppliedForUri = ""
        abPointA = -1L
        abPointB = -1L
        abRunnable?.let { handler.removeCallbacks(it) }
        val p = player ?: return
        p.setMediaItem(MediaItem.fromUri(Uri.parse(nextUriStr)))
        p.prepare()
        p.playWhenReady = true
        showHud("${targetIdx + 1}/${playlistUris.size}: $nextTitle")
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        setIntent(newIntent)
        val newUriStr = newIntent.getStringExtra("video_uri") ?: newIntent.dataString ?: return
        val newTitle = newIntent.getStringExtra("video_title") ?: "Video"
        savePlaybackPosition(true)
        currentUriStr = newUriStr
        mediaTitle = newTitle
        titleViewRef?.text = newTitle
        resumeAppliedForUri = ""
        abPointA = -1L
        abPointB = -1L
        abRunnable?.let { handler.removeCallbacks(it) }
        buildPlaylistFor(Uri.parse(newUriStr))
        player?.let { p ->
            p.setMediaItem(MediaItem.fromUri(Uri.parse(newUriStr)))
            p.prepare()
            p.playWhenReady = true
        }
    }

    override fun onPause() {
        savePlaybackPosition(true)
        super.onPause()
    }

    override fun onDestroy() {
        savePlaybackPosition(true)
        abRunnable?.let { handler.removeCallbacks(it) }
        handler.removeCallbacksAndMessages(null)
        try { loudnessEnhancer?.release() } catch (_: Exception) {}
        player?.release()
        player = null
        super.onDestroy()
    }
}
