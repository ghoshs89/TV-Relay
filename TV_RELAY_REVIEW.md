> **Historical review · 20 December 2026 update**
>
> This review covers `b793ed0` (2.0.316) and follow-ups. Findings and run results are version-specific. Check the final batch notes before treating a finding as open.
>
> **Erratum for 2.0.373** — Relay hosts temporary LAN HTTP endpoints and indexes XMLTV in SQLite. TV Home now adapts its hero height between 22% and 39%, and the recommendation cache checks both provider and profile.

# TV-Relay review

Audited commit `b793ed0` (branch `modern-watch-next`, released as pre-release v2.0.316) on 2026-12-16. Read-only: no application source was changed for this review.

## Part 1: Functional & Debug Audit

### System Overview

Relay is a single Android app for TV and phone: Kotlin, Jetpack Compose, Navigation Compose and Media3/ExoPlayer, built with Gradle (AGP 8.7, compileSdk 35). It has no backend, no web server, no SQLite and no CORS layer; the brief's "port/CORS" and "SQLite" items map onto the app's equivalents below.

| Layer | Where | What it does |
|---|---|---|
| Entry points | `RelayApp.kt` (process start, log redaction, cleanup), `MainActivity.kt` (UI, back stack, key dispatch), `player/PlayerActivity.kt` (playback) | Start-up, navigation, playback |
| Provider data | `data/XtreamApi.kt` → `data/Catalog.kt` → `data/CatalogParser.kt` / `LibrarySnapshot.kt` | Xtream logins and lists across several hosts with failover; gzip files plus a binary snapshot |
| Other sources | `data/AddonClient.kt`, `data/SourcesLookup.kt`, `ui/TorBoxUi.kt`, `data/Tmdb.kt`, `MdbList.kt` | Stremio add-ons, TorBox (debrid), TMDB and MDBList |
| Persistence | `data/Store.kt` (SharedPreferences JSON, `WriteBehind` coalescing writer), files in `filesDir`/`cacheDir` | Profiles, history, settings, caches |
| LAN surfaces | `companion/CompanionServer.kt` + `LanHttp.kt` (phone page), `sync/PlayOnTv.kt` (sealed commands), `sync/Pair*.kt` | Home-network only, short-lived |
| Updates | `update/Updater.kt` | GitHub release → signature check → PackageInstaller |

Data flow: the provider host list goes to `XtreamApi.withHosts`, which feeds the `Catalog` (staging download, then parse, then commit) and from there the Compose screens. Choosing a title calls `Playback.launch`, which opens `PlayerActivity`; ExoPlayer plays through `PlaybackSources`/`SourceHeaders`, with `TimeshiftBuffer` handling the live pause buffer. `Store` records progress, and `SyncRunner` and MDBList push it out.

### Executive Defect Table

No P0 or P1 defects were found in the current code. The TV focus, Continue watching, sources and player-key defects reported against 2.0.305 were fixed in this branch (Plan 11) and are covered by passing device tests, so they are not repeated here.

| ID | Severity | Area | Location (file:line) | One-Line Summary |
|---|---|---|---|---|
| F-01 | P2 Medium | Data & Persistence / Runtime | `data/Catalog.kt:590` | A library refresh keeps the old and the newly parsed library in memory together; on a real 2.9 GB TV the heap peaked at 341 of 384 MB |
| F-02 | P2 Medium | Startup, Config & Environment (CI) | `.github/workflows/build.yml:65`, `:300`; `gradle.properties` | Dependency downloads have no retry; Maven Central 429s and a Gradle transform error failed four CI jobs during this audit window |
| F-03 | P2 Medium | Media Pipeline & Playback | `player/PlayerActivity.kt:1302` `tsSeek`; `androidTest/.../ReliabilityTest.kt:236` | Fast-forward in the live pause buffer can leave the player buffering at the live edge; the device test for it failed once, then passed on re-run (root cause unverified) |
| F-04 | P3 Low | API, Networking & Security | `data/XtreamApi.kt:105`; `data/HostHealth.kt:64` | When every host rejects a guide request, each channel costs one failed request per host, and every failure logs a full stack trace (116 warnings, 1,032 stack lines in one real log) |
| F-05 | P3 Low | End-to-End Flows | `data/ContinueWatching.kt:27` `startedAfterFinished` | A few-second peek at any older episode after finishing the latest one makes Continue watching offer the older episode |
| F-06 | P3 Low | Media Pipeline & Playback | `player/PlayerActivity.kt:770`, `:2432` | "Controls up" stays true during the controls' fade-out, so Left/Right pressed then navigate Media3 instead of seeking (inferred, unverified on device) |
| F-07 | P3 Low | API, Networking & Security | `companion/CompanionServer.kt:49`, `:101`, `:183`, `:222` | Phone page: two worker threads with a 15 s read timeout let two idle LAN connections stall it; backup and logs travel as cleartext HTTP |
| F-08 | P3 Low | End-to-End Flows / Observability | `player/PlayerActivity.kt:400`, `:2645` | A player that closes before its first frame logs nothing about it (three silent Numb3rs opens in 14 s in a real log); the open line also reads "Openepisode" |

### Detailed Findings

#### F-01 · Library refresh holds two libraries in memory

**Location:** `app/src/main/java/dev/relay/tv/data/Catalog.kt:590`, `Catalog.refresh(started)`, where `val fresh = CatalogParser.parseConcurrently(staging, strict = true)`; the old lists remain installed until the commit at `:594` onwards.

**Current Behavior:** Refresh downloads into `staging/`, parses every new list into `fresh`, compares counts with the installed `rawChannels`, `movies` and `series` (`RefreshGuard.check`), then commits. Both libraries are live objects during parsing and indexing. On the reporting device's provider (56,791 channels, 167,965 movies, 38,939 series) the app's own log shows the heap climbing from 151 MB to 199, 201, 332 and finally 341 MB of the 384 MB limit (`I/Catalog: Still working after 60s: 97% · Preparing series; memory 332 of 384 MB`).

**Root Cause:** The design double-buffers the library so a failed or shrunken refresh can be rejected. The cost is about twice the library's in-memory size at peak. The snapshot path (`:304`) avoids this only because it runs when the library is empty.

**Reproduction / Trigger:** Use a provider of this size on a device with a 384 MB `largeHeap` limit and leave Relay open for more than 6 h (or force a refresh). The peak arrives during "Preparing series". No crash was recorded in this log, but the margin is about 40 MB, so a larger playlist or image-cache pressure at that moment would end in an out-of-memory kill.

**Recommended Fix:** Release the parts that are only needed for the comparison before building the new indexes. In `refresh`, after `RefreshGuard.check(old, fresh.counts)` passes, install the new raw lists and drop references to the old ones (`rawChannels = fresh.channels; movies = fresh.movies; series = fresh.series`) before running the derived-index work (languages, kinds, version groups). Do that work on the new lists only. Run `MemoryTrim`/`coil.imageLoader.memoryCache?.clear()` at the start of the refresh on `DeviceTier.slow` devices. Add a log line with `memory()` after the old lists are released, so the next log shows the gain.

#### F-02 · CI dependency downloads have no retry

**Location:** `.github/workflows/build.yml:65` (unit tests), `:300` (screenshots script: `bash .github/documentation-screenshots.sh`), and `gradle.properties`, which has no `org.gradle.internal.repository.*` retry settings.

**Current Behavior:** A transient error from a repository fails the whole job. During this audit window it happened four times:

| Run | Job | Failure |
|---|---|---|
| 49361035629 | TV screenshots | HTTP 429 from Maven Central |
| 49397336348 | build | Failed to transform kotlin-stdlib-jdk8 |
| 49399974759 | TV screenshots | HTTP 429 for junit, hamcrest and others |
| 49410329970 | build | Unit-test timeout; see the note below |

**Root Cause:** Gradle's default repository retries are low. Every job resolves the androidTest classpath separately, and a cache miss sends a burst of requests to `repo.maven.apache.org`, which rate-limits shared runner IPs.

**Reproduction / Trigger:** Dispatch several runs in quick succession, or run on a day with a cold dependency cache.

**Recommended Fix:**
1. Add to `gradle.properties`:
   ```properties
   systemProp.org.gradle.internal.repository.max.retries=6
   systemProp.org.gradle.internal.repository.initial.backoff=2000
   systemProp.org.gradle.internal.http.connectionTimeout=60000
   systemProp.org.gradle.internal.http.socketTimeout=60000
   ```
2. Put Google's Maven mirror of Maven Central first in `settings.gradle.kts`: `maven("https://maven-central.storage-download.googleapis.com/maven2/")` before `mavenCentral()`.
3. In the workflow, resolve once (`./gradlew :app:dependencies --configuration debugAndroidTestRuntimeClasspath`) inside a three-attempt shell retry loop before the emulator step, so a 429 never costs an emulator boot.

`XtreamCancellationTest.cancellationBeforeHeadersReleasesTheCallWithoutFailingOver` (`app/src/test/java/dev/relay/tv/data/XtreamCancellationTest.kt:24`, `withTimeout(8_000)` at `:35`) failed once in run 49410329970 and passed in every other run. It uses a real socket and a wall-clock timeout. Raising the timeout to 20 s, or driving the server with a latch instead of time, removes that flake.

#### F-03 · Fast-forward to the live edge can stall in buffering

**Location:** `app/src/main/java/dev/relay/tv/player/PlayerActivity.kt:1302`, `tsSeek(deltaSec)`; test `app/src/androidTest/java/dev/relay/tv/ReliabilityTest.kt:236`.

**Current Behavior:** Every pause-buffer seek replaces the media source (`player.setMediaSource(tsSource.createMediaSource(tsItem(item, target)))`, then `prepare()` and `play()`). Fast-forward near live clamps the target to just behind `b.written`, so the new source starts with almost no bytes available. In run 49399974759 (attempt 1) the device test failed with `Seeking in the buffer should resume playback (item=live:2, state=2 …)`: still BUFFERING when the wait ran out. It passed on re-run.

**Root Cause (unverified):** Re-preparing at the write head forces ExoPlayer to wait for its minimum buffer (`Buffer plan: 15000/60000 ms`) from a source that only grows in real time, so after a fast-forward to live it can sit buffering for many seconds. The failure is timing-dependent, which matches one failure and one pass.

**Reproduction / Trigger:** Live MPEG-TS channel with the pause buffer on → Pause → Rewind → Pause → Fast-forward. This is most likely on a slow source or a loaded device.

**Recommended Fix:**
1. In `tsSeek`, when `target` is within a few seconds of `b.written`, call `tsGoLive()` semantics instead: switch back to the direct live source (`setDirectLiveSource(item, attempt)`) rather than re-preparing the file at its tail.
2. Give `TimeshiftMath.seekTarget` a floor of `written - bytesPerSecond * 5`, so a seek never lands within 5 s of the write head.
3. In the test, also accept `playbackState == STATE_READY && playWhenReady` within 15 s.

#### F-04 · Guide requests hammer failing hosts and flood the log

**Location:** `app/src/main/java/dev/relay/tv/data/XtreamApi.kt:105`, `withHosts` (`AppLog.w("Api", "... failed on $h", e)`); `app/src/main/java/dev/relay/tv/data/HostHealth.kt:64`, `isServerFailure`.

**Current Behavior:** `withHosts` tries every saved host in order for each call. In the real log both hosts were rejecting `get_short_epg` (52 × HTTP 500 and 6 × 502 from one host, 58 × HTTP 403 from the other). So each channel's guide lookup made two failing requests, 48 lookups ended "Guide unavailable", and every failure was logged at warning level with a six-frame stack trace: 116 warnings and 1,032 stack lines. An HTTP 500 demotes the host (`isServerFailure`), but nothing stops the next lookup from trying both again.

**Root Cause:** There is no "all hosts failed for this action" back-off, and HTTP status failures are logged with their `Throwable`. That status is expected data, not an exception worth a stack.

**Reproduction / Trigger:** A provider whose `get_short_epg` returns 4xx or 5xx on every host while Live TV or Home rows ask for now/next. That was the reporting device's state on 12-14.

**Recommended Fix:**
1. Log status failures without the throwable: `if (httpCode > 0) AppLog.w("Api", "$action failed on $h: HTTP $httpCode") else AppLog.w("Api", "$action failed on $h", e)`.
2. Add an action-level breaker in `XtreamApi`: `private val actionDownUntil = ConcurrentHashMap<String, Long>()`. When every host fails for an `ITEM_ACTIONS` action, set `actionDownUntil[action] = now + 5 * 60_000`; at the top of `withHosts`, throw `IOException("$action unavailable (cooling down)")` without network while that time hasn't passed.
3. Log one line when the cool-down starts and one when it ends.

#### F-05 · Continue watching can offer an episode you only glanced at

**Location:** `app/src/main/java/dev/relay/tv/data/ContinueWatching.kt:27`, `ContinueItem.startedAfterFinished`.

**Current Behavior:** This was added in Plan 11 for the reported autoplay case (E7 finished, E8 opened for 4 s). A series' newest entry is offered when it is neither in progress nor finished and the entry before it in time is finished. The check never confirms that the newest episode follows the finished one, so finishing S1 E7 and then opening S1 E2 for a few seconds (to check a scene) makes Continue watching offer S1 E2 from the start.

**Root Cause:** The rule compares only time order and finished state, not episode order or the gap between the two entries.

**Reproduction / Trigger:** Finish any episode, open an earlier episode of the same series, leave within 30 s, then return to Home.

**Recommended Fix:** Require the autoplay signature, which is the newest entry starting within minutes of the finished one: `newest.key.takeIf { !newest.inProgress && !newest.finished && before.finished && newest.updated - before.updated <= 10 * 60_000L }`. Add a test next to `UpNextTest.anEpisodeJustStartedAfterAFinishedOneStaysInContinueWatching` with a 2-hour gap that expects the older, finished-series state (no card).

#### F-06 · Left/Right during the controls' fade-out

**Location:** `app/src/main/java/dev/relay/tv/player/PlayerActivity.kt:770` (`controllerShown = visibility == View.VISIBLE` in the `ControllerVisibilityListener`) and `:2432` (`val controlsUp = view.isControllerFullyVisible || controllerShown`).

**Current Behavior:** Plan 11 counts the fade-in as "controls up", so a quick second key isn't re-routed. Media3 reports `View.GONE` only after the hide animation ends, so during the roughly 250 ms fade-out Left/Right are passed to Media3, which focuses or re-shows its controls instead of seeking.

**Root Cause (inferred from the listener's timing; not reproduced on a device):** A single boolean is set on both edges of the animation, and only the end of the hide clears it.

**Reproduction / Trigger:** Film playing, controls showing → wait for their timeout to start hiding → press Right during the fade.

**Recommended Fix:** Drop the flag and remove the animation on TV, so visibility changes in one step. In player setup add `if (isTv) view.setControllerAnimationEnabled(false)`, then restore `controlsVisible = view.isControllerFullyVisible` and delete `controllerShown`.

#### F-07 · Phone page hardening (LAN only)

**Location:** `app/src/main/java/dev/relay/tv/companion/CompanionServer.kt:49` (`Executors.newFixedThreadPool(2)`), `:101` (`s.soTimeout = 15_000`), `:183` (`backup.json`), `:222` (`logs`).

**Current Behavior:**
- **What already holds:** the page needs a random 10-character path token (about 49 bits), refuses requests whose Host isn't the TV's own address literal (DNS-rebinding guard, `LanHttp.hostMatches`), checks Origin on POST, scopes each page (`CompanionScope`), escapes add-on hosts in HTML, strips keys from backups (`Backups.stripSettings`) and redacts credentials in logs (`AppLog.redact`). I checked the redaction against a real 482 KB log and found no credentials.
- **What remains:**
  - Two workers, each waiting up to 15 s for a request, so two idle connections from any LAN device block the page.
  - The backup (watch history, profiles) and the logs (provider host names) travel unencrypted over HTTP.

**Root Cause:** The fixed pool size and a single long timeout cover both the header read and the transfer, and the server is plain HTTP by design.

**Reproduction / Trigger:** From another device on the same network while the phone page is open: `nc <tv-ip> 8787` twice, leaving both open. The page then stops answering for 15 s each time.

**Recommended Fix:**
1. Set `s.soTimeout = 3_000` for `LanHttp.readHead` and raise it to 15 s only after the token path matched, i.e. split `LanHttp.read` so `route` sets the longer timeout.
2. Use `Executors.newCachedThreadPool()` capped by a `Semaphore(8)`.
3. Add `Referrer-Policy: no-referrer` to every response's `extra`, so the token never leaks in a Referer.

Cleartext is acceptable for a page that lives only while its QR code is on screen; say so on the page next to the backup button.

#### F-08 · Player closes before its first frame without a trace

**Location:** `app/src/main/java/dev/relay/tv/player/PlayerActivity.kt:400` (open line) and `:2645` `onDestroy`.

**Current Behavior:** In the real log, `get_series_info` failed with 403 at 14:21:48, then `Openepisode: FR - Numb3rs (118 in queue)` appears three times in 14 s with no `Ready`, no `First picture` and no error between them. Detailed logging was off at the time. Whether the viewer backed out or the player gave up silently can't be told from the log (unverified). The open line also lacks a space: `Openepisode`, `Openmovie`, `Openlive`.

**Root Cause:** Nothing logs a player that is destroyed before its first frame, so a silent failure and a deliberate Back look the same. The format string is `"Open${kind}: …"`.

**Reproduction / Trigger:** Open an episode whose stream is slow or failing and press Back before the picture appears.

**Recommended Fix:**
1. In `onDestroy`, `if (!firstFrameSeen) AppLog.i("Player", "Closed before the first picture after ${SystemClock.elapsedRealtime() - openedAt} ms (${if (isFinishing) "left" else "system"}; state ${player.playbackState}; error ${player.playerError?.errorCodeName ?: "none"})")`. The first-frame flag already exists for the `:1545` log line.
2. Change `:400` to `"Open ${kind}: …"`.

### Verification Coverage

| What | How | Result |
|---|---|---|
| Unit tests | `./gradlew :app:testDebugUnitTest` (local) | 1,095 run, 0 failed, 0 skipped |
| Static analysis | `./gradlew :app:lintRelease` + `.github/lint-gate.py` (local) | 23 issues, 0 critical |
| Device-test compile | `./gradlew :app:compileDebugAndroidTestKotlin` (local) | Compiles |
| Device tests (phone API 30 and TV API 34 emulators) | GitHub Actions runs 49414699884 (validation) and 49416809090 (release) | All passed, including the new sidebar tab round-trip and film-key tests |
| Release build | Run 49416809090 | v2.0.316 APK: SHA-256 matches GitHub's digest, signing certificate `165d1842…6b82`, `aapt2` badging correct |
| Real-device runtime evidence | The 2.0.305 log (482 KB, onn 4K Pro, Android 14) and backup supplied by the owner, read locally and never uploaded | Source of F-01, F-04, F-08; no crashes or OOM kills (every exit "package updated"); no leaked credentials |
| Security review by reading | `LanHttp`, `CompanionServer`, `PlayOnTv` (sealed commands, replay guard), `Updater` (signing-certificate check), `AppLog.redact`, `Backups.sanitize`, `Store` (write-behind, main-thread sync apply) | No exploitable issue beyond F-07 |

What could not be verified locally:
- **No device tests here:** the container has no KVM, so device tests ran only on CI emulators.
- **Your onn 4K Pro:** the Plan 11 fixes haven't been confirmed on it yet.
- **F-03 and F-06:** their root causes are inferred from code and one CI failure, not reproduced.
- **F-08:** why the player closed is unknown.
- **No live provider tests:** the test server is the repository's demo server, not real Xtream, TorBox or add-on endpoints.
- **Brief items that don't apply:** there's no dev server, SQLite database or CORS configuration in this project.

## Part 2: UI/UX & Frontend Design Audit

Method: I read every Compose screen in `app/src/main/java/dev/relay/tv/ui/` and the View-based player overlays in `player/`. I checked the design tokens (`ui/Type.kt`, `Palette` in `ui/Components.kt:123`) and computed WCAG contrast ratios from them. I also reviewed the 30 screenshots that CI captured from release run 49416809090 (21 at TV 1920×1080, 9 on phone). Relay is Jetpack Compose, not HTML/CSS: "stylesheets" here means the `Type` and `Palette` tokens, and "ARIA" means Compose `semantics { contentDescription }`.

What already works well, so it isn't flagged below:
- **Contrast:** every token pair passes WCAG AA. The weakest is `dim` on `surface2` at 4.84:1; body `text` on `surface2` is 12.1:1, and black on the `accent` focus fill is 11.9:1.
- **Accessible names:** icon-only controls get one from their wrapper (for example the phone Settings gear at `ui/NavShell.kt:280`).
- **Text size:** the smallest text is 12 sp (`Type.label`), which suits viewing from a sofa.
- **Remote navigation:** device tests now cover it, including choosing every tab from the sidebar.

### UI Defect & Design Table

| ID | Severity | View/Component | Location (file:line) | One-Line Summary |
|---|---|---|---|---|
| U-01 | P2 Medium | Guide (EPG) grid | `app/src/main/java/dev/relay/tv/ui/Guide.kt:519` | Every 30-minute cell cuts the end time off ("11:00 PM – 11:…"), so the grid never shows when anything ends |
| U-02 | P2 Medium | Home / browse rows | `app/src/main/java/dev/relay/tv/ui/Home.kt:815` | Recommendation rows load in above existing rows, shifting the page and (until Plan 11) leaving focus on a card pushed out of sight |
| U-03 | P2 Medium | Player controls | `app/src/main/java/dev/relay/tv/player/PlayerActivity.kt:609`, `:1869` | Media3's unthemed default controller sits beside Relay's own "Audio · Info", giving two settings entry points with different looks |
| U-04 | P2 Medium | Sources sheet | `app/src/main/java/dev/relay/tv/ui/SourcesSheet.kt:292`, `:388` | Status is shown by dot colour alone, and the legend's dots are all grey, so it can't explain them |
| U-05 | P2 Medium | Live TV / Guide toolbar | `app/src/main/java/dev/relay/tv/ui/Live.kt:382` | The chip shows "✓ List view" while the grid is on screen; it mixes an action label with a selected-state check |
| U-06 | Withdrawn | Buttons on phone | `app/src/main/java/dev/relay/tv/ui/Components.kt:887` | Not a defect: compact pills already have a 48 dp minimum height on every touch device (see the correction below) |
| U-07 | P2 Medium | Player overlays (architecture) | `app/src/main/java/dev/relay/tv/player/PlayerActivity.kt:1869`; `player/FailurePanel.kt:16`; `player/TimeshiftBar.kt:16` | Player UI is split between Android Views (own colours, white-fill focus) and Compose panels (accent border focus) inside a 2,684-line activity |
| U-08 | P3 Low | Settings (TV) | `app/src/main/java/dev/relay/tv/ui/Settings.kt:333`; icons `:96`, `:98`, `:100` | Each label and its summary sit about 1,000 px apart on a full-width row, and one wrench icon marks three different sections |
| U-09 | P3 Low | Guide toolbar | `app/src/main/java/dev/relay/tv/ui/Guide.kt:150` | "Jump to now" wraps onto its own row, costing about 70 px of guide height on every visit |
| U-10 | P3 Low | Player time display | `app/src/main/java/dev/relay/tv/player/PlayerActivity.kt:609` | Streams with no known length show "00:07 · 00:00", which reads as a broken duration |
| U-11 | P3 Low | Design tokens | `ui/Components.kt`, `ui/SourcesSheet.kt`, `ui/RatingsUi.kt`, `player/ChannelOverlay.kt`, `player/PlayerActivity.kt`, `ui/HomeHero.kt` | 32 literal `fontSize = N.sp` and about 60 literal `Color(0x…)` values bypass `Type` and `Palette` |
| U-12 | P3 Low | Home (re-renders) | `app/src/main/java/dev/relay/tv/ui/Home.kt:264`, `:454` | `HomeScreen` reads `catalog.minute` at its top, so the whole 1,251-line composable re-runs every minute |
| U-13 | P3 Low | Movies / Series / Home density (TV) | `app/src/main/java/dev/relay/tv/ui/Library.kt:1248`; `ui/Home.kt:801` | The hero takes 40% of the TV's height, leaving exactly one row of cards above the fold |

### Detailed Findings

#### U-01 · Guide cells always cut off the end time
**Location:** `app/src/main/java/dev/relay/tv/ui/Guide.kt:519`, `Text("${hhmm(e.start)} – ${hhmm(e.end)}", fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)`.

**Issue:** A 30-minute cell is about 230 px wide at 1080p. In 12-hour locales, "11:00 PM – 11:30 PM" at 13 sp needs about 300 px, so every cell in `guide.jpg` reads "11:00 PM – 11:…" or "1:00 AM – 1:30 …".

**User Impact:** The one question a guide answers, "when does it end?", is unanswered in every cell. Viewers have to open each programme.

**Concrete Redesign / Fix:** Format a compact range that fits:
- drop the meridiem from the start when both times share it ("11:00–11:30 PM");
- drop the minutes when they're zero ("11–11:30 PM");
- for cells narrower than 45 minutes, show only the start time and let the column ruler carry the rest.

Put this in a pure `GuideTimes.range(start, end, widthDp)` with unit tests. Keep the full range in the focused cell's info panel.

#### U-02 · Rows load in above existing content
**Location:** `app/src/main/java/dev/relay/tv/ui/Home.kt:815` (the Home `LazyColumn`), fed by `watchNext?.rows` (`Home.kt:515`). The same pattern applies to Library rows built by `rememberRowHeads`.

**Issue:** Top rated and other catalogue rows render first. "Recommended for you" and "Because you watched" arrive seconds later and are inserted above them, which shifts the whole column. This was the trigger for focus landing on an off-screen card. Plan 11 repairs focus after the shift (`focusGuard`), but the visible jump remains.

**User Impact:** The page jumps under the viewer's eyes shortly after opening, and a card they were heading for moves.

**Concrete Redesign / Fix:** Reserve the rows before their data exists:
- emit each Home row with a stable `key` and a fixed height from the first frame;
- while `watchNext == null`, render a `RowPlaceholder` (header plus 6 blank 16:9 or 2:3 cards in `Palette.surface`);
- if a row turns out empty, collapse it with `animateItem()` only when it sits below the focused row; otherwise keep its space until the next visit.

#### U-03 · Two player settings menus, one unthemed
**Location:** `app/src/main/java/dev/relay/tv/player/PlayerActivity.kt:609` (`setShowSubtitleButton(true)`, default Media3 controller, no custom `controller_layout_id`) and `:1869` (`topButton("Audio · Info")`).

**Issue:** `player-paused.jpg` and `phone-paused.jpg` show:
- Media3's stock bottom bar: Roboto, grey CC icon, a gear for speed and tracks, and a hairline seek bar with no thumb;
- low-contrast skip icons at about 50% alpha over video;
- Relay's own "Audio · Info" button top-right, which covers the same ground as the gear.

**User Impact:**
- Viewers don't know which menu holds audio tracks, subtitles or Switch source; the gear has no Switch source.
- The player looks like a different app from the rest of Relay.

**Concrete Redesign / Fix:**
1. Add `res/layout/relay_player_controls.xml`, set it with `app:controller_layout_id`, and keep the standard Media3 ids (`exo_play_pause`, `exo_progress`, `exo_position`, `exo_duration`).
2. Remove `exo_settings` and `exo_subtitle` from the layout, so "Audio · Info" (renamed "Options", opening on Switch source) is the single entry point.
3. Style `DefaultTimeBar` with `played_color = #3DDC97`, `scrubber_color = #E8EEF7`, a 4 dp bar and an 8 dp scrubber.
4. Give the skip glyphs full opacity on a 40% black disc.

#### U-04 · Colour-only source status with a grey legend
**Location:** `app/src/main/java/dev/relay/tv/ui/SourcesSheet.kt:292` and `:388`. The legend text `"● Ready plays now · ● Download first… · ● Unverified…"` is drawn entirely in `Palette.dim`.

**Issue:** Each source row starts with a green, amber or grey dot, but the legend's three dots are the same grey. Status is conveyed by hue alone.

**User Impact:** Viewers can't tell which colour means "plays now", and people with red-green colour blindness can't separate green from amber at all.

**Concrete Redesign / Fix:**
1. Render the legend as a `Row` of three `StatusDot(color)` and label pairs that use the row colours.
2. Give the status a shape as well as a colour: a filled dot for ready, a ring for download-first, a dashed ring for unverified.
3. Add the state to each row's `semantics { stateDescription = "Ready to play" }`.

#### U-05 · Ambiguous guide/list toggle
**Location:** `app/src/main/java/dev/relay/tv/ui/Live.kt:382`, `Chip(if (ui.liveGrid) "List view" else "Guide", ui.liveGrid, "tb:grid")`.

**Issue:** With the grid showing, the chip reads "List view" (an action) yet is drawn as selected with a check (a state). `guide.jpg` shows "✓ List view" above a guide grid.

**User Impact:** Viewers read it as "list view is on" while looking at a grid, and hesitate before pressing it.

**Concrete Redesign / Fix:** Replace the toggle with two segmented chips, "List" and "Guide", where the current mode is selected (`Chip("List", !ui.liveGrid, "tb:list")` and `Chip("Guide", ui.liveGrid, "tb:grid")`). Keep the `tb:grid` key for focus memory and tests.

#### U-06 · Compact pills are under-size touch targets (withdrawn)
**Correction (Batch 1):** This finding was wrong. `PillButton` applies `.defaultMinSize(minHeight = minTouch)` (`Components.kt:886`). `minTouch` is `DeviceTier.current.minTouchDp`, which is 48 dp on every non-TV device (`DeviceTier.of` uses `fast(...)` or `standard(touch = !tv)`), and `DeviceTierTest` already asserts it. The 36 dp estimate counted the padding but missed that minimum. No code changed. The original text follows for the record.

**Location:** `app/src/main/java/dev/relay/tv/ui/Components.kt:887` (`padding(vertical = if (compact) 8.dp else 11.dp)` around 14 sp text).

**Issue:** About 8 + 20 + 8 = 36 dp tall. Compact pills are used on phones for Sources, the Season picker and episode actions, as in `episode-sources-phone.jpg`.

**User Impact:** Mis-taps on phones, especially Sources next to Play.

**Concrete Redesign / Fix:** Add `.defaultMinSize(minHeight = 48.dp)` to the outer `Focusable` when `!rememberIsTv()`, or use `Modifier.minimumInteractiveComponentSize()`. Keep the visual pill at 36 dp centred inside the 48 dp hit area, so the layout doesn't grow.

#### U-07 · Player UI split across two toolkits
**Location:**
- `app/src/main/java/dev/relay/tv/player/PlayerActivity.kt:1869` (`topButton`, which uses its own `TOP_IDLE`/`TOP_FOCUSED` colours);
- `player/FailurePanel.kt:16` and `player/TimeshiftBar.kt:16` (Views);
- versus `player/PlayerOptions.kt` and `ui/SourcesSheet.kt` (Compose, `Palette` and `Focusable`).

**Issue:**
- **Two focus styles:** View buttons focus as a white fill with black text, while Compose panels focus with a green border. Both appear in one screen.
- **Duplicated tokens:** colours and sizes are defined twice.
- **One huge class:** a 2,684-line activity owns layout, keys, timeshift and sources.

**User Impact:** Focus looks different in each player panel, so it's harder to see where you are with the remote. Every player change risks regressions, as Plan 10 and 11 showed.

**Concrete Redesign / Fix:**
1. Move the top bar, failure panel, timeshift bar, Up next card and reminder into one Compose `PlayerChrome(state: PlayerChromeState)` hosted in a single `ComposeView` over the `PlayerView`.
2. Reuse `Focusable` and `PillButton`, and expose `PlayerChromeState` (`topBarVisible`, `failure`, `timeshift`, `upNext`) from a `PlayerViewModel`.
3. Leave `PlayerActivity` responsible only for ExoPlayer, keys (`PlayerKeys`) and lifecycle.

#### U-08 · Settings rows on TV read as two columns
**Location:** `app/src/main/java/dev/relay/tv/ui/Settings.kt:333` (top-level list); icons at `:96` (Storage, `Icons.Filled.Build`), `:98` (Backup, `Build`) and `:100` (Advanced, `Build`).

**Issue:** In `settings.jpg` each label is at the left edge and its summary at the right edge of an 1,640 px row; the eye travels about 1,000 px per line. The same wrench icon marks three unrelated pages, and `Account & sync` uses the gear that also means Settings in the sidebar.

**User Impact:** Settings is slow to scan, and the icons don't help anyone find anything.

**Concrete Redesign / Fix:**
1. Cap the list at `widthIn(max = 880.dp)` on TV.
2. Put the summary under the label (`Type.small`, `Palette.dim`) instead of right-aligned.
3. Give each page a distinct icon: Storage `Icons.Filled.Storage`, Backup `Icons.Filled.Backup`, Advanced `Icons.Filled.Tune`, Account `Icons.Filled.AccountCircle`.

#### U-09 · "Jump to now" takes a row of its own
**Location:** `app/src/main/java/dev/relay/tv/ui/Guide.kt:150`.

**Issue:** The Live toolbar is already full at 1920 px. "Jump to now" therefore lands on a second line (`guide.jpg`) and pushes the grid down by one chip height.

**User Impact:** One fewer channel row is visible in the guide.

**Concrete Redesign / Fix:** Move "Jump to now" into the time ruler row, left of the first time label, where the date "Mon 14 Dec" sits now. Show the date as the button's second line.

#### U-10 · Unknown duration shows "00:00"
**Location:** `app/src/main/java/dev/relay/tv/player/PlayerActivity.kt:609` (default controller; `exo_duration` shown unconditionally).

**Issue:** With `player.duration == C.TIME_UNSET` (common for IPTV VOD and TS streams), Media3 prints "00:00", so the bar reads "00:07 · 00:00".

**User Impact:** It looks like a broken or zero-length film.

**Concrete Redesign / Fix:** In a `Player.Listener.onTimelineChanged`/`onEvents`, set `findViewById<View>(R.id.exo_duration).isVisible = player.duration != C.TIME_UNSET` and hide the separator with it. With U-03's custom layout this becomes one binding.

#### U-11 · Token drift
**Location:** literal sizes in `ui/HomeHero.kt` (5), `ui/Onboarding.kt` (4), `ui/PersonDetail.kt` (3), `ui/ContinueCard.kt` (3) and others (32 in total). Literal colours in `ui/Components.kt` (15), `ui/SourcesSheet.kt` (7), `player/PlayerActivity.kt` (7), `ui/RatingsUi.kt` (6) and `player/ChannelOverlay.kt` (5).

**Issue:** The type scale and palette exist but are bypassed. Some bypasses are legitimate brand colours (rating logos); many are near-duplicates of `Palette` values.

**User Impact:** Small inconsistencies in size and colour between screens, and the neutral theme (`Palette.neutral`) doesn't reach hard-coded colours.

**Concrete Redesign / Fix:**
1. Add the missing steps to `Type` (`display = 40.sp` for hero titles, `hero = 28.sp`).
2. Move overlay colours into `Palette` (`scrim`, `overlay`, `badgeBg`), and keep brand colours in a separate `BrandColors` object.
3. Add a unit test that greps `ui/` and `player/` for `fontSize = [0-9]` and `Color(0x` outside an allowlist, the same way the repository's settings-split test guards `Settings`.

#### U-12 · Home re-runs every minute
**Location:** `app/src/main/java/dev/relay/tv/ui/Home.kt:264` and `:454` (`catalog.minute` read in the `HomeScreen` body).

**Issue:** The read exists so the kids bedtime gate and remaining time refresh, but it subscribes the entire `HomeScreen` scope. Every minute, all `remember` keys and derived lists are re-evaluated.

**User Impact:** Small jank once a minute on 2 GB TVs; the log's `I/Frames: [browse]` lines show 95th-percentile frame times of 47–117 ms.

**Concrete Redesign / Fix:** Scope the read with `val blockedKid by remember { derivedStateOf { catalog.minute; profile?.takeIf { catalog.kidsGate() == KidsAge.BLOCKED } } }` and do the same at `:454`, so only those values invalidate when the minute ticks.

#### U-13 · One row of content per TV screen
**Location:** `app/src/main/java/dev/relay/tv/ui/Library.kt:1248` and `ui/Home.kt:801` (`heroHeight = maxHeight * 0.40f` on TV).

**Issue:** On `movies.jpg` the hero (title, metadata, a 7-logo ratings row, then whitespace) fills the top 40%. The first row of 2:3 cards fills the rest, and its titles touch the bottom edge.

**User Impact:** Browsing takes many Down presses, and the next row is never previewed, so there's no cue that more exists below.

**Concrete Redesign / Fix:** Lower the TV hero to `maxHeight * 0.30f` and keep its metadata to two lines (ratings on the metadata line). Cards at about 300 px tall then fit a full row plus the next row's header and the top 25% of its posters, which cues that more rows exist below.

## Part 3: Combined Prioritized Action Matrix

Ordered within each group by impact for effort.

| Group | ID | Area | Change | Effort | Impact |
|---|---|---|---|---|---|
| Quick Wins | U-01 | Guide | Compact time ranges that fit 30-minute cells (`Guide.kt:519`) | S | High: every guide cell |
| Quick Wins | U-04 | Sources | Coloured, shaped legend and per-row state description (`SourcesSheet.kt:292`, `:388`) | S | High: choosing a source |
| Quick Wins | U-05 | Live TV | "List" and "Guide" segmented chips (`Live.kt:382`) | S | Medium |
| Quick Wins | F-05 | Continue watching | Require autoplay timing in `startedAfterFinished` (`ContinueWatching.kt:27`) | S | Medium |
| Quick Wins | F-06 | Player | `setControllerAnimationEnabled(false)` on TV; drop `controllerShown` (`PlayerActivity.kt:770`, `:2432`) | S | Medium |
| Quick Wins | U-10 | Player | Hide `exo_duration` when unknown (`PlayerActivity.kt:609`) | S | Medium |
| Quick Wins | F-04 | Networking | Log HTTP status without stack; 5-minute per-action cool-down (`XtreamApi.kt:105`) | S | Medium: log size and requests |
| Quick Wins | F-08 | Player | "Closed before first picture" log line; fix the "Openepisode" typo (`PlayerActivity.kt:400`, `:2645`) | S | Medium: diagnosis |
| Quick Wins | U-08, U-09 | Settings, Guide | Narrow Settings list and distinct icons; move "Jump to now" into the ruler | S | Low–Medium |
| Core Reliability Fixes | F-01 | Catalog | Release the old library before indexing the new one (`Catalog.kt:590`) | M | High: avoids OOM on large playlists |
| Core Reliability Fixes | U-02 | Home / browse | Placeholder rows with stable keys and heights while recommendations load (`Home.kt:815`) | M | High: no layout jump, focus stays put |
| Core Reliability Fixes | F-03 | Live pause buffer | Return to the live source near the write head; 5 s seek floor (`PlayerActivity.kt:1302`) | M | Medium |
| Core Reliability Fixes | F-02 | CI | Gradle repository retries, Maven mirror, pre-resolve with retry (`gradle.properties`, `.github/workflows/build.yml:65`) | S | High: fewer red builds |
| Core Reliability Fixes | F-07 | Phone page | 3 s header timeout, bounded pool, `Referrer-Policy` (`CompanionServer.kt:49`, `:101`) | S | Low |
| Core Reliability Fixes | U-12 | Home | Scope `catalog.minute` with `derivedStateOf` (`Home.kt:264`, `:454`) | S | Low–Medium: TV jank |
| Structural Refactors | U-03 | Player | Custom Relay controller layout; one Options entry point (`PlayerActivity.kt:609`, `:1869`) | M | High: player clarity |
| Structural Refactors | U-07 | Player | Move View overlays into one Compose `PlayerChrome` with a `PlayerViewModel` | L | High: consistency and safer changes |
| Structural Refactors | U-11 | Design system | Complete `Type`/`Palette`, add `BrandColors`, add a lint-style unit test | M | Medium |
| Structural Refactors | U-13 | Browse | 30% TV hero with two-line metadata, so a second row peeks in | M | Medium |

Effort: S = under a day, M = 1–3 days, L = about a week. No P0 or P1 item was found in either part; the P2 items above are the next release's candidates.

## Batch 1 status

Implemented on `modern-watch-next` after the audit. Local checks: 1,101 unit tests run with 0 failed (6 new in `GuideTimesTest`); device tests compile; lint 24 issues, 0 critical, identical to the unchanged code.

| ID | Status | What changed |
|---|---|---|
| U-01 | Done | New pure `ui/GuideTimes.kt` (`range`, `full`, `single`) with `app/src/test/java/dev/relay/tv/ui/GuideTimesTest.kt`. Cells show "11–11:30 PM", or the start only below 45 minutes. The focused cell shows the whole range, and screen readers always get it. The guide has no separate info panel, so the full range lives on the focused cell |
| U-04 | Done | `StatusDot` draws ready as a filled dot, download-first as a ring and unverified as a dashed ring. `SourceLegend` uses the real marks and colours in both layouts. Each row has a `stateDescription` |
| U-05 | Done | TV toolbar has segmented "List" (`tb:list`) and "Guide" (`tb:grid`, key kept) chips |
| U-06 | Withdrawn | Already 48 dp on touch devices; see the correction above |
| U-08 | Done | TV Settings list capped at 640 dp. The 880 dp in this review was a unit slip: a 1080p TV is 960 dp wide, so 880 dp never narrowed the row, and the old `fillMaxWidth().widthIn(max = 900.dp)` never applied a cap at all, summary under each label, distinct icons (`AccountCircle`, plus `RelayIcons.Storage`, `Backup` and `Tune` drawn from Material path data, since only `material-icons-core` is a dependency). `settings:<PAGE>` keys kept |
| U-09 | Done | "Jump to now" sits in the ruler's channel column over the date; the separate row above the guide is gone |
| U-10 | Done | `showDurationIfKnown()` hides `exo_duration` and its "·" until the length is known |
| F-06 | Done | `setControllerAnimationEnabled(false)` on TV; `controllerShown` removed; key routing uses `isControllerFullyVisible` |
| F-08 | Done | Log reads "Open episode: …"; `onDestroy` logs "Closed before the first picture after … ms (left/system; state; error)" when no frame was drawn |

### Batch 1 follow-ups

| Item | Finding | Change |
|---|---|---|
| Focused 30-minute guide cell | In `guide.jpg` (run 49690921258) the focused cell reads "1–1:30 AM" in full. Longer ranges ("11:45 PM–12:15 AM") can exceed 30 minutes of width | The focused cell's time now scrolls (`basicMarquee`) instead of ending in "…" |
| U-10 duration | Media3 1.8.0 `PlayerControlView` only calls `durationView.setText(...)`, never its visibility, so a hidden duration stays hidden across control toggles. `showDurationIfKnown()` runs on timeline, item and state changes, so a known-length item shows it again. The "·" is the unnamed `TextView` before `exo_duration` in `exo_time` | None needed |
| F-08 first frame | `firstFrameSeen` was set in `onRenderedFirstFrame()` but never reset, so a new episode or channel that closed before its picture went unlogged | `onMediaItemTransition` resets `firstFrameSeen` and `openedAt` when the media item ID changes (a pause-buffer seek keeps the ID) |
| U-08 width | 880 dp is wider than the 960 dp of a 1080p TV leaves beside the sidebar | Capped at 640 dp (`d3f97cc`); to be checked in the next gallery |

## Batch 2 status

Local checks: 1,113 unit tests run with 0 failed; device tests compile; lint 24 issues, 0 critical (same as before).

| ID | Status | What changed |
|---|---|---|
| F-01 | Done | `Catalog.applyParsed` drops each previous list (`prevCh`, `prevMv`, `prevSr`) as soon as its stage has used it, instead of holding all three until the end. Stages still install whole, so screens never see new lists with old indexes. On non-fast tiers (every TV) a refresh first clears Coil's image memory cache. Memory is logged after commit, after each release and when the refresh ends. `ParsedCatalog` is untouched: its lists are the very objects the stages install |
| F-02 | Done | Gradle repository retries and 60 s timeouts in `gradle.properties`; Google's Maven Central mirror before `mavenCentral()` in `settings.gradle.kts`. Both emulator jobs run `:app:dependencies --configuration debugAndroidTestRuntimeClasspath` and then build `:app:assembleDebug :app:assembleDebugAndroidTest` (the report fetches only metadata; the build downloads the jars the 429s hit) in a three-attempt loop before the emulator boots. `XtreamCancellationTest` waits on a server-side `CountDownLatch`; its timeouts are 30 s hang guards only |
| F-03 | Done | `TimeshiftMath.goesLive` decides on the requested place before any clamp; forward seeks land no closer than `LIVE_LEAD_SEC` = 5 s to the newest byte. Going live restarts in the pause buffer at that lead (`liveTarget`), not `setDirectLiveSource`, which would open a second provider connection beside the recorder. `AT_LIVE_SEC` = 7 s keeps the bar hidden and Left/Right as live keys after going live. `ReliabilityTest` waits up to 15 s for `STATE_READY && playWhenReady` after the fast-forward |
| F-04 | Done | HTTP status failures are logged as one line without a stack. `ActionBreaker` pauses an item request (`ITEM_ACTIONS`) for 5 minutes after it fails on every server 3 times in a row, keyed by provider (servers and user name) and action. An answer resets it; a manual refresh (`Catalog.load(force = true)`) clears it. One log line when a pause starts, one when it ends or is cleared. Three failures rather than one, because a single missing title answers 404 too |
| F-05 | Done | `startedAfterFinished` requires the started episode to be the very next one (next in the season, or E1 of the next season) when both carry "S1 E8"-style numbers, at any distance in time (`data/EpisodeOrder`, now shared with the player). Without numbers it needs a start within 10 minutes. Watch history keeps no queue index, so that signal isn't available |
| U-12 | Done | `catalog.minute` is read inside `remember(profile) { derivedStateOf { … } }` for `blockedKid` and `kidsAge`, so the minute's tick recomposes `HomeScreen` only when the result changes |

## Batch 3 status

Local checks: 1,120 unit tests run with 0 failed (4 new in `WatchNextCacheTest`); device tests compile; lint 24 issues, 0 critical (same as before).

| ID | Status | What changed |
|---|---|---|
| U-02 | Done | Cause: Home keyed the recommendation rows to a stamp built from the history head, `libraryVersion` and `langVersion`, so any of those changing dropped every row until the new set arrived. Now stale-while-revalidate: `Suggestions.shown(stamp)` returns the current set when the stamp matches, else the last good set for the profile, re-filtered for the profile's kids rating and language rules. The last good set is also written per profile to `filesDir/watchnext/<profile>.json` (`ui/WatchNextCache.kt`, an encoder and decoder that look titles up in the catalog and drop any that have gone), so a cold start draws real rows with their real keys on the first frame once the catalog is loaded. No placeholders: a profile with no recommendations gets no gap. Rows keep the order chosen in Settings rather than being moved below Continue watching and Live. Library rows were already stale-while-revalidate (`rememberRowHeads`, Plan 9). `focusGuard` and the row keys are unchanged |
| U-03 | Done | `res/layout/relay_player_view.xml` (a `PlayerView` with `app:controller_layout_id`) and `res/layout/relay_player_controls.xml`. Media3 IDs kept: `exo_play_pause`, `exo_prev`, `exo_rew`, `exo_ffwd`, `exo_next`, `exo_progress`, `exo_position`, `exo_duration`; no `exo_settings` or `exo_subtitle`. `DefaultTimeBar`: played #3DDC97, scrubber #E8EEF7, 4 dp bar, 8 dp scrubber. Centre buttons draw Media3's glyphs at full opacity on a 40% black disc; a focused disc gets a 3 dp accent ring. The "·" before `exo_duration` is still the unnamed `TextView` just before it, so U-10's `showDurationIfKnown()` binds unchanged. The top-right button reads "Options" and opens on Switch source as before. Media3's gear also held playback speed, so Options gains a "Playback speed" row (0.75×–2×, films and episodes only); the brief didn't ask for this, but without it speed would have been lost. `TvNavigationTest` and `DocumentationScreenshotsTest` look for "Options" |
| U-13 | Done | TV hero is `maxHeight * 0.30f` on Home and on Movies/Series (`Library.kt`). On TV the hero's ratings move onto the metadata line (`RatingsRow(maxLines = 1)`, compact chips), so the hero text is title, one metadata line and one secondary line. The text column may now be 640 dp wide (was 560) so that line fits. The featured and compact layouts are unchanged |

To re-check visually after the next run with screenshots:

| Screen | Gallery image | Look for |
|---|---|---|
| Home, TV | `home.jpg` | Hero at 30%; a full first row and the second row's header with the top of its posters; ratings on the metadata line without clipping |
| Movies / Series, TV | `movies.jpg`, `series.jpg` | Same as Home; badges on the hero not overlapping |
| Player, TV | `player-paused.jpg` | Green played bar, light scrubber, discs behind the centre buttons, no CC or gear |
| Player, phone | `phone-paused.jpg` | The same controls at phone size, nothing cut off at the bottom |
| Options panel | `audio-info.jpg` | "Options" panel with Switch source first and the new Playback speed row |
| Home after an update (device only) | none | Recommendation rows present on the first frame after relaunch, no rows sliding in |

### Batch 3 follow-ups (gallery of run 49706109760)

| Item | Finding | Change |
|---|---|---|
| U-13 Home | `home.jpg`: a full row of Continue watching, then the second row's header and about half of its cards above the fold. Ratings sit on the metadata line without clipping | None needed |
| U-13 Movies / Series | `movies.jpg`: the first row was fully visible, but the second row showed only its header and about 10 px of its posters. The chip bar (Browse all, Categories, Filter), which Home doesn't have, sits under the hero and took the room | On a TV, the hero plus the chip bar now share the 30% (`maxHeight * 0.30f - TV_CHIP_BAR`, 50 dp): a 111 dp hero, which still holds the title and both metadata lines (about 80 dp). To re-check in the next gallery |
| U-03 controls | `player-paused.jpg`, `phone-paused.jpg`: discs behind the centre buttons, a 3 dp accent ring on the focused disc, no CC or gear button. An unknown duration hides its "·" and length (U-10) | None needed |
| U-03 skip glyphs | They show dimmed in the gallery because the sample stream can't seek, so Media3 disables those buttons (alpha 0.33). A seekable film shows them at full opacity | Left as is: full opacity on a button that does nothing would mislead |
| U-03 Options | `audio-info.jpg`: the panel opens on Switch source and the Playback speed row fits | None needed |

## Batch 4 status

### Commit A: LAN hardening and design tokens

Local checks: 1,128 unit tests run with 0 failed (4 new in `LanHardeningTest`, 4 in `DesignTokensTest`); device tests compile; lint 24 issues, 0 critical.

| ID | Status | What changed |
|---|---|---|
| F-07 | Done | The request line and headers must all arrive within 3 s. That is a deadline for the whole head (`LanHttp.Deadline`), not only per read, so a client dripping one byte at a time can't hold a worker. Only a path the page answers (its secret code, or `/pair/`) gets the 15 s timeout for the body and the answer (`CompanionServer.pathAllowed`). Connections go to a cached thread pool through `LanAcceptor`, with up to 8 at once (`Semaphore(8)`, `tryAcquire`). Any more are closed at once, so the accept loop never waits; a log line at the 1st, 2nd, 4th, 8th… turned away. Every answer carries `Referrer-Policy: no-referrer`. The backup section says the file goes over the home network as plain HTTP, only while the QR code is showing. `PlayOnTv` keeps its own two-thread pool: it only takes sealed commands, and F-07 didn't cover it |
| U-11 | Done | `Type` gains `subtitle` 18, `headline` 24, `hero` 28, `display` 40 and `wordmark` 54. `Palette` moves to `ui/Palette.kt` and gains the shared overlay colours:<br>• `scrimSoft`, `scrim`, `badgeBg` and `scrimStrong` (black at 40, 60, 80 and 93%);<br>• `overlay`, `overlayStrong` and `overlayButton`, derived from `bg` and `surface2`, so the neutral theme now reaches the player's panels;<br>• `alertBg`, `dangerBg`, `live`, `logoTile`, `logoInitials`, the four source-status colours, `textSoft`, `onImage` and `subtitleYellow`.<br>IMDb, TMDB, Trakt and Rotten Tomatoes colours live in `ui/BrandColors.kt`. Every `fontSize = N.sp` (including conditional ones), `Color(0x…)` and View `0x…toInt()` under `ui/` and `player/` now uses a token: 43 text-size sites and 77 colour literals. Sizes moved to the nearest step; the two 11 sp labels went up to 12 sp, per `Type`'s own rule. `DesignTokensTest` fails on any new literal outside `Type.kt`, `Palette.kt` and `BrandColors.kt`, and checks that the scale climbs and that the overlays follow the theme |

### Commit B: player overlays in one Compose layer

Local checks: 1,140 unit tests run with 0 failed (12 new in `PlayerChromeTest`); device tests compile; lint 24 issues, 0 critical.

| ID | Status | What changed |
|---|---|---|
| U-07 | Done | Media3's `PlayerView` and the XML control bar from U-03 are unchanged. The View overlays around them (the top bar's TextViews, `FailurePanel`, `TimeshiftBar`, `UpNextCard`, `ReminderBanner`) are gone. In their place, one `PlayerChrome(state)` composable sits in one `ComposeView` over the PlayerView, built from `PillButton`, `Palette` and `Type`, so focus looks as it does everywhere else. `PlayerViewModel` owns `PlayerChromeState` (controls and top buttons, `failure`, `timeshift`, `upNext`, `reminder`) and its rules: what still-watching and time's-up offer, Up next never over a failure, the reminder going after 30 s. `PlayerActivity` keeps ExoPlayer, `PlayerKeys` and the lifecycle; the failure actions and top buttons are `when` blocks over `FailureAction` and `TopId`. `UpNextRules` moved to its own file, unchanged |
| U-07 focus | Done | View `nextFocus*` links can't reach Compose, so the activity moves focus across, by a pure table (`PlayerKeys.handoff`):<br>• Up from a control button reaches the right-most top button;<br>• Up from the seek bar is left to Media3;<br>• Down from the top bar returns to the first shown control;<br>• Up from the top bar, and Up with no top bar, stay put.<br>Inside a panel, `ChromeGrid` moves along rows and between them and stops at every edge; every arrow is consumed, so focus never slips onto the video. The failure panel opens on its first button. An arrow or OK while it is up but unfocused puts focus there instead of acting behind it. A focus flag left over by a removed top bar is cleared, and hiding the controls restores their 4 s time-out. Tests:<br>• `PlayerChromeTest`: the hand-off table, every grid move landing on a button, failure rows, and the view model's rules on a test clock;<br>• `TvNavigationTest.filmArrowKeysOpenOptionsAndMoveThroughTheControls`: Left, Right and Up stay on Options, and the round trip works twice;<br>• new `TvNavigationTest.playerFailurePanelKeepsTheRemoteInside`: Retry focused on open, every edge holds, rows move.<br>`SourcesDeviceTest` now finds the failure panel's buttons through Compose |

Not migrated: the seek readout, pause title, stats box and the "Play on TV" dialog stay as they were. The brief's list was the top bar, failure panel, timeshift bar, Up next and reminder.

### Pre-release checks (run 49709793391)

| Check | Result |
|---|---|
| Run | Build, phone screenshots and device-check (every instrumented test on a phone, including `SourcesDeviceTest`'s Compose failure-panel lookups) passed. The TV leg failed two tests: Up did reach the top bar (focus `pc:options`), but the tests looked for the label "Options" in the focused node's text, which UI Automator doesn't report for the Compose button. They now read the key. `playerFailurePanelKeepsTheRemoteInside` passed |
| Movies / Series hero band | `movies.jpg`: title, the metadata line with seven ratings, and the language line are unclipped, with about 45 px before the chip bar. The second row's posters show from y 976 (about 104 of 360 px, ≈29%) with their badges. `series.jpg`: the same band; the second row shows about 74 px (≈20%), because two-line titles make the first row taller. A long title stays on one line ending in "…", and ratings that don't fit are dropped (`RatingsRow(maxLines = 1)`), so nothing wraps into the chip bar |
| `WatchNextCache` per provider | It wasn't: the file and the in-memory copy were per profile only, so after switching provider an old id could come back as another title. Each save now carries `providerKey` (a SHA-256 of the user name and the normalised, sorted servers; no server name is stored). A save for another provider, or one from before the field, is never read back, and the in-memory copy is keyed by provider and profile. Tested in `WatchNextCacheTest` |
| Back on the failure panel | Back (never consumed by Compose; it reaches `onBack`) leaves the player after saving progress, as the still-watching wording says; the TV test now checks that the activity closes. Back out of the source picker opened from "Choose another source" left focus nowhere until the next arrow (the panel's rescue then took it); it now goes straight back to the panel |
