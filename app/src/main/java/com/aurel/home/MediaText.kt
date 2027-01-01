package com.aurel.home

import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone

/** What the engine's answers say in words, and the way to a title: the same on every screen. */

fun Context.openTitle(type: String, id: String, name: String, year: Int = 0, poster: String = "", pick: Boolean = false) =
    startActivity(Intent(this, TitleActivity::class.java).putExtra("type", type).putExtra("id", id).putExtra("name", name).putExtra("year", year).putExtra("poster", poster).putExtra("pick", pick))

/** Opens the title an entry of an answer is about. */
fun Context.openTitle(o: JSONObject, id: String = o.optString("id")) = openTitle(o.optString("type"), id, o.optString("name"), o.optInt("year", 0), o.optString("poster"))

/** Air and release dates are days in UTC: shown as that day everywhere. */
fun Context.utcDay(ms: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM, resources.configuration.locales[0]).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

/** The day of [at] as one says it: "Today", "Tomorrow", "Tue 5 Jan", with the year when that is not clear; [short] leaves out the weekday. */
fun Context.whenText(at: Long, now: Long = System.currentTimeMillis(), short: Boolean = false): String = when (val n = at / SeriesCore.DAY - now / SeriesCore.DAY) {
    -1L -> getString(R.string.home_yesterday); 0L -> getString(R.string.home_today); 1L -> getString(R.string.home_tomorrow)
    else -> {
        val locale = resources.configuration.locales[0]
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, if (n in -60..180) (if (short) "dMMM" else "EEEdMMM") else "dMMMyyyy")
        java.text.SimpleDateFormat(pattern, locale).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(at))
    }
}

/** An episode's number and its day; the number is set apart, or an Arabic line would take the day's digits for a part of it. */
fun Context.partText(part: String?, at: Long, short: Boolean = false): String = listOfNotNull(part?.let { "\u2068$it\u2069" }, whenText(at, short = short)).joinToString(" · ")

/** "in 5 days", for a day that is not today, tomorrow or far away. */
fun Context.inDays(at: Long, now: Long = System.currentTimeMillis()): String? =
    (at / SeriesCore.DAY - now / SeriesCore.DAY).toInt().takeIf { at > 0 && it in 2..99 }?.let { resources.getQuantityString(R.plurals.in_days, it, it) }

/** When a movie that is not out yet can be had, in one line. */
fun Context.outText(home: Long, cinema: Long, now: Long = System.currentTimeMillis()): String = when {
    home > 0 -> getString(R.string.out_home, whenText(home, now))
    cinema > now -> getString(R.string.out_cinema, whenText(cinema, now))
    cinema > 0 -> getString(R.string.out_waiting)
    else -> getString(R.string.out_unknown)
}

fun episodeCode(season: Int, episode: Int) = "S%02dE%02d".format(java.util.Locale.ROOT, season, episode)

/** "S01E02", "Season 1", "Whole show" or a movie's year. */
fun Context.partOf(o: JSONObject): String = when {
    o.optString("type") != "series" -> o.optInt("year", 0).takeIf { it > 0 }?.toString().orEmpty()
    o.optBoolean("pack") -> if (o.isNull("season")) getString(R.string.lib_whole_show) else getString(R.string.title_season, o.optInt("season"))
    o.isNull("season") || o.isNull("episode") -> ""
    else -> episodeCode(o.optInt("season"), o.optInt("episode"))
}

/** What a movie's day in the calendar is: it comes to cinemas, or it is out for the home. Null for an episode. */
fun Context.kindText(o: JSONObject): String? = when (o.optString("kind")) { "home" -> getString(R.string.kind_home); "cinema" -> getString(R.string.in_cinemas); else -> null }

/** The state of a monitored movie or episode. */
fun Context.statusText(st: String, movie: Boolean = false) = getString(when (st) {
    "have" -> R.string.series_st_have; "upgradable" -> R.string.series_st_upgrade; "downloading" -> R.string.series_st_downloading
    "wanted" -> R.string.series_st_wanted; "unaired" -> if (movie) R.string.movie_st_unreleased else R.string.series_st_unaired; else -> R.string.series_st_unmonitored
})

fun statusIcon(st: String?): Icon? = when (st) {
    "have" -> Icon.Check; "upgradable" -> Icon.Refresh; "downloading" -> Icon.Download; "wanted" -> Icon.Search; "unaired" -> Icon.Clock; else -> null
}

/** Why the last search of a movie or an episode took nothing. */
fun Context.whyText(o: JSONObject): String {
    if (o.optBoolean("later")) return getString(R.string.ahead_later)
    val until = o.optLong("holdUntil")
    if (o.optString("last") == "waiting" && until > 0) return getString(R.string.series_last_waiting, o.optString("holdFor"), timeText(until))
    o.text("why")?.takeIf { o.optString("last") == "unsuitable" }?.let { return getString(R.string.series_last_unsuitable_why, refusalText(it)) }
    return getString(when (o.text("last")) {
        "none" -> R.string.series_last_none; "unsuitable" -> R.string.series_last_unsuitable; "noclient" -> R.string.series_last_noclient
        "noaddon" -> R.string.series_last_noaddon; "offline" -> R.string.series_last_offline; "nospace" -> R.string.series_last_nospace
        "error" -> R.string.series_last_error; "grabbed" -> R.string.series_last_grabbed; "busy" -> R.string.series_last_busy; else -> R.string.series_not_looked
    })
}

/** What keeps a release from being taken ([PickCore.Refusal]). */
fun Context.refusalText(key: String): String = getString(when (runCatching { PickCore.Refusal.valueOf(key.uppercase()) }.getOrNull()) {
    PickCore.Refusal.FAKE -> R.string.why_fake; PickCore.Refusal.CAMERA -> R.string.why_camera; PickCore.Refusal.AUDIO -> R.string.why_audio; PickCore.Refusal.SUBS -> R.string.why_subs; PickCore.Refusal.RESOLUTION -> R.string.why_resolution; PickCore.Refusal.CODEC -> R.string.why_codec
    PickCore.Refusal.SIZE -> R.string.why_size; PickCore.Refusal.SMALL -> R.string.why_small; PickCore.Refusal.HDR -> R.string.why_hdr; PickCore.Refusal.DUBBED -> R.string.why_dubbed
    PickCore.Refusal.WORD -> R.string.why_word; PickCore.Refusal.SEEDERS -> R.string.why_seeders; PickCore.Refusal.BLOCKED -> R.string.why_blocked
    PickCore.Refusal.WHOLE_SEASON -> R.string.why_season; PickCore.Refusal.NOT_BETTER -> R.string.why_not_better; null -> R.string.series_last_unsuitable
})

/** "3:40 PM", with the day in front when it is not today. */
fun Context.timeText(ms: Long): String {
    val time = android.text.format.DateFormat.getTimeFormat(this).format(Date(ms))
    if (android.text.format.DateUtils.isToday(ms)) return time
    return DateFormat.getDateInstance(DateFormat.MEDIUM, resources.configuration.locales[0]).format(Date(ms)) + " " + time
}

/** "30 minutes", "2 hours", "3 days". */
fun Context.duration(minutes: Int): String = when {
    minutes % 1440 == 0 -> resources.getQuantityString(R.plurals.pick_days, minutes / 1440, minutes / 1440)
    minutes % 60 == 0 -> resources.getQuantityString(R.plurals.pick_hours, minutes / 60, minutes / 60)
    else -> resources.getQuantityString(R.plurals.pick_minutes, minutes, minutes)
}

/** A size limit: "4 GB", or none. */
fun Context.gigabytes(n: Int): String = if (n == 0) getString(R.string.lib_no_limit) else "$n GB"

/** "700 MB", "1.5 GB"; the number and its unit stay together. */
fun megabytes(n: Int): String = "\u2066" + (if (n < 1024) "$n\u00A0MB" else java.math.BigDecimal(n / 1024.0).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "\u00A0GB") + "\u2069"

/** The state of a download started by Aurel. */
fun requestState(state: String): Pair<Tone, Int> = when (state) {
    "downloading" -> Tone.Warning to R.string.lib_state_downloading
    "downloaded" -> Tone.Primary to R.string.lib_state_soon
    "partial" -> Tone.Warning to R.string.lib_state_partial
    "organized" -> Tone.Success to R.string.lib_state_done
    "failed" -> Tone.Error to R.string.lib_state_failed
    else -> Tone.Neutral to R.string.lib_state_removed
}

/** What holds the downloads back, for the banner of the Library and Downloads screens. */
fun holdText(reason: String): Int = when (reason) {
    HoldCore.WIFI -> R.string.hold_wifi; HoldCore.BATTERY -> R.string.hold_battery; else -> R.string.hold_heat
}

/** Keeps a Latin value ("9.0 GB") in one piece inside an Arabic line. */
fun ltr(s: String) = "\u2066$s\u2069"
fun sizeLabel(bytes: Long) = ltr(DownloadsCore.sizeText(bytes))
fun speedLabel(bytes: Long) = ltr(DownloadsCore.speedText(bytes))

/** Why a season does not come whole, in a sentence. */
fun Context.aheadWhy(why: AheadCore.Why, bytes: Long, seconds: Long): String = when (why) {
    AheadCore.Why.SPACE -> getString(R.string.ahead_why_space, sizeLabel(bytes)); AheadCore.Why.TIME -> getString(R.string.ahead_why_time, sizeLabel(bytes), leftText(seconds) ?: getString(R.string.ahead_long))
    AheadCore.Why.SIZE -> getString(R.string.ahead_why_size, sizeLabel(bytes)); AheadCore.Why.NOFIT -> getString(R.string.ahead_why_nofit); AheadCore.Why.ASKED -> getString(R.string.ahead_why_asked)
}

/** The state of a download. */
fun Context.stateText(s: DownloadsCore.State): String = getString(when (s) {
    DownloadsCore.State.ACTIVE -> R.string.dl_st_active; DownloadsCore.State.WAITING -> R.string.dl_st_waiting; DownloadsCore.State.PAUSED -> R.string.dl_st_paused
    DownloadsCore.State.CHECKING -> R.string.dl_st_checking; DownloadsCore.State.METADATA -> R.string.dl_st_metadata; DownloadsCore.State.SEEDING -> R.string.dl_st_seeding
    DownloadsCore.State.COMPLETE -> R.string.dl_st_complete; DownloadsCore.State.ERROR -> R.string.dl_st_error
})

/** The time a download still needs, in its two largest units; null when unknown. */
fun Context.leftText(seconds: Long): String? = DownloadsCore.etaText(seconds,
    DownloadsCore.Units(getString(R.string.dl_unit_s), getString(R.string.dl_unit_min), getString(R.string.dl_unit_h), getString(R.string.dl_unit_d))).ifEmpty { null }

/** The colours of a download's bar: what is done, and the dot where it is now. */
fun MobileUi.paintBar(t: FlowBar, i: DownloadsCore.Item) {
    t.lit = when (DownloadsCore.sectionOf(i.state)) {
        DownloadsCore.Section.FAILED -> p.error; DownloadsCore.Section.DONE -> p.success; DownloadsCore.Section.NOW -> p.onSurface; else -> p.alpha(p.onSurface, 0.55f)
    }
    t.hand = if (i.state == DownloadsCore.State.ACTIVE) p.tertiary else t.lit
    t.alive = i.state == DownloadsCore.State.ACTIVE && i.downSpeed > 0
    t.fraction = if (i.state == DownloadsCore.State.METADATA) null else i.fraction.toFloat()
}
