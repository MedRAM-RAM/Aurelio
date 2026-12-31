package com.aurel.home

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/*
 * The app's one mark: ticks, as on the edge of a dial. They stand for what is done, one of them in the accent where
 * things are now. Nothing here can be read aloud: the view around them says it in words.
 */

private fun tickPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

/** A dial of ticks, lit clockwise up to [set]. With [busy] a light goes round instead: nobody knows yet how long. */
@SuppressLint("ViewConstructor")
class TickRing(ctx: Context, private val p: Palette, private val count: Int = 60, private val length: Float = 12f, private val thick: Float = 2.2f) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val pen = tickPaint()
    private var shown = 0f
    private var target = -1f
    private var animator: ValueAnimator? = null
    /** The lit ticks breathe: something is going on. */
    var alive = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var busy = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var lit = p.onSurface
        set(v) { if (field != v) { field = v; invalidate() } }
    var hand = p.tertiary
        set(v) { if (field != v) { field = v; invalidate() } }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** [fraction] 0–1. The first time the light sweeps up to it. */
    fun set(fraction: Float) {
        val v = fraction.coerceIn(0f, 1f)
        if (target >= 0 && abs(v - target) < 0.002f) return
        val first = target < 0
        target = v
        animator?.cancel()
        val was = shown
        if (!Motion.enabled()) { shown = v; invalidate() }
        else animator = Motion.run(if (first) 900 else 600) { shown = was + (v - was) * it; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f - thick * d
        val long = length * d
        val now = SystemClock.uptimeMillis()
        val head = shown * count
        val moving = Motion.enabled() && isShown && (busy || alive)
        for (i in 0 until count) {
            val a = 2 * PI * i / count - PI / 2
            val on = i < head - 0.001f || i == 0 && shown > 0.0005f
            val isHead = !busy && on && i + 1 >= head
            var len = long * if (i == 0) 1.25f else 1f
            var color = if (on) lit else p.alpha(p.onSurface, 0.16f)
            if (busy) {
                val at = (now % 1600) / 1600f * count
                val behind = (at - i + count) % count
                color = Palette.mix(p.alpha(p.onSurface, 0.16f), if (behind < 1) hand else lit, (1 - behind / (count * 0.45f)).coerceIn(0f, 1f))
            } else if (isHead) { color = hand; len = long * 1.45f }
            else if (on && alive && moving) len = long * (1f + 0.28f * sin(2 * PI * (now % 1800) / 1800.0 - i * 0.35).toFloat().coerceAtLeast(0f))
            pen.color = color; pen.strokeWidth = (if (isHead) thick * 1.35f else thick) * d
            val x = width / 2f; val y = height / 2f; val c = cos(a).toFloat(); val s = sin(a).toFloat()
            canvas.drawLine(x + c * r, y + s * r, x + c * (r - len), y + s * (r - len), pen)
        }
        if (moving) postInvalidateDelayed(28)
    }

    override fun onDetachedFromWindow() { animator?.cancel(); shown = target.coerceAtLeast(0f); super.onDetachedFromWindow() }
}

/** Progress as a row of ticks. While [alive] a wave runs through what is done; [fraction] null: it runs through all of it. */
@SuppressLint("ViewConstructor")
class TickLine(ctx: Context, private val p: Palette, private val tall: Int = 14) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val pen = tickPaint().apply { strokeWidth = 2 * d }
    private var shown = 0f
    private var target = -1f
    private var animator: ValueAnimator? = null
    var alive = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var lit = p.onSurface
        set(v) { if (field != v) { field = v; invalidate() } }
    var hand = p.tertiary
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
            else animator = Motion.run(600) { shown = was + (to - was) * it; invalidate() }
        }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (tall * d).toInt())

    override fun onDraw(canvas: Canvas) {
        val n = maxOf(2, (width / (6 * d)).toInt())
        val step = (width - pen.strokeWidth) / (n - 1)
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val all = fraction == null
        val head = if (all) n.toFloat() else shown * n
        val now = SystemClock.uptimeMillis()
        val moving = (alive || all) && Motion.enabled() && isShown
        val mid = height / 2f; val most = height / 2f - pen.strokeWidth / 2
        for (i in 0 until n) {
            val on = i < head - 0.001f
            val isHead = on && !all && i + 1 >= head && shown < 1f
            val wave = if (moving && on) 0.55f + 0.45f * sin(2 * PI * (now % 1400) / 1400.0 - i * 0.45).toFloat() else 0f
            val half = most * when { isHead -> 1f; on -> 0.52f + 0.4f * wave; else -> 0.4f }
            pen.color = when { isHead -> hand; on -> if (all) p.alpha(lit, 0.25f + 0.75f * wave) else lit; else -> p.alpha(p.onSurface, 0.16f) }
            val x = pen.strokeWidth / 2 + i * step
            val at = if (rtl) width - x else x
            canvas.drawLine(at, mid - half, at, mid + half, pen)
        }
        if (moving) postInvalidateDelayed(28)
    }

    override fun onDetachedFromWindow() { animator?.cancel(); if (target >= 0) shown = target; super.onDetachedFromWindow() }
}

/** The speed of the last while, a tick for each look at it; the newest stands in the accent at the end of the line. */
@SuppressLint("ViewConstructor")
class SpeedTicks(ctx: Context, private val p: Palette) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val pen = tickPaint().apply { strokeWidth = 2.4f * d }
    private var values: List<Long> = emptyList()
    private var top = 1f
    private var slide = 1f
    private var animator: ValueAnimator? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    val room get() = maxOf(2, (width / (7 * d)).toInt())

    fun set(list: List<Long>, moved: Boolean) {
        val was = top; val to = maxOf(1f, (list.maxOrNull() ?: 0L).toFloat())
        values = list
        animator?.cancel()
        if (!moved) { top = to; slide = 1f; invalidate(); return }
        animator = Motion.run(900) { slide = it; top = was + (to - was) * it; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val n = room; val step = (width - pen.strokeWidth) / (n - 1)
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val low = height - pen.strokeWidth / 2; val most = height - pen.strokeWidth
        for (i in 0..n) {
            val v = values.getOrNull(values.lastIndex - i) ?: 0L
            val x = width - pen.strokeWidth / 2 - (i + slide - 1) * step
            if (x < 0) continue
            val h = maxOf(1.5f * d, most * (v / top).coerceIn(0f, 1f) * if (i == 0) slide else 1f)
            pen.color = when { i == 0 && v > 0 -> p.tertiary; v > 0 -> p.alpha(p.onSurface, 0.92f - 0.6f * i / n); else -> p.alpha(p.onSurface, 0.16f) }
            val at = if (rtl) width - x else x
            canvas.drawLine(at, low, at, low - h, pen)
        }
    }

    override fun onDetachedFromWindow() { animator?.cancel(); slide = 1f; super.onDetachedFromWindow() }
}
