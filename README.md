# YtsTor

A home media server that runs on an Android phone. It finds titles, downloads them, files them into a library and serves them to players. It does not play video itself: watch with [Aurel Player](https://github.com/MedRAM-RAM/AurelPlayer) or another Jellyfin app.

[Downloads](https://github.com/MedRAM-RAM/YtsTor/releases) · Android 9+, ARM64 · GPLv3

<p>
  <img src="docs/screenshots/home-ar.png" width="30%" alt="نظرة عامة على الخادم">
  <img src="docs/screenshots/players-ar.png" width="30%" alt="المشاهدة على أجهزة أخرى والحسابات">
  <img src="docs/screenshots/settings-en.png" width="30%" alt="Settings">
</p>

## What it does

- **Find and download**: search titles through Stremio addons, monitor movies and shows, fetch new episodes, download with qBittorrent or aria2.
- **Organize**: finished downloads are checked and filed into `Movies` and `Shows`, with subtitles.
- **Serve**: its own server answers the Jellyfin API on ports 8096 and 8097. No Jellyfin, Sonarr, Radarr or Prowlarr to install.
- **Aurel Player**: finds the server on the home network, asks for new titles, follows downloads. On the same phone it signs in with one tap (Aurel Player 3.0.26 or newer).

Files are sent as they are. There is no transcoding: a player that cannot decode a file cannot play it. The server answers only this phone and the home network.

Aurel Server and Jellyfin use the same ports: run only one of them on a phone.

## Build

JDK 21, Android SDK 36 and NDK. Run `native/build-all.sh arm64-v8a`, then `./gradlew testDebugUnitTest lintDebug assembleRelease`. Sign with keystore.properties.example.
