# Aurelio

A home media server that runs on an Android phone. It finds titles, downloads them, files them into a library and serves them to players. It does not play video itself: watch with [Aurel Player](https://github.com/MedRAM-RAM/AurelPlayer) or, through its Stremio addon, any app that takes Stremio addons.

[Downloads](https://github.com/MedRAM-RAM/Aurelio/releases) · [Website](https://aurelio.medram.win/en/) · Android 9+, ARM64 · GPLv3

<p>
  <img src="docs/screenshots/home-en.png" width="30%" alt="Server overview">
  <img src="docs/screenshots/devices-en.png" width="30%" alt="Watch on other devices">
  <img src="docs/screenshots/settings-en.png" width="30%" alt="Settings">
</p>

## What it does

- **Find and download**: search titles through Stremio addons, monitor movies and shows, fetch new episodes, download torrents and web files with the engine built into the app (libtorrent). Nothing else to install.
- **Follow more**: whole movie series, any catalog of an add-on or Trakt list (your watchlist too), and anime in a tab of its own.
- **Organize**: finished downloads are filed into `Movies` and `Shows`, with subtitles, and missing ones can be searched across the whole library. Videos you copy there yourself are identified too and get posters and details. What was watched can be deleted after the days you choose.
- **Use your Aurel Server library**: when [Aurel Server](https://github.com/MedRAM-RAM/Aurel) keeps files on the same phone, Aurelio finds its `AurelServerMedia/Movies` and `AurelServerMedia/TV` folders (internal storage, SD card or USB) and adds them to the library. Radarr and Sonarr keep owning those files: Aurelio plays them but does not rename or delete them, and does not download them again.
- **Serve**, in two ways only:
  - **Aurel Player** (3.0.3 or newer), over Aurelio's own protocol on port 8097: one tap on the same phone; on other devices it shows the server by its name, and you allow it in Aurelio (Aurel Player 3.0.31 or newer), or use a link, or a name and password. It also asks for new titles and follows downloads.
  - **Two addons for Stremio, Nuvio and others** on port 7070, under Settings › Stremio, Nuvio and others: your library, and watching online from the sources set up in Aurelio. They work beside Cinemeta and every catalog addon, and bring synchronised subtitles. Stremio itself takes a plain home address only on the phone the server runs on; on a TV use Aurel Player, or an app such as Nuvio.

Files are sent as they are. There is no transcoding: a player that cannot decode a file cannot play it. The server answers only this phone and the home network. No Jellyfin, Sonarr, Radarr or Prowlarr to install.

Aurel Server uses the same ports. When both are on one phone, Aurelio takes the next free ones (8098, 7071), and its settings show the addresses in use.

## Install

Download `aurel-<version>-arm64-v8a.apk` from the [latest release](https://github.com/MedRAM-RAM/Aurelio/releases/latest), open it and allow file access when asked. Updates arrive in the app.

## Build

JDK 21 and Android SDK 36. `./gradlew testDebugUnitTest lintDebug assembleRelease`. Sign with `keystore.properties.example`.

## Credits

Based on Homedroid by Sudipta Goswami. GPL-3.0.
