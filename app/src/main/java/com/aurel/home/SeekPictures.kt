package com.aurel.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

/**
 * Makes the pictures players show while seeking, one video at a time and only while nobody watches: phone storage
 * is slow, and a film comes from it. Kept in the app's own files, by the video's path and size.
 */
object SeekPictures {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "seek-pictures").apply { priority = Thread.MIN_PRIORITY } }
    private val busy = AtomicBoolean()

    private fun root(ctx: Context) = File(ctx.filesDir, "trickplay")

    private fun key(video: File) = MessageDigest.getInstance("MD5").digest("${video.path}|${video.length()}".toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun folder(ctx: Context, video: File) = File(root(ctx), key(video))

    /** What there is of [video], null before it was made. */
    fun info(ctx: Context, video: File): JSONObject? = File(folder(ctx, video), INFO).takeIf { it.isFile }
        ?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }?.takeIf { it.optInt("count") > 0 }

    fun tile(ctx: Context, video: File, n: Int): File? = File(folder(ctx, video), "$n.jpg").takeIf { it.isFile }

    /** Starts on the newest video that has none yet; returns at once. [videos] is the whole library, newest first. */
    fun kick(ctx: Context, videos: List<File>) {
        if (!Config(ctx).seekPictures || StreamCore.watching() || !busy.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        worker.execute {
            try {
                // Those of videos that are gone.
                val keep = videos.mapTo(HashSet(), ::key)
                if (videos.isNotEmpty()) root(app).listFiles()?.filter { it.name !in keep }?.forEach { it.deleteRecursively() }
                videos.firstOrNull { it.isFile && !File(folder(app, it), INFO).isFile }?.let { make(app, it) }
            } finally {
                busy.set(false)
            }
        }
    }

    /** Stops, to be made again later, when somebody starts watching or the switch goes off. */
    private fun make(ctx: Context, video: File) {
        val out = folder(ctx, video).apply { mkdirs() }
        var info = PlaybackCore.info(0, 0) // stays so for a file that cannot be read: not tried again
        val source = MediaMetadataRetriever()
        try {
            source.setDataSource(video.path)
            fun number(key: Int) = source.extractMetadata(key)?.toLongOrNull() ?: 0
            val count = PlaybackCore.count(number(MediaMetadataRetriever.METADATA_KEY_DURATION))
            var w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            var h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            if (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt() % 180 != 0) w = h.also { h = w }
            val height = PlaybackCore.height(w, h)
            val side = PlaybackCore.SIDE
            var made = 0
            for (sheet in 0 until (count + side * side - 1) / (side * side)) {
                val bitmap = Bitmap.createBitmap(PlaybackCore.WIDTH * side, height * side, Bitmap.Config.RGB_565)
                val canvas = Canvas(bitmap)
                for (i in 0 until minOf(side * side, count - sheet * side * side)) {
                    if (StreamCore.watching() || !Config(ctx).seekPictures) return
                    val at = (sheet * side * side + i) * PlaybackCore.EVERY_MS * 1000
                    source.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, PlaybackCore.WIDTH, height)?.let {
                        canvas.drawBitmap(it, null, android.graphics.Rect(i % side * PlaybackCore.WIDTH, i / side * height,
                            (i % side + 1) * PlaybackCore.WIDTH, (i / side + 1) * height), null)
                        it.recycle(); made++
                    }
                }
                File(out, "$sheet.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 75, it) }
                bitmap.recycle()
            }
            if (made > 0) info = PlaybackCore.info(height, count)
        } catch (e: Exception) {
            Jobs.line("Preview pictures: ${video.name}: ${e.javaClass.simpleName}")
        } catch (e: OutOfMemoryError) {
            Jobs.line("Preview pictures: ${video.name}: not enough memory")
        } finally {
            runCatching { source.release() }
        }
        File(out, INFO).writeText(info.toString())
    }

    private const val INFO = "info.json"
}
