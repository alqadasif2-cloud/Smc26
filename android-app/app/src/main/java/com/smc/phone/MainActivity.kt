package com.smc.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.InputType
import android.util.Base64
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.OverScroller
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.tabs.TabLayout
import com.smc.phone.ytmacro.MacroService
import com.smc.phone.ytmacro.MacroStore
import com.smc.phone.ytmacro.ScreenshotSaver
import com.smc.phone.ytmacro.YtMacroActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ProtocolException
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    companion object {
        // Default Firebase Firestore configuration (shared database wired to PC & Web)
        private const val DEFAULT_FB_PROJECT_ID = "gen-lang-client-0819396986"
        private const val DEFAULT_FB_DATABASE_ID = "ai-studio-remotecontrolsyn-df2f1204-af22-4100-8861-97c8a605fa68"
        private const val DEFAULT_FB_API_KEY = "AIzaSyCtdkKUAcEa5pZjKxxk1t9HayIq_Pi-ehw"
        private const val DEFAULT_FB_URL = "firestore://$DEFAULT_FB_PROJECT_ID/$DEFAULT_FB_DATABASE_ID"
        private const val DEFAULT_PAIR_CODE = "SMC-AUTO-BRIDGE"
        private const val DEFAULT_INTERNAL_AI_URL = "https://ais-pre-5as3ie4knpzuvhxk3weepk-38839718891.europe-west3.run.app/api/gemini/analyze"

        private const val BRIDGE_UDP_PORT = 8766
        private const val CHART_REFRESH_SEC = 60
        private const val PREFS_NAME = "smc_phone_prefs"

        private val TF_NAMES = listOf("M1", "M5", "M15", "M30", "H1", "H4", "D1")
        private val DEFAULT_PROVIDERS = listOf(
            "Gemini",
            "Claude (عبر API)",
            "Claude Code (مباشر بدون API)"
        )
        private val DEFAULT_GEM_MODELS = listOf(
            "gemini-flash-latest", "gemini-pro-latest", "gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"
        )
        private val DEFAULT_CLAUDE_MODELS = listOf(
            "claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5", "claude-sonnet-4-5"
        )
        private val DEFAULT_TG_MODES = listOf("يدوي", "تلقائي")
        private val MODE_LABELS = listOf(
            "تلقائي (محلي ثم Firebase)",
            "محلي فقط (Wi-Fi)",
            "Firebase فقط"
        )

        private const val COPY_BLOCK_PRESET = "اجعل النتيجة النهائية وتفاصيل الصفقة داخل تعليمة (Code Block) واضحة وجاهزة للنسخ بضغطة واحدة."
        private val INDICATOR_COLORS = listOf(
            "#F59E0B", "#38BDF8", "#A855F7", "#EC4899", "#22C55E", "#FB7185", "#14B8A6", "#EAB308"
        )
        private val DEFAULT_MT5_INDICATORS = listOf(
            Triple("EMA_20", "EMA (20)", "overlay"),
            Triple("EMA_50", "EMA (50)", "overlay"),
            Triple("EMA_200", "EMA (200)", "overlay"),
            Triple("SMA_20", "SMA (20)", "overlay"),
            Triple("BB_20", "Bollinger Bands (20, 2)", "overlay"),
            Triple("VWAP_50", "VWAP (50)", "overlay"),
            Triple("SAR", "Parabolic SAR", "overlay"),
            Triple("RSI_14", "RSI (14)", "sub"),
            Triple("MACD", "MACD (12, 26, 9)", "sub"),
            Triple("ADX_14", "ADX (14)", "sub"),
            Triple("ATR_14", "ATR (14)", "sub"),
            Triple("STOCH_14", "Stochastic (14, 3, 3)", "sub")
        )
        private val WATCH_MODES = listOf(
            "🧠 ذكاء اصطناعي (يفهم أي شروط)",
            "محلّل محلي (حسب نص التحليل)",
            "لمس النطاق فقط",
            "لمس + شمعة رفض"
        )
        private val WATCH_MODE_KEYS = listOf("ai", "auto", "touch", "reject")
        private val MIRROR_OBJ_TYPES = listOf(
            "H" to "خطوط أفقية",
            "V" to "خطوط رأسية",
            "T" to "خطوط اتجاه",
            "R" to "مستطيلات / مناطق",
            "X" to "نصوص",
            "A" to "أسهم / علامات"
        )
        private val MIRROR_STYLE_OPTIONS = listOf("line", "dots", "hist")
        private val MIRROR_COLOR_PALETTE = listOf(
            "#F59E0B", "#38BDF8", "#A855F7", "#EC4899", "#22C55E",
            "#FB7185", "#14B8A6", "#EAB308", "#FFFFFF", "#EF4444", "#60A5FA", "#FB923C"
        )

        private const val TAB_CONTROL = 0
        private const val TAB_CHART = 1
        private const val TAB_PROMPTS = 2
        private const val TAB_DATA = 3
        private const val TAB_FILE = 4
        private const val TAB_ANSWER = 5
        private const val TAB_ALERTS = 6
        private const val TAB_LOG = 7
        private const val TAB_YTMACRO = 8
        private const val TAB_MERGE_SHARE = 9

        // Modern dark trading terminal palette
        private const val COL_BG = "#0B1120"
        private const val COL_HEADER = "#0F172A"
        private const val COL_CARD = "#111827"
        private const val COL_SURFACE = "#1E293B"
        private const val COL_BORDER = "#334155"
        private const val COL_TEXT_PRIMARY = "#F8FAFC"
        private const val COL_TEXT_SECONDARY = "#94A3B8"
        private const val COL_ACCENT_CYAN = "#38BDF8"
    }

    data class CandleBar(
        val timeSec: Long,
        val open: Double,
        val high: Double,
        val low: Double,
        val close: Double,
        val vol: Long
    )

    data class Mt5IndicatorMeta(
        val id: String,
        val name: String,
        val mt5Path: String = "",
        val category: String = "overlay",
        val source: String = "builtin",
        val group: String = ""
    )

    data class ActiveIndicatorItem(
        val id: String,
        val name: String,
        val mt5Path: String,
        val category: String,
        val visible: Boolean,
        val colorHex: String
    )

    data class IndicatorLineSeries(
        val colorHex: String,
        val values: List<Double?>,
        val style: String = "line",
        val width: Float = 1.6f
    )

    data class ChartIndicatorData(
        val id: String,
        val name: String,
        val category: String,
        val visible: Boolean,
        val colorHex: String,
        val style: String,
        val width: Float,
        val values: List<Double?>,
        val extraLines: List<IndicatorLineSeries>,
        val histogram: List<Double?>,
        val levels: List<Double>,
        val minVal: Double?,
        val maxVal: Double?
    )

    data class MirrorObjItem(
        val tag: String,
        val name: String,
        val t1: Long,
        val p1: Double,
        val t2: Long,
        val p2: Double,
        val colorHex: String,
        val width: Int = 1,
        val style: Int = 0,
        val ray: Boolean = false,
        val fill: Boolean = false,
        val text: String = ""
    )

    data class MirrorBufCfg(
        val key: String,
        val bi: Int,
        var vis: Boolean,
        var colorHex: String,
        var width: Float,
        var style: String
    )

    data class MirrorGroupCfg(
        val key: String,
        val win: Int,
        val name: String,
        var vis: Boolean,
        val bufs: MutableList<MirrorBufCfg>
    )

    data class WatchChartLevel(
        val price: Double,
        val colorHex: String,
        val label: String
    )

    data class WatchPlanItem(
        val id: String,
        val symbol: String,
        val side: String,
        val zoneLo: Double?,
        val zoneHi: Double?,
        val zoneTxt: String,
        val entry: Double?,
        val sl: Double?,
        val tps: List<Double>,
        val state: String,
        val stateAr: String,
        val active: Boolean,
        val hits: List<Int>,
        val rulesShort: String,
        val entryDesc: String,
        val cancelDesc: String,
        val brief: String,
        val unsupported: List<String>,
        val notes: List<String>,
        val levels: List<WatchChartLevel>,
        val hiddenOnChart: Boolean = false
    )

    data class AlertEntry(
        val ts: String,
        val kind: String,
        val text: String
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val netExec = Executors.newCachedThreadPool()

    // Connection & Feedback settings
    private var pairCode = DEFAULT_PAIR_CODE
    private var connModeIdx = 0 // 0=Auto, 1=Local, 2=Firebase
    private var fbUrl = DEFAULT_FB_URL
    private var fbSecret = DEFAULT_FB_API_KEY
    private var manualLocalUrl = ""
    private var internalAiUrl = DEFAULT_INTERNAL_AI_URL
    private var discoveredLocalUrl = ""
    private var activeChannel = "none" // "local" | "firebase" | "none"
    private var lastLocalScanMs = 0L
    private var pollingActive = false
    private var isSyncingUi = false
    private var soundEnabled = true

    // Latest synced state & contents + cloud sync locks
    private var lastSnap: JSONObject? = null
    private var lastBusyState = false
    private var pendingAsyncTask: String? = null
    private val localVers = mutableMapOf<String, Int>()
    private val loadedVers = mutableMapOf<String, Int>()
    @Volatile private var settingsSyncLockUntilMs = 0L
    @Volatile private var pendingSettingsObj: JSONObject? = null
    @Volatile private var indSyncLockUntilMs = 0L
    private var dataText = ""
    private var fileText = ""
    private var fileName = "SMC_request.txt"
    private var answerText = ""
    private var promptText = ""
    private var lastListsJson = ""
    private var lastAnswerTs = 0L
    private var pollTickCounter = 0
    @Volatile private var waitingForInternalGemini = false
    @Volatile private var latestPulledDataText = ""
    @Volatile private var latestPulledFileText = ""

    // Chart streaming & indicators state
    private var chartStreaming = false
    private var chartCountdownSec = CHART_REFRESH_SEC
    private var chartCloseTs = 0L
    private var showWatchOnChart = true
    private var chartFullscreen = false
    private var lastInspectedBar: CandleBar? = null
    private var lastInspectedHover = false
    private var selectedChartTf = "M15"
    private var chartSymbol = "XAUUSD"
    private var chartDigits = 2
    private var chartBid = 0.0
    private var chartAsk = 0.0
    private var chartUpdatedAt = ""
    private var chartBars = emptyList<CandleBar>()
    private var chartIndicators = emptyList<ChartIndicatorData>()
    private var mirrorObjects = emptyList<MirrorObjItem>()
    private var mt5IndicatorItems = DEFAULT_MT5_INDICATORS.map {
        Mt5IndicatorMeta(id = it.first, name = it.second, category = it.third)
    }.toMutableList()
    private var stdIndicatorItems = mt5IndicatorItems.toMutableList()
    private var customIndicatorItems = mutableListOf<Mt5IndicatorMeta>()
    private var activeIndicators = mutableListOf<ActiveIndicatorItem>()

    // MT5 Mirror & Custom Indicators Sync State
    private var mirrorOn = false
    private var mirrorShow = true
    private var mirrorObjShow = true
    private var mirrorObjTypes = mutableMapOf("H" to true, "V" to true, "T" to true, "R" to true, "X" to true, "A" to true)
    private var mirrorCatalog = mutableListOf<MirrorGroupCfg>()
    private var mirrorStateTxt = ""
    private var indHintTxt = ""
    @Volatile private var mirrorSyncLockUntilMs = 0L
    @Volatile private var watchChartVisLockUntilMs = 0L

    private var symbolItems = mutableListOf("XAUUSD")
    private var providerItems = DEFAULT_PROVIDERS.toMutableList()
    private var gemModelItems = DEFAULT_GEM_MODELS.toMutableList()
    private var claudeModelItems = DEFAULT_CLAUDE_MODELS.toMutableList()
    private var tgModeItems = DEFAULT_TG_MODES.toMutableList()
    private var presetItems = mutableListOf(COPY_BLOCK_PRESET)

    // Header / Feedback / Status Views
    private lateinit var headerView: LinearLayout
    private lateinit var headerDividerView: View
    private lateinit var tvPcHeader: TextView
    private lateinit var tvChannelBadge: TextView
    private lateinit var tvMt5Status: TextView
    private lateinit var tvLivePrice: TextView
    private lateinit var tvStatusBar: TextView
    private lateinit var progressBusy: ProgressBar
    private lateinit var btnSoundToggle: MaterialButton
    private lateinit var cardFeedback: MaterialCardView
    private lateinit var tvFeedbackTitle: TextView
    private lateinit var tvFeedbackSub: TextView
    private lateinit var tabLayout: TabLayout
    private val tabContainers = mutableListOf<View>()
    private lateinit var indicatorPickerLauncher: ActivityResultLauncher<Array<String>>

    // Tab 0: Control views
    private lateinit var spSymbol: Spinner
    private val tfChecks = mutableMapOf<String, CheckBox>()
    private lateinit var cbChain: CheckBox
    private lateinit var spProvider: Spinner
    private lateinit var spGemModel: Spinner
    private lateinit var spClaudeModel: Spinner
    private lateinit var spTgMode: Spinner
    private lateinit var btnConnect: MaterialButton
    private lateinit var btnFetch: MaterialButton
    private lateinit var btnMakeFile: MaterialButton
    private lateinit var btnReceiveFile: MaterialButton
    private lateinit var btnWorkflowDownload: MaterialButton
    private lateinit var btnMakeFileInternalGemini: MaterialButton
    private lateinit var btnAnalyzeInternalGemini: MaterialButton
    private lateinit var btnOpenChartQuick: MaterialButton
    private lateinit var btnAi: MaterialButton
    private lateinit var btnFetchAi: MaterialButton
    private lateinit var btnTgAnswer: MaterialButton
    private lateinit var btnTgFile: MaterialButton
    private lateinit var btnModels: MaterialButton
    private lateinit var btnSavePc: MaterialButton
    private lateinit var btnStop: MaterialButton

    // Tab 1: Live Chart views + Smart Trade Watcher
    private lateinit var chartTabScroll: ScrollView
    private lateinit var chartTabRoot: LinearLayout
    private lateinit var chartCtrlContainer: LinearLayout
    private lateinit var chartFsTopBar: LinearLayout
    private lateinit var tvChartFsHud: TextView
    private lateinit var btnFsWatchVis: MaterialButton
    private lateinit var btnFsAutoScale: MaterialButton
    private lateinit var btnChartStart: MaterialButton
    private lateinit var btnChartStop: MaterialButton
    private lateinit var btnWatchToggle: MaterialButton
    private lateinit var btnWatchChartVis: MaterialButton
    private lateinit var btnAutoScale: MaterialButton
    private lateinit var btnFullscreenChart: MaterialButton
    private lateinit var btnChartOverlayFs: MaterialButton
    private lateinit var tvChartTimer: TextView
    private lateinit var tvChartHud: TextView
    private lateinit var chartCard: MaterialCardView
    private lateinit var chartView: CandleChartView
    private val chartTfButtons = mutableMapOf<String, MaterialButton>()
    private lateinit var btnFetchIndicators: MaterialButton
    private lateinit var btnUploadIndicator: MaterialButton
    private lateinit var spMt5Indicator: Spinner
    private lateinit var btnAddIndicator: MaterialButton
    private lateinit var spCustomIndicator: Spinner
    private lateinit var btnAddCustomIndicator: MaterialButton
    private lateinit var tvCustomIndCount: TextView
    private lateinit var btnMirrorToggle: MaterialButton
    private lateinit var btnMirrorShow: MaterialButton
    private lateinit var btnMirrorSettings: MaterialButton
    private lateinit var tvMirrorState: TextView
    private lateinit var tvIndHint: TextView
    private var mirrorDialogHost: LinearLayout? = null
    private lateinit var indChipsRow: LinearLayout
    private lateinit var watchPanelScroll: LinearLayout
    private lateinit var tvWatchStatus: TextView
    private lateinit var tvWatchRemoteMsg: TextView
    private lateinit var btnWatchRunStop: MaterialButton
    private lateinit var cbWatchTg: CheckBox
    private lateinit var etWatchText: EditText
    private lateinit var etWatchSym: EditText
    private lateinit var spWatchMode: Spinner
    private lateinit var btnWatchAdd: MaterialButton
    private lateinit var watchPlansHost: LinearLayout
    private var watchPanelVisible = false

    // Smart Trade Watcher & Alerts state
    private var watchRunning = false
    private var watchStatusText = "⏹ المراقب متوقف"
    private var watchNextTs = 0L
    private var watchTgEnabled = true
    private var watchAiReady = false
    private var watchLastMsg = ""
    private var watchPlans = mutableListOf<WatchPlanItem>()
    private var alertsList = mutableListOf<AlertEntry>()
    private var alertsInitialized = false
    private var lastTopAlertSig = ""

    // Tab 2: Prompts views
    private lateinit var spPreset: Spinner
    private lateinit var etPrompt: EditText

    // Tab 3: Data views
    private lateinit var tvDataContent: TextView

    // Tab 4: File views
    private lateinit var tvFileNameLabel: TextView
    private lateinit var tvFileContent: TextView

    // Tab 5: Answer views
    private lateinit var tvAnswerLabel: TextView
    private lateinit var tvAnswerContent: TextView

    // Tab 6: Alerts views
    private lateinit var tvAlertsSummary: TextView
    private lateinit var alertsListHost: LinearLayout

    // Tab 7: Log & Settings views
    private lateinit var tvLogContent: TextView
    private lateinit var etPairCode: EditText
    private lateinit var spConnMode: Spinner
    private lateinit var etManualLocal: EditText
    private lateinit var etInternalAiUrl: EditText
    private lateinit var etFbUrl: EditText
    private lateinit var etFbSecret: EditText
    private lateinit var tvDiagInfo: TextView

    // Tab 8: YT Macro views
    private lateinit var tvYtMacroStatus: TextView

    // Tab 9: Merge & Share views
    private lateinit var spMergePreset: Spinner
    private lateinit var etMergePrompt: EditText
    private lateinit var tvMergeFileInfo: TextView
    private lateinit var tvMergeFilePreview: TextView
    private lateinit var tvMergeShotsSummary: TextView

    private val settingsSendRunnable = Runnable {
        val params = pendingSettingsObj ?: collectParams()
        sendAction("set", params, quiet = true)
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!pollingActive) return
            pollOnce()
            mainHandler.postDelayed(this, 1200)
        }
    }

    private val chartTickRunnable = object : Runnable {
        override fun run() {
            if (!chartStreaming) return
            chartCountdownSec -= 1
            if (chartCountdownSec <= 0) {
                chartCountdownSec = CHART_REFRESH_SEC
                tvChartTimer.text = "⏱ جاري تحديث الشموع من الكمبيوتر..."
                refreshChartFromPc(silent = true)
            } else {
                tvChartTimer.text = "🟢 بث مباشر • التحديث التلقائي كل 1 دقيقة (المتبقي: ${chartCountdownSec}ث)"
            }
            mainHandler.postDelayed(this, 1000)
        }
    }

    private val candleCloseTickRunnable = object : Runnable {
        override fun run() {
            if (!pollingActive) return
            if (chartBars.isNotEmpty() && ::chartView.isInitialized) {
                refreshChartHudText()
                chartView.invalidate()
            }
            mainHandler.postDelayed(this, 1000)
        }
    }

    private val watchTickRunnable = object : Runnable {
        override fun run() {
            if (!pollingActive) return
            updateWatchStatusViews()
            mainHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor(COL_HEADER)
        window.navigationBarColor = Color.parseColor(COL_BG)
        indicatorPickerLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                handlePickedIndicatorUri(uri)
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (chartFullscreen) {
                    setChartFullscreen(false)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        loadPrefs()
        buildUi()
        applyPrefsToSettingsUi()
        updateChartControlsUi()
    }

    override fun onResume() {
        super.onResume()
        pollingActive = true
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.post(pollRunnable)
        mainHandler.removeCallbacks(watchTickRunnable)
        mainHandler.postDelayed(watchTickRunnable, 1000)
        mainHandler.removeCallbacks(candleCloseTickRunnable)
        mainHandler.postDelayed(candleCloseTickRunnable, 1000)
        if (normCode(pairCode).length >= 12 && connModeIdx != 2) {
            scanLocalNetworkAsync(silent = true)
        }
        refreshYtMacroStatus()
        refreshMergeShareUi()
    }

    override fun onPause() {
        super.onPause()
        pollingActive = false
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.removeCallbacks(watchTickRunnable)
        mainHandler.removeCallbacks(candleCloseTickRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        chartStreaming = false
        mainHandler.removeCallbacks(chartTickRunnable)
        mainHandler.removeCallbacks(watchTickRunnable)
        mainHandler.removeCallbacks(candleCloseTickRunnable)
        mainHandler.removeCallbacks(pollRunnable)
        netExec.shutdownNow()
    }

    // ==========================================================
    // Preferences
    // ==========================================================
    private fun loadPrefs() {
        val p = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        pairCode = p.getString("pair_code", DEFAULT_PAIR_CODE)?.ifBlank { DEFAULT_PAIR_CODE } ?: DEFAULT_PAIR_CODE
        connModeIdx = p.getInt("conn_mode", 0).coerceIn(0, 2)
        fbUrl = p.getString("fb_url", DEFAULT_FB_URL)?.ifBlank { DEFAULT_FB_URL } ?: DEFAULT_FB_URL
        fbSecret = p.getString("fb_secret", DEFAULT_FB_API_KEY)?.ifBlank { DEFAULT_FB_API_KEY } ?: DEFAULT_FB_API_KEY
        manualLocalUrl = p.getString("manual_local", "") ?: ""
        internalAiUrl = p.getString("internal_ai_url", DEFAULT_INTERNAL_AI_URL)?.ifBlank { DEFAULT_INTERNAL_AI_URL } ?: DEFAULT_INTERNAL_AI_URL
        soundEnabled = p.getBoolean("sound_enabled", true)
        val savedTf = p.getString("chart_tf", "M15") ?: "M15"
        if (TF_NAMES.contains(savedTf)) selectedChartTf = savedTf
    }

    private fun savePrefs() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("pair_code", pairCode)
            .putInt("conn_mode", connModeIdx)
            .putString("fb_url", fbUrl)
            .putString("fb_secret", fbSecret)
            .putString("manual_local", manualLocalUrl)
            .putString("internal_ai_url", internalAiUrl)
            .putBoolean("sound_enabled", soundEnabled)
            .putString("chart_tf", selectedChartTf)
            .apply()
    }

    private fun normCode(c: String?): String {
        return (c ?: "").replace(Regex("[^A-Za-z0-9]"), "").uppercase(Locale.US)
    }

    // ==========================================================
    // Visual + Audio Action Completion Feedback
    // ==========================================================
    private fun notifyActionCompleted(success: Boolean, title: String, detail: String = "") {
        val nowTime = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        mainHandler.post {
            cardFeedback.visibility = View.VISIBLE
            if (success) {
                cardFeedback.setCardBackgroundColor(Color.parseColor("#064E3B"))
                cardFeedback.strokeColor = Color.parseColor("#10B981")
                tvFeedbackTitle.setTextColor(Color.parseColor("#A7F3D0"))
                tvFeedbackTitle.text = "✅ $title"
                tvFeedbackSub.setTextColor(Color.parseColor("#D1FAE5"))
            } else {
                cardFeedback.setCardBackgroundColor(Color.parseColor("#7F1D1D"))
                cardFeedback.strokeColor = Color.parseColor("#EF4444")
                tvFeedbackTitle.setTextColor(Color.parseColor("#FECACA"))
                tvFeedbackTitle.text = "❌ $title"
                tvFeedbackSub.setTextColor(Color.parseColor("#FEE2E2"))
            }
            tvFeedbackSub.text = if (detail.isNotBlank()) "$detail  •  $nowTime" else "وقت الإنجاز: $nowTime"
            tvStatusBar.text = if (success) "✅ $title" else "❌ $title"

            cardFeedback.alpha = 0.5f
            cardFeedback.scaleX = 0.98f
            cardFeedback.scaleY = 0.98f
            cardFeedback.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(260)
                .start()
        }
        if (soundEnabled) {
            playFeedbackTone(success)
        }
    }

    private fun playFeedbackTone(success: Boolean) {
        netExec.execute {
            var tg: ToneGenerator? = null
            try {
                tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
                if (success) {
                    tg.startTone(ToneGenerator.TONE_PROP_ACK, 220)
                } else {
                    tg.startTone(ToneGenerator.TONE_PROP_NACK, 280)
                }
                Thread.sleep(320)
            } catch (_: Throwable) {
            } finally {
                try {
                    tg?.release()
                } catch (_: Throwable) {
                }
            }
        }
    }

    // ==========================================================
    // UI Construction (Modern Dark Trading Terminal, RTL)
    // ==========================================================
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.parseColor(COL_BG))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top Header Surface
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(COL_HEADER))
            setPadding(dp(14), dp(12), dp(14), dp(10))
        }
        headerView = header

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvPcHeader = TextView(this).apply {
            text = "SMC Phone Pro"
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvChannelBadge = TextView(this).apply {
            text = "جاري الربط..."
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(8), 0, dp(8), 0)
        }
        btnSoundToggle = MaterialButton(this).apply {
            text = if (soundEnabled) "🔊" else "🔇"
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            setBackgroundColor(Color.parseColor(COL_SURFACE))
            cornerRadius = dp(8)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), dp(4), dp(10), dp(4))
            textSize = 13f
            setOnClickListener {
                soundEnabled = !soundEnabled
                savePrefs()
                text = if (soundEnabled) "🔊" else "🔇"
                toast(if (soundEnabled) "تم تفعيل التنبيه الصوتي" else "تم كتم التنبيه الصوتي")
                if (soundEnabled) playFeedbackTone(true)
            }
        }
        topRow.addView(tvPcHeader)
        topRow.addView(tvChannelBadge)
        topRow.addView(btnSoundToggle)
        header.addView(topRow)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        tvMt5Status = TextView(this).apply {
            text = "● MT5 غير متصل"
            setTextColor(Color.parseColor("#FCA5A5"))
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvLivePrice = TextView(this).apply {
            text = "—"
            setTextColor(Color.parseColor(COL_ACCENT_CYAN))
            textSize = 13f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        }
        statusRow.addView(tvMt5Status)
        statusRow.addView(tvLivePrice)
        header.addView(statusRow)

        val barRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        progressBusy = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
            visibility = View.GONE
            setPadding(0, 0, dp(6), 0)
        }
        tvStatusBar = TextView(this).apply {
            text = "متصل تلقائياً عبر الشبكة المحلية أو Firebase"
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
        }
        barRow.addView(progressBusy)
        barRow.addView(tvStatusBar)
        header.addView(barRow)

        // Prominent Visual Completion Banner (updates + sound on every action)
        cardFeedback = MaterialCardView(this).apply {
            visibility = View.GONE
            radius = dp(10).toFloat()
            cardElevation = dp(2).toFloat()
            strokeWidth = dp(1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
            setOnClickListener { visibility = View.GONE }
        }
        val fbInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        tvFeedbackTitle = TextView(this).apply {
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
        }
        tvFeedbackSub = TextView(this).apply {
            textSize = 11f
            setPadding(0, dp(2), 0, 0)
        }
        fbInner.addView(tvFeedbackTitle)
        fbInner.addView(tvFeedbackSub)
        cardFeedback.addView(fbInner)
        header.addView(cardFeedback)

        root.addView(header)

        // Hairline Divider
        headerDividerView = View(this).apply {
            setBackgroundColor(Color.parseColor("#1E293B"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }
        root.addView(headerDividerView)

        // Modern Dark Tabs
        tabLayout = TabLayout(this).apply {
            tabMode = TabLayout.MODE_SCROLLABLE
            setBackgroundColor(Color.parseColor(COL_HEADER))
            setSelectedTabIndicatorColor(Color.parseColor(COL_ACCENT_CYAN))
            setSelectedTabIndicatorHeight(dp(3))
            setTabTextColors(Color.parseColor("#94A3B8"), Color.parseColor("#F8FAFC"))
        }
        val tabTitles = listOf("التحكم", "📈 الرسم البياني", "الأوامر", "البيانات", "الملف txt", "التحليل", "🔔 التنبيهات", "السجل والربط", "🎬 YT Macro", "📦 الأوامر والدمج")
        tabTitles.forEach { title -> tabLayout.addTab(tabLayout.newTab().setText(title)) }
        root.addView(tabLayout)

        // Content Frame
        val contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val t0 = buildControlTab()
        val t1 = buildChartTab()
        val t2 = buildPromptsTab()
        val t3 = buildDataTab()
        val t4 = buildFileTab()
        val t5 = buildAnswerTab()
        val t6 = buildAlertsTab()
        val t7 = buildLogBridgeTab()
        val t8 = buildYtMacroTab()
        val t9 = buildMergeShareTab()
        tabContainers.addAll(listOf(t0, t1, t2, t3, t4, t5, t6, t7, t8, t9))
        tabContainers.forEachIndexed { idx, view ->
            view.visibility = if (idx == 0) View.VISIBLE else View.GONE
            contentHost.addView(view)
        }
        root.addView(contentHost)

        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                tabContainers.forEachIndexed { idx, v ->
                    v.visibility = if (idx == tab.position) View.VISIBLE else View.GONE
                }
                if (tab.position == TAB_CHART) {
                    if (chartBars.isEmpty() && lastSnap?.optBoolean("chart_active", false) == true) {
                        pullContentAsync("chart", saveToDownloads = false)
                    }
                    if (watchPlans.isEmpty()) {
                        pullContentAsync("watch", saveToDownloads = false)
                    }
                } else if (tab.position == TAB_ALERTS) {
                    pullContentAsync("alerts", saveToDownloads = false)
                    pullContentAsync("watch", saveToDownloads = false)
                } else if (tab.position == TAB_YTMACRO) {
                    refreshYtMacroStatus()
                } else if (tab.position == TAB_MERGE_SHARE) {
                    refreshMergeShareUi()
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })

        setContentView(root)
    }

    private fun card(parent: LinearLayout, title: String): LinearLayout {
        val c = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(Color.parseColor(COL_CARD))
            strokeColor = Color.parseColor("#1E293B")
            strokeWidth = dp(1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(12)) }
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        if (title.isNotEmpty()) {
            inner.addView(TextView(this).apply {
                text = title
                setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, dp(10))
            })
        }
        c.addView(inner)
        parent.addView(c)
        return inner
    }

    private fun makeBtn(label: String, bgHex: String, textHex: String = "#FFFFFF", onClick: () -> Unit): MaterialButton {
        return MaterialButton(this).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            setBackgroundColor(Color.parseColor(bgHex))
            cornerRadius = dp(10)
            textSize = 13f
            isAllCaps = false
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
        }
    }

    private fun styleEditText(et: EditText): EditText {
        return et.apply {
            setBackgroundColor(Color.parseColor(COL_SURFACE))
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            setHintTextColor(Color.parseColor("#64748B"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            textSize = 13f
        }
    }

    private fun labelRow(parent: LinearLayout, label: String): Spinner {
        parent.addView(TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, dp(6), 0, dp(4))
        })
        val sp = Spinner(this).apply {
            setBackgroundColor(Color.parseColor(COL_SURFACE))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(8)) }
        }
        parent.addView(sp)
        return sp
    }

    private fun setSpinnerItems(sp: Spinner, items: List<String>, selected: String? = null) {
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
                v.textSize = 13f
                v.setPadding(dp(8), dp(6), dp(8), dp(6))
                return v
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getDropDownView(position, convertView, parent) as TextView
                v.setBackgroundColor(Color.parseColor(COL_SURFACE))
                v.setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
                v.textSize = 14f
                v.setPadding(dp(12), dp(10), dp(12), dp(10))
                return v
            }
        }
        sp.adapter = adapter
        if (!selected.isNullOrBlank()) {
            val idx = items.indexOf(selected)
            if (idx >= 0) sp.setSelection(idx, false)
        }
    }

    // ---------- Tab 0: Control ----------
    private fun buildControlTab(): View {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(24))
        }

        // Card 1: MT5 & Symbol
        val c1 = card(box, "1) منصة MT5 والرمز")
        btnConnect = makeBtn("🔌 اتصال / إعادة اتصال MT5", "#0284C7") {
            pendingAsyncTask = "connect"
            sendAction("connect")
        }
        c1.addView(btnConnect)

        spSymbol = labelRow(c1, "الرمز (Symbol)")
        setSpinnerItems(spSymbol, symbolItems, "XAUUSD")
        spSymbol.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (!isSyncingUi) sendSettingsOnly()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // Card 2: Timeframes
        val c2 = card(box, "2) الفريمات")
        val tfWrap = HorizontalScrollView(this)
        val tfRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tintList = ColorStateList.valueOf(Color.parseColor(COL_ACCENT_CYAN))
        TF_NAMES.forEach { tf ->
            val cb = CheckBox(this).apply {
                text = tf
                setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
                buttonTintList = tintList
                isChecked = (tf != "D1")
                setPadding(dp(4), 0, dp(10), 0)
                setOnCheckedChangeListener { _, _ -> if (!isSyncingUi) sendSettingsOnly() }
            }
            tfChecks[tf] = cb
            tfRow.addView(cb)
        }
        tfWrap.addView(tfRow)
        c2.addView(tfWrap)

        cbChain = CheckBox(this).apply {
            text = "تحليل تلقائياً بعد الجلب"
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            buttonTintList = tintList
            setOnCheckedChangeListener { _, _ -> if (!isSyncingUi) sendSettingsOnly() }
        }
        c2.addView(cbChain)

        // Card 3: AI Providers & Models
        val c3 = card(box, "3) مزوّد التحليل و Telegram")
        spProvider = labelRow(c3, "مزوّد التحليل")
        setSpinnerItems(spProvider, providerItems, providerItems.first())
        spProvider.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!isSyncingUi) sendSettingsOnly()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        spGemModel = labelRow(c3, "موديل Gemini")
        setSpinnerItems(spGemModel, gemModelItems, gemModelItems.first())
        spGemModel.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!isSyncingUi) sendSettingsOnly()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        spClaudeModel = labelRow(c3, "موديل Claude")
        setSpinnerItems(spClaudeModel, claudeModelItems, claudeModelItems.first())
        spClaudeModel.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!isSyncingUi) sendSettingsOnly()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        spTgMode = labelRow(c3, "إرسال النتيجة لـ Telegram")
        setSpinnerItems(spTgMode, tgModeItems, tgModeItems.first())
        spTgMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!isSyncingUi) sendSettingsOnly()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        btnModels = makeBtn("🔄 تحديث قوائم الموديلات", "#334155") {
            sendAction("models", completionLabel = "تحديث قوائم الموديلات")
        }
        c3.addView(btnModels)

        // Card 4: Action Buttons
        val c4 = card(box, "4) أزرار التنفيذ والرسم البياني وإرسال الملفات")
        btnWorkflowDownload = makeBtn("⚡ جلب البيانات وإنشاء ملف (.txt) والانتقال للملف", "#10B981") {
            runFetchCreateAndDownloadWorkflow()
        }.apply {
            textSize = 14f
            setPadding(dp(14), dp(13), dp(14), dp(13))
        }
        btnOpenChartQuick = makeBtn("📈 فتح الرسم البياني المباشر (تحديث كل 1د)", "#0EA5E9") {
            tabLayout.getTabAt(TAB_CHART)?.select()
            startChartStreaming()
        }
        btnFetch = makeBtn("📥 جلب البيانات الحية", "#0369A1") {
            pendingAsyncTask = "fetch"
            sendAction("fetch", collectParams(), pullContentAfter = "data")
        }
        btnMakeFile = makeBtn("📄 إنشاء الملف فقط (.txt) وفتحه", "#2563EB") {
            sendAction("make_file", collectParams(), pullContentAfter = "file", completionLabel = "إنشاء ملف الطلب (.txt)")
        }
        btnReceiveFile = makeBtn("⬇️ استلام الملف إلى الهاتف وحفظه", "#059669") {
            pullContentAndSaveFile()
        }
        btnMakeFileInternalGemini = makeBtn("✨ إنشاء ملف ومشاركته مع جيمناي الداخلي", "#0D9488") {
            runInternalGeminiWorkflow(createFileFirst = true)
        }
        btnAnalyzeInternalGemini = makeBtn("🤖 تحليل الملف الحالي بجيمناي الداخلي", "#0F766E") {
            runInternalGeminiWorkflow(createFileFirst = false)
        }
        btnAi = makeBtn("🤖 إنشاء الملف وإرساله للمزوّد", "#4F46E5") {
            pendingAsyncTask = "ai"
            sendAction("ai", collectParams(), pullContentAfter = "answer")
        }
        btnFetchAi = makeBtn("⚡ جلب + تحليل", "#7C3AED") {
            pendingAsyncTask = "fetch_ai"
            sendAction("fetch_ai", collectParams(), pullContentAfter = "answer")
        }
        btnTgAnswer = makeBtn("📨 إرسال النتيجة إلى Telegram", "#0284C7") {
            sendAction("tg_answer", completionLabel = "إرسال النتيجة إلى Telegram")
        }
        btnTgFile = makeBtn("📎 إنشاء ملف وإرساله إلى Telegram", "#0E7490") {
            sendAction("tg_file", completionLabel = "إرسال الملف إلى Telegram")
        }
        btnSavePc = makeBtn("💾 حفظ الإعدادات على الكمبيوتر", "#334155") {
            sendAction("save", completionLabel = "حفظ الإعدادات على الكمبيوتر")
        }
        btnStop = makeBtn("⏹ إيقاف العملية الحالية", "#DC2626") {
            pendingAsyncTask = null
            waitingForInternalGemini = false
            sendAction("stop", completionLabel = "إيقاف العملية الحالية")
        }

        listOf(
            btnWorkflowDownload, btnOpenChartQuick, btnFetch, btnMakeFile, btnReceiveFile,
            btnMakeFileInternalGemini, btnAnalyzeInternalGemini,
            btnAi, btnFetchAi, btnTgAnswer, btnTgFile, btnSavePc, btnStop
        ).forEach { c4.addView(it) }

        scroll.addView(box)
        return scroll
    }

    // ---------- Tab 1: Live Interactive Candlestick Chart ----------
    private fun buildChartTab(): View {
        chartTabScroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        chartTabRoot = root

        chartCtrlContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Start / Stop / Refresh row
        val ctrlRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnChartStart = makeBtn("📈 عرض الشارت", "#059669") {
            startChartStreaming()
        }
        btnChartStop = makeBtn("⏹ إيقاف العرض", "#DC2626") {
            stopChartStreaming()
        }
        val bRefreshNow = makeBtn("🔄 تحديث", "#0284C7") {
            if (!chartStreaming) {
                startChartStreaming()
            } else {
                chartCountdownSec = CHART_REFRESH_SEC
                refreshChartFromPc(silent = false)
            }
        }
        listOf(btnChartStart, btnChartStop, bRefreshNow).forEach { b ->
            b.textSize = 11f
            b.setPadding(dp(6), dp(6), dp(6), dp(6))
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), dp(6))
            }
            ctrlRow.addView(b)
        }
        chartCtrlContainer.addView(ctrlRow)

        // All Timeframes Switcher (M1..D1)
        val tfScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 0, 0, dp(6))
            }
        }
        val tfRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        TF_NAMES.forEach { tf ->
            val b = MaterialButton(this).apply {
                text = tf
                textSize = 12f
                isAllCaps = false
                cornerRadius = dp(8)
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener { switchChartTimeframe(tf) }
            }
            chartTfButtons[tf] = b
            tfRow.addView(b)
        }
        tfScroll.addView(tfRow)
        chartCtrlContainer.addView(tfScroll)

        // Zoom + Auto-Scale + Reset + Fullscreen Row
        val zoomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bZoomIn = makeBtn("🔍+", COL_SURFACE) { chartView.zoomBy(1.25f) }
        val bZoomOut = makeBtn("🔍-", COL_SURFACE) { chartView.zoomBy(0.8f) }
        btnAutoScale = makeBtn("⇕ تلقائي", COL_SURFACE) { chartView.resetPriceScale() }
        val bReset = makeBtn("↺ أحدث", COL_SURFACE) { chartView.resetView() }
        btnFullscreenChart = makeBtn("⛶ ملء الشاشة", "#0F766E") { setChartFullscreen(true) }
        listOf(bZoomIn, bZoomOut, btnAutoScale, bReset, btnFullscreenChart).forEach { b ->
            b.textSize = 11f
            b.setPadding(dp(4), dp(6), dp(4), dp(6))
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), dp(6))
            }
            zoomRow.addView(b)
        }
        chartCtrlContainer.addView(zoomRow)

        // Smart Trade Watcher + Show/Hide Watch Trades + Alerts Quick Bar
        val watchActionBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnWatchToggle = makeBtn("🎯 المراقب الذكي", "#7C3AED") {
            setWatchPanelOpen(!watchPanelVisible)
        }.apply {
            textSize = 11f
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                setMargins(dp(2), 0, dp(2), dp(6))
            }
        }
        btnWatchChartVis = makeBtn("👁 صفقات المراقب", "#0F766E") {
            toggleWatchTradesOnChart()
        }.apply {
            textSize = 11f
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                setMargins(dp(2), 0, dp(2), dp(6))
            }
        }
        val bGoAlerts = makeBtn("🔔 التنبيهات", "#B45309") {
            tabLayout.getTabAt(TAB_ALERTS)?.select()
        }.apply {
            textSize = 11f
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply {
                setMargins(dp(2), 0, dp(2), dp(6))
            }
        }
        watchActionBar.addView(btnWatchToggle)
        watchActionBar.addView(btnWatchChartVis)
        watchActionBar.addView(bGoAlerts)
        chartCtrlContainer.addView(watchActionBar)

        // MT5 Indicators Toolbar (Fetch MT5 list + Upload MQ5/EX5 + Add + Show/Hide + Remove)
        val indCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(COL_CARD))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 0, 0, dp(6))
            }
        }
        val indPickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnFetchIndicators = makeBtn("🔄 جلب", "#0369A1") {
            sendAction("fetch_indicators", pullContentAfter = "lists", completionLabel = "تم جلب مؤشرات منصة MT5")
        }.apply {
            textSize = 11f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 0, dp(4), 0)
            }
        }
        spMt5Indicator = Spinner(this).apply {
            setBackgroundColor(Color.parseColor(COL_SURFACE))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(4), 0)
            }
        }
        refreshMt5IndicatorSpinner()
        btnAddIndicator = makeBtn("➕ إضافة", "#0D9488") {
            val pos = spMt5Indicator.selectedItemPosition
            if (pos in stdIndicatorItems.indices) {
                addActiveIndicator(stdIndicatorItems[pos])
            }
        }.apply {
            textSize = 11f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        indPickRow.addView(btnFetchIndicators)
        indPickRow.addView(spMt5Indicator)
        indPickRow.addView(btnAddIndicator)
        indCard.addView(indPickRow)

        // Custom MT5 Indicators Picker Row ("مؤشراتي من المنصة")
        val custIndRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(5), 0, 0)
            }
        }
        tvCustomIndCount = TextView(this).apply {
            text = "🧩 مؤشراتي:"
            setTextColor(Color.parseColor("#FBBF24"))
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, dp(4), 0)
        }
        spCustomIndicator = Spinner(this).apply {
            setBackgroundColor(Color.parseColor(COL_SURFACE))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(4), 0)
            }
        }
        btnAddCustomIndicator = makeBtn("➕ تشغيل", "#B45309") {
            val pos = spCustomIndicator.selectedItemPosition
            if (pos in customIndicatorItems.indices) {
                addActiveIndicator(customIndicatorItems[pos])
            } else {
                notifyActionCompleted(false, "لا توجد مؤشرات مخصصة", "اضغط 🔄 جلب أولاً أو ارفع ملف MQ5/EX5")
            }
        }.apply {
            textSize = 11f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        custIndRow.addView(tvCustomIndCount)
        custIndRow.addView(spCustomIndicator)
        custIndRow.addView(btnAddCustomIndicator)
        indCard.addView(custIndRow)

        btnUploadIndicator = makeBtn("📂 إضافة ملف مؤشر MT5 (.mq5 / .ex5)", "#4338CA") {
            try {
                indicatorPickerLauncher.launch(arrayOf("*/*"))
            } catch (_: Throwable) {
                notifyActionCompleted(false, "تعذر فتح منتقي الملفات")
            }
        }.apply {
            textSize = 11f
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(5), 0, 0)
            }
        }
        indCard.addView(btnUploadIndicator)

        // MT5 Chart Mirror Toolbar Row
        val mirrorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(5), 0, 0)
            }
        }
        btnMirrorToggle = makeBtn("🪞 مرآة MT5: متوقفة", "#475569") {
            mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
            mirrorOn = !mirrorOn
            updateMirrorButtonsUi()
            sendAction("mirror_toggle", pullContentAfter = "lists", completionLabel = if (mirrorOn) "تم تفعيل مرآة MT5" else "تم إيقاف مرآة MT5")
            if (mirrorOn && !chartStreaming) startChartStreaming()
        }.apply {
            textSize = 10f
            setPadding(dp(6), dp(5), dp(6), dp(5))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                setMargins(0, 0, dp(3), 0)
            }
        }
        btnMirrorShow = makeBtn("👁 المرآة: ظاهرة", "#0F766E") {
            mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
            mirrorShow = !mirrorShow
            updateMirrorButtonsUi()
            sendAction("mirror_toggle_show", pullContentAfter = "chart", completionLabel = if (mirrorShow) "إظهار مؤشرات المرآة" else "إخفاء مؤشرات المرآة")
        }.apply {
            textSize = 10f
            setPadding(dp(6), dp(5), dp(6), dp(5))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(3), 0)
            }
        }
        btnMirrorSettings = makeBtn("⚙ إعدادات المرآة", COL_SURFACE) {
            openMirrorSettingsDialog()
        }.apply {
            textSize = 10f
            setPadding(dp(6), dp(5), dp(6), dp(5))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        mirrorRow.addView(btnMirrorToggle)
        mirrorRow.addView(btnMirrorShow)
        mirrorRow.addView(btnMirrorSettings)
        indCard.addView(mirrorRow)

        tvMirrorState = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#34D399"))
            textSize = 10f
            setPadding(dp(2), dp(3), dp(2), 0)
        }
        indCard.addView(tvMirrorState)

        val chipsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(5), 0, 0)
            }
        }
        indChipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipsScroll.addView(indChipsRow)
        indCard.addView(chipsScroll)

        tvIndHint = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#FBBF24"))
            textSize = 10f
            setPadding(dp(2), dp(3), dp(2), 0)
        }
        indCard.addView(tvIndHint)

        chartCtrlContainer.addView(indCard)
        refreshMt5IndicatorSpinner()
        updateMirrorButtonsUi()
        renderIndicatorChips()

        root.addView(chartCtrlContainer)

        // Collapsible Smart Trade Watcher Panel (connected to PC AI TradeWatcher)
        watchPanelScroll = buildWatchPanelView().apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 0, 0, dp(4))
            }
        }
        root.addView(watchPanelScroll)

        // Timer & Status Bar
        tvChartTimer = TextView(this).apply {
            text = "⏹ البث متوقف — اضغط 'عرض الشارت' للنقل من الكمبيوتر"
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 11f
            setPadding(dp(4), 0, dp(4), dp(4))
        }
        root.addView(tvChartTimer)

        // OHLCV HUD Bar + Candle Close Countdown
        tvChartHud = TextView(this).apply {
            text = "اسحب للتحريك بحرية، اسحب عمود السعر للتكبير، وانقر على شمعة للمعاينة"
            setBackgroundColor(Color.parseColor(COL_CARD))
            setTextColor(Color.parseColor(COL_ACCENT_CYAN))
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        root.addView(tvChartHud)

        // Interactive Candlestick Canvas Card (supports Fullscreen Top Bar HUD cleanly)
        chartCard = MaterialCardView(this).apply {
            radius = dp(12).toFloat()
            strokeColor = Color.parseColor("#1E293B")
            strokeWidth = dp(1)
            setCardBackgroundColor(Color.parseColor(COL_BG))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380)).apply {
                setMargins(0, dp(6), 0, 0)
            }
        }
        val chartInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // Sleek Fullscreen Top HUD Bar (hidden outside fullscreen)
        chartFsTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(8), dp(5), dp(8), dp(5))
            visibility = View.GONE
        }
        val btnFsExit = makeBtn("✕ خروج", "#DC2626") {
            setChartFullscreen(false)
        }.apply {
            textSize = 11f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
        }
        tvChartFsHud = TextView(this).apply {
            text = "XAUUSD (M15)"
            setTextColor(Color.parseColor(COL_ACCENT_CYAN))
            typeface = Typeface.MONOSPACE
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(6), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnFsWatchVis = makeBtn("👁 الصفقات", "#0F766E") {
            toggleWatchTradesOnChart()
        }.apply {
            textSize = 10f
            setPadding(dp(7), dp(4), dp(7), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
        }
        btnFsAutoScale = makeBtn("⇕ تلقائي", COL_SURFACE) {
            chartView.resetPriceScale()
        }.apply {
            textSize = 10f
            setPadding(dp(7), dp(4), dp(7), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
        }
        val btnFsReset = makeBtn("↺", COL_SURFACE) {
            chartView.resetView()
        }.apply {
            textSize = 11f
            setPadding(dp(7), dp(4), dp(7), dp(4))
        }
        chartFsTopBar.addView(btnFsExit)
        chartFsTopBar.addView(tvChartFsHud)
        chartFsTopBar.addView(btnFsWatchVis)
        chartFsTopBar.addView(btnFsAutoScale)
        chartFsTopBar.addView(btnFsReset)
        chartInner.addView(chartFsTopBar)

        val chartCanvasWrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        chartView = CandleChartView(this) { bar, isHover ->
            lastInspectedBar = bar
            lastInspectedHover = isHover
            refreshChartHudText()
        }
        chartView.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        chartCanvasWrap.addView(chartView)

        btnChartOverlayFs = MaterialButton(this).apply {
            text = "⛶ ملء الشاشة"
            textSize = 11f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#CC0F766E"))
            strokeColor = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            strokeWidth = dp(1)
            cornerRadius = dp(8)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.RIGHT
                setMargins(dp(8), dp(8), dp(74), dp(8))
            }
            setOnClickListener { setChartFullscreen(true) }
        }
        chartCanvasWrap.addView(btnChartOverlayFs)

        chartInner.addView(chartCanvasWrap)
        chartCard.addView(chartInner)
        root.addView(chartCard)

        chartTabScroll.addView(root)
        return chartTabScroll
    }

    private fun buildWatchPanelView(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(10), dp(10), dp(10), dp(16))
        }

        val topHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topHdr.addView(TextView(this).apply {
            text = "🎯 المراقب الذكي (ذكاء اصطناعي — عند إغلاق شمعة M1)"
            setTextColor(Color.parseColor("#FBBF24"))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val bBackChart = makeBtn("📈 عرض الرسم", COL_SURFACE) {
            setWatchPanelOpen(false)
        }.apply {
            textSize = 11f
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        topHdr.addView(bBackChart)
        box.addView(topHdr)

        tvWatchStatus = TextView(this).apply {
            text = watchStatusText
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, dp(4), 0, dp(4))
        }
        box.addView(tvWatchStatus)

        tvWatchRemoteMsg = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#34D399"))
            textSize = 11f
            setPadding(0, 0, 0, dp(6))
        }
        box.addView(tvWatchRemoteMsg)

        // Controls Row: Start/Stop + Telegram + Test + Clear Done
        val rCtrl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnWatchRunStop = makeBtn("▶ تشغيل المراقب", "#2563EB") {
            val act = if (watchRunning) "watch_stop" else "watch_start"
            sendAction(act, pullContentAfter = "watch", completionLabel = if (watchRunning) "إيقاف المراقب الذكي" else "تشغيل المراقب الذكي")
        }.apply {
            textSize = 11f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply {
                setMargins(dp(2), 0, dp(2), dp(6))
            }
        }
        val bTest = makeBtn("🔔 اختبار", COL_SURFACE) {
            sendAction("watch_test", pullContentAfter = "alerts", completionLabel = "تم إرسال تنبيه تجريبي")
        }.apply {
            textSize = 11f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply {
                setMargins(dp(2), 0, dp(2), dp(6))
            }
        }
        val bClearDone = makeBtn("🧹 مسح المنتهية", COL_SURFACE) {
            sendAction("watch_clear_done", pullContentAfter = "watch", completionLabel = "تم مسح الصفقات المنتهية")
        }.apply {
            textSize = 11f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), dp(6))
            }
        }
        rCtrl.addView(btnWatchRunStop)
        rCtrl.addView(bTest)
        rCtrl.addView(bClearDone)
        box.addView(rCtrl)

        cbWatchTg = CheckBox(this).apply {
            text = "📨 إرسال تنبيهات المراقب إلى Telegram تلقائياً"
            isChecked = watchTgEnabled
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            buttonTintList = ColorStateList.valueOf(Color.parseColor(COL_ACCENT_CYAN))
            textSize = 12f
            setOnCheckedChangeListener { _, isChecked ->
                if (!isSyncingUi) {
                    watchTgEnabled = isChecked
                    sendAction("watch_set_tg", JSONObject().put("enabled", isChecked), quiet = true, pullContentAfter = "watch")
                }
            }
        }
        box.addView(cbWatchTg)

        // Add New Plan Form Card
        val formCard = card(box, "➕ إضافة صفقة / شروط مراقبة جديدة")
        val quickPasteRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bPasteAns = makeBtn("📋 لصق آخر تحليل", "#0F766E") {
            if (answerText.isBlank()) {
                notifyActionCompleted(false, "لا توجد نتيجة تحليل للّصق")
            } else {
                etWatchText.setText(answerText)
            }
        }.apply {
            textSize = 11f
            setPadding(dp(8), dp(5), dp(8), dp(5))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, dp(4), dp(6))
            }
        }
        val bClearTxt = makeBtn("🧹 مسح النص", "#334155") {
            etWatchText.setText("")
        }.apply {
            textSize = 11f
            setPadding(dp(8), dp(5), dp(8), dp(5))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f).apply {
                setMargins(0, 0, 0, dp(6))
            }
        }
        quickPasteRow.addView(bPasteAns)
        quickPasteRow.addView(bClearTxt)
        formCard.addView(quickPasteRow)

        etWatchText = styleEditText(EditText(this)).apply {
            hint = "الصق نص التحليل أو اكتب شروطك بحرية (رفض، كسر، اختراق، إغلاق M5/M15، تغير اتجاه...)"
            minLines = 4
            maxLines = 7
            gravity = Gravity.TOP or Gravity.START
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 0, 0, dp(8))
            }
        }
        formCard.addView(etWatchText)

        val symModeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        etWatchSym = styleEditText(EditText(this)).apply {
            hint = "XAUUSD"
            setText(chartSymbol)
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f).apply {
                setMargins(0, 0, dp(6), dp(6))
            }
        }
        spWatchMode = Spinner(this).apply {
            setBackgroundColor(Color.parseColor(COL_SURFACE))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.5f).apply {
                setMargins(0, 0, 0, dp(6))
            }
        }
        setSpinnerItems(spWatchMode, WATCH_MODES, WATCH_MODES.first())
        symModeRow.addView(etWatchSym)
        symModeRow.addView(spWatchMode)
        formCard.addView(symModeRow)

        btnWatchAdd = makeBtn("➕ تحليل النص وإضافته للمراقب", "#059669") {
            submitWatchAdd()
        }
        formCard.addView(btnWatchAdd)

        // Active / Tracked Watch Plans List
        box.addView(TextView(this).apply {
            text = "📋 الصفقات المراقَبة:"
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(2), dp(4), dp(2), dp(6))
        })
        watchPlansHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        box.addView(watchPlansHost)
        renderWatchPlans()

        return box
    }

    private fun setWatchPanelOpen(open: Boolean) {
        watchPanelVisible = open
        if (!::watchPanelScroll.isInitialized) return
        if (open) {
            if (etWatchSym.text.isNullOrBlank()) {
                val curSym = if (::spSymbol.isInitialized) spSymbol.selectedItem?.toString() ?: chartSymbol else chartSymbol
                etWatchSym.setText(curSym)
            }
            watchPanelScroll.visibility = View.VISIBLE
            tvChartTimer.visibility = View.GONE
            tvChartHud.visibility = View.GONE
            chartCard.visibility = View.GONE
            pullContentAsync("watch", saveToDownloads = false)
        } else {
            watchPanelScroll.visibility = View.GONE
            tvChartTimer.visibility = View.VISIBLE
            tvChartHud.visibility = View.VISIBLE
            chartCard.visibility = View.VISIBLE
        }
        updateWatchStatusViews()
    }

    private fun submitWatchAdd() {
        val txt = etWatchText.text.toString().trim()
        if (txt.isBlank()) {
            notifyActionCompleted(false, "الصق نص التحليل أو الشروط أولاً")
            return
        }
        val sym = etWatchSym.text.toString().trim().ifBlank { chartSymbol }.uppercase(Locale.US)
        val mi = spWatchMode.selectedItemPosition.coerceIn(0, WATCH_MODE_KEYS.lastIndex)
        val modeKey = WATCH_MODE_KEYS[mi]
        val params = JSONObject().apply {
            put("text", txt)
            put("symbol", sym)
            put("mode", modeKey)
            put("internal_ai_url", internalAiUrl)
        }
        tvWatchRemoteMsg.visibility = View.VISIBLE
        tvWatchRemoteMsg.text = "⏳ جاري تحليل النص وإضافته للمراقب على الكمبيوتر..."
        sendAction("watch_add", params, pullContentAfter = "watch", completionLabel = "تم إرسال الصفقة إلى المراقب الذكي")
    }

    private fun refreshMt5IndicatorSpinner() {
        val hasGroups = mt5IndicatorItems.any { it.group.isNotBlank() }
        stdIndicatorItems = if (hasGroups) {
            mt5IndicatorItems.filter { it.group != "custom" }.toMutableList()
        } else {
            mt5IndicatorItems.toMutableList()
        }
        customIndicatorItems = mt5IndicatorItems.filter { it.group == "custom" }.toMutableList()

        if (::spMt5Indicator.isInitialized) {
            val labels = stdIndicatorItems.map {
                val tag = if (it.category == "sub") "فرعي" else "رئيسي"
                "${it.name} [$tag]"
            }
            setSpinnerItems(spMt5Indicator, labels)
        }
        if (::spCustomIndicator.isInitialized) {
            if (customIndicatorItems.isEmpty()) {
                setSpinnerItems(spCustomIndicator, listOf("لا توجد مؤشرات مخصصة (اضغط جلب)"))
                if (::tvCustomIndCount.isInitialized) tvCustomIndCount.text = "🧩 مؤشراتي:"
            } else {
                setSpinnerItems(spCustomIndicator, customIndicatorItems.map { it.name })
                if (::tvCustomIndCount.isInitialized) tvCustomIndCount.text = "🧩 مؤشراتي (${customIndicatorItems.size}):"
            }
        }
    }

    private fun updateMirrorButtonsUi() {
        if (::btnMirrorToggle.isInitialized) {
            btnMirrorToggle.text = if (mirrorOn) "🪞 مرآة MT5: تعمل" else "🪞 مرآة MT5: متوقفة"
            btnMirrorToggle.setBackgroundColor(Color.parseColor(if (mirrorOn) "#047857" else "#475569"))
        }
        if (::btnMirrorShow.isInitialized) {
            btnMirrorShow.text = if (mirrorShow) "👁 المرآة: ظاهرة" else "🚫 المرآة: مخفية"
            btnMirrorShow.setBackgroundColor(Color.parseColor(if (mirrorShow) "#0F766E" else "#475569"))
        }
        if (::tvMirrorState.isInitialized) {
            if (mirrorOn && mirrorStateTxt.isNotBlank()) {
                tvMirrorState.visibility = View.VISIBLE
                tvMirrorState.text = mirrorStateTxt
            } else {
                tvMirrorState.visibility = View.GONE
            }
        }
        if (::tvIndHint.isInitialized) {
            if (indHintTxt.isNotBlank()) {
                tvIndHint.visibility = View.VISIBLE
                tvIndHint.text = indHintTxt
            } else {
                tvIndHint.visibility = View.GONE
            }
        }
    }

    private fun openMirrorSettingsDialog() {
        val sc = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(COL_HEADER))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
        }
        val topBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bAllShow = makeBtn("👁 إظهار الكل", "#0F766E") {
            mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
            mirrorObjShow = true
            mirrorCatalog.forEach { g ->
                g.vis = true
                g.bufs.forEach { it.vis = true }
            }
            renderMirrorDialogContent()
            sendAction("mirror_set_all", JSONObject().put("visible", true), pullContentAfter = "chart", completionLabel = "إظهار كل عناصر المرآة")
        }
        val bAllHide = makeBtn("🚫 إخفاء الكل", "#475569") {
            mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
            mirrorObjShow = false
            mirrorCatalog.forEach { g ->
                g.vis = false
                g.bufs.forEach { it.vis = false }
            }
            renderMirrorDialogContent()
            sendAction("mirror_set_all", JSONObject().put("visible", false), pullContentAfter = "chart", completionLabel = "إخفاء كل عناصر المرآة")
        }
        val bReset = makeBtn("♻ ضبط", "#334155") {
            mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
            mirrorObjShow = true
            MIRROR_OBJ_TYPES.forEach { (k, _) -> mirrorObjTypes[k] = true }
            sendAction("mirror_reset", pullContentAfter = "lists", completionLabel = "إعادة ضبط إعدادات المرآة")
        }
        listOf(bAllShow, bAllHide, bReset).forEach { b ->
            b.textSize = 11f
            b.setPadding(dp(6), dp(5), dp(6), dp(5))
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), dp(8))
            }
            topBtns.addView(b)
        }
        wrap.addView(topBtns)

        val host = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mirrorDialogHost = host
        wrap.addView(host)
        sc.addView(wrap)
        renderMirrorDialogContent()

        AlertDialog.Builder(this)
            .setTitle("⚙ إعدادات مرآة شارت MT5")
            .setView(sc)
            .setNegativeButton("إغلاق", null)
            .create().apply {
                setOnDismissListener { mirrorDialogHost = null }
                show()
            }
    }

    private fun showMirrorColorPickerDialog(buf: MirrorBufCfg) {
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(COL_HEADER))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val rows = MIRROR_COLOR_PALETTE.chunked(4)
        var dlg: AlertDialog? = null
        rows.forEach { rowColors ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowColors.forEach { hex ->
                val sw = MaterialButton(this).apply {
                    text = if (buf.colorHex.equals(hex, ignoreCase = true)) "✓" else ""
                    setTextColor(if (hex.equals("#FFFFFF", true) || hex.equals("#EAB308", true)) Color.BLACK else Color.WHITE)
                    setBackgroundColor(Color.parseColor(hex))
                    cornerRadius = dp(8)
                    layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    }
                    setOnClickListener {
                        mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
                        buf.colorHex = hex
                        renderMirrorDialogContent()
                        sendAction(
                            "mirror_cfg_set",
                            JSONObject().put("key", buf.key).put("field", "color").put("value", hex),
                            quiet = true,
                            pullContentAfter = "chart"
                        )
                        dlg?.dismiss()
                    }
                }
                r.addView(sw)
            }
            grid.addView(r)
        }
        dlg = AlertDialog.Builder(this)
            .setTitle("🎨 اختر لون الخط #${buf.bi}")
            .setView(grid)
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun renderMirrorDialogContent() {
        val host = mirrorDialogHost ?: return
        host.removeAllViews()
        if (!mirrorOn) {
            host.addView(TextView(this).apply {
                text = "⚠ المرآة متوقفة حالياً — فعّل «🪞 مرآة MT5» لبدء القراءة من شارت المنصة."
                setTextColor(Color.parseColor("#FBBF24"))
                textSize = 12f
                setPadding(dp(4), dp(6), dp(4), dp(8))
            })
        }
        host.addView(TextView(this).apply {
            text = "📊 مؤشرات شارت MT5"
            setTextColor(Color.parseColor(COL_ACCENT_CYAN))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(4))
        })
        if (mirrorCatalog.isEmpty()) {
            host.addView(TextView(this).apply {
                text = "لا توجد مؤشرات مقروءة بعد (أضف مؤشراً على شارت MT5 وانتظر ثوانٍ)."
                setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
                textSize = 11f
                setPadding(dp(4), dp(4), dp(4), dp(8))
            })
        } else {
            mirrorCatalog.forEach { g ->
                val gCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(Color.parseColor(COL_CARD))
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        setMargins(0, 0, 0, dp(6))
                    }
                }
                val winLbl = if (g.win == 0) "الشارت الرئيسي" else "نافذة فرعية ${g.win}"
                val cbGroup = CheckBox(this).apply {
                    text = "${g.name} ($winLbl)"
                    isChecked = g.vis
                    setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
                    buttonTintList = ColorStateList.valueOf(Color.parseColor(COL_ACCENT_CYAN))
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setOnCheckedChangeListener { _, checked ->
                        mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
                        g.vis = checked
                        sendAction(
                            "mirror_cfg_set",
                            JSONObject().put("key", g.key).put("field", "visible").put("value", checked),
                            quiet = true,
                            pullContentAfter = "chart"
                        )
                    }
                }
                gCard.addView(cbGroup)
                g.bufs.forEach { b ->
                    val bRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12), dp(2), dp(2), dp(2))
                    }
                    val cbBuf = CheckBox(this).apply {
                        text = "#${b.bi}"
                        isChecked = b.vis
                        setTextColor(Color.parseColor("#CBD5E1"))
                        buttonTintList = ColorStateList.valueOf(Color.parseColor(COL_ACCENT_CYAN))
                        textSize = 11f
                        setOnCheckedChangeListener { _, checked ->
                            mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
                            b.vis = checked
                            sendAction(
                                "mirror_cfg_set",
                                JSONObject().put("key", b.key).put("field", "visible").put("value", checked),
                                quiet = true,
                                pullContentAfter = "chart"
                            )
                        }
                    }
                    val btnCol = MaterialButton(this).apply {
                        text = "لون"
                        textSize = 10f
                        isAllCaps = false
                        setTextColor(if (b.colorHex.equals("#FFFFFF", true) || b.colorHex.equals("#EAB308", true)) Color.BLACK else Color.WHITE)
                        setBackgroundColor(try { Color.parseColor(b.colorHex) } catch (_: Throwable) { Color.parseColor("#F59E0B") })
                        cornerRadius = dp(6)
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = 0
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            setMargins(dp(4), 0, dp(4), 0)
                        }
                        setOnClickListener { showMirrorColorPickerDialog(b) }
                    }
                    val tvW = TextView(this).apply {
                        text = String.format(Locale.US, "%.1f", b.width)
                        setTextColor(Color.parseColor("#E2E8F0"))
                        typeface = Typeface.MONOSPACE
                        textSize = 11f
                        setPadding(dp(4), 0, dp(4), 0)
                    }
                    val btnWMinus = makeBtn("-", COL_SURFACE) {
                        val nw = max(0.5f, ((b.width - 0.5f) * 10f).roundToInt() / 10f)
                        mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
                        b.width = nw
                        tvW.text = String.format(Locale.US, "%.1f", nw)
                        sendAction("mirror_cfg_set", JSONObject().put("key", b.key).put("field", "width").put("value", nw.toDouble()), quiet = true, pullContentAfter = "chart")
                    }.apply {
                        textSize = 11f
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = 0
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                    }
                    val btnWPlus = makeBtn("+", COL_SURFACE) {
                        val nw = min(6.0f, ((b.width + 0.5f) * 10f).roundToInt() / 10f)
                        mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
                        b.width = nw
                        tvW.text = String.format(Locale.US, "%.1f", nw)
                        sendAction("mirror_cfg_set", JSONObject().put("key", b.key).put("field", "width").put("value", nw.toDouble()), quiet = true, pullContentAfter = "chart")
                    }.apply {
                        textSize = 11f
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = 0
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                    }
                    val btnStyle = makeBtn(b.style, "#1E293B") {
                        val nextIdx = (MIRROR_STYLE_OPTIONS.indexOf(b.style) + 1) % MIRROR_STYLE_OPTIONS.size
                        val ns = MIRROR_STYLE_OPTIONS[nextIdx]
                        mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
                        b.style = ns
                        renderMirrorDialogContent()
                        sendAction("mirror_cfg_set", JSONObject().put("key", b.key).put("field", "style").put("value", ns), quiet = true, pullContentAfter = "chart")
                    }.apply {
                        textSize = 10f
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = 0
                        setPadding(dp(7), dp(2), dp(7), dp(2))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            setMargins(dp(4), 0, 0, 0)
                        }
                    }
                    bRow.addView(cbBuf)
                    bRow.addView(btnCol)
                    bRow.addView(btnWMinus)
                    bRow.addView(tvW)
                    bRow.addView(btnWPlus)
                    bRow.addView(btnStyle)
                    gCard.addView(bRow)
                }
                host.addView(gCard)
            }
        }

        host.addView(TextView(this).apply {
            text = "🧱 كائنات شارت MT5 (خطوط / مناطق / نصوص)"
            setTextColor(Color.parseColor(COL_ACCENT_CYAN))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(4))
        })
        val oCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(COL_CARD))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val cbObjAll = CheckBox(this).apply {
            text = "إظهار كائنات MT5 على الرسم"
            isChecked = mirrorObjShow
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            buttonTintList = ColorStateList.valueOf(Color.parseColor(COL_ACCENT_CYAN))
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setOnCheckedChangeListener { _, checked ->
                mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
                mirrorObjShow = checked
                sendAction("mirror_set_obj_show", JSONObject().put("visible", checked), quiet = true, pullContentAfter = "chart")
            }
        }
        oCard.addView(cbObjAll)
        MIRROR_OBJ_TYPES.forEach { (tag, lbl) ->
            val cbType = CheckBox(this).apply {
                text = lbl
                isChecked = mirrorObjTypes[tag] ?: true
                setTextColor(Color.parseColor("#CBD5E1"))
                buttonTintList = ColorStateList.valueOf(Color.parseColor(COL_ACCENT_CYAN))
                textSize = 11f
                setPadding(dp(16), 0, 0, 0)
                setOnCheckedChangeListener { _, checked ->
                    mirrorSyncLockUntilMs = System.currentTimeMillis() + 6000L
                    mirrorObjTypes[tag] = checked
                    sendAction("mirror_set_obj_type", JSONObject().put("tag", tag).put("visible", checked), quiet = true, pullContentAfter = "chart")
                }
            }
            oCard.addView(cbType)
        }
        host.addView(oCard)
    }

    private fun renderIndicatorChips() {
        if (!::indChipsRow.isInitialized) return
        indChipsRow.removeAllViews()
        if (activeIndicators.isEmpty()) {
            indChipsRow.addView(TextView(this).apply {
                text = "لا توجد مؤشرات مضافة — اختر مؤشراً لإظهاره على المنصة واللوحة والتطبيق"
                setTextColor(Color.parseColor("#64748B"))
                textSize = 11f
            })
            return
        }
        activeIndicators.forEach { ind ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor(if (ind.visible) COL_SURFACE else "#0F172A"))
                setPadding(dp(8), dp(4), dp(6), dp(4))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 0, dp(6), 0)
                }
            }
            chip.addView(TextView(this).apply {
                text = "● "
                setTextColor(Color.parseColor(if (ind.visible) ind.colorHex else "#475569"))
                textSize = 12f
            })
            chip.addView(TextView(this).apply {
                text = ind.name
                setTextColor(Color.parseColor(if (ind.visible) COL_TEXT_PRIMARY else "#64748B"))
                textSize = 11f
                setPadding(0, 0, dp(6), 0)
            })
            val bToggle = MaterialButton(this).apply {
                text = if (ind.visible) "👁 إخفاء" else "🚫 إظهار"
                textSize = 10f
                isAllCaps = false
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#334155"))
                cornerRadius = dp(6)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                setPadding(dp(6), dp(2), dp(6), dp(2))
                setOnClickListener { toggleActiveIndicator(ind.id) }
            }
            val bRemove = MaterialButton(this).apply {
                text = "✖"
                textSize = 10f
                setTextColor(Color.parseColor("#FECACA"))
                setBackgroundColor(Color.parseColor("#7F1D1D"))
                cornerRadius = dp(6)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                setPadding(dp(6), dp(2), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(dp(4), 0, 0, 0)
                }
                setOnClickListener { removeActiveIndicator(ind.id) }
            }
            chip.addView(bToggle)
            chip.addView(bRemove)
            indChipsRow.addView(chip)
        }
    }

    private fun pushActiveIndicatorsToBridge() {
        indSyncLockUntilMs = System.currentTimeMillis() + 8000L
        renderIndicatorChips()
        if (::chartView.isInitialized) {
            chartView.setVisibilityOverrides(activeIndicators.associate { it.id to it.visible })
        }
        val arr = JSONArray()
        activeIndicators.forEach {
            arr.put(
                JSONObject().apply {
                    put("id", it.id)
                    put("name", it.name)
                    put("mt5_path", it.mt5Path)
                    put("category", it.category)
                    put("visible", it.visible)
                    put("color", it.colorHex)
                }
            )
        }
        sendAction(
            action = "indicators_set",
            params = JSONObject().put("indicators", arr),
            quiet = true,
            pullContentAfter = "chart"
        )
    }

    private fun addActiveIndicator(meta: Mt5IndicatorMeta) {
        val existingIdx = activeIndicators.indexOfFirst { it.id == meta.id }
        if (existingIdx >= 0) {
            val cur = activeIndicators[existingIdx]
            activeIndicators[existingIdx] = cur.copy(visible = true)
        } else {
            val color = INDICATOR_COLORS[activeIndicators.size % INDICATOR_COLORS.size]
            activeIndicators.add(
                ActiveIndicatorItem(
                    id = meta.id,
                    name = meta.name,
                    mt5Path = meta.mt5Path,
                    category = meta.category,
                    visible = true,
                    colorHex = color
                )
            )
        }
        pushActiveIndicatorsToBridge()
        if (!chartStreaming) startChartStreaming()
    }

    private fun toggleActiveIndicator(id: String) {
        val idx = activeIndicators.indexOfFirst { it.id == id }
        if (idx < 0) return
        val cur = activeIndicators[idx]
        activeIndicators[idx] = cur.copy(visible = !cur.visible)
        pushActiveIndicatorsToBridge()
    }

    private fun removeActiveIndicator(id: String) {
        activeIndicators.removeAll { it.id == id }
        pushActiveIndicatorsToBridge()
    }

    private fun tfSeconds(tfName: String): Long = when (tfName) {
        "M1" -> 60L
        "M5" -> 300L
        "M15" -> 900L
        "M30" -> 1800L
        "H1" -> 3600L
        "H4" -> 14400L
        "D1" -> 86400L
        else -> 900L
    }

    private fun formatCandleCountdown(): String {
        val tfSec = tfSeconds(selectedChartTf)
        val nowSec = System.currentTimeMillis() / 1000L
        val rem: Long = if (chartCloseTs > 0L) {
            val r = chartCloseTs - nowSec
            if (r < -(tfSec * 3L)) return "مغلق"
            max(0L, r)
        } else {
            if (tfSec > 3600L || chartBars.isEmpty()) return ""
            tfSec - (nowSec % tfSec)
        }
        val h = rem / 3600L
        val m = (rem % 3600L) / 60L
        val s = rem % 60L
        return if (h > 0) String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    private fun refreshChartHudText() {
        if (!::tvChartHud.isInitialized || chartBars.isEmpty()) return
        val bar = lastInspectedBar ?: chartBars.last()
        val d = chartDigits.coerceIn(0, 6)
        val fmt = "%.${d}f"
        val cd = formatCandleCountdown()
        val cdPart = if (cd.isNotEmpty()) " | ⏱ $cd" else ""
        if (lastInspectedHover) {
            val tStr = formatUnixTime(bar.timeSec, selectedChartTf)
            tvChartHud.text = "📍 $chartSymbol ($selectedChartTf) $tStr | O:${String.format(Locale.US, fmt, bar.open)} H:${String.format(Locale.US, fmt, bar.high)} L:${String.format(Locale.US, fmt, bar.low)} C:${String.format(Locale.US, fmt, bar.close)} V:${bar.vol}$cdPart"
        } else {
            val last = chartBars.last()
            tvChartHud.text = "$chartSymbol ($selectedChartTf) | O:${String.format(Locale.US, fmt, last.open)} H:${String.format(Locale.US, fmt, last.high)} L:${String.format(Locale.US, fmt, last.low)} C:${String.format(Locale.US, fmt, last.close)} | Bid:${String.format(Locale.US, fmt, chartBid)}$cdPart"
        }
        if (::tvChartFsHud.isInitialized) {
            val last = chartBars.last()
            tvChartFsHud.text = "$chartSymbol ($selectedChartTf)  Bid:${String.format(Locale.US, fmt, chartBid)}  C:${String.format(Locale.US, fmt, last.close)}$cdPart"
        }
    }

    private fun updateWatchChartVisButtons() {
        if (::btnWatchChartVis.isInitialized) {
            btnWatchChartVis.text = if (showWatchOnChart) "👁 صفقات المراقب" else "🚫 إخفاء الصفقات"
            btnWatchChartVis.setBackgroundColor(Color.parseColor(if (showWatchOnChart) "#0F766E" else COL_SURFACE))
        }
        if (::btnFsWatchVis.isInitialized) {
            btnFsWatchVis.text = if (showWatchOnChart) "👁 الصفقات" else "🚫 الصفقات"
            btnFsWatchVis.setBackgroundColor(Color.parseColor(if (showWatchOnChart) "#0F766E" else COL_SURFACE))
        }
    }

    private fun toggleWatchTradesOnChart() {
        showWatchOnChart = !showWatchOnChart
        watchChartVisLockUntilMs = System.currentTimeMillis() + 5000L
        if (::chartView.isInitialized) chartView.setShowWatchTrades(showWatchOnChart)
        updateWatchChartVisButtons()
        sendAction(
            "watch_set_chart_vis",
            JSONObject().put("show", showWatchOnChart),
            quiet = true,
            pullContentAfter = "watch"
        )
    }

    private fun setChartFullscreen(fs: Boolean) {
        if (chartFullscreen == fs) return
        if (fs && watchPanelVisible) {
            setWatchPanelOpen(false)
        }
        chartFullscreen = fs
        if (::headerView.isInitialized) headerView.visibility = if (fs) View.GONE else View.VISIBLE
        if (::headerDividerView.isInitialized) headerDividerView.visibility = if (fs) View.GONE else View.VISIBLE
        if (::tabLayout.isInitialized) tabLayout.visibility = if (fs) View.GONE else View.VISIBLE
        if (::chartCtrlContainer.isInitialized) chartCtrlContainer.visibility = if (fs) View.GONE else View.VISIBLE
        if (::tvChartTimer.isInitialized) tvChartTimer.visibility = if (fs) View.GONE else View.VISIBLE
        if (::tvChartHud.isInitialized) tvChartHud.visibility = if (fs) View.GONE else View.VISIBLE
        if (::chartFsTopBar.isInitialized) chartFsTopBar.visibility = if (fs) View.VISIBLE else View.GONE
        if (::btnChartOverlayFs.isInitialized) btnChartOverlayFs.visibility = if (fs) View.GONE else View.VISIBLE

        if (::chartTabRoot.isInitialized) {
            if (fs) {
                chartTabRoot.setPadding(0, 0, 0, 0)
                chartTabRoot.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            } else {
                chartTabRoot.setPadding(dp(10), dp(10), dp(10), dp(10))
                chartTabRoot.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        }
        if (::chartCard.isInitialized) {
            chartCard.radius = if (fs) 0f else dp(12).toFloat()
            chartCard.strokeWidth = if (fs) 0 else dp(1)
            chartCard.layoutParams = if (fs) {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                    setMargins(0, 0, 0, 0)
                }
            } else {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380)).apply {
                    setMargins(0, dp(6), 0, 0)
                }
            }
        }
        if (fs && ::chartTabScroll.isInitialized) {
            chartTabScroll.post { chartTabScroll.scrollTo(0, 0) }
        }
        try {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fs) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        } catch (_: Throwable) {
        }
        refreshChartHudText()
    }

    private fun handlePickedIndicatorUri(uri: Uri) {
        val code = normCode(pairCode)
        if (code.length < 12) {
            notifyActionCompleted(false, "رمز الربط غير مكتمل", "تحقق من تبويب السجل والربط")
            return
        }
        var displayName = ""
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) displayName = c.getString(idx) ?: ""
                }
            }
        } catch (_: Throwable) {
        }
        if (displayName.isBlank()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "CustomIndicator.mq5"
        }
        val lower = displayName.lowercase(Locale.US)
        if (!lower.endsWith(".mq5") && !lower.endsWith(".ex5")) {
            notifyActionCompleted(false, "صيغة غير مدعومة", "اختر ملف مؤشر MT5 بصيغة .mq5 أو .ex5")
            return
        }
        val bytes = try {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (_: Throwable) {
            null
        }
        if (bytes == null || bytes.isEmpty()) {
            notifyActionCompleted(false, "تعذر قراءة الملف المحدد")
            return
        }
        if (bytes.size > 2 * 1024 * 1024) {
            notifyActionCompleted(false, "حجم ملف المؤشر كبير جداً (الحد 2MB)")
            return
        }

        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        notifyActionCompleted(true, "جاري إرسال المؤشر إلى الكمبيوتر...", "$displayName (${bytes.size / 1024} KB)")

        netExec.execute {
            try {
                val res: JSONObject = if (b64.length <= 22000 || activeChannel == "local") {
                    executeRemoteAction(
                        code,
                        "upload_indicator",
                        JSONObject().put("filename", displayName).put("data_b64", b64)
                    )
                } else {
                    val chunkSize = 20000
                    val totalChunks = (b64.length + chunkSize - 1) / chunkSize
                    val uploadId = "ind_${System.currentTimeMillis()}"
                    var lastRes = JSONObject().put("ok", true)
                    for (ci in 0 until totalChunks) {
                        val sIdx = ci * chunkSize
                        val eIdx = min(b64.length, sIdx + chunkSize)
                        val chunkStr = b64.substring(sIdx, eIdx)
                        val cp = JSONObject()
                            .put("upload_id", uploadId)
                            .put("chunk_idx", ci)
                            .put("total_chunks", totalChunks)
                            .put("filename", displayName)
                            .put("data_b64", chunkStr)
                        lastRes = executeRemoteAction(code, "upload_indicator_chunk", cp)
                        if (!lastRes.optBoolean("ok", false)) break
                    }
                    lastRes
                }

                if (!res.optBoolean("ok", false)) {
                    notifyActionCompleted(
                        false,
                        "تعذر إضافة ملف المؤشر",
                        res.optString("error", "تحقق من اتصال الكمبيوتر وMT5")
                    )
                    return@execute
                }
                Thread.sleep(900)
                pullContentBlocking("lists", saveToDownloads = false)
                mainHandler.post {
                    if (!chartStreaming) startChartStreaming()
                }
                pullContentBlocking("chart", saveToDownloads = false)
                notifyActionCompleted(true, "تمت إضافة وتشغيل المؤشر على المنصة والشارت", displayName)
            } catch (e: Throwable) {
                notifyActionCompleted(false, "خطأ في رفع المؤشر", e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun startChartStreaming() {
        chartStreaming = true
        chartCountdownSec = CHART_REFRESH_SEC
        mainHandler.removeCallbacks(chartTickRunnable)
        mainHandler.postDelayed(chartTickRunnable, 1000)
        updateChartControlsUi()
        tvChartTimer.text = "🟢 جاري جلب الرسم البياني ($selectedChartTf) من الكمبيوتر..."
        sendAction(
            action = "chart_start",
            params = JSONObject().put("tf", selectedChartTf),
            pullContentAfter = "chart",
            completionLabel = "تشغيل الرسم البياني المباشر ($selectedChartTf)"
        )
    }

    private fun stopChartStreaming() {
        chartStreaming = false
        mainHandler.removeCallbacks(chartTickRunnable)
        updateChartControlsUi()
        tvChartTimer.text = "⏹ تم إيقاف عرض الرسم البياني — لا يتم نقل أي بيانات (توفير الاستهلاك)"
        sendAction(
            action = "chart_stop",
            completionLabel = "إيقاف عرض الرسم البياني وتوفير الاستهلاك"
        )
    }

    private fun switchChartTimeframe(tf: String) {
        if (!TF_NAMES.contains(tf)) return
        selectedChartTf = tf
        savePrefs()
        updateChartControlsUi()
        if (chartStreaming) {
            chartCountdownSec = CHART_REFRESH_SEC
            sendAction(
                action = "chart_tf",
                params = JSONObject().put("tf", tf),
                pullContentAfter = "chart",
                completionLabel = "تغيير فريم الرسم البياني إلى $tf"
            )
        } else {
            startChartStreaming()
        }
    }

    private fun refreshChartFromPc(silent: Boolean) {
        sendAction(
            action = "chart_refresh",
            params = JSONObject().put("tf", selectedChartTf),
            quiet = silent,
            pullContentAfter = "chart",
            completionLabel = if (silent) null else "تحديث الرسم البياني ($selectedChartTf)"
        )
    }

    private fun updateChartControlsUi() {
        if (!::btnChartStart.isInitialized) return
        btnChartStart.isEnabled = !chartStreaming
        btnChartStart.alpha = if (chartStreaming) 0.55f else 1f
        btnChartStop.isEnabled = chartStreaming
        btnChartStop.alpha = if (chartStreaming) 1f else 0.55f

        chartTfButtons.forEach { (tf, btn) ->
            val active = (tf == selectedChartTf)
            btn.setBackgroundColor(Color.parseColor(if (active) "#0284C7" else COL_SURFACE))
            btn.setTextColor(Color.parseColor(if (active) "#FFFFFF" else COL_TEXT_SECONDARY))
        }
        if (chartStreaming) {
            tvChartTimer.text = "🟢 بث مباشر • التحديث التلقائي كل 1 دقيقة (المتبقي: ${chartCountdownSec}ث)"
        }
    }

    // ---------- Tab 2: Prompts ----------
    private fun buildPromptsTab(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        spPreset = labelRow(box, "أوامر جاهزة لإضافتها")
        setSpinnerItems(spPreset, listOf("اختر أمراً جاهزاً...") + presetItems)

        val rowBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bAdd = makeBtn("➕ إضافة", "#334155") {
            val p = spPreset.selectedItem?.toString() ?: ""
            if (p.isNotBlank() && !p.startsWith("اختر")) {
                val cur = etPrompt.text.toString().trimEnd()
                etPrompt.setText(if (cur.isEmpty()) p else "$cur\n$p")
                notifyActionCompleted(true, "تمت إضافة الأمر الجاهز")
            }
        }
        val bSavePrompt = makeBtn("💾 حفظ الأوامر", "#059669") {
            sendAction("set_prompt", JSONObject().put("text", etPrompt.text.toString()), completionLabel = "حفظ الأوامر الافتراضية")
        }
        val bResetPrompt = makeBtn("↩ استعادة", "#475569") {
            sendAction("reset_prompt", pullContentAfter = "prompt", completionLabel = "استعادة الأوامر الأصلية")
        }
        listOf(bAdd, bSavePrompt, bResetPrompt).forEach { b ->
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), dp(6))
            }
            rowBtns.addView(b)
        }
        box.addView(rowBtns)

        box.addView(makeBtn("📋 إضافة شرط التعليمة الجاهزة للنسخ (Code Block) وحفظه", "#B45309") {
            val cur = etPrompt.text.toString().trimEnd()
            val updated = if (cur.contains("Code Block")) cur else (if (cur.isEmpty()) COPY_BLOCK_PRESET else "$cur\n$COPY_BLOCK_PRESET")
            etPrompt.setText(updated)
            sendAction("set_prompt", JSONObject().put("text", updated), completionLabel = "تم حفظ تنسيق التعليمة الجاهزة للنسخ")
        })

        etPrompt = styleEditText(EditText(this)).apply {
            gravity = Gravity.TOP or Gravity.START
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        box.addView(etPrompt)
        return box
    }

    // ---------- Tab 3: Data ----------
    private fun buildDataTab(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val b1 = makeBtn("📥 جلب البيانات الحية", "#0369A1") {
            pendingAsyncTask = "fetch"
            sendAction("fetch", collectParams(), pullContentAfter = "data")
        }
        val b2 = makeBtn("🔄 سحب أحدث بيانات", "#334155") {
            pullContentAsync("data", saveToDownloads = false, notifyLabel = "تحديث عرض البيانات الحية")
        }
        val b3 = makeBtn("📋 نسخ", "#475569") { copyText("البيانات", dataText) }
        listOf(b1, b2, b3).forEach { b ->
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), dp(6))
            }
            row.addView(b)
        }
        box.addView(row)

        val sc = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(COL_CARD))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        tvDataContent = TextView(this).apply {
            text = "لا توجد بيانات مجلوبة بعد — اضغط 'جلب البيانات الحية'."
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
            typeface = Typeface.MONOSPACE
            textSize = 12f
        }
        sc.addView(tvDataContent)
        box.addView(sc)
        return box
    }

    // ---------- Tab 4: File (.txt) ----------
    private fun buildFileTab(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        tvFileNameLabel = TextView(this).apply {
            text = "الملف الحالي: لا يوجد"
            setTextColor(Color.parseColor(COL_ACCENT_CYAN))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
        }
        box.addView(tvFileNameLabel)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bCreate = makeBtn("📄 إنشاء الملف", "#2563EB") {
            sendAction("make_file", collectParams(), pullContentAfter = "file", completionLabel = "إنشاء ملف الطلب (.txt)")
        }
        val bPullSave = makeBtn("⬇️ استلام وحفظ للهاتف", "#059669") {
            pullContentAndSaveFile()
        }
        val bShare = makeBtn("📤 مشاركة", "#334155") {
            shareFileText()
        }
        listOf(bCreate, bPullSave, bShare).forEach { b ->
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), dp(6))
            }
            row.addView(b)
        }
        box.addView(row)
        box.addView(makeBtn("✨ إنشاء ملف ومشاركته مع جيمناي الداخلي", "#10B981") {
            runInternalGeminiWorkflow(createFileFirst = true)
        })

        val sc = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(COL_CARD))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        tvFileContent = TextView(this).apply {
            text = "لم يتم إنشاء أو استلام ملف بعد."
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
            typeface = Typeface.MONOSPACE
            textSize = 12f
        }
        sc.addView(tvFileContent)
        box.addView(sc)
        return box
    }

    // ---------- Tab 5: Answer ----------
    private fun buildAnswerTab(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        tvAnswerLabel = TextView(this).apply {
            text = "نتيجة التحليل"
            setTextColor(Color.parseColor(COL_ACCENT_CYAN))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
        }
        box.addView(tvAnswerLabel)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bCopy = makeBtn("📋 نسخ النتيجة", "#334155") { copyText("النتيجة", answerText) }
        val bTg = makeBtn("📨 إرسال لـ Telegram", "#0284C7") {
            sendAction("tg_answer", completionLabel = "إرسال النتيجة إلى Telegram")
        }
        val bShare = makeBtn("📤 مشاركة", "#0F766E") { sharePlainText(answerText, "نتيجة تحليل SMC") }
        listOf(bCopy, bTg, bShare).forEach { b ->
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), dp(6))
            }
            row.addView(b)
        }
        box.addView(row)
        box.addView(makeBtn("✨ إنشاء ملف ومشاركته مع جيمناي الداخلي الآن", "#10B981") {
            runInternalGeminiWorkflow(createFileFirst = true)
        })

        val sc = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(COL_CARD))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        tvAnswerContent = TextView(this).apply {
            text = "لا توجد نتيجة تحليل بعد."
            setTextColor(Color.parseColor("#F1F5F9"))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
            textSize = 14f
        }
        sc.addView(tvAnswerContent)
        box.addView(sc)
        return box
    }

    // ---------- Tab 6: Smart Alerts Screen ----------
    private fun buildAlertsTab(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val topCard = card(box, "🔔 تنبيهات المراقب الذكي (alerts)")
        tvAlertsSummary = TextView(this).apply {
            text = "متصل بسجل التنبيهات الفورية من الكمبيوتر و Firebase"
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, 0, 0, dp(8))
        }
        topCard.addView(tvAlertsSummary)

        val rowBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bOpenWatcher = makeBtn("🎯 فتح المراقب الذكي", "#7C3AED") {
            tabLayout.getTabAt(TAB_CHART)?.select()
            setWatchPanelOpen(true)
        }
        val bTestAlert = makeBtn("🔔 اختبار التنبيه", "#0284C7") {
            sendAction("watch_test", pullContentAfter = "alerts", completionLabel = "تم إرسال تنبيه تجريبي")
        }
        val bClearAlerts = makeBtn("🧹 مسح الكل", "#334155") {
            sendAction("watch_clear_alerts", pullContentAfter = "alerts", completionLabel = "تم مسح سجل التنبيهات")
        }
        listOf(bOpenWatcher, bTestAlert, bClearAlerts).forEach { b ->
            b.textSize = 11f
            b.setPadding(dp(8), dp(6), dp(8), dp(6))
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            rowBtns.addView(b)
        }
        topCard.addView(rowBtns)

        val sc = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        alertsListHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        sc.addView(alertsListHost)
        box.addView(sc)
        renderAlertsList()
        return box
    }

    // ---------- Tab 7: Log & Connection Settings ----------
    private fun buildLogBridgeTab(): View {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(24))
        }

        val cConn = card(box, "إعدادات الربط (تلقائي: محلي Wi-Fi + Firebase افتراضياً)")
        cConn.addView(TextView(this).apply {
            text = "رمز الربط (مشترك تلقائياً بدون إدخال يدوي)"
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, 0, 0, dp(4))
        })
        etPairCode = styleEditText(EditText(this)).apply {
            hint = DEFAULT_PAIR_CODE
            isSingleLine = true
        }
        cConn.addView(etPairCode)

        spConnMode = labelRow(cConn, "طريقة الاتصال")
        setSpinnerItems(spConnMode, MODE_LABELS, MODE_LABELS[connModeIdx])

        cConn.addView(TextView(this).apply {
            text = "عنوان المحلي اليدوي (اختياري، مثال: http://192.168.1.10:8765)"
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, dp(6), 0, dp(4))
        })
        etManualLocal = styleEditText(EditText(this)).apply {
            hint = "http://192.168.1.x:8765"
            isSingleLine = true
        }
        cConn.addView(etManualLocal)

        cConn.addView(TextView(this).apply {
            text = "رابط Firebase (مربوط افتراضياً)"
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, dp(6), 0, dp(4))
        })
        etFbUrl = styleEditText(EditText(this)).apply { isSingleLine = true }
        cConn.addView(etFbUrl)

        cConn.addView(TextView(this).apply {
            text = "مفتاح Firebase API Key / Secret"
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, dp(6), 0, dp(4))
        })
        etFbSecret = styleEditText(EditText(this)).apply {
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        cConn.addView(etFbSecret)

        cConn.addView(TextView(this).apply {
            text = "رابط جيمناي الداخلي (مربوط تلقائياً بالسيرفر)"
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, dp(6), 0, dp(4))
        })
        etInternalAiUrl = styleEditText(EditText(this)).apply {
            hint = DEFAULT_INTERNAL_AI_URL
            isSingleLine = true
        }
        cConn.addView(etInternalAiUrl)

        cConn.addView(makeBtn("💾 حفظ الإعدادات وتطبيق الربط", "#059669") {
            pairCode = etPairCode.text.toString().trim().uppercase(Locale.US).ifBlank { DEFAULT_PAIR_CODE }
            connModeIdx = spConnMode.selectedItemPosition.coerceIn(0, 2)
            manualLocalUrl = etManualLocal.text.toString().trim().trimEnd('/')
            internalAiUrl = etInternalAiUrl.text.toString().trim().ifBlank { DEFAULT_INTERNAL_AI_URL }
            fbUrl = etFbUrl.text.toString().trim().ifBlank { DEFAULT_FB_URL }
            fbSecret = etFbSecret.text.toString().trim().ifBlank { DEFAULT_FB_API_KEY }
            savePrefs()
            notifyActionCompleted(true, "تم حفظ إعدادات الربط وتطبيقها")
            if (connModeIdx != 2) scanLocalNetworkAsync(silent = false)
            pollOnce()
        })

        cConn.addView(makeBtn("🔍 مسح الشبكة المحلية (Wi-Fi) الآن", "#0284C7") {
            scanLocalNetworkAsync(silent = false)
        })

        cConn.addView(makeBtn("↩ استعادة إعدادات Firebase الافتراضية", "#334155") {
            pairCode = DEFAULT_PAIR_CODE
            fbUrl = DEFAULT_FB_URL
            fbSecret = DEFAULT_FB_API_KEY
            internalAiUrl = DEFAULT_INTERNAL_AI_URL
            connModeIdx = 0
            savePrefs()
            applyPrefsToSettingsUi()
            notifyActionCompleted(true, "تمت استعادة إعدادات Firebase الافتراضية")
        })

        tvDiagInfo = TextView(this).apply {
            text = "الحالة: في انتظار الاتصال..."
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, dp(8), 0, 0)
        }
        cConn.addView(tvDiagInfo)

        val cLog = card(box, "سجل الكمبيوتر المباشر")
        tvLogContent = TextView(this).apply {
            text = "—"
            setTextColor(Color.parseColor("#CBD5E1"))
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
        }
        cLog.addView(tvLogContent)

        scroll.addView(box)
        return scroll
    }

    // ---------- Tab 8: YT Macro Section ----------
    private fun buildYtMacroTab(): View {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(24))
        }

        val cMain = card(box, "🎬 قسم YT Macro المدمج")
        cMain.addView(TextView(this).apply {
            text = "واجهة YT Macro الكاملة مدمجة هنا داخل تطبيق SMC: فتح يوتيوب داخل التطبيق، مانع الإعلانات، الوضع التلقائي (أعلى دقة 4K + وضع عريض + لقطة شاشة)، وتسجيل وإعادة تشغيل النقرات والروابط."
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 13f
            setPadding(0, 0, 0, dp(10))
        })

        tvYtMacroStatus = TextView(this).apply {
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            textSize = 13f
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(Color.parseColor(COL_SURFACE))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
        }
        cMain.addView(tvYtMacroStatus)

        cMain.addView(makeBtn("🚀 فتح واجهة YT Macro الكاملة", "#DC2626") {
            startActivity(Intent(this, YtMacroActivity::class.java))
        })

        cMain.addView(makeBtn("⚙️ فتح إعدادات إمكانية الوصول (لتفعيل الخدمة)", "#334155") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        refreshYtMacroStatus()
        scroll.addView(box)
        return scroll
    }

    private fun refreshYtMacroStatus() {
        if (!::tvYtMacroStatus.isInitialized) return
        val serviceOn = MacroService.instance != null
        val macroCount = MacroStore.names(this).size
        val linkCount = try {
            val prefs = getSharedPreferences("ytmacro_prefs", Context.MODE_PRIVATE)
            val rawJson = prefs.getString("named_links_json", null)
            if (!rawJson.isNullOrBlank()) {
                JSONArray(rawJson).length()
            } else {
                val legacy = prefs.getString("video_links", "") ?: ""
                legacy.lines().count { it.isNotBlank() }
            }
        } catch (_: Exception) {
            0
        }
        tvYtMacroStatus.text = buildString {
            append(if (serviceOn) "خدمة إمكانية الوصول: مفعّلة ✅" else "خدمة إمكانية الوصول: غير مفعّلة ❌")
            append("\nالتسجيلات المحفوظة: $macroCount")
            append("\nالروابط المحفوظة: $linkCount")
        }
    }

    // ---------- Tab 9: Merge Prompts + Data + YT Macro Images & Share ----------
    private fun buildMergeShareTab(): View {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(24))
        }

        // Card 1: Prompts section
        val cPrompt = card(box, "1) القسم الخاص بالأوامر")
        spMergePreset = labelRow(cPrompt, "أوامر جاهزة لإضافتها")
        setSpinnerItems(spMergePreset, listOf("اختر أمراً جاهزاً...") + presetItems)

        val rowPromptBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bAddP = makeBtn("➕ إضافة", "#334155") {
            val p = spMergePreset.selectedItem?.toString() ?: ""
            if (p.isNotBlank() && !p.startsWith("اختر")) {
                val cur = etMergePrompt.text.toString().trimEnd()
                val updated = if (cur.isEmpty()) p else "$cur\n$p"
                etMergePrompt.setText(updated)
                promptText = updated
                if (::etPrompt.isInitialized) etPrompt.setText(updated)
                notifyActionCompleted(true, "تمت إضافة الأمر الجاهز")
            }
        }
        val bSaveP = makeBtn("💾 حفظ الأوامر", "#059669") {
            val updated = etMergePrompt.text.toString()
            promptText = updated
            if (::etPrompt.isInitialized) etPrompt.setText(updated)
            sendAction("set_prompt", JSONObject().put("text", updated), completionLabel = "حفظ الأوامر")
        }
        val bResetP = makeBtn("↩ استعادة", "#475569") {
            sendAction("reset_prompt", pullContentAfter = "prompt", completionLabel = "استعادة الأوامر الأصلية")
        }
        listOf(bAddP, bSaveP, bResetP).forEach { b ->
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), dp(6))
            }
            rowPromptBtns.addView(b)
        }
        cPrompt.addView(rowPromptBtns)

        cPrompt.addView(makeBtn("📋 إضافة تنسيق (Code Block) وحفظه", "#B45309") {
            val cur = etMergePrompt.text.toString().trimEnd()
            val updated = if (cur.contains("Code Block")) cur else (if (cur.isEmpty()) COPY_BLOCK_PRESET else "$cur\n$COPY_BLOCK_PRESET")
            etMergePrompt.setText(updated)
            promptText = updated
            if (::etPrompt.isInitialized) etPrompt.setText(updated)
            sendAction("set_prompt", JSONObject().put("text", updated), completionLabel = "تم حفظ تنسيق التعليمة")
        })

        etMergePrompt = styleEditText(EditText(this)).apply {
            gravity = Gravity.TOP or Gravity.START
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            textSize = 13.5f
            minLines = 5
            maxLines = 9
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hint = "اكتب أو عدّل الأوامر التي سيتم دمجها مع البيانات المجلوبة..."
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(6), 0, 0)
            }
        }
        cPrompt.addView(etMergePrompt)

        // Card 2: Fetch Data + Create File + Merge Prompts
        val cFetch = card(box, "2) جلب البيانات وإنشاء ملف ودمج الأوامر")
        cFetch.addView(TextView(this).apply {
            text = "يحفظ الأوامر أعلاه، ثم يجلب البيانات الحية من المنصة وينشئ الملف المدمج (.txt) جاهزاً للمشاركة."
            setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
            textSize = 12f
            setPadding(0, 0, 0, dp(8))
        })

        cFetch.addView(makeBtn("📥 جلب البيانات وإنشاء ملف ودمج الأوامر", "#0284C7") {
            val editedPrompt = etMergePrompt.text.toString()
            promptText = editedPrompt
            if (::etPrompt.isInitialized) etPrompt.setText(editedPrompt)
            sendAction("set_prompt", JSONObject().put("text", editedPrompt), quiet = true)
            mainHandler.postDelayed({
                pendingAsyncTask = "fetch_make_file"
                sendAction(
                    "fetch_make_file",
                    collectParams(),
                    pullContentAfter = "file",
                    completionLabel = "جلب البيانات وإنشاء الملف المدمج"
                )
            }, 250)
        })

        cFetch.addView(makeBtn("⚡ دمج الأوامر مع البيانات الحالية محلياً", "#334155") {
            mergeLocalPromptsAndData()
        })

        tvMergeFileInfo = TextView(this).apply {
            text = "الملف المدمج: لا يوجد بعد"
            setTextColor(Color.parseColor(COL_ACCENT_CYAN))
            setTypeface(typeface, Typeface.BOLD)
            textSize = 12.5f
            setPadding(0, dp(8), 0, dp(4))
        }
        cFetch.addView(tvMergeFileInfo)

        val previewScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(COL_SURFACE))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160))
        }
        tvMergeFilePreview = TextView(this).apply {
            text = "سيظهر هنا محتوى الملف المدمج (الأوامر + البيانات)..."
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextIsSelectable(true)
        }
        previewScroll.addView(tvMergeFilePreview)
        cFetch.addView(previewScroll)

        // Card 3: Merge File with YT Macro Screenshots & Share
        val cShare = card(box, "3) دمج الملف مع صور YT Macro ومشاركتها")
        tvMergeShotsSummary = TextView(this).apply {
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            textSize = 13f
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(Color.parseColor(COL_SURFACE))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
        }
        cShare.addView(tvMergeShotsSummary)

        cShare.addView(makeBtn("📤 دمج الملف مع صور YT Macro ومشاركتها", "#059669") {
            shareMergedFileWithYtMacroImages()
        })

        val rowShotsActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bRefreshShots = makeBtn("🔄 تحديث الصور", "#334155") {
            refreshMergeShareUi()
        }
        val bClearShots = makeBtn("🗑️ مسح قائمة الصور", "#B91C1C") {
            ScreenshotSaver.clearCapturedShots(this)
            refreshMergeShareUi()
            notifyActionCompleted(true, "تم مسح قائمة صور YT Macro")
        }
        listOf(bRefreshShots, bClearShots).forEach { b ->
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), dp(4), dp(3), 0)
            }
            rowShotsActions.addView(b)
        }
        cShare.addView(rowShotsActions)

        refreshMergeShareUi()
        scroll.addView(box)
        return scroll
    }

    private fun mergeLocalPromptsAndData() {
        val p = if (::etMergePrompt.isInitialized) etMergePrompt.text.toString().trim() else promptText.trim()
        val d = dataText.trim()
        if (p.isEmpty() && d.isEmpty()) {
            notifyActionCompleted(false, "لا توجد أوامر أو بيانات للدمج", "اكتب الأوامر أو اجلب البيانات أولاً")
            return
        }
        val sym = spSymbol.selectedItem?.toString() ?: "XAUUSD"
        val merged = buildString {
            if (p.isNotEmpty()) {
                append("=== الأوامر والتعليمات ===\n")
                append(p)
            }
            if (d.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append("=== البيانات المجلوبة ($sym) ===\n")
                append(d)
            }
        }
        fileName = "SMC_${sym}_merged.txt"
        fileText = merged
        if (::tvFileNameLabel.isInitialized) tvFileNameLabel.text = "الملف الحالي: $fileName"
        if (::tvFileContent.isInitialized) tvFileContent.text = fileText
        refreshMergeShareUi()
        notifyActionCompleted(true, "تم دمج الأوامر مع البيانات محلياً", "$fileName (${merged.length} حرف)")
    }

    private fun refreshMergeShareUi() {
        if (::etMergePrompt.isInitialized && !etMergePrompt.hasFocus() && promptText.isNotBlank()) {
            if (etMergePrompt.text.toString() != promptText) {
                etMergePrompt.setText(promptText)
            }
        }
        if (::tvMergeFileInfo.isInitialized && ::tvMergeFilePreview.isInitialized) {
            if (fileText.isNotBlank()) {
                tvMergeFileInfo.text = "الملف المدمج: $fileName (${fileText.length} حرف)"
                tvMergeFilePreview.text = fileText
            } else {
                tvMergeFileInfo.text = "الملف المدمج: لم يُنشأ بعد"
                tvMergeFilePreview.text = "اضغط «جلب البيانات وإنشاء ملف ودمج الأوامر» أو «دمج محلي»..."
            }
        }
        if (::tvMergeShotsSummary.isInitialized) {
            val shots = ScreenshotSaver.syncFromMediaStoreIfEmpty(this)
            tvMergeShotsSummary.text = if (shots.isEmpty()) {
                "صور YT Macro الملتقطة: 0 صورة\n(افتح تبويب YT Macro والتقط صوراً أو شغّل الوضع التلقائي)"
            } else {
                val previewNames = shots.take(4).joinToString("\n") { "• ${it.name}" }
                val more = if (shots.size > 4) "\n... (+${shots.size - 4} صور أخرى)" else ""
                "صور YT Macro الملتقطة الجاهزة للدمج: ${shots.size} صورة ✅\n$previewNames$more"
            }
        }
    }

    private fun shareMergedFileWithYtMacroImages() {
        if (fileText.isBlank() && (dataText.isNotBlank() || (::etMergePrompt.isInitialized && etMergePrompt.text.toString().isNotBlank()))) {
            mergeLocalPromptsAndData()
        }
        val shots = ScreenshotSaver.syncFromMediaStoreIfEmpty(this)
        if (fileText.isBlank() && shots.isEmpty()) {
            notifyActionCompleted(false, "لا يوجد ملف ولا صور لمشاركتها", "أنشئ الملف أو التقط صوراً من YT Macro أولاً")
            return
        }

        try {
            val shareDir = File(cacheDir, "share").apply { mkdirs() }
            shareDir.listFiles()?.forEach { old -> try { old.delete() } catch (_: Exception) {} }

            val uris = ArrayList<Uri>()
            if (fileText.isNotBlank()) {
                val safeTxtName = fileName.ifBlank { "SMC_merged.txt" }
                val txtOut = File(shareDir, safeTxtName)
                txtOut.writeText(fileText, Charsets.UTF_8)
                saveTextFileToDownloads(safeTxtName, fileText)
                val txtUri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", txtOut)
                uris.add(txtUri)
            }

            shots.forEachIndexed { idx, shot ->
                try {
                    val srcUri = Uri.parse(shot.uri)
                    val safeImgName = shot.name.ifBlank { "YTMacro_${idx + 1}.png" }
                    val imgOut = File(shareDir, "${idx + 1}_$safeImgName")
                    if (srcUri.scheme == "file" && !srcUri.path.isNullOrBlank()) {
                        File(srcUri.path!!).inputStream().use { input ->
                            FileOutputStream(imgOut).use { output -> input.copyTo(output) }
                        }
                    } else {
                        contentResolver.openInputStream(srcUri)?.use { input ->
                            FileOutputStream(imgOut).use { output -> input.copyTo(output) }
                        }
                    }
                    if (imgOut.exists() && imgOut.length() > 0) {
                        uris.add(FileProvider.getUriForFile(this, "${packageName}.fileprovider", imgOut))
                    }
                } catch (_: Exception) {
                }
            }

            if (uris.isEmpty()) {
                notifyActionCompleted(false, "تعذّر تجهيز الملفات للمشاركة")
                return
            }

            val shareIntent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = if (fileText.isNotBlank()) "text/plain" else "image/png"
                    putExtra(Intent.EXTRA_STREAM, uris[0])
                    putExtra(Intent.EXTRA_SUBJECT, fileName.ifBlank { "SMC + YT Macro" })
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                val clip = ClipData.newUri(contentResolver, "SMC + YT Macro", uris[0])
                for (i in 1 until uris.size) {
                    clip.addItem(ClipData.Item(uris[i]))
                }
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    putExtra(Intent.EXTRA_SUBJECT, fileName.ifBlank { "SMC + YT Macro" })
                    putExtra(Intent.EXTRA_TEXT, "ملف SMC المدمج مع ${shots.size} صورة من YT Macro")
                    clipData = clip
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }

            startActivity(Intent.createChooser(shareIntent, "مشاركة الملف المدمج مع صور YT Macro"))
        } catch (e: Exception) {
            notifyActionCompleted(false, "تعذّر مشاركة الملفات", e.message ?: "")
        }
    }

    private fun applyPrefsToSettingsUi() {
        etPairCode.setText(pairCode)
        spConnMode.setSelection(connModeIdx)
        etManualLocal.setText(manualLocalUrl)
        etInternalAiUrl.setText(internalAiUrl)
        etFbUrl.setText(fbUrl)
        etFbSecret.setText(fbSecret)
    }

    // ==========================================================
    // Networking: Local Auto-Discovery + HTTP + Firebase Firestore REST
    // ==========================================================
    private fun collectParams(): JSONObject {
        val tfsObj = JSONObject()
        TF_NAMES.forEach { tf -> tfsObj.put(tf, tfChecks[tf]?.isChecked == true) }
        return JSONObject().apply {
            put("symbol", spSymbol.selectedItem?.toString() ?: "XAUUSD")
            put("tfs", tfsObj)
            put("chain", cbChain.isChecked)
            put("provider", spProvider.selectedItem?.toString() ?: DEFAULT_PROVIDERS.first())
            put("gem_model", spGemModel.selectedItem?.toString() ?: DEFAULT_GEM_MODELS.first())
            put("claude_model", spClaudeModel.selectedItem?.toString() ?: DEFAULT_CLAUDE_MODELS.first())
            put("tg_mode", spTgMode.selectedItem?.toString() ?: "يدوي")
        }
    }

    private fun scanLocalNetworkAsync(silent: Boolean) {
        netExec.execute {
            val found = discoverLocalServer()
            if (found != null) {
                discoveredLocalUrl = found
                mainHandler.post {
                    tvDiagInfo.text = "محلي مكتشف: $found"
                    if (!silent) notifyActionCompleted(true, "تم اكتشاف اللوحة على الشبكة المحلية", found)
                }
            } else if (!silent) {
                mainHandler.post {
                    notifyActionCompleted(true, "سيتم استخدام Firebase السحابي تلقائياً", "لم يُعثر على الكمبيوتر في نفس الشبكة")
                }
            }
        }
    }

    private fun discoverLocalServer(): String? {
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = try { wifi?.createMulticastLock("smc_discover")?.apply { setReferenceCounted(false); acquire() } } catch (_: Throwable) { null }
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket().apply {
                broadcast = true
                soTimeout = 1300
            }
            val payload = "SMC_DISCOVER".toByteArray(Charsets.UTF_8)
            val targets = linkedSetOf(InetAddress.getByName("255.255.255.255"))
            try {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                while (interfaces.hasMoreElements()) {
                    val nif = interfaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    for (ia in nif.interfaceAddresses) {
                        ia.broadcast?.let { targets.add(it) }
                    }
                }
            } catch (_: Throwable) {}

            for (addr in targets) {
                try {
                    sock.send(DatagramPacket(payload, payload.size, addr, BRIDGE_UDP_PORT))
                } catch (_: Throwable) {}
            }

            val buf = ByteArray(1024)
            val pkt = DatagramPacket(buf, buf.size)
            sock.receive(pkt)
            val txt = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
            val js = JSONObject(txt)
            if (js.optInt("smc") == 1 && js.optInt("port") > 0) {
                return "http://${pkt.address.hostAddress}:${js.optInt("port")}"
            }
        } catch (_: Throwable) {
        } finally {
            try { sock?.close() } catch (_: Throwable) {}
            try { if (lock?.isHeld == true) lock.release() } catch (_: Throwable) {}
        }
        return null
    }

    private fun candidateLocalUrl(): String {
        val m = manualLocalUrl.trim().trimEnd('/')
        if (m.isNotBlank()) return if (m.startsWith("http")) m else "http://$m"
        return discoveredLocalUrl
    }

    private fun isFirestoreUrl(u: String): Boolean {
        return u.startsWith("firestore://") || u.contains("firestore.googleapis.com")
    }

    private fun firestoreBaseUrl(): String {
        val u = fbUrl.trim()
        if (u.startsWith("firestore://")) {
            val rest = u.removePrefix("firestore://").trim('/')
            val parts = rest.split('/', limit = 2)
            val proj = parts.getOrNull(0)?.ifBlank { DEFAULT_FB_PROJECT_ID } ?: DEFAULT_FB_PROJECT_ID
            val db = parts.getOrNull(1)?.ifBlank { "(default)" } ?: "(default)"
            return "https://firestore.googleapis.com/v1/projects/$proj/databases/$db/documents"
        }
        return u.trimEnd('/')
    }

    private fun httpJson(
        urlStr: String,
        method: String = "GET",
        bodyStr: String? = null,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 6500
    ): Pair<Int, String> {
        val url = URL(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            try {
                requestMethod = method
            } catch (_: ProtocolException) {
                if (method == "PATCH") {
                    requestMethod = "POST"
                    setRequestProperty("X-HTTP-Method-Override", "PATCH")
                } else {
                    throw ProtocolException("Unsupported method: $method")
                }
            }
            if (bodyStr != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                outputStream.use { it.write(bodyStr.toByteArray(Charsets.UTF_8)) }
            }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = if (stream != null) BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() } else ""
        conn.disconnect()
        return code to text
    }

    private fun fsEncodeValue(v: Any?): JSONObject {
        return when (v) {
            is Boolean -> JSONObject().put("booleanValue", v)
            is Int -> JSONObject().put("integerValue", v.toString())
            is Long -> JSONObject().put("integerValue", v.toString())
            is Double -> JSONObject().put("doubleValue", v)
            else -> JSONObject().put("stringValue", (v ?: "").toString())
        }
    }

    private fun fsEncodeDoc(map: Map<String, Any?>): String {
        val fields = JSONObject()
        map.forEach { (k, v) -> if (v != null) fields.put(k, fsEncodeValue(v)) }
        return JSONObject().put("fields", fields).toString()
    }

    private fun fsDecodeDoc(rawJson: String): JSONObject {
        val out = JSONObject()
        val root = JSONObject(rawJson)
        val fields = root.optJSONObject("fields") ?: return out
        val keys = fields.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val obj = fields.optJSONObject(k) ?: continue
            when {
                obj.has("stringValue") -> out.put(k, obj.optString("stringValue"))
                obj.has("booleanValue") -> out.put(k, obj.optBoolean("booleanValue"))
                obj.has("integerValue") -> out.put(k, obj.optString("integerValue").toLongOrNull() ?: 0L)
                obj.has("doubleValue") -> out.put(k, obj.optDouble("doubleValue"))
            }
        }
        return out
    }

    private fun fsRoomToState(doc: JSONObject): JSONObject {
        val tfsObj = try { JSONObject(doc.optString("tfsJson", "{}")) } catch (_: Throwable) { JSONObject() }
        val versObj = try { JSONObject(doc.optString("versJson", "{}")) } catch (_: Throwable) { JSONObject() }
        return JSONObject().apply {
            put("ok", doc.optInt("ok", 1))
            put("name", doc.optString("name", "PC"))
            put("mt5", doc.optBoolean("mt5", false))
            put("conn", doc.optString("conn", "● غير متصل"))
            put("busy", doc.optBoolean("busy", false))
            put("ai", doc.optBoolean("ai", false))
            put("status", doc.optString("status", ""))
            put("price", doc.optString("price", ""))
            put("symbol", doc.optString("symbol", "XAUUSD"))
            put("tfs", tfsObj)
            put("chain", doc.optBoolean("chain", false))
            put("provider", doc.optString("provider", DEFAULT_PROVIDERS.first()))
            put("gem_model", doc.optString("gem_model", DEFAULT_GEM_MODELS.first()))
            put("claude_model", doc.optString("claude_model", DEFAULT_CLAUDE_MODELS.first()))
            put("tg_mode", doc.optString("tg_mode", "يدوي"))
            put("label", doc.optString("label", ""))
            put("chart_active", doc.optBoolean("chart_active", false))
            put("chart_tf", doc.optString("chart_tf", selectedChartTf))
            put("vers", versObj)
            put("log", doc.optString("log", ""))
            put("ts", doc.optLong("ts", 0L))
        }
    }

    private fun pollOnce() {
        val code = normCode(pairCode)
        if (code.length < 12) {
            mainHandler.post {
                tvChannelBadge.text = "🔴 أدخل رمز الربط"
                tvStatusBar.text = "افتح تبويب 'السجل والربط' وتأكد من رمز الربط"
            }
            return
        }

        pollTickCounter += 1
        val tick = pollTickCounter

        netExec.execute {
            var snap: JSONObject? = null
            var channel = "none"
            var errMsg = ""

            // 1) Try Local Wi-Fi first if Auto (0) or Local Only (1)
            if (connModeIdx == 0 || connModeIdx == 1) {
                var loc = candidateLocalUrl()
                if (loc.isBlank() && System.currentTimeMillis() - lastLocalScanMs > 15000L) {
                    lastLocalScanMs = System.currentTimeMillis()
                    loc = discoverLocalServer() ?: ""
                    if (loc.isNotBlank()) discoveredLocalUrl = loc
                }
                if (loc.isNotBlank()) {
                    try {
                        val (sc, body) = httpJson("$loc/state", "GET", headers = mapOf("X-Token" to code), timeoutMs = 1500)
                        if (sc == 200) {
                            snap = JSONObject(body)
                            channel = "local"
                        } else if (sc == 401) {
                            errMsg = "رمز الربط غير مطابق للكمبيوتر"
                        }
                    } catch (_: Throwable) {
                        if (loc == discoveredLocalUrl) discoveredLocalUrl = ""
                    }
                }
            }

            // 2) Fallback / Firebase mode if Auto (0) or Firebase Only (2)
            if (snap == null && (connModeIdx == 0 || connModeIdx == 2)) {
                val room = code.lowercase(Locale.US)
                try {
                    if (isFirestoreUrl(fbUrl)) {
                        val keyParam = URLEncoder.encode(fbSecret.ifBlank { DEFAULT_FB_API_KEY }, "UTF-8")
                        val url = "${firestoreBaseUrl()}/rooms/$room?key=$keyParam"
                        val (sc, body) = httpJson(url, "GET", timeoutMs = 7000)
                        if (sc == 200) {
                            snap = fsRoomToState(fsDecodeDoc(body))
                            channel = "firebase"
                        } else if (sc == 404) {
                            errMsg = "بانتظار تشغيل سكربت smc_control_panel.py على الكمبيوتر"
                        } else {
                            errMsg = "Firebase HTTP $sc"
                        }
                    } else {
                        val auth = if (fbSecret.isNotBlank()) "?auth=${URLEncoder.encode(fbSecret, "UTF-8")}" else ""
                        val url = "${fbUrl.trimEnd('/')}/rooms/$room/state.json$auth"
                        val (sc, body) = httpJson(url, "GET", timeoutMs = 7000)
                        if (sc == 200 && body.isNotBlank() && body != "null") {
                            snap = JSONObject(body)
                            channel = "firebase"
                        } else {
                            errMsg = "Firebase: لا توجد بيانات للغرفة"
                        }
                    }
                } catch (e: Throwable) {
                    errMsg = "تعذر الاتصال بـ Firebase: ${e.message ?: e.javaClass.simpleName}"
                }
            }

            // 3) Directly poll Firestore items/answer so Web/Server Internal Gemini results appear instantly on Phone
            if (isFirestoreUrl(fbUrl) && connModeIdx != 1 && (tick % 2 == 0 || waitingForInternalGemini)) {
                try {
                    val room = code.lowercase(Locale.US)
                    val keyParam = URLEncoder.encode(fbSecret.ifBlank { DEFAULT_FB_API_KEY }, "UTF-8")
                    val ansUrl = "${firestoreBaseUrl()}/rooms/$room/items/answer?key=$keyParam"
                    val (asc, abody) = httpJson(ansUrl, "GET", timeoutMs = 5000)
                    if (asc == 200) {
                        val doc = fsDecodeDoc(abody)
                        val ansTs = doc.optLong("ts", 0L)
                        val ansName = doc.optString("name", "جيمناي الداخلي")
                        val ansText = doc.optString("text", "")
                        val isNewer = ansText.isNotBlank() && (ansTs > lastAnswerTs || (ansTs == 0L && ansText != answerText))
                        if (isNewer) {
                            lastAnswerTs = ansTs
                            val wasWaiting = waitingForInternalGemini
                            waitingForInternalGemini = false
                            mainHandler.post {
                                answerText = ansText
                                tvAnswerContent.text = ansText
                                if (ansName.isNotBlank()) tvAnswerLabel.text = ansName
                                if (wasWaiting) {
                                    progressBusy.visibility = View.GONE
                                    tabLayout.getTabAt(TAB_ANSWER)?.select()
                                    notifyActionCompleted(true, "تم استلام نتيجة تحليل جيمناي الداخلي", ansName)
                                }
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }

            mainHandler.post {
                activeChannel = channel
                if (snap != null) {
                    applySnapshotToUi(snap, channel)
                } else {
                    tvChannelBadge.text = if (isFirestoreUrl(fbUrl)) "☁️ جاهز (جيمناي / Firebase)" else "🔴 غير متصل"
                    if (errMsg.isNotBlank() && !waitingForInternalGemini) tvStatusBar.text = errMsg
                }
            }
        }
    }

    private fun applySnapshotToUi(snap: JSONObject, channel: String) {
        lastSnap = snap
        val pcName = snap.optString("name", "PC")
        tvPcHeader.text = "SMC Phone — $pcName"
        tvChannelBadge.text = if (channel == "local") "🟢 محلي (Wi-Fi)" else "☁️ Firebase متصل"

        val mt5Ok = snap.optBoolean("mt5", false)
        tvMt5Status.text = snap.optString("conn", if (mt5Ok) "● متصل" else "● غير متصل")
        tvMt5Status.setTextColor(Color.parseColor(if (mt5Ok) "#34D399" else "#FCA5A5"))

        val price = snap.optString("price", "")
        tvLivePrice.text = if (price.isNotBlank()) price else "—"

        val busy = snap.optBoolean("busy", false)
        val ai = snap.optBoolean("ai", false)
        val statusTxt = snap.optString("status", "جاهز")
        progressBusy.visibility = if (busy || ai) View.VISIBLE else View.GONE
        btnStop.isEnabled = ai || busy
        tvStatusBar.text = statusTxt

        // Detect completion of long async PC operations (connect / fetch / ai / fetch_ai)
        if (lastBusyState && !busy && pendingAsyncTask != null) {
            val doneTask = pendingAsyncTask
            pendingAsyncTask = null
            val ok = !statusTxt.startsWith("❌") && !statusTxt.startsWith("⚠")
            val label = when (doneTask) {
                "connect" -> if (mt5Ok) "تم الاتصال بمنصة MT5" else "فشل الاتصال بـ MT5"
                "fetch" -> "تم جلب البيانات الحية من MT5"
                "ai" -> "اكتمل تحليل الذكاء الاصطناعي"
                "fetch_ai" -> "اكتمل جلب البيانات والتحليل"
                else -> "تم إتمام العملية"
            }
            notifyActionCompleted(ok && (doneTask != "connect" || mt5Ok), label, statusTxt)
        }
        lastBusyState = busy

        var allowSettingsSync = System.currentTimeMillis() > settingsSyncLockUntilMs
        val pending = pendingSettingsObj
        if (!allowSettingsSync && pending != null) {
            val pTfs = pending.optJSONObject("tfs")
            val sTfs = snap.optJSONObject("tfs")
            var tfsOk = true
            if (pTfs != null && sTfs != null) {
                for (tf in TF_NAMES) {
                    if (pTfs.optBoolean(tf, false) != sTfs.optBoolean(tf, false)) {
                        tfsOk = false
                        break
                    }
                }
            }
            val matches =
                snap.optString("symbol") == pending.optString("symbol") &&
                snap.optBoolean("chain", false) == pending.optBoolean("chain", false) &&
                snap.optString("provider") == pending.optString("provider") &&
                snap.optString("gem_model") == pending.optString("gem_model") &&
                snap.optString("claude_model") == pending.optString("claude_model") &&
                snap.optString("tg_mode") == pending.optString("tg_mode") &&
                tfsOk
            if (matches) {
                allowSettingsSync = true
                settingsSyncLockUntilMs = 0L
                pendingSettingsObj = null
            }
        }

        if (allowSettingsSync) {
            isSyncingUi = true
            try {
                val sym = snap.optString("symbol", "XAUUSD")
                if (sym.isNotBlank() && !symbolItems.contains(sym)) {
                    symbolItems.add(0, sym)
                    setSpinnerItems(spSymbol, symbolItems, sym)
                } else {
                    val idx = symbolItems.indexOf(sym)
                    if (idx >= 0 && spSymbol.selectedItemPosition != idx) spSymbol.setSelection(idx, false)
                }

                val tfs = snap.optJSONObject("tfs")
                if (tfs != null) {
                    TF_NAMES.forEach { tf ->
                        if (tfs.has(tf)) tfChecks[tf]?.isChecked = tfs.optBoolean(tf, false)
                    }
                }
                cbChain.isChecked = snap.optBoolean("chain", false)

                val prov = snap.optString("provider", "")
                providerItems.indexOf(prov).takeIf { it >= 0 }?.let { if (spProvider.selectedItemPosition != it) spProvider.setSelection(it, false) }

                val gm = snap.optString("gem_model", "")
                if (gm.isNotBlank() && !gemModelItems.contains(gm)) {
                    gemModelItems.add(0, gm)
                    setSpinnerItems(spGemModel, gemModelItems, gm)
                } else {
                    gemModelItems.indexOf(gm).takeIf { it >= 0 }?.let { if (spGemModel.selectedItemPosition != it) spGemModel.setSelection(it, false) }
                }

                val cm = snap.optString("claude_model", "")
                if (cm.isNotBlank() && !claudeModelItems.contains(cm)) {
                    claudeModelItems.add(0, cm)
                    setSpinnerItems(spClaudeModel, claudeModelItems, cm)
                } else {
                    claudeModelItems.indexOf(cm).takeIf { it >= 0 }?.let { if (spClaudeModel.selectedItemPosition != it) spClaudeModel.setSelection(it, false) }
                }

                val tg = snap.optString("tg_mode", "يدوي")
                tgModeItems.indexOf(tg).takeIf { it >= 0 }?.let { if (spTgMode.selectedItemPosition != it) spTgMode.setSelection(it, false) }
            } finally {
                isSyncingUi = false
            }
        }

        val lbl = snap.optString("label", "")
        if (lbl.isNotBlank()) tvAnswerLabel.text = lbl
        tvLogContent.text = snap.optString("log", "—").ifBlank { "—" }
        tvDiagInfo.text = "القناة النشطة: ${if (channel == "local") "محلي ($discoveredLocalUrl $manualLocalUrl)" else "Firebase Firestore"}"

        val vers = snap.optJSONObject("vers")
        if (vers != null) {
            val keys = mutableListOf("lists", "data", "file", "answer", "prompt")
            if (channel == "local") {
                keys.add("alerts")
                keys.add("watch")
            }
            if (chartStreaming) {
                keys.add("chart")
            }
            keys.forEach { k ->
                val v = vers.optInt(k, 0)
                localVers[k] = v
                if (v > 0 && loadedVers[k] != v) {
                    loadedVers[k] = v
                    pullContentAsync(k, saveToDownloads = false)
                }
            }
        }
    }

    private fun sendSettingsOnly() {
        val params = collectParams()
        pendingSettingsObj = params
        settingsSyncLockUntilMs = System.currentTimeMillis() + 9000L
        mainHandler.removeCallbacks(settingsSendRunnable)
        mainHandler.postDelayed(settingsSendRunnable, 120L)
    }

    private fun sendAction(
        action: String,
        params: JSONObject = JSONObject(),
        quiet: Boolean = false,
        pullContentAfter: String? = null,
        completionLabel: String? = null
    ) {
        val code = normCode(pairCode)
        if (code.length < 12) {
            if (!quiet) notifyActionCompleted(false, "رمز الربط غير مكتمل", "تحقق من تبويب السجل والربط")
            return
        }
        if (action != "set") {
            mainHandler.removeCallbacks(settingsSendRunnable)
        }
        netExec.execute {
            try {
                val res = executeRemoteAction(code, action, params)
                val ok = res.optBoolean("ok", false)
                val err = res.optString("error", "")
                if (!ok) {
                    pendingAsyncTask = null
                    if (!quiet) {
                        notifyActionCompleted(false, "تعذر تنفيذ: ${completionLabel ?: action}", err.ifBlank { "تحقق من اتصال الكمبيوتر" })
                    }
                    return@execute
                }
                if (pullContentAfter != null) {
                    val expectedVer = if (pullContentAfter == "file") res.optInt("file_ver", 0) else 0
                    val waitMs = if (pullContentAfter == "chart") 700L else 350L
                    Thread.sleep(waitMs)
                    val pulled = pullContentBlocking(
                        pullContentAfter,
                        saveToDownloads = (pullContentAfter == "file" && action == "make_file"),
                        expectedVer = expectedVer
                    )
                    if (pullContentAfter == "file" && action == "make_file" && pulled) {
                        mainHandler.post { tabLayout.getTabAt(TAB_FILE)?.select() }
                    } else if (completionLabel != null && pullContentAfter != "file") {
                        if (pulled || pullContentAfter != "chart") {
                            notifyActionCompleted(true, completionLabel)
                        }
                    }
                } else if (!quiet && completionLabel != null) {
                    notifyActionCompleted(true, completionLabel)
                }
            } catch (e: Throwable) {
                pendingAsyncTask = null
                if (!quiet) {
                    notifyActionCompleted(false, "خطأ في الاتصال", e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    private fun fetchRemoteStateDirect(code: String): JSONObject? {
        try {
            val loc = candidateLocalUrl()
            if ((connModeIdx == 0 && activeChannel == "local" && loc.isNotBlank()) || (connModeIdx == 1 && loc.isNotBlank())) {
                val (sc, body) = httpJson("$loc/state", "GET", headers = mapOf("X-Token" to code), timeoutMs = 2000)
                if (sc == 200) return JSONObject(body)
            }
            if (connModeIdx == 0 || connModeIdx == 2) {
                val room = code.lowercase(Locale.US)
                if (isFirestoreUrl(fbUrl)) {
                    val keyParam = URLEncoder.encode(fbSecret.ifBlank { DEFAULT_FB_API_KEY }, "UTF-8")
                    val url = "${firestoreBaseUrl()}/rooms/$room?key=$keyParam"
                    val (sc, body) = httpJson(url, "GET", timeoutMs = 5000)
                    if (sc == 200) return fsRoomToState(fsDecodeDoc(body))
                }
            }
        } catch (_: Throwable) {}
        return null
    }

    private fun executeRemoteAction(code: String, action: String, params: JSONObject): JSONObject {
        val loc = candidateLocalUrl()
        if ((connModeIdx == 0 && activeChannel == "local" && loc.isNotBlank()) || (connModeIdx == 1 && loc.isNotBlank())) {
            val payload = JSONObject().put("action", action).put("params", params).toString()
            val (sc, body) = httpJson("$loc/act", "POST", payload, mapOf("X-Token" to code), timeoutMs = 22000)
            if (sc == 200) return JSONObject(body)
            return JSONObject().put("ok", false).put("error", "HTTP $sc: $body")
        }

        // Firebase Firestore / RTDB command channel
        val room = code.lowercase(Locale.US)
        val cmdId = "cmd_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        if (isFirestoreUrl(fbUrl)) {
            val keyParam = URLEncoder.encode(fbSecret.ifBlank { DEFAULT_FB_API_KEY }, "UTF-8")
            val cmdUrl = "${firestoreBaseUrl()}/rooms/$room/items/cmd?key=$keyParam"
            val cmdBody = fsEncodeDoc(
                mapOf(
                    "kind" to "cmd",
                    "id" to cmdId,
                    "action" to action,
                    "paramsJson" to params.toString(),
                    "ts" to (System.currentTimeMillis() / 1000L)
                )
            )
            val (sc, respTxt) = httpJson(cmdUrl, "PATCH", cmdBody, timeoutMs = 8000)
            if (sc !in 200..299) return JSONObject().put("ok", false).put("error", "Firebase HTTP $sc: $respTxt")
            if (action == "set" || action == "hb") return JSONObject().put("ok", true)

            val respUrl = "${firestoreBaseUrl()}/rooms/$room/items/resp?key=$keyParam"
            val deadline = System.currentTimeMillis() + 18000L
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(320)
                val (rsc, rbody) = httpJson(respUrl, "GET", timeoutMs = 5000)
                if (rsc == 200) {
                    val doc = fsDecodeDoc(rbody)
                    if (doc.optString("id") == cmdId) {
                        return JSONObject().apply {
                            put("ok", doc.optBoolean("ok", false))
                            put("error", doc.optString("error", ""))
                            put("name", doc.optString("name", ""))
                            put("file_ver", doc.optInt("file_ver", 0))
                        }
                    }
                }
            }
            return JSONObject().put("ok", true)
        } else {
            val auth = if (fbSecret.isNotBlank()) "?auth=${URLEncoder.encode(fbSecret, "UTF-8")}" else ""
            val cmdUrl = "${fbUrl.trimEnd('/')}/rooms/$room/cmd.json$auth"
            val payload = JSONObject().put("id", cmdId).put("action", action).put("params", params).toString()
            val (sc, _) = httpJson(cmdUrl, "PUT", payload, timeoutMs = 8000)
            if (sc !in 200..299) return JSONObject().put("ok", false).put("error", "Firebase HTTP $sc")
            return JSONObject().put("ok", true)
        }
    }

    private fun pullContentAsync(key: String, saveToDownloads: Boolean, notifyLabel: String? = null) {
        netExec.execute {
            val ok = pullContentBlocking(key, saveToDownloads)
            if (notifyLabel != null) {
                notifyActionCompleted(ok, if (ok) notifyLabel else "تعذر سحب المحتوى ($key)")
            }
        }
    }

    private fun pullContentAndSaveFile() {
        netExec.execute {
            val ok = pullContentBlocking("file", saveToDownloads = true)
            if (!ok) {
                notifyActionCompleted(false, "لا يوجد ملف جاهز بعد", "اضغط 'إنشاء الملف فقط' أولاً")
            }
        }
    }

    private fun runFetchCreateAndDownloadWorkflow() {
        val code = normCode(pairCode)
        if (code.length < 12) {
            notifyActionCompleted(false, "رمز الربط غير مكتمل")
            return
        }
        mainHandler.post {
            progressBusy.visibility = View.VISIBLE
            tvStatusBar.text = "⚡ جاري جلب البيانات الحية وإنشاء ملف (.txt)..."
        }
        netExec.execute {
            try {
                val prevFileVer = localVers["file"] ?: loadedVers["file"] ?: 0
                val params = collectParams()
                val r1 = executeRemoteAction(code, "fetch_make_file", params)
                if (!r1.optBoolean("ok", false)) {
                    notifyActionCompleted(false, "فشل بدء جلب البيانات", r1.optString("error", ""))
                    return@execute
                }

                val deadline = System.currentTimeMillis() + 90000L
                var sawBusy = false
                var targetFileVer = 0
                Thread.sleep(600)
                while (System.currentTimeMillis() < deadline) {
                    val remoteSnap = fetchRemoteStateDirect(code) ?: lastSnap
                    if (remoteSnap != null) {
                        val isBusy = remoteSnap.optBoolean("busy", false)
                        val fVer = remoteSnap.optJSONObject("vers")?.optInt("file", 0) ?: 0
                        if (isBusy) sawBusy = true
                        if (fVer > 0 && fVer != prevFileVer && !isBusy) {
                            targetFileVer = fVer
                            break
                        }
                        if (sawBusy && !isBusy) {
                            targetFileVer = fVer
                            val stText = remoteSnap.optString("status", "")
                            if (stText.startsWith("❌") || stText.startsWith("⚠")) {
                                notifyActionCompleted(false, "تعذر جلب البيانات", stText)
                                return@execute
                            }
                            break
                        }
                    }
                    Thread.sleep(650)
                }

                pullContentBlocking("data", saveToDownloads = false)
                mainHandler.post { tvStatusBar.text = "⬇️ جاري استلام ملف .txt الجديد والانتقال لصفحته..." }
                val ok = pullContentBlocking("file", saveToDownloads = true, expectedVer = targetFileVer)
                if (!ok) {
                    notifyActionCompleted(false, "تعذر استلام الملف النهائي")
                } else {
                    mainHandler.post { tabLayout.getTabAt(TAB_FILE)?.select() }
                }
            } catch (e: Throwable) {
                notifyActionCompleted(false, "تعذر إتمام العملية المتكاملة", e.message ?: "")
            } finally {
                mainHandler.post { progressBusy.visibility = View.GONE }
            }
        }
    }

    private fun runInternalGeminiWorkflow(createFileFirst: Boolean) {
        val code = normCode(pairCode)
        if (code.length < 12) {
            notifyActionCompleted(false, "رمز الربط غير مكتمل")
            return
        }
        val selectedSym = spSymbol.selectedItem?.toString() ?: "XAUUSD"
        val currentPrompt = if (::etPrompt.isInitialized) etPrompt.text.toString() else promptText
        val params = collectParams()

        mainHandler.post {
            progressBusy.visibility = View.VISIBLE
            tvStatusBar.text = if (createFileFirst) {
                "✨ 1/3 جاري تجهيز البيانات وإنشاء الملف لمشاركته مع جيمناي الداخلي..."
            } else {
                "🤖 جاري إرسال الملف إلى جيمناي الداخلي للتحليل..."
            }
        }

        netExec.execute {
            try {
                if (createFileFirst) {
                    if (dataText.isBlank() && latestPulledDataText.isBlank()) {
                        mainHandler.post { tvStatusBar.text = "📥 1/3 جاري جلب البيانات الحية من MT5..." }
                        val rFetch = executeRemoteAction(code, "fetch", params)
                        if (rFetch.optBoolean("ok", false)) {
                            val deadline = System.currentTimeMillis() + 90000L
                            Thread.sleep(1500)
                            while (System.currentTimeMillis() < deadline) {
                                val s = lastSnap
                                if (s != null && !s.optBoolean("busy", false)) break
                                Thread.sleep(900)
                            }
                            pullContentBlocking("data", saveToDownloads = false)
                        }
                    }

                    mainHandler.post { tvStatusBar.text = "📄 2/3 جاري إنشاء ملف .txt على الكمبيوتر..." }
                    val rMake = executeRemoteAction(code, "make_file", params)
                    if (rMake.optBoolean("ok", false)) {
                        Thread.sleep(700)
                        pullContentBlocking("file", saveToDownloads = false)
                    }
                } else if (fileText.isBlank() && latestPulledFileText.isBlank()) {
                    pullContentBlocking("file", saveToDownloads = false)
                }

                val targetContent = latestPulledFileText
                    .ifBlank { fileText }
                    .ifBlank { latestPulledDataText }
                    .ifBlank { dataText }

                if (targetContent.isNotBlank() && internalAiUrl.isNotBlank()) {
                    mainHandler.post { tvStatusBar.text = "✨ 3/3 جاري مشاركة الملف مع جيمناي الداخلي..." }
                    try {
                        val payload = JSONObject().apply {
                            put("content", targetContent)
                            put("symbol", selectedSym)
                            put("prompt", currentPrompt)
                            put("roomId", code.lowercase(Locale.US))
                            put("pushToFirebase", true)
                        }.toString()
                        val (sc, body) = httpJson(internalAiUrl, "POST", payload, timeoutMs = 90000)
                        if (sc == 200 && body.trimStart().startsWith("{")) {
                            val res = JSONObject(body)
                            val ans = res.optString("answer", "")
                            if (res.optBoolean("ok", false) && ans.isNotBlank()) {
                                val lbl = "✨ تحليل جيمناي الداخلي (${res.optString("model", "gemini-4-hydrogen")})"
                                lastAnswerTs = System.currentTimeMillis() / 1000L
                                waitingForInternalGemini = false
                                mainHandler.post {
                                    progressBusy.visibility = View.GONE
                                    answerText = ans
                                    tvAnswerLabel.text = lbl
                                    tvAnswerContent.text = ans
                                    tabLayout.getTabAt(TAB_ANSWER)?.select()
                                    notifyActionCompleted(true, "تمت مشاركة الملف واكتمل التحليل في جيمناي الداخلي", selectedSym)
                                }
                                return@execute
                            }
                        }
                    } catch (_: Throwable) {
                        // Fall back seamlessly to Firebase/Local command relay below
                    }
                }

                // Fallback relay via Firebase/Local Bridge (fulfilled by Web Companion or PC)
                waitingForInternalGemini = true
                val actionName = if (createFileFirst) "make_file_internal_gemini" else "internal_gemini"
                val relayRes = executeRemoteAction(code, actionName, params)
                val relayOk = relayRes.optBoolean("ok", true)
                if (!relayOk) {
                    waitingForInternalGemini = false
                    mainHandler.post { progressBusy.visibility = View.GONE }
                    notifyActionCompleted(false, "تعذر تشغيل جيمناي الداخلي", relayRes.optString("error", ""))
                } else {
                    mainHandler.post {
                        tvStatusBar.text = "⏳ تم إرسال الملف لجيمناي الداخلي عبر Firebase — بانتظار النتيجة..."
                    }
                }
            } catch (e: Throwable) {
                waitingForInternalGemini = false
                mainHandler.post { progressBusy.visibility = View.GONE }
                notifyActionCompleted(false, "خطأ أثناء الاتصال بجيمناي الداخلي", e.message ?: "")
            }
        }
    }

    private fun pullContentBlocking(key: String, saveToDownloads: Boolean, expectedVer: Int = 0): Boolean {
        val code = normCode(pairCode)
        if (code.length < 12) return false
        var contentObj: JSONObject? = null
        val maxAttempts = if (expectedVer > 0) 6 else 1
        for (attempt in 1..maxAttempts) {
            contentObj = null
            try {
                val loc = candidateLocalUrl()
                if ((connModeIdx == 0 && activeChannel == "local" && loc.isNotBlank()) || (connModeIdx == 1 && loc.isNotBlank())) {
                    val (sc, body) = httpJson("$loc/content?k=$key", "GET", headers = mapOf("X-Token" to code), timeoutMs = 10000)
                    if (sc == 200) contentObj = JSONObject(body)
                }
                if (contentObj == null && (connModeIdx == 0 || connModeIdx == 2)) {
                    val room = code.lowercase(Locale.US)
                    if (isFirestoreUrl(fbUrl)) {
                        val keyParam = URLEncoder.encode(fbSecret.ifBlank { DEFAULT_FB_API_KEY }, "UTF-8")
                        val url = "${firestoreBaseUrl()}/rooms/$room/items/$key?key=$keyParam"
                        val (sc, body) = httpJson(url, "GET", timeoutMs = 10000)
                        if (sc == 200) contentObj = fsDecodeDoc(body)
                    } else {
                        val auth = if (fbSecret.isNotBlank()) "?auth=${URLEncoder.encode(fbSecret, "UTF-8")}" else ""
                        val url = "${fbUrl.trimEnd('/')}/rooms/$room/content/$key.json$auth"
                        val (sc, body) = httpJson(url, "GET", timeoutMs = 10000)
                        if (sc == 200 && body.isNotBlank() && body != "null") contentObj = JSONObject(body)
                    }
                }
            } catch (_: Throwable) {}
            val curVer = contentObj?.optInt("ver", 0) ?: 0
            if (expectedVer <= 0 || curVer == expectedVer) break
            if (attempt < maxAttempts) Thread.sleep(350)
        }

        val c = contentObj ?: run {
            if (key == "alerts" || key == "watch") {
                return pullContentBlocking("lists", saveToDownloads = false)
            }
            return false
        }
        val name = c.optString("name", "SMC_$key.txt")
        val text = c.optString("text", "")
        val ver = c.optInt("ver", 0)
        if (text.isBlank()) return false

        if (ver > 0) {
            localVers[key] = ver
            loadedVers[key] = ver
        }
        if (key == "data") latestPulledDataText = text
        if (key == "file") latestPulledFileText = text
        if (key == "answer") {
            val tsVal = c.optLong("ts", 0L)
            if (tsVal > lastAnswerTs) lastAnswerTs = tsVal
        }

        mainHandler.post {
            when (key) {
                "data" -> {
                    dataText = text
                    tvDataContent.text = text
                }
                "file" -> {
                    fileName = name
                    fileText = text
                    tvFileNameLabel.text = "الملف الحالي: $name"
                    tvFileContent.text = text
                    refreshMergeShareUi()
                    if (saveToDownloads) {
                        val saved = saveTextFileToDownloads(name, text)
                        val msg = if (saved != null) "Downloads/SMC/$name" else name
                        notifyActionCompleted(true, "تم استلام وحفظ الملف بنجاح", msg)
                        tabLayout.getTabAt(TAB_FILE)?.select()
                    }
                }
                "answer" -> {
                    answerText = text
                    tvAnswerContent.text = text
                    if (name.isNotBlank() && name != "SMC_answer.txt") tvAnswerLabel.text = name
                    if (waitingForInternalGemini) {
                        waitingForInternalGemini = false
                        progressBusy.visibility = View.GONE
                        tabLayout.getTabAt(TAB_ANSWER)?.select()
                        notifyActionCompleted(true, "تم استلام نتيجة تحليل جيمناي الداخلي", name)
                    }
                }
                "prompt" -> {
                    promptText = text
                    if (!etPrompt.hasFocus()) etPrompt.setText(text)
                    if (::etMergePrompt.isInitialized && !etMergePrompt.hasFocus()) etMergePrompt.setText(text)
                }
                "lists" -> {
                    if (text != lastListsJson) {
                        lastListsJson = text
                        applyListsJson(text)
                    }
                }
                "chart" -> {
                    applyChartJson(text)
                }
                "alerts" -> {
                    applyAlertsJson(text)
                }
                "watch" -> {
                    applyWatchJson(text)
                }
            }
        }
        return true
    }

    private fun applyAlertsJson(raw: String) {
        try {
            val trimmed = raw.trim()
            val arr = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONArray()
            val list = mutableListOf<AlertEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    AlertEntry(
                        ts = o.optString("ts", ""),
                        kind = o.optString("kind", "trigger"),
                        text = o.optString("text", "")
                    )
                )
            }
            val top = list.lastOrNull()
            val newSig = if (top != null) "${top.ts}|${top.kind}|${top.text}" else ""
            val isNewAlert = alertsInitialized && newSig.isNotBlank() && newSig != lastTopAlertSig
            alertsInitialized = true
            lastTopAlertSig = newSig
            alertsList = list
            renderAlertsList()
            updateAlertsTabBadge()
            if (isNewAlert && top != null) {
                val kindOk = top.kind != "sl" && top.kind != "cancel"
                val title = when (top.kind) {
                    "trigger" -> "🔔 دخول الصفقة"
                    "tp" -> "✅ تحقق هدف"
                    "sl" -> "🛑 ضرب وقف الخسارة"
                    "cancel" -> "🚫 إلغاء صفقة"
                    "zone" -> "📍 لمس منطقة الدخول"
                    else -> "🎯 تنبيه المراقب"
                }
                val firstLine = top.text.lineSequence().firstOrNull()?.take(110) ?: ""
                notifyActionCompleted(kindOk, title, firstLine)
            }
        } catch (_: Throwable) {
        }
    }

    private fun updateAlertsTabBadge() {
        if (!::tabLayout.isInitialized) return
        val tab = tabLayout.getTabAt(TAB_ALERTS) ?: return
        val n = alertsList.size
        tab.text = if (n > 0) "🔔 التنبيهات ($n)" else "🔔 التنبيهات"
    }

    private fun renderAlertsList() {
        if (!::alertsListHost.isInitialized) return
        alertsListHost.removeAllViews()
        if (::tvAlertsSummary.isInitialized) {
            val activeCnt = watchPlans.count { it.active && (it.state == "waiting" || it.state == "triggered") }
            tvAlertsSummary.text = "التنبيهات المسجلة: ${alertsList.size}  •  الصفقات النشطة بالمراقب: $activeCnt"
        }
        if (alertsList.isEmpty()) {
            val emptyCard = card(alertsListHost, "")
            emptyCard.addView(TextView(this).apply {
                text = "لا توجد تنبيهات بعد.\n\nعند إضافة صفقات في «🎯 المراقب الذكي» داخل تبويب الرسم البياني، ستظهر هنا كل تنبيهات لمس النطاق والدخول والأهداف والوقف فورياً مع تنبيه صوتي."
                setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
                textSize = 13f
                setPadding(dp(4), dp(8), dp(4), dp(8))
            })
            return
        }
        for (item in alertsList.asReversed()) {
            val (badgeCol, bgCol, kindTitle) = when (item.kind) {
                "trigger" -> Triple("#10B981", "#052E16", "🔔 دخول الصفقة")
                "tp" -> Triple("#14B8A6", "#042F2E", "✅ تحقق هدف")
                "sl" -> Triple("#EF4444", "#450A0A", "🛑 ضرب الوقف")
                "cancel" -> Triple("#F59E0B", "#451A03", "🚫 إلغاء صفقة")
                "zone" -> Triple("#A855F7", "#2E1065", "📍 لمس منطقة الدخول")
                else -> Triple("#38BDF8", COL_CARD, "🎯 تنبيه")
            }
            val c = MaterialCardView(this).apply {
                radius = dp(12).toFloat()
                setCardBackgroundColor(Color.parseColor(bgCol))
                strokeColor = Color.parseColor(badgeCol)
                strokeWidth = dp(1)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 0, 0, dp(8))
                }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val hdr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            hdr.addView(TextView(this).apply {
                text = kindTitle
                setTextColor(Color.parseColor(badgeCol))
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            hdr.addView(TextView(this).apply {
                text = item.ts
                setTextColor(Color.parseColor("#CBD5E1"))
                typeface = Typeface.MONOSPACE
                textSize = 11f
            })
            inner.addView(hdr)
            inner.addView(TextView(this).apply {
                text = item.text
                setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
                textSize = 13f
                setTextIsSelectable(true)
                setPadding(0, dp(6), 0, dp(6))
            })
            val bCopy = makeBtn("📋 نسخ التنبيه", COL_SURFACE) {
                copyText("التنبيه", "${item.ts} — $kindTitle\n${item.text}")
            }.apply {
                textSize = 11f
                setPadding(dp(10), dp(4), dp(10), dp(4))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            inner.addView(bCopy)
            c.addView(inner)
            alertsListHost.addView(c)
        }
    }

    private fun applyWatchJson(raw: String) {
        try {
            val js = JSONObject(raw)
            watchRunning = js.optBoolean("running", false)
            watchStatusText = js.optString("status", if (watchRunning) "🟢 المراقب يعمل" else "⏹ المراقب متوقف")
            watchNextTs = js.optLong("next_ts", 0L)
            watchTgEnabled = js.optBoolean("watch_tg", true)
            watchAiReady = js.optBoolean("ai_ready", false)
            watchLastMsg = js.optString("last_msg", "")

            val list = mutableListOf<WatchPlanItem>()
            val arr = js.optJSONArray("plans")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val tps = mutableListOf<Double>()
                    val tpArr = o.optJSONArray("tps")
                    if (tpArr != null) {
                        for (j in 0 until tpArr.length()) {
                            val v = tpArr.optDouble(j, Double.NaN)
                            if (!v.isNaN()) tps.add(v)
                        }
                    }
                    val hits = mutableListOf<Int>()
                    val hArr = o.optJSONArray("hits")
                    if (hArr != null) {
                        for (j in 0 until hArr.length()) hits.add(hArr.optInt(j, 0))
                    }
                    val lvls = mutableListOf<WatchChartLevel>()
                    val lArr = o.optJSONArray("levels")
                    if (lArr != null) {
                        for (j in 0 until lArr.length()) {
                            val lo = lArr.optJSONObject(j) ?: continue
                            val pv = lo.optDouble("price", Double.NaN)
                            if (!pv.isNaN()) {
                                lvls.add(
                                    WatchChartLevel(
                                        price = pv,
                                        colorHex = lo.optString("color", "#A78BFA"),
                                        label = lo.optString("label", "")
                                    )
                                )
                            }
                        }
                    }
                    list.add(
                        WatchPlanItem(
                            id = o.optString("id", ""),
                            symbol = o.optString("symbol", "XAUUSD"),
                            side = o.optString("side", "buy"),
                            zoneLo = if (o.has("zone_lo") && !o.isNull("zone_lo")) o.optDouble("zone_lo") else null,
                            zoneHi = if (o.has("zone_hi") && !o.isNull("zone_hi")) o.optDouble("zone_hi") else null,
                            zoneTxt = o.optString("zone_txt", "-"),
                            entry = if (o.has("entry") && !o.isNull("entry")) o.optDouble("entry") else null,
                            sl = if (o.has("sl") && !o.isNull("sl")) o.optDouble("sl") else null,
                            tps = tps,
                            state = o.optString("state", "waiting"),
                            stateAr = o.optString("state_ar", o.optString("state", "")),
                            active = o.optBoolean("active", true),
                            hits = hits,
                            rulesShort = o.optString("rules_short", "-"),
                            entryDesc = o.optString("entry_desc", "-"),
                            cancelDesc = o.optString("cancel_desc", "—"),
                            brief = o.optString("brief", ""),
                            unsupported = jsonToList(o.optJSONArray("unsupported") ?: JSONArray()),
                            notes = jsonToList(o.optJSONArray("notes") ?: JSONArray()),
                            levels = lvls,
                            hiddenOnChart = o.optBoolean("hidden_on_chart", false)
                        )
                    )
                }
            }
            watchPlans = list
            if (js.has("watch_show") && System.currentTimeMillis() > watchChartVisLockUntilMs) {
                showWatchOnChart = js.optBoolean("watch_show", showWatchOnChart)
                updateWatchChartVisButtons()
                if (::chartView.isInitialized) chartView.setShowWatchTrades(showWatchOnChart)
            }
            if (::chartView.isInitialized) {
                chartView.setWatchPlans(watchPlans)
            }
            if (::cbWatchTg.isInitialized) {
                isSyncingUi = true
                try {
                    cbWatchTg.isChecked = watchTgEnabled
                } finally {
                    isSyncingUi = false
                }
            }
            updateWatchStatusViews()
            renderWatchPlans()
            renderAlertsList()
        } catch (_: Throwable) {
        }
    }

    private fun updateWatchStatusViews() {
        val activeCnt = watchPlans.count { it.active && (it.state == "waiting" || it.state == "triggered") }
        if (::btnWatchToggle.isInitialized) {
            btnWatchToggle.text = if (watchPanelVisible) {
                "📈 إغلاق المراقب الذكي"
            } else if (activeCnt > 0) {
                "🎯 المراقب الذكي ($activeCnt)"
            } else {
                "🎯 المراقب الذكي"
            }
        }
        if (::btnWatchRunStop.isInitialized) {
            btnWatchRunStop.text = if (watchRunning) "⏸ إيقاف المراقب" else "▶ تشغيل المراقب"
            btnWatchRunStop.setBackgroundColor(Color.parseColor(if (watchRunning) "#B91C1C" else "#2563EB"))
        }
        if (::tvWatchStatus.isInitialized) {
            val remTxt = if (watchRunning && watchNextTs > 0L) {
                val rem = max(0L, watchNextTs - System.currentTimeMillis() / 1000L)
                " — الفحص القادم بعد ${rem}ث"
            } else ""
            tvWatchStatus.text = "$watchStatusText$remTxt"
            tvWatchStatus.setTextColor(Color.parseColor(if (watchRunning) "#34D399" else COL_TEXT_SECONDARY))
        }
        if (::tvWatchRemoteMsg.isInitialized) {
            if (watchLastMsg.isNotBlank()) {
                tvWatchRemoteMsg.visibility = View.VISIBLE
                tvWatchRemoteMsg.text = watchLastMsg
            } else {
                tvWatchRemoteMsg.visibility = View.GONE
            }
        }
    }

    private fun renderWatchPlans() {
        if (!::watchPlansHost.isInitialized) return
        watchPlansHost.removeAllViews()
        if (watchPlans.isEmpty()) {
            watchPlansHost.addView(TextView(this).apply {
                text = "لا توجد صفقات مراقَبة حالياً — الصق تحليلك أو شروطك أعلاه واضغط 'تحليل النص وإضافته'."
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
                setPadding(dp(4), dp(8), dp(4), dp(8))
            })
            return
        }
        for (p in watchPlans) {
            val isSell = p.side == "sell"
            val borderCol = when (p.state) {
                "triggered" -> "#10B981"
                "sl" -> "#EF4444"
                "cancelled" -> "#F59E0B"
                "done" -> "#14B8A6"
                else -> "#6366F1"
            }
            val c = MaterialCardView(this).apply {
                radius = dp(12).toFloat()
                setCardBackgroundColor(Color.parseColor(COL_CARD))
                strokeColor = Color.parseColor(borderCol)
                strokeWidth = dp(1)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 0, 0, dp(8))
                }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val hdr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            hdr.addView(TextView(this).apply {
                text = "${p.symbol}  •  ${if (isSell) "بيع SELL" else "شراء BUY"}"
                setTextColor(Color.parseColor(if (isSell) "#FCA5A5" else "#6EE7B7"))
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            hdr.addView(TextView(this).apply {
                text = p.stateAr + (if (p.active) "" else " ⏸") + (if (p.hiddenOnChart) " 🙈" else "")
                setTextColor(Color.parseColor(borderCol))
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
            })
            inner.addView(hdr)

            val tpsTxt = if (p.tps.isNotEmpty()) p.tps.joinToString(", ") {
                if (abs(it - it.roundToInt()) < 1e-6) it.roundToInt().toString() else String.format(Locale.US, "%.5f", it).trimEnd('0').trimEnd('.')
            } else "-"
            val slTxt = p.sl?.let {
                if (abs(it - it.roundToInt()) < 1e-6) it.roundToInt().toString() else String.format(Locale.US, "%.5f", it).trimEnd('0').trimEnd('.')
            } ?: "-"
            inner.addView(TextView(this).apply {
                text = "النطاق: ${p.zoneTxt}  |  الوقف: $slTxt  |  الأهداف: $tpsTxt"
                setTextColor(Color.parseColor(COL_ACCENT_CYAN))
                textSize = 12f
                setPadding(0, dp(5), 0, dp(3))
            })
            inner.addView(TextView(this).apply {
                text = "شرط الدخول: ${p.entryDesc}\nشروط الإلغاء: ${p.cancelDesc}"
                setTextColor(Color.parseColor("#CBD5E1"))
                textSize = 12f
                setPadding(0, 0, 0, dp(4))
            })
            if (p.unsupported.isNotEmpty() || p.notes.isNotEmpty()) {
                val extra = (p.unsupported + p.notes).take(3).joinToString(" / ")
                inner.addView(TextView(this).apply {
                    text = "⚠ ملاحظات: $extra"
                    setTextColor(Color.parseColor("#FBBF24"))
                    textSize = 11f
                    setPadding(0, 0, 0, dp(4))
                })
            }

            val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val bCond = makeBtn("🧠 شرط", "#6D28D9") {
                showAddConditionDialog(p)
            }
            val bVis = makeBtn(if (p.hiddenOnChart) "👁 إظهار" else "🙈 إخفاء", if (p.hiddenOnChart) "#0F766E" else "#475569") {
                sendAction(
                    "watch_toggle_plan_vis",
                    JSONObject().put("pid", p.id),
                    pullContentAfter = "watch",
                    completionLabel = if (p.hiddenOnChart) "إظهار الصفقة على الشارت (${p.symbol})" else "إخفاء الصفقة من الشارت (${p.symbol})"
                )
            }
            val bToggle = makeBtn(if (p.active) "⏸ إيقاف" else "▶ تفعيل", "#334155") {
                sendAction("watch_toggle_plan", JSONObject().put("pid", p.id), pullContentAfter = "watch", completionLabel = "تبديل حالة الصفقة (${p.symbol})")
            }
            val bDel = makeBtn("🗑 حذف", "#7F1D1D") {
                sendAction("watch_delete", JSONObject().put("pid", p.id), pullContentAfter = "watch", completionLabel = "حذف الصفقة (${p.symbol})")
            }
            listOf(bCond, bVis, bToggle, bDel).forEach { b ->
                b.textSize = 10f
                b.setPadding(dp(4), dp(5), dp(4), dp(5))
                b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(2), dp(4), dp(2), 0)
                }
                actRow.addView(b)
            }
            inner.addView(actRow)
            c.addView(inner)
            watchPlansHost.addView(c)
        }
    }

    private fun showAddConditionDialog(plan: WatchPlanItem) {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.parseColor(COL_HEADER))
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        wrap.addView(TextView(this).apply {
            text = "${plan.symbol} (${if (plan.side == "sell") "بيع" else "شراء"}) — النطاق: ${plan.zoneTxt}\nاكتب الشرط بجملتك (مثال: لا تدخل إلا بعد شمعة ابتلاعية M5 — ألغِ إذا كسر 2331):"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
            setPadding(0, 0, 0, dp(8))
        })
        val etCond = styleEditText(EditText(this)).apply {
            hint = "اكتب الشرط الذكي هنا..."
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        wrap.addView(etCond)
        val cbReplace = CheckBox(this).apply {
            text = "استبدال شرط الدخول الحالي (بدل إضافته)"
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            buttonTintList = ColorStateList.valueOf(Color.parseColor(COL_ACCENT_CYAN))
            textSize = 12f
        }
        wrap.addView(cbReplace)

        AlertDialog.Builder(this)
            .setTitle("🧠 إضافة شرط ذكي للصفقة")
            .setView(wrap)
            .setPositiveButton("تحليل وإضافة") { _, _ ->
                val cond = etCond.text.toString().trim()
                if (cond.isNotBlank()) {
                    val params = JSONObject().apply {
                        put("pid", plan.id)
                        put("text", cond)
                        put("replace", cbReplace.isChecked)
                        put("internal_ai_url", internalAiUrl)
                    }
                    sendAction("watch_add_condition", params, pullContentAfter = "watch", completionLabel = "إرسال الشرط الإضافي للذكاء الاصطناعي")
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun parseNullableDoubleList(arr: JSONArray?): List<Double?> {
        if (arr == null) return emptyList()
        val out = ArrayList<Double?>(arr.length())
        for (i in 0 until arr.length()) {
            if (arr.isNull(i)) {
                out.add(null)
            } else {
                val d = arr.optDouble(i, Double.NaN)
                out.add(if (d.isNaN() || d.isInfinite()) null else d)
            }
        }
        return out
    }

    private fun applyChartJson(raw: String) {
        try {
            val js = JSONObject(raw)
            val sym = js.optString("symbol", "XAUUSD")
            val tf = js.optString("tf", selectedChartTf)
            val digits = js.optInt("digits", 2).coerceIn(0, 6)
            val bid = js.optDouble("bid", 0.0)
            val ask = js.optDouble("ask", bid)
            val updated = js.optString("updated", "")
            val arr = js.optJSONArray("candles") ?: return
            val list = ArrayList<CandleBar>(arr.length())
            for (i in 0 until arr.length()) {
                val row = arr.optJSONArray(i) ?: continue
                if (row.length() < 5) continue
                list.add(
                    CandleBar(
                        timeSec = row.optLong(0, 0L),
                        open = row.optDouble(1, 0.0),
                        high = row.optDouble(2, 0.0),
                        low = row.optDouble(3, 0.0),
                        close = row.optDouble(4, 0.0),
                        vol = row.optLong(5, 0L)
                    )
                )
            }
            if (list.isEmpty()) return

            val indList = mutableListOf<ChartIndicatorData>()
            val indArr = js.optJSONArray("indicators")
            if (indArr != null) {
                for (i in 0 until indArr.length()) {
                    val obj = indArr.optJSONObject(i) ?: continue
                    val baseColor = obj.optString("color", "#F59E0B")
                    val baseStyle = obj.optString("style", "line")
                    val baseWidth = obj.optDouble("width", 1.6).toFloat().coerceIn(0.5f, 6f)
                    val extras = mutableListOf<IndicatorLineSeries>()
                    val exArr = obj.optJSONArray("extraLines")
                    if (exArr != null) {
                        for (j in 0 until exArr.length()) {
                            val exObj = exArr.optJSONObject(j) ?: continue
                            extras.add(
                                IndicatorLineSeries(
                                    colorHex = exObj.optString("color", baseColor),
                                    values = parseNullableDoubleList(exObj.optJSONArray("values")),
                                    style = exObj.optString("style", baseStyle),
                                    width = exObj.optDouble("width", baseWidth.toDouble()).toFloat().coerceIn(0.5f, 6f)
                                )
                            )
                        }
                    }
                    val lvls = mutableListOf<Double>()
                    val lvlArr = obj.optJSONArray("levels")
                    if (lvlArr != null) {
                        for (j in 0 until lvlArr.length()) {
                            val lv = lvlArr.optDouble(j, Double.NaN)
                            if (!lv.isNaN()) lvls.add(lv)
                        }
                    }
                    indList.add(
                        ChartIndicatorData(
                            id = obj.optString("id", ""),
                            name = obj.optString("name", obj.optString("id", "")),
                            category = obj.optString("category", "overlay"),
                            visible = obj.optBoolean("visible", true),
                            colorHex = baseColor,
                            style = baseStyle,
                            width = baseWidth,
                            values = parseNullableDoubleList(obj.optJSONArray("values")),
                            extraLines = extras,
                            histogram = parseNullableDoubleList(obj.optJSONArray("histogram")),
                            levels = lvls,
                            minVal = if (obj.has("min") && !obj.isNull("min")) obj.optDouble("min") else null,
                            maxVal = if (obj.has("max") && !obj.isNull("max")) obj.optDouble("max") else null
                        )
                    )
                }
            }

            val mirList = mutableListOf<MirrorObjItem>()
            val mirArr = js.optJSONArray("mirror_objs")
            if (mirArr != null) {
                for (i in 0 until mirArr.length()) {
                    val mo = mirArr.optJSONObject(i) ?: continue
                    val col = mo.optString("color", "")
                    if (col.isBlank()) continue
                    mirList.add(
                        MirrorObjItem(
                            tag = mo.optString("tag", ""),
                            name = mo.optString("name", ""),
                            t1 = mo.optLong("t1", 0L),
                            p1 = mo.optDouble("p1", 0.0),
                            t2 = mo.optLong("t2", 0L),
                            p2 = mo.optDouble("p2", 0.0),
                            colorHex = col,
                            width = mo.optInt("width", 1).coerceIn(1, 6),
                            style = mo.optInt("style", 0),
                            ray = mo.optBoolean("ray", false),
                            fill = mo.optBoolean("fill", false),
                            text = mo.optString("text", "")
                        )
                    )
                }
            }

            chartSymbol = sym
            if (TF_NAMES.contains(tf)) selectedChartTf = tf
            chartDigits = digits
            chartBid = bid
            chartAsk = ask
            chartUpdatedAt = updated
            chartCloseTs = js.optLong("candle_close_ts", 0L)
            chartBars = list
            chartIndicators = indList
            mirrorObjects = mirList
            lastInspectedBar = list.last()
            lastInspectedHover = false
            updateChartControlsUi()
            chartView.setChartData(sym, tf, digits, bid, ask, list, indList)
            chartView.setMirrorObjects(mirList)
            chartView.setVisibilityOverrides(activeIndicators.associate { it.id to it.visible })
            chartView.setShowWatchTrades(showWatchOnChart)
            refreshChartHudText()
        } catch (_: Throwable) {
        }
    }

    private fun applyListsJson(raw: String) {
        try {
            val js = JSONObject(raw)
            isSyncingUi = true
            js.optJSONArray("symbols")?.let { arr ->
                val list = jsonToList(arr)
                if (list.isNotEmpty()) {
                    symbolItems = list.toMutableList()
                    setSpinnerItems(spSymbol, symbolItems, lastSnap?.optString("symbol"))
                }
            }
            js.optJSONArray("providers")?.let { arr ->
                val list = jsonToList(arr)
                if (list.isNotEmpty()) {
                    providerItems = list.toMutableList()
                    setSpinnerItems(spProvider, providerItems, lastSnap?.optString("provider"))
                }
            }
            js.optJSONArray("gem_models")?.let { arr ->
                val list = jsonToList(arr)
                if (list.isNotEmpty()) {
                    gemModelItems = list.toMutableList()
                    setSpinnerItems(spGemModel, gemModelItems, lastSnap?.optString("gem_model"))
                }
            }
            js.optJSONArray("claude_models")?.let { arr ->
                val list = jsonToList(arr)
                if (list.isNotEmpty()) {
                    claudeModelItems = list.toMutableList()
                    setSpinnerItems(spClaudeModel, claudeModelItems, lastSnap?.optString("claude_model"))
                }
            }
            js.optJSONArray("tg_modes")?.let { arr ->
                val list = jsonToList(arr)
                if (list.isNotEmpty()) {
                    tgModeItems = list.toMutableList()
                    setSpinnerItems(spTgMode, tgModeItems, lastSnap?.optString("tg_mode"))
                }
            }
            js.optJSONArray("presets")?.let { arr ->
                val list = jsonToList(arr)
                if (list.isNotEmpty()) {
                    presetItems = list.toMutableList()
                    if (!presetItems.contains(COPY_BLOCK_PRESET)) presetItems.add(0, COPY_BLOCK_PRESET)
                    setSpinnerItems(spPreset, listOf("اختر أمراً جاهزاً...") + presetItems)
                    if (::spMergePreset.isInitialized) {
                        setSpinnerItems(spMergePreset, listOf("اختر أمراً جاهزاً...") + presetItems)
                    }
                }
            }
            js.optJSONArray("mt5_indicators")?.let { arr ->
                val parsed = mutableListOf<Mt5IndicatorMeta>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "")
                    val name = obj.optString("name", id)
                    if (id.isNotBlank()) {
                        parsed.add(
                            Mt5IndicatorMeta(
                                id = id,
                                name = name,
                                mt5Path = obj.optString("mt5_path", ""),
                                category = obj.optString("category", "overlay"),
                                source = obj.optString("source", "builtin"),
                                group = obj.optString("group", "")
                            )
                        )
                    }
                }
                if (parsed.isNotEmpty()) {
                    mt5IndicatorItems = parsed
                    refreshMt5IndicatorSpinner()
                }
            }
            if (System.currentTimeMillis() > indSyncLockUntilMs) {
                js.optJSONArray("active_indicators")?.let { arr ->
                    val parsedAct = mutableListOf<ActiveIndicatorItem>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "")
                        if (id.isNotBlank()) {
                            parsedAct.add(
                                ActiveIndicatorItem(
                                    id = id,
                                    name = obj.optString("name", id),
                                    mt5Path = obj.optString("mt5_path", ""),
                                    category = obj.optString("category", "overlay"),
                                    visible = obj.optBoolean("visible", true),
                                    colorHex = obj.optString("color", INDICATOR_COLORS[i % INDICATOR_COLORS.size])
                                )
                            )
                        }
                    }
                    activeIndicators = parsedAct
                    renderIndicatorChips()
                    if (::chartView.isInitialized) {
                        chartView.setVisibilityOverrides(activeIndicators.associate { it.id to it.visible })
                    }
                }
            }
            if (js.has("ind_hint")) {
                indHintTxt = js.optString("ind_hint", "")
            }
            js.optJSONObject("mirror")?.let { mirObj ->
                if (System.currentTimeMillis() > mirrorSyncLockUntilMs) {
                    mirrorOn = mirObj.optBoolean("on", false)
                    mirrorShow = mirObj.optBoolean("show", true)
                    mirrorObjShow = mirObj.optBoolean("obj_show", true)
                    mirObj.optJSONObject("obj_types")?.let { otObj ->
                        MIRROR_OBJ_TYPES.forEach { (tag, _) ->
                            if (otObj.has(tag)) mirrorObjTypes[tag] = otObj.optBoolean(tag, true)
                        }
                    }
                    mirObj.optJSONArray("catalog")?.let { catArr ->
                        val parsedCat = mutableListOf<MirrorGroupCfg>()
                        for (i in 0 until catArr.length()) {
                            val gObj = catArr.optJSONObject(i) ?: continue
                            val gKey = gObj.optString("key", "")
                            if (gKey.isBlank()) continue
                            val bufsList = mutableListOf<MirrorBufCfg>()
                            val bArr = gObj.optJSONArray("bufs")
                            if (bArr != null) {
                                for (j in 0 until bArr.length()) {
                                    val bo = bArr.optJSONObject(j) ?: continue
                                    val bKey = bo.optString("key", "")
                                    if (bKey.isBlank()) continue
                                    bufsList.add(
                                        MirrorBufCfg(
                                            key = bKey,
                                            bi = bo.optInt("bi", j),
                                            vis = bo.optBoolean("vis", true),
                                            colorHex = bo.optString("color", "#F59E0B"),
                                            width = bo.optDouble("width", 1.6).toFloat().coerceIn(0.5f, 6f),
                                            style = bo.optString("style", "line")
                                        )
                                    )
                                }
                            }
                            parsedCat.add(
                                MirrorGroupCfg(
                                    key = gKey,
                                    win = gObj.optInt("win", 0),
                                    name = gObj.optString("name", gKey),
                                    vis = gObj.optBoolean("vis", true),
                                    bufs = bufsList
                                )
                            )
                        }
                        mirrorCatalog = parsedCat
                    }
                }
                mirrorStateTxt = mirObj.optString("state_txt", "")
            }
            updateMirrorButtonsUi()
            renderMirrorDialogContent()
            if (js.has("alerts") && !js.isNull("alerts")) {
                js.optJSONArray("alerts")?.let { arr -> applyAlertsJson(arr.toString()) }
            }
            if (js.has("watch_state") && !js.isNull("watch_state")) {
                js.optJSONObject("watch_state")?.let { obj -> applyWatchJson(obj.toString()) }
            }
        } catch (_: Throwable) {
        } finally {
            isSyncingUi = false
        }
    }

    private fun jsonToList(arr: JSONArray): List<String> {
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotBlank()) out.add(s)
        }
        return out
    }

    // ==========================================================
    // File Storage & Sharing
    // ==========================================================
    private fun saveTextFileToDownloads(name: String, content: String): Uri? {
        return try {
            val safeName = name.ifBlank { "SMC_file.txt" }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SMC")
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                if (uri != null) {
                    contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                }
                uri
            } else {
                val baseDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                val dir = File(baseDir, "SMC").apply { mkdirs() }
                val f = File(dir, safeName)
                f.writeText(content, Charsets.UTF_8)
                Uri.fromFile(f)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun shareFileText() {
        if (fileText.isBlank()) {
            notifyActionCompleted(false, "لا يوجد ملف لمشاركته", "استلم الملف أولاً")
            return
        }
        val uri = saveTextFileToDownloads(fileName, fileText)
        if (uri != null && uri.scheme == "content") {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "مشاركة ملف SMC"))
        } else {
            sharePlainText(fileText, fileName)
        }
    }

    private fun sharePlainText(text: String, subject: String) {
        if (text.isBlank()) {
            notifyActionCompleted(false, "لا يوجد نص للمشاركة")
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(intent, "مشاركة"))
    }

    private fun copyText(label: String, text: String) {
        if (text.isBlank()) {
            notifyActionCompleted(false, "لا يوجد محتوى لنسخه")
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        notifyActionCompleted(true, "تم نسخ $label إلى الحافظة")
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun formatUnixTime(sec: Long, tf: String): String {
        val df = SimpleDateFormat(if (tf == "H4" || tf == "D1") "MM-dd HH:mm" else "HH:mm", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT+03:00")
        }
        return df.format(Date(sec * 1000L))
    }

    // ==========================================================
    // Interactive Candlestick Canvas View (PC-Smooth Pan, Y-Pan, Axis Y-Scale, Pinch Zoom, Crosshair, Countdown)
    // ==========================================================
    inner class CandleChartView(
        context: Context,
        private val onBarInspect: (CandleBar, Boolean) -> Unit
    ) : View(context) {

        private var bars: List<CandleBar> = emptyList()
        private var indicators: List<ChartIndicatorData> = emptyList()
        private var mirrorObjs: List<MirrorObjItem> = emptyList()
        private var watchPlans: List<WatchPlanItem> = emptyList()
        private var visibilityOverrides: Map<String, Boolean> = emptyMap()
        private var sym: String = "XAUUSD"
        private var tf: String = "M15"
        private var digits: Int = 2
        private var bid: Double = 0.0
        private var ask: Double = 0.0
        private var showWatchTrades: Boolean = true

        private var candleStepPx = dp(10).toFloat()
        private var viewOffsetF = -6f // negative gives clean right-side breathing margin like MT5/PC
        private var priceAuto = true
        private var priceCenter = 0.0
        private var priceSpan = 1.0
        private var lastAutoPMin = 0.0
        private var lastAutoPMax = 1.0
        private var lastMainH = 200f

        private var dragMode = 0 // 0=none, 1=plot, 2=price-axis
        private var dragStartX = 0f
        private var dragStartY = 0f
        private var dragStartCenter = 0.0
        private var dragStartSpan = 1.0
        private var crossX = -1f
        private var crossY = -1f

        private val scroller = OverScroller(context)

        private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (bars.isEmpty()) return false
                scroller.forceFinished(true)
                val padL = dp(10).toFloat()
                val padR = dp(68).toFloat()
                val plotW = max(40f, width - padL - padR)
                val oldStep = max(4f, candleStepPx)
                val newStep = (oldStep * detector.scaleFactor).coerceIn(dp(4).toFloat(), dp(40).toFloat())
                val fx = detector.focusX.coerceIn(padL, padL + plotW)
                val oldRightIdx = bars.size.toFloat() - viewOffsetF
                val barAtFocus = oldRightIdx - (padL + plotW - fx) / oldStep
                candleStepPx = newStep
                val newRightIdx = barAtFocus + (padL + plotW - fx) / newStep
                viewOffsetF = clampOffset(bars.size.toFloat() - newRightIdx, plotW, newStep)
                invalidate()
                return true
            }
        })

        private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                scroller.forceFinished(true)
                dragStartX = e.x
                dragStartY = e.y
                val padR = dp(68).toFloat()
                dragMode = if (e.x >= width - padR) 2 else 1
                if (priceAuto && lastAutoPMax > lastAutoPMin) {
                    priceCenter = (lastAutoPMax + lastAutoPMin) * 0.5
                    priceSpan = max(1e-9, lastAutoPMax - lastAutoPMin)
                }
                dragStartCenter = priceCenter
                dragStartSpan = priceSpan
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (bars.isEmpty() || scaleDetector.isInProgress || e2.pointerCount > 1) return false
                val padL = dp(10).toFloat()
                val padR = dp(68).toFloat()
                val plotW = max(40f, width - padL - padR)
                val step = max(4f, candleStepPx)

                if (dragMode == 2) {
                    // Right price-axis drag: stretch / compress vertical price scale
                    if (priceAuto) {
                        priceAuto = false
                        updateAutoScaleButtonUi(false)
                    }
                    val dyTotal = e2.y - dragStartY
                    val factor = exp((dyTotal / max(120f, lastMainH * 0.45f)).toDouble()).coerceIn(0.15, 8.0)
                    val minSpan = max(abs(dragStartCenter) * 0.0002, 0.0005)
                    priceSpan = max(minSpan, dragStartSpan * factor)
                    invalidate()
                    return true
                }

                // Smooth pixel-granular horizontal pan
                viewOffsetF = clampOffset(viewOffsetF + (-distanceX / step), plotW, step)

                // Smooth vertical pan (locks softly on quick horizontal swipes until intentional vertical pull)
                val dyTotal = e2.y - dragStartY
                val dxTotal = e2.x - dragStartX
                if (!priceAuto || (abs(dyTotal) > dp(14) && abs(dyTotal) > abs(dxTotal) * 0.45f)) {
                    if (priceAuto) {
                        priceAuto = false
                        updateAutoScaleButtonUi(false)
                    }
                    val dPrice = (-distanceY / max(60f, lastMainH)) * priceSpan
                    priceCenter += dPrice
                }
                invalidate()
                return true
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (bars.isEmpty() || dragMode != 1 || scaleDetector.isInProgress) return false
                val padL = dp(10).toFloat()
                val padR = dp(68).toFloat()
                val plotW = max(40f, width - padL - padR)
                val step = max(4f, candleStepPx)
                val (minOff, maxOff) = offsetBounds(plotW, step)
                scroller.fling(
                    (viewOffsetF * step).roundToInt(),
                    0,
                    velocityX.toInt(),
                    0,
                    (minOff * step).roundToInt(),
                    (maxOff * step).roundToInt(),
                    0,
                    0
                )
                postInvalidateOnAnimation()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (bars.isEmpty()) return false
                if (crossX >= 0f && abs(e.x - crossX) < dp(18) && abs(e.y - crossY) < dp(18)) {
                    crossX = -1f
                    crossY = -1f
                    onBarInspect(bars.last(), false)
                } else {
                    crossX = e.x
                    crossY = e.y
                    inspectAt(crossX)
                }
                invalidate()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                resetPriceScale()
                return true
            }
        })

        private val bgPaint = Paint().apply { color = Color.parseColor(COL_BG) }
        private val subBgPaint = Paint().apply { color = Color.parseColor("#080E1A") }
        private val gridPaint = Paint().apply {
            color = Color.parseColor("#1E293B")
            strokeWidth = 1.5f
            pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)
        }
        private val axisPaint = Paint().apply {
            color = Color.parseColor("#334155")
            strokeWidth = 2f
        }
        private val axisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = dp(10).toFloat()
            typeface = Typeface.MONOSPACE
        }
        private val emptyTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = dp(14).toFloat()
            textAlign = Paint.Align.CENTER
        }
        private val bullPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#10B981")
            strokeWidth = 2.5f
        }
        private val bearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EF4444")
            strokeWidth = 2.5f
        }
        private val bidLinePaint = Paint().apply {
            color = Color.parseColor("#38BDF8")
            strokeWidth = 2.5f
            pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
        }
        private val bidTagPaint = Paint().apply {
            color = Color.parseColor("#0284C7")
        }
        private val cdTagPaint = Paint().apply {
            color = Color.parseColor("#1E293B")
        }
        private val bidTagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = dp(10).toFloat()
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        private val cdTagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FBBF24")
            textSize = dp(9).toFloat()
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        private val crossPaint = Paint().apply {
            color = Color.parseColor("#64748B")
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
        }
        private val indLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val indDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(10).toFloat()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val mirrorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val mirrorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val mirrorTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(9).toFloat()
        }
        private val mirrorArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(10).toFloat()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        private val watchZonePaint = Paint().apply {
            color = Color.parseColor("#337C3AED")
            style = Paint.Style.FILL
        }
        private val watchLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(12f, 6f), 0f)
        }

        private fun offsetBounds(plotW: Float, step: Float): Pair<Float, Float> {
            val visBars = max(6f, plotW / max(4f, step))
            val minOff = -(visBars - 3f)
            val maxOff = max(0f, bars.size.toFloat() - 3f)
            return minOff to maxOff
        }

        private fun clampOffset(off: Float, plotW: Float, step: Float): Float {
            if (bars.isEmpty()) return -6f
            val (minOff, maxOff) = offsetBounds(plotW, step)
            return off.coerceIn(minOff, maxOff)
        }

        private fun updateAutoScaleButtonUi(isAuto: Boolean) {
            if (::btnAutoScale.isInitialized) {
                btnAutoScale.setBackgroundColor(Color.parseColor(if (isAuto) COL_SURFACE else "#B45309"))
            }
            if (::btnFsAutoScale.isInitialized) {
                btnFsAutoScale.setBackgroundColor(Color.parseColor(if (isAuto) COL_SURFACE else "#B45309"))
            }
        }

        fun setChartData(
            s: String,
            t: String,
            d: Int,
            b: Double,
            a: Double,
            list: List<CandleBar>,
            indList: List<ChartIndicatorData> = emptyList()
        ) {
            val symOrTfChanged = (sym != s || tf != t)
            sym = s
            tf = t
            digits = d
            bid = b
            ask = a
            bars = list
            indicators = indList
            if (symOrTfChanged) {
                viewOffsetF = -6f
                priceAuto = true
                updateAutoScaleButtonUi(true)
            } else if (width > 0) {
                val plotW = max(40f, width - dp(10).toFloat() - dp(68).toFloat())
                viewOffsetF = clampOffset(viewOffsetF, plotW, candleStepPx)
            }
            invalidate()
        }

        fun setMirrorObjects(list: List<MirrorObjItem>) {
            mirrorObjs = list
            invalidate()
        }

        fun setVisibilityOverrides(map: Map<String, Boolean>) {
            visibilityOverrides = map
            invalidate()
        }

        fun setWatchPlans(plans: List<WatchPlanItem>) {
            watchPlans = plans
            invalidate()
        }

        fun setShowWatchTrades(show: Boolean) {
            showWatchTrades = show
            invalidate()
        }

        fun resetPriceScale() {
            priceAuto = true
            updateAutoScaleButtonUi(true)
            invalidate()
        }

        fun zoomBy(factor: Float) {
            candleStepPx = (candleStepPx * factor).coerceIn(dp(4).toFloat(), dp(40).toFloat())
            if (width > 0 && bars.isNotEmpty()) {
                val plotW = max(40f, width - dp(10).toFloat() - dp(68).toFloat())
                viewOffsetF = clampOffset(viewOffsetF, plotW, candleStepPx)
            }
            invalidate()
        }

        fun resetView() {
            scroller.forceFinished(true)
            viewOffsetF = -6f
            candleStepPx = dp(10).toFloat()
            priceAuto = true
            updateAutoScaleButtonUi(true)
            crossX = -1f
            crossY = -1f
            invalidate()
        }

        override fun computeScroll() {
            if (scroller.computeScrollOffset() && bars.isNotEmpty()) {
                val step = max(4f, candleStepPx)
                val plotW = max(40f, width - dp(10).toFloat() - dp(68).toFloat())
                viewOffsetF = clampOffset(scroller.currX / step, plotW, step)
                postInvalidateOnAnimation()
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            parent?.requestDisallowInterceptTouchEvent(true)
            val sHandled = scaleDetector.onTouchEvent(event)
            val gHandled = gestureDetector.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                dragMode = 0
            }
            return sHandled || gHandled || super.onTouchEvent(event)
        }

        private fun inspectAt(xPos: Float) {
            if (bars.isEmpty() || width <= 0) return
            val padL = dp(10).toFloat()
            val padR = dp(68).toFloat()
            val plotW = max(40f, width - padL - padR)
            val step = max(4f, candleStepPx)
            val rightIdxF = bars.size.toFloat() - viewOffsetF
            val idxF = rightIdxF - (padL + plotW - xPos) / step
            val idx = idxF.toInt().coerceIn(0, bars.size - 1)
            onBarInspect(bars[idx], true)
        }

        private fun parseSafeColor(hex: String, fallback: String = "#F59E0B"): Int {
            return try {
                Color.parseColor(hex)
            } catch (_: Throwable) {
                Color.parseColor(fallback)
            }
        }

        private fun barPosForTime(tSec: Long, tfSec: Long): Float {
            val n = bars.size
            if (n == 0) return 0f
            val lastT = bars[n - 1].timeSec
            if (tSec >= lastT) return (n - 1).toFloat() + (tSec - lastT).toFloat() / max(1f, tfSec.toFloat())
            val firstT = bars[0].timeSec
            if (tSec <= firstT) return -(firstT - tSec).toFloat() / max(1f, tfSec.toFloat())
            var lo = 0
            var hi = n - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val mt = bars[mid].timeSec
                if (mt <= tSec) lo = mid + 1 else hi = mid - 1
            }
            val k = hi.coerceIn(0, n - 1)
            if (k + 1 < n) {
                val span = bars[k + 1].timeSec - bars[k].timeSec
                val frac = if (span > 0) (tSec - bars[k].timeSec).toFloat() / span.toFloat() else 0f
                return k.toFloat() + frac
            }
            return k.toFloat()
        }

        private fun mirrorDashEffect(styleCode: Int): DashPathEffect? = when (styleCode) {
            1 -> DashPathEffect(floatArrayOf(12f, 6f), 0f)
            2 -> DashPathEffect(floatArrayOf(4f, 6f), 0f)
            3 -> DashPathEffect(floatArrayOf(12f, 6f, 4f, 6f), 0f)
            4 -> DashPathEffect(floatArrayOf(12f, 6f, 4f, 6f, 4f, 6f), 0f)
            else -> null
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawRect(0f, 0f, w, h, bgPaint)

            if (bars.isEmpty()) {
                canvas.drawText("اضغط 'عرض الشارت' لنقل الشموع الحية", w / 2f, h / 2f, emptyTextPaint)
                return
            }

            val visibleInds = indicators.filter { ind ->
                if (ind.id.startsWith("MIR:")) ind.visible
                else if (visibilityOverrides.isNotEmpty()) visibilityOverrides[ind.id] == true else ind.visible
            }
            val overlayInds = visibleInds.filter { it.category != "sub" }
            val subInds = visibleInds.filter { it.category == "sub" && (it.values.any { v -> v != null } || it.histogram.any { v -> v != null } || it.extraLines.any { el -> el.values.any { v -> v != null } }) }

            val padL = dp(10).toFloat()
            val padT = dp(16).toFloat()
            val padR = dp(68).toFloat()
            val padB = dp(26).toFloat()
            val plotW = max(40f, w - padL - padR)
            val totalPlotH = max(60f, h - padT - padB)
            val subGap = if (subInds.isNotEmpty()) dp(10).toFloat() else 0f
            val mainH = if (subInds.isNotEmpty()) max(50f, totalPlotH * 0.70f) else totalPlotH
            lastMainH = mainH
            val subTop = padT + mainH + subGap
            val subH = if (subInds.isNotEmpty()) max(36f, totalPlotH - mainH - subGap) else 0f

            val step = max(4f, candleStepPx)
            val total = bars.size
            val rightEdgeX = padL + plotW
            val rightIdxF = total.toFloat() - viewOffsetF
            val visBarsF = plotW / step
            val leftIdxF = rightIdxF - visBarsF
            val startIdx = max(0, (leftIdxF - 1f).toInt())
            val endIdx = min(total, (rightIdxF + 1f).toInt() + 1)
            if (startIdx >= endIdx) return
            val vis = bars.subList(startIdx, endIdx)

            fun xOfBar(globalIdx: Int): Float = rightEdgeX - (rightIdxF - (globalIdx + 0.5f)) * step
            fun xOfPos(posF: Float): Float = rightEdgeX - (rightIdxF - (posF + 0.5f)) * step

            var hi = vis.maxOf { it.high }
            var lo = vis.minOf { it.low }
            val hiC = hi
            val loC = lo
            if (bid > 0 && endIdx >= total - 1) {
                hi = max(hi, bid)
                lo = min(lo, bid)
            }
            for (ind in overlayInds) {
                val allSeries = listOf(ind.values) + ind.extraLines.map { it.values }
                for (s in allSeries) {
                    val slen = s.size
                    if (slen == 0) continue
                    for (i in vis.indices) {
                        val si = (startIdx + i) - (total - slen)
                        if (si in 0 until slen) {
                            val v = s[si]
                            if (v != null && v > 0.0 && v in (0.5 * loC)..(1.5 * hiC)) {
                                hi = max(hi, v)
                                lo = min(lo, v)
                            }
                        }
                    }
                }
            }

            var rng = hi - lo
            if (rng <= 0.0) rng = max(abs(hi) * 0.001, 0.01)
            val autoMax = hi + rng * 0.08
            val autoMin = lo - rng * 0.08
            lastAutoPMax = autoMax
            lastAutoPMin = autoMin

            val pMax: Double
            val pMin: Double
            if (priceAuto || priceSpan <= 0.0) {
                pMax = autoMax
                pMin = autoMin
                priceCenter = (autoMax + autoMin) * 0.5
                priceSpan = max(1e-9, autoMax - autoMin)
            } else {
                pMax = priceCenter + priceSpan * 0.5
                pMin = priceCenter - priceSpan * 0.5
            }
            val pRng = max(1e-9, pMax - pMin)

            fun yOf(p: Double): Float = (padT + ((pMax - p) / pRng) * mainH).toFloat()

            val fmt = "%.${digits.coerceIn(0, 6)}f"
            for (i in 0..5) {
                val frac = i / 5.0
                val yy = (padT + frac * mainH).toFloat()
                val pv = pMax - frac * pRng
                canvas.drawLine(padL, yy, w - padR, yy, gridPaint)
                canvas.drawText(String.format(Locale.US, fmt, pv), w - padR + dp(5), yy + dp(3), axisTextPaint)
            }

            canvas.drawLine(w - padR, padT, w - padR, h - padB, axisPaint)
            canvas.drawLine(padL, padT + mainH, w - padR, padT + mainH, axisPaint)
            if (subInds.isNotEmpty()) {
                canvas.drawLine(padL, h - padB, w - padR, h - padB, axisPaint)
            }

            // Clip main plot horizontally + vertically so candles/overlays stay cleanly inside frame during free Y-pan
            canvas.save()
            canvas.clipRect(padL, padT, rightEdgeX, padT + mainH)

            val bodyHalf = max(1.5f, step * 0.33f)
            val labelStepBars = max(1, (visBarsF / 5f).roundToInt())
            val timeLabels = ArrayList<Pair<Float, String>>()

            for (i in vis.indices) {
                val gIdx = startIdx + i
                val cx = xOfBar(gIdx)
                if (cx < padL - step || cx > rightEdgeX + step) continue
                val bar = vis[i]
                val paint = if (bar.close >= bar.open) bullPaint else bearPaint
                val yHi = yOf(bar.high)
                val yLo = yOf(bar.low)
                val yOp = yOf(bar.open)
                val yCl = yOf(bar.close)
                canvas.drawLine(cx, yHi, cx, yLo, paint)
                val topY = min(yOp, yCl)
                val botY = max(max(yOp, yCl), topY + 2f)
                canvas.drawRect(cx - bodyHalf, topY, cx + bodyHalf, botY, paint)

                if (gIdx % labelStepBars == 0 && cx in (padL + dp(10))..(rightEdgeX - dp(12))) {
                    timeLabels.add(cx to formatUnixTime(bar.timeSec, tf))
                }
            }

            // Draw visible Overlay Indicators (respecting per-line style & width)
            val density = resources.displayMetrics.density
            for (ind in overlayInds) {
                val linesToDraw = listOf(IndicatorLineSeries(ind.colorHex, ind.values, ind.style, ind.width)) + ind.extraLines
                for (ln in linesToDraw) {
                    val slen = ln.values.size
                    if (slen == 0) continue
                    val colInt = parseSafeColor(ln.colorHex, ind.colorHex)
                    val pxW = max(1.6f, ln.width * density * 0.72f)
                    if (ln.style == "dots") {
                        indDotPaint.color = colInt
                        val rad = max(dp(2).toFloat(), ln.width * density * 0.9f)
                        for (i in vis.indices) {
                            val gIdx = startIdx + i
                            val cx = xOfBar(gIdx)
                            if (cx < padL - step || cx > rightEdgeX + step) continue
                            val si = gIdx - (total - slen)
                            val v = if (si in 0 until slen) ln.values[si] else null
                            if (v != null) {
                                canvas.drawCircle(cx, yOf(v), rad, indDotPaint)
                            }
                        }
                    } else {
                        indLinePaint.color = colInt
                        indLinePaint.strokeWidth = pxW
                        val path = Path()
                        var started = false
                        for (i in vis.indices) {
                            val gIdx = startIdx + i
                            val cx = xOfBar(gIdx)
                            if (cx < padL - step || cx > rightEdgeX + step) continue
                            val si = gIdx - (total - slen)
                            val v = if (si in 0 until slen) ln.values[si] else null
                            if (v != null) {
                                val yy = yOf(v)
                                if (!started) {
                                    path.moveTo(cx, yy)
                                    started = true
                                } else {
                                    path.lineTo(cx, yy)
                                }
                            } else if (ln.style != "section") {
                                started = false
                            }
                        }
                        canvas.drawPath(path, indLinePaint)
                    }
                }
            }

            // Draw MT5 Mirror Chart Objects (H, V, T, R, X, A/AU/AD)
            if (mirrorObjs.isNotEmpty()) {
                val tfSec = tfSeconds(tf)
                val farRight = rightEdgeX + step
                for (mo in mirrorObjs) {
                    val colInt = parseSafeColor(mo.colorHex, "#38BDF8")
                    val pxW = max(1.5f, mo.width.toFloat() * density * 0.7f)
                    mirrorStrokePaint.color = colInt
                    mirrorStrokePaint.strokeWidth = pxW
                    mirrorStrokePaint.pathEffect = mirrorDashEffect(mo.style)
                    val x1 = xOfPos(barPosForTime(mo.t1, tfSec))
                    val y1 = yOf(mo.p1).coerceIn(padT - 2000f, padT + mainH + 2000f)
                    when (mo.tag) {
                        "H" -> {
                            canvas.drawLine(padL, y1, rightEdgeX, y1, mirrorStrokePaint)
                        }
                        "V" -> {
                            if (x1 in (padL - step)..(rightEdgeX + step)) {
                                canvas.drawLine(x1, padT, x1, padT + mainH, mirrorStrokePaint)
                            }
                        }
                        "T" -> {
                            var sx1 = x1
                            var sy1 = y1
                            var sx2 = xOfPos(barPosForTime(mo.t2, tfSec))
                            var sy2 = yOf(mo.p2).coerceIn(padT - 2000f, padT + mainH + 2000f)
                            if (sx2 < sx1) {
                                val tx = sx1; val ty = sy1
                                sx1 = sx2; sy1 = sy2
                                sx2 = tx; sy2 = ty
                            }
                            if (mo.ray && sx2 > sx1) {
                                val slope = (sy2 - sy1) / (sx2 - sx1)
                                sy2 = sy1 + slope * (farRight - sx1)
                                sx2 = farRight
                            }
                            if (max(sx1, sx2) >= padL && min(sx1, sx2) <= farRight) {
                                canvas.drawLine(sx1, sy1, sx2, sy2, mirrorStrokePaint)
                            }
                        }
                        "R" -> {
                            var x2 = xOfPos(barPosForTime(mo.t2, tfSec))
                            val y2 = yOf(mo.p2).coerceIn(padT - 2000f, padT + mainH + 2000f)
                            if (mo.ray) x2 = max(x2, farRight)
                            val xa = min(x1, x2)
                            val xb = max(x1, x2)
                            val ya = min(y1, y2)
                            val yb = max(y1, y2)
                            if (xb >= padL && xa <= farRight) {
                                if (mo.fill) {
                                    mirrorFillPaint.color = Color.argb(56, Color.red(colInt), Color.green(colInt), Color.blue(colInt))
                                    canvas.drawRect(xa, ya, xb, yb, mirrorFillPaint)
                                }
                                canvas.drawRect(xa, ya, xb, yb, mirrorStrokePaint)
                            }
                        }
                        "X" -> {
                            val txt = mo.text.trim()
                            if (txt.isNotEmpty() && x1 in padL..rightEdgeX) {
                                mirrorTextPaint.color = colInt
                                canvas.drawText(txt.take(60), x1 + dp(3), y1, mirrorTextPaint)
                            }
                        }
                        "A", "AU", "AD" -> {
                            if (x1 in padL..rightEdgeX) {
                                val symT = when (mo.tag) {
                                    "AU" -> "▲"
                                    "AD" -> "▼"
                                    else -> "◆"
                                }
                                mirrorArrowPaint.color = colInt
                                canvas.drawText(symT, x1, y1 + dp(3), mirrorArrowPaint)
                            }
                        }
                    }
                }
            }

            // Draw Active Smart Watch Trade Levels & Zones (controlled by showWatchTrades & per-plan hiddenOnChart)
            if (showWatchTrades) {
                val symUp = sym.uppercase(Locale.US)
                for (wp in watchPlans) {
                    if (!wp.active || wp.hiddenOnChart || wp.symbol.uppercase(Locale.US) != symUp || wp.state in listOf("cancelled", "done", "sl")) continue
                    val zlo = wp.zoneLo
                    val zhi = wp.zoneHi
                    if (zlo != null && zhi != null && zhi - zlo > 1e-9 && zhi >= pMin && zlo <= pMax) {
                        val y1 = yOf(min(zhi, pMax))
                        val y2 = yOf(max(zlo, pMin))
                        canvas.drawRect(padL, y1, rightEdgeX, y2, watchZonePaint)
                    }
                    for (lv in wp.levels) {
                        if (lv.price !in pMin..pMax) continue
                        val yy = yOf(lv.price)
                        val colInt = parseSafeColor(lv.colorHex, "#A78BFA")
                        watchLinePaint.color = colInt
                        legendPaint.color = colInt
                        canvas.drawLine(padL, yy, rightEdgeX, yy, watchLinePaint)
                        canvas.drawText("${lv.label} ${String.format(Locale.US, fmt, lv.price)}", padL + dp(6), yy - dp(3), legendPaint)
                    }
                }
            }

            if (bid > 0 && bid in pMin..pMax) {
                val yb = yOf(bid)
                canvas.drawLine(padL, yb, rightEdgeX, yb, bidLinePaint)
            }

            canvas.restore()

            // Time labels on bottom axis
            for ((tx, tLbl) in timeLabels) {
                canvas.drawText(tLbl, tx - dp(14), h - dp(8), axisTextPaint)
            }

            // Draw visible Sub-window Indicators
            if (subInds.isNotEmpty() && subH > dp(20)) {
                canvas.drawRect(padL, subTop, w - padR, subTop + subH, subBgPaint)
                canvas.drawRect(padL, subTop, w - padR, subTop + subH, axisPaint)
                subInds.forEachIndexed { idxS, sind ->
                    val allNums = mutableListOf<Double>()
                    val allSeries = listOf(sind.values, sind.histogram) + sind.extraLines.map { it.values }
                    for (arr in allSeries) {
                        val alen = arr.size
                        for (i in vis.indices) {
                            val si = (startIdx + i) - (total - alen)
                            if (si in 0 until alen) {
                                arr[si]?.let { allNums.add(it) }
                            }
                        }
                    }
                    val sMin = sind.minVal ?: (allNums.minOrNull() ?: 0.0)
                    var sMax = sind.maxVal ?: (allNums.maxOrNull() ?: 100.0)
                    if (sMax <= sMin) sMax = sMin + 1.0
                    val sRng = sMax - sMin
                    fun syOf(v: Double): Float = (subTop + dp(4) + ((sMax - v) / sRng) * max(10f, subH - dp(8))).toFloat()

                    if (idxS == 0) {
                        for (lvl in sind.levels) {
                            if (lvl in sMin..sMax) {
                                val ly = syOf(lvl)
                                canvas.drawLine(padL, ly, w - padR, ly, gridPaint)
                                canvas.drawText(String.format(Locale.US, "%.0f", lvl), w - padR + dp(5), ly + dp(3), axisTextPaint)
                            }
                        }
                    }

                    canvas.save()
                    canvas.clipRect(padL, subTop, rightEdgeX, subTop + subH)
                    if (sind.histogram.isNotEmpty()) {
                        val hlen = sind.histogram.size
                        val zeroY = syOf(0.0.coerceIn(sMin, sMax))
                        for (i in vis.indices) {
                            val gIdx = startIdx + i
                            val cx = xOfBar(gIdx)
                            if (cx < padL - step || cx > rightEdgeX + step) continue
                            val si = gIdx - (total - hlen)
                            val hv = if (si in 0 until hlen) sind.histogram[si] else null
                            if (hv != null) {
                                val hy = syOf(hv)
                                val pHist = if (hv >= 0) bullPaint else bearPaint
                                canvas.drawRect(cx - bodyHalf * 0.7f, min(hy, zeroY), cx + bodyHalf * 0.7f, max(hy, zeroY), pHist)
                            }
                        }
                    }

                    val sLines = (if (sind.values.isNotEmpty()) listOf(IndicatorLineSeries(sind.colorHex, sind.values, sind.style, sind.width)) else emptyList()) + sind.extraLines
                    for (sl in sLines) {
                        val alen = sl.values.size
                        if (alen == 0) continue
                        val colInt = parseSafeColor(sl.colorHex, sind.colorHex)
                        val pxW = max(1.5f, sl.width * density * 0.70f)
                        if (sl.style == "dots") {
                            indDotPaint.color = colInt
                            val rad = max(dp(2).toFloat(), sl.width * density * 0.85f)
                            for (i in vis.indices) {
                                val gIdx = startIdx + i
                                val cx = xOfBar(gIdx)
                                if (cx < padL - step || cx > rightEdgeX + step) continue
                                val si = gIdx - (total - alen)
                                val v = if (si in 0 until alen) sl.values[si] else null
                                if (v != null) canvas.drawCircle(cx, syOf(v), rad, indDotPaint)
                            }
                        } else {
                            indLinePaint.color = colInt
                            indLinePaint.strokeWidth = pxW
                            val path = Path()
                            var started = false
                            for (i in vis.indices) {
                                val gIdx = startIdx + i
                                val cx = xOfBar(gIdx)
                                if (cx < padL - step || cx > rightEdgeX + step) continue
                                val si = gIdx - (total - alen)
                                val v = if (si in 0 until alen) sl.values[si] else null
                                if (v != null) {
                                    val yy = syOf(v)
                                    if (!started) {
                                        path.moveTo(cx, yy)
                                        started = true
                                    } else {
                                        path.lineTo(cx, yy)
                                    }
                                } else if (sl.style != "section") {
                                    started = false
                                }
                            }
                            canvas.drawPath(path, indLinePaint)
                        }
                    }
                    canvas.restore()
                }
                legendPaint.color = Color.parseColor("#94A3B8")
                canvas.drawText(subInds.joinToString(" | ") { it.name }, padL + dp(6), subTop + dp(12), legendPaint)
            }

            // Legend for visible indicators
            if (visibleInds.isNotEmpty()) {
                var ly = padT + dp(12)
                visibleInds.take(5).forEach { ind ->
                    legendPaint.color = parseSafeColor(ind.colorHex)
                    canvas.drawText("● ${ind.name}", padL + dp(6), ly, legendPaint)
                    ly += dp(13)
                }
            }

            // Bid tag + Candle close countdown badge on right price axis
            val cdTxt = formatCandleCountdown()
            if (bid > 0 && bid in pMin..pMax) {
                val yb = yOf(bid)
                canvas.drawRect(w - padR + 2f, yb - dp(9), w - 2f, yb + dp(9), bidTagPaint)
                canvas.drawText(String.format(Locale.US, fmt, bid), w - padR + dp(5), yb + dp(3), bidTagTextPaint)
                if (cdTxt.isNotEmpty()) {
                    val cTop = min(padT + mainH - dp(15), yb + dp(10))
                    canvas.drawRect(w - padR + 2f, cTop, w - 2f, cTop + dp(14), cdTagPaint)
                    canvas.drawText("⏱ $cdTxt", w - padR + dp(5), cTop + dp(10), cdTagTextPaint)
                }
            } else if (cdTxt.isNotEmpty()) {
                val cTop = padT + mainH - dp(16)
                canvas.drawRect(w - padR + 2f, cTop, w - 2f, cTop + dp(14), cdTagPaint)
                canvas.drawText("⏱ $cdTxt", w - padR + dp(5), cTop + dp(10), cdTagTextPaint)
            }

            if (crossX in padL..rightEdgeX && crossY in padT..(h - padB)) {
                val idxF = rightIdxF - (rightEdgeX - crossX) / step
                val gIdx = idxF.toInt().coerceIn(0, total - 1)
                val sx = xOfBar(gIdx).coerceIn(padL, rightEdgeX)
                canvas.drawLine(sx, padT, sx, h - padB, crossPaint)
                canvas.drawLine(padL, crossY, rightEdgeX, crossY, crossPaint)
            }
        }
    }
}
