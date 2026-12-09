package com.asistenlayar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * Maskot CARLEY dalam gelembung bulat, digambar langsung dengan Canvas
 * (tanpa WebView / internet). state: "idle", "think", "talk".
 */
class MascotView(context: Context) : View(context) {

    var state: String = "idle"

    private val ui = Handler(Looper.getMainLooper())
    private val t0 = SystemClock.uptimeMillis()
    private var running = true

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()

    private val cBlue = Color.parseColor("#075CFF")
    private val cBlueLight = Color.parseColor("#6FA8FF")
    private val cBlack = Color.parseColor("#10101B")
    private val cSkin = Color.parseColor("#FFD8D8")

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            ui.postDelayed(this, if (state == "idle") 66L else 33L)
        }
    }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun setRunning(on: Boolean) {
        if (on == running) return
        running = on
        ui.removeCallbacks(tick)
        if (on && isAttachedToWindow) ui.post(tick)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (running) ui.post(tick)
    }

    override fun onDetachedFromWindow() {
        ui.removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    private fun oval(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int) {
        p.style = Paint.Style.FILL
        p.shader = null
        p.color = color
        rect.set(l, t, r, b)
        c.drawOval(rect, p)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val rad = min(w, h) / 2f
        val cx = w / 2f
        val cy = h / 2f
        val u = rad / 100f
        val t = (SystemClock.uptimeMillis() - t0) / 1000f

        val think = state == "think"
        val talk = state == "talk"

        // Latar gelembung
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(
            cx, cy - 20 * u, rad * 1.1f,
            Color.parseColor("#2A5BC0"), Color.parseColor("#0A1430"),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, rad - 2 * u, p)
        p.shader = null

        c.save()
        path.reset()
        path.addCircle(cx, cy, rad - 3 * u, Path.Direction.CW)
        c.clipPath(path)

        val bob = (sin(t * 1.6f) * 2.5f * u) + if (talk) abs(sin(t * 9f)) * 5f * u else 0f
        val sway = sin(t * 0.6f) * 3f * u
        val fy = cy - 8 * u + bob

        // Badan dan jaket
        oval(c, cx - 55 * u + sway, cy + 42 * u + bob, cx + 55 * u + sway, cy + 130 * u, cBlack)
        oval(c, cx - 30 * u + sway, cy + 46 * u + bob, cx + 30 * u + sway, cy + 78 * u, cBlue)

        // Kepala (bisa miring saat berpikir)
        c.save()
        val tilt = if (think) sin(t * 2f) * 8f else sway * 0.3f
        c.rotate(tilt, cx + sway, fy + 40 * u)
        val hx = cx + sway

        // Rambut belakang
        oval(c, hx - 50 * u, fy - 50 * u, hx + 50 * u, fy + 58 * u, cBlack)
        // Wajah
        oval(c, hx - 36 * u, fy - 38 * u, hx + 36 * u, fy + 40 * u, cSkin)
        // Rambut atas
        oval(c, hx - 44 * u, fy - 58 * u, hx + 44 * u, fy - 12 * u, cBlack)
        // Poni
        for (i in -2..2) {
            oval(c, hx + i * 14 * u - 9 * u, fy - 32 * u, hx + i * 14 * u + 9 * u, fy - 2 * u, cBlack)
        }

        // Mata (berkedip tiap 4 detik)
        val blink = if ((t % 4f) > 3.85f) 0.12f else 1f
        for (s in intArrayOf(-1, 1)) {
            val ex = hx + s * 15 * u
            val ey = fy + 10 * u
            oval(c, ex - 8 * u, ey - 11 * u * blink, ex + 8 * u, ey + 11 * u * blink, cBlue)
            oval(c, ex - 3.5f * u, ey - 7 * u * blink, ex + 3.5f * u, ey + 1 * u * blink, Color.WHITE)
        }

        // Pipi
        oval(c, hx - 30 * u, fy + 22 * u, hx - 20 * u, fy + 27 * u, Color.parseColor("#FFB4B4"))
        oval(c, hx + 20 * u, fy + 22 * u, hx + 30 * u, fy + 27 * u, Color.parseColor("#FFB4B4"))

        // Mulut
        if (talk) {
            val open = 2.5f + abs(sin(t * 10f)) * 5f
            oval(c, hx - 5 * u, fy + 28 * u, hx + 5 * u, fy + (28 + open * 2) * u, Color.parseColor("#B0304A"))
        } else {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.8f * u
            p.color = Color.parseColor("#B0304A")
            rect.set(hx - 6 * u, fy + 24 * u, hx + 6 * u, fy + 34 * u)
            c.drawArc(rect, 20f, 140f, false, p)
            p.style = Paint.Style.FILL
        }

        // Mahkota
        p.style = Paint.Style.FILL
        p.color = cBlue
        path.reset()
        path.moveTo(hx - 24 * u, fy - 56 * u)
        path.lineTo(hx - 28 * u, fy - 78 * u)
        path.lineTo(hx - 13 * u, fy - 66 * u)
        path.lineTo(hx, fy - 84 * u)
        path.lineTo(hx + 13 * u, fy - 66 * u)
        path.lineTo(hx + 28 * u, fy - 78 * u)
        path.lineTo(hx + 24 * u, fy - 56 * u)
        path.close()
        c.drawPath(path, p)
        c.restore()
        c.restore()

        // Cincin gelembung (berdenyut saat berpikir)
        val pulse = if (think) 0.5f + 0.5f * sin(t * 6f) else 0f
        p.style = Paint.Style.STROKE
        p.strokeWidth = (3f + 2f * pulse) * u
        p.color = if (think) cBlueLight else Color.parseColor("#2F6FEB")
        c.drawCircle(cx, cy, rad - 2 * u, p)
        p.style = Paint.Style.FILL
    }
}
