package com.aurel.home

import android.content.Intent
import android.net.Uri

/**
 * Hands things over to the Stremio or Nuvio app on this phone. The app is always named: Aurelio takes stremio:// links
 * itself.
 */
object StremioApp {
    private val APPS = listOf("com.stremio.one", "com.nuvio.app")

    /** The page of a title, or of one episode, where the app lists what its addons have and plays it. */
    fun titleLink(type: String, id: String, season: Int? = null, episode: Int? = null): String {
        val video = if (season != null && episode != null) "$id:$season:$episode" else if (type == "movie") id else null
        return "stremio:///detail/$type/$id" + video?.let { "/$it" }.orEmpty()
    }

    /** The app's own "install this addon" link; null for an address at home, which the app would turn into https. */
    fun installLink(base: String): String? =
        if (!base.startsWith("https://")) null else "stremio://" + base.removePrefix("https://").trimEnd('/') + "/manifest.json"

    /** Opens [link] in the first of the apps that takes it; false when none does. */
    fun open(activity: MobileActivity, link: String): Boolean = APPS.any { app ->
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(app)) }.isSuccess.also { if (it) Players.openedPackage(activity, app) }
    }
}
