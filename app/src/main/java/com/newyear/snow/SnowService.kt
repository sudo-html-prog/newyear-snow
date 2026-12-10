package com.newyear.snow

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import kotlin.math.abs

class SnowService : AccessibilityService() {

    companion object {
        // Свайп быстрее этого порога (dp за миллисекунду) сметает сугробы.
        const val FAST_DP_PER_MS = 2.2f
        // Через сколько мс после начала свайпа без «быстрости» стряхиваем снежинки.
        const val SHAKE_AFTER_MS = 140L
        // Пауза между событиями прокрутки, после которой считаем это новым свайпом.
        const val BURST_GAP_MS = 220L

        @Volatile var instance: SnowService? = null

        fun snowOn(ctx: Context): Boolean =
            ctx.getSharedPreferences("snow", Context.MODE_PRIVATE).getBoolean("enabled", true)

        @Volatile var lastLabels: String = ""
        @Volatile var lastTop: String = "?"
        @Volatile var launcherList: String = "?"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var snow: SnowView? = null
    private var launchers: Set<String> = emptySet()
    private var keyboards: Set<String> = emptySet()
    private var shown = false
    private var density = 1f

    private var burstStart = 0L
    private var lastT = 0L
    private var firstX = Int.MIN_VALUE
    private var lastX = Int.MIN_VALUE
    private var maxV = 0f
    private var swept = false
    private var sawX = false

    // Обход дерева окон делаем в фоне, чтобы не вешать анимацию.
    private val scanThread = HandlerThread("snow-scan").apply { start() }
    private val scanHandler = Handler(scanThread.looper)
    private var refreshPending = false
    private val refreshRunnable = Runnable {
        refreshPending = false
        scanHandler.post { scan() }
    }
    private val shakeRunnable = Runnable {
        if (!swept) snow?.shake()
    }
    private val finishRunnable = Runnable {
        // Запасной вариант, если лаунчер не сообщает scrollX: короткая серия событий = быстрый свайп.
        if (!sawX && !swept && lastT - burstStart < 380) {
            swept = true
            snow?.sweep(0)
        }
        scheduleRefresh(150, force = true)
    }

    override fun onServiceConnected() {
        instance = this
        density = resources.displayMetrics.density

        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        launchers = packageManager
            .queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
            .toSet()
        launcherList = launchers.joinToString(", ")

        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        keyboards = imm.enabledInputMethodList.map { it.packageName }.toSet()

        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        wm = manager
        val v = SnowView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        v.visibility = View.INVISIBLE
        manager.addView(v, lp)
        snow = v

        updateVisibility()
    }

    /** Пакет верхнего окна-приложения (не учитывая оверлеи, шторку и т.п.). */
    private fun topAppPackage(): String? {
        try {
            for (w in windows) {
                if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val p = w.root?.packageName?.toString()
                    if (p != null) return p
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    fun updateVisibility() {
        if (!snowOn(this)) {
            setShown(false)
            return
        }
        val top = topAppPackage() ?: return
        lastTop = top
        val onHome = top in launchers
        setShown(onHome)
        if (onHome) {
            snow?.kick()
            scheduleRefresh(150, force = true)
        }
    }

    private val visRunnable = Runnable { updateVisibility() }

    private fun scheduleVisibility() {
        handler.removeCallbacks(visRunnable)
        handler.postDelayed(visRunnable, 150)
    }

    private fun setShown(s: Boolean) {
        if (shown == s) return
        shown = s
        snow?.visibility = if (s) View.VISIBLE else View.INVISIBLE
        snow?.setActive(s)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> scheduleVisibility()
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val pkg = e.packageName?.toString() ?: return
                if (pkg in launchers && shown) onScroll(e)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val pkg = e.packageName?.toString() ?: return
                if (pkg in launchers && shown) scheduleRefresh()
            }
        }
    }

    private fun onScroll(e: AccessibilityEvent) {
        val now = SystemClock.uptimeMillis()
        if (now - lastT > BURST_GAP_MS) {
            burstStart = now
            firstX = Int.MIN_VALUE
            lastX = Int.MIN_VALUE
            maxV = 0f
            swept = false
            sawX = false
            handler.removeCallbacks(shakeRunnable)
            handler.postDelayed(shakeRunnable, SHAKE_AFTER_MS)
        }
        val x = e.scrollX
        if (firstX == Int.MIN_VALUE) firstX = x
        if (lastX != Int.MIN_VALUE && x != lastX && now > lastT) {
            sawX = true
            val v = abs(x - lastX) / density / (now - lastT).toFloat()
            if (v > maxV) maxV = v
            if (!swept && maxV > FAST_DP_PER_MS) {
                swept = true
                handler.removeCallbacks(shakeRunnable)
                val dx = x - firstX
                snow?.sweep(if (dx > 0) -1 else if (dx < 0) 1 else 0)
            }
        }
        lastX = x
        lastT = now
        handler.removeCallbacks(finishRunnable)
        handler.postDelayed(finishRunnable, 250)
        scheduleRefresh(300, force = true)
    }

    private fun scheduleRefresh(delay: Long = 700, force: Boolean = false) {
        if (refreshPending && !force) return
        handler.removeCallbacks(refreshRunnable)
        refreshPending = true
        handler.postDelayed(refreshRunnable, delay)
    }

    /** Работает в фоновом потоке. */
    private val dbg = ArrayList<String>()

    private fun scan() {
        val out = ArrayList<IconBox>()
        dbg.clear()
        try {
            val root = rootInActiveWindow
            if (root != null && root.packageName?.toString() in launchers) {
                collect(root, out, 0)
            }
        } catch (_: Exception) {
        }
        lastLabels = dbg.take(14).joinToString("\n")
        handler.post { snow?.setIcons(out) }
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<IconBox>, depth: Int) {
        if (depth > 14 || out.size > 80) return
        if (n.isVisibleToUser && (n.isClickable || n.isLongClickable)) {
            val label = (n.text ?: n.contentDescription)?.toString()
            val lower = label?.lowercase() ?: ""
            val isEmptySlot = lower.contains("пуст") || lower.contains("empty") ||
                lower.contains("свобод") || lower.contains("виджет") || lower.contains("widget")
            if (!label.isNullOrBlank() && !isEmptySlot) {
                val r = Rect()
                n.getBoundsInScreen(r)
                val minS = (40 * density).toInt()
                val maxS = (160 * density).toInt()
                if (r.width() in minS..maxS && r.height() in minS..maxS) {
                    out.add(IconBox(label, r))
                    dbg.add("${if (n.text != null) "T" else "D"}: $label ${r.width()}x${r.height()}")
                    return
                }
            }
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            collect(c, out, depth + 1)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        instance = null
        scanThread.quitSafely()
        snow?.setActive(false)
        try {
            snow?.let { wm?.removeView(it) }
        } catch (_: Exception) {
        }
        snow = null
        super.onDestroy()
    }
}
