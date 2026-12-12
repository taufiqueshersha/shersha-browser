package com.shersha.browser

import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale
import java.util.concurrent.Executors

class ShershaPlayerActivity : AppCompatActivity() {

    data class VideoItem(
        val id: Long,
        val title: String,
        val uri: Uri,
        val durationMs: Long,
        val sizeBytes: Long,
        val width: Int,
        val height: Int,
        val folderName: String,
        val dateAdded: Long
    )

    data class FolderItem(
        val name: String,
        val videos: List<VideoItem>,
        val totalSize: Long
    )

    private val thumbCache = object : LruCache<Long, Bitmap>(72) {}
    private val thumbPool = Executors.newFixedThreadPool(3)

    private var allVideos: List<VideoItem> = emptyList()
    private var folders: List<FolderItem> = emptyList()
    private var selectedFolder: String? = null
    private var showFoldersTab = true
    private var sortMode = 0 // 0=Newest, 1=Name, 2=Size, 3=Duration
    private var searchQuery = ""

    private lateinit var recycler: RecyclerView
    private lateinit var tvStats: TextView
    private lateinit var tvFolderHeader: TextView
    private lateinit var tabFolders: TextView
    private lateinit var tabAllVideos: TextView
    private lateinit var btnSort: TextView
    private lateinit var permBox: LinearLayout
    private lateinit var emptyText: TextView

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permBox.visibility = View.GONE
            loadVideosAsync()
        } else {
            permBox.visibility = View.VISIBLE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // If launched via external video file tap, play directly
        val incomingUri = intent?.data
        if (incomingUri != null && intent?.action == Intent.ACTION_VIEW) {
            val title = incomingUri.lastPathSegment ?: "Shersha Video"
            startActivity(Intent(this, VideoPlayerActivity::class.java).apply {
                putExtra("uri", incomingUri.toString())
                putExtra("title", title)
            })
            finish()
            return
        }

        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = Color.parseColor("#090B14")
        window.navigationBarColor = Color.parseColor("#090B14")
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false

        buildUi()
        checkPermissionAndLoad()
    }

    override fun onResume() {
        super.onResume()
        if (hasVideoPermission() && allVideos.isEmpty()) {
            permBox.visibility = View.GONE
            loadVideosAsync()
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

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B14"))
        }

        // Top Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
            setBackgroundColor(Color.parseColor("#0D1020"))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_shersha_player)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(40), dp(40)))

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        val tvTitle = TextView(this).apply {
            text = "Shersha Player"
            setTextColor(Color.WHITE)
            textSize = 19f
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        tvStats = TextView(this).apply {
            text = "Scanning device videos..."
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
        }
        titleCol.addView(tvTitle)
        titleCol.addView(tvStats)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        btnSort = TextView(this).apply {
            text = "⇅ Newest"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            background = pillBg("#1A2038", "#334155", 16)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener { showSortDialog() }
        }
        header.addView(btnSort)

        val btnRefresh = TextView(this).apply {
            text = "↻"
            setTextColor(Color.parseColor("#06B6D4"))
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            background = pillBg("#1A2038", "#334155", 16)
            setPadding(dp(11), dp(5), dp(11), dp(5))
            setOnClickListener { loadVideosAsync() }
        }
        val refLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        refLp.leftMargin = dp(8)
        header.addView(btnRefresh, refLp)

        root.addView(header)

        // Search Box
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

        // Tabs Row: Folders | All Videos
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(2), dp(16), dp(8))
        }
        tabFolders = TextView(this).apply {
            text = "📁 Folders"
            gravity = Gravity.CENTER
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, dp(9), 0, dp(9))
            setOnClickListener {
                showFoldersTab = true
                selectedFolder = null
                updateTabStyles()
                renderList()
            }
        }
        tabAllVideos = TextView(this).apply {
            text = "🎬 All Videos"
            gravity = Gravity.CENTER
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, dp(9), 0, dp(9))
            setOnClickListener {
                showFoldersTab = false
                selectedFolder = null
                updateTabStyles()
                renderList()
            }
        }
        val lp1 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
        val lp2 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(6) }
        tabsRow.addView(tabFolders, lp1)
        tabsRow.addView(tabAllVideos, lp2)
        root.addView(tabsRow)

        // Folder Breadcrumb Header (visible when inside a folder)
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
        val fhLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(16), 0, dp(16), dp(8))
        }
        root.addView(tvFolderHeader, fhLp)

        // Permission Prompt Card
        permBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = pillBg("#131728", "#7C3AED", 16)
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        val permTitle = TextView(this).apply {
            text = "Video Storage Permission Needed"
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
        }
        val permSub = TextView(this).apply {
            text = "Allow Shersha Player to list all movies & videos from your device storage."
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(14))
        }
        val btnPerm = TextView(this).apply {
            text = "Allow Video Access"
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            background = pillBg("#7C3AED", null, 12)
            setPadding(dp(20), dp(11), dp(20), dp(11))
            setOnClickListener { requestVideoPermission() }
        }
        permBox.addView(permTitle)
        permBox.addView(permSub)
        permBox.addView(btnPerm)
        val permLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(16), dp(16), dp(16), dp(16))
        }
        root.addView(permBox, permLp)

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

        updateTabStyles()
        setContentView(root)
    }

    private fun updateTabStyles() {
        if (showFoldersTab) {
            tabFolders.background = pillBg("#7C3AED", "#A78BFA", 12)
            tabFolders.setTextColor(Color.WHITE)
            tabAllVideos.background = pillBg("#131728", "#262D47", 12)
            tabAllVideos.setTextColor(Color.parseColor("#94A3B8"))
        } else {
            tabAllVideos.background = pillBg("#7C3AED", "#A78BFA", 12)
            tabAllVideos.setTextColor(Color.WHITE)
            tabFolders.background = pillBg("#131728", "#262D47", 12)
            tabFolders.setTextColor(Color.parseColor("#94A3B8"))
        }
    }

    private fun requiredPermission(): String {
        return if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    }

    private fun hasVideoPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, requiredPermission()) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestVideoPermission() {
        permLauncher.launch(requiredPermission())
    }

    private fun checkPermissionAndLoad() {
        if (hasVideoPermission()) {
            permBox.visibility = View.GONE
            loadVideosAsync()
        } else {
            permBox.visibility = View.VISIBLE
            requestVideoPermission()
        }
    }

    private fun loadVideosAsync() {
        tvStats.text = "Scanning videos..."
        Thread {
            val list = mutableListOf<VideoItem>()
            val proj = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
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
                    val durCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    val sizeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                    val wCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                    val hCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                    val bucketCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                    val dateCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                    while (c.moveToNext()) {
                        val id = c.getLong(idCol)
                        val title = c.getString(nameCol) ?: "Video_$id"
                        val dur = c.getLong(durCol).coerceAtLeast(0L)
                        val sz = c.getLong(sizeCol).coerceAtLeast(0L)
                        val w = c.getInt(wCol)
                        val h = c.getInt(hCol)
                        val folder = c.getString(bucketCol)?.takeIf { it.isNotBlank() } ?: "Internal Storage"
                        val dateAdded = c.getLong(dateCol)
                        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                        list.add(VideoItem(id, title, uri, dur, sz, w, h, folder, dateAdded))
                    }
                }
            } catch (_: Exception) {}

            val grouped = list.groupBy { it.folderName }
                .map { (name, vids) -> FolderItem(name, vids, vids.sumOf { it.sizeBytes }) }
                .sortedByDescending { it.videos.size }

            runOnUiThread {
                allVideos = list
                folders = grouped
                tvStats.text = "${list.size} videos • ${grouped.size} folders"
                renderList()
            }
        }.start()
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
        if (showFoldersTab && selectedFolder == null && q.isEmpty()) {
            tvFolderHeader.visibility = View.GONE
            emptyText.visibility = if (folders.isEmpty() && permBox.visibility != View.VISIBLE) View.VISIBLE else View.GONE
            recycler.adapter = FolderAdapter(folders)
        } else {
            val base = if (showFoldersTab && selectedFolder != null) {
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
            emptyText.visibility = if (sorted.isEmpty() && permBox.visibility != View.VISIBLE) View.VISIBLE else View.GONE
            recycler.adapter = VideoAdapter(sorted)
        }
    }

    private fun openVideo(item: VideoItem) {
        startActivity(Intent(this, VideoPlayerActivity::class.java).apply {
            putExtra("uri", item.uri.toString())
            putExtra("title", item.title)
        })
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
            val meta: TextView
        ) : RecyclerView.ViewHolder(card)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val card = LinearLayout(this@ShershaPlayerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillBg("#131728", "#232B45", 14)
                setPadding(dp(10), dp(10), dp(12), dp(10))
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
            val durLp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, dp(4), dp(4)) }
            thumbBox.addView(durBadge, durLp)

            card.addView(thumbBox, LinearLayout.LayoutParams(dp(124), dp(72)))

            val infoCol = LinearLayout(this@ShershaPlayerActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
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
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), 0, 0, 0)
            }
            metaRow.addView(resBadge)
            metaRow.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            infoCol.addView(metaRow)

            card.addView(infoCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return VH(card, thumb, durBadge, title, resBadge, meta)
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
                        if (Build.VERSION.SDK_INT >= 29) {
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
        }
    }
}
