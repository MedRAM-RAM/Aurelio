package com.aurel.home

import android.view.View
import com.aurel.home.ReleaseViewCore.Facet
import com.aurel.home.ReleaseViewCore.Order
import org.json.JSONObject
import java.util.Locale

/**
 * The chips over a search by hand ([ReleaseViewCore]) and the releases under them. [draw] fills the box with the places of
 * the releases left, in their order; [ordered] says the user chose that order.
 */
class ReleaseFilters(private val design: MobileUi, streams: List<JSONObject>, parent: android.widget.LinearLayout,
                     private val draw: (box: android.widget.LinearLayout, shown: List<Int>, ordered: Boolean) -> Unit) {
    private val activity = design.activity
    private val known = (AnimeCore.GROUPS.keys + PickCore.MOVIE_GROUPS + PickCore.SHOW_GROUPS).distinct()
    private val releases = streams.mapIndexedNotNull { i, o -> StremioCore.streamFromJson(o)?.let { ReleaseViewCore.read(i, it, known) } }
    private val picked = LinkedHashMap<Facet, String>()
    private var order = Order.BEST
    private val bar = design.column()
    private val box = design.column()

    init {
        parent.addView(bar, design.lp(bottom = Space.SM)); parent.addView(box)
        fill()
    }

    private fun str(id: Int, vararg args: Any) = activity.getString(id, *args)

    private fun fill() {
        bar.removeAllViews(); box.removeAllViews()
        val chips = mutableListOf<View>()
        chips += design.chip(if (order == Order.BEST) str(R.string.filter_sort) else orderName(order), Icon.Tune, order != Order.BEST) {
            design.choose(str(R.string.filter_sort), Order.values().map { orderName(it) to null }, order.ordinal) { order = Order.values()[it]; fill() }
        }
        for (f in Facet.values()) {
            val now = picked[f]
            if (now == null && !ReleaseViewCore.worth(releases, f)) continue
            // A language alone would not say whether it is spoken or written.
            val label = now?.let { if (f == Facet.AUDIO || f == Facet.SUBTITLES) str(R.string.filter_of, str(title(f)), name(f, it)) else name(f, it) }
            chips += design.chip(label ?: str(title(f)), on = now != null) {
                val options = ReleaseViewCore.options(releases, picked, f)
                val labels = listOf(str(R.string.filter_all) to null as String?) + options.map { (v, n) -> name(f, v) to n.toString() }
                design.choose(str(title(f)), labels, options.indexOfFirst { it.first == now } + 1) { i ->
                    if (i == 0) picked.remove(f) else picked[f] = options[i - 1].first
                    fill()
                }
            }
        }
        if (picked.isNotEmpty() || order != Order.BEST) chips += design.chip(str(R.string.discover_reset), Icon.Close) { picked.clear(); order = Order.BEST; fill() }
        bar.addView(design.strip(chips))

        val shown = ReleaseViewCore.view(releases, picked, order)
        if (shown.isEmpty()) box.addView(design.text(str(R.string.filter_none), TypeStyle.BodyMedium, design.p.onSurfaceVariant), design.lp(top = Space.SM))
        // Hundreds of rows would take long to draw.
        else if (shown.size > MOST || picked.isNotEmpty()) box.addView(design.text(str(R.string.filter_shown, minOf(shown.size, MOST), releases.size), TypeStyle.BodySmall, design.p.onSurfaceVariant), design.lp(bottom = Space.SM))
        draw(box, shown.take(MOST).map { it.index }, order != Order.BEST)
    }

    private fun title(f: Facet) = when (f) {
        Facet.QUALITY -> R.string.filter_quality; Facet.SIZE -> R.string.filter_size; Facet.CODEC -> R.string.filter_codec; Facet.SOURCE -> R.string.filter_source
        Facet.GROUP -> R.string.filter_group; Facet.SITE -> R.string.filter_site; Facet.SUBTITLES -> R.string.filter_subs; Facet.AUDIO -> R.string.filter_audio
        Facet.HDR -> R.string.filter_hdr; Facet.ADDON -> R.string.filter_addon
    }

    private fun orderName(o: Order) = str(when (o) {
        Order.BEST -> R.string.filter_sort_best; Order.SEEDERS -> R.string.filter_sort_seeders; Order.LARGEST -> R.string.filter_sort_largest
        Order.SMALLEST -> R.string.filter_sort_smallest; Order.QUALITY -> R.string.filter_sort_quality
    })

    private fun name(f: Facet, value: String): String = when (f) {
        Facet.QUALITY -> when (value) { "2160" -> "4K"; "0" -> str(R.string.pick_res_unknown); else -> ltr("${value}p") }
        Facet.SIZE -> sizeName(value.toInt())
        Facet.CODEC -> when (value) { PickCore.HEVC -> "H.265"; PickCore.AV1 -> "AV1"; PickCore.AVC -> "H.264"; else -> str(R.string.pick_codec_other) }
        Facet.SUBTITLES -> if (value == ReleaseViewCore.MULTI) str(R.string.filter_multi_subs) else language(value)
        Facet.AUDIO -> when (value) { ReleaseViewCore.DUAL -> str(R.string.filter_dual); ReleaseViewCore.MULTI -> str(R.string.filter_multi_audio); ReleaseViewCore.DUB -> str(R.string.filter_dubbed); else -> language(value) }
        else -> ltr(value)
    }

    private fun sizeName(step: Int): String {
        val steps = ReleaseViewCore.SIZE_STEPS
        fun size(mb: Int) = sizeLabel(mb * (1L shl 20))
        return when (step) {
            0 -> str(R.string.filter_size_under, size(steps.first()))
            steps.size -> str(R.string.filter_size_over, size(steps.last()))
            else -> ltr("${DownloadsCore.sizeText(steps[step - 1] * (1L shl 20))} – ${DownloadsCore.sizeText(steps[step] * (1L shl 20))}")
        }
    }

    private fun language(code: String): String {
        val here = activity.resources.configuration.locales[0]
        return Locale.forLanguageTag(code).getDisplayLanguage(here).replaceFirstChar { it.titlecase(here) }
    }

    private companion object { const val MOST = 80 }
}
