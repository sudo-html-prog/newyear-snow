package com.newyear.snow

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.view.Choreographer
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class IconBox(val key: String, val rect: Rect)

class SnowView(ctx: Context) : View(ctx) {

    private class P(
        var x: Float, var y: Float,
        var vx: Float, var vy: Float,
        var r: Float, var life: Float, var phase: Float
    )

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private val flakes = ArrayList<P>()
    private val bits = ArrayList<P>()
    private var icons: List<IconBox> = emptyList()
    private val amounts = HashMap<String, Float>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val loc = IntArray(2)
    private val rnd = java.util.Random()

    private var running = false
    private var lastFrame = 0L
    private var time = 0f
    private val targetFlakes = 60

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

    private fun newFlake(initial: Boolean): P = P(
        x = rf() * width,
        y = if (initial) rf() * height else -dp(8f),
        vx = 0f,
        vy = dp(50f + rf() * 60f),
        r = dp(1.5f) + rf() * dp(2.2f),
        life = 1f,
        phase = rf() * 6.28f
    )

    private fun driftMax(iw: Float) = min(iw * 0.28f, dp(22f))

    private fun iconWidth(r: Rect) = min(r.width().toFloat(), dp(66f))

    private fun step(dt: Float) {
        if (width == 0 || height == 0) return
        time += dt
        getLocationOnScreen(loc)
        val w = width.toFloat()
        val h = height.toFloat()

        if (flakes.isEmpty()) repeat(targetFlakes) { flakes.add(newFlake(true)) }
        if (flakes.size < targetFlakes) flakes.add(newFlake(false))

        val it = flakes.iterator()
        while (it.hasNext()) {
            val f = it.next()
            val prevY = f.y
            f.x += (sin(time * 1.2f + f.phase) * dp(14f) + f.vx) * dt
            f.y += f.vy * dt
            var gone = f.y > h + 10 || f.x < -20 || f.x > w + 20
            if (!gone) {
                for (ic in icons) {
                    val iw = iconWidth(ic.rect)
                    val cx = (ic.rect.left + ic.rect.right) / 2f - loc[0]
                    if (f.x < cx - iw / 2f || f.x > cx + iw / 2f) continue
                    val a = amounts[ic.key] ?: 0f
                    val line = ic.rect.top - loc[1] + dp(10f) - a * driftMax(iw)
                    if (prevY < line && f.y >= line && rf() < 0.35f) {
                        amounts[ic.key] = min(1f, a + 0.035f)
                        gone = true
                        break
                    }
                }
            }
            if (gone) it.remove()
        }

        val bi = bits.iterator()
        while (bi.hasNext()) {
            val b = bi.next()
            b.life -= dt
            b.vy += dp(700f) * dt
            b.vx -= b.vx * 1.2f * dt
            b.x += b.vx * dt
            b.y += b.vy * dt
            if (b.life <= 0f || b.y > h + 20 || b.x < -40 || b.x > w + 40) bi.remove()
        }
    }

    /** Быстрый свайп: сметаем все сугробы в сторону dir (-1 влево, 1 вправо, 0 случайно). */
    fun sweep(dir: Int) {
        getLocationOnScreen(loc)
        for (ic in icons) {
            val a = amounts[ic.key] ?: 0f
            if (a < 0.02f) continue
            val iw = iconWidth(ic.rect)
            val cx = (ic.rect.left + ic.rect.right) / 2f - loc[0]
            val top = ic.rect.top - loc[1].toFloat() + dp(11f)
            val n = (a * 16).toInt() + 2
            repeat(n) {
                if (bits.size > 400) return@repeat
                val sgn = if (dir != 0) dir.toFloat() else if (rf() < 0.5f) -1f else 1f
                bits.add(
                    P(
                        x = cx + (rf() - 0.5f) * iw,
                        y = top - rf() * a * driftMax(iw),
                        vx = sgn * dp(500f + rf() * 900f),
                        vy = -dp(60f + rf() * 220f),
                        r = dp(1.4f) + rf() * dp(2.4f),
                        life = 0.7f + rf() * 0.6f,
                        phase = 0f
                    )
                )
            }
        }
        amounts.clear()
    }

    /** Медленный свайп: с сугробов осыпаются снежинки вниз. */
    fun shake() {
        getLocationOnScreen(loc)
        for (ic in icons) {
            val a = amounts[ic.key] ?: 0f
            if (a < 0.02f) continue
            val iw = iconWidth(ic.rect)
            val cx = (ic.rect.left + ic.rect.right) / 2f - loc[0]
            val top = ic.rect.top - loc[1].toFloat() + dp(11f)
            val n = (a * 7).toInt() + 1
            repeat(n) {
                if (bits.size > 400) return@repeat
                bits.add(
                    P(
                        x = cx + (rf() - 0.5f) * iw,
                        y = top - rf() * a * driftMax(iw),
                        vx = (rf() - 0.5f) * dp(40f),
                        vy = dp(20f + rf() * 80f),
                        r = dp(1.4f) + rf() * dp(2f),
                        life = 1.6f,
                        phase = 0f
                    )
                )
            }
            amounts[ic.key] = a * 0.55f
        }
    }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        getLocationOnScreen(loc)
        paint.style = Paint.Style.FILL

        for (ic in icons) {
            val a = amounts[ic.key] ?: 0f
            if (a >= 0.02f) drawDrift(c, ic, a)
        }

        paint.color = Color.argb(235, 255, 255, 255)
        for (f in flakes) c.drawCircle(f.x, f.y, f.r, paint)

        for (b in bits) {
            val al = (min(1f, b.life / 0.4f) * 235).toInt().coerceIn(0, 255)
            paint.color = Color.argb(al, 255, 255, 255)
            c.drawCircle(b.x, b.y, b.r, paint)
        }

        drawTree(c)
    }

    private fun drawDrift(c: Canvas, ic: IconBox, a: Float) {
        val iw = iconWidth(ic.rect)
        val cx = (ic.rect.left + ic.rect.right) / 2f - loc[0]
        val base = ic.rect.top - loc[1] + dp(11f)
        val hh = a * driftMax(iw)
        val l = cx - iw / 2f
        val r = cx + iw / 2f
        path.reset()
        path.moveTo(l, base)
        path.cubicTo(l + iw * 0.1f, base - hh * 1.6f, r - iw * 0.1f, base - hh * 1.6f, r, base)
        path.close()

        c.save()
        c.translate(0f, dp(1.5f))
        paint.color = Color.argb(110, 110, 150, 205)
        c.drawPath(path, paint)
        c.restore()

        paint.color = Color.WHITE
        c.drawPath(path, paint)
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
        val tw = dp(56f)
        val th = dp(72f)
        val cx = width - dp(8f) - tw / 2f
        val nav = maxOf(rootWindowInsets?.stableInsetBottom ?: 0, dp(40f).toInt())
        val top = height - nav - th - dp(4f)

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
