package com.shersha.browser

import android.Manifest
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Shader
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class ShareItem(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val uri: Uri?,
    val filePath: String? = null,
    val category: String = "FILE"
)

data class DiscoveredPeer(
    val name: String,
    val host: String,
    val port: Int
)

data class TransferHistoryItem(
    val name: String,
    val sizeBytes: Long,
    val direction: String,
    val speedMbps: String,
    val fileUri: Uri?,
    val filePath: String?
)

class ShershaShareActivity : AppCompatActivity() {

    companion object {
        private const val SERVICE_TYPE = "_shershashare._tcp."
        private const val HTTP_SEND_PORT = 8989
        private const val TCP_RECV_PORT = 8990
        private const val HTTP_RECV_PORT = 8991
        private const val UDP_DISCOVERY_PORT = 8992
        private const val BUFFER_SIZE = 1024 * 1024
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()
    private val selectedQueue = CopyOnWriteArrayList<ShareItem>()
    private val historyList = CopyOnWriteArrayList<TransferHistoryItem>()
    private val discoveredPeers = CopyOnWriteArrayList<DiscoveredPeer>()
    private val resolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val isResolvingNsd = AtomicBoolean(false)

    private var nsdManager: NsdManager? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var hotspotSsid: String? = null
    private var hotspotPass: String? = null

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    private var httpSendServer: ServerSocket? = null
    private var tcpRecvServer: ServerSocket? = null
    private var httpRecvServer: ServerSocket? = null
    private var udpBeaconSocket: DatagramSocket? = null
    private val isUdpSenderRunning = AtomicBoolean(false)
    private val isUdpReceiverRunning = AtomicBoolean(false)
    private val isTransferCancelled = AtomicBoolean(false)
    @Volatile private var lastProgressUiMs: Long = 0L

    private lateinit var rootFrame: FrameLayout
    private lateinit var splashOverlay: FrameLayout
    private lateinit var mainContainer: LinearLayout
    private lateinit var tvIpBadge: TextView
    private lateinit var tvQueueBadge: TextView
    private lateinit var progressCard: LinearLayout
    private lateinit var tvTransferTitle: TextView
    private lateinit var tvTransferSpeed: TextView
    private lateinit var pbTransfer: ProgressBar
    private lateinit var tvTransferMeta: TextView
    private lateinit var historyContainer: LinearLayout
    private var radarContainerRef: LinearLayout? = null
    private var sendHotspotStatusRef: TextView? = null
    private var sendHotspotQrRef: ImageView? = null
    private var sendShareUrlRef: TextView? = null
    private var sendShareQrRef: ImageView? = null
    private var pendingHotspotCallback: (() -> Unit)? = null

    private val filePickerLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) {
            uris.forEach { uri -> addUriToQueue(uri) }
            updateQueueUi()
            showSendHubDialog()
        }
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        pendingHotspotCallback?.let { cb ->
            pendingHotspotCallback = null
            cb()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nsdManager = getSystemService(Context.NSD_SERVICE) as? NsdManager
        acquireWifiLocks()

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#070913"))
        }
        setContentView(rootFrame)

        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        buildMainUi()
        buildSplashOverlay()
        requestRequiredPermissions(forHotspot = false)
        handleIncomingShareIntent(intent)
        refreshIpAndHistory()
    }

    override fun onResume() {
        super.onResume()
        refreshIpAndHistory()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun acquireWifiLocks() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wm?.createMulticastLock("shersha_share_mcast")?.apply {
                setReferenceCounted(true)
                acquire()
            }
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "shersha_share_wifi")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        } catch (_: Throwable) {}
    }

    private fun requestRequiredPermissions(forHotspot: Boolean, onDone: (() -> Unit)? = null) {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.NEARBY_WIFI_DEVICES
            ).forEach {
                if (ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED) perms.add(it)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (forHotspot && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }
        if (perms.isEmpty()) {
            onDone?.invoke()
        } else {
            pendingHotspotCallback = onDone
            permLauncher.launch(perms.toTypedArray())
        }
    }

    private fun handleIncomingShareIntent(inIntent: Intent?) {
        if (inIntent == null) return
        val action = inIntent.action
        if (action == Intent.ACTION_SEND) {
            val uri = if (Build.VERSION.SDK_INT >= 33) {
                inIntent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                inIntent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null) {
                addUriToQueue(uri)
                updateQueueUi()
                mainHandler.postDelayed({ showSendHubDialog() }, 1250L)
            }
        } else if (action == Intent.ACTION_SEND_MULTIPLE) {
            val uris = if (Build.VERSION.SDK_INT >= 33) {
                inIntent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                inIntent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            if (!uris.isNullOrEmpty()) {
                uris.forEach { addUriToQueue(it) }
                updateQueueUi()
                mainHandler.postDelayed({ showSendHubDialog() }, 1250L)
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun makeGlassCard(strokeHex: String, bgHex: String = "#121629", radiusDp: Int = 18): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(bgHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun makeGradientCard(startHex: String, endHex: String, radiusDp: Int = 20): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
        ).apply {
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun loadAnimatedShareLogo(iv: ImageView, cornerPx: Float) {
        iv.clipToOutline = true
        iv.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val src = ImageDecoder.createSource(assets, "shersha_share_anim.gif")
                val drawable = ImageDecoder.decodeDrawable(src)
                iv.setImageDrawable(drawable)
                (drawable as? AnimatedImageDrawable)?.start()
                return
            } catch (_: Throwable) {}
        }
        iv.setImageResource(R.drawable.shersha_share_logo)
    }

    private fun startTitleShimmer(tv: TextView) {
        tv.post {
            val w = tv.paint.measureText(tv.text.toString()).coerceAtLeast(320f)
            val colors = intArrayOf(
                Color.WHITE,
                Color.parseColor("#22D3EE"),
                Color.parseColor("#FFB74D"),
                Color.parseColor("#C084FC"),
                Color.WHITE
            )
            ValueAnimator.ofFloat(-w, w * 2f).apply {
                duration = 2500L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.RESTART
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    val dx = va.animatedValue as Float
                    tv.paint.shader = LinearGradient(dx, 0f, dx + w, 0f, colors, null, Shader.TileMode.CLAMP)
                    tv.invalidate()
                }
                start()
            }
        }
    }

    private fun buildSplashOverlay() {
        splashOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#070913"))
            elevation = dp(24).toFloat()
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        val ivSplash = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(120), dp(120))
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        loadAnimatedShareLogo(ivSplash, dp(28).toFloat())

        val tvSplash = TextView(this).apply {
            text = "Shersha Share"
            textSize = 26f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(4))
        }
        startTitleShimmer(tvSplash)

        val tvSub = TextView(this).apply {
            text = "ULTRA-FAST CROSS-DEVICE TRANSFER"
            textSize = 11f
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#22D3EE"))
            gravity = Gravity.CENTER
        }
        box.addView(ivSplash)
        box.addView(tvSplash)
        box.addView(tvSub)
        splashOverlay.addView(box)
        rootFrame.addView(splashOverlay)

        splashOverlay.postDelayed({
            splashOverlay.animate()
                .alpha(0f)
                .setDuration(320)
                .withEndAction { splashOverlay.visibility = View.GONE }
                .start()
        }, 1150L)
    }

    private fun buildMainUi() {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
        }
        mainContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }
        scroll.addView(mainContainer)
        rootFrame.addView(scroll)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = makeGlassCard("#2D3561", "#0F1324", 22)
            setPadding(dp(16), dp(18), dp(16), dp(18))
        }
        val ivLogo = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84))
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        loadAnimatedShareLogo(ivLogo, dp(22).toFloat())

        val tvTitle = TextView(this).apply {
            text = "Shersha Share"
            textSize = 24f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(2))
        }
        startTitleShimmer(tvTitle)

        val tvTag = TextView(this).apply {
            text = "Zero Data • Up to 50 MB/s • Android, iPhone & PC"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
        }

        tvIpBadge = TextView(this).apply {
            text = "Checking Wi-Fi / Hotspot..."
            textSize = 11f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#22D3EE"))
            background = makeGlassCard("#22D3EE", "#0B1E2B", 50)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener { refreshIpAndHistory() }
        }
        header.addView(ivLogo)
        header.addView(tvTitle)
        header.addView(tvTag)
        header.addView(tvIpBadge)
        mainContainer.addView(header)

        // Hero Send & Receive Buttons
        val heroRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }

        val btnSend = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = makeGradientCard("#0284C7", "#06B6D4", 20)
            setPadding(dp(14), dp(22), dp(14), dp(22))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            addView(TextView(this@ShershaShareActivity).apply {
                text = "⬆"
                textSize = 28f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            addView(TextView(this@ShershaShareActivity).apply {
                text = "SEND"
                textSize = 18f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            addView(TextView(this@ShershaShareActivity).apply {
                text = "Apps, Videos, Any File"
                textSize = 11f
                setTextColor(Color.parseColor("#E0F2FE"))
                gravity = Gravity.CENTER
            })
            setOnClickListener { showCategoryPickerDialog() }
        }

        val btnReceive = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = makeGradientCard("#EA580C", "#F59E0B", 20)
            setPadding(dp(14), dp(22), dp(14), dp(22))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
            addView(TextView(this@ShershaShareActivity).apply {
                text = "⬇"
                textSize = 28f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            addView(TextView(this@ShershaShareActivity).apply {
                text = "RECEIVE"
                textSize = 18f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            addView(TextView(this@ShershaShareActivity).apply {
                text = "Radar + Web Upload"
                textSize = 11f
                setTextColor(Color.parseColor("#FEF3C7"))
                gravity = Gravity.CENTER
            })
            setOnClickListener { startReceiveHubDialog() }
        }
        heroRow.addView(btnSend)
        heroRow.addView(btnReceive)
        mainContainer.addView(heroRow)

        // Quick Hotspot + Wi-Fi Control Strip
        val netRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val btnAutoHotspot = TextView(this).apply {
            text = "📶 Turn ON Share Hotspot"
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#34D399"))
            background = makeGlassCard("#34D399", "#0B241E", 14)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(11), dp(10), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener { startLocalHotspotWithPerm() }
        }
        val btnWifiSettings = TextView(this).apply {
            text = "⚙ Wi-Fi / Hotspot Settings"
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#94A3B8"))
            background = makeGlassCard("#334155", "#0E1324", 14)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(11), dp(10), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                try { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Throwable) {}
            }
        }
        netRow.addView(btnAutoHotspot)
        netRow.addView(btnWifiSettings)
        mainContainer.addView(netRow)

        // Quick Category Strip
        val catLabel = TextView(this).apply {
            text = "Quick Select & Share"
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(2), dp(16), 0, dp(8))
        }
        mainContainer.addView(catLabel)

        val catRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val cats = listOf(
            "Apps" to "#38BDF8",
            "Videos" to "#FB7185",
            "Photos" to "#34D399",
            "Audio" to "#A78BFA",
            "All Files" to "#FBBF24"
        )
        cats.forEach { (label, hex) ->
            val pill = TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor(hex))
                background = makeGlassCard(hex, "#11162B", 14)
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(12), dp(6), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    if (label == "All Files") filePickerLauncher.launch(arrayOf("*/*"))
                    else showCategoryPickerDialog(label)
                }
            }
            catRow.addView(pill)
        }
        mainContainer.addView(catRow)

        tvQueueBadge = TextView(this).apply {
            text = "Queue: 0 files selected • Tap Send to start"
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            background = makeGlassCard("#334155", "#0E1324", 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                if (selectedQueue.isEmpty()) showCategoryPickerDialog()
                else showSendHubDialog()
            }
        }
        mainContainer.addView(tvQueueBadge)

        progressCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeGlassCard("#22D3EE", "#0B172A", 18)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        val progTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tvTransferTitle = TextView(this).apply {
            text = "Transferring..."
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvTransferSpeed = TextView(this).apply {
            text = "0.0 MB/s"
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#22D3EE"))
        }
        progTop.addView(tvTransferTitle)
        progTop.addView(tvTransferSpeed)

        pbTransfer = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(8)
            ).apply { topMargin = dp(10); bottomMargin = dp(8) }
        }
        val progBot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvTransferMeta = TextView(this).apply {
            text = "0% • 0 MB / 0 MB"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnCancelTx = TextView(this).apply {
            text = "Cancel"
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#FB7185"))
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener { isTransferCancelled.set(true) }
        }
        progBot.addView(tvTransferMeta)
        progBot.addView(btnCancelTx)
        progressCard.addView(progTop)
        progressCard.addView(pbTransfer)
        progressCard.addView(progBot)
        mainContainer.addView(progressCard)

        val histHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(20), dp(2), dp(8))
        }
        histHeader.addView(TextView(this).apply {
            text = "Recent Transfers & Received Files"
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        histHeader.addView(TextView(this).apply {
            text = "Open Browser"
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#FBBF24"))
            setOnClickListener {
                startActivity(Intent(this@ShershaShareActivity, MainActivity::class.java))
            }
        })
        mainContainer.addView(histHeader)

        historyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        mainContainer.addView(historyContainer)
    }

    private fun refreshIpAndHistory() {
        val ip = getLocalIpv4Address()
        tvIpBadge.text = when {
            hotspotSsid != null && ip != null -> "Hotspot ON ($hotspotSsid) • IP: $ip"
            ip != null -> "Wi-Fi / Hotspot IP: $ip"
            else -> "No Wi-Fi/Hotspot • Tap 'Turn ON Share Hotspot' below"
        }
        renderHistory()
    }

    private fun updateQueueUi() {
        val total = selectedQueue.sumOf { resolveItemSize(it) }
        tvQueueBadge.text = if (selectedQueue.isEmpty()) {
            "Queue: 0 files selected • Tap Send to start"
        } else {
            "Queue: ${selectedQueue.size} file(s) (${formatBytes(total)}) • Tap here to Share"
        }
    }

    private fun renderHistory() {
        historyContainer.removeAllViews()
        if (historyList.isEmpty()) {
            historyContainer.addView(TextView(this).apply {
                text = "Received files save automatically to Downloads/ShershaShare.\n1. Connect both phones to same Wi-Fi OR tap 'Turn ON Share Hotspot'.\n2. Tap SEND or RECEIVE."
                textSize = 12f
                setTextColor(Color.parseColor("#64748B"))
                background = makeGlassCard("#1E293B", "#0C1020", 14)
                setPadding(dp(14), dp(14), dp(14), dp(14))
            })
            return
        }
        historyList.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeGlassCard("#26304D", "#10162B", 14)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val badge = TextView(this).apply {
                text = if (item.direction == "SENT") "⬆" else "⬇"
                textSize = 16f
                setTextColor(Color.parseColor(if (item.direction == "SENT") "#22D3EE" else "#34D399"))
                setPadding(0, 0, dp(10), 0)
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = item.name
                textSize = 13f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            })
            col.addView(TextView(this).apply {
                text = "${item.direction} • ${formatBytes(item.sizeBytes)} • ${item.speedMbps}"
                textSize = 11f
                setTextColor(Color.parseColor("#94A3B8"))
            })
            val openBtn = TextView(this).apply {
                text = "Open"
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor("#22D3EE"))
                setPadding(dp(10), dp(6), dp(4), dp(6))
                setOnClickListener { openTransferredItem(item) }
            }
            row.addView(badge)
            row.addView(col)
            row.addView(openBtn)
            historyContainer.addView(row)
        }
    }

    private fun openTransferredItem(item: TransferHistoryItem) {
        try {
            val uri = item.fileUri ?: item.filePath?.let {
                FileProvider.getUriForFile(this, "$packageName.fileprovider", File(it))
            } ?: return
            val lower = item.name.lowercase(Locale.ROOT)
            if (lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm") || lower.endsWith(".avi")) {
                startActivity(Intent(this, ShershaPlayerActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    setDataAndType(uri, "video/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
                return
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Open ${item.name}"))
        } catch (_: Exception) {
            Toast.makeText(this, "Saved in Downloads/ShershaShare", Toast.LENGTH_SHORT).show()
        }
    }

    // ==================== AUTO LOCAL-ONLY HOTSPOT ====================
    private fun startLocalHotspotWithPerm() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, "Android 8+ required for auto hotspot; please turn ON Hotspot manually", Toast.LENGTH_LONG).show()
            try { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Throwable) {}
            return
        }
        if (hotspotReservation != null && hotspotSsid != null) {
            updateHotspotUi()
            Toast.makeText(this, "Hotspot already ON: $hotspotSsid", Toast.LENGTH_SHORT).show()
            return
        }
        requestRequiredPermissions(forHotspot = true) {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@requestRequiredPermissions
                wm.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation?) {
                        super.onStarted(reservation)
                        hotspotReservation = reservation
                        @Suppress("DEPRECATION")
                        val cfg = reservation?.wifiConfiguration
                        hotspotSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            reservation?.softApConfiguration?.ssid ?: cfg?.SSID
                        } else {
                            cfg?.SSID
                        }
                        hotspotPass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            reservation?.softApConfiguration?.passphrase ?: cfg?.preSharedKey
                        } else {
                            cfg?.preSharedKey
                        }
                        mainHandler.postDelayed({
                            refreshIpAndHistory()
                            updateHotspotUi()
                        }, 600L)
                        Toast.makeText(this@ShershaShareActivity, "Share Hotspot ON: ${hotspotSsid ?: "Active"}", Toast.LENGTH_SHORT).show()
                    }

                    override fun onStopped() {
                        super.onStopped()
                        hotspotReservation = null
                        hotspotSsid = null
                        hotspotPass = null
                        mainHandler.post { refreshIpAndHistory(); updateHotspotUi() }
                    }

                    override fun onFailed(reason: Int) {
                        super.onFailed(reason)
                        mainHandler.post {
                            Toast.makeText(
                                this@ShershaShareActivity,
                                "Turn OFF regular Wi-Fi/Hotspot first or open Hotspot Settings",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }, mainHandler)
            } catch (e: SecurityException) {
                Toast.makeText(this, "Location/Nearby permission needed for Hotspot", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Hotspot unavailable; connect both devices to same Wi-Fi or manual Hotspot", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updateHotspotUi() {
        val ip = getLocalIpv4Address() ?: "192.168.43.1"
        val shareUrl = "http://$ip:$HTTP_SEND_PORT"
        sendShareUrlRef?.text = "$shareUrl  (Tap to Copy)"
        sendShareQrRef?.setImageBitmap(generateQrBitmap(shareUrl, 480))
        if (hotspotSsid != null) {
            val wifiQr = "WIFI:T:WPA;S:${hotspotSsid};P:${hotspotPass ?: ""};;"
            sendHotspotStatusRef?.text = "Hotspot ON • Name: $hotspotSsid • Pass: ${hotspotPass ?: "(Open)"}"
            sendHotspotQrRef?.visibility = View.VISIBLE
            sendHotspotQrRef?.setImageBitmap(generateQrBitmap(wifiQr, 340))
        } else {
            sendHotspotStatusRef?.text = "No Hotspot active • Tap 'Turn ON Hotspot' if phones aren't on same Wi-Fi"
            sendHotspotQrRef?.visibility = View.GONE
        }
    }

    // ==================== MULTI-CATEGORY PICKER ====================
    private fun showCategoryPickerDialog(initialTab: String = "Apps") {
        val dialog = AlertDialog.Builder(this).create()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1120"))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = "Select Files to Send"
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(TextView(this).apply {
            text = "+ System Picker"
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#22D3EE"))
            setOnClickListener {
                dialog.dismiss()
                filePickerLauncher.launch(arrayOf("*/*"))
            }
        })
        root.addView(topRow)

        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360))
            addView(listContainer)
        }
        val btnSendNow = Button(this).apply {
            text = "Send Selected (${selectedQueue.size})"
            setBackgroundColor(Color.parseColor("#06B6D4"))
            setTextColor(Color.WHITE)
            setOnClickListener {
                if (selectedQueue.isEmpty()) {
                    Toast.makeText(this@ShershaShareActivity, "Select at least 1 file", Toast.LENGTH_SHORT).show()
                } else {
                    dialog.dismiss()
                    showSendHubDialog()
                }
            }
        }

        fun loadCategory(cat: String) {
            listContainer.removeAllViews()
            listContainer.addView(TextView(this).apply {
                text = "Loading $cat..."
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(dp(8), dp(12), dp(8), dp(12))
            })
            ioExecutor.execute {
                val items = when (cat) {
                    "Apps" -> queryInstalledApps()
                    "Videos" -> queryMediaStore(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/*", "VIDEO")
                    "Photos" -> queryMediaStore(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*", "PHOTO")
                    "Audio" -> queryMediaStore(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "audio/*", "AUDIO")
                    else -> emptyList()
                }
                mainHandler.post {
                    listContainer.removeAllViews()
                    if (items.isEmpty()) {
                        listContainer.addView(TextView(this@ShershaShareActivity).apply {
                            text = "No $cat found (or tap '+ System Picker' above to pick any file)"
                            setTextColor(Color.parseColor("#94A3B8"))
                            setPadding(dp(8), dp(16), dp(8), dp(16))
                        })
                        return@post
                    }
                    items.take(80).forEach { item ->
                        val isSelected = selectedQueue.any { it.id == item.id }
                        val row = LinearLayout(this@ShershaShareActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = makeGlassCard(if (isSelected) "#22D3EE" else "#1E293B", if (isSelected) "#102A3A" else "#12182C", 12)
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(6) }
                        }
                        val col = LinearLayout(this@ShershaShareActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        col.addView(TextView(this@ShershaShareActivity).apply {
                            text = item.name
                            textSize = 13f
                            setTypeface(null, android.graphics.Typeface.BOLD)
                            setTextColor(Color.WHITE)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.MIDDLE
                        })
                        col.addView(TextView(this@ShershaShareActivity).apply {
                            text = "${item.category} • ${formatBytes(item.sizeBytes)}"
                            textSize = 11f
                            setTextColor(Color.parseColor("#94A3B8"))
                        })
                        val check = TextView(this@ShershaShareActivity).apply {
                            text = if (isSelected) "✓" else "+"
                            textSize = 16f
                            setTypeface(null, android.graphics.Typeface.BOLD)
                            setTextColor(Color.parseColor(if (isSelected) "#22D3EE" else "#64748B"))
                            setPadding(dp(10), 0, dp(4), 0)
                        }
                        row.addView(col)
                        row.addView(check)
                        row.setOnClickListener {
                            val existing = selectedQueue.indexOfFirst { it.id == item.id }
                            if (existing >= 0) {
                                selectedQueue.removeAt(existing)
                                row.background = makeGlassCard("#1E293B", "#12182C", 12)
                                check.text = "+"
                                check.setTextColor(Color.parseColor("#64748B"))
                            } else {
                                selectedQueue.add(item)
                                row.background = makeGlassCard("#22D3EE", "#102A3A", 12)
                                check.text = "✓"
                                check.setTextColor(Color.parseColor("#22D3EE"))
                            }
                            btnSendNow.text = "Send Selected (${selectedQueue.size})"
                            updateQueueUi()
                        }
                        listContainer.addView(row)
                    }
                }
            }
        }

        listOf("Apps", "Videos", "Photos", "Audio").forEach { c ->
            val tabBtn = TextView(this).apply {
                text = c
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = makeGlassCard("#334155", "#151D35", 10)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
                setOnClickListener { loadCategory(c) }
            }
            tabsRow.addView(tabBtn)
        }

        root.addView(tabsRow)
        root.addView(scroll)
        root.addView(btnSendNow)
        dialog.setView(root)
        dialog.show()
        loadCategory(initialTab)
    }

    private fun queryInstalledApps(): List<ShareItem> {
        val pm = packageManager
        val list = mutableListOf<ShareItem>()
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        for (app in apps) {
            if ((app.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
            val apkFile = File(app.sourceDir ?: continue)
            if (!apkFile.exists()) continue
            val label = pm.getApplicationLabel(app).toString()
            list.add(
                ShareItem(
                    id = "app:${app.packageName}",
                    name = "${label}.apk",
                    sizeBytes = apkFile.length(),
                    mimeType = "application/vnd.android.package-archive",
                    uri = null,
                    filePath = apkFile.absolutePath,
                    category = "APP"
                )
            )
        }
        return list.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    private fun queryMediaStore(uri: Uri, defaultMime: String, cat: String): List<ShareItem> {
        val list = mutableListOf<ShareItem>()
        val proj = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE
        )
        try {
            contentResolver.query(uri, proj, null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val mimeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                while (c.moveToNext() && list.size < 100) {
                    val id = c.getLong(idIdx)
                    val name = c.getString(nameIdx) ?: "file_$id"
                    val size = c.getLong(sizeIdx)
                    if (size <= 0L) continue
                    val mime = c.getString(mimeIdx) ?: defaultMime
                    val itemUri = Uri.withAppendedPath(uri, id.toString())
                    list.add(ShareItem(itemUri.toString(), name, size, mime, itemUri, null, cat))
                }
            }
        } catch (_: Throwable) {}
        return list
    }

    private fun addUriToQueue(uri: Uri) {
        var name = "shared_file_${System.currentTimeMillis()}"
        var size = 0L
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nIdx >= 0) name = c.getString(nIdx) ?: name
                    if (sIdx >= 0) size = c.getLong(sIdx)
                }
            }
        } catch (_: Throwable) {}
        if (size <= 0L) {
            try {
                contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0) size = afd.length
                }
            } catch (_: Throwable) {}
        }
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        if (selectedQueue.none { it.id == uri.toString() }) {
            selectedQueue.add(ShareItem(uri.toString(), name, size, mime, uri, null, "FILE"))
        }
    }

    // ==================== SEND HUB (AUTO HOTSPOT + UDP/NSD RADAR + QR) ====================
    private fun showSendHubDialog() {
        startHttpSendServer()
        startUdpDiscoverySender()
        startRadarDiscovery()

        val ip = getLocalIpv4Address() ?: "192.168.43.1"
        val shareUrl = "http://$ip:$HTTP_SEND_PORT"

        val dialog = AlertDialog.Builder(this).create()
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0D1120"))
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "Ready to Share (${selectedQueue.size} files)"
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "Both phones must be on same Wi-Fi OR connect Receiver to this Hotspot"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        })

        // Hotspot control card
        val hotspotBtn = Button(this).apply {
            text = if (hotspotSsid != null) "Hotspot ON ($hotspotSsid)" else "Turn ON Share Hotspot (Auto)"
            setBackgroundColor(Color.parseColor("#059669"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { startLocalHotspotWithPerm() }
        }
        root.addView(hotspotBtn)

        val tvHotStatus = TextView(this).apply {
            text = ""
            textSize = 11f
            setTextColor(Color.parseColor("#34D399"))
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
        }
        sendHotspotStatusRef = tvHotStatus
        root.addView(tvHotStatus)

        val ivHotQr = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(140), dp(140))
            setBackgroundColor(Color.WHITE)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        sendHotspotQrRef = ivHotQr
        root.addView(ivHotQr)

        root.addView(TextView(this).apply {
            text = "Scan QR from Any Phone / PC / iPhone Browser:"
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(10), 0, dp(6))
        })

        val qrIv = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(185), dp(185))
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setImageBitmap(generateQrBitmap(shareUrl, 480))
        }
        sendShareQrRef = qrIv
        root.addView(qrIv)

        val urlPill = TextView(this).apply {
            text = "$shareUrl  (Tap to Copy)"
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#22D3EE"))
            background = makeGlassCard("#22D3EE", "#0B1E2B", 12)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                val cur = "http://${getLocalIpv4Address() ?: "192.168.43.1"}:$HTTP_SEND_PORT"
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Shersha Share URL", cur))
                Toast.makeText(this@ShershaShareActivity, "Copied: $cur", Toast.LENGTH_SHORT).show()
            }
        }
        sendShareUrlRef = urlPill
        root.addView(urlPill)

        root.addView(TextView(this).apply {
            text = "Nearby Shersha Share Radar"
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#FBBF24"))
            setPadding(0, dp(14), 0, dp(6))
        })

        val radarBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        radarContainerRef = radarBox
        renderRadarPeers(dialog)
        root.addView(radarBox)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        btnRow.addView(Button(this).apply {
            text = "Refresh Radar"
            setBackgroundColor(Color.parseColor("#1E293B"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                updateHotspotUi()
                sendUdpPingOnce()
                renderRadarPeers(dialog)
            }
        })
        btnRow.addView(Button(this).apply {
            text = "Hide (Keep Active)"
            setBackgroundColor(Color.parseColor("#06B6D4"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(btnRow)

        updateHotspotUi()
        dialog.setOnDismissListener {
            radarContainerRef = null
            sendHotspotStatusRef = null
            sendHotspotQrRef = null
            sendShareUrlRef = null
            sendShareQrRef = null
        }
        dialog.setView(scroll)
        dialog.show()
    }

    private fun renderRadarPeers(dialog: AlertDialog?) {
        val box = radarContainerRef ?: return
        box.removeAllViews()
        if (discoveredPeers.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "Scanning Wi-Fi & Hotspot for Shersha Share receivers...\n(Tap RECEIVE on the other phone, or scan the QR above)"
                textSize = 11f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                background = makeGlassCard("#1E293B", "#10162B", 12)
                setPadding(dp(10), dp(10), dp(10), dp(10))
            })
            return
        }
        discoveredPeers.forEach { peer ->
            val btn = TextView(this).apply {
                text = "📡 ${peer.name} (${peer.host})  •  TAP TO SEND"
                textSize = 13f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = makeGlassCard("#22D3EE", "#0B2638", 12)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                setOnClickListener {
                    dialog?.dismiss()
                    sendFilesOverTcp(peer.host, peer.port)
                }
            }
            box.addView(btn)
        }
    }

    // ==================== ULTRA-FAST HTTP SEND SERVER (ALL DEVICES) ====================
    private fun startHttpSendServer() {
        if (httpSendServer != null && !httpSendServer!!.isClosed) return
        ioExecutor.execute {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(HTTP_SEND_PORT))
                httpSendServer = ss
                while (!ss.isClosed) {
                    val client = ss.accept()
                    ioExecutor.execute { handleHttpSendClient(client) }
                }
            } catch (_: Throwable) {}
        }
    }

    private fun handleHttpSendClient(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.sendBufferSize = 4 * 1024 * 1024
            socket.setPerformancePreferences(0, 1, 2)
            val input = socket.getInputStream().bufferedReader()
            val reqLine = input.readLine() ?: return
            var rangeHeader: String? = null
            while (true) {
                val h = input.readLine() ?: break
                if (h.isEmpty()) break
                if (h.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = h.substringAfter(":").trim()
                }
            }
            val parts = reqLine.split(" ")
            val reqPath = if (parts.size >= 2) parts[1] else "/"
            val out = BufferedOutputStream(socket.getOutputStream(), BUFFER_SIZE)

            if (reqPath.startsWith("/manifest.json")) {
                val arr = JSONArray()
                selectedQueue.forEachIndexed { idx, item ->
                    arr.put(JSONObject().apply {
                        put("index", idx)
                        put("name", item.name)
                        put("sizeBytes", resolveItemSize(item))
                        put("mimeType", item.mimeType)
                    })
                }
                val bytes = arr.toString().toByteArray(Charsets.UTF_8)
                val headers = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                out.write(headers.toByteArray(Charsets.UTF_8))
                out.write(bytes)
                out.flush()
            } else if (reqPath.startsWith("/file/")) {
                val idxStr = reqPath.removePrefix("/file/").substringBefore("?").substringBefore("/")
                val idx = idxStr.toIntOrNull()
                val item = if (idx != null && idx in selectedQueue.indices) selectedQueue[idx] else null
                if (item == null) {
                    out.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\nNot found".toByteArray())
                    out.flush()
                    return
                }
                val totalLen = resolveItemSize(item)
                val safeName = item.name.replace("\"", "_")
                var startByte = 0L
                var endByte = if (totalLen > 0) totalLen - 1 else -1L
                var isPartial = false
                if (rangeHeader != null && totalLen > 0 && rangeHeader!!.startsWith("bytes=")) {
                    val spec = rangeHeader!!.removePrefix("bytes=").split("-")
                    startByte = spec.getOrNull(0)?.toLongOrNull() ?: 0L
                    endByte = spec.getOrNull(1)?.toLongOrNull()?.coerceAtMost(totalLen - 1) ?: (totalLen - 1)
                    if (startByte in 0..endByte) isPartial = true
                }
                val contentLen = if (isPartial) (endByte - startByte + 1) else totalLen
                val headers = buildString {
                    append(if (isPartial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                    append("Content-Type: ${item.mimeType}\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    if (contentLen > 0) append("Content-Length: $contentLen\r\n")
                    if (isPartial) append("Content-Range: bytes $startByte-$endByte/$totalLen\r\n")
                    append("Content-Disposition: attachment; filename=\"$safeName\"\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.UTF_8))
                if (isPartial) {
                    streamShareRange(item, out, startByte, contentLen)
                } else {
                    streamShareItem(item, out, "SENT")
                }
                out.flush()
            } else {
                val html = buildWebPortalHtml()
                val bytes = html.toByteArray(Charsets.UTF_8)
                val headers = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                out.write(headers.toByteArray(Charsets.UTF_8))
                out.write(bytes)
                out.flush()
            }
        } catch (_: Throwable) {
        } finally {
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    private fun buildWebPortalHtml(): String {
        val rows = selectedQueue.mapIndexed { idx, item ->
            val sz = formatBytes(resolveItemSize(item))
            "<div class=\"card\"><div><div class=\"name\">${escapeHtml(item.name)}</div><div class=\"meta\">${item.category} • $sz</div></div><a class=\"btn\" href=\"/file/$idx\">Download</a></div>"
        }.joinToString("")
        return "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Shersha Share</title><style>body{margin:0;padding:20px;background:#070913;color:#fff;font-family:system-ui,sans-serif}.wrap{max-width:620px;margin:0 auto}.hdr{text-align:center;padding:18px;border-radius:18px;background:#10162B;border:1px solid #22D3EE44;margin-bottom:16px}.hdr h1{margin:0;font-size:24px;color:#22D3EE}.card{display:flex;justify-content:space-between;align-items:center;gap:12px;padding:14px;border-radius:14px;background:#12182C;border:1px solid #26304D;margin-bottom:10px}.name{font-weight:700;font-size:14px;word-break:break-all}.meta{font-size:12px;color:#94A3B8;margin-top:4px}.btn{background:linear-gradient(135deg,#0284C7,#06B6D4);color:#fff;text-decoration:none;padding:10px 16px;border-radius:10px;font-weight:700;font-size:13px;white-space:nowrap}</style></head><body><div class=\"wrap\"><div class=\"hdr\"><h1>Shersha Share</h1><div style=\"font-size:12px;color:#94A3B8;margin-top:6px\">Ultra-Fast Wi-Fi Transfer • ${selectedQueue.size} File(s)</div></div>$rows</div></body></html>"
    }

    // ==================== RECEIVE HUB (RADAR + TCP + DIRECT IP PULL + WEB UPLOAD) ====================
    private fun startReceiveHubDialog() {
        startTcpReceiveServer()
        startHttpReceiveServer()
        startUdpBeaconReceiver()
        registerRadarReceiver()

        val ip = getLocalIpv4Address() ?: "192.168.43.1"
        val uploadUrl = "http://$ip:$HTTP_RECV_PORT"

        val dialog = AlertDialog.Builder(this).create()
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0D1120"))
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "Receiving Mode Active"
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#FBBF24"))
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "Visible as '${Build.MODEL}' on Sender's Radar.\nIf connected to Sender's Hotspot, tap 'Pull from 192.168.43.1' or enter Sender IP:"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        })

        val etHost = EditText(this).apply {
            hint = "Sender IP (e.g. 192.168.43.1 or 192.168.1.x)"
            setText(guessGatewayIp() ?: "")
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            background = makeGlassCard("#334155", "#12182C", 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        root.addView(etHost)

        root.addView(Button(this).apply {
            text = "⬇ Download All Files from Sender IP"
            setBackgroundColor(Color.parseColor("#EA580C"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                val raw = etHost.text.toString().trim()
                if (raw.isNotEmpty()) {
                    dialog.dismiss()
                    pullFilesFromSenderHttp(raw)
                } else {
                    Toast.makeText(this@ShershaShareActivity, "Enter Sender IP shown on Sender screen", Toast.LENGTH_SHORT).show()
                }
            }
        })

        root.addView(TextView(this).apply {
            text = "Or scan this QR from PC/iPhone to upload files here:"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(14), 0, dp(8))
        })
        root.addView(ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(165), dp(165))
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setImageBitmap(generateQrBitmap(uploadUrl, 440))
        })
        root.addView(TextView(this).apply {
            text = uploadUrl
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#22D3EE"))
            setPadding(0, dp(8), 0, dp(10))
        })

        root.addView(Button(this).apply {
            text = "Keep Listening in Background"
            setBackgroundColor(Color.parseColor("#1E293B"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { dialog.dismiss() }
        })
        dialog.setView(scroll)
        dialog.show()
    }

    private fun pullFilesFromSenderHttp(rawHost: String) {
        val baseUrl = when {
            rawHost.startsWith("http") -> rawHost.trimEnd('/')
            rawHost.contains(":") -> "http://$rawHost"
            else -> "http://$rawHost:$HTTP_SEND_PORT"
        }
        isTransferCancelled.set(false)
        ioExecutor.execute {
            try {
                val conn = (URL("$baseUrl/manifest.json").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 10000
                }
                val jsonStr = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val arr = JSONArray(jsonStr)
                val totalCount = arr.length()
                if (totalCount == 0) {
                    mainHandler.post { Toast.makeText(this, "No files queued on sender", Toast.LENGTH_SHORT).show() }
                    return@execute
                }
                val buf = ByteArray(BUFFER_SIZE)
                for (i in 0 until totalCount) {
                    if (isTransferCancelled.get()) break
                    val obj = arr.getJSONObject(i)
                    val idx = obj.getInt("index")
                    val name = obj.getString("name")
                    val mime = obj.optString("mimeType", "application/octet-stream")
                    val expectedSize = obj.optLong("sizeBytes", 0L)
                    val t0 = System.currentTimeMillis()
                    var received = 0L
                    val (destOut, savedUri, savedPath) = createDownloadDestination(name, mime)
                    if (expectedSize >= 4L * 1024L * 1024L) {
                        val tmpFile = File(cacheDir, "shersha_rx_${System.currentTimeMillis()}.tmp")
                        java.io.RandomAccessFile(tmpFile, "rw").use { it.setLength(expectedSize) }
                        val doneAtomic = java.util.concurrent.atomic.AtomicLong(0L)
                        val streams = 4
                        val chunkSz = (expectedSize + streams - 1) / streams
                        val latch = java.util.concurrent.CountDownLatch(streams)
                        for (sIdx in 0 until streams) {
                            val sStart = sIdx * chunkSz
                            val sEnd = minOf(expectedSize - 1, (sIdx + 1) * chunkSz - 1)
                            if (sStart > sEnd) { latch.countDown(); continue }
                            ioExecutor.execute {
                                try {
                                    val c = (URL("$baseUrl/file/$idx").openConnection() as HttpURLConnection).apply {
                                        setRequestProperty("Range", "bytes=$sStart-$sEnd")
                                        connectTimeout = 8000
                                        readTimeout = 30000
                                    }
                                    val lBuf = ByteArray(BUFFER_SIZE)
                                    java.io.RandomAccessFile(tmpFile, "rw").use { raf ->
                                        raf.seek(sStart)
                                        BufferedInputStream(c.inputStream, BUFFER_SIZE).use { ins ->
                                            while (!isTransferCancelled.get()) {
                                                val n = ins.read(lBuf)
                                                if (n <= 0) break
                                                raf.write(lBuf, 0, n)
                                                val d = doneAtomic.addAndGet(n.toLong())
                                                updateProgressUi(name, i + 1, totalCount, d, expectedSize, t0)
                                            }
                                        }
                                    }
                                    c.disconnect()
                                } catch (_: Throwable) {
                                } finally {
                                    latch.countDown()
                                }
                            }
                        }
                        latch.await()
                        received = doneAtomic.get()
                        BufferedInputStream(FileInputStream(tmpFile), 2 * 1024 * 1024).use { ins ->
                            destOut.use { os ->
                                while (true) {
                                    val n = ins.read(buf)
                                    if (n <= 0) break
                                    os.write(buf, 0, n)
                                }
                                os.flush()
                            }
                        }
                        tmpFile.delete()
                    } else {
                        val fConn = (URL("$baseUrl/file/$idx").openConnection() as HttpURLConnection).apply {
                            connectTimeout = 8000
                            readTimeout = 30000
                        }
                        val len = if (fConn.contentLengthLong > 0) fConn.contentLengthLong else expectedSize
                        BufferedInputStream(fConn.inputStream, BUFFER_SIZE).use { ins ->
                            destOut.use { os ->
                                while (!isTransferCancelled.get()) {
                                    val n = ins.read(buf)
                                    if (n <= 0) break
                                    os.write(buf, 0, n)
                                    received += n
                                    updateProgressUi(name, i + 1, totalCount, received, len, t0)
                                }
                                os.flush()
                            }
                        }
                        fConn.disconnect()
                    }
                    val speed = calcSpeedStr(received, System.currentTimeMillis() - t0)
                    historyList.add(0, TransferHistoryItem(name, received, "RECEIVED", speed, savedUri, savedPath))
                    mainHandler.post { renderHistory() }
                }
                mainHandler.post {
                    progressCard.visibility = View.GONE
                    Toast.makeText(this, "Downloaded $totalCount file(s) to Downloads/ShershaShare!", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    progressCard.visibility = View.GONE
                    Toast.makeText(this, "Connect failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun startTcpReceiveServer() {
        if (tcpRecvServer != null && !tcpRecvServer!!.isClosed) return
        ioExecutor.execute {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(TCP_RECV_PORT))
                tcpRecvServer = ss
                while (!ss.isClosed) {
                    val sock = ss.accept()
                    ioExecutor.execute { receiveFilesOverTcp(sock) }
                }
            } catch (_: Throwable) {}
        }
    }

    private fun sendFilesOverTcp(host: String, port: Int) {
        val items = selectedQueue.toList()
        if (items.isEmpty()) return
        isTransferCancelled.set(false)
        ioExecutor.execute {
            try {
                val sock = Socket()
                sock.tcpNoDelay = true
                sock.sendBufferSize = 4 * 1024 * 1024
                sock.setPerformancePreferences(0, 1, 2)
                sock.connect(InetSocketAddress(host, port), 8000)
                val dos = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), BUFFER_SIZE))
                dos.writeInt(items.size)
                items.forEachIndexed { idx, item ->
                    if (isTransferCancelled.get()) return@forEachIndexed
                    val sz = resolveItemSize(item)
                    dos.writeUTF(item.name)
                    dos.writeUTF(item.mimeType)
                    dos.writeLong(sz)
                    streamShareItem(item, dos, "SENT", idx + 1, items.size)
                }
                dos.flush()
                sock.close()
                mainHandler.post {
                    progressCard.visibility = View.GONE
                    Toast.makeText(this, "All ${items.size} file(s) sent!", Toast.LENGTH_LONG).show()
                    renderHistory()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    progressCard.visibility = View.GONE
                    Toast.makeText(this, "Send error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun receiveFilesOverTcp(sock: Socket) {
        try {
            sock.tcpNoDelay = true
            sock.receiveBufferSize = 4 * 1024 * 1024
            sock.setPerformancePreferences(0, 1, 2)
            val dis = DataInputStream(BufferedInputStream(sock.getInputStream(), BUFFER_SIZE))
            val count = dis.readInt().coerceIn(0, 500)
            val buf = ByteArray(BUFFER_SIZE)
            isTransferCancelled.set(false)
            for (i in 0 until count) {
                if (isTransferCancelled.get()) break
                val name = dis.readUTF()
                val mime = dis.readUTF()
                val size = dis.readLong()
                val (outStream, savedUri, savedPath) = createDownloadDestination(name, mime)
                val t0 = System.currentTimeMillis()
                var received = 0L
                outStream.use { os ->
                    while ((size <= 0L || received < size) && !isTransferCancelled.get()) {
                        val toRead = if (size > 0L) minOf(buf.size.toLong(), size - received).toInt() else buf.size
                        val n = dis.read(buf, 0, toRead)
                        if (n <= 0) break
                        os.write(buf, 0, n)
                        received += n
                        updateProgressUi(name, i + 1, count, received, size, t0)
                    }
                    os.flush()
                }
                val speed = calcSpeedStr(received, System.currentTimeMillis() - t0)
                historyList.add(0, TransferHistoryItem(name, received, "RECEIVED", speed, savedUri, savedPath))
                mainHandler.post { renderHistory() }
            }
            mainHandler.post {
                progressCard.visibility = View.GONE
                Toast.makeText(this, "Received $count file(s) in Downloads/ShershaShare!", Toast.LENGTH_LONG).show()
            }
        } catch (_: Exception) {
            mainHandler.post { progressCard.visibility = View.GONE }
        } finally {
            try { sock.close() } catch (_: Throwable) {}
        }
    }

    // ==================== WEB UPLOAD RECEIVER (PC / IPHONE -> ANDROID) ====================
    private fun startHttpReceiveServer() {
        if (httpRecvServer != null && !httpRecvServer!!.isClosed) return
        ioExecutor.execute {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(HTTP_RECV_PORT))
                httpRecvServer = ss
                while (!ss.isClosed) {
                    val client = ss.accept()
                    ioExecutor.execute { handleHttpUploadClient(client) }
                }
            } catch (_: Throwable) {}
        }
    }

    private fun handleHttpUploadClient(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.receiveBufferSize = BUFFER_SIZE * 2
            val rawIn = BufferedInputStream(socket.getInputStream(), BUFFER_SIZE)
            val headerBytes = ByteArray(16384)
            var hLen = 0
            while (hLen < headerBytes.size) {
                val b = rawIn.read()
                if (b == -1) break
                headerBytes[hLen++] = b.toByte()
                if (hLen >= 4 && headerBytes[hLen - 4] == 13.toByte() && headerBytes[hLen - 3] == 10.toByte() &&
                    headerBytes[hLen - 2] == 13.toByte() && headerBytes[hLen - 1] == 10.toByte()
                ) break
            }
            val headerStr = String(headerBytes, 0, hLen, Charsets.UTF_8)
            val firstLine = headerStr.lineSequence().firstOrNull() ?: ""
            val out = socket.getOutputStream()

            if (firstLine.startsWith("POST /upload")) {
                val query = firstLine.substringAfter("POST /upload", "").substringBefore(" ")
                val rawName = Regex("name=([^&]+)").find(query)?.groupValues?.get(1) ?: "upload_${System.currentTimeMillis()}"
                val fileName = URLDecoder.decode(rawName, "UTF-8").replace("/", "_")
                val contentLength = Regex("Content-Length:\\s*(\\d+)", RegexOption.IGNORE_CASE)
                    .find(headerStr)?.groupValues?.get(1)?.toLongOrNull() ?: -1L
                val (destOut, savedUri, savedPath) = createDownloadDestination(fileName, "application/octet-stream")
                val buf = ByteArray(BUFFER_SIZE)
                var received = 0L
                val t0 = System.currentTimeMillis()
                destOut.use { os ->
                    while ((contentLength < 0 || received < contentLength)) {
                        val n = rawIn.read(buf)
                        if (n <= 0) break
                        os.write(buf, 0, n)
                        received += n
                        if (contentLength > 0) updateProgressUi(fileName, 1, 1, received, contentLength, t0)
                    }
                    os.flush()
                }
                val speed = calcSpeedStr(received, System.currentTimeMillis() - t0)
                historyList.add(0, TransferHistoryItem(fileName, received, "RECEIVED", speed, savedUri, savedPath))
                mainHandler.post {
                    progressCard.visibility = View.GONE
                    renderHistory()
                    Toast.makeText(this, "Received $fileName ($speed)", Toast.LENGTH_SHORT).show()
                }
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".toByteArray())
                out.flush()
            } else {
                val html = "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Send to Shersha Share</title><style>body{margin:0;padding:24px;background:#070913;color:#fff;font-family:system-ui,sans-serif}.box{max-width:520px;margin:0 auto;padding:24px;border-radius:18px;background:#10162B;border:1px solid #F59E0B66;text-align:center}h1{color:#FBBF24;margin-top:0}input{margin:16px 0;color:#fff}button{background:linear-gradient(135deg,#EA580C,#F59E0B);color:#fff;border:none;padding:12px 24px;border-radius:12px;font-weight:700;font-size:15px;cursor:pointer}#st{margin-top:14px;color:#22D3EE;font-size:13px}</style></head><body><div class=\"box\"><h1>Shersha Share Receiver</h1><p>Pick any files on your PC or Phone to send at full Wi-Fi speed:</p><input type=\"file\" id=\"f\" multiple><br><button onclick=\"go()\">Send Files Now</button><div id=\"st\"></div></div><script>async function go(){const files=document.getElementById('f').files;const st=document.getElementById('st');for(let i=0;i<files.length;i++){st.textContent='Sending '+(i+1)+'/'+files.length+': '+files[i].name;await fetch('/upload?name='+encodeURIComponent(files[i].name),{method:'POST',body:files[i]});}st.textContent='All files sent!';}</script></body></html>"
                val bytes = html.toByteArray(Charsets.UTF_8)
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(bytes)
                out.flush()
            }
        } catch (_: Throwable) {
        } finally {
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    // ==================== STREAMING & STORAGE HELPERS ====================
    private fun resolveItemSize(item: ShareItem): Long {
        if (item.sizeBytes > 0) return item.sizeBytes
        item.filePath?.let { return File(it).length() }
        item.uri?.let { uri ->
            try {
                contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0) return afd.length
                }
            } catch (_: Throwable) {}
        }
        return 0L
    }

    private fun openItemInputStream(item: ShareItem): InputStream? {
        item.filePath?.let {
            val f = File(it)
            if (f.exists()) return BufferedInputStream(FileInputStream(f), BUFFER_SIZE)
        }
        item.uri?.let { uri ->
            contentResolver.openInputStream(uri)?.let { ins ->
                return BufferedInputStream(ins, BUFFER_SIZE)
            }
        }
        return null
    }

    private fun streamShareRange(item: ShareItem, out: OutputStream, startByte: Long, length: Long) {
        val buf = ByteArray(BUFFER_SIZE)
        var remaining = length
        openItemInputStream(item)?.use { ins ->
            var toSkip = startByte
            while (toSkip > 0) {
                val skipped = ins.skip(toSkip)
                if (skipped <= 0) {
                    if (ins.read() == -1) break
                    toSkip--
                } else {
                    toSkip -= skipped
                }
            }
            while (remaining > 0 && !isTransferCancelled.get()) {
                val n = ins.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n <= 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
        }
    }

    private fun streamShareItem(
        item: ShareItem,
        out: OutputStream,
        direction: String,
        idx: Int = 1,
        totalCount: Int = 1
    ) {
        val total = resolveItemSize(item)
        val buf = ByteArray(BUFFER_SIZE)
        var sent = 0L
        val t0 = System.currentTimeMillis()
        openItemInputStream(item)?.use { ins ->
            while (!isTransferCancelled.get()) {
                val n = ins.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                sent += n
                updateProgressUi(item.name, idx, totalCount, sent, total, t0)
            }
        }
        val speed = calcSpeedStr(sent, System.currentTimeMillis() - t0)
        historyList.add(0, TransferHistoryItem(item.name, sent, direction, speed, item.uri, item.filePath))
        mainHandler.post {
            progressCard.visibility = View.GONE
            renderHistory()
        }
    }

    private fun createDownloadDestination(fileName: String, mimeType: String): Triple<OutputStream, Uri?, String?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ShershaShare")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                val os = BufferedOutputStream(contentResolver.openOutputStream(uri)!!, 2 * 1024 * 1024)
                return Triple(os, uri, null)
            }
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ShershaShare")
        dir.mkdirs()
        val dest = File(dir, fileName)
        return Triple(BufferedOutputStream(FileOutputStream(dest), BUFFER_SIZE), null, dest.absolutePath)
    }

    private fun updateProgressUi(name: String, idx: Int, totalCount: Int, done: Long, total: Long, startMs: Long) {
        val now = System.currentTimeMillis()
        if (total > 0 && done < total && (now - lastProgressUiMs) < 250L) return
        lastProgressUiMs = now
        val pct = if (total > 0) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
        val speed = calcSpeedStr(done, now - startMs)
        mainHandler.post {
            progressCard.visibility = View.VISIBLE
            tvTransferTitle.text = "($idx/$totalCount) $name"
            tvTransferSpeed.text = speed
            pbTransfer.progress = pct
            tvTransferMeta.text = "$pct% • ${formatBytes(done)} / ${formatBytes(total)}"
        }
    }

    private fun calcSpeedStr(bytes: Long, elapsedMs: Long): String {
        val sec = (elapsedMs / 1000.0).coerceAtLeast(0.1)
        val mbps = (bytes / (1024.0 * 1024.0)) / sec
        return String.format(Locale.US, "%.1f MB/s", mbps)
    }

    // ==================== UDP BROADCAST BEACON (WIFI + HOTSPOT) ====================
    private fun startUdpDiscoverySender() {
        if (isUdpSenderRunning.getAndSet(true)) return
        ioExecutor.execute {
            try {
                val sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 1200
                    bind(InetSocketAddress(UDP_DISCOVERY_PORT))
                }
                udpBeaconSocket = sock
                val buf = ByteArray(1024)
                while (isUdpSenderRunning.get() && !sock.isClosed) {
                    sendUdpPingWithSocket(sock)
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        if (msg.startsWith("SHERSHA_RECV|")) {
                            val parts = msg.split("|")
                            if (parts.size >= 4) {
                                val pName = parts[1]
                                val pHost = pkt.address?.hostAddress ?: parts[2]
                                val pPort = parts[3].toIntOrNull() ?: TCP_RECV_PORT
                                addDiscoveredPeer(DiscoveredPeer(pName, pHost, pPort))
                            }
                        }
                    } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
                isUdpSenderRunning.set(false)
            }
        }
    }

    private fun sendUdpPingOnce() {
        ioExecutor.execute {
            val s = udpBeaconSocket
            if (s != null && !s.isClosed) {
                sendUdpPingWithSocket(s)
            }
        }
    }

    private fun sendUdpPingWithSocket(sock: DatagramSocket) {
        val data = "SHERSHA_PING".toByteArray(Charsets.UTF_8)
        getBroadcastAddresses().forEach { addr ->
            try {
                sock.send(DatagramPacket(data, data.size, addr, UDP_DISCOVERY_PORT))
            } catch (_: Throwable) {}
        }
    }

    private fun startUdpBeaconReceiver() {
        if (isUdpReceiverRunning.getAndSet(true)) return
        ioExecutor.execute {
            try {
                val sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 1400
                    bind(InetSocketAddress(UDP_DISCOVERY_PORT))
                }
                udpBeaconSocket = sock
                val buf = ByteArray(512)
                while (isUdpReceiverRunning.get() && !sock.isClosed) {
                    val myIp = getLocalIpv4Address() ?: "192.168.43.1"
                    val msg = "SHERSHA_RECV|${Build.MODEL}|$myIp|$TCP_RECV_PORT|$HTTP_RECV_PORT".toByteArray(Charsets.UTF_8)
                    getBroadcastAddresses().forEach { addr ->
                        try { sock.send(DatagramPacket(msg, msg.size, addr, UDP_DISCOVERY_PORT)) } catch (_: Throwable) {}
                    }
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        if (text.startsWith("SHERSHA_PING") && pkt.address != null) {
                            sock.send(DatagramPacket(msg, msg.size, pkt.address, UDP_DISCOVERY_PORT))
                        }
                    } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
                isUdpReceiverRunning.set(false)
            }
        }
    }

    private fun addDiscoveredPeer(peer: DiscoveredPeer) {
        val myIp = getLocalIpv4Address()
        if (peer.host == myIp) return
        if (discoveredPeers.none { it.host == peer.host && it.port == peer.port }) {
            discoveredPeers.add(peer)
            mainHandler.post { renderRadarPeers(null) }
        }
    }

    // ==================== NSD RADAR DISCOVERY (SERIALIZED RESOLVE) ====================
    private fun startRadarDiscovery() {
        stopRadarDiscovery()
        discoveredPeers.clear()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_shershashare")) return
                resolveQueue.offer(service)
                drainNsdResolveQueue()
            }
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        try { nsdManager?.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) } catch (_: Throwable) {}
    }

    private fun drainNsdResolveQueue() {
        if (!isResolvingNsd.compareAndSet(false, true)) return
        val next = resolveQueue.poll()
        if (next == null) {
            isResolvingNsd.set(false)
            return
        }
        try {
            nsdManager?.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    isResolvingNsd.set(false)
                    drainNsdResolveQueue()
                }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress
                    if (!host.isNullOrBlank()) {
                        addDiscoveredPeer(DiscoveredPeer(serviceInfo.serviceName, host, serviceInfo.port))
                    }
                    isResolvingNsd.set(false)
                    drainNsdResolveQueue()
                }
            })
        } catch (_: Throwable) {
            isResolvingNsd.set(false)
        }
    }

    private fun stopRadarDiscovery() {
        discoveryListener?.let { try { nsdManager?.stopServiceDiscovery(it) } catch (_: Throwable) {} }
        discoveryListener = null
    }

    private fun registerRadarReceiver() {
        unregisterRadarReceiver()
        val info = NsdServiceInfo().apply {
            serviceName = "Shersha-${Build.MODEL}".take(24)
            serviceType = SERVICE_TYPE
            port = TCP_RECV_PORT
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(NsdServiceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        try { nsdManager?.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) } catch (_: Throwable) {}
    }

    private fun unregisterRadarReceiver() {
        registrationListener?.let { try { nsdManager?.unregisterService(it) } catch (_: Throwable) {} }
        registrationListener = null
    }

    // ==================== NETWORK UTILITIES ====================
    private fun getLocalIpv4Address(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            val candidates = mutableListOf<String>()
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (intf.name.startsWith("wlan") || intf.name.startsWith("ap") ||
                            intf.name.startsWith("swlan") || intf.name.startsWith("softap")
                        ) {
                            return ip
                        }
                        candidates.add(ip)
                    }
                }
            }
            return candidates.firstOrNull()
        } catch (_: Throwable) {
            return null
        }
    }

    private fun guessGatewayIp(): String? {
        val ip = getLocalIpv4Address() ?: return null
        val parts = ip.split(".")
        return if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}.1" else null
    }

    private fun getBroadcastAddresses(): List<InetAddress> {
        val out = mutableListOf<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                if (!intf.isUp || intf.isLoopback) continue
                for (ia in intf.interfaceAddresses) {
                    ia.broadcast?.let { out.add(it) }
                }
            }
        } catch (_: Throwable) {}
        try { out.add(InetAddress.getByName("255.255.255.255")) } catch (_: Throwable) {}
        return out.distinct()
    }

    private fun generateQrBitmap(text: String, size: Int): Bitmap {
        val matrix = MultiFormatWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun escapeHtml(s: String): String {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }

    override fun onDestroy() {
        super.onDestroy()
        isUdpSenderRunning.set(false)
        isUdpReceiverRunning.set(false)
        stopRadarDiscovery()
        unregisterRadarReceiver()
        try { hotspotReservation?.close() } catch (_: Throwable) {}
        try { udpBeaconSocket?.close() } catch (_: Throwable) {}
        try { httpSendServer?.close() } catch (_: Throwable) {}
        try { tcpRecvServer?.close() } catch (_: Throwable) {}
        try { httpRecvServer?.close() } catch (_: Throwable) {}
        try { if (multicastLock?.isHeld == true) multicastLock?.release() } catch (_: Throwable) {}
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Throwable) {}
        ioExecutor.shutdownNow()
    }
}
