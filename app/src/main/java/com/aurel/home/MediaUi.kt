package com.aurel.home

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Runs [work] off the UI thread and hands the result to [done] on it, unless the screen is already gone. */
fun <T> MobileActivity.background(work: () -> T, done: (Result<T>) -> Unit) {
    Thread {
        val r = runCatching(work)
        runOnUiThread { if (!isFinishing && !isDestroyed) done(r) }
    }.start()
}

/** One call of the media engine; [done] gets the answer or the error to show. */
fun MobileActivity.mediaCall(method: String, path: String, query: Map<String, String> = emptyMap(), body: JSONObject? = null,
                             done: (Result<JSONObject>) -> Unit) =
    background({ MediaHost.call(this, method, path, query, body) }, done)

fun Throwable.text(): String = message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName

/** Posters and artwork from the addons, fetched in the background and kept in memory at the size they are shown. */
object Posters {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).coerceIn(24L shl 20, 64L shl 20).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(6)

    /** [width]: how many pixels wide it is shown. */
    fun load(url: String?, view: ImageView, width: Int = 400) {
        view.tag = url
        view.setImageDrawable(null)
        if (url.isNullOrEmpty() || !url.startsWith("http")) return
        // Rounded, so that nearly equal sizes share one picture.
        val want = (width.coerceIn(80, 1440) + 79) / 80 * 80
        val key = "$want|$url"
        cache.get(key)?.let { view.setImageBitmap(it); return }
        pool.execute {
            if (view.tag != url) return@execute
            val bmp = runCatching { decode(Stremio.get(url, 8_000, 3 shl 20, cache = true), want) }.getOrNull() ?: return@execute
            cache.put(key, bmp)
            view.post {
                if (view.tag != url) return@post
                view.setImageBitmap(bmp)
                if (Motion.enabled() && view.isShown) { view.imageAlpha = 0; Motion.run(Motion.MEDIUM) { view.imageAlpha = (255 * it).toInt() } }
            }
        }
    }

    private fun decode(bytes: ByteArray, want: Int): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        o.inJustDecodeBounds = false; o.inSampleSize = 1
        // Whole pages of them stay on the screen: half the memory, and no difference on a photo.
        o.inPreferredConfig = Bitmap.Config.RGB_565
        while (o.outWidth / (o.inSampleSize * 2) >= want) o.inSampleSize *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: error("Not a picture")
        if (bmp.width <= want * 5 / 4) return bmp
        return Bitmap.createScaledBitmap(bmp, want, (bmp.height.toLong() * want / bmp.width).toInt().coerceAtLeast(1), true)
    }
}

/** A rounded poster slot of [widthDp] by [heightDp] that fills itself from [url]. */
fun MobileUi.poster(url: String?, widthDp: Int, heightDp: Int, showPx: Int = dp(widthDp)): ImageView = ImageView(activity).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP
    background = shape(p.surfaceHighest, Shape.MD)
    outlineProvider = ViewOutlineProvider.BACKGROUND
    clipToOutline = true
    layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp))
    contentDescription = null
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    Posters.load(url, this, showPx)
}

/** 1.5 GB, 820 MB. */
fun sizeText(bytes: Long): String = sizeLabel(bytes)

/** One poster on a shelf or a wall: a title or a library item. */
class GridItem(val title: String, val sub: String?, val poster: String?, val badge: Icon? = null, val badgeText: String? = null,
               /** What a long press opens, and what it is called when read aloud. */
               val more: (() -> Unit)? = null, val onClick: () -> Unit)

/** A poster [w] pixels wide with its title under it. */
fun MobileUi.posterCard(it: GridItem, w: Int, load: Boolean = true): View = column().apply {
    isClickable = true; isFocusable = true
    contentDescription = listOfNotNull(it.title, it.sub, it.badgeText).joinToString(", ")
    role(this, "android.widget.Button"); pressScale(this)
    setOnClickListener { _ -> it.onClick() }
    it.more?.let { m -> setOnLongClickListener { v -> haptic(v, Haptic.Confirm); m(); true } }
    val h = w * 3 / 2
    addView(FrameLayout(activity).apply {
        // Under a poster that is missing or late stands its name.
        if (it.poster.isNullOrEmpty()) addView(text(it.title, TypeStyle.LabelMedium, p.onSurfaceVariant).apply {
            gravity = android.view.Gravity.CENTER; maxLines = 4; background = shape(p.surfaceHighest, Shape.MD)
            setPadding(dp(8), dp(8), dp(8), dp(8)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(w, h))
        else addView(poster(it.poster.takeIf { load }, 1, 1, w), FrameLayout.LayoutParams(w, h))
        foreground = ripple(null, shape(android.graphics.Color.WHITE, Shape.MD)); isDuplicateParentStateEnabled = true
        if (it.badge != null) addView(iconBadge(it.badge, p.primary, p.onPrimary, 26, Shape.SM), FrameLayout.LayoutParams(dp(26), dp(26), android.view.Gravity.TOP or android.view.Gravity.END).apply { topMargin = dp(6); marginEnd = dp(6) })
    }, LinearLayout.LayoutParams(w, h))
    fun line(value: String, style: TypeStyle, color: Int, most: Int) = text(value, style, color).apply { maxLines = most; ellipsize = android.text.TextUtils.TruncateAt.END; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    addView(line(it.title, TypeStyle.LabelMedium, p.onSurface, 2), lp(top = Space.SM))
    it.sub?.let { sub -> addView(line(sub, TypeStyle.LabelSmall, p.onSurfaceVariant, 1), lp(top = 1)) }
}

/** How many posters stand beside each other, and how wide each is: 0 small, 1 middle, 2 large. */
private fun MobileUi.posterFit(): Pair<Int, Int> {
    val gap = dp(Space.MD)
    val want = dp(when (Config(activity).posterSize) { 0 -> 72; 2 -> 148; else -> 98 })
    val columns = maxOf(2, (contentWidth + gap) / (want + gap))
    return columns to (contentWidth - gap * (columns - 1)) / columns
}

/** Rows of posters that can grow at the end. Only the rows about the screen hold their pictures, so it may grow very long. */
class PosterWall(private val ui: MobileUi) {
    val view: LinearLayout = ui.column()
    private class Row(val view: LinearLayout) { val pictures = mutableListOf<Pair<ImageView, String>>(); var on = false }
    private val rows = mutableListOf<Row>()
    private val at = IntArray(2)
    private val moved = { _: Int -> show() }

    init {
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post(::show) }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { ui.scroll?.onScroll(moved) }
            override fun onViewDetachedFromWindow(v: View) { ui.scroll?.offScroll(moved) }
        })
    }

    /** Fetches the pictures of the rows that are near, and lets go of those far away. */
    private fun show() {
        if (!view.isAttachedToWindow || rows.isEmpty()) return
        val screen = view.rootView.height
        view.getLocationInWindow(at)
        for (r in rows) {
            val y = at[1] + r.view.top
            val near = r.view.height > 0 && y < screen * 2 && y + r.view.height > -screen
            // Between near and far nothing changes, or a slow finger would load the same row again and again.
            if (near == r.on || !near && y < screen * 3 && y + r.view.height > -screen * 2) continue
            r.on = near
            for ((v, url) in r.pictures) Posters.load(url.takeIf { near }, v, fit.second)
        }
    }

    private var last: LinearLayout? = null
    private val fit = ui.posterFit()
    var count = 0
        private set

    fun clear() { view.removeAllViews(); rows.clear(); last = null; count = 0 }

    fun set(items: List<GridItem>) { clear(); add(items) }

    fun add(items: List<GridItem>) {
        val (columns, w) = fit
        for (i in items) {
            val row = last?.takeIf { it.childCount < columns } ?: LinearLayout(ui.activity).apply { orientation = LinearLayout.HORIZONTAL }
                .also { last = it; rows += Row(it); view.addView(it, ui.lp(top = Space.LG)) }
            val card = ui.posterCard(i, w, load = false) as LinearLayout
            if (!i.poster.isNullOrEmpty()) ((card.getChildAt(0) as FrameLayout).getChildAt(0) as ImageView).let { v ->
                rows.last().pictures += v to i.poster
                if (rows.last().on) Posters.load(i.poster, v, w)
            }
            row.addView(card, LinearLayout.LayoutParams(w, -2).apply { if (row.childCount > 0) marginStart = ui.dp(Space.MD) })
            count++
        }
    }

    /** Stands in for the first [rows] while they load. */
    fun wait(rows: Int = 3) {
        clear()
        val (columns, w) = fit
        repeat(rows) {
            val row = LinearLayout(ui.activity)
            for (i in 0 until columns) row.addView(Skeleton(ui.activity, ui.p), LinearLayout.LayoutParams(w, w * 3 / 2).apply { if (i > 0) marginStart = ui.dp(Space.MD) })
            view.addView(row, ui.lp(top = Space.LG, bottom = Space.XXL))
        }
    }
}

/** Adds [items] to [parent] as rows of posters: the first [page], and more as asked. */
fun MobileUi.posterGrid(parent: LinearLayout, items: List<GridItem>, page: Int = 90) {
    val wall = PosterWall(this)
    parent.addView(wall.view, lp())
    fun show(from: Int) {
        val rest = items.size - from
        val n = if (rest > page + page / 3) page else rest
        wall.add(items.subList(from, from + n))
        if (n == rest) return
        val more = button(activity.getString(R.string.common_show_more, rest - n), ButtonKind.Tonal, Icon.ChevronDown) {}
        more.setOnClickListener { parent.removeView(more); show(from + n) }
        parent.addView(more, lp(top = Space.LG))
    }
    show(0)
}

private const val SHELF_POSTER = 112

/** Posters side by side, to push along up to the edges of the page. */
fun MobileUi.posterRow(items: List<GridItem>): View = HorizontalScrollView(activity).apply {
    isHorizontalScrollBarEnabled = false
    val line = row().apply { gravity = android.view.Gravity.TOP }
    items.forEachIndexed { i, it -> line.addView(posterCard(it, dp(SHELF_POSTER)), lp(dp(SHELF_POSTER), -2, start = if (i > 0) Space.MD else 0)) }
    addView(line); bleed(this)
}

/** The same row while its titles load, just as tall. */
fun MobileUi.posterRowWait(): View = HorizontalScrollView(activity).apply {
    isHorizontalScrollBarEnabled = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    val line = row()
    repeat(8) { i -> line.addView(Skeleton(activity, p), lp(dp(SHELF_POSTER), dp(SHELF_POSTER * 3 / 2), start = if (i > 0) Space.MD else 0, bottom = 48)) }
    addView(line); bleed(this)
}

/** A line about a title with its small poster in front. */
fun MobileUi.posterLine(poster: String?, title: String, sub: String?, value: String? = null, action: () -> Unit): View {
    val r = listRow(null, title, sub, Trailing.None, value = value, action = action)
    r.view.addView(poster(poster, 36, 54), 0, lp(dp(36), dp(54), end = Space.LG))
    return r.view
}

/** The question asked every time a show is added: which episodes to monitor. [pick] gets the mode's key ([SeriesCore.Monitor]). */
fun MobileUi.chooseMonitor(title: String, subtitle: String? = activity.getString(R.string.series_monitor_ask), pick: (String) -> Unit) {
    val modes = listOf("all" to (R.string.series_mode_all to R.string.series_mode_all_body), "future" to (R.string.series_mode_future to R.string.series_mode_future_body),
        "missing" to (R.string.series_mode_missing to R.string.series_mode_missing_body), "recent" to (R.string.series_mode_recent to R.string.series_mode_recent_body),
        "last" to (R.string.series_mode_last to R.string.series_mode_last_body), "first" to (R.string.series_mode_first to R.string.series_mode_first_body),
        "pilot" to (R.string.series_mode_pilot to R.string.series_mode_pilot_body),
        "none" to (R.string.series_mode_none to R.string.series_mode_none_body))
    choose(title, modes.map { activity.getString(it.second.first) to activity.getString(it.second.second) }, -1, subtitle) { i -> pick(modes[i].first) }
}

/** Asks which title is meant, by searching the addons: [pick] gets the chosen one. */
fun MobileUi.pickTitle(type: String, name: String, pick: (StremioCore.MetaPreview) -> Unit) {
    val screen = activity as MobileActivity
    val s = sheet(activity.getString(R.string.pick_title), activity.getString(R.string.pick_title_body))
    val field = field(s.body, activity.getString(R.string.lib_title), name)
    val results = column()
    fun search() {
        val q = field.value.trim(); if (q.isEmpty()) return
        results.removeAllViews(); results.addView(loading(activity.getString(R.string.discover_searching)))
        screen.mediaCall("GET", "discover/search", mapOf("q" to q, "type" to type)) { r ->
            results.removeAllViews()
            r.onFailure { results.addView(text(it.text(), TypeStyle.BodyMedium, p.error)) }
            r.onSuccess { o ->
                val list = StremioCore.parseMetas(JSONObject().put("metas", o.optJSONArray("results") ?: JSONArray())).filter { OrganizerCore.IMDB.matches(it.id) }.take(20)
                if (list.isEmpty()) { results.addView(text(activity.getString(R.string.discover_nothing, q), TypeStyle.BodyMedium, p.onSurfaceVariant)); return@onSuccess }
                val g = group(results)
                for (m in list) g.item(listRow(null, m.name, m.year?.toString(), Trailing.None) { s.close(); pick(m) }.view)
            }
        }
    }
    field.edit.setSingleLine(); field.edit.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
    field.edit.setOnEditorActionListener { _, _, _ -> search(); true }
    s.body.addView(button(activity.getString(R.string.discover_search), ButtonKind.Tonal, Icon.Search) { search() }, lp(top = Space.SM))
    s.body.addView(results, lp(top = Space.SM))
    s.done(activity.getString(R.string.common_cancel)); s.show()
    search()
}

/** Output of a program or a job, as it is. */
fun MobileUi.logBox(output: String) = text(output, TypeStyle.BodySmall, p.onSurfaceVariant).apply {
    typeface = android.graphics.Typeface.MONOSPACE; textSize = 11.5f; setTextIsSelectable(true)
    textDirection = View.TEXT_DIRECTION_LTR
    background = shape(p.surfaceHighest, Shape.MD)
    setPadding(dp(Space.MD), dp(Space.MD), dp(Space.MD), dp(Space.MD))
}
