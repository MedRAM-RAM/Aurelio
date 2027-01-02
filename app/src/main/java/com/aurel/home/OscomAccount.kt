package com.aurel.home

import org.json.JSONObject
import java.io.IOException

/**
 * The user's OpenSubtitles.com account: signed in with name and password, so no key of their own is needed.
 * The service still wants the app's key: the built-in one, or one the user typed.
 */
class OscomAccount(private val cfg: Config) {
    val key: String get() = cfg.oscomKey.ifEmpty { BuildConfig.OSCOM_API_KEY }

    val signedIn: Boolean get() = cfg.oscomUser.isNotEmpty() && cfg.oscomPassword.isNotEmpty()

    /** Asked only for an account or a key of the user's own: the app's key alone is not for everyone to spend. */
    val usable: Boolean get() = key.isNotEmpty() && (signedIn || cfg.oscomKey.isNotEmpty())

    /** Checks name and password with the service and keeps them; throws when it refuses. Blocking. */
    fun signIn(user: String, password: String) {
        val (token, host) = login(user, password)
        cfg.oscomUser = user; cfg.oscomPassword = password; cfg.oscomToken = token; cfg.oscomHost = host
    }

    fun signOut() {
        cfg.oscomUser = ""; cfg.oscomPassword = ""; cfg.oscomToken = ""; cfg.oscomHost = ""
    }

    private fun login(user: String, password: String): Pair<String, String> {
        val answer = JSONObject(String(Stremio.get("${SubtitleSourcesCore.OSCOM_API}/login",
            body = JSONObject().put("username", user).put("password", password).toString(), headers = SubtitleSourcesCore.oscomHeaders(key))))
        val token = answer.optString("token")
        if (token.isEmpty()) throw IOException("OpenSubtitles.com gave no token")
        return token to SubtitleSourcesCore.oscomHost(answer.optString("base_url"))
    }

    /** [path] under the account's server, e.g. "/download"; [body] makes it a POST. A token that ran out is renewed once. */
    fun call(url: String, body: String? = null): ByteArray {
        fun ask(): ByteArray {
            var address = url
            var headers = SubtitleSourcesCore.oscomHeaders(key)
            if (signedIn) {
                if (cfg.oscomToken.isEmpty()) login(cfg.oscomUser, cfg.oscomPassword).let { cfg.oscomToken = it.first; cfg.oscomHost = it.second }
                headers = headers + ("Authorization" to "Bearer ${cfg.oscomToken}")
                address = url.replaceFirst(SubtitleSourcesCore.OSCOM_API, "https://${cfg.oscomHost}/api/v1")
            }
            return Stremio.get(address, body = body, headers = headers)
        }
        return try {
            ask()
        } catch (e: Stremio.HttpError) {
            if (e.code != 401 || !signedIn) throw e
            cfg.oscomToken = ""
            ask()
        }
    }
}
