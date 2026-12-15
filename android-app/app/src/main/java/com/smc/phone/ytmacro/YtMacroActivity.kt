package com.smc.phone.ytmacro

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.abs

class YtMacroActivity : AppCompatActivity() {

    companion object {
        private const val YOUTUBE_HOME_URL = "https://m.youtube.com"
        private const val PREFS_NAME = "ytmacro_prefs"
        private const val KEY_NAMED_LINKS_JSON = "named_links_json"
        private const val KEY_LEGACY_VIDEO_LINKS = "video_links"
    }

    private data class NamedLink(
        var title: String,
        var url: String
    )

    private lateinit var status: TextView
    private lateinit var repeatInput: EditText
    private lateinit var nameInput: EditText
    private lateinit var linkNameInput: EditText
    private lateinit var linkUrlInput: EditText
    private lateinit var linksCountLabel: TextView
    private lateinit var linksListContainer: LinearLayout
    private lateinit var spinner: Spinner

    private lateinit var rootFrame: FrameLayout
    private lateinit var controlsScroll: ScrollView
    private lateinit var youtubeContainer: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var youtubeWebView: WebView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var adBlockBtn: Button
    private lateinit var adBlockBarBtn: Button
    private lateinit var landscapeBarBtn: Button
    private lateinit var stopAutoBarBtn: Button
    private lateinit var queueBadge: TextView
    private var inAppShotBtn: TextView? = null

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingLegacySave: Bitmap? = null
    private var pendingLegacyTitle: String? = null
    private var pendingLegacyCallback: ((Boolean) -> Unit)? = null
    private var pendingAutoStartAfterPermission = false
    private var isActivityResumed = false

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val bmp = pendingLegacySave
        val legacyTitle = pendingLegacyTitle
        val cb = pendingLegacyCallback
        val startAutoPending = pendingAutoStartAfterPermission
        pendingLegacySave = null
        pendingLegacyTitle = null
        pendingLegacyCallback = null
        pendingAutoStartAfterPermission = false
        if (bmp != null) {
            if (granted) {
                if (cb != null) {
                    ioExecutor.execute {
                        val saved = ScreenshotSaver.saveAndVerify(this, bmp, legacyTitle, requireLandscape = false)
                        bmp.recycle()
                        mainHandler.post {
                            if (saved != null) {
                                Toast.makeText(
                                    this,
                                    "تم التحقق وحفظ الصورة في المعرض: ${saved.name} (${saved.width}×${saved.height}) ✅",
                                    Toast.LENGTH_LONG
                                ).show()
                                cb(true)
                            } else {
                                Toast.makeText(this, "فشل التحقق من حفظ الصورة", Toast.LENGTH_SHORT).show()
                                cb(false)
                            }
                        }
                    }
                } else {
                    saveBitmapToGallery(bmp)
                }
            } else {
                bmp.recycle()
                Toast.makeText(this, "يلزم منح إذن التخزين لحفظ الصورة", Toast.LENGTH_LONG).show()
                cb?.invoke(false)
            }
        } else if (startAutoPending) {
            if (granted) {
                startAutoMode()
            } else {
                Toast.makeText(this, "يلزم منح إذن التخزين لحفظ لقطات الوضع التلقائي", Toast.LENGTH_LONG).show()
            }
        }
    }

    private var youtubeLoaded = false
    private var adBlockEnabled = true
    private var isManualLandscape = false
    private var isAutoLandscape = false
    private val savedLinks = mutableListOf<NamedLink>()
    private var linkQueue: List<NamedLink> = emptyList()
    private var linkQueueIndex = 0
    private var autoModeRunning = false
    private var autoQueue: List<NamedLink> = emptyList()
    private var autoIndex = 0
    private var autoRunId = 0
    private var autoWatchdog: Runnable? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun button(text: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(10)
        b.layoutParams = lp
        return b
    }

    private fun setNavButtonColor(b: Button, color: Int) {
        b.background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(6).toFloat()
        }
    }

    private fun navButton(text: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.textSize = 11.5f
        b.isAllCaps = false
        b.isSingleLine = true
        b.maxLines = 1
        b.minWidth = 0
        b.minimumWidth = 0
        b.minHeight = 0
        b.minimumHeight = 0
        b.setTextColor(Color.WHITE)
        setNavButtonColor(b, Color.parseColor("#27272A"))
        b.setPadding(dp(10), dp(6), dp(10), dp(6))
        b.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = dp(6)
        b.layoutParams = lp
        return b
    }

    private fun label(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.setPadding(0, dp(16), 0, 0)
        return t
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootFrame = FrameLayout(this)
        rootFrame.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        // 1) لوحة التحكم الرئيسية
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setPadding(dp(20), dp(20), dp(20), dp(20))

        val title = TextView(this)
        title.text = "YT Macro"
        title.textSize = 26f
        root.addView(title)

        status = TextView(this)
        status.textSize = 15f
        status.setPadding(0, dp(10), 0, dp(10))
        root.addView(status)

        adBlockEnabled = getSharedPreferences("ytmacro_prefs", MODE_PRIVATE)
            .getBoolean("ad_block_enabled", true)

        root.addView(button("← العودة إلى SMC Phone") { finish() })
        root.addView(button("فتح يوتيوب داخل التطبيق (وتسجيل الدخول بحساب جوجل)") { openYoutube() })
        adBlockBtn = button("") { toggleAdBlock() }
        root.addView(adBlockBtn)
        root.addView(button("1) تفعيل خدمة إمكانية الوصول") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(button("إظهار / إخفاء زر لقطة الشاشة العائم 📷") {
            toggleFloatingShot()
        })

        root.addView(label("إضافة وتسمية رابط يوتيوب:"))
        linkNameInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            hint = "اسم الرابط (مثال: مقطع 1)"
        }
        root.addView(linkNameInput)

        linkUrlInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            hint = "https://www.youtube.com/watch?v=..."
        }
        root.addView(linkUrlInput)

        val linkActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(8)
            layoutParams = lp
        }

        val addLinkBtn = Button(this).apply {
            text = "➕ إضافة وحفظ"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D4ED8"))
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { addAndSaveCurrentLink() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply {
                marginEnd = dp(6)
            }
        }
        val bulkPasteBtn = Button(this).apply {
            text = "📋 لصق متعدد"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#374151"))
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { showBulkPasteDialog() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val saveAllLinksBtn = Button(this).apply {
            text = "💾 حفظ"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#166534"))
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener {
                persistSavedLinks()
                Toast.makeText(
                    this@YtMacroActivity,
                    "تم حفظ ${savedLinks.size} رابط بنجاح ✅",
                    Toast.LENGTH_SHORT
                ).show()
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f)
        }
        linkActionsRow.addView(addLinkBtn)
        linkActionsRow.addView(bulkPasteBtn)
        linkActionsRow.addView(saveAllLinksBtn)
        root.addView(linkActionsRow)

        linksCountLabel = label("الروابط المحفوظة (0):")
        root.addView(linksCountLabel)

        linksListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(8)
            layoutParams = lp
        }
        root.addView(linksListContainer)

        loadSavedLinks()
        refreshLinksList()

        val autoModeBtn = button("🤖 تشغيل الوضع التلقائي (أعلى دقة + عريض + لقطة لكل رابط)") {
            startAutoMode()
        }
        autoModeBtn.setBackgroundColor(Color.parseColor("#0F766E"))
        autoModeBtn.setTextColor(Color.WHITE)
        root.addView(autoModeBtn)

        root.addView(label("اسم التسجيل الجديد:"))
        nameInput = EditText(this)
        nameInput.inputType = InputType.TYPE_CLASS_TEXT
        nameInput.hint = "مثال: تسجيل 1"
        root.addView(nameInput)
        root.addView(button("2) بدء التسجيل") { startRecording() })

        root.addView(label("التسجيلات المحفوظة:"))
        spinner = Spinner(this)
        root.addView(spinner)

        root.addView(label("عدد مرات التكرار:"))
        repeatInput = EditText(this)
        repeatInput.inputType = InputType.TYPE_CLASS_NUMBER
        repeatInput.setText("1")
        root.addView(repeatInput)

        root.addView(button("3) تشغيل التسجيل المحدد") { play() })
        root.addView(button("حذف التسجيل المحدد") {
            val n = selectedName()
            if (n != null) {
                MacroStore.delete(this, n)
                refresh()
            }
        })

        val help = TextView(this)
        help.text = "\nالطريقة: فعّل الخدمة ← اكتب اسمًا وابدأ التسجيل ← سيفتح يوتيوب داخل التطبيق ← " +
            "نفّذ نقراتك ← اضغط الزر الأحمر «إيقاف وحفظ» ← اختر التسجيل وحدد التكرار واضغط تشغيل."
        root.addView(help)

        controlsScroll = ScrollView(this)
        controlsScroll.addView(root)
        rootFrame.addView(
            controlsScroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // 2) حاوية يوتيوب المدمجة داخل التطبيق
        youtubeContainer = LinearLayout(this)
        youtubeContainer.orientation = LinearLayout.VERTICAL
        youtubeContainer.layoutDirection = View.LAYOUT_DIRECTION_RTL
        youtubeContainer.visibility = View.GONE
        youtubeContainer.setBackgroundColor(Color.parseColor("#0F0F0F"))

        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.VERTICAL
        topBar.setBackgroundColor(Color.parseColor("#18181B"))

        val toolbarRow = LinearLayout(this)
        toolbarRow.orientation = LinearLayout.HORIZONTAL
        toolbarRow.gravity = Gravity.CENTER_VERTICAL
        toolbarRow.layoutDirection = View.LAYOUT_DIRECTION_RTL
        toolbarRow.setPadding(dp(8), dp(6), dp(8), dp(6))

        adBlockBarBtn = navButton("") { toggleAdBlock() }
        landscapeBarBtn = navButton("⛶ عريض") { toggleManualLandscape() }
        stopAutoBarBtn = navButton("⏹ إيقاف التلقائي") { stopAutoMode(completed = false) }
        setNavButtonColor(stopAutoBarBtn, Color.parseColor("#B91C1C"))
        stopAutoBarBtn.visibility = View.GONE

        toolbarRow.addView(stopAutoBarBtn)
        toolbarRow.addView(navButton("⚙ لوحة التحكم") { showControls() })
        toolbarRow.addView(landscapeBarBtn)
        toolbarRow.addView(adBlockBarBtn)
        toolbarRow.addView(navButton("◀ رجوع") {
            if (youtubeWebView.canGoBack()) youtubeWebView.goBack() else showControls()
        })
        toolbarRow.addView(navButton("⌂ الرئيسية") { youtubeWebView.loadUrl(YOUTUBE_HOME_URL) })
        toolbarRow.addView(navButton("↻ تحديث") { youtubeWebView.reload() })

        val toolbarScroll = HorizontalScrollView(this)
        toolbarScroll.isHorizontalScrollBarEnabled = false
        toolbarScroll.layoutDirection = View.LAYOUT_DIRECTION_RTL
        toolbarScroll.addView(
            toolbarRow,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        topBar.addView(
            toolbarScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        queueBadge = TextView(this)
        queueBadge.textSize = 12f
        queueBadge.maxLines = 1
        queueBadge.ellipsize = TextUtils.TruncateAt.END
        queueBadge.setTextColor(Color.parseColor("#93C5FD"))
        queueBadge.setBackgroundColor(Color.parseColor("#0F172A"))
        queueBadge.setPadding(dp(10), dp(4), dp(10), dp(4))
        queueBadge.visibility = View.GONE
        topBar.addView(
            queueBadge,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        updateAdBlockLabels()
        updateLandscapeButtonLabel()

        youtubeContainer.addView(
            topBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        youtubeWebView = WebView(this)
        youtubeWebView.setBackgroundColor(Color.parseColor("#0F0F0F"))
        setupYoutubeWebView(youtubeWebView)
        youtubeContainer.addView(
            youtubeWebView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        rootFrame.addView(
            youtubeContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // 3) حاوية وضع ملء الشاشة للفيديو
        fullscreenContainer = FrameLayout(this)
        fullscreenContainer.visibility = View.GONE
        fullscreenContainer.setBackgroundColor(Color.BLACK)
        rootFrame.addView(
            fullscreenContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(rootFrame)
        setupInAppFloatingShotButton()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isAutoLandscape) {
                    stopAutoMode(completed = false)
                    return
                }
                if (customView != null) {
                    exitFullscreen()
                    return
                }
                if (youtubeContainer.visibility == View.VISIBLE) {
                    if (youtubeWebView.canGoBack()) {
                        youtubeWebView.goBack()
                    } else {
                        showControls()
                    }
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupYoutubeWebView(wv: WebView) {
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        // إزالة علامة "; wv" لتوافق صفحة تسجيل دخول جوجل ويوتيوب داخل التطبيق
        s.userAgentString = s.userAgentString.replace("; wv", "")

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        wv.addJavascriptInterface(AutoBridge(), "AndroidAutoBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                if (adBlockEnabled && request != null) {
                    val url = request.url.toString().lowercase()
                    val host = request.url.host?.lowercase() ?: ""
                    if (YoutubeAdBlocker.isBlockedRequest(url, host)) {
                        return YoutubeAdBlocker.emptyResponse()
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val isYt = url?.contains("youtube.com") == true || url?.contains("youtu.be") == true
                if (adBlockEnabled && isYt) {
                    view?.evaluateJavascript(YoutubeAdBlocker.INJECTION_SCRIPT, null)
                }
                if (autoModeRunning && isYt) {
                    val runId = autoRunId
                    view?.postDelayed({
                        if (autoModeRunning && autoRunId == runId) {
                            view.evaluateJavascript(YoutubeAutoQuality.buildScript(runId), null)
                        }
                    }, 700L)
                } else if (isYt) {
                    view?.postDelayed({
                        if (!autoModeRunning) {
                            view.evaluateJavascript(YoutubeAutoQuality.LIVE_EDGE_SYNC_SCRIPT, null)
                        }
                    }, 900L)
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                val isYt = url?.contains("youtube.com") == true || url?.contains("youtu.be") == true
                if (adBlockEnabled && isYt) {
                    view?.evaluateJavascript(YoutubeAdBlocker.INJECTION_SCRIPT, null)
                }
                if (autoModeRunning && isYt) {
                    val runId = autoRunId
                    view?.postDelayed({
                        if (autoModeRunning && autoRunId == runId) {
                            view.evaluateJavascript(YoutubeAutoQuality.buildScript(runId), null)
                        }
                    }, 700L)
                } else if (isYt) {
                    view?.postDelayed({
                        if (!autoModeRunning) {
                            view.evaluateJavascript(YoutubeAutoQuality.LIVE_EDGE_SYNC_SCRIPT, null)
                        }
                    }, 900L)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                val scheme = request.url.scheme?.lowercase() ?: ""

                // إبقاء جميع روابط http/https داخل WebView التطبيق وعدم التحويل لتطبيق يوتيوب الخارجي
                if (scheme == "http" || scheme == "https") {
                    return false
                }

                // اعتراض روابط intent:// التي يحاول يوتيوب استخدامها لفتح التطبيق الخارجي
                if (scheme == "intent") {
                    val fallback = try {
                        Intent.parseUri(url, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url")
                    } catch (e: Exception) {
                        null
                    }
                    if (!fallback.isNullOrBlank() && (fallback.startsWith("http://") || fallback.startsWith("https://"))) {
                        view?.loadUrl(fallback)
                    } else if (url.contains("youtube.com") || url.contains("youtu.be")) {
                        view?.loadUrl(YOUTUBE_HOME_URL)
                    }
                    return true
                }

                // اعتراض روابط vnd.youtube:// أو youtube:// وإبقاؤها داخل التطبيق
                if (scheme == "vnd.youtube" || scheme == "youtube") {
                    val path = request.url.schemeSpecificPart?.trimStart('/') ?: ""
                    val target = if (path.isNotEmpty() && !path.contains("/")) {
                        "$YOUTUBE_HOME_URL/watch?v=$path"
                    } else {
                        YOUTUBE_HOME_URL
                    }
                    view?.loadUrl(target)
                    return true
                }

                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.BLACK)
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null || customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE
                supportActionBar?.hide()
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                setFullscreenImmersive(true)
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }
        }
    }

    private fun setFullscreenImmersive(enabled: Boolean) {
        val controller = WindowCompat.getInsetsController(window, rootFrame)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (enabled) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun toggleManualLandscape() {
        isManualLandscape = !isManualLandscape
        updateLandscapeButtonLabel()
        if (isManualLandscape) {
            supportActionBar?.hide()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            setFullscreenImmersive(true)
        } else {
            setFullscreenImmersive(false)
            supportActionBar?.show()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun updateLandscapeButtonLabel() {
        if (::landscapeBarBtn.isInitialized) {
            landscapeBarBtn.text = if (isManualLandscape) "⛶ عمودي" else "⛶ عريض"
            setNavButtonColor(
                landscapeBarBtn,
                Color.parseColor(if (isManualLandscape) "#1D4ED8" else "#27272A")
            )
        }
    }

    private fun toggleAdBlock() {
        adBlockEnabled = !adBlockEnabled
        getSharedPreferences("ytmacro_prefs", MODE_PRIVATE)
            .edit()
            .putBoolean("ad_block_enabled", adBlockEnabled)
            .apply()
        updateAdBlockLabels()
        if (youtubeLoaded) {
            youtubeWebView.reload()
        }
        Toast.makeText(
            this,
            if (adBlockEnabled) "تم تفعيل منع إعلانات يوتيوب 🛡️✅" else "تم إيقاف منع إعلانات يوتيوب",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun updateAdBlockLabels() {
        if (::adBlockBtn.isInitialized) {
            adBlockBtn.text = if (adBlockEnabled) {
                "🛡️ منع إعلانات يوتيوب: مفعّل ✅"
            } else {
                "🛡️ منع إعلانات يوتيوب: متوقف ❌"
            }
        }
        if (::adBlockBarBtn.isInitialized) {
            adBlockBarBtn.text = if (adBlockEnabled) "🛡️ بدون إعلانات" else "🛡️ الإعلانات"
            setNavButtonColor(
                adBlockBarBtn,
                Color.parseColor(if (adBlockEnabled) "#166534" else "#27272A")
            )
        }
    }

    private fun exitFullscreen() {
        customView?.let { fullscreenContainer.removeView(it) }
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        fullscreenContainer.visibility = View.GONE
        if (!isManualLandscape && !isAutoLandscape) {
            setFullscreenImmersive(false)
            supportActionBar?.show()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun enterAutoWidescreen() {
        isAutoLandscape = true
        supportActionBar?.hide()
        if (::topBar.isInitialized) {
            topBar.visibility = View.GONE
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        setFullscreenImmersive(true)
        if (::youtubeWebView.isInitialized) {
            youtubeWebView.evaluateJavascript(
                """
                (function() {
                    try {
                        window.scrollTo(0, 0);
                        var style = document.getElementById('__yt_auto_wide_style');
                        if (!style) {
                            style = document.createElement('style');
                            style.id = '__yt_auto_wide_style';
                            style.textContent =
                                'html, body { overflow: hidden !important; background: #000 !important; margin: 0 !important; padding: 0 !important; } ' +
                                '#movie_player, .html5-video-player, #player-container-id, ytm-player { ' +
                                'position: fixed !important; inset: 0 !important; top: 0 !important; left: 0 !important; ' +
                                'width: 100vw !important; height: 100vh !important; max-width: 100vw !important; max-height: 100vh !important; ' +
                                'z-index: 2147483646 !important; background: #000 !important; } ' +
                                'video.html5-main-video, #movie_player video, ytm-player video { ' +
                                'position: fixed !important; inset: 0 !important; width: 100vw !important; height: 100vh !important; ' +
                                'top: 0 !important; left: 0 !important; object-fit: contain !important; background: #000 !important; } ' +
                                '.ytp-chrome-top, .ytp-chrome-bottom, .ytp-gradient-top, .ytp-gradient-bottom, .ytp-watermark, .ytp-spinner, .ytp-bezel, .player-controls-content, .ytp-large-play-button { opacity: 0 !important; pointer-events: none !important; }';
                            document.head.appendChild(style);
                        }
                        var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                        var video = document.querySelector('video.html5-main-video') || document.querySelector('video');
                        if (video && video.paused) {
                            if (player && typeof player.playVideo === 'function') player.playVideo();
                            var pr = video.play();
                            if (pr && typeof pr.catch === 'function') pr.catch(function(){});
                        }
                    } catch (e) {}
                })();
                """.trimIndent(),
                null
            )
        }
    }

    private fun exitAutoWidescreen() {
        isAutoLandscape = false
        if (customView != null) {
            exitFullscreen()
        }
        if (::youtubeWebView.isInitialized) {
            youtubeWebView.evaluateJavascript(
                """
                (function() {
                    try {
                        var s = document.getElementById('__yt_auto_wide_style');
                        if (s && s.parentNode) s.parentNode.removeChild(s);
                        if (document.fullscreenElement && document.exitFullscreen) {
                            document.exitFullscreen().catch(function(){});
                        }
                    } catch (e) {}
                })();
                """.trimIndent(),
                null
            )
        }
        if (::topBar.isInitialized) {
            topBar.visibility = View.VISIBLE
        }
        if (!isManualLandscape) {
            setFullscreenImmersive(false)
            supportActionBar?.show()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun showControls() {
        if (autoModeRunning) {
            stopAutoMode(completed = false)
        }
        if (isAutoLandscape) {
            exitAutoWidescreen()
        }
        if (isManualLandscape) {
            isManualLandscape = false
            updateLandscapeButtonLabel()
            setFullscreenImmersive(false)
            supportActionBar?.show()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        youtubeContainer.visibility = View.GONE
        controlsScroll.visibility = View.VISIBLE
        refresh()
    }

    @SuppressLint("ClickableViewAccessibility")
    @Suppress("RtlHardcoded")
    private fun setupInAppFloatingShotButton() {
        val btn = TextView(this).apply {
            text = "📷"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#DD1565C0"))
                setStroke(dp(2), Color.WHITE)
            }
            elevation = dp(8).toFloat()
            visibility = View.GONE
        }

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.LEFT
        ).apply {
            leftMargin = dp(16)
            topMargin = dp(180)
        }

        var dx = 0f
        var dy = 0f
        var ox = 0
        var oy = 0
        var moved = false

        btn.setOnTouchListener { v, e ->
            val params = v.layoutParams as FrameLayout.LayoutParams
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX
                    dy = e.rawY
                    ox = params.leftMargin
                    oy = params.topMargin
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val mx = (e.rawX - dx).toInt()
                    val my = (e.rawY - dy).toInt()
                    if (abs(mx) > 10 || abs(my) > 10) moved = true
                    if (moved) {
                        val maxX = (rootFrame.width - v.width).coerceAtLeast(0)
                        val maxY = (rootFrame.height - v.height).coerceAtLeast(0)
                        params.leftMargin = (ox + mx).coerceIn(0, maxX)
                        params.topMargin = (oy + my).coerceIn(0, maxY)
                        v.layoutParams = params
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) captureInAppScreenshot()
                }
            }
            true
        }

        inAppShotBtn = btn
        rootFrame.addView(btn, lp)
    }

    private fun toggleFloatingShot() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        val service = MacroService.instance
        if (service != null) {
            wireServiceCallbacks(service)
            inAppShotBtn?.visibility = View.GONE
            service.toggleShot()
            return
        }
        val btn = inAppShotBtn ?: return
        val show = btn.visibility != View.VISIBLE
        btn.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            btn.bringToFront()
            Toast.makeText(this, "تم إظهار زر التقاط الشاشة العائم — اسحبه لأي مكان واضغط لالتقاط وحفظ الصورة", Toast.LENGTH_SHORT).show()
        }
    }

    private fun captureInAppScreenshot() {
        val btn = inAppShotBtn
        if (rootFrame.width <= 0 || rootFrame.height <= 0) {
            Toast.makeText(this, "تعذّر التقاط الشاشة الآن", Toast.LENGTH_SHORT).show()
            return
        }

        btn?.visibility = View.INVISIBLE
        mainHandler.postDelayed({
            captureWindowBitmap { bmp ->
                btn?.visibility = View.VISIBLE
                if (bmp != null) {
                    handleCapturedBitmap(bmp)
                } else {
                    Toast.makeText(this, "تعذّر التقاط الشاشة الآن", Toast.LENGTH_SHORT).show()
                }
            }
        }, 120)
    }

    private fun captureWindowBitmap(onResult: (Bitmap?) -> Unit) {
        val w = rootFrame.width
        val h = rootFrame.height
        if (w <= 0 || h <= 0) {
            onResult(null)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(window, bmp, PixelCopy.OnPixelCopyFinishedListener { result ->
                    if (result == PixelCopy.SUCCESS) {
                        onResult(bmp)
                    } else {
                        bmp.recycle()
                        onResult(captureCanvasBitmap())
                    }
                }, mainHandler)
            } catch (_: Exception) {
                bmp.recycle()
                onResult(captureCanvasBitmap())
            }
        } else {
            onResult(captureCanvasBitmap())
        }
    }

    private fun captureCanvasBitmap(): Bitmap? {
        val w = rootFrame.width
        val h = rootFrame.height
        if (w <= 0 || h <= 0) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        rootFrame.draw(canvas)
        return bmp
    }

    private fun activeLinkTitle(): String? {
        if (autoModeRunning && autoIndex in autoQueue.indices) {
            return autoQueue[autoIndex].title
        }
        if (linkQueueIndex in linkQueue.indices) {
            return linkQueue[linkQueueIndex].title
        }
        return null
    }

    private fun handleCapturedBitmap(bmp: Bitmap) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingLegacySave?.recycle()
            pendingLegacySave = bmp
            pendingLegacyTitle = activeLinkTitle()
            pendingLegacyCallback = null
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        saveBitmapToGallery(bmp)
    }

    private fun saveBitmapToGallery(bmp: Bitmap, onDone: (() -> Unit)? = null) {
        val currentTitle = activeLinkTitle()
        val requireLandscape = isAutoLandscape || isManualLandscape
        val check = ScreenshotSaver.verifyBitmapIntegrity(bmp, requireLandscape)
        if (!check.ok) {
            bmp.recycle()
            Toast.makeText(this, "تعذّر اعتماد اللقطة: ${check.reason} — لم يتم الانتقال للتالي", Toast.LENGTH_LONG).show()
            onDone?.invoke()
            return
        }
        ioExecutor.execute {
            val saved = ScreenshotSaver.saveAndVerify(this, bmp, currentTitle, requireLandscape)
            bmp.recycle()
            mainHandler.post {
                if (saved != null) {
                    val nextUrl = advanceLinkQueueAfterShot()
                    if (nextUrl != null) {
                        val nextTitle = linkQueue.getOrNull(linkQueueIndex)?.title ?: "رابط ${linkQueueIndex + 1}"
                        Toast.makeText(
                            this,
                            "تم التحقق وحفظ اللقطة (${saved.width}×${saved.height}) والانتقال إلى: $nextTitle (${linkQueueIndex + 1}/${linkQueue.size}) ✅",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            this,
                            "تم التقاط وحفظ الصورة والتحقق منها: ${saved.name} ✅",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } else {
                    Toast.makeText(this, "فشل التحقق من حفظ الصورة في المعرض — لم يتم الانتقال للتالي", Toast.LENGTH_LONG).show()
                }
                onDone?.invoke()
            }
        }
    }

    private fun loadSavedLinks() {
        savedLinks.clear()
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val rawJson = prefs.getString(KEY_NAMED_LINKS_JSON, null)
        if (!rawJson.isNullOrBlank()) {
            try {
                val arr = JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val rawUrl = obj.optString("url", "").trim()
                    if (rawUrl.isEmpty()) continue
                    val url = normalizeYoutubeUrl(rawUrl)
                    val title = obj.optString("title", "").trim().ifEmpty { "رابط ${savedLinks.size + 1}" }
                    savedLinks.add(NamedLink(title = title, url = url))
                }
            } catch (_: Exception) {
            }
        }

        if (savedLinks.isEmpty()) {
            val legacyRaw = prefs.getString(KEY_LEGACY_VIDEO_LINKS, "") ?: ""
            legacyRaw.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { line ->
                    savedLinks.add(
                        NamedLink(
                            title = "رابط ${savedLinks.size + 1}",
                            url = normalizeYoutubeUrl(line)
                        )
                    )
                }
            if (savedLinks.isNotEmpty()) {
                persistSavedLinks()
            }
        }
    }

    private fun persistSavedLinks() {
        val arr = JSONArray()
        savedLinks.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("title", item.title)
                    put("url", item.url)
                }
            )
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(KEY_NAMED_LINKS_JSON, arr.toString())
            .putString(KEY_LEGACY_VIDEO_LINKS, savedLinks.joinToString("\n") { it.url })
            .apply()
    }

    private fun addAndSaveCurrentLink() {
        val rawTitle = if (::linkNameInput.isInitialized) linkNameInput.text.toString().trim() else ""
        val rawUrl = if (::linkUrlInput.isInitialized) linkUrlInput.text.toString().trim() else ""
        if (rawUrl.isEmpty()) {
            Toast.makeText(this, "أدخل رابط يوتيوب أولاً", Toast.LENGTH_SHORT).show()
            return
        }

        val lines = rawUrl.lines().map { it.trim() }.filter { it.isNotEmpty() }
        lines.forEachIndexed { idx, line ->
            val title = when {
                rawTitle.isNotEmpty() && lines.size == 1 -> rawTitle
                rawTitle.isNotEmpty() -> "$rawTitle ${idx + 1}"
                else -> "رابط ${savedLinks.size + 1}"
            }
            savedLinks.add(NamedLink(title = title, url = normalizeYoutubeUrl(line)))
        }
        persistSavedLinks()
        if (::linkNameInput.isInitialized) linkNameInput.setText("")
        if (::linkUrlInput.isInitialized) linkUrlInput.setText("")
        refreshLinksList()
        Toast.makeText(this, "تمت إضافة وحفظ الرابط بنجاح ✅", Toast.LENGTH_SHORT).show()
    }

    private fun showBulkPasteDialog() {
        val multiEdit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            hint = "https://www.youtube.com/watch?v=...\nhttps://youtu.be/..."
        }
        AlertDialog.Builder(this)
            .setTitle("لصق عدة روابط")
            .setMessage("الصق كل رابط في سطر منفصل (يمكنك وضع: الاسم | الرابط أو الرابط فقط)")
            .setView(multiEdit)
            .setPositiveButton("إضافة وحفظ") { _, _ ->
                val lines = multiEdit.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.isEmpty()) return@setPositiveButton
                var added = 0
                lines.forEach { line ->
                    val sepIdx = line.indexOf('|')
                    val (title, urlPart) = if (sepIdx > 0) {
                        val t = line.substring(0, sepIdx).trim()
                        val u = line.substring(sepIdx + 1).trim()
                        t.ifEmpty { "رابط ${savedLinks.size + 1}" } to u
                    } else {
                        "رابط ${savedLinks.size + 1}" to line
                    }
                    if (urlPart.isNotEmpty()) {
                        savedLinks.add(NamedLink(title = title, url = normalizeYoutubeUrl(urlPart)))
                        added++
                    }
                }
                if (added > 0) {
                    persistSavedLinks()
                    refreshLinksList()
                    Toast.makeText(this, "تم حفظ $added رابط ✅", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showEditLinkDialog(index: Int) {
        val item = savedLinks.getOrNull(index) ?: return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(12), dp(18), dp(4))
        }
        val titleEdit = EditText(this).apply {
            isSingleLine = true
            hint = "اسم الرابط"
            setText(item.title)
        }
        val urlEdit = EditText(this).apply {
            isSingleLine = true
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            hint = "رابط يوتيوب"
            setText(item.url)
        }
        box.addView(titleEdit)
        box.addView(urlEdit)

        AlertDialog.Builder(this)
            .setTitle("تعديل الرابط")
            .setView(box)
            .setPositiveButton("حفظ التعديل") { _, _ ->
                val newUrlRaw = urlEdit.text.toString().trim()
                if (newUrlRaw.isEmpty()) {
                    Toast.makeText(this, "الرابط لا يمكن أن يكون فارغًا", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val newTitle = titleEdit.text.toString().trim().ifEmpty { "رابط ${index + 1}" }
                item.title = newTitle
                item.url = normalizeYoutubeUrl(newUrlRaw)
                persistSavedLinks()
                refreshLinksList()
                Toast.makeText(this, "تم حفظ التعديل ✅", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun refreshLinksList() {
        if (!::linksListContainer.isInitialized || !::linksCountLabel.isInitialized) return
        linksCountLabel.text = "الروابط المحفوظة (${savedLinks.size}):"
        linksListContainer.removeAllViews()

        if (savedLinks.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "لا توجد روابط محفوظة بعد — اكتب اسم الرابط والرابط بالأعلى ثم اضغط «إضافة وحفظ»."
                textSize = 12.5f
                setTextColor(Color.parseColor("#9CA3AF"))
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#18181B"))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), Color.parseColor("#27272A"))
                }
            }
            linksListContainer.addView(emptyTv)
            return
        }

        savedLinks.forEachIndexed { idx, item ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#18181B"))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.parseColor("#27272A"))
                }
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = dp(8)
                layoutParams = lp
            }

            val titleTv = TextView(this).apply {
                text = "${idx + 1}. ${item.title}"
                textSize = 14f
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val urlTv = TextView(this).apply {
                text = item.url
                textSize = 11.5f
                setTextColor(Color.parseColor("#93C5FD"))
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                textDirection = View.TEXT_DIRECTION_LTR
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, dp(8))
            }

            val rowBtns = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            val openBtn = Button(this).apply {
                text = "▶ فتح"
                textSize = 12f
                minHeight = 0
                minimumHeight = 0
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#0F766E"))
                    cornerRadius = dp(6).toFloat()
                }
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener {
                    linkQueue = savedLinks.map { NamedLink(it.title, it.url) }
                    linkQueueIndex = idx
                    openYoutube(item.url)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            }
            val editBtn = Button(this).apply {
                text = "✏️ تعديل"
                textSize = 12f
                minHeight = 0
                minimumHeight = 0
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#374151"))
                    cornerRadius = dp(6).toFloat()
                }
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener { showEditLinkDialog(idx) }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            }
            val deleteBtn = Button(this).apply {
                text = "🗑️ حذف"
                textSize = 12f
                minHeight = 0
                minimumHeight = 0
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#991B1B"))
                    cornerRadius = dp(6).toFloat()
                }
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener {
                    savedLinks.removeAt(idx)
                    persistSavedLinks()
                    refreshLinksList()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            rowBtns.addView(openBtn)
            rowBtns.addView(editBtn)
            rowBtns.addView(deleteBtn)

            card.addView(titleTv)
            card.addView(urlTv)
            card.addView(rowBtns)
            linksListContainer.addView(card)
        }
    }

    private fun parseAndSaveLinks(): List<NamedLink> {
        val pendingUrl = if (::linkUrlInput.isInitialized) linkUrlInput.text.toString().trim() else ""
        if (pendingUrl.isNotEmpty()) {
            addAndSaveCurrentLink()
        } else {
            persistSavedLinks()
        }
        return savedLinks.map { NamedLink(it.title, normalizeYoutubeUrl(it.url)) }
    }

    private fun normalizeYoutubeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (Regex("^[a-zA-Z0-9_-]{11}$").matches(trimmed)) {
            return "$YOUTUBE_HOME_URL/watch?v=$trimmed"
        }
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val normalized = withScheme
            .replace("https://www.youtube.com", YOUTUBE_HOME_URL)
            .replace("http://www.youtube.com", YOUTUBE_HOME_URL)
            .replace("http://m.youtube.com", YOUTUBE_HOME_URL)
        return if (normalized.contains("/live/")) {
            normalized.replace(Regex("([?&])(t|start)=[^&]*(&?)")) { mr ->
                if (mr.groupValues[1] == "?" && mr.groupValues[3] == "&") "?"
                else if (mr.groupValues[1] == "&" && mr.groupValues[3] == "&") "&"
                else ""
            }.trimEnd('?', '&')
        } else {
            normalized
        }
    }

    private fun updateQueueBadge() {
        if (!::queueBadge.isInitialized) return
        if (linkQueue.isNotEmpty() && linkQueueIndex in linkQueue.indices) {
            val item = linkQueue[linkQueueIndex]
            queueBadge.text = "${item.title} (${linkQueueIndex + 1}/${linkQueue.size})"
            queueBadge.visibility = View.VISIBLE
        } else {
            queueBadge.visibility = View.GONE
        }
    }

    private fun advanceLinkQueueAfterShot(): String? {
        if (linkQueue.isEmpty()) return null
        val next = linkQueueIndex + 1
        return if (next < linkQueue.size) {
            linkQueueIndex = next
            val nextItem = linkQueue[next]
            openYoutube(nextItem.url)
            nextItem.url
        } else {
            null
        }
    }

    private fun wireServiceCallbacks(s: MacroService) {
        s.getShotLabel = { activeLinkTitle() }
        s.onOpenUrl = { url ->
            mainHandler.post { openYoutube(url) }
        }
        s.onShotCaptured = {
            val nextUrl = advanceLinkQueueAfterShot()
            if (nextUrl != null) {
                val nextTitle = linkQueue.getOrNull(linkQueueIndex)?.title ?: "رابط ${linkQueueIndex + 1}"
                Toast.makeText(
                    this,
                    "الانتقال إلى: $nextTitle (${linkQueueIndex + 1}/${linkQueue.size}) ⏭️",
                    Toast.LENGTH_SHORT
                ).show()
            } else if (linkQueue.isNotEmpty()) {
                Toast.makeText(this, "تم التقاط آخر رابط في القائمة ✅", Toast.LENGTH_SHORT).show()
            }
            nextUrl
        }
        s.onPassThroughInApp = { stroke ->
            if (!isActivityResumed || isFinishing || isDestroyed) {
                false
            } else {
                dispatchTouchToActivityWindow(stroke)
                true
            }
        }
        s.onFallbackInAppShot = { onDone ->
            mainHandler.post {
                if (!isActivityResumed || isFinishing || isDestroyed) {
                    onDone(false)
                } else {
                    val shotLabel = activeLinkTitle()
                    captureWindowBitmap { bmp ->
                        if (bmp == null) {
                            onDone(false)
                        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                            ContextCompat.checkSelfPermission(
                                this,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            pendingLegacySave?.recycle()
                            pendingLegacySave = bmp
                            pendingLegacyTitle = shotLabel
                            pendingLegacyCallback = onDone
                            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        } else {
                            ioExecutor.execute {
                                val saved = ScreenshotSaver.saveAndVerify(this, bmp, shotLabel, requireLandscape = false)
                                bmp.recycle()
                                mainHandler.post {
                                    if (saved != null) {
                                        Toast.makeText(
                                            this,
                                            "تم التحقق وحفظ الصورة في المعرض: ${saved.name} ✅",
                                            Toast.LENGTH_LONG
                                        ).show()
                                        onDone(true)
                                    } else {
                                        Toast.makeText(this, "فشل التحقق من حفظ الصورة", Toast.LENGTH_SHORT).show()
                                        onDone(false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun dispatchTouchToActivityWindow(stroke: Stroke) {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(dm)
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        if (w <= 0f || h <= 0f) return

        val decor = window.decorView
        val loc = IntArray(2)
        decor.getLocationOnScreen(loc)

        val x1 = (stroke.x1 * w).coerceIn(1f, w - 1f) - loc[0]
        val y1 = (stroke.y1 * h).coerceIn(1f, h - 1f) - loc[1]
        val x2 = (stroke.x2 * w).coerceIn(1f, w - 1f) - loc[0]
        val y2 = (stroke.y2 * h).coerceIn(1f, h - 1f) - loc[1]

        val swipe = abs(x2 - x1) > 18f || abs(y2 - y1) > 18f
        val now = SystemClock.uptimeMillis()

        if (!swipe) {
            val downTime = now - 30L
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x1, y1, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            val up = MotionEvent.obtain(downTime, now, MotionEvent.ACTION_UP, x1, y1, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            decor.dispatchTouchEvent(down)
            decor.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
        } else {
            val totalDur = stroke.dur.coerceIn(80L, 450L)
            val downTime = now - totalDur
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x1, y1, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            decor.dispatchTouchEvent(down)
            down.recycle()

            val steps = 6
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                val mx = x1 + (x2 - x1) * t
                val my = y1 + (y2 - y1) * t
                val mt = downTime + (totalDur * i) / (steps + 1)
                val move = MotionEvent.obtain(downTime, mt, MotionEvent.ACTION_MOVE, mx, my, 0).apply {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                }
                decor.dispatchTouchEvent(move)
                move.recycle()
            }

            val up = MotionEvent.obtain(downTime, now, MotionEvent.ACTION_UP, x2, y2, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            decor.dispatchTouchEvent(up)
            up.recycle()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val btn = inAppShotBtn ?: return
        rootFrame.post {
            val params = btn.layoutParams as? FrameLayout.LayoutParams ?: return@post
            val maxX = (rootFrame.width - btn.width).coerceAtLeast(0)
            val maxY = (rootFrame.height - btn.height).coerceAtLeast(0)
            params.leftMargin = params.leftMargin.coerceIn(0, maxX)
            params.topMargin = params.topMargin.coerceIn(0, maxY)
            btn.layoutParams = params
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        youtubeWebView.onResume()
        val s = MacroService.instance
        if (s != null) {
            wireServiceCallbacks(s)
            inAppShotBtn?.visibility = View.GONE
        }
        refresh()
    }

    override fun onPause() {
        isActivityResumed = false
        youtubeWebView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (autoModeRunning) {
            stopAutoMode(completed = false)
        }
        autoWatchdog?.let { mainHandler.removeCallbacks(it) }
        autoWatchdog = null
        pendingLegacySave?.recycle()
        pendingLegacySave = null
        pendingLegacyCallback = null
        youtubeWebView.destroy()
        super.onDestroy()
    }

    // ---------------- الوضع التلقائي (أعلى دقة + تأكيد + لقطة + التالي) ----------------

    private inner class AutoBridge {
        @JavascriptInterface
        fun onAutoProgress(runId: Int, stage: String, label: String) {
            mainHandler.post {
                if (!autoModeRunning || runId != autoRunId) return@post
                val itemTitle = autoQueue.getOrNull(autoIndex)?.title ?: "رابط ${autoIndex + 1}"
                queueBadge.text = "تلقائي ${autoIndex + 1}/${autoQueue.size} ($itemTitle) • $label"
                queueBadge.visibility = View.VISIBLE
            }
        }

        @JavascriptInterface
        fun onQualityVerified(runId: Int, ok: Boolean, label: String, width: Int, height: Int) {
            mainHandler.post {
                if (!autoModeRunning || runId != autoRunId) return@post
                autoWatchdog?.let { mainHandler.removeCallbacks(it) }
                autoWatchdog = null
                val itemTitle = autoQueue.getOrNull(autoIndex)?.title ?: "رابط ${autoIndex + 1}"
                val statusText = if (ok) "تم التأكد $label ✅" else label
                queueBadge.text = "تلقائي ${autoIndex + 1}/${autoQueue.size} ($itemTitle) • $statusText"
                queueBadge.visibility = View.VISIBLE
                captureAutoModeAndAdvance(ok, label)
            }
        }
    }

    private fun startAutoMode() {
        if (autoModeRunning) {
            Toast.makeText(this, "الوضع التلقائي يعمل بالفعل", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingAutoStartAfterPermission = true
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val links = parseAndSaveLinks()
        if (links.isEmpty()) {
            Toast.makeText(this, "أضف رابط فيديو يوتيوب واحدًا على الأقل أولاً", Toast.LENGTH_LONG).show()
            return
        }
        autoQueue = links
        autoIndex = 0
        autoModeRunning = true
        linkQueue = links
        linkQueueIndex = 0
        stopAutoBarBtn.visibility = View.VISIBLE
        Toast.makeText(
            this,
            "بدأ الوضع التلقائي لـ ${links.size} رابط — رفع الدقة ثم الوضع العريض ثم التصوير 🤖",
            Toast.LENGTH_LONG
        ).show()
        runAutoStep()
    }

    private fun runAutoStep() {
        if (!autoModeRunning) return
        if (autoIndex >= autoQueue.size) {
            stopAutoMode(completed = true)
            return
        }
        if (isAutoLandscape) {
            exitAutoWidescreen()
        }
        autoRunId++
        val currentRunId = autoRunId
        val item = autoQueue[autoIndex]
        linkQueueIndex = autoIndex

        queueBadge.text = "تلقائي ${autoIndex + 1}/${autoQueue.size} (${item.title}) • جاري فتح الرابط..."
        queueBadge.visibility = View.VISIBLE

        autoWatchdog?.let { mainHandler.removeCallbacks(it) }
        val watchdog = Runnable {
            if (autoModeRunning && autoRunId == currentRunId) {
                captureAutoModeAndAdvance(false, "أفضل دقة متاحة")
            }
        }
        autoWatchdog = watchdog
        mainHandler.postDelayed(watchdog, 40000L)

        openYoutube(item.url)
    }

    private fun captureAutoModeAndAdvance(verifiedOk: Boolean, qualityLabel: String) {
        if (!autoModeRunning) return
        autoRunId++
        val stepRunId = autoRunId

        // 1) بعد التأكد الفعلي من ارتفاع الدقة وتحديث الفيديو: تكبير الشاشة أولاً إلى الوضع العريض
        val itemTitle = autoQueue.getOrNull(autoIndex)?.title ?: "رابط ${autoIndex + 1}"
        queueBadge.text = "تلقائي ${autoIndex + 1}/${autoQueue.size} ($itemTitle) • تكبير الشاشة للوضع العريض..."
        queueBadge.visibility = View.VISIBLE
        enterAutoWidescreen()

        // 2) انتظار اكتمال الدوران ثم التحقق الفعلي من أن الفيديو ظاهر ويعمل بإطارات حية في الوضع العريض قبل الالتقاط
        mainHandler.postDelayed({
            if (!autoModeRunning || autoRunId != stepRunId) return@postDelayed
            waitForWidescreenFrameAndCapture(
                stepRunId = stepRunId,
                verifiedOk = verifiedOk,
                qualityLabel = qualityLabel,
                attempt = 0,
                lastTimeMs = -1L,
                lastDecoded = -1L,
                okStreak = 0
            )
        }, 900L)
    }

    private fun waitForWidescreenFrameAndCapture(
        stepRunId: Int,
        verifiedOk: Boolean,
        qualityLabel: String,
        attempt: Int,
        lastTimeMs: Long,
        lastDecoded: Long,
        okStreak: Int,
        captureAttempt: Int = 0
    ) {
        if (!autoModeRunning || autoRunId != stepRunId) return

        val windowIsLandscape = rootFrame.width > rootFrame.height
        val nativeCustomFullscreen = customView != null && fullscreenContainer.visibility == View.VISIBLE

        val checkJs = """
            (function() {
                try {
                    var p = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                    var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
                    if (!v) return 'no_video';
                    if (p && (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting'))) return 'ad';
                    if (v.paused || (p && p.classList.contains('unstarted-mode'))) {
                        if (p && typeof p.playVideo === 'function') p.playVideo();
                        var pr = v.play();
                        if (pr && typeof pr.catch === 'function') pr.catch(function(){});
                        var pb = document.querySelector('.ytp-large-play-button, button[aria-label*="Play"], button[aria-label*="تشغيل"]');
                        if (pb && typeof pb.click === 'function') pb.click();
                        return 'paused';
                    }
                    var vpW = Math.max(window.innerWidth || 0, document.documentElement ? document.documentElement.clientWidth : 0);
                    var vpH = Math.max(window.innerHeight || 0, document.documentElement ? document.documentElement.clientHeight : 0);
                    if (v.seeking || v.readyState < 2 || v.videoWidth <= 0 || v.videoHeight <= 0) return 'buffering';
                    var d = Number(v.webkitDecodedFrameCount || 0);
                    var frameInfo = v.videoWidth + 'x' + v.videoHeight + ':' + Math.round(v.currentTime * 1000) + ':' + d;
                    if (vpW <= vpH) return 'not_wide_vp:' + frameInfo;
                    var r = v.getBoundingClientRect();
                    if (r.width < vpW * 0.45 || r.height < vpH * 0.35) return 'not_wide_box:' + frameInfo;
                    return 'ok:' + frameInfo;
                } catch (e) {
                    return 'err';
                }
            })();
        """.trimIndent()

        youtubeWebView.evaluateJavascript(checkJs) { rawResult ->
            if (!autoModeRunning || autoRunId != stepRunId) return@evaluateJavascript
            val res = rawResult?.trim('"') ?: ""
            val wideReadyFromNative = windowIsLandscape && youtubeWebView.width > youtubeWebView.height &&
                (res.startsWith("not_wide_box:") || (res.startsWith("not_wide_vp:") && attempt >= 4))

            if (res.startsWith("ok:") || (nativeCustomFullscreen && windowIsLandscape && res.startsWith("not_wide_")) || wideReadyFromNative) {
                val parts = res.split(":")
                val timeMs = parts.getOrNull(2)?.toLongOrNull() ?: (lastTimeMs + 350L).coerceAtLeast(1000L)
                val decoded = parts.getOrNull(3)?.toLongOrNull() ?: 0L
                val timeMoved = lastTimeMs >= 0L && timeMs > lastTimeMs
                val framesMoved = decoded == 0L || lastDecoded < 0L || decoded > lastDecoded
                val nextStreak = if (timeMoved && framesMoved) okStreak + 1 else 1

                if (nextStreak >= 2 || (attempt >= 8 && timeMoved)) {
                    performVerifiedWidescreenCapture(stepRunId, verifiedOk, qualityLabel, captureAttempt)
                    return@evaluateJavascript
                }

                if (attempt < 24) {
                    mainHandler.postDelayed({
                        waitForWidescreenFrameAndCapture(
                            stepRunId, verifiedOk, qualityLabel,
                            attempt + 1, timeMs, decoded, nextStreak, captureAttempt
                        )
                    }, 350L)
                    return@evaluateJavascript
                }
            } else {
                if (res.startsWith("not_wide_") && attempt % 4 == 2) {
                    enterAutoWidescreen()
                }
                if (attempt < 24) {
                    mainHandler.postDelayed({
                        waitForWidescreenFrameAndCapture(
                            stepRunId, verifiedOk, qualityLabel,
                            attempt + 1, lastTimeMs, lastDecoded, 0, captureAttempt
                        )
                    }, 350L)
                    return@evaluateJavascript
                }
            }

            // انتهت مهلة التحقق من ظهور الفيديو بالوضع العريض الصحيح — لا ننتقل بدون لقطة مؤكدة
            val itemTitle = autoQueue.getOrNull(autoIndex)?.title ?: "رابط ${autoIndex + 1}"
            Toast.makeText(
                this,
                "لم يكتمل وضع العرض الصحيح لـ \"$itemTitle\" ($res) — أعد المحاولة قبل الانتقال للتالي",
                Toast.LENGTH_LONG
            ).show()
            stopAutoMode(completed = false)
        }
    }

    private fun performVerifiedWidescreenCapture(
        stepRunId: Int,
        verifiedOk: Boolean,
        qualityLabel: String,
        captureAttempt: Int = 0
    ) {
        if (!autoModeRunning || autoRunId != stepRunId) return

        val itemTitle = autoQueue.getOrNull(autoIndex)?.title ?: "رابط ${autoIndex + 1}"
        val isLandscapeWindow = rootFrame.width > rootFrame.height
        if (!isAutoLandscape || !isLandscapeWindow) {
            if (captureAttempt < 3) {
                enterAutoWidescreen()
                mainHandler.postDelayed({
                    waitForWidescreenFrameAndCapture(
                        stepRunId, verifiedOk, qualityLabel,
                        attempt = 0, lastTimeMs = -1L, lastDecoded = -1L, okStreak = 0,
                        captureAttempt = captureAttempt + 1
                    )
                }, 700L)
            } else {
                Toast.makeText(this, "تعذّر تأكيد الوضع العريض لـ \"$itemTitle\"", Toast.LENGTH_LONG).show()
                stopAutoMode(completed = false)
            }
            return
        }

        queueBadge.text = "تلقائي ${autoIndex + 1}/${autoQueue.size} ($itemTitle) • إيقاف تشغيل البث ⏸ ثم التصوير..."
        queueBadge.visibility = View.VISIBLE

        val wasInAppVisible = inAppShotBtn?.visibility == View.VISIBLE
        if (wasInAppVisible) inAppShotBtn?.visibility = View.INVISIBLE
        MacroService.instance?.setShotOverlayVisible(false)

        val pauseBeforeShotJs = """
            (function() {
                try {
                    var p = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                    var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
                    if (p && typeof p.pauseVideo === 'function') p.pauseVideo();
                    if (v && !v.paused && typeof v.pause === 'function') v.pause();
                    var overlays = document.querySelectorAll('.ytp-pause-overlay, .ytp-bezel, .ytp-chrome-bottom, .ytp-gradient-bottom');
                    for (var i = 0; i < overlays.length; i++) {
                        overlays[i].style.opacity = '0';
                    }
                    return (v && v.paused) ? 'paused' : 'pause_requested';
                } catch (e) {
                    return 'err';
                }
            })();
        """.trimIndent()

        youtubeWebView.evaluateJavascript(pauseBeforeShotJs) {
            if (!autoModeRunning || autoRunId != stepRunId) {
                if (wasInAppVisible) inAppShotBtn?.visibility = View.VISIBLE
                MacroService.instance?.setShotOverlayVisible(true)
                return@evaluateJavascript
            }

            mainHandler.postDelayed({
                if (!autoModeRunning || autoRunId != stepRunId) {
                    if (wasInAppVisible) inAppShotBtn?.visibility = View.VISIBLE
                    MacroService.instance?.setShotOverlayVisible(true)
                    return@postDelayed
                }

                captureWindowBitmap { bmp ->
                    if (wasInAppVisible) inAppShotBtn?.visibility = View.VISIBLE
                    MacroService.instance?.setShotOverlayVisible(true)

                val check = ScreenshotSaver.verifyBitmapIntegrity(bmp, requireLandscape = true)
                if (bmp == null || !check.ok) {
                    bmp?.recycle()
                    if (captureAttempt < 3) {
                        queueBadge.text = "تلقائي ${autoIndex + 1}/${autoQueue.size} ($itemTitle) • ${check.reason} — إعادة المحاولة (${captureAttempt + 1}/3)..."
                        mainHandler.postDelayed({
                            performVerifiedWidescreenCapture(stepRunId, verifiedOk, qualityLabel, captureAttempt + 1)
                        }, 550L)
                    } else {
                        Toast.makeText(
                            this,
                            "فشل التحقق من صحة لقطة \"$itemTitle\": ${check.reason} — تم الإيقاف قبل الانتقال",
                            Toast.LENGTH_LONG
                        ).show()
                        stopAutoMode(completed = false)
                    }
                    return@captureWindowBitmap
                }

                ioExecutor.execute {
                    val saved = ScreenshotSaver.saveAndVerify(this, bmp, itemTitle, requireLandscape = true)
                    bmp.recycle()
                    mainHandler.post {
                        if (!autoModeRunning || autoRunId != stepRunId) return@post
                        if (saved != null) {
                            val sizeKb = (saved.sizeBytes / 1024L).coerceAtLeast(1L)
                            queueBadge.text = "تلقائي ${autoIndex + 1}/${autoQueue.size} ($itemTitle) • تم التحقق والحفظ (${saved.width}×${saved.height} • ${sizeKb}KB) ✅"
                            val msg = if (verifiedOk) {
                                "تم تأكيد الوضع الصحيح ($qualityLabel • ${saved.width}×${saved.height}) وحفظ لقطة \"$itemTitle\" (${autoIndex + 1}/${autoQueue.size}) ✅"
                            } else {
                                "تم التحقق وحفظ لقطة \"$itemTitle\" (${saved.width}×${saved.height}) (${autoIndex + 1}/${autoQueue.size}) ✅"
                            }
                            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                            mainHandler.postDelayed({
                                if (!autoModeRunning || autoRunId != stepRunId) return@postDelayed
                                exitAutoWidescreen()
                                advanceAutoQueue()
                            }, 450L)
                        } else if (captureAttempt < 3) {
                            queueBadge.text = "تلقائي ${autoIndex + 1}/${autoQueue.size} ($itemTitle) • إعادة محاولة التحقق من الحفظ (${captureAttempt + 1}/3)..."
                            mainHandler.postDelayed({
                                performVerifiedWidescreenCapture(stepRunId, verifiedOk, qualityLabel, captureAttempt + 1)
                            }, 550L)
                        } else {
                            Toast.makeText(
                                this,
                                "تعذّر التأكد من حفظ لقطة \"$itemTitle\" في الجهاز — تم الإيقاف قبل الانتقال للتالي",
                                Toast.LENGTH_LONG
                            ).show()
                            stopAutoMode(completed = false)
                        }
                    }
                }
            }
        }, 250L)
        }
    }

    private fun advanceAutoQueue() {
        if (!autoModeRunning) return
        autoIndex++
        if (autoIndex < autoQueue.size) {
            mainHandler.postDelayed({
                if (autoModeRunning) runAutoStep()
            }, 700L)
        } else {
            stopAutoMode(completed = true)
        }
    }

    private fun stopAutoMode(completed: Boolean) {
        if (!autoModeRunning && !completed) return
        autoModeRunning = false
        autoRunId++
        autoWatchdog?.let { mainHandler.removeCallbacks(it) }
        autoWatchdog = null
        if (isAutoLandscape) {
            exitAutoWidescreen()
        }
        if (::stopAutoBarBtn.isInitialized) {
            stopAutoBarBtn.visibility = View.GONE
        }
        if (::youtubeWebView.isInitialized) {
            youtubeWebView.evaluateJavascript(
                "window.__ytAutoRunId = -1; if(window.__ytAutoTimer){clearInterval(window.__ytAutoTimer);window.__ytAutoTimer=null;}",
                null
            )
            if (completed) {
                youtubeWebView.stopLoading()
                youtubeWebView.loadUrl("about:blank")
                youtubeWebView.onPause()
                youtubeLoaded = false
            }
        }
        if (completed) {
            isManualLandscape = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (::youtubeContainer.isInitialized) {
                youtubeContainer.visibility = View.GONE
            }
            if (::controlsScroll.isInitialized) {
                controlsScroll.visibility = View.VISIBLE
            }
        }
        updateQueueBadge()
        Toast.makeText(
            this,
            if (completed) {
                "اكتمل الوضع التلقائي لجميع الروابط (${autoQueue.size}) 🎉✅"
            } else {
                "تم إيقاف الوضع التلقائي"
            },
            Toast.LENGTH_LONG
        ).show()
        if (completed && !isFinishing && !isDestroyed) {
            finish()
        }
    }

    private fun selectedName(): String? {
        val n = spinner.selectedItem as? String
        if (n == null) Toast.makeText(this, "لا يوجد تسجيل محفوظ", Toast.LENGTH_SHORT).show()
        return n
    }

    private fun refresh() {
        val on = MacroService.instance != null
        val names = MacroStore.names(this)
        status.text = (if (on) "الخدمة: مفعّلة ✅" else "الخدمة: غير مفعّلة ❌") +
            "\nعدد التسجيلات: ${names.size}"
        val labels = names.map { it }
        val ad = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        spinner.adapter = ad
    }

    /** فتح يوتيوب داخل التطبيق نفسه (WebView) دون التحويل لتطبيق يوتيوب الخارجي. */
    private fun openYoutube(targetUrl: String? = null) {
        if (targetUrl == null) {
            val links = parseAndSaveLinks()
            if (links.isNotEmpty()) {
                linkQueue = links
                linkQueueIndex = 0
                updateQueueBadge()
                controlsScroll.visibility = View.GONE
                youtubeContainer.visibility = View.VISIBLE
                youtubeLoaded = true
                youtubeWebView.loadUrl(links[0].url)
                return
            }
        }
        controlsScroll.visibility = View.GONE
        youtubeContainer.visibility = View.VISIBLE
        updateQueueBadge()
        if (!targetUrl.isNullOrBlank()) {
            youtubeLoaded = true
            youtubeWebView.loadUrl(targetUrl)
        } else if (!youtubeLoaded) {
            youtubeLoaded = true
            youtubeWebView.loadUrl(YOUTUBE_HOME_URL)
        }
    }

    private fun needService(): MacroService? {
        val s = MacroService.instance
        if (s == null) {
            Toast.makeText(this, "فعّل خدمة YT Macro من إمكانية الوصول أولاً", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        return s
    }

    private fun startRecording() {
        val s = needService() ?: return
        var name = nameInput.text.toString().trim()
        if (name.isEmpty()) name = "تسجيل ${MacroStore.names(this).size + 1}"

        linkQueue = parseAndSaveLinks()
        linkQueueIndex = 0
        wireServiceCallbacks(s)

        if (!s.shotShown) {
            inAppShotBtn?.visibility = View.GONE
            s.toggleShot()
        }

        s.startRecord(name)
        if (linkQueue.isNotEmpty()) {
            val firstItem = linkQueue[0]
            s.recordOpenUrl(firstItem.url)
            openYoutube(firstItem.url)
            Toast.makeText(
                this,
                "بدأ التسجيل على: ${firstItem.title} (1/${linkQueue.size}) — اضغط 📷 بعد الانتهاء للانتقال للتالي",
                Toast.LENGTH_LONG
            ).show()
        } else {
            openYoutube(YOUTUBE_HOME_URL)
        }
    }

    private fun play() {
        val s = needService() ?: return
        val name = selectedName() ?: return
        val n = repeatInput.text.toString().toIntOrNull() ?: 1
        wireServiceCallbacks(s)
        val strokes = MacroStore.load(this, name)
        val firstOpenUrl = strokes.firstOrNull { it.type == "open_url" && it.url.isNotBlank() }?.url
        val delayMs = if (youtubeLoaded && firstOpenUrl == null) 800L else 1800L
        openYoutube(firstOpenUrl ?: YOUTUBE_HOME_URL)
        Handler(Looper.getMainLooper()).postDelayed({ s.startPlay(name, n) }, delayMs)
    }
}
