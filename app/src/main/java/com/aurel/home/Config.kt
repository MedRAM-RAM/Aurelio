package com.aurel.home

import android.content.Context

/** User settings, persisted in private SharedPreferences. */
class Config(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)
    /** Tokens and passwords, encrypted with a keystore key (older plaintext values move over on read). */
    private val secrets = SecretStore(prefs)

    /**
     * App language: [LocaleCore.SYSTEM] follows the phone,
     * [LocaleCore.ENGLISH] and [LocaleCore.ARABIC] pin it. Read by [MobileActivity] before the screen is built.
     */
    var language: String
        get() = LocaleCore.normalize(prefs.getString("language", LocaleCore.DEFAULT))
        set(v) = prefs.edit().putString("language", LocaleCore.normalize(v)).apply()


    /** Colours of the app (see [LookCore]). */
    var look: Look
        get() = LookCore.lookOf(prefs.getString("look", null))
        set(v) = prefs.edit().putString("look", v.name).apply()

    var shade: Shade
        get() = LookCore.shadeOf(prefs.getString("shade", null))
        set(v) = prefs.edit().putString("shade", v.name).apply()

    /** Movement on the screens; Android's own switch counts too (see [Motion]). */
    var motion: Boolean
        get() = prefs.getBoolean("motion", true)
        set(v) = prefs.edit().putBoolean("motion", v).apply()

    /** Discover: titles that are in the library already are left out of the shelves. */
    var discoverHideOwned: Boolean
        get() = prefs.getBoolean("discover_hide_owned", false)
        set(v) = prefs.edit().putBoolean("discover_hide_owned", v).apply()

    /** Posters: 0 small, 1 medium, 2 large. */
    var posterSize: Int
        get() = prefs.getInt("poster_size", 1).coerceIn(0, 2)
        set(v) = prefs.edit().putInt("poster_size", v).apply()

    /** The Stremio addon that serves the library to Stremio on the home network (see [LibraryAddon]). */
    var libraryAddon: Boolean
        get() = prefs.getBoolean("library_addon", false)
        set(v) = prefs.edit().putBoolean("library_addon", v).apply()

    /** The secret part of the library addon's address, generated on first use. */
    var libraryAddonKey: String
        get() = secrets.get("library_addon_key")
            ?: if (secrets.unreadable("library_addon_key")) "" else randomKey().also { secrets.put("library_addon_key", it) }
        set(v) = secrets.put("library_addon_key", v)

    // What Stremio, Nuvio and others get, see [AddonHost].

    /** The second addon: watching online from Aurelio's own sources. */
    var onlineAddon: Boolean
        get() = prefs.getBoolean("online_addon", false)
        set(v) = prefs.edit().putBoolean("online_addon", v).apply()
    var onlineTorrents: OnlineCore.Torrents
        get() = OnlineCore.Torrents.entries.firstOrNull { it.name == prefs.getString("online_torrents", null) } ?: OnlineCore.Torrents.PHONE
        set(v) = prefs.edit().putString("online_torrents", v.name).apply()
    var onlineEngine: OnlineCore.Engine
        get() = OnlineCore.Engine.entries.firstOrNull { it.name == prefs.getString("online_engine", null) } ?: OnlineCore.Engine.TORRSERVER
        set(v) = prefs.edit().putString("online_engine", v.name).apply()
    var onlineMost: Int
        get() = prefs.getInt("online_most", 15).coerceIn(1, 100)
        set(v) = prefs.edit().putInt("online_most", v).apply()
    /** Only what the quality settings allow, when there is any. */
    var onlineFits: Boolean
        get() = prefs.getBoolean("online_fits", true)
        set(v) = prefs.edit().putBoolean("online_fits", v).apply()
    var onlineSkipOwned: Boolean
        get() = prefs.getBoolean("online_skip_owned", false)
        set(v) = prefs.edit().putBoolean("online_skip_owned", v).apply()
    var onlineAheadMb: Int
        get() = prefs.getInt("online_ahead_mb", 150).coerceIn(50, 1000)
        set(v) = prefs.edit().putInt("online_ahead_mb", v).apply()
    /** The library's lists on the home page of those apps. */
    var addonShelves: Boolean
        get() = prefs.getBoolean("addon_shelves", true)
        set(v) = prefs.edit().putBoolean("addon_shelves", v).apply()
    /** What is played there counts in the history, here and on Trakt. */
    var addonWatched: Boolean
        get() = prefs.getBoolean("addon_watched", true)
        set(v) = prefs.edit().putBoolean("addon_watched", v).apply()
    var addonSubs: Boolean
        get() = prefs.getBoolean("addon_subs", true)
        set(v) = prefs.edit().putBoolean("addon_subs", v).apply()

    /** How subtitles are found for those apps. Without chosen languages: the app's own and English. */
    fun addonSubtitles(ctx: Context): FoundSubtitles.Options = FoundSubtitles.Options(
        subtitleLangs.split(',').filter { it.isNotEmpty() }.ifEmpty {
            listOfNotNull(OrganizerCore.languageCode(LocaleCore.effective(language, java.util.Locale.getDefault()).take(2)), "eng").distinct()
        },
        most = prefs.getInt("addon_subs_most", 5).coerceIn(1, 40), check = prefs.getInt("addon_subs_check", 6).coerceIn(0, 12),
        waitSeconds = prefs.getInt("addon_subs_wait", 12).coerceIn(3, 40), least = prefs.getInt("addon_subs_least", 0).coerceIn(0, 90),
        sync = FoundSubtitles.Sync.entries.firstOrNull { it.name == prefs.getString("addon_subs_sync", null) } ?: FoundSubtitles.Sync.APPLY,
        hearing = FoundSubtitles.Hearing.entries.firstOrNull { it.name == prefs.getString("addon_subs_hearing", null) } ?: FoundSubtitles.Hearing.ANY,
        titles = prefs.getBoolean("addon_subs_titles", true), checkPaid = prefs.getBoolean("addon_subs_paid", false))

    fun setAddonSubtitles(o: FoundSubtitles.Options) = prefs.edit().putInt("addon_subs_most", o.most).putInt("addon_subs_check", o.check)
        .putInt("addon_subs_wait", o.waitSeconds).putInt("addon_subs_least", o.least).putString("addon_subs_sync", o.sync.name)
        .putString("addon_subs_hearing", o.hearing.name).putBoolean("addon_subs_titles", o.titles).putBoolean("addon_subs_paid", o.checkPaid).apply()

    /** The ports in use since the last start (see [PortsCore]); 0 before the first one. */
    var linkPort: Int
        get() = prefs.getInt("link_port", 0)
        set(v) = prefs.edit().putInt("link_port", v).apply()
    var addonPort: Int
        get() = prefs.getInt("addon_port", 0)
        set(v) = prefs.edit().putInt("addon_port", v).apply()

    /** A player signed in at least once: the first step on the home screen is done. */
    var playerSeen: Boolean
        get() = prefs.getBoolean("player_seen", false)
        set(v) = prefs.edit().putBoolean("player_seen", v).apply()

    fun randomKey(): String {
        val alphabet = "abcdefghijkmnpqrstuvwxyz23456789"
        val rnd = java.security.SecureRandom()
        return (1..24).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }

    /** How the organizer puts a finished download in the library: "move" (the default) or "link" (keeps seeding, no extra space when it can). */
    var organizeMethod: String
        get() = prefs.getString("organize_method", "move")!!.takeIf { it in setOf("link", "move") } ?: "move"
        set(v) = prefs.edit().putString("organize_method", v).apply()

    /** Host folder for other downloads (set by version 1.4.0), or null for AurelMedia/Downloads. */
    val downloadsFolder: String? get() = prefs.getString("downloads_folder", null)

    /**
     * A media folder the user picked ([MediaFolders.Kind] key: dl_movies, dl_shows, movies, shows), or null for its default.
     * 1.4.0's single library folder still counts: its Movies and Shows.
     */
    fun mediaFolder(key: String): String? = prefs.getString("folder.$key", null)
        ?: prefs.getString("library_folder", null)?.let { lib -> when (key) { "movies" -> "$lib/Movies"; "shows" -> "$lib/Shows"; else -> null } }

    fun setMediaFolder(key: String, dir: String?) = prefs.edit().apply {
        if (dir == null) remove("folder.$key") else putString("folder.$key", dir)
    }.apply()

    /** Notifications for downloads and the library ([MediaNotices]). */
    var mediaNotices: Boolean
        get() = prefs.getBoolean("media_notices", true)
        set(v) = prefs.edit().putBoolean("media_notices", v).apply()

    /** The user's TMDB API key (v3) or read access token (v4); empty for Cinemeta only. */
    var tmdbKey: String
        get() = secrets.get("tmdb_key").orEmpty()
        set(v) = secrets.put("tmdb_key", v.trim())

    /** The built-in subtitle addon ([SubtitleSources]): installed, and the user's key of each service. */
    var subtitleSources: Boolean
        get() = prefs.getBoolean("subtitle_sources", false)
        set(v) = prefs.edit().putBoolean("subtitle_sources", v).apply()

    var subdlKey: String
        get() = secrets.get("subdl_key").orEmpty()
        set(v) = secrets.put("subdl_key", v.trim())

    var wyzieKey: String
        get() = secrets.get("wyzie_key").orEmpty()
        set(v) = secrets.put("wyzie_key", v.trim())

    var subsourceKey: String
        get() = secrets.get("subsource_key").orEmpty()
        set(v) = secrets.put("subsource_key", v.trim())

    /** The OpenSubtitles.com account ([OscomAccount]); password and token are stored sealed, like the keys. */
    var oscomUser: String
        get() = secrets.get("oscom_user").orEmpty()
        set(v) = secrets.put("oscom_user", v.trim())

    var oscomPassword: String
        get() = secrets.get("oscom_pass").orEmpty()
        set(v) = secrets.put("oscom_pass", v)

    var oscomToken: String
        get() = secrets.get("oscom_token").orEmpty()
        set(v) = secrets.put("oscom_token", v)

    var oscomHost: String
        get() = secrets.get("oscom_host").orEmpty().ifEmpty { "api.opensubtitles.com" }
        set(v) = secrets.put("oscom_host", v)

    var oscomKey: String
        get() = secrets.get("oscom_key").orEmpty()
        set(v) = secrets.put("oscom_key", v.trim())

    /** Refresh the public tracker list weekly from a well-known list on GitHub. */
    var trackersAuto: Boolean
        get() = prefs.getBoolean("trackers_auto", true)
        set(v) = prefs.edit().putBoolean("trackers_auto", v).apply()

    /** Organize finished downloads on its own, every few minutes. */
    var organizeAuto: Boolean
        get() = prefs.getBoolean("organize_auto", true)
        set(v) = prefs.edit().putBoolean("organize_auto", v).apply()

    /** Looking through the phone for movies and shows ([Finder]): "auto" adds what is certain, "ask" asks about everything, "manual" looks only when told to. */
    var findMode: String
        get() = prefs.getString("find_mode", "auto")!!.takeIf { it in setOf("auto", "ask", "manual") } ?: "auto"
        set(v) = prefs.edit().putString("find_mode", v).apply()

    /** Hours between two looks. */
    var findHours: Int
        get() = prefs.getInt("find_hours", 12).coerceIn(1, 24 * 7)
        set(v) = prefs.edit().putInt("find_hours", v).apply()

    /** What was found moves into Aurelio's own folders; otherwise it stays where it is. */
    var findMove: Boolean
        get() = prefs.getBoolean("find_move", false)
        set(v) = prefs.edit().putBoolean("find_move", v).apply()

    /** Subtitles and pictures in folders of their own beside the video; otherwise subtitles lie next to it, where Jellyfin reads them. */
    var tidyFolders: Boolean
        get() = prefs.getBoolean("tidy_folders", true)
        set(v) = prefs.edit().putBoolean("tidy_folders", v).apply()

    /** Poster, background, logo and actors of each title are saved in its folder ([Pictures]). */
    var savePictures: Boolean
        get() = prefs.getBoolean("save_pictures", true)
        set(v) = prefs.edit().putBoolean("save_pictures", v).apply()

    /** Confirm untracked downloads against Cinemeta before filing them. */
    var organizeLookup: Boolean
        get() = prefs.getBoolean("organize_lookup", true)
        set(v) = prefs.edit().putBoolean("organize_lookup", v).apply()

    /** Remove a torrent from its client once it is in the library (its library copy stays). */
    var removeFinished: Boolean
        get() = prefs.getBoolean("remove_finished", false)
        set(v) = prefs.edit().putBoolean("remove_finished", v).apply()

    /** The settings a backup may save (see [BackupCore]). */
    fun backupValues(): Map<String, Any?> = prefs.all

    fun restore(values: Map<String, Any>) {
        val e = prefs.edit()
        // A backup of 1.1.2 or older holds the settings these replaced: they are read from those again.
        if (values.keys.none { it in PICK_KEYS } && values.keys.any { it in OLD_PICK_KEYS }) PICK_KEYS.forEach(e::remove)
        for ((k, v) in values) when (v) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is String -> e.putString(k, v)
        }
        e.apply()
    }

    fun secret(name: String): String = secrets.get(name).orEmpty()
    fun putSecret(name: String, value: String) { if (value.isEmpty()) secrets.remove(name) else secrets.put(name, value) }

    /** Client ID of the user's own Trakt application; empty when Trakt is not set up. */
    var traktClientId: String
        get() = prefs.getString("trakt_client_id", "")!!
        set(v) = prefs.edit().putString("trakt_client_id", v.trim()).apply()

    var traktUser: String
        get() = prefs.getString("trakt_user", "")!!
        set(v) = prefs.edit().putString("trakt_user", v).apply()

    /** Epoch milliseconds when the Trakt access token expires. */
    var traktExpires: Long
        get() = prefs.getLong("trakt_expires", 0)
        set(v) = prefs.edit().putLong("trakt_expires", v).apply()

    /** PKCE verifier, state and redirect of a sign-in that is under way. */
    var traktPending: String
        get() = prefs.getString("trakt_pending", "")!!
        set(v) = prefs.edit().putString("trakt_pending", v).apply()

    /** Whether the days movies come out for the home are read from Radarr's public list ([ReleaseDates]). */
    var releaseDates: Boolean
        get() = prefs.getBoolean("release_dates", true)
        set(v) = prefs.edit().putBoolean("release_dates", v).apply()

    /** Whether titles the addons do not know are looked up in the public lists of [TitleListsCore]. */
    var titleLists: Boolean
        get() = prefs.getBoolean("title_lists", true)
        set(v) = prefs.edit().putBoolean("title_lists", v).apply()

    /** Trending, Coming soon and Recommended rows in Discover. */
    var traktShelves: Boolean
        get() = prefs.getBoolean("trakt_shelves", true)
        set(v) = prefs.edit().putBoolean("trakt_shelves", v).apply()

    /** Download what is added to the private Trakt list called "Download". */
    var traktAuto: Boolean
        get() = prefs.getBoolean("trakt_auto", false)
        set(v) = prefs.edit().putBoolean("trakt_auto", v).apply()

    var traktListSlug: String
        get() = prefs.getString("trakt_list_slug", "")!!
        set(v) = prefs.edit().putString("trakt_list_slug", v).apply()

    /** IMDb ids of Download-list titles already handed to the trackers (a JSON array). */
    var traktHandled: String
        get() = prefs.getString("trakt_handled", "[]")!!
        set(v) = prefs.edit().putString("trakt_handled", v).apply()

    /** Tell Trakt about films and episodes watched in other players on this phone. */
    var traktScrobble: Boolean
        get() = prefs.getBoolean("trakt_scrobble", true)
        set(v) = prefs.edit().putBoolean("trakt_scrobble", v).apply()

    /** Recent Discover searches, newest first (see [DiscoverCore.remember]). */
    var searchHistory: List<String>
        get() = DiscoverCore.historyFromJson(prefs.getString("search_history", null))
        set(v) = prefs.edit().putString("search_history", DiscoverCore.historyToJson(v)).apply()

    /** Titles saved for later without downloading them. */
    /** Whether the phone is told of this kind of news ([NoticeCore]); the app's own list keeps it either way. */
    fun noticeOn(g: NoticeCore.Group) = prefs.getBoolean(g.key, true)
    fun setNoticeOn(g: NoticeCore.Group, on: Boolean) = prefs.edit().putBoolean(g.key, on).apply()

    // --- sorting profiles ----------------------------------------------------------------------------

    var profiles: List<ProfileCore.Profile>
        get() = ProfileCore.parse(prefs.getString("profiles", null))
        set(v) = prefs.edit().putString("profiles", ProfileCore.json(v)).apply()

    private fun chosen() = runCatching { org.json.JSONObject(prefs.getString("title_profiles", "{}")!!) }.getOrElse { org.json.JSONObject() }

    /** The profile chosen for a title, by its IMDb id. */
    fun profileOf(imdb: String): ProfileCore.Profile? = chosen().optString(imdb).takeIf { it.isNotEmpty() }?.let { id -> profiles.firstOrNull { it.id == id } }

    fun setProfile(imdb: String, id: String?) = prefs.edit().putString("title_profiles", chosen().apply { if (id == null) remove(imdb) else put(imdb, id) }.toString()).apply()

    /** [rules] with the title's profile laid over them. */
    fun withProfile(rules: SeriesCore.Rules, imdb: String, anime: Boolean): SeriesCore.Rules = profileOf(imdb)?.let { ProfileCore.apply(it, rules, anime) } ?: rules

    /** The subtitle languages to fetch for a title: those of the settings and of its profile. */
    fun subtitleLangsFor(imdb: String?): List<String> =
        (subtitleLangs.split(',', ' ') + imdb?.let(::profileOf)?.subs.orEmpty()).mapNotNull { OrganizerCore.languageCode(it) }.distinct()

    var watchLater: List<StremioCore.MetaPreview>
        get() = DiscoverCore.watchLaterFromJson(prefs.getString("watch_later", null))
        set(v) = prefs.edit().putString("watch_later", DiscoverCore.watchLaterToJson(v)).apply()

    /** Subtitle languages to fetch from subtitle addons after organizing, e.g. "ara,eng"; empty for none. */
    var subtitleLangs: String
        get() = prefs.getString("subtitle_langs", "")!!
        set(v) = prefs.edit().putString("subtitle_langs", v).apply()

    /** New files are given subtitles by themselves; searching by hand works either way. */
    var subtitleAuto: Boolean
        get() = prefs.getBoolean("subtitle_auto", true)
        set(v) = prefs.edit().putBoolean("subtitle_auto", v).apply()

    /** How many subtitles are kept for each language. */
    var subtitleCount: Int
        get() = prefs.getInt("subtitle_count", 3).coerceIn(1, 5)
        set(v) = prefs.edit().putInt("subtitle_count", v).apply()

    /** The best timed ones are chosen and a constant delay is corrected ([SubtitleTimingCore]). */
    var subtitleTiming: Boolean
        get() = prefs.getBoolean("subtitle_timing", true)
        set(v) = prefs.edit().putBoolean("subtitle_timing", v).apply()

    /** Where intros and credits are, asked of IntroDB by IMDb id, for players to skip them. */
    var skipSegments: Boolean
        get() = prefs.getBoolean("skip_segments", true)
        set(v) = prefs.edit().putBoolean("skip_segments", v).apply()

    /** Small pictures of each video, made while nobody watches, shown by players while seeking. */
    var seekPictures: Boolean
        get() = prefs.getBoolean("seek_pictures", true)
        set(v) = prefs.edit().putBoolean("seek_pictures", v).apply()

    /** Which releases are taken for [type] ("movie", "series" or [StremioCore.ANIME]: anime shows), in the user's order. */
    fun choice(type: String): PickCore.Choice {
        val own = PickCore.parse(prefs.getString(pickKey(type), null), type == "movie")
        if (type != StremioCore.ANIME) return own ?: oldChoice(type)
        // Anime is taken as shows are; only its teams and sites are its own.
        return choice("series").copy(groups = own?.groups ?: AnimeCore.DEFAULT_GROUPS, sites = own?.sites ?: AnimeCore.DEFAULT_SITES)
    }
    fun setChoice(type: String, c: PickCore.Choice) {
        val e = prefs.edit()
        // What the user arranged by hand is kept as "Custom", so a ready-made choice can be tried and left again.
        if (type != StremioCore.ANIME) listOf(c, choice(type)).firstOrNull { PickCore.presetOf(it, type == "movie") == null }
            ?.let { e.putString("custom_$type", it.json().toString()) }
        e.putString(pickKey(type), c.json().toString()).apply()
    }

    /** The user's own arrangement for [type] ("movie" or "series"), or null when there never was one. */
    fun customChoice(type: String): PickCore.Choice? = choice(type).takeIf { PickCore.presetOf(it, type == "movie") == null }
        ?: PickCore.parse(prefs.getString("custom_$type", null), type == "movie")
    private fun pickKey(type: String) = when (type) { "series" -> "pick_series"; StremioCore.ANIME -> "pick_anime"; else -> "pick_movie" }

    /** Release groups that showed up in searches for anime: the settings offer them beside the known ones. */
    var animeGroups: List<String>
        get() = prefs.getString("anime_groups", "")!!.split(',').filter { it.isNotBlank() }
        set(v) = prefs.edit().putString("anime_groups", v.joinToString(",")).apply()

    /** What 1.1.2 and older kept: one set of limits for both, but the size. */
    private fun oldChoice(type: String): PickCore.Choice {
        val gb = prefs.getInt("stream_max_gb", 0)
        return PickCore.fromOld(prefs.getInt("stream_max_res", 1080), if (type == "series") prefs.getInt("episode_max_gb", gb) else gb,
            prefs.getString("release_codec", "any")!!, prefs.getBoolean("series_upgrade", true), prefs.getInt("series_cutoff", 1080), type == "movie")
    }

    /** Everything the settings say about the releases of [type]. */
    fun rules(type: String, anime: Boolean = false) = SeriesCore.Rules(choice(if (anime && type == "series") StremioCore.ANIME else type), seriesMinSeeders, false, seriesPacks, seriesPackMinSeeders,
        StremioCore.Taste(StremioCore.Taste.parse(releaseBlocked), StremioCore.Taste.parse(releasePreferred), releaseNoHdr, releaseOriginal))

    /** Words that rule a release out, and words that put it first, comma-separated (see [StremioCore.Taste]). */
    var releaseBlocked: String
        get() = prefs.getString("release_blocked", "")!!
        set(v) = prefs.edit().putString("release_blocked", v).apply()

    var releasePreferred: String
        get() = prefs.getString("release_preferred", "")!!
        set(v) = prefs.edit().putString("release_preferred", v).apply()

    /** Days after which a watched movie or episode is deleted; 0 keeps it. */
    var cleanMovieDays: Int
        get() = prefs.getInt("clean_movie_days", 0)
        set(v) = prefs.edit().putInt("clean_movie_days", v).apply()
    var cleanEpisodeDays: Int
        get() = prefs.getInt("clean_episode_days", 0)
        set(v) = prefs.edit().putInt("clean_episode_days", v).apply()

    /** Shows that come a few episodes at a time ([AheadCore]): what was watched of them goes after a day, or sooner when the next one needs the room. */
    var cleanAhead: Boolean
        get() = prefs.getBoolean("clean_ahead", true)
        set(v) = prefs.edit().putBoolean("clean_ahead", v).apply()

    /** The usual download speed here, as measured ([AheadCore.Speed]). */
    var usualSpeed: String
        get() = prefs.getString("usual_speed", "")!!
        set(v) = prefs.edit().putString("usual_speed", v).apply()

    var releaseNoHdr: Boolean
        get() = prefs.getBoolean("release_no_hdr", false)
        set(v) = prefs.edit().putBoolean("release_no_hdr", v).apply()

    /** Skip releases that name a dubbing language and don't carry the original one. */
    var releaseOriginal: Boolean
        get() = prefs.getBoolean("release_original", false)
        set(v) = prefs.edit().putBoolean("release_original", v).apply()

    /** Downloads wait while the phone is on a metered network. */
    var downloadsWifiOnly: Boolean
        get() = prefs.getBoolean("downloads_wifi_only", false)
        set(v) = prefs.edit().putBoolean("downloads_wifi_only", v).apply()

    /** Downloads wait below this battery level while the phone is not charging (0: never). */
    var downloadsMinBattery: Int
        get() = prefs.getInt("downloads_min_battery", 0)
        set(v) = prefs.edit().putInt("downloads_min_battery", v).apply()

    /** The first steps on the Overview were hidden by the user, or are all done. */
    var stepsDone: Boolean
        get() = prefs.getBoolean("steps_done", false)
        set(v) = prefs.edit().putBoolean("steps_done", v).apply()

    /** Whether the Library shows lines with what is known of each title, or a wall of posters. */
    var libraryLines: Boolean
        get() = prefs.getBoolean("library_lines", true)
        set(v) = prefs.edit().putBoolean("library_lines", v).apply()

    /** How the Library is sorted: "added", "next", "name", "year" or "rating". */
    var librarySort: String
        get() = prefs.getString("library_sort", "added")!!
        set(v) = prefs.edit().putString("library_sort", v).apply()

    /** The Library's order turned round. */
    var libraryReverse: Boolean
        get() = prefs.getBoolean("library_reverse", false)
        set(v) = prefs.edit().putBoolean("library_reverse", v).apply()

    /** Downloads wait while the battery is too hot. */
    var downloadsPauseHot: Boolean
        get() = prefs.getBoolean("downloads_pause_hot", true)
        set(v) = prefs.edit().putBoolean("downloads_pause_hot", v).apply()

    /** Downloads slow down while a TV or another device plays a video from this phone. */
    var downloadsYield: Boolean
        get() = prefs.getBoolean("downloads_yield", true)
        set(v) = prefs.edit().putBoolean("downloads_yield", v).apply()

    /** Download new versions of Aurel in the background: "off", "wifi" (unmetered networks only) or "any". Installing still asks you. */
    var autoUpdate: String
        get() = prefs.getString("auto_update", "wifi")!!.takeIf { it in setOf("off", "wifi", "any") } ?: "wifi"
        set(v) = prefs.edit().putString("auto_update", v).apply()

    /** Betas are offered too. Who installed one gets the next one until they say otherwise. */
    fun updateBeta(installed: String) = prefs.getBoolean("update_beta", UpdateCore.isBeta(installed))
    fun setUpdateBeta(on: Boolean) = prefs.edit().putBoolean("update_beta", on).apply()

    /** No checks, downloads, notifications or update bar. */
    var updateStopped: Boolean
        get() = prefs.getBoolean("update_stopped", false)
        set(v) = prefs.edit().putBoolean("update_stopped", v).apply()

    /** Hours between checks in the background: 6, 12 or 24. */
    var updateHours: Int
        get() = prefs.getInt("update_hours", 6).takeIf { it in setOf(6, 12, 24) } ?: 6
        set(v) = prefs.edit().putInt("update_hours", v).apply()

    /** The version the "update ready" notification was last shown for, so it is shown once. */
    var updateNotified: String
        get() = prefs.getString("update_notified", "")!!
        set(v) = prefs.edit().putString("update_notified", v).apply()

    /** Monitored movies and shows: search for what is wanted and download it on its own. */
    var seriesAuto: Boolean
        get() = prefs.getBoolean("series_auto", true)
        set(v) = prefs.edit().putBoolean("series_auto", v).apply()

    /** Monitored series: look for a whole season as one pack before fetching episodes one by one. */
    var seriesPacks: Boolean
        get() = prefs.getBoolean("series_packs", true)
        set(v) = prefs.edit().putBoolean("series_packs", v).apply()

    /** Monitored series: a season pack needs at least this many seeders (episodes need [seriesMinSeeders]). */
    var seriesPackMinSeeders: Int
        get() = prefs.getInt("series_pack_min_seeders", 3)
        set(v) = prefs.edit().putInt("series_pack_min_seeders", v).apply()

    /** Monitored titles: releases with fewer seeders than this are skipped. */
    var seriesMinSeeders: Int
        get() = prefs.getInt("series_min_seeders", 1)
        set(v) = prefs.edit().putInt("series_min_seeders", v).apply()

    /** Monitored titles: a download that moved nothing for this many hours failed. */
    var seriesStallHours: Int
        get() = prefs.getInt("series_stall_hours", 6)
        set(v) = prefs.edit().putInt("series_stall_hours", v).apply()

    var traktPush: Boolean
        get() = prefs.getBoolean("trakt_push", true)
        set(v) = prefs.edit().putBoolean("trakt_push", v).apply()

    var traktPull: Boolean
        get() = prefs.getBoolean("trakt_pull", true)
        set(v) = prefs.edit().putBoolean("trakt_pull", v).apply()

    /** Also scrobble what other players on this phone play. */
    var traktExternal: Boolean
        get() = prefs.getBoolean("trakt_external", true)
        set(v) = prefs.edit().putBoolean("trakt_external", v).apply()

    var traktSyncAt: Long
        get() = prefs.getLong("trakt_sync_at", 0)
        set(v) = prefs.edit().putLong("trakt_sync_at", v).apply()

    var traktSyncResult: String
        get() = prefs.getString("trakt_sync_result", "")!!
        set(v) = prefs.edit().putString("trakt_sync_result", v).apply()

    /** The Trakt lists that feed the trackers (a JSON array, see [TraktLists]). */
    var traktLists: String
        get() = prefs.getString("trakt_lists", "[]")!!
        set(v) = prefs.edit().putString("trakt_lists", v).apply()

    /** From how far into it, in percent, a title counts as watched. */
    var watchedPct: Int
        get() = prefs.getInt("watched_pct", 90).coerceIn(50, 100)
        set(v) = prefs.edit().putInt("watched_pct", v).apply()

    var batteryAsked: Boolean
        get() = prefs.getBoolean("battery_asked", false)
        set(v) = prefs.edit().putBoolean("battery_asked", v).apply()

    /** Set while an app update installs, so the server comes back afterwards. */
    var resumeAfterUpdate: Boolean
        get() = prefs.getBoolean("resume_after_update", false)
        // commit(), not apply(): the process is killed as soon as the update installs.
        set(v) { prefs.edit().putBoolean("resume_after_update", v).commit() }

    var autostart: Boolean
        get() = prefs.getBoolean("autostart", true)
        set(v) = prefs.edit().putBoolean("autostart", v).apply()

    /** The media folder picked before 1.4.0, or null. */
    val oldMediaFolder: String? get() = prefs.getString("storage.Media", null)

    private companion object {
        val PICK_KEYS = listOf("pick_movie", "pick_series", "pick_anime")
        val OLD_PICK_KEYS = setOf("stream_max_res", "stream_max_gb", "episode_max_gb", "release_codec", "series_upgrade", "series_cutoff")
    }
}
