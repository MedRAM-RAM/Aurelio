---
name: android-dev-standards
description: Baseline for every Kotlin, Gradle, APK, test, UI or service change in YtsTor. Load it first on any code task in this repository; it says which installed skill to load next, which rules win when skills disagree, and what to run before calling the work done.
---

# YtsTor: Android standards

Load this before any change to `app/`, Gradle files or `.github/workflows/`. `CLAUDE.md` and `AGENTS.md` outrank this
file; this file outranks the third-party skills.

## The stack is fixed

| Area | What the project uses | Rule |
|---|---|---|
| UI | Native Views (`MobileUi`, `*Activity.kt`, `UiTokens.kt`, `UiMotion.kt`, `UiTicks.kt`), the look in `AGENTS.md` | No Compose, no web views. |
| Language | Kotlin only | |
| Libraries | Android SDK, Kotlin stdlib, `libtorrent4j` | Add none without the owner's yes. |
| Async | Threads and executors | All network, file and torrent work off the main thread. |
| Logic | `*Core.kt`, no Android imports | Every new one gets a JVM test. |
| Tests | JUnit4 + `org.json`, JVM only | Prefer fakes. No Robolectric or mocking library. |

## Which skill to load

| Task | Load |
|---|---|
| Any UI screen, layout, control | `impeccable` leads; `android-ux` for touch targets and accessibility; `unslop-anything` to review a generic-looking screen |
| Threads | `anr-audit-and-fix` for anything on the main thread |
| Kotlin branching / API shape | `kotlin-control-flow`, `kotlin-api-design` |
| Crash, ANR, wrong state, R8 stack trace | `android-debugging` |
| Writing or fixing tests | `choosing-what-to-test`, `picking-test-doubles` |
| Manifest, exported components, PendingIntent, providers | `android-intent-security`, `android-permissions-security` |
| Slow build, CI time | `gradle-build-performance` |
| APK size, keep rules | `r8-analyzer` |

Skills about Compose, Coil, Hilt, Room, Robolectric or JNI describe things YtsTor does not use: do not adopt them.
`scrolltide-ai-studio`, `bunshin` and `kai` are for websites only.

## Before saying it is done

- `./gradlew testDebugUnitTest lintDebug assembleRelease` (needs `sdk.dir` in `local.properties`).
- New texts in `values` and `values-ar`; check Arabic RTL, touch targets of at least 48dp, content descriptions.
- A protocol change goes with AurelPlayer's `Yts.kt` and `YtsTest`.
- Publishing: follow `CLAUDE.md`. Commits that change only tooling or docs end with `[skip ci]`.
- Report what you ran and what you could not run.
