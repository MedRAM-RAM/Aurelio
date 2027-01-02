package com.aurel.home

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import org.json.JSONObject
import java.util.Locale

/** Phone settings, grouped by topic; edits happen in bottom sheets and apply when saved. */
class SettingsActivity : MobileActivity() {
    private lateinit var cfg: Config
    private val p get() = design.p
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var autostart: MobileUi.SwitchRow
    private lateinit var lock: MobileUi.SwitchRow
    private lateinit var changePin: MobileUi.ListRow
    private var biometric: MobileUi.SwitchRow? = null
    private lateinit var lockAfter: MobileUi.ListRow
    private lateinit var background: MobileUi.ListRow
    private lateinit var backgroundPill: MobileUi.Pill
    private lateinit var server: UiButton
    private val watch = object : Runnable {
        override fun run() { showServer(); ui.postDelayed(this, 1000) }
    }

    /** Seconds before the app lock asks for the PIN again, in the order the sheet shows them. */
    private val lockTimes = listOf(0, 60, 300, 900)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        val page = design.page(SettingsActivity::class.java, getString(R.string.nav_settings))
        page.addView(buildTop(), design.lp(top = Space.SM))

        fun open(g: MobileUi.GroupLayout, icon: Icon, title: Int, body: Int, to: Intent) = g.item(design.listRow(icon, getString(title), getString(body)) { startActivity(to) }.view)
        val media = design.group(page, getString(R.string.settings_media))
        for ((icon, section, body) in listOf(
            Triple(Icon.Video, MediaSettingsActivity.QUALITY, R.string.set_quality_body), Triple(Icon.Folder, MediaSettingsActivity.LIBRARY, R.string.set_library_body),
            Triple(Icon.Download, MediaSettingsActivity.DOWNLOADS, R.string.set_downloads_body), Triple(Icon.Globe, MediaSettingsActivity.SUBTITLES, R.string.set_subtitles_body),
            Triple(Icon.Play, MediaSettingsActivity.DEVICES, R.string.set_devices_body), Triple(Icon.Plug, MediaSettingsActivity.APPS, R.string.apps_body),
        )) {
            open(media, icon, MediaSettingsActivity.titleOf(section), body, MediaSettingsActivity.intent(this, section))
            if (section == MediaSettingsActivity.QUALITY) open(media, Icon.Sparkle, R.string.profiles_title, R.string.profiles_body, MediaSettingsActivity.intent(this, MediaSettingsActivity.PROFILES))
        }
        open(media, Icon.Bell, R.string.notices_title, R.string.notices_body, Intent(this, NotificationsActivity::class.java))

        val sources = design.group(page, getString(R.string.settings_services))
        open(sources, Icon.Plug, R.string.addons_title, R.string.settings_addons_body, Intent(this, AddonsActivity::class.java))
        open(sources, Icon.Heart, R.string.trakt_title, R.string.settings_trakt_body, Intent(this, TraktActivity::class.java))

        // Display
        page.addView(design.header(getString(R.string.look_title), getString(R.string.look_body)))
        page.addView(LookPicker(this, design, cfg) { Pages.restyle(this) }.view)
        val look = design.group(page, getString(R.string.settings_display))
        look.item(design.switchRow(Icon.Sparkle, getString(R.string.look_motion), getString(R.string.look_motion_body), cfg.motion) { cfg.motion = it; ui.postDelayed({ Pages.restyle(this) }, 320) }.row.view)
        look.item(design.listRow(Icon.Globe, getString(R.string.settings_language),
            getString(R.string.settings_language_body), value = languageName(cfg.language)) {
            val values = LocaleCore.offered
            val follows = if (LocaleCore.pinned(cfg.language)) null else
                getString(R.string.settings_language_follows, languageName(LocaleCore.effective(cfg.language, Locale.getDefault())))
            design.choose(getString(R.string.settings_language), values.map { languageName(it) to null },
                values.indexOf(cfg.language), follows) { i ->
                cfg.language = values[i]
                ui.postDelayed({ Pages.restyle(this) }, 180)
            }
        }.view)

        // The server on this phone: when it runs, what Android lets it do
        val phone = design.group(page, getString(R.string.settings_server))
        autostart = design.switchRow(Icon.Power, getString(R.string.settings_start_on_boot), getString(R.string.settings_start_on_boot_body), cfg.autostart) { cfg.autostart = it }
        phone.item(autostart.view)
        background = design.listRow(Icon.Bolt, getString(R.string.settings_background), "") {
            val pm = getSystemService(PowerManager::class.java)
            val intent = if (pm.isIgnoringBatteryOptimizations(packageName)) Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            systemSettings(intent)
        }
        backgroundPill = design.pill()
        background.end.addView(backgroundPill.view, 0, design.lp(-2, -2, start = Space.SM))
        phone.item(background.view)
        phone.item(design.listRow(Icon.Bell, getString(R.string.settings_permissions), getString(R.string.settings_permissions_body), Trailing.External) {
            systemSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }.view)
        phone.item(design.listRow(Icon.Folder, getString(R.string.settings_storage), getString(R.string.settings_storage_body), Trailing.External) { Storage.requestAccess(this) }.view)
        if (Build.VERSION.SDK_INT >= 31) phone.item(design.listRow(Icon.Info, getString(R.string.settings_phantom), getString(R.string.settings_phantom_body)) {
            val s = design.sheet(getString(R.string.settings_phantom), getString(R.string.settings_phantom_sheet_body))
            s.body.addView(design.text(getString(R.string.phantom_tip), TypeStyle.BodyMedium, p.onSurfaceVariant).apply {
                setTextIsSelectable(true); background = design.shape(p.surfaceHighest, Shape.MD)
                setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
            }, design.lp(top = Space.SM))
            s.done(); s.show()
        }.view)

        // App lock
        val security = design.group(page, getString(R.string.settings_app_lock), getString(R.string.settings_app_lock_body))
        lock = design.switchRow(Icon.Lock, getString(R.string.settings_pin_lock), getString(R.string.settings_pin_lock_body), AppLock.enabled(this)) { on -> if (on) setPin(change = false) else removePin() }
        security.item(lock.view)
        changePin = design.listRow(Icon.Key, getString(R.string.settings_change_pin), null) { setPin(change = true) }
        security.item(changePin.view)
        if (AppLock.biometricAvailable(this)) {
            biometric = design.switchRow(Icon.Fingerprint, getString(R.string.settings_biometric), getString(R.string.settings_biometric_body), AppLock.biometricEnabled(this)) {
                AppLock.setBiometricEnabled(this, it)
            }.also { security.item(it.view) }
        }
        lockAfter = design.listRow(Icon.Clock, getString(R.string.settings_lock_after), getString(R.string.settings_lock_after_body)) {
            val current = lockTimes.indexOf(AppLock.timeoutSeconds(this))
            design.choose(getString(R.string.settings_lock_after), lockTimes.map { lockLabel(it) to null }, current) { i ->
                AppLock.setTimeoutSeconds(this, lockTimes[i]); bind()
            }
        }
        security.item(lockAfter.view)

        // Backup
        val backup = design.group(page, getString(R.string.backup_title))
        backup.item(design.listRow(Icon.Download, getString(R.string.backup_save), getString(R.string.backup_save_body)) {
            @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "aurel-backup.json"), BACKUP_SAVE)
        }.view)
        backup.item(design.listRow(Icon.Undo, getString(R.string.backup_restore), getString(R.string.backup_restore_body)) {
            @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), BACKUP_RESTORE)
        }.view)

        // About
        val about = design.group(page, getString(R.string.settings_about))
        about.item(design.listRow(Icon.Download, getString(R.string.settings_updates), getString(R.string.settings_updates_body)) { updateSheet() }.view)
        about.item(design.switchRow(Icon.Network, getString(R.string.settings_stats), getString(R.string.settings_stats_body), Usage.on(this)) { Usage.setOn(this, it) }.row.view)
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        page.addView(design.text(getString(R.string.settings_version, version), TypeStyle.BodySmall, p.onSurfaceVariant).apply {
            gravity = android.view.Gravity.CENTER
        }, design.lp(top = Space.MD))

        bind()
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onPause() {
        ui.removeCallbacks(watch)
        super.onPause()
    }

    override fun onResumeUnlocked() {
        bind()
        ui.removeCallbacks(watch); ui.post(watch)
        // The notice of an update leads here, also when this screen is open already.
        if (intent.getBooleanExtra("updates", false)) { intent.removeExtra("updates"); updateSheet() }
    }

    /** Shows the current values; settings can change elsewhere too. */
    private fun bind() {
        autostart.set(cfg.autostart, animate = false)

        val locked = AppLock.enabled(this)
        lock.set(locked, animate = false)
        changePin.setVisible(locked)
        lockAfter.setVisible(locked)
        lockAfter.setValue(lockValue(AppLock.timeoutSeconds(this)))
        biometric?.let { it.row.setVisible(locked); it.set(AppLock.biometricEnabled(this), animate = false) }

        val allowed = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        background.setSupporting(if (allowed) getString(R.string.settings_battery_ok) else getString(R.string.settings_battery_action))
        backgroundPill.set(if (allowed) getString(R.string.settings_allowed) else getString(R.string.settings_action_needed), if (allowed) Tone.Success else Tone.Warning)
    }

    /** A language preference as the label shown in Settings. */
    private fun languageName(pref: String): String = when (LocaleCore.normalize(pref)) {
        LocaleCore.ENGLISH -> getString(R.string.settings_language_english)
        LocaleCore.ARABIC -> getString(R.string.settings_language_arabic)
        else -> getString(R.string.settings_language_system)
    }

    /** "Immediately" or "After 5 minutes", for the lock-after sheet. */
    private fun lockLabel(seconds: Int): String {
        if (seconds == 0) return getString(R.string.settings_lock_immediately)
        val minutes = seconds / 60
        return resources.getQuantityString(R.plurals.settings_lock_after_minutes, minutes, minutes)
    }

    /** The compact value shown on the lock-after row. */
    private fun lockValue(seconds: Int): String = when {
        seconds == 0 -> getString(R.string.settings_lock_immediately)
        seconds % 60 == 0 -> getString(R.string.settings_lock_minutes_value, seconds / 60)
        else -> getString(R.string.settings_lock_seconds_value, seconds)
    }

    private fun systemSettings(intent: Intent) {
        try { startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    /** A bottom sheet with fields; [save] returns true when the input was valid and applied. */
    private fun editor(title: String, subtitle: String?, action: String = getString(R.string.common_save), build: (MobileUi.Sheet) -> (() -> Boolean)) {
        val s = design.sheet(title, subtitle)
        val save = build(s)
        s.actions(action) { save() }
        s.show()
    }

    // --- services ---------------------------------------------------------------------------

    // --- app lock ---------------------------------------------------------------------------

    private fun setPin(change: Boolean) {
        val s = design.sheet(if (change) getString(R.string.settings_change_pin) else getString(R.string.settings_set_pin), getString(R.string.settings_pin_sheet_body))
        val current = if (change) design.field(s.body, getString(R.string.settings_current_pin), "", secret = true, numeric = true) else null
        val pin = design.field(s.body, getString(R.string.settings_new_pin), "", secret = true, numeric = true)
        val again = design.field(s.body, getString(R.string.settings_confirm_pin), "", secret = true, numeric = true)
        var done = false
        s.actions(if (change) getString(R.string.settings_change_pin) else getString(R.string.settings_turn_on)) {
            listOfNotNull(current, pin, again).forEach { it.error(null) }
            val wait = AppLock.waitMs(this)
            when {
                current != null && wait > 0 -> { current.error(getString(R.string.settings_pin_wait, (wait + 999) / 1000)); false }
                current != null && !AppLock.tryPin(this, current.value) -> { current.error(getString(R.string.settings_wrong_pin)); current.edit.setText(""); false }
                !AppLockCore.validPin(pin.value) -> { pin.error(getString(R.string.settings_pin_format)); false }
                pin.value != again.value -> { again.error(getString(R.string.settings_pin_mismatch)); again.edit.setText(""); false }
                else -> {
                    AppLock.setPin(this, pin.value)
                    done = true
                    design.snackbar(if (change) getString(R.string.settings_pin_changed) else getString(R.string.settings_app_lock_on))
                    true
                }
            }
        }
        s.onClosed = { bind(); if (!done && !change) lock.set(false) }
        s.show()
    }

    private fun removePin() {
        val s = design.sheet(getString(R.string.settings_lock_off_title), getString(R.string.settings_lock_off_body))
        val pin = design.field(s.body, getString(R.string.settings_pin), "", secret = true, numeric = true)
        s.actions(getString(R.string.settings_turn_off), ButtonKind.Danger) {
            pin.error(null)
            val wait = AppLock.waitMs(this)
            when {
                wait > 0 -> { pin.error(getString(R.string.settings_pin_wait, (wait + 999) / 1000)); false }
                !AppLock.tryPin(this, pin.value) -> { pin.error(getString(R.string.settings_wrong_pin)); pin.edit.setText(""); false }
                else -> { AppLock.clearPin(this); design.snackbar(getString(R.string.settings_app_lock_off)); true }
            }
        }
        s.onClosed = { bind() }
        s.show()
    }

    // --- updates ----------------------------------------------------------------------------

    private fun updateSheet() = UpdateUi(this, design).settings()

    override fun onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            BACKUP_SAVE -> background({
                val list = MediaHost.call(this, "GET", "discover/addons").objects("addons")
                    .map { BackupCore.Addon(it.optString("url"), it.optBoolean("enabled", true)) }
                val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
                val text = BackupCore.export(cfg.backupValues(), list, version, System.currentTimeMillis(), MediaHost.engine(this).backupMonitored())
                contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: error("Could not write the file")
            }) { r -> design.snackbar(if (r.isSuccess) getString(R.string.backup_saved) else r.exceptionOrNull()!!.text(), long = r.isFailure) }
            BACKUP_RESTORE -> background({
                val bytes = contentResolver.openInputStream(uri)?.use { ImportCore.read(it, 16 shl 20) }
                    ?: error(getString(R.string.backup_bad_file))
                val restored = BackupCore.parse(String(bytes))
                // A folder of another phone, or of a drive that isn't here, is left out.
                cfg.restore(restored.prefs.filter { (k, v) -> !k.startsWith("folder.") || java.io.File(v as String).let { it.isAbsolute && (it.isDirectory || it.mkdirs()) && it.canWrite() } })
                UpdateJobService.schedule(this)
                val have = MediaHost.call(this, "GET", "discover/addons").objects("addons").map { it.optString("url") }.toSet()
                var failed = 0
                for (a in restored.addons) {
                    runCatching {
                        if (a.url !in have) MediaHost.call(this, "POST", "discover/addons", body = JSONObject().put("url", a.url))
                        MediaHost.call(this, "POST", "discover/addons/toggle", body = JSONObject().put("url", a.url).put("enabled", a.enabled))
                    }.onFailure { failed++ }
                }
                MediaHost.engine(this).restoreMonitored(restored.monitored)
                if (ServerService.running) ServerService.restart(this)
                failed
            }) { r ->
                r.onFailure { design.snackbar(it.text(), long = true) }
                r.onSuccess { failed ->
                    design.snackbar(if (failed == 0) getString(R.string.backup_restored) else getString(R.string.backup_restored_partly, failed), long = failed > 0)
                    ui.postDelayed({ Pages.restyle(this) }, 900)
                }
            }
        }
    }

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

    private companion object { const val BACKUP_SAVE = 51; const val BACKUP_RESTORE = 52 }
}
