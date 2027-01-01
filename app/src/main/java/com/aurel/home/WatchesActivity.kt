package com.aurel.home

import android.os.Bundle
import android.widget.LinearLayout
import org.json.JSONObject

/** What was watched and how long it is still kept, and what was deleted. */
class WatchesActivity : MobileActivity() {
    private lateinit var content: LinearLayout
    private var part = 0
    private var watches: JSONObject? = null
    private var deleted: JSONObject? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        part = savedInstanceState?.getInt("part") ?: 0
        val page = design.page(null, getString(R.string.watches_title), back = true)
        page.addView(design.segmented(listOf(getString(R.string.watches_watched), getString(R.string.watches_deleted)), part) { part = it; draw() }.view, design.lp(bottom = Space.MD))
        content = design.column(); page.addView(content)
        content.addView(design.loading(getString(R.string.title_loading)))
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("part", part) }

    override fun onResumeUnlocked() {
        mediaCall("GET", "library/watches") { r -> r.onSuccess { watches = it; draw() }.onFailure { design.snackbar(it.text(), long = true) } }
        mediaCall("GET", "library/deleted") { r -> r.onSuccess { deleted = it; draw() } }
    }

    private fun draw() {
        content.removeAllViews()
        if (part == 0) drawWatched(watches ?: return) else drawDeleted(deleted ?: return)
    }

    private fun name(o: JSONObject): String {
        val name = o.optString("name").ifEmpty { o.optString("id") }
        return if (o.isNull("season")) name else "$name ${episodeCode(o.optInt("season"), o.optInt("episode"))}"
    }

    private fun day(at: Long) = if (at > 0) utcDay(at) else null

    private fun row(group: MobileUi.GroupLayout, o: JSONObject, detail: String, value: String? = null) =
        group.item(design.listRow(if (o.optString("type") == "movie") Icon.Video else Icon.Layers, name(o), detail, Trailing.None, value = value) {
            openTitle(o.optString("type"), o.optString("id"), o.optString("name"), o.optInt("year"), LibraryIndex.poster(o.optString("id")))
        }.view)

    private fun drawWatched(o: JSONObject) {
        val movieDays = o.optInt("movieDays"); val episodeDays = o.optInt("episodeDays")
        if (movieDays == 0 && episodeDays == 0) content.addView(design.banner(Tone.Primary, Icon.Info, getString(R.string.watches_off), getString(R.string.watches_off_body), getString(R.string.clean_title)) {
            startActivity(android.content.Intent(this, MediaSettingsActivity::class.java))
        }.view, design.lp(bottom = Space.MD))
        val here = o.objects("here"); val past = o.objects("past")
        if (here.isEmpty() && past.isEmpty()) { content.addView(design.state(Icon.Eye, getString(R.string.watches_none), getString(R.string.watches_none_body)), design.lp(top = Space.LG)); return }
        if (here.isNotEmpty()) {
            val g = design.group(content, getString(R.string.watches_here))
            val now = System.currentTimeMillis()
            for (f in here) row(g, f, listOfNotNull(day(f.optLong("watchedAt"))?.let { getString(R.string.watches_on, it) }, kept(f)).joinToString(" · "), left(f.optLong("at"), now))
        }
        if (past.isNotEmpty()) {
            val g = design.group(content, getString(R.string.watches_past), getString(R.string.watches_past_body))
            for (p in past) row(g, p, day(p.optLong("watchedAt"))?.let { getString(R.string.watches_on, it) }.orEmpty())
        }
    }

    /** How long a file is still there; nothing for one that stays. */
    private fun left(at: Long, now: Long): String? {
        if (at <= 0) return null
        val ms = at - now
        if (ms <= 0) return getString(R.string.watches_due)
        val days = (ms / SeriesCore.DAY).toInt()
        if (days > 0) return resources.getQuantityString(R.plurals.watches_days, days, days)
        val hours = (ms / SeriesCore.HOUR).toInt().coerceAtLeast(1)
        return resources.getQuantityString(R.plurals.watches_hours, hours, hours)
    }

    private fun kept(f: JSONObject): String? = when (f.optString("keep")) {
        "off" -> getString(R.string.keep_off); "part_way" -> getString(R.string.keep_part_way); "favorite" -> getString(R.string.keep_favorite)
        "newer" -> getString(R.string.keep_newer); "shared" -> getString(R.string.keep_shared); "other_server" -> getString(R.string.keep_other_server)
        else -> null
    }

    private fun drawDeleted(o: JSONObject) {
        val items = o.objects("items")
        if (items.isEmpty()) { content.addView(design.state(Icon.Trash, getString(R.string.deleted_none), getString(R.string.deleted_none_body)), design.lp(top = Space.LG)); return }
        val g = design.group(content, resources.getQuantityString(R.plurals.deleted_n, items.size, items.size), ltr(sizeText(items.sumOf { it.optLong("bytes") })))
        for (d in items) {
            val why = getString(when (d.optString("why")) { "watched" -> R.string.deleted_watched; "list" -> R.string.deleted_list; else -> R.string.deleted_you })
            val title = if (!d.isNull("season") && d.isNull("episode")) getString(R.string.title_season, d.optInt("season")) else null
            val shown = JSONObject(d.toString()).apply { if (isNull("episode")) put("season", JSONObject.NULL) }
            row(g, shown, listOfNotNull(title, why, day(d.optLong("at"))).joinToString(" · "), ltr(sizeText(d.optLong("bytes"))))
        }
    }
}
