package com.aurel.home

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Anonymous numbers that say how many use Aurelio and on what phones, for the dashboard Aurel Server and Aurel Player
 * report to. Sent every 5 minutes while the app is on screen, under a random id of its own, and never again once the
 * switch in Settings is off. Builds for testing never send. What is sent: [FeedbackCore.usage].
 */
object Usage {
    private const val FIRST_MS = 15_000L
    private const val EVERY_MS = 5 * 60_000L

    private val ui = Handler(Looper.getMainLooper())
    private val net = Executors.newSingleThreadExecutor()
    private var started = false
    private var visible = 0
    private var sentAt = 0L
    private lateinit var app: Application

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("usage", Context.MODE_PRIVATE)
    fun on(ctx: Context) = prefs(ctx).getBoolean("on", true)
    fun setOn(ctx: Context, value: Boolean) = prefs(ctx).edit().putBoolean("on", value).apply()

    private val loop = object : Runnable {
        override fun run() { send(); ui.postDelayed(this, EVERY_MS) }
    }

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext as Application
        if (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) return
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { if (visible++ == 0) ui.postDelayed(loop, FIRST_MS) }
            override fun onActivityStopped(activity: Activity) {
                if (--visible > 0) return
                ui.removeCallbacks(loop)
                if (sentAt > 0 && SystemClock.elapsedRealtime() - sentAt > 60_000) send()
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun send() {
        if (!on(app)) return
        val report = runCatching { report(app) }.getOrNull() ?: return
        net.execute {
            runCatching { post(FeedbackCore.USAGE_URL, report) }
            sentAt = SystemClock.elapsedRealtime()
        }
    }

    private fun id(ctx: Context): String = prefs(ctx).getString("id", null) ?: UUID.randomUUID().toString().also { prefs(ctx).edit().putString("id", it).apply() }

    private fun report(ctx: Context): JSONObject {
        val cfg = Config(ctx)
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        val memory = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java)?.getMemoryInfo(it) }
        val disk = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val m = ctx.resources.displayMetrics
        val tv = ctx.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
        val features = buildList {
            if (ServerService.running) add("server")
            if (cfg.libraryAddon) add("addon")
            if (cfg.onlineAddon) add("online")
            if (cfg.traktUser.isNotBlank()) add("trakt")
            if (cfg.autostart) add("boot")
            if (AppLock.enabled(ctx)) add("lock")
            addAll(AppsCore.report(Players.list(ctx), System.currentTimeMillis()))
        }
        val phone = FeedbackCore.Phone(code, info.versionName.orEmpty(), Build.VERSION.SDK_INT, Build.VERSION.RELEASE.orEmpty(), Build.VERSION.SECURITY_PATCH.orEmpty(),
            Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), Runtime.getRuntime().availableProcessors(), Build.BRAND.orEmpty(), Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty(),
            memory.totalMem shr 20, (disk?.totalBytes ?: 0) shr 30, (disk?.availableBytes ?: 0) shr 30, "${m.widthPixels}x${m.heightPixels}", m.densityDpi, tv,
            Locale.getDefault().language, cfg.look.name.lowercase(Locale.ROOT))
        return FeedbackCore.usage(id(ctx), phone, features)
    }

    /** POSTs JSON and answers the status and, for a 2xx, the body. Blocks: never on the main thread. */
    fun post(url: String, body: JSONObject): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 20_000; c.requestMethod = "POST"; c.instanceFollowRedirects = false
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8"); c.setRequestProperty("User-Agent", "Aurelio")
        try {
            c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = c.responseCode
            return status to if (status in 200..299) c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } else ""
        } finally { c.disconnect() }
    }
}
