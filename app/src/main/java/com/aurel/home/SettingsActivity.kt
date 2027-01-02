package com.aurel.home

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import java.util.Locale

/** The way to every setting: four groups, one page per subject ([MediaSettingsActivity], [AppSettingsActivity]), and nothing in two places. */
class SettingsActivity : MobileActivity() {
    private val p get() = design.p
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var server: UiButton
    private val watch = object : Runnable {
        override fun run() { showServer(); ui.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = design.page(SettingsActivity::class.java, getString(R.string.nav_settings))
        page.addView(buildTop(), design.lp(top = Space.SM))

        fun MobileUi.GroupLayout.to(icon: Icon, title: Int, body: Int, screen: Intent) = item(design.listRow(icon, getString(title), getString(body)) { startActivity(screen) }.view)
        fun MobileUi.GroupLayout.media(icon: Icon, section: String, body: Int) = to(icon, MediaSettingsActivity.titleOf(section), body, MediaSettingsActivity.intent(this@SettingsActivity, section))
        fun MobileUi.GroupLayout.app(icon: Icon, section: String, body: Int) = to(icon, AppSettingsActivity.titleOf(section), body, AppSettingsActivity.intent(this@SettingsActivity, section))

        design.group(page, getString(R.string.set_group_get)).apply {
            to(Icon.Plug, R.string.addons_title, R.string.settings_addons_body, Intent(this@SettingsActivity, AddonsActivity::class.java))
            media(Icon.Video, MediaSettingsActivity.QUALITY, R.string.set_quality_body)
            media(Icon.Search, MediaSettingsActivity.SEARCH, R.string.set_search_body)
            media(Icon.Download, MediaSettingsActivity.DOWNLOADS, R.string.set_downloads_body)
        }
        design.group(page, getString(R.string.nav_library)).apply {
            media(Icon.Folder, MediaSettingsActivity.LIBRARY, R.string.set_library_body)
            media(Icon.Phone, MediaSettingsActivity.FOUND, R.string.found_set_body)
            media(Icon.Sparkle, MediaSettingsActivity.NAMES, R.string.set_names_body)
            media(Icon.Trash, MediaSettingsActivity.CLEAN, R.string.set_clean_body)
        }
        design.group(page, getString(R.string.set_group_watch)).apply {
            media(Icon.Play, MediaSettingsActivity.PLAYBACK, R.string.set_playback_body)
            media(Icon.Chat, MediaSettingsActivity.SUBTITLES, R.string.set_subtitles_body)
            media(Icon.Screenshot, MediaSettingsActivity.DEVICES, R.string.set_devices_body)
            media(Icon.Apps, MediaSettingsActivity.APPS, R.string.apps_body)
            to(Icon.Heart, R.string.trakt_title, R.string.settings_trakt_body, Intent(this@SettingsActivity, TraktActivity::class.java))
        }
        design.group(page, getString(R.string.settings_display)).apply {
            app(Icon.Swatch, AppSettingsActivity.LOOK, R.string.set_look_body)
            to(Icon.Bell, R.string.notices_title, R.string.notices_body, Intent(this@SettingsActivity, NotificationsActivity::class.java))
            app(Icon.Server, AppSettingsActivity.SERVER, R.string.set_server_body)
            app(Icon.Lock, AppSettingsActivity.LOCK, R.string.set_lock_body)
            app(Icon.Undo, AppSettingsActivity.BACKUP, R.string.set_backup_body)
            app(Icon.Info, AppSettingsActivity.ABOUT, R.string.set_about_body)
        }

        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        page.addView(design.text(getString(R.string.settings_version, version), TypeStyle.BodySmall, p.onSurfaceVariant).apply {
            gravity = android.view.Gravity.CENTER
        }, design.lp(top = Space.LG))
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onPause() {
        ui.removeCallbacks(watch)
        super.onPause()
    }

    override fun onResumeUnlocked() {
        ui.removeCallbacks(watch); ui.post(watch)
        // The notice of an update leads here, also when this screen is open already.
        if (intent.getBooleanExtra("updates", false)) { intent.removeExtra("updates"); UpdateUi(this, design).settings() }
    }

    override fun onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy() }

    // --- the row at the top ------------------------------------------------------------------------

    /** The server's switch at one side; the way to the developer and to Ko-fi at the other. */
    private fun buildTop(): View {
        val row = design.row()
        server = design.button(getString(R.string.home_start_server), ButtonKind.Tonal, Icon.Power, compact = true) { toggleServer() }
        row.addView(server)
        row.addView(View(this), design.lp(0, 1, 1f))
        row.addView(design.button(getString(R.string.feedback_share), ButtonKind.Outlined, compact = true) { feedbackSheet() })
        row.addView(design.button(getString(R.string.feedback_kofi), ButtonKind.Outlined, Icon.Coffee, compact = true) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FeedbackCore.KOFI))) }.onFailure { design.snackbar(it.text()) }
        }, design.lp(-2, -2, start = Space.SM))
        showServer()
        return row
    }

    private fun showServer() {
        val active = ServerService.active
        val title = getString(if (active) R.string.home_stop_server else R.string.home_start_server)
        if (server.text.toString() == title) return
        server.text = title; server.icon = if (active) Icon.Stop else Icon.Power
        server.paint(if (active) ButtonKind.Tonal else ButtonKind.Filled)
    }

    private fun toggleServer() {
        if (ServerService.active) design.confirm(getString(R.string.home_stop_title), getString(R.string.home_stop_body), getString(R.string.home_stop_server), destructive = true) {
            ServerService.stop(this); design.haptic(server, Haptic.Confirm)
        } else {
            design.haptic(server, Haptic.Confirm); ServerService.start(this)
        }
    }

    /** The draft stays until the dashboard has it; an unchanged retry keeps its id, so it is stored once. */
    private fun feedbackSheet() {
        val draft = getSharedPreferences("feedback_draft", MODE_PRIVATE)
        val sheet = design.sheet(getString(R.string.feedback_share), getString(R.string.feedback_body))
        var problem = draft.getBoolean("problem", false)
        val kinds = design.segmented(listOf(getString(R.string.feedback_idea), getString(R.string.feedback_problem)), if (problem) 1 else 0) { problem = it == 1 }
        sheet.body.addView(kinds.view, design.lp(top = Space.SM))
        val field = design.field(sheet.body, getString(R.string.feedback_message), draft.getString("body", "").orEmpty(), multiline = true)
        field.edit.filters = arrayOf(android.text.InputFilter.LengthFilter(FeedbackCore.MAX))
        sheet.dialog.setOnDismissListener { draft.edit().putString("body", field.edit.text.toString()).putBoolean("problem", problem).apply() }
        sheet.actions(getString(R.string.feedback_send)) {
            val body = field.edit.text.toString()
            if (!FeedbackCore.valid(body)) { sheet.snackbar(getString(R.string.feedback_short)); return@actions false }
            draft.edit().putString("body", body).putBoolean("problem", problem).apply()
            send(draft, problem, body)
            true
        }
        sheet.show()
    }

    private fun send(draft: android.content.SharedPreferences, problem: Boolean, body: String) {
        val key = "$problem\n${body.trim()}"
        val id = draft.getString("id", null)?.takeIf { draft.getString("key", null) == key } ?: java.util.UUID.randomUUID().toString()
        draft.edit().putString("id", id).putString("key", key).apply()
        val info = packageManager.getPackageInfo(packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        val report = FeedbackCore.feedback(id, problem, body, info.versionName.orEmpty(), code, FeedbackCore.Device(Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty(),
            Build.VERSION.RELEASE.orEmpty(), Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), Locale.getDefault().toLanguageTag()))
        design.snackbar(getString(R.string.feedback_sending))
        Thread {
            val sent = runCatching { Usage.post(FeedbackCore.FEEDBACK_URL, report).let { FeedbackCore.answer(id, it.first, it.second) } }.getOrDefault(FeedbackCore.Sent.FAILED)
            if (sent == FeedbackCore.Sent.OK) draft.edit().clear().apply()
            ui.post {
                if (!isDestroyed) design.snackbar(getString(when (sent) {
                    FeedbackCore.Sent.OK -> R.string.feedback_sent
                    FeedbackCore.Sent.LIMIT -> R.string.feedback_limit
                    FeedbackCore.Sent.FAILED -> R.string.feedback_failed
                }))
            }
        }.start()
    }
}
