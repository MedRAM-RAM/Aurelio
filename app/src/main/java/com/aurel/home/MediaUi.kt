package com.aurel.home

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.util.LruCache
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.max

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
    /** Behind the screen in everything: a list that moves comes before the pictures that fill it. */
    private val pool = Executors.newFixedThreadPool(4) { work ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); work.run() }, "posters")
    }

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
            // On its way to the graphics chip already, so that no frame waits for it.
            bmp.prepareToDraw()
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

/** A picture that fills its view, with round corners drawn as part of it: cutting them out of every poster on a wall is slow. */
@android.annotation.SuppressLint("ViewConstructor", "AppCompatCustomView")
class PosterView(ctx: android.content.Context, private val radius: Float) : ImageView(ctx) {
    private val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val fit = android.graphics.Matrix()
    private var of: Bitmap? = null

    override fun setImageDrawable(d: android.graphics.drawable.Drawable?) { super.setImageDrawable(d); aim() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); aim() }

    @Suppress("UNNECESSARY_SAFE_CALL")
    private fun aim() {
        val b = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        of = b
        if (b == null || width == 0) { pen?.shader = null; return }
        val s = max(width / b.width.toFloat(), height / b.height.toFloat())
        fit.setScale(s, s); fit.postTranslate((width - b.width * s) / 2, (height - b.height * s) / 2)
        pen.shader = android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply { setLocalMatrix(fit) }
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        if (of == null || pen.shader == null) return
        pen.alpha = imageAlpha
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, pen)
    }
}

/** A rounded poster slot of [widthDp] by [heightDp] that fills itself from [url]. */
fun MobileUi.poster(url: String?, widthDp: Int, heightDp: Int, showPx: Int = dp(widthDp)): ImageView = PosterView(activity, dpf(Shape.MD.toFloat())).apply {
    background = shape(p.surfaceHighest, Shape.MD)
    layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp))
    contentDescription = null
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    Posters.load(url, this, showPx)
}

/** 1.5 GB, 820 MB. */
fun sizeText(bytes: Long): String = sizeLabel(bytes)

/** One poster on a shelf or a wall: a title or a library item. */
class GridItem(val title: String, val sub: String?, val poster: String?, var badge: Icon? = null, val badgeText: String? = null,
               /** What a long press opens, and what it is called when read aloud. */
               val more: (() -> Unit)? = null,
               /** What the plus on the poster does; it calls back with whether the title was added, and later if that was undone. */
               var add: (((Boolean) -> Unit) -> Unit)? = null,
               /** Marks on the poster: it is followed; it was watched (2: all that is out, 1: some of it). */
               var followed: Boolean = false, val seen: Int = 0, val onClick: () -> Unit)

/** A poster [w] pixels wide with its title under it. */
fun MobileUi.posterCard(it: GridItem, w: Int, load: Boolean = true): View = column().apply {
    isClickable = true; isFocusable = true
    contentDescription = listOfNotNull(it.title, it.sub, it.badgeText, activity.getString(R.string.mark_followed).takeIf { _ -> it.followed },
        activity.getString(if (it.seen == 2) R.string.ep_watched else R.string.mark_begun).takeIf { _ -> it.seen > 0 }).joinToString(", ")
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
        // Drawn straight on the picture: followed at the top end, in the library at the top start, watched dims it.
        fun mark(i: Icon, corner: Int) = addView(icon(i, android.graphics.Color.WHITE, 20).apply { elevation = dpf(1f) },
            FrameLayout.LayoutParams(dp(20), dp(20), corner).apply { setMargins(dp(6), dp(6), dp(6), dp(6)); marginStart = dp(6); marginEnd = dp(6) })
        if (it.seen == 2) addView(View(activity).apply { background = shape(0x8C000000.toInt(), Shape.MD) }, FrameLayout.LayoutParams(w, h))
        if (it.followed || it.badge != null || it.seen > 0) addView(View(activity).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x99000000.toInt(), 0, 0, 0x99000000.toInt()))
        }, FrameLayout.LayoutParams(w, h))
        if (it.followed) mark(Icon.Bookmarked, android.view.Gravity.TOP or android.view.Gravity.END)
        it.badge?.takeIf { b -> b != Icon.Bookmark }?.let { mark(Icon.Folder, android.view.Gravity.TOP or android.view.Gravity.START) }
        if (it.seen > 0) mark(if (it.seen == 2) Icon.Check else Icon.Eye, android.view.Gravity.BOTTOM or android.view.Gravity.START)
        if (it.add != null && w >= dp(90)) addView(plusOn(it), FrameLayout.LayoutParams(dp(48), dp(48), android.view.Gravity.BOTTOM or android.view.Gravity.END))
    }, LinearLayout.LayoutParams(w, h))
    fun line(value: String, style: TypeStyle, color: Int, most: Int) = text(value, style, color).apply { maxLines = most; ellipsize = android.text.TextUtils.TruncateAt.END; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    addView(line(it.title, TypeStyle.LabelMedium, p.onSurface, 2), lp(top = Space.SM))
    it.sub?.let { sub -> addView(line(sub, TypeStyle.LabelSmall, p.onSurfaceVariant, 1), lp(top = 1)) }
}

/** The plus in the corner of a poster. Once the title is added it is a check mark in the same place, and the poster stays where it is. */
private fun MobileUi.plusOn(item: GridItem): View {
    val face = FrameLayout(activity); val hold = FrameLayout(activity)
    fun paint(on: Boolean) {
        face.background = oval(if (on) p.primary else 0xB3000000.toInt())
        face.removeAllViews()
        face.addView(icon(if (on) Icon.Check else Icon.Plus, if (on) p.onPrimary else android.graphics.Color.WHITE, 18), FrameLayout.LayoutParams(dp(18), dp(18), android.view.Gravity.CENTER))
        hold.contentDescription = activity.getString(if (on) R.string.series_now_monitoring else R.string.add_what, item.title)
        hold.isClickable = !on
    }
    paint(false)
    hold.addView(face, FrameLayout.LayoutParams(dp(32), dp(32), android.view.Gravity.BOTTOM or android.view.Gravity.END).apply { bottomMargin = dp(6); marginEnd = dp(6) })
    hold.isFocusable = true; role(hold, "android.widget.Button"); pressScale(hold)
    val add = item.add
    hold.setOnClickListener { v ->
        haptic(v, Haptic.Confirm)
        // Cards are let go and made again while one scrolls: the item remembers it too.
        add?.invoke { on -> item.followed = on; item.add = if (on) null else add; paint(on) }
    }
    return hold
}

/** How many posters stand beside each other, and how wide each is: 0 small, 1 middle, 2 large. */
private fun MobileUi.posterFit(): Pair<Int, Int> {
    val gap = dp(Space.MD)
    val want = dp(when (Config(activity).posterSize) { 0 -> 72; 2 -> 148; else -> 98 })
    val columns = maxOf(2, (contentWidth + gap) / (want + gap))
    return columns to (contentWidth - gap * (columns - 1)) / columns
}

/** How tall a poster [w] wide is with its words, however long they are: places can be kept for cards that are not made yet. */
private fun MobileUi.cardHeight(w: Int): Int {
    val probe = posterCard(GridItem("A\nA", "A", null) {}, w, load = false)
    probe.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    return probe.measuredHeight
}

/**
 * Rows of posters that can grow at the end. Every row has its place from the start, but only those about the screen
 * have their cards: a wall of a thousand titles moves like one of twenty.
 */
open class Wall<T>(private val ui: MobileUi, private val columns: Int, private val width: Int, private val tall: Int, private val gap: Int, private val make: (T) -> View) {
    val view: LinearLayout = ui.column()
    private class Row<T>(val view: LinearLayout) { val items = mutableListOf<T>() }
    private val rows = mutableListOf<Row<T>>()
    private val at = IntArray(2)
    private val moved = { _: Int -> show() }
    private val again = Runnable(::show)
    var count = 0
        private set

    init {
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post(::show) }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { ui.scroll?.onScroll(moved) }
            override fun onViewDetachedFromWindow(v: View) { ui.scroll?.offScroll(moved); v.removeCallbacks(again) }
        })
    }

    /** Makes the cards of the rows that are near, and lets go of those far away. */
    private fun show() {
        if (!view.isAttachedToWindow || rows.isEmpty()) return
        val screen = view.rootView.height
        view.getLocationInWindow(at)
        var ahead = 1
        var left = false
        for (r in rows) {
            if (r.view.height == 0) continue
            val y = at[1] + r.view.top; val end = y + r.view.height
            val seen = y < screen && end > 0
            // Between near and far nothing changes, or a slow finger would make the same row again and again.
            if (y > screen * 3 || end < -screen * 2) { if (r.view.childCount > 0) r.view.removeAllViews() }
            else if (y < screen * 2 && end > -screen && r.view.childCount < r.items.size) {
                // What is seen at once; of the rest one row for each frame, so that none takes long.
                if (seen) fill(r) else if (ahead > 0) { ahead--; fill(r) } else left = true
            }
        }
        view.removeCallbacks(again)
        if (left) view.postOnAnimation(again)
    }

    private fun fill(r: Row<T>) {
        for (i in r.view.childCount until r.items.size)
            r.view.addView(make(r.items[i]), LinearLayout.LayoutParams(width, -2).apply { if (i > 0) marginStart = ui.dp(Space.MD) })
    }

    fun clear() { view.removeAllViews(); rows.clear(); count = 0 }

    fun set(items: List<T>) { clear(); add(items) }

    fun add(items: List<T>) {
        for (i in items) {
            val row = rows.lastOrNull()?.takeIf { it.items.size < columns } ?: Row<T>(LinearLayout(ui.activity).apply { orientation = LinearLayout.HORIZONTAL })
                .also { rows += it; view.addView(it.view, ui.lp(h = tall, top = gap)) }
            row.items += i
            count++
        }
        view.post(::show)
    }

    /** Stands in for the first [rows] while they load. */
    fun wait(rows: Int = 3) {
        clear()
        repeat(rows) {
            val row = LinearLayout(ui.activity)
            for (i in 0 until columns) row.addView(Skeleton(ui.activity, ui.p), LinearLayout.LayoutParams(width, width * 3 / 2).apply { if (i > 0) marginStart = ui.dp(Space.MD) })
            view.addView(row, ui.lp(h = tall, top = gap))
        }
    }
}

class PosterWall private constructor(ui: MobileUi, columns: Int, w: Int) : Wall<GridItem>(ui, columns, w, ui.cardHeight(w), Space.LG, { ui.posterCard(it, w) }) {
    private constructor(ui: MobileUi, fit: Pair<Int, Int>) : this(ui, fit.first, fit.second)
    constructor(ui: MobileUi) : this(ui, ui.posterFit())
}

/** Adds [items] to [parent] as rows of posters. */
fun MobileUi.posterGrid(parent: LinearLayout, items: List<GridItem>) = parent.addView(PosterWall(this).apply { add(items) }.view, lp())

private const val SHELF_POSTER = 112

/** Posters side by side, to push along up to the edges of the page. The first ones are there at once, the others as they come near. */
fun MobileUi.posterRow(items: List<GridItem>): View {
    val w = dp(SHELF_POSTER); val tall = cardHeight(w)
    val line = row().apply { gravity = android.view.Gravity.TOP }
    val places = items.mapIndexed { i, _ -> FrameLayout(activity).also { line.addView(it, lp(w, tall, start = if (i > 0) Space.MD else 0)) } }
    fun fill(i: Int) { if (places[i].childCount == 0) places[i].addView(posterCard(items[i], w), FrameLayout.LayoutParams(-1, -2)) }
    val first = minOf(items.size, contentWidth / (w + dp(Space.MD)) + 1)
    for (i in 0 until first) fill(i)
    val strip = object : HorizontalScrollView(activity) {
        fun near() { for (i in places.indices) if (places[i].width > 0 && places[i].left - scrollX < width * 3 / 2 && places[i].right - scrollX > -width / 2) fill(i) }
        override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); Drift.rest(250); near() }
    }
    strip.isHorizontalScrollBarEnabled = false
    strip.addView(line); bleed(strip)
    // The rest once the page stands still.
    strip.postDelayed({ if (strip.isAttachedToWindow) strip.near() }, Motion.APPEAR + 60)
    return strip
}

/** The same row while its titles load, just as tall. */
fun MobileUi.posterRowWait(): View = HorizontalScrollView(activity).apply {
    isHorizontalScrollBarEnabled = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    val line = row()
    repeat(8) { i -> line.addView(Skeleton(activity, p), lp(dp(SHELF_POSTER), dp(SHELF_POSTER * 3 / 2), start = if (i > 0) Space.MD else 0)) }
    line.gravity = android.view.Gravity.TOP
    addView(line, FrameLayout.LayoutParams(-2, cardHeight(dp(SHELF_POSTER)))); bleed(this)
}

/** One title of the Library as a line: what it is, how it stands, and how much of it is here. */
class TitleItem(val name: String, val about: String, val icon: Icon?, val state: String, val tone: Tone?, val poster: String?,
                /** How much of a show is here; null draws no bar. */
                val part: Float? = null, val alive: Boolean = false,
                /** At the end of the line: how long it still takes. */
                val value: String? = null, val more: (() -> Unit)? = null, val onClick: () -> Unit)

private const val LINE_POSTER = 58

private fun MobileUi.titleLine(it: TitleItem, load: Boolean = true): View = row().apply {
    fun line(value: String, style: TypeStyle, color: Int, most: Int = 1) = text(value, style, color).apply { maxLines = most; ellipsize = android.text.TextUtils.TruncateAt.END }
    setPadding(0, dp(Space.SM), 0, dp(Space.SM))
    addView(poster(it.poster.takeIf { load }, LINE_POSTER, LINE_POSTER * 3 / 2), lp(dp(LINE_POSTER), dp(LINE_POSTER * 3 / 2), end = Space.LG))
    val words = column()
    words.addView(line(it.name, TypeStyle.TitleMedium, p.onSurface))
    if (it.about.isNotEmpty()) words.addView(line(it.about, TypeStyle.BodySmall, p.onSurfaceVariant), lp(top = 1))
    val color = it.tone?.let(::accentOf) ?: p.onSurfaceVariant
    val state = row()
    it.icon?.let { i -> state.addView(icon(i, color, 16), lp(dp(16), dp(16), end = Space.SM)) }
    state.addView(line(it.state, TypeStyle.BodyMedium, color), lp(0, -2, 1f))
    it.value?.let { v -> state.addView(line(v, TypeStyle.LabelMedium, p.onSurface), lp(-2, -2, start = Space.SM)) }
    words.addView(state, lp(top = Space.XS))
    it.part?.let { f -> words.addView(FlowBar(activity, p, 4f).apply { alive = it.alive; fraction = f; if (f >= 1f) lit = p.success }, lp(top = Space.XS)) }
    addView(words, lp(0, -2, 1f))
    background = ripple(null, shape(android.graphics.Color.WHITE, Shape.MD))
    contentDescription = listOfNotNull(it.name, it.about.ifEmpty { null }, it.state, it.value).joinToString(", ")
    words.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    isClickable = true; isFocusable = true; role(this, "android.widget.Button")
    setOnClickListener { _ -> it.onClick() }
    it.more?.let { m -> setOnLongClickListener { v -> haptic(v, Haptic.Confirm); m(); true } }
}

/** Adds [items] to [parent] as lines, as many beside each other as the page has room for. */
fun MobileUi.titleLines(parent: LinearLayout, items: List<TitleItem>) {
    val columns = (contentWidth / dp(420)).coerceIn(1, 2)
    val w = (contentWidth - dp(Space.MD) * (columns - 1)) / columns
    val probe = titleLine(TitleItem("A", "A", Icon.Check, "A", null, null, 0f, value = "A") {}, load = false)
    probe.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    parent.addView(Wall<TitleItem>(this, columns, w, probe.measuredHeight, 0) { titleLine(it) }.apply { add(items) }.view, lp())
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

/**
 * Asks which title is meant, by searching the addons and lists: [pick] gets the chosen one. [about] says which file it is for;
 * [kinds]: it may also be of the other kind. [more] are other answers than a title, each closing the sheet.
 */
fun MobileUi.pickTitle(type: String, name: String, about: String? = null, kinds: Boolean = false, more: List<Pair<String, () -> Unit>> = emptyList(), pick: (StremioCore.MetaPreview) -> Unit) {
    val screen = activity as MobileActivity
    val s = sheet(activity.getString(R.string.pick_title), about ?: activity.getString(R.string.pick_title_body))
    val results = column()
    var kind = type
    lateinit var find: () -> Unit
    if (kinds) s.body.addView(segmented(listOf(R.string.discover_movie, R.string.discover_show).map(activity::getString), if (type == "series") 1 else 0) { kind = if (it == 1) "series" else "movie"; find() }.view, lp(top = Space.SM))
    val field = field(s.body, activity.getString(R.string.lib_title), name)
    var asked = 0
    fun search() {
        val q = field.value.trim(); if (q.isEmpty()) return
        val mine = ++asked
        results.removeAllViews(); results.addView(loading(activity.getString(R.string.discover_searching)))
        screen.mediaCall("GET", "discover/search", mapOf("q" to q, "type" to kind)) { r ->
            if (mine != asked) return@mediaCall
            results.removeAllViews()
            r.onFailure { results.addView(text(it.text(), TypeStyle.BodyMedium, p.error)) }
            r.onSuccess { o ->
                val list = StremioCore.parseMetas(JSONObject().put("metas", o.optJSONArray("results") ?: JSONArray())).filter { OrganizerCore.IMDB.matches(it.id) }.take(20)
                if (list.isEmpty()) { results.addView(text(activity.getString(R.string.discover_nothing, q), TypeStyle.BodyMedium, p.onSurfaceVariant)); return@onSuccess }
                val g = group(results)
                for (m in list) g.item(posterLine(m.poster ?: LibraryIndex.poster(m.id), m.name, m.year?.toString()) { s.close(); pick(m.copy(type = kind)) })
            }
        }
    }
    field.edit.setSingleLine(); field.edit.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
    field.edit.setOnEditorActionListener { _, _, _ -> search(); true }
    find = ::search
    s.body.addView(button(activity.getString(R.string.discover_search), ButtonKind.Tonal, Icon.Search) { search() }, lp(top = Space.SM))
    s.body.addView(results, lp(top = Space.SM))
    for ((label, action) in more) s.body.addView(button(label, ButtonKind.Text) { s.close(); action() }, lp(-2, -2, top = Space.XS))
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

/**
 * The user says what a file is: movie or show, picked from a search or typed. [guess] fills it in; [numbered]: a season and an
 * episode are asked for. [more] adds to the sheet, [done] gets the answer as the API takes it.
 */
fun MobileUi.identitySheet(title: String, about: String, guess: JSONObject?, save: String, numbered: Boolean = true, more: (MobileUi.Sheet) -> Unit = {}, done: (JSONObject) -> Unit) {
    fun s(id: Int) = activity.getString(id)
    fun number(key: String) = guess?.optInt(key, -1)?.takeIf { it >= 0 }?.toString().orEmpty()
    val sheet = sheet(title, about)
    var series = guess?.optString("type") == "series"
    var nameOf: () -> String = { "" }
    var fill: (StremioCore.MetaPreview) -> Unit = {}
    val seasonRow = row()
    fun places() { seasonRow.visibility = if (series && numbered) View.VISIBLE else View.GONE }
    sheet.body.addView(segmented(listOf(s(R.string.discover_movie), s(R.string.discover_show)), if (series) 1 else 0) { series = it == 1; places() }.view, lp(top = Space.MD))
    sheet.body.addView(button(s(R.string.pick_title), ButtonKind.Tonal, Icon.Search) { pickTitle(if (series) "series" else "movie", nameOf()) { m -> fill(m) } }, lp(top = Space.MD))
    val name = field(sheet.body, s(R.string.lib_title), guess?.optString("name").orEmpty())
    val year = field(sheet.body, s(R.string.lib_year), guess?.optInt("year", 0)?.takeIf { it > 0 }?.toString().orEmpty(), numeric = true)
    val imdb = field(sheet.body, s(R.string.lib_imdb), guess?.text("imdb").orEmpty(), hint = "tt0133093")
    nameOf = { name.value }
    fill = { m -> name.edit.setText(m.name); year.edit.setText(m.year?.toString().orEmpty()); imdb.edit.setText(m.id) }
    val episodes = guess?.optJSONArray("episodes")?.optInt(0, -1)?.takeIf { it >= 0 }?.toString() ?: number("episode")
    val season = field(seasonRow, s(R.string.title_season_label), number("season"), numeric = true)
    val episode = field(seasonRow, s(R.string.lib_episode), episodes, numeric = true)
    season.view.layoutParams = lp(0, -2, 1f, top = Space.LG, end = Space.SM)
    episode.view.layoutParams = lp(0, -2, 1f, top = Space.LG)
    sheet.body.addView(seasonRow); places()
    more(sheet)
    sheet.actions(save) {
        name.error(null)
        if (name.value.isBlank()) { name.error(s(R.string.lib_title_missing)); return@actions false }
        if (series && numbered && (season.value.toIntOrNull() == null || episode.value.toIntOrNull() == null)) { episode.error(s(R.string.found_numbers)); return@actions false }
        done(JSONObject().put("type", if (series) "series" else "movie").put("name", name.value.trim()).put("year", year.value.toIntOrNull() ?: 0).put("imdb", imdb.value.trim())
            .put("season", season.value.toIntOrNull() ?: -1).put("episode", episode.value.toIntOrNull() ?: -1))
        true
    }
    sheet.show()
}

/** Who plays in a title, face by face, to push along. */
fun MobileUi.faces(people: List<JSONObject>): View {
    val line = row().apply { gravity = android.view.Gravity.TOP }
    people.forEachIndexed { i, o ->
        line.addView(column().apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            val role = o.text("role")
            contentDescription = listOfNotNull(o.optString("name"), role).joinToString(", ")
            isFocusable = true
            addView(FrameLayout(activity).apply {
                background = oval(p.surfaceHighest)
                addView(icon(Icon.Mic, p.onSurfaceVariant, 24).apply { visibility = if (o.text("photo") == null) View.VISIBLE else View.GONE }, FrameLayout.LayoutParams(dp(24), dp(24), android.view.Gravity.CENTER))
                addView(PosterView(activity, dpf(36f)).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; Posters.load(o.text("photo"), this, dp(72)) }, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(dp(72), dp(72)))
            fun words(t: String, style: TypeStyle, color: Int, most: Int) = text(t, style, color).apply { gravity = android.view.Gravity.CENTER; maxLines = most; ellipsize = android.text.TextUtils.TruncateAt.END; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            addView(words(o.optString("name"), TypeStyle.LabelMedium, p.onSurface, 2), lp(top = Space.SM))
            role?.let { addView(words(it, TypeStyle.LabelSmall, p.onSurfaceVariant, 2), lp(top = 1)) }
        }, lp(dp(88), -2, start = if (i > 0) Space.SM else 0))
    }
    return HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(line); bleed(this) }
}
