package com.aurel.home

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/** Brings movies and shows from another server's folders into Aurelio's own, one or all of them. */
class MoveUi(private val screen: MobileActivity, private val design: MobileUi, private val done: () -> Unit) {
    private val ui = Handler(Looper.getMainLooper())

    /** [only] asks about one title right away (its type and id). */
    fun show(only: Pair<String, String>? = null) {
        val s = design.sheet(screen.getString(R.string.move_title), screen.getString(R.string.move_body))
        val box = design.column(); s.body.addView(box)
        box.addView(design.loading(screen.getString(R.string.title_loading)))
        var shown = true
        var ran = false
        fun load() {
            screen.mediaCall("GET", "library/move") { r ->
                if (!shown) return@mediaCall
                val o = r.getOrNull()
                if (o == null) {
                    box.removeAllViews(); box.addView(design.text(r.exceptionOrNull()?.message.orEmpty(), TypeStyle.BodyMedium, design.p.error))
                    return@mediaCall
                }
                box.removeAllViews()
                if (o.optBoolean("running")) {
                    ran = true
                    box.addView(design.loading(screen.getString(R.string.move_progress, o.optInt("done") + 1, o.optInt("total"), o.optString("name"))))
                    ui.postDelayed({ if (shown) load() }, 1000)
                    return@mediaCall
                }
                if (ran) done()
                o.optString("error").takeIf { it.isNotEmpty() }?.let { box.addView(design.banner(Tone.Warning, Icon.Warning, it).view, design.lp(bottom = Space.SM)) }
                val items = o.objects("items").filter { only == null || it.optString("type") == only.first && it.optString("id") == only.second }
                if (items.isEmpty()) {
                    box.addView(design.text(screen.getString(if (ran) R.string.move_done else R.string.move_none), TypeStyle.BodyMedium, design.p.onSurfaceVariant))
                    return@mediaCall
                }
                if (items.size > 1) box.addView(design.button(screen.getString(R.string.move_all, items.size, ltr(sizeText(items.sumOf { it.optLong("size") }))), ButtonKind.Filled, Icon.Folder, large = true) { move(items) { ran = true; load() } }, design.lp(bottom = Space.MD))
                val g = design.group(box)
                for (i in items) g.item(design.listRow(if (i.optString("type") == "movie") Icon.Video else Icon.Layers, i.optString("name"),
                    listOfNotNull(i.optInt("year").takeIf { it > 0 }?.let { ltr("$it") }, sizeText(i.optLong("size"))).joinToString(" · "), Trailing.None) { move(listOf(i)) { ran = true; load() } }.view)
            }
        }
        s.done(); s.onClosed = { shown = false }; s.show(); load()
    }

    private fun move(items: List<JSONObject>, started: () -> Unit) {
        val what = if (items.size == 1) items[0].optString("name") else screen.resources.getQuantityString(R.plurals.move_titles, items.size, items.size)
        design.confirm(screen.getString(R.string.move_ask, what), screen.getString(R.string.move_warning), screen.getString(R.string.move_do)) {
            val body = JSONObject().put("items", JSONArray(items.map { JSONObject().put("type", it.optString("type")).put("id", it.optString("id")) }))
            screen.mediaCall("POST", "library/move", body = body) { r -> r.onSuccess { started() }.onFailure { design.snackbar(it.message.orEmpty(), long = true) } }
        }
    }
}
