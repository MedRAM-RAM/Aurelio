package com.aurel.home

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Remembers which apps play from Aurelio ([AppsCore]), for the user's own list and the anonymous report. */
object Players {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("players", Context.MODE_PRIVATE)

    fun list(ctx: Context): List<AppsCore.Count> = AppsCore.parse(runCatching { JSONObject(prefs(ctx).getString("list", null) ?: "{}") }.getOrDefault(JSONObject()))

    @Synchronized fun opened(ctx: Context, id: String, label: String) =
        prefs(ctx).edit().putString("list", AppsCore.json(AppsCore.opened(list(ctx), id, label, System.currentTimeMillis())).toString()).apply()

    fun opened(ctx: Context, app: AppsCore.App) = opened(ctx, app.id, app.label)

    fun forget(ctx: Context) = prefs(ctx).edit().clear().apply()

    /** An app opened by its package, as the phone calls it when it is not one of the known ones. */
    fun openedPackage(ctx: Context, pkg: String) {
        val known = AppsCore.byPackage(pkg)
        picked = (known?.id ?: pkg) to System.currentTimeMillis()
        if (known != null) return opened(ctx, known)
        val label = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        opened(ctx, pkg, label)
    }

    /** The one last picked from Aurelio: what it then asks for is no second opening. */
    @Volatile private var picked: Pair<String, Long>? = null

    private val sessions = ConcurrentHashMap<String, Long>()
    private const val SESSION_MS = 30 * 60_000L

    /** [app] plays [what]: one opening, however many requests it makes, until it was silent for a while. */
    fun plays(ctx: Context, app: AppsCore.App?, what: String) {
        val key = "${app?.id}|$what"; val now = System.currentTimeMillis()
        if (sessions.size > 200) sessions.clear()
        val before = sessions.put(key, now)
        picked?.let { (id, at) -> if (now - at < SESSION_MS && (app == null || app.id == id)) return }
        if (before == null || now - before > SESSION_MS) opened(ctx, app?.id ?: OTHER, app?.label ?: "")
    }

    /** One that did not say what it is. */
    const val OTHER = "other"

    /** Android says which player the user picked in the list. */
    class Chosen : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            @Suppress("DEPRECATION")
            val picked = intent.getParcelableExtra<ComponentName>(Intent.EXTRA_CHOSEN_COMPONENT) ?: return
            openedPackage(ctx, picked.packageName)
        }
    }
}
