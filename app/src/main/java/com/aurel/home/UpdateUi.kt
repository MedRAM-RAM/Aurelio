package com.aurel.home

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/**
 * What the app says about its updates: a line under the title of every main screen, the notes of a
 * version, and the settings. Everything shown comes from [Updater.look].
 */
class UpdateUi(private val activity: Activity, private val design: MobileUi) {
    private val p get() = design.p
    private val ctx = activity.applicationContext
    private val ui = Handler(Looper.getMainLooper())
    private fun word(id: Int, vararg args: Any) = activity.getString(id, *args)

    private fun words(l: Updater.Look): String = when (l.phase) {
        Updater.Phase.NONE -> ""
        Updater.Phase.AVAILABLE -> if (l.percent > 0) word(R.string.update_paused, l.version, l.percent) else word(R.string.update_available, l.version)
        Updater.Phase.DOWNLOADING -> word(R.string.update_downloading, l.version, l.percent)
        Updater.Phase.VERIFYING -> word(R.string.update_verifying, l.version)
        Updater.Phase.READY -> l.error?.let { word(R.string.update_not_installed, l.version, it) } ?: word(R.string.update_ready, l.version)
        Updater.Phase.INSTALLING -> word(R.string.update_installing)
        Updater.Phase.CONFIRM -> word(R.string.update_confirm)
        Updater.Phase.FAILED -> word(R.string.update_failed, l.version)
    }

    /** The one thing to do next, by its name. */
    private fun step(l: Updater.Look): Pair<String, () -> Unit>? = when (l.phase) {
        Updater.Phase.AVAILABLE, Updater.Phase.FAILED -> word(R.string.update_download) to { Updater.download(ctx) }
        Updater.Phase.DOWNLOADING -> word(R.string.common_cancel) to { Updater.cancel(); design.snackbar(word(R.string.update_cancelled)) }
        Updater.Phase.READY, Updater.Phase.CONFIRM ->
            word(if (activity.packageManager.canRequestPackageInstalls()) R.string.update_install else R.string.update_allow) to { Updater.install(activity) }
        else -> null
    }

    // --- the line under the title ----------------------------------------------------------------

    private var refresh: Runnable? = null

    fun showIn(slot: LinearLayout) {
        pause()
        slot.removeAllViews()
        slot.visibility = View.GONE
        val text = design.text("", TypeStyle.BodyMedium).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL or Gravity.START
            minHeight = design.dp(48); isClickable = true; isFocusable = true
            background = design.ripple(null, design.shape(android.graphics.Color.WHITE, Shape.SM))
            design.role(this, "android.widget.Button")
            setOnClickListener { notes(Updater.look(ctx)) }
        }
        var now = Updater.Look(Updater.Phase.NONE)
        val action = design.button("", ButtonKind.Text) { step(now)?.second?.invoke(); refresh?.let { ui.removeCallbacks(it); it.run() } }
        val close = design.iconButton(Icon.Close, word(R.string.update_hide)) { Updater.closeBar(ctx, now.version); slot.visibility = View.GONE }
        slot.background = design.shape(design.containerColor, Shape.LG)
        val row = design.row().apply { setPaddingRelative(design.dp(Space.LG), 0, design.dp(Space.XS), 0) }
        row.addView(text, design.lp(0, -2, 1f)); row.addView(action, design.lp(-2, -2)); row.addView(close)
        slot.addView(row)
        val progress = TickLine(activity, p).apply { alive = true }
        slot.addView(progress, design.lp(bottom = Space.MD, start = Space.LG, end = Space.LG))
        refresh = object : Runnable {
            override fun run() {
                now = Updater.look(ctx)
                val moving = now.phase !in STILL
                // Nothing hides a download that is running.
                slot.setVisibleIfChanged(now.phase != Updater.Phase.NONE && (moving || !Updater.barClosed(ctx, now.version)))
                if (slot.visibility == View.VISIBLE) {
                    text.setTextIfChanged(words(now))
                    val next = step(now)
                    action.setVisibleIfChanged(next != null)
                    next?.let { action.setTextIfChanged(it.first) }
                    close.setVisibleIfChanged(!moving)
                    val part = now.phase == Updater.Phase.DOWNLOADING || now.phase == Updater.Phase.AVAILABLE && now.percent > 0
                    progress.setVisibleIfChanged(part)
                    if (part) progress.fraction = now.percent / 100f
                }
                ui.postDelayed(this, if (moving) 500 else 2000)
            }
        }.also { it.run() }
    }

    fun pause() { refresh?.let(ui::removeCallbacks); refresh = null }

    // --- notes -----------------------------------------------------------------------------------

    /** What is new in the version [l] is about, with the next step as the main button. */
    private fun notes(l: Updater.Look) {
        if (l.phase == Updater.Phase.NONE) return
        val s = design.sheet(word(R.string.update_whats_new, l.version), word(R.string.update_size, sizeLabel(l.size)))
        s.body.addView(design.text(l.notes.ifBlank { word(R.string.update_no_notes) }, TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(top = Space.SM))
        when (l.phase) {
            Updater.Phase.DOWNLOADING -> s.actions(word(R.string.update_stop_download), ButtonKind.Tonal, word(R.string.update_go_on)) { Updater.cancel(); true }
            else -> step(l)?.let { (name, go) -> s.actions(name, secondary = word(R.string.update_later)) { go(); true } } ?: s.done()
        }
        s.show()
    }

    private fun ownNotes() {
        val version = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()
        val s = design.sheet(word(R.string.update_whats_new, version))
        s.body.addView(design.text(Updater.ownNotes(ctx).ifBlank { word(R.string.update_no_notes) }, TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(top = Space.SM))
        s.done(); s.show()
    }

    /** On start: what is new after an update, or the install question when the line of a ready update was hidden. */
    fun prompt() {
        if (Updater.takeWhatsNew(ctx)) { ownNotes(); return }
        val l = Updater.look(ctx)
        if (l.phase == Updater.Phase.READY && Updater.barClosed(ctx, l.version)) notes(l)
    }

    // --- settings --------------------------------------------------------------------------------

    fun settings() {
        val cfg = Config(activity)
        val me = activity.packageManager.getPackageInfo(activity.packageName, 0)
        val s = design.sheet(word(R.string.settings_updates), word(R.string.update_installed, me.versionName.orEmpty(), me.longVersionCode))
        val line = design.text("", TypeStyle.BodyLarge, p.onSurfaceVariant).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        s.body.addView(line, design.lp(top = Space.SM))
        val progress = TickLine(activity, p).apply { alive = true }
        s.body.addView(progress, design.lp(top = Space.MD))
        var now = Updater.Look(Updater.Phase.NONE)
        var asked = false
        lateinit var poll: Runnable
        fun again() { ui.removeCallbacks(poll); poll.run() }
        val buttons = FlowLayout(activity, design.dp(Space.SM), design.dp(Space.XS))
        val action = design.button("", ButtonKind.Filled) { step(now)?.second?.invoke(); again() }
        val check = design.button(word(R.string.update_check), ButtonKind.Tonal, Icon.Refresh) { asked = true; Updater.checkNow(ctx); again() }
        buttons.addView(action); buttons.addView(check)
        s.body.addView(buttons, design.lp(top = Space.MD))

        val g = design.group(s.body)
        val news = design.listRow(Icon.Sparkle, word(R.string.update_whats_new_here)) { ownNotes() }
        g.item(news.view)
        g.item(design.switchRow(Icon.Flag, word(R.string.update_beta), word(R.string.update_beta_body), cfg.updateBeta(me.versionName.orEmpty())) { on ->
            cfg.setUpdateBeta(on); asked = true; Updater.checkNow(ctx); again()
        }.view)
        val modes = listOf("off", "wifi", "any")
        val modeNames = listOf(R.string.update_auto_off, R.string.update_auto_wifi, R.string.update_auto_any).map { word(it) }
        lateinit var auto: MobileUi.ListRow
        auto = design.listRow(Icon.Download, word(R.string.update_auto), word(R.string.update_auto_body), value = modeNames[modes.indexOf(cfg.autoUpdate)]) {
            design.choose(word(R.string.update_auto), modeNames.map { it to null }, modes.indexOf(cfg.autoUpdate)) { i ->
                cfg.autoUpdate = modes[i]; auto.setValue(modeNames[i]); UpdateJobService.schedule(activity)
                if (modes[i] != "off") Updater.opened(ctx)
            }
        }
        g.item(auto.view)
        val hours = listOf(6, 12, 24)
        lateinit var every: MobileUi.ListRow
        every = design.listRow(Icon.Clock, word(R.string.update_every), value = word(R.string.update_every_hours, cfg.updateHours)) {
            design.choose(word(R.string.update_every), hours.map { word(R.string.update_every_hours, it) to null }, hours.indexOf(cfg.updateHours)) { i ->
                cfg.updateHours = hours[i]; every.setValue(word(R.string.update_every_hours, hours[i])); UpdateJobService.schedule(activity)
            }
        }
        g.item(every.view)
        g.item(design.switchRow(Icon.Stop, word(R.string.update_stop), word(R.string.update_stop_body), cfg.updateStopped) { on ->
            if (on) Updater.cancel()
            cfg.updateStopped = on; UpdateJobService.schedule(activity)
            if (!on) { asked = true; Updater.checkNow(ctx) }
            again()
        }.view)

        poll = object : Runnable {
            override fun run() {
                now = Updater.look(ctx)
                val stopped = cfg.updateStopped
                line.setTextIfChanged(when {
                    stopped -> word(R.string.update_stopped)
                    now.phase == Updater.Phase.FAILED -> now.error?.let { words(now) + "\n" + it } ?: words(now)
                    now.phase != Updater.Phase.NONE && now.phase !in STILL -> words(now)
                    Updater.checking -> word(R.string.update_checking)
                    asked && Updater.checkFailed -> word(R.string.update_offline)
                    now.phase != Updater.Phase.NONE -> words(now)
                    else -> word(R.string.update_latest)
                })
                val next = step(now)
                action.setVisibleIfChanged(next != null)
                next?.let { action.setTextIfChanged(it.first) }
                check.setVisibleIfChanged(!stopped && now.phase in STILL)
                check.isEnabled = !Updater.checking
                val part = now.phase == Updater.Phase.DOWNLOADING || now.phase == Updater.Phase.AVAILABLE && now.percent > 0
                progress.setVisibleIfChanged(part)
                if (part) progress.fraction = now.percent / 100f
                ui.postDelayed(this, 500)
            }
        }
        s.onClosed = { ui.removeCallbacks(poll) }
        s.done(); s.show()
        asked = true
        if (!cfg.updateStopped) Updater.checkNow(ctx)
        poll.run()
    }

    private companion object {
        /** Nothing is happening: it waits for the user. */
        val STILL = setOf(Updater.Phase.NONE, Updater.Phase.AVAILABLE, Updater.Phase.READY, Updater.Phase.FAILED)
    }
}
