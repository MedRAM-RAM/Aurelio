package com.aurel.home

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/*
 * The app's measures: one band with round ends, bent to an arc or laid flat, with a dot in the accent where things are
 * now. Nothing here can be read aloud: the view around them says it in words.
 */

/** How often a measure that is alive draws itself again: enough for slow light, and no more. */
private const val BEAT_MS = 33L

/**
 * An arc that fills clockwise up to [set]: a whole ring, or with [open] a gauge that is open below. With [busy] a piece
 * of it goes round instead: nobody knows yet how long.
 */
@SuppressLint("ViewConstructor")
class ArcRing(ctx: Context, private val p: Palette, private val band: Float = 9f, open: Boolean = false) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = band * d }
    private val box = RectF()
    private val from = if (open) 135f else -90f
    private val whole = if (open) 270f else 360f
    private val track = p.alpha(p.onSurface, 0.13f)
    private var shown = 0f
    private var target = -1f
    private var animator: ValueAnimator? = null
    /** A light runs along what is done: something is going on. */
    var alive = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var busy = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var lit = p.onSurface
        set(v) { if (field != v) { field = v; invalidate() } }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** [fraction] 0–1. The first time the arc sweeps up to it. */
    fun set(fraction: Float) {
        val v = fraction.coerceIn(0f, 1f)
        if (target >= 0 && abs(v - target) < 0.002f) return
        val first = target < 0
        target = v
        animator?.cancel()
        val was = shown
        if (!Motion.enabled()) { shown = v; invalidate() }
        else animator = Motion.run(if (first) 700 else 450, calm = false) { shown = was + (v - was) * it; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f; val y = height / 2f
        val r = minOf(x, y) - band * d / 2 - d
        box.set(x - r, y - r, x + r, y + r)
        pen.color = track
        val done = if (busy || shown <= 0.002f) 0f else whole * shown
        // The rest of the track keeps a little way off what is done; round ends reach half a band past their angle.
        val gap = if (done == 0f) 0f else ((band + 3) * d / r * 180 / PI).toFloat()
        val rest = whole - done - if (done == 0f) 0f else if (whole == 360f) 2 * gap else gap
        if (rest > 0.5f) canvas.drawArc(box, from + done + gap, rest, false, pen)
        val moving = Motion.enabled() && isShown && (busy || alive)
        val now = SystemClock.uptimeMillis()
        if (busy) {
            val turn = (now % 1400) / 1400f * 360
            pen.color = lit
            canvas.drawArc(box, from + turn, 50f + 40f * sin(2 * PI * (now % 1400) / 1400.0).toFloat(), false, pen)
        } else if (shown > 0.002f) {
            pen.color = lit
            canvas.drawArc(box, from, done, false, pen)
            if (alive && moving) {
                val long = 24f; val at = (now % 1700) / 1700f * (done + long) - long
                val a = maxOf(0f, at); val b = minOf(done, at + long)
                if (b > a) {
                    pen.color = p.alpha(p.background, 0.34f); pen.strokeCap = Paint.Cap.BUTT
                    canvas.drawArc(box, from + a, b - a, false, pen)
                    pen.strokeCap = Paint.Cap.ROUND
                }
            }
        }
        if (moving) postInvalidateDelayed(BEAT_MS)
    }

    override fun onDetachedFromWindow() { animator?.cancel(); shown = target.coerceAtLeast(0f); super.onDetachedFromWindow() }
}

/** The same band laid flat, the rest of its track a little way off what is done. While [alive] a light runs along what is done; [fraction] null: a piece of it runs to and fro. */
@SuppressLint("ViewConstructor")
class FlowBar(ctx: Context, private val p: Palette, private val thick: Float = 6f) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = p.alpha(p.onSurface, 0.13f)
    private var shown = 0f
    private var target = -1f
    private var animator: ValueAnimator? = null
    var alive = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var lit = p.onSurface
        set(v) { if (field != v) { field = v; invalidate() } }
    var fraction: Float? = 0f
        set(v) {
            field = v
            val to = v?.coerceIn(0f, 1f) ?: return invalidate()
            if (abs(to - target) < 0.001f) return
            val was = shown; val first = target < 0
            target = to
            animator?.cancel()
            if (first && !isAttachedToWindow || !Motion.enabled()) { shown = to; invalidate() }
            else animator = Motion.run(450, calm = false) { shown = was + (to - was) * it; invalidate() }
        }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ((thick + 4) * d).toInt())

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val y = height / 2f; val half = thick * d / 2
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        fun band(a: Float, b: Float, color: Int) {
            pen.color = color
            canvas.drawRoundRect(if (rtl) w - b else a, y - half, if (rtl) w - a else b, y + half, half, half, pen)
        }
        val end = if (fraction == null || shown <= 0f) 0f else maxOf(2 * half, w * shown)
        val rest = if (end == 0f) 0f else end + 3 * d
        if (w - rest >= 2 * half) band(rest, w, track)
        val moving = Motion.enabled() && isShown && (alive || fraction == null)
        val now = SystemClock.uptimeMillis()
        if (fraction == null) {
            val at = 0.5f - 0.5f * cos(2 * PI * (now % 2000) / 2000.0).toFloat()
            band(at * w * 0.7f, at * w * 0.7f + w * 0.3f, lit)
        } else if (end > 0f) {
            band(0f, end, lit)
            if (alive && moving) {
                val long = 36 * d; val at = (now % 1700) / 1700f * (end + long) - long
                val a = maxOf(0f, at); val b = minOf(end, at + long)
                if (b - a > 2 * half) band(a, b, p.alpha(p.background, 0.34f))
            }
        }
        if (moving) postInvalidateDelayed(BEAT_MS)
    }

    override fun onDetachedFromWindow() { animator?.cancel(); if (target >= 0) shown = target; super.onDetachedFromWindow() }
}

/** The speed of the last while as one soft line over its own shade. */
@SuppressLint("ViewConstructor")
class SpeedLine(ctx: Context, private val p: Palette) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 2.5f * d; color = p.onSurface }
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.alpha(p.onSurface, 0.09f) }
    private val line = Path()
    private var values: List<Long> = emptyList()
    private var top = 1f
    private var slide = 1f
    private var animator: ValueAnimator? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** How many looks at the speed fit in it. */
    val room get() = maxOf(2, (width / (12 * d)).toInt())

    fun set(list: List<Long>, moved: Boolean) {
        val was = top; val to = maxOf(1f, (list.maxOrNull() ?: 0L).toFloat())
        values = list
        animator?.cancel()
        if (!moved) { top = to; slide = 1f; invalidate(); return }
        animator = Motion.run(700, calm = false) { slide = it; top = was + (to - was) * it; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val n = room; val edge = 5 * d; val step = (width - 2 * edge) / (n - 1)
        val low = height - pen.strokeWidth; val most = low - edge
        fun y(i: Int) = low - most * ((values.getOrNull(values.lastIndex - i) ?: 0L) / top).coerceIn(0f, 1f)
        // Its newest point comes in from beside the edge.
        fun x(i: Int) = width - edge - (i + slide - 1) * step
        canvas.save()
        if (layoutDirection == LAYOUT_DIRECTION_RTL) canvas.scale(-1f, 1f, width / 2f, 0f)
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        line.rewind()
        line.moveTo(x(0), y(0))
        for (i in 1..n + 1) { val mid = (x(i - 1) + x(i)) / 2; line.cubicTo(mid, y(i - 1), mid, y(i), x(i), y(i)) }
        canvas.drawPath(line, pen)
        line.lineTo(x(n + 1), height.toFloat()); line.lineTo(x(0), height.toFloat()); line.close()
        canvas.drawPath(line, shade)
        canvas.restore()
    }

    override fun onDetachedFromWindow() { animator?.cancel(); slide = 1f; super.onDetachedFromWindow() }
}
