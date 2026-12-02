package com.xctroller.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * The controller picture. In `live` mode it takes touches (all fingers at once), hands them to the
 * Rust core, and draws what the core says is pressed. Otherwise it is a still preview.
 * The picture is drawn in a 1000 x 600 space scaled to fit whatever size the view has.
 */
class ControllerView(ctx: Context, private val live: Boolean) : View(ctx) {
    private class Ctl(val id: String, val kind: String, val circle: Boolean, val a: Float, val b: Float, val c: Float, val d: Float)

    private val ctls = ArrayList<Ctl>()
    private var body = Path()
    private var series = true

    var haptics = true
    /** Called on the main thread whenever the pad changed (and every half second as a keep-alive). */
    var onState: (() -> Unit)? = null

    private var scale = 1f
    private var offX = 0f
    private var offY = 0f
    private var lastBits = 0
    private var lastSend = 0L
    private var running = false

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val tmp = Path()

    fun load(model: Int, description: String) {
        series = model != 0
        ctls.clear()
        for (line in description.split('\n')) {
            val f = line.split('\t')
            if (f.isEmpty()) continue
            if (f[0] == "body" && f.size > 1) {
                body = parsePath(f[1])
            } else if (f[0] == "ctl" && f.size >= 8) {
                ctls.add(Ctl(f[1], f[2], f[3] == "C", f[4].toFloat(), f[5].toFloat(), f[6].toFloat(), f[7].toFloat()))
            }
        }
        invalidate()
    }

    private fun parsePath(d: String): Path {
        val t = d.trim().split(' ')
        val path = Path()
        var i = 0
        while (i < t.size) {
            when (t[i]) {
                "M" -> { path.moveTo(t[i + 1].toFloat(), t[i + 2].toFloat()); i += 3 }
                "L" -> { path.lineTo(t[i + 1].toFloat(), t[i + 2].toFloat()); i += 3 }
                "C" -> {
                    path.cubicTo(t[i + 1].toFloat(), t[i + 2].toFloat(), t[i + 3].toFloat(), t[i + 4].toFloat(), t[i + 5].toFloat(), t[i + 6].toFloat())
                    i += 7
                }
                "Z" -> { path.close(); i += 1 }
                else -> i += 1
            }
        }
        return path
    }

    // ---- touch -------------------------------------------------------------------------------

    private fun mx(px: Float) = (px - offX) / scale
    private fun my(py: Float) = (py - offY) / scale

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!live) return false
        val now = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val i = e.actionIndex
                Native.touchDown(e.getPointerId(i), mx(e.getX(i)), my(e.getY(i)), now)
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    Native.touchMove(e.getPointerId(i), mx(e.getX(i)), my(e.getY(i)))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                Native.touchUp(e.getPointerId(e.actionIndex), now)
            }
            MotionEvent.ACTION_CANCEL -> Native.cancelAll()
        }
        return true
    }

    // ---- frame loop: pushes changes out and redraws ---------------------------------------------

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            Native.tick(now)
            val dirty = Native.takeDirty()
            if (dirty) {
                val bits = Native.bits()
                val fresh = bits and lastBits.inv()
                lastBits = bits
                if (haptics && fresh != 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                invalidate()
            }
            if (dirty || now - lastSend > 500) {
                lastSend = now
                onState?.invoke()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (live && !running) {
            running = true
            Choreographer.getInstance().postFrameCallback(frame)
        }
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    // ---- drawing -----------------------------------------------------------------------------

    private fun fill(color: Int) { p.style = Paint.Style.FILL; p.shader = null; p.color = color }
    private fun line(color: Int, w: Float) { p.style = Paint.Style.STROKE; p.shader = null; p.color = color; p.strokeWidth = w }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int) {
        tp.textSize = size
        tp.color = color
        c.drawText(s, x, y + size * 0.35f, tp)
    }

    override fun onDraw(c: Canvas) {
        scale = minOf(width / 1000f, height / 600f)
        offX = (width - 1000f * scale) / 2f
        offY = (height - 600f * scale) / 2f
        c.save()
        c.translate(offX, offY)
        c.scale(scale, scale)

        val bits = if (live) Native.bits() else 0
        fun ax(i: Int): Float = if (live) Native.axis(i) else 0f
        fun down(b: Int): Boolean = bits and b != 0

        // triggers and bumpers sit behind the body
        for (k in ctls) {
            if (k.kind == "trig") drawTrigger(c, k, if (k.id == "lt") ax(4) else ax(5))
        }
        for (k in ctls) {
            if (k.id == "lb") drawBumper(c, k, "LB", down(Btn.LB))
            if (k.id == "rb") drawBumper(c, k, "RB", down(Btn.RB))
        }

        drawBody(c)

        for (k in ctls) {
            when (k.id) {
                "ls" -> drawStick(c, k, ax(0), ax(1), down(Btn.L3))
                "rs" -> drawStick(c, k, ax(2), ax(3), down(Btn.R3))
                "dpad" -> drawDpad(c, k, bits)
                "a" -> drawFace(c, k, "A", 0xFF6DC24B.toInt(), down(Btn.A))
                "b" -> drawFace(c, k, "B", 0xFFE4443A.toInt(), down(Btn.B))
                "x" -> drawFace(c, k, "X", 0xFF3E8EDE.toInt(), down(Btn.X))
                "y" -> drawFace(c, k, "Y", 0xFFF2C230.toInt(), down(Btn.Y))
                "view" -> drawSmall(c, k, down(Btn.VIEW)) { drawViewIcon(c, k) }
                "menu" -> drawSmall(c, k, down(Btn.MENU)) { drawMenuIcon(c, k) }
                "share" -> drawSmall(c, k, down(Btn.SHARE)) { drawShareIcon(c, k) }
                "xbox" -> drawGuide(c, k, down(Btn.XBOX))
            }
        }
        c.restore()
    }

    private fun drawTrigger(c: Canvas, k: Ctl, v: Float) {
        fill(0xFF121315.toInt())
        c.drawRoundRect(k.a, k.b, k.a + k.c, k.b + k.d, 26f, 26f, p)
        line(0x30FFFFFF, 2f)
        c.drawRoundRect(k.a, k.b, k.a + k.c, k.b + k.d, 26f, 26f, p)
        if (v > 0f) {
            c.save()
            c.clipRect(k.a, k.b, k.a + k.c, k.b + k.d * v)
            fill((0xB0 shl 24) or (Ui.ACCENT and 0xFFFFFF))
            c.drawRoundRect(k.a, k.b, k.a + k.c, k.b + k.d, 26f, 26f, p)
            c.restore()
        }
        text(c, if (k.id == "lt") "LT" else "RT", k.a + k.c / 2f, k.b + k.d / 2f - 4f, 26f, 0x88FFFFFF.toInt())
    }

    private fun drawBumper(c: Canvas, k: Ctl, name: String, on: Boolean) {
        fill(if (on) Ui.ACCENT else 0xFF1B1C1F.toInt())
        c.drawRoundRect(k.a, k.b, k.a + k.c, k.b + k.d, 28f, 28f, p)
        line(if (on) 0xFFFFFFFF.toInt() else 0x40FFFFFF, 2f)
        c.drawRoundRect(k.a, k.b, k.a + k.c, k.b + k.d, 28f, 28f, p)
        text(c, name, k.a + k.c / 2f, k.b + k.d / 2f, 26f, if (on) 0xFF04140B.toInt() else 0x99FFFFFF.toInt())
    }

    private fun drawBody(c: Canvas) {
        c.save()
        c.translate(0f, 10f)
        fill(0x66000000)
        c.drawPath(body, p)
        c.restore()

        p.style = Paint.Style.FILL
        p.shader = if (series)
            LinearGradient(0f, 100f, 0f, 600f, 0xFF232326.toInt(), 0xFF121214.toInt(), Shader.TileMode.CLAMP)
        else
            LinearGradient(0f, 100f, 0f, 600f, 0xFF2B2C31.toInt(), 0xFF0E0E10.toInt(), Shader.TileMode.CLAMP)
        c.drawPath(body, p)
        p.shader = null

        c.save()
        c.clipPath(body)
        if (!series) {
            // Xbox One: glossy top
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(0f, 100f, 0f, 340f, 0x3CFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
            c.drawRect(0f, 100f, 1000f, 340f, p)
            p.shader = null
        } else {
            // Series: fine dotted grip texture
            fill(0x16FFFFFF)
            var y = 380f
            while (y < 600f) {
                var x = 20f
                while (x < 1000f) {
                    if (x < 200f || x > 800f) c.drawCircle(x, y, 2.2f, p)
                    x += 15f
                }
                y += 15f
            }
        }
        c.restore()

        line(0x3AFFFFFF, 3f)
        c.drawPath(body, p)
    }

    private fun drawStick(c: Canvas, k: Ctl, x: Float, y: Float, clicked: Boolean) {
        fill(0xFF08080A.toInt())
        c.drawCircle(k.a, k.b, k.d + 16f, p)
        line(0x26FFFFFF, 3f)
        c.drawCircle(k.a, k.b, k.d + 16f, p)
        val kx = k.a + x * 26f
        val ky = k.b + y * 26f
        val r = if (clicked) k.d * 0.92f else k.d
        fill(0xFF1F1F23.toInt())
        c.drawCircle(kx, ky, r, p)
        line(0x44FFFFFF, 3f)
        c.drawCircle(kx, ky, r, p)
        line(0x22FFFFFF, 2f)
        c.drawCircle(kx, ky, r * 0.66f, p)
        if (clicked) {
            fill(0x333DDC84)
            c.drawCircle(kx, ky, r, p)
        }
    }

    private fun drawDpad(c: Canvas, k: Ctl, bits: Int) {
        val x = k.a
        val y = k.b
        val r = k.d
        if (series) {
            // Series: round dished d-pad
            fill(0xFF0B0B0D.toInt())
            c.drawCircle(x, y, r + 8f, p)
            line(0x30FFFFFF, 3f)
            c.drawCircle(x, y, r + 8f, p)
        }
        val w = if (series) r * 0.56f else r * 0.62f
        val arm = if (series) r * 0.92f else r
        tmp.reset()
        tmp.moveTo(x - w / 2, y - arm); tmp.lineTo(x + w / 2, y - arm); tmp.lineTo(x + w / 2, y - w / 2)
        tmp.lineTo(x + arm, y - w / 2); tmp.lineTo(x + arm, y + w / 2); tmp.lineTo(x + w / 2, y + w / 2)
        tmp.lineTo(x + w / 2, y + arm); tmp.lineTo(x - w / 2, y + arm); tmp.lineTo(x - w / 2, y + w / 2)
        tmp.lineTo(x - arm, y + w / 2); tmp.lineTo(x - arm, y - w / 2); tmp.lineTo(x - w / 2, y - w / 2)
        tmp.close()
        fill(0xFF222226.toInt())
        c.drawPath(tmp, p)
        line(0x44FFFFFF, 3f)
        c.drawPath(tmp, p)

        val lit = (0xB0 shl 24) or (Ui.ACCENT and 0xFFFFFF)
        fill(lit)
        if (bits and Btn.UP != 0) c.drawRoundRect(x - w / 2, y - arm, x + w / 2, y - w / 2 + 4f, 8f, 8f, p)
        if (bits and Btn.DOWN != 0) c.drawRoundRect(x - w / 2, y + w / 2 - 4f, x + w / 2, y + arm, 8f, 8f, p)
        if (bits and Btn.LEFT != 0) c.drawRoundRect(x - arm, y - w / 2, x - w / 2 + 4f, y + w / 2, 8f, 8f, p)
        if (bits and Btn.RIGHT != 0) c.drawRoundRect(x + w / 2 - 4f, y - w / 2, x + arm, y + w / 2, 8f, 8f, p)

        line(0x66FFFFFF, 3f)
        for (q in 0 until 4) {
            c.save()
            c.rotate(90f * q, x, y)
            tmp.reset()
            tmp.moveTo(x - 9f, y - arm + 24f); tmp.lineTo(x, y - arm + 12f); tmp.lineTo(x + 9f, y - arm + 24f)
            c.drawPath(tmp, p)
            c.restore()
        }
    }

    private fun drawFace(c: Canvas, k: Ctl, name: String, color: Int, on: Boolean) {
        fill(0xFF101012.toInt())
        c.drawCircle(k.a, k.b, k.d + 4f, p)
        fill(if (on) ((0x77 shl 24) or (color and 0xFFFFFF)) else 0xFF18181B.toInt())
        c.drawCircle(k.a, k.b, k.d * (if (on) 0.94f else 1f), p)
        line(if (on) color else 0x44FFFFFF, 3f)
        c.drawCircle(k.a, k.b, k.d * (if (on) 0.94f else 1f), p)
        text(c, name, k.a, k.b, k.d * 1.05f, if (on) 0xFFFFFFFF.toInt() else color)
    }

    private fun drawSmall(c: Canvas, k: Ctl, on: Boolean, icon: () -> Unit) {
        fill(if (on) Ui.ACCENT else 0xFF18181B.toInt())
        c.drawCircle(k.a, k.b, k.d, p)
        line(if (on) 0xFFFFFFFF.toInt() else 0x44FFFFFF, 2.5f)
        c.drawCircle(k.a, k.b, k.d, p)
        line(if (on) 0xFF04140B.toInt() else 0xAAFFFFFF.toInt(), 2.5f)
        icon()
    }

    private fun drawViewIcon(c: Canvas, k: Ctl) {
        val s = k.d * 0.34f
        c.drawRect(k.a - s - 2f, k.b - s + 2f, k.a + s - 2f, k.b + s + 2f + 0f, p)
        c.drawRect(k.a - s + 3f, k.b - s - 3f, k.a + s + 3f, k.b + s - 3f, p)
    }

    private fun drawMenuIcon(c: Canvas, k: Ctl) {
        val s = k.d * 0.46f
        for (i in -1..1) c.drawLine(k.a - s, k.b + i * 5f, k.a + s, k.b + i * 5f, p)
    }

    private fun drawShareIcon(c: Canvas, k: Ctl) {
        c.drawLine(k.a, k.b + 4f, k.a, k.b - 5f, p)
        c.drawLine(k.a - 4f, k.b - 1f, k.a, k.b - 5f, p)
        c.drawLine(k.a + 4f, k.b - 1f, k.a, k.b - 5f, p)
    }

    private fun drawGuide(c: Canvas, k: Ctl, on: Boolean) {
        fill(0x223DDC84)
        c.drawCircle(k.a, k.b, k.d + 8f, p)
        fill(if (on) Ui.ACCENT else 0xFF0F1110.toInt())
        c.drawCircle(k.a, k.b, k.d, p)
        line(if (on) 0xFFFFFFFF.toInt() else Ui.ACCENT, 3f)
        c.drawCircle(k.a, k.b, k.d, p)
        text(c, "X", k.a, k.b, k.d * 1.1f, if (on) 0xFF04140B.toInt() else Ui.ACCENT)
    }
}
