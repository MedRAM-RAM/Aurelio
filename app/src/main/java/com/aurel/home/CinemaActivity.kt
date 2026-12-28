package com.aurel.home

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.*
import android.view.WindowManager
import android.graphics.Color
import android.widget.FrameLayout
import android.view.View
import android.view.Gravity
import androidx.media3.ui.AspectRatioFrameLayout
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
    private lateinit var controls: android.widget.LinearLayout
    private lateinit var nextPanel: android.widget.LinearLayout
    private lateinit var nextLabel: UiButton
    private var skipAuto=false
    private var switching=false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(base,Config(base).language))
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        if (Build.VERSION.SDK_INT>=30) {
            window.insetsController?.apply {
                systemBarsBehavior=android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(android.view.WindowInsets.Type.systemBars())
            }
        } else window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus) immersive()
    }

    private fun buildControls() {
        val ui=MobileUi(this)
        val root=FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(view)
        controls=ui.row().apply {
            background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xcc000000.toInt(),0))
            setPadding(ui.dp(6),ui.dp(8),ui.dp(8),ui.dp(14))
        }
        controls.addView(ui.iconButton(Icon.ChevronRight,getString(R.string.media_back),color=Color.WHITE) {
            finish()
        }.apply { rotation=ui.backRotation })
        val caption=ui.column()
        caption.addView(ui.text(data.optString("name"),TypeStyle.TitleMedium,Color.WHITE).apply {
            maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
        })
        if (data.optInt("ep")>0) caption.addView(ui.text(
            getString(R.string.title_episode_for,data.optInt("season"),data.optInt("ep")),TypeStyle.BodySmall,0xffdad7e5.toInt()))
        controls.addView(caption,ui.lp(0,-2,1f))
        val crop=ui.iconButton(Icon.Screenshot,getString(R.string.player_crop),color=Color.WHITE) {}
        crop.setOnClickListener {
            val fill=view.resizeMode==AspectRatioFrameLayout.RESIZE_MODE_FIT
            view.resizeMode=if(fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            crop.contentDescription=getString(if(fill) R.string.player_fit else R.string.player_crop)
            crop.tooltipText=crop.contentDescription
            Toast.makeText(this,getString(if(fill) R.string.player_crop else R.string.player_fit),Toast.LENGTH_SHORT).show()
        }
        controls.addView(crop)
        offerSave(Uri.parse(data.getString("url")),ui)
        root.addView(controls,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        nextPanel=ui.row().apply {
            visibility=View.GONE
            background=ui.shape(0xe6101018.toInt(),18)
            setPadding(ui.dp(8),ui.dp(2),ui.dp(4),ui.dp(2))
        }
        nextLabel=ui.button(getString(R.string.player_next),icon=Icon.Next,compact=true) { advance() }
        nextLabel.paint(Color.WHITE,Color.BLACK)
        nextPanel.addView(nextLabel)
        nextPanel.addView(ui.iconButton(Icon.Close,getString(R.string.player_keep),color=Color.WHITE) {
            skipAuto=true
            nextPanel.visibility=View.GONE
        })
        root.addView(nextPanel,FrameLayout.LayoutParams(-2,-2,Gravity.END or Gravity.BOTTOM).apply {
            marginEnd=ui.dp(14); bottomMargin=ui.dp(100)
        })
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { controls.visibility=it })
        root.setOnApplyWindowInsetsListener { _,insets ->
            val cut=insets.displayCutout
            controls.setPadding((cut?.safeInsetLeft ?: 0)+ui.dp(6),(cut?.safeInsetTop ?: 0)+ui.dp(8),
                (cut?.safeInsetRight ?: 0)+ui.dp(8),ui.dp(14))
            insets
        }
        setContentView(root)
    }

    private fun advance() {
        if(switching) return
        switching=true
        history.edit().remove(key()).apply()
        if(!skipAuto) ahead?.let { open(this,it) }
        finish()
    }

    private fun showNext(engine: ExoPlayer) {
        val remaining=PlaybackCore.nextCountdown(engine.currentPosition,engine.duration)
        val show=remaining!=null && ahead!=null && !skipAuto
        nextPanel.setVisibleIfChanged(show)
        if(show) nextLabel.text=getString(R.string.player_next)+"  ·  "+remaining
    }

    private fun offerSave(uri: Uri, ui: MobileUi) {
        val ext = PlaybackCore.direct(uri.path) ?: return
        if (uri.scheme !in listOf("https","http")) return
        val button=ui.iconButton(Icon.Download,getString(R.string.player_save),color=Color.WHITE) {}
        controls.addView(button)
        button.setOnClickListener {
            button.isEnabled = false
            (button.getChildAt(0) as IconView).setIcon(Icon.Clock)
            Toast.makeText(this,R.string.player_saving,Toast.LENGTH_SHORT).show()
            val source=streamCache()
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
                    (button.getChildAt(0) as IconView).setIcon(if(result.isSuccess) Icon.Check else Icon.Download)
                    Toast.makeText(ctx,if(result.isSuccess) R.string.player_saved else R.string.player_save_failed,Toast.LENGTH_LONG).show()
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
        buildControls()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun streamCache()=CacheDataSource.Factory().setCache(disk(applicationContext))
        .setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory())
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    override fun onStart() {
        super.onStart()
        requested = false
        ahead = null
        val autoplay = Config(this).autoplayNext
        val uri = Uri.parse(data.getString("url"))
        val source=streamCache()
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
                    advance()
                }
            }
        })
        val resume = history.getString(key(),null)?.let { JSONObject(it).optLong("position") } ?: 0L
        engine.setMediaItem(item.build(),resume)
        engine.prepare()
        engine.play()
        var ticks=0
        handler.post(object: Runnable {
            override fun run() {
                if (engine !== player) return
                if(ticks++ % 3==0) save()
                showNext(engine)
                if (!requested && PlaybackCore.ready(engine.currentPosition,engine.duration,autoplay)) {
                    requested = true
                    prepareNext(source,engine)
                }
                handler.postDelayed(this,1000)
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
        if (switching || p.currentPosition < 1000 || p.playbackState == Player.STATE_ENDED) return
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
