package com.aurel.home

import android.content.Context
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * Downloads TorrServer when watching online is switched on; it is not part of the app. One version, checked against its
 * SHA-256 before it is ever run. Android 10 and later run no program from an app's own files by themselves, so the
 * system's linker is asked to.
 */
object TorrServerInstall {
    const val VERSION = "MatriX.153"
    const val SIZE = 66400360L
    private const val SHA256 = "bf16346dc735770e4c8e6e4c25b3e46732a20f203c186bd0a008f243ecde81b5"
    private const val URL = "https://github.com/YouROK/TorrServer/releases/download/$VERSION/TorrServer-android-arm64"

    @Volatile var percent: Int? = null
        private set
    @Volatile var problem: String? = null
        private set

    val downloading get() = percent != null

    private fun dir(ctx: Context) = File(ctx.filesDir, "torrserver")
    private fun file(ctx: Context) = File(dir(ctx), VERSION)

    fun installed(ctx: Context) = file(ctx).length() == SIZE

    /** How to run it; null while it is not here. */
    fun command(ctx: Context): List<String>? = file(ctx).takeIf { installed(ctx) }?.let {
        if (Build.VERSION.SDK_INT >= 29) listOf("/system/bin/linker64", it.path) else listOf(it.path)
    }

    /** Starts the download unless it is here or already on its way. */
    @Synchronized fun fetch(ctx: Context) {
        if (downloading || installed(ctx)) return
        val app = ctx.applicationContext
        percent = 0; problem = null
        Thread({
            try {
                val target = File(dir(app), "$VERSION.download")
                // One of an older version has no use any more.
                dir(app).listFiles()?.filter { !it.name.startsWith(VERSION) }?.forEach { it.delete() }
                val http = HttpDownload(URL, emptyMap(), 4, Throttle())
                val watch = Thread({
                    try { while (true) { Thread.sleep(500); percent = (http.received * 100 / SIZE).toInt().coerceIn(0, 99) } } catch (_: InterruptedException) { }
                }, "torrserver-progress").apply { isDaemon = true; start() }
                try { if (!target.exists()) http.run(http.probe(), target) } finally { watch.interrupt(); watch.join() }
                val digest = MessageDigest.getInstance("SHA-256")
                target.inputStream().use { input -> val buf = ByteArray(1 shl 16); while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) } }
                if (digest.digest().joinToString("") { "%02x".format(it) } != SHA256) { target.delete(); throw java.io.IOException("the file is not the expected one") }
                target.setExecutable(true, true)
                if (!target.renameTo(file(app))) throw java.io.IOException("the file could not be kept")
                Jobs.line("TorrServer $VERSION installed")
            } catch (e: Exception) {
                problem = e.message ?: e.javaClass.simpleName
                Jobs.line("TorrServer: download failed: $problem")
            } finally { percent = null }
        }, "torrserver-download").start()
    }

    fun remove(ctx: Context) { dir(ctx).deleteRecursively() }
}
