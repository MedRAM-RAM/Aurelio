package com.aurel.home

import android.os.Bundle
import android.widget.LinearLayout
import org.json.JSONObject

/** What happened, newest first, and which of it the phone is told. */
class NotificationsActivity : MobileActivity() {
    private lateinit var cfg: Config
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        val page = design.page(null, getString(R.string.notices_title), back = true)
        design.topAction(Icon.Trash, getString(R.string.notices_clear)) {
            if (Notices.all(this).isNotEmpty()) design.confirm(getString(R.string.notices_clear), getString(R.string.notices_clear_body), getString(R.string.notices_clear), destructive = true) {
                Notices.clear(this); draw()
            }
        }
        content = design.column(); page.addView(content)
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onResumeUnlocked() = draw()

    private fun draw() {
        content.removeAllViews()
        val phone = design.group(content)
        phone.item(design.listRow(Icon.Bell, getString(R.string.notices_phone), getString(R.string.notices_phone_body),
            value = getString(if (cfg.mediaNotices) R.string.notices_on else R.string.notices_off)) { phoneSheet() }.view)
        val all = Notices.all(this).asReversed()
        if (all.isEmpty()) content.addView(design.state(Icon.Bell, getString(R.string.notices_empty), getString(R.string.notices_empty_body)), design.lp(top = Space.LG))
        else {
            val g = design.group(content)
            (g.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG)
            for (e in all) g.item(row(e))
        }
        // Seen: the dot on the bell goes.
        Notices.readAll(this)
    }

    private fun row(e: JSONObject) = design.listRow(icon(NoticeCore.Kind.of(e.optString("kind"))), e.optString("title"),
        listOf(e.optString("text"), timeText(e.optLong("at"))).filter { it.isNotEmpty() }.joinToString("\n"),
        value = if (e.optBoolean("read")) null else getString(R.string.notices_new)) {
        runCatching {
            val to = MediaNotices.open(this, e)
            val tab = Tab.values().firstOrNull { it.screen.name == to.component?.className }
            if (tab != null) openTab(tab) else startActivity(to)
        }
    }.view

    private fun icon(k: NoticeCore.Kind?) = when (k) {
        NoticeCore.Kind.DOWNLOADED -> Icon.Download; NoticeCore.Kind.AHEAD -> Icon.Layers; NoticeCore.Kind.FILED -> Icon.Folder; NoticeCore.Kind.CLEANED -> Icon.Trash
        NoticeCore.Kind.NOFIT, NoticeCore.Kind.FOUND -> Icon.Search; NoticeCore.Kind.SOUND -> Icon.Mic; NoticeCore.Kind.SPACE -> Icon.Storage; NoticeCore.Kind.REVIEW, NoticeCore.Kind.CONFIRM -> Icon.Info; else -> Icon.Warning
    }

    private fun phoneSheet() {
        val s = design.sheet(getString(R.string.notices_phone), getString(R.string.notices_phone_body))
        val g = design.group(s.body)
        val parts = listOf(
            NoticeCore.Group.DOWNLOADS to R.string.notices_cat_downloads, NoticeCore.Group.PROBLEMS to R.string.notices_cat_problems,
            NoticeCore.Group.LIBRARY to R.string.notices_cat_library, NoticeCore.Group.SEARCHES to R.string.notices_cat_searches, NoticeCore.Group.CLEANUP to R.string.notices_cat_cleanup,
        )
        g.item(design.switchRow(Icon.Bell, getString(R.string.notices_phone), null, cfg.mediaNotices) { cfg.mediaNotices = it }.row.view)
        for ((group, label) in parts) g.item(design.switchRow(null, getString(label), null, cfg.noticeOn(group)) { cfg.setNoticeOn(group, it) }.row.view)
        s.done()
        s.onClosed = { draw() }
        s.show()
    }
}
