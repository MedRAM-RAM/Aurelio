package com.aurel.home

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PersistableBundle
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** Settings > Addons: Stremio addons (Nuvio uses the same ones), sorted by what they give: sources, subtitles, catalogs and metadata. */
class AddonsActivity : MobileActivity() {
    private val p get() = design.p
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = design.page(null, getString(R.string.addons_title), back = true)
        design.topAction(Icon.Refresh, getString(R.string.addons_refresh)) { refresh() }
        design.topAction(Icon.Plus, getString(R.string.addons_add)) { addSheet() }
        page.addView(design.text(getString(R.string.addons_body), TypeStyle.BodyMedium, p.onSurfaceVariant))
        list = design.column(); page.addView(list)
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onResumeUnlocked() {
        offerLink()
        mediaCall("GET", "discover/addons") { r -> r.onFailure { design.snackbar(it.text()) }.onSuccess(::draw) }
    }

    /** Reads every addon again: after its settings changed on its page, its lists and what it gives change too. */
    private fun refresh() {
        design.snackbar(getString(R.string.addons_refreshing))
        mediaCall("POST", "discover/addons/refresh") { r -> r.onFailure { design.snackbar(it.text(), long = true) }.onSuccess { draw(it); design.snackbar(getString(R.string.addons_refreshed)) } }
    }

    private fun draw(o: JSONObject) {
        list.removeAllViews()
        builtInSubtitles()
        playback()
        val all = o.objects("addons")
        if (all.isEmpty()) { list.addView(design.state(Icon.Plug, getString(R.string.addons_none), getString(R.string.addons_none_body), getString(R.string.addons_add)) { addSheet() }, design.lp(top = Space.LG)); transfer(); return }
        val sections = listOf("sources" to R.string.addons_sources, "subtitles" to R.string.addons_subtitles, "catalogs" to R.string.addons_catalogs)
        val bodies = mapOf("sources" to R.string.addons_sources_body, "subtitles" to R.string.addons_subtitles_body, "catalogs" to R.string.addons_catalogs_body)
        for ((kind, title) in sections) {
            val mine = all.filter { a -> kind in a.strings("kinds") }
            if (mine.isEmpty()) continue
            val g = design.group(list, getString(title), getString(bodies.getValue(kind)))
            for (a in mine) g.item(row(a, kind))
        }
        val other = all.filter { it.strings("kinds").isEmpty() }
        if (other.isNotEmpty()) { val g = design.group(list, getString(R.string.addons_other)); for (a in other) g.item(row(a, "")) }
        transfer()
    }

    /** Everything set up here as one code, for another phone. */
    private fun transfer() {
        val g = design.group(list, getString(R.string.setup_title), getString(R.string.setup_body))
        g.item(design.listRow(Icon.Copy, getString(R.string.setup_copy), getString(R.string.setup_copy_body)) { copyCode() }.view)
        g.item(design.listRow(Icon.Download, getString(R.string.setup_paste), getString(R.string.setup_paste_body)) { codeSheet() }.view)
    }

    private fun copyCode() {
        val cfg = Config(this)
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
        val cfg = Config(this)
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
            MediaHost.call(this, "POST", "discover/addons/order", body = JSONObject().put("urls", JSONArray(setup.addons.map { it.url }))) to failed
        }) { r ->
            r.onFailure { design.snackbar(it.text(), long = true) }
            r.onSuccess { (addons, failed) ->
                draw(addons)
                design.snackbar(if (failed == 0) getString(R.string.setup_done) else getString(R.string.setup_done_partly, failed), long = true)
            }
        }
    }

    /** The addons a list names: the user picks, and they are added one after the other. */
    private fun listSheet(link: String) {
        design.snackbar(getString(R.string.repo_reading))
        mediaCall("POST", "discover/repository", body = JSONObject().put("url", link)) { r ->
            r.onFailure { design.snackbar(it.text(), long = true) }
            r.onSuccess { repo ->
                val entries = repo.objects("addons")
                val s = design.sheet(repo.optString("name").ifEmpty { getString(R.string.repo_title) }, getString(R.string.repo_body))
                val fresh = entries.filter { !it.optBoolean("installed") }
                // A short list is taken whole unless the user leaves some out; from a long one the user picks.
                val chosen = LinkedHashMap<String, String>()
                if (fresh.size <= 15) fresh.forEach { chosen[it.optString("url")] = it.optString("name") }
                for (e in entries) {
                    val url = e.optString("url"); val name = e.optString("name"); val about = short(e.optString("description")).ifEmpty { null }
                    if (e.optBoolean("installed")) s.body.addView(design.listRow(Icon.Check, name, getString(R.string.repo_installed), Trailing.None).view)
                    else s.body.addView(design.switchRow(null, name, about, url in chosen) { on -> if (on) chosen[url] = name else chosen.remove(url) }.row.view)
                }
                if (fresh.isNotEmpty()) s.actions(getString(R.string.repo_add)) {
                    if (chosen.isEmpty()) { design.snackbar(getString(R.string.repo_none_chosen)); return@actions false }
                    addAll(chosen.toMap()); true
                } else s.done()
                s.show()
            }
        }
    }

    private fun addAll(addons: Map<String, String>) {
        design.snackbar(getString(R.string.repo_adding))
        background({
            val failed = addons.mapNotNull { (url, name) ->
                runCatching { MediaHost.call(this, "POST", "discover/addons", body = JSONObject().put("url", url)) }.exceptionOrNull()?.let { name to it.message.orEmpty() }
            }
            MediaHost.call(this, "GET", "discover/addons") to failed
        }) { r ->
            r.onFailure { design.snackbar(it.text(), long = true) }
            r.onSuccess { (now, failed) ->
                draw(now)
                if (failed.isEmpty()) design.snackbar(getString(R.string.addons_added)) else notAdded(failed)
            }
        }
    }

    /** What could not be added and why, each on its line; too much for a snackbar. */
    private fun notAdded(failed: List<Pair<String, String>>) {
        val s = design.sheet(getString(R.string.addons_not_added), getString(R.string.addons_not_added_hint))
        for ((name, why) in failed) s.body.addView(design.listRow(null, name, why, Trailing.None).view)
        s.done(); s.show()
    }

    private fun short(text: String) = if (text.length <= 90) text else text.take(90).trimEnd() + "…"

    /** The subtitle addon inside the app: installing it is giving it a key. */
    private fun builtInSubtitles() {
        val cfg = Config(this)
        val g = design.group(list, getString(R.string.own_subs), getString(R.string.own_subs_body))
        g.item(design.listRow(Icon.Key, getString(if (cfg.subtitleSources) R.string.own_subs_keys else R.string.own_subs_install),
            getString(if (cfg.subtitleSources) R.string.own_subs_on else R.string.own_subs_off)) { subtitleSheet() }.view)
    }

    private fun subtitleSheet() {
        val cfg = Config(this)
        val s = design.sheet(getString(R.string.own_subs), getString(R.string.own_subs_sheet))
        val subdl = design.field(s.body, "SubDL", cfg.subdlKey, secret = true)
        keyHelp(design, s.body, subdl, ApiKeys.Subdl)
        val subsource = design.field(s.body, "SubSource", cfg.subsourceKey, secret = true)
        keyHelp(design, s.body, subsource, ApiKeys.Subsource)
        val wyzie = design.field(s.body, "Wyzie", cfg.wyzieKey, secret = true)
        keyHelp(design, s.body, wyzie, ApiKeys.Wyzie)
        // OpenSubtitles.com: the account. A key is asked only when this build carries none of its own.
        val account = OscomAccount(cfg)
        val user = design.field(s.body, getString(R.string.oscom_user), cfg.oscomUser)
        val password = design.field(s.body, getString(R.string.oscom_password), "", secret = true,
            supporting = getString(if (account.signedIn) R.string.oscom_signed_in else R.string.oscom_sign_in_body))
        val ownKey = if (BuildConfig.OSCOM_API_KEY.isNotEmpty() && cfg.oscomKey.isEmpty()) null
            else design.field(s.body, getString(R.string.oscom_key), cfg.oscomKey, secret = true).also { keyHelp(design, s.body, it, ApiKeys.Oscom) }
        val actions = design.row()
        actions.addView(design.button(getString(R.string.oscom_sign_in), ButtonKind.Tonal, compact = true) {
            ownKey?.let { cfg.oscomKey = it.value }
            val name = user.value.trim(); val word = password.value
            when {
                name.isEmpty() || word.isEmpty() -> password.error(getString(R.string.oscom_need_both))
                account.key.isEmpty() -> password.error(getString(R.string.oscom_need_key))
                else -> {
                    password.note(getString(R.string.key_testing))
                    background({ account.signIn(name, word) }) { r ->
                        r.onSuccess { cfg.subtitleSources = true; password.edit.setText(""); password.note(getString(R.string.oscom_signed_in)) }
                        r.onFailure { e ->
                            val refused = (e as? Stremio.HttpError)?.code in listOf(401, 403)
                            password.error(if (refused) getString(R.string.oscom_refused) else getString(R.string.key_failed, e.message ?: e.javaClass.simpleName))
                        }
                    }
                }
            }
        })
        actions.addView(design.button(getString(R.string.oscom_sign_out), ButtonKind.Text, compact = true) {
            account.signOut(); password.note(getString(R.string.oscom_signed_out))
        })
        s.body.addView(actions)
        fun save(on: Boolean) {
            cfg.subdlKey = subdl.edit.text.toString(); cfg.subsourceKey = subsource.edit.text.toString()
            cfg.wyzieKey = wyzie.edit.text.toString(); ownKey?.let { cfg.oscomKey = it.value }
            cfg.subtitleSources = on
            s.close(); onResumeUnlocked()
        }
        s.body.addView(design.button(getString(if (cfg.subtitleSources) R.string.common_save else R.string.own_subs_install), ButtonKind.Filled, Icon.Plus, large = true) {
            if (listOf(subdl, subsource, wyzie).all { it.value.isBlank() } && ownKey?.value.isNullOrBlank() && !account.signedIn) password.error(getString(R.string.own_subs_need_key))
            else save(true)
        }, design.lp(top = Space.LG))
        if (cfg.subtitleSources) s.body.addView(design.button(getString(R.string.common_remove), ButtonKind.DangerText) { save(false) }, design.lp(top = Space.XS))
        s.done(); s.show()
    }

    /** What comes with the app for playing, beside the Stremio addons: each can be switched off. */
    private fun playback() {
        val cfg = Config(this)
        val g = design.group(list, getString(R.string.addons_playback), getString(R.string.addons_playback_body))
        fun line(title: Int, body: Int, on: Boolean, set: (Boolean) -> Unit) =
            g.item(design.switchRow(null, getString(title), getString(body), on) { set(it) }.row.view)
        line(R.string.addons_skip, R.string.addons_skip_body, cfg.skipSegments) { cfg.skipSegments = it }
        line(R.string.addons_previews, R.string.addons_previews_body, cfg.seekPictures) { cfg.seekPictures = it }
    }

    private fun row(a: JSONObject, kind: String): LinearLayout {
        val about = a.strings("catalogs").take(3).takeIf { kind == "catalogs" && it.isNotEmpty() }?.joinToString(", ") ?: short(a.optString("description"))
        val detail = listOfNotNull(about.ifEmpty { null }, if (a.optBoolean("needsSetup")) getString(R.string.addons_needs_setup) else health(a)).joinToString("\n")
        val s = design.switchRow(null, a.optString("name") + "  " + a.optString("version"), detail.ifEmpty { null }, a.optBoolean("enabled")) { on ->
            mediaCall("POST", "discover/addons/toggle", body = JSONObject().put("url", a.getString("url")).put("enabled", on)) { r -> r.onFailure { e -> design.snackbar(e.text()) } }
        }
        s.row.end.addView(design.iconButton(Icon.Info, getString(R.string.addons_details)) { details(a) }, 0)
        return s.row.view
    }

    /** How the addon answered lately; null before it was asked anything. */
    private fun health(a: JSONObject): String? {
        val h = a.optJSONObject("health") ?: return null
        val ms = h.optLong("ms")
        return when {
            h.optInt("fails") > 0 -> getString(if (h.optBoolean("resting")) R.string.addons_resting else R.string.addons_failing, h.text("error").orEmpty())
            ms > 0 -> getString(if (ms > 5000) R.string.addons_slow else R.string.addons_fast, ms / 1000.0)
            else -> null
        }
    }

    private fun details(a: JSONObject) {
        val s = design.sheet(a.optString("name"), a.optString("version"))
        a.optString("description").takeIf { it.isNotEmpty() }?.let { s.body.addView(design.text(it, TypeStyle.BodyMedium, p.onSurfaceVariant)) }
        val kinds = a.strings("kinds").map { getString(when (it) { "sources" -> R.string.addons_sources; "subtitles" -> R.string.addons_subtitles; else -> R.string.addons_catalogs }) }
        fun line(label: Int, values: List<String>) {
            if (values.isEmpty()) return
            s.body.addView(design.text(getString(label), TypeStyle.TitleSmall), design.lp(top = Space.MD))
            s.body.addView(design.text(values.joinToString(", "), TypeStyle.BodyMedium, p.onSurfaceVariant))
        }
        line(R.string.addons_gives, kinds)
        line(R.string.addons_types, a.strings("types"))
        line(R.string.addons_lists, a.strings("catalogs"))
        health(a)?.let { line(R.string.addons_health, listOf(it)) }
        StremioApp.installLink(a.optString("url"))?.let { link ->
            s.body.addView(design.button(getString(R.string.addons_to_stremio), ButtonKind.Tonal, Icon.OpenExternal) {
                if (!StremioApp.open(this, link)) design.snackbar(getString(R.string.lib_stremio_none), long = true)
            }, design.lp(top = Space.LG))
        }
        a.text("configure")?.let { page ->
            s.body.addView(design.button(getString(R.string.addons_configure), ButtonKind.Tonal, Icon.OpenExternal) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }.onFailure { design.snackbar(it.text()) }
            }, design.lp(top = Space.LG))
            s.body.addView(design.text(getString(R.string.addons_configure_body), TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.XS))
        }
        s.body.addView(design.text(a.optString("url"), TypeStyle.BodySmall, p.onSurfaceVariant).apply { setTextIsSelectable(true) }, design.lp(top = Space.MD))
        val actions = design.row()
        fun act(label: String, kind: ButtonKind, path: String, extra: JSONObject.() -> Unit = {}) = actions.addView(design.button(label, kind, compact = true) {
            mediaCall("POST", "discover/addons/$path", body = JSONObject().put("url", a.getString("url")).apply(extra)) { r ->
                r.onSuccess { s.close(); draw(it) }.onFailure { e -> design.snackbar(e.text()) }
            }
        })
        act(getString(R.string.discover_up), ButtonKind.Tonal, "move") { put("up", true) }
        act(getString(R.string.discover_down), ButtonKind.Tonal, "move") { put("up", false) }
        act(getString(R.string.common_remove), ButtonKind.DangerText, "remove")
        s.body.addView(actions, design.lp(top = Space.LG))
        s.done(); s.show()
    }

    /** A link another app or an addon's page opened ("Install"): shown to the user, who decides. */
    private fun offerLink() {
        val link = intent?.data?.toString() ?: return
        intent.data = null
        // The site's "Install in Aurelio" button: the built-in addon, which the user still installs by hand.
        if (link.startsWith("aurelio://addon/subtitles")) subtitleSheet() else addSheet(link)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }

    private fun addSheet(link: String = "") {
        val s = design.sheet(getString(R.string.addons_add), getString(R.string.addons_add_body))
        val url = design.field(s.body, getString(R.string.discover_addon_link), link, hint = "https://…/manifest.json")
        s.body.addView(design.button(getString(R.string.addons_paste), ButtonKind.Text, Icon.Copy, compact = true) {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
            if (!clip.isNullOrBlank()) url.edit.setText(clip.trim())
        }, design.lp(top = Space.SM))
        s.body.addView(design.button(getString(R.string.repo_own), ButtonKind.Text, Icon.Plug, compact = true) {
            s.close(); listSheet(RepoCore.OWN)
        }, design.lp(top = Space.XS))
        s.actions(getString(R.string.discover_add)) {
            url.error(null)
            val text = url.value.trim()
            when {
                text.isEmpty() -> { url.error(getString(R.string.discover_addon_link_missing)); return@actions false }
                SetupCode.isCode(text) -> useCode(text)
                RepoCore.isList(text) -> listSheet(text)
                else -> mediaCall("POST", "discover/addons", body = JSONObject().put("url", text)) { r ->
                    r.onSuccess { draw(it); design.snackbar(getString(R.string.addons_added)) }.onFailure { e -> notAdded(listOf(StremioCore.host(StremioCore.normalizeUrl(text) ?: text) to e.text())) }
                }
            }
            true
        }
        s.show()
    }
}
