package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * Which app watches: the ones that take addons (Stremio, Nuvio), the players they or Aurelio hand a video to, and Aurel
 * Player. An address copied for an app carries its name ("/as-nuvio/"), so its requests need no guessing; otherwise the
 * User-Agent says, and a player opened from Aurelio is known by its package. Pure Kotlin, unit tested.
 */
object AppsCore {
    enum class App(val id: String, val label: String, val packages: List<String>, val agents: List<String> = emptyList()) {
        STREMIO("stremio", "Stremio", listOf("com.stremio.one"), listOf("stremio")),
        NUVIO("nuvio", "Nuvio", listOf("com.nuvio.app", "com.nuvio.tv"), listOf("nuvio")),
        AUREL("aurelplayer", "Aurel Player", listOf("com.medram.aurelplayer"), listOf("aurelplayer", "aurel player")),
        VLC("vlc", "VLC", listOf("org.videolan.vlc"), listOf("vlc", "libvlc")),
        MX("mx", "MX Player", listOf("com.mxtech.videoplayer.ad", "com.mxtech.videoplayer.pro", "com.mxtech.videoplayer.beta"), listOf("mxplayer", "mx player")),
        JUST("just", "Just Player", listOf("com.brouken.player"), listOf("just player", "justplayer")),
        NEXT("next", "Next Player", listOf("dev.anilbeesetti.nextplayer"), listOf("nextplayer")),
        MPV("mpv", "mpv", listOf("is.xyz.mpv", "app.marlboroadvance.mpvex", "live.mehiz.mpvkt"), listOf("libmpv", "mpv")),
        KODI("kodi", "Kodi", listOf("org.xbmc.kodi"), listOf("kodi")),
        INFUSE("infuse", "Infuse", emptyList(), listOf("infuse")),
        GOOGLE("google", "Google Photos", listOf("com.google.android.apps.photos")),
        SAMSUNG("samsung", "Samsung Video", listOf("com.samsung.android.video", "com.samsung.android.videolist"), listOf("samsung")),
    }

    const val TAG = "as-"

    fun byId(id: String?): App? = App.entries.firstOrNull { it.id == id }

    fun byPackage(pkg: String?): App? = App.entries.firstOrNull { a -> pkg != null && a.packages.any { it == pkg } }

    /** From what a request says of itself. A page in a browser view names its site instead. */
    fun byRequest(headers: Map<String, String>): App? {
        val agent = headers["user-agent"].orEmpty().lowercase()
        App.entries.firstOrNull { a -> a.agents.any { it in agent } }?.let { return it }
        val site = (headers["origin"] ?: headers["referer"]).orEmpty().lowercase()
        return if ("strem.io" in site || "stremio" in site) App.STREMIO else null
    }

    /** What is remembered of one player: how often it was opened, and when last. [label] is what the phone calls it. */
    data class Count(val id: String, val label: String, val opened: Int, val last: Long)

    fun parse(o: JSONObject): List<Count> = o.objects("players").map { Count(it.optString("id"), it.optString("label"), it.optInt("n"), it.optLong("last")) }
        .filter { it.id.isNotEmpty() }

    fun json(list: List<Count>): JSONObject = JSONObject().put("players", JSONArray(list.map { JSONObject().put("id", it.id).put("label", it.label).put("n", it.opened).put("last", it.last) }))

    /** [list] with one more opening; the last used first, and no endless list of them. */
    fun opened(list: List<Count>, id: String, label: String, now: Long): List<Count> {
        val old = list.firstOrNull { it.id == id }
        return (listOf(Count(id, label.take(40), (old?.opened ?: 0) + 1, now)) + list.filter { it.id != id }).take(MOST)
    }

    /** For the anonymous report: the known ones of the last week by name, any other app only as "other". */
    fun report(list: List<Count>, now: Long): List<String> =
        list.filter { now - it.last < WEEK }.map { if (byId(it.id) != null) "p_${it.id}" else "p_other" }.distinct().take(6)

    private const val MOST = 30
    private const val WEEK = 7 * 86_400_000L
}
