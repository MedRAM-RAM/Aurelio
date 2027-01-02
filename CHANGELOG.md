# Aurelio 1.1.9 | Android 9+ · ARM64

- Fixed: episodes did not start, or started very late, in Aurel Player. Opening one waited for a site with the intro times, several times in a row. Episodes now open as fast as movies, and posters no longer hold up the list.
- Settings have a new order: four groups, one page per subject and nothing in two places. Playback, Automatic search, Videos on this phone, Recognizing titles, Delete what was watched, App lock and Backup each have their own page. Organize everything is in the Library's menu.
- Videos on this phone is redrawn: what to confirm, what is unknown and what was added are apart, with posters, the season and episode, and a search to correct a title.
- Many more titles are recognized: Arabic file names ("الموسم الثاني الحلقة 5"), names in other languages, an IMDb number in the name, the folder or a .nfo file, and movies without a year by their length. What was unknown before is looked up again after the update.
- New: public title lists (Radarr, Sonarr, TVmaze, IMDb) help where no addon knows a name, or none can be reached. They can be switched off under Recognizing titles. New built-in addon: Nami Catalogs, for anime.
- Aurelio finds movies and shows in any folder of the phone and adds them to the library, and can organize them into folders of their own with subtitles and pictures.
- Watch online is on the page of a show too, for the next episode. Another episode than the one you chose never plays any more, and anime that is numbered through is found in its torrent.
- Watching a torrent online goes through TorrServer, which needs little space. Aurelio downloads it (66 MB) once watching online is switched on.
- Adding addons works in more cases, and when one can't be added the reason is shown. Paste a link to a list (.json) to add several at once.
- Copy your whole setup (addons, their settings, keys and passwords) as one code and paste it on another phone, under Settings, Backup and moving.
- Quality has a "Custom" choice that keeps your own settings while you try the others.
- Fixed: a show could lose the choice of its episodes when an addon answered without them. A followed list that could not be read is tried again after half an hour instead of twelve.
- Fixed: a backup left out some settings, such as digital release dates and beta updates.
- A calmer look: fewer boxes, clearer progress bars, and the coming days in one line.
- Subtitle search in Aurel Player names the release each subtitle was made for.

# Aurelio 1.1.85 | Android 9+ · ARM64

- When addons can't be added, they are now listed one per line in a panel, each with the real reason, instead of one long message over the screen.
- Pasting a setup code has its own panel, apart from adding an addon.

# Aurelio 1.1.84 | Android 9+ · ARM64

- Adding addons works in more cases: slow hosts such as Comet and MediaFusion no longer time out, and a settings-page link, a link without https:// or a whole pasted message are accepted.
- When an addon can't be added, the message now says why.
- New: paste a link to an addon list (.json) and choose several addons at once. "Aurel addon list" is one tap away.
- New: copy your whole setup (addons, their settings, keys and passwords) as one code and paste it on another phone.
- Quality has a "Custom" choice that keeps your own settings while you try the others.
- Addons list: long descriptions are shortened.

# Aurelio 1.1.83 | Android 9+ · ARM64

- Home: the coming days stand in one line without boxes; a day with something on it is bright, the others faint.
- Home: Search missing, Wanted and History sit side by side and fit the screen.
- Progress bars and rings are redrawn: no dot at their end, and a little space between what is done and what is left.
- Fewer boxes: settings, downloads and lists now stand on the page itself.
- Subtitle search in Aurel Player now names the release each subtitle was made for, with downloads, rating and format where the service tells them (the details need Aurel Player 3.0.5).

# Aurelio 1.1.82 | Android 9+ · ARM64

- Aurelio now finds movies and shows anywhere on the phone: in Download, Telegram or any other folder, many in one folder, loose files and folders inside folders. Those in Aurel Server's folders are picked up too.
- Settings, "Library and folders": search automatically, ask before adding, or only when you tap the button. Choose how often, and whether found files stay in place or move to Aurelio.
- "Found on your phone": what Aurelio is sure of goes into the library and on the home screen. For the rest it asks. Say yes, correct it, or ignore it.
- Notifications tell you what was added and what needs your confirmation, with a button that adds all. A long move shows its progress there.
- "Organize everything" brings titles into Aurelio's folder, each with its own folder, a Subtitles folder and an Images folder. Moves of found files and the sorting of subtitles and images can be undone from Imports.
- Posters, backdrops, logos and actor photos can be saved with each title.
- Two more addons come with the app, TMDB and Cinemeta Live. They recognise more names, Arabic ones included, and title pages now show the actors with their photos.
- If your player does not find subtitles in the new Subtitles folder, set Layout to "Everything beside the video".
- Fixed: a title that could not be looked up without internet was not tried again for a week.

# Aurelio 1.1.81 | Android 9+ · ARM64

- Watch online: torrents now play through TorrServer. It is not part of the app: Aurelio downloads it (66 MB) once watching online is switched on, and checks it before running it. Settings, "Stremio, Nuvio and others" shows the download, lets you remove it or go back to the built-in engine.
- Until it is downloaded, or if it cannot start, the built-in engine plays.
- The service log now says which engine played a video and why one could not.

# Aurelio 1.1.8 | Android 9+ · ARM64

- Stremio, Nuvio and others: the link to these apps is new, with its own page in Settings. It holds two separate addons, one for your library and one for watching online, so the two never mix. Remove the old Aurelio addon there and add the new address.
- Fixed: a title from the Aurelio lists opened an empty page that said no addon has its details. The library addon now gives the details, all episodes and the files itself.
- Watch online, behind a switch: open any title from Cinemeta or another catalog addon, anime lists included, and play what the sources in Aurelio have for it, in the order of your quality settings. Torrents can go through the phone as a plain video or stay with the app.
- Watch online is also on every title and episode page in Aurelio, in the player you pick.
- Subtitles in these apps come from all your subtitle addons and services, and are synchronised by themselves. Choose how many are shown per language, how many are checked, how long to wait, what to hide and how to treat those for the hearing impaired.
- Aurelio knows which player is watching and how far it is. Watched titles and Trakt follow, and a list shows the players you use.
- Aurelio Subtitles: a subtitle addon inside the app with SubDL, SubSource, Wyzie and OpenSubtitles.com, which takes your user name and password. Each key has a Test button.
- Library subtitles: every language is filled up to the number you choose, with the timing checked. Subtitle search also works inside Aurel Player.
- Aurel Player can skip intros, recaps and credits, and show small pictures while seeking (needs Aurel Player 3.0.4).
- A new title page with seasons as tabs. Watched and followed titles are marked everywhere, and a new screen lists what you watched and what was deleted.
- Trakt: history both ways, live "watching now" and lists. Titles you watched are no longer downloaded again.
- Move movies and shows from other folders into Aurelio's main folder, and delete those of Aurel Server from here.
- Opening the app always starts the server, and it asks once to be left out of battery optimisation.

# Aurelio 1.1.72 | Android 9+ · ARM64

- Watch in Stremio: a button on every title, and in each episode's menu, opens it in Stremio or Nuvio, where it plays from the addons installed there.
- Addons: "Add to Stremio" installs an https addon in Stremio or Nuvio.

# Aurelio 1.1.71 | Android 9+ · ARM64

- OpenSubtitles.com: signing in with your user name and password is enough; the app now brings its own key.

# Aurelio 1.1.70 | Android 9+ · ARM64

- OpenSubtitles.com: sign in with your user name and password in Addons > Aurelio Subtitles. Downloads then count on your own account.

# Aurelio 1.1.69 | Android 9+ · ARM64

- The Test button under an API key now shows its answer under the field; it was hidden behind the sheet.
- The SubSource "Get a key" button opens your profile page, where the key is.
- OpenSubtitles.com: the key test asks for a real subtitle (it uses one of the day's downloads), and the app names itself as the service asks.

# Aurelio 1.1.68 | Android 9+ · ARM64

- Subtitles: every wanted language is now filled up to the number you chose, for new files and for the ones already in the library (Settings > Find subtitles). Those whose timing cannot be confirmed come after the confirmed ones.
- Subtitle search inside Aurel Player now works with this server (needs Aurel Player 3.0.35 or newer).
- Every API key field has a link to get the key, short steps and a Test button.

# Aurelio 1.1.67 | Android 9+ · ARM64

- Aurelio Subtitles: a subtitle addon inside the app, with SubDL, SubSource, Wyzie and OpenSubtitles.com. Install it in Addons with your own keys; nothing else to set up on the phone.

# Aurelio 1.1.66 | Android 9+ · ARM64

- Subtitles: choose how many to keep per language (1 to 5), and let the app check their timing. It keeps the ones that agree with each other or with the video's own subtitle, and fixes a constant delay. This works with every subtitle addon.
- Subtitles: a switch for finding them by itself.
- Addons, Playback: skip intros, recaps and credits in Aurel Player. Times come from IntroDB; named chapters in the file work too.
- Addons, Playback: small pictures while seeking, made while nobody is watching.
- Aurel Player needs version 3.0.34 to use the skip times, chapters and pictures.

# Aurelio 1.1.65 | Android 9+ · ARM64

- A new title page: the artwork at the top, one main button, follow, watched and watch later in one quiet row, and seasons as tabs. Everything else is under the ⋮ button.
- Episodes are a clean list with one follow mark each; tap an episode for its options.
- The notifications button now sits in the top bar with the other buttons and scrolls away with it.
- Fewer buttons on Overview and Library: the service log and the calendar moved into their ⋮ menus.
- Poster marks are drawn straight on the picture: bookmark for followed, check on a dimmed poster for watched.

# Aurelio 1.1.64 | Android 9+ · ARM64

- Titles you watched are no longer downloaded again: the whole Trakt history is now read (only its first 100 entries were), and watched movies and episodes stop being followed. Follow one again to get it anyway.
- Watched and followed titles are marked on posters, on title pages and on episodes. Mark any movie or episode as watched, and follow or unfollow single episodes, also ones not in your library.
- New "Watched and deleted" screen (Library menu and cleanup settings): what you watched, how long each file is still kept and why, and what was deleted.
- Move movies and shows from other folders, such as Aurel Server's, into Aurelio's main folder, one or all at once.
- The notifications button now stays at the top corner on every main screen, with a clearer new-notice dot.

# Aurelio 1.1.63 | Android 9+ · ARM64

- Movies, shows and episodes from Aurel Server's folders can now be deleted from Aurelio. Automatic cleanup still leaves them alone.

# Aurelio 1.1.62 | Android 9+ · ARM64

- Trakt now has everything it has in Aurel Server: watched history both ways (with "Sync now"), live "watching now" for what players play from your library, a "watched after" percentage, and lists (watchlist, your lists, liked lists, trending, popular and more) with filters, schedule, preview and log.

# Aurelio 1.1.61 | Android 9+ · ARM64

- Trakt sign-in fixed. The redirect address is now aurelio://trakt (it was shared with Aurel Server): add it to your Trakt application, then connect again.
- Fixed Trakt signing out by itself when two parts of the app renewed the sign-in at once.
- "Create a Trakt application" opens Trakt's current page.
- Opening the app now always starts the server.
- Movies and shows that Aurel Server keeps in other folders of its Jellyfin libraries now show up too (needs Aurel Server 5.6.51 or newer).
- The app asks once to be left out of battery optimisation, so the server keeps running in the background.

# Aurelio 1.1.6 | Android 9+ · ARM64

- Home: a week strip under "Coming up". Days with a release have a dot; tap a day to see only what comes out then, tap it again for everything. The posters show the episode or kind and the day.
- Home: a "Your library" card with your movies, shows, episodes, what is missing and what comes out this week. Tap it to open the Library.
- Home: shortcuts to look for everything missing, Wanted, History and Discover. The "Downloading now" header says how many there are when more than three are running.
- Library: sort by best rated, reverse any order, and show only one genre (the chip on top clears it). Names sort without "The", "A" or "An".
- Library: "Look for everything missing" in the menu searches for all missing movies and episodes at once.
- Discover: a row of every genre at the top of Movies, Shows and Anime. One tap opens that genre in full.
- Fixed: playing a video on a TV kept stopping to load. Every ten seconds the whole library was read again from the storage the video is sent from; a long show made this take many seconds. It is no longer read while a video plays.
- The library opens faster on the TV, above all with shows of many episodes.
- Downloads slow down while a TV or another device plays a video from this phone, so they no longer take the Wi-Fi the video needs. Full speed returns a minute after it ends.
- The Downloads screen says when this happens. It can be switched off in Settings, Downloads: "Slow down while someone watches".
- A season too large for the phone no longer downloads without asking. Too large means more than a third of the free space, or more than a day at your usual speed, which the app now measures. Until the speed is known, anything over 10 GB counts.
- When no season release fits, or it is too large, its episodes are searched one by one. If these are too much as well, only the next 1 to 5 download, and another follows each one you watch. A notification says what was done and why.
- How many are kept ready depends on free space, episode size and your speed.
- The title's page shows how the show stands, with "Download the rest now" and "Continue from this episode". You can also choose "A few episodes at a time" for any season.
- Picking a large season by hand first shows its size, the free space and the time it needs.
- Delete watched: for these shows a watched episode is deleted after a day, or sooner when the next one needs the room. Favorites and episodes stopped part way stay. It can be switched off in Settings, Library.
- Episodes can be marked as watched, and players opened from the app that report where they stopped (such as VLC and MX Player) do it by themselves.
- Fixed: a release with only Japanese and English sound could pass as a French dub, because subtitle flags and audio offered as a separate download were read as its sound.
- The sound is now checked in the video file itself (MKV and MP4): once the start of a download arrives, its audio tracks are read. This applies to titles whose sorting profile asks for a dub.
- When the wanted sound is not there, a release the app chose is removed and another one is looked for. One you picked yourself stays, and you are told what it holds.
- Releases that name the wanted sound now go before ones that only may have it.
- French releases marked MULTi are recognised as having French sound.
- Sorting profiles: your own wishes, such as a French dub with English subtitles, a highest resolution, a largest size or a minimum number of seeders. Choose one on a title's page; make and change them there or in Settings.
- Download best takes the best release that fits the title's profile. When none does, the releases there are show at once, nearest first, each with what it lacks.
- Notifications: a new section, opened by the bell on Home, keeps what happened: downloads, filing, problems, searches with no match and cleanups.
- Choose which kinds of news your phone tells you, or turn phone notifications off and read them in the app.
- Searching one movie or episode now answers right away instead of waiting its turn.

# Aurelio 1.1.56 | Android 9+ · ARM64

- Home: a week strip under "Coming up". Days with a release have a dot; tap a day to see only what comes out then, tap it again for everything. The posters show the episode or kind and the day.
- Home: a "Your library" card with your movies, shows, episodes, what is missing and what comes out this week. Tap it to open the Library.
- Home: shortcuts to look for everything missing, Wanted, History and Discover. The "Downloading now" header says how many there are when more than three are running.
- Library: sort by best rated, reverse any order, and show only one genre (the chip on top clears it). Names sort without "The", "A" or "An".
- Library: "Look for everything missing" in the menu searches for all missing movies and episodes at once.
- Discover: a row of every genre at the top of Movies, Shows and Anime. One tap opens that genre in full.

# Aurelio 1.1.55 | Android 9+ · ARM64

- Fixed: playing a video on a TV kept stopping to load. Every ten seconds the whole library was read again from the storage the video is sent from; a long show made this take many seconds. It is no longer read while a video plays.
- The library opens faster on the TV, above all with shows of many episodes.

# Aurelio 1.1.54 | Android 9+ · ARM64

- Downloads slow down while a TV or another device plays a video from this phone, so they no longer take the Wi-Fi the video needs. Full speed returns a minute after it ends.
- The Downloads screen says when this happens. It can be switched off in Settings, Downloads: "Slow down while someone watches".

# Aurelio 1.1.53 | Android 9+ · ARM64

- A season too large for the phone no longer downloads without asking. Too large means more than a third of the free space, or more than a day at your usual speed, which the app now measures. Until the speed is known, anything over 10 GB counts.
- When no season release fits, or it is too large, its episodes are searched one by one. If these are too much as well, only the next 1 to 5 download, and another follows each one you watch. A notification says what was done and why.
- How many are kept ready depends on free space, episode size and your speed.
- The title's page shows how the show stands, with "Download the rest now" and "Continue from this episode". You can also choose "A few episodes at a time" for any season.
- Picking a large season by hand first shows its size, the free space and the time it needs.
- Delete watched: for these shows a watched episode is deleted after a day, or sooner when the next one needs the room. Favorites and episodes stopped part way stay. It can be switched off in Settings, Library.
- Episodes can be marked as watched, and players opened from the app that report where they stopped (such as VLC and MX Player) do it by themselves.

# Aurelio 1.1.52 | Android 9+ · ARM64

- Fixed: a release with only Japanese and English sound could pass as a French dub, because subtitle flags and audio offered as a separate download were read as its sound.
- The sound is now checked in the video file itself (MKV and MP4): once the start of a download arrives, its audio tracks are read. This applies to titles whose sorting profile asks for a dub.
- When the wanted sound is not there, a release the app chose is removed and another one is looked for. One you picked yourself stays, and you are told what it holds.
- Releases that name the wanted sound now go before ones that only may have it.
- French releases marked MULTi are recognised as having French sound.

# Aurelio 1.1.51 | Android 9+ · ARM64

- Sorting profiles: your own wishes, such as a French dub with English subtitles, a highest resolution, a largest size or a minimum number of seeders. Choose one on a title's page; make and change them there or in Settings.
- Download best takes the best release that fits the title's profile. When none does, the releases there are show at once, nearest first, each with what it lacks.
- Notifications: a new section, opened by the bell on Home, keeps what happened: downloads, filing, problems, searches with no match and cleanups.
- Choose which kinds of news your phone tells you, or turn phone notifications off and read them in the app.
- Searching one movie or episode now answers right away instead of waiting its turn.

# Aurelio 1.1.5 | Android 9+ · ARM64

- Anime has its own tab in Discover: trending, airing now, most popular and top rated, and search also finds anime by its Japanese name. The anime teams and sites are chosen in the Shows quality settings.
- Manual search can be sorted and filtered by quality, size, codec, source, team, site, subtitles, dubbed languages, HDR and add-on, from what the results hold.
- Movie series: a movie's page names the series it belongs to, and one tap follows all of it, including movies released later.
- Your Trakt watchlist is now a shelf in Discover, and can be followed so that what you add to it is downloaded.
- Delete what was watched: choose after how many days finished movies and episodes are removed. Off unless you turn it on.
- Find missing subtitles across the whole library, from Subtitles settings.
- Share your opinion from inside the app, beside Ko-fi at the top of Settings, with a smaller start and stop button.
- New Home icon, a clean bottom bar, and anonymous usage statistics with a switch in Settings.
- Fixed: an anime episode numbered from the first one could be filed under the wrong episode and then downloaded again.

# Aurelio 1.1.43 | Android 9+ · ARM64

- Manual search: choosing Audio or Subtitles now lists the languages found in the results, such as Arabic, English or Hindi, and shows only the releases that have the one you pick.
- Anime settings are now part of the Shows tab: only the anime teams and sites are chosen apart, and quality, codec and size follow your shows.

# Aurelio 1.1.42 | Android 9+ · ARM64

- Anime has its own tab in Discover: trending, airing now, most popular and top rated, and search also finds anime by its Japanese name. The Anime Kitsu add-on that brings them is added to your add-ons.
- Quality settings have an Anime tab with its own choice of releases: every anime team is listed, with any new one your searches turn up. Anime shows follow it.
- Manual search can be sorted and filtered by quality, size, codec, source, team, site, subtitles, dub, language, HDR and add-on, from what the results hold.
- Fixed: an anime episode numbered from the first one (such as "1085") could be filed under the wrong episode and then downloaded again.

# Aurelio 1.1.41 | Android 9+ · ARM64

- Share your opinion: send a suggestion or a problem from inside the app, at the top of Settings, beside Ko-fi.
- The start and stop button is smaller and now sits at the top of Settings. A stopped server still starts from the ring on Home.
- The Home icon in the bottom bar looks like the Aurelio mark, and the fade above the bar is gone.
- Anonymous usage statistics (phone model, app version, features in use; no titles, files or addresses), with a switch in Settings.

# Aurelio 1.1.4 | Android 9+ · ARM64

- Aurelio now finds the files Aurel Server keeps on the same phone (AurelServerMedia/Movies and /TV, on any storage) and adds them to its library on its own.
- Those files stay with Aurel Server: Aurelio plays them but does not rename or delete them, and does not download them again.

# Aurelio 1.1.37 | Android 9+ · ARM64

- New Aurelio icon: a turquoise house with a lens, also in the notification bar and in Android's themed icons.

# Aurelio 1.1.36 | Android 9+ · ARM64

- The app is now called Aurelio, with a new app id (`com.medram.aurelio`) and the same signing key as Aurel Server.
- It installs beside YtsTor 1.1.3 and older, and does not update them. Your settings and library stay in YtsTor until you set Aurelio up again.
- Aurel Player finds Aurelio after its next update.
- Movies and shows you put straight into the AurelMedia folder are now found by themselves and added to the library, just like your downloads.
- Includes everything from the 1.1.31 to 1.1.35 test versions: seasons as one download, the new look and home screen, the organised Library, fake torrents avoided, and downloads that move on when nobody shares them.

# YtsTor 1.1.35 | Android 9+ · ARM64

- A download that nobody shares no longer waits for hours: after about five minutes Aurel moves on to the next best release by itself. The one left behind may be tried again a day later.
- Every tracker of a torrent is asked, not only the first one that answers, and again every two minutes while nobody is connected. More torrents find somebody to download from, and sooner.
- Between releases of the same resolution, one that few people share now goes behind one that many share, so raising "Minimum seeders" by hand should rarely be needed.
- A download's page says when nobody is sharing it, and has a "Try another release" button.
- The one-tap download also skips releases that failed before, and is replaced when the one it chose does not work.

# YtsTor 1.1.34 | Android 9+ · ARM64

- Much lighter: scrolling, opening pages and switching between screens no longer stutter. The app is now an optimised build, long lists only draw what is near the screen, and the moving lights rest while you scroll.
- Movies are not downloaded before their digital release. Follow one that is still in cinemas and it is downloaded by itself on the day it comes out.
- The Library is one organised list of what you have and what you follow: what is missing, how much of each show is here, and the next episode or digital release with its date.
- Library: "Coming soon" sorts everything by day, from today to dates not announced yet. Show titles as lines or as posters, and long press for search, pause, stop or details.
- Discover: new shelves for the latest digital releases, new episodes and what is coming soon, with the date of each. Its icon is now a compass.
- A plus on every poster follows a title at once, with undo. For a show choose all episodes, only new ones, the latest season, or pick the seasons.
- Fake torrents are found and avoided: programs, screen savers, scripts, decoy videos and sizes that cannot be true. One that hides them until it is running is removed, blocked and replaced.
- A title's page shows its cinema and digital dates, seasons as buttons with how much of each you have, and what you can do with it before the cast.
- Settings is back in the main bar. Adding a download moved to the Downloads page.
- Progress is shown by arcs and smooth lines in place of the clock ticks.
- New built-in addon with the lists of Netflix, HBO Max, Disney+, Prime Video and Apple TV+.

# YtsTor 1.1.33 | Android 9+ · ARM64

- A completely new look: moving lights behind the pages, dials and lines made of fine ticks, and pages that open out of what you tap and close back into it.
- Ten looks to choose from in Settings, each in dark and light, or as the phone is set. All motion can be switched off.
- New home screen: one large dial for the server, what is being downloaded right now, what is new in the library, what is coming up, and battery, temperature, processor and memory at a glance.
- New main bar with a plus button in the middle: add a download from any main screen. A link you copied is filled in by itself.
- Downloads: speed over the last minutes, clean titles with the quality under them, and groups for downloading, failed, waiting, paused and done.
- Downloads: long press to select several and pause, resume, start now or remove them together. Swipe a finished one away, with undo.
- Downloads: pause or resume all and change the speed limit with one tap, search, sort and filter, and a warning before the space runs out.
- A download's own page shows its progress on a dial, its speed over time, and its files, trackers and queue place as before.
- Discover: large pictures of the best titles, shelves for popular, new, Trakt and your favourite genres, and titles like the ones you have.
- Discover: every shelf opens as an endless wall you can narrow down by genre, rating and years, and sort. "Surprise me" picks one for you.
- Discover: long press a title to download it, monitor it or save it for later. Choose the poster size, and hide what you already have.
- A title's page shows more like it.

# YtsTor 1.1.32 | Android 9+ · ARM64

- A whole season in one download is now named after the season, not after one of its episodes. A download already in the list gets its proper name too.
- The speed line under a download reads in the right order in Arabic, with the time left and the number of connections translated.

# YtsTor 1.1.31 | Android 9+ · ARM64

- A season that has finished airing now comes as one download. Before, the app often didn't recognise the season among the results or found it too thinly shared, and started its episodes one by one, two at a time.
- Only the episodes you lack are taken from it. An episode that was crawling by itself comes with the season instead, and one the season doesn't have is looked for on its own.
- A download that never begins is replaced after 20 minutes while others are moving, and one that only trickles no longer counts as moving.
- Prefer the release groups and torrent sites you like, in your order. YTS goes first for movies and MeGusta for shows, and you can add any other name.
- Set the smallest, the preferred and the largest size on one slider, for each resolution.
- Torrentio is added as a source, with nothing filtered: your settings decide what is taken. You can remove it under Addons.
- The options for whole seasons are now in the Shows tab only.
- New ways to follow a show: recent and new episodes, the latest season, or the first episode only.
- A title you stop monitoring is no longer added again by the list it came from.
- Your earlier size limit is kept as the largest size.

# YtsTor 1.1.3 | Android 9+ · ARM64

- Choose which releases are taken by putting them in your own order: 4K, 1080p, 720p and 480p, first choice on top. What you leave out is never downloaded on its own.
- Codecs can be ordered too: H.265, AV1, H.264 and others.
- Wait for better: when only a lesser release is out, the app can hold on for your first choice, from 30 minutes to a week, and then takes the best there is. "Search now" takes it at once.
- Movies and shows each have their own choice, and any title you monitor can have its own.
- "Quality and search" is redesigned: three ready-made choices, rows you drag into order, and an example that shows what your settings would take and why.
- Repaired releases (REPACK, PROPER) go first, and a release hardly anyone shares goes behind the others.
- When nothing fits, the app says why, and the list of releases shows it for each one.
- Your earlier limits and codec setting are kept.

# YtsTor 1.1.21 | Android 9+ · ARM64

- Choose which releases are taken by putting them in your own order: 4K, 1080p, 720p and 480p, first choice on top. What you leave out is never downloaded on its own.
- Codecs can be ordered too: H.265, AV1, H.264 and others.
- Wait for better: when only a lesser release is out, the app can hold on for your first choice, from 30 minutes to a week, and then takes the best there is. "Search now" takes it at once.
- Movies and shows each have their own choice, and any title you monitor can have its own.
- "Quality and search" is redesigned: three ready-made choices, rows you drag into order, and an example that shows what your settings would take and why.
- Repaired releases (REPACK, PROPER) go first, and a release hardly anyone shares goes behind the others.
- When nothing fits, the app says why, and the list of releases shows it for each one.
- Your earlier limits and codec setting are kept.

# YtsTor 1.1.2 | Android 9+ · ARM64

- The app no longer freezes while it is looking for an update.
- The details of the videos in your library are read in the background again, so players get them sooner.
- A line under the title shows a new version, its download with the percentage, and an Install button. "What's new" can be read before downloading.
- App updates has new choices: beta builds, how often to check, and stopping updates.
- Aurel Player signs in with one tap: it shows this server by its name, and a request appears here for you to allow. Needs Aurel Player 3.0.31 (beta) or newer.
- "Watch on other devices" is redesigned: the server's name and address, a connection check, and a sign-in link to copy or share for each account.
- Works beside Aurel Server on the same phone: YtsTor takes free ports by itself and shows the ones in use.
- The Stremio addon gives streams again for titles that YtsTor identified by itself, works with web and TV apps, and opens in Stremio with one tap.
- Players keep finding the server after the Wi-Fi changes.

# YtsTor 1.1.12 | Android 9+ · ARM64

- The update system now works like the one in Aurel Player: a line under the title shows a new version, its download with the percentage, and an Install button. It can be cancelled and goes on from where it stopped.
- "What's new" can be read before downloading, and is shown once after an update.
- App updates has new choices: beta builds, how often to check, and stopping updates.
- New versions are now found, downloaded and installed from inside the app. Install this one by hand over the earlier debug version; the next ones arrive by themselves.

# YtsTor 1.1.11 | Android 9+ · ARM64

- Aurel Player signs in with one tap: it shows this server by its name, and a request appears here for you to allow. Needs Aurel Player 3.0.31.
- "Watch on other devices" is redesigned: open Aurel Player already signed in, the server's name and address, a connection check, and a sign-in link to copy or share for each account.
- Works beside Aurel Server on the same phone: YtsTor takes free ports by itself and shows the ones in use.
- Players keep finding the server after the Wi-Fi changes.
- The Stremio addon gives streams again for titles that YtsTor identified by itself, and answers the way web and TV apps ask.
- The Stremio addon can be opened in Stremio on this phone with one tap, and has a separate address for other devices.

# YtsTor 1.1.1 | Android 9+ · ARM64

- In-app updates download over several connections, show how much is left, can be cancelled, and go on from where they stopped.
- YtsTor no longer imitates Jellyfin: Jellyfin apps and older Aurel Player versions no longer connect. Use Aurel Player 3.0.3 or newer, or the Stremio addon.
- Aurel Player connects over YtsTor's own protocol: found on the home network, one tap on the same phone, a link, or a name and password.
- Only port 8097 is used for the library server. Changing a password also makes a new sign-in link.
- Arabic subtitles saved in older encodings are readable, and ASS/SSA subtitle files are listed.
- Episodes are in the right order, and a show split over several folders is one show.
- Monitored titles you already have are not downloaded again, and a torrent without peers no longer holds up the queue.
- Downloads run again after the server is restarted, and accounts and watch history survive a power loss.

# YtsTor 1.1.03 | Android 9+ · ARM64

- YtsTor no longer imitates Jellyfin: Jellyfin apps and older Aurel Player versions no longer connect. Update Aurel Player to 3.0.27.
- Aurel Player connects over YtsTor's own protocol: found on the home network, one tap on the same phone, a link, or a name and password.
- Other apps watch through the Stremio addon.
- Only port 8097 is used for the library server, so port 8096 is left free.
- Changing a password also makes a new sign-in link.

# YtsTor 1.1.02 | Android 9+ · ARM64

- More Jellyfin apps work with the library server: it also answers the older addresses many of them use.
- Arabic subtitles saved in older encodings are readable, and ASS/SSA subtitle files are listed.
- "Show 10.srt" is no longer taken as a subtitle of "Show 1".
- Episodes are in the right order (2 before 10), and new episodes get their names.
- A person's page shows only that person's titles.
- Large libraries open faster: each file is read once and remembered.
- A show split over several folders ("Show S01", "Show S02") is one show.
- Monitored titles you already have in the library are found and not downloaded again.
- A torrent without peers no longer holds up the rest of the queue.
- Downloads run again after the server is restarted.
- .torrent links that redirect from http to https work.
- Accounts and watch history survive a power loss.
- The library server recovers when the phone runs short of open files.
- Files with % in their name play through the Stremio library addon, which now answers only the home network.
- Beta versions are offered the next beta.

# YtsTor 1.1.01 | Android 9+ · ARM64

- Server only: the player is removed; the media engine is Aurel2 1.11.0's (monitored movies and shows).
- Torrents and web files are downloaded by an engine inside the app (libtorrent). qBittorrent, aria2, Alpine and the
  installable apps are removed; FTP, SFTP and metalink links are no longer accepted.
- Videos copied into Movies or Shows are filed and identified.
- Built-in Jellyfin-compatible library server and Aurel link protocol. Jellyfin is no longer an installable app.
- Aurel Player linking on the same phone, accounts, Aurel Player's look.

## Aurel 1.1.0 · Android 9+ · ARM64

يمكنك تثبيت التحديث فوق الإصدار المستقر 1.0.0 من دون حذف التطبيق.

- تعرض الرئيسية خلفيات وشعارات الأعمال عند توفرها، وتتيح الحفظ للمشاهدة لاحقًا بلمسة واحدة. تظهر ملفات المكتبة الجديدة وسجل المشاهدة في صفوف مستقلة.
- اضغط مطولًا على بطاقة في «متابعة المشاهدة» للبدء من جديد أو إزالة البطاقة.
- ابحث في مكتبتك بالاسم أو السنة. افتح صفحة العمل لاختيار مصدر بث أو تشغيل نسختك المحلية.
- في المشغل يمكنك التبديل بين ملء الشاشة وملاءمة الصورة. عند توفر الحلقة التالية، يظهر عد تنازلي مع زر لإلغاء الانتقال التلقائي.
- تعرض التنزيلات سرعة النقل الفعلية مع رسم يتغير أثناء التنزيل والرفع.

لا تحتاج إلى خادم لتشغيل ملفاتك. تتطلب المشاهدة عبر الإنترنت إضافة توفر روابط تشغيل متوافقة. يمكن للبيتا والمستقر العمل كتطبيقين منفصلين ولا تنتقل بياناتهما تلقائيًا.

## What's new

Install over stable 1.0.0 to keep your library and settings. Swipe through featured titles, save them for later and resume from Home. Long-press a resume card to restart or remove it. Search your library by title or year. The player adds fit and fill controls and a cancellable next-episode countdown. The Downloads tab now charts live transfer rates.

Catalog artwork and playable streams depend on your enabled addons. You can always open local video from the folder icon.

# Aurel 1.0.0 | Android 9+ · ARM64

واجهة مستوحاة من Aurel Player مع أغلفة قابلة للسحب، ومتابعة المشاهدة، وصفحات تفاصيل جديدة. زر الخادم أعلى الرئيسية يفتح أدوات التنزيل والخدمات. لا يتطلب التشغيل Jellyfin.

هذه نسخة مستقلة عن البيتا. لا تحذف البيتا قبل حفظ ملفاتك، فالإعدادات وسجل المشاهدة لا ينتقلان تلقائيًا.

The new home uses a swipeable spotlight, progress cards and poster shelves. The stable app has its own package and AurelStableMedia folder. To use existing files, select them from Home or configure library paths. Avoid running both sets of download services on the same ports.
