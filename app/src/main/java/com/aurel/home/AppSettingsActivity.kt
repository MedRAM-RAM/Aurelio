package com.aurel.home

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * The settings of the app and the phone, one page per subject ([intent]): how it looks, the server, the app lock, backup
 * and moving to another phone, and updates. Those of the media are in [MediaSettingsActivity].
 */
class AppSettingsActivity : MobileActivity() {
    private lateinit var cfg: Config
    private lateinit var content: LinearLayout
    private val p get() = design.p
    private val ui = Handler(Looper.getMainLooper())
    private val section by lazy { intent.getStringExtra("section") ?: ABOUT }

    private var lock: MobileUi.SwitchRow? = null

    /** Seconds before the app lock asks for the PIN again, in the order the sheet shows them. */
    private val lockTimes = listOf(0, 60, 300, 900)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        val page = design.page(null, getString(titleOf(section)), back = true)
        content = design.column(); page.addView(content)
        draw()
        if (savedInstanceState == null) design.enter(page)
    }

    /** What is allowed can have changed in Android's settings. */
    override fun onResumeUnlocked() { if (section != LOOK) draw() }

    override fun onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun draw() {
        content.removeAllViews()
        when (section) {
            LOOK -> drawLook()
            SERVER -> drawServer()
            LOCK -> drawLock()
            BACKUP -> drawBackup()
            else -> drawAbout()
        }
    }

    // --- how it looks -------------------------------------------------------------------------------

    private fun drawLook() {
        content.addView(design.header(getString(R.string.look_title), getString(R.string.look_body)))
        content.addView(LookPicker(this, design, cfg) { Pages.restyle(this) }.view)
        val look = design.group(content)
        (look.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG)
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
    }

    // --- the server on this phone: when it runs, and what Android lets it do ---------------------------

    private fun drawServer() {
        val phone = design.group(content)
        val autostart = design.switchRow(Icon.Power, getString(R.string.settings_start_on_boot), getString(R.string.settings_start_on_boot_body), cfg.autostart) { cfg.autostart = it }
        phone.item(autostart.view)
        val battery = design.listRow(Icon.Bolt, getString(R.string.settings_background), "") {
            val pm = getSystemService(PowerManager::class.java)
            val intent = if (pm.isIgnoringBatteryOptimizations(packageName)) Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            systemSettings(intent)
        }
        val pill = design.pill()
        battery.end.addView(pill.view, 0, design.lp(-2, -2, start = Space.SM))
        phone.item(battery.view)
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
        val allowed = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        battery.setSupporting(if (allowed) getString(R.string.settings_battery_ok) else getString(R.string.settings_battery_action))
        pill.set(if (allowed) getString(R.string.settings_allowed) else getString(R.string.settings_action_needed), if (allowed) Tone.Success else Tone.Warning)
    }

    // --- app lock -----------------------------------------------------------------------------------

    private fun drawLock() {
        val locked = AppLock.enabled(this)
        val security = design.group(content)
        val lock = design.switchRow(Icon.Lock, getString(R.string.settings_pin_lock), getString(R.string.settings_app_lock_body), locked) { on -> if (on) setPin(change = false) else removePin() }
        this.lock = lock
        security.item(lock.view)
        if (!locked) return
        security.item(design.listRow(Icon.Key, getString(R.string.settings_change_pin), null) { setPin(change = true) }.view)
        if (AppLock.biometricAvailable(this)) security.item(design.switchRow(Icon.Fingerprint, getString(R.string.settings_biometric), getString(R.string.settings_biometric_body), AppLock.biometricEnabled(this)) {
            AppLock.setBiometricEnabled(this, it)
        }.view)
        security.item(design.listRow(Icon.Clock, getString(R.string.settings_lock_after), getString(R.string.settings_lock_after_body), value = lockValue(AppLock.timeoutSeconds(this))) {
            val current = lockTimes.indexOf(AppLock.timeoutSeconds(this))
            design.choose(getString(R.string.settings_lock_after), lockTimes.map { lockLabel(it) to null }, current) { i ->
                AppLock.setTimeoutSeconds(this, lockTimes[i]); draw()
            }
        }.view)
    }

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
        s.onClosed = { if (done) draw() else if (!change) lock?.set(false) }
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
        s.onClosed = { draw() }
        s.show()
    }

    // --- backup, and moving to another phone ---------------------------------------------------------

    private fun drawBackup() {
        val backup = design.group(content, getString(R.string.backup_file), getString(R.string.backup_file_body))
        backup.item(design.listRow(Icon.Download, getString(R.string.backup_save), getString(R.string.backup_save_body)) {
            @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "aurel-backup.json"), BACKUP_SAVE)
        }.view)
        backup.item(design.listRow(Icon.Undo, getString(R.string.backup_restore), getString(R.string.backup_restore_body)) {
            @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), BACKUP_RESTORE)
        }.view)
        val g = design.group(content, getString(R.string.setup_title), getString(R.string.setup_body))
        g.item(design.listRow(Icon.Copy, getString(R.string.setup_copy), getString(R.string.setup_copy_body), Trailing.None) { copyCode() }.view)
        g.item(design.listRow(Icon.Paste, getString(R.string.setup_paste), getString(R.string.setup_paste_body)) { codeSheet() }.view)
    }

    private fun copyCode() {
        background({
            val addons = MediaHost.call(this, "GET", "discover/addons").objects("addons")
                .map { BackupCore.Addon(it.optString("url"), it.optBoolean("enabled", true)) }
            SetupCode.make(addons, cfg.backupValues(), SetupCode.SECRETS.associateWith(cfg::secret))
        }) { r ->
            r.onFailure { design.snackbar(it.text(), long = true) }
            r.onSuccess { code ->
                val clip = ClipData.newPlainText("Aurelio", code)
                // The keys and passwords in it stay out of the clipboard's preview.
                clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                design.snackbar(getString(R.string.setup_copied), long = true)
            }
        }
    }

    private fun codeSheet() {
        val s = design.sheet(getString(R.string.setup_paste), getString(R.string.setup_paste_sheet))
        val code = design.field(s.body, getString(R.string.setup_code), "", hint = "${SetupCode.PREFIX}…")
        s.body.addView(design.button(getString(R.string.addons_paste), ButtonKind.Text, Icon.Copy, compact = true) {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
            if (!clip.isNullOrBlank()) code.edit.setText(clip.trim())
        }, design.lp(top = Space.SM))
        s.actions(getString(R.string.setup_apply)) {
            val text = code.value.trim()
            if (!SetupCode.isCode(text)) { code.error(getString(R.string.err_setup_code)); return@actions false }
            useCode(text); true
        }
        s.show()
    }

    /** Takes over what a code from another phone holds. What is here and not in it stays. */
    private fun useCode(code: String) {
        design.snackbar(getString(R.string.setup_working))
        background({
            val setup = SetupCode.read(code)
            cfg.restore(setup.prefs)
            setup.secrets.forEach { (name, value) -> cfg.putSecret(name, value) }
            // A token belongs to the account that was here before: sign in again with the one from the code.
            if ("oscom_user" in setup.secrets) { cfg.oscomToken = ""; cfg.oscomHost = "" }
            val have = MediaHost.call(this, "GET", "discover/addons").objects("addons").map { it.optString("url") }.toSet()
            var failed = 0
            for (a in setup.addons) runCatching {
                if (a.url !in have) MediaHost.call(this, "POST", "discover/addons", body = JSONObject().put("url", a.url))
                MediaHost.call(this, "POST", "discover/addons/toggle", body = JSONObject().put("url", a.url).put("enabled", a.enabled))
            }.onFailure { failed++ }
            MediaHost.call(this, "POST", "discover/addons/order", body = JSONObject().put("urls", JSONArray(setup.addons.map { it.url })))
            failed
        }) { r ->
            r.onFailure { design.snackbar(it.text(), long = true) }
            r.onSuccess { failed ->
                design.snackbar(if (failed == 0) getString(R.string.setup_done) else getString(R.string.setup_done_partly, failed), long = true)
            }
        }
    }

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

    // --- about -------------------------------------------------------------------------------------

    private fun drawAbout() {
        val about = design.group(content)
        about.item(design.listRow(Icon.Download, getString(R.string.settings_updates), getString(R.string.settings_updates_body)) { UpdateUi(this, design).settings() }.view)
        about.item(design.switchRow(Icon.Network, getString(R.string.settings_stats), getString(R.string.settings_stats_body), Usage.on(this)) { Usage.setOn(this, it) }.row.view)
    }

    // --- words -------------------------------------------------------------------------------------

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

    companion object {
        private const val BACKUP_SAVE = 51; private const val BACKUP_RESTORE = 52
        const val LOOK = "look"; const val SERVER = "server"; const val LOCK = "lock"; const val BACKUP = "backup"; const val ABOUT = "about"

        fun titleOf(section: String) = when (section) {
            LOOK -> R.string.set_look; SERVER -> R.string.settings_server; LOCK -> R.string.settings_app_lock; BACKUP -> R.string.set_backup; else -> R.string.settings_about
        }

        fun intent(ctx: Context, section: String): Intent = Intent(ctx, AppSettingsActivity::class.java).putExtra("section", section)
    }
}
