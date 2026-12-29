package org.streamdock.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.*
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.streamdock.app.dl.DownloadCenter
import org.streamdock.app.dl.DownloadItem
import org.streamdock.app.dl.DlStatus
import java.io.File
import java.util.UUID

class MainActivity : AppCompatActivity() {
    private val mint = CinemaUi.red
    private val muted = CinemaUi.muted
    private val paper = CinemaUi.paper

    private lateinit var searchInput: EditText
    private lateinit var status: TextView
    private lateinit var pages: FrameLayout
    private lateinit var navHolder: LinearLayout
    private val pageViews = mutableListOf<View>()

    // Play tab views
    private lateinit var activeCard: LinearLayout
    private lateinit var activeTitle: TextView
    private lateinit var activeStatus: TextView
    private lateinit var activeProgress: ProgressBar
    private lateinit var activeActions: LinearLayout
    private lateinit var playSavedBtn: View
    private lateinit var openSavedBtn: View
    private lateinit var cancelSavedBtn: View
    private lateinit var copyReportBtn: View
    private lateinit var dlList: LinearLayout
    private lateinit var dlEmpty: TextView

    // Tools tab views
    private lateinit var localLabel: TextView
    private lateinit var engineStatus: TextView

    private var media: MediaDetails? = null
    private var localUri: Uri? = null
    private var pending: Data? = null
    private var workId: UUID? = null
    private var exported: Uri? = null
    private var updating = false
    private var selectedTab = 0
    private var pendingDlExport: DownloadItem? = null
    private var selectedPreview: PreviewStream? = null

    private val chooseDlFolder = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val destination = result.data?.data
        val item = pendingDlExport; pendingDlExport = null
        if (result.resultCode == RESULT_OK && destination != null && item != null) {
            val flags = (result.data?.flags ?: 0) and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            runCatching { contentResolver.takePersistableUriPermission(destination, flags) }
            item.destUri = destination.toString()
            DownloadCenter.export(this, item)
        }
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val chooseLocal = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            localUri = uri
            localLabel.text = "Video selected ✓ • Ready to convert to audio."
        }
    }

    private val saveFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val destination = result.data?.data
        if (result.resultCode == RESULT_OK && destination != null && pending != null) {
            val flags = (result.data?.flags ?: 0) and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            runCatching { contentResolver.takePersistableUriPermission(destination, flags) }
            val data = Data.Builder().putAll(pending!!).putString("destination", destination.toString()).build()
            val request = OneTimeWorkRequestBuilder<TransferWorker>().setInputData(data)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag("streamdock-transfer").build()
            workId = request.id
            getPreferences(MODE_PRIVATE).edit().putString("work", request.id.toString()).apply()
            WorkManager.getInstance(this).enqueueUniqueWork("transfer-" + request.id, ExistingWorkPolicy.KEEP, request)
            observe(request.id)
            selectTab(1)
        }
        pending = null
    }

    override fun attachBaseContext(newBase: Context) { super.attachBaseContext(FontFit.context(newBase)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().toLanguageTags() != "en")
            androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags("en"))
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES)
        applyGlassChrome()
        buildUi()

        val incoming = intent.getStringExtra("browserMediaUrl") ?: intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        if (incoming.isNotBlank()) {
            searchInput.setText(incoming)
            submitDownload(incoming)
        }

        getPreferences(MODE_PRIVATE).getString("work", null)?.let { runCatching { observe(UUID.fromString(it)) } }

        selectTab(savedInstanceState?.getInt("tab") ?: 0)

        lifecycleScope.launch {
            this@MainActivity.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                while (true) {
                    if (selectedTab == 1) renderDownloads()
                    kotlinx.coroutines.delay(1200)
                }
            }
        }
        DownloadCenter.init(this)
        renderDownloads()
        if (Build.VERSION.SDK_INT >= 33) permissions.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** StreamDock pure dark chrome: pitch black status bar and navigation bar. */
    private fun applyGlassChrome() {
        window.statusBarColor = Color.rgb(0x12, 0x12, 0x12)
        window.navigationBarColor = Color.rgb(0x12, 0x12, 0x12)
        if (Build.VERSION.SDK_INT >= 26) {
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility and
                (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR).inv()
        }
        if (Build.VERSION.SDK_INT >= 29) window.isStatusBarContrastEnforced = false
    }

    private fun dp(value: Int) = CinemaUi.dp(this, value)
    private fun text(value: String, size: Float = 14f, color: Int = CinemaUi.paper) = CinemaUi.text(this, value, size, color)
    private fun button(label: String, action: () -> Unit) = CinemaUi.button(this, label, action = action)
    private fun card(root: LinearLayout) = CinemaUi.card(this, root)
    private fun kicker(label: String, color: Int = CinemaUi.red) = CinemaUi.kicker(this, label, color)
    private fun spinner(items: List<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        minimumHeight = dp(46)
        CinemaUi.spinnerChrome(this@MainActivity, this)
    }

    private fun buildUi() {
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = CinemaUi.backdrop(this@MainActivity)
        }
        pages = FrameLayout(this)
        shell.addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        navHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ColorDrawable(Color.rgb(0x12, 0x12, 0x12))
        }
        shell.addView(navHolder)
        setContentView(shell)

        ViewCompat.setOnApplyWindowInsetsListener(shell) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        fun page(): LinearLayout {
            val scroll = ScrollView(this).apply { isFillViewport = true }
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(20))
                background = CinemaUi.backdrop(this@MainActivity)
            }
            scroll.addView(root)
            pages.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            pageViews += scroll
            return root
        }

        // ==========================================
        // TAB 0: DOWNLOAD (StreamDock home screen)
        // ==========================================
        val home = page()

        // 1. Top Category Pills: [ Search ] [ YouTube ] [ More ]
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val pillSearch = TextView(this).apply {
            text = "Search"; textSize = 13.5f; typeface = Dock.bold(this@MainActivity)
            setTextColor(Color.rgb(0x12, 0x12, 0x12)); gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = Dock.px(this@MainActivity, 18f)
                setColor(Color.rgb(0xF5, 0xB8, 0x00))
            }
            setPadding(dp(20), dp(7), dp(20), dp(7))
        }
        val pillYt = TextView(this).apply {
            text = "YouTube"; textSize = 13.5f; typeface = Dock.medium(this@MainActivity)
            setTextColor(Color.rgb(0xDD, 0xDD, 0xDD)); gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = Dock.px(this@MainActivity, 18f)
                setColor(Color.argb(55, 34, 34, 38))
                setStroke(dp(1), Color.argb(100, 60, 60, 66))
            }
            setPadding(dp(18), dp(7), dp(18), dp(7))
            setOnClickListener {
                searchInput.setText("https://www.youtube.com/")
                searchInput.setSelection(searchInput.text.length)
                Toast.makeText(this@MainActivity, "Paste YouTube link or enter search query", Toast.LENGTH_SHORT).show()
            }
        }
        val pillMore = TextView(this).apply {
            text = "More"; textSize = 13.5f; typeface = Dock.medium(this@MainActivity)
            setTextColor(Color.rgb(0xDD, 0xDD, 0xDD)); gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = Dock.px(this@MainActivity, 18f)
                setColor(Color.argb(55, 34, 34, 38))
                setStroke(dp(1), Color.argb(100, 60, 60, 66))
            }
            setPadding(dp(18), dp(7), dp(18), dp(7))
            setOnClickListener { showPlatformsDirectory() }
        }
        topBar.addView(pillSearch, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        topBar.addView(pillYt, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        topBar.addView(pillMore, LinearLayout.LayoutParams(-2, -2))
        home.addView(topBar)

        // 2. Centered StreamDock brand wordmark
        val brandBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(115), 0, dp(26))
        }
        val brandTitle = TextView(this).apply {
            text = "StreamDock"
            textSize = 42f
            typeface = Dock.bold(this@MainActivity)
            setTextColor(Color.rgb(0xF5, 0xB8, 0x00))
            gravity = Gravity.CENTER_HORIZONTAL
            letterSpacing = -0.02f
            includeFontPadding = false
        }
        brandBox.addView(brandTitle)
        home.addView(brandBox)

        // 3. Search Omnibar: [ ⬇ ] "Search to download" [ 🔍 ]
        val searchPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = Dock.px(this@MainActivity, 26f)
                setColor(Color.rgb(0x18, 0x18, 0x1A))
                setStroke(dp(1), Color.rgb(0x2E, 0x2E, 0x32))
            }
            setPadding(dp(16), 0, dp(6), 0)
        }
        val downIcon = ImageView(this).apply {
            setImageDrawable(DockIcon("downArrow", Color.rgb(0x8E, 0x8E, 0x93)))
        }
        searchPill.addView(downIcon, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(10) })

        searchInput = EditText(this).apply {
            hint = "Search to download"
            setHintTextColor(Color.rgb(0x8E, 0x8E, 0x93))
            setTextColor(Color.rgb(0xFF, 0xFF, 0xFF))
            textSize = 14f
            typeface = Dock.regular(this@MainActivity)
            background = null
            setSingleLine()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        searchPill.addView(searchInput, LinearLayout.LayoutParams(0, dp(52), 1f))

        val searchBtn = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(0xF5, 0xB8, 0x00))
            }
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(DockIcon("search", Color.rgb(0x12, 0x12, 0x12)))
            }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            setOnClickListener {
                submitDownload(searchInput.text.toString().trim())
            }
        }
        searchPill.addView(searchBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(2) })
        searchInput.setOnEditorActionListener { _, action, _ ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                submitDownload(searchInput.text.toString().trim())
                true
            } else false
        }
        home.addView(searchPill, LinearLayout.LayoutParams(-1, dp(52)).apply {
            leftMargin = dp(8); rightMargin = dp(8)
        })

        // Clean subtle status line
        status = TextView(this).apply {
            text = ""
            textSize = 12f
            setTextColor(Color.rgb(0x8E, 0x8E, 0x93))
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(18), 0, 0)
        }
        home.addView(status)

        // ==========================================
        // TAB 1: PLAY (Media Player & Offline Downloads)
        // ==========================================
        val playPage = page()
        playPage.addView(CinemaUi.titlebar(this, "02 / Media", "Play", "Offline player and downloaded media."))

        // Active download card
        val queue = card(playPage)
        activeCard = queue
        val queueHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        queueHeader.addView(kicker("Active Transfer"), LinearLayout.LayoutParams(0, -2, 1f))
        activeTitle = CinemaUi.text(this, "", 12f, Color.rgb(0xF5, 0xB8, 0x00)).apply { typeface = Dock.bold(this@MainActivity) }
        queueHeader.addView(activeTitle)
        queue.addView(queueHeader)
        activeStatus = text("No active transfer.", 13f, muted).apply { setTextIsSelectable(true) }
        queue.addView(activeStatus)
        activeProgress = CinemaUi.progress(this).apply { max = 100 }
        queue.addView(activeProgress, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(6); bottomMargin = dp(8) })
        val queueActions = LinearLayout(this)
        playSavedBtn = button("Play") {
            exported?.let { uri ->
                val savedAudioOnly = contentResolver.getType(uri)?.startsWith("audio") == true
                runCatching {
                    org.streamdock.app.player.PlayerActivity.start(
                        this,
                        listOf(org.streamdock.app.player.Playable("Saved Download", "Saved download", uri.toString(), preferAudio = savedAudioOnly)),
                        audioOnly = savedAudioOnly
                    )
                }.onFailure {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                        .onFailure { activeStatus.text = "No installed app could open this file." }
                }
            } ?: run { activeStatus.text = "Complete a download or conversion first." }
        }
        openSavedBtn = CinemaUi.button(this, "Open file", true) {
            exported?.let { uri ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                    .onFailure { activeStatus.text = "No installed app could open this file." }
            } ?: run { activeStatus.text = "Complete a download or conversion first." }
        }
        cancelSavedBtn = CinemaUi.button(this, "Cancel", true) {
            workId?.let { WorkManager.getInstance(this).cancelWorkById(it) }
        }
        copyReportBtn = CinemaUi.button(this, "Copy report", true) {
            val report = Diagnostics.latestReport()
            if (Diagnostics.copy(this, report)) Toast.makeText(this, "Problem report copied. Paste it anywhere to share it.", Toast.LENGTH_LONG).show()
            else showProblemReport("Problem report", report)
        }
        queueActions.addView(playSavedBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
        queueActions.addView(openSavedBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
        queueActions.addView(cancelSavedBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
        queueActions.addView(copyReportBtn, LinearLayout.LayoutParams(0, -2, 1f))
        copyReportBtn.visibility = View.GONE
        queue.addView(queueActions)
        activeActions = queueActions
        playSavedBtn.visibility = View.GONE; openSavedBtn.visibility = View.GONE
        queue.visibility = if (workId != null) View.VISIBLE else View.GONE

        // Completed downloads list
        val inapp = card(playPage)
        val inappHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        inappHeader.addView(kicker("Downloaded Media", Color.rgb(0xF5, 0xB8, 0x00)), LinearLayout.LayoutParams(0, -2, 1f))
        inapp.addView(inappHeader)

        dlEmpty = text("No downloaded media yet. Use Search to download video and music.", 12f, muted).apply {
            setPadding(0, dp(12), 0, dp(8))
        }
        inapp.addView(dlEmpty)
        dlList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        inapp.addView(dlList)

        // ==========================================
        // TAB 2: TOOLS (Storage, Converter & Engine)
        // ==========================================
        val toolsPage = page()
        toolsPage.addView(CinemaUi.titlebar(this, "03 / Utility", "Tools", "Storage, audio conversion and settings."))

        // 1. Clean Junk & Cache
        val cleanCard = card(toolsPage)
        cleanCard.addView(kicker("Storage Cleaner", Color.rgb(0xF5, 0xB8, 0x00)))
        cleanCard.addView(CinemaUi.display(this, "Clean App Cache & Junk", 18f))
        cleanCard.addView(text("Frees storage space by clearing cached thumbnails, segments and temp files.", 12f, muted))
        cleanCard.addView(button("Clean Storage Now") {
            lifecycleScope.launch(Dispatchers.IO) {
                var freed = 0L
                cacheDir.walkBottomUp().forEach { if (it != cacheDir) { freed += it.length(); it.delete() } }
                File(filesDir, "transfers").walkBottomUp().forEach { if (it != File(filesDir, "transfers")) { freed += it.length(); it.delete() } }
                val mb = freed / (1024 * 1024)
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "Storage cleaned! $mb MB freed.", Toast.LENGTH_LONG).show()
                }
            }
        })

        // 2. Video to Audio Converter
        val local = card(toolsPage)
        local.addView(kicker("Local Studio", Color.rgb(0xF5, 0xB8, 0x00)))
        local.addView(CinemaUi.display(this, "Video → Audio Converter", 18f))
        localLabel = text("Turn any video on your device into MP3 or M4A.", 12f, muted)
        local.addView(localLabel)
        val localFormats = spinner(listOf("MP3 • 192 kbps", "M4A • 192 kbps"))
        local.addView(localFormats)
        local.addView(CinemaUi.button(this, "Choose a video file", true) { chooseLocal.launch(arrayOf("video/*")) })
        local.addView(button("Convert & Save Audio") {
            val kind = if (localFormats.selectedItemPosition == 0) OutputKind.MP3 else OutputKind.M4A
            chooseDestination(kind, isLocal = true)
        })

        // 3. Acceleration Settings
        val dlEngine = card(toolsPage)
        dlEngine.addView(kicker("Download Engine", Color.rgb(0xF5, 0xB8, 0x00)))
        dlEngine.addView(CinemaUi.display(this, "Speed & Parallel Connections", 18f))
        dlEngine.addView(text("Configure multithreading connections per download.", 12f, muted))
        val conn = spinner(listOf("1 connection", "2 connections", "4 connections", "6 connections", "8 connections", "12 connections", "16 connections"))
        conn.setSelection(listOf(1, 2, 4, 6, 8, 12, 16).indexOf(DownloadCenter.connectionsPerFile).takeIf { it >= 0 } ?: 2)
        dlEngine.addView(conn)
        val concurrent = spinner(listOf("1 file at a time", "2 files at a time", "3 files at a time", "4 files at a time", "5 files at a time"))
        concurrent.setSelection((DownloadCenter.maxConcurrent - 1).coerceIn(0, 4))
        dlEngine.addView(concurrent)
        dlEngine.addView(CinemaUi.button(this, "Apply Engine Settings", true) {
            val connections = listOf(1, 2, 4, 6, 8, 12, 16)[conn.selectedItemPosition]
            val files = concurrent.selectedItemPosition + 1
            DownloadCenter.settings(this, files, connections)
            Toast.makeText(this, "Applied: $connections connections, $files concurrent files", Toast.LENGTH_SHORT).show()
        })

        // 4. About StreamDock
        val aboutCard = card(toolsPage)
        aboutCard.addView(kicker("StreamDock Edition", Color.rgb(0xF5, 0xB8, 0x00)))
        val installedVersion = runCatching { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() }.getOrDefault("1.9.0")
        aboutCard.addView(CinemaUi.display(this, "StreamDock / v$installedVersion", 18f))
        aboutCard.addView(text("YouTube is handled only by NewPipe; every other platform only by yt-dlp (Python).\nOffline player • Multi-thread downloads.", 12f, muted))

        // 5. Diagnostics & copyable problem report
        val diagCard = card(toolsPage)
        diagCard.addView(kicker("Diagnostics", Color.rgb(0xF5, 0xB8, 0x00)))
        diagCard.addView(CinemaUi.display(this, "Problem Report", 18f))
        diagCard.addView(text("If anything fails in the app, a report is saved here. Copy it and paste it anywhere — no account or upload is involved. Link secrets and stream URLs are removed automatically.", 12f, muted))
        diagCard.addView(button("View Problem Report") { showProblemReport("Problem report", Diagnostics.latestReport()) })
        diagCard.addView(CinemaUi.button(this, "Copy Problem Report", true) {
            val report = Diagnostics.latestReport()
            if (Diagnostics.copy(this@MainActivity, report)) Toast.makeText(this@MainActivity, "Problem report copied.", Toast.LENGTH_SHORT).show()
            else showProblemReport("Problem report", report)
        })
        diagCard.addView(CinemaUi.button(this, "Share Problem Report", true) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Diagnostics.latestReport())
            runCatching { startActivity(Intent.createChooser(send, "Share problem report")) }
                .onFailure { Toast.makeText(this@MainActivity, "No app available to share text.", Toast.LENGTH_SHORT).show() }
        })

        selectTab(0)
    }

    /** Shows a failure inside the app with its full copyable problem report. */
    private fun showProblemReport(title: String, report: String) {
        val body = TextView(this).apply {
            text = report
            textSize = 11.5f
            setTextColor(Color.rgb(0xDD, 0xDD, 0xDD))
            setTextIsSelectable(true)
            typeface = Typeface.MONOSPACE
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val scroll = ScrollView(this).apply { addView(body) }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("Copy report") { _, _ ->
                if (Diagnostics.copy(this, report)) Toast.makeText(this, "Problem report copied.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun selectTab(tab: Int) {
        selectedTab = tab.coerceIn(0, 2)
        pageViews.forEachIndexed { index, view ->
            view.visibility = if (index == selectedTab) View.VISIBLE else View.GONE
        }
        navHolder.removeAllViews()
        navHolder.addView(CinemaUi.nav(this, selectedTab) { selectTab(it) }, LinearLayout.LayoutParams(-1, -2))
        if (selectedTab == 1) renderDownloads()
    }

    private fun submitDownload(query: String) {
        if (query.isBlank()) {
            Toast.makeText(this, "Please enter a link or search query", Toast.LENGTH_SHORT).show()
            return
        }
        analyzeInput(query.trim())
    }

    /**
     * One entry point for typed text, shared links and pasted links:
     *  - a link goes to its owning engine (YouTube -> NewPipe only, anything
     *    else -> yt-dlp/Python only, see EngineRouter),
     *  - plain text is a YouTube search handled by NewPipe.
     * Any failure is shown in-app together with a copyable problem report.
     */
    private fun analyzeInput(raw: String) {
        if (updating) return
        val url = EngineRouter.urlOrNull(raw)
        updating = true
        status.text = if (url != null) "Resolving video streams…" else "Searching YouTube…"
        lifecycleScope.launch {
            try {
                val repo = ExtractorRepository(application as DockApp)
                val info = withContext(Dispatchers.IO) {
                    val base = if (url != null) repo.extract(url) else repo.searchYouTube(raw)
                    // Replace the engine's estimated sizes with the *actual* file size of each
                    // video/audio stream by asking the server directly (a tiny ranged request).
                    // This block runs on Dispatchers.IO, so touch the view on the main thread.
                    withContext(Dispatchers.Main) { status.text = "Measuring real file sizes…" }
                    MediaSizeProber.resolve(base)
                }
                media = info
                status.text = ""
                showDownloadSheet(info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val engine = url?.let { EngineRouter.engineFor(it).label }
                val report = Diagnostics.failureReport(
                    if (url != null) "Link analysis failed" else "YouTube search failed",
                    url, engine, e
                )
                status.text = "Failed: ${e.message?.take(100) ?: "Check the link"} — tap Tools > Problem Report, or copy it from the popup."
                showProblemReport("Could not resolve this link", report)
            } finally {
                updating = false
            }
        }
    }

    /** "Download video as" bottom sheet, built from the streams the engine actually returned. */
    private fun showDownloadSheet(info: MediaDetails) {
        val sheet = BottomSheetDialog(this)
        val sheetView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(0x1C, 0x1C, 0x1E))
                cornerRadii = floatArrayOf(
                    Dock.px(this@MainActivity, 22f), Dock.px(this@MainActivity, 22f),
                    Dock.px(this@MainActivity, 22f), Dock.px(this@MainActivity, 22f),
                    0f, 0f, 0f, 0f
                )
            }
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }

        // Top drag handle
        val handle = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = Dock.px(this@MainActivity, 3f)
                setColor(Color.argb(80, 255, 255, 255))
            }
        }
        sheetView.addView(handle, LinearLayout.LayoutParams(dp(44), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14)
        })

        // Header: "Download video as" + Close button
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(CinemaUi.display(this, "Download video as", 19f), LinearLayout.LayoutParams(0, -2, 1f))
        val closeBtn = ImageView(this).apply {
            setImageDrawable(DockIcon("close", Color.rgb(0x8E, 0x8E, 0x93)))
            setOnClickListener { sheet.dismiss() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(dp(24), dp(24)))
        sheetView.addView(header)

        // Video info
        val titleView = TextView(this).apply {
            text = info.title
            textSize = 14f
            typeface = Dock.bold(this@MainActivity)
            setTextColor(Color.rgb(0xFF, 0xFF, 0xFF))
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(6), 0, dp(2))
        }
        sheetView.addView(titleView)
        val metaView = TextView(this).apply {
            text = "${info.author} • ${info.duration / 60}:${(info.duration % 60).toString().padStart(2, '0')}"
            textSize = 11.5f
            setTextColor(Color.rgb(0x8E, 0x8E, 0x93))
            setPadding(0, 0, 0, dp(12))
        }
        sheetView.addView(metaView)

        // Options are built from the streams the engine really returned — all qualities, with
        // actual file sizes from the source. No hardcoded sizes, no capped list.
        fun heightOf(label: String): Int {
            Regex("(\\d{3,4})\\s*p").find(label)?.let { return it.groupValues[1].toInt() }
            Regex("\\d{3,4}x(\\d{3,4})").find(label)?.let { return it.groupValues[1].toInt() }
            return 0
        }
        // Group video streams by height so each resolution shows only once with the best size.
        val videoByHeight = info.previews
            .filter { heightOf(it.label) > 0 && !it.label.startsWith("Audio", true) }
            .groupBy { heightOf(it.label) }
            .mapValues { (_, items) -> items.maxByOrNull { it.fileSize } ?: items.first() }
        val videoHeights = videoByHeight.keys.sortedDescending() // ALL heights, no .take(5)
        val hasAudio = info.previews.any { it.label.startsWith("Audio", true) } || info.previews.any { it.audioUrl != null }
        val audioStreams = info.previews.filter { it.label.startsWith("Audio", true) }

        var selectedKind = OutputKind.MP4
        var selectedHeight = videoHeights.firstOrNull { it <= 720 } ?: videoHeights.firstOrNull() ?: 0
        // The default selection must be a real preview, not just a highlighted row:
        // Play and the size estimate both need the stream the user is looking at.
        selectedPreview = videoByHeight[selectedHeight] ?: info.previews.firstOrNull()

        val radioCards = mutableListOf<LinearLayout>()
        fun updateSelection(selectedCard: LinearLayout) {
            radioCards.forEach { c ->
                c.background = GradientDrawable().apply {
                    cornerRadius = Dock.px(this@MainActivity, 12f)
                    setColor(if (c == selectedCard) Color.argb(45, 245, 184, 0) else Color.rgb(0x28, 0x28, 0x2C))
                    setStroke(dp(1), if (c == selectedCard) Color.rgb(0xF5, 0xB8, 0x00) else Color.argb(40, 255, 255, 255))
                }
            }
        }
        fun optionRow(label: String, detail: String, onPick: () -> Unit): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                isClickable = true
                isFocusable = true
                addView(TextView(this@MainActivity).apply {
                    text = label; textSize = 13.5f; typeface = Dock.medium(this@MainActivity); setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(this@MainActivity).apply {
                    text = detail; textSize = 12f; setTextColor(Color.rgb(0x8E, 0x8E, 0x93))
                })
            }
            row.setOnClickListener { onPick(); updateSelection(row) }
            radioCards.add(row)
            sheetView.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            return row
        }

        /** Format a file size in a compact human-readable string. */
        fun humanSize(bytes: Long): String = when {
            bytes <= 0 -> ""
            bytes < 1_024 -> "${bytes} B"
            bytes < 1_048_576 -> "%.0f KB".format(bytes / 1024.0)
            bytes < 1_073_741_824 -> "%.1f MB".format(bytes / 1_048_576.0)
            else -> "%.1f GB".format(bytes / 1_073_741_824.0)
        }

        // Engine line: which engine owns this link, plus any honest notice.
        sheetView.addView(TextView(this).apply {
            text = "Engine: ${info.engine}" + (info.notice?.let { " • $it" } ?: "")
            textSize = 11.5f
            setTextColor(Color.rgb(0x8E, 0x8E, 0x93))
            setPadding(0, 0, 0, dp(10))
        })

        // MUSIC SECTION — every audio stream the engine returned, with its real size.
        if (hasAudio) {
            sheetView.addView(kicker("Music", Color.rgb(0xF5, 0xB8, 0x00)).apply { setPadding(0, dp(4), 0, dp(4)) })
            if (audioStreams.isNotEmpty()) {
                // Individual audio streams with their real sizes (from NewPipe bitrate × duration
                // or yt-dlp filesize field).
                audioStreams.sortedByDescending { it.bitrate }.forEach { preview ->
                    val sizeTag = humanSize(preview.fileSize)
                    val bitrateTag = if (preview.bitrate > 0) " · ${preview.bitrate} kbps" else ""
                    optionRow(preview.label, "$sizeTag$bitrateTag") { selectedKind = OutputKind.M4A; selectedPreview = preview }
                }
            } else {
                val fallback = info.previews.firstOrNull { it.audioUrl != null } ?: info.previews.firstOrNull()
                optionRow("Audio · M4A", "best audio") { selectedKind = OutputKind.M4A; selectedPreview = fallback }
                optionRow("Audio · MP3", "converted locally") { selectedKind = OutputKind.MP3; selectedPreview = fallback }
            }
        }

        // VIDEO SECTION — every resolution the source actually offers, with real sizes.
        sheetView.addView(kicker("Video", Color.rgb(0xF5, 0xB8, 0x00)).apply { setPadding(0, dp(8), 0, dp(4)) })
        if (videoHeights.isEmpty()) {
            val preview = info.previews.firstOrNull()
            val sizeTag = if (preview != null && preview.fileSize > 0) humanSize(preview.fileSize) else ""
            optionRow("Best available", "MP4" + if (sizeTag.isNotBlank()) " · $sizeTag" else "") {
                selectedKind = OutputKind.MP4; selectedHeight = 0; selectedPreview = preview
            }
        } else {
            var defaultRow: LinearLayout? = null
            videoHeights.forEach { height ->
                val preview = videoByHeight[height]
                val sizeTag = if (preview != null && preview.fileSize > 0) humanSize(preview.fileSize) else ""
                val qualityTag = when {
                    height >= 2160 -> "4K"
                    height >= 1440 -> "QHD"
                    height >= 1080 -> "Full HD"
                    height >= 720 -> "HD"
                    height >= 480 -> "SD"
                    else -> "MP4"
                }
                val row = optionRow("Video · ${height}p", "$qualityTag" + if (sizeTag.isNotBlank()) " · $sizeTag" else "") {
                    selectedKind = OutputKind.MP4; selectedHeight = height; selectedPreview = preview
                }
                if (height == selectedHeight) defaultRow = row
            }
            defaultRow?.let { updateSelection(it) }
        }

        // PLAY BUTTON — stream the selected preview right away, no download needed.
        val playBtn = MaterialButton(this).apply {
            text = "Play"
            textSize = 15f
            typeface = Dock.bold(this@MainActivity)
            isAllCaps = false
            setTextColor(Color.rgb(0xF5, 0xB8, 0x00))
            backgroundTintList = ColorStateList.valueOf(Color.rgb(0x28, 0x28, 0x2C))
            cornerRadius = dp(24)
            minHeight = dp(48)
            setOnClickListener {
                sheet.dismiss()
                playSelected(info, selectedKind)
            }
        }
        sheetView.addView(playBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })

        // DOWNLOAD BUTTON
        val dlBtn = MaterialButton(this).apply {
            text = "Download"
            textSize = 15f
            typeface = Dock.bold(this@MainActivity)
            isAllCaps = false
            setTextColor(Color.rgb(0x12, 0x12, 0x12))
            backgroundTintList = ColorStateList.valueOf(Color.rgb(0xF5, 0xB8, 0x00))
            cornerRadius = dp(24)
            minHeight = dp(48)
            setOnClickListener {
                sheet.dismiss()
                startDirectDownload(info, selectedKind, selectedHeight)
            }
        }
        sheetView.addView(dlBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })

        val sheetScroll = ScrollView(this).apply { addView(sheetView) }
        sheet.setContentView(sheetScroll)
        sheet.show()
    }

    /** Play the currently selected stream immediately (streaming, no download).
     *  Adaptive previews carry separate video+audio URLs, which the playback
     *  service merges; audio selections start in audio-only listening mode. */
    private fun playSelected(info: MediaDetails, kind: OutputKind) {
        val preview = selectedPreview ?: info.previews.firstOrNull()
        if (preview == null) {
            status.text = "Nothing to play for this link yet."
            return
        }
        val audioOnly = kind == OutputKind.MP3 || kind == OutputKind.M4A ||
            preview.label.startsWith("Audio", true) ||
            (preview.audioUrl == null && DirectMedia.isAudio(preview.url))
        val playable = org.streamdock.app.player.Playable(
            title = info.title.ifBlank { preview.label },
            subtitle = preview.label,
            videoUrl = preview.url,
            audioUrl = preview.audioUrl,
            headers = preview.headers,
            audioHeaders = preview.audioHeaders,
            preferAudio = audioOnly,
            hls = DirectMedia.isHls(preview.url)
        )
        runCatching {
            org.streamdock.app.player.PlayerActivity.start(this, listOf(playable), audioOnly = audioOnly)
        }.onFailure {
            status.text = "Could not open the player: ${it.message?.take(100) ?: it.javaClass.simpleName}"
        }
    }

    private fun startDirectDownload(info: MediaDetails, kind: OutputKind, height: Int) {
        val safeName = BrowserPolicy.safeName(info.title).substringBeforeLast('.') + ".${kind.extension}"
        // Pass the estimated total from the selected preview so the transfer UI can show it.
        val estimatedBytes = selectedPreview?.fileSize ?: 0L
        chooseDestination(kind, isLocal = false, targetName = safeName, sourceUrl = info.source,
            height = height, estimatedTotal = estimatedBytes)
    }

    private fun chooseDestination(
        kind: OutputKind,
        isLocal: Boolean = false,
        targetName: String = "media.${kind.extension}",
        sourceUrl: String = "",
        height: Int = 0,
        estimatedTotal: Long = 0L
    ) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = when (kind) {
                OutputKind.MP4 -> "video/mp4"
                OutputKind.WEBM -> "video/webm"
                OutputKind.M4A -> "audio/mp4"
                OutputKind.MP3 -> "audio/mpeg"
            }
            putExtra(Intent.EXTRA_TITLE, targetName)
        }
        pending = Data.Builder().putString("url", sourceUrl).putString("kind", kind.name)
            .putInt("height", height).putLong("estimatedTotal", estimatedTotal).apply {
                if (isLocal) localUri?.let { putString("local", it.toString()) }
            }.build()
        saveFile.launch(intent)
    }

    private fun observe(id: UUID) {
        WorkManager.getInstance(this).getWorkInfoByIdLiveData(id).observe(this) { info ->
            if (info == null) return@observe
            when (info.state) {
                WorkInfo.State.RUNNING -> {
                    activeCard.visibility = View.VISIBLE
                    copyReportBtn.visibility = View.GONE
                    val percent = info.progress.getInt("percent", 0)
                    activeTitle.text = "${info.progress.getString("engine") ?: "Transfer"} • $percent%"
                    activeStatus.text = info.progress.getString("stage") ?: "Transferring…"
                    activeProgress.isIndeterminate = percent == 0
                    if (percent > 0) activeProgress.progress = percent
                }
                WorkInfo.State.SUCCEEDED -> {
                    activeCard.visibility = View.VISIBLE
                    activeProgress.isIndeterminate = false
                    activeProgress.progress = 100
                    activeTitle.text = "Completed ✓"
                    activeStatus.text = "File saved successfully."
                    exported = info.outputData.getString("destination")?.let(Uri::parse)
                    copyReportBtn.visibility = View.GONE
                    playSavedBtn.visibility = View.VISIBLE
                    openSavedBtn.visibility = View.VISIBLE
                    cancelSavedBtn.visibility = View.GONE
                    // Keep the finished file in the Play tab list (persisted), so it
                    // can be played again after the app restarts — not just right now.
                    exported?.let { dest ->
                        val displayName = runCatching {
                            contentResolver.query(dest, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                                if (c.moveToFirst()) c.getString(0) else null
                            }
                        }.getOrNull()?.takeIf { it.isNotBlank() }
                            ?: dest.lastPathSegment?.substringAfterLast('/') ?: "Downloaded media"
                        val size = runCatching { contentResolver.openFileDescriptor(dest, "r")?.use { it.statSize } }.getOrNull() ?: -1L
                        val mime = runCatching { contentResolver.getType(dest) }.getOrNull().orEmpty()
                        DownloadCenter.recordCompleted(this, media?.source.orEmpty(), displayName, mime, size, dest)
                        renderDownloads()
                    }
                    Toast.makeText(this, "Download finished! Tap Play to watch.", Toast.LENGTH_LONG).show()
                }
                WorkInfo.State.FAILED -> {
                    activeCard.visibility = View.VISIBLE
                    activeProgress.isIndeterminate = false
                    activeProgress.progress = 0
                    activeTitle.text = "Transfer failed"
                    activeStatus.text = (info.outputData.getString("error") ?: "Transfer failed.") +
                        "\nA problem report was saved — tap Copy report to copy it."
                    playSavedBtn.visibility = View.GONE
                    openSavedBtn.visibility = View.GONE
                    cancelSavedBtn.visibility = View.VISIBLE
                    copyReportBtn.visibility = View.VISIBLE
                }
                WorkInfo.State.CANCELLED -> {
                    activeCard.visibility = View.GONE
                }
                else -> {}
            }
        }
    }

    private fun renderDownloads() {
        val items = DownloadCenter.items.value
        dlList.removeAllViews()
        if (items.isEmpty()) {
            dlEmpty.visibility = View.VISIBLE
            return
        }
        dlEmpty.visibility = View.GONE
        items.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = Dock.px(this@MainActivity, 14f)
                    setColor(Color.rgb(0x22, 0x22, 0x26))
                }
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val isAudio = item.mime.contains("audio") || item.name.endsWith(".mp3") || item.name.endsWith(".m4a")
            val iconView = ImageView(this).apply {
                setImageDrawable(DockIcon(if (isAudio) "headphones" else "snapPlay", Color.rgb(0xF5, 0xB8, 0x00)))
            }
            top.addView(iconView, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(10) })

            val nameCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            nameCol.addView(TextView(this).apply {
                text = item.name
                textSize = 14f
                typeface = Dock.bold(this@MainActivity)
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val totalStr = if (item.total > 0) android.text.format.Formatter.formatFileSize(this, item.total) else "Streaming"
            nameCol.addView(TextView(this).apply {
                text = "$totalStr • ${item.status.name}"
                textSize = 11.5f
                setTextColor(Color.rgb(0x8E, 0x8E, 0x93))
            })
            top.addView(nameCol, LinearLayout.LayoutParams(0, -2, 1f))

            if (item.status == DlStatus.COMPLETED) {
                val playBtn = ImageView(this).apply {
                    setImageDrawable(DockIcon("play", Color.rgb(0xF5, 0xB8, 0x00)))
                    setOnClickListener {
                        org.streamdock.app.player.PlayerActivity.start(
                            this@MainActivity,
                            listOf(org.streamdock.app.player.Playable(item.name, "Saved download", item.destUri, preferAudio = isAudio)),
                            audioOnly = isAudio
                        )
                    }
                }
                top.addView(playBtn, LinearLayout.LayoutParams(dp(26), dp(26)))
            }
            row.addView(top)

            if (item.status == DlStatus.RUNNING) {
                val pBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = item.percent()
                    progressTintList = ColorStateList.valueOf(Color.rgb(0xF5, 0xB8, 0x00))
                }
                row.addView(pBar, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(8) })
            }

            if (item.note.isNotBlank()) {
                row.addView(TextView(this).apply {
                    text = item.note; textSize = 11.5f; setTextColor(Color.rgb(0x8E, 0x8E, 0x93))
                    setPadding(0, dp(6), 0, 0)
                })
            }

            // Failure inside the app comes with a selectable error and a copyable report.
            if ((item.status == DlStatus.FAILED || item.status == DlStatus.EXPORT_FAILED) && item.error.isNotBlank()) {
                row.addView(TextView(this).apply {
                    text = item.error; textSize = 11.5f; setTextColor(Color.rgb(0xFF, 0x8A, 0x80))
                    setTextIsSelectable(true)
                    setPadding(0, dp(6), 0, 0)
                })
                val copyBtn = CinemaUi.button(this, "Copy problem report", true) {
                    val report = Diagnostics.failureReport(
                        "In-app download failed: ${item.name}", item.url, null,
                        java.io.IOException(item.error.ifBlank { "Download failed" })
                    )
                    if (Diagnostics.copy(this@MainActivity, report)) {
                        Toast.makeText(this@MainActivity, "Problem report copied.", Toast.LENGTH_SHORT).show()
                    } else showProblemReport("Problem report", report)
                }
                row.addView(copyBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }

            // Controls that were previously unreachable in the UI.
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            fun actionBtn(label: String, action: () -> Unit) {
                val b = CinemaUi.button(this@MainActivity, label, true, action)
                actions.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
            }
            when (item.status) {
                DlStatus.RUNNING, DlStatus.WAITING -> actionBtn("Pause") { DownloadCenter.pause(this@MainActivity, item.id); renderDownloads() }
                DlStatus.PAUSED, DlStatus.FAILED, DlStatus.EXPORT_FAILED -> actionBtn("Resume") { DownloadCenter.resume(this@MainActivity, item.id); renderDownloads() }
                else -> {}
            }
            if (item.status == DlStatus.FAILED) actionBtn("Restart") { DownloadCenter.restart(this@MainActivity, item.id); renderDownloads() }
            if (item.status != DlStatus.COMPLETED) actionBtn("Cancel") { DownloadCenter.cancel(this@MainActivity, item.id); renderDownloads() }
            if (item.status == DlStatus.COMPLETED) actionBtn("Delete") { DownloadCenter.delete(this@MainActivity, item.id); renderDownloads() }
            if (actions.childCount > 0) row.addView(actions)

            dlList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun showPlatformsDirectory() {
        val platforms = listOf(
            "YouTube" to "4K, 1080p, 720p, MP3, M4A",
            "Facebook" to "Watch & Reels HD Video, MP3",
            "Instagram" to "Reels & Stories Full HD",
            "TikTok" to "No Watermark Video & Audio",
            "Twitter / X" to "HD Clips & Audio",
            "SoundCloud" to "HQ Music & Podcasts",
            "Vimeo & Dailymotion" to "1080p, 720p Video",
            "1000+ Video Sites" to "Any HTML5, HLS (.m3u8), MP4 stream"
        )
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        content.addView(CinemaUi.display(this, "Supported Video Platforms", 18f, Color.rgb(0xF5, 0xB8, 0x00)))
        platforms.forEach { (name, desc) ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            r.addView(TextView(this).apply {
                text = "• $name"; textSize = 13.5f; typeface = Dock.bold(this@MainActivity); setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(TextView(this).apply {
                text = desc; textSize = 11.5f; setTextColor(Color.rgb(0x8E, 0x8E, 0x93))
            })
            content.addView(r)
        }
        val scroll = ScrollView(this).apply { addView(content) }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("1000+ Video & Music Sites")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }
}
