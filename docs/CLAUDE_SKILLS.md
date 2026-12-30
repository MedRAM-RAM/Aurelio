# Claude Code skills (YtsTor)

What Claude Code loads in this repository, why each skill is here, and how to keep them current. The permanent rules
for Android work are in `.claude/skills/android-dev-standards/SKILL.md` (loaded first on every code task, referenced
from `CLAUDE.md`).

## Installed

Copied from Aurel Server and Aurel Player. `android-dev-standards` is written for YtsTor and says which of these apply.

Written or vendored outside the lock file: `android-dev-standards`, `graphify`, `ui-ux-pro-max`, `unslop-anything`,
the `unprompted*` set, and from Aurel Player `impeccable` and genjutsu (`bunshin`, `cast`, `kai`, `paint`, `_jutsu`);
their `SOURCE.md` files name the source and licence.

Pinned third-party skills:

| Skill | Source | Why it is here |
|---|---|---|
| `spannercg` | [cloudspannerecosystem/spannercg](https://github.com/cloudspannerecosystem/spannercg/tree/e647ecc/plugin/skills/spannercg) | SpannerCG code graph queries; active only in repositories with spannercg.json or .spannercg/ and a Spanner backend. |
| `spannercg-setup` | [cloudspannerecosystem/spannercg](https://github.com/cloudspannerecosystem/spannercg/tree/e647ecc/plugin/skills/spannercg-setup) | One-time connection of a machine to a SpannerCG backend (Cloud Spanner or Spanner Omni). |
| `scrolltide-ai-studio` | [scrolltide/ai-studio-skill](https://github.com/scrolltide/ai-studio-skill/tree/c8f31ea/skills/scrolltide-ai-studio) | Scroll-driven websites (project site, landing pages), checked with checkpoint screenshots. |
| `anr-audit-and-fix` | [android/skills](https://github.com/android/skills/tree/34c494c/performance/anr-audit-and-fix) | Official. Main-thread blocking and ANR dumps; the app runs long-lived services and blocking RPC. |
| `r8-analyzer` | [android/skills](https://github.com/android/skills/tree/34c494c/performance/r8-analyzer) | Official. Keep-rule and shrinker review for the APK. |
| `agp-9-upgrade` | [android/skills](https://github.com/android/skills/tree/34c494c/build-system/agp/agp-9-upgrade) | Official. Planned AGP 8.13 -> 9 move (Gradle 9.5 already); review Dependabot AGP bumps. |
| `testing-setup` | [android/skills](https://github.com/android/skills/tree/34c494c/testing/testing-setup) | Official. Testing strategy and setup for Android apps. |
| `android-intent-security` | [android/skills](https://github.com/android/skills/tree/34c494c/security/android-intent-security) | Official. Exported components, PendingIntents, receivers, quick-settings tile. |
| `android-permissions-security` | [android/skills](https://github.com/android/skills/tree/34c494c/security/android-permissions-security) | Official. Runtime permissions, foreground services, IPC exposure. |
| `android-jni-security` | [android/skills](https://github.com/android/skills/tree/34c494c/security/android-jni-security) | Official. JNI boundary of terminal-emulator (termux.c). |
| `kotlin-concurrency-and-flow` | [chrisbanes/skills](https://github.com/chrisbanes/skills/tree/179a4a5/skills/kotlin-concurrency-and-flow) | Coroutine scope ownership, raw Thread/Executor work, Flow review. |
| `kotlin-control-flow` | [chrisbanes/skills](https://github.com/chrisbanes/skills/tree/179a4a5/skills/kotlin-control-flow) | Kotlin when/sealed/null branching review. |
| `kotlin-api-design` | [chrisbanes/skills](https://github.com/chrisbanes/skills/tree/179a4a5/skills/kotlin-api-design) | Kotlin function, value and data class design for new Kotlin code. |
| `android-ux` | [rcosteira79/android-skills](https://github.com/rcosteira79/android-skills/tree/fa39ae2/plugins/android-skills/skills/android-ux) | Material 3 UX rules and the 10-category M3 audit (applies to Views and Compose). |
| `android-debugging` | [rcosteira79/android-skills](https://github.com/rcosteira79/android-skills/tree/fa39ae2/plugins/android-skills/skills/android-debugging) | Root-cause-first debugging: crashes, ANRs, R8 traces, UI state. |
| `gradle-build-performance` | [rcosteira79/android-skills](https://github.com/rcosteira79/android-skills/tree/fa39ae2/plugins/android-skills/skills/gradle-build-performance) | Configuration cache, build cache, CI build time. |
| `configuring-junit4-on-android` | [skydoves/android-testing-skills](https://github.com/skydoves/android-testing-skills/tree/8665ed5/jvm-tests/runner/configuring-junit4-on-android) | The JUnit4 JVM suite this repo uses. |
| `using-robolectric-correctly` | [skydoves/android-testing-skills](https://github.com/skydoves/android-testing-skills/tree/8665ed5/jvm-tests/robolectric/using-robolectric-correctly) | Robolectric 4.17 is the repo's Android-on-JVM test runner. |
| `choosing-what-to-test` | [skydoves/android-testing-skills](https://github.com/skydoves/android-testing-skills/tree/8665ed5/fundamentals/concepts/choosing-what-to-test) | Picking behaviours worth a test. |
| `picking-test-doubles` | [skydoves/android-testing-skills](https://github.com/skydoves/android-testing-skills/tree/8665ed5/fundamentals/doubles/picking-test-doubles) | Fakes over mocks; shadows; no new mocking library by default. |
| `jetpack-compose-performance` | [android/skills](https://github.com/android/skills/tree/34c494c/jetpack-compose/jetpack-compose-performance) | Official. Compose performance diagnosis for discover/. |
| `edge-to-edge` | [android/skills](https://github.com/android/skills/tree/34c494c/system/edge-to-edge) | Official. Insets and edge-to-edge for Compose screens. |
| `compose-state-and-effects` | [chrisbanes/skills](https://github.com/chrisbanes/skills/tree/179a4a5/skills/compose-state-and-effects) | State ownership, hoisting, effects, Flow collection in Compose. |
| `compose-component-design` | [chrisbanes/skills](https://github.com/chrisbanes/skills/tree/179a4a5/skills/compose-component-design) | Reusable composable API shape (modifier, slots). |
| `compose-animations` | [chrisbanes/skills](https://github.com/chrisbanes/skills/tree/179a4a5/skills/compose-animations) | Picking the right Compose animation API. |
| `compose-ui-testing-patterns` | [chrisbanes/skills](https://github.com/chrisbanes/skills/tree/179a4a5/skills/compose-ui-testing-patterns) | Compose UI tests and semantics assertions. |
| `optimizing-lazy-layouts` | [skydoves/compose-performance-skills](https://github.com/skydoves/compose-performance-skills/tree/1b32f81/lists/optimizing-lazy-layouts) | Poster grids and lists in Discover: keys, contentType, prefetch. |
| `testing-coroutines-with-runtest` | [skydoves/android-testing-skills](https://github.com/skydoves/android-testing-skills/tree/8665ed5/jvm-tests/coroutines/testing-coroutines-with-runtest) | kotlinx-coroutines-test for repository/ViewModel code. |

## How the skills are kept

- Skills live in the repository under `.claude/skills/<name>/`, so every Claude Code session (local or cloud) on this
  repository gets the same set with no per-machine setup. Nothing is installed in user-level settings.
- Third-party skills are **pinned** to a commit in `tools/claude-skills/skills.lock.json` (repository, commit, folder,
  licence, why it is here). `tools/claude-skills/sync_skills.py` installs exactly those files and copies the upstream
  licence next to each skill as `LICENSE.upstream`.
- Skills written for this repository are listed under `local` in the lock file; the script never touches them.
- Do not edit a vendored skill in place. To change behaviour, put the rule in `android-dev-standards` (or `CLAUDE.md`);
  to update a skill, change its pin.

```bash
python3 tools/claude-skills/sync_skills.py          # install / refresh (also restores git-ignored files)
python3 tools/claude-skills/sync_skills.py --check  # exit 1 when an installed skill differs from its pin
```

### Scrolltide library files

`scrolltide-ai-studio` ships its instructions, patterns and scripts under MIT, but its nine library builds
(`library/*.md` except `INDEX.md`) are licensed for making sites, not for redistribution. This repository is public, so
those nine files are git-ignored. Run the sync script once after cloning to have them locally; the skill works without
them (it falls back to `patterns/` and `house-style.md`).

### Updating a pin

1. Read the upstream diff since the pinned commit (`gh api repos/<owner>/<repo>/compare/<old>...<new>`).
2. Change `commit` in the lock file, run the sync script, read the changed `SKILL.md` files.
3. Check the update against the conflict rules in `android-dev-standards` (no new stack assumptions slipped in).
4. Commit with `[skip ci]` when only skills changed.

