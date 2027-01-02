package com.aurel.home

import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/**
 * Lets the phone's video players read a file of the library, one address at a time: the provider is not
 * exported, so only an address Aurel hands over ([play]) can be opened, read-only.
 */
class VideoProvider : ContentProvider() {
    override fun onCreate() = true

    /** The file behind [uri], only if it is a video or a subtitle inside the library. */
    private fun file(uri: Uri): File {
        val f = File(uri.path.orEmpty()).canonicalFile
        val dirs = MediaHost.dirs(context!!)
        val inside = (listOf(dirs.movies, dirs.shows) + MediaHost.engine(context!!).library.otherFolders()).any { f.startsWith(it.canonicalFile) }
        if (!inside || !f.isFile || !(MediaNameCore.isVideo(f.name) || MediaNameCore.isSubtitle(f.name))) throw FileNotFoundException(uri.lastPathSegment)
        return f
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read only")
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = type(uri.lastPathSegment.orEmpty())

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        val f = file(uri)
        val columns = (projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        return MatrixCursor(columns.toTypedArray(), 1).apply { addRow(columns.map { if (it == OpenableColumns.SIZE) f.length() else f.name }) }
    }

    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        private fun type(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(MediaNameCore.extension(name)) ?: if (MediaNameCore.isVideo(name)) "video/x-matroska" else "application/x-subrip"

        private fun uri(ctx: Context, f: File): Uri = Uri.Builder().scheme("content").authority("${ctx.packageName}.video").path(f.canonicalPath).build()

        /** Opens [video] in a player of the user's choice, with the subtitles beside it for the players that take them. */
        fun play(ctx: android.app.Activity, video: File, title: String, request: Int) {
            val subs = LibraryIndex.subtitles(video).map { uri(ctx, it) }
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri(ctx, video), type(video.name).takeIf { it.startsWith("video/") } ?: "video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra("title", title)
                .putExtra("return_result", true) // MX Player, and players that follow it, then say where they stopped
            if (subs.isNotEmpty()) {
                i.putExtra("subs", subs.toTypedArray()) // MX Player and players that follow it
                i.putExtra("subtitles_location", subs[0].toString()) // VLC
                i.clipData = android.content.ClipData.newRawUri(null, i.data).apply { subs.forEach { addItem(android.content.ClipData.Item(it)) } }
            }
            choose(ctx, i, title, request)
        }

        /** Opens an address of this phone ([MediaHost.online]) in a player, with the addresses of its subtitles. */
        fun playOnline(ctx: android.app.Activity, url: String, title: String, subs: List<JSONObject>, request: Int) {
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*").putExtra("title", title).putExtra("return_result", true)
            if (subs.isNotEmpty()) {
                i.putExtra("subs", subs.map { Uri.parse(it.getString("url")) }.toTypedArray())
                i.putExtra("subs.name", subs.map { it.optString("lang") + " · " + (it.text("title")?.lineSequence()?.first() ?: "") }.toTypedArray())
                i.putExtra("subtitles_location", subs[0].getString("url"))
            }
            choose(ctx, i, title, request)
        }

        /** The list of players; Android tells [Players.Chosen] which one it was. */
        private fun choose(ctx: android.app.Activity, i: Intent, title: String, request: Int) {
            val told = PendingIntent.getBroadcast(ctx, 0, Intent(ctx, Players.Chosen::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            @Suppress("DEPRECATION") ctx.startActivityForResult(Intent.createChooser(i, title, told.intentSender), request)
        }

        /** Where the player stopped and how long the video is, in milliseconds, and whether it ran to its end; null when it does not say. */
        fun stopped(data: Intent?): Triple<Long, Long, Boolean>? {
            val x = data?.extras ?: return null
            fun ms(vararg keys: String) = keys.firstNotNullOfOrNull { k -> @Suppress("DEPRECATION") (x.get(k) as? Number)?.toLong()?.takeIf { it > 0 } } ?: 0L
            val at = ms("position", "extra_position"); val of = ms("duration", "extra_duration"); val end = x.getString("end_by") == "playback_completion"
            return if (at > 0 && of > 0 || end) Triple(at, of, end) else null
        }
    }
}
