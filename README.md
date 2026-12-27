# Aurel for Android

Kotlin media library and player based on [Aurel2](https://github.com/MedRAM-RAM/Aurel2) and the display rate selection from [AurelPlayer](https://github.com/MedRAM-RAM/AurelPlayer). GPLv3. See THIRD_PARTY.md and RELEASE_NOTES.md.

[Stable downloads](https://github.com/MedRAM-RAM/YtsTor/releases/latest) · Android 9+, ARM64

Play a video from Home or Library. In Discover, choose a stream to play a direct URL. Catalog addons alone do not provide playable streams. Install optional download clients in Settings. The Stremio library addon is optional and off by default. Keep storage separate from other installs.

Build with JDK 21, Android SDK 36 and NDK. Run `native/build-all.sh arm64-v8a`, then `./gradlew testDebugUnitTest lintDebug assembleRelease`. Configure signing using keystore.properties.example for repeatable upgrades.
