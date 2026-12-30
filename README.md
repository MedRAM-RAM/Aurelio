# YtsTor

A home media server that runs on an Android phone. It finds titles, downloads them, files them into a library and serves them to players. It does not play video itself: watch with [Aurel Player](https://github.com/MedRAM-RAM/AurelPlayer) or, through its Stremio addon, any app that takes Stremio addons.

[Downloads](https://github.com/MedRAM-RAM/YtsTor/releases) · Android 9+, ARM64 · GPLv3

<p>
  <img src="docs/screenshots/home-ar.png" width="30%" alt="نظرة عامة على الخادم">
  <img src="docs/screenshots/players-ar.png" width="30%" alt="المشاهدة على أجهزة أخرى والحسابات">
  <img src="docs/screenshots/settings-en.png" width="30%" alt="Settings">
</p>

## What it does

- **Find and download**: search titles through Stremio addons, monitor movies and shows, fetch new episodes, download torrents and web files with the engine built into the app (libtorrent). Nothing else to install.
- **Organize**: finished downloads are filed into `Movies` and `Shows`, with subtitles. Videos you copy there yourself are identified too and get posters and details.
- **Serve**, in two ways only:
  - **Aurel Player** (3.0.27 or newer), over YtsTor's own protocol on port 8097: found on the home network, one tap on the same phone, a link, or a name and password. It also asks for new titles and follows downloads.
  - **Stremio addon** on port 7070: add its address to any app that takes Stremio addons. Switch it on in the media settings.

Files are sent as they are. There is no transcoding: a player that cannot decode a file cannot play it. The server answers only this phone and the home network. No Jellyfin, Sonarr, Radarr or Prowlarr to install.

Aurel Server uses port 8097 too: run only one of them on a phone.

## Build

JDK 21 and Android SDK 36. `./gradlew testDebugUnitTest lintDebug assembleRelease`. Sign with keystore.properties.example.
