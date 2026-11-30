# Memory and responsiveness pre-release

## Context

Stable is **1.0.188** (`3d8c63a` on `main`). A memory and responsiveness review proposed 14 fixes; each claim was checked line by line against `1.0.188` and its libraries (Coil 2.7, Media3 1.8, Kotlin 2.0+ strong skipping) and weighed against the last three CI benchmark runs (185, 186 and 187):

- **4 claims are real and worth fixing:** Media3's uncapped ~128 MB video byte budget beside a 166k-title library; missing `onTrimMemory` + unbounded `Tmdb.personNameToId` + flat Coil `0.20` RAM share; per-call regex and whole-string JSON write in `XmltvGuide`; and the measured slow spots (`Home` fling middle run 36 ms vs 20 ms on 1.0.144, `live-hold-up` 123–195 ms after leaving the player).
- **4 claims are small, cheap clean-ups:** cancelling `SyncRunner`'s foreground sync job, using `Catalog.liveCatNameOf` in `HomeHero`, hoisting `SimpleDateFormat` out of `GuideGrid`, and guarding `PairDiscovery.discoverAs` callbacks with an `AtomicBoolean`.
- **6 claims were wrong or already handled** and are intentionally skipped (listed below).

## Decisions

1. **Judge leaks within one run, not across independent runs.** Runs 185–187 ran on fresh emulators (`61 / 86 / 96 MB` native heap at end is inter-run variance, not in-session growth). `bench.sh` now captures `dumpsys meminfo` at three points in the same session (`after-playback`, `after-movies`, `end`) and `report.py` prints the within-run delta.
2. **Keep Media3's byte cap above the 15 s minimum buffer on 4K TVs.** A 25 Mbps 4K channel uses ~3.1 MB/s, so 16–32 MB caps would starve standard TVs below `minMs = 15_000`. `BufferPlan.targetBytes` caps low-RAM devices (`isLowRamDevice`) at **32 MB**, standard TVs (`!tier.fast`) at **64 MB** (~20 s of 4K), and leaves fast devices on Media3's default (`UNBOUNDED_BYTES`). `CapLoggingLoadControl` logs once per saturation period when the cap limits buffering, and `report.py` reports playback stall counts so 3-run CI checks confirm no regression in stalls vs `1.0.188`.
3. **Do not wipe Movies/Series/language row caches on TV Home press.** On Android TV, pressing Home fires `TRIM_MEMORY_UI_HIDDEN` (20). `MemoryTrim` splits levels: `TRIM_MEMORY_UI_HIDDEN` clears only cheap caches (`Catalog` guide caches and `UiState.homeLibraryRows`); real memory pressure (`TRIM_MEMORY_RUNNING_LOW`, `TRIM_MEMORY_RUNNING_CRITICAL`, and `TRIM_MEMORY_BACKGROUND` or above) also clears `browseHeads`, `homeLangRows`, `movieLists` and `seriesLists`.
4. **Gate UI changes on three benchmark runs, and diagnose `live-hold-up` from evidence.** `ChannelPanel` debouncing (`180 ms`) and `HomeTab` / `Rail` `contentType` hints are cheap, low-risk improvements, but `live-hold-up` (123–195 ms right after `live-leave`) is NOT declared fixed until the new `after-playback` meminfo snapshot and post-`live-leave` frame log identify and verify the real drop.
5. **Leave signing untouched.** `RELAY_KEYSTORE_PATH`, `signing.properties`, and CI's `apksigner` / `RELAY_CERT_SHA256` verification stay unchanged.

## Claim-by-claim verdict

| # | Area | Verdict | What this pre-release does |
|---|---|---|---|
| M1 | Coil poster sizing, `RGB_565`, RAM % | Partly real | Coil 2.7 already sizes requests from composable constraints with inexact precision, and API 26+ hardware bitmaps ignore `allowRgb565` (already dropped in plan 2). Only the flat `maxSizePercent(0.20)` is tiered via `MemoryTrim.coilMemoryPercent` (12% low-RAM, 16% standard TV, 20% fast). |
| M2 | `onTrimMemory` & TMDB caches | Real (split) | Added split-level `onTrimMemory` in `RelayApp` + `MemoryTrim`; `recCache` and `personCache` were already capped, so only `Tmdb.personNameToId` is newly capped (`500`, drop `100`). |
| M3 | Media3 buffer byte cap | Real (high value) | Added `BufferPlan.targetBytes` (32 MB low-RAM / 64 MB standard TV / default fast), wired into `PlayerActivity` with `CapLoggingLoadControl` logging when the cap limits buffering. |
| M4 | Guide pruning & XMLTV I/O/regex | Partly real | `CacheLimits.prune` sorts <= 800 entries (trivial — skipped). Hoisted `XmltvGuide.QUALITY` regex and switched cache save/load to streaming `encodeToStream` / `decodeFromStream` via atomic temp-file rename. |
| U1 | Live `ChannelPanel` redraws | Cheap tidy-up | Debounced `focus.value` (`180 ms`, immediate on `null`) in `ChannelPanel`; `live-hold-up` root cause still verified via post-`live-leave` meminfo + frame logs. |
| U2 | `HomeTab` & `Rail` `contentType` | Benchmark-gated | Added `contentType` on `HomeTab` `LazyColumn` rows (`wide-rail`, `channel-rail`, `poster-rail`) and `Rail` `LazyRow` items (`card`, `footer`). |
| C1 | `SyncRunner` foreground job | Small clean-up | Tracked `foregroundSync: Job?`, cancelled on re-entry, backgrounding, and `stop()`. |
| C2 | `HomeHero` category lookup | Small clean-up | Exposed `Catalog.liveCatNameOf` and replaced `liveCats.firstOrNull` scan in `HomeHero.LiveText`. |
| C3 | `GuideGrid` `SimpleDateFormat` | Small clean-up | Hoisted `dayFormat` out of composition beside `rulerFormat`. |
| C4 | `PairDiscovery` stop guard | Small clean-up | Added `AtomicBoolean` `stopped` guard in `discoverAs` so late NSD callbacks never fire after stop. |
| S1 | `Focusable` `Animatable` | Skipped | Focus scale animation is already lightweight; touching `Focusable` risks regressions (HISTORY rule 4). |
| S3 | `FocusRestorer` 80 ms polling | Skipped | Tracked separately under to-do 19 (See all focus on a TV). |
| S5 | `MetadataEnricher` queue caps | Skipped | Already bounded in `MetadataEnricher`. |
| S6 | `TimeshiftDataSource` 25 ms sleep | Skipped | Standard short poll on live ring buffer; no measured issue. |
| N1 | Startup warm-ups | Skipped | Cold start with saved copy is already 0.8–0.9 s on CI. |
| N2 | `@Immutable` annotations | Skipped | Kotlin 2.0+ strong skipping mode is enabled by default. |

## Work, in order

1. **Benchmark instrumentation (`tools/bench/bench.sh`, `tools/bench/report.py`, `.github/workflows/build.yml`):** within-run `meminfo` snapshots (`after-playback`, `after-movies`, `end`), within-run delta table, playback stall & buffer-cap count summary, and Movies/Series hold stretches entering **Browse all categories ▾ → All A–Z** (to-do 18).
2. **4K-safe Media3 buffer cap (`player/BufferPlan.kt`, `player/PlayerActivity.kt`, `BufferPlanTest.kt`):** tier-aware byte cap + `CapLoggingLoadControl`.
3. **Split-level `onTrimMemory`, Coil RAM tiering & `Tmdb.personNameToId` cap (`data/MemoryTrim.kt`, `data/TitleList.kt`, `RelayApp.kt`, `data/Tmdb.kt`, `MemoryTrimTest.kt`).**
4. **XMLTV precompiled regex & streaming cache I/O (`data/XmltvGuide.kt`, `XmltvGuideTest.kt`).**
5. **Measured slow spots (`ui/Live.kt`, `ui/Home.kt`, `ui/Components.kt`).**
6. **Small tidy-ups (`sync/SyncRunner.kt`, `data/Catalog.kt`, `ui/HomeHero.kt`, `ui/Guide.kt`, `sync/PairDiscovery.kt`).**
7. **Docs & wiki:** this plan, `docs/TODO.md`, `docs/HISTORY.md`, concise `README.md` updates, and ready-to-push pages for `ghoshs89/TV-Relay.wiki.git`. Those drafts were folded into the wiki accuracy pass (README and wiki checked against the code, the wiki moved to the pre-release as its reference, pre-release-only notes labelled as such).

## Release gate

1. **Local checks:** `./gradlew :app:testReleaseUnitTest`, `./gradlew :app:lintRelease` + `python3 .github/lint-gate.py app/build/reports/lint/lint.xml` (0 critical), `./gradlew :app:assembleRelease`, and `./gradlew :app:compileDebugAndroidTestKotlin`.
2. **CI pre-release (`workflow_dispatch` with `prerelease=true`, `bench=true`, `screenshots=true`):**
   - `build` and `device-check` (including signed upgrades over `1.0.178` and `1.0.144`) pass.
   - Run the benchmark **3 times** against `1.0.188` (runs 185–187):
     - No regression in **playback stall count** (0 extra stalls on live playback).
     - Inspect the within-run `meminfo` table (`after-playback` → `after-movies` → `end`) and the `live-leave` / `live-hold-up` frame log.
     - Keep `Home` `contentType` and `ChannelPanel` debounce only if `home-fling` and `live-hold-up` improve or hold steady across the 3 runs.
3. **On a physical TV (2 GB Android TV):**
   - Watch a 4K channel for 10 minutes, leave to Movies, and scroll rows and See all: no stalls, no OOM, and check the log for `Buffer byte cap reached` / `Memory` lines.
   - Press the remote's **Home** button from Movies and reopen Relay immediately: Movies rows appear without a 3–4 s rebuild (`onTrimMemory(20): CHEAP_ONLY`).
   - Hold **Up** in Live TV right after leaving the player, and fling Home.

## What the first build found

AI Studio's version wrapped Media3's `DefaultLoadControl` in a Kotlin class (`LoadControl by delegate`) only to log when the byte cap was reached. Kotlin's `by` doesn't forward Java default methods, and Media3 1.8's `getBackBufferDurationUs(PlayerId)` default throws, so **every movie and channel failed to start** on devices that get a cap (standard TVs and low-RAM devices). Device-check caught it in run 189 (`ReliabilityTest.movieKeepsPlayingOrPausedAcrossStopAndStart`), so nothing was published. The player now gets the plain `DefaultLoadControl`; the "Buffer byte cap reached" line is logged from the player's analytics listener when loading pauses, and `LoadControlGuardTest` checks that the load control answers the calls ExoPlayer makes when it is built.

