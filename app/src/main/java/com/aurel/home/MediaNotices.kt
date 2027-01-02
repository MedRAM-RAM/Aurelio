package com.aurel.home

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject

/**
 * What happened to downloads, the library and searches: kept in the app's own list ([Notices]) and, unless switched off
 * there, shown on the phone as well.
 */
class MediaNotices(private val ctx: Context, private val cfg: Config) {
    /** In the app's language, not the phone's. */
    private val strings get() = AppLocale.wrap(ctx, cfg.language)
    private val nm = ctx.getSystemService(NotificationManager::class.java)

    private fun permitted() = Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** [key]: what makes it the same news again. [extra] goes with the entry, and says where a tap leads ([open]). */
    private fun post(kind: NoticeCore.Kind, id: Int, title: String, text: String, extra: JSONObject = JSONObject(), key: String = "${kind.key}:$title:$text",
                     action: Notification.Action? = null) {
        val entry = extra.put("kind", kind.key).put("key", key).put("title", title).put("text", text).put("at", System.currentTimeMillis())
        if (!runCatching { Notices.add(ctx, entry) }.getOrDefault(true)) return
        if (!cfg.mediaNotices || !cfg.noticeOn(kind.group) || !permitted()) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, strings.getString(R.string.notice_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val screen = open(ctx, entry)
        val tab = Tab.values().any { it.screen.name == screen.component?.className }
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or if (tab) Intent.FLAG_ACTIVITY_REORDER_TO_FRONT else 0
        val open = PendingIntent.getActivity(ctx, id, screen.addFlags(flags), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).apply { action?.let(::addAction) }.build()
        runCatching { nm.notify(id, n) }
    }

    /** Titles that lay somewhere on the phone are in the library now. */
    fun found(names: List<String>) = post(NoticeCore.Kind.FOUND, ID_FOUND, strings.resources.getQuantityString(R.plurals.notice_found, names.size, names.size), lines(names))

    /** [new] need a yes; [all] with those from before. [sayYes]: the proposals can be taken from the notification. */
    fun confirm(new: List<String>, all: Int, sayYes: Boolean) {
        val yes = PendingIntent.getBroadcast(ctx, ID_CONFIRM, Intent(ctx, FoundActivity.Yes::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        post(NoticeCore.Kind.CONFIRM, ID_CONFIRM, strings.resources.getQuantityString(R.plurals.notice_confirm, all, all), lines(new),
            action = if (sayYes) Notification.Action.Builder(null, strings.getString(R.string.found_yes_all), yes).build() else null)
    }

    /** [left] titles still wait: with none the question goes. */
    fun confirmed(left: Int) { if (left == 0) nm.cancel(ID_CONFIRM) }

    private fun lines(names: List<String>) = (names.take(6) + listOfNotNull(if (names.size > 6) "+" + (names.size - 6) else null)).joinToString("\n")

    /** How far a long job on the library is; quiet, and gone with [worked]. */
    fun working(title: String, name: String, done: Int, total: Int) {
        if (!permitted()) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_WORK, strings.getString(R.string.notice_work_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(ctx, ID_WORK, Intent(ctx, FoundActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { nm.notify(ID_WORK, Notification.Builder(ctx, CHANNEL_WORK).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(name)
            .setProgress(total, done, total == 0).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build()) }
    }

    fun worked() = nm.cancel(ID_WORK)

    /** A player on the home network waits to be let in. Shown whatever the switches say: somebody is waiting in front of it. */
    fun signIn(ask: PairDesk.Ask) {
        if (!permitted()) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_SIGN_IN, strings.getString(R.string.pair_channel), NotificationManager.IMPORTANCE_HIGH))
        val open = MediaSettingsActivity.intent(ctx, MediaSettingsActivity.DEVICES).putExtra("pair", ask.code)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val text = strings.getString(R.string.pair_notice_body, PairDesk.spaced(ask.code))
        val n = Notification.Builder(ctx, CHANNEL_SIGN_IN).setSmallIcon(R.drawable.ic_stat).setContentTitle(strings.getString(R.string.pair_title, ask.device))
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setTimeoutAfter(PairDesk.LASTS_MS).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, ID_SIGN_IN, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
        runCatching { nm.notify(ID_SIGN_IN, n) }
    }

    fun signInDone() = nm.cancel(ID_SIGN_IN)

    fun downloaded(name: String) = post(NoticeCore.Kind.DOWNLOADED, ID_DONE + (name.hashCode() and 0xfff), strings.getString(R.string.notice_downloaded), name)

    fun failed(name: String, reason: String) = post(NoticeCore.Kind.FAILED, ID_FAILED + (name.hashCode() and 0xfff), strings.getString(R.string.notice_failed, name), reason)

    fun filed(destinations: List<String>) {
        if (destinations.isEmpty()) return
        val names = destinations.map { it.substringAfterLast('/').substringBeforeLast('.') }
        post(NoticeCore.Kind.FILED, ID_FILED, strings.resources.getQuantityString(R.plurals.notice_filed, names.size, names.size), names.take(6).joinToString("\n"))
    }

    fun moved(names: List<String>) = post(NoticeCore.Kind.FILED, ID_FILED, strings.resources.getQuantityString(R.plurals.notice_moved, names.size, names.size), names.take(6).joinToString("\n"))

    fun cleaned(names: List<String>) = post(NoticeCore.Kind.CLEANED, ID_CLEANED, strings.resources.getQuantityString(R.plurals.notice_cleaned, names.size, names.size), names.take(6).joinToString("\n"))

    fun review(count: Int) = post(NoticeCore.Kind.REVIEW, ID_REVIEW, strings.getString(R.string.notice_review), strings.resources.getQuantityString(R.plurals.notice_review_body, count, count))

    fun lowSpace(folder: String, free: String) = post(NoticeCore.Kind.SPACE, ID_SPACE, strings.getString(R.string.notice_space), strings.getString(R.string.notice_space_body, folder, free))

    fun error(text: String) = post(NoticeCore.Kind.ERROR, ID_ERROR, strings.getString(R.string.notice_error), text)

    /** Releases are out for a followed title, but none is what its profile asks. */
    fun noFit(imdb: String, name: String, series: Boolean, season: Int?, episode: Int?, profile: String) {
        val title = strings.getString(R.string.near_title, profile)
        val text = if (season == null || episode == null) name else "$name S%02dE%02d".format(java.util.Locale.ROOT, season, episode)
        val extra = JSONObject().put("type", if (series) "series" else "movie").put("imdb", imdb).put("name", name)
        if (season != null && episode != null) extra.put("season", season).put("episode", episode)
        // Once for the title, not once for every episode of it that finds nothing.
        val key = "${NoticeCore.Kind.NOFIT.key}:$imdb:$profile"
        post(NoticeCore.Kind.NOFIT, ID_NOFIT + (key.hashCode() and 0xfff), title, text, extra, key)
    }

    /** A download's own audio tracks hold none of the sounds its title's profile asks for. */
    fun sound(imdb: String, name: String, series: Boolean, season: Int?, episode: Int?, release: String, heard: List<String>, wanted: List<String>, replaced: Boolean) {
        val s = strings
        fun names(codes: List<String>) = codes.joinToString(s.getString(R.string.list_comma)) { s.tongueName(it) }
        val title = s.getString(R.string.notice_sound_title, name, names(wanted))
        val text = s.getString(if (replaced) R.string.notice_sound_replaced else R.string.notice_sound_kept, names(heard), release)
        val extra = JSONObject().put("type", if (series) "series" else "movie").put("imdb", imdb).put("name", name)
        if (season != null && episode != null) extra.put("season", season).put("episode", episode)
        val key = "${NoticeCore.Kind.SOUND.key}:$imdb:$release"
        post(NoticeCore.Kind.SOUND, ID_SOUND + (key.hashCode() and 0xfff), title, text, extra, key)
    }

    /** A season that does not come whole: [ready] of its [missing] episodes now, or all of them one by one (null). Said with the reason. */
    fun ahead(imdb: String, name: String, season: Int, why: AheadCore.Why, bytes: Long, seconds: Long, ready: Int?, missing: Int) {
        val s = strings; val count = { n: Int -> s.resources.getQuantityString(R.plurals.ahead_episodes, n, n) }
        val text = s.aheadWhy(why, bytes, seconds) + " " +
            if (ready == null) s.getString(R.string.ahead_notice_each, count(missing)) else s.getString(if (cfg.cleanAhead) R.string.ahead_notice_few_clean else R.string.ahead_notice_few, count(ready))
        post(NoticeCore.Kind.AHEAD, ID_AHEAD + (imdb.hashCode() and 0xfff), "$name · ${s.getString(R.string.title_season, season)}", text, show(imdb, name), "${NoticeCore.Kind.AHEAD.key}:$imdb:$season:${ready != null}")
    }

    /** [next] follow what was watched; [full]: there is no room for them. */
    fun aheadNext(imdb: String, name: String, next: List<String>, full: Boolean) {
        val codes = next.joinToString(strings.getString(R.string.list_comma)) { ltr(episodeCode(it.substringBefore(':').toInt(), it.substringAfter(':').toInt())) }
        post(NoticeCore.Kind.AHEAD, ID_AHEAD + (imdb.hashCode() and 0xfff), name, strings.getString(if (full) R.string.ahead_notice_full else R.string.ahead_notice_next, codes), show(imdb, name), "${NoticeCore.Kind.AHEAD.key}:$imdb:$next:$full")
    }

    private fun show(imdb: String, name: String) = JSONObject().put("type", "series").put("imdb", imdb).put("name", name)

    companion object {
        private const val CHANNEL = "media"
        private const val CHANNEL_SIGN_IN = "sign_in"
        private const val CHANNEL_WORK = "work"
        private const val ID_SIGN_IN = 7097
        private const val ID_FOUND = 7106
        private const val ID_CONFIRM = 7107
        private const val ID_WORK = 7108
        private const val ID_FILED = 7101
        private const val ID_REVIEW = 7102
        private const val ID_SPACE = 7103
        private const val ID_ERROR = 7104
        private const val ID_CLEANED = 7105
        private const val ID_DONE = 7200
        private const val ID_FAILED = 12000
        private const val ID_NOFIT = 16100
        private const val ID_SOUND = 20200
        private const val ID_AHEAD = 24300

        /** The screen an entry of the list is about. */
        fun open(ctx: Context, entry: JSONObject): Intent = when (NoticeCore.Kind.of(entry.optString("kind"))) {
            NoticeCore.Kind.FILED, NoticeCore.Kind.CLEANED -> Intent(ctx, LibraryActivity::class.java)
            NoticeCore.Kind.FOUND, NoticeCore.Kind.CONFIRM -> Intent(ctx, FoundActivity::class.java)
            NoticeCore.Kind.REVIEW, NoticeCore.Kind.ERROR -> Intent(ctx, OrganizerActivity::class.java)
            NoticeCore.Kind.NOFIT, NoticeCore.Kind.SOUND -> Intent(ctx, TitleActivity::class.java).putExtra("type", entry.optString("type")).putExtra("id", entry.optString("imdb"))
                .putExtra("name", entry.optString("name")).putExtra("pick", true)
                .putExtra("pick_season", entry.optInt("season", -1)).putExtra("pick_episode", entry.optInt("episode", -1))
            NoticeCore.Kind.AHEAD -> Intent(ctx, TitleActivity::class.java).putExtra("type", "series").putExtra("id", entry.optString("imdb")).putExtra("name", entry.optString("name"))
            else -> Intent(ctx, DownloadsActivity::class.java)
        }
    }
}
