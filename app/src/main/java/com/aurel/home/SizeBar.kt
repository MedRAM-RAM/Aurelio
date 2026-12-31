package com.aurel.home

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The smallest, the preferred and the largest size on one track ([PickCore.Size]). The two rings are the limits, at the
 * ends of the track there is none; the disc between them is the preferred size, hollow while there is no preference.
 * The nearest one follows the finger and pushes the others along. [moving] is told while it moves, [set] once it is let go.
 */
@SuppressLint("ViewConstructor")
class SizeBar(private val design: MobileUi, private val stops: List<Int>, value: PickCore.Size, private val names: List<String>, private val say: (Int, PickCore.Size) -> String,
              private val moving: (PickCore.Size) -> Unit, private val set: (PickCore.Size) -> Unit) : FrameLayout(design.activity) {
    /** Places on the track: 0 is "no smallest", [top] is "no largest"; the preferred one is null without a preference. */
    private val top = stops.size + 1
    private var low = 0
    private var high = top
    private var like: Int? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val edge = design.dpf(20f)

    /** For a screen reader each of the three is a slider of its own. */
    private val knobs = List(3) { which -> View(context).apply {
        isFocusable = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.SeekBar"
                info.contentDescription = names[which] + (if (Build.VERSION.SDK_INT < 30) ", " + say(which, size()) else "")
                if (Build.VERSION.SDK_INT >= 30) info.stateDescription = say(which, size())
                if (at(which) < top) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                if (at(which) > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
            }
            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                val step = when (action) { AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1; AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1; else -> return super.performAccessibilityAction(host, action, args) }
                if (!put(which, at(which) + step)) return false
                set(size()); return true
            }
        }
        this@SizeBar.addView(this, LayoutParams(design.dp(48), design.dp(48)))
    } }

    init {
        setWillNotDraw(false); minimumHeight = design.dp(56)
        low = if (value.min <= 0) 0 else 1 + nearest(value.min)
        high = if (value.max <= 0) top else maxOf(low + 1, 1 + nearest(value.max))
        like = if (value.like <= 0) null else (1 + nearest(value.like)).coerceIn(maxOf(1, low), minOf(top - 1, high))
    }

    private fun nearest(mb: Int) = stops.indices.minBy { abs(stops[it] - mb) }
    private fun mb(place: Int) = stops.getOrElse(place - 1) { 0 }
    fun size() = PickCore.Size(mb(low), like?.let(::mb) ?: 0, mb(high))

    /** Where the [which] knob is; the preferred one waits in the middle until it is moved. */
    private fun at(which: Int): Int = when (which) { 0 -> low; 2 -> high; else -> like ?: ((low + high) / 2) }

    private fun put(which: Int, place: Int): Boolean {
        val before = Triple(low, like, high)
        when (which) {
            0 -> { low = place.coerceIn(0, top - 1); high = maxOf(high, low + 1); like = like?.let { maxOf(it, low) } }
            2 -> { high = place.coerceIn(1, top); low = minOf(low, high - 1); like = like?.let { minOf(it, high) } }
            else -> { like = place.coerceIn(1, top - 1); low = minOf(low, like!!); high = maxOf(high, like!!) }
        }
        if (before == Triple(low, like, high)) return false
        requestLayout(); invalidate(); moving(size())
        return true
    }

    private fun x(place: Int): Float = (edge + (width - 2 * edge) * place / top).let { if (design.rtl) width - it else it }
    private fun place(x: Float): Int = (((if (design.rtl) width - x else x) - edge) * top / (width - 2 * edge)).roundToInt().coerceIn(0, top)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(minimumHeight, MeasureSpec.EXACTLY))

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = knobs.forEachIndexed { i, k ->
        val c = x(at(i)).roundToInt(); val y = (height - k.measuredHeight) / 2
        k.layout(c - k.measuredWidth / 2, y, c + k.measuredWidth / 2, y + k.measuredHeight)
    }

    override fun onDraw(canvas: Canvas) {
        val p = design.p; val y = height / 2f
        fun line(a: Float, b: Float, color: Int) { paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeWidth = design.dpf(4f); paint.color = color; canvas.drawLine(a, y, b, y, paint) }
        fun disc(x: Float, radius: Float, color: Int) { paint.style = Paint.Style.FILL; paint.color = color; canvas.drawCircle(x, y, design.dpf(radius), paint) }
        line(x(0), x(top), p.surfaceHighest)
        line(x(low), x(high), p.onSurfaceVariant)
        for (i in listOf(low, high)) { disc(x(i), 10f, p.onSurface); disc(x(i), 7.5f, design.containerColor) }
        val m = x(at(1))
        if (like == null) { disc(m, 8f, p.onSurfaceVariant); disc(m, 6.5f, design.containerColor) } else { disc(m, 16f, design.containerColor); disc(m, 13f, p.primary) }
    }

    private var down = 0f
    private var held: Int? = null

    @SuppressLint("ClickableViewAccessibility") // the knobs have their own actions for a screen reader
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { down = e.x; held = null }
            MotionEvent.ACTION_MOVE -> {
                if (held == null && abs(e.x - down) > slop) { held = grab(down, e.x); parent.requestDisallowInterceptTouchEvent(true) }
                held?.let { if (put(it, place(e.x))) design.haptic(this, Haptic.Tick) }
            }
            MotionEvent.ACTION_UP -> { (held ?: grab(e.x, e.x).also { put(it, place(e.x)) }); held = null; set(size()) }
            MotionEvent.ACTION_CANCEL -> if (held != null) { held = null; set(size()) }
        }
        return true
    }

    /** The knob nearest to where the finger came down; of two in the same place the one that can go where it moves. */
    private fun grab(from: Float, to: Float): Int {
        val d = (0..2).map { abs(x(at(it)) - from) }
        val near = (0..2).filter { d[it] <= d.min() + design.dpf(6f) }
        if (near.size == 1) return near[0]
        val up = if (to == from) x(at(near[0])) < from != design.rtl else (to > from) != design.rtl
        return if (up) near.last() else near.first()
    }
}
