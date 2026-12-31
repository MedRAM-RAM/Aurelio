package com.aurel.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.TextPaint
import android.util.Property
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import kotlin.math.PI
import kotlin.math.sin

/** How everything moves: off quickly, and to rest slowly. */
object Motion {
    val settle = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    val away = PathInterpolator(0.4f, 0f, 1f, 0.6f)
    const val SHORT = 120L
    const val MEDIUM = 220L
    const val LONG = 300L
    const val APPEAR = 340L

    /** The app's own switch ([Config.motion]), set when a screen is made. */
    @Volatile var allowed = true

    /** False when movement is switched off, here or in Android (developer options or accessibility). */
    fun enabled() = allowed && ValueAnimator.areAnimatorsEnabled()

    /** Runs [step] from 0 to 1, or at once to 1 when nothing may move. While it runs the lights rest, unless it is not [calm]. */
    fun run(ms: Long, delay: Long = 0, calm: Boolean = true, end: () -> Unit = {}, step: (Float) -> Unit): ValueAnimator? {
        if (!enabled()) { step(1f); end(); return null }
        if (calm) Drift.rest(delay + ms)
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms; startDelay = delay; interpolator = settle
            addUpdateListener { step(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var stopped = false
                override fun onAnimationCancel(a: Animator) { stopped = true }
                override fun onAnimationEnd(a: Animator) { if (!stopped) end() }
            })
            start()
        }
    }

    /** How far a view gives under the finger: by the same few dp whatever its size. */
    private val DIP = object : Property<View, Float>(Float::class.java, "dip") {
        override fun get(v: View): Float = (v.getTag(R.id.dip) as? Float) ?: 0f
        override fun set(v: View, value: Float) {
            v.setTag(R.id.dip, value)
            val part = minOf(0.06f, 6f * v.resources.displayMetrics.density / v.width.coerceAtLeast(1))
            v.scaleX = 1f - part * value; v.scaleY = v.scaleX
        }
    }

    fun give(view: View) {
        view.stateListAnimator = StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed), ObjectAnimator.ofFloat(view, DIP, 1f).setDuration(90))
            addState(intArrayOf(), ObjectAnimator.ofFloat(view, DIP, 0f).setDuration(260).apply { interpolator = settle })
        }
    }
}

/** The one clock of all lights, so a page that opens over another goes on from the same picture. */
internal object Drift {
    private const val CYCLE_MS = 150_000f
    private const val START = 0.1f
    private var turn = START
    private var last = 0L

    /** How far the changing colours have gone round the wheel. */
    val degrees get() = 3 * 360 * (turn - START)

    private var restUntil = 0L
    /** While something else moves under the finger or by itself, the lights stand still: every frame belongs to that. */
    val resting get() = SystemClock.uptimeMillis() < restUntil
    fun rest(ms: Long) { restUntil = maxOf(restUntil, SystemClock.uptimeMillis() + ms) }

    fun wave(speed: Int, phase: Float) = sin(2 * PI.toFloat() * (speed * turn + phase))

    fun tick() {
        val now = SystemClock.uptimeMillis()
        // Several grounds may add to it, and after a pause it goes on where it stopped.
        turn = (turn + (now - last).coerceIn(0L, 64L) / CYCLE_MS) % 1f
        last = now
    }

    /** A spot that falls off like blurred light, without an edge: one small mask for the lights of every look. */
    val spot: Bitmap by lazy {
        val n = 128
        Bitmap.createBitmap(n, n, Bitmap.Config.ALPHA_8).also { b ->
            fun a(v: Float) = LookCore.alpha(Color.BLACK, v)
            val soft = RadialGradient(n / 2f, n / 2f, n / 2f, intArrayOf(a(1f), a(0.8f), a(0.33f), a(0.08f), a(0f)), floatArrayOf(0f, 0.3f, 0.6f, 0.82f, 1f), Shader.TileMode.CLAMP)
            Canvas(b).drawRect(0f, 0f, n.toFloat(), n.toFloat(), Paint().apply { shader = soft })
        }
    }
}

/**
 * The ground of a page, with the look's lights drifting on it. While it is [covered] they rest.
 *
 * The lights are soft enough to be painted very small: one picture of a few thousand pixels, drawn anew some times a
 * second and stretched over the page. So a page that scrolls costs one picture behind it and not four large lights.
 */
@SuppressLint("ViewConstructor")
class Ground(ctx: Context, private val p: Palette) : View(ctx) {
    private val pen = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private var small: Bitmap? = null
    private var brush: Canvas? = null
    /** Drawn again together with the ground: the edges of the page fade into it. */
    internal val edges = mutableListOf<GroundEdge>()
    var covered = false
        set(v) { field = v; if (!v) invalidate() }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; isFocusable = false }

    /** The colour of the ground without its lights. */
    val color get() = p.tint.let { if (it.turning) LookCore.turned(it.ground, Drift.degrees) else it.ground }
    /** The picture of the lights, and null for a look without them. */
    internal fun picture(): Bitmap? = small

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (p.tint.lights.isEmpty() || w == 0 || h == 0) return
        small = Bitmap.createBitmap(maxOf(2, w / SCALE), maxOf(2, h / SCALE), Bitmap.Config.ARGB_8888).also { brush = Canvas(it) }
        paint()
    }

    private fun paint() {
        val b = small ?: return; val c = brush ?: return; val t = p.tint
        val w = b.width.toFloat(); val h = b.height.toFloat()
        c.drawColor(color)
        t.lights.forEachIndexed { i, light ->
            val phase = i / t.lights.size.toFloat()
            val r = maxOf(w, h) * 0.52f * (1f + 0.2f * Drift.wave(9 - 2 * i, phase))
            val x = w / 2 + w * 0.46f * Drift.wave(5 + i, phase); val y = h / 2 + h * 0.4f * Drift.wave(7 - i, phase + 0.2f)
            pen.color = if (t.turning) LookCore.turned(light, Drift.degrees) else light
            box.set(x - r, y - r, x + r, y + r)
            c.drawBitmap(Drift.spot, null, box, pen)
        }
        pen.color = Color.BLACK
        edges.forEach { it.refresh() }
    }

    private val beat = Runnable {
        waiting = false
        if (covered || !isShown || !Motion.enabled()) return@Runnable
        if (!Drift.resting) { Drift.tick(); paint(); invalidate() } else next()
    }
    private var waiting = false
    private fun next() { if (!waiting && isAttachedToWindow) { waiting = true; postDelayed(beat, BEAT_MS) } }

    override fun onDraw(canvas: Canvas) {
        val b = small ?: return canvas.drawColor(color)
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(b, null, box, pen)
        if (!covered && Motion.enabled()) next()
    }

    override fun onDetachedFromWindow() { removeCallbacks(beat); waiting = false; super.onDetachedFromWindow() }

    private companion object {
        const val SCALE = 12
        /** They move slowly: more pictures a second look the same. */
        const val BEAT_MS = 60L
    }
}

/** An edge of the page where its content fades into [ground]: a strip of that ground over it, so nothing has to be drawn apart and put together. */
@SuppressLint("ViewConstructor")
class GroundEdge(ctx: Context, private val ground: Ground, private val top: Boolean) : View(ctx) {
    private val pen = Paint(Paint.FILTER_BITMAP_FLAG)
    private val mine = IntArray(2)
    private val whole = IntArray(2)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; isFocusable = false; alpha = 0f; ground.edges += this }

    override fun hasOverlappingRendering() = false
    internal fun refresh() { if (width > 0) { mix(); invalidate() } }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { if (changed) mix() }

    private fun mix() {
        val h = height.toFloat()
        val fade = { full: Int ->
            val none = full and 0xFFFFFF
            if (top) LinearGradient(0f, 0f, 0f, h, intArrayOf(full, full, none), floatArrayOf(0f, 0.3f, 1f), Shader.TileMode.CLAMP)
            else LinearGradient(0f, 0f, 0f, h, none, full, Shader.TileMode.CLAMP)
        }
        val b = ground.picture() ?: run { pen.shader = fade(ground.color); return }
        getLocationInWindow(mine); ground.getLocationInWindow(whole)
        val m = Matrix().apply {
            setScale(ground.width / b.width.toFloat(), ground.height / b.height.toFloat())
            postTranslate((whole[0] - mine[0]).toFloat(), (whole[1] - mine[1]).toFloat())
        }
        val picture = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
        pen.shader = ComposeShader(picture, fade(Color.BLACK), PorterDuff.Mode.DST_IN)
    }

    override fun onDraw(canvas: Canvas) = canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), pen)
}

/**
 * Holds a page that opens out of what was tapped, and closes back into it. [progress] tells how far it is open, for the
 * page behind.
 */
@SuppressLint("ViewConstructor")
class RevealFrame(ctx: Context, private val progress: (Float) -> Unit) : FrameLayout(ctx) {
    private val d = resources.displayMetrics.density
    private val from = Rect()
    private val box = RectF()
    private var open = 1f
    private var drag = 0f
    private var animator: ValueAnimator? = null

    init {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt(), radius())
            }
        }
    }

    private fun radius() = maxOf((16 + 12 * open) * d * (if (open < 1f) 1f else 0f), 28 * d * minOf(1f, drag * 4))

    private fun place() {
        fun at(a: Int, b: Int) = a + (b - a) * open
        box.set(at(from.left, 0), at(from.top, 0), at(from.right, width), at(from.bottom, height))
        clipToOutline = open < 1f || drag > 0f
        invalidateOutline()
        alpha = (open * 3.2f).coerceIn(0f, 1f)
        val s = 1f - 0.12f * drag
        scaleX = s; scaleY = s
        progress(open * (1f - 0.35f * drag))
    }

    /** Opens out of [origin] (in this view's own coordinates), or out of the middle. */
    fun openFrom(origin: Rect?) {
        Drift.rest(Motion.APPEAR + 200)
        from.set(origin?.takeIf { !it.isEmpty } ?: Rect(width / 8, height / 3, width * 7 / 8, height * 2 / 3))
        open = 0f; place()
        // Its content is drawn once and only moved after that.
        setLayerType(LAYER_TYPE_HARDWARE, null)
        animator = Motion.run(Motion.APPEAR, end = { setLayerType(LAYER_TYPE_NONE, null) }) { open = it; place() }
    }

    fun drag(part: Float) {
        animator?.cancel(); open = 1f; drag = part; Drift.rest(200)
        if (layerType != LAYER_TYPE_HARDWARE) setLayerType(LAYER_TYPE_HARDWARE, null)
        place()
    }
    fun release() { val was = drag; animator = Motion.run(Motion.MEDIUM, end = { setLayerType(LAYER_TYPE_NONE, null) }) { drag = was * (1 - it); place() } }

    fun close(done: () -> Unit) {
        animator?.cancel()
        if (from.isEmpty) from.set(width / 8, height / 3, width * 7 / 8, height * 2 / 3)
        val was = open
        setLayerType(LAYER_TYPE_HARDWARE, null)
        if (Motion.run(Motion.LONG, end = done) { open = was * (1 - it); place() } == null) return
        closing = true
    }

    private var closing = false
    override fun onInterceptTouchEvent(ev: MotionEvent) = closing || super.onInterceptTouchEvent(ev)
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); if (open < 1f) place() }
}

/** A number whose digits roll to their next value, with its unit in small letters behind it. Latin digits, so left to right. */
@SuppressLint("ViewConstructor")
class RollingText(ctx: Context, style: TypeStyle, unitStyle: TypeStyle, color: Int, unitColor: Int, private val center: Boolean = false) : View(ctx) {
    private fun paintOf(s: TypeStyle, c: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, s.size, resources.displayMetrics); typeface = s.typeface(resources); this.color = c
        fontFeatureSettings = "tnum"
    }
    private val big = paintOf(style, color)
    private val small = paintOf(unitStyle, unitColor)
    private val gap = 5 * resources.displayMetrics.density
    private val line = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.line, resources.displayMetrics)
    private var number = ""
    private var unit = ""
    private var before = ""
    private var at = 1f
    private var animator: ValueAnimator? = null
    private val digit = (0..9).maxOf { big.measureText("$it") }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    /** Shows [value] like "12.4 MB/s": what stands before the first space rolls. */
    fun set(value: String) {
        val n = value.substringBefore(' '); val u = value.substringAfter(' ', "")
        if (n == number && u == unit) return
        val sameSize = number.length == n.length && u == unit
        before = number; number = n; unit = u; contentDescription = value
        animator?.cancel(); at = 1f
        if (before.isNotEmpty() && isShown) { at = 0f; animator = Motion.run(420) { at = it; invalidate() } }
        if (sameSize) invalidate() else requestLayout()
    }

    private fun wide(c: Char) = if (c.isDigit()) digit else big.measureText(c.toString())
    private fun total() = number.sumOf { wide(it).toDouble() }.toFloat() + if (unit.isEmpty()) 0f else gap + small.measureText(unit)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize((total() + 1).toInt(), w), resolveSize(line.toInt(), h))

    override fun onDraw(canvas: Canvas) {
        // Smaller rather than cut off, on a narrow screen with large letters.
        val fit = minOf(1f, width / total().coerceAtLeast(1f))
        canvas.save(); canvas.scale(fit, fit, if (center) width / 2f else if (layoutDirection == LAYOUT_DIRECTION_RTL) width.toFloat() else 0f, height / 2f)
        val total = total()
        var x = when { center -> (width - total) / 2; layoutDirection == LAYOUT_DIRECTION_RTL -> width - total; else -> 0f }
        val m = big.fontMetrics
        val base = (height - (m.ascent + m.descent)) / 2
        val full = big.alpha
        canvas.clipRect(-width.toFloat(), 0f, width * 2f, height.toFloat())
        number.forEachIndexed { i, c ->
            // Compared from the end, where the small digits are.
            val old = before.getOrNull(before.length - (number.length - i))
            val w = wide(c)
            fun put(ch: Char, y: Float, a: Float) { big.alpha = (full * a).toInt(); canvas.drawText(ch.toString(), x + (w - big.measureText(ch.toString())) / 2, y, big) }
            if (at < 1f && old != null && old != c && c.isDigit() && old.isDigit()) {
                val up = if (c > old) 1 else -1
                put(old, base - up * line * 0.7f * at, 1 - at); put(c, base + up * line * 0.7f * (1 - at), at)
            } else put(c, base, 1f)
            x += w
        }
        big.alpha = full
        if (unit.isNotEmpty()) canvas.drawText(unit, x + gap, base, small)
        canvas.restore()
    }

    override fun onDetachedFromWindow() { animator?.cancel(); at = 1f; super.onDetachedFromWindow() }
}
