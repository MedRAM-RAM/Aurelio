package com.aurel.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.view.ViewGroup
import android.view.View
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.TextView
import java.util.concurrent.Executors

/** The phone's landing screen: server state, vitals and services. */
class MainActivity : MobileActivity() {
    private lateinit var cfg: Config
    private val p get() = design.p

    // Hero
    private lateinit var hero: LinearLayout
    private lateinit var heroBg: GradientDrawable
    private lateinit var status: MobileUi.Pill
    private lateinit var phone: TextView
    private lateinit var summary: TextView
    private lateinit var toggle: UiButton
    private val heroTexts = mutableListOf<TextView>()
    private val heroIcons = mutableListOf<IconView>()
    private var heroOnline: Boolean? = null

    // Vitals
    private lateinit var heat: MobileUi.Banner
    private lateinit var battery: MobileUi.GaugeTile
    private lateinit var temperature: MobileUi.GaugeTile
    private lateinit var cpu: MobileUi.GaugeTile
    private lateinit var memory: MobileUi.GaugeTile
    private lateinit var storage: MobileUi.GaugeTile
    private lateinit var network: MobileUi.GaugeTile

    // Services
    private lateinit var services: MobileUi.GroupLayout
    private lateinit var servicesEmpty: View
    private val serviceRows = linkedMapOf<String, Pair<MobileUi.ListRow, MobileUi.Pill>>()


    private lateinit var downloadsBanner: MobileUi.Banner
    private var downloadsTick = 0

    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var sampling = false
    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if(dashboard.visibility != View.VISIBLE) return
            refresh()
            sampleVitals()
            if (downloadsTick++ % 2 == 0) sampleDownloads()
            ui.postDelayed(this, 2000)
        }
    }

    private lateinit var recent: LinearLayout
    private lateinit var featured: LinearLayout
    private lateinit var saved: LinearLayout
    private lateinit var local: LinearLayout
    private lateinit var catalogs: LinearLayout
    private lateinit var dashboard: LinearLayout
    private var lastSaved: List<StremioCore.MetaPreview>? = null
    private var request = 0

    private fun discover(mode: Int = 0, search: Boolean = false) {
        startActivity(Intent(this,DiscoverActivity::class.java).putExtra("mode",mode).putExtra("focus",search))
    }

    private fun openTitle(m: StremioCore.MetaPreview) {
        startActivity(Intent(this,TitleActivity::class.java).putExtra("type",m.type).putExtra("id",m.id)
            .putExtra("name",m.name).putExtra("year",m.year ?: 0).putExtra("poster",m.poster.orEmpty()))
    }

    private fun openFile() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"), 701)
    }

    private fun cinemaHome(page: LinearLayout) {
        design.topAction(Icon.Search,getString(R.string.discover_search)) { discover(search=true) }
        design.topAction(Icon.Folder,getString(R.string.home_local)) { openFile() }
        featured=design.column(); page.addView(featured)
        recent=design.column(); page.addView(recent)
        saved=design.column(); page.addView(saved)
        local=design.column(); page.addView(local)
        catalogs=design.column(); page.addView(catalogs)
        loadCatalogs()
    }

    private fun placeholder(loading: Boolean) {
        featured.removeAllViews()
        val stage=FrameLayout(this)
        stage.background=design.shape(p.surfaceHigh,Shape.XL)
        stage.clipToOutline=true
        stage.addView(Horizon(this))
        stage.addView(design.fade(0x00000000,0x00000000,0x22000000,0xed090910.toInt()))
        val info=design.column().apply { gravity=android.view.Gravity.CENTER_HORIZONTAL }
        info.addView(design.text(getString(if(loading) R.string.home_connecting else R.string.cinema_offline),
            if (loading) TypeStyle.TitleMedium else TypeStyle.HeadlineSmall,Color.WHITE).apply { gravity=android.view.Gravity.CENTER })
        val row=design.row()
        row.addView(design.button(getString(R.string.home_local),icon=Icon.Play,compact=true) { openFile() }
            .apply { paint(Color.WHITE,Color.BLACK) },design.lp(0,-2,1f))
        if (!loading) row.addView(design.button(getString(R.string.home_retry),icon=Icon.Refresh,compact=true) { loadCatalogs() }
            .apply { paint(0x33ffffff,Color.WHITE) },design.lp(0,-2,1f,start=8))
        info.addView(row,design.lp(top=12))
        stage.addView(info,FrameLayout.LayoutParams(-1,-2,android.view.Gravity.BOTTOM).apply {
            setMargins(design.dp(18),0,design.dp(18),design.dp(22))
        })
        featured.addView(stage,design.lp(h=design.dp(design.heroHeight())))
        if (!loading) featured.addView(design.listRow(Icon.Plug,getString(R.string.addons_title),
            getString(R.string.settings_addons_body)) { startActivity(Intent(this,AddonsActivity::class.java)) }.view,design.lp(top=12))
    }

    private fun loadCatalogs() {
        val generation=++request
        placeholder(true)
        catalogs.removeAllViews()
        mediaCall("GET","discover/catalogs") { response ->
            if(generation!=request) return@mediaCall
            val entries=response.getOrNull()?.optJSONArray("catalogs") ?: org.json.JSONArray()
            val sources=listOf("movie","series").mapNotNull { type ->
                (0 until entries.length()).map { entries.getJSONObject(it) }.firstOrNull { it.optString("type")==type }
            }
            var remaining=sources.size
            var hasFeature=false
            if(remaining==0) placeholder(false)
            for (catalog in sources) {
                val type=catalog.getString("type")
                val shelf=design.column()
                catalogs.addView(shelf)
                val query=mutableMapOf("type" to type,"url" to catalog.optString("url"),"id" to catalog.optString("id"),"skip" to "0")
                if (catalog.optBoolean("genreRequired")) catalog.optJSONArray("genres")?.optString(0)?.let { query["genre"]=it }
                mediaCall("GET","discover/browse",query) load@{ r ->
                    if(generation!=request) return@load
                    remaining--
                    val items=StremioCore.parseMetas(org.json.JSONObject().put("metas",r.getOrNull()?.optJSONArray("results")))
                    if(items.isNotEmpty()) {
                        if(!hasFeature) {
                            hasFeature=true
                            featured.removeAllViews()
                            featured.addView(design.spotlight(items,::openTitle))
                        }
                        val movie=type=="movie"
                        posterShelf(shelf,getString(if(movie) R.string.discover_movies else R.string.discover_shows),
                            items.take(16).map { m -> GridItem(m.name,m.year?.toString(),m.poster) { openTitle(m) } }) { discover(if(movie) 0 else 1) }
                    }
                    if (remaining==0 && !hasFeature) placeholder(false)
                }
            }
        }
    }

    private fun shelfRow(parent: LinearLayout,title: String,more: (() -> Unit)?=null): LinearLayout {
        val heading=design.row()
        heading.addView(design.text(title,TypeStyle.TitleMedium).apply {
            textSize=19f; isAccessibilityHeading=true
        },design.lp(0,-2,1f))
        if (more!=null) heading.addView(design.iconButton(Icon.ChevronRight,getString(R.string.media_more),action=more)
            .apply { if(design.rtl) rotation=180f })
        heading.minimumHeight=design.dp(48)
        parent.addView(heading,design.lp(top=12))
        val row=design.row().apply { gravity=android.view.Gravity.TOP }
        parent.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled=false
            addView(row)
        })
        return row
    }

    private fun posterShelf(parent: LinearLayout,title: String,items: List<GridItem>,more: () -> Unit) {
        if (items.isEmpty()) return
        val strip=shelfRow(parent,title,more)
        val width=(resources.configuration.screenWidthDp*.31f).toInt().coerceIn(104,152)
        for (m in items) {
            val cell=design.column()
            cell.addView(design.poster(m.poster,width,width*3/2))
            cell.addView(design.text(m.title,TypeStyle.LabelLarge).apply {
                maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
            },design.lp(top=7))
            m.sub?.let { cell.addView(design.text(it,TypeStyle.BodySmall,p.onSurfaceVariant)) }
            cell.isFocusable=true; cell.contentDescription=m.title
            design.pressScale(cell)
            cell.setOnClickListener { m.onClick() }
            strip.addView(cell,design.lp(design.dp(width),-2,end=12))
        }
    }

    fun refreshSaved() {
        val entries=cfg.watchLater
        if (entries==lastSaved) return
        lastSaved=entries
        saved.removeAllViews()
        posterShelf(saved,getString(R.string.discover_later),entries.take(12).map { m ->
            GridItem(m.name,m.year?.toString(),m.poster) { openTitle(m) }
        }) { discover(2) }
    }

    private fun refreshLocal() {
        background({ LibraryIndex.scan(MediaHost.dirs(this)).take(10) }) { result ->
            result.onSuccess { items ->
                local.removeAllViews()
                posterShelf(local,getString(R.string.home_recent),items.map { m ->
                    GridItem(m.name,m.year?.toString(),LibraryIndex.poster(m)) {
                        val files=m.orderedFiles()
                        if(files.size==1) CinemaActivity.local(this,files,0)
                        else design.choose(m.name,files.map { it.name to null },-1) { CinemaActivity.local(this,files,it) }
                    }
                }) { startActivity(Intent(this,LibraryActivity::class.java)) }
            }
        }
    }

    private fun resumeRows() {
        recent.removeAllViews()
        val prefs=getSharedPreferences("watch",MODE_PRIVATE)
        val rows=prefs.all.mapNotNull { (key,value) -> runCatching { key to org.json.JSONObject(value.toString()) }.getOrNull() }
            .sortedByDescending { it.second.optLong("time") }
        if (rows.isEmpty()) return
        val strip=shelfRow(recent,getString(R.string.home_resume))
        for ((key,d) in rows.take(12)) {
            val suffix=if (d.optInt("ep")>0) " S"+d.optInt("season")+" E"+d.optInt("ep") else ""
            val position=d.optLong("position")
            val duration=d.optLong("duration")
            val card=design.column()
            val art=FrameLayout(this)
            val imdb=d.optString("id").takeIf { it.matches(Regex("tt[0-9]+")) }
            art.background=design.shape(p.surfaceHigh,Shape.MD)
            art.clipToOutline=true
            art.addView(Horizon(this))
            val image=android.widget.ImageView(this).apply { scaleType=android.widget.ImageView.ScaleType.CENTER_CROP }
            art.addView(image)
            Posters.load(imdb?.let { "https://images.metahub.space/background/medium/$it/img" },image)
            art.addView(design.fade(0,0,0xaa000000.toInt()))
            art.addView(design.iconBadge(Icon.Play,0x99000000.toInt(),Color.WHITE,42),
                FrameLayout.LayoutParams(design.dp(42),design.dp(42),android.view.Gravity.CENTER))
            val left=if(duration>position) getString(R.string.media_left,(duration-position+59999)/60000)
                else "%d:%02d".format(position/60000,position/1000%60)
            art.addView(design.text(left,TypeStyle.LabelSmall,Color.WHITE),
                FrameLayout.LayoutParams(-2,-2,android.view.Gravity.BOTTOM or android.view.Gravity.END).apply {
                    marginEnd=design.dp(10); bottomMargin=design.dp(10)
                })
            if(duration>0) {
                val track=design.row().apply { setBackgroundColor(0x55ffffff) }
                val progress=(position.toFloat()/duration).coerceIn(0f,1f)
                track.weightSum=1f
                track.addView(View(this).apply { setBackgroundColor(p.secondary) },design.lp(0,-1,progress))
                art.addView(track,FrameLayout.LayoutParams(-1,design.dp(4),android.view.Gravity.BOTTOM))
            }
            card.addView(art,design.lp(-1,design.dp(117)))
            val title=d.optString("name")+suffix
            card.addView(design.text(title,TypeStyle.LabelLarge).apply {
                maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
            },design.lp(top=6))
            card.isFocusable=true
            design.pressScale(card)
            card.setOnClickListener { CinemaActivity.open(this,d) }
            card.setOnLongClickListener {
                design.choose(title,listOf(getString(R.string.home_restart_video) to null,getString(R.string.home_forget) to null),-1) {
                    prefs.edit().remove(key).apply()
                    resumeRows()
                    if(it==0) CinemaActivity.open(this,d)
                }
                true
            }
            strip.addView(card,design.lp(design.dp(208),-2,end=12))
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, result: Intent?) {
        super.onActivityResult(requestCode,resultCode,result)
        if (requestCode != 701 || resultCode != RESULT_OK) return
        val uri = result?.data ?: return
        runCatching { contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        CinemaActivity.play(this,uri.toString(),uri.lastPathSegment?.substringAfterLast('/') ?: "Video")
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        Paths(this).ensure()
        runCatching { UpdateJobService.schedule(this) }
        val page = design.page(MainActivity::class.java, "Aurel", maxWidth = 1040)
        cinemaHome(page)
        dashboard = design.column().apply { visibility = View.GONE }
        design.topAction(Icon.Server,getString(R.string.home_services)) {
            dashboard.visibility = if (dashboard.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            ui.removeCallbacks(tick)
            if(dashboard.visibility == View.VISIBLE) ui.post(tick)
            page.parent?.let { (it.parent as? android.widget.ScrollView)?.smoothScrollTo(0,0) }
        }
        page.addView(dashboard,0)
        dashboard.addView(buildHero())

        heat = design.banner(Tone.Warning, Icon.Thermometer, getString(R.string.home_warm_title),
            getString(R.string.home_warm_body))
        heat.view.visibility = View.GONE
        dashboard.addView(heat.view)

        downloadsBanner = design.banner(Tone.Primary, Icon.Download, getString(R.string.dl_title), null, getString(R.string.lib_show)) {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }
        downloadsBanner.view.visibility = View.GONE
        dashboard.addView(downloadsBanner.view, design.lp(top = Space.SM))

        dashboard.addView(design.header(getString(R.string.home_vitals)))
        battery = design.gaugeTile(Icon.Battery, getString(R.string.home_battery))
        temperature = design.gaugeTile(Icon.Thermometer, getString(R.string.home_temperature))
        cpu = design.gaugeTile(Icon.Cpu, getString(R.string.home_cpu))
        memory = design.gaugeTile(Icon.Memory, getString(R.string.home_memory))
        storage = design.gaugeTile(Icon.Storage, getString(R.string.home_storage))
        network = design.gaugeTile(Icon.Network, getString(R.string.home_network), ring = false)
        design.grid(dashboard, listOf(battery, temperature, cpu, memory, storage, network).map { it.view })

        services = design.group(dashboard, getString(R.string.home_services))
        servicesEmpty = design.state(Icon.Server, getString(R.string.home_no_services),
            getString(R.string.home_no_services_body))
        servicesEmpty.layoutParams = design.lp()
        dashboard.addView(servicesEmpty)
        val logs = design.group(dashboard)
        logs.item(design.listRow(Icon.Logs, getString(R.string.home_service_logs), getString(R.string.home_service_logs_body)) { showLogs() }.view)
        (logs.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.SM)

        if (savedInstanceState == null) design.enter(page)
        refresh()
    }

    /** A line on the Overview while something is downloading: how many and how fast. */
    private fun sampleDownloads() {
        if (!ServerService.active) { runOnUiThread { downloadsBanner.view.visibility = View.GONE }; return }
        worker.execute {
            val s = runCatching { MediaHost.engine(this).downloads.snapshot() }.getOrNull() ?: return@execute
            val n = s.items.count { it.state == DownloadsCore.State.ACTIVE || it.state == DownloadsCore.State.METADATA }
            runOnUiThread {
                if (n > 0) { downloadsBanner.set(Tone.Primary, Icon.Download, getString(R.string.dl_overview_card, n, DownloadsCore.speedText(s.down)), null); downloadsBanner.view.visibility = View.VISIBLE }
                else downloadsBanner.view.visibility = View.GONE
            }
        }
    }

    private fun buildHero(): LinearLayout {
        heroBg = design.shape(p.surfaceHigh, Shape.LG)
        hero = design.column().apply {
            background = heroBg
            setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
            layoutParams = design.lp()
        }
        val state = design.column()
        val top = design.row()
        status = design.pill(getString(R.string.home_offline), Tone.Neutral)
        top.addView(status.view, design.lp(-2, -2))
        val name = runCatching { android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.DEVICE_NAME) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        phone = design.text(name, TypeStyle.BodySmall, p.onSurfaceVariant).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; tooltipText = name
            gravity = android.view.Gravity.END
        }
        top.addView(phone, design.lp(0, -2, 1f, start = Space.SM))
        state.addView(top)

        val control = design.row()
        summary = design.text("", TypeStyle.BodyMedium, p.onSurfaceVariant).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        control.addView(summary, design.lp(0, -2, 1f, end = Space.SM))
        toggle = design.button(getString(R.string.home_start_server), ButtonKind.Filled, Icon.Power, compact = true) { onToggle() }
        control.addView(toggle, design.lp(-2, -2))
        state.addView(control, design.lp(top = Space.XS))

        hero.addView(state)
        return hero
    }

    private fun onToggle() {
        if (Build.VERSION.SDK_INT >= 33 && !ServerService.running && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        if (ServerService.active) {
            design.confirm(getString(R.string.home_stop_title), getString(R.string.home_stop_body),
                getString(R.string.home_stop_server), destructive = true) {
                ServerService.stop(this); design.haptic(toggle, Haptic.Confirm)
                ui.postDelayed(::refresh, 300)
            }
        } else {
            design.haptic(toggle, Haptic.Confirm)
            ServerService.start(this); ui.postDelayed(::refresh, 300)
        }
    }

    private fun showLogs() {
        val daemons = ServerService.supervisor?.daemons.orEmpty()
        if (daemons.isEmpty()) { logSheet(getString(R.string.home_service_logs), null); return }
        val options = listOf(getString(R.string.home_logs_all) to null as String?) + daemons.map { serviceName(it.spec.name) to null }
        design.choose(getString(R.string.home_service_logs), options, -1, getString(R.string.home_logs_choose)) { index ->
            logSheet(options[index].first, if (index == 0) null else daemons[index - 1].spec.name)
        }
    }

    /** The recent output of [service], or of all services when null. */
    private fun logSheet(title: String, service: String?) {
        val daemons = ServerService.supervisor?.daemons.orEmpty().filter { service == null || it.spec.name == service }
        val output = daemons.flatMap { d -> d.log.tail(if (service == null) 40 else 120).map { if (service == null) "[${d.spec.name}] $it" else it } }
            .joinToString("\n").ifEmpty { getString(R.string.home_no_activity) }
        val s = design.sheet(title)
        s.body.addView(logBox(output), design.lp(top = Space.SM))
        val r = design.row()
        r.addView(design.button(getString(R.string.common_copy), ButtonKind.Tonal, Icon.Copy) { design.copy(getString(R.string.logs), output, host = s.frame) })
        s.body.addView(r, design.lp(top = Space.MD))
        s.done(); s.show()
    }

    private fun logBox(output: String) = design.text(output, TypeStyle.BodySmall, p.onSurfaceVariant).apply {
        typeface = Typeface.MONOSPACE; textSize = 11.5f; setTextIsSelectable(true)
        background = design.shape(p.surfaceHighest, Shape.MD)
        setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
    }

    private fun serviceSheet(name: String) {
        val d = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == name } ?: return
        val s = design.sheet(serviceName(name))
        val (label, tone) = stateOf(d)
        s.body.addView(design.pill(label, tone).view, design.lp(-2, -2, top = Space.XS))
        if (d.restarts > 0) s.body.addView(design.text(resources.getQuantityString(R.plurals.home_restarted_since, d.restarts, d.restarts),
            TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(top = Space.MD))
        s.body.addView(design.text(getString(R.string.home_recent_output), TypeStyle.TitleSmall), design.lp(top = Space.LG, bottom = Space.SM))
        s.body.addView(logBox(d.log.tail(60).joinToString("\n").ifEmpty { getString(R.string.home_no_output) }))
        s.actions(getString(R.string.common_restart), ButtonKind.Tonal, getString(R.string.common_close)) {
            ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == name }?.restart()
            design.snackbar(getString(R.string.home_restarting, serviceName(name)))
            true
        }
        s.show()
    }

    override fun onResumeUnlocked() {
        resumeRows()
        refreshSaved()
        refreshLocal()
        (featured.getChildAt(0)?.tag as? Runnable)?.run()
        ui.removeCallbacks(tick)
        if (dashboard.visibility==View.VISIBLE) ui.post(tick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }

    private fun refresh() {
        val sv = ServerService.supervisor
        val daemons = sv?.daemons.orEmpty()
        val online = sv != null
        val running = daemons.count { it.state == Supervisor.State.RUNNING }
        val trouble = daemons.count { it.state == Supervisor.State.BACKOFF }
        when {
            online && trouble > 0 -> status.set(getString(R.string.home_needs_attention), Tone.Warning)
            online -> status.set(getString(R.string.home_online), Tone.Success)
            ServerService.active -> status.set(getString(R.string.state_starting), Tone.Warning)
            else -> status.set(getString(R.string.home_offline), Tone.Neutral)
        }
        summary.setTextIfChanged(when {
            online && daemons.isEmpty() -> getString(R.string.home_summary_none)
            online -> getString(R.string.home_summary_running, running, daemons.size) + if (trouble > 0) " · " + getString(R.string.home_summary_retrying, trouble) else ""
            ServerService.active -> getString(R.string.home_summary_preparing)
            else -> getString(R.string.home_summary_off)
        })
        toggle.setTextIfChanged(if (ServerService.active) getString(R.string.home_stop_server) else getString(R.string.home_start_server))
        paintHero(ServerService.active)


        // Services: rebuild the rows only when the set of services changes.
        val names = daemons.map { it.spec.name }
        if (names != serviceRows.keys.toList()) {
            services.removeAllViews(); serviceRows.clear()
            for (d in daemons) {
                val row = design.listRow(iconFor(d.spec.name), serviceName(d.spec.name), null, Trailing.None) { serviceSheet(d.spec.name) }
                val pill = design.pill()
                row.end.addView(pill.view, design.lp(-2, -2, start = Space.SM))
                services.item(row.view)
                serviceRows[d.spec.name] = row to pill
            }
        }
        services.setVisibleIfChanged(daemons.isNotEmpty())
        servicesEmpty.setVisibleIfChanged(daemons.isEmpty())
        for (d in daemons) {
            val (row, pill) = serviceRows[d.spec.name] ?: continue
            val (label, tone) = stateOf(d)
            pill.set(label, tone)
            row.setSupporting(if (d.restarts > 0) resources.getQuantityString(R.plurals.home_restarts_short, d.restarts, d.restarts) else null)
        }
    }

    /** Colours the hero by server state: primary container when on, a neutral surface when off. */
    private fun paintHero(on: Boolean) {
        if (heroOnline == on) return
        val first = heroOnline == null
        heroOnline = on
        val bg = if (on) p.primaryContainer else p.surfaceHigh
        val ink = if (on) p.onPrimaryContainer else p.onSurface
        val soft = if (on) p.alpha(p.onPrimaryContainer, 0.8f) else p.onSurfaceVariant
        fun apply(b: Int, i: Int, s: Int) {
            heroBg.setColor(b)
            heroTexts.forEach { it.setTextColor(i) }
            summary.setTextColor(s); phone.setTextColor(s)
            heroIcons.forEach { it.color = s }
        }
        if (first) apply(bg, ink, soft)
        else {
            val oldBg = if (!on) p.primaryContainer else p.surfaceHigh
            design.animateColor(oldBg, bg) { heroBg.setColor(it) }
            apply(bg, ink, soft)
        }
        if (on) toggle.paint(p.onPrimaryContainer, p.primaryContainer) else toggle.paint(ButtonKind.Filled)
        toggle.icon = if (on) Icon.Stop else Icon.Power
    }

    private fun sampleVitals() {
        if (sampling) return
        sampling = true
        try {
            worker.execute {
                val dev = Device(this)
                val m = runCatching { Metrics.sample(this) }.getOrNull()
                runOnUiThread {
                    sampling = false
                    if (!isFinishing && !isDestroyed) showVitals(dev, m)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { sampling = false }
    }

    private fun showVitals(dev: Device, m: org.json.JSONObject?) {
        val pct = dev.batteryPercent
        battery.set(if (pct < 0) "—" else "$pct%", if (dev.charging) getString(R.string.home_charging) else getString(R.string.home_on_battery), if (pct < 0) 0f else pct / 100f,
            when { dev.charging -> Tone.Success; pct in 0..15 -> Tone.Error; pct in 16..30 -> Tone.Warning; else -> Tone.Primary },
            spoken = if (pct < 0) getString(R.string.common_unknown) else getString(R.string.home_battery_spoken, pct))
        val t = dev.batteryTempC
        val cpuTemp = m?.optDouble("cpuTemp")?.takeIf { !it.isNaN() }
        temperature.set(String.format(uiLocale, "%.0f °C", t), when {
            dev.hot -> getString(R.string.home_too_warm)
            cpuTemp != null -> getString(R.string.home_cpu_temperature, String.format(uiLocale, "%.0f", cpuTemp))
            else -> getString(R.string.home_battery)
        }, (t - 20f) / 30f, when { dev.hot -> Tone.Error; t >= 40f -> Tone.Warning; else -> Tone.Primary }, spoken = getString(R.string.home_temperature_spoken, String.format(uiLocale, "%.0f", t)))
        heat.view.setVisibleIfChanged(dev.hot)

        val load = m?.optDouble("cpu", 0.0) ?: 0.0
        val cores = m?.optInt("cores", Runtime.getRuntime().availableProcessors()) ?: Runtime.getRuntime().availableProcessors()
        cpu.set(String.format(uiLocale, "%.0f%%", load), getString(R.string.home_cores, cores), (load / 100).toFloat(), if (load >= 85) Tone.Warning else Tone.Primary,
            spoken = getString(R.string.home_load_spoken, String.format(uiLocale, "%.0f", load)))

        val ramUsed = 1f - dev.ramFreeMb.toFloat() / dev.ramTotalMb.coerceAtLeast(1)
        memory.set(gb(dev.ramFreeMb), getString(R.string.home_free_of, gb(dev.ramTotalMb, 0)), ramUsed, if (ramUsed >= 0.9f) Tone.Warning else Tone.Primary)
        val diskUsed = 1f - dev.storageFreeMb.toFloat() / dev.storageTotalMb.coerceAtLeast(1)
        storage.set(gb(dev.storageFreeMb), getString(R.string.home_free_of, gb(dev.storageTotalMb, 0)), diskUsed,
            when { diskUsed >= 0.95f -> Tone.Error; diskUsed >= 0.85f -> Tone.Warning; else -> Tone.Primary })
        val rx = m?.optLong("rxBps", 0) ?: 0
        val tx = m?.optLong("txBps", 0) ?: 0
        network.set("↓ ${rate(rx)}", "↑ ${rate(tx)}", null, Tone.Primary, spoken = getString(R.string.home_network_spoken, rate(rx), rate(tx)))
    }

    /** The language this screen is in, for numbers; services and logs keep the phone's own locale. */
    private val uiLocale get() = resources.configuration.locales[0]

    private fun gb(mb: Long, decimals: Int = 1) =
        if (decimals == 0) String.format(uiLocale, "%.0f GB", mb / 1024.0) else String.format(uiLocale, "%.1f GB", mb / 1024.0)

    private fun rate(bps: Long) = when {
        bps >= 1_000_000 -> String.format(uiLocale, "%.1f MB/s", bps / 1_000_000.0)
        bps >= 1_000 -> String.format(uiLocale, "%.0f KB/s", bps / 1_000.0)
        else -> "$bps B/s"
    }

    private fun stateOf(d: Supervisor.Daemon): Pair<String, Tone> = when (d.state) {
        Supervisor.State.RUNNING -> getString(R.string.state_running) to Tone.Success
        Supervisor.State.STARTING -> getString(R.string.state_starting) to Tone.Primary
        Supervisor.State.STOPPED -> getString(R.string.state_stopped) to Tone.Neutral
        Supervisor.State.BACKOFF -> getString(R.string.state_retrying) to Tone.Error
    }

    private fun iconFor(name: String) = Icon.Apps

    private val catalog by lazy { runCatching { Apps(this, Paths(this)).catalog }.getOrDefault(emptyList()) }

    /** What people call a service: app names from the catalog, not supervisor ids like "qbittorrent". */
    private fun serviceName(name: String): String {
        catalog.firstOrNull { it.id == name }?.let { return it.name }
        // An app with several processes: "<id>-server" is the app itself, the rest are its helpers.
        catalog.firstOrNull { a -> a.services.isNotEmpty() && name.startsWith("${a.id}-") }?.let { a ->
            val part = name.removePrefix("${a.id}-")
            return if (part == "server") a.name else "${a.name} · $part"
        }
        if (name.startsWith("deploy-")) return getString(R.string.home_service_site, name.removePrefix("deploy-"))
        return name.replaceFirstChar { it.uppercase() }
    }
}
