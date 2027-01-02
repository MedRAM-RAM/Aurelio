package com.aurel.home

import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.PersistableBundle
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/** Button styles, in order of emphasis. */
enum class ButtonKind { Filled, Tonal, Outlined, Text, Danger, DangerText }

enum class Haptic { Confirm, Reject, ToggleOn, ToggleOff, Tick }

/** What sits at the end of a list row. */
enum class Trailing { None, Chevron, External }

/**
 * Per-app language without AppCompat: a screen is built on a context whose configuration
 * carries the chosen locale, so every `getString` and layout inflation uses it.
 * "Follow the phone" returns the base context untouched, except on an Arabic phone, which
 * gets Western digits (see [LocaleCore.followed]).
 */
object AppLocale {
    fun wrap(base: Context, pref: String): Context {
        val tag = LocaleCore.tag(pref) ?: LocaleCore.followed(Locale.getDefault()) ?: return base
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration()
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}

/**
 * The app's design system, made of framework views only: one ground with drifting lights ([Ground]), cards that let it
 * through, plates of ink for what is chosen, and arcs for what is measured. Colours and type live in UiTokens.kt,
 * movement in UiMotion.kt, the arcs in UiArcs.kt, other drawn parts in UiWidgets.kt, icons in Icons.kt.
 */
class MobileUi(val activity: Activity) {
    val p: Palette = Palette.of(activity)
    val dark get() = p.dark
    private val density = activity.resources.displayMetrics.density

    /** Lists and cards on the page's ground. */
    /** Groups and cards have no plate of their own: the page is one surface. */
    val containerColor get() = Color.TRANSPARENT

    fun dp(value: Int) = (value * density).toInt()
    fun dpf(value: Float) = value * density

    // --- primitives ---------------------------------------------------------------------------

    fun shape(color: Int, radius: Int = Shape.LG, strokeColor: Int? = null, strokeDp: Float = 1f) = GradientDrawable().apply {
        setColor(color); cornerRadius = dpf(radius.toFloat())
        if (strokeColor != null) setStroke(dpf(strokeDp).toInt().coerceAtLeast(1), strokeColor)
    }

    /** A shape with separate top and bottom radii (dp), for grouped lists and sheets. */
    fun corners(color: Int, top: Int, bottom: Int) = GradientDrawable().apply {
        setColor(color)
        val t = dpf(top.toFloat()); val b = dpf(bottom.toFloat())
        cornerRadii = floatArrayOf(t, t, t, t, b, b, b, b)
    }

    fun oval(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    /** [content] that lights up in the shape of [mask] while it is pressed, and gets a ring when a keyboard or remote stands on it. */
    fun ripple(content: Drawable?, mask: Drawable? = null, color: Int = p.onSurface): Drawable {
        fun copy() = (mask ?: content)?.constantState?.newDrawable(activity.resources)?.mutate()
        val glow = (copy() ?: ColorDrawable(Color.WHITE)).apply { setTint(p.alpha(color, 0.1f)) }
        val ring = (copy() as? GradientDrawable)?.apply { setColor(Color.TRANSPARENT); setStroke(dp(2), color) } ?: glow
        val states = StateListDrawable().apply {
            setEnterFadeDuration(60); setExitFadeDuration(260)
            addState(intArrayOf(android.R.attr.state_pressed), glow)
            addState(intArrayOf(android.R.attr.state_focused), ring)
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
        return if (content == null) states else LayerDrawable(arrayOf(content, states))
    }

    /** It gives a little under the finger. */
    fun pressScale(view: View) = Motion.give(view)

    /** True when the screen is laid out right to left (Arabic). */
    val rtl: Boolean get() = activity.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    /** Turns the "chevron right" icon into one that points back: left in LTR, right in RTL. */
    val backRotation: Float get() = if (rtl) 0f else 180f

    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false }

    fun TextView.style(s: TypeStyle) {
        textSize = s.size; typeface = s.typeface(resources); letterSpacing = 0f
        lineHeight = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, s.line, resources.displayMetrics).toInt()
    }

    fun text(value: CharSequence, style: TypeStyle = TypeStyle.BodyMedium, color: Int = p.onSurface) : TextView = UiText(activity, rtl).apply {
        text = value; style(style); setTextColor(color)
    }

    /**
     * Text that, on a right-to-left screen, aligns by the screen and not by its own content:
     * "2.5 GB" or an address would otherwise sit at the left edge among Arabic labels. A view
     * given a horizontal gravity of its own (centred, end) keeps it.
     */
    private class UiText(context: Context, private val rtl: Boolean) : TextView(context) {
        init { align() }
        override fun setGravity(gravity: Int) { super.setGravity(gravity); align() }
        private fun align() {
            if (!rtl) return
            val horizontal = gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK
            textAlignment = if (horizontal == Gravity.START) View.TEXT_ALIGNMENT_VIEW_START else View.TEXT_ALIGNMENT_GRAVITY
        }
    }

    fun icon(icon: Icon, color: Int = p.onSurfaceVariant, sizeDp: Int = 24) = IconView(activity, icon, color).apply {
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    /** An icon centred in a tonal circle or rounded square. */
    fun iconBadge(icon: Icon, bg: Int = p.secondaryContainer, fg: Int = p.onSecondaryContainer, sizeDp: Int = 40, radius: Int = Shape.FULL): FrameLayout =
        FrameLayout(activity).apply {
            background = shape(bg, radius)
            addView(IconView(activity, icon, fg), FrameLayout.LayoutParams(dp(sizeDp * 3 / 5), dp(sizeDp * 3 / 5), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    fun lp(w: Int = -1, h: Int = -2, weight: Float = 0f, top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); bottomMargin = dp(bottom); marginStart = dp(start); marginEnd = dp(end) }


    /** Tells accessibility services what kind of control a custom view is. */
    fun role(view: View, className: String, checked: Boolean? = null) {
        view.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = className
                val state = (host.getTag(R.id.checked_state) as? Boolean) ?: checked
                if (state != null) { info.isCheckable = true; info.isChecked = state }
            }
        }
    }

    fun animateColor(from: Int, to: Int, apply: (Int) -> Unit) {
        if (from == to) { apply(to); return }
        if (!Motion.enabled()) { apply(to); return }
        ValueAnimator.ofArgb(from, to).apply {
            duration = Motion.MEDIUM; interpolator = Motion.settle
            addUpdateListener { apply(it.animatedValue as Int) }
            start()
        }
    }

    fun haptic(view: View, kind: Haptic) {
        val constant = when (kind) {
            Haptic.Confirm -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
            Haptic.Reject -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
            Haptic.ToggleOn -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.CONTEXT_CLICK
            Haptic.ToggleOff -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_OFF else HapticFeedbackConstants.CLOCK_TICK
            Haptic.Tick -> HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(constant)
    }

    /** Copies [value]; Android 13+ confirms on its own, older versions get a snackbar. */
    fun copy(label: String, value: String, sensitive: Boolean = false, host: ViewGroup? = null) {
        val clip = ClipData.newPlainText(label, value)
        if (sensitive && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33) snackbar(activity.getString(R.string.common_copied, label), host = host)
    }

    /** The children of [container] rise into place, one after another. */
    fun enter(container: ViewGroup) {
        var order = 0
        for (i in 0 until container.childCount) {
            val v = container.getChildAt(i)
            if (v.visibility == View.VISIBLE) appear(v, order++)
        }
    }

    fun appear(v: View, order: Int = 0) {
        if (!Motion.enabled()) return
        v.animate().cancel()
        v.alpha = 0f; v.translationY = dpf(14f)
        Drift.rest(Motion.APPEAR + 150)
        v.animate().alpha(1f).translationY(0f).setStartDelay(order.coerceAtMost(5) * 25L).setDuration(Motion.APPEAR).setInterpolator(Motion.settle).start()
    }

    // --- window and page structure ------------------------------------------------------------

    private class Bars(val left: Int, val top: Int, val right: Int, val bottom: Int, val ime: Int)

    @Suppress("DEPRECATION")
    private fun bars(insets: WindowInsets): Bars = if (Build.VERSION.SDK_INT >= 30) {
        val s = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        Bars(s.left, s.top, s.right, s.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom)
    } else {
        Bars(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight,
            insets.stableInsetBottom, insets.systemWindowInsetBottom)
    }

    /** Draws behind the system bars, with bar icons that suit the theme. */
    @Suppress("DEPRECATION")
    fun applyWindow(window: Window = activity.window, navColor: Int = Color.TRANSPARENT) {
        val light = !p.dark
        // Installs the decor, which the insets controller needs. A line with any Arabic in it reads from the right, even if it starts with a Latin name.
        window.decorView.textDirection = View.TEXT_DIRECTION_ANY_RTL
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.setSystemBarsAppearance(
                if (light) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                (if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = navColor
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
    }

    /** The whole screen, and the ground at the back of it. */
    var root: FrameLayout? = null
        private set
    var ground: Ground? = null
        private set
    /** Set on pages that open out of what was tapped. */
    var reveal: RevealFrame? = null
        private set
    var scroll: FadeScroll? = null
        private set
    private var topActions: LinearLayout? = null
    private var headline: TextView? = null
    private var hint: TextView? = null
    /** Under the title of a main screen, for what there is to say about an update. */
    var underTitle: LinearLayout? = null
        private set
    private var bell: View? = null
    private var bellDot: View? = null

    /** The bell of the five main screens: the last button of the title's row, and it leaves with it. */
    private fun bellButton(): FrameLayout = iconButton(Icon.Bell, activity.getString(R.string.notices_title), color = p.onSurface) {
        activity.startActivity(android.content.Intent(activity, NotificationsActivity::class.java))
    }.apply {
        val dot = View(activity).apply {
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(p.tertiary); setStroke(dp(2), p.background) }
            visibility = View.GONE; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        bellDot = dot
        addView(dot, FrameLayout.LayoutParams(dp(12), dp(12), Gravity.TOP or Gravity.END).apply { topMargin = dp(9); marginEnd = dp(10) })
        bell = this
    }

    /** Whether something happened that was not seen. */
    fun showUnread(on: Boolean) {
        val dot = bellDot ?: return
        dot.setVisibleIfChanged(on)
        bell?.contentDescription = activity.getString(R.string.notices_title) + if (on) activity.getString(R.string.list_comma) + activity.getString(R.string.notices_new) else ""
    }
    private var nav: NavBar? = null
    private var rail = false
    private var bottomInset = 0
    /** How many pixels the page's content has from side to side. */
    var contentWidth = 0
        private set

    /** What the page says at its top, in large letters; it changes with how things stand. */
    fun headline(value: String) = swap(headline, value)
    /** The quiet line under it. */
    fun hint(value: String) = swap(hint, value)

    private fun swap(v: TextView?, value: String) {
        if (v == null || v.text.toString() == value) return
        if (v.text.isBlank() || !v.isShown || !Motion.enabled()) { v.text = value; return }
        v.animate().cancel()
        v.animate().alpha(0f).translationY(-dpf(6f)).setStartDelay(0).setDuration(Motion.SHORT).withEndAction {
            v.text = value; v.translationY = dpf(8f)
            v.animate().alpha(1f).translationY(0f).setDuration(Motion.MEDIUM).setInterpolator(Motion.settle).start()
        }.start()
    }

    /**
     * A screen: the ground, a large title that scrolls away with the content, and the bar with the five main screens
     * when [selected] is one of them. A page with [back] has its way back and its actions in a row that stays; the
     * title comes into it in small letters once the large one is gone.
     */
    fun page(selected: Class<out Activity>? = null, title: String? = null, subtitle: String? = null, back: Boolean = false, maxWidth: Int = 720, hero: Boolean = false): LinearLayout {
        applyWindow()
        val host = activity as? MobileActivity
        val opens = host != null && host.mainTab == null
        rail = selected != null && activity.resources.configuration.screenWidthDp >= 600
        contentWidth = minOf(activity.resources.displayMetrics.widthPixels - if (rail) dp(80) else 0, dp(maxWidth)) - 2 * dp(Space.GUTTER)
        activity.window.setBackgroundDrawable(ColorDrawable(if (opens) Color.TRANSPARENT else p.background))
        val frame = if (!opens) FrameLayout(activity) else {
            var under: MobileActivity? = null
            RevealFrame(activity) { part -> (under ?: host!!.behind().also { under = it })?.recede(part) }.also { reveal = it }
        }
        root = frame
        ground = Ground(activity, p).also { frame.addView(it, FrameLayout.LayoutParams(-1, -1)) }

        val content = column().apply { setPadding(dp(Space.GUTTER), dp(Space.SM), dp(Space.GUTTER), dp(Space.XXL)) }
        val canvas = object : FrameLayout(activity) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                content.layoutParams.width = minOf(View.MeasureSpec.getSize(widthSpec), dp(maxWidth))
                super.onMeasure(widthSpec, heightSpec)
            }
        }.apply { addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)) }
        val scroll = FadeScroll(activity).apply { addView(canvas) }.also { scroll = it }

        val main = column()
        var bar: LinearLayout? = null
        var small: TextView? = null
        if (back) {
            bar = row().apply { setPadding(dp(4), 0, dp(8), 0) }
            bar.addView(iconButton(Icon.ChevronRight, activity.getString(R.string.common_back), color = p.onSurface) { activity.finish() }.apply { rotation = backRotation })
            small = text(title.orEmpty(), TypeStyle.TitleMedium).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; alpha = 0f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            bar.addView(small, lp(0, -2, 1f, start = 4))
            topActions = row().also { bar.addView(it) }
            if (!hero) main.addView(bar, lp(-1, -2))
        }
        if (hero) {
            content.clipChildren = false; content.clipToPadding = false
            // Over the picture the bar is bare; it fills in, with the title, as the picture leaves.
            scroll.onScroll { y ->
                val on = ((y - dpf(180f)) / dpf(60f)).coerceIn(0f, 1f)
                small?.alpha = on; bar?.setBackgroundColor(p.alpha(p.background, on))
            }
        } else if (title != null) {
            val head = row().apply { setPaddingRelative(dp(Space.SM), dp(if (back) 0 else Space.MD), 0, 0); minimumHeight = dp(48) }
            val big = text(title, TypeStyle.HeadlineMedium).apply { isAccessibilityHeading = true }.also { headline = it }
            head.addView(big, lp(0, -2, 1f))
            if (!back) topActions = row().also { head.addView(it) }
            if (selected?.let(Tab::of) != null) head.addView(bellButton())
            content.addView(head, lp())
            hint = text(subtitle.orEmpty(), TypeStyle.BodyMedium, p.onSurfaceVariant).apply { tag = "subtitle"; if (subtitle == null) visibility = View.GONE }
            content.addView(hint, lp(top = Space.XXS, bottom = Space.MD, start = Space.SM, end = Space.SM))
            small?.let { s -> scroll.onScroll { y -> s.alpha = ((y - head.height * 0.5f) / dpf(20f)).coerceIn(0f, 1f) } }
        }
        if (selected != null) underTitle = column().also { it.visibility = View.GONE; content.addView(it, lp(bottom = Space.MD)) }
        val above = GroundEdge(activity, ground!!, top = true)
        // Over the bar of the main screens the content ends clean, without a fade.
        val under = if (selected?.let(Tab::of) != null) null else GroundEdge(activity, ground!!, top = false)
        scroll.edges(above, under)
        main.addView(FrameLayout(activity).apply {
            addView(scroll, FrameLayout.LayoutParams(-1, -1))
            if (!hero) addView(above, FrameLayout.LayoutParams(-1, dp(24), Gravity.TOP))
            under?.let { addView(it, FrameLayout.LayoutParams(-1, dp(24), Gravity.BOTTOM)) }
            if (hero) bar?.let { addView(it, FrameLayout.LayoutParams(-1, -2, Gravity.TOP)) }
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        val shell: LinearLayout
        val tab = selected?.let(Tab::of)
        if (tab != null) {
            shell = if (rail) row().apply { gravity = Gravity.FILL_VERTICAL } else column()
            val n = navBar(tab).also { nav = it }
            if (rail) { shell.addView(n, LinearLayout.LayoutParams(dp(80), -1)); shell.addView(main, LinearLayout.LayoutParams(0, -1, 1f)) }
            else { shell.addView(main, LinearLayout.LayoutParams(-1, 0, 1f)); shell.addView(n, LinearLayout.LayoutParams(-1, -2)) }
        } else shell = main
        frame.addView(shell, FrameLayout.LayoutParams(-1, -1))

        val top = content.paddingTop; val end = content.paddingBottom
        frame.setOnApplyWindowInsetsListener { _, insets ->
            val b = bars(insets)
            bottomInset = b.bottom
            bar?.setPadding(dp(4), b.top + dp(4), dp(8), 0)
            if (bar == null && above.layoutParams.height != b.top + dp(16)) { above.layoutParams.height = b.top + dp(16); above.requestLayout() }
            // Without a row that stays, the content goes up behind the status bar and fades there.
            content.setPadding(dp(Space.GUTTER), if (hero) 0 else top + if (bar == null) b.top else 0, dp(Space.GUTTER), end + if (nav == null || rail) b.bottom else 0)
            val n = nav
            if (n != null && !rail) {
                n.setPadding(dp(8), 0, dp(8), b.bottom)
                // The keyboard covers the bar; lift the content above it instead.
                shell.setPadding(b.left, 0, b.right, (b.ime - n.height).coerceAtLeast(0))
            } else {
                n?.setPadding(0, b.top, 0, b.bottom)
                shell.setPadding(b.left, 0, b.right, b.ime)
            }
            insets
        }
        activity.setContentView(frame)
        frame.requestApplyInsets()
        return content
    }

    /** The bar's own drawing: the plate under the screen that is open, which slides over from the one before. */
    private inner class NavBar : LinearLayout(activity) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.primary }
        /** Which icon it stands under; between two of them on its way. */
        var place = 0f
            set(v) {
                field = v
                for (i in 0 until childCount) ((getChildAt(i) as FrameLayout).getChildAt(0) as IconView).color = Palette.mix(p.onSurfaceVariant, p.onPrimary, (1 - kotlin.math.abs(i - v)).coerceIn(0f, 1f))
                invalidate()
            }
        init { setWillNotDraw(false); orientation = if (rail) VERTICAL else HORIZONTAL; gravity = Gravity.CENTER }
        override fun onDraw(canvas: Canvas) {
            val a = getChildAt(place.toInt()) ?: return; val b = getChildAt(place.toInt() + 1) ?: a; val part = place - place.toInt()
            val x = (a.left + a.right + (b.left + b.right - a.left - a.right) * part) / 2; val y = (a.top + a.bottom + (b.top + b.bottom - a.top - a.bottom) * part) / 2
            canvas.drawRoundRect(x - dpf(28f), y - dpf(22f), x + dpf(28f), y + dpf(22f), dpf(Shape.MD.toFloat()), dpf(Shape.MD.toFloat()), pen)
        }
    }

    /** Five icons, the open screen's on a plate: the names are read aloud and shown on a long press. */
    private fun navBar(tab: Tab): NavBar {
        val bar = NavBar()
        for (t in Tab.values()) {
            val on = t == tab
            bar.addView(FrameLayout(activity).apply {
                val name = activity.getString(t.label)
                addView(IconView(activity, t.icon, p.onSurfaceVariant), FrameLayout.LayoutParams(dp(25), dp(25), Gravity.CENTER))
                background = ripple(null, InsetDrawable(shape(Color.WHITE, Shape.MD), dp(8)))
                contentDescription = name; tooltipText = name; isSelected = on; isFocusable = true; isClickable = true
                role(this, "android.widget.Button")
                pressScale(this)
                setOnClickListener {
                    haptic(this, Haptic.Tick)
                    if (on) scroll?.smoothScrollTo(0, 0) else activity.openTab(t)
                }
            }, if (rail) LinearLayout.LayoutParams(-1, dp(72)) else LinearLayout.LayoutParams(0, dp(64), 1f))
        }
        bar.place = tab.ordinal.toFloat()
        return bar
    }

    /** This main screen takes the place of [from]: the plate slides under its icon, and its content comes in from that side. */
    fun arrive(from: Tab, to: Tab, slide: Boolean) {
        nav?.let { n -> Motion.run(Motion.LONG) { n.place = from.ordinal + (to.ordinal - from.ordinal) * it } }
        val v = scroll ?: return
        if (!slide || !Motion.enabled()) return
        val side = if ((to > from) != rtl) 1 else -1
        v.animate().cancel()
        v.alpha = 0f; v.translationX = side * dpf(36f)
        v.animate().alpha(1f).translationX(0f).setDuration(Motion.MEDIUM).setInterpolator(Motion.settle).withLayer().start()
    }

    /** An icon button beside the title, or in the row that stays. */
    fun topAction(icon: Icon, description: String, action: () -> Unit) =
        iconButton(icon, description, color = p.onSurface, action = action).also { topActions?.addView(it) }

    /** The one main thing to do on a screen, on a plate of ink at the end of its actions. */
    fun plateAction(icon: Icon, description: String, action: () -> Unit): View = FrameLayout(activity).apply {
        background = ripple(InsetDrawable(shape(p.primary, Shape.MD), 0, dp(4), 0, dp(4)), InsetDrawable(shape(Color.WHITE, Shape.MD), 0, dp(4), 0, dp(4)), p.onPrimary)
        addView(IconView(activity, icon, p.onPrimary), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        contentDescription = description; tooltipText = description; isClickable = true; isFocusable = true
        role(this, "android.widget.Button"); pressScale(this)
        setOnClickListener { haptic(this, Haptic.Tick); action() }
    }.also { topActions?.addView(it, lp(dp(52), dp(48), start = Space.SM)) }

    /** The title over a group, in line with its rows. */
    fun header(title: String, supporting: String? = null): LinearLayout = column().apply {
        setPadding(dp(Space.SM), dp(Space.XXL), dp(Space.SM), dp(Space.SM))
        addView(text(title, TypeStyle.TitleSmall).apply { isAccessibilityHeading = true })
        if (supporting != null) addView(text(supporting, TypeStyle.BodySmall, p.onSurfaceVariant), lp(top = 2))
    }

    /** A title over a row of things to push along, with a way to all of them. */
    fun shelfHeader(title: String, more: String? = null, action: (() -> Unit)? = null): LinearLayout = row().apply {
        minimumHeight = dp(48); setPaddingRelative(dp(Space.SM), 0, dp(Space.XS), 0)
        addView(text(title, TypeStyle.TitleMedium).apply { isAccessibilityHeading = true; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(0, -2, 1f))
        if (action == null) return@apply
        addView(icon(Icon.ChevronRight, p.onSurfaceVariant, 20).apply { if (rtl) rotation = 180f })
        background = ripple(null, shape(Color.WHITE, Shape.MD)); isClickable = true; isFocusable = true
        contentDescription = listOfNotNull(title, more).joinToString(", "); role(this, "android.widget.Button")
        setOnClickListener { action() }
    }

    // --- containers ---------------------------------------------------------------------------

    /** Rows on one card. Those that can be pressed light up by themselves. */
    inner class GroupLayout : LinearLayout(activity) {
        init { orientation = VERTICAL }
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            var any = false
            for (i in 0 until childCount) {
                val v = getChildAt(i)
                if (v.visibility == View.GONE) continue
                any = true
                if (v.isClickable && v.background == null && v.getTag(R.id.group_item) == true) v.background = ripple(null, shape(Color.WHITE, Shape.MD))
            }
            super.onMeasure(widthSpec, heightSpec)
            if (!any) setMeasuredDimension(measuredWidth, 0)
        }
        fun item(view: View): View {
            view.setTag(R.id.group_item, true)
            addView(view, LayoutParams(-1, -2))
            return view
        }
    }

    fun group(parent: LinearLayout? = null, title: String? = null, supporting: String? = null): GroupLayout {
        if (title != null) parent?.addView(header(title, supporting))
        return GroupLayout().also { parent?.addView(it, lp()) }
    }

    fun card(color: Int = containerColor, padding: Int = Space.LG, radius: Int = Shape.LG): LinearLayout = column().apply {
        background = shape(color, radius)
        // With no plate, its words line up with the titles over the groups.
        val side = if (color == containerColor) Space.SM else padding
        setPadding(dp(side), dp(padding), dp(side), dp(padding))
        layoutParams = lp(bottom = Space.MD)
    }

    // --- list rows ----------------------------------------------------------------------------

    inner class ListRow(val view: LinearLayout, val title: TextView, val supporting: TextView, val value: TextView, val end: LinearLayout) {
        fun setTitle(s: CharSequence) = title.setTextIfChanged(s)
        fun setSupporting(s: CharSequence?) {
            supporting.setVisibleIfChanged(!s.isNullOrEmpty())
            if (s != null) supporting.setTextIfChanged(s)
        }
        fun setValue(s: CharSequence?) {
            value.setVisibleIfChanged(!s.isNullOrEmpty())
            if (s != null) value.setTextIfChanged(s)
        }
        fun setEnabled(on: Boolean) {
            if (view.isEnabled == on) return
            view.isEnabled = on; view.alpha = if (on) 1f else 0.38f
        }
        fun setVisible(on: Boolean) = view.setVisibleIfChanged(on)
    }

    /**
     * A list row: a bare icon, title, supporting text, and a trailing
     * value / chevron / custom view. Tappable when [action] is given.
     */
    fun listRow(icon: Icon?, title: String, supporting: String? = null, trailing: Trailing = Trailing.Chevron,
                value: String? = null, action: (() -> Unit)? = null): ListRow {
        val v = row().apply {
            minimumHeight = dp(56)
            setPadding(dp(Space.SM), dp(10), dp(Space.SM), dp(10))
        }
        if (icon != null) v.addView(icon(icon, p.onSurface, 22), lp(dp(22), dp(22), end = Space.LG))
        val words = column()
        val t = text(title, TypeStyle.BodyLarge)
        val s = text(supporting.orEmpty(), TypeStyle.BodySmall, p.onSurfaceVariant).apply { visibility = if (supporting == null) View.GONE else View.VISIBLE }
        words.addView(t); words.addView(s)
        v.addView(words, lp(0, -2, 1f))
        val end = row()
        val valueText = text(value.orEmpty(), TypeStyle.BodyMedium, p.onSurfaceVariant).apply {
            visibility = if (value == null) View.GONE else View.VISIBLE; maxLines = 2; gravity = Gravity.END; maxWidth = dp(160); ellipsize = android.text.TextUtils.TruncateAt.END
        }
        end.addView(valueText, lp(-2, -2, start = Space.SM))
        when (trailing) {
            Trailing.Chevron -> end.addView(icon(Icon.ChevronRight, p.outline, 18).apply { if (rtl) rotation = 180f }, lp(dp(18), dp(18), start = Space.XS))
            Trailing.External -> end.addView(icon(Icon.OpenExternal, p.outline, 18), lp(dp(18), dp(18), start = Space.SM))
            Trailing.None -> {}
        }
        v.addView(end)
        if (action != null) {
            v.isClickable = true; v.isFocusable = true
            v.setOnClickListener { action() }
            role(v, "android.widget.Button")
        }
        return ListRow(v, t, s, valueText, end)
    }

    inner class SwitchRow(val row: ListRow, val toggle: Toggle, private val changed: (Boolean) -> Unit) {
        val view get() = row.view
        var checked: Boolean
            get() = toggle.checked
            set(v) { set(v, animate = false) }
        fun set(on: Boolean, animate: Boolean = true) {
            toggle.setChecked(on, animate); view.setTag(R.id.checked_state, on)
        }
        fun setEnabled(on: Boolean) { row.setEnabled(on); toggle.isEnabled = on; toggle.invalidate() }
        internal fun flip() {
            val on = !toggle.checked
            set(on)
            haptic(view, if (on) Haptic.ToggleOn else Haptic.ToggleOff)
            changed(on)
        }
    }

    /** A row whose whole area works its switch; announced as a switch with its state. */
    fun switchRow(icon: Icon?, title: String, supporting: String?, checked: Boolean, changed: (Boolean) -> Unit): SwitchRow {
        val r = listRow(icon, title, supporting, Trailing.None)
        r.view.setPaddingRelative(r.view.paddingStart, r.view.paddingTop, dp(Space.LG), r.view.paddingBottom)
        val toggle = Toggle(activity, p)
        r.end.addView(toggle, lp(-2, -2, start = Space.MD))
        val sw = SwitchRow(r, toggle, changed)
        sw.set(checked, animate = false)
        r.view.isClickable = true; r.view.isFocusable = true
        role(r.view, "android.widget.Switch")
        r.view.setOnClickListener { sw.flip() }
        return sw
    }

    // --- buttons ------------------------------------------------------------------------------

    /** A button of 48 dp (52 when [large]), 44 of them painted. */
    fun button(label: String, kind: ButtonKind = ButtonKind.Filled, icon: Icon? = null, large: Boolean = false, compact: Boolean = false, action: () -> Unit): UiButton =
        UiButton(activity, this, large, compact).apply {
            text = label
            this.icon = icon
            paint(kind)
            setOnClickListener { action() }
            layoutParams = lp(-2, -2)
        }

    fun colorsFor(kind: ButtonKind): Triple<Int, Int, Int?> = when (kind) {
        ButtonKind.Filled -> Triple(p.primary, p.onPrimary, null)
        ButtonKind.Tonal -> Triple(p.secondaryContainer, p.onSecondaryContainer, null)
        ButtonKind.Outlined -> Triple(Color.TRANSPARENT, p.primary, p.alpha(p.onSurface, 0.24f))
        ButtonKind.Text -> Triple(Color.TRANSPARENT, p.primary, null)
        ButtonKind.Danger -> Triple(p.errorContainer, p.error, null)
        ButtonKind.DangerText -> Triple(Color.TRANSPARENT, p.error, null)
    }

    /** A 48 dp icon button; [filled] gives it a tonal container. */
    fun iconButton(icon: Icon, description: String, tonal: Boolean = false, color: Int? = null, action: () -> Unit): FrameLayout =
        FrameLayout(activity).apply {
            val fg = color ?: if (tonal) p.onSecondaryContainer else p.onSurfaceVariant
            background = ripple(if (tonal) InsetDrawable(shape(p.secondaryContainer, Shape.MD), dp(3)) else null, InsetDrawable(shape(Color.WHITE, Shape.MD), dp(3)), fg)
            pressScale(this)
            addView(IconView(activity, icon, fg), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            contentDescription = description; isClickable = true; isFocusable = true
            role(this, "android.widget.Button")
            setOnClickListener { action() }
            tooltipText = description
        }

    inner class Segmented(val view: SegmentedBar, private val items: List<TextView>, private val pick: (Int) -> Unit) {
        var selected = -2
            private set
        fun select(index: Int, notify: Boolean = false) {
            if (index == selected) return
            val was = selected
            selected = index
            view.choose(index)
            items.forEachIndexed { i, t ->
                val to = if (i == index) p.onPrimary else p.onSurface
                if (was == -2 || i != index && i != was) t.setTextColor(to) else animateColor(t.currentTextColor, to) { t.setTextColor(it) }
                t.setTag(R.id.checked_state, i == index)
            }
            if (notify) pick(index)
        }
    }

    /** One choice among two to four short words; -1: none of them. */
    fun segmented(options: List<String>, selected: Int, pick: (Int) -> Unit): Segmented {
        val bar = SegmentedBar(activity, p.primary, p.surfaceContainer)
        lateinit var seg: Segmented
        val items = options.mapIndexed { i, label ->
            TextView(activity).apply {
                text = label; style(TypeStyle.LabelLarge); gravity = Gravity.CENTER
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(4), 0, dp(4), 0)
                // Large letters on a narrow screen: smaller words rather than half ones.
                setAutoSizeTextTypeUniformWithConfiguration(10, TypeStyle.LabelLarge.size.toInt(), 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                isClickable = true; isFocusable = true
                background = ripple(null, shape(Color.WHITE, 9))
                role(this, "android.widget.RadioButton")
                setOnClickListener { if (seg.selected != i) { haptic(this, Haptic.Tick); seg.select(i, notify = true) } }
                bar.addView(this, LinearLayout.LayoutParams(0, dp(44), 1f))
            }
        }
        seg = Segmented(bar, items, pick)
        seg.select(selected)
        return seg
    }

    /** A small button in a row of others; one that is [on] is a plate. 40 dp painted in a 48 dp target. */
    fun chip(label: String, icon: Icon? = null, on: Boolean = false, action: () -> Unit): TextView = TextView(activity).apply {
        text = label; style(TypeStyle.LabelLarge); gravity = Gravity.CENTER_VERTICAL; maxLines = 1
        minHeight = dp(48)
        val fg = if (on) p.onPrimary else p.onSurface
        setTextColor(fg)
        background = ripple(InsetDrawable(shape(if (on) p.primary else p.surfaceContainer, Shape.SM + 2), 0, dp(4), 0, dp(4)), InsetDrawable(shape(Color.WHITE, Shape.SM + 2), 0, dp(4), 0, dp(4)), fg)
        setPaddingRelative(dp(if (icon != null) 10 else 14), 0, dp(14), 0)
        if (icon != null) {
            compoundDrawablePadding = dp(8)
            setCompoundDrawablesRelative(IconDrawable(icon, fg, dp(18)).apply { setBounds(0, 0, dp(18), dp(18)) }, null, null, null)
        }
        isClickable = true; isFocusable = true
        setTag(R.id.checked_state, if (on) true else null)
        role(this, "android.widget.Button"); pressScale(this)
        setOnClickListener { action() }
    }

    /** A row of chips to push along, up to both edges of the page. */
    fun strip(views: List<View>): View = android.widget.HorizontalScrollView(activity).apply {
        isHorizontalScrollBarEnabled = false; clipToPadding = false
        val line = row()
        views.forEachIndexed { i, v -> line.addView(v, lp(-2, -2, start = if (i > 0) Space.SM else 0)) }
        addView(line)
        bleed(this)
    }

    /** Lets a row that is pushed along run to the edges of the page, past its margin. */
    fun bleed(v: ViewGroup) {
        v.setPadding(dp(Space.GUTTER), 0, dp(Space.GUTTER), 0); v.clipToPadding = false
        v.layoutParams = lp(start = -Space.GUTTER, end = -Space.GUTTER)
        // Nothing between it and the page may cut it off at the margin.
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) {
                var up = x.parent
                while (up is ViewGroup && up !is android.widget.ScrollView) { up.clipChildren = false; up.clipToPadding = false; up = up.parent }
            }
            override fun onViewDetachedFromWindow(x: View) {}
        })
    }

    /** A field to search in: a sign, the words, and a way to empty it. [changed] gets every change, [go] the key on the keyboard. */
    inner class SearchBox(val view: LinearLayout, val edit: EditText) {
        val value get() = edit.text.toString().trim()
        fun set(s: String) { edit.setText(s); edit.setSelection(edit.text.length) }
        fun hideKeyboard() {
            edit.clearFocus()
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(edit.windowToken, 0)
        }
    }

    fun searchBox(hintText: String, changed: (String) -> Unit, go: () -> Unit = {}): SearchBox {
        val box = row().apply {
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_activated), shape(p.surfaceHigh, Shape.MD, p.primary, 1.5f))
                addState(intArrayOf(), shape(p.surfaceHigh, Shape.MD))
            }
            minimumHeight = dp(52); setPaddingRelative(dp(Space.LG), 0, dp(4), 0)
        }
        box.addView(icon(Icon.Search, p.onSurfaceVariant, 20), lp(dp(20), dp(20), end = Space.MD))
        val edit = EditText(activity).apply {
            background = null; style(TypeStyle.BodyLarge); setTextColor(p.onSurface); setHintTextColor(p.onSurfaceVariant)
            hint = hintText; setSingleLine(); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setPadding(0, dp(12), 0, dp(12))
            setOnFocusChangeListener { _, on -> box.isActivated = on }
            setOnEditorActionListener { _, _, _ -> go(); true }
        }
        box.addView(edit, lp(0, -2, 1f))
        val clear = iconButton(Icon.Close, activity.getString(R.string.common_clear)) { edit.text.clear() }.apply { visibility = View.GONE }
        box.addView(clear)
        edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE; changed(s?.toString()?.trim().orEmpty()) }
        })
        return SearchBox(box, edit)
    }

    // --- status -------------------------------------------------------------------------------

    fun containerOf(t: Tone) = when (t) {
        Tone.Neutral -> p.surfaceHighest; Tone.Primary -> p.primaryContainer; Tone.Success -> p.successContainer
        Tone.Warning -> p.warningContainer; Tone.Error -> p.errorContainer
    }

    fun onContainerOf(t: Tone) = when (t) {
        Tone.Neutral -> p.onSurfaceVariant; Tone.Primary -> p.onPrimaryContainer; Tone.Success -> p.onSuccessContainer
        Tone.Warning -> p.onWarningContainer; Tone.Error -> p.onErrorContainer
    }

    fun accentOf(t: Tone) = when (t) {
        Tone.Neutral -> p.outline; Tone.Primary -> p.primary; Tone.Success -> p.success
        Tone.Warning -> p.warning; Tone.Error -> p.error
    }

    inner class Pill(val view: LinearLayout, private val dot: GradientDrawable, private val label: TextView, private val bg: GradientDrawable) {
        private var tone: Tone? = null
        fun set(value: String, t: Tone) {
            label.setTextIfChanged(value)
            if (t == tone) return
            val old = tone
            tone = t
            if (old == null) { bg.setColor(containerOf(t)); dot.setColor(accentOf(t)); label.setTextColor(onContainerOf(t)); return }
            animateColor(containerOf(old), containerOf(t)) { bg.setColor(it) }
            animateColor(accentOf(old), accentOf(t)) { dot.setColor(it) }
            animateColor(onContainerOf(old), onContainerOf(t)) { label.setTextColor(it) }
        }
    }

    /** A status pill: a coloured dot and a short label on a tonal container. */
    fun pill(value: String = "", tone: Tone = Tone.Neutral): Pill {
        val bg = shape(containerOf(tone), Shape.FULL)
        val dot = oval(accentOf(tone))
        val v = row().apply { background = bg; setPaddingRelative(dp(10), dp(4), dp(12), dp(4)) }
        v.addView(View(activity).apply { background = dot; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, lp(dp(8), dp(8), end = 6))
        val label = text(value, TypeStyle.LabelMedium, onContainerOf(tone)).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        v.addView(label)
        return Pill(v, dot, label, bg).also { it.set(value, tone) }
    }

    /** A tonal message card: icon, title, body and an optional action. */
    inner class Banner(val view: LinearLayout, val title: TextView, val body: TextView, private val badge: IconView, private val bg: GradientDrawable) {
        private var tone: Tone? = null
        fun set(t: Tone, icon: Icon, heading: String, message: String?) {
            title.setTextIfChanged(heading)
            body.setVisibleIfChanged(!message.isNullOrEmpty()); if (message != null) body.setTextIfChanged(message)
            badge.setIcon(icon)
            if (t != tone) {
                tone = t
                bg.setColor(containerOf(t)); title.setTextColor(onContainerOf(t)); body.setTextColor(onContainerOf(t)); badge.color = accentOf(t)
            }
        }
    }

    fun banner(tone: Tone, icon: Icon, title: String, body: String? = null, actionLabel: String? = null, action: (() -> Unit)? = null): Banner {
        val bg = shape(containerOf(tone), Shape.LG)
        val v = column().apply { background = bg; setPadding(dp(Space.LG), dp(Space.LG), dp(Space.LG), dp(if (actionLabel != null) Space.XS else Space.LG)); layoutParams = lp(bottom = Space.MD) }
        val top = row().apply { if (body != null) gravity = Gravity.TOP }
        val badge = IconView(activity, icon, accentOf(tone))
        top.addView(badge, lp(dp(22), dp(22), end = Space.LG))
        val words = column()
        val t = text(title, TypeStyle.TitleSmall, onContainerOf(tone))
        val b = text(body.orEmpty(), TypeStyle.BodySmall, onContainerOf(tone)).apply { visibility = if (body == null) View.GONE else View.VISIBLE }
        words.addView(t); words.addView(b, lp(top = 2))
        top.addView(words, lp(0, -2, 1f))
        v.addView(top)
        if (actionLabel != null && action != null) v.addView(button(actionLabel, ButtonKind.Text) { action() }, lp(-2, -2, end = -Space.SM).apply { gravity = Gravity.END })
        return Banner(v, t, b, badge, bg).also { it.set(tone, icon, title, body) }
    }

    /** Nothing here, or something went wrong: a sign on a disc, a sentence, and what to do. */
    fun state(icon: Icon, title: String, body: String, actionLabel: String? = null, tone: Tone = Tone.Neutral, action: (() -> Unit)? = null): LinearLayout =
        column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(Space.LG), dp(Space.XXL), dp(Space.LG), dp(Space.XXL))
            addView(FrameLayout(activity).apply {
                background = oval(p.surfaceContainer)
                addView(IconView(activity, icon, if (tone == Tone.Neutral) p.onSurface else accentOf(tone)), FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
            }, lp(dp(96), dp(96)))
            addView(text(title, TypeStyle.TitleLarge).apply { gravity = Gravity.CENTER }, lp(-2, -2, top = Space.XL))
            if (body.isNotEmpty()) addView(text(body, TypeStyle.BodyMedium, p.onSurfaceVariant).apply { gravity = Gravity.CENTER; maxWidth = dp(320) }, lp(-2, -2, top = Space.XS))
            if (actionLabel != null && action != null) addView(button(actionLabel, ButtonKind.Filled) { action() }, lp(-2, -2, top = Space.XL))
            layoutParams = lp(bottom = Space.MD)
        }

    /** Something is on its way: an arc goes round. */
    fun loading(label: String): LinearLayout = column().apply {
        gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(Space.XXL), 0, dp(Space.XXL))
        addView(ArcRing(activity, p, 4.5f).apply { busy = true }, lp(dp(44), dp(44)))
        addView(text(label, TypeStyle.BodyMedium, p.onSurfaceVariant).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }, lp(-2, -2, top = Space.LG))
    }

    /** A small dial: a sign in an arc that is open below, a value and what it is. */
    inner class Dial(val view: LinearLayout, private val ring: ArcRing, private val badge: IconView, private val value: TextView, private val label: String) {
        fun set(valueText: String, fraction: Float, t: Tone = Tone.Primary, spoken: String? = null) {
            value.setTextIfChanged(valueText)
            ring.set(fraction)
            val c = accentOf(t)
            ring.lit = c; badge.color = if (t == Tone.Primary) p.onSurface else c
            val description = "$label, ${spoken ?: valueText}"
            if (view.contentDescription != description) view.contentDescription = description
        }
    }

    fun dial(icon: Icon, label: String): Dial {
        val v = column().apply { gravity = Gravity.CENTER_HORIZONTAL; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES; isFocusable = true }
        val ring = ArcRing(activity, p, 5f, open = true)
        val badge = IconView(activity, icon, p.onSurface)
        v.addView(FrameLayout(activity).apply {
            addView(ring, FrameLayout.LayoutParams(-1, -1))
            addView(badge, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }, lp(dp(56), dp(56)))
        fun quiet(t: TextView) = t.apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val value = quiet(text("—", TypeStyle.TitleSmall))
        v.addView(value, lp(top = Space.SM))
        v.addView(quiet(text(label, TypeStyle.LabelSmall, p.onSurfaceVariant)), lp())
        return Dial(v, ring, badge, value, label)
    }

    // --- text fields --------------------------------------------------------------------------

    inner class Field(val view: LinearLayout, val edit: EditText, private val label: TextView, private val support: TextView, private val help: String?) {
        val value: String get() = edit.text.toString()
        /** News under the field that is not a fault: where a dialog hides the page's own messages. */
        fun note(message: String) {
            error(null)
            support.setVisibleIfChanged(true)
            support.text = message
            support.setTextColor(p.primary)
            support.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun error(message: String?) {
            val on = message != null
            support.setVisibleIfChanged(on || help != null)
            support.text = message ?: help.orEmpty()
            support.setTextColor(if (on) p.error else p.onSurfaceVariant)
            label.setTextColor(if (on) p.error else p.onSurfaceVariant)
            edit.background = fieldBackground(on)
            if (on) { edit.requestFocus(); haptic(edit, Haptic.Reject); support.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE }
        }
    }

    private fun fieldBackground(error: Boolean) = StateListDrawable().apply {
        val base = p.surfaceHighest
        addState(intArrayOf(android.R.attr.state_focused), shape(base, Shape.MD, if (error) p.error else p.primary, 1.5f))
        addState(intArrayOf(), shape(base, Shape.MD, if (error) p.error else null, 1.5f))
    }

    /** A filled text field with a label above and supporting or error text below. */
    fun field(parent: LinearLayout, label: String, value: String, secret: Boolean = false, multiline: Boolean = false,
              numeric: Boolean = false, supporting: String? = null, mono: Boolean = false, hint: String? = null): Field {
        val box = column().apply { layoutParams = lp(top = Space.LG) }
        val title = text(label, TypeStyle.LabelMedium, p.onSurfaceVariant)
        box.addView(title, lp(bottom = Space.SM - 2, start = 4))
        val edit = EditText(activity).apply {
            setText(value); style(TypeStyle.BodyLarge); setTextColor(p.onSurface); setHintTextColor(p.alpha(p.onSurfaceVariant, 0.7f))
            if (hint != null) this.hint = hint
            background = fieldBackground(false)
            setPaddingRelative(dp(Space.LG), dp(14), dp(if (secret) 52 else Space.LG), dp(14))
            minHeight = dp(56)
            highlightColor = p.alpha(p.primary, 0.3f)
            // Android 9 keeps the theme's cursor: it can only be set from XML there.
            if (Build.VERSION.SDK_INT >= 29) textCursorDrawable = GradientDrawable().apply { setColor(p.tertiary); setSize(dp(2), dp(20)) }
            inputType = when {
                secret && numeric -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                numeric -> InputType.TYPE_CLASS_NUMBER
                multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            if (multiline) { minLines = 4; gravity = Gravity.TOP } else isSingleLine = true
            // setSingleLine resets the transformation, which would show secrets in plain text.
            if (secret) transformationMethod = PasswordTransformationMethod.getInstance()
            if (mono) { typeface = android.graphics.Typeface.MONOSPACE; textSize = 13f }
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            contentDescription = null
            setOnFocusChangeListener { _, focused -> if (title.currentTextColor != p.error) title.setTextColor(if (focused) p.primary else p.onSurfaceVariant) }
        }
        title.labelFor = View.generateViewId().also { edit.id = it }
        if (secret) {
            val frame = FrameLayout(activity)
            frame.addView(edit, FrameLayout.LayoutParams(-1, -2))
            var shown = false
            lateinit var eye: FrameLayout
            eye = iconButton(Icon.Eye, activity.getString(R.string.common_show_field, label.lowercase())) {
                shown = !shown
                val at = edit.selectionEnd
                edit.transformationMethod = if (shown) null else PasswordTransformationMethod.getInstance()
                edit.setSelection(at.coerceIn(0, edit.length()))
                eye.contentDescription = activity.getString(if (shown) R.string.common_hide_field else R.string.common_show_field, label.lowercase())
                (eye.getChildAt(0) as IconView).alpha = if (shown) 1f else 0.7f
            }
            frame.addView(eye, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(4) })
            box.addView(frame, lp())
        } else box.addView(edit, lp())
        val support = text(supporting.orEmpty(), TypeStyle.BodySmall, p.onSurfaceVariant).apply { visibility = if (supporting == null) View.GONE else View.VISIBLE }
        box.addView(support, lp(top = Space.XS, start = Space.LG, end = Space.LG))
        parent.addView(box)
        return Field(box, edit, title, support, supporting)
    }

    // --- sheets -------------------------------------------------------------------------------

    /**
     * A modal bottom sheet (a Dialog with a rounded top, drag handle and slide-in motion) for
     * editors, choices and confirmations.
     */
    inner class Sheet(title: String?, subtitle: String? = null) {
        val dialog = Dialog(activity)
        val frame = FrameLayout(activity)
        private val scrim = View(activity)
        private val panel = column()
        val body = column()
        private val inner = column()
        private var closing = false
        /** Space under the sheet's content (navigation bar or keyboard), for its snackbars. */
        val bottomOffset get() = panel.paddingBottom
        var onClosed: (() -> Unit)? = null

        init {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            scrim.setBackgroundColor(p.alpha(Color.BLACK, 0.6f)); scrim.alpha = 0f
            scrim.setOnClickListener { close() }
            scrim.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            frame.addView(scrim, FrameLayout.LayoutParams(-1, -1))

            panel.background = corners(p.surfaceLow, Shape.XL, 0)
            panel.isClickable = true
            val handleZone = FrameLayout(activity).apply {
                addView(View(activity).apply { background = shape(p.alpha(p.onSurfaceVariant, 0.4f), Shape.FULL) },
                    FrameLayout.LayoutParams(dp(32), dp(4), Gravity.CENTER))
                contentDescription = activity.getString(R.string.common_close_sheet); isClickable = true; isFocusable = true
                role(this, "android.widget.Button")
                setOnClickListener { close() }
            }
            dragToClose(handleZone)
            panel.addView(handleZone, lp(-1, dp(36)))
            inner.setPadding(dp(Space.XL), 0, dp(Space.XL), dp(Space.XL))
            if (title != null) inner.addView(text(title, TypeStyle.TitleLarge).apply { isAccessibilityHeading = true }, lp(top = Space.XS))
            if (subtitle != null) inner.addView(text(subtitle, TypeStyle.BodyMedium, p.onSurfaceVariant), lp(top = Space.SM))
            inner.addView(body, lp(top = if (title != null || subtitle != null) Space.SM else 0))
            panel.addView(ScrollView(activity).apply { addView(inner); isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS }, lp())
            val maxWidth = dp(640)
            frame.addView(panel, FrameLayout.LayoutParams(minOf(activity.resources.displayMetrics.widthPixels, maxWidth).let { if (it == maxWidth) it else -1 }, -2,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))

            dialog.setContentView(frame)
            dialog.window?.let { w ->
                w.setLayout(-1, -1)
                w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.setWindowAnimations(0)
                @Suppress("DEPRECATION")
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                applyWindow(w, if (Build.VERSION.SDK_INT >= 30) Color.TRANSPARENT else p.surfaceLow)
                if (Build.VERSION.SDK_INT < 30) {
                    // API 29 lets the window fit the system bars; the panel's colour fills the bar.
                    @Suppress("DEPRECATION")
                    w.decorView.systemUiVisibility = if (!p.dark) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0
                }
            }
            frame.setOnApplyWindowInsetsListener { _, insets ->
                val b = bars(insets)
                (panel.layoutParams as FrameLayout.LayoutParams).let { it.topMargin = b.top + dp(48); it.leftMargin = b.left; it.rightMargin = b.right; panel.layoutParams = it }
                panel.setPadding(0, 0, 0, if (Build.VERSION.SDK_INT >= 30) maxOf(b.bottom, b.ime) else 0)
                insets
            }
            dialog.setOnKeyListener { _, code, event ->
                if (code == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) { close(); true } else code == KeyEvent.KEYCODE_BACK
            }
            if (Build.VERSION.SDK_INT >= 33) {
                dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { close() }
            }
            dialog.setOnShowListener { openSheets++; showing += dialog }
            frame.tag = this
            dialog.setOnDismissListener { openSheets = (openSheets - 1).coerceAtLeast(0); showing -= dialog; onClosed?.invoke() }
        }

        @SuppressLint("ClickableViewAccessibility")
        private fun dragToClose(handle: View) {
            var startY = 0f
            var moved = false
            handle.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { startY = e.rawY; moved = false; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = (e.rawY - startY).coerceAtLeast(0f)
                        if (dy > dp(4)) moved = true
                        panel.translationY = dy
                        scrim.alpha = 1f - (dy / panel.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!moved && e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                        else if (panel.translationY > panel.height * 0.25f) close()
                        else { panel.animate().translationY(0f).setDuration(Motion.MEDIUM).setInterpolator(Motion.settle).start(); scrim.animate().alpha(1f).start() }
                        true
                    }
                    else -> false
                }
            }
        }

        /** Primary and secondary actions; [primary] returns true to close the sheet. */
        fun actions(primary: String, kind: ButtonKind = ButtonKind.Filled, secondary: String? = activity.getString(R.string.common_cancel), onPrimary: () -> Boolean) {
            val r = row().apply { gravity = Gravity.END }
            if (secondary != null) r.addView(button(secondary, ButtonKind.Text) { close() }, lp(0, -2, 1f, end = Space.SM))
            r.addView(button(primary, kind) {
                val ok = try { onPrimary() } catch (e: Exception) { this@MobileUi.snackbar(e.message ?: activity.getString(R.string.common_something_wrong), host = frame); false }
                if (ok) close()
            }, lp(0, -2, 1f))
            inner.addView(r, lp(top = Space.XXL))
        }

        /** A single full-width "Done". */
        fun done(label: String = activity.getString(R.string.common_done)) {
            inner.addView(button(label, ButtonKind.Tonal) { close() }.apply { }, lp(top = Space.XXL))
        }

        fun snackbar(message: String) = this@MobileUi.snackbar(message, host = frame)

        fun show(): Sheet {
            dialog.show()
            panel.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    panel.viewTreeObserver.removeOnPreDrawListener(this)
                    if (Motion.enabled()) {
                        panel.translationY = panel.height.toFloat()
                        panel.animate().translationY(0f).setDuration(Motion.LONG).setInterpolator(Motion.settle).start()
                        scrim.animate().alpha(1f).setDuration(Motion.MEDIUM).start()
                    } else scrim.alpha = 1f
                    return true
                }
            })
            return this
        }

        fun close() {
            if (closing) return
            closing = true
            if (!Motion.enabled()) { dialog.dismiss(); return }
            scrim.animate().alpha(0f).setDuration(Motion.MEDIUM).start()
            panel.animate().translationY(panel.height.toFloat()).setDuration(Motion.MEDIUM).setInterpolator(Motion.away)
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) { if (dialog.isShowing) dialog.dismiss() }
                }).start()
        }
    }

    fun sheet(title: String?, subtitle: String? = null) = Sheet(title, subtitle)

    /** Bottom sheets showing now; their touches don't reach the activity. */
    var openSheets = 0
        private set
    private val showing = mutableSetOf<Dialog>()

    /** Closes every sheet at once, so none leaks when the activity goes away. */
    fun dismissSheets() {
        showing.toList().forEach { runCatching { it.dismiss() } }
        showing.clear()
    }

    /** A sheet with one row per option; the current one is checked. */
    fun choose(title: String, options: List<Pair<String, String?>>, selected: Int, subtitle: String? = null, pick: (Int) -> Unit) {
        val s = sheet(title, subtitle)
        options.forEachIndexed { i, (label, detail) ->
            val on = i == selected
            val r = row().apply {
                minimumHeight = dp(56); setPadding(dp(Space.LG), dp(Space.SM), dp(Space.LG), dp(Space.SM))
                val fg = if (on) p.onPrimary else p.onSurface
                background = ripple(shape(if (on) p.primary else Color.TRANSPARENT, Shape.MD), shape(Color.WHITE, Shape.MD), fg)
                val words = column()
                words.addView(text(label, TypeStyle.BodyLarge, fg))
                if (detail != null) words.addView(text(detail, TypeStyle.BodySmall, if (on) p.alpha(p.onPrimary, 0.8f) else p.onSurfaceVariant))
                addView(words, lp(0, -2, 1f))
                if (on) addView(icon(Icon.Check, fg, 20).apply { layoutParams = lp(dp(20), dp(20), start = Space.MD) })
                isClickable = true; isFocusable = true
                role(this, "android.widget.RadioButton", on)
                setOnClickListener { haptic(this, Haptic.Tick); s.close(); if (!on) pick(i) }
            }
            s.body.addView(r, lp(top = if (i == 0) Space.SM else Space.XXS))
        }
        s.show()
    }

    /** A confirmation sheet with a message and optional checkboxes (both, unlike AlertDialog). */
    fun confirm(title: String, message: String?, confirmLabel: String, destructive: Boolean = false,
                checks: List<String> = emptyList(), onConfirm: (BooleanArray) -> Unit): Sheet {
        val s = sheet(title)
        if (message != null) s.body.addView(text(message, TypeStyle.BodyMedium, p.onSurfaceVariant), lp(top = Space.XS))
        val state = BooleanArray(checks.size)
        checks.forEachIndexed { i, label ->
            s.body.addView(CheckBox(activity).apply {
                text = label; style(TypeStyle.BodyLarge); setTextColor(p.onSurface)
                buttonTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(p.primary, p.onSurfaceVariant))
                minHeight = dp(48); setPaddingRelative(dp(Space.SM), dp(Space.SM), 0, dp(Space.SM))
                setOnCheckedChangeListener { _, on -> state[i] = on }
            }, lp(top = Space.SM))
        }
        s.actions(confirmLabel, if (destructive) ButtonKind.Danger else ButtonKind.Filled) { onConfirm(state); true }
        return s.show()
    }

    /** Where the bar with the main screens begins, or the phone's own at the bottom. */
    private val floor get() = (if (rail) null else nav?.height) ?: bottomInset
    private var docked: View? = null

    /** Lets [bar] stand over the page at its lower end, as long as something is selected; null takes it away. */
    fun dock(bar: View?) {
        val parent = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        docked?.let { old ->
            docked = null
            if (Motion.enabled()) old.animate().alpha(0f).translationY(dpf(24f)).setDuration(Motion.SHORT).withEndAction { parent.removeView(old) }.start() else parent.removeView(old)
        }
        bar ?: return
        docked = bar
        parent.addView(bar, FrameLayout.LayoutParams(minOf(dp(560), parent.width - dp(Space.MD) * 2), -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = floor + dp(Space.SM) })
        if (!Motion.enabled()) return
        bar.alpha = 0f; bar.translationY = dpf(32f)
        bar.animate().alpha(1f).translationY(0f).setDuration(Motion.MEDIUM).setInterpolator(Motion.settle).start()
    }

    // --- snackbars ----------------------------------------------------------------------------

    private var snack: View? = null

    /** A short message at the bottom of the screen (above the navigation bar), with an optional action. */
    fun snackbar(message: String, actionLabel: String? = null, host: ViewGroup? = null, long: Boolean = false, action: (() -> Unit)? = null) {
        val parent = host ?: activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        snack?.let { old -> (old.parent as? ViewGroup)?.removeView(old) }
        val bar = row().apply {
            background = shape(p.inverseSurface, Shape.MD)
            elevation = dpf(6f)
            minimumHeight = dp(48)
            setPaddingRelative(dp(Space.LG), dp(Space.XS), dp(if (actionLabel != null) Space.XS else Space.LG), dp(Space.XS))
            addView(text(message, TypeStyle.BodyMedium, p.inverseOnSurface).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                setPadding(0, dp(10), 0, dp(10))
            }, lp(0, -2, 1f))
        }
        val dismiss = Runnable {
            if (Motion.enabled()) bar.animate().alpha(0f).translationY(dpf(12f)).setDuration(Motion.SHORT)
                .withEndAction { (bar.parent as? ViewGroup)?.removeView(bar) }.start()
            else (bar.parent as? ViewGroup)?.removeView(bar)
            if (snack === bar) snack = null
        }
        if (actionLabel != null && action != null) {
            bar.addView(button(actionLabel, ButtonKind.Text) { action(); bar.removeCallbacks(dismiss); dismiss.run() }.apply { setTextColor(p.inversePrimary) })
        }
        val navHeight = if (host == null) floor + (docked?.height?.plus(dp(Space.SM)) ?: 0) else (host.tag as? Sheet)?.bottomOffset ?: 0
        parent.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(Space.MD), 0, dp(Space.MD), navHeight + dp(Space.MD))
        })
        snack = bar
        if (Motion.enabled()) {
            bar.alpha = 0f; bar.translationY = dpf(24f)
            bar.animate().alpha(1f).translationY(0f).setDuration(Motion.MEDIUM).setInterpolator(Motion.settle).start()
        }
        bar.postDelayed(dismiss, if (long || actionLabel != null) 6000 else 3500)
    }
}

/** A button that gives under the finger, and dims when it can't be pressed. */
@SuppressLint("ViewConstructor")
class UiButton(ctx: Context, private val ui: MobileUi, private val large: Boolean, private val compact: Boolean = false) : Button(ctx) {
    var icon: Icon? = null
        set(v) { field = v; applyIcon() }
    private var fg = 0

    init {
        isAllCaps = false; stateListAnimator = null
        setSingleLine(false); maxLines = Int.MAX_VALUE; ellipsize = null
        with(ui) { style(if (large) TypeStyle.TitleMedium else TypeStyle.LabelLarge) }
        minHeight = ui.dp(if (large) 52 else 48); minimumHeight = minHeight
        minWidth = ui.dp(48); minimumWidth = minWidth
        gravity = Gravity.CENTER
        compoundDrawablePadding = ui.dp(8)
        ui.pressScale(this)
    }

    fun paint(kind: ButtonKind) {
        val (bg, fg, stroke) = ui.colorsFor(kind)
        paint(bg, fg, stroke)
    }

    fun paint(bg: Int, fg: Int, stroke: Int? = null) {
        this.fg = fg
        val inset = ui.dp(if (large) 0 else 2)
        val radius = Shape.MD
        val content = InsetDrawable(ui.shape(bg, radius, stroke), 0, inset, 0, inset)
        val mask = InsetDrawable(ui.shape(Color.WHITE, radius), 0, inset, 0, inset)
        background = ui.ripple(content, mask, fg)
        setTextColor(fg)
        val padH = ui.dp(if (compact) 8 else if (large) 24 else if (bg == Color.TRANSPARENT && stroke == null) 12 else 20)
        setPaddingRelative(if (icon != null && !compact) padH - ui.dp(6) else padH, ui.dp(if (large) 14 else 10), padH, ui.dp(if (large) 14 else 10))
        applyIcon()
    }

    private var side = 0
    private var ends = 0

    override fun setPaddingRelative(start: Int, top: Int, end: Int, bottom: Int) { side = start; ends = end; super.setPaddingRelative(start, top, end, bottom) }

    /** Keeps the sign beside its words in the middle, however wide the button is. */
    override fun onMeasure(w: Int, h: Int) {
        if (icon != null && !compact) super.setPaddingRelative(side, paddingTop, ends, paddingBottom)
        super.onMeasure(w, h)
        val l = layout ?: return
        if (icon == null || compact || View.MeasureSpec.getMode(w) != View.MeasureSpec.EXACTLY) return
        val words = (0 until l.lineCount).maxOfOrNull { l.getLineWidth(it) } ?: return
        val spare = measuredWidth - side - ends - words.toInt() - 1 - compoundPaddingStart + paddingStart
        if (spare <= 1) return
        super.setPaddingRelative(side + spare / 2, paddingTop, ends + spare / 2, paddingBottom)
        super.onMeasure(w, h)
    }

    private fun applyIcon() {
        val i = icon
        val size = ui.dp(if (large) 22 else 18)
        setCompoundDrawablesRelative(i?.let { IconDrawable(it, fg, size).apply { setBounds(0, 0, size, size) } }, null, null, null)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.38f
    }
}
