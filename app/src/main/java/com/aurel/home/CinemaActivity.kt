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
    private var writer: CacheWriter? = null
    private val history by lazy { getSharedPreferences("watch",MODE_PRIVATE) }
    private fun key() = data.optString("id").takeIf { it.isNotBlank() }?.let {
        "$it:${data.optInt("season")}:${data.optInt("ep")}"
    } ?: data.getString("url")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        data = JSONObject(intent.getStringExtra("entry")!!)
        view = PlayerView(this)
        setContentView(view)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStart() {
        super.onStart()
        val uri = Uri.parse(data.getString("url"))
        val source = CacheDataSource.Factory().setCache(disk(applicationContext))
            .setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val engine = ExoPlayer.Builder(this).setMediaSourceFactory(
            DefaultMediaSourceFactory(DefaultDataSource.Factory(this,source))).build()
        player = engine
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
                if (!requested && engine.duration > 0 && engine.currentPosition >= engine.duration * 0.75) {
                    requested = true
                    prepareNext(source)
                }
                handler.postDelayed(this,3000)
            }
        })
    }

    private fun prepareNext(source: CacheDataSource.Factory) {
        val q = JSONObject(data.toString()).optJSONArray("queue")
        if (q != null && q.length()>0) {
            val file = File(q.remove(0).toString())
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
                    if (player != null) {
                        ahead = entry
                        if (Uri.parse(url).path?.lowercase()?.let { it.endsWith(".mp4") || it.endsWith(".mkv") } == true) {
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
        val copy = JSONObject(data.toString()).put("time",System.currentTimeMillis()).put("position",p.currentPosition)
        history.edit().putString(key(),copy.toString()).apply()
    }
    override fun onStop() {
        save()
        handler.removeCallbacksAndMessages(null)
        writer?.cancel()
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
