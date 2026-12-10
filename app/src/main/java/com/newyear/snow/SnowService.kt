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
import java.util.concurrent.atomic.AtomicBoolean

class SnowService : AccessibilityService() {

    companion object {
        @Volatile var instance: SnowService? = null

        fun snowOn(ctx: Context): Boolean =
            ctx.getSharedPreferences("snow", Context.MODE_PRIVATE).getBoolean("enabled", true)

        @Volatile var lastPage: String = "нет данных"
        @Volatile var lastLabels: String = ""
        @Volatile var lastTop: String = "?"
        @Volatile var launcherList: String = "?"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var snow: SnowView? = null
    private var launchers: Set<String> = emptySet()
    private var shown = false
    private var density = 1f

    // Обход дерева окон делаем в фоне, чтобы не вешать анимацию.
    private val scanThread = HandlerThread("snow-scan").apply { start() }
    private val scanHandler = Handler(scanThread.looper)
    private val scanning = AtomicBoolean(false)
    @Volatile private var scrollUntil = 0L
    private var refreshPending = false
    @Volatile private var emptyRetries = 0
    private var prev: Map<String, IconBox> = emptyMap()
    private val dbg = ArrayList<String>()

    // Определение «главной страницы» (с домиком) по индикатору страниц лаунчера.
    private var pageA: Boolean? = null
    private var pageB: Boolean? = null
    private var pageNote = ""
    private val pageRegex = Regex("(\\d+)\\s*(?:из|of|/)\\s*(\\d+)")

    private val refreshRunnable = Runnable {
        refreshPending = false
        requestScan()
    }
    private val visRunnable = Runnable { updateVisibility() }

    override fun onServiceConnected() {
        instance = this
        density = resources.displayMetrics.density

        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        launchers = packageManager
            .queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
            .toSet()
        launcherList = launchers.joinToString(", ")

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
        applySettings()

        updateVisibility()
        // Окна могут быть ещё не готовы: проверяем несколько раз, чтобы шапки появились сразу.
        for (t in longArrayOf(300L, 800L, 1600L, 3000L)) handler.postDelayed(visRunnable, t)
    }

    private fun setShown(s: Boolean) {
        if (shown == s) return
        shown = s
        snow?.visibility = if (s) View.VISIBLE else View.INVISIBLE
        snow?.setActive(s)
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

    fun applySettings() {
        snow?.loadSettings()
    }

    fun updateVisibility() {
        if (!snowOn(this)) {
            setShown(false)
            return
        }
        val top = topAppPackage() ?: return
        lastTop = top
        val onHome = top in launchers || top == packageName
        setShown(onHome)
        if (onHome) {
            snow?.kick()
            emptyRetries = if (top in launchers) 12 else 0
            scheduleRefresh(0, force = true)
        }
    }

    private fun scheduleVisibility() {
        handler.removeCallbacks(visRunnable)
        handler.postDelayed(visRunnable, 150)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> scheduleVisibility()

            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val pkg = e.packageName?.toString() ?: return
                if (pkg in launchers && shown) {
                    // Пока идёт прокрутка, сканируем иконки непрерывно, чтобы шапки ехали вместе с ними.
                    scrollUntil = SystemClock.uptimeMillis() + 350
                    requestScan()
                    scheduleRefresh(400, force = true)
                }
            }

            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val pkg = e.packageName?.toString() ?: return
                if (pkg in launchers && shown) scheduleRefresh()
            }
        }
    }

    private fun scheduleRefresh(delay: Long = 700, force: Boolean = false) {
        if (refreshPending && !force) return
        handler.removeCallbacks(refreshRunnable)
        refreshPending = true
        handler.postDelayed(refreshRunnable, delay)
    }

    private fun requestScan() {
        if (!scanning.compareAndSet(false, true)) return
        scanHandler.post {
            try {
                while (true) {
                    scan()
                    if (SystemClock.uptimeMillis() < scrollUntil) Thread.sleep(20) else break
                }
            } catch (_: Exception) {
            } finally {
                scanning.set(false)
            }
        }
    }

    /** Работает в фоновом потоке. */
    private fun scan() {
        val raw = ArrayList<IconBox>()
        dbg.clear()
        pageA = null
        pageB = null
        pageNote = ""
        try {
            val root = rootInActiveWindow
            if (root != null && root.packageName?.toString() in launchers) {
                collect(root, raw, 0)
            }
        } catch (_: Exception) {
        }
        val t = SystemClock.uptimeMillis()
        val out = ArrayList<IconBox>(raw.size)
        for (ic in raw) {
            val old = prev[ic.key]
            var vx = 0f
            var vy = 0f
            if (old != null) {
                val dt = (t - old.t).toFloat()
                if (dt in 8f..250f) {
                    vx = ((ic.rect.left - old.rect.left) / dt).coerceIn(-6f, 6f)
                    vy = ((ic.rect.top - old.rect.top) / dt).coerceIn(-6f, 6f)
                }
            }
            out.add(IconBox(ic.key, ic.rect, vx, vy, t))
        }
        prev = out.associateBy { it.key }
        lastLabels = dbg.take(14).joinToString("\n")
        val retry = out.isEmpty() && emptyRetries > 0
        if (retry) {
            emptyRetries--
            handler.postDelayed({ if (shown) requestScan() }, 200)
        } else {
            if (out.isNotEmpty()) emptyRetries = 0
            val home: Boolean? = pageA ?: pageB
            lastPage = if (pageNote.isEmpty()) "нет данных"
            else pageNote + " → " + (if (home == true) "главная" else "не главная")
            handler.post {
                snow?.setIcons(out)
                snow?.setHome(home)
            }
        }
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<IconBox>, depth: Int) {
        if (depth > 14 || out.size > 80) return
        checkPageText(n)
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
        val kids = ArrayList<AccessibilityNodeInfo>()
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            kids.add(c)
        }
        checkDots(kids)
        for (k in kids) collect(k, out, depth + 1)
    }

    private fun homeNumber(): Int =
        getSharedPreferences("snow", Context.MODE_PRIVATE).getInt("home_page", 2)

    /** Вариант Б: лаунчер подписывает страницу как «N из M». */
    private fun checkPageText(n: AccessibilityNodeInfo) {
        if (pageB != null) return
        val s = (n.contentDescription ?: n.text)?.toString() ?: return
        if (s.length > 60) return
        val m = pageRegex.find(s) ?: return
        val a = m.groupValues[1].toIntOrNull() ?: return
        val b = m.groupValues[2].toIntOrNull() ?: return
        if (b !in 2..20 || a !in 1..b) return
        pageB = (a == homeNumber())
        if (pageA == null) pageNote = "$a из $b (главная №${homeNumber()})"
    }

    /** Вариант А: точки-индикаторы, выбранная точка против «домика». */
    private fun checkDots(kids: List<AccessibilityNodeInfo>) {
        if (pageA != null || kids.size !in 3..20) return
        var sel = -1
        var selCount = 0
        var house = -1
        for (i in kids.indices) {
            val k = kids[i]
            if (k.isSelected) {
                sel = i
                selCount++
            }
            val low = (k.contentDescription ?: k.text)?.toString()?.lowercase() ?: ""
            if (low.contains("главн") || low.contains("home")) house = i
        }
        if (selCount == 1 && house >= 0) {
            pageA = (sel == house)
            pageNote = "точки: выбрана $sel, домик $house"
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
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
