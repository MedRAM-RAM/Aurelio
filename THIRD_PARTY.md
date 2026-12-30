# Third-party components

The APK contains:

| Component | Version | License | Source |
|-----------|---------|---------|--------|
| libtorrent4j (with libtorrent, Boost and OpenSSL built into its library) | 2.1.0-39 | MIT; libtorrent BSD-3-Clause; Boost BSL-1.0; OpenSSL Apache-2.0 | https://github.com/aldenml/libtorrent4j |

Aurel's code is based on [Homedroid](https://github.com/sudiptacmd/homedroid) by Sudipta Goswami,
GPL-3.0.

## Test data

`app/src/test/resources/corpus/` holds release names and their expected readings, taken from the test
suites of [Sonarr](https://github.com/Sonarr/Sonarr) (GPL-3.0, `ParserTests`) and
[GuessIt](https://github.com/guessit-io/guessit) (LGPL-3.0, `movies.yml`, `episodes.yml`). They are used by
the unit tests only and are not part of the app.

## Services

Stremio addons you add in Discover (Cinemeta and OpenSubtitles v3 are added by default) are third-party web
services; the app only calls their public addon protocol.

Inter and IBM Plex Sans Arabic from AurelPlayer, SIL OFL 1.1. License texts in licenses/. Launcher art from MedRAM-RAM/AurelPlayer, GPLv3.
