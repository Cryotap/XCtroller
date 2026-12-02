package com.xctroller.app

import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView

object Ui {
    val BG = 0xFF0A0C0B.toInt()
    val CARD = 0xFF141815.toInt()
    val CARD2 = 0xFF1C221E.toInt()
    val TEXT = 0xFFF2F5FF.toInt()
    val SUB = 0xFF8F9A93.toInt()
    val ACCENT = 0xFF3DDC84.toInt()
    val ACCENT2 = 0xFF0E9F4F.toInt()
    val GOOD = 0xFF37D6A0.toInt()
    val WARN = 0xFFFFB04D.toInt()
    val BAD = 0xFFFF5C7A.toInt()
    val HAIR = 0x1FFFFFFF
    val OFF_TRACK = 0xFF2A3350.toInt()

    fun blend(a: Int, b: Int, t: Float): Int = ArgbEvaluator().evaluate(t, a, b) as Int
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

fun roundRect(ctx: Context, color: Int, radiusDp: Int, stroke: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = ctx.dpf(radiusDp.toFloat())
        if (stroke != 0) setStroke(ctx.dp(1), stroke)
    }

fun gradientRect(ctx: Context, c1: Int, c2: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply {
        cornerRadius = ctx.dpf(radiusDp.toFloat())
    }

fun label(ctx: Context, s: String, sp: Float, color: Int = Ui.TEXT, medium: Boolean = false): TextView =
    TextView(ctx).apply {
        text = s
        textSize = sp
        setTextColor(color)
        if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

fun iconView(ctx: Context, res: Int, tint: Int): ImageView =
    ImageView(ctx).apply {
        setImageResource(res)
        setColorFilter(tint)
    }

fun pill(ctx: Context, text: String, filled: Boolean, onClick: () -> Unit): TextView =
    TextView(ctx).apply {
        this.text = text
        gravity = Gravity.CENTER
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (filled) 0xFF04140B.toInt() else Ui.ACCENT)
        setPadding(ctx.dp(20), ctx.dp(13), ctx.dp(20), ctx.dp(13))
        background = if (filled) gradientRect(ctx, Ui.ACCENT, Ui.ACCENT2, 16) else roundRect(ctx, 0x223DDC84, 16)
        isClickable = true
        setOnClickListener { onClick() }
        pressFx()
    }

fun field(ctx: Context, hintText: String, password: Boolean): EditText =
    EditText(ctx).apply {
        hint = hintText
        setHintTextColor(Ui.SUB)
        setTextColor(Ui.TEXT)
        textSize = 17f
        background = roundRect(ctx, Ui.CARD2, 14, Ui.HAIR)
        setPadding(ctx.dp(16), ctx.dp(14), ctx.dp(16), ctx.dp(14))
        setSingleLine(true)
        inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT
    }

fun View.pressFx() {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        false
    }
}

fun View.enter(index: Int) {
    alpha = 0f
    translationY = context.dpf(28f)
    animate().alpha(1f).translationY(0f).setStartDelay(60L * index).setDuration(420)
        .setInterpolator(DecelerateInterpolator(1.6f)).start()
}

fun View.shake() {
    val d = context.dpf(1f)
    ObjectAnimator.ofFloat(this, "translationX", 0f, -22f * d, 22f * d, -14f * d, 14f * d, -6f * d, 6f * d, 0f)
        .setDuration(380).start()
}

fun View.hideKeyboard() {
    try {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    } catch (e: Exception) { }
}

/** Reports the system bar / keyboard space left around the content, so the UI can pad itself. */
fun View.watchInsets(cb: (Int, Int, Int, Int) -> Unit) {
    setOnApplyWindowInsetsListener { _, ins ->
        if (Build.VERSION.SDK_INT >= 30) {
            val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            cb(b.left, b.top, b.right, b.bottom)
        } else {
            @Suppress("DEPRECATION")
            cb(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
        }
        ins
    }
    requestApplyInsets()
}

/** A card background that cross-fades between an "off" and "on" gradient. */
class FadeGradient(ctx: Context, private val off1: Int, private val off2: Int, private val on1: Int, private val on2: Int, radiusDp: Int) {
    val drawable: GradientDrawable = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(off1, off2)).apply {
        cornerRadius = ctx.dpf(radiusDp.toFloat())
        setStroke(ctx.dp(1), Ui.HAIR)
    }
    private var t = 0f
    private var anim: ValueAnimator? = null

    private fun apply() {
        drawable.setColors(intArrayOf(Ui.blend(off1, on1, t), Ui.blend(off2, on2, t)))
    }

    fun set(on: Boolean, animate: Boolean) {
        val target = if (on) 1f else 0f
        anim?.cancel()
        if (!animate) {
            t = target
            apply()
            return
        }
        anim = ValueAnimator.ofFloat(t, target).apply {
            duration = 380
            addUpdateListener {
                t = it.animatedValue as Float
                apply()
            }
            start()
        }
    }
}

class ToggleView(ctx: Context) : View(ctx) {
    var onToggle: ((Boolean) -> Unit)? = null
    var checked = false
        private set
    private var t = 0f
    private var anim: ValueAnimator? = null
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    init {
        isClickable = true
        setOnClickListener { onToggle?.invoke(!checked) }
    }

    /** Changes the look only; the caller decides whether a tap is allowed to change the state. */
    fun set(v: Boolean, animate: Boolean = true) {
        checked = v
        val target = if (v) 1f else 0f
        anim?.cancel()
        if (!animate) {
            t = target
            invalidate()
            return
        }
        anim = ValueAnimator.ofFloat(t, target).apply {
            duration = 240
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                t = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(context.dp(54), context.dp(32))
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        track.color = Ui.blend(Ui.OFF_TRACK, Ui.GOOD, t)
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, track)
        val r = h / 2 - context.dpf(3.5f)
        val cx = h / 2 + (w - h) * t
        c.drawCircle(cx, h / 2, r, knob)
    }
}

class RingView(ctx: Context) : View(ctx) {
    var big = "--"
    var small = ""
    private var shown = 0f
    private var colorA = Ui.ACCENT
    private var colorB = Ui.ACCENT2
    private var anim: ValueAnimator? = null
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x1FFFFFFF
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TEXT
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.SUB
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    fun setProgress(p: Float, a: Int, b: Int, animate: Boolean) {
        colorA = a
        colorB = b
        val target = p.coerceIn(0f, 1f)
        anim?.cancel()
        if (!animate) {
            shown = target
            invalidate()
            return
        }
        anim = ValueAnimator.ofFloat(shown, target).apply {
            duration = 700
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val sw = context.dpf(12f)
        trackPaint.strokeWidth = sw
        arcPaint.strokeWidth = sw
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - sw
        rect.set(cx - r, cy - r, cx + r, cy + r)
        c.drawArc(rect, 0f, 360f, false, trackPaint)
        if (shown > 0.003f) {
            arcPaint.shader = SweepGradient(cx, cy, intArrayOf(colorA, colorB, colorA), floatArrayOf(0f, 0.75f, 1f))
            c.save()
            c.rotate(-90f, cx, cy)
            c.drawArc(rect, 0f, 360f * shown, false, arcPaint)
            c.restore()
        }
        bigPaint.textSize = context.dpf(30f)
        smallPaint.textSize = context.dpf(12f)
        c.drawText(big, cx, cy + context.dpf(6f), bigPaint)
        c.drawText(small, cx, cy + context.dpf(28f), smallPaint)
    }
}
