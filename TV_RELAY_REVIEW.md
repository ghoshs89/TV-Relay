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
