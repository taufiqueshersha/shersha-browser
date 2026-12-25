package com.shersha.browser

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

class ShershaPlayerActivity : AppCompatActivity() {

    data class VideoItem(
        val id: Long,
        val title: String,
        val uri: Uri,
        val filePath: String,
        val durationMs: Long,
        val sizeBytes: Long,
        val width: Int,
        val height: Int,
        val folderName: String,
        val dateAdded: Long,
        val isVault: Boolean = false
    )

    data class FolderItem(
        val name: String,
        val videos: List<VideoItem>,
        val totalSize: Long
    )

    private val thumbCache = object : LruCache<Long, Bitmap>(80) {}
    private val thumbPool = Executors.newFixedThreadPool(3)
    private val prefs by lazy { getSharedPreferences("shersha_player_prefs", Context.MODE_PRIVATE) }

    private var allVideos: List<VideoItem> = emptyList()
    private var vaultVideos: List<VideoItem> = emptyList()
    private var folders: List<FolderItem> = emptyList()
    private var selectedFolder: String? = null
    private var activeTab = 0 // 0=Folders, 1=All Videos, 2=Private Vault
    private var vaultUnlocked = false
    private var sortMode = 0 // 0=Newest, 1=Name, 2=Size, 3=Duration
    private var searchQuery = ""

    private lateinit var rootFrame: FrameLayout
    private lateinit var recycler: RecyclerView
    private lateinit var tvStats: TextView
    private lateinit var tvFolderHeader: TextView
    private lateinit var tabFolders: TextView
    private lateinit var tabAllVideos: TextView
    private lateinit var tabVault: TextView
    private lateinit var btnSort: TextView
    private lateinit var btnPinSettings: TextView
    private lateinit var permBox: LinearLayout
    private lateinit var permTitle: TextView
    private lateinit var permSub: TextView
    private lateinit var btnPerm: TextView
    private lateinit var emptyText: TextView

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        refreshPermissionsAndLoad()
    }

    private val deleteRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        if (res.resultCode == RESULT_OK) {
            Toast.makeText(this, "Deleted permanently", Toast.LENGTH_SHORT).show()
            loadVideosAsync()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val incomingUri = intent?.data
        if (incomingUri != null && intent?.action == Intent.ACTION_VIEW) {
            val title = incomingUri.lastPathSegment ?: "Shersha Video"
            startActivity(Intent(this, VideoPlayerActivity::class.java).apply {
                putExtra("video_uri", incomingUri.toString())
                putExtra("video_title", title)
            })
            finish()
            return
        }

        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = Color.parseColor("#090B14")
        window.navigationBarColor = Color.parseColor("#090B14")
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false

        buildUi()
        showAnimatedSplash()
        refreshPermissionsAndLoad(autoRequest = true)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionsAndLoad(autoRequest = false)
    }

    override fun onStop() {
        super.onStop()
        if (vaultUnlocked) {
            vaultUnlocked = false
            if (activeTab == 2) {
                activeTab = 0
                selectedFolder = null
                updateTabStyles()
                renderList()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (selectedFolder != null) {
            selectedFolder = null
            renderList()
            return
        }
        super.onBackPressed()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun pillBg(fillHex: String, strokeHex: String? = null, radiusDp: Int = 14): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun loadAnimatedPlayerLogo(iv: ImageView, cornerPx: Float) {
        iv.clipToOutline = true
        iv.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
            }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val src = ImageDecoder.createSource(assets, "shersha_player_anim.gif")
                val drawable = ImageDecoder.decodeDrawable(src)
                iv.setImageDrawable(drawable)
                if (drawable is AnimatedImageDrawable) {
                    drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    drawable.start()
                    return
                }
            } catch (_: Exception) {}
        }
        iv.setImageResource(R.mipmap.ic_shersha_player)
    }

    private fun startTitleShimmer(tv: TextView) {
        tv.post {
            val w = tv.paint.measureText(tv.text.toString()).coerceAtLeast(320f)
            val colors = intArrayOf(
                Color.WHITE,
                Color.parseColor("#FFB74D"),
                Color.parseColor("#A855F7"),
                Color.parseColor("#22D3EE"),
                Color.WHITE
            )
            android.animation.ValueAnimator.ofFloat(-w, w * 2f).apply {
                duration = 2500L
                repeatCount = android.animation.ValueAnimator.INFINITE
                repeatMode = android.animation.ValueAnimator.RESTART
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { va ->
                    val dx = va.animatedValue as Float
                    tv.paint.shader = android.graphics.LinearGradient(
                        dx, 0f, dx + w, 0f, colors, null, android.graphics.Shader.TileMode.CLAMP
                    )
                    tv.invalidate()
                }
                start()
            }
        }
    }

    private fun showAnimatedSplash() {
        val splash = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#090B14"))
            isClickable = true
            isFocusable = true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val animView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        loadAnimatedPlayerLogo(animView, dp(28).toFloat())
        box.addView(animView, LinearLayout.LayoutParams(dp(120), dp(120)))

        val brand = TextView(this).apply {
            text = "Shersha Player"
            setTextColor(Color.WHITE)
            textSize = 26f
            setTypeface(Typeface.DEFAULT_BOLD)
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(4))
        }
        startTitleShimmer(brand)
        val sub = TextView(this).apply {
            text = "PRO MEDIA ENGINE • ALL AUDIO & VAULT"
            setTextColor(Color.parseColor("#06B6D4"))
            textSize = 11f
            setTypeface(Typeface.DEFAULT_BOLD)
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
        }
        box.addView(brand)
        box.addView(sub)

        splash.addView(box, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        rootFrame.addView(splash, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing && !isDestroyed) {
                splash.animate().alpha(0f).setDuration(320).withEndAction {
                    rootFrame.removeView(splash)
                }.start()
            }
        }, 1500L)
    }

    private fun buildUi() {
        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#090B14"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        AmbitionTheme.apply(this, root)

        // Header (Animated Logo Left + Shimmer Title Right + Action Row Below, Stats Hidden)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
            setBackgroundColor(Color.parseColor("#660D1020"))
        }
        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        loadAnimatedPlayerLogo(logo, dp(14).toFloat())
        brandRow.addView(logo, LinearLayout.LayoutParams(dp(50), dp(50)).apply {
            rightMargin = dp(12)
        })

        val tvTitle = TextView(this).apply {
            text = "Shersha Player"
            setTextColor(Color.WHITE)
            textSize = 22f
            setTypeface(Typeface.DEFAULT_BOLD)
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
        }
        startTitleShimmer(tvTitle)
        brandRow.addView(tvTitle, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        val btnPlayerGuide = TextView(this).apply {
            text = "❓"
            textSize = 14f
            background = pillBg("#1A2038", "#0284C7", 16)
            setPadding(dp(9), dp(5), dp(9), dp(5))
            setOnClickListener { TutorialOverlay.show(this@ShershaPlayerActivity, "player") }
        }
        brandRow.addView(btnPlayerGuide)
        header.addView(brandRow)
        root.postDelayed({ TutorialOverlay.showIfFirstTime(this@ShershaPlayerActivity, "player") }, 500L)

        tvStats = TextView(this).apply {
            text = ""
            visibility = View.GONE
        }
        header.addView(tvStats)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnPinSettings = TextView(this).apply {
            text = "🔑 PIN"
            setTextColor(Color.parseColor("#F59E0B"))
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            background = pillBg("#1A2038", "#334155", 16)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { showSetupOrChangePinDialog() }
        }
        val btnPrivacy = TextView(this).apply {
            text = "🛡"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            background = pillBg("#1A2038", "#334155", 16)
            setPadding(dp(9), dp(5), dp(9), dp(5))
            setOnClickListener {
                val wv = android.webkit.WebView(this@ShershaPlayerActivity).apply {
                    loadUrl("file:///android_asset/privacy_policy.html")
                }
                AlertDialog.Builder(this@ShershaPlayerActivity)
                    .setTitle("Privacy Policy")
                    .setView(wv)
                    .setPositiveButton("Close", null)
                    .show()
            }
        }
        val btnShare = TextView(this).apply {
            text = "⚡ Share"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            background = pillBg("#0F2438", "#0284C7", 16)
            setPadding(dp(11), dp(6), dp(11), dp(6))
            setOnClickListener {
                startActivity(Intent(this@ShershaPlayerActivity, ShershaShareActivity::class.java))
            }
        }
        val btnTheme = TextView(this).apply {
            text = "🎨"
            textSize = 13f
            background = pillBg("#1A2038", AmbitionTheme.getCurrent(this@ShershaPlayerActivity).accent, 16)
            setPadding(dp(9), dp(5), dp(9), dp(5))
            setOnClickListener {
                AmbitionTheme.showThemePicker(this@ShershaPlayerActivity) { preset ->
                    AmbitionTheme.apply(this@ShershaPlayerActivity, root)
                    background = pillBg("#1A2038", preset.accent, 16)
                }
            }
        }
        actionRow.addView(btnTheme, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        actionRow.addView(btnPrivacy, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        actionRow.addView(btnPinSettings, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        actionRow.addView(btnShare, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        btnSort = TextView(this).apply {
            text = "⇅ Newest"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            background = pillBg("#1A2038", "#334155", 16)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { showSortDialog() }
        }
        actionRow.addView(btnSort)

        val btnRefresh = TextView(this).apply {
            text = "↻"
            setTextColor(Color.parseColor("#06B6D4"))
            textSize = 15f
            setTypeface(Typeface.DEFAULT_BOLD)
            background = pillBg("#1A2038", "#334155", 16)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { loadVideosAsync() }
        }
        actionRow.addView(btnRefresh, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(6) })

        header.addView(actionRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        root.addView(header)

        // Search Bar
        val searchWrap = FrameLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val etSearch = EditText(this).apply {
            hint = "Search videos or folders..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 14f
            isSingleLine = true
            background = pillBg("#131728", "#262D47", 14)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    renderList()
                }
            })
        }
        searchWrap.addView(etSearch, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(searchWrap)

        // 3 Tabs Row: Folders | All Videos | Private Vault
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(2), dp(16), dp(8))
        }
        tabFolders = TextView(this).apply {
            text = "📁 Folders"
            gravity = Gravity.CENTER
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, dp(9), 0, dp(9))
            setOnClickListener {
                activeTab = 0
                selectedFolder = null
                updateTabStyles()
                renderList()
            }
        }
        tabAllVideos = TextView(this).apply {
            text = "🎬 All Videos"
            gravity = Gravity.CENTER
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, dp(9), 0, dp(9))
            setOnClickListener {
                activeTab = 1
                selectedFolder = null
                updateTabStyles()
                renderList()
            }
        }
        tabVault = TextView(this).apply {
            text = "🔒 Vault"
            gravity = Gravity.CENTER
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, dp(9), 0, dp(9))
            setOnClickListener { openVaultTab() }
        }
        tabsRow.addView(tabFolders, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(5) })
        tabsRow.addView(tabAllVideos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        tabsRow.addView(tabVault, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply { leftMargin = dp(5) })
        root.addView(tabsRow)

        // Folder Breadcrumb Header
        tvFolderHeader = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            background = pillBg("#11172A", "#1E293B", 10)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                selectedFolder = null
                renderList()
            }
        }
        root.addView(tvFolderHeader, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(16), 0, dp(16), dp(8)) })

        // Permission Card
        permBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = pillBg("#131728", "#7C3AED", 14)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        permTitle = TextView(this).apply {
            text = "Storage Permission Needed"
            setTextColor(Color.WHITE)
            textSize = 14.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
        }
        permSub = TextView(this).apply {
            text = "Allow access so all device videos, Copy, Move, Rename & Delete work smoothly."
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        }
        btnPerm = TextView(this).apply {
            text = "Grant Access"
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            background = pillBg("#7C3AED", null, 10)
            setPadding(dp(16), dp(9), dp(16), dp(9))
        }
        permBox.addView(permTitle)
        permBox.addView(permSub)
        permBox.addView(btnPerm)
        root.addView(permBox, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(16), 0, dp(16), dp(8)) })

        emptyText = TextView(this).apply {
            visibility = View.GONE
            text = "No videos found"
            setTextColor(Color.parseColor("#64748B"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(40), dp(20), dp(40))
        }
        root.addView(emptyText)

        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ShershaPlayerActivity)
            setPadding(dp(16), dp(2), dp(16), dp(16))
            clipToPadding = false
        }
        root.addView(recycler, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        rootFrame.addView(root, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        updateTabStyles()
        setContentView(rootFrame)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { v, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun updateTabStyles() {
        val activeBg = pillBg("#7C3AED", "#A78BFA", 12)
        val idleBg = pillBg("#131728", "#262D47", 12)
        tabFolders.background = if (activeTab == 0) activeBg else idleBg
        tabFolders.setTextColor(if (activeTab == 0) Color.WHITE else Color.parseColor("#94A3B8"))
        tabAllVideos.background = if (activeTab == 1) activeBg else idleBg
        tabAllVideos.setTextColor(if (activeTab == 1) Color.WHITE else Color.parseColor("#94A3B8"))
        tabVault.background = if (activeTab == 2) pillBg("#B45309", "#F59E0B", 12) else idleBg
        tabVault.setTextColor(if (activeTab == 2) Color.WHITE else Color.parseColor("#F59E0B"))
    }

    private fun requiredPermission(): String {
        return if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    }

    private fun hasVideoPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, requiredPermission()) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasAllFilesAccess(): Boolean {
        if (BuildConfig.IS_PLAY_STORE) return true
        return if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
    }

    private fun refreshPermissionsAndLoad(autoRequest: Boolean = false) {
        val hasMedia = hasVideoPermission()
        val hasAll = hasAllFilesAccess()
        when {
            !hasMedia -> {
                permBox.visibility = View.VISIBLE
                permTitle.text = "Video Storage Permission Needed"
                permSub.text = "Allow Shersha Player to show all videos on your device."
                btnPerm.text = "Allow Video Access"
                btnPerm.setOnClickListener { permLauncher.launch(requiredPermission()) }
                if (autoRequest) permLauncher.launch(requiredPermission())
            }
            !hasAll && Build.VERSION.SDK_INT >= 30 -> {
                permBox.visibility = View.VISIBLE
                permTitle.text = "Enable Full File Access (Optional)"
                permSub.text = "Allow All Files Access so Copy, Move, Rename & Permanent Delete work on every folder."
                btnPerm.text = "Enable All Files Access"
                btnPerm.setOnClickListener {
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                            data = Uri.parse("package:$packageName")
                        })
                    } catch (_: Exception) {
                        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }
            }
            else -> {
                permBox.visibility = View.GONE
            }
        }
        loadVideosAsync()
    }

    private fun getVaultDir(): File {
        val dir = File(filesDir, "shersha_vault")
        if (!dir.exists()) dir.mkdirs()
        val nomedia = File(dir, ".nomedia")
        if (!nomedia.exists()) try { nomedia.createNewFile() } catch (_: Exception) {}
        return dir
    }

    private fun loadVideosAsync() {
        Thread {
            val list = mutableListOf<VideoItem>()
            val proj = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.DATE_ADDED
            )
            try {
                contentResolver.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    proj,
                    null,
                    null,
                    "${MediaStore.Video.Media.DATE_ADDED} DESC"
                )?.use { c ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val dataCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
                    val durCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    val sizeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                    val wCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                    val hCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                    val bucketCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                    val dateCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                    while (c.moveToNext()) {
                        val id = c.getLong(idCol)
                        val title = c.getString(nameCol) ?: "Video_$id"
                        val filePath = c.getString(dataCol) ?: ""
                        val dur = c.getLong(durCol).coerceAtLeast(0L)
                        val sz = c.getLong(sizeCol).coerceAtLeast(0L)
                        val w = c.getInt(wCol)
                        val h = c.getInt(hCol)
                        val folder = c.getString(bucketCol)?.takeIf { it.isNotBlank() } ?: "Internal Storage"
                        val dateAdded = c.getLong(dateCol)
                        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                        list.add(VideoItem(id, title, uri, filePath, dur, sz, w, h, folder, dateAdded, false))
                    }
                }
            } catch (_: Exception) {}

            // Scan Private Vault
            val vaultList = mutableListOf<VideoItem>()
            val vDir = getVaultDir()
            vDir.listFiles()?.filter { it.isFile && it.name != ".nomedia" }?.forEach { f ->
                val vidId = (f.absolutePath.hashCode().toLong() and 0x7FFFFFFFL) + 9_000_000_000L
                var dur = 0L
                var w = 0
                var h = 0
                try {
                    val mmr = MediaMetadataRetriever()
                    mmr.setDataSource(f.absolutePath)
                    dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    mmr.release()
                } catch (_: Exception) {}
                vaultList.add(
                    VideoItem(
                        id = vidId,
                        title = f.name,
                        uri = Uri.fromFile(f),
                        filePath = f.absolutePath,
                        durationMs = dur,
                        sizeBytes = f.length(),
                        width = w,
                        height = h,
                        folderName = "Private Vault",
                        dateAdded = f.lastModified() / 1000L,
                        isVault = true
                    )
                )
            }

            val grouped = list.groupBy { it.folderName }
                .map { (name, vids) -> FolderItem(name, vids, vids.sumOf { it.sizeBytes }) }
                .sortedByDescending { it.videos.size }

            runOnUiThread {
                allVideos = list
                vaultVideos = vaultList
                folders = grouped
                tvStats.text = "${list.size} videos • ${grouped.size} folders • ${vaultList.size} hidden"
                renderList()
            }
        }.start()
    }

    private fun openVaultTab() {
        val savedPin = prefs.getString("vault_pin", null)
        if (savedPin == null) {
            promptSetPinDialog {
                vaultUnlocked = true
                activeTab = 2
                selectedFolder = null
                updateTabStyles()
                renderList()
            }
        } else if (!vaultUnlocked) {
            promptVerifyPinDialog(savedPin) {
                vaultUnlocked = true
                activeTab = 2
                selectedFolder = null
                updateTabStyles()
                renderList()
            }
        } else {
            activeTab = 2
            selectedFolder = null
            updateTabStyles()
            renderList()
        }
    }

    private fun showSetupOrChangePinDialog() {
        val savedPin = prefs.getString("vault_pin", null)
        if (savedPin == null) {
            promptSetPinDialog {
                Toast.makeText(this, "Vault PIN set successfully!", Toast.LENGTH_SHORT).show()
            }
        } else {
            promptVerifyPinDialog(savedPin, titleText = "Enter Current PIN to Change") {
                promptSetPinDialog {
                    Toast.makeText(this, "Vault PIN updated!", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun createPinInput(hintStr: String): EditText {
        return EditText(this).apply {
            hint = hintStr
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            filters = arrayOf(InputFilter.LengthFilter(6))
            textSize = 18f
            gravity = Gravity.CENTER
        }
    }

    private fun promptSetPinDialog(onSuccess: () -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val et1 = createPinInput("Enter 4-6 digit PIN")
        val et2 = createPinInput("Confirm PIN")
        box.addView(et1)
        box.addView(et2)
        AlertDialog.Builder(this)
            .setTitle("🔒 Set Private Vault PIN")
            .setView(box)
            .setPositiveButton("Save PIN") { _, _ ->
                val p1 = et1.text.toString().trim()
                val p2 = et2.text.toString().trim()
                when {
                    p1.length < 4 -> Toast.makeText(this, "PIN must be at least 4 digits", Toast.LENGTH_SHORT).show()
                    p1 != p2 -> Toast.makeText(this, "PINs do not match", Toast.LENGTH_SHORT).show()
                    else -> {
                        prefs.edit().putString("vault_pin", p1).apply()
                        onSuccess()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptVerifyPinDialog(expectedPin: String, titleText: String = "🔒 Enter Vault PIN", onSuccess: () -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val et = createPinInput("Enter PIN")
        box.addView(et)
        AlertDialog.Builder(this)
            .setTitle(titleText)
            .setView(box)
            .setPositiveButton("Unlock") { _, _ ->
                if (et.text.toString().trim() == expectedPin) {
                    onSuccess()
                } else {
                    Toast.makeText(this, "Incorrect PIN!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSortDialog() {
        val options = arrayOf("Newest First", "Name (A–Z)", "Largest Size", "Longest Duration")
        val chips = arrayOf("⇅ Newest", "⇅ Name", "⇅ Size", "⇅ Duration")
        AlertDialog.Builder(this)
            .setTitle("Sort Videos")
            .setItems(options) { _, which ->
                sortMode = which
                btnSort.text = chips[which]
                renderList()
            }
            .show()
    }

    private fun sortVideos(items: List<VideoItem>): List<VideoItem> {
        return when (sortMode) {
            1 -> items.sortedBy { it.title.lowercase(Locale.ENGLISH) }
            2 -> items.sortedByDescending { it.sizeBytes }
            3 -> items.sortedByDescending { it.durationMs }
            else -> items.sortedByDescending { it.dateAdded }
        }
    }

    private fun renderList() {
        val q = searchQuery.lowercase(Locale.ENGLISH)
        if (activeTab == 2) {
            tvFolderHeader.visibility = View.GONE
            val filtered = if (q.isEmpty()) vaultVideos else vaultVideos.filter {
                it.title.lowercase(Locale.ENGLISH).contains(q)
            }
            val sorted = sortVideos(filtered)
            emptyText.text = "Private Vault is empty. Tap ⋮ on any video -> Hide to Vault."
            emptyText.visibility = if (sorted.isEmpty()) View.VISIBLE else View.GONE
            recycler.adapter = VideoAdapter(sorted)
            return
        }

        emptyText.text = "No videos found"
        if (activeTab == 0 && selectedFolder == null && q.isEmpty()) {
            tvFolderHeader.visibility = View.GONE
            emptyText.visibility = if (folders.isEmpty() && permBox.visibility != View.VISIBLE) View.VISIBLE else View.GONE
            recycler.adapter = FolderAdapter(folders)
        } else {
            val base = if (activeTab == 0 && selectedFolder != null) {
                tvFolderHeader.visibility = View.VISIBLE
                tvFolderHeader.text = "← $selectedFolder"
                allVideos.filter { it.folderName == selectedFolder }
            } else {
                tvFolderHeader.visibility = View.GONE
                allVideos
            }
            val filtered = if (q.isEmpty()) base else base.filter {
                it.title.lowercase(Locale.ENGLISH).contains(q) ||
                    it.folderName.lowercase(Locale.ENGLISH).contains(q)
            }
            val sorted = sortVideos(filtered)
            lastDisplayedVideos = sorted
            emptyText.visibility = if (sorted.isEmpty() && permBox.visibility != View.VISIBLE) View.VISIBLE else View.GONE
            recycler.adapter = VideoAdapter(sorted)
        }
    }

    private var lastDisplayedVideos: List<VideoItem> = emptyList()

    private fun openVideo(item: VideoItem) {
        val list = if (lastDisplayedVideos.any { it.uri == item.uri }) lastDisplayedVideos else listOf(item)
        val idx = list.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0)
        startActivity(Intent(this, VideoPlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("video_uri", item.uri.toString())
            putExtra("video_title", item.title)
            putStringArrayListExtra("playlist_uris", ArrayList(list.map { it.uri.toString() }))
            putStringArrayListExtra("playlist_titles", ArrayList(list.map { it.title }))
            putExtra("playlist_index", idx)
        })
    }

    private fun showVideoActionsSheet(item: VideoItem) {
        val dlg = BottomSheetDialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#131728"))
            setPadding(dp(16), dp(16), dp(16), dp(22))
        }
        val hdr = TextView(this).apply {
            text = item.title
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(Typeface.DEFAULT_BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), 0, dp(4), dp(12))
        }
        box.addView(hdr)

        fun addRow(label: String, colorHex: String = "#E2E8F0", onClick: () -> Unit) {
            val row = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor(colorHex))
                textSize = 15f
                setTypeface(Typeface.DEFAULT_BOLD)
                background = pillBg("#1A2038", "#262D47", 12)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                setOnClickListener {
                    dlg.dismiss()
                    onClick()
                }
            }
            box.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }

        addRow("▶  Play Video", "#38BDF8") { openVideo(item) }
        addRow("⚡  Send via Shersha Share", "#06B6D4") {
            val shareUri = if (item.filePath.isNotBlank() && File(item.filePath).exists()) {
                Uri.fromFile(File(item.filePath))
            } else {
                item.uri
            }
            startActivity(Intent(this, ShershaShareActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "video/*"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
        addRow("✏️  Rename File") { showRenameDialog(item) }
        if (!item.isVault) {
            addRow("📋  Copy to Folder") { showFolderPickerDialog(item, isMove = false) }
            addRow("✂️  Move to Folder") { showFolderPickerDialog(item, isMove = true) }
            addRow("🔒  Hide to Private Vault", "#F59E0B") { hideToVault(item) }
        } else {
            addRow("🔓  Unhide (Restore to Movies)", "#10B981") { unhideFromVault(item) }
        }
        addRow("🗑  Delete Permanently", "#F87171") { confirmPermanentDelete(item) }

        dlg.setContentView(box)
        dlg.show()
    }

    private fun showRenameDialog(item: VideoItem) {
        val et = EditText(this).apply {
            setText(item.title)
            setSelection(item.title.lastIndexOf('.').let { if (it > 0) it else item.title.length })
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(20), dp(10), dp(20), dp(4))
            addView(et)
        }
        AlertDialog.Builder(this)
            .setTitle("Rename Video")
            .setView(wrap)
            .setPositiveButton("Rename") { _, _ ->
                val newName = et.text.toString().trim()
                if (newName.isBlank() || newName == item.title) return@setPositiveButton
                val oldFile = File(item.filePath)
                if (item.filePath.isNotBlank() && oldFile.exists()) {
                    val newFile = File(oldFile.parentFile, newName)
                    if (oldFile.renameTo(newFile)) {
                        if (!item.isVault) {
                            try { contentResolver.delete(item.uri, null, null) } catch (_: Exception) {}
                            MediaScannerConnection.scanFile(this, arrayOf(newFile.absolutePath), null) { _, _ ->
                                runOnUiThread { loadVideosAsync() }
                            }
                        } else {
                            loadVideosAsync()
                        }
                        Toast.makeText(this, "Renamed to $newName", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Rename failed — enable All Files Access", Toast.LENGTH_LONG).show()
                    }
                } else {
                    Toast.makeText(this, "File path unavailable", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showFolderPickerDialog(item: VideoItem, isMove: Boolean) {
        val presets = listOf(
            "Download" to Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Movies" to Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            "ShershaPlayer" to File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "ShershaPlayer"),
            "DCIM/Camera" to Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
        )
        val labels = presets.map { it.first }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(if (isMove) "Move to Folder" else "Copy to Folder")
            .setItems(labels) { _, which ->
                val destDir = presets[which].second
                copyOrMoveFile(item, destDir, isMove)
            }
            .show()
    }

    private fun copyOrMoveFile(item: VideoItem, destDir: File, isMove: Boolean) {
        Toast.makeText(this, if (isMove) "Moving..." else "Copying...", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                if (!destDir.exists()) destDir.mkdirs()
                var destFile = File(destDir, item.title)
                if (destFile.exists()) {
                    val base = destFile.nameWithoutExtension
                    val ext = destFile.extension
                    destFile = File(destDir, "${base}_${System.currentTimeMillis()}.$ext")
                }
                val srcFile = if (item.filePath.isNotBlank()) File(item.filePath) else null
                if (srcFile != null && srcFile.exists()) {
                    if (isMove && srcFile.renameTo(destFile)) {
                        try { contentResolver.delete(item.uri, null, null) } catch (_: Exception) {}
                    } else {
                        srcFile.inputStream().use { inp ->
                            destFile.outputStream().use { out -> inp.copyTo(out) }
                        }
                        if (isMove) {
                            srcFile.delete()
                            try { contentResolver.delete(item.uri, null, null) } catch (_: Exception) {}
                        }
                    }
                } else {
                    contentResolver.openInputStream(item.uri)?.use { inp ->
                        destFile.outputStream().use { out -> inp.copyTo(out) }
                    }
                    if (isMove) {
                        try { contentResolver.delete(item.uri, null, null) } catch (_: Exception) {}
                    }
                }
                MediaScannerConnection.scanFile(this, arrayOf(destFile.absolutePath), null) { _, _ ->
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (isMove) "Moved to ${destDir.name}" else "Copied to ${destDir.name}",
                            Toast.LENGTH_SHORT
                        ).show()
                        loadVideosAsync()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Operation failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun hideToVault(item: VideoItem) {
        val savedPin = prefs.getString("vault_pin", null)
        val doHide = {
            Toast.makeText(this, "Moving to Private Vault...", Toast.LENGTH_SHORT).show()
            Thread {
                try {
                    val vDir = getVaultDir()
                    var dest = File(vDir, item.title)
                    if (dest.exists()) {
                        dest = File(vDir, "${dest.nameWithoutExtension}_${System.currentTimeMillis()}.${dest.extension}")
                    }
                    val src = if (item.filePath.isNotBlank()) File(item.filePath) else null
                    if (src != null && src.exists()) {
                        src.parentFile?.absolutePath?.let { origDir ->
                            prefs.edit().putString("vault_orig_${dest.name}", origDir).apply()
                        }
                        src.inputStream().use { inp -> dest.outputStream().use { out -> inp.copyTo(out) } }
                        val deleted = src.delete()
                        try { contentResolver.delete(item.uri, null, null) } catch (_: Exception) {}
                        MediaScannerConnection.scanFile(this, arrayOf(src.absolutePath), null, null)
                        if (!deleted && Build.VERSION.SDK_INT >= 30) {
                            val pi = MediaStore.createDeleteRequest(contentResolver, listOf(item.uri))
                            runOnUiThread {
                                deleteRequestLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                            }
                        }
                    } else {
                        contentResolver.openInputStream(item.uri)?.use { inp ->
                            dest.outputStream().use { out -> inp.copyTo(out) }
                        }
                        try { contentResolver.delete(item.uri, null, null) } catch (_: Exception) {}
                    }
                    runOnUiThread {
                        Toast.makeText(this, "Hidden in Private Vault 🔒", Toast.LENGTH_SHORT).show()
                        loadVideosAsync()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this, "Hide failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
        if (savedPin == null) {
            promptSetPinDialog {
                vaultUnlocked = true
                doHide()
            }
        } else {
            doHide()
        }
    }

    private fun unhideFromVault(item: VideoItem) {
        val origPath = prefs.getString("vault_orig_${item.title}", null)
        val destDir = if (!origPath.isNullOrBlank()) File(origPath)
        else File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "ShershaRestored")
        prefs.edit().remove("vault_orig_${item.title}").apply()
        copyOrMoveFile(item, destDir, isMove = true)
    }

    private fun confirmPermanentDelete(item: VideoItem) {
        AlertDialog.Builder(this)
            .setTitle("Delete Permanently?")
            .setMessage("${item.title} will be permanently deleted from your device.")
            .setPositiveButton("Delete") { _, _ ->
                Thread {
                    var ok = false
                    try {
                        val f = if (item.filePath.isNotBlank()) File(item.filePath) else null
                        if (f != null && f.exists()) {
                            ok = f.delete()
                        }
                        if (!item.isVault) {
                            try {
                                val rows = contentResolver.delete(item.uri, null, null)
                                if (rows > 0) ok = true
                            } catch (_: SecurityException) {
                                if (Build.VERSION.SDK_INT >= 30) {
                                    val pi = MediaStore.createDeleteRequest(contentResolver, listOf(item.uri))
                                    runOnUiThread {
                                        deleteRequestLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                                    }
                                    return@Thread
                                }
                            }
                        }
                    } catch (_: Exception) {}
                    runOnUiThread {
                        if (ok) {
                            Toast.makeText(this, "Deleted permanently", Toast.LENGTH_SHORT).show()
                            loadVideosAsync()
                        } else {
                            Toast.makeText(this, "Could not delete — enable All Files Access", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun formatDuration(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        val h = sec / 3600L
        val m = (sec % 3600L) / 60L
        val s = sec % 60L
        return if (h > 0L) String.format(Locale.ENGLISH, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ENGLISH, "%02d:%02d", m, s)
    }

    private fun formatSize(bytes: Long): String {
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.ENGLISH, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.ENGLISH, "%.1f MB", mb)
            else -> String.format(Locale.ENGLISH, "%.0f KB", kb)
        }
    }

    private fun resolutionLabel(w: Int, h: Int): Pair<String, String> {
        val maxDim = maxOf(w, h)
        val minDim = minOf(w, h)
        return when {
            maxDim >= 3800 || minDim >= 2100 -> "4K" to "#F59E0B"
            maxDim >= 1900 || minDim >= 1060 -> "1080p" to "#06B6D4"
            maxDim >= 1260 || minDim >= 700 -> "720p" to "#8B5CF6"
            maxDim > 0 -> "${minDim}p" to "#64748B"
            else -> "VIDEO" to "#64748B"
        }
    }

    inner class FolderAdapter(private val items: List<FolderItem>) :
        RecyclerView.Adapter<FolderAdapter.VH>() {

        inner class VH(val card: LinearLayout, val title: TextView, val meta: TextView) :
            RecyclerView.ViewHolder(card)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val card = LinearLayout(this@ShershaPlayerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillBg("#131728", "#232B45", 14)
                setPadding(dp(14), dp(14), dp(14), dp(14))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val icon = TextView(this@ShershaPlayerActivity).apply {
                text = "📁"
                textSize = 24f
                gravity = Gravity.CENTER
                background = pillBg("#1E2540", "#334155", 12)
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            card.addView(icon)

            val col = LinearLayout(this@ShershaPlayerActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, dp(8), 0)
            }
            val title = TextView(this@ShershaPlayerActivity).apply {
                setTextColor(Color.WHITE)
                textSize = 15f
                setTypeface(Typeface.DEFAULT_BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val meta = TextView(this@ShershaPlayerActivity).apply {
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                setPadding(0, dp(3), 0, 0)
            }
            col.addView(title)
            col.addView(meta)
            card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val arrow = TextView(this@ShershaPlayerActivity).apply {
                text = "›"
                setTextColor(Color.parseColor("#64748B"))
                textSize = 22f
            }
            card.addView(arrow)
            return VH(card, title, meta)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val f = items[position]
            holder.title.text = f.name
            holder.meta.text = "${f.videos.size} videos • ${formatSize(f.totalSize)}"
            holder.card.setOnClickListener {
                selectedFolder = f.name
                renderList()
            }
        }
    }

    inner class VideoAdapter(private val items: List<VideoItem>) :
        RecyclerView.Adapter<VideoAdapter.VH>() {

        inner class VH(
            val card: LinearLayout,
            val thumb: ImageView,
            val durBadge: TextView,
            val title: TextView,
            val resBadge: TextView,
            val meta: TextView,
            val btnMore: TextView
        ) : RecyclerView.ViewHolder(card)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val card = LinearLayout(this@ShershaPlayerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillBg("#131728", "#232B45", 14)
                setPadding(dp(10), dp(10), dp(8), dp(10))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }

            val thumbBox = FrameLayout(this@ShershaPlayerActivity).apply {
                background = pillBg("#1E243B", "#334155", 10)
                clipToOutline = true
            }
            val thumb = ImageView(this@ShershaPlayerActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            thumbBox.addView(thumb, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            val durBadge = TextView(this@ShershaPlayerActivity).apply {
                setTextColor(Color.WHITE)
                textSize = 10f
                setTypeface(Typeface.DEFAULT_BOLD)
                background = pillBg("#CC000000", null, 6)
                setPadding(dp(5), dp(2), dp(5), dp(2))
            }
            thumbBox.addView(durBadge, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, dp(4), dp(4)) })

            card.addView(thumbBox, LinearLayout.LayoutParams(dp(116), dp(68)))

            val infoCol = LinearLayout(this@ShershaPlayerActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(4), 0)
            }
            val title = TextView(this@ShershaPlayerActivity).apply {
                setTextColor(Color.WHITE)
                textSize = 14f
                setTypeface(Typeface.DEFAULT_BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            infoCol.addView(title)

            val metaRow = LinearLayout(this@ShershaPlayerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, 0)
            }
            val resBadge = TextView(this@ShershaPlayerActivity).apply {
                setTextColor(Color.WHITE)
                textSize = 10f
                setTypeface(Typeface.DEFAULT_BOLD)
                setPadding(dp(6), dp(2), dp(6), dp(2))
            }
            val meta = TextView(this@ShershaPlayerActivity).apply {
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(7), 0, 0, 0)
            }
            metaRow.addView(resBadge)
            metaRow.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            infoCol.addView(metaRow)

            card.addView(infoCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val btnMore = TextView(this@ShershaPlayerActivity).apply {
                text = "⋮"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 20f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(12), dp(10), dp(12))
            }
            card.addView(btnMore)
            return VH(card, thumb, durBadge, title, resBadge, meta, btnMore)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val v = items[position]
            holder.title.text = v.title
            holder.durBadge.text = formatDuration(v.durationMs)
            val (resTxt, resCol) = resolutionLabel(v.width, v.height)
            holder.resBadge.text = resTxt
            holder.resBadge.background = pillBg(resCol, null, 6)
            holder.meta.text = "${formatSize(v.sizeBytes)} • ${v.folderName}"

            holder.thumb.tag = v.id
            val cached = thumbCache.get(v.id)
            if (cached != null) {
                holder.thumb.setImageBitmap(cached)
            } else {
                holder.thumb.setImageBitmap(null)
                thumbPool.execute {
                    val bmp = try {
                        if (v.isVault) {
                            if (Build.VERSION.SDK_INT >= 29) {
                                android.media.ThumbnailUtils.createVideoThumbnail(
                                    File(v.filePath), Size(320, 180), null
                                )
                            } else {
                                @Suppress("DEPRECATION")
                                android.media.ThumbnailUtils.createVideoThumbnail(
                                    v.filePath, MediaStore.Images.Thumbnails.MINI_KIND
                                )
                            }
                        } else if (Build.VERSION.SDK_INT >= 29) {
                            contentResolver.loadThumbnail(v.uri, Size(320, 180), null)
                        } else {
                            @Suppress("DEPRECATION")
                            MediaStore.Video.Thumbnails.getThumbnail(
                                contentResolver, v.id, MediaStore.Video.Thumbnails.MINI_KIND, null
                            )
                        }
                    } catch (_: Exception) { null }
                    if (bmp != null) {
                        thumbCache.put(v.id, bmp)
                        runOnUiThread {
                            if (holder.thumb.tag == v.id) {
                                holder.thumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }

            holder.card.setOnClickListener { openVideo(v) }
            holder.card.setOnLongClickListener {
                showVideoActionsSheet(v)
                true
            }
            holder.btnMore.setOnClickListener { showVideoActionsSheet(v) }
        }
    }
}
