package com.aurel.home

import android.content.Intent
import android.net.Uri
import android.widget.LinearLayout
import org.json.JSONObject
import java.io.IOException

/** The services that need a key of the user's own: where to get one, and whether it works. */
enum class ApiKeys(val page: String, val how: Int) {
    Subdl("https://subdl.com/panel/api", R.string.key_how_subdl),
    Subsource("https://subsource.net/dashboard/profile", R.string.key_how_subsource),
    Wyzie("https://sub.wyzie.io/redeem", R.string.key_how_wyzie),
    Oscom("https://www.opensubtitles.com/en/consumers", R.string.key_how_oscom),
    Tmdb("https://www.themoviedb.org/settings/api", R.string.key_how_tmdb);

    /** Asks the service something small with [key]; throws when it is refused. Blocking. */
    fun test(key: String) {
        val imdb = "tt1375666"
        when (this) {
            Subdl -> Stremio.get(SubtitleSourcesCore.subdlUrl(key, imdb, null, null, listOf("eng")))
            Wyzie -> Stremio.get(SubtitleSourcesCore.wyzieUrl(key, imdb, null, null, listOf("eng")))
            Subsource -> Stremio.get(SubtitleSourcesCore.subsourceMovieUrl(imdb, null), headers = mapOf("X-API-Key" to key))
            // Its search answers any key: only asking for a file tells. One of the day's downloads is used.
            Oscom -> try {
                val headers = SubtitleSourcesCore.oscomHeaders(key)
                val found = SubtitleSourcesCore.oscom(JSONObject(String(Stremio.get(SubtitleSourcesCore.oscomUrl(imdb, null, null, listOf("eng")), headers = headers))))
                val file = found.firstOrNull()?.url?.toLong() ?: throw IOException("Nothing to try it with")
                Stremio.get("${SubtitleSourcesCore.OSCOM_API}/download", body = JSONObject().put("file_id", file).toString(), headers = headers)
            } catch (e: Stremio.HttpError) {
                // 406: the day's downloads are used up, so the key itself was taken.
                if (e.code != 406) throw e
            }
            Tmdb -> com.aurel.home.Tmdb.test(key)
        }
    }
}

/** Under a key's field: how to get one, the page that gives it, and a test of what was typed. */
fun MobileActivity.keyHelp(design: MobileUi, parent: LinearLayout, field: MobileUi.Field, service: ApiKeys) {
    parent.addView(design.text(getString(service.how), TypeStyle.BodySmall, design.p.onSurfaceVariant), design.lp(top = Space.XS))
    val row = design.row()
    row.addView(design.button(getString(R.string.key_get), ButtonKind.Text, Icon.OpenExternal, compact = true) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(service.page))) }.onFailure { design.snackbar(service.page, long = true) }
    })
    row.addView(design.button(getString(R.string.key_test), ButtonKind.Text, compact = true) {
        val key = field.value.trim()
        if (key.isEmpty()) field.error(getString(R.string.key_empty))
        else {
            field.note(getString(R.string.key_testing))
            background({ service.test(key) }) { r ->
                r.onSuccess { field.note(getString(R.string.key_works)) }
                r.onFailure { e ->
                    val refused = (e as? Stremio.HttpError)?.code in listOf(401, 403)
                    field.error(if (refused) getString(R.string.key_refused) else getString(R.string.key_failed, (e as? IOException)?.message ?: e.javaClass.simpleName))
                }
            }
        }
    })
    parent.addView(row)
}
