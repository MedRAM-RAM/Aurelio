package com.aurel.home

import android.content.Context
import android.widget.LinearLayout
import java.util.Locale

/** A language's name in the app's language. */
fun Context.tongueName(code: String): String {
    val here = resources.configuration.locales[0]
    return Locale.forLanguageTag(code).getDisplayLanguage(here).replaceFirstChar { it.titlecase(here) }
}

private fun Context.tongues(codes: List<String>) = codes.joinToString(getString(R.string.list_comma)) { tongueName(it) }
private fun Context.resolutionName(r: Int) = if (r == 2160) "4K" else ltr("${r}p")

/** What a profile asks for, in one line. */
fun Context.profileSummary(p: ProfileCore.Profile): String = listOfNotNull(
    p.audio.takeIf { it.isNotEmpty() }?.let { getString(R.string.profile_sum_audio, tongues(it)) },
    p.subs.takeIf { it.isNotEmpty() }?.let { getString(R.string.profile_sum_subs, tongues(it)) },
    p.resolution.takeIf { it > 0 }?.let { getString(R.string.profile_sum_max, resolutionName(it)) },
    p.maxGb.takeIf { it > 0 }?.let { getString(R.string.profile_sum_max, sizeLabel(it * (1L shl 30))) },
    p.minSeeders.takeIf { it > 0 }?.let { getString(R.string.profile_sum_seeders, ltr("$it")) },
).joinToString(" · ")

/** The profile of one title: none, one of the user's, a new one, or changing the one it has. */
fun MobileUi.chooseProfile(cfg: Config, imdb: String, changed: () -> Unit) {
    val all = cfg.profiles
    val now = cfg.profileOf(imdb)
    val options = mutableListOf<Pair<String, String?>>(activity.getString(R.string.profile_none) to null)
    all.forEach { options += it.name to activity.profileSummary(it) }
    val add = if (all.size < ProfileCore.MOST) options.size.also { options += activity.getString(R.string.profile_new) to activity.getString(R.string.profiles_body) } else -1
    val edit = if (now != null) options.size.also { options += activity.getString(R.string.profile_edit, now.name) to null } else -1
    choose(activity.getString(R.string.profile_title), options, if (now == null) 0 else all.indexOf(now) + 1) { i ->
        when (i) {
            add -> editProfile(cfg, null) { p -> if (p != null) { cfg.setProfile(imdb, p.id); changed() } }
            edit -> editProfile(cfg, now) { changed() }
            else -> { cfg.setProfile(imdb, all.getOrNull(i - 1)?.id); changed() }
        }
    }
}

/** Makes or changes a profile; [done] gets it as saved, or null when it was deleted. */
fun MobileUi.editProfile(cfg: Config, profile: ProfileCore.Profile?, done: (ProfileCore.Profile?) -> Unit) {
    val ctx = activity
    fun str(id: Int) = ctx.getString(id)
    var p = profile ?: ProfileCore.Profile(System.currentTimeMillis().toString(36), "")
    val s = sheet(str(if (profile == null) R.string.profile_new else R.string.profile_title))
    val name = field(s.body, str(R.string.profile_name), p.name, hint = str(R.string.profile_name_hint))
    val box: LinearLayout = column(); s.body.addView(box, lp(top = Space.LG))

    fun draw() {
        box.removeAllViews()
        val g = group(box)
        fun languages(icon: Icon, title: Int, now: List<String>, set: (List<String>) -> Unit) = g.item(listRow(icon, str(title), value = if (now.isEmpty()) str(R.string.profile_any) else ctx.tongues(now)) {
            chooseLanguages(str(title), now) { set(it); draw() }
        }.view)
        languages(Icon.Mic, R.string.profile_audio, p.audio) { p = p.copy(audio = it) }
        languages(Icon.Globe, R.string.profile_subs, p.subs) { p = p.copy(subs = it) }
        if (p.subs.isNotEmpty()) g.item(switchRow(Icon.Check, str(R.string.profile_need_subs), str(R.string.profile_need_subs_body), p.needSubs) { p = p.copy(needSubs = it) }.row.view)
        fun limit(icon: Icon, title: Int, values: List<Int>, now: Int, label: (Int) -> String, set: (Int) -> Unit) {
            val all = listOf(0) + values
            fun said(v: Int) = if (v == 0) str(R.string.profile_follow) else label(v)
            g.item(listRow(icon, str(title), value = said(now)) {
                choose(str(title), all.map { said(it) to null }, all.indexOf(now)) { set(all[it]); draw() }
            }.view)
        }
        limit(Icon.Video, R.string.profile_res, ProfileCore.RESOLUTIONS, p.resolution, { ctx.resolutionName(it) }) { p = p.copy(resolution = it) }
        limit(Icon.Storage, R.string.profile_size, ProfileCore.GIGABYTES, p.maxGb, { sizeLabel(it * (1L shl 30)) }) { p = p.copy(maxGb = it) }
        limit(Icon.Network, R.string.series_set_seeders, ProfileCore.SEEDERS, p.minSeeders, { ltr("$it") }) { p = p.copy(minSeeders = it) }
    }
    draw()

    if (profile != null) s.body.addView(button(str(R.string.profile_delete), ButtonKind.Text, Icon.Trash) {
        confirm(ctx.getString(R.string.profile_delete_ask, profile.name), str(R.string.profile_delete_body), str(R.string.profile_delete), destructive = true) {
            cfg.profiles = cfg.profiles.filter { it.id != profile.id }
            s.close(); done(null)
        }
    }, lp(-2, -2, top = Space.SM))
    s.actions(str(R.string.common_save)) {
        if (!p.says) { name.error(str(R.string.profile_empty)); return@actions false }
        val saved = p.copy(name = name.value.trim().take(40).ifEmpty { ctx.profileSummary(p).take(40) })
        val all = cfg.profiles
        cfg.profiles = if (all.any { it.id == saved.id }) all.map { if (it.id == saved.id) saved else it } else all + saved
        done(saved); true
    }
    s.show()
}

/** Any number of languages; [set] hears them when the sheet closes. */
private fun MobileUi.chooseLanguages(title: String, now: List<String>, set: (List<String>) -> Unit) {
    val chosen = LinkedHashSet(now)
    val s = sheet(title, activity.getString(R.string.profile_languages_body))
    val g = group(s.body)
    val offered = OrganizerCore.languages.map { it.second }.filter { it in LanguageCore.languages }
    for (code in offered.sortedWith(compareBy({ it !in chosen }, { activity.tongueName(it) })))
        g.item(switchRow(null, activity.tongueName(code), null, code in chosen) { on -> if (on) chosen += code else chosen -= code }.row.view)
    s.done()
    s.onClosed = { if (chosen.toList() != now) set(chosen.toList()) }
    s.show()
}
