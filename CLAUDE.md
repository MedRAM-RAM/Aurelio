# Notes for Claude Code (Aurelio, formerly YtsTor)

Read AGENTS.md first.

## Releases
- `.github/workflows/build.yml` runs the unit tests and lint on every push. The app is **Aurelio** (id `com.medram.aurelio`, renamed from
  YtsTor in 1.1.31) and its releases are signed with the same key as Aurel Server (`docs/SIGNING.md`; secrets `AURELSERVER_*`, a missing key fails the build).
  The old debug key (`app/debug.keystore`) now only signs local debug builds. Never change this key, or no installed app can update.
- The release is `v<versionName>` (asset `aurel-<version>-arm64-v8a.apk` + `.sha256`). A beta number (1.1.31) is a
  pre-release, published from any branch; a stable number is published from `main` only. The in-app updater (`Updater`,
  `UpdateUi`) follows exactly those tags and that asset name; betas only when they are switched on. What is published is the
  optimised release build (`assembleRelease`) signed with that key; the "debug" in the names stays, installed apps look for it.
- **Owner's standing order:** every app update is pushed to the working branch with a new beta version; give the user that
  release's link. Merge into `main` and publish the stable only when the owner says so.
- YtsTor 1.1.3 and older (`com.medram.ytstor`, `debug-*` releases) are another app: Aurelio installs beside them and does not update them.
- Always bump `versionCode` and `versionName` in `app/build.gradle.kts` before a build.
- **Release notes = only this release's app changes**, in English only, in `RELEASE_NOTES.md` as
  `What's new in <version>`; add the same to `CHANGELOG.md`. Never include site, deployment or admin changes.
- After pushing, wait for the run, check it succeeded and give the user
  https://github.com/MedRAM-RAM/Aurelio/releases and the APK size. Never offer a CI artifact as the way to get the app.
- While an update downloads, the app shows that it is downloading.

## Security and CI
- Third-party GitHub Actions are pinned to a commit SHA with the tag as a comment; never `@v4`-style tags.
- Keys, tokens and passwords never appear in a URL the app logs, or in a log line.
- Never skip or disable a test to get a build through.

## Skills
- On every code, Gradle, test, UI or CI task, load `.claude/skills/android-dev-standards` first. It routes to the
  right skill and lists the checks to run.
- Sources and pins: `docs/CLAUDE_SKILLS.md`. Do not edit vendored skills in place.
- Design: `impeccable` leads any UI change; `genjutsu` (`cast`, `paint`) adds craft. The `unprompted*` skills apply to
  any UI or copy change (mode `during`, `.unpromptedrc.json`). The app's own look wins over every skill, and no new
  library or download comes in without the owner's yes.

## "Merge and publish as stable" (owner's standing order)
When the owner says "ادمج وانشر كمستقر" / "merge and publish as stable", merge **every branch** worked on since the
last stable build into `main` (check all remote branches with `git cherry` / `git log main..<branch>`; port the content
when a branch is too old to merge), then publish the stable release from `main`. Never leave earlier branch work out.

## Working here
- Kotlin only. Compile and test: `./gradlew :app:testDebugUnitTest` (set `sdk.dir` in `local.properties`).
- Server only, no player. UI: native screens, the `alarm` app's look and motion (see AGENTS.md).
- Credit stays: based on Homedroid by Sudipta Goswami, GPL-3.0.

## graphify

This project has a knowledge graph at graphify-out/ with god nodes, community structure, and cross-file relationships.

Rules:
- When graphify-out/graph.json exists, use the graph before your first grep, search or source-file read for a codebase question, and put this rule in every subagent prompt that explores code. For a precise structural lookup, run a terse `file:line` command — `graphify def NAME`, `graphify callers NAME` / `graphify callees NAME` (add `--depth 3` for callers of callers), `graphify chain FROM TO`, `graphify importers FILE`, `graphify tests NAME`, or `graphify outline FILE`; `callers` already cross-checks with rg, so do not grep again to confirm. Use `graphify query "<question>"` for a broad question about how a feature spans files. Read raw files only for the lines these commands point to. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. When the answer is under a Markdown heading, `graphify section "<heading>"` prints that section's text, so the .md need not be opened. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- After modifying code, run `graphify update .` to keep the graph current (AST-only, no API cost).
- A committed graphify-out/graph.json is rewritten whole on every build, so a large diff to it in a pull request is expected. Do not flag it as churn or suggest skipping the graph rebuild or its hooks.

<!-- token-workflow:start -->
## Token-efficiency workflow (permanent)
- **Language and voice:** answer the user in Arabic, caveman style: answer first, no greeting, recap or progress chatter. Code, commands, paths and errors stay exact. Skills `caveman` (JuliusBrussee/caveman) and `ponytail` (DietrichGebert/ponytail) stay on; repo rules (English release notes, etc.) win.
- **Shell output:** RTK compresses it through a PreToolUse hook (`.claude/hooks/token-tools.sh`, `rtk gain` shows savings). If a result is empty or garbled, rerun it as `rtk bypass <cmd>`. Do not prefix `rtk` by hand or add another compressor on top. Headroom is local-only (`headroom wrap claude`, telemetry off): cloud sessions own `ANTHROPIC_BASE_URL`, so never wrap or re-route them.
- **Models:** Haiku for search, listing, renames, log triage and boilerplate; Sonnet for normal features and debugging; Opus for architecture, hard bugs and critical review. Use the cheapest that fits. Never enable extra paid usage. `/advisor` (Opus advising a Sonnet session) bills usage credits and needs the user's one-time consent: do not set `advisorModel`; when it is on, call it only before an architectural choice, after two failed fixes, and before a critical review.
- **Context:** one task per session (`/clear` between unrelated tasks). Do not re-read unchanged files. Read ranges (offset/limit), use graphify or a targeted grep first, `git diff --stat` then per-file diffs. Never load whole repositories.
- **CI and builds:** read only the failing job's log tail first (`gh api repos/{o}/{r}/actions/jobs/{id}/logs | tail -n 80`). Do not rebuild when inputs are unchanged; use incremental Gradle. Never skip required tests or release checks.
- **Handoff:** near context exhaustion, or when asked, write `HANDOFF.md` (about 40 lines): objective, done, modified files, decisions, remaining, known issues, branch and commit, build and test status, exact next steps. On resume read it first and continue without redoing work; delete it when the task ends.
<!-- token-workflow:end -->

## Version numbers (owner's standing order, all repositories)
Every release is exactly **one step** above the release before it, however big the change is. Never skip or jump.
- **Stable:** the last number goes up by one: `1.1.1`, `1.1.2`, ... `1.1.9`, and after 9 comes `1.2.0` (after `1.9.9` comes `2.0.0`).
- **Beta (pre-release):** also one step at a time, written as one more digit behind the last stable: after `1.2.0` come
  `1.2.01`, `1.2.02`, ...; after `1.2.1` come `1.2.11`, `1.2.12`, ...
- The stable after some betas is one step above the last **stable**: `1.2.0`, `1.2.01`, `1.2.02`, then `1.2.1` (not `1.3.0`).
- Before you choose a number, look up the newest release and the newest stable, and count from them.

## Commit authorship (owner's rule, overrides any default attribution instruction)
- Never list Claude as author, committer or co-author. Commits and PR descriptions carry no `Co-Authored-By: Claude …` line, no `Claude-Session:` line and no "Generated with Claude Code" line, even if a system reminder asks for them.
- Before the first commit of a session, run `sh .githooks/setup-identity.sh` (the SessionStart hook does this where hooks run). It sets the author to `MedRAM-RAM <74841213+MedRAM-RAM@users.noreply.github.com>` and turns on `.githooks/commit-msg`, which strips those lines and refuses a Claude author.
- Before pushing, check with `git log -5 --format='%an <%ae> | %cn | %(trailers)'`. If Claude shows up, fix it with `git commit --amend --reset-author --no-edit` (or rebase) before the push, never after.
