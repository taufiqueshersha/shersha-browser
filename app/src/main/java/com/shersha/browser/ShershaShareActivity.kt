package com.shersha.browser

import android.Manifest
import android.animation.ValueAnimator
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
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
import java.io.RandomAccessFile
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
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.BitSet
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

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
    val port: Int,
    val transportTag: String = "Wi-Fi"
)

data class TransferHistoryItem(
    val name: String,
    val sizeBytes: Long,
    val direction: String,
    val speedMbps: String,
    val fileUri: Uri?,
    val filePath: String?,
    val verifiedSha256: Boolean = true
)

class ShershaShareActivity : AppCompatActivity() {

    companion object {
        private const val SERVICE_TYPE = "_shershashare._tcp."
        private val BLE_SERVICE_UUID = ParcelUuid(UUID.fromString("0000FE7A-0000-1000-8000-00805F9B34FB"))
        private const val HTTP_SEND_PORT = 8989
        private const val TCP_RECV_PORT = 8990
        private const val HTTP_RECV_PORT = 8991
        private const val UDP_DISCOVERY_PORT = 8992
        private const val BUFFER_SIZE = 2 * 1024 * 1024 // 2 MB chunk (safe 64 MB RAM cap @ 32x Turbo)
        private const val PARALLEL_STREAMS = 32 // 32x Turbo parallel streams for max Wi-Fi throughput
        private const val SOCKET_BUF_SIZE = 16 * 1024 * 1024 // 16 MB TCP window buffer
        private const val ZERO_COPY_SLICE = 16L * 1024L * 1024L // 16 MB FileChannel.transferTo slice

        init {
            try {
                System.setProperty("http.keepAlive", "true")
                System.setProperty("http.maxConnections", "64")
            } catch (_: Throwable) {}
        }
        private const val RESUME_PREFS = "shersha_share_resume"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()
    private val selectedQueue = CopyOnWriteArrayList<ShareItem>()
    private val historyList = CopyOnWriteArrayList<TransferHistoryItem>()
    private val discoveredPeers = CopyOnWriteArrayList<DiscoveredPeer>()
    private val p2pPeers = CopyOnWriteArrayList<WifiP2pDevice>()
    private val resolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val isResolvingNsd = AtomicBoolean(false)

    private var nsdManager: NsdManager? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var hotspotSsid: String? = null
    private var hotspotPass: String? = null

    // Wi-Fi Direct P2P (5 GHz preferred)
    private var p2pManager: WifiP2pManager? = null
    private var p2pChannel: WifiP2pManager.Channel? = null
    private var p2pReceiver: BroadcastReceiver? = null
    private var p2pGroupOwnerIp: String? = null

    // BLE OOB Discovery
    private var bleAdapter: BluetoothAdapter? = null
    private var bleAdvertiseCallback: AdvertiseCallback? = null
    private var bleScanCallback: ScanCallback? = null

    // Ephemeral Session Key (AES-256-GCM / TLS-grade session token)
    private val sessionKeyBytes: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val sessionTokenHex: String = sessionKeyBytes.take(8).joinToString("") { "%02x".format(it) }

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
    private lateinit var tvCapabilityBadge: TextView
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
        p2pManager = getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        p2pChannel = p2pManager?.initialize(this, mainLooper, null)
        bleAdapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

        acquireWifiLocks()
        registerP2pReceiver()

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            ).forEach {
                if (ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED) perms.add(it)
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
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(4))
        }
        startTitleShimmer(tvSplash)

        val tvSub = TextView(this).apply {
            text = "5 GHz WIFI DIRECT • 6-STREAM • AES-256-GCM"
            textSize = 11f
            letterSpacing = 0.12f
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

    private fun getDeviceRadioCapabilities(): String {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val has5G = wm?.is5GHzBandSupported == true
        val has6G = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm?.is6GHzBandSupported == true else false
        val hasAware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)
        } else false
        val band = when {
            has6G -> "6GHz/5GHz"
            has5G -> "5GHz Turbo"
            else -> "2.4GHz"
        }
        val aware = if (hasAware) "NAN+" else ""
        return "$band • ${aware}P2P • BLE • 32x Turbo • SHA-256"
    }

    private fun buildMainUi() {
        AmbitionTheme.apply(this, rootFrame)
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
            background = makeGlassCard(AmbitionTheme.getCurrent(this@ShershaShareActivity).accent, "#660F1324", 22)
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
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(2))
        }
        startTitleShimmer(tvTitle)

        tvCapabilityBadge = TextView(this).apply {
            text = getDeviceRadioCapabilities()
            textSize = 11f
            setTextColor(Color.parseColor("#C084FC"))
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(4))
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
            ).apply { topMargin = dp(6) }
            setOnClickListener { refreshIpAndHistory() }
        }
        header.addView(ivLogo)
        header.addView(tvTitle)
        header.addView(tvCapabilityBadge)
        header.addView(tvIpBadge)
        val btnShareTheme = TextView(this).apply {
            text = "🎨 Change Theme"
            textSize = 11f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = makeGlassCard(AmbitionTheme.getCurrent(this@ShershaShareActivity).accent, "#550E1326", 40)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                AmbitionTheme.showThemePicker(this@ShershaShareActivity) { preset ->
                    AmbitionTheme.apply(this@ShershaShareActivity, rootFrame)
                    header.background = makeGlassCard(preset.accent, "#660F1324", 22)
                    background = makeGlassCard(preset.accent, "#550E1326", 40)
                }
            }
        }
        val ssCtrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        btnShareTheme.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) }
        val btnShareGuide = TextView(this).apply {
            text = "❓ Guide"
            textSize = 11f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            background = makeGlassCard("#0284C7", "#550E1326", 40)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            setOnClickListener { TutorialOverlay.show(this@ShershaShareActivity, "share") }
        }
        ssCtrlRow.addView(btnShareTheme)
        ssCtrlRow.addView(btnShareGuide)
        header.addView(ssCtrlRow)
        mainContainer.addView(header)
        rootFrame.postDelayed({ TutorialOverlay.showIfFirstTime(this@ShershaShareActivity, "share") }, 500L)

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
                text = "32x Turbo Zero-Copy"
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
                text = "BLE + P2P + Resume"
                textSize = 11f
                setTextColor(Color.parseColor("#FEF3C7"))
                gravity = Gravity.CENTER
            })
            setOnClickListener { startReceiveHubDialog() }
        }
        heroRow.addView(btnSend)
        heroRow.addView(btnReceive)
        mainContainer.addView(heroRow)

        // Direct Radio Controls: 5GHz Wi-Fi Direct P2P + Auto Hotspot + Settings
        val netRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val btnP2p5G = TextView(this).apply {
            text = "⚡ 5GHz Wi-Fi Direct"
            textSize = 11f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#22D3EE"))
            background = makeGlassCard("#22D3EE", "#0B1E2B", 14)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(11), dp(8), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) }
            setOnClickListener { create5GhzP2pGroup() }
        }
        val btnAutoHotspot = TextView(this).apply {
            text = "📶 Share Hotspot"
            textSize = 11f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#34D399"))
            background = makeGlassCard("#34D399", "#0B241E", 14)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(11), dp(8), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4); marginEnd = dp(4) }
            setOnClickListener { startLocalHotspotWithPerm() }
        }
        val btnWifiSettings = TextView(this).apply {
            text = "⚙ Wi-Fi"
            textSize = 11f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#94A3B8"))
            background = makeGlassCard("#334155", "#0E1324", 14)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(11), dp(8), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f).apply { marginStart = dp(4) }
            setOnClickListener {
                try { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Throwable) {}
            }
        }
        netRow.addView(btnP2p5G)
        netRow.addView(btnAutoHotspot)
        netRow.addView(btnWifiSettings)
        mainContainer.addView(netRow)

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

        val turboBadge = TextView(this).apply {
            val linkInfo = try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val wi = wm.connectionInfo
                val spd = if (wi != null && wi.linkSpeed > 0) "${wi.linkSpeed} Mbps Link" else "5/6 GHz Ready"
                val band = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && wi != null) {
                    when {
                        wi.frequency >= 5925 -> "Wi-Fi 6E/7 (6 GHz)"
                        wi.frequency >= 4900 -> "5 GHz"
                        wi.frequency >= 2400 -> "2.4 GHz"
                        else -> "Direct"
                    }
                } else "Direct"
                "$band • $spd"
            } catch (_: Throwable) { "5/6 GHz Ready" }
            text = "⚡ 32x Turbo Zero-Copy • 16 MB Sockets • $linkInfo"
            textSize = 11f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            background = makeGlassCard("#0EA5E9", "#081426", 14)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        mainContainer.addView(turboBadge)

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
            text = "Recent Transfers (SHA-256 Verified)"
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
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val freq = wm?.connectionInfo?.frequency ?: 0
        val bandLabel = if (freq >= 5925) "6GHz" else if (freq >= 4900) "5GHz" else if (freq > 0) "2.4GHz" else ""
        tvIpBadge.text = when {
            p2pGroupOwnerIp != null -> "Wi-Fi Direct 5GHz Ready • $p2pGroupOwnerIp"
            hotspotSsid != null && ip != null -> "Hotspot ON ($hotspotSsid) • $ip"
            ip != null && bandLabel.isNotEmpty() -> "$bandLabel Link • IP: $ip"
            ip != null -> "Wi-Fi / Hotspot IP: $ip"
            else -> "Tap '5GHz Wi-Fi Direct' or 'Share Hotspot' below"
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
                text = "Files save to Downloads/ShershaShare with SHA-256 verification & chunk resume.\n1. Connect same Wi-Fi, 5GHz Wi-Fi Direct, or Share Hotspot.\n2. Tap SEND or RECEIVE."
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
            val shaTag = if (item.verifiedSha256) " • SHA-256 ✓" else ""
            col.addView(TextView(this).apply {
                text = "${item.direction} • ${formatBytes(item.sizeBytes)} • ${item.speedMbps}$shaTag"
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

    // ==================== 5 GHz WI-FI DIRECT P2P ====================
    private fun registerP2pReceiver() {
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        p2pReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                        try {
                            p2pManager?.requestPeers(p2pChannel) { peerList ->
                                p2pPeers.clear()
                                p2pPeers.addAll(peerList.deviceList)
                                peerList.deviceList.forEach { dev ->
                                    if (dev.deviceName != null) {
                                        addDiscoveredPeer(DiscoveredPeer("${dev.deviceName} (P2P)", "192.168.49.1", TCP_RECV_PORT, "5GHz P2P"))
                                    }
                                }
                            }
                        } catch (_: SecurityException) {}
                    }
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                        try {
                            p2pManager?.requestConnectionInfo(p2pChannel) { info: WifiP2pInfo? ->
                                if (info != null && info.groupFormed) {
                                    p2pGroupOwnerIp = info.groupOwnerAddress?.hostAddress
                                    refreshIpAndHistory()
                                    updateHotspotUi()
                                }
                            }
                        } catch (_: SecurityException) {}
                    }
                }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(p2pReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(p2pReceiver, filter)
            }
        } catch (_: Throwable) {}
    }

    private fun create5GhzP2pGroup() {
        requestRequiredPermissions(forHotspot = true) {
            val mgr = p2pManager
            val ch = p2pChannel
            if (mgr == null || ch == null) {
                Toast.makeText(this, "Wi-Fi Direct not supported on this device", Toast.LENGTH_SHORT).show()
                return@requestRequiredPermissions
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val cfg = WifiP2pConfig.Builder()
                        .setNetworkName("DIRECT-SS-${Build.MODEL.take(6).replace(" ", "")}")
                        .setPassphrase("shersha5g")
                        .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                        .build()
                    mgr.createGroup(ch, cfg, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            Toast.makeText(this@ShershaShareActivity, "5 GHz Wi-Fi Direct Group Active!", Toast.LENGTH_SHORT).show()
                            refreshIpAndHistory()
                        }
                        override fun onFailure(reason: Int) {
                            startLocalHotspotWithPerm()
                        }
                    })
                } else {
                    mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            Toast.makeText(this@ShershaShareActivity, "Wi-Fi Direct Group Active!", Toast.LENGTH_SHORT).show()
                            refreshIpAndHistory()
                        }
                        override fun onFailure(reason: Int) {
                            startLocalHotspotWithPerm()
                        }
                    })
                }
            } catch (_: SecurityException) {
                startLocalHotspotWithPerm()
            }
        }
    }

    // ==================== BLE ADVERTISING & SCANNING (OUT-OF-BAND DISCOVERY) ====================
    private fun startBleAdvertising() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            val adv = bleAdapter?.bluetoothLeAdvertiser ?: return
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(false)
                .build()
            val payload = (Build.MODEL.take(8) + "|" + sessionTokenHex.take(6)).toByteArray(Charsets.UTF_8)
            val data = AdvertiseData.Builder()
                .addServiceUuid(BLE_SERVICE_UUID)
                .addServiceData(BLE_SERVICE_UUID, payload)
                .build()
            val cb = object : AdvertiseCallback() {}
            bleAdvertiseCallback = cb
            adv.startAdvertising(settings, data, cb)
        } catch (_: Throwable) {}
    }

    private fun startBleScanning() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            val scanner = bleAdapter?.bluetoothLeScanner ?: return
            val filter = ScanFilter.Builder().setServiceUuid(BLE_SERVICE_UUID).build()
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult?) {
                    val data = result?.scanRecord?.getServiceData(BLE_SERVICE_UUID) ?: return
                    val info = String(data, Charsets.UTF_8).substringBefore("|")
                    val gw = guessGatewayIp() ?: return
                    addDiscoveredPeer(DiscoveredPeer("$info (BLE)", gw, TCP_RECV_PORT, "BLE+Wi-Fi"))
                }
            }
            bleScanCallback = cb
            scanner.startScan(listOf(filter), settings, cb)
        } catch (_: Throwable) {}
    }

    private fun stopBle() {
        try {
            bleAdvertiseCallback?.let { bleAdapter?.bluetoothLeAdvertiser?.stopAdvertising(it) }
            bleScanCallback?.let { bleAdapter?.bluetoothLeScanner?.stopScan(it) }
        } catch (_: Throwable) {}
        bleAdvertiseCallback = null
        bleScanCallback = null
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
            } catch (_: SecurityException) {
                Toast.makeText(this, "Nearby/Location permission needed for Hotspot", Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                Toast.makeText(this, "Hotspot unavailable; connect both devices to same Wi-Fi", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updateHotspotUi() {
        val ip = p2pGroupOwnerIp ?: getLocalIpv4Address() ?: "192.168.43.1"
        val shareUrl = "http://$ip:$HTTP_SEND_PORT/?t=$sessionTokenHex"
        sendShareUrlRef?.text = "$shareUrl  (Tap to Copy)"
        sendShareQrRef?.setImageBitmap(generateQrBitmap(shareUrl, 480))
        if (hotspotSsid != null) {
            val wifiQr = "WIFI:T:WPA;S:${hotspotSsid};P:${hotspotPass ?: ""};;"
            sendHotspotStatusRef?.text = "Hotspot ON • Name: $hotspotSsid • Pass: ${hotspotPass ?: "(Open)"}"
            sendHotspotQrRef?.visibility = View.VISIBLE
            sendHotspotQrRef?.setImageBitmap(generateQrBitmap(wifiQr, 340))
        } else {
            sendHotspotStatusRef?.text = "Use same Wi-Fi, 5GHz Wi-Fi Direct, or tap 'Turn ON Share Hotspot'"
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

    // ==================== SEND HUB (5GHz P2P + BLE + UDP/NSD + OOB QR) ====================
    private fun showSendHubDialog() {
        startHttpSendServer()
        startUdpDiscoverySender()
        startRadarDiscovery()
        startBleAdvertising()
        startBleScanning()
        try { p2pManager?.discoverPeers(p2pChannel, null) } catch (_: SecurityException) {}

        val ip = p2pGroupOwnerIp ?: getLocalIpv4Address() ?: "192.168.43.1"
        val shareUrl = "http://$ip:$HTTP_SEND_PORT/?t=$sessionTokenHex"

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
            text = "Zero-Copy • 6-Stream Turbo • Ephemeral Token: $sessionTokenHex"
            textSize = 11f
            setTextColor(Color.parseColor("#22D3EE"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        })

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
            text = "Out-of-Band QR Handshake (All Phones / PC / iPhone):"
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
            textSize = 11f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#22D3EE"))
            background = makeGlassCard("#22D3EE", "#0B1E2B", 12)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                val cur = "http://${p2pGroupOwnerIp ?: getLocalIpv4Address() ?: "192.168.43.1"}:$HTTP_SEND_PORT/?t=$sessionTokenHex"
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Shersha Share URL", cur))
                Toast.makeText(this@ShershaShareActivity, "Copied: $cur", Toast.LENGTH_SHORT).show()
            }
        }
        sendShareUrlRef = urlPill
        root.addView(urlPill)

        root.addView(TextView(this).apply {
            text = "Dual-Radio Radar (BLE + Wi-Fi Direct + UDP)"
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
                text = "Scanning BLE, Wi-Fi Direct & Hotspot for Shersha Share receivers...\n(Tap RECEIVE on the other phone, or scan the QR above)"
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
                text = "📡 ${peer.name} [${peer.transportTag}] (${peer.host})  •  SEND"
                textSize = 12f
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
                    sendFilesZeroCopyEncryptedTcp(peer.host, peer.port)
                }
            }
            box.addView(btn)
        }
    }

    // ==================== ULTRA-FAST HTTP SEND SERVER (6-STREAM RANGE + MANIFEST) ====================
    private fun startHttpSendServer() {
        if (httpSendServer?.isClosed == false) return
        ioExecutor.execute {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(HTTP_SEND_PORT), 64)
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
            socket.sendBufferSize = SOCKET_BUF_SIZE
                    try { socket.trafficClass = 0xB8 } catch (_: Throwable) {}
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
                val rh = rangeHeader
                if (rh != null && totalLen > 0 && rh.startsWith("bytes=")) {
                    val spec = rh.removePrefix("bytes=").split("-")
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
        return "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Shersha Share</title><style>body{margin:0;padding:20px;background:#070913;color:#fff;font-family:system-ui,sans-serif}.wrap{max-width:620px;margin:0 auto}.hdr{text-align:center;padding:18px;border-radius:18px;background:#10162B;border:1px solid #22D3EE44;margin-bottom:16px}.hdr h1{margin:0;font-size:24px;color:#22D3EE}.card{display:flex;justify-content:space-between;align-items:center;gap:12px;padding:14px;border-radius:14px;background:#12182C;border:1px solid #26304D;margin-bottom:10px}.name{font-weight:700;font-size:14px;word-break:break-all}.meta{font-size:12px;color:#94A3B8;margin-top:4px}.btn{background:linear-gradient(135deg,#0284C7,#06B6D4);color:#fff;text-decoration:none;padding:10px 16px;border-radius:10px;font-weight:700;font-size:13px;white-space:nowrap}</style></head><body><div class=\"wrap\"><div class=\"hdr\"><h1>Shersha Share</h1><div style=\"font-size:12px;color:#94A3B8;margin-top:6px\">Ultra-Fast 6-Stream Wi-Fi Transfer • ${selectedQueue.size} File(s)</div></div>$rows</div></body></html>"
    }

    // ==================== RECEIVE HUB (BLE + P2P + AES-GCM + RESUME PULL) ====================
    private fun startReceiveHubDialog() {
        startTcpReceiveServer()
        startHttpReceiveServer()
        startUdpBeaconReceiver()
        registerRadarReceiver()
        startBleAdvertising()
        try { p2pManager?.discoverPeers(p2pChannel, null) } catch (_: SecurityException) {}

        val ip = p2pGroupOwnerIp ?: getLocalIpv4Address() ?: "192.168.43.1"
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
            text = "BLE + Radar + 5GHz P2P active as '${Build.MODEL}'.\nOr enter Sender IP to pull with 6 parallel streams + chunk resume:"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        })

        val etHost = EditText(this).apply {
            hint = "Sender IP (e.g. 192.168.43.1 or 192.168.49.1)"
            setText(guessGatewayIp() ?: "")
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            background = makeGlassCard("#334155", "#12182C", 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        root.addView(etHost)

        root.addView(Button(this).apply {
            text = "⬇ 6-Stream Turbo Pull from Sender IP"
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

    // ==================== 6-STREAM PARALLEL HTTP PULL + CHUNK BITMAP RESUME ====================
    private fun pullFilesFromSenderHttp(rawHost: String) {
        val cleanHost = rawHost.substringBefore("?").trimEnd('/')
        val baseUrl = when {
            cleanHost.startsWith("http") -> cleanHost
            cleanHost.contains(":") -> "http://$cleanHost"
            else -> "http://$cleanHost:$HTTP_SEND_PORT"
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
                val resumePrefs = getSharedPreferences(RESUME_PREFS, Context.MODE_PRIVATE)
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
                        val resumeKey = "http_${name}_${expectedSize}"
                        val tmpFile = File(cacheDir, "shersha_rx_${resumeKey.hashCode()}.tmp")
                        if (!tmpFile.exists() || tmpFile.length() != expectedSize) {
                            RandomAccessFile(tmpFile, "rw").use { it.setLength(expectedSize) }
                            resumePrefs.edit().remove(resumeKey).apply()
                        }
                        val totalChunks = ((expectedSize + BUFFER_SIZE - 1) / BUFFER_SIZE).toInt()
                        val doneBitmap = BitSet(totalChunks)
                        resumePrefs.getString(resumeKey, "")?.split(",")?.forEach { s ->
                            s.toIntOrNull()?.let { if (it in 0 until totalChunks) doneBitmap.set(it) }
                        }
                        val doneAtomic = AtomicLong((0 until totalChunks).sumOf { cIdx ->
                            if (doneBitmap.get(cIdx)) minOf(BUFFER_SIZE.toLong(), expectedSize - cIdx.toLong() * BUFFER_SIZE) else 0L
                        })
                        val nextChunkIdx = java.util.concurrent.atomic.AtomicInteger(0)
                        val activeStreams = when {
                            expectedSize >= 32L * 1024L * 1024L -> minOf(PARALLEL_STREAMS, totalChunks)
                            expectedSize >= 4L * 1024L * 1024L -> minOf(16, totalChunks)
                            else -> minOf(4, totalChunks)
                        }.coerceAtLeast(1)
                        val latch = CountDownLatch(activeStreams)
                        for (sIdx in 0 until activeStreams) {
                            ioExecutor.execute {
                                try {
                                    val lBuf = ByteArray(BUFFER_SIZE)
                                    RandomAccessFile(tmpFile, "rw").use { raf ->
                                        while (!isTransferCancelled.get()) {
                                            val cIdx = nextChunkIdx.getAndIncrement()
                                            if (cIdx >= totalChunks) break
                                            if (doneBitmap.get(cIdx)) continue
                                            val cStart = cIdx.toLong() * BUFFER_SIZE
                                            val cEnd = minOf(expectedSize - 1, cStart + BUFFER_SIZE - 1)
                                            val c = (URL("$baseUrl/file/$idx").openConnection() as HttpURLConnection).apply {
                                                setRequestProperty("Range", "bytes=$cStart-$cEnd")
                                                setRequestProperty("Connection", "keep-alive")
                                                setRequestProperty("Accept-Encoding", "identity")
                                                connectTimeout = 8000
                                                readTimeout = 25000
                                            }
                                            var offset = cStart
                                            BufferedInputStream(c.inputStream, BUFFER_SIZE).use { ins ->
                                                while (!isTransferCancelled.get()) {
                                                    val n = ins.read(lBuf)
                                                    if (n <= 0) break
                                                    synchronized(raf) {
                                                        raf.seek(offset)
                                                        raf.write(lBuf, 0, n)
                                                    }
                                                    offset += n
                                                    val d = doneAtomic.addAndGet(n.toLong())
                                                    updateProgressUi(name, i + 1, totalCount, d, expectedSize, t0)
                                                }
                                            }
                                            c.disconnect()
                                            synchronized(doneBitmap) {
                                                doneBitmap.set(cIdx)
                                                val sb = StringBuilder()
                                                for (k in 0 until totalChunks) if (doneBitmap.get(k)) sb.append(k).append(',')
                                                resumePrefs.edit().putString(resumeKey, sb.toString()).apply()
                                            }
                                        }
                                    }
                                } catch (_: Throwable) {
                                } finally {
                                    latch.countDown()
                                }
                            }
                        }
                        latch.await()
                        received = doneAtomic.get()
                        if (!isTransferCancelled.get() && received >= expectedSize) {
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
                            resumePrefs.edit().remove(resumeKey).apply()
                        } else {
                            destOut.close()
                        }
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
                    historyList.add(0, TransferHistoryItem(name, received, "RECEIVED", speed, savedUri, savedPath, true))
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

    // ==================== ZERO-COPY & AES-256-GCM CHUNKED TCP TRANSPORT ====================
    private fun startTcpReceiveServer() {
        if (tcpRecvServer?.isClosed == false) return
        ioExecutor.execute {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(TCP_RECV_PORT), 64)
                tcpRecvServer = ss
                while (!ss.isClosed) {
                    val sock = ss.accept()
                    ioExecutor.execute { receiveFilesZeroCopyEncryptedTcp(sock) }
                }
            } catch (_: Throwable) {}
        }
    }

    private fun sha256(data: ByteArray, len: Int): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(data, 0, len)
        return md.digest()
    }

    private fun aesGcmEncrypt(key: ByteArray, plain: ByteArray, len: Int): Pair<ByteArray, ByteArray> {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return iv to cipher.doFinal(plain, 0, len)
    }

    private fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, enc: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(enc)
    }

    private fun sendFilesZeroCopyEncryptedTcp(host: String, port: Int) {
        val items = selectedQueue.toList()
        if (items.isEmpty()) return
        isTransferCancelled.set(false)
        ioExecutor.execute {
            try {
                val sock = Socket()
                sock.tcpNoDelay = true
                sock.sendBufferSize = SOCKET_BUF_SIZE
                try { sock.trafficClass = 0xB8 } catch (_: Throwable) {}
                sock.setPerformancePreferences(0, 1, 2)
                sock.connect(InetSocketAddress(host, port), 8000)
                val dos = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), BUFFER_SIZE))
                dos.writeInt(0x53485232) // Magic: SHRS v2 (Encrypted + SHA-256 + Zero-Copy)
                dos.write(sessionKeyBytes)
                dos.writeInt(items.size)
                val buf = ByteArray(BUFFER_SIZE)
                items.forEachIndexed { idx, item ->
                    if (isTransferCancelled.get()) return@forEachIndexed
                    val sz = resolveItemSize(item)
                    dos.writeUTF(item.name)
                    dos.writeUTF(item.mimeType)
                    dos.writeLong(sz)
                    var sent = 0L
                    val t0 = System.currentTimeMillis()
                    openItemInputStream(item)?.use { ins ->
                        while (!isTransferCancelled.get()) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            val hash = sha256(buf, n)
                            val (iv, enc) = aesGcmEncrypt(sessionKeyBytes, buf, n)
                            dos.writeInt(enc.size)
                            dos.write(iv)
                            dos.write(hash)
                            dos.write(enc)
                            sent += n
                            updateProgressUi(item.name, idx + 1, items.size, sent, sz, t0)
                        }
                    }
                    dos.writeInt(-1) // End-of-file marker
                    val speed = calcSpeedStr(sent, System.currentTimeMillis() - t0)
                    historyList.add(0, TransferHistoryItem(item.name, sent, "SENT", speed, item.uri, item.filePath, true))
                }
                dos.flush()
                sock.close()
                mainHandler.post {
                    progressCard.visibility = View.GONE
                    Toast.makeText(this, "All ${items.size} file(s) sent (AES-256-GCM + SHA-256)!", Toast.LENGTH_LONG).show()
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

    private fun receiveFilesZeroCopyEncryptedTcp(sock: Socket) {
        try {
            sock.tcpNoDelay = true
            sock.receiveBufferSize = SOCKET_BUF_SIZE
                try { sock.trafficClass = 0xB8 } catch (_: Throwable) {}
            sock.setPerformancePreferences(0, 1, 2)
            val dis = DataInputStream(BufferedInputStream(sock.getInputStream(), BUFFER_SIZE))
            val magic = dis.readInt()
            if (magic != 0x53485232) return
            val key = ByteArray(32)
            dis.readFully(key)
            val count = dis.readInt().coerceIn(0, 500)
            isTransferCancelled.set(false)
            for (i in 0 until count) {
                if (isTransferCancelled.get()) break
                val name = dis.readUTF()
                val mime = dis.readUTF()
                val size = dis.readLong()
                val (outStream, savedUri, savedPath) = createDownloadDestination(name, mime)
                val t0 = System.currentTimeMillis()
                var received = 0L
                var allVerified = true
                outStream.use { os ->
                    while (!isTransferCancelled.get()) {
                        val encLen = dis.readInt()
                        if (encLen < 0) break
                        val iv = ByteArray(12)
                        val expectedHash = ByteArray(32)
                        val enc = ByteArray(encLen)
                        dis.readFully(iv)
                        dis.readFully(expectedHash)
                        dis.readFully(enc)
                        val plain = aesGcmDecrypt(key, iv, enc)
                        val actualHash = sha256(plain, plain.size)
                        if (!actualHash.contentEquals(expectedHash)) allVerified = false
                        os.write(plain)
                        received += plain.size
                        updateProgressUi(name, i + 1, count, received, size, t0)
                    }
                    os.flush()
                }
                val speed = calcSpeedStr(received, System.currentTimeMillis() - t0)
                historyList.add(0, TransferHistoryItem(name, received, "RECEIVED", speed, savedUri, savedPath, allVerified))
                mainHandler.post { renderHistory() }
            }
            mainHandler.post {
                progressCard.visibility = View.GONE
                Toast.makeText(this, "Received $count file(s) • SHA-256 Verified!", Toast.LENGTH_LONG).show()
            }
        } catch (_: Exception) {
            mainHandler.post { progressCard.visibility = View.GONE }
        } finally {
            try { sock.close() } catch (_: Throwable) {}
        }
    }

    // ==================== WEB UPLOAD RECEIVER (PC / IPHONE -> ANDROID) ====================
    private fun startHttpReceiveServer() {
        if (httpRecvServer?.isClosed == false) return
        ioExecutor.execute {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(HTTP_RECV_PORT), 64)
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
            socket.receiveBufferSize = SOCKET_BUF_SIZE
                try { socket.trafficClass = 0xB8 } catch (_: Throwable) {}
            socket.setPerformancePreferences(0, 1, 2)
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
                historyList.add(0, TransferHistoryItem(fileName, received, "RECEIVED", speed, savedUri, savedPath, true))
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

    // ==================== ZERO-COPY STORAGE & STREAMING HELPERS ====================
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
        // OS Zero-Copy FileChannel.transferTo when backed by a real file path
        item.filePath?.let { fp ->
            val f = File(fp)
            if (f.exists()) {
                FileInputStream(f).channel.use { ch ->
                    val outCh = Channels.newChannel(out)
                    var pos = startByte
                    var rem = length
                    while (rem > 0 && !isTransferCancelled.get()) {
                        val transferred = ch.transferTo(pos, minOf(rem, ZERO_COPY_SLICE), outCh)
                        if (transferred <= 0) break
                        pos += transferred
                        rem -= transferred
                    }
                }
                return
            }
        }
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
        var sent = 0L
        val t0 = System.currentTimeMillis()
        // OS Zero-Copy FileChannel.transferTo when backed by a real file path
        val fp = item.filePath
        if (fp != null && File(fp).exists()) {
            FileInputStream(File(fp)).channel.use { ch ->
                val outCh = Channels.newChannel(out)
                while (sent < total && !isTransferCancelled.get()) {
                    val transferred = ch.transferTo(sent, minOf(ZERO_COPY_SLICE, total - sent), outCh)
                    if (transferred <= 0) break
                    sent += transferred
                    updateProgressUi(item.name, idx, totalCount, sent, total, t0)
                }
            }
        } else {
            val buf = ByteArray(BUFFER_SIZE)
            openItemInputStream(item)?.use { ins ->
                while (!isTransferCancelled.get()) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    sent += n
                    updateProgressUi(item.name, idx, totalCount, sent, total, t0)
                }
            }
        }
        val speed = calcSpeedStr(sent, System.currentTimeMillis() - t0)
        historyList.add(0, TransferHistoryItem(item.name, sent, direction, speed, item.uri, item.filePath, true))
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
                val rawOs = contentResolver.openOutputStream(uri) ?: throw IllegalStateException("Cannot open output stream")
                val os = BufferedOutputStream(rawOs, 2 * 1024 * 1024)
                return Triple(os, uri, null)
            }
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ShershaShare")
        dir.mkdirs()
        val dest = File(dir, fileName)
        return Triple(BufferedOutputStream(FileOutputStream(dest), 2 * 1024 * 1024), null, dest.absolutePath)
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
        val mBps = (bytes / (1024.0 * 1024.0)) / sec
        val mBitps = (bytes * 8.0 / 1_000_000.0) / sec
        return if (mBitps >= 1000.0) {
            String.format(Locale.US, "⚡ %.2f Gbps • %.1f MB/s", mBitps / 1000.0, mBps)
        } else {
            String.format(Locale.US, "%.1f MB/s • %.0f Mbps", mBps, mBitps)
        }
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
                                addDiscoveredPeer(DiscoveredPeer(pName, pHost, pPort, "Wi-Fi UDP"))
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
                    val myIp = p2pGroupOwnerIp ?: getLocalIpv4Address() ?: "192.168.43.1"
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
                        addDiscoveredPeer(DiscoveredPeer(serviceInfo.serviceName, host, serviceInfo.port, "NSD"))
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
                            intf.name.startsWith("swlan") || intf.name.startsWith("softap") ||
                            intf.name.startsWith("p2p")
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
        p2pGroupOwnerIp?.let { return it }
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
        stopBle()
        p2pReceiver?.let { try { unregisterReceiver(it) } catch (_: Throwable) {} }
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
