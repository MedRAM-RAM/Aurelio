package com.aurel.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.lang.ref.WeakReference

/** The five main screens, in the order they stand in the bar. They stay alive behind each other, so each is found as it was left. */
enum class Tab(val screen: Class<out MobileActivity>, val icon: Icon, val label: Int) {
    HOME(MainActivity::class.java, Icon.Home, R.string.nav_overview),
    DISCOVER(DiscoverActivity::class.java, Icon.Compass, R.string.nav_discover),
    LIBRARY(LibraryActivity::class.java, Icon.Video, R.string.nav_library),
    DOWNLOADS(DownloadsActivity::class.java, Icon.Download, R.string.nav_downloads),
    SETTINGS(SettingsActivity::class.java, Icon.Settings, R.string.nav_settings);

    companion object { fun of(screen: Class<*>) = values().firstOrNull { it.screen == screen } }
}

/** What the screens know of each other: which is behind which, and what the next one opens out of. */
internal object Pages {
    private val open = mutableListOf<WeakReference<MobileActivity>>()
    /** The tab shown last, for the way the next one comes in from. */
    var lastTab: Tab? = null
    /** A picture of a screen whose colours are about to change. */
    var cover: Bitmap? = null

    fun all(): List<MobileActivity> { open.removeAll { it.get() == null }; return open.mapNotNull { it.get() } }
    fun add(a: MobileActivity) { all(); open += WeakReference(a) }
    fun remove(a: MobileActivity) { open.removeAll { it.get() == null || it.get() === a } }

    /** The screen seen behind [a]: the last one shown before it in the same task. */
    fun behind(a: MobileActivity) = all().filter { it !== a && it.taskId == a.taskId && !it.isFinishing && !it.isDestroyed && it.shownAt > 0 }.maxByOrNull { it.shownAt }

    /** Draws every open screen again: colours, language or movement have changed. */
    fun restyle(from: MobileActivity) {
        cover = if (Motion.enabled()) from.picture() else null
        all().forEach { if (!it.isFinishing && !it.isDestroyed) it.recreate() }
    }
}

/** Goes to a main screen; pages open over the current one close. */
fun Activity.openTab(tab: Tab, change: Intent.() -> Unit = {}) {
    startActivity(Intent(this, tab.screen).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT).apply(change))
    still()
    Pages.all().filter { it.mainTab == null && it.taskId == taskId }.forEach { it.leave() }
}

@Suppress("DEPRECATION")
private fun Activity.still() = overridePendingTransition(0, 0)

/**
 * Base for the phone screens: look, window, app lock, and how a screen comes and goes. Main screens ([Tab]) slide in
 * beside each other; every other screen opens out of what was tapped and closes back into it. Screens refresh in
 * [onResumeUnlocked], which is skipped while the lock screen is showing.
 */
open class MobileActivity : Activity() {
    protected lateinit var design: MobileUi
    private var made = ""
    private var updates: UpdateUi? = null
    internal val mainTab: Tab? get() = Tab.of(javaClass)
    internal var shownAt = 0L
        private set
    private var leaving = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase, Config(newBase).language))
    }

    /** What this screen was drawn with; another value means it has to be drawn again. */
    private fun style() = Config(this).let { "${it.language}|${it.look}|${it.shade}|${it.motion}" }

    override fun onCreate(savedInstanceState: Bundle?) {
        val cfg = Config(this)
        made = style()
        Motion.allowed = cfg.motion
        Stremio.keepCopies(this)
        Usage.start(this)
        val dark = Palette.isDark(this, cfg)
        setTheme(when { mainTab != null -> if (dark) R.style.AppTheme else R.style.AppTheme_Light; dark -> R.style.AppTheme_Page; else -> R.style.AppTheme_Light_Page })
        super.onCreate(savedInstanceState)
        // The picture Android shows while the app starts next time.
        if (Build.VERSION.SDK_INT >= 31) splashScreen.setSplashScreenTheme(if (dark) R.style.AppTheme else R.style.AppTheme_Light)
        design = MobileUi(this)
        design.applyWindow()
        Pages.add(this)
        listenForBack()
        if (mainTab == null && savedInstanceState == null) window.decorView.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val r = design.reveal ?: return true
                window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                r.openFrom(origin(r))
                return true
            }
        })
        if (savedInstanceState != null) Pages.cover?.let { old ->
            Pages.cover = null
            window.decorView.post { fadeFrom(old) }
        }
    }

    // --- coming and going -------------------------------------------------------------------------

    /** Where on the screen the tapped thing was, handed over by the screen that opened this one. */
    private fun origin(frame: View): Rect? {
        val r = intent.getIntArrayExtra(FROM)?.takeIf { it.size == 4 } ?: return null
        val at = IntArray(2); frame.getLocationOnScreen(at)
        return Rect(r[0] - at[0], r[1] - at[1], r[2] - at[0], r[3] - at[1])
    }

    private var touched: WeakReference<View>? = null

    /** The thing under the finger that can be pressed: a page it opens grows out of it. */
    private fun pressed(v: View, x: Float, y: Float): View? {
        if (v.visibility != View.VISIBLE) return null
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) {
            val c = v.getChildAt(i)
            val cx = x + v.scrollX - c.left - c.translationX; val cy = y + v.scrollY - c.top - c.translationY
            if (cx >= 0 && cy >= 0 && cx < c.width && cy < c.height) pressed(c, cx, cy)?.let { return it }
        }
        return v.takeIf { it.isClickable }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        Drift.rest(400)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) touched = pressed(window.decorView, e.x, e.y)?.let(::WeakReference)
        return !leaving && super.dispatchTouchEvent(e)
    }

    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        val ours = intent.component?.packageName == packageName
        if (ours) touched?.get()?.takeIf { it.isAttachedToWindow && it.width > 0 }?.let { v ->
            val at = IntArray(2); v.getLocationOnScreen(at)
            intent.putExtra(FROM, intArrayOf(at[0], at[1], at[0] + v.width, at[1] + v.height))
        }
        super.startActivityForResult(intent, requestCode, options)
        if (ours) still()
    }

    /** How much of this screen a page over it hides: it steps back and dims. */
    internal fun recede(part: Float) {
        val v = design.root ?: return
        val s = 1f - 0.06f * part
        v.scaleX = s; v.scaleY = s
        v.alpha = 1f - 0.5f * part
        // On its way it is one picture that moves; behind a page that is open nothing of it is drawn.
        val layer = if (part > 0f && part < 1f) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        if (v.layerType != layer) v.setLayerType(layer, null)
        v.visibility = if (part >= 1f) View.INVISIBLE else View.VISIBLE
        design.ground?.covered = part >= 1f
    }

    internal fun behind() = Pages.behind(this)

    override fun finish() {
        val r = if (::design.isInitialized) design.reveal else null
        if (leaving) return
        if (r == null || shownAt == 0L || !Motion.enabled()) return leave()
        leaving = true
        r.close { leave() }
    }

    /** Closes at once. */
    internal fun leave() {
        leaving = true
        behind()?.recede(0f)
        super.finish(); still()
    }

    internal fun picture(): Bitmap? = runCatching {
        val v = window.decorView
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
    }.getOrNull()

    /** The screen as it was, going away over the new one. */
    private fun fadeFrom(old: Bitmap) {
        val decor = window.decorView as ViewGroup
        val v = ImageView(this).apply { setImageBitmap(old); scaleType = ImageView.ScaleType.FIT_XY }
        decor.addView(v, FrameLayout.LayoutParams(-1, -1))
        Motion.run(Motion.LONG, end = { decor.removeView(v) }) { v.alpha = 1f - it }
    }

    // --- back -------------------------------------------------------------------------------------

    /** For a screen with something of its own to go back from; true when it did. */
    protected open fun onBack(): Boolean = false

    private fun back() {
        val t = mainTab
        when {
            onBack() -> {}
            t == null -> finish()
            // Home keeps running, like any app's first screen; the others lead back to it.
            t == Tab.HOME -> moveTaskToBack(true)
            Pages.all().any { it.mainTab == Tab.HOME && it.taskId == taskId } -> openTab(Tab.HOME)
            else -> leave()
        }
    }

    // For Android 12 and older; newer ones ask [listenForBack].
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = back()

    private fun listenForBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val call = if (Build.VERSION.SDK_INT >= 34) object : OnBackAnimationCallback {
            override fun onBackInvoked() = back()
            override fun onBackProgressed(e: BackEvent) { if (mainTab == null && Motion.enabled()) design.reveal?.drag(e.progress) }
            override fun onBackCancelled() { design.reveal?.release() }
        } else OnBackInvokedCallback { back() }
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, call)
    }

    // --- life -------------------------------------------------------------------------------------

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }

    /** Opening the app always starts the server; moving between its screens does not, so Stop holds while it is in front. */
    override fun onStart() {
        super.onStart()
        if (front++ == 0 && !recreating && !ServerService.active) runCatching { ServerService.start(this) }
    }

    override fun onStop() {
        front--
        recreating = isChangingConfigurations
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!AppLock.requireUnlock(this)) return
        if (made != style()) { recreate(); return }
        val again = shownAt > 0
        shownAt = System.nanoTime()
        recede(0f)
        mainTab?.let { t ->
            val from = Pages.lastTab
            Pages.lastTab = t
            if (from != null && from != t) design.arrive(from, t, slide = again)
        }
        onResumeUnlocked()
        if (mainTab != null) design.showUnread(NoticeCore.unread(Notices.all(this)) > 0)
        design.underTitle?.let { slot -> (updates ?: UpdateUi(this, design).also { updates = it }).showIn(slot) }
    }

    override fun onPause() {
        updates?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        if (::design.isInitialized) design.dismissSheets()
        Pages.remove(this)
        super.onDestroy()
    }

    /** What to tell the user about an error. */
    protected fun Throwable.text(): String = when (this) {
        is Told -> getString(text, *args)
        is java.net.UnknownHostException -> getString(R.string.err_offline)
        else -> message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName
    }

    /** onResume, once the app is unlocked. */
    protected open fun onResumeUnlocked() {}

    private companion object {
        const val FROM = "com.aurel.home.from"
        var front = 0
        var recreating = false
    }
}
