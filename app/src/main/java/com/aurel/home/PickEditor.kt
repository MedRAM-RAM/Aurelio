package com.aurel.home

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * Where the user arranges which releases are taken ([PickCore.Choice]): ready-made choices, a ladder of resolutions and
 * one of codecs (first choice on top, brightest), who released it, the size, how long to wait for better, and an example that shows what comes of it.
 * The settings and a title's own page use the same one. Every change is handed to [changed] at once.
 * In the settings of shows, [animeSources] adds the teams and sites anime takes from.
 */
class PickEditor(private val design: MobileUi, private val movie: Boolean, private var choice: PickCore.Choice,
                 /** The settings around the choice (words, HDR, language), for the example. */
                 private val rules: () -> SeriesCore.Rules,
                 /** The choice for anime shows: its own teams and sites, with [seen] ones from searches beside the known. */
                 private val anime: Boolean = false, private val seen: List<String> = emptyList(), private val animeSources: AnimeSources? = null,
                 /** What the user arranged by hand before, brought back by "Custom". */
                 private var custom: PickCore.Choice? = null,
                 private val changed: (PickCore.Choice) -> Unit) {
    /** The part of the anime choice that is its own, kept apart from the shows' one around it. */
    class AnimeSources(var choice: PickCore.Choice, val changed: (PickCore.Choice) -> Unit)

    private val activity = design.activity
    private val p = design.p
    val view: LinearLayout = design.column()
    /** Where each rung was before a change, so it glides to its new place. */
    private val places = HashMap<Any, Float>()

    init { draw() }

    private fun str(id: Int, vararg args: Any) = activity.getString(id, *args)

    fun set(c: PickCore.Choice) { choice = c; draw() }

    private fun own(c: PickCore.Choice) = PickCore.presetOf(c, movie, anime) == null

    private fun change(c: PickCore.Choice) {
        if (c == choice) return
        custom = listOf(c, choice).firstOrNull(::own) ?: custom
        set(c); changed(c)
    }

    // --- the page -----------------------------------------------------------------------------------

    fun draw() {
        view.removeAllViews()
        summary()
        val presets = PickCore.Preset.values()
        view.addView(design.segmented(listOf(R.string.pick_small, R.string.pick_balanced, R.string.pick_best, R.string.pick_custom).map { str(it) },
            PickCore.presetOf(choice, movie, anime)?.ordinal ?: presets.size) {
            if (it < presets.size) change(PickCore.preset(presets[it], movie, anime))
            else custom?.let(::change) ?: run { design.snackbar(str(R.string.pick_custom_empty), long = true); draw() }
        }.view, design.lp(top = Space.LG))

        view.addView(design.header(str(R.string.pick_resolution), str(R.string.pick_resolution_body)))
        view.addView(Ladder(PickCore.RESOLUTIONS, choice.resolutions, ::resolution, { str(RESOLUTION_BODY.getValue(it)) }) { change(choice.copy(resolutions = it)) }, design.lp())

        val codec = design.group(view, str(R.string.set_codec))
        codec.item(design.switchRow(Icon.Memory, str(R.string.pick_codec_order), str(R.string.pick_codec_order_body), choice.codecs.isNotEmpty()) { on ->
            change(choice.copy(codecs = if (on) PickCore.CODECS else emptyList()))
        }.row.view)
        if (choice.codecs.isNotEmpty())
            view.addView(Ladder(PickCore.CODECS, choice.codecs, ::codec, { str(CODEC_BODY.getValue(it)) }) { change(choice.copy(codecs = it)) }, design.lp(top = Space.SM))

        // Every team on the page itself, those taken first.
        if (anime) {
            view.addView(design.header(str(R.string.anime_teams), str(R.string.anime_teams_body)))
            view.addView(Ladder((choice.groups + offeredGroups()).distinctBy(MediaNameCore::plain), choice.groups, { it }, ::teamBody, R.string.pick_others, canEmpty = true) { change(choice.copy(groups = it)) }, design.lp())
        }

        val who = design.group(view, str(R.string.pick_who), str(R.string.pick_who_body))
        who.item(design.listRow(Icon.Star, str(R.string.pick_groups), str(R.string.pick_groups_body), value = names(choice.groups)) {
            nameSheet(R.string.pick_groups, R.string.pick_groups_sheet, R.string.pick_group_add, offeredGroups(), { choice.groups }, { if (anime) teamBody(it) else GROUP_BODY[it]?.let { b -> str(b) } }) { change(choice.copy(groups = it)) }
        }.view)
        who.item(design.listRow(Icon.Globe, str(R.string.pick_sites), str(R.string.pick_sites_body), value = names(choice.sites)) {
            nameSheet(R.string.pick_sites, R.string.pick_sites_sheet, R.string.pick_site_add, if (anime) AnimeCore.SITES else PickCore.offeredSites(movie), { choice.sites }, { null }) { change(choice.copy(sites = it)) }
        }.view)
        animeSources?.let(::animeGroup)
        sizes()

        val more = design.group(view, str(R.string.pick_when))
        val waits = if (movie) PickCore.MOVIE_WAITS else PickCore.SHOW_WAITS
        more.item(design.listRow(Icon.Clock, str(R.string.pick_wait), str(R.string.pick_wait_body), value = wait(choice.waitMinutes)) {
            design.choose(str(R.string.pick_wait), waits.map { wait(it) to null }, waits.indexOf(choice.waitMinutes), str(R.string.pick_wait_sheet)) { change(choice.copy(waitMinutes = waits[it])) }
        }.view)
        more.item(design.switchRow(Icon.Check, str(R.string.pick_fixed), str(R.string.pick_fixed_body), choice.fixedFirst) { change(choice.copy(fixedFirst = it)) }.row.view)
        more.item(design.switchRow(Icon.Refresh, str(R.string.series_set_upgrade), str(R.string.series_set_upgrade_body), choice.upgrade) { change(choice.copy(upgrade = it)) }.row.view)
        if (choice.upgrade) {
            val goals = choice.resolutions.filter { it > 0 }
            if (goals.isNotEmpty()) more.item(design.listRow(Icon.Video, str(R.string.series_set_cutoff), str(R.string.series_set_cutoff_body), value = resolution(choice.goal)) {
                design.choose(str(R.string.series_set_cutoff), goals.map { resolution(it) to null }, goals.indexOf(choice.goal)) { change(choice.copy(cutoff = goals[it])) }
            }.view)
        }
        example()
    }

    private fun offeredGroups() = if (anime) animeTeams() else PickCore.offeredGroups(movie)

    private fun animeTeams() = (AnimeCore.GROUPS.keys + seen).distinctBy(MediaNameCore::plain)

    private fun animeGroup(own: AnimeSources) {
        fun keep(c: PickCore.Choice) { if (c == own.choice) return; own.choice = c; own.changed(c); draw() }
        val group = design.group(view, str(R.string.discover_anime), str(R.string.anime_sources_body))
        group.item(design.listRow(Icon.Star, str(R.string.anime_teams), value = names(own.choice.groups, 1)) {
            nameSheet(R.string.anime_teams, R.string.anime_teams_body, R.string.pick_group_add, animeTeams(), { own.choice.groups }, ::teamBody) { keep(own.choice.copy(groups = it)) }
        }.view)
        group.item(design.listRow(Icon.Globe, str(R.string.anime_sites), value = names(own.choice.sites)) {
            nameSheet(R.string.anime_sites, R.string.pick_sites_sheet, R.string.pick_site_add, AnimeCore.SITES, { own.choice.sites }, { null }) { keep(own.choice.copy(sites = it)) }
        }.view)
    }

    private fun teamBody(team: String) = str(when (AnimeCore.GROUPS[team]) {
        AnimeCore.Kind.SIMULCAST -> R.string.anime_team_weekly; AnimeCore.Kind.MULTI_SUB -> R.string.anime_team_subs; AnimeCore.Kind.SMALL -> R.string.anime_team_small
        AnimeCore.Kind.DUAL -> R.string.anime_team_dual; AnimeCore.Kind.DISC -> R.string.anime_team_disc; null -> R.string.anime_team_seen
    })

    /** The whole choice in one line, and the rest of it under that. */
    private fun summary() {
        val order = choice.resolutions.filter { it > 0 }.map(::resolution)
        val line = if (order.isEmpty()) resolution(0) else order.drop(1).fold(order.first()) { a, b -> str(R.string.pick_then, a, b) }
        val rest = listOfNotNull(
            choice.codecs.firstOrNull()?.let { str(R.string.pick_sum_codec, codec(it)) },
            if (choice.waitMinutes > 0) str(R.string.pick_sum_wait, activity.duration(choice.waitMinutes)) else null,
            choice.groups.firstOrNull()?.let { str(R.string.pick_sum_codec, it) },
            choice.size(choice.resolutions.first()).let { s -> if (s.like > 0) str(R.string.pick_sum_like, megabytes(s.like)) else if (s.max > 0) str(R.string.pick_sum_size, megabytes(s.max)) else null },
        )
        view.addView(design.text(line, TypeStyle.HeadlineSmall).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }, design.lp(top = Space.LG))
        view.addView(design.text(if (rest.isEmpty()) str(R.string.pick_sum_plain) else rest.joinToString(" · ").replaceFirstChar(Char::titlecase), TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(top = Space.XS))
    }

    // --- the size ----------------------------------------------------------------------------------

    /** The resolution whose sizes are shown; each has its own. */
    private var sized = 0

    private fun sizes() {
        val named = choice.resolutions.filter { it > 0 }
        if (sized !in named) sized = named.firstOrNull() ?: 0
        view.addView(design.header(str(if (movie) R.string.pick_size_movie else R.string.pick_size_show), str(R.string.pick_size_body)))
        if (named.size > 1) view.addView(design.segmented(named.map(::resolution), named.indexOf(sized)) { sized = named[it]; draw() }.view, design.lp())
        val card = design.card(padding = Space.MD); view.addView(card, design.lp(top = Space.XS))
        val labels = listOf(R.string.pick_size_min, R.string.pick_size_like, R.string.pick_size_max).map { str(it) }
        fun said(which: Int, s: PickCore.Size) = when (which) {
            0 -> if (s.min > 0) megabytes(s.min) else str(R.string.lib_no_limit)
            2 -> if (s.max > 0) megabytes(s.max) else str(R.string.lib_no_limit)
            else -> if (s.like > 0) megabytes(s.like) else str(R.string.pick_size_any)
        }
        val now = choice.size(sized)
        val values = List(3) { design.text(said(it, now), TypeStyle.TitleMedium, if (it == 1) p.onSurface else p.onSurfaceVariant) }
        val clear = design.button(str(R.string.pick_size_clear), ButtonKind.Text, compact = true) { change(choice.withSize(sized, choice.size(sized).copy(like = 0))) }
        val words = design.row().apply { gravity = Gravity.TOP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        labels.forEachIndexed { i, label ->
            words.addView(design.column().apply {
                gravity = when (i) { 0 -> Gravity.START; 1 -> Gravity.CENTER_HORIZONTAL; else -> Gravity.END }
                addView(design.text(label, TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(-2, -2)); addView(values[i], design.lp(-2, -2))
            }, design.lp(0, -2, 1f))
        }
        card.addView(words, design.lp(start = Space.XS, end = Space.XS))
        card.addView(SizeBar(design, if (movie) PickCore.MOVIE_SIZES else PickCore.SHOW_SIZES, now, labels, ::said,
            { s -> values.forEachIndexed { i, v -> v.setTextIfChanged(said(i, s)) } }) { change(choice.withSize(sized, it)) }, design.lp(top = Space.XS))
        if (now.like > 0) card.addView(clear, design.lp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
    }

    // --- groups and sites ----------------------------------------------------------------------------

    /** The first [most], and how many more. */
    private fun names(list: List<String>, most: Int = 2) = if (list.isEmpty()) str(R.string.pick_none) else list.take(most).joinToString("\u060C ".takeIf { design.rtl } ?: ", ") + if (list.size > most) " +${list.size - most}" else ""

    private fun nameSheet(title: Int, body: Int, add: Int, offered: List<String>, now: () -> List<String>, about: (String) -> String?, set: (List<String>) -> Unit) {
        val s = design.sheet(str(title), str(body))
        val box = design.column(); s.body.addView(box, design.lp(top = Space.SM))
        fun fill() {
            box.removeAllViews()
            val list = now()
            box.addView(Ladder((list + offered).distinct(), list, { it }, about, R.string.pick_others, canEmpty = true) { set(it); fill() })
        }
        fill()
        val f = design.field(s.body, str(add), "")
        s.body.addView(design.button(str(R.string.pick_name_do), ButtonKind.Tonal, Icon.Plus) {
            val name = f.value.trim()
            if (MediaNameCore.plain(name).length < 2 || name.length > 30) { f.error(str(R.string.pick_name_error)); return@button }
            f.error(null); f.edit.setText("")
            val known = (now() + offered).firstOrNull { MediaNameCore.plain(it) == MediaNameCore.plain(name) } ?: name
            if (known !in now()) { set(now() + known); fill() }
        }, design.lp(-2, -2, top = Space.SM))
        s.done(); s.show()
    }

    // --- the example -------------------------------------------------------------------------------

    /** Runs five typical releases through the real rules: the order they would be taken in, and why one never is. */
    private fun example() {
        view.addView(design.header(str(R.string.pick_example), str(if (movie) R.string.pick_example_movie else R.string.pick_example_show)))
        val r = rules().copy(choice = choice)
        val ranked = StremioCore.rank(PickCore.examples(movie, anime), r.prefs)
        val list = design.column(); view.addView(list, design.lp())
        var place = 0
        for (s in ranked) {
            val no = SeriesCore.refusal(s, r)
            val name = listOfNotNull(resolution(PickCore.resolutionOf(s.quality)), codec(PickCore.codecOf(s.quality)), s.title.substringAfterLast('-', "").takeIf { it.length in 3..8 && it != "DL.AV1" }, sizeLabel(s.sizeBytes ?: 0)).joinToString(" · ")
            val body = when {
                no != null -> activity.refusalText(no.key).replaceFirstChar(Char::titlecase)
                place > 0 -> null
                choice.waitMinutes > 0 && !choice.isFirst(s.quality) -> str(R.string.pick_example_wait, activity.duration(choice.waitMinutes))
                else -> str(R.string.pick_example_taken)
            }
            list.addView(rung(if (no == null) place++ else null, name, body), design.lp(top = Space.XS))
        }
    }

    // --- the ladder ---------------------------------------------------------------------------------

    /** The brightness of a place: white for the first choice, darker with each one after it. */
    private fun fill(place: Int) = when (place) {
        0 -> p.primary; 1 -> Palette.mix(p.surfaceHighest, p.onSurface, 0.14f); 2 -> Palette.mix(p.surfaceHighest, p.onSurface, 0.06f); 3 -> p.surfaceHighest; else -> p.surfaceHigh
    }

    /** One rung: its place, a name and a line about it. Without a place it is only an outline. */
    private fun rung(place: Int?, name: String, body: String?): LinearLayout = design.row().apply {
        minimumHeight = design.dp(56); setPaddingRelative(design.dp(Space.LG), design.dp(Space.SM), design.dp(Space.SM), design.dp(Space.SM))
        background = if (place == null) design.shape(Color.TRANSPARENT, Shape.LG, p.outlineVariant) else design.shape(fill(place), Shape.LG)
        val fg = when (place) { null -> p.onSurfaceVariant; 0 -> p.onPrimary; else -> p.onSurface }
        if (place != null) addView(design.text("${place + 1}", TypeStyle.TitleMedium, fg), design.lp(design.dp(28), -2))
        val words = design.column()
        words.addView(design.text(name, TypeStyle.TitleMedium, fg))
        if (body != null) words.addView(design.text(body, TypeStyle.BodyMedium, if (place == 0) Palette.mix(p.onPrimary, p.primary, 0.3f) else if (place == null) p.onSurfaceVariant else Palette.mix(p.onSurfaceVariant, p.onSurface, 0.25f)))
        addView(words, design.lp(0, -2, 1f))
    }

    /**
     * What may be taken, from the first choice down, and under it what never is. A rung is dragged by its handle, or
     * moved up one place with a tap on it.
     */
    private inner class Ladder<T : Any>(all: List<T>, private val chosen: List<T>, private val name: (T) -> String, private val body: (T) -> String?,
                                        rest: Int = R.string.pick_never, private val canEmpty: Boolean = false, private val set: (List<T>) -> Unit) : LinearLayout(activity) {
        private val rungs = LinkedHashMap<T, View>()

        init {
            orientation = VERTICAL; clipChildren = false; clipToPadding = false
            chosen.forEachIndexed { i, item ->
                val r = rung(i, name(item), body(item)); val fg = if (i == 0) p.onPrimary else p.onSurface
                if (chosen.size > 1 || canEmpty) r.addView(design.iconButton(Icon.Close, str(if (canEmpty) R.string.pick_name_remove else R.string.pick_leave_out, name(item)), color = fg) { commit(chosen - item) })
                if (chosen.size > 1) {
                    r.addView(design.iconButton(Icon.Grip, str(if (i == 0) R.string.pick_move_down else R.string.pick_move_up, name(item)), color = fg) { design.haptic(r, Haptic.Tick); commit(PickCore.move(chosen, item, if (i == 0) 1 else i - 1)) }.also { drag(it, r, item) })
                }
                add(item, r, Space.XS)
            }
            val left = all - chosen.toSet()
            if (left.isNotEmpty()) addView(design.text(str(rest), TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.MD, start = Space.LG))
            for (item in left) {
                val r = rung(null, name(item), body(item))
                r.addView(design.icon(Icon.Plus, p.onSurface).apply { layoutParams = design.lp(design.dp(24), design.dp(24), start = Space.MD, end = Space.MD) })
                r.background = design.ripple(r.background, design.shape(Color.WHITE, Shape.LG))
                r.isClickable = true; r.isFocusable = true
                r.contentDescription = str(if (canEmpty) R.string.pick_name_add else R.string.pick_take, name(item)); design.role(r, "android.widget.Button")
                r.setOnClickListener { design.haptic(it, Haptic.Tick); commit(PickCore.toggle(chosen, item)) }
                add(item, r, Space.XS)
            }
            viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean { viewTreeObserver.removeOnPreDrawListener(this); glide(); return true }
            })
        }

        private fun add(item: T, r: View, top: Int) { rungs[item] = r; addView(r, design.lp(top = top)) }

        /** From where each rung was to where it is now. */
        private fun glide() {
            for ((item, r) in rungs) {
                val was = places.remove(item) ?: continue
                if (!Motion.enabled() || was == r.top.toFloat()) continue
                r.translationY = was - r.top
                r.animate().translationY(0f).setDuration(MOVE_MS).setInterpolator(Motion.settle).start()
            }
        }

        private fun commit(list: List<T>) {
            places.clear()
            for ((item, r) in rungs) places[item] = r.top + r.translationY
            if (list == chosen) glide() else set(list)
        }

        @SuppressLint("ClickableViewAccessibility") // a tap reaches the grip's own click
        private fun drag(grip: View, r: View, item: T) {
            val slop = ViewConfiguration.get(activity).scaledTouchSlop
            var from = 0f; var dragging = false; var to = chosen.indexOf(item)
            val at = to
            grip.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Button"
                    if (at in 1 until chosen.lastIndex) info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.move_down, str(R.string.pick_move_down, name(item))))
                }
                override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                    if (action != R.id.move_down) return super.performAccessibilityAction(host, action, args)
                    commit(PickCore.move(chosen, item, at + 1)); return true
                }
            }
            grip.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { from = e.rawY; dragging = false; to = at; v.parent.requestDisallowInterceptTouchEvent(true); false }
                    MotionEvent.ACTION_MOVE -> {
                        if (!dragging && abs(e.rawY - from) > slop) {
                            dragging = true; design.haptic(v, Haptic.Tick)
                            // It is a drag now: no tap and no tooltip.
                            MotionEvent.obtain(e).let { c -> c.action = MotionEvent.ACTION_CANCEL; v.onTouchEvent(c); c.recycle() }
                            r.elevation = design.dpf(8f)
                        }
                        if (dragging) {
                            val rows = chosen.map(rungs::getValue)
                            r.translationY = (e.rawY - from).coerceIn((rows.first().top - r.top).toFloat(), (rows.last().bottom - r.bottom).toFloat())
                            val middle = r.top + r.translationY + r.height / 2f
                            val now = rows.count { it !== r && it.top + it.height / 2f < middle }
                            if (now != to) { to = now; design.haptic(v, Haptic.Tick); makeRoom(rows, r, at, to) }
                        }
                        dragging
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            r.elevation = 0f
                            commit(if (e.actionMasked == MotionEvent.ACTION_UP) PickCore.move(chosen, item, to) else chosen)
                        }
                        dragging
                    }
                    else -> dragging
                }
            }
        }

        /** The rungs between the old and the new place step aside for [r]. */
        private fun makeRoom(rows: List<View>, r: View, at: Int, to: Int) {
            val step = (r.height + design.dp(Space.XS)).toFloat()
            rows.forEachIndexed { i, other ->
                if (other === r) return@forEachIndexed
                val y = when (i) { in (at + 1)..to -> -step; in to until at -> step; else -> 0f }
                other.animate().translationY(y).setDuration(if (Motion.enabled()) Motion.SHORT else 0).start()
            }
        }
    }

    // --- words -------------------------------------------------------------------------------------

    private fun resolution(r: Int) = when (r) { 2160 -> "4K"; 0 -> str(R.string.pick_res_unknown); else -> "${r}p" }
    private fun codec(c: String) = when (c) { PickCore.HEVC -> "H.265"; PickCore.AV1 -> "AV1"; PickCore.AVC -> "H.264"; else -> str(R.string.pick_codec_other) }
    private fun wait(minutes: Int) = if (minutes == 0) str(R.string.pick_wait_no) else activity.duration(minutes)

    private companion object {
        val GROUP_BODY = mapOf("YTS" to R.string.pick_group_yts, "PSA" to R.string.pick_group_psa, "QxR" to R.string.pick_group_qxr, "RARBG" to R.string.pick_group_rarbg, "GalaxyRG" to R.string.pick_group_galaxy,
            "MeGusta" to R.string.pick_group_megusta, "ELiTE" to R.string.pick_group_elite, "FraMeSToR" to R.string.pick_group_framestor, "SPARKS" to R.string.pick_group_sparks,
            "SubsPlease" to R.string.pick_group_anime, "Erai-raws" to R.string.pick_group_anime) +
            listOf("FLUX", "NTb", "CMRG", "CAKES", "ETHEL", "Kitsune", "playWEB").associateWith { R.string.pick_group_web }
        const val MOVE_MS = 220L
        val RESOLUTION_BODY = mapOf(2160 to R.string.pick_res_2160, 1080 to R.string.pick_res_1080, 720 to R.string.pick_res_720, 480 to R.string.pick_res_480, 0 to R.string.pick_res_unknown_body)
        val CODEC_BODY = mapOf(PickCore.HEVC to R.string.pick_codec_hevc, PickCore.AV1 to R.string.pick_codec_av1, PickCore.AVC to R.string.pick_codec_avc, PickCore.OTHER to R.string.pick_codec_other_body)
    }
}
