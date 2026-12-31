package com.aurel.home

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Foreground service that owns the server ([MediaHost]). It holds a partial wakelock and a Wi-Fi lock
 * so the CPU and radio stay up with the screen off.
 */
class ServerService : Service() {
    companion object {
        private const val ACTION_RESTART = "com.aurel.home.RESTART"
        private const val ACTION_STOP = "com.aurel.home.STOP"
        private const val ACTION_UPDATE_ALL = "com.aurel.home.UPDATE_ALL"
        private const val CHANNEL = "server"
        private const val NOTIFICATION_ID = 1
        val running get() = MediaHost.instance != null

        /** Includes startup/restarts, while the supervisor may be temporarily absent. */
        @Volatile var active = false
            private set

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ServerService::class.java))
        }

        fun restart(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ServerService::class.java).setAction(ACTION_RESTART))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ServerService::class.java))
        }
    }

    private lateinit var cfg: Config
    /** Texts in the app's language, not the phone's. */
    private val strings get() = AppLocale.wrap(this, cfg.language)
    private var network: ConnectivityManager.NetworkCallback? = null
    private var media: MediaHost? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        cfg = Config(this)
        active = true
        startInForeground()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aurel:server")
            .apply { setReferenceCounted(false); acquire() }
        @Suppress("DEPRECATION")
        wifiLock = getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "aurel:server")
            .apply { setReferenceCounted(false); acquire() }
        launch()
        watchNetwork()
        ServerWidget.serverChanged(this)
    }

    private fun launch() {
        media = MediaHost(this).also {
            try {
                it.start()
            } catch (e: Exception) {
                Jobs.line("The server could not start: ${e.message}")
            }
        }
    }

    /** What failed while offline is tried again as soon as the network is back or changes. */
    private fun watchNetwork() {
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var last: Network? = null
            override fun onAvailable(n: Network) { if (last != n) { last = n; media?.engine?.online(); media?.server?.announce() } }
            override fun onLost(n: Network) { last = null }
        }
        runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(callback); network = callback }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_RESTART -> { media?.stop(); launch() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        active = false
        network?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        media?.stop()
        media = null
        ServerWidget.serverChanged(applicationContext)
        wifiLock?.release()
        wakeLock?.release()
        super.onDestroy()
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, strings.getString(R.string.state_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(strings.getString(R.string.notification_running))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, strings.getString(R.string.home_stop_server),
                PendingIntent.getService(this, 1, Intent(this, ServerService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}
