package com.aurel.home

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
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

/** Posters and artwork from the addons, fetched in the background and kept in memory. */
object Posters {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)

    private val featured = Executors.newFixedThreadPool(2)

    fun load(url: String?, view: ImageView, wide: Boolean = false, ready: (() -> Unit)? = null) {
        view.tag = url
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return
        val key=if(wide) "wide:$url" else url
        fun show(bmp: Bitmap) {
            if (view.tag != url) return
            view.setImageBitmap(bmp)
            ready?.invoke()
        }
        cache.get(key)?.let { show(it); return }
        val executor=if(wide) featured else pool
        executor.execute {
            if ((view.context as? android.app.Activity)?.isDestroyed == true) return@execute
            val bmp = cache.get(key) ?: runCatching {
                val bytes = Stremio.get(url, 8_000, 3 shl 20)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                val limit=if(wide) 1600 else 520
                while (maxOf(bounds.outWidth,bounds.outHeight) / sample > limit) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull() ?: return@execute
            cache.put(key, bmp)
            view.post {
                if (view.tag == url) {
                    show(bmp)
                    if (Motion.enabled()) { view.alpha = .25f; view.animate().alpha(1f).setDuration(240).start() }
                }
            }
        }
    }
}

/** A rounded poster slot of [widthDp] by [heightDp] that fills itself from [url]. */
fun MobileUi.poster(url: String?, widthDp: Int, heightDp: Int): ImageView = ImageView(activity).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP
    background = shape(p.surfaceHigh, Shape.MD)
    setImageDrawable(IconDrawable(Icon.Video, p.alpha(p.onSurfaceVariant,0.22f), dp(24)))
    scaleType = ImageView.ScaleType.CENTER
    outlineProvider = ViewOutlineProvider.BACKGROUND
    clipToOutline = true
    layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp))
    contentDescription = null
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    Posters.load(url, this) { scaleType = ImageView.ScaleType.CENTER_CROP }
}

/** 1.5 GB, 820 MB. */
fun sizeText(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1073741824.0)
    bytes >= 1L shl 20 -> String.format(java.util.Locale.ROOT, "%d MB", bytes shr 20)
    else -> "$bytes B"
}

/** One poster in a grid: a title or a library item. */
class GridItem(val title: String, val sub: String?, val poster: String?, val onClick: () -> Unit)

/** Adds [items] to [parent] as rows of [columns] posters, each with its title under it. */
fun MobileUi.posterGrid(parent: LinearLayout, items: List<GridItem>, columns: Int = 3) {
    val total = dp(minOf(activity.resources.configuration.screenWidthDp,720) - Space.GUTTER * 2)
    val count = when {
        largeFont || total < dp(290) -> 2
        total >= dp(635) -> 5
        total >= dp(475) -> 4
        else -> columns
    }
    val gap = dp(12)
    val cell = (total - gap * (count - 1)) / count
    items.chunked(count).forEach { chunk ->
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until count) {
            val it = chunk.getOrNull(i)
            val lpCell = LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = gap }
            if (it == null) { row.addView(View(activity), lpCell); continue }
            val box = column().apply {
                isClickable = true; isFocusable = true
                pressScale(this,0.965f)
                contentDescription = listOfNotNull(it.title,it.sub).joinToString(", ")
                role(this, "android.widget.Button")
                setOnClickListener { _ -> it.onClick() }
            }
            val art = poster(it.poster, 1, 1).apply { layoutParams = LinearLayout.LayoutParams(-1, cell * 3 / 2) }
            box.addView(art)
            box.addView(text(it.title, TypeStyle.LabelMedium).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, lp(top = Space.XS))
            it.sub?.let { sub -> box.addView(text(sub, TypeStyle.BodySmall, p.onSurfaceVariant).apply { maxLines = 1; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }) }
            row.addView(box, lpCell)
        }
        parent.addView(row, lp(top = 16))
    }
}

/** The question asked every time a show is added: which episodes to monitor. [pick] gets the mode's key ("all", "future", "missing", "first", "none"). */
fun MobileUi.chooseMonitor(title: String, subtitle: String? = activity.getString(R.string.series_monitor_ask), pick: (String) -> Unit) {
    val modes = listOf("all" to (R.string.series_mode_all to R.string.series_mode_all_body), "future" to (R.string.series_mode_future to R.string.series_mode_future_body),
        "missing" to (R.string.series_mode_missing to R.string.series_mode_missing_body), "first" to (R.string.series_mode_first to R.string.series_mode_first_body),
        "none" to (R.string.series_mode_none to R.string.series_mode_none_body))
    choose(title, modes.map { activity.getString(it.second.first) to activity.getString(it.second.second) }, -1, subtitle) { i -> pick(modes[i].first) }
}
