package com.aurel.home

object PlaybackCore {
    fun ready(position: Long, duration: Long, enabled: Boolean = true) = enabled && duration > 0 && position >= duration * 0.75
    fun direct(path: String?) = path?.substringAfterLast('.', "")?.lowercase()?.takeIf { it == "mp4" || it == "mkv" }
    fun key(id: String, season: Int, episode: Int, url: String) =
        if (id.isBlank()) url else "$id:$season:$episode"
}
