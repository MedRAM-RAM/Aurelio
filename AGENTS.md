# Aurelio agent standards

Guidelines for contributors and coding agents working on YtsTor (Kotlin, app id `com.medram.aurelio`, formerly YtsTor,
code in package `com.aurel.home`). It is a server only: never add a video player.

## Architecture
- The app (`app/src/main/java/com/aurel/home/`) uses only the Android SDK and the Kotlin standard
  library, plus one library the owner chose: `libtorrent4j` (libtorrent) for torrents. JVM tests use `junit` and
  `org.json` (and libtorrent4j's Linux build). Add nothing else.
- Pure logic lives in `*Core.kt` files with no Android imports and JVM tests in `app/src/test`
  (`MediaNameCore`, `StremioCore`, `OrganizerCore`, `LibraryIndex`, …).
- The one other program is TorrServer, for watching online only (the owner asked for it; `TorrServerInstall` downloads a pinned version and checks its
  SHA-256, never bundled; `TorrServer` runs it on 127.0.0.1 with a password). No Alpine, PRoot or external torrent client. `Downloader` (inside the app) does all
  downloading: torrents through libtorrent, plain web files through `HttpDownload`. Sonarr, Radarr and Prowlarr were
  removed on purpose: Discover, the organizer and the series tracker replace them.
- There is no web dashboard and no control port: every screen is native (`MobileUi`, `*Activity.kt`). Screens call the media engine in-process through `MediaHost.call` (same JSON API as `MediaEngine.handle`). Two things listen: the library server (8097) and the optional addons for Stremio, Nuvio and others (`LibraryAddon`, 7070). Both move to the next free port (`PortsCore`) when another app holds theirs, and start one higher when Aurel Server is installed: read `LinkServer.port` / `LibraryAddon.port`, never the constant.
- Look: the owner's `alarm` app's, in Views. Ten looks, each dark and light (`LookCore`, `Palette` in `UiTokens.kt`): a solid plate of ink is what is chosen or
  the main button, one accent for small marks only, Inter and IBM Plex Sans Arabic. Lights drift behind the pages (`Ground`); an arc is the app's one
  mark (`UiArcs.kt`: `ArcRing`, `FlowBar`, `SpeedLine`) and shows progress and nothing else: no dot at its end, and a small gap between what is done and what is left. No tick lines: the owner had them taken out. Groups, cards and lists have no plate behind them (`MobileUi.containerColor`), and the home page has no tiles: the owner asked for fewer boxes. Colours only through `Palette`.
- Motion (`UiMotion.kt`): everything through `Motion`, which obeys the app's switch and Android's own. Pages open out of what was tapped
  (`RevealFrame`, `Pages.kt`); the five main screens (`Tab`: home, discover, library, downloads, settings) are opened with `openTab` only. Rows light up and give under the finger, no ripple.
- Latin values in a line of text go through `sizeLabel`, `speedLabel` or `ltr`, or Arabic turns them round.
- Scrolling stays light: long lists go through `Wall` (only the rows near the screen have views), lights rest while a finger moves (`Drift.rest`), and an
  answer that changed nothing draws nothing again.
- One report of anonymous usage numbers (`Usage`, switch in Settings; `FeedbackCore.usage` is all it sends: no titles, files, addresses or keys) and
  the suggestions or problems the user writes, both to the stats worker in Aurel-Dashboard (`app: "aurelio"`). Beyond that only contact services the
  user installed, the addons the app comes with and those the user added.
  Skip times of episodes come from api.introdb.app (the IMDb id, season and episode; switch in Settings, Playback); opening an episode never waits for it longer than `SEGMENTS_MS` (`Soon`), nor for a picture longer than `PICTURE_MS`.
  Four opt-outs the user can switch off: the public title lists (`TitleListsCore`: Radarr's, Sonarr's, TVmaze, IMDb; only a name is sent), TMDB (only with the user's own key, `Tmdb`/`TmdbCore`), the weekly tracker list from GitHub
  (`TrackersCore.LIST_URL`), and the release dates of movies (`ReleaseDates`) with the movie series they belong to (`Collections`), both from api.radarr.video, the public list Radarr reads (no Radarr, account or key).

- Settings (`SettingsActivity`) is a list of ways in four groups and holds no setting itself: one page per subject in `MediaSettingsActivity` and
  `AppSettingsActivity` (`intent(ctx, SECTION)`), besides Addons, Notifications and Trakt. A setting is in one place only; a new one goes to the page of its subject.

## Library server
- `LinkServer` (+ `CatalogCore`, `ServerCore`) speaks YtsTor's own protocol under `/yts`, direct play only. It does not
  imitate any other media server. `AurelApi` answers `/yts/k/<key>/aurel/api` as Aurel Server does, level 4
  (`radarr`/`sonarr` there mean the movie and show trackers); `ServerHost` is the Android side; `PlayerProvider` links
  Aurel Player on the same phone (checked by signature). The other way in is the Stremio addon (`LibraryAddon`).
- Ports 8097 and 7070 are only the first ones tried (`PortsCore`): Aurel Server uses them too, so the ports in use are `Config.linkPort`
  and `addonPort`. A player may ask to be let in (`v1/pair`, `PairDesk`); only the owner's tap on this phone allows it.
- The protocol's client is `Yts.kt` in AurelPlayer: change the two together and raise `LinkServer.PROTOCOL` when a call changes. Protocol 2 has pairing (`PairCore`): a player asks with `POST /yts/v1/pair`, the owner allows its six digits, and `GET /yts/v1/pair/<secret>` then gives the link's key. Nobody is let in without that tap.
  A list never opens files (`ServerDeck.known`); `ServerHost.warm` reads new ones in the background (`server/probes.json`).
- A node a player opens also carries `chapters` (MKV), `segments` (`PlaybackCore`) and `trickplay` (`SeekPictures`, made only while
  nobody watches; sheets under `v1/trickplay/<id>/<n>`). Aurel Player's `Yts.kt` reads them: change the two together.
- `SubtitleSources` / `SubtitleSourcesCore` are the subtitle addon inside the app (keys in `SecretStore`, installed from Addons or the
  site's `aurelio://addon/subtitles` link). Keep `SubtitleSourcesCoreTest` green.
- `OscomAccount` signs in to OpenSubtitles.com; the app's key is `BuildConfig.OSCOM_API_KEY` from the CI secret `OSCOM_API_KEY`
  (never in the repository). Without it the user types a key. Passwords and tokens stay in `SecretStore` and go only to opensubtitles.com.
- Subtitles kept per language are chosen by `SubtitleTimingCore` (Aurel Server's `SubtitleTiming`).
- Subtitles leave through `FileServe.subtitle` (`SubtitleText`: always UTF-8, srt to vtt when asked).
- Only loopback and home network addresses are answered. Keys, tokens and passwords never go to a log. Keep `ServerTest` green
  and AurelPlayer's `YtsTest`.

## Media
- `MediaEngine` owns Discover (`discover/*`) and the library (`library/*`), the request list
  and the 10 s ticker that watches `Downloader`. `DownloaderTest` runs a real torrent against a local seeder.
- Folders (`MediaFoldersCore`/`MediaDirs`, `MediaFolders`): four, each settable on its own: `Downloads/Movies`,
  `Downloads/Shows`, `Movies`, `Shows` (default under `AurelMedia`); the API names them under `/media`.
  A download's kind is decided before it starts (Discover: the title's type; Downloads tab: from the name).
- `LibraryIndex.scan` lists every video of the library folders: many in one folder, loose and nested ones. `Item.shared` names the
  folders that hold other titles too: those are never deleted, renamed or moved as a whole.
- `Finder` + `FoundCore` look through the whole phone (`found.json`; settings `find_*`). Only an exact name with a year, or an
  exact show with an episode number, joins the library by itself; the rest waits in `FoundActivity` and a notification. An IMDb number in the name, the folder or a .nfo beside it is believed; a movie without a year joins only when its length
  agrees too. `Stremio.match` asks TMDB, the addons that search, then `TitleListsCore`. Raise `Finder.RULES` when names are read better: what nobody knew is then asked about again. Found files
  are listed where they lie (`Item.found`) and never count as Aurelio's own, so cleanup leaves them alone.
- `Organizer.adopt` / `tidy` and `MediaEngine.arrange` ("Organize everything", `ArrangeUi`) bring titles in and sort them: video,
  `Subtitles/`, `Images/` (`Pictures`, with `Images/Actors`). Both are journaled as runs, so Imports can undo them. Look for
  subtitles with `LibraryIndex.places` / `companions`, never only beside the video. Keep `FinderTest` and `AdoptTest` green.
- `Organizer` + `OrganizerCore` file finished downloads into `Movies` and `Shows` with Jellyfin names; loose video files in
  `Movies` and `Shows` get their own title folder too, and movies or shows put straight into AurelMedia are filed like downloads
  (`MediaDirs.scanRoots`, `skippedIn`). `Library` looks up folders without an IMDb id and keeps what it
  found (`identified.json`); the title keeps its id, so watch history stays. Copies are size-checked before the download is deleted.
  Every run is journaled for undo; replaced files go to `.aurel-trash/<run>/` for 7 days.
- `SeriesTracker` + `SeriesCore` (series.json): monitored shows, Sonarr style. Every 30 min a show's episodes are read again (an
  aired, monitored, missing episode becomes wanted); a wanted episode is searched through the stream addons every 15 min until a
  release fits the user's settings; the engine tick (`MediaEngine.tick`) drives it on one background thread and fails downloads that
  stall or vanish (blocklist, next release). Rules are pure and tested in `SeriesCoreTest`; screens: `MonitoredActivity` (calendar, wanted,
  history, import) and `LibraryActivity`; the API is `series/*` in `MediaEngine.handle`.
- Nothing of a movie is downloaded before it can be had at home, by hand neither: `ReleaseCore.isOut` decides from the digital, disc and cinema dates,
  `MediaEngine.requireOut` guards `discover/quick` and `discover/download`, `MovieTracker` looks for it from that day on. Keep `ReleaseCoreTest` green.
- A movie series is a followed list like any other, with the address `collection:` (`CollectionCore`, `Collections`); Trakt's shelves and its
  Download list are in `TraktFeeds`, and the watchlist shelf is read whole (up to 100).
- What was watched is kept by IMDb number in `Seen` (seen.json, `SeenCore.kt`): Trakt's history (every list read page by page, `TraktCore.pages`) and what players and the user mark here, also of titles that are not in the library. As in Radarr / Sonarr, what is followed and was watched is unfollowed (`Seen.settle`, undone when unmarked) and nothing searches before Trakt was asked; following it again by hand (`again`) keeps it wanted. Posters carry the marks (`GridItem.followed` / `seen`), the title page marks watched and follows single episodes, `WatchesActivity` lists what was watched with the time left and the deletion log, and `MoveUi` brings other servers' titles into Aurelio's folders. The bell of the five main screens is `MobileUi.bellButton()`, the last button of the title row, scrolling away with it. The title page opens on the backdrop (`page(hero = true)`), has one main button, a row of bare marks with a word each (follow, watched, later, trailer), season tabs, and everything else behind the ⋮ button; no icons on plates. Keep `SeenCoreTest` green.
- "Delete what was watched" (`CleanupCore`, `Cleanup`; off until chosen): a file goes only when somebody finished that file the set days ago and
  nobody is part way through it or has it, its season or show as a favorite; never an Aurel Server file. Watching is known from Aurel Player
  only. Deleting unfollows the title or episode first. Keep `CleanupCoreTest` green.
- Videos that lack a subtitle wait in `SubtitleQueue` (a new file, or the search across the whole library).
- `Fresh` makes Discover's own shelves (address `aurel:`): new digital releases, new episodes, coming soon. `FollowUi` is the one way a title is added.
- `LibraryCore` + `library/overview`: the Library is one list of what is here and what is followed, with its next day; views All, Coming soon (by day), Following, Missing, In library. Sort (added, next, name without its article, year, rating; `library_reverse` turns it round) and one genre are `LibraryCore.show`; `summary` and `days` give Home its "Your library" card and week strip (`MainActivity`). Discover has a row of every genre (`DiscoverCore.genreChoices`). Keep `LibraryCoreTest` and `DiscoverShelvesTest` green.
- Fake torrents (`FakeCore`): programs, screen savers, scripts, decoy readme videos and sizes that cannot be are never listed or taken; when the files of a
  running torrent show it is one, `MediaEngine.unmask` removes it, blocks it and looks for the next. Keep `FakeCoreTest` green.
- Which release is taken is one thing, `PickCore.Choice` (resolutions, codecs, release groups and sites in the user's order, wait,
  smallest / preferred / largest size per resolution, repaired first, upgrade goal): one for movies and one for shows (`Config.choice`, prefs `pick_movie` / `pick_series`), and a monitored title may have its own
  (`pick` in its state). `StremioCore.rank` orders, `SeriesCore.refusal` says why not, `Tracker.grab` waits for better (`holdAt`, `holdUntil`;
  a search by hand sets `rush` and does not wait, one from a player is `patient`). `PickEditor` is its only screen part, used by the settings
  and by a title. The settings of 1.1.2 and older are read by `PickCore.fromOld` / `withOld`. Keep `PickCoreTest` green.
- Whole seasons: `MediaNameCore.pack` reads from a name which seasons and episodes a torrent holds, `SeriesCore.packSeasons` says when a
  season is taken as one (finished, three or more missing). The season is asked for before its episodes, which wait while its answer is open
  (`SeriesTracker.waitsForPack`). Once the torrent has its files, `MediaEngine.chooseFiles` keeps what is wanted (`eps`, `idx` in the request) and
  hands the rest back. The size of a season is judged per episode.
- Built-in addons are `Stremio.DEFAULTS` (Cinemeta, OpenSubtitles, Torrentio with nothing filtered, Streaming Catalogs, Anime Kitsu, Nami Catalogs); each is offered once (`.addons-seeded`). Anime (`AnimeCore`) has its own Discover tab; anime shows take the shows' choice with their own teams and sites (`pick_anime`; anime movies follow the movie choice), and absolute episode numbers are mapped into their season. Manual search sorting and filtering is `ReleaseViewCore` / `ReleaseFilters`; the languages of a release come from `LanguageCore` (keep `LanguageCoreTest` green). Keep `AnimeCoreTest` and `ReleaseViewCoreTest` green.
- Sorting profiles (`ProfileCore`, chosen per title: `Config.profileOf` / `withProfile`, editor `ProfileUi`) are laid over the quality settings for manual search, quick download and the tracker alike; when nothing fits, `discover/quick` answers `near` and the title page lists the closest releases. Notifications: `MediaNotices` records every notice in the app's list (`NoticeCore` / `Notices`, shown by `NotificationsActivity`) and posts it to the phone only if its group is switched on; the sign-in request is outside both. A name only claims a sound (addon flags mix in subtitle languages, "Optional ... Audio" is not in the video): `TrackCore` reads the file's own audio tracks from the first pieces (`Downloader.peek`, `MediaEngine.listen`), and an app-chosen release without a wanted one is blocked and replaced. Keep `ProfileCoreTest`, `NoticeCoreTest`, `LanguageCoreTest` and `TrackCoreTest` green.
- Downloads step back while another device plays a video from here (`StreamCore`; `FileServe.serve` reports what it sends, `Downloader.tick` caps both engines, setting `downloads_yield`). What the phone plays itself does not count, except when Aurel Player casts it on and says so with `X-Aurel-Screen`. The usual speed is not measured meanwhile.
- While a film plays nothing may read the library: `LinkServer` answers `file`, `node`, `state` and `sub` from the last catalog, and only `library` (or an id it does not know) reads anew. List many files' neighbours with `LibraryIndex.Beside`, one reading per folder. Phone storage is slow, and the film comes from it.
- A few episodes at a time (`AheadCore`; state `ahead` of a show in series.json, `SeriesTracker.apart` / `step` / `later`): a season that is too large (`MediaEngine.tooLarge`: a third of the free space, or a day at the measured speed) or that nobody has as asked is never fetched whole without the user's yes (`whole`). Its episodes come one by one, or only the next 1 to 5, each watched one bringing another. Watched ones go through the same `Cleanup` (`cfg.cleanAhead`: after a day, or `makeRoom` when the next needs it; only what was finished since the show came that way). `discover/quick` and `discover/download` answer `apart` or `large` then. Keep `AheadCoreTest` and `CleanupCoreTest` green.
- `Updater` updates the app itself from this repository's releases; `UpdateJobService` (JobScheduler, every 6 h on the network the user chose)
  runs `Updater.autoDownload`: it stages the verified APK in `files/updates/` and notifies; installing always needs the user's confirmation.
- `DownloadsCore` (links, states, rates, filters; pure) and `DownloadHub` (`MediaEngine.downloads`): the download manager
  over `Downloader`. Screens: `DownloadsActivity` (list, add, limits),
  `DownloadActivity` (one download). All hub calls block: run them off the UI thread.
- `MediaNameCore` is checked against `ParserCorpusTest` (about 1,000 names from Sonarr's and GuessIt's tests, in
  `src/test/resources/corpus`); keep its pass rate from dropping.
- `LibraryAddon` (port 7070) is two Stremio addons for the home network, and they stay two: the library (`/<key>/…`, files of this phone with lists and
  details) and online (`/<key>/online/…`, streams and subtitles only, for the titles of any catalog addon). `/<key>/as-<app>/` says which app an address
  was given to. Its key is a secret: never log it. What it serves comes from `AddonHost` (the `AddonDeck`); keep `LibraryAddonTest` green.
  A stream has "description" and never "title" too, or Stremio refuses it. Ids of other lists (kitsu, tmdb…) become IMDb ids in `AddonDeck.known`.
- `TorrServer` (GPL-3.0, github.com/YouROK/TorrServer) sends a torrent on as a plain video while it arrives. Android 10+ runs it through
  `/system/bin/linker64`. It numbers files by name, not as the torrent does: pick by file name or episode. Change the version, size and SHA-256 together.
  `OnlineTorrents` does the same inside the app when TorrServer is not there, in a session apart from `Downloader`.
  `FoundSubtitles` finds, checks and shifts subtitles for those apps within a time the user sets (`SubtitleTimingCore`).
- `Players` counts which app plays (Android's answer to the chooser, the address's tag, or the User-Agent), and `WatchCore` tells from the bytes a player
  asks for how far it is. Titles are never stored with a player, and the usage report names known players only (`AppsCore.report`).

## Checks
- `./gradlew testDebugUnitTest lintDebug`.
- Releases are `debug-<version>`, signed with the debug key in the repository. A push to `main` publishes the version in
  `build.gradle.kts`; a push to another branch publishes it only when it is a beta number (1.1.21).
