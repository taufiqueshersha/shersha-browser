package com.shersha.browser

import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
    private lateinit var seekBar: SeekBar
    private lateinit var btnSpeed: TextView
    private lateinit var btnAspect: TextView

    private var isLocked = false
    private var controlsVisible = true
    private var speedIdx = 1
    private val speeds = floatArrayOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
    private var aspectIdx = 0
    private val aspectModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_FILL,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
    )
    private val aspectLabels = arrayOf("Fit", "Fill", "Zoom", "16:9")

    private val handler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { setControlsVisible(false) }
    private val hudHideRunnable = Runnable { hudText.visibility = View.GONE }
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
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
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
        val title = intent.getStringExtra("video_title") ?: "Shersha Video Player"

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        playerView = PlayerView(this).apply {
            useController = false
            keepScreenOn = true
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        root.addView(playerView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        controlsOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#66000000"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 48, 24, 16)
            setBackgroundColor(Color.parseColor("#990F111A"))
        }
        val btnBack = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { finish() }
        }
        val tvTitle = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            setPadding(20, 0, 16, 0)
        }
        val btnAudio = makeChipButton("Audio") { showAudioTrackDialog() }
        btnSpeed = makeChipButton("1.0x") {
            speedIdx = (speedIdx + 1) % speeds.size
            val s = speeds[speedIdx]
            player?.playbackParameters = PlaybackParameters(s)
            btnSpeed.text = "${s}x"
        }
        val btnRotate = makeChipButton("Full / Rotate") {
            requestedOrientation = if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE ||
                requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        topBar.addView(btnBack)
        topBar.addView(tvTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(btnAudio)
        topBar.addView(btnSpeed)
        topBar.addView(btnRotate)
        controlsOverlay.addView(topBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))

        val centerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val btnRew = makeRoundButton("-10s") {
            player?.let { it.seekTo((it.currentPosition - 10000L).coerceAtLeast(0L)) }
            resetAutoHide()
        }
        btnPlayPause = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_media_pause)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.parseColor("#CCFF5500"))
            setPadding(36, 36, 36, 36)
            setOnClickListener {
                player?.let { if (it.isPlaying) it.pause() else it.play() }
                resetAutoHide()
            }
        }
        val btnFwd = makeRoundButton("+10s") {
            player?.let { it.seekTo((it.currentPosition + 10000L).coerceAtMost(it.duration.coerceAtLeast(0L))) }
            resetAutoHide()
        }
        centerRow.addView(btnRew)
        centerRow.addView(btnPlayPause, LinearLayout.LayoutParams(150, 150).apply { setMargins(48, 0, 48, 0) })
        centerRow.addView(btnFwd)
        controlsOverlay.addView(centerRow, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 16, 28, 42)
            setBackgroundColor(Color.parseColor("#990F111A"))
        }
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvPos = TextView(this).apply { text = "00:00"; setTextColor(Color.WHITE); textSize = 12f }
        seekBar = SeekBar(this).apply {
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val dur = player?.duration ?: 0L
                        if (dur > 0L) player?.seekTo((dur * progress) / 1000L)
                        resetAutoHide()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        tvDur = TextView(this).apply { text = "00:00"; setTextColor(Color.WHITE); textSize = 12f }
        timeRow.addView(tvPos)
        timeRow.addView(seekBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(tvDur)

        val extraRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 10, 0, 0)
        }
        val btnLock = makeChipButton("Lock") {
            isLocked = true
            setControlsVisible(false)
            unlockBtn.visibility = View.VISIBLE
        }
        btnAspect = makeChipButton("Fit") {
            aspectIdx = (aspectIdx + 1) % aspectModes.size
            playerView.resizeMode = aspectModes[aspectIdx]
            btnAspect.text = aspectLabels[aspectIdx]
            showHud("Aspect: ${aspectLabels[aspectIdx]}")
            resetAutoHide()
        }
        extraRow.addView(btnLock)
        extraRow.addView(btnAspect)
        bottomBar.addView(timeRow)
        bottomBar.addView(extraRow)
        controlsOverlay.addView(bottomBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))

        root.addView(controlsOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        hudText = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#B30F111A"))
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setPadding(36, 20, 36, 20)
            visibility = View.GONE
        }
        root.addView(hudText, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))

        unlockBtn = makeChipButton("Unlock Screen") {
            isLocked = false
            unlockBtn.visibility = View.GONE
            setControlsVisible(true)
        }.apply { visibility = View.GONE }
        root.addView(unlockBtn, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START
        ).apply { setMargins(32, 64, 0, 0) })

        setupGestures(root)
        setContentView(root)

        val exo = ExoPlayer.Builder(this).build()
        player = exo
        playerView.player = exo
        exo.setMediaItem(MediaItem.fromUri(Uri.parse(uriStr)))
        exo.prepare()
        exo.playWhenReady = true
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) resetAutoHide()
            }
        })
        handler.post(progressRunnable)
    }

    private fun makeChipButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#33FFFFFF"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(8, 0, 8, 0) }
            setOnClickListener { onClick() }
        }
    }

    private fun makeRoundButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#66000000"))
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setPadding(28, 20, 28, 20)
            setOnClickListener { onClick() }
        }
    }

    private fun showAudioTrackDialog() {
        val exo = player ?: return
        val tracks = exo.currentTracks
        val audioGroups = mutableListOf<Pair<String, TrackSelectionOverride>>()
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (i in 0 until group.length) {
                    val fmt = group.getTrackFormat(i)
                    val lang = fmt.language ?: "Default"
                    val lbl = fmt.label ?: "Audio Track ${audioGroups.size + 1} ($lang)"
                    audioGroups.add(lbl to TrackSelectionOverride(group.mediaTrackGroup, i))
                }
            }
        }
        if (audioGroups.isEmpty()) {
            Toast.makeText(this, "Single audio track in this video", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Select Audio Track")
            .setItems(audioGroups.map { it.first }.toTypedArray()) { _, idx ->
                val override = audioGroups[idx].second
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .setOverrideForType(override)
                    .build()
                Toast.makeText(this, "Audio: ${audioGroups[idx].first}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupGestures(target: View) {
        val audioMgr = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        var startVol = 0
        var startBright = 0.5f

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isLocked) {
                    unlockBtn.visibility = if (unlockBtn.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                } else {
                    setControlsVisible(!controlsVisible)
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isLocked) return true
                val exo = player ?: return true
                if (e.x < target.width / 2f) {
                    exo.seekTo((exo.currentPosition - 10000L).coerceAtLeast(0L))
                    showHud("<< -10s")
                } else {
                    exo.seekTo((exo.currentPosition + 10000L).coerceAtMost(exo.duration.coerceAtLeast(0L)))
                    showHud("+10s >>")
                }
                return true
            }

            override fun onDown(e: MotionEvent): Boolean {
                startVol = audioMgr.getStreamVolume(AudioManager.STREAM_MUSIC)
                val lp = window.attributes
                startBright = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (isLocked || e1 == null) return false
                val totalDx = e2.x - e1.x
                val totalDy = e1.y - e2.y
                if (abs(totalDx) > abs(totalDy) && abs(totalDx) > 40f) {
                    val exo = player ?: return false
                    val deltaMs = ((totalDx / target.width) * 90000L).toLong()
                    val newPos = (exo.currentPosition + deltaMs).coerceIn(0L, exo.duration.coerceAtLeast(0L))
                    exo.seekTo(newPos)
                    showHud("Seek: ${formatTime(newPos)}")
                } else if (abs(totalDy) > 30f) {
                    val pctDelta = totalDy / (target.height * 0.6f)
                    if (e1.x < target.width / 2f) {
                        val newBright = (startBright + pctDelta).coerceIn(0.05f, 1.0f)
                        window.attributes = window.attributes.apply { screenBrightness = newBright }
                        showHud("Brightness: ${(newBright * 100).toInt()}%")
                    } else {
                        val newVol = (startVol + (pctDelta * maxVol).toInt()).coerceIn(0, maxVol)
                        audioMgr.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0)
                        showHud("Volume: ${(newVol * 100) / maxVol}%")
                    }
                }
                return true
            }
        })

        target.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
            true
        }
    }

    private fun showHud(msg: String) {
        hudText.text = msg
        hudText.visibility = View.VISIBLE
        handler.removeCallbacks(hudHideRunnable)
        handler.postDelayed(hudHideRunnable, 900)
    }

    private fun setControlsVisible(show: Boolean) {
        controlsVisible = show
        controlsOverlay.visibility = if (show) View.VISIBLE else View.GONE
        if (show) resetAutoHide()
    }

    private fun resetAutoHide() {
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 3500)
    }

    private fun formatTime(ms: Long): String {
        val sec = (ms / 1000L).toInt()
        val m = sec / 60
        val s = sec % 60
        return String.format("%02d:%02d", m, s)
    }

    override fun onPause() {
        super.onPause()
        player?.pause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }
}
