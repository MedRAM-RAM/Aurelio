package com.aurel.home

object PlaybackCore {
    fun nextCountdown(position: Long,duration: Long): Int? {
        if (duration<20_000 || position<0 || position>=duration) return null
        val remaining=duration-position
        return if (remaining<=12_000) ((remaining+999)/1000).toInt() else null
    }
    fun ready(position: Long, duration: Long, enabled: Boolean = true) = enabled && duration > 0 && position >= duration * 0.75
    fun direct(path: String?) = path?.substringAfterLast('.', "")?.lowercase()?.takeIf { it == "mp4" || it == "mkv" }
    fun key(id: String, season: Int, episode: Int, url: String) =
        if (id.isBlank()) url else "$id:$season:$episode"
}
