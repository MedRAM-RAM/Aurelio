package com.aurel.home

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.*
import android.view.WindowManager
import android.widget.Toast
import androidx.media3.common.*
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CinemaActivity : Activity() {
    companion object {
        private var cache: SimpleCache? = null
        @Synchronized private fun disk(c: Context) = cache ?: SimpleCache(
            File(c.cacheDir,"video"), LeastRecentlyUsedCacheEvictor(512L*1024*1024),
            StandaloneDatabaseProvider(c)).also { cache = it }

        fun play(c: Context, url: String, name: String, id: String = "", season: Int = 0, ep: Int = 0) {
            open(c, JSONObject().put("url",url).put("name",name).put("id",id).put("season",season).put("ep",ep))
        }
        fun open(c: Context, data: JSONObject) {
            c.startActivity(Intent(c,CinemaActivity::class.java).putExtra("entry",data.toString()))
        }
        fun local(c: Context, files: List<File>, index: Int) {
            val f = files[index]
            open(c, JSONObject().put("url",Uri.fromFile(f)).put("name",f.nameWithoutExtension)
                .put("queue",org.json.JSONArray(files.drop(index+1).take(50).map { it.path })))
        }
    }

    private lateinit var data: JSONObject
    private lateinit var view: PlayerView
    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var ahead: JSONObject? = null
    private var requested = false
    private fun offerSave(uri: Uri, source: CacheDataSource.Factory) {
        val ext = PlaybackCore.direct(uri.path) ?: return
        if (uri.scheme !in listOf("https","http")) return
        val ar = resources.configuration.locales[0].language == "ar"
        val button = android.widget.Button(this)
        button.text = if (ar) "حفظ في المكتبة" else "Save to library"
        view.overlayFrameLayout?.addView(button,android.widget.FrameLayout.LayoutParams(-2,-2,android.view.Gravity.TOP or android.view.Gravity.END))
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { button.visibility = it })
        button.setOnClickListener {
            button.isEnabled = false
            button.text = if (ar) "جارٍ الحفظ" else "Saving…"
            val ctx = applicationContext
            val entry = JSONObject(data.toString())
            Thread {
                val result = runCatching {
                    val dirs = MediaHost.dirs(ctx)
                    val ep = entry.optInt("ep")
                    val season = entry.optInt("season")
                    val base = (if (ep>0) dirs.shows else dirs.movies).canonicalFile
                    val id = entry.optString("id").takeIf { it.matches(Regex("tt[0-9]+")) }
                    val title = OrganizerCore.safe(entry.optString("name")).take(65).trim('.',' ').ifBlank { "Video" }
                    val folder = File(base,title + (id?.let { " [imdbid-$it]" } ?: "")).canonicalFile
                    require(folder.parentFile == base)
                    folder.mkdirs()
                    val suffix = if (ep>0) " S%02dE%02d".format(java.util.Locale.ROOT,season,ep) else ""
                    val dest = File(folder,"$title$suffix.$ext")
                    check(!dest.exists())
                    val tmp = File.createTempFile(".saving-", ".part", folder)
                    try {
                        val input = source.createDataSource()
                        try {
                            val size = input.open(DataSpec(uri))
                            check(size>0 && folder.usableSpace > size)
                            val buf = ByteArray(128*1024)
                            tmp.outputStream().use { out ->
                                while (true) {
                                    val count = input.read(buf,0,buf.size)
                                    if (count<0) break
                                    out.write(buf,0,count)
                                }
                            }
                            check(tmp.length()==size)
                        } finally { input.close() }
                        java.nio.file.Files.move(tmp.toPath(),dest.toPath())
                    } finally { tmp.delete() }
                }
                runOnUiThread {
                    button.isEnabled = result.isFailure
                    button.text = if (result.isSuccess) (if (ar) "تم الحفظ" else "Saved") else (if (ar) "تعذر الحفظ" else "Save failed")
                    Toast.makeText(ctx,button.text,Toast.LENGTH_LONG).show()
                }
            }.start()
        }
    }
    private var writer: CacheWriter? = null
    private val history by lazy { getSharedPreferences("watch",MODE_PRIVATE) }
    private fun key() = PlaybackCore.key(data.optString("id"),data.optInt("season"),data.optInt("ep"),data.getString("url"))

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        data = JSONObject(intent.getStringExtra("entry")!!)
        view = PlayerView(this).apply { setShowSubtitleButton(true) }
        setContentView(view)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStart() {
        super.onStart()
        requested = false
        ahead = null
        val autoplay = Config(this).autoplayNext
        val uri = Uri.parse(data.getString("url"))
        val source = CacheDataSource.Factory().setCache(disk(applicationContext))
            .setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val engine = ExoPlayer.Builder(this).setMediaSourceFactory(
            DefaultMediaSourceFactory(DefaultDataSource.Factory(this,source))).build()
        player = engine
        view.overlayFrameLayout?.removeAllViews()
        offerSave(uri,source)
        view.player = engine
        val item = MediaItem.Builder().setUri(uri)
        if (uri.scheme == "file") {
            val file = File(uri.path!!)
            val subs = file.parentFile?.listFiles().orEmpty().filter {
                it.name.startsWith(file.nameWithoutExtension+".") && it.extension.lowercase() in listOf("srt","vtt")
            }.map {
                MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(it))
                    .setMimeType(if (it.extension.equals("srt",true)) MimeTypes.APPLICATION_SUBRIP else MimeTypes.TEXT_VTT)
                    .setLabel(it.name).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
            }
            item.setSubtitleConfigurations(subs)
        }
        engine.addListener(object: Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(this@CinemaActivity,error.errorCodeName,Toast.LENGTH_LONG).show()
                finish()
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && packageManager.hasSystemFeature("android.software.leanback")) {
                    val display = windowManager.defaultDisplay
                    val modes = display.supportedModes.map { FrameRates.Mode(it.modeId,it.physicalWidth,it.physicalHeight,it.refreshRate) }
                    FrameRates.best(modes,display.mode.modeId,engine.videoFormat?.frameRate ?: 0f)?.let {
                        window.attributes = window.attributes.apply { preferredDisplayModeId = it }
                    }
                }
                if (playbackState == Player.STATE_ENDED) {
                    history.edit().remove(key()).apply()
                    ahead?.let { open(this@CinemaActivity,it) }
                    finish()
                }
            }
        })
        val resume = history.getString(key(),null)?.let { JSONObject(it).optLong("position") } ?: 0L
        engine.setMediaItem(item.build(),resume)
        engine.prepare()
        engine.play()
        handler.post(object: Runnable {
            override fun run() {
                if (engine !== player) return
                save()
                if (!requested && PlaybackCore.ready(engine.currentPosition,engine.duration,autoplay)) {
                    requested = true
                    prepareNext(source,engine)
                }
                handler.postDelayed(this,3000)
            }
        })
    }

    private fun prepareNext(source: CacheDataSource.Factory, owner: ExoPlayer) {
        val q = JSONObject(data.toString()).optJSONArray("queue")
        if (q != null && q.length()>0) {
            val file = generateSequence { if (q.length() == 0) null else File(q.remove(0).toString()) }.firstOrNull { it.isFile } ?: return
            ahead = JSONObject().put("url",Uri.fromFile(file)).put("name",file.nameWithoutExtension).put("queue",q)
            return
        }
        if (data.optInt("ep") <= 0) return
        val next = data.optInt("ep")+1
        io.execute {
            runCatching {
                val result = MediaHost.call(applicationContext,"GET","discover/streams",mapOf(
                    "id" to data.getString("id"),"type" to "series","season" to data.getInt("season").toString(),"episode" to next.toString()))
                val rows = result.getJSONArray("streams")
                val url = (0 until rows.length()).map { rows.getJSONObject(it).optString("url") }.first { it.startsWith("http") }
                val entry = JSONObject(data.toString()).put("url",url).put("ep",next)
                val task = CacheWriter(source.createDataSource(), DataSpec.Builder().setUri(url).setLength(4194304L).build(),null,null)
                handler.post {
                    if (player === owner) {
                        ahead = entry
                        if (PlaybackCore.direct(Uri.parse(url).path) != null) {
                            writer = task
                            io.execute { runCatching { task.cache() } }
                        }
                    }
                }
            }
        }
    }
    private fun save() {
        val p = player ?: return
        if (p.currentPosition < 1000 || p.playbackState == Player.STATE_ENDED) return
        val copy = JSONObject(data.toString()).put("time",System.currentTimeMillis()).put("position",p.currentPosition).put("duration",p.duration)
        history.edit().putString(key(),copy.toString()).apply()
    }
    override fun onStop() {
        save()
        handler.removeCallbacksAndMessages(null)
        writer?.cancel()
        writer = null
        player?.release()
        player = null
        view.player = null
        super.onStop()
    }
    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }
}
