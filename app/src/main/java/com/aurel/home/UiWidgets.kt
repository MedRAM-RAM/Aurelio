package com.aurel.home

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.sin

/** A switch of 52×30 dp: solid when on. Purely visual; the row that holds it is what is pressed and read aloud. */
@SuppressLint("ViewConstructor")
class Toggle(ctx: Context, private val p: Palette) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private var at = 0f
    private var animator: ValueAnimator? = null
    var checked = false
        private set

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun setChecked(on: Boolean, animate: Boolean) {
        if (on == checked && animator == null) return
        checked = on
        animator?.cancel(); animator = null
        val was = at; val to = if (on) 1f else 0f
        if (!animate || !isAttachedToWindow) { at = to; invalidate() }
        else animator = Motion.run(Motion.MEDIUM, end = { animator = null }) { at = was + (to - was) * it; invalidate() }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((52 * d).toInt(), (30 * d).toInt())

    override fun onDraw(canvas: Canvas) {
        val part = if (isEnabled) 1f else 0.38f
        val w = width.toFloat(); val h = height.toFloat()
        fun fade(c: Int) = p.alpha(c, (c ushr 24) / 255f * part)
        pen.color = fade(Palette.mix(p.alpha(p.onSurface, 0.2f), p.primary, at))
        canvas.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, pen)
        val along = (15 + 22 * at) * d
        pen.color = fade(Palette.mix(p.onSurface, p.onPrimary, at))
        canvas.drawCircle(if (layoutDirection == LAYOUT_DIRECTION_RTL) w - along else along, h / 2, (9 + 2 * at) * d, pen)
    }
}

/** Lays children out left to right, wrapping to new lines: button and chip rows that survive large fonts. */
@SuppressLint("ViewConstructor")
class FlowLayout(ctx: Context, private val hGap: Int, private val vGap: Int) : ViewGroup(ctx) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val maxW = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
        var x = 0; var y = 0; var lineH = 0; var widest = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            measureChild(c, MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += lineH + vGap; lineH = 0 }
            x += c.measuredWidth + hGap
            widest = maxOf(widest, x - hGap)
            lineH = maxOf(lineH, c.measuredHeight)
        }
        val w = if (MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthSpec) else widest + paddingLeft + paddingRight
        setMeasuredDimension(w, y + lineH + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        var x = 0; var y = paddingTop; var lineH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += lineH + vGap; lineH = 0 }
            val left = if (rtl) r - l - paddingRight - x - c.measuredWidth else paddingLeft + x
            c.layout(left, y, left + c.measuredWidth, y + c.measuredHeight)
            x += c.measuredWidth + hGap
            lineH = maxOf(lineH, c.measuredHeight)
        }
    }
}

/** The track of a choice between a few words: one plate slides to what is chosen. */
@SuppressLint("ViewConstructor")
class SegmentedBar(ctx: Context, private val plate: Int, track: Int) : LinearLayout(ctx) {
    private val d = resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val trackColor = track
    private var left = Float.NaN
    private var right = 0f
    private var chosen = -1
    private var animator: ValueAnimator? = null

    init { orientation = HORIZONTAL; setWillNotDraw(false); val pad = (4 * d).toInt(); setPadding(pad, pad, pad, pad) }

    fun choose(index: Int) { val slide = chosen >= 0 && index >= 0; chosen = index; if (width > 0) settle(slide) }

    private fun settle(slide: Boolean) {
        val c = getChildAt(chosen) ?: run { left = Float.NaN; invalidate(); return }
        val toL = c.left.toFloat(); val toR = c.right.toFloat()
        animator?.cancel()
        if (!slide || left.isNaN()) { left = toL; right = toR; invalidate(); return }
        val l = left; val r = right
        animator = Motion.run(Motion.MEDIUM) { left = l + (toL - l) * it; right = r + (toR - r) * it; invalidate() }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); if (changed || left.isNaN()) settle(false) }

    override fun onDraw(canvas: Canvas) {
        pen.color = trackColor
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(box, 12 * d, 12 * d, pen)
        if (left.isNaN()) return
        pen.color = plate
        box.set(left, paddingTop.toFloat(), right, (height - paddingBottom).toFloat())
        canvas.drawRoundRect(box, 9 * d, 9 * d, pen)
    }
}

/** A page's scrolling part: what leaves it at the top and the bottom fades away instead of being cut. */
class FadeScroll(ctx: Context) : ScrollView(ctx) {
    private val listeners = mutableListOf<(Int) -> Unit>()
    private val bottomFade = (28 * resources.displayMetrics.density).toInt()

    /** How tall the fading at the top is: with nothing above the page it reaches behind the status bar. */
    var topFade = bottomFade
        set(v) { field = maxOf(v, bottomFade); setFadingEdgeLength(field) }

    init { isFillViewport = true; isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(bottomFade) }

    fun onScroll(f: (Int) -> Unit) { listeners += f }
    fun offScroll(f: (Int) -> Unit) { listeners -= f }

    // The page ends behind the main bar: what passes there is gone before it, also below the fading.
    override fun dispatchDraw(canvas: Canvas) {
        if (paddingBottom <= bottomFade) return super.dispatchDraw(canvas)
        canvas.save(); canvas.clipRect(scrollX, scrollY, scrollX + width, scrollY + height - paddingBottom)
        super.dispatchDraw(canvas)
        canvas.restore()
    }

    override fun getBottomFadingEdgeStrength() = super.getBottomFadingEdgeStrength() * bottomFade / topFade

    override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); listeners.toList().forEach { it(t) } }

    /** How far below the visible part [v] begins, in pixels; negative once it is on the screen. */
    fun below(v: View): Int {
        var y = 0; var c: View = v
        while (c !== this) { y += c.top; c = c.parent as? View ?: return Int.MAX_VALUE }
        return y - scrollY - height
    }
}

/** Cards side by side, one at a time: it always comes to rest on one. */
@SuppressLint("ViewConstructor")
class SnapRow(ctx: Context, private val gap: Int, private val moved: (Int) -> Unit) : android.widget.HorizontalScrollView(ctx) {
    val line = LinearLayout(ctx).also { addView(it) }
    private var flung = false
    private var at = 0

    init { isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = false }

    fun add(card: View, w: Int, h: Int) { line.addView(card, LinearLayout.LayoutParams(w, h).apply { if (line.childCount > 0) marginStart = gap }) }

    private fun middle(i: Int) = line.left + line.getChildAt(i).let { it.left + it.width / 2 }
    private fun nearest() = (0 until line.childCount).minByOrNull { abs(middle(it) - scrollX - width / 2) } ?: 0

    private fun settle(velocity: Int) {
        if (line.childCount == 0) return
        val near = nearest(); val mid = scrollX + width / 2
        val to = if (abs(velocity) < 400 * resources.displayMetrics.density) near
            else (0 until line.childCount).filter { if (velocity > 0) middle(it) > mid else middle(it) < mid }.minByOrNull { abs(middle(it) - mid) } ?: near
        smoothScrollTo(middle(to) - width / 2, 0)
    }

    override fun fling(velocityX: Int) { flung = true; settle(velocityX) }

    @SuppressLint("ClickableViewAccessibility") // Scrolling only; the cards take the clicks.
    override fun onTouchEvent(e: MotionEvent): Boolean {
        flung = false
        val r = super.onTouchEvent(e)
        if (!flung && (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL)) settle(0)
        return r
    }

    override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) {
        super.onScrollChanged(l, t, ol, ot)
        // The pictures move a little slower than their cards.
        for (i in 0 until line.childCount) (line.getChildAt(i) as? ViewGroup)?.getChildAt(0)?.translationX = (scrollX + width / 2f - middle(i)) * 0.12f
        nearest().let { if (it != at) { at = it; moved(it) } }
    }
}

/** Which one of a few is shown: a tick for each, the present one tall and in the accent. */
@SuppressLint("ViewConstructor")
class PageTicks(ctx: Context, private val p: Palette, private val count: Int) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = 2 * d }
    private var place = 0f
    private var animator: ValueAnimator? = null
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun go(i: Int) { val was = place; animator?.cancel(); animator = Motion.run(Motion.MEDIUM) { place = was + (i - was) * it; invalidate() } }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((count * 8 * d).toInt(), (14 * d).toInt())
    override fun onDraw(canvas: Canvas) {
        for (i in 0 until count) {
            val near = (1 - abs(i - place)).coerceIn(0f, 1f)
            pen.color = Palette.mix(p.alpha(p.onSurface, 0.24f), p.tertiary, near)
            val x = (i + 0.5f) * 8 * d; val at = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - x else x
            val half = (3 + 3 * near) * d
            canvas.drawLine(at, height / 2f - half, at, height / 2f + half, pen)
        }
    }
}

/** A row that is pushed aside to take it away: past a good third of its width, or with a quick flick. */
@SuppressLint("ViewConstructor")
class SwipeRow(ctx: Context, private val p: Palette, val content: View, private val removeWord: String, private val enabled: () -> Boolean, private val removed: () -> Unit) : FrameLayout(ctx) {
    private val d = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val bin = IconView(ctx, Icon.Trash, p.error)
    private var x0 = 0f; private var y0 = 0f
    private var dragging = false
    private var ready = false
    private var speed: VelocityTracker? = null
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.alpha(p.error, 0.14f) }

    init {
        setWillNotDraw(false)
        val s = (24 * d).toInt()
        addView(bin, LayoutParams(s, s, Gravity.CENTER_VERTICAL or Gravity.LEFT).apply { leftMargin = s; rightMargin = s })
        bin.visibility = INVISIBLE
        addView(content, LayoutParams(-1, -2))
        content.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
                (host.getTag(R.id.checked_state) as? Boolean)?.let { info.isCheckable = true; info.isChecked = it }
                if (enabled()) info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.swipe_remove, removeWord))
            }
            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (action != R.id.swipe_remove) return super.performAccessibilityAction(host, action, args)
                removed(); return true
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val by = content.translationX
        if (by == 0f) return
        // The card itself lets the ground through: colour only the part it left behind.
        canvas.save()
        if (by > 0) canvas.clipRect(0f, 0f, by, height.toFloat()) else canvas.clipRect(width + by, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), Shape.LG * d, Shape.LG * d, pen)
        canvas.restore()
    }

    private fun push(by: Float) {
        content.translationX = by
        content.alpha = 1f - 0.5f * (abs(by) / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        val past = abs(by) > width * 0.38f
        if (past != ready) { ready = past; if (dragging) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
        bin.visibility = if (abs(by) > 40 * d) VISIBLE else INVISIBLE
        (bin.layoutParams as LayoutParams).let { lp ->
            val side = Gravity.CENTER_VERTICAL or if (by > 0) Gravity.LEFT else Gravity.RIGHT
            if (lp.gravity != side) { lp.gravity = side; bin.layoutParams = lp }
        }
        val s = if (past) 1.25f else 0.8f + 0.2f * (abs(by) / (width * 0.38f)).coerceIn(0f, 1f)
        bin.scaleX = s; bin.scaleY = s
        invalidate()
    }

    fun reset() { content.animate().cancel(); dragging = false; ready = false; push(0f) }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; dragging = false; speed?.recycle(); speed = VelocityTracker.obtain(); follow(e) }
            MotionEvent.ACTION_MOVE -> {
                follow(e)
                val dx = abs(e.rawX - x0)
                if (!dragging && enabled() && dx > slop && dx > 1.6f * abs(e.rawY - y0)) { dragging = true; x0 = e.rawX; parent.requestDisallowInterceptTouchEvent(true) }
            }
        }
        return dragging
    }

    /** On the screen's own coordinates: the row moves away under the finger. */
    private fun follow(e: MotionEvent) { val c = MotionEvent.obtain(e); c.setLocation(e.rawX, e.rawY); speed?.addMovement(c); c.recycle() }

    @SuppressLint("ClickableViewAccessibility") // The row has a "remove" action for that.
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!dragging) return false
        follow(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> push(e.rawX - x0)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val by = content.translationX
                speed?.computeCurrentVelocity(1000)
                val v = speed?.xVelocity ?: 0f
                val go = e.actionMasked == MotionEvent.ACTION_UP && (abs(by) > width * 0.38f || abs(v) > 900 * d && v * by > 0)
                dragging = false; ready = false
                val to = if (!go) 0f else if (by > 0) width.toFloat() else -width.toFloat()
                Motion.run(if (go) 220 else Motion.MEDIUM, end = { if (go) removed() }) { push(by + (to - by) * it) }
            }
        }
        return true
    }
}

/** Stands where something is on its way. */
@SuppressLint("ViewConstructor")
class Skeleton(ctx: Context, private val p: Palette, private val radius: Int = Shape.MD) : View(ctx) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(canvas: Canvas) {
        val moving = Motion.enabled() && isShown
        // From left to right through all of them together: each one knows the time.
        val part = if (moving) 0.5f + 0.5f * sin(SystemClock.uptimeMillis() % 1600 / 1600.0 * 2 * Math.PI - left / resources.displayMetrics.density / 90.0).toFloat() else 0.5f
        pen.color = p.alpha(p.onSurface, 0.06f + 0.07f * part)
        val r = radius * resources.displayMetrics.density
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, pen)
        if (moving) postInvalidateDelayed(40)
    }
}
