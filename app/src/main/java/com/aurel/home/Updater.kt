package com.aurel.home

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Updates the app from its GitHub releases: looks for a newer one, downloads the APK for this phone, checks it is this
 * app signed with the same key, and hands it to PackageInstaller. [UpdateUi] shows [look] on every main screen.
 *
 * Installing always requires confirmation on the phone.
 */
object Updater {
    private const val REPO = "MedRAM-RAM/YtsTor"
    private const val CHANNEL = "updates"
    private const val NOTIFICATION_ID = 2
    private const val CHECK_EVERY_MS = 3600_000L

    enum class Phase { NONE, AVAILABLE, DOWNLOADING, VERIFYING, READY, INSTALLING, CONFIRM, FAILED }

    /** What there is to show about [version]; [percent] is how much of it is here. */
    data class Look(val phase: Phase, val version: String = "", val notes: String = "", val size: Long = 0, val percent: Int = 0, val error: String? = null)

    /** What is being done now; NONE while nothing is. */
    @Volatile private var phase = Phase.NONE
    @Volatile private var cancelled = false
    @Volatile private var error: String? = null
    @Volatile private var done = 0L
    @Volatile private var latest: JSONObject? = null
    @Volatile var checking = false; private set
    @Volatile var checkFailed = false; private set
    @Volatile private var restored = false
    /** A check waits for the network, so it has a lock of its own: the screens must never wait for one. */
    private val checkLock = Any()

    /** Kept apart from the settings, which go into a backup. */
    private fun kept(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)

    fun look(ctx: Context): Look {
        restore(ctx)
        val l = latest ?: return Look(Phase.NONE)
        val version = l.getString("version")
        if (Config(ctx).updateStopped || !newer(version, installed(ctx).versionName.orEmpty())) return Look(Phase.NONE)
        val size = l.getLong("size")
        fun look(phase: Phase, bytes: Long, error: String? = null) =
            Look(phase, version, l.optString("notes"), size, if (size > 0) (bytes * 100 / size).toInt().coerceIn(0, 100) else 0, error)
        val now = phase
        return when {
            now == Phase.DOWNLOADING -> look(now, done)
            now != Phase.NONE && now != Phase.FAILED -> look(now, size)
            // An install that failed can be tried again with the same file.
            stagedFile(ctx, version).isFile -> look(Phase.READY, size, error)
            now == Phase.FAILED -> look(now, 0, error)
            else -> look(Phase.AVAILABLE, UpdateCore.saved(partFile(ctx, version)))
        }
    }

    /** The release found last time, so an update that is ready or was interrupted shows at once and without a network. */
    private fun restore(ctx: Context) {
        if (restored) return
        synchronized(this) {
            if (restored) return
            latest = kept(ctx).getString("latest", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            restored = true
        }
    }

    /** The app was opened: looks for an update at most once an hour, and goes on with a download. */
    fun opened(ctx: Context) {
        if (Config(ctx).updateStopped) return
        restore(ctx)
        Thread({ if (System.currentTimeMillis() - kept(ctx).getLong("checked", 0) > CHECK_EVERY_MS) check(ctx); autoDownload(ctx, check = false) }, "update-check")
            .apply { isDaemon = true; start() }
    }

    /** Looks now, and downloads what it finds when that is allowed. */
    fun checkNow(ctx: Context) {
        if (checking) return
        checking = true
        Thread({ check(ctx); autoDownload(ctx, check = false) }, "update-check").apply { isDaemon = true; start() }
    }

    fun barClosed(ctx: Context, version: String) = kept(ctx).getString("bar_closed", null) == version
    fun closeBar(ctx: Context, version: String) = kept(ctx).edit().putString("bar_closed", version).apply()

    /** True once after each update, never on the first start after installing. */
    fun takeWhatsNew(ctx: Context): Boolean {
        val me = installed(ctx)
        val seen = kept(ctx).getLong("seen", 0)
        if (seen == me.longVersionCode) return false
        kept(ctx).edit().putLong("seen", me.longVersionCode).apply()
        return seen != 0L || me.lastUpdateTime != me.firstInstallTime
    }

    /** The notes of the version that is installed. */
    fun ownNotes(ctx: Context) = runCatching { UpdateCore.notes(ctx.assets.open("release_notes.txt").use { it.readBytes().decodeToString() }) }.getOrDefault("")

    /** Reads the newest release from GitHub and picks the APK for this phone. */
    private fun check(ctx: Context) = synchronized(checkLock) {
        // Before anything new is found, so the old release never comes back over it.
        restore(ctx)
        checking = true
        try {
            val abi = "arm64-v8a"
            val stableOnly = !Config(ctx).updateBeta(installed(ctx).versionName.orEmpty())
            val debug = installed(ctx).signingInfo?.apkContentsSigners.orEmpty().any { UpdateCore.ownKey(it.toByteArray()) }
            val conn = open("https://api.github.com/repos/$REPO/releases?per_page=50", ctx)
            val releases = conn.inputStream.bufferedReader().use { JSONArray(it.readText()) }
            val rel = newest(releases, stableOnly, abi, debug)
            // Nothing for this channel yet is not an error: what is installed is the newest.
            latest = rel?.let {
                val apk = requireNotNull(UpdateCore.asset(rel, abi, stableOnly, debug))
                val assets = rel.getJSONArray("assets")
                val checksum = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
                    .firstOrNull { it.optString("name") == apk.getString("name") + ".sha256" }
                val url = apk.getString("browser_download_url")
                if (!url.startsWith("https://")) throw IOException("Invalid update URL")
                JSONObject()
                    .put("version", UpdateCore.version(rel))
                    .put("notes", if (rel.isNull("body")) "" else UpdateCore.notes(rel.optString("body")))
                    .put("apk", url)
                    .put("sha", checksum?.optString("browser_download_url") ?: JSONObject.NULL)
                    .put("digest", apk.optString("digest"))
                    .put("size", apk.getLong("size"))
            }
            kept(ctx).edit().putString("latest", latest?.toString()).putLong("checked", System.currentTimeMillis()).apply()
            checkFailed = false
            if (phase == Phase.FAILED) { phase = Phase.NONE; error = null }
        } catch (_: Exception) {
            checkFailed = true
        } finally { checking = false }
    }

    private val busy get() = phase != Phase.NONE && phase != Phase.FAILED

    private fun allowedNetwork(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return UpdateCore.allowed(Config(ctx).autoUpdate, caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI), cm.isActiveNetworkMetered)
    }

    /**
     * Brings [release]'s APK into the updates folder over several connections at once. What arrived is
     * kept when the download stops, and the next one goes on from there. The same integrity checks
     * apply to kept, manual and scheduled downloads.
     */
    private fun fetch(ctx: Context, release: JSONObject, background: Boolean = false): File {
        fun checkNetwork() {
            if (background && !allowedNetwork(ctx)) throw IOException("Waiting for an allowed network")
        }
        checkNetwork()
        val digest = release.optString("digest")
        val expected = if (digest.startsWith("sha256:")) digest.removePrefix("sha256:") else {
            val url = release.optString("sha")
            if (!url.startsWith("https://")) throw IOException("Missing update checksum")
            parseSha(open(url, ctx).inputStream.bufferedReader().use { it.readLine().orEmpty() })
                ?: throw IOException("Invalid update checksum")
        }
        val version = release.getString("version")
        val size = release.getLong("size")
        val dir = File(ctx.filesDir, "updates").also { it.mkdirs() }
        val target = stagedFile(ctx, version)
        val part = partFile(ctx, version)
        // Left by another version.
        dir.listFiles()?.filter { !it.name.startsWith(target.name) }?.forEach { it.delete() }
        if (!target.isFile) {
            checkNetwork()
            download(ctx, release.getString("apk"), part, size, background) { got -> done = got }
            if (!part.renameTo(target)) throw IOException("Could not keep the downloaded update")
        }
        phase = Phase.VERIFYING
        try {
            UpdateCore.verify(target, size, expected)
            verify(ctx, target, version)
        } catch (e: IOException) {
            target.delete()
            throw e
        }
        return target
    }

    /** The whole file into [part]; throws when it could not be brought. */
    private fun download(ctx: Context, url: String, part: File, size: Long, background: Boolean, progress: (Long) -> Unit) {
        var asked = 0L
        var blocked = false
        fun stop(): Boolean {
            val now = System.nanoTime() / 1_000_000
            if (now - asked > 1000) {
                asked = now
                blocked = background && !allowedNetwork(ctx)
            }
            return cancelled || blocked
        }
        val ranged = ParallelDownloader.probe(url, 1L shl 20)
        try {
            if (ranged != null) {
                if (ranged.total != size) throw IOException("The download is not the published size")
                ParallelDownloader.download(ranged.url, part, size, { stop() }) { got, _ -> progress(got) }
            } else {
                open(url, ctx).inputStream.use { input ->
                    // Only once the server answered: without a network, what is kept stays.
                    ParallelDownloader.segFile(part).delete()
                    part.outputStream().use { out ->
                        val buf = ByteArray(65536)
                        var got = 0L
                        while (true) {
                            if (stop()) throw CancellationException()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got += n
                            if (got > size) throw IOException("Update exceeds the published size")
                            progress(got)
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            if (blocked) throw IOException("Waiting for an allowed network")
            throw e
        }
    }

    /** Stops the download; what arrived is kept for the next try. */
    fun cancel() {
        if (phase == Phase.DOWNLOADING) cancelled = true
    }

    /** One thing at a time: false when an update is already on its way. */
    @Synchronized private fun begin(next: Phase): Boolean {
        // Dismissing Android's prompt doesn't always report back, so asking again is always possible.
        if (busy && phase != Phase.CONFIRM) return false
        error = null; cancelled = false; phase = next
        return true
    }

    /** Downloads the newest release and keeps it until the user installs it. */
    fun download(ctx: Context) {
        val release = latest ?: return
        if (!begin(Phase.DOWNLOADING)) return
        done = UpdateCore.saved(partFile(ctx, release.getString("version")))
        Thread({
            try { fetch(ctx, release); phase = Phase.NONE } catch (_: CancellationException) { phase = Phase.NONE } catch (e: Exception) { fail(e) }
        }, "updater").apply { isDaemon = true; start() }
    }

    /** Hands the downloaded update to Android, after the setting that lets this app install one. */
    fun install(activity: android.app.Activity) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            runCatching { activity.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${activity.packageName}"))) }
            return
        }
        val ctx = activity.applicationContext
        val release = latest ?: return
        if (!begin(Phase.VERIFYING)) return
        Thread({
            try {
                val apk = fetch(ctx, release)
                phase = Phase.INSTALLING
                install(ctx, apk)
            } catch (_: CancellationException) { phase = Phase.NONE } catch (e: Exception) { fail(e) }
        }, "updater").apply { isDaemon = true; start() }
    }

    private fun fail(e: Exception) = fail(e.message ?: e.toString())
    private fun fail(message: String) {
        error = message
        phase = Phase.FAILED
    }

    /** Checks that [apk] is this app, not older, and signed with the same key; throws with the reason otherwise. */
    private fun verify(ctx: Context, apk: File, version: String) {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        // Android 10 leaves signingInfo empty for archives unless GET_SIGNATURES is asked for too.
        val info = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES)
            ?: throw IOException("That file isn't an Android app")
        if (info.packageName != ctx.packageName) throw IOException("That APK is ${info.packageName}, not Aurelio")
        val mine = installed(ctx)
        if (info.versionName != version) throw IOException("APK version does not match the release")
        if (info.longVersionCode <= mine.longVersionCode) {
            throw IOException("That APK is an older version (${info.versionName}); Android won't downgrade")
        }
        @Suppress("DEPRECATION")
        val theirs = (info.signingInfo?.apkContentsSigners ?: info.signatures).orEmpty().map { it.toCharsString() }.toSet()
        val ours = mine.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()
        if (ours.isEmpty() || theirs != ours) throw IOException("That APK is signed with a different key (a debug build?), so it can't update this install")
    }

    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("aurel.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // The server comes back after the update even if it doesn't start on boot.
                Config(ctx).resumeAfterUpdate = ServerService.running
                val done = PendingIntent.getBroadcast(
                    ctx, id, Intent(ctx, UpdateReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(done.intentSender)
            }
        } catch (e: Exception) {
            Config(ctx).resumeAfterUpdate = false
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    // --- background download -------------------------------------------------------------------

    private fun stagedFile(ctx: Context, version: String) = File(File(ctx.filesDir, "updates"), "aurel-$version.apk")
    private fun partFile(ctx: Context, version: String) = File(stagedFile(ctx, version).path + ".part")

    /** "<64 hex>  name" (sha256sum's format) -> the hash. */
    fun parseSha(text: String): String? = Regex("""^\s*([0-9a-fA-F]{64})\b""").find(text)?.groupValues?.get(1)?.lowercase()

    /**
     * Run by [UpdateJobService] on the network the user allowed: looks for a newer release and, if there is
     * one, downloads its APK, checks it (checksum, app, version, signing key) and keeps it for the install,
     * which Android still asks the user to confirm.
     */
    fun autoDownload(ctx: Context, check: Boolean = true) {
        if (Config(ctx).updateStopped || busy || !allowedNetwork(ctx)) return
        if (check) check(ctx)
        val l = latest ?: return
        val version = l.getString("version")
        if (!newer(version, installed(ctx).versionName.orEmpty())) { File(ctx.filesDir, "updates").listFiles()?.forEach { it.delete() }; return }
        if (stagedFile(ctx, version).let { it.isFile && it.length() == l.getLong("size") }) return
        if (!begin(Phase.DOWNLOADING)) return
        done = UpdateCore.saved(partFile(ctx, version))
        try {
            fetch(ctx, l, background = true)
            notifyReady(ctx, version)
        } catch (_: Exception) {
            // What arrived is kept, and the bar offers to go on.
        } finally { phase = Phase.NONE }
    }

    private fun notifyReady(ctx: Context, version: String) {
        val cfg = Config(ctx)
        if (cfg.updateNotified == version) return
        val text = AppLocale.wrap(ctx, cfg.language)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, text.getString(R.string.settings_updates), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, SettingsActivity::class.java).putExtra("updates", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            nm.notify(NOTIFICATION_ID + 1, Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(text.getString(R.string.update_ready_title, version)).setContentText(text.getString(R.string.update_ready_body))
                .setContentIntent(open).setAutoCancel(true).build())
            cfg.updateNotified = version
        }
    }

    private fun installed(ctx: Context): PackageInfo =
        ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)

    private fun open(url: String, ctx: Context): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "Aurelio/${installed(ctx).versionName}")
        conn.setRequestProperty("Accept", if ("api.github.com" in url) "application/vnd.github+json" else "application/octet-stream")
        val code = conn.responseCode
        if (code != 200) {
            conn.disconnect()
            throw IOException("$code from ${URL(url).host}")
        }
        return conn
    }

    /** A stable installation ignores preview builds even when they have a higher version. */
    fun newest(releases: JSONArray, stableOnly: Boolean = false, abi: String = "arm64-v8a", debug: Boolean = false): JSONObject? =
        (0 until releases.length()).mapNotNull { releases.optJSONObject(it) }
            .filter { UpdateCore.asset(it, abi, stableOnly, debug) != null }
            .fold(null as JSONObject?) { best, r ->
                if (best == null || newer(UpdateCore.version(r), UpdateCore.version(best))) r else best
            }

    /**
     * A third number with a second digit is a beta behind that stable: 1.1.0 < 1.1.01 < 1.1.02 < 1.1.1
     * (from 1.0 on a stable number never passes 9). A suffix ("-beta") only breaks ties.
     */
    fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').flatMapIndexed { i, s ->
            val beta = i == 2 && s.length > 1 && !v.startsWith("0.")
            listOf(if (beta) s.take(1) else s, if (beta) s.drop(1) else "0").take(if (i == 2) 2 else 1).map { it.toIntOrNull() ?: 0 }
        }
        val (x, y) = parts(a) to parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return '-' in b && '-' !in a
    }

    /** Result of a PackageInstaller session. */
    class UpdateReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    phase = Phase.CONFIRM
                    askOnPhone(ctx, confirm)
                }
                PackageInstaller.STATUS_SUCCESS -> phase = Phase.NONE
                else -> {
                    Config(ctx).resumeAfterUpdate = false
                    ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
                    // The user said no: the update stays ready.
                    if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) == PackageInstaller.STATUS_FAILURE_ABORTED) phase = Phase.NONE
                    else fail(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android didn't install the update")
                }
            }
        }

        /**
         * Android won't let a background app open the prompt itself, so a notification does;
         * if the Aurel screen is open, the prompt appears straight away.
         */
        private fun askOnPhone(ctx: Context, confirm: Intent) {
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                ctx.startActivity(confirm)
            } catch (_: Exception) {
            }
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val text = AppLocale.wrap(ctx, Config(ctx).language)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, text.getString(R.string.settings_updates), NotificationManager.IMPORTANCE_HIGH))
            val tap = PendingIntent.getActivity(ctx, 0, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nm.notify(
                NOTIFICATION_ID,
                Notification.Builder(ctx, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(text.getString(R.string.settings_updates))
                    .setContentText(text.getString(R.string.update_ready_body))
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}
