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

/** Notifications for downloads and the library: finished, filed, waiting for review, out of space. Off with [Config.mediaNotices]. */
class MediaNotices(private val ctx: Context, private val cfg: Config) {
    /** In the app's language, not the phone's. */
    private val strings get() = AppLocale.wrap(ctx, cfg.language)
    private val nm = ctx.getSystemService(NotificationManager::class.java)

    private fun allowed() = cfg.mediaNotices &&
        (Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun post(id: Int, title: String, text: String, screen: Class<*>) {
        if (!allowed()) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, strings.getString(R.string.notice_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, id, Intent(ctx, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or if (Tab.of(screen) != null) Intent.FLAG_ACTIVITY_REORDER_TO_FRONT else 0), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        runCatching { nm.notify(id, n) }
    }

    /** A player on the home network waits to be let in. Shown whatever [Config.mediaNotices] says: somebody is waiting in front of it. */
    fun signIn(ask: PairDesk.Ask) {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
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

    fun downloaded(name: String) = post(ID_DONE + (name.hashCode() and 0xfff), strings.getString(R.string.notice_downloaded), name, DownloadsActivity::class.java)

    fun failed(name: String, reason: String) = post(ID_FAILED + (name.hashCode() and 0xfff), strings.getString(R.string.notice_failed, name), reason, DownloadsActivity::class.java)

    fun filed(destinations: List<String>) {
        if (destinations.isEmpty()) return
        val names = destinations.map { it.substringAfterLast('/').substringBeforeLast('.') }
        post(ID_FILED, strings.resources.getQuantityString(R.plurals.notice_filed, names.size, names.size), names.take(6).joinToString("\n"), LibraryActivity::class.java)
    }

    fun cleaned(names: List<String>) = post(ID_CLEANED, strings.resources.getQuantityString(R.plurals.notice_cleaned, names.size, names.size), names.take(6).joinToString("\n"), LibraryActivity::class.java)

    fun review(count: Int) = post(ID_REVIEW, strings.getString(R.string.notice_review), strings.resources.getQuantityString(R.plurals.notice_review_body, count, count), OrganizerActivity::class.java)

    fun lowSpace(folder: String, free: String) = post(ID_SPACE, strings.getString(R.string.notice_space), strings.getString(R.string.notice_space_body, folder, free), DownloadsActivity::class.java)

    fun error(text: String) = post(ID_ERROR, strings.getString(R.string.notice_error), text, OrganizerActivity::class.java)

    companion object {
        private const val CHANNEL = "media"
        private const val CHANNEL_SIGN_IN = "sign_in"
        private const val ID_SIGN_IN = 7097
        private const val ID_FILED = 7101
        private const val ID_REVIEW = 7102
        private const val ID_SPACE = 7103
        private const val ID_ERROR = 7104
        private const val ID_CLEANED = 7105
        private const val ID_DONE = 7200
        private const val ID_FAILED = 12000
    }
}
