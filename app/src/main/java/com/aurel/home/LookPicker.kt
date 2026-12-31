package com.aurel.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/** The looks to choose from, each a small picture of itself, with light and dark under them. */
class LookPicker(private val ctx: Context, private val ui: MobileUi, private val cfg: Config, private val changed: () -> Unit) {
    val view: LinearLayout = ui.column()

    init {
        val line = ui.row()
        val tiles = Look.values().map { look -> tile(look).also { line.addView(it, ui.lp(ui.dp(76), -2, start = if (look.ordinal > 0) Space.MD else 0)) } }
        val strip = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(line) }
        view.addView(strip); ui.bleed(strip)
        strip.post { tiles[cfg.look.ordinal].let { strip.scrollTo(it.left - (strip.width - it.width) / 2, 0) } }
        view.addView(ui.segmented(listOf(R.string.shade_system, R.string.shade_dark, R.string.shade_light).map(ctx::getString), cfg.shade.ordinal) { i ->
            cfg.shade = Shade.values()[i]; view.postDelayed(changed, 320)
        }.view, ui.lp(top = Space.LG))
    }

    private fun name(l: Look) = ctx.getString(when (l) {
        Look.MONO -> R.string.look_mono; Look.PURE -> R.string.look_pure; Look.SAND -> R.string.look_sand; Look.DAWN -> R.string.look_dawn; Look.SUNSET -> R.string.look_sunset
        Look.ROSE -> R.string.look_rose; Look.SEA -> R.string.look_sea; Look.AURORA -> R.string.look_aurora; Look.OASIS -> R.string.look_oasis; Look.SPECTRUM -> R.string.look_spectrum
    })

    private fun tile(l: Look): View = ui.column().apply {
        val on = l == cfg.look
        addView(Sample(ctx, l, ui.dark, on, ui.p), ui.lp(h = ui.dp(104)))
        addView(ui.text(name(l), TypeStyle.LabelMedium, if (on) ui.p.onSurface else ui.p.onSurfaceVariant).apply { gravity = android.view.Gravity.CENTER; maxLines = 1; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, ui.lp(top = Space.SM))
        contentDescription = name(l); isClickable = true; isFocusable = true
        ui.role(this, "android.widget.RadioButton", on); ui.pressScale(this)
        setOnClickListener { if (l != cfg.look) { ui.haptic(it, Haptic.Confirm); cfg.look = l; changed() } }
    }
}

/** A look in small: its ground and lights, a card with two lines, and its plate and accent. */
@SuppressLint("ViewConstructor")
private class Sample(ctx: Context, look: Look, dark: Boolean, private val on: Boolean, private val around: Palette) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val tint = LookCore.tint(look, dark)
    private val own = Palette.of(look, dark)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val clip = android.graphics.Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val m = 3 * d
        box.set(m, m, w - m, h - m)
        clip.rewind(); clip.addRoundRect(box, 14 * d, 14 * d, android.graphics.Path.Direction.CW)
        canvas.save(); canvas.clipPath(clip)
        canvas.drawColor(tint.ground)
        tint.lights.forEachIndexed { i, c ->
            val x = w * floatArrayOf(0.15f, 0.9f, 0.45f, 0.75f)[i % 4]; val y = h * floatArrayOf(0.15f, 0.4f, 0.95f, 0.8f)[i % 4]; val r = h * 0.62f
            pen.shader = RadialGradient(x, y, r, intArrayOf(c, LookCore.alpha(c, (c ushr 24) / 255f * 0.33f), LookCore.alpha(c, 0f)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, r, pen)
        }
        pen.shader = null
        fun bar(l: Float, t: Float, r: Float, b: Float, rad: Float, c: Int) { pen.color = c; canvas.drawRoundRect(l, t, r, b, rad, rad, pen) }
        val l = m + 9 * d; val r = w - m - 9 * d
        bar(l, 14 * d, l + 26 * d, 19 * d, 2.5f * d, own.onSurface)
        bar(l, 28 * d, r, 58 * d, 7 * d, own.surfaceContainer)
        bar(l + 7 * d, 35 * d, r - 14 * d, 39 * d, 2 * d, own.onSurface)
        bar(l + 7 * d, 45 * d, l + 26 * d, 49 * d, 2 * d, own.onSurfaceVariant)
        bar(l, h - 32 * d, r, h - 16 * d, 6 * d, own.primary)
        bar(r - 5 * d, 14 * d, r, 19 * d, 2.5f * d, own.tertiary)
        canvas.restore()
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = if (on) 2 * d else d; pen.color = if (on) around.onSurface else around.outlineVariant
        val half = if (on) d else m
        box.set(half, half, w - half, h - half)
        canvas.drawRoundRect(box, 16 * d, 16 * d, pen)
        pen.style = Paint.Style.FILL
    }
}
