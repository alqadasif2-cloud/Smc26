package com.smc.phone.ytmacro

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs

/** حركة واحدة: نقرة أو سحب أو فتح رابط أو لقطة شاشة والانتقال للتالي. */
data class Stroke(
    val x1: Float, val y1: Float,
    val x2: Float, val y2: Float,
    val dur: Long, val gap: Long,
    val type: String = "gesture",
    val url: String = ""
)

class MacroService : AccessibilityService() {

    companion object {
        var instance: MacroService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var capture: View? = null
    private lateinit var capParams: WindowManager.LayoutParams
    private var stopBtn: View? = null

    private val strokes = mutableListOf<Stroke>()
    var recording = false
        private set
    var playing = false
        private set

    private var lastEnd = 0L
    private var sx = 0f
    private var sy = 0f
    private var ex = 0f
    private var ey = 0f
    private var st = 0L

    private var idx = 0
    private var remaining = 0
    private var recName = ""
    private var shotBtn: View? = null
    private var shotLp: WindowManager.LayoutParams? = null
    var shotShown = false
        private set

    var onShotCaptured: (() -> String?)? = null
    var getShotLabel: (() -> String?)? = null
    var onOpenUrl: ((String) -> Unit)? = null
    var onFallbackInAppShot: (((Boolean) -> Unit) -> Unit)? = null
    var onPassThroughInApp: ((Stroke) -> Boolean)? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        hideShot()
        stopAll()
        instance = null
        super.onDestroy()
    }

    private fun screen(): DisplayMetrics {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return dm
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------------- التسجيل ----------------

    fun startRecord(name: String) {
        if (recording || playing) return
        strokes.clear()
        recName = name
        recording = true
        lastEnd = SystemClock.uptimeMillis()

        capParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        val v = View(this)
        v.setBackgroundColor(Color.argb(25, 255, 0, 0))
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX; sy = e.rawY; ex = sx; ey = sy
                    st = SystemClock.uptimeMillis()
                }
                MotionEvent.ACTION_MOVE -> { ex = e.rawX; ey = e.rawY }
                MotionEvent.ACTION_UP -> {
                    ex = e.rawX; ey = e.rawY
                    val now = SystemClock.uptimeMillis()
                    val dm = screen()
                    val w = dm.widthPixels.toFloat()
                    val h = dm.heightPixels.toFloat()
                    val s = Stroke(
                        (sx / w).coerceIn(0f, 1f), (sy / h).coerceIn(0f, 1f),
                        (ex / w).coerceIn(0f, 1f), (ey / h).coerceIn(0f, 1f),
                        (now - st).coerceIn(1L, 60000L),
                        (st - lastEnd).coerceAtLeast(0L)
                    )
                    lastEnd = now
                    strokes.add(s)
                    passThrough(s)
                }
            }
            true
        }
        capture = v
        wm.addView(v, capParams)
        refreshShot()
        showStopButton("⏹ إيقاف وحفظ التسجيل")
    }

    private fun setTouchable(t: Boolean) {
        val v = capture ?: return
        try {
            capParams.flags = if (t) {
                capParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                capParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            wm.updateViewLayout(v, capParams)
        } catch (e: Exception) { }
    }

    /** يمرّر الحركة المسجلة إلى التطبيق الذي تحتها (تُنفَّذ فورًا داخل التطبيق أو عبر النظام خارجه). */
    private fun passThrough(s: Stroke) {
        if (onPassThroughInApp?.invoke(s) == true) {
            return
        }
        setTouchable(false)
        handler.postDelayed({
            if (!recording) {
                setTouchable(true)
                return@postDelayed
            }
            val restoreSafety = Runnable { setTouchable(true) }
            handler.postDelayed(restoreSafety, s.dur.coerceIn(50L, 1500L) + 400L)
            val ok = dispatchGesture(build(s), object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) {
                    handler.removeCallbacks(restoreSafety)
                    setTouchable(true)
                }
                override fun onCancelled(g: GestureDescription?) {
                    handler.removeCallbacks(restoreSafety)
                    setTouchable(true)
                }
            }, null)
            if (!ok) {
                handler.removeCallbacks(restoreSafety)
                setTouchable(true)
            }
        }, 45L)
    }

    fun recordOpenUrl(url: String) {
        if (!recording || url.isBlank()) return
        val now = SystemClock.uptimeMillis()
        val gap = (now - lastEnd).coerceAtLeast(0L)
        lastEnd = now
        strokes.add(Stroke(0f, 0f, 0f, 0f, 1L, gap, "open_url", url))
    }

    fun stopRecord() {
        if (!recording) return
        recording = false
        removeViews()
        MacroStore.save(this, recName, strokes)
        toast("تم حفظ «$recName» (${strokes.size} خطوة)")
    }

    // ---------------- التشغيل ----------------

    fun startPlay(name: String, repeat: Int) {
        if (playing || recording) return
        strokes.clear()
        strokes.addAll(MacroStore.load(this, name))
        if (strokes.isEmpty()) { toast("لا يوجد تسجيل محفوظ"); return }
        playing = true
        remaining = repeat.coerceAtLeast(1)
        idx = 0
        showStopButton("⏹ إيقاف التشغيل")
        playNext()
    }

    private fun playNext() {
        if (!playing) return
        if (idx >= strokes.size) {
            remaining--
            idx = 0
            if (remaining <= 0) { stopPlay(); return }
            handler.postDelayed({ playNext() }, 800)
            return
        }
        val s = strokes[idx]
        handler.postDelayed({
            if (!playing) return@postDelayed
            when (s.type) {
                "open_url" -> {
                    if (s.url.isNotBlank()) onOpenUrl?.invoke(s.url)
                    idx++
                    handler.postDelayed({ playNext() }, 2000)
                }
                "shot_next" -> {
                    takeShot(onComplete = {
                        if (!playing) return@takeShot
                        if (s.url.isNotBlank()) onOpenUrl?.invoke(s.url)
                        idx++
                        handler.postDelayed({ playNext() }, if (s.url.isNotBlank()) 2000L else 400L)
                    })
                }
                else -> {
                    val ok = dispatchGesture(build(s), object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(g: GestureDescription?) { idx++; playNext() }
                        override fun onCancelled(g: GestureDescription?) { idx++; playNext() }
                    }, null)
                    if (!ok) { idx++; playNext() }
                }
            }
        }, s.gap)
    }

    fun stopPlay() {
        if (!playing) return
        playing = false
        handler.removeCallbacksAndMessages(null)
        removeViews()
        toast("انتهى التشغيل")
    }

    private fun stopAll() {
        recording = false
        playing = false
        handler.removeCallbacksAndMessages(null)
        removeViews()
    }

    // ---------------- مساعدات ----------------

    private fun build(s: Stroke): GestureDescription {
        val dm = screen()
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val x1 = (s.x1 * w).coerceIn(1f, w - 1)
        val y1 = (s.y1 * h).coerceIn(1f, h - 1)
        val x2 = (s.x2 * w).coerceIn(1f, w - 1)
        val y2 = (s.y2 * h).coerceIn(1f, h - 1)
        val p = Path()
        p.moveTo(x1, y1)
        val swipe = abs(x2 - x1) > 18f || abs(y2 - y1) > 18f
        if (swipe) p.lineTo(x2, y2)
        val d = if (swipe) s.dur.coerceIn(60L, 60000L) else s.dur.coerceIn(50L, 60000L)
        return GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, d))
            .build()
    }

    private fun showStopButton(label: String) {
        val tv = TextView(this)
        tv.text = label
        tv.setTextColor(Color.WHITE)
        tv.setBackgroundColor(Color.parseColor("#D32F2F"))
        tv.textSize = 14f
        tv.setPadding(36, 24, 36, 24)
        tv.setOnClickListener {
            if (recording) stopRecord() else if (playing) stopPlay()
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.END
        lp.y = 200
        lp.x = 16
        stopBtn = tv
        wm.addView(tv, lp)
    }

    private fun removeViews() {
        try { capture?.let { wm.removeView(it) } } catch (e: Exception) { }
        try { stopBtn?.let { wm.removeView(it) } } catch (e: Exception) { }
        capture = null
        stopBtn = null
    }

    // ---------------- زر لقطة الشاشة العائم ----------------

    private val ioExecutor = Executors.newSingleThreadExecutor()

    fun toggleShot() {
        if (shotShown) hideShot() else showShot()
    }

    @Suppress("RtlHardcoded")
    private fun showShot() {
        if (shotBtn != null) return
        val tv = TextView(this)
        tv.text = "📷"
        tv.textSize = 24f
        tv.setTextColor(Color.WHITE)
        tv.gravity = Gravity.CENTER
        tv.setPadding(28, 22, 28, 22)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#DD1565C0"))
            setStroke(3, Color.WHITE)
        }
        tv.background = bg
        tv.elevation = 12f

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        // استخدام Gravity.LEFT يمنع انعكاس اتجاه السحب في الواجهة العربية RTL
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.x = 24
        lp.y = 420
        var dx = 0f
        var dy = 0f
        var ox = 0
        var oy = 0
        var moved = false
        tv.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY; ox = lp.x; oy = lp.y; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val mx = (e.rawX - dx).toInt()
                    val my = (e.rawY - dy).toInt()
                    if (abs(mx) > 10 || abs(my) > 10) moved = true
                    if (moved) {
                        val dm = screen()
                        val maxX = (dm.widthPixels - tv.width).coerceAtLeast(0)
                        val maxY = (dm.heightPixels - tv.height).coerceAtLeast(0)
                        lp.x = (ox + mx).coerceIn(0, maxX)
                        lp.y = (oy + my).coerceIn(0, maxY)
                        try { wm.updateViewLayout(tv, lp) } catch (_: Exception) { }
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) takeShot()
            }
            true
        }
        shotBtn = tv
        shotLp = lp
        shotShown = true
        try {
            wm.addView(tv, lp)
        } catch (e: Exception) {
            shotBtn = null
            shotLp = null
            shotShown = false
            toast("تعذّر إظهار الزر العائم")
        }
    }

    private fun hideShot() {
        try { shotBtn?.let { wm.removeView(it) } } catch (_: Exception) { }
        shotBtn = null
        shotLp = null
        shotShown = false
    }

    /** يعيد الزر فوق طبقة التسجيل. */
    private fun refreshShot() {
        if (!shotShown) return
        val tv = shotBtn ?: return
        val lp = shotLp ?: return
        try {
            wm.removeView(tv)
            wm.addView(tv, lp)
        } catch (_: Exception) { }
    }

    private fun restoreShotOverlays() {
        shotBtn?.visibility = View.VISIBLE
        stopBtn?.visibility = View.VISIBLE
        capture?.visibility = View.VISIBLE
    }

    fun setShotOverlayVisible(visible: Boolean) {
        if (!shotShown) return
        handler.post {
            shotBtn?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun takeShot(onComplete: (() -> Unit)? = null) {
        val wasRecording = recording
        val shotGap = if (wasRecording) {
            val now = SystemClock.uptimeMillis()
            val g = (now - lastEnd).coerceAtLeast(0L)
            lastEnd = now
            g
        } else 0L

        val finishShotFlow: () -> Unit = {
            if (wasRecording && recording) {
                val nextUrl = onShotCaptured?.invoke() ?: ""
                strokes.add(Stroke(0f, 0f, 0f, 0f, 1L, shotGap, "shot_next", nextUrl))
            }
            onComplete?.invoke()
        }

        val tryFallbackShot: () -> Unit = {
            val fallback = onFallbackInAppShot
            if (fallback != null) {
                fallback.invoke { savedOk ->
                    restoreShotOverlays()
                    if (savedOk) {
                        finishShotFlow()
                    } else {
                        fallbackGlobalShot(finishShotFlow)
                    }
                }
            } else {
                fallbackGlobalShot(finishShotFlow)
            }
        }

        val shotLabel = getShotLabel?.invoke()
        shotBtn?.visibility = View.INVISIBLE
        stopBtn?.visibility = View.INVISIBLE
        capture?.visibility = View.INVISIBLE

        handler.postDelayed({
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                val hwBuffer = screenshot.hardwareBuffer
                                val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                                val copyBitmap = hwBitmap?.copy(Bitmap.Config.ARGB_8888, true)
                                hwBitmap?.recycle()
                                hwBuffer.close()

                                if (copyBitmap != null) {
                                    restoreShotOverlays()
                                    val check = ScreenshotSaver.verifyBitmapIntegrity(copyBitmap, requireLandscape = false)
                                    if (!check.ok) {
                                        copyBitmap.recycle()
                                        tryFallbackShot()
                                        return
                                    }
                                    ioExecutor.execute {
                                        val saved = ScreenshotSaver.saveAndVerify(this@MacroService, copyBitmap, shotLabel, requireLandscape = false)
                                        copyBitmap.recycle()
                                        handler.post {
                                            if (saved != null) {
                                                toast("تم التحقق وحفظ الصورة في المعرض: ${saved.name} ✅")
                                                finishShotFlow()
                                            } else {
                                                tryFallbackShot()
                                            }
                                        }
                                    }
                                } else {
                                    tryFallbackShot()
                                }
                            }

                            override fun onFailure(errorCode: Int) {
                                tryFallbackShot()
                            }
                        }
                    )
                } catch (_: Exception) {
                    tryFallbackShot()
                }
            } else {
                tryFallbackShot()
            }
        }, 250)
    }

    private fun fallbackGlobalShot(onAfter: (() -> Unit)? = null) {
        var ok = false
        if (Build.VERSION.SDK_INT >= 28) {
            ok = performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            if (ok) {
                toast("تم التقاط لقطة الشاشة وحفظها ✅")
            } else {
                toast("تعذّر التقاط الشاشة — تأكد من تفعيل صلاحية إمكانية الوصول")
            }
        } else {
            toast("لتصوير الشاشة خارج التطبيق يلزم أندرويد 9 أو أحدث")
        }
        handler.postDelayed({
            restoreShotOverlays()
            if (ok) onAfter?.invoke()
        }, 800)
    }
}
