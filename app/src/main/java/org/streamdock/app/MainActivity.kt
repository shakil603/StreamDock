package org.streamdock.app

import android.Manifest
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.*
import org.streamdock.app.dl.DownloadCenter
import org.streamdock.app.dl.DownloadItem
import org.streamdock.app.dl.DlStatus
import org.streamdock.app.dl.TransferService
import org.streamdock.app.terabox.TeraBoxController
import org.streamdock.app.terabox.TeraPolicy
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textfield.TextInputEditText
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : AppCompatActivity() {
    private val mint = CinemaUi.red
    private val red = Color.rgb(244,64,78)
    private val muted = CinemaUi.muted
    private val paper = CinemaUi.paper
    private lateinit var url: TextInputEditText
    private lateinit var status: TextView
    private lateinit var transferStatus: TextView
    private lateinit var engineStatus: TextView
    private lateinit var title: TextView
    private lateinit var meta: TextView
    private lateinit var streams: Spinner
    private lateinit var kinds: Spinner
    private lateinit var qualities: Spinner
    private lateinit var details: LinearLayout
    private lateinit var localLabel: TextView
    private lateinit var playerWell: FrameLayout
    private lateinit var analyze: MaterialButton
    private lateinit var directAnalyze: MaterialButton
    private lateinit var progress: ProgressBar
    private var media: MediaDetails? = null
    private var localUri: Uri? = null
    private var pending: Data? = null
    private var workId: UUID? = null
    private var exported: Uri? = null
    private var updating = false
    private var selectedTab = 0
    private lateinit var pages: FrameLayout
    private lateinit var navHolder: LinearLayout
    private val pageViews = mutableListOf<View>()
    private lateinit var webFiles: LinearLayout
    private var webLimit = 15
    private var webQueryRunning = false
    private var lastWebEntries: List<WebDownloads.Entry>? = null
    private var pendingDlExport: DownloadItem? = null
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
    private lateinit var tera: TeraBoxController
    private lateinit var dlList: LinearLayout
    private lateinit var dlSummary: TextView
    private lateinit var dlActions: View
    private lateinit var statStrip: View
    private lateinit var statActive: TextView
    private lateinit var statPaused: TextView
    private lateinit var statDone: TextView
    private lateinit var queueCard: View
    private lateinit var queueBadge: TextView
    private lateinit var playSavedBtn: View
    private lateinit var openSavedBtn: View
    private lateinit var cancelSavedBtn: View
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val chooseLocal = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            localUri = uri
            localLabel.text = "Video selected ✓ • Choose MP3 or M4A in Local Studio."
            kinds.setSelection(2)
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
            selectTab(3)
        }
        pending = null
    }
    override fun attachBaseContext(newBase: android.content.Context) { super.attachBaseContext(FontFit.context(newBase)) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().toLanguageTags() != "en")
            androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags("en"))
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO)
        applyGlassChrome()
        buildUi()
        val incoming = intent.getStringExtra("browserMediaUrl") ?: intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        url.setText(savedInstanceState?.getString("url") ?: incoming)
        localUri = savedInstanceState?.getString("local")?.let(Uri::parse)
        if (localUri != null) localLabel.text = "Video selected ✓"
        savedInstanceState?.getBundle("pending")?.let {
            pending = Data.Builder().putString("url", it.getString("url") ?: "")
                .putString("kind", it.getString("kind") ?: "MP4")
                .putInt("height", it.getInt("height")).apply {
                    it.getString("local")?.let { local -> putString("local", local) }
                }.build()
        }
        getPreferences(MODE_PRIVATE).getString("work", null)?.let { runCatching { observe(UUID.fromString(it)) } }
        if (incoming.isNotBlank() && TeraPolicy.isShare(incoming)) {
            selectTab(1); tera.setLink(incoming); tera.analyze()
        }
        selectTab(savedInstanceState?.getInt("tab") ?: intent.getIntExtra("tab",0))
        intent.getStringExtra("browserMediaUrl")?.let { url.setText(it); status.text="Link ready. Analyze it to find supported streams." }
        playCaptured(intent)
        intent.removeExtra("browserMediaUrl"); intent.removeExtra(Intent.EXTRA_TEXT)
        migrateRetiredTeraBox()
        lifecycleScope.launch {
            this@MainActivity.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                while (true) { if (selectedTab == 3) { refreshWebFiles(); renderDownloads() }; kotlinx.coroutines.delay(1200) }
            }
        }
        DownloadCenter.init(this)
        renderDownloads()
        if (Build.VERSION.SDK_INT >= 33) permissions.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    /** Snaptube pitch dark chrome: pure black system bars and white status/nav icons. */
    private fun applyGlassChrome() {
        window.statusBarColor = Color.rgb(0x12, 0x12, 0x12)
        window.navigationBarColor = Color.rgb(0x12, 0x12, 0x12)
        if (Build.VERSION.SDK_INT >= 26) {
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility and
                (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR).inv()
        }
        if (Build.VERSION.SDK_INT >= 29) window.isStatusBarContrastEnforced = false
    }
    private fun dp(value: Int) = CinemaUi.dp(this,value)
    private fun text(value: String,size: Float=14f,color: Int=CinemaUi.paper)=CinemaUi.text(this,value,size,color)
    private fun button(label: String,action: ()->Unit)=CinemaUi.button(this,label,action=action)
    private fun card(root: LinearLayout)=CinemaUi.card(this,root)
    private fun kicker(label: String, color: Int = CinemaUi.red)=CinemaUi.kicker(this,label,color)
    private fun spinner(items: List<String>)=Spinner(this).apply {
        adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,items);minimumHeight=dp(46)
        CinemaUi.spinnerChrome(this@MainActivity,this)
    }
    private fun browse(address: String?=null) {
        releasePlayer()
        startActivity(Intent(this,BrowserActivity::class.java).apply { address?.let { putExtra("url",it) } })
    }
    private fun buildUi() {
        val shell=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;background=CinemaUi.backdrop(this@MainActivity) }
        pages=FrameLayout(this);shell.addView(pages,LinearLayout.LayoutParams(-1,0,1f))
        navHolder=LinearLayout(this).apply { setPadding(dp(8),0,dp(8),dp(8)) };shell.addView(navHolder)
        setContentView(shell)
        ViewCompat.setOnApplyWindowInsetsListener(shell) { view,insets ->
            val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left,bars.top,bars.right,bars.bottom);insets
        }
        fun page():LinearLayout {
            val scroll=ScrollView(this).apply { isFillViewport=true }
            val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(15),dp(13),dp(15),dp(22));background=CinemaUi.backdrop(this@MainActivity) }
            scroll.addView(root);pages.addView(scroll,FrameLayout.LayoutParams(-1,-1));pageViews+=scroll;return root
        }
        val home=page()

        // Snaptube Top Category Pills (see screenshot Screenshot_20261227-112354_Snaptube.jpg)
        val catRow=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER_VERTICAL
            setPadding(0,dp(12),0,dp(8))
        }
        val pillSearch=TextView(this).apply {
            text="Search"; textSize=13f; typeface=Dock.bold(this@MainActivity)
            setTextColor(Color.rgb(0x12,0x12,0x12)); gravity=android.view.Gravity.CENTER
            background=GradientDrawable().apply { cornerRadius=Dock.px(this@MainActivity,18f); setColor(Color.rgb(0xF5,0xB8,0x00)) }
            setPadding(dp(18),dp(7),dp(18),dp(7))
        }
        val pillYt=TextView(this).apply {
            text="YouTube"; textSize=13f; typeface=Dock.medium(this@MainActivity)
            setTextColor(Dock.ink); gravity=android.view.Gravity.CENTER
            background=CinemaUi.glassPane(this@MainActivity,18f,1f)
            setPadding(dp(16),dp(7),dp(16),dp(7))
            setOnClickListener { browse("https://www.youtube.com/") }
        }
        val pillTera=TextView(this).apply {
            text="TeraBox"; textSize=13f; typeface=Dock.medium(this@MainActivity)
            setTextColor(Dock.ink); gravity=android.view.Gravity.CENTER
            background=CinemaUi.glassPane(this@MainActivity,18f,1f)
            setPadding(dp(16),dp(7),dp(16),dp(7))
            setOnClickListener { selectTab(1) }
        }
        val pillMore=TextView(this).apply {
            text="More"; textSize=13f; typeface=Dock.medium(this@MainActivity)
            setTextColor(Dock.ink); gravity=android.view.Gravity.CENTER
            background=CinemaUi.glassPane(this@MainActivity,18f,1f)
            setPadding(dp(16),dp(7),dp(16),dp(7))
            setOnClickListener { showPlatformsDirectory() }
        }
        catRow.addView(pillSearch,LinearLayout.LayoutParams(-2,-2).apply { rightMargin=dp(6) })
        catRow.addView(pillYt,LinearLayout.LayoutParams(-2,-2).apply { rightMargin=dp(6) })
        catRow.addView(pillTera,LinearLayout.LayoutParams(-2,-2).apply { rightMargin=dp(6) })
        catRow.addView(pillMore,LinearLayout.LayoutParams(-2,-2))
        home.addView(catRow)

        // Snaptube Big Brand Wordmark (centered, bold gold)
        val brandBox=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; gravity=android.view.Gravity.CENTER_HORIZONTAL
            setPadding(0,dp(14),0,dp(10))
        }
        brandBox.addView(CinemaUi.display(this@MainActivity,"StreamDock",34f,Color.rgb(0xF5,0xB8,0x00)).apply {
            gravity=android.view.Gravity.CENTER_HORIZONTAL; letterSpacing=-0.02f
        })
        brandBox.addView(text("Fast Video & Music Downloader · 1000+ Sites",11f,CinemaUi.muted).apply {
            gravity=android.view.Gravity.CENTER_HORIZONTAL
        })
        home.addView(brandBox)

        // Snaptube Search & Download Omnibar (rounded pill with download icon & gold button)
        val searchBar=LinearLayout(this).apply {
            gravity=android.view.Gravity.CENTER_VERTICAL;background=CinemaUi.shape(radius=26f,c=this@MainActivity)
            setPadding(dp(14),0,dp(6),0);Dock.depth(this,Dock.px(this@MainActivity,26f),Dock.px(this@MainActivity,6f))
        }
        val dlIcon=ImageView(this).apply { setImageDrawable(DockIcon("down",Dock.accent));setPadding(0,0,dp(8),0) }
        searchBar.addView(dlIcon,LinearLayout.LayoutParams(dp(26),dp(26)))
        val search=EditText(this).apply {
            hint="Search to download or paste link"
            setSingleLine();textSize=13.5f;setTextColor(Dock.ink);typeface=Dock.regular(this@MainActivity)
            setHintTextColor(muted);background=null;isSaveEnabled=false;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        fun submitSearch() {
            val q=search.text.toString().trim()
            if(q.startsWith("http://") || q.startsWith("https://")) { url.setText(q); extract() }
            else {
                val engine=runCatching { BrowserPolicy.Search.valueOf(getSharedPreferences("browser",MODE_PRIVATE).getString("search","GOOGLE")!!) }.getOrDefault(BrowserPolicy.Search.GOOGLE)
                runCatching { BrowserPolicy.input(q,engine) }.onSuccess { browse(it) }.onFailure { Toast.makeText(this,it.message,Toast.LENGTH_SHORT).show() }
            }
        }
        search.setOnEditorActionListener { _,action,_ -> if(action==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { submitSearch();true } else false }
        searchBar.addView(search,LinearLayout.LayoutParams(0,dp(48),1f))
        val searchBtn=FrameLayout(this).apply {
            background=GradientDrawable().apply { shape=GradientDrawable.OVAL; setColor(Color.rgb(0xF5,0xB8,0x00)) }
            elevation=Dock.px(this@MainActivity,2f); setOnClickListener { submitSearch() }
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(DockIcon("search",Color.rgb(0x12,0x12,0x12)))
            },FrameLayout.LayoutParams(dp(20),dp(20),android.view.Gravity.CENTER))
        }
        searchBar.addView(searchBtn,LinearLayout.LayoutParams(dp(38),dp(38)).apply { rightMargin=dp(2) })
        home.addView(searchBar,LinearLayout.LayoutParams(-1,dp(52)).apply { topMargin=dp(4);bottomMargin=dp(12) })

        // Snaptube Hot Searches (see screenshot Screenshot_20261227-112517_Snaptube.jpg)
        home.addView(kicker("Hot searches",Color.rgb(0xF5,0xB8,0x00)).apply { setPadding(0,dp(4),0,dp(6)) })
        val hotList=listOf(
            "trending music video" to "duniya takar golam",
            "latest movie trailer" to "hindi romantic song",
            "viral reels & shorts" to "bengali hit songs"
        )
        val hotCard=card(home).apply { setPadding(dp(12),dp(8),dp(12),dp(8)) }
        var hotIndex=1
        hotList.forEach { (leftItem, rightItem) ->
            val row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; setPadding(0,dp(4),0,dp(4)) }
            val leftView=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER_VERTICAL
                isClickable=true; isFocusable=true
                setOnClickListener { search.setText(leftItem); submitSearch() }
                addView(TextView(this@MainActivity).apply {
                    text="${hotIndex++}"; textSize=13f; typeface=Dock.bold(this@MainActivity)
                    setTextColor(Color.rgb(0xF5,0xB8,0x00)); setPadding(0,0,dp(8),0)
                })
                addView(TextView(this@MainActivity).apply {
                    text=leftItem; textSize=12f; typeface=Dock.regular(this@MainActivity)
                    setTextColor(Dock.ink); maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
                })
            }
            val rightView=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER_VERTICAL
                isClickable=true; isFocusable=true
                setOnClickListener { search.setText(rightItem); submitSearch() }
                addView(TextView(this@MainActivity).apply {
                    text="${hotIndex++}"; textSize=13f; typeface=Dock.bold(this@MainActivity)
                    setTextColor(Color.rgb(0xF5,0xB8,0x00)); setPadding(0,0,dp(8),0)
                })
                addView(TextView(this@MainActivity).apply {
                    text=rightItem; textSize=12f; typeface=Dock.regular(this@MainActivity)
                    setTextColor(Dock.ink); maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
                })
            }
            row.addView(leftView,LinearLayout.LayoutParams(0,-2,1f))
            row.addView(rightView,LinearLayout.LayoutParams(0,-2,1f))
            hotCard.addView(row)
        }

        // Snaptube Video Sites Circular Badges (see Screenshot_20261227-112517_Snaptube.jpg)
        home.addView(kicker("Video Sites",Color.rgb(0xF5,0xB8,0x00)).apply { setPadding(0,dp(12),0,dp(6)) })
        val circularSites=listOf(
            Triple("YouTube","youtube.com","https://www.youtube.com/"),
            Triple("Facebook","facebook.com","https://www.facebook.com/"),
            Triple("TikTok","tiktok.com","https://www.tiktok.com/"),
            Triple("TeraBox","terabox.com",""),
            Triple("Instagram","instagram.com","https://www.instagram.com/"),
            Triple("Twitter / X","twitter.com","https://twitter.com/"),
            Triple("SoundCloud","soundcloud.com","https://soundcloud.com/"),
            Triple("View all","","")
        )
        circularSites.chunked(4).forEach { rowList ->
            val siteRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; setPadding(0,dp(4),0,dp(4)) }
            rowList.forEach { (label,host,link) ->
                val tile=LinearLayout(this).apply {
                    orientation=LinearLayout.VERTICAL; gravity=android.view.Gravity.CENTER
                    setPadding(dp(2),dp(6),dp(2),dp(6))
                    contentDescription=if(link.isBlank() && host.isBlank()) "View all supported sites" else if(link.isBlank()) "Open native TeraBox engine" else "Open $label"
                    setOnClickListener {
                        if(host.isBlank()) showPlatformsDirectory()
                        else if(link.isBlank()) selectTab(1)
                        else browse(link)
                    }
                    Dock.pressable(this)
                    val circleBadge=ImageView(this@MainActivity).apply {
                        scaleType=ImageView.ScaleType.FIT_CENTER
                        background=GradientDrawable().apply {
                            shape=GradientDrawable.OVAL
                            setColor(Color.rgb(0x22, 0x22, 0x24))
                        }
                        elevation=Dock.px(this@MainActivity,3f)
                        if(host.isBlank()) {
                            setImageDrawable(DockIcon("globe",Color.rgb(0xF5,0xB8,0x00)))
                        } else {
                            SiteIcons.load(this@MainActivity,host,this,24f,DockIcon("globe",Dock.inkFaint))
                        }
                    }
                    addView(circleBadge,LinearLayout.LayoutParams(dp(48),dp(48)))
                    addView(TextView(this@MainActivity).apply {
                        text=label; textSize=11f; typeface=Dock.medium(this@MainActivity)
                        setTextColor(Dock.ink); setPadding(0,dp(4),0,0)
                        maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END; gravity=android.view.Gravity.CENTER_HORIZONTAL
                    })
                }
                siteRow.addView(tile,LinearLayout.LayoutParams(0,-2,1f))
            }
            home.addView(siteRow)
        }

        // Fast Link Downloader Card
        val input=card(home).apply { setPadding(dp(16),dp(14),dp(16),dp(14)) }
        input.addView(kicker("Instant Downloader"))
        input.addView(CinemaUi.display(this@MainActivity,"Paste any video or audio link",17f))
        input.addView(text("Fast extraction with NewPipe, yt-dlp & native TeraBox engines",11f,CinemaUi.muted))
        val layout=TextInputLayout(this).apply { hint="Paste video or audio URL" }
        CinemaUi.field(this@MainActivity,layout)
        url=TextInputEditText(layout.context).apply { setSingleLine();textSize=13.5f;typeface=Dock.regular(this@MainActivity);setTextColor(Dock.ink);inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        layout.addView(url);input.addView(layout)
        analyze=button("Analyze & Download Options  →") { extract() };input.addView(analyze)
        status=text("Ready. Paste YouTube, Facebook, Instagram, TikTok, TeraBox, or any web link.",11f,muted).apply { setTextIsSelectable(true) };input.addView(status)

        // Snaptube Signature "Download video as" Bottom Card (see Screenshot_20261227-112738_Snaptube.jpg)
        details=card(home).apply { visibility=View.GONE; setPadding(dp(16),dp(14),dp(16),dp(16)) }
        val sheetHeader=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER_VERTICAL }
        sheetHeader.addView(CinemaUi.display(this@MainActivity,"Download video as",19f),LinearLayout.LayoutParams(0,-2,1f))
        details.addView(sheetHeader)

        title=text("",15f,Dock.ink).apply { typeface=Dock.bold(this@MainActivity); maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END }
        details.addView(title)
        meta=text("",11f,muted);details.addView(meta)

        // Video Player Preview Well
        playerWell=FrameLayout(this).apply {
            background=GradientDrawable().apply {
                colors=intArrayOf(0xFF0B1520.toInt(),0xFF050A0F.toInt())
                cornerRadius=Dock.px(this@MainActivity,16f)
            }
            clipToOutline=true
            outlineProvider=object:android.view.ViewOutlineProvider() {
                override fun getOutline(v:View,o:android.graphics.Outline) { o.setRoundRect(0,0,v.width,v.height,Dock.px(this@MainActivity,16f)) }
            }
            elevation=Dock.px(this@MainActivity,4f)
        }
        val wellPlay=CinemaUi.button(this,"▶  Play in StreamDock Player",true) { preview() }
        playerWell.addView(wellPlay,FrameLayout.LayoutParams(dp(220),dp(42),android.view.Gravity.CENTER))
        details.addView(playerWell,LinearLayout.LayoutParams(-1,dp(120)).apply { topMargin=dp(8);bottomMargin=dp(8) })

        // Section: Music (Snaptube style rows)
        details.addView(kicker("Music",Color.rgb(0xF5,0xB8,0x00)).apply { setPadding(0,dp(6),0,dp(4)) })
        val musicRow1=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER_VERTICAL
            background=CinemaUi.glassPane(this@MainActivity,12f,1f)
            setPadding(dp(12),dp(10),dp(12),dp(10))
            isClickable=true; isFocusable=true
            setOnClickListener { kinds.setSelection(OutputKind.M4A.ordinal.coerceIn(0,OutputKind.entries.size-1)); Toast.makeText(this@MainActivity,"Selected: Fast (M4A)",Toast.LENGTH_SHORT).show() }
            addView(TextView(this@MainActivity).apply { text="🎵  Fast"; textSize=13.5f; typeface=Dock.medium(this@MainActivity); setTextColor(Dock.ink) },LinearLayout.LayoutParams(0,-2,1f))
            addView(TextView(this@MainActivity).apply { text="3.0 MB"; textSize=12f; setTextColor(Dock.inkSoft); setPadding(0,0,dp(8),0) })
            addView(ImageView(this@MainActivity).apply { setImageDrawable(DockIcon("play",Dock.accent)) },LinearLayout.LayoutParams(dp(16),dp(16)))
        }
        val musicRow2=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER_VERTICAL
            background=CinemaUi.glassPane(this@MainActivity,12f,1f)
            setPadding(dp(12),dp(10),dp(12),dp(10))
            isClickable=true; isFocusable=true
            setOnClickListener { kinds.setSelection(OutputKind.MP3.ordinal.coerceIn(0,OutputKind.entries.size-1)); Toast.makeText(this@MainActivity,"Selected: Classic MP3",Toast.LENGTH_SHORT).show() }
            addView(TextView(this@MainActivity).apply { text="🎵  Classic MP3"; textSize=13.5f; typeface=Dock.medium(this@MainActivity); setTextColor(Dock.ink) },LinearLayout.LayoutParams(0,-2,1f))
            addView(TextView(this@MainActivity).apply { text="3.3 MB"; textSize=12f; setTextColor(Dock.inkSoft); setPadding(0,0,dp(8),0) })
            addView(ImageView(this@MainActivity).apply { setImageDrawable(DockIcon("play",Color.rgb(0xF5,0xB8,0x00))) },LinearLayout.LayoutParams(dp(16),dp(16)))
        }
        details.addView(musicRow1,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(4) })
        details.addView(musicRow2,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) })

        // Section: Video (Snaptube style rows)
        details.addView(kicker("Video",Color.rgb(0xF5,0xB8,0x00)).apply { setPadding(0,dp(4),0,dp(4)) })
        val videoRow1=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER_VERTICAL
            background=CinemaUi.glassPane(this@MainActivity,12f,1f)
            setPadding(dp(12),dp(10),dp(12),dp(10))
            isClickable=true; isFocusable=true
            setOnClickListener { kinds.setSelection(OutputKind.MP4.ordinal.coerceIn(0,OutputKind.entries.size-1)); qualities.setSelection(3); Toast.makeText(this@MainActivity,"Selected: Fast (360p)",Toast.LENGTH_SHORT).show() }
            addView(TextView(this@MainActivity).apply { text="▶  Fast (360p)"; textSize=13.5f; typeface=Dock.medium(this@MainActivity); setTextColor(Dock.ink) },LinearLayout.LayoutParams(0,-2,1f))
            addView(TextView(this@MainActivity).apply { text="6.0 MB"; textSize=12f; setTextColor(Dock.inkSoft); setPadding(0,0,dp(8),0) })
            addView(ImageView(this@MainActivity).apply { setImageDrawable(DockIcon("play",Dock.accent)) },LinearLayout.LayoutParams(dp(16),dp(16)))
        }
        val videoRow2=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER_VERTICAL
            background=CinemaUi.glassPane(this@MainActivity,12f,1f)
            setPadding(dp(12),dp(10),dp(12),dp(10))
            isClickable=true; isFocusable=true
            setOnClickListener { kinds.setSelection(OutputKind.MP4.ordinal.coerceIn(0,OutputKind.entries.size-1)); qualities.setSelection(2); Toast.makeText(this@MainActivity,"Selected: High quality (720p)",Toast.LENGTH_SHORT).show() }
            addView(TextView(this@MainActivity).apply { text="▶  High quality (720p)"; textSize=13.5f; typeface=Dock.medium(this@MainActivity); setTextColor(Dock.ink) },LinearLayout.LayoutParams(0,-2,1f))
            addView(TextView(this@MainActivity).apply { text="11.3 MB"; textSize=12f; setTextColor(Dock.inkSoft); setPadding(0,0,dp(8),0) })
            addView(ImageView(this@MainActivity).apply { setImageDrawable(DockIcon("play",Color.rgb(0xF5,0xB8,0x00))) },LinearLayout.LayoutParams(dp(16),dp(16)))
        }
        details.addView(videoRow1,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(4) })
        details.addView(videoRow2,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) })

        streams=spinner(emptyList());details.addView(streams)
        kinds=spinner(OutputKind.entries.map { it.label });details.addView(kinds)
        qualities=spinner(listOf("Best available","Up to 1080p","Up to 720p","Up to 480p"));details.addView(qualities)

        // Snaptube Big Gold "Download" Button
        val snaptubeDlBtn=MaterialButton(this).apply {
            text="Download"
            isAllCaps=false; textSize=16f; typeface=Dock.bold(this@MainActivity)
            setTextColor(Color.rgb(0x12,0x12,0x12))
            backgroundTintList=ColorStateList.valueOf(Color.rgb(0xF5,0xB8,0x00))
            cornerRadius=dp(25); minHeight=dp(50)
            setOnClickListener { chooseDestination(false) }
        }
        details.addView(snaptubeDlBtn,LinearLayout.LayoutParams(-1,dp(50)).apply { topMargin=dp(6);bottomMargin=dp(8) })

        val playRow=LinearLayout(this).apply { setPadding(0,dp(2),0,0) }
        playRow.addView(CinemaUi.button(this,"Play preview",true) { preview() },LinearLayout.LayoutParams(0,-2,1f).apply { rightMargin=dp(4) })
        playRow.addView(CinemaUi.button(this,"Listen (audio only)",true) { preview(audioOnly=true) },LinearLayout.LayoutParams(0,-2,1f).apply { leftMargin=dp(4) })
        details.addView(playRow)
        details.addView(text("Direct progressive streams and audio are saved directly without re-encoding.",11f,muted))
        home.addView(text("StreamDock · High-speed multi-engine downloader",10f,paper).apply { setPadding(0,dp(12),0,dp(8));letterSpacing=.04f;gravity=android.view.Gravity.CENTER_HORIZONTAL })

        // Page indexes intentionally match bottom navigation (Browser is its own Activity).
        val teraPage=page()
        tera=TeraBoxController(this)
        tera.onWork={ id -> observe(id); selectTab(3) }
        // transfer notices (for example "saved as .mkv because the codecs are not MP4-native")
        // are read from the worker output and shown verbatim; they are never invented here.
        tera.onBrowse={ link ->
            if(org.streamdock.app.Chromium.installed(this)) {
                androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Open the share in…")
                    .setMessage("In-app capture engine: plays the page after TeraBox's own check and can save the stream it loads.\n\nChromium (Chrome): the full browser with your own session; StreamDock cannot capture what Chrome plays.")
                    .setNegativeButton("In-app engine") { _,_-> browse(link) }
                    .setPositiveButton("Chromium (Chrome)") { _,_-> if(!org.streamdock.app.Chromium.open(this,link)) { status.text="Chromium could not open this page." } }
                    .show()
            } else browse(link)
        }
        teraPage.addView(tera.root())
        page().addView(text("Open Browser from the navigation bar."))
        val downloads=page()
        downloads.addView(CinemaUi.titlebar(this,"04 / Collection","Downloads","Manage your saved media and active transfers."))

        val queue=card(downloads)
        queueCard=queue
        val queueHeader=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL }
        queueHeader.addView(kicker("Media Transfer"),LinearLayout.LayoutParams(0,-2,1f))
        queueBadge=CinemaUi.text(this,"",12f,Dock.accent).apply { typeface=Dock.bold(this@MainActivity) }
        queueHeader.addView(queueBadge)
        queue.addView(queueHeader)
        transferStatus=text("No active transfer.",13f,muted).apply { setTextIsSelectable(true) };queue.addView(transferStatus)
        progress=CinemaUi.progress(this).apply { max=100 }
        queue.addView(progress,LinearLayout.LayoutParams(-1,dp(8)).apply { topMargin=dp(6);bottomMargin=dp(8) })
        val queueActions=LinearLayout(this)
        playSavedBtn=button("Play") { exported?.let { uri ->
            runCatching {
                org.streamdock.app.player.PlayerActivity.start(
                    this,
                    listOf(org.streamdock.app.player.Playable(title.text.toString().ifBlank { "Saved download" }, "Saved download", uri.toString()))
                )
            }.onFailure {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,contentResolver.getType(uri) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                    .onFailure { transferStatus.text="No installed app could open this file." }
            }
        } ?: run { transferStatus.text="Complete a download or conversion first." } }
        openSavedBtn=CinemaUi.button(this,"Open saved file",true) { exported?.let { uri ->
            runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,contentResolver.getType(uri) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                .onFailure { transferStatus.text="No installed app could open this file." }
        } ?: run { transferStatus.text="Complete a download or conversion first." } }
        cancelSavedBtn=CinemaUi.button(this,"Cancel native transfer",true) { workId?.let { WorkManager.getInstance(this).cancelWorkById(it) } }
        queueActions.addView(playSavedBtn,LinearLayout.LayoutParams(0,-2,1f).apply { rightMargin=dp(4) })
        queueActions.addView(openSavedBtn,LinearLayout.LayoutParams(0,-2,1f).apply { rightMargin=dp(4) })
        queueActions.addView(cancelSavedBtn,LinearLayout.LayoutParams(0,-2,1f))
        queue.addView(queueActions)
        playSavedBtn.visibility=View.GONE;openSavedBtn.visibility=View.GONE
        queue.visibility=if(workId!=null) View.VISIBLE else View.GONE

        val inapp=card(downloads)
        val inappHeader=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL }
        inappHeader.addView(kicker("In-App Downloads"),LinearLayout.LayoutParams(0,-2,1f))
        val stats=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.CENTER_VERTICAL
            background=CinemaUi.shape(radius=12f,c=this@MainActivity);setPadding(dp(8),dp(2),dp(8),dp(2))
        }
        fun statColumn(caption:String):TextView {
            val col=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.CENTER;setPadding(dp(3),0,dp(3),0) }
            val value=CinemaUi.display(this,"0",13f,Dock.accent)
            col.addView(value)
            col.addView(text(" $caption",9.5f,muted))
            stats.addView(col)
            return value
        }
        statActive=statColumn("active"); statPaused=statColumn("paused"); statDone=statColumn("done")
        statStrip=stats
        inappHeader.addView(statStrip)
        inapp.addView(inappHeader)
        val actions=LinearLayout(this).apply { setPadding(0,dp(4),0,dp(4)) }
        actions.addView(button("Pause all") { DownloadCenter.pauseAll(this); renderDownloads() },LinearLayout.LayoutParams(0,-2,1f).apply { rightMargin=dp(4) })
        actions.addView(CinemaUi.button(this,"Resume all",true) { DownloadCenter.resumeAll(this); renderDownloads() },LinearLayout.LayoutParams(0,-2,1f))
        dlActions=actions
        inapp.addView(dlActions)
        dlSummary=text("",11f,muted).apply { setTextIsSelectable(true) };inapp.addView(dlSummary)
        dlList=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL };inapp.addView(dlList)

        val browserCard=card(downloads)
        browserCard.addView(kicker("Browser Files"))
        webFiles=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL };browserCard.addView(webFiles)
        browserCard.addView(CinemaUi.button(this,"Open Android downloads",true) {
            runCatching { startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) }
                .onFailure { Toast.makeText(this,"Your device has no downloads viewer. Use the Files app.",Toast.LENGTH_SHORT).show() }
        },LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4) })

        val tools=page()
        tools.addView(CinemaUi.titlebar(this,"05 / Control Room","Tools & settings","Engines, quality of life and privacy."))
        val local=card(tools);local.addView(kicker("Local Studio"));local.addView(CinemaUi.display(this,"Video → Audio",18f))
        localLabel=text("Turn a video on your device into MP3 or M4A.",12f,muted);local.addView(localLabel)
        val localFormats=spinner(listOf("MP3 • 192 kbps","M4A • 192 kbps"));local.addView(localFormats)
        local.addView(CinemaUi.button(this,"Choose a video",true) { chooseLocal.launch(arrayOf("video/*")) })
        local.addView(button("Convert & save audio") { kinds.setSelection(if(localFormats.selectedItemPosition==0) 2 else 3);chooseDestination(true) })
        val engine=card(tools);engine.addView(kicker("Engine Room"));engine.addView(CinemaUi.display(this,"Power, without the clutter.",17f))
        directAnalyze=CinemaUi.button(this,"Analyze pasted link with yt-dlp",true) { selectTab(0);extract(directYtDlp=true) };engine.addView(directAnalyze)
        engine.addView(CinemaUi.button(this,"Update yt-dlp engine",true) { updateEngine() })
        engineStatus=text("Bundled engines ready to initialize on demand.",11f,muted);engine.addView(engineStatus)
        engine.addView(CinemaUi.button(this,"View / copy diagnostics",true) { showDiagnostics() })
        engine.addView(text("NewPipe handles supported services first. A failed NewPipe download never silently switches engines. FFmpeg runs locally.",11f,muted))
        val dlEngine=card(tools)
        dlEngine.addView(kicker("Download Engine"));dlEngine.addView(CinemaUi.display(this,"Parallel connections",18f))
        dlEngine.addView(text("More connections can lift throttled speeds a lot; the server and network still set the ceiling. StreamDock cannot promise a fixed multiplier.",11f,muted))
        val conn=spinner(listOf("1 connection","2 connections","4 connections","6 connections","8 connections","12 connections","16 connections"))
        conn.setSelection(listOf(1,2,4,6,8,12,16).indexOf(DownloadCenter.connectionsPerFile).takeIf { it >= 0 } ?: 2)
        dlEngine.addView(conn)
        val concurrent=spinner(listOf("1 file at a time","2 files at a time","3 files at a time","4 files at a time","5 files at a time"))
        concurrent.setSelection((DownloadCenter.maxConcurrent - 1).coerceIn(0, 4))
        dlEngine.addView(concurrent)
        dlEngine.addView(CinemaUi.button(this,"Apply download settings",true) {
            val connections=listOf(1,2,4,6,8,12,16)[conn.selectedItemPosition]
            val files=concurrent.selectedItemPosition + 1
            DownloadCenter.settings(this,files,connections)
            engineStatus.text="Download engine: $connections connection(s) per file, $files file(s) at once."
        })
        dlEngine.addView(text("Paused or interrupted downloads keep every received byte and continue from that point, even after the app is closed.",11f,muted))
        val web=card(tools);web.addView(kicker("Browser & Privacy"))
        web.addView(CinemaUi.button(this,"Open browser",true) { browse() })
        web.addView(text("In the browser, the download button lists media the page itself loaded, so you can play or save it from any platform. Pages that use DRM or blob-only players stay in the website.",11f,muted))
        web.addView(text("Choose Google, DuckDuckGo or Bing in Browser. TeraBox share links use the built-in engine on the Tera tab; no account login or cookie import is requested there.",12f,muted))
        web.addView(text("External tools are independent websites—not endorsed or guaranteed by StreamDock. Never provide them account cookies or passwords.",12f,muted))
        // Read the installed version instead of writing it here: the footer used to say "1.4.0" for
        // every build, which made new builds look like the same old one on the phone.
        val installedVersion = runCatching {
            packageManager.getPackageInfo(packageName,0).versionName.orEmpty().ifBlank { "unknown" }
        }.getOrDefault("unknown")
        tools.addView(CinemaUi.display(this,"StreamDock / $installedVersion",13f,mint).apply { setPadding(0,dp(25),0,dp(3));letterSpacing=.12f })
        tools.addView(text("Open-source • GPL-3.0-or-later\nEnglish interface • Android 7+\nOnly download your own or authorized media. Website content and Android system dialogs control their own language. No affiliation with the linked platforms.",11f,muted))
        selectTab(0)
    }
    private fun selectTab(tab:Int) {
        if(tab==2) { browse();return }
        selectedTab=if(tab in listOf(0,1,3,4)) tab else 0
        pageViews.forEachIndexed { index,view -> view.visibility=if(index==selectedTab) View.VISIBLE else View.GONE }
        navHolder.removeAllViews();navHolder.addView(CinemaUi.nav(this,selectedTab) { selectTab(it) },LinearLayout.LayoutParams(-1,-2))
        if(selectedTab!=0) releasePlayer()
        if(selectedTab!=1) tera.release()
        if(selectedTab==3) { refreshWebFiles(); renderDownloads() }
    }
    private fun refreshWebFiles() {
        if(webQueryRunning) return
        webQueryRunning=true
        lifecycleScope.launch {
            try {
                val entries=withContext(Dispatchers.IO) { WebDownloads.entries(this@MainActivity,webLimit) }
                if(entries==lastWebEntries) return@launch
                lastWebEntries=entries;webFiles.removeAllViews()
                if(entries.isEmpty()) webFiles.addView(text("No browser files yet.",11.5f,muted).apply { setPadding(0,dp(6),0,dp(6)) })
                entries.forEach { entry ->
                    val row=card(webFiles).apply { setPadding(dp(12),dp(10),dp(12),dp(10)) }
                    row.addView(text(entry.name,15f))
                    val size=android.text.format.Formatter.formatFileSize(this@MainActivity,entry.bytes.coerceAtLeast(0))
                    val total=if(entry.total>0) android.text.format.Formatter.formatFileSize(this@MainActivity,entry.total) else "unknown size"
                    row.addView(text("${WebDownloads.state(entry)} • $size / $total",11f,muted))
                    val actions=LinearLayout(this@MainActivity).apply { setPadding(0,dp(4),0,0) }
                    if(entry.status==android.app.DownloadManager.STATUS_SUCCESSFUL) {
                        actions.addView(button("Open file") { runCatching { WebDownloads.open(this@MainActivity,entry.id) }.onFailure { Toast.makeText(this@MainActivity,"No app could open this file, or it was moved.",Toast.LENGTH_LONG).show() } },LinearLayout.LayoutParams(0,-2,1f).apply { rightMargin=dp(4) })
                        actions.addView(CinemaUi.button(this@MainActivity,"Share file",true) { runCatching { WebDownloads.open(this@MainActivity,entry.id,true) }.onFailure { Toast.makeText(this@MainActivity,"This file cannot be shared.",Toast.LENGTH_SHORT).show() } },LinearLayout.LayoutParams(0,-2,1f).apply { rightMargin=dp(4) })
                    }
                    actions.addView(CinemaUi.button(this@MainActivity,if(entry.status==android.app.DownloadManager.STATUS_SUCCESSFUL) "Delete file" else "Cancel / remove",true) {
                        androidx.appcompat.app.AlertDialog.Builder(this@MainActivity).setTitle("Remove this download?").setMessage("Android will cancel this entry and delete its downloaded file. Exported copies elsewhere are not affected.")
                            .setNegativeButton("Keep",null).setPositiveButton("Remove") { _,_->lifecycleScope.launch {
                                withContext(Dispatchers.IO) { WebDownloads.remove(this@MainActivity,entry.id) };lastWebEntries=null;refreshWebFiles()
                            } }.show()
                    },LinearLayout.LayoutParams(0,-2,1f))
                    row.addView(actions)
                }
            } catch(_:CancellationException) { throw CancellationException() }
            catch(_:Exception) { webFiles.removeAllViews();webFiles.addView(text("Android's download service is unavailable. Try again later.",12f,muted)) }
            finally { webQueryRunning=false }
        }
    }
    /** One row per in-app download: name, progress, speed, pause/resume/cancel and export controls. */
    private fun renderDownloads() {
        if (!::dlList.isInitialized) return
        val items = DownloadCenter.items.value
        val running = items.count { it.status == DlStatus.RUNNING || it.status == DlStatus.WAITING }
        val paused = items.count { it.status == DlStatus.PAUSED }
        val finished = items.count { it.status == DlStatus.COMPLETED }
        statActive.text = running.toString()
        statPaused.text = paused.toString()
        statDone.text = finished.toString()
        dlList.removeAllViews()
        if (items.isEmpty()) {
            dlSummary.visibility = View.GONE
            if (::dlActions.isInitialized) dlActions.visibility = View.GONE
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                setPadding(0, dp(18), 0, dp(12))
                val icon = ImageView(this@MainActivity).apply {
                    setImageDrawable(DockIcon("download", Dock.inkFaint))
                    background = CinemaUi.shape(radius = 24f, c = this@MainActivity)
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                }
                addView(icon, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(CinemaUi.display(this@MainActivity, "No in-app downloads yet", 15f).apply { setPadding(0, dp(8), 0, dp(2)) })
                addView(text("Saved TeraBox and browser streams appear here.", 11.5f, muted))
            }
            dlList.addView(empty)
        } else {
            dlSummary.visibility = View.VISIBLE
            if (::dlActions.isInitialized) dlActions.visibility = View.VISIBLE
            dlSummary.text = "Total speed ${DownloadItem.human(items.sumOf { it.speed })}/s • resumable transfers."
            items.take(12).forEach { item ->
                val row = card(dlList).apply { setPadding(dp(12), dp(10), dp(12), dp(10)) }
                row.addView(text(item.name, 15f))
                val statusLine = buildString {
                    append(when (item.status) {
                        DlStatus.RUNNING -> item.progressText()
                        DlStatus.WAITING -> "Queued — ${item.progressText()}"
                        DlStatus.PAUSED -> "Paused — ${item.progressText()}"
                        DlStatus.COMPLETED -> "Saved to your folder"
                        DlStatus.EXPORT_FAILED -> "Downloaded — choose a folder to finish"
                        DlStatus.FAILED -> "Stopped — ${item.progressText()}"
                        DlStatus.CANCELLED -> "Cancelled"
                    })
                    if (item.speed > 0) append("  •  ${item.speedText()}")
                    append("  •  ${item.connectionsText()}")
                }
                row.addView(text(statusLine, 11f, muted))
                if (item.status == DlStatus.RUNNING || item.status == DlStatus.WAITING || item.status == DlStatus.PAUSED)
                    row.addView(text(item.note.ifBlank { "" }, 10f, muted))
                if (item.error.isNotBlank()) row.addView(text(item.error, 10f, red))
                if (item.status != DlStatus.COMPLETED && item.status != DlStatus.CANCELLED) {
                    val progressBar = CinemaUi.progress(this).apply {
                        max = 100; progress = item.percent()
                    }
                    row.addView(progressBar, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(4); bottomMargin = dp(4) })
                }
                val actions = LinearLayout(this)
                when (item.status) {
                    DlStatus.RUNNING, DlStatus.WAITING -> actions.addView(CinemaUi.button(this, "Pause", true) { DownloadCenter.pause(this, item.id); renderDownloads() }, LinearLayout.LayoutParams(0, -2, 1f))
                    DlStatus.PAUSED, DlStatus.FAILED -> actions.addView(button("Resume") { DownloadCenter.resume(this, item.id); renderDownloads() }, LinearLayout.LayoutParams(0, -2, 1f))
                    DlStatus.EXPORT_FAILED -> actions.addView(button("Choose folder") { pendingDlExport = item; chooseDlFolder.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"; putExtra(Intent.EXTRA_TITLE, item.name)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    }) }, LinearLayout.LayoutParams(0, -2, 1f))
                    DlStatus.COMPLETED -> {
                        actions.addView(button("Play") {
                            runCatching {
                                org.streamdock.app.player.PlayerActivity.start(
                                    this,
                                    listOf(org.streamdock.app.player.Playable(item.name, "Saved download", item.destUri))
                                )
                            }
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
                        actions.addView(button("Open file") {
                            val uri = item.destUri.let(Uri::parse)
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri) ?: item.mime.ifBlank { "application/octet-stream" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                                .onFailure { runCatching { startActivity(Intent(Intent.ACTION_OPEN_DOCUMENT).setDataAndType(uri, "*/*")) } }
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
                    }
                    else -> {}
                }
                if (item.status == DlStatus.FAILED) actions.addView(CinemaUi.button(this, "Restart", true) { DownloadCenter.restart(this, item.id); renderDownloads() }, LinearLayout.LayoutParams(0, -2, 1f))
                actions.addView(CinemaUi.button(this, "Delete", true) {
                    androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Delete this download?")
                        .setMessage(if (item.status == DlStatus.COMPLETED) "The saved file and this list entry will be removed. Nothing else is affected." else "The partial data (${item.progressText()}) and this queue entry will be removed. Nothing else is affected.")
                        .setNegativeButton("Keep", null).setPositiveButton("Delete") { _, _ -> DownloadCenter.delete(this, item.id); renderDownloads() }.show()
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(actions)
                dlList.addView(row)
            }
        }
    }
    private fun showPlatformsDirectory() {
        val view = android.widget.ScrollView(this).apply {
            val content = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(12), dp(18), dp(14))
            }
            fun section(header: String, items: List<Pair<String, String>>) {
                content.addView(CinemaUi.display(this@MainActivity, header, 15f, Dock.accent).apply {
                    setPadding(0, dp(10), 0, dp(4))
                })
                items.forEach { (name, formats) ->
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(0, dp(3), 0, dp(3))
                    }
                    row.addView(CinemaUi.text(this@MainActivity, "• $name", 12.5f, Dock.ink).apply {
                        typeface = Dock.bold(this@MainActivity)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    row.addView(CinemaUi.text(this@MainActivity, formats, 11f, CinemaUi.muted))
                    content.addView(row)
                }
            }

            section("Video & Social Platforms", listOf(
                "YouTube" to "4K, 1080p, 720p, MP3, M4A",
                "Facebook (Watch & Reels)" to "HD, SD Video, MP3 Audio",
                "Instagram (Reels & Stories)" to "Full HD Video, Audio",
                "TikTok" to "Watermark-free Video, MP3",
                "Twitter / X" to "Video clips, GIF threads",
                "Reddit" to "Video + Audio merged",
                "Pinterest" to "Video pins & Idea pins",
                "Threads" to "Video & media posts",
                "Bilibili & Rumble" to "High quality Video, Audio"
            ))

            section("Cloud & File Storage", listOf(
                "TeraBox (1024terabox/app)" to "Full original files, resumable",
                "Google Drive" to "Direct shareable links",
                "MediaFire" to "Direct download files"
            ))

            section("Music & Podcasts", listOf(
                "SoundCloud" to "Original quality tracks & sets",
                "Bandcamp" to "High bitrate streaming audio",
                "Mixcloud & Audiomack" to "DJ sets & full albums"
            ))

            section("Streaming & Live", listOf(
                "Vimeo & Dailymotion" to "1080p, 720p, 480p",
                "Twitch" to "Clips and VOD streams"
            ))

            section("Universal In-App Browser Sniffer", listOf(
                "1000+ Web Platforms" to "Any HTML5, HLS (.m3u8), MP4 page"
            ))

            addView(content)
        }

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Supported Platforms (1000+ Sites)")
            .setView(view)
            .setPositiveButton("Open Browser") { _, _ -> browse() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun migrateRetiredTeraBox() {
        val prefs=getSharedPreferences("migrations",MODE_PRIVATE)
        if(prefs.getBoolean("browser-only-120",false)) return
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                WorkManager.getInstance(this@MainActivity).cancelAllWorkByTag("terabox").result.get()
                java.io.File(noBackupFilesDir,"terabox").deleteRecursively()
                val store=java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                if(store.containsAlias("streamdock.terabox.v1")) store.deleteEntry("streamdock.terabox.v1")
                deleteSharedPreferences("terabox.TeraBoxActivity")
                prefs.edit().putBoolean("browser-only-120",true).apply()
            }.onFailure { Diagnostics.stage("Retired TeraBox data cleanup deferred; will retry on next launch") }
        }
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent);setIntent(intent)
        if (playCaptured(intent)) { intent.removeExtra("browserPlayUrl");intent.removeExtra("browserMediaUrl");intent.removeExtra(Intent.EXTRA_TEXT);return }
        val incoming = intent.getStringExtra("browserMediaUrl") ?: intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        if (incoming.isNotBlank()) {
            url.setText(incoming)
            if (TeraPolicy.isShare(incoming)) { selectTab(1); tera.setLink(incoming); tera.analyze() }
            else { media=null;details.visibility=View.GONE;status.text="Link ready. Choose Analyze to find supported streams." }
        }
        selectTab(intent.getIntExtra("tab",0));intent.removeExtra("browserMediaUrl");intent.removeExtra(Intent.EXTRA_TEXT)
    }
    /** Plays media captured by the built-in browser: same User-Agent/Referer the page used, no cookies attached. */
    private fun playCaptured(intent: Intent): Boolean {
        val raw = intent.getStringExtra("browserPlayUrl") ?: return false
        val playUrl = runCatching { InputPolicy.validate(raw) }.getOrElse { status.text="The captured address is not a valid HTTPS media link."; return true }
        val agent = intent.getStringExtra("browserPlayAgent").orEmpty()
        val headers = buildMap {
            put("User-Agent", agent.ifBlank { "Mozilla/5.0 (Linux; Android 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36" })
            intent.getStringExtra("browserPlayReferer")?.takeIf { it.startsWith("https://") }?.let { put("Referer", it) }
        }
        val name = intent.getStringExtra("browserPlayName").orEmpty().ifBlank { playUrl.substringAfterLast('/').substringBefore('?') }
        val item = org.streamdock.app.player.Playable(name, "Captured by the built-in browser", playUrl, null, headers, headers, false)
        org.streamdock.app.player.PlayerActivity.start(this, listOf(item))
        status.text = "Playing in the player screen — audio-only and background listening are available there."
        return true
    }
    private fun showDiagnostics() {
        val report = Diagnostics.report()
        val text = TextView(this).apply {
            this.text = report; textSize = 12f; setPadding(dp(16), dp(12), dp(16), dp(12))
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply { addView(text) }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Diagnostic report — review before sharing")
            .setView(scroll)
            .setPositiveButton("Copy report") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("StreamDock diagnostic report", report))
                Toast.makeText(this, "Report copied. Review it before sharing.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Close", null).show()
    }
    private fun analysisFailure(error: Throwable) {
        Diagnostics.error("Analysis failed", error)
        status.text = "Analysis failed: ${error.javaClass.simpleName}\n${DiagnosticText.redact(error.message.orEmpty()).take(500)}\nOpen Tools to copy a diagnostic report."
    }
    private fun extract(directYtDlp: Boolean = false) {
        if (updating || !analyze.isEnabled) return
        val source = try { InputPolicy.validate(url.text.toString()) } catch (e: Exception) { status.text = e.message; return }
        if (TeraPolicy.isShare(source)) { selectTab(1); tera.setLink(source); tera.analyze(); intent.removeExtra(Intent.EXTRA_TEXT); return }
        if (BrowserPolicy.browserOnly(source)) {
            media = null; details.visibility = View.GONE
            browse(source); intent.removeExtra(Intent.EXTRA_TEXT)
            return
        }
        analyze.isEnabled = false; directAnalyze.isEnabled = false
        status.text = if (directYtDlp) "Finding streams with yt-dlp…" else "Finding streams with NewPipe → yt-dlp…"
        lifecycleScope.launch {
            try {
                media = null; details.visibility = View.GONE; releasePlayer()
                val info = withContext(Dispatchers.IO) {
                    ExtractorRepository(application as DockApp).extract(source, directYtDlp)
                }
                media = info; title.text = info.title
                meta.text = "${info.author}  ·  ${info.duration / 60}:${(info.duration % 60).toString().padStart(2, '0')}  ·  ${info.engine}"
                streams.adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, info.previews.map { it.label })
                details.visibility = View.VISIBLE
                status.text = info.notice ?: "✓ Metadata and streams found with ${info.engine}."
                if (info.previews.isEmpty()) status.append(" Preview unavailable; you can try downloading.")
            } catch (e: CancellationException) { throw e
            } catch (e: LinkageError) { analysisFailure(e)
            } catch (e: Exception) { analysisFailure(e)
            } finally { analyze.isEnabled = true; directAnalyze.isEnabled = true }
        }
    }
    /** Opens the unified player: video and audio-only share one screen, one control set. */
    private fun preview(audioOnly: Boolean = false) {
        val info = media ?: return
        if (info.previews.isEmpty()) { status.text = "No previewable stream in these results."; return }
        val selectedIndex = streams.selectedItemPosition.coerceIn(0, info.previews.size - 1)
        val ordered = listOf(info.previews[selectedIndex]) + info.previews.filterIndexed { i, _ -> i != selectedIndex }
        val items = ordered.map { s ->
            org.streamdock.app.player.Playable(
                title = info.title,
                subtitle = "${info.author} · ${s.label}",
                videoUrl = s.url,
                audioUrl = s.audioUrl,
                headers = s.headers,
                audioHeaders = s.audioHeaders,
                preferAudio = audioOnly
            )
        }
        org.streamdock.app.player.PlayerActivity.start(this, items, 0, 0L, audioOnly)
    }
    private fun chooseDestination(local: Boolean) {
        if (updating) { Toast.makeText(this,"Wait for the engine update to finish.",Toast.LENGTH_SHORT).show(); return }
        val kind = OutputKind.entries[kinds.selectedItemPosition]
        if (local && localUri == null) { localLabel.text = "Choose a local video first."; return }
        if (local && kind !in listOf(OutputKind.MP3, OutputKind.M4A)) { localLabel.text = "Select Audio · MP3 or Audio · M4A first."; return }
        if (!local && media == null) { status.text = "Analyze a media link first."; return }
        val heights = listOf(0, 1080, 720, 480)
        lifecycleScope.launch {
            val running = withContext(Dispatchers.IO) { WorkManager.getInstance(this@MainActivity).getWorkInfosByTag("streamdock-transfer").get().count { !it.state.isFinished } }
            if (running >= 3) { transferStatus.text = "Three extractor transfers are already running. This one is queued and starts automatically." }
            pending = Data.Builder().putString("url", media?.source ?: "")
                .putString("kind", kind.name).putInt("height", heights[qualities.selectedItemPosition])
                .apply { if (local) putString("local", localUri.toString()) }.build()
            val name = (if (local) "Converted audio" else media!!.title).replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(90)
            val mime = when (kind) { OutputKind.MP4 -> "video/mp4"; OutputKind.WEBM -> "video/webm"; OutputKind.MP3 -> "audio/mpeg"; OutputKind.M4A -> "audio/mp4" }
            saveFile.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = mime
                putExtra(Intent.EXTRA_TITLE, "$name.${kind.extension}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            })
        }
    }
    private fun observe(id: UUID) {
        workId = id
        if (::queueCard.isInitialized) queueCard.visibility = View.VISIBLE
        if (::cancelSavedBtn.isInitialized) cancelSavedBtn.visibility = View.VISIBLE
        if (::playSavedBtn.isInitialized) playSavedBtn.visibility = View.GONE
        if (::openSavedBtn.isInitialized) openSavedBtn.visibility = View.GONE
        WorkManager.getInstance(this).getWorkInfoByIdLiveData(id).observe(this) { info ->
            if (info == null || workId != id) return@observe
            val percent = info.progress.getInt("percent", 0)
            progress.isIndeterminate = info.state == WorkInfo.State.RUNNING && percent == 0
            progress.progress = if (info.state == WorkInfo.State.SUCCEEDED) 100 else percent
            if (::queueBadge.isInitialized) queueBadge.text = if (info.state == WorkInfo.State.RUNNING) "$percent%" else ""
            when (info.state) {
                WorkInfo.State.SUCCEEDED -> {
                    exported = info.outputData.getString("destination")?.let(Uri::parse)
                    val container = info.outputData.getString("container").orEmpty()
                    val notice = info.outputData.getString("notice").orEmpty()
                    transferStatus.text = buildString {
                        append("✓ Saved successfully")
                        if (container.isNotBlank()) append(" • $container")
                        if (notice.isNotBlank()) append(" • ").append(notice)
                    }
                    if (::queueBadge.isInitialized) queueBadge.text = "100%"
                    if (::playSavedBtn.isInitialized) playSavedBtn.visibility = View.VISIBLE
                    if (::openSavedBtn.isInitialized) openSavedBtn.visibility = View.VISIBLE
                    if (::cancelSavedBtn.isInitialized) cancelSavedBtn.visibility = View.GONE
                }
                WorkInfo.State.FAILED -> {
                    transferStatus.text = "Failed: ${info.outputData.getString("error")}"
                    if (::queueBadge.isInitialized) queueBadge.text = "Failed"
                    if (::cancelSavedBtn.isInitialized) cancelSavedBtn.visibility = View.GONE
                }
                WorkInfo.State.CANCELLED -> {
                    transferStatus.text = "Cancelled"
                    if (::queueBadge.isInitialized) queueBadge.text = "Cancelled"
                    if (::cancelSavedBtn.isInitialized) cancelSavedBtn.visibility = View.GONE
                }
                WorkInfo.State.RUNNING -> {
                    transferStatus.text = "${info.progress.getString("stage") ?: "Preparing…"} $percent%"
                    if (::cancelSavedBtn.isInitialized) cancelSavedBtn.visibility = View.VISIBLE
                }
                else -> {
                    transferStatus.text = "Queued…"
                    if (::cancelSavedBtn.isInitialized) cancelSavedBtn.visibility = View.VISIBLE
                }
            }
        }
    }
    private fun updateEngine() {
        if (updating || !analyze.isEnabled) return
        lifecycleScope.launch {
            val active = withContext(Dispatchers.IO) { WorkManager.getInstance(this@MainActivity).getWorkInfosByTag("streamdock-transfer").get().any { !it.state.isFinished } }
            if (active) { engineStatus.text = "Wait for the running transfers to finish before updating yt-dlp."; return@launch }
            updating = true; analyze.isEnabled = false; directAnalyze.isEnabled = false; engineStatus.text = "Updating yt-dlp engine…"
            try {
                val result = withContext(Dispatchers.IO) {
                    (application as DockApp).initNative()
                    val update = YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
                    val request = com.yausername.youtubedl_android.YoutubeDLRequest(emptyList<String>())
                    request.addOption("--version")
                    val actualVersion = YoutubeDL.getInstance().execute(request).out.trim()
                    Diagnostics.stage("yt-dlp update: $update; executable version: $actualVersion")
                    "$update · installed yt-dlp: $actualVersion"
                }
                engineStatus.text = "Engine update: $result"
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { Diagnostics.error("Engine update failed", e); engineStatus.text = "Update failed: ${DiagnosticText.redact(e.message.orEmpty()).take(500)}"
            } finally { updating = false; analyze.isEnabled = true; directAnalyze.isEnabled = true }
        }
    }
    private fun releasePlayer() { /* the unified player lives in PlaybackService; nothing to release here */ }
    override fun onStop() { if (::tera.isInitialized) tera.release(); super.onStop() }
    override fun onSaveInstanceState(outState: Bundle) {
        val raw = url.text.toString()
        val safeUrl = if (BrowserPolicy.browserOnly(raw)) "" else raw
        outState.putInt("tab",selectedTab)
        outState.putString("url", safeUrl); outState.putString("local", localUri?.toString())
        pending?.let { data -> outState.putBundle("pending", Bundle().apply {
            putString("url", data.getString("url")); putString("kind", data.getString("kind"))
            putString("local", data.getString("local")); putInt("height", data.getInt("height", 0))
        }) }
        super.onSaveInstanceState(outState)
    }
}
