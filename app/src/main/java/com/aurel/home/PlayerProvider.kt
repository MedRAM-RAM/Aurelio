package com.aurel.home

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * How Aurel Player on the same phone signs in with nothing typed: `people` lists who has an account,
 * `link` (with the id of one of them) gives that person's link on 127.0.0.1, and the server is started
 * when it is off. Only the real player, known by its signature, is answered.
 */
class PlayerProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context?.applicationContext ?: return null
        // The system vouches for the uid; the name of the package is only looked up from it.
        if (ctx.packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty().none { isPlayer(ctx, it) }) return failure("caller")
        val identity = Binder.clearCallingIdentity()
        return try {
            val accounts = ServerHost.accounts(ctx)
            accounts.ensureOwner(Build.MODEL.orEmpty().take(30).ifBlank { "Owner" })
            when (method) {
                "people" -> {
                    val waits = wake(ctx)
                    val list = JSONArray(accounts.people().map { JSONObject().put("id", it.id).put("name", it.name).put("admin", it.admin) })
                    Bundle().apply { putString("people", list.toString()); waits?.let { putString("error", it) } }
                }
                "link" -> wake(ctx)?.let(::failure) ?: accounts.people().firstOrNull { it.id == arg }?.let { p ->
                    Bundle().apply { putString("key", p.key); putInt("port", MediaHost.instance?.server?.port ?: LinkServer.PORT); putString("serverId", accounts.serverId) }
                } ?: failure("no_user")
                else -> null
            }
        } catch (_: Exception) {
            failure("failed")
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    /** Null when the server answers; "starting" while it is on its way; "gateway" when another app holds the port. */
    private fun wake(ctx: Context): String? {
        val host = MediaHost.instance
        if (host != null) return when { host.serverProblem != null -> "gateway"; host.server.running -> null; else -> "starting" }
        if (ServerService.active) return "starting"
        // Android may forbid a start from the background; the next question says so.
        if (denied) { denied = false; return "off" }
        // The question can be what starts this app: the service is asked for once the app is up, as it has only
        // a few seconds to show its notification.
        main.post { if (!ServerService.active) runCatching { ServerService.start(ctx) }.onFailure { denied = true } }
        return "starting"
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var denied = false

    private fun failure(why: String) = Bundle().apply { putString("error", why) }

    @Suppress("DEPRECATION")
    private fun isPlayer(ctx: Context, pkg: String): Boolean {
        if (pkg != PLAYER_PACKAGE) return false
        val pm = ctx.packageManager
        val signatures = runCatching {
            if (Build.VERSION.SDK_INT >= 28) pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.let {
                if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
            } else pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
        }.getOrNull().orEmpty()
        return signatures.any { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } == PLAYER_CERT_SHA256 }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val PLAYER_PACKAGE = "com.medram.aurelplayer"
        private const val PLAYER_CERT_SHA256 = "345506c510e3e7c88c16c550b813d9f6265d1b300c556d5b4714ea14c20c5d69"
    }
}
