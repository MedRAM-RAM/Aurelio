package com.aurel.home

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * What runs inside [ServerService]: the [MediaEngine] (Discover, downloads, organizer), the library
 * server players connect to ([ServerHost]) and the Stremio library addon. The app's screens call the
 * engine in-process through [call]; there is no web dashboard.
 */
class MediaHost(private val ctx: Context) {
    private val cfg = Config(ctx)
    private val paths = Paths(ctx)
    val engine = MediaEngine(ctx, paths)
    private val libraryAddon = LibraryAddon({ cfg.libraryAddonKey }) { engine.library.items() }
    val server = ServerHost(ctx.applicationContext, engine)

    /** Why players can't reach the library server, or null. */
    @Volatile var serverProblem: String? = null
        private set

    /** Why Stremio can't reach the library addon, or null. */
    @Volatile var addonProblem: String? = null
        private set

    val addonRunning get() = libraryAddon.running

    fun start() {
        instance = this
        // Opening a torrent session takes a moment: not on the main thread.
        switching.execute { runCatching { engine.downloader.start() }.onFailure { Jobs.line("Downloads could not start: ${it.message}") } }
        engine.start()
        serverProblem = server.start()
        if (cfg.libraryAddon) startLibraryAddon()
    }

    fun stop() {
        if (instance === this) instance = null
        libraryAddon.stop()
        server.stop()
        engine.stop()
        switching.execute { runCatching { engine.downloader.stop() } }
    }

    /** Null when it started; otherwise why not (usually the port is taken). */
    fun startLibraryAddon(): String? = try {
        libraryAddon.start(PortsCore.order(LibraryAddon.PORT, cfg.addonPort, Device.hasAurelServer(ctx)))
        cfg.addonPort = libraryAddon.port
        addonProblem = null
        null
    } catch (e: java.io.IOException) {
        Jobs.line("Stremio library addon could not start: ${e.message}"); (e.message ?: "failed").also { addonProblem = it }
    }

    fun stopLibraryAddon() = libraryAddon.stop()

    companion object {
        @Volatile var instance: MediaHost? = null
            private set

        /** Starting and stopping the downloads, in the order asked: on a restart the start must not overtake the stop. */
        private val switching = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "downloads-switch").apply { isDaemon = true } }

        @Volatile private var offline: MediaEngine? = null

        /** The running server's engine, or one that works without it: browsing, addons and the library need no server. */
        fun engine(ctx: Context): MediaEngine = instance?.engine ?: offline ?: synchronized(this) {
            offline ?: Paths(ctx).let { paths -> MediaEngine(ctx.applicationContext, paths).also { offline = it } }
        }

        /** The media folders (Movies, Shows and their downloads). */
        fun dirs(ctx: Context): MediaDirs = engine(ctx).mediaDirs()

        /**
         * One call of the engine's API from a screen: [method] and [path] like "GET" "discover/search",
         * a query and an optional JSON body. Returns the answer; throws [MediaEngine.ApiError] with the
         * message to show. Blocking: run it off the UI thread.
         */
        fun call(ctx: Context, method: String, path: String, query: Map<String, String> = emptyMap(), body: JSONObject? = null): JSONObject {
            val engine = engine(ctx)
            val bytes = (body ?: JSONObject()).toString().toByteArray()
            val r = Request(method, "/api/$path", query, emptyMap(), ByteArrayInputStream(bytes), bytes.size.toLong())
            val out = engine.handle(r, path.split('/').filter { it.isNotEmpty() })
            val json = runCatching { JSONObject(String(out.body)) }.getOrElse { JSONObject() }
            if (out.status >= 400) throw MediaEngine.ApiError(out.status, json.optString("error", "failed"))
            return json
        }
    }
}
