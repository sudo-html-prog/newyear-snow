package com.newyear.snow

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class IconBox(
    val key: String,
    val rect: Rect,
    val vx: Float = 0f,
    val vy: Float = 0f,
    val t: Long = 0L
)

class SnowView(ctx: Context) : View(ctx) {

    companion object {
        // Где лежит «земля» сугроба (доля высоты экрана, чуть выше дока).
        const val GROUND_RATIO = 0.838f
        // На сколько dp ниже верха ячейки начинается сама иконка (для шапок).
        const val ICON_TOP_OFFSET_DP = 14f
        // Максимальная высота сугроба.
        const val HILL_MAX_DP = 38f
        const val BINS = 48
    }

    private class Flake(var x: Float, var y: Float, val vy: Float, val r: Float, val phase: Float)
    private class Strand(val path: Path, val bulbs: FloatArray)

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private val flakes = ArrayList<Flake>()
    private var icons: List<IconBox> = emptyList()
    private val hill = FloatArray(BINS)
    private val hillTmp = FloatArray(BINS)
    private val strands = ArrayList<Strand>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rectF = RectF()
    private val loc = IntArray(2)
    private val rnd = java.util.Random()

    private val prefs = ctx.getSharedPreferences("snow", Context.MODE_PRIVATE)
    private var treeOn = true
    private var treeX = 1f
    private var treeY = 1f
    private var coverDock = true

    fun loadSettings() {
        treeOn = prefs.getBoolean("tree_on", true)
        treeX = prefs.getInt("tree_x", 100) / 100f
        treeY = prefs.getInt("tree_y", 100) / 100f
        coverDock = prefs.getBoolean("cover_dock", true)
        invalidate()
    }

    init {
        loadSettings()
    }

    private fun navInset(minDp: Float): Int =
        maxOf(rootWindowInsets?.stableInsetBottom ?: 0, dp(minDp).toInt())

    private fun navInset(): Int =
        maxOf(rootWindowInsets?.stableInsetBottom ?: 0, dp(40f).toInt())

    private var homeTarget = 1f
    private var homeAlpha = 1f

    /** true или неизвестно: показываем гирлянду и сугроб; false: прячем (не главная страница). */
    fun setHome(home: Boolean?) {
        homeTarget = if (home == false) 0f else 1f
    }

    private inline fun homeLayer(c: Canvas, block: () -> Unit) {
        if (homeAlpha < 0.02f) return
        if (homeAlpha < 0.98f) {
            val cnt = c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (homeAlpha * 255).toInt())
            block()
            c.restoreToCount(cnt)
        } else {
            block()
        }
    }

    private var running = false
    private var lastFrame = 0L
    private var time = 0f
    private val targetFlakes = 60

    private val bulbColors = intArrayOf(
        Color.rgb(255, 70, 70), Color.rgb(255, 214, 64), Color.rgb(80, 170, 255),
        Color.rgb(90, 230, 120), Color.rgb(255, 120, 220)
    )

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val dt = if (lastFrame == 0L) 0.016f
            else ((frameTimeNanos - lastFrame) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastFrame = frameTimeNanos
            try {
                step(dt)
                invalidate()
            } catch (_: Exception) {
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun setActive(a: Boolean) {
        running = a
        Choreographer.getInstance().removeFrameCallback(frame)
        if (a) {
            lastFrame = 0L
            Choreographer.getInstance().postFrameCallback(frame)
        }
    }

    /** Перезапускает анимацию, если она вдруг застыла. */
    fun kick() {
        if (running) setActive(true)
    }

    fun setIcons(list: List<IconBox>) {
        icons = list
    }

    private fun rf() = rnd.nextFloat()

    private fun newFlake(initial: Boolean) = Flake(
        x = rf() * width,
        y = if (initial) rf() * height else -dp(8f),
        vy = dp(50f + rf() * 60f),
        r = dp(1.5f) + rf() * dp(2.2f),
        phase = rf() * 6.28f
    )

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        for (i in 0 until BINS) hill[i] = dp(4f) + dp(2.5f) * (sin(i * 0.55f) + 1f)
        buildStrands(w.toFloat(), h.toFloat())
    }

    // ---------- гирлянда ----------

    private fun buildStrands(w: Float, h: Float) {
        strands.clear()
        // Координаты в долях экрана (x, y): две нити, как на рисунке.
        val a = arrayOf(
            floatArrayOf(1.00f, 0.090f), floatArrayOf(0.83f, 0.111f), floatArrayOf(0.65f, 0.167f),
            floatArrayOf(0.52f, 0.205f), floatArrayOf(0.31f, 0.252f), floatArrayOf(0.14f, 0.291f),
            floatArrayOf(0.055f, 0.308f), floatArrayOf(0.01f, 0.350f), floatArrayOf(0.03f, 0.385f),
            floatArrayOf(0.09f, 0.419f), floatArrayOf(0.23f, 0.457f), floatArrayOf(0.37f, 0.496f),
            floatArrayOf(0.51f, 0.538f), floatArrayOf(0.69f, 0.585f), floatArrayOf(0.83f, 0.611f),
            floatArrayOf(1.00f, 0.620f)
        )
        val b = arrayOf(
            floatArrayOf(0.00f, 0.880f), floatArrayOf(0.14f, 0.846f), floatArrayOf(0.31f, 0.790f),
            floatArrayOf(0.52f, 0.739f), floatArrayOf(0.74f, 0.718f), floatArrayOf(0.83f, 0.692f),
            floatArrayOf(1.00f, 0.654f)
        )
        strands.add(makeStrand(a, w, h))
        strands.add(makeStrand(b, w, h))
    }

    private fun makeStrand(pts: Array<FloatArray>, w: Float, h: Float): Strand {
        val n = pts.size
        val px = FloatArray(n) { pts[it][0] * w }
        val py = FloatArray(n) { pts[it][1] * h }
        val p = Path()
        p.moveTo(px[0], py[0])
        for (i in 0 until n - 1) {
            val i0 = max(i - 1, 0)
            val i3 = min(i + 2, n - 1)
            p.cubicTo(
                px[i] + (px[i + 1] - px[i0]) / 6f, py[i] + (py[i + 1] - py[i0]) / 6f,
                px[i + 1] - (px[i3] - px[i]) / 6f, py[i + 1] - (py[i3] - py[i]) / 6f,
                px[i + 1], py[i + 1]
            )
        }
        val pm = PathMeasure(p, false)
        val len = pm.length
        val step = dp(26f)
        val cnt = (len / step).toInt()
        val bulbs = FloatArray(cnt * 2)
        val pos = FloatArray(2)
        for (k in 0 until cnt) {
            pm.getPosTan(k * step + step / 2f, pos, null)
            bulbs[k * 2] = pos[0]
            bulbs[k * 2 + 1] = pos[1]
        }
        return Strand(p, bulbs)
    }

    // ---------- физика ----------

    private fun addH(i: Int, v: Float, cap: Float) {
        if (i in 0 until BINS) hill[i] = min(cap, hill[i] + v)
    }

    private fun land(bin: Int) {
        val a = dp(0.6f)
        val cap = dp(HILL_MAX_DP)
        addH(bin, a, cap)
        addH(bin - 1, a * 0.5f, cap)
        addH(bin + 1, a * 0.5f, cap)
    }

    private fun step(dt: Float) {
        if (width == 0 || height == 0) return
        time += dt
        homeAlpha += (homeTarget - homeAlpha) * min(1f, dt * 8f)
        val w = width.toFloat()
        val h = height.toFloat()
        val baseY = h * GROUND_RATIO

        if (flakes.isEmpty()) repeat(targetFlakes) { flakes.add(newFlake(true)) }
        if (flakes.size < targetFlakes) flakes.add(newFlake(false))

        val itr = flakes.iterator()
        while (itr.hasNext()) {
            val f = itr.next()
            val prevY = f.y
            f.x += sin(time * 1.2f + f.phase) * dp(14f) * dt
            f.y += f.vy * dt
            var gone = f.y > h + 10 || f.x < -20 || f.x > w + 20
            if (!gone) {
                val bin = (f.x / w * BINS).toInt().coerceIn(0, BINS - 1)
                val surface = baseY - hill[bin]
                if (prevY < surface && f.y >= surface && homeAlpha > 0.5f) {
                    land(bin)
                    gone = true
                }
            }
            if (gone) itr.remove()
        }

        // сглаживаем сугроб, чтобы он был похож на холмики
        for (i in 0 until BINS) {
            val l = hill[max(i - 1, 0)]
            val r = hill[min(i + 1, BINS - 1)]
            hillTmp[i] = hill[i] + ((l + r) / 2f - hill[i]) * 0.015f
        }
        for (i in 0 until BINS) hill[i] = hillTmp[i]
    }

    // ---------- рисование ----------

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        getLocationOnScreen(loc)
        paint.style = Paint.Style.FILL

        homeLayer(c) { drawHill(c) }
        drawHats(c)

        paint.style = Paint.Style.FILL
        paint.color = Color.argb(235, 255, 255, 255)
        for (f in flakes) c.drawCircle(f.x, f.y, f.r, paint)

        homeLayer(c) { drawGarland(c) }
        drawTree(c)
    }

    private fun drawHill(c: Canvas) {
        val w = width.toFloat()
        val base = height * GROUND_RATIO
        val bw = w / BINS
        val bottomY = if (coverDock) (height - navInset(56f)).toFloat() else base
        path.reset()
        path.moveTo(0f, bottomY)
        path.lineTo(0f, base - hill[0])
        for (i in 0 until BINS) {
            val x = (i + 0.5f) * bw
            val y = base - hill[i]
            if (i < BINS - 1) {
                val nx = (i + 1.5f) * bw
                val ny = base - hill[i + 1]
                path.quadTo(x, y, (x + nx) / 2f, (y + ny) / 2f)
            } else {
                path.quadTo(x, y, w, y)
            }
        }
        path.lineTo(w, bottomY)
        path.close()

        paint.style = Paint.Style.FILL
        c.save()
        c.translate(0f, -dp(3f))
        paint.color = Color.rgb(176, 203, 240)
        c.drawPath(path, paint)
        c.restore()
        paint.color = Color.rgb(250, 252, 255)
        c.drawPath(path, paint)
    }

    private fun drawHats(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        for (ic in icons) {
            val dtm = (now - ic.t).coerceIn(0L, 100L).toFloat()
            val r = ic.rect
            val iw = min(r.width().toFloat(), dp(66f))
            val left = (r.left + r.right) / 2f - iw / 2f - loc[0] + ic.vx * dtm
            val top = r.top - loc[1] + dp(ICON_TOP_OFFSET_DP) + ic.vy * dtm
            if (left < -dp(80f) || left > width.toFloat()) continue
            drawHat(c, left + dp(6f), top + dp(9f))
        }
    }

    private fun drawHat(c: Canvas, x: Float, y: Float) {
        c.save()
        c.translate(x, y)
        c.rotate(-14f)
        paint.style = Paint.Style.FILL

        // красный колпак
        path.reset()
        path.moveTo(dp(1f), -dp(6f))
        path.cubicTo(dp(3f), -dp(22f), dp(14f), -dp(33f), dp(28f), -dp(29f))
        path.cubicTo(dp(34f), -dp(22f), dp(35f), -dp(12f), dp(33f), -dp(6f))
        path.close()
        paint.color = Color.rgb(214, 40, 40)
        c.drawPath(path, paint)

        // тень на колпаке
        path.reset()
        path.moveTo(dp(22f), -dp(28f))
        path.cubicTo(dp(31f), -dp(22f), dp(33f), -dp(12f), dp(31f), -dp(6f))
        path.lineTo(dp(33f), -dp(6f))
        path.cubicTo(dp(35f), -dp(12f), dp(34f), -dp(22f), dp(28f), -dp(29f))
        path.close()
        paint.color = Color.rgb(170, 25, 30)
        c.drawPath(path, paint)

        // меховая оторочка
        rectF.set(-dp(1.5f), -dp(9f), dp(35.5f), dp(1f))
        paint.color = Color.rgb(248, 248, 248)
        c.drawRoundRect(rectF, dp(5f), dp(5f), paint)

        // помпон
        c.drawCircle(dp(30f), -dp(27f), dp(4.8f), paint)
        c.restore()
    }

    private fun drawGarland(c: Canvas) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2f)
        paint.color = Color.rgb(22, 90, 40)
        for (s in strands) c.drawPath(s.path, paint)

        paint.style = Paint.Style.FILL
        for (s in strands) {
            var k = 0
            var idx = 0
            while (k + 1 < s.bulbs.size) {
                val x = s.bulbs[k]
                val y = s.bulbs[k + 1]
                val col = bulbColors[idx % bulbColors.size]
                val ph = (sin(time * 3f + idx * 1.7f) + 1f) / 2f
                paint.color = Color.argb((ph * 80).toInt(), Color.red(col), Color.green(col), Color.blue(col))
                c.drawCircle(x, y + dp(6f), dp(9f), paint)
                paint.color = Color.rgb(30, 60, 35)
                c.drawCircle(x, y, dp(1.8f), paint)
                paint.color = Color.argb(110 + (ph * 145).toInt(), Color.red(col), Color.green(col), Color.blue(col))
                c.drawCircle(x, y + dp(5.5f), dp(3.6f), paint)
                k += 2
                idx++
            }
        }
    }

    private fun tri(c: Canvas, cx: Float, y0: Float, y1: Float, w: Float, color: Int) {
        path.reset()
        path.moveTo(cx, y0)
        path.lineTo(cx - w / 2f, y1)
        path.lineTo(cx + w / 2f, y1)
        path.close()
        paint.color = color
        c.drawPath(path, paint)
    }

    private fun drawTree(c: Canvas) {
        if (!treeOn) return
        val tw = dp(56f)
        val th = dp(72f)
        val m = dp(8f)
        val cx = m + tw / 2f + treeX * (width - 2f * m - tw)
        val topMin = maxOf(rootWindowInsets?.stableInsetTop ?: 0, dp(24f).toInt()) + dp(4f)
        val topMax = height - navInset() - th - dp(18f)
        val top = topMin + treeY * max(0f, topMax - topMin)

        // ствол
        paint.color = Color.rgb(110, 70, 35)
        c.drawRect(cx - dp(4f), top + dp(56f), cx + dp(4f), top + dp(64f), paint)

        // ярусы
        tri(c, cx, top + dp(8f), top + dp(32f), tw * 0.50f, Color.rgb(20, 115, 58))
        tri(c, cx, top + dp(22f), top + dp(46f), tw * 0.75f, Color.rgb(30, 148, 71))
        tri(c, cx, top + dp(36f), top + dp(62f), tw * 0.96f, Color.rgb(20, 115, 58))

        // звезда
        path.reset()
        val big = dp(5.5f)
        for (i in 0 until 10) {
            val ang = (-Math.PI / 2 + i * Math.PI / 5).toFloat()
            val rad = if (i % 2 == 0) big else big * 0.45f
            val px = cx + cos(ang) * rad
            val py = top + dp(6f) + sin(ang) * rad
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        paint.color = Color.rgb(255, 214, 51)
        c.drawPath(path, paint)

        // мигающие огоньки
        val lights = arrayOf(
            floatArrayOf(0f, 20f), floatArrayOf(-7f, 33f), floatArrayOf(7f, 36f),
            floatArrayOf(-13f, 50f), floatArrayOf(0f, 47f), floatArrayOf(13f, 52f)
        )
        val colors = intArrayOf(
            Color.rgb(255, 70, 70), Color.rgb(255, 220, 80), Color.rgb(90, 170, 255)
        )
        for (i in lights.indices) {
            val on = ((time * 2f).toInt() + i) % 2 == 0
            val base = colors[i % 3]
            paint.color = Color.argb(
                if (on) 255 else 100, Color.red(base), Color.green(base), Color.blue(base)
            )
            c.drawCircle(cx + dp(lights[i][0]), top + dp(lights[i][1]), dp(2.2f), paint)
        }

        // подарки
        gift(c, cx - dp(27f), top + th - dp(11f), dp(15f), dp(11f), Color.rgb(215, 40, 50), Color.rgb(255, 220, 90))
        gift(c, cx + dp(11f), top + th - dp(9f), dp(15f), dp(9f), Color.rgb(50, 110, 220), Color.WHITE)
        gift(c, cx - dp(7f), top + th - dp(8f), dp(13f), dp(8f), Color.rgb(150, 70, 190), Color.rgb(255, 220, 90))
    }

    private fun gift(c: Canvas, x: Float, y: Float, w: Float, h: Float, body: Int, ribbon: Int) {
        paint.color = body
        c.drawRect(x, y, x + w, y + h, paint)
        paint.color = ribbon
        c.drawRect(x + w / 2f - dp(1f), y, x + w / 2f + dp(1f), y + h, paint)
        c.drawRect(x, y + h / 2f - dp(0.8f), x + w, y + h / 2f + dp(0.8f), paint)
    }
}
