package com.aurel.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.util.concurrent.Executors

/** The landing screen: the server on one large dial, what it is busy with, how the phone is doing, and what is new and coming. */
class MainActivity : MobileActivity() {
    private lateinit var cfg: Config
    private val p get() = design.p

    private lateinit var ring: ArcRing
    private lateinit var dial: FrameLayout
    private lateinit var sign: IconView
    private lateinit var number: RollingText
    private lateinit var label: TextView
    private lateinit var rates: TextView

    private lateinit var trouble: MobileUi.Banner
    private lateinit var heat: MobileUi.Banner
    private lateinit var battery: MobileUi.Dial
    private lateinit var temperature: MobileUi.Dial
    private lateinit var cpu: MobileUi.Dial
    private lateinit var memory: MobileUi.Dial

    private lateinit var now: LinearLayout
    private lateinit var steps: LinearLayout
    private lateinit var fresh: LinearLayout
    private lateinit var found: LinearLayout
    private lateinit var coming: LinearLayout
    private lateinit var glance: LinearLayout
    private lateinit var quick: LinearLayout
    /** The day picked in the week strip; null: everything that comes. */
    private var pickedDay: Long? = null
    private var upcoming: List<JSONObject> = emptyList()

    private var downloads: DownloadHub.Snapshot? = null
    private var hold: String? = null
    private var device: Device? = null
    private var lineRates: Pair<Long, Long>? = null
    private var ticks = 0
    private var prompted = false

    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var sampling = false
    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            sample(withDownloads = ticks++ % 2 == 0)
            ui.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        runCatching { UpdateJobService.schedule(this); Updater.opened(applicationContext) }
        val name = runCatching { android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.DEVICE_NAME) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        val page = design.page(MainActivity::class.java, getString(sentence()), name)
        design.topAction(Icon.More, getString(R.string.dl_more_one)) {
            design.choose(getString(R.string.dl_more_one), listOf(getString(R.string.home_service_logs) to null), -1) { showLogs() }
        }

        page.addView(buildDial())

        trouble = design.banner(Tone.Warning, Icon.Warning, getString(R.string.home_needs_attention))
        trouble.view.visibility = View.GONE
        page.addView(trouble.view)
        heat = design.banner(Tone.Warning, Icon.Thermometer, getString(R.string.home_warm_title), getString(R.string.home_warm_body))
        heat.view.visibility = View.GONE
        page.addView(heat.view)

        now = design.column(); page.addView(now)
        steps = design.column(); page.addView(steps)
        found = design.column(); page.addView(found)
        quick = design.column(); page.addView(quick)
        coming = design.column(); page.addView(coming)
        glance = design.column(); page.addView(glance)

        val vitals = design.row().apply { setPadding(0, design.dp(Space.LG), 0, design.dp(Space.SM)) }
        battery = design.dial(Icon.Battery, getString(R.string.home_battery))
        temperature = design.dial(Icon.Thermometer, getString(R.string.home_temperature))
        cpu = design.dial(Icon.Cpu, getString(R.string.home_cpu))
        memory = design.dial(Icon.Memory, getString(R.string.home_memory))
        for (d in listOf(battery, temperature, cpu, memory)) vitals.addView(d.view, design.lp(0, -2, 1f))
        page.addView(vitals, design.lp(top = Space.MD))

        fresh = design.column(); page.addView(fresh)

        if (savedInstanceState == null) design.enter(page)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        refresh()
    }

    // --- the dial ---------------------------------------------------------------------------------

    private fun buildDial(): View {
        val block = design.column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        ring = ArcRing(this, p, 12f)
        sign = IconView(this, Icon.Power, p.onSurface)
        number = RollingText(this, TypeStyle.DisplaySmall, TypeStyle.TitleMedium, p.onSurface, p.onSurfaceVariant, center = true)
        label = design.text("", TypeStyle.BodyMedium, p.onSurfaceVariant).apply { gravity = Gravity.CENTER; maxLines = 2 }
        val middle = design.column().apply { gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        middle.addView(sign, design.lp(design.dp(26), design.dp(26), bottom = Space.SM))
        middle.addView(number, design.lp())
        middle.addView(label, design.lp(-2, -2, top = Space.XXS))
        dial = FrameLayout(this).apply {
            addView(ring, FrameLayout.LayoutParams(-1, -1))
            addView(middle, FrameLayout.LayoutParams(-1, -1).apply { val m = design.dp(44); setMargins(m, m, m, m) })
            background = design.ripple(null, android.graphics.drawable.InsetDrawable(design.oval(android.graphics.Color.WHITE), design.dp(30)))
            setPadding(0, 0, 0, 0) // The inset is for the light only.
            isClickable = true; isFocusable = true
            design.role(this, "android.widget.Button"); design.pressScale(this)
            setOnClickListener { if (ServerService.active) openTab(Tab.DOWNLOADS) else onToggle() }
        }
        val size = design.dp(264)
        block.addView(dial, design.lp(size, size, top = Space.SM))
        rates = design.text("", TypeStyle.BodySmall, p.onSurfaceVariant).apply { gravity = Gravity.CENTER; textDirection = View.TEXT_DIRECTION_LTR; fontFeatureSettings = "tnum" }
        block.addView(rates, design.lp(top = Space.SM, bottom = Space.LG))
        return block
    }

    /** What the page says at its top. */
    private fun sentence() = when {
        ServerService.running && MediaHost.instance?.serverProblem != null -> R.string.home_say_trouble
        ServerService.running -> R.string.home_say_on
        ServerService.active -> R.string.home_say_starting
        else -> R.string.home_say_off
    }

    private fun refresh() {
        val on = ServerService.running; val active = ServerService.active
        design.headline(getString(sentence()))
        design.showUnread(NoticeCore.unread(Notices.all(this)) > 0)
        val problem = MediaHost.instance?.serverProblem?.takeIf { on }
        if (problem != null) trouble.set(Tone.Warning, Icon.Warning, getString(R.string.home_needs_attention), problem)
        trouble.view.setVisibleIfChanged(problem != null)

        drawDial(on, active)
    }

    private fun drawDial(on: Boolean, active: Boolean) {
        val s = downloads?.takeIf { active }
        val all = s?.let { DownloadsCore.overall(it.items) }
        ring.busy = active && !on
        ring.alive = all != null && all.count > 0 && s.down > 0
        val dev = device
        var fraction = 0f
        val says: String
        when {
            !active -> { says = getString(R.string.home_dial_off); sign.setIcon(Icon.Power) }
            !on -> { says = getString(R.string.home_summary_preparing); sign.setIcon(Icon.Power) }
            all != null && all.count > 0 -> {
                fraction = all.fraction.toFloat(); sign.setIcon(Icon.Download)
                number.set(DownloadsCore.speedText(s.down))
                says = listOfNotNull(resources.getQuantityString(R.plurals.home_downloading, all.count, all.count), leftText(all.eta)).joinToString(" · ")
            }
            dev != null -> {
                sign.setIcon(Icon.Storage)
                fraction = 1f - dev.storageFreeMb.toFloat() / dev.storageTotalMb.coerceAtLeast(1)
                number.set(gb(dev.storageFreeMb)); says = getString(R.string.home_free_of, gb(dev.storageTotalMb, 0))
            }
            else -> says = ""
        }
        val counting = on && (all != null && all.count > 0 || dev != null)
        number.setVisibleIfChanged(counting)
        val big = design.dp(if (counting) 26 else 44)
        if (sign.layoutParams.width != big) { sign.layoutParams.width = big; sign.layoutParams.height = big; sign.requestLayout() }
        label.setTextIfChanged(says)
        ring.lit = if (all?.count.let { it == null || it == 0 } && fraction >= 0.95f) p.error else p.onSurface
        ring.set(fraction)
        val spoken = listOfNotNull(number.contentDescription.takeIf { counting }, says).joinToString(", ")
        if (dial.contentDescription != spoken) dial.contentDescription = spoken
        val r = lineRates
        rates.setTextIfChanged(if (!active || r == null) " " else "↓ ${speedLabel(r.first)}    ↑ ${speedLabel(r.second)}")
        if (r != null) rates.contentDescription = getString(R.string.home_network_spoken, speedLabel(r.first), speedLabel(r.second))
    }

    /** Starting needs no button here: the dial starts a stopped server. Stopping lives at the top of Settings. */
    private fun onToggle() {
        if (ServerService.active) return
        design.haptic(dial, Haptic.Confirm)
        ServerService.start(this); ui.postDelayed(::refresh, 300)
    }

    // --- what goes on -----------------------------------------------------------------------------

    private class Line(val view: LinearLayout, val name: TextView, val sub: TextView, val meter: FlowBar) { var key = "" }
    private val lines = mutableListOf<Line>()
    private var nowTitle: View? = null
    private var nowName: TextView? = null
    private var holdBanner: MobileUi.Banner? = null

    /** What is being downloaded, the first three of it. */
    private fun drawNow() {
        val list = downloads?.takeIf { ServerService.active }?.items?.filter { DownloadsCore.sectionOf(it.state) == DownloadsCore.Section.NOW }.orEmpty()
        val why = hold?.takeIf { ServerService.active }
        if (nowTitle == null) {
            if (list.isEmpty() && why == null) return
            holdBanner = design.banner(Tone.Warning, Icon.Pause, "").also { now.addView(it.view) }
            nowTitle = design.shelfHeader(getString(R.string.home_now), getString(R.string.lib_show)) { openTab(Tab.DOWNLOADS) }.also { now.addView(it) }
            nowName = (nowTitle as LinearLayout).getChildAt(0) as TextView
            val g = design.group(now)
            repeat(3) {
                val v = design.column().apply { setPadding(design.dp(Space.SM), design.dp(10), design.dp(Space.SM), design.dp(Space.MD)); isClickable = true; isFocusable = true; design.role(this, "android.widget.Button") }
                fun one(s: TypeStyle, c: Int) = design.text("", s, c).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                val name = one(TypeStyle.BodyLarge, p.onSurface); val sub = one(TypeStyle.BodySmall, p.onSurfaceVariant); val meter = FlowBar(this, p)
                v.addView(name); v.addView(sub); v.addView(meter, design.lp(top = Space.SM))
                lines += Line(v, name, sub, meter).also { l -> v.setOnClickListener { if (l.key.isNotEmpty()) startActivity(DownloadActivity.intent(this, l.key)) } }
                g.item(v)
            }
        }
        holdBanner!!.view.setVisibleIfChanged(why != null)
        if (why != null) holdBanner!!.set(Tone.Warning, Icon.Pause, getString(holdText(why)), null)
        nowTitle!!.setVisibleIfChanged(list.isNotEmpty())
        nowName?.setTextIfChanged(if (list.size > lines.size) getString(R.string.home_now_count, list.size) else getString(R.string.home_now))
        lines.forEachIndexed { n, l ->
            val i = list.getOrNull(n)
            l.view.setVisibleIfChanged(i != null)
            if (i == null) return@forEachIndexed
            l.key = i.id
            l.name.setTextIfChanged(DownloadsCore.cleanName(i).first)
            l.sub.setTextIfChanged(listOfNotNull(if (i.state == DownloadsCore.State.METADATA) stateText(i.state) else "${i.percent}%", speedLabel(i.downSpeed).takeIf { i.downSpeed > 0 }, leftText(i.eta)).joinToString(" · "))
            design.paintBar(l.meter, i)
        }
    }

    /** Titles found on the phone that wait for a yes. */
    private fun drawFound() = background({ MediaHost.engine(this).finder.listJson { it.state == FoundCore.State.ASK && !it.weak } }) { r ->
        val asks = r.getOrNull().orEmpty()
        found.removeAllViews()
        if (asks.isNotEmpty()) found.addView(design.banner(Tone.Primary, Icon.Phone, resources.getQuantityString(R.plurals.notice_confirm, asks.size, asks.size),
            asks.take(3).joinToString(" · ") { it.optString("name") }, getString(R.string.found_look)) { startActivity(Intent(this, FoundActivity::class.java)) }.view, design.lp(top = Space.LG))
    }

    /** What came into the library last. */
    private fun drawFresh() = background({ MediaHost.engine(this).library.items(30_000).sortedByDescending { it.added }.take(12) }) { r ->
        val items = r.getOrNull() ?: return@background
        val signature = items.joinToString { it.id }
        if (fresh.tag == signature) return@background
        fresh.tag = signature
        fresh.removeAllViews()
        if (items.isEmpty()) return@background
        fresh.addView(design.shelfHeader(getString(R.string.home_fresh), getString(R.string.nav_library)) { openTab(Tab.LIBRARY) }, design.lp(top = Space.LG, bottom = Space.XS))
        fresh.addView(design.posterRow(items.map { i ->
            GridItem(i.name, i.year?.toString(), LibraryIndex.poster(i)) { openTitle(i.type, i.imdb ?: i.id, i.name, i.year ?: 0, LibraryIndex.poster(i).orEmpty()) }
        }))
    }

    /** The next films and episodes of what is monitored: a week of days to pick from, and their posters. */
    private fun drawComing() = mediaCall("GET", "monitored/calendar", mapOf("back" to "0", "ahead" to "30")) { r ->
        val now = System.currentTimeMillis(); val today = now / DAY
        val next = r.getOrNull()?.objects("entries").orEmpty().filter { it.optLong("released") / DAY >= today }.sortedBy { it.optLong("released") }
        val signature = "$today$pickedDay$next"
        if (coming.tag == signature) return@mediaCall
        coming.tag = signature
        upcoming = next
        coming.removeAllViews()
        if (next.isEmpty()) return@mediaCall
        coming.addView(design.shelfHeader(getString(R.string.home_coming), getString(R.string.series_chip_calendar)) {
            startActivity(Intent(this, MonitoredActivity::class.java).putExtra("tab", 0))
        }, design.lp(top = Space.LG, bottom = Space.XS))
        coming.addView(week(LibraryCore.days(next.map { it.optLong("released") }, now), today))
        val shown = next.filter { pickedDay == null || it.optLong("released") / DAY == pickedDay }.take(20)
        if (shown.isEmpty()) {
            coming.addView(design.text(getString(R.string.home_week_none), TypeStyle.BodyMedium, p.onSurfaceVariant).apply { gravity = Gravity.CENTER; minHeight = design.dp(64) }, design.lp(top = Space.MD))
            return@mediaCall
        }
        coming.addView(design.posterRow(shown.map { e ->
            val part = kindText(e) ?: partOf(e)
            GridItem(e.optString("name"), listOf(part, whenText(e.optLong("released"), now, short = true)).filter { it.isNotEmpty() }.joinToString(" · "), e.optString("poster").ifEmpty { null }) { openTitle(e) }
        }), design.lp(top = Space.MD))
    }

    /** Seven days from today in one line: a day with something on it is bright, the others faint. A tap shows only that day (again: all of them). */
    private fun week(days: List<Pair<Long, Int>>, today: Long): View {
        val strip = design.row()
        val locale = uiLocale
        val dayName = java.text.SimpleDateFormat("EEE", locale).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val dayNumber = java.text.NumberFormat.getIntegerInstance(java.util.Locale.ROOT)
        for ((at, count) in days) {
            val index = at / DAY
            val on = pickedDay == index
            val fg = if (on) p.onPrimary else if (count > 0) p.onSurface else p.alpha(p.onSurface, 0.4f)
            val cell = design.column().apply {
                gravity = Gravity.CENTER; minimumHeight = design.dp(60)
                val plate = design.shape(if (on) p.primary else android.graphics.Color.TRANSPARENT, Shape.FULL)
                background = design.ripple(plate, design.shape(android.graphics.Color.WHITE, Shape.FULL), fg)
                isClickable = true; isFocusable = true; design.role(this, "android.widget.Button"); design.pressScale(this)
                val name = if (index == today) getString(R.string.home_today) else dayName.format(java.util.Date(at))
                contentDescription = listOf(whenText(at), resources.getQuantityString(R.plurals.home_coming_n, count, count)).joinToString(", ")
                addView(design.text(name, TypeStyle.LabelSmall, if (on) p.onPrimary else if (count > 0) p.onSurfaceVariant else fg).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER })
                addView(design.text(dayNumber.format(java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = at }.get(java.util.Calendar.DAY_OF_MONTH)), TypeStyle.TitleMedium, fg).apply { gravity = Gravity.CENTER })
                setOnClickListener { design.haptic(it, Haptic.Tick); pickedDay = if (on) null else index; drawComing() }
            }
            strip.addView(cell, design.lp(0, -2, 1f, start = if (at == days.first().first) 0 else Space.XS))
        }
        return strip
    }

    /** The library in numbers; each opens the Library. */
    private fun drawGlance() = mediaCall("GET", "library/overview") { r ->
        val all = r.getOrNull()?.objects("items")?.map(LibraryCore::read) ?: return@mediaCall
        val s = LibraryCore.summary(all, System.currentTimeMillis())
        val signature = s.toString()
        if (glance.tag == signature) return@mediaCall
        glance.tag = signature
        glance.removeAllViews()
        if (all.isEmpty()) return@mediaCall
        glance.addView(design.shelfHeader(getString(R.string.home_glance), getString(R.string.nav_library)) { openTab(Tab.LIBRARY) }, design.lp(top = Space.LG, bottom = Space.XS))
        val row = design.row().apply { setPadding(0, design.dp(Space.XS), 0, design.dp(Space.XS)) }
        val numbers = java.text.NumberFormat.getIntegerInstance(java.util.Locale.ROOT)
        val tiles = listOf(s.movies to R.string.discover_movies, s.shows to R.string.discover_shows, s.episodes to R.string.home_episodes, s.missing to R.string.lib_view_missing, s.week to R.string.home_this_week)
        for ((n, label) in tiles) {
            val warn = label == R.string.lib_view_missing && n > 0
            val tile = design.column().apply {
                gravity = Gravity.CENTER; minimumHeight = design.dp(56)
                isClickable = true; isFocusable = true; design.role(this, "android.widget.Button"); design.pressScale(this)
                background = design.ripple(null, design.shape(android.graphics.Color.WHITE, Shape.MD))
                contentDescription = "${getString(label)}: $n"
                addView(design.text(numbers.format(n), TypeStyle.TitleLarge, if (warn) p.tertiary else p.onSurface).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" })
                addView(design.text(getString(label), TypeStyle.LabelSmall, p.onSurfaceVariant).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                setOnClickListener { openTab(Tab.LIBRARY) }
            }
            row.addView(tile, design.lp(0, -2, 1f))
        }
        glance.addView(row)
    }

    /** What is done most often, one tap away. */
    /** The three things reached for most, side by side and equally wide: a sign with its words below. Discover has its own place in the bar. */
    private fun drawQuick() {
        if (quick.childCount > 0) return
        val row = design.row().apply { gravity = Gravity.TOP }
        fun add(label: Int, icon: Icon, action: () -> Unit) {
            val cell = design.column().apply {
                gravity = Gravity.CENTER_HORIZONTAL; minimumHeight = design.dp(64)
                setPadding(design.dp(Space.XS), design.dp(Space.SM), design.dp(Space.XS), design.dp(Space.SM))
                background = design.ripple(null, design.shape(android.graphics.Color.WHITE, Shape.MD))
                isClickable = true; isFocusable = true; design.role(this, "android.widget.Button"); design.pressScale(this)
                setOnClickListener { design.haptic(it, Haptic.Tick); action() }
            }
            cell.addView(design.icon(icon, p.onSurface), design.lp(design.dp(24), design.dp(24)))
            cell.addView(design.text(getString(label), TypeStyle.LabelMedium, p.onSurface).apply { gravity = Gravity.CENTER; maxLines = 2 }, design.lp(top = Space.XS))
            row.addView(cell, design.lp(0, -2, 1f))
        }
        add(R.string.lib_search_missing, Icon.Search) { searchMissing() }
        add(R.string.series_chip_wanted, Icon.Bookmark) { startActivity(Intent(this, MonitoredActivity::class.java).putExtra("tab", 1)) }
        add(R.string.series_chip_history, Icon.Clock) { startActivity(Intent(this, MonitoredActivity::class.java).putExtra("tab", 2)) }
        quick.addView(row, design.lp(top = Space.SM))
    }

    private fun searchMissing() = mediaCall("POST", "monitored/search", body = JSONObject()) { r ->
        r.onSuccess { o ->
            val n = o.optInt("queued")
            design.snackbar(if (n == 0) getString(R.string.series_nothing_missing) else if (MediaHost.instance == null) getString(R.string.series_server_off) else resources.getQuantityString(R.plurals.searching_for, n, n), long = true)
            drawGlance()
        }.onFailure { design.snackbar(it.text(), long = true) }
    }

    /** What the server and the organizer wrote down lately. */
    private fun showLogs() {
        background({ (Jobs.log.tail(60) + MediaHost.engine(this).organizer.log.tail(150)).joinToString("\n") }) { r ->
            val output = r.getOrNull().orEmpty().ifEmpty { getString(R.string.home_no_activity) }
            val s = design.sheet(getString(R.string.home_service_logs))
            s.body.addView(design.logBox(output), design.lp(top = Space.SM))
            val row = design.row()
            row.addView(design.button(getString(R.string.common_copy), ButtonKind.Tonal, Icon.Copy) { design.copy(getString(R.string.logs), output, host = s.frame) })
            s.body.addView(row, design.lp(top = Space.MD))
            s.done(); s.show()
        }
    }

    /** What is left to do on a new phone, each step one tap away; gone once all is done or the user hides it. */
    private fun drawSteps() {
        if (cfg.stepsDone) { steps.removeAllViews(); return }
        background({
            listOf(ServerHost.accounts(this).people().any { it.hasPassword } || cfg.playerSeen, MediaHost.engine(this).hasSource(), Storage.hasAccess(this),
                getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
        }) { r ->
            val done = r.getOrNull() ?: return@background
            steps.removeAllViews()
            if (done.all { it }) { cfg.stepsDone = true; return@background }
            val g = design.group(steps, getString(R.string.steps_title), getString(R.string.steps_body))
            val rows = listOf(
                Triple(R.string.steps_player, R.string.steps_player_body) { startActivity(MediaSettingsActivity.intent(this, MediaSettingsActivity.DEVICES)) },
                Triple(R.string.steps_addon, R.string.steps_addon_body) { startActivity(Intent(this, AddonsActivity::class.java)) },
                Triple(R.string.steps_files, R.string.steps_files_body) { Storage.requestAccess(this) },
                Triple(R.string.steps_battery, R.string.settings_battery_action) {
                    @android.annotation.SuppressLint("BatteryLife") // The server has to run with the screen off.
                    val ask = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))
                    runCatching { startActivity(ask) }.onFailure { design.snackbar(it.text()) }
                },
            )
            val icons = listOf(Icon.Play, Icon.Plug, Icon.Folder, Icon.Bolt)
            rows.forEachIndexed { i, (title, body, go) ->
                g.item(if (done[i]) design.listRow(Icon.Check, getString(title), null, Trailing.None).also { it.title.setTextColor(p.onSurfaceVariant) }.view else design.listRow(icons[i], getString(title), getString(body)) { go() }.view)
            }
            g.item(design.listRow(Icon.Close, getString(R.string.steps_hide), null, Trailing.None) { cfg.stepsDone = true; drawSteps() }.view)
        }
    }

    // --- life -------------------------------------------------------------------------------------

    override fun onResumeUnlocked() {
        drawSteps(); drawFound(); drawQuick(); drawComing(); drawGlance(); drawFresh()
        if (!prompted) { prompted = true; UpdateUi(this, design).prompt() }
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) askBattery()
        ui.removeCallbacks(tick); ui.post(tick)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == 1) askBattery()
    }

    /** Asked once: without it Android may stop the server while the app is not in front. */
    @android.annotation.SuppressLint("BatteryLife")
    private fun askBattery() {
        if (cfg.batteryAsked || getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        cfg.batteryAsked = true
        runCatching { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
    }

    override fun onPause() { ui.removeCallbacks(tick); super.onPause() }

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }

    private fun sample(withDownloads: Boolean) {
        if (sampling) return
        sampling = true
        try {
            worker.execute {
                val dev = Device(this)
                val m = runCatching { Metrics.sample(this) }.getOrNull()
                val s = if (withDownloads && ServerService.active) runCatching { MediaHost.engine(this).downloads.snapshot() }.getOrNull() else null
                val why = if (ServerService.active) runCatching { MediaHost.engine(this).holdReason }.getOrNull() else null
                runOnUiThread {
                    sampling = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    device = dev; hold = why
                    if (s != null) { downloads = s; SpeedLog.shared.add(System.currentTimeMillis(), s.down) }
                    m?.let { lineRates = it.optLong("rxBps", 0) to it.optLong("txBps", 0) }
                    refresh(); drawNow(); showVitals(dev, m)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { sampling = false }
    }

    private fun showVitals(dev: Device, m: JSONObject?) {
        val pct = dev.batteryPercent
        battery.set(if (pct < 0) "—" else "$pct%", if (pct < 0) 0f else pct / 100f,
            when { dev.charging -> Tone.Success; pct in 0..15 -> Tone.Error; pct in 16..30 -> Tone.Warning; else -> Tone.Primary },
            spoken = if (pct < 0) getString(R.string.common_unknown) else getString(R.string.home_battery_spoken, pct) + if (dev.charging) ", " + getString(R.string.home_charging) else "")
        val t = dev.batteryTempC
        temperature.set(String.format(uiLocale, "%.0f°", t), (t - 20f) / 30f, when { dev.hot -> Tone.Error; t >= 40f -> Tone.Warning; else -> Tone.Primary },
            spoken = getString(R.string.home_temperature_spoken, String.format(uiLocale, "%.0f", t)))
        heat.view.setVisibleIfChanged(dev.hot)
        val load = m?.optDouble("cpu", 0.0) ?: 0.0
        cpu.set(String.format(uiLocale, "%.0f%%", load), (load / 100).toFloat(), if (load >= 85) Tone.Warning else Tone.Primary,
            spoken = getString(R.string.home_load_spoken, String.format(uiLocale, "%.0f", load)))
        val used = 1f - dev.ramFreeMb.toFloat() / dev.ramTotalMb.coerceAtLeast(1)
        memory.set(String.format(uiLocale, "%.0f%%", used * 100), used, if (used >= 0.9f) Tone.Warning else Tone.Primary,
            spoken = gb(dev.ramFreeMb) + " " + getString(R.string.home_free_of, gb(dev.ramTotalMb, 0)))
    }

    /** The language this screen is in, for numbers; services and logs keep the phone's own locale. */
    private val uiLocale get() = resources.configuration.locales[0]

    private fun gb(mb: Long, decimals: Int = 1) = String.format(uiLocale, if (decimals == 0) "%.0f GB" else "%.1f GB", mb / 1024.0)

    private companion object { const val DAY = 86_400_000L }
}
