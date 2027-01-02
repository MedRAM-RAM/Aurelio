package com.aurel.home

import android.os.Handler
import android.os.Looper
import org.json.JSONObject

/** "Organize everything": what lies anywhere else comes into Aurelio's folders, and every title gets its tidy folder. */
class ArrangeUi(private val screen: MobileActivity, private val design: MobileUi, private val done: () -> Unit) {
    private val ui = Handler(Looper.getMainLooper())
    private fun s(id: Int, vararg args: Any) = screen.getString(id, *args)

    fun show() {
        val sheet = design.sheet(s(R.string.arrange_title), s(R.string.arrange_body))
        val box = design.column(); sheet.body.addView(box)
        box.addView(design.loading(s(R.string.title_loading)))
        var shown = true; var ran = false
        fun load() {
            screen.mediaCall("GET", "library/arrange") { r ->
                if (!shown) return@mediaCall
                box.removeAllViews()
                val o = r.getOrElse { box.addView(design.text(it.text(), TypeStyle.BodyMedium, design.p.error)); return@mediaCall }
                if (o.optBoolean("running")) {
                    ran = true
                    box.addView(design.loading(when (o.optString("step")) {
                        "tidy" -> s(R.string.arrange_tidying)
                        "pictures" -> s(R.string.arrange_pictures) + " " + ltr("${o.optInt("done") + 1}/${o.optInt("total")}")
                        else -> s(R.string.move_progress, o.optInt("done") + 1, o.optInt("total"), o.optString("name"))
                    }))
                    box.addView(design.text(s(R.string.arrange_leave), TypeStyle.BodySmall, design.p.onSurfaceVariant), design.lp(top = Space.SM))
                    ui.postDelayed({ if (shown) load() }, 1000)
                    return@mediaCall
                }
                if (ran) done()
                o.text("error")?.let { box.addView(design.banner(Tone.Warning, Icon.Warning, it).view, design.lp(bottom = Space.SM)) }
                offer(box, o, ran) { ran = true; load() }
            }
        }
        sheet.done(); sheet.onClosed = { shown = false }; sheet.show(); load()
    }

    private fun offer(box: android.widget.LinearLayout, o: JSONObject, ran: Boolean, started: () -> Unit) {
        val found = o.getJSONObject("found"); val others = o.getJSONObject("others")
        val tidy = o.optInt("tidy"); val pictures = o.optInt("pictures")
        if (found.optInt("titles") + others.optInt("titles") + tidy + pictures == 0) {
            box.addView(design.text(s(if (ran) R.string.arrange_done else R.string.arrange_none), TypeStyle.BodyLarge, design.p.onSurfaceVariant)); return
        }
        val on = linkedMapOf("found" to (found.optInt("titles") > 0), "others" to false, "tidy" to (tidy > 0), "pictures" to (pictures > 0))
        var go: UiButton? = null
        val g = design.group(box)
        fun part(key: String, icon: Icon, title: Int, body: String, any: Boolean) { if (any) g.item(design.switchRow(icon, s(title), body, on.getValue(key)) { on[key] = it; go?.isEnabled = on.values.any { v -> v } }.row.view) }
        fun sum(of: JSONObject) = screen.resources.getQuantityString(R.plurals.arrange_titles, of.optInt("titles"), of.optInt("titles")) + " · " + ltr(sizeText(of.optLong("size")))
        part("found", Icon.Phone, R.string.arrange_found, sum(found), found.optInt("titles") > 0)
        part("others", Icon.Server, R.string.arrange_others, sum(others) + "\n" + s(R.string.arrange_others_body), others.optInt("titles") > 0)
        part("tidy", Icon.Layers, R.string.arrange_tidy, screen.resources.getQuantityString(R.plurals.found_files, tidy, tidy), tidy > 0)
        part("pictures", Icon.Image, R.string.arrange_images, screen.resources.getQuantityString(R.plurals.arrange_titles, pictures, pictures), pictures > 0)
        box.addView(design.text(s(R.string.arrange_free, ltr(sizeText(o.optLong("free")))) + "\n" + ltr(o.optString("folder")), TypeStyle.BodySmall, design.p.onSurfaceVariant), design.lp(top = Space.MD))
        go = design.button(s(R.string.arrange_do), ButtonKind.Filled, Icon.Sparkle, large = true) {
            val body = JSONObject(); on.forEach { (k, v) -> body.put(k, v) }
            // What is newly moved is tidied and gets its pictures in the same go.
            design.confirm(s(R.string.arrange_ask), s(if (on["others"] == true) R.string.move_warning else R.string.arrange_undo), s(R.string.arrange_do)) {
                screen.mediaCall("POST", "library/arrange", body = body) { r -> r.onSuccess { started() }.onFailure { design.snackbar(it.text(), long = true) } }
            }
        }.apply { isEnabled = on.values.any { it } }
        box.addView(go, design.lp(top = Space.MD))
    }
}
