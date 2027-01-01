package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * What Aurelio sends to the stats worker of Aurel Server and Aurel Player (dashboard.medram.win). Two separate things:
 * a suggestion or problem the user writes and sends themselves, and the anonymous usage report, which has its own
 * random id and a switch in Settings. Neither carries a title, a file, an address, a key or a token.
 */
object FeedbackCore {
    const val FEEDBACK_URL = "https://dashboard.medram.win/feedback"
    const val USAGE_URL = "https://aurel-stats.medram.win/p"
    const val KOFI = "https://ko-fi.com/medram"
    const val APP = "aurelio"
    const val MAX = 4000

    class Device(val brand: String, val model: String, val android: String, val sdk: Int, val abi: String, val language: String)

    fun valid(body: String) = body.trim().length in 10..MAX

    /** The report the dashboard's inbox takes; [id] stays the same when an unchanged report is sent again. */
    fun feedback(id: String, problem: Boolean, body: String, version: String, versionCode: Long, d: Device): JSONObject {
        require(valid(body))
        return JSONObject().put("app", APP).put("id", id).put("type", if (problem) "bug" else "suggestion").put("body", body.trim())
            .put("version", version).put("version_code", versionCode)
            .put("device", JSONObject().put("brand", d.brand).put("model", d.model).put("name", "${d.brand} ${d.model}")
                .put("android", d.android).put("sdk", d.sdk.toString()).put("abi", d.abi).put("language", d.language))
    }

    enum class Sent { OK, LIMIT, FAILED }

    /** Sent only when the worker answers with this report's own id. */
    fun answer(id: String, code: Int, response: String): Sent {
        if (code == 429) return Sent.LIMIT
        if (code !in 200..201) return Sent.FAILED
        val o = runCatching { JSONObject(response) }.getOrNull() ?: return Sent.FAILED
        return if (o.optBoolean("ok") && o.optString("id") == id) Sent.OK else Sent.FAILED
    }

    class Phone(
        val versionCode: Long, val version: String, val sdk: Int, val release: String, val patch: String, val abi: String, val cores: Int,
        val brand: String, val maker: String, val model: String, val ramMb: Long, val diskGb: Long, val freeGb: Long,
        val screen: String, val dpi: Int, val tv: Boolean, val language: String, val look: String,
    )

    /** The anonymous report: the phone, the app, and which of Aurelio's parts are in use, as names only. */
    fun usage(id: String, p: Phone, features: List<String>): JSONObject = JSONObject()
        .put("app", APP).put("id", id)
        .put("vc", p.versionCode).put("vn", p.version)
        .put("sdk", p.sdk).put("rel", p.release).put("patch", p.patch)
        .put("abi", p.abi).put("cores", p.cores)
        .put("model", "${p.maker} ${p.model}").put("brand", p.brand).put("code", p.model)
        .put("ram", p.ramMb).put("disk", p.diskGb).put("dfree", p.freeGb)
        .put("scr", p.screen).put("dpi", p.dpi).put("tv", p.tv)
        .put("lang", p.language).put("theme", p.look)
        .put("feat", JSONArray(features))
}
