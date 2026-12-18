# Relay: what the plans did, and what they found out

## Pre-release audit fixes (after 2.0.364)

A read-only defect audit of everything since 2.0.267, and two follow-up checks before merging, found the problems below; all are fixed with unit tests, and the TV emulator now also checks dialog focus.

| Area | Problem | Now |
|---|---|---|
| Playback | The bundled FFmpeg video decoder reports any picture size as supported, so Media3 chose it over the TV's own decoder for 4K titles the TV reports as beyond its limits (cinema crops, high HEVC levels, H.264 High 10) | Above 1080p FFmpeg reports "beyond limits" too, so the TV's decoder (listed first) keeps them; FFmpeg still plays what the TV can't decode at all |
| Live TV | Radio and info channels with a still picture were taken for frozen and reconnected every few seconds; catching up with live in the pause buffer restarted streams that were at live; a network drop paused guide requests for 5 minutes; one channel's dead stream demoted its server for the whole library; a working server found by failover was forgotten without the pause buffer | The frozen-picture check only watches a picture it has seen move and gives up after two per channel; catch-up needs a real stall; only servers that answered and failed pause a request; stream failures no longer count against a server; the server that works becomes the preferred one |
| Downloads | A short add-on or TorBox outage counted as "copy gone": a chosen copy failed and a season episode switched to the provider's copy, deleting its progress; TorBox server errors and timeouts were final when their body named a code; a provider copy could be requested with the chosen file's extension | Outages are retried with the transfer's backoff and keep the pick; every TorBox 408 and 5xx is temporary while used-up quotas stay final; the provider's own container is looked up (library, then the provider) before a provider copy starts, never guessed or saved unconfirmed, and a resumable older download keeps its partial file |
| Phone page and Play on TV | Pairing paths took a 4 MB body from anyone with no deadline; reads could outlast a deadline by a whole read timeout; a malformed length read as an empty body; Play on TV queued connections without end; both listened to VPN and mobile-data peers; log downloads shared one file and were built on the main thread | Pairing answers only while joining and takes 16 KB; every read is capped by the time left (never "no timeout"); lengths are checked; both use the same connection limit; only home-network peers are served; logs are built in memory and scrubbed again on the way out |
| TV screens | "What this device can play" was taller than a 540 dp screen with rows the remote couldn't reach; a freshly opened dialog could be left with nothing focused when its window composed a frame late | Close sits at the top and every row takes focus; InitialFocus tries on every frame for up to a second, so dialogs open with focus on their first control |

## Cinematic Android TV Home

Released in 2.0.357. Home uses a fixed-height backdrop behind a 52 dp navigation rail. It fits three Continue watching cards on a standard TV and gives portrait posters more space. The hero shows IMDb and Rotten Tomatoes when available, and browsing keeps language tags and wide previews.

The same application code was benchmarked in build 356. Home browse p95 rose from 73.6 ms on 2.0.352 to 120.0 ms in one emulator run per revision. Total PSS grew by 11.2 MB and 8.6 MB respectively from the post-playback checkpoint to the end of each run. Repeat the measurements and check D-pad response and memory on an onn 4K Pro before stable promotion.

## Source continuity and download recovery

Switching an episode source discards older automatic matches for upcoming episodes. Failed downloads open the exact title or episode in the replacement picker. Season downloads open their destination after resolving the source, and temporary add-on failures leave the transfer available for retry. The phone source heading stays visible while scrolling. Storage includes the discovery allowance in the cache budget.

## After 2.0.328 on a real TV

| Report | Cause | Now |
|---|---|---|
| Down from the first Continue watching card jumped to the 4th card | An episode's card has two extra lines, so it was taller than the film cards beside it; Compose counts a taller card in the same row as "below" the focused one | When the row holds an episode every card keeps room for those lines, so all are one height and Down leaves the row ([`ContinueCard`](../app/src/main/java/dev/relay/tv/ui/ContinueCard.kt)); a TV test repeats the reported case |
| Two crashes with only "Java crash" in the log | Almost certainly out of memory (a 264,000-title library near a 384 MB limit); writing the crash report needed memory too, so none was saved | A 2 MB reserve is freed first so the report is always written, with heap and native memory; the minute frame line also logs memory, to find the cause from the next log |
| Android closed Relay after playback on a 2 GB TV (461 MB) | The new memory lines: heap 151 MB and native 35 MB on Home, then 230 MB and 119 MB a minute into a film, with the whole library still loaded | 40 MB player buffer below 3 GB of RAM; opening the player empties the picture cache (and the guide caches for films and episodes); closing it collects the freed memory before Home draws again. Emulator: 114 MB after playback, down from 154 MB |
| Continue watching labels took three lines | Room reserved for the episode lines on every card | One line per card ("S1 E1 · Game of Thrones" for an episode) |
| Titles under the cards wasted space; posters could show more | Text sat in a panel below each Continue watching picture | Continue watching titles sit on the picture over a dark fade (one line on phones). On a TV, a poster in a Home, Movies or Series row widens to its landscape picture and logo after focus rests on it for 1.2 s |
| Names under posters, downloads only from the provider, live channels that froze, a long way back up in Sources | Posters repeated the name already on the art; Download always used the IPTV copy; a live channel had to buffer 20 s before a reconnect and a frozen picture went unnoticed | No text under posters (the name shows on the card only when there is no picture). Download asks for a source or the provider copy; a season matches the first pick. FFmpeg decoders bundled; ranking uses the screen's HDR types and the sound route; Settings shows what the device can play. Live reconnects after 6 s, catches a frozen picture after 5 s and switches version on a second freeze. "↑ Top" in Sources; player info text without a box |

## Review batches 3 and 4

Status tables, file by file, are in [`TV_RELAY_REVIEW.md`](../TV_RELAY_REVIEW.md). In short:

| Area | Now |
|---|---|
| Home | Recommendation rows stay put while new ones are worked out, and show from the first frame after a restart (last good set kept per profile and provider, so another provider's ids are never reused) |
| TV hero | 30% of the screen instead of 40%, ratings on the metadata line; on Movies and Series the hero and chip bar share that 30% |
| Player controls | Relay's own layout: green played bar, discs behind the centre buttons, no Media3 gear or CC. "Options" (was "Audio · Info") is the one settings entry and gains Playback speed |
| Player panels | Top bar, failure panel, timeshift bar, Up next and reminder drawn in one Compose layer in Relay's style; Up/Down hand focus between it and the controls, and no panel lets the remote slip off its edge |
| Phone page | 3 s to send a request (15 s once it is for the page's secret address), up to 8 at once with extra connections turned away, `Referrer-Policy: no-referrer`, and a note that the backup goes over plain HTTP on the home network |
| Design tokens | One text scale (`Type`) and palette (`Palette`, `BrandColors`); the player's panels follow the neutral theme; a unit test stops new hard-coded sizes or colours |

## Review batches 1 and 2 (after the functional and UI audit)

The audit is in [`TV_RELAY_REVIEW.md`](../TV_RELAY_REVIEW.md); each batch's status table there lists file by file what changed. In short:

| Area | Now |
|---|---|
| Guide | Cells show compact times ("11–11:30 PM", or the start below 45 minutes); the focused cell shows the whole range. "Jump to now" sits in the time ruler |
| Live TV | "List" and "Guide" chips replace the one "✓ List view" toggle |
| Sources | Each copy's state has its own mark (filled dot, ring, dashed ring) and a legend that matches |
| Settings (TV) | One readable column, each summary under its label, a distinct icon per page |
| Player | No "00:00" for a stream of unknown length; the controls show without a fade on TV; the log says when a player closes before its first picture |
| Live pause buffer | Fast-forward near live goes live 5 s behind the newest data instead of stalling |
| Continue watching | A briefly started episode counts only if it is the very next one (or, without episode numbers, started within 10 minutes) |
| Library refresh | Superseded lists are released stage by stage; TVs clear the image memory cache first |
| Provider requests | Error statuses log one line; a guide or details request failing on every server 3 times in a row pauses for 5 minutes, per provider |
| Home | No longer redraws every minute |
| CI | Download retries, Google's Maven Central mirror, test APKs built before the emulator starts |

## Plan 11: fixes after 2.0.305 on a real TV

Reported from an onn 4K Pro with its log and backup.

| Report | Cause | Now |
|---|---|---|
| A series dropped out of Continue watching | Its last episode finished, autoplay opened the next one and the viewer left after a few seconds. Continue watching ignored that episode (under 30 s) and Up next saw an unfinished latest episode, so the series was in neither row | An episode opened straight after a finished one stays in Continue watching, from the start ([`ContinueItem.startedAfterFinished`](../app/src/main/java/dev/relay/tv/data/ContinueWatching.kt)) |
| Focus gone after switching tabs until Back | Plan 10's event-driven restore placed focus once; when the focused card was replaced later (a list finishing loading) nothing put it back | [`focusGuard`](../app/src/main/java/dev/relay/tv/ui/Components.kt) on every screen restores focus when it is lost with nothing else taking it, and `FocusRescue` makes the next arrow or OK place focus instead of going nowhere. The tab switch waits up to 5 s for a slow page. `D/Focus` lines are back with detailed logging |
| No way to change the source | Every Sources entry hid when the screen had no TorBox key or add-on; in the player Switch source had moved behind the top bar | Sources shows on every grown-up profile and explains when nothing is set up; the log header says what this screen has. Up opens the player options on Switch source again |
| Up/Down in the player opened the wrong panel or did nothing | Up opened a top bar; controls opened with Down weren't linked to it; keys were re-routed while the controls faded in, and controls Media3 showed by itself had no focus | Up and Menu open the options; the top buttons are linked whenever the controls show; "controls up" includes the fade-in; an arrow with the controls up but nothing focused focuses Play/Pause |

Found while making the new TV test pass, and fixed:
- **Focus on a card nobody could see.** Home's recommendation rows arrive after start-up and are added above rows that may already hold focus, which pushed the focused card off screen. Restoring focus could also pick a card composed ahead of the list or remembered from before a restart, far down the page. Focus restore now only uses controls that are placed and mostly on screen. When the focused card is pushed out of sight and the viewer hasn't moved, focus goes to the first card on screen.
- **Up/Down leaving the sidebar.** At the sidebar's ends they could drop focus into the page, so the next OK acted on a page control. Only Right leaves the sidebar now.
- **Stuck on Search.** The on-screen keyboard kept Left inside it, so Back was the only way out. It now does that only while something is typed.

New device tests: choosing each tab from the sidebar with the remote keeps focus in the page, and a film's Up/Down open the options and move between the controls and the buttons above them.

## Plan 10: TV and phone navigation overhaul (prerelease after 2.0.297)

Plan 10 was checked against `797eb82` first; nearly every claim held. Decisions confirmed with the owner: the live remote map below, a collapsed sidebar at start-up with a two-step Back, a phone top bar with a profile sheet plus a tablet rail, and the full P2 rewrite.

| Area | Before | Now |
|---|---|---|
| Remote keys in the player | Branches spread through `dispatchKeyEvent`, a dead `KEYCODE_MENU` branch | One pure table, [`PlayerKeys.route`](../app/src/main/java/dev/relay/tv/player/PlayerKeys.kt), covered by `PlayerKeysTest`. Live: Up/CH+ next, Down/CH− previous, OK pause (timeshift) and controls, Left channel list, Right controls. Films: Left/Right add up seeks on a HUD (`SeekRun`), OK play/pause, Down controls, Up top bar |
| Keys that cancel focus restore | Every key-down | Only navigation keys ([`NavKeyFilter`](../app/src/main/java/dev/relay/tv/ui/NavKeyFilter.kt)); volume, mute and media keys no longer do |
| Test focus | `FocusProbe`, written by the app | Removed. `Focusable` tags keyed controls; tests read Compose's Focused semantics (`NativeFocus`), or on TV the accessibility tree, preferring `prefix:value` keys. Controls no longer carry a second test tag that would hide their key |
| Restore and initial focus | Frame-polling loops (6 frames, up to 2.5 s) | Attempts on registration events, one timeout |
| Dialog key guard | A `Window.Callback` wrapper plus `onConfirmKey` | Gone. OK acts on key-up only for a press that started on the control (`ConfirmPress`, tested) |
| Back stack | `mutableStateListOf<Route>` with objects, Home always composed | Navigation Compose 2.8 with serializable id routes; Home unmounted under detail pages; stack and per-entry focus survive process death; the profile is reopened (unless PIN-protected) |
| TV start and sidebar | Focus on the sidebar; choosing an item kept focus there; Back took three presses | Start in Home's content; choosing moves into the page; Back: page → sidebar on Home → Close Relay? |
| Dialogs | Focus on Close/Done/Cancel | Current choice or first option (`FocusOnOpen`), scrolled into view |
| Text fields | Only Center opened the keyboard; Up/Down hijacked in multi-line fields | Center, Enter, NumPad Enter and A open it; multi-line fields keep Up/Down |
| Screens | — | Live: Back from the list goes to the top bar first. Guide: far off-screen programmes can't take focus; loading rows are focusable. Search: stable keys, no empty rails, Results focuses the first result, inline Clear on phones; keyboard keeps Left. Episodes: one card per episode on TV (hold OK for options). People: open on the first title. See all grid: Down finds the first attached card |
| Phone and tablet | A "Profile" pill opening a dialog; a 104 dp column on tablets | Settings gear with update dot, avatar chip opening a bottom sheet; Material navigation rail on tablets; responsive player channel list with tap-outside and ✕; phone guide taps play or set reminders, with ‹ › and a searchable channel picker; Settings only forces remote focus on a TV |

**Kept, with reasons:** `FocusMemory` stays as the per-entry record of the last focused key, because Home is now unmounted under detail pages and something has to remember where to come back to; it lost its probe and polling. Robolectric was not added (none in the project, compileSdk 35); the pure parts have JVM tests and the rest run on the CI emulators.

**Not done in this round:** the TV Settings two-pane layout and a TV row-header **See all** button. The header button changes what Up and Down reach between rows, which the row navigation tests pin, so it needs its own pass.

## After 2.0.288

- Restore focus after removing items and returning from details. Keep the hero artwork and text tied to the selected title during browsing.
- Add encrypted phone-to-TV setup for TorBox, TMDB, MDBList and configured Stremio add-ons.
- Keep standard backups credential-free and offer password-protected exports with selected keys and links. Source credentials are device-local.


## Relay 2.0 stable release

Relay 2.0 promotes the `modern-watch-next` work into the stable release stream using `2.0.<runNumber>` version names alongside monotonic numeric `versionCode = runNumber`, allowing installed `1.0.x` clients (`UpdateRequest.parseVersionCode`) to auto-update directly to Relay 2.0 without an intermediate bridge build.

- **TV focus stability:** replaced `InitialFocus(..., allowed = onTop && lastKey == null)` in [`HomeScreen`](../app/src/main/java/dev/relay/tv/ui/Home.kt) with startup-only `LaunchedEffect(Unit)` so switching to an unvisited tab never yanks focus back into `TvSidebar`; cleared `FocusProbe.lastKey` on blur in [`FocusMemory`](../app/src/main/java/dev/relay/tv/ui/State.kt); added regression coverage in `TvNavigationTest` and strict non-touch/on-page focus assertions in `DocumentationScreenshotsTest`.
- **Phone dialog & detail polish:** compacted `TvDialog` vertical padding/spacing on short landscape phones (`maxHeight < 480.dp`), moved `SourcesSheet` Close to the header row and legend into the scrollable list on short screens so source rows remain visible, and stacked/compacted `SourcesButton` cleanly on narrow (`< 400.dp`) portrait phone detail screens.
- **Catalog locking & build hygiene:** synchronized legacy list compression and `Catalog.clear()` renames on `filesLock` (guarded by `snapGen`), added `@file:OptIn(coil.annotation.ExperimentalCoilApi::class)` in `StorageSettings.kt`, added `aapt2 dump badging` version metadata verification in CI, and added `v1.0.246` + `v1.0.263` signed upgrade baselines.

## Plan 9: storage, focus jumps, TV and phone alignment (prerelease after 1.0.259)

Plan 9 was written against 1.0.246; each claim was checked against 1.0.259 first.

| Claim | Found in 1.0.259 | Done |
|---|---|---|
| 250 MiB artwork cache | Already 48/24 MiB, with a Storage page | Storage page now lists the guide and clears artwork **and** TMDB answers |
| Activity recreation sends you to Home | Already handled (`RelayNavigationModel`, `SavedStateHandle`) | Nothing |
| Provider lists saved as plain JSON | True | Saved as `.json.gz`, streamed through gzip while downloading; old lists compressed once after load, and `library.snap` restamped under a lock so the copy stays valid |
| `library.snap` uncompressed | True | **Measured and rejected:** per-section deflate cut it from 5.4 MB to 2.0 MB but made reading it 109% slower (gate was 15%). It stays uncompressed |
| XMLTV cache uncompressed | True | gzip; old plain caches still load |
| TMDB posters at `w500`; TMDB cache trimmed rarely, expired files kept | True | `w342` posters, card URLs downsized to the size drawn; first-write sweep of expired files; 400/800 files |
| Rows rebuilt when a language is learned | True, and the main cause of focus falling to the sidebar | `rememberRowHeads` keeps rows across `langVersion`; a vanished card falls back to its row |
| Sidebar catches stray Up/Down/Right | True | The sidebar's focus group admits only Left (and requested focus, such as Back) |
| Page edges | Partly | See all filter changes forget the old card; Home Continue watching / Up next fall back to their row; My list and Live TV / Guide steer Up and Down between grid and chips; Search rails use the row pivot; Settings rows have stable keys |
| Loading poster over a paused film; Stats clipped on landscape phones | True | The poster's view is removed when off, and also once READY past 0.5 s; compact Stats box with badges flush left |
| Text and alignment | True | `PillButton(fill)`, `ListRow(scaleOnFocus)`, hero detail lines without repeats (`heroMetaLine`), Guide now-line in the ruler, Live panel padding, 16 dp phone margins |

Left out on purpose: narrowing `baseline-prof.txt` (needs a bench comparison first) and splitting the universal APK.

## Navigation and storage prerelease

Android recreation restores secondary destinations such as Settings and Downloads. TV grid focus waits for layout and yields to remote input. Live TV rows grow with their labels. The Storage & performance page measures specific categories and can clear artwork. The artwork disk cache defaults to 48 MiB, or 24 MiB on low-RAM devices.


## Home preview

On phones, swipe between featured titles and tap **View details**. On TV, move focus to change the artwork, ratings and summary. Open a title for the full ratings list and select **More** to expand a long synopsis.

**Continue watching** shows the time left on a movie or episode. Finish an episode and its card changes to the next available episode. Hold **OK**, press **Menu** or tap **•••** for playback options. Removing a card keeps its playback position. Playing it again brings it back.

Under **Settings → Library & guide → Home screen**, choose whether to include next episodes in Continue watching or keep **Up next** separate. Both rows must be enabled for the combined view. Customized layouts keep separate rows until you opt in. Phones also have a **Rotate featured titles** switch.

Ratings depend on available TMDB and MDBList data. TheReviewMonk is pending verification of a supported data source.

## UI prerelease

The movie and series details show all available ratings by default, including Rotten Tomatoes critics and audience scores. Badges wrap on narrow screens.

Phone navigation has five persistent destinations with secondary screens under Profile. Live TV adds a portrait schedule and retains the guide when switching tabs. Browsing retains independent collection positions, and TV focus checks use actual focus events. Back exits unobstructed playback in one press. Series downloads use clearer episode and season actions, and bulk watched changes require confirmation.


Plans 1 to 4 are finished and their full text is in the repository's history (`git log -- docs/PLAN.md docs/PLAN-2.md docs/PLAN-3.md docs/PLAN-4.md`). This file keeps the parts that still matter: the measurements, the benchmark results, the rules that came out of the work, and where each plan differed from what it set out to do. Later plans (5 to 7 and the work after them) are likewise only in the repository's history, and are summed up in the table below; what is open is in [TODO.md](TODO.md).

## Pre-stable stabilization and promotion to stable (`v1.0.242` → `main`)

After `1.0.188`, pre-release work (`1.0.198`–`1.0.242` on `modern-watch-next`) added TorBox & Stremio-style add-on sources (with Stremio and official Nuvio profile import), multi-source MDBList ratings rows & certificates, quality badges, watched marks & thumbs (with optional MDBList sync), film/episode/season downloads (to external/network storage on TVs), portrait phone browsing, streamlined Live TV & Movies/Series filtering, regional/Bengali recommendations, and `Audio · Info` / `Stats for nerds` / loading posters. Before promoting to `main`, `v1.0.242` fixed all 6 release blockers and 15 high-priority navigation, kids-isolation, marks/ratings, download, playback, and security issues, passing unit tests, Lint, TV/phone screenshots (`TvNavigationTest`), and `device-check` (including signed upgrades over `1.0.144`, `1.0.178`, `1.0.188`, `1.0.221`, and `1.0.235`), followed by physical-device verification of USB/SMB downloads and Nuvio session scoping.

## Series downloads and Nuvio profile access (prerelease after 1.0.235)

Series details now offers single-episode and season downloads on TV and phone. The confirmation counts only new episodes. Nuvio import requires an explicitly unlocked add-on owner and attempts local logout even when the dialog closes mid-request. The signed upgrade checks now include the current stable and previous prerelease.

## 1. The plans in one table

| Plan | About | Released as | Left out (now tracked in TODO.md) |
|---|---|---|---|
| 1 | Live TV, Movies, Series and Home lists built off the screen thread; staged library load; type scale, icons, channel panel; remove from Continue watching; Start over; player split, part 1; lint | 1.0.24 to 1.0.31 | Player split, second half |
| 2 | Frame and list timing in the log; the scripted benchmark; hold OK on a remote; cheaper focus; 1 s live start buffer; saves off the screen thread; cancellable list builds; image pool; sleep timer; "Are you still watching?" | 1.0.33 to 1.0.42, fix in 1.0.77 | Generated baseline profile, last five channels, Up next card, player split |
| 3 | API keys from the phone; Trailer buttons; sync between screens (mergeable data, encrypted file in a private GitHub repository, pairing) | 1.0.91 | Hand-over hint, WebDAV, pairing link from a TV, sync benchmark stretch |
| 4 | Saved ready-to-use copy of the prepared library; channel text work done once per name; cheaper refreshes; stall watch false alarm; first TV log read | 1.0.108 | Phase A's cost on the first start after an update; the saved copy's channel read |
| 5 | Review of the app; a device tier so recent phones get shorter waits while TVs keep theirs; the player filling the screen on phones, touch sizes, headphones pausing; screen-thread fixes (A to Z strip, Home language rows, learned languages); quicker repeat searches; frame counting by refresh rate; guide, Search and touch stretches in the benchmark | 1.0.110 | Guide grid drawing only what is on screen, player correctness, media session, phone-shaped benchmark pass |
| 6 | All of the provider's servers, marked for use with or without a VPN and tried in the right order (written and released by another session) | 1.0.112 | |
| 7 | **Close Relay?** on Back; a clear "leave the player" prompt; updates without a token now the repository is public; README section on sharing the APK | 1.0.114 | Moving sync out of the public repository (needs the owner's screens) |
| Play on TV | A phone of the household hands a channel, film or episode to a TV that has Relay open (1.0.115); then catch-up, Start over and series pages (1.0.116). Sealed with a key from the household sync key; the TV plays from its own library under its own profile | 1.0.115, 1.0.116 | Google Cast, parked (see TODO.md) |
| Trailers and summaries | Trailers as a QR code on TVs; long summaries reachable with the remote and readable in full; "Read all" leftovers removed | 1.0.117 | |
| Safety release | From the Gemini review and ChatGPT's notes on it (26 Nov): a joining screen's untouched settings no longer overwrite the household's; each phone page serves only what its screen opened it for, and only under the TV's own address; one folder per pause-buffer recording, and trimming that never leaves a rewind in a deleted piece; picture-in-picture settings kept current; the play list let go when the player closes; the release workflow split so the signing key and write access never meet the emulator, with every action pinned | 1.0.126 | Nine larger findings, to-do 14 |
| Android reliability | Profile cleanup follows accepted sync changes; kids profile restored on screen recreation and gated by parent PIN; paused movies stay paused on return; backup avatar validation; guide rollover preserves focus; app-repo sync configurations paused | 1.0.127 to 1.0.132 | |
| Playback and Settings | Active title shown while paused; Settings grouped into seven categories; item-level sync merges so local edits don't undo remote deletions; provider request cancellation closes active HTTP reads; `.ts` addresses returning HLS play as HLS; emulator screenshot gallery and browsing study | 1.0.135 | |
| Update channel toggle | Per-screen **Update channel** toggle in About & diagnostics (Stable only vs Stable and beta pre-releases) and CI pre-release publishing | 1.0.139 | |
| Watch next and the Modern look | Built from our own code after studying NuvioTV's layout (GPL-3.0, so nothing copied), with Gemini's review of the plan: left sidebar (TV) and bottom bar (phone), Modern Home with a still hero, Up next and per-profile recommendations (TMDB recommendations matched to the provider's library, or a local ranking), dismissals synced as records older screens keep, a 7-day TMDB disk cache, new detail pages, an end-of-episode card, and trailers opened in SmartTube, Morphe, ReVanced or YouTube | 1.0.147, 1.0.148 (pre-release) | In-app or background trailers (against YouTube's terms); three benchmark passes per build (the bench job's 30-minute limit fits one) |
| Unified browsing, kids age bands & cast filmographies | On `modern-watch-next`: removed the duplicate inner left rail from Live TV, Movies and Series (replaced by Home-style top browse/filter bar + **Categories ▾** modal + compact focused Hero) and folded **Guide** into **Live TV → Guide grid**; added per-profile kids age ratings (`0–6`, `7–9`, `10–12`), strict certification/genre gating and age-grouped Kids Home rows; added clickable **Cast** cards opening TMDB combined filmographies (`PersonDetailScreen`) matched to the library; fixed Hindi-dubbed Hollywood category rules, Live TV country synonym merging, added the **Dubbed** filter chip + `Hindi dubbed` badge, and added throttled background TMDB/MDBList enrichment (`MetadataEnricher`) with `LibrarySnapshot.LOGIC = 2` | `modern-watch-next` pre-release | |
| Phone portrait, Nuvio import & filter cleanup | On `modern-watch-next`: phones follow user rotation while browsing (opening in portrait when held upright) and switch to landscape in the player, with responsive portrait layouts across Profiles, Hero, Live TV (explicit Info button on compact rows), Details, and Sources; added one-shot **Import from Nuvio** (`api.nuvio.tv`, `scope=local` logout, PIN-locked profiles skipped); streamlined Live TV (`Favourites` / `Recent` / `All` / `Categories ▾` with Topics / `Sort & filter ▾`), Movies & Series (adult 12-row cap with pinned categories first, grouped `Categories ▾`, `Filter ▾` with in-category sort & language), and single-row reversible `Ready only` + source filters; added `strem.io`, `torbox.app`, `nuvio.tv` to HTTPS-only network config | `modern-watch-next` pre-release | |
| Kids plan from Gemini | A kids-player plan worked out with Gemini (sections by format, age tiers behind the scenes, fail-closed ratings, character avatars) adapted to an IPTV library: unrated titles hidden until a parent approves them, Live TV only for channels a parent allowed (a channel's programmes change hourly and providers rarely rate them), kids rows and character icons; Live TV slimmed to one row with Filters | 1.0.177 (pre-release) | Duration filters (providers don't send durations in lists), folder-based formats, Watch again by play count (history keeps no counts; finished and favourite titles are used) |
| Kids fixes from the 1.0.177 log | Kids titles that closed as soon as they opened: rows and the detail page use the same age check, but the certificate sat only in TMDB's memory cache (500 titles, trimmed 100 at a time in no order), filled by the hero backdrop as the child moved across cards; by the time OK was pressed it was gone and the check failed closed. Certificates are now saved with the title when first seen (the hero saves what it learns too), the cache drops least recently used titles, and each title's kids answer is remembered until a certificate, an approval or the library changes. Live TV's kids categories and the channel suggestions run off the screen thread, using channel keys the library index already has (4 to 9 s stalls in the log) | 1.0.178 (pre-release) | |
| TV feedback on 1.0.167 | Trakt removed after its sign-in failed on a real TV (Trakt's new apps have no secret and its documentation doesn't say whether the TV code sign-in works for them); Movies and Series rebuilt as rows (layout ideas only from NuvioTV, GPL-3.0, no code); Channels/Favourite/Play on TV reachable with the remote; one-press channel favourites; decoder names in the stream info | 1.0.173 (pre-release) | Kept: MDBList and TMDB lists, the MDBList score nudge in Watch next |
| Kids ages, Trakt, lists and Media3 1.8 | Gemini's plan for the next beta, rebuilt and finished: kids profiles by **year of birth** (any age from 0 to 17, going up on 1 January; one `Restrictions` check for every list, search, page and way into playback, Play on TV included; a lock until a parent sets the year); **Trakt** (device-code sign-in with a QR code, one sign-in per profile shared through the encrypted sync file with a single renewing screen and self-healing clashes, scrobbling, My list ↔ watchlist, app ID and secret from the phone page, never in the APK or backups); **lists** from Trakt, MDBList and TMDB matched to the library in Movies and Series, a Trakt watchlist row on Home, and Watch next blending Trakt history and recommendations with MDBList scores; **Media3 1.8** with DASH and FFmpeg 1.8.0+1, hardware decoders first, Dolby Vision as HDR10, stereo mix, night mode, volume boost, tunneling and seamless refresh rate (written from scratch; no NuvioTV code) | 1.0.153 (pre-release) | Bundled mpv, dav1d or libass (25 to 40 MB more); an "Open in external player" button; Watcht not checked by us (it reads Trakt); MDBList's list format not checked against its documentation (to-do 16) |
| Hardening, filters & telemetry | Content-type chips (Sports, News, Movies, Kids, Documentary, Music and genres) and quick language chips; serialized sync runner and main-thread store access; live background stop/re-tune and reconnect counter preservation; updater package/signature verification and dismissible install dialog; parental category checks across Home, detail, reminder and version views; PBKDF2 v2 PIN verification with 5-try cooldown; active pairing lock; 256 MB XMLTV cap; cleartext traffic disabled on external APIs; opt-in anonymous usage stats, direct crash/log uploads (`#CODE`), and Cloudflare Worker + D1 dashboard | 1.0.143 (pre-release), 1.0.144 | Optional future wire bump for pairing commitment and v2 default PIN hash |
| Stable-release review (29 Nov) | The changes since 1.0.144 reviewed in three passes (player and media; data, sync and upgrade; screens and kids access), the serious findings re-checked by hand and every finding re-checked on 1.0.182: 5 must fix (a Cast row crash, kids set-up wiped by 1.0.144 screens through sync, certificates matched by title without a year, a kids Home stall, and the kids rating defects, which 1.0.182 fixed), 11 should fix (Stereo on 3/4/5/7 channels, Dolby Vision Profile 5, audio format changes with boost, unsafe file writes, cache and thread issues) and 9 minor. No way was found for a kids profile to open or play anything it shouldn't. All must-fix and should-fix items were then fixed (30 Nov), with a one-time kids set-up prompt for families updating from 1.0.144 and an upgrade check over 1.0.144 in device-check. Details and the release gate in [PLAN-stable.md](PLAN-stable.md) | 1.0.184 (release candidate), **1.0.188 (stable, 30 Nov)** | |
| Kids age groups and ratings | Three shared age groups. Certificates set the minimum age, conflicting certificates use the higher age, and cached approvals and browse rows stay with the profile that produced them. | [1.0.182 (pre-release)](https://github.com/ghoshs89/TV-Relay/releases/tag/v1.0.182) | |

### Notes on recent releases

**Download and credential hardening after 1.0.221.** New downloads belong to the account that queued them. Files in use are tracked by their storage handles, and interrupted finalization can retry from an owned partial. Older entries appear under **Previous downloads** and may be forgotten without deleting media. Relay checks MDBList sharing before sending each batch and clears pending activity when the selection changes. Enter credentials in Relay itself. The phone companion retains library management, logs and backups, with TV confirmation for restores. Quality badges use text.


**Choose a source, from the 1.0.219 log (next pre-release):** the user tested 1.0.219 on an onn 4K Plus and asked for a coloured dot in place of the long "Ready" chip, legends that define the colours and filter the list, no "i" in the legend, and the source (IPTV, Torrentio, PenguPlay) shown and filterable the same way. Done: dot per row, a colour legend and a source legend (press to show only those, again to show all, combinable), IPTV copies green. The log was read for the crash and the rest: **Torrentio RD copies were judged by TorBox's cache** (a real bug: Real-Debrid links now keep their add-on's own mark, and only TorBox copies are checked against TorBox), PenguPlay's `|^|` tags were cleaned and its duplicate copies dropped, and the screen slowed as downloads ran because every download's progress (every 0.4 s) redrew whole film and series pages (progress is now read only by the Download buttons and rows, the notification is rebuilt at most once a second, and a series page builds its watched set once instead of 236 × 400 comparisons per redraw). **The 20:49 close left no stack trace**, so Android ended the process (low memory on a 2 GB box, or native code); Relay now logs Android's recorded reason for each previous exit at start-up, so the next log says which. The user also asked that **downloads never go to a TV's own storage**: a TV now saves only to a USB drive, an SD card or a network folder chosen with Android's folder picker; a phone keeps its own storage. Not tested here: a real USB drive, a real NAS.

**Fix pass on 1.0.217 (next pre-release):** a review of 1.0.217 (a plan from Gemini, checked claim by claim against the code) found real defects, and the worst was mine: **a finished download could not play from the device**. The player read everything through OkHttp, which can't open a `file:` address, so a downloaded film silently streamed from the provider and failed with no connection; my device test only looked for the file. Fixed by reading `file:` addresses from storage (`PlaybackSources`), with a device test that plays a download with the provider unreachable. Also fixed: MDBList changes lost when a later request in a batch failed (each request now clears only its own changes), a show marked as a whole and by episode losing its own mark, downloads not sending the configured User-Agent, no drive check when the server gives no size, an empty answer counted as finished, two copies of the same film sharing one file, a download queued just as the service finished being left waiting, the list written from two threads, the loading poster covering the failure panel, a title finished in the player not becoming a watched mark (or an MDBList change), the notification permission never asked, scores shown with a comma on some devices, a backup restore bringing another device's download folder. Not taken from the review: a rewrite of how marks merge (they already merge per item and an unapplied change is never turned into a removal), the deprecated-icon sweep, and its AI Studio step.

**Ratings row, quality badges, watched marks and thumbs, and downloads (next pre-release, after 1.0.203):** asked for with a screenshot of another app's film page. Film and series pages now show every score MDBList has, each with its logo, instead of Relay's own "x.x/10" (logos from Wikimedia Commons, where tagged as text logos; the TMDB one is CC BY-SA and credited; all listed in [THIRD-PARTY-ASSETS.md](THIRD-PARTY-ASSETS.md)). Quality badges come from the player-badges project, whose repository has no licence, so the owner chose to use them knowingly and the assets sit in one folder that can be swapped or deleted. **Mark watched** and **Rate** (Not for me 3, I like this 8, Love this 10) work on films, series, seasons and episodes, sync between screens, and one grown-up profile can send them to MDBList (`/sync/watched`, `/sync/ratings`, read from MDBList's published API description); Trakt and Simkl were not used, since MDBList no longer syncs with Trakt. **Downloads** save a film, episode or season on the device, with one chosen place in Settings, one at a time, resumable, offline playback. Left out on purpose: Android's folder picker as a download place (many TVs lack it; USB drives and SD cards are offered instead), downloads of TorBox and add-on copies (their links carry keys and expire), reading marks back from MDBList, and Certified Fresh / Verified Hot (MDBList does not publish them). Not tested here: a real USB drive or TV's storage, MDBList with a real key (the request bodies are checked against its published description and a local server), and how every logo draws on a TV.

**Audio choice, Stats for nerds, accurate marks, poster while loading, and Gemini's fixes (next pre-release):** from the user's TV testing and a second Gemini zip on top of 1.0.202. Gemini's fixes taken: the phone page no longer sends the TorBox key out or takes a Stremio password over plain HTTP (both stay on the TV); add-on headers scoped to the chosen copy's origin, so HLS playlists, keys and segments get them and IPTV fallbacks never do; same-named add-ons no longer collide on IDs; a bounded add-on cache cleared when sources change and on memory trim; the 10-add-on limit kept by manual adds and imports; film packs in My TorBox matched file by file. Its README (an older copy) and AI Studio files were not taken. Added: the Sources marks were wrong both ways (unmarked add-on links were guessed as ready; `TB+ 4K` was missed; a failed TorBox check showed as needs-fetching), so there is now an **Unverified** state, wider marker reading, TorBox asked directly when a link names its torrent, word chips instead of symbols (Ready, Download first, Unverified, IPTV), and a log line per add-on copy; an **i** on each copy with its details; a player **Audio · Info** panel (Menu, or Up on films) listing every audio track as language · format · channels; a live **Stats for nerds** overlay (Info key); and the poster filling the screen while a film or episode loads.

**Gemini's add-on update (next pre-release):** a zip from Gemini on top of 1.0.201, reviewed file by file. Taken: each add-on's copies shown as it answers; failed or timed-out add-on answers no longer cached as empty; longer stream timeouts for aggregators (up to 20 s); pasted setup pages, HTML pages and metadata-only add-ons refused with a hint; `manifest.json?…` addresses tidied; add-on links marked uncached shown as ◷ with **Open anyway**; NFKC normalising of fancy release names; **Test sources** asking each add-on for a test title; add-ons added rather than replaced, with a **Remove** per add-on; an **Add add-on** dialog on the TV; buttons for AIOStreams and Duck-Tools; **Import from Stremio** (email and password or authKey, signed out straight after, nothing saved); **Copy TorBox key** on the TV and phone page. The user chose to name the two add-ons and to keep the Stremio import as written. Added here: Stremio details masked in the log while an import runs, the key copy logged without the key, the TV clipboard cleared after 60 s. Not taken: AI Studio's Gradle files, its `.gitignore` (it dropped the signing-key ignores) and its project files.

**Gemini's plan 5 review (next pre-release):** Gemini's TorBox plan was written against 1.0.188, so most of it (QR sign-in, alternative hashes, account limits, next copy, `videoSize`, languages, film/TV cache keys) was already in 1.0.200. Taken from it: an IMDb fallback through Cinemeta (Stremio's public title catalogue), strict to an exact title and year, used only when an add-on is set and TMDB has no number; a **Test sources** button; the log naming the words searched in the user's TorBox ("no download named …" instead of "0 of yours searched"); own downloads counted by having files rather than by a "cached" flag; TMDB titles fetched once for pages cached before 1.0.200; add-on answers kept for 10 minutes. Not taken, with reasons in [PLAN-sources.md](PLAN-sources.md): `fileIdx` as a fallback (it is what plays the wrong episode on TorBox), paging the whole TorBox list instead of TorBox's search, per-row "Cached" text (the legend was chosen), caching play links, and add-on toggles and ordering. Next episode from the same source stays to-do 23.

**TorBox lookups after the first TV test (next pre-release):** a log from 1.0.198 showed 9 of 11 titles finding only the IPTV copy, every lookup over in under half a second: no add-on was set, so only the household's own TorBox downloads were searched. TorBox has no search for apps (its developer guide says so) and switched off its own Stremio add-on on 20 May 2026 (changelog v8.4.4), which our help text still pointed to. Research on how NuvioTV uses TorBox (provided by the user) confirmed the same design (scraper add-ons → `checkcached` → `createtorrent` → file pick → `requestdl`) and named TorBox behaviour other apps hit. Fixed here: answers under TorBox's canonical hash for an alternative hash now count as cached (with a one-at-a-time re-check); 429 account limits (`ACTIVE_LIMIT`, `MONTHLY_LIMIT`, `COOLDOWN_LIMIT`, `DAILY_BANDWIDTH_LIMIT_EXCEEDED`) are no longer shown as "wait a few seconds"; 503 is retried once; an expired or used sign-in code ends the sign-in; season packs are picked by exact file size before episode numbers, never by `fileIdx`; a copy that can't be fetched moves on to the next ready one, then IPTV; My TorBox searches Usenet and web downloads, matches titles in order at the start of a name (no "Up" in "Pick.Up.Lines"), handles apostrophes and Bengali or Hindi vowel signs, and tries TMDB's titles; rows show audio languages; and each lookup logs what it searched. The help text now says what a TorBox key alone can and can't find.

**TorBox and add-on sources (next pre-release, [PLAN-sources.md](PLAN-sources.md)):** films and episodes already in the IPTV library can also play from better copies found in the household's own TorBox downloads and in Stremio-style add-ons the household adds (public protocols only; no NuvioTV, Stremio or Jellyfin code, no add-ons shipped). TorBox's API was checked against its own documentation: cache checks by POST with file lists, device-code sign-in, one-time links (never permalinks, which hold the key), `Retry-After` on 429. Play starts IPTV when it ranks best, otherwise opens **Choose a source** sorted by resolution with a legend (ready, needs fetching, IPTV). A failed copy falls back to IPTV at the same position. Kids profiles follow the title's own rules and make no calls for titles they can't open. The key and add-on addresses are synced per household, never logged and never backed up. Deferred: next-episode continuation from the same source, and TorBox's Pro transcode.

**Docs accuracy (next pre-release):** the README and wiki were checked line by line against the code. Fixed: the sidebar (no Guide item; the guide is **Guide grid** in Live TV), the Live TV top row and **Filters ▾** instead of the removed quick filter chips, Dubbed as a row, the kids set-up syncing as its own item since 1.0.188 and the one-time **Set up kids profiles** prompt, upgrade checks from 1.0.178 and 1.0.144, and the release flow. The wiki moved from 1.0.182 to the pre-release as its reference, with pre-release-only notes labelled. `main` and stable 1.0.188 were left as they are.

**Memory and responsiveness (next pre-release, [PLAN-memory-responsiveness.md](PLAN-memory-responsiveness.md)):** added a tier-aware Media3 buffer byte cap (`BufferPlan.targetBytes`: 32 MB on low-RAM devices, 64 MB on standard TVs so a 25 Mbps 4K stream stays above the 15 s minimum buffer, default on fast devices) with cap-saturation logging (`CapLoggingLoadControl`); added split-level `onTrimMemory` in `RelayApp` (`TRIM_MEMORY_UI_HIDDEN` drops only cheap guide/Home-library caches so pressing Home on a TV never triggers a 3–4 s Movies/Series rebuild, while `RUNNING_LOW` / `RUNNING_CRITICAL` / `BACKGROUND`+ also drop heavy row and list caches); tiered Coil's RAM share (12% / 16% / 20%); capped `Tmdb.personNameToId`; precompiled `XmltvGuide`'s quality regex and streamed XMLTV cache JSON directly to/from disk; added `ChannelPanel` debouncing, `HomeTab`/`Rail` `contentType` hints (benchmark-gated), and four small lifecycle/formatting clean-ups (`SyncRunner`, `Catalog.liveCatNameOf` in `HomeHero`, `GuideGrid` date formatter, `PairDiscovery` stop guard). Updated `tools/bench/bench.sh` and `report.py` with three within-run `meminfo` snapshots (`after-playback`, `after-movies`, `end`), playback stall & buffer-cap counts, and fixed Movies/Series hold stretches.

**Rows, favourites and decoders (next pre-release):** the Movies and Series rows are filled by `buildTitleHead`, which applies the same rules as the full list but stops at 30 titles (or after 20,000 looked at), so 24 rows on a 166,000-film library stay cheap; "See all" builds the full list only then. The TV emulator test (`TvNavigationTest`) now also walks a row to See all and back, reaches the ☆ on a Live TV row, and checks that Up from the player's controls reaches Channels and that Favourite adds the channel. Old Trakt data is deleted once per screen (`Store.purgeTrakt`); the sync file's old `trakt:` records are left for older screens, and `trakt:` stays in the profile clean-up list.

**TV navigation fix ([1.0.167](https://github.com/ghoshs89/TV-Relay/releases/tag/v1.0.167), pre-release):** on a TV, Down from the Movies and Series filter chips jumped into the sidebar instead of the posters. The compact hero strip leaves about 320 px between the chips and the grid, and Android's focus search scores a sidebar icon just below the chips as nearer. Found with a new TV emulator test in the screenshots job (`TvNavigationTest`, which logs the focused key after each press); fixed by steering Down from the chips to the first visible poster and Up from the first row back to the chips. A first attempt that let only Left enter the sidebar was reverted: it kept Left from reaching the sidebar once the focused item had gone. The CI benchmark and emulator tests run on phone-shaped emulators, which is why none of them saw it.

**Kids ages, Trakt, lists and Media3 1.8 ([1.0.153](https://github.com/ghoshs89/TV-Relay/releases/tag/v1.0.153), pre-release):** the unit tests, lint (0 critical) and 11 emulator tests passed. The locked-kids test now uses a kids profile with a year of birth, and a new test checks that one without shows only the lock. The release APK (9.5 MB) holds no keys or tokens. 1.0.144 stays the latest stable release. [Pre-release run](https://github.com/ghoshs89/TV-Relay/actions/runs/46170282997)

**Playback and Settings (1.0.135):** [Relay 1.0.135](https://github.com/ghoshs89/TV-Relay/releases/tag/v1.0.135) passed 692 unit tests and the Android emulator suite. The signed upgrade from 1.0.126 preserved the test profile, favourite, watch entry, resume position, and settings, and the household sync migration out of the app repository was completed. [Release verification](https://github.com/ghoshs89/TV-Relay/actions/runs/45914019573)

**Android reliability:** Passed 666 unit tests and four emulator tests covering the store, kids profile recreation, playback and guide listings, with zero critical lint findings and verified upgrade from v1.0.117. [Validation run](https://github.com/ghoshs89/TV-Relay/actions/runs/45399176619)

## 2. Measurements from the TV

onn 4K Plus: 4 cores, 1917 MB RAM, 384 MB app limit, 1920x1080 at 320 dpi (960x540 dp), 60 Hz. Library: 56,019 channels, 165,672 movies, 38,104 series, 1,510 categories; saved JSON 132.7 MB.

| Measure | 1.0.22 (8 Nov) | 1.0.77 (11 Nov) | 1.0.91 (11 Nov) | After plan 4 (fill from the next log) | After plan 5 |
|---|---|---|---|---|---|
| Process start to channels on screen | 73.4 s and 70.0 s | 53.0 s | 56.4 s | | |
| Process start to all lists ready | same (one stage) | 59.0 s | 62.7 s | | |
| Read saved library | 40.7 s and 41.6 s | 27.2 s | 29.6 s | | |
| Prepare lists (slowest step) | 28.5 s (channel versions 14.8 s) | 30.1 s (13.4 s) | 32.2 s (14.4 s) | | |
| Refresh: parse again, then prepare | 56.0 s, 32.8 s | 26.4 s, 29.2 s | none in the log | | |
| Memory after load, after refresh (of 384 MB) | 152 to 160 MB, 299 MB | 150 MB, 241 MB | 151 MB | | |
| Slowest Live list build | "All channels" 259 ms | not logged | 4 ms (All channels not opened) | | |
| Movies list, all titles (off the screen thread) | not logged | not logged | 444 ms | | |
| Search (whole-guide search on) | not logged | not logged | 1.2 to 2.2 s | | |
| First picture after tuning | not logged | not logged | median 902 ms (773 to 1,333) | | |
| Real screen-thread stalls | none (2 false reports) | none | none | | |

Where a cold start went on 1.0.91: reading the six JSON files 29.6 s (47%), channel languages 7.9 s, channel versions 14.4 s, channel index 3.5 s, movies 5.1 s, series 1.2 s.

Targets set by plan 4 for the TV, still to be checked with the routine in TODO.md: channels on screen 10 s or less with the saved copy (the emulator runs suggest 11 to 15 s), all lists 15 s or less, memory after load 160 MB or less, refresh peak no higher than 241 MB.

**No phone has ever been measured.** Plan 5 adds the means (frame counting that knows the screen's refresh rate, touch stretches in the benchmark); the phone column starts with the first phone log.

## 3. Benchmark results (emulator on a build server: compare builds, never read as TV or phone speed)

Plan 2, the same script on the phase A code and on 1.0.77, medians of four runs:

| What | 1.0.33 | 1.0.77 |
|---|---|---|
| First picture after tuning a live channel | 1.86 s | 0.93 s |
| Holding Up in the channel list, 95th percentile frame | 194 ms | 34 ms |
| Starting a channel, 95th percentile | 176 ms | 137 ms |
| Holding Up through the Movies grid, frames over 100 ms in 60 presses | 4 | 2 |
| Coming back from the player to the channel list, 95th percentile | 88 ms | 258 ms (the list scrolls back to the channel you left; one heavy frame) |

Plan 3 against 1.0.77 (sync off): no stretch consistently worse; first picture 946 against 948 ms.

Plan 4, cold start on the same emulator, saved copy against JSON path:

| Library | Channels on screen, saved copy | JSON path | Speed-up |
|---|---|---|---|
| 12,000 channels, 40,000 movies, 8,000 series | 1.8 to 2.3 s | 5.2 to 5.9 s | 2.4x to 2.9x |
| 56,000 channels, 166,000 movies, 38,000 series | 2.2 to 2.9 s | 10.9 to 11.2 s | 3.9x to 5.0x |

Plan 4 also found the channel stage on the JSON path 3 to 35% slower than `main` on the emulator, where a desktop JVM showed it 30 to 40% faster. The cause was not found.

Watch next pre-release against 1.0.144 (one run each, 28 Nov, same emulator image; runs 145 and 146). The sidebar changes what the first key presses of some stretches do, so read these as "no regression", not as a speed-up:

| What | 1.0.144 | Watch next branch |
|---|---|---|
| Home browse, 95th percentile frame | 186 ms | 44 ms |
| Holding Down in Live TV, 95th percentile | 53 ms | 12 ms |
| Holding Up through Movies, 95th percentile | 221 ms | 52 ms |
| Home fling, 95th percentile | 20 ms | 7 ms |
| First picture after tuning | 1,261 ms | 1,260 ms |
| Janky frames, whole run | 32.6% | 9.4% |
| Native heap at the end | 53 MB | 68 MB |
| Cold start, channels on screen (saved copy) | 1.4 s | 0.7 s |

Kids ages, Trakt, lists and Media3 1.8 against 1.0.144 (28 Nov, same emulator image; run 145 for 1.0.144, runs 152 and 153 for the branch). The benchmark has no keys and no Trakt, so the lists and Trakt work stay idle; what it measures is the year-of-birth checks, Media3 1.8 and Gemini's 1.0.151 browsing changes, which were never benchmarked on their own:

| What | 1.0.144 (run 145) | This branch (runs 152 / 153) |
|---|---|---|
| Home browse, 95th percentile frame | 186 ms | 91 / 37 ms |
| Holding Down in Live TV, 95th percentile | 53 ms | 36 / 22 ms |
| Holding Up through Movies, 95th percentile | 221 ms | 20 / 20 ms |
| Holding Down through Series, 95th percentile | 53 ms | 53 / 39 ms |
| Home fling, 95th percentile | 20 ms | 41 / 103 ms |
| Typing in Search, 95th percentile | 65 ms | 120 / 118 ms |
| First picture after tuning | 1,261 ms | 1,270 / 1,221 ms |
| Janky frames, whole run | 32.6% | 34.8% / 23.1% |
| Native heap at the end | 53 MB | 61 / 58 MB |
| Cold start, channels on screen (saved copy) | 1.4 s | 1.1 / 0.9 s |

No held-key stretch is worse. Home fling and typing in Search are slower than 1.0.144 in both runs. The search itself runs off the screen thread (the check changed here is a few lookups per result), so the cost is in drawing; Home and Search also changed in 1.0.151, which was never benchmarked, so the cause is not pinned down (to-do 18).

Release candidate 1.0.184 against 1.0.144 (29 Nov, same emulator image; runs 185, 186 and 187 build the same app code as 1.0.184 with the fixed benchmark script). Run 184's own benchmark measured nothing: since 1.0.173 Up in the live player reaches the top buttons, which keep the controls up, so the script's two Backs never left the player. `back_out` now presses Back until the player has closed.

| What | 1.0.144 (run 145) | 1.0.184 (runs 185 / 186 / 187) |
|---|---|---|
| Home browse, 95th percentile frame | 186 ms | 84 / 39 / 27 ms |
| Holding Down in Live TV, 95th percentile | 53 ms | 24 / 24 / 13 ms |
| Holding Up in Live TV after leaving the player, 95th percentile | not measured the same way | 195 / 177 / 123 ms |
| Home fling, 95th percentile | 20 ms | 144 / 22 / 36 ms |
| Movies fling, 95th percentile | not in run 145 | 27 / 25 / 24 ms |
| Typing in Search, 95th percentile | 65 ms | 72 / 35 / 54 ms |
| First picture after tuning | 1,261 ms | 1,261 / 1,262 / 1,262 ms |
| Janky frames, whole run | 32.6% | 18.9% / 23.7% / 9.6% |
| Native heap at the end | 53 MB | 61 / 86 / 96 MB |
| Cold start, channels on screen (saved copy) | 1.4 s | 0.9 / 0.9 / 0.8 s |

Typing in Search is back to about 1.0.144's level (it was 118–120 ms on runs 152/153). Home fling varies a lot between runs (22 to 144 ms), so the middle run (36 ms) is the fair figure: slower than 1.0.144's 20 ms but well under the 103 ms of run 153. Holding Up in Live TV right after leaving the player is slow in all three runs and has no 1.0.144 figure to compare with (that stretch used to start from a different screen). The cold-start gate failed in two runs, though the saved copy itself is faster than 1.0.144 (0.8–0.9 s against 1.4 s): the gate compares against the JSON path, which also got faster. The Movies hold stretches now move one or two frames, because the rows layout doesn't scroll on that key sequence, so they no longer measure Movies; the Movies fling still does.

Memory and responsiveness pre-release 1.0.192 against stable-candidate 1.0.184 (30 Nov, same emulator image; runs 192, 193 and 194 on the same commit). The Movies and Series hold stretches now open **Browse all categories → All A–Z** and move through that grid, so they measure something for the first time since the rows layout; they can't be compared with earlier builds.

| What (95th percentile frame unless stated) | 1.0.184 (runs 185 / 186 / 187) | 1.0.192 (runs 192 / 193 / 194) |
|---|---|---|
| Home browse | 84 / 39 / 27 ms | 34 / 72 / 42 ms |
| Home fling | 144 / 22 / 36 ms | 20 / 92 / 20 ms |
| Holding Down in Live TV | 24 / 24 / 13 ms | 13 / 22 / 21 ms |
| Holding Up in Live TV after leaving the player | 195 / 177 / 123 ms | 197 / 235 / 249 ms |
| Holding Down / Up in the Movies A–Z grid (new) | not measured | 22 / 36 / 31 ms; 192 / 143 / 205 ms |
| Holding Down in the Series A–Z grid (new) | not measured | 17 / 21 / 12 ms |
| Movies fling | 27 / 25 / 24 ms | 20 / 25 / 19 ms |
| Typing in Search | 72 / 35 / 54 ms | 53 / 77 / 52 ms |
| First picture after tuning | about 1,262 ms | about 1,265 ms |
| Janky frames, whole run | 18.9% / 23.7% / 9.6% | 12.6% / 23.0% / 15.9% |
| Stalls / buffer-cap hits / memory trims | not counted | 0 / 0 / 0 in each run |
| Total PSS within the run: after playback → after Movies → end | not measured | 131 → 165 → 155 / 107 → 120 → 122 / 105 → 153 → 141 MB |

Home fling is back at 1.0.144's 20 ms in two of three runs. Holding Up in Live TV right after the player did **not** improve with the side-panel debounce, which fits the review's reading that the cost comes from returning from the player, not from the panel; it stays open (to-do 18). Holding Up through the Movies A–Z grid is slow too (5–12 frames over 100 ms), a new finding now that the stretch scrolls. Memory grows by 16–35 MB between leaving the player and the end of the run, mostly Java heap while the A–Z grid is built, and falls back a little by the end: no runaway growth in one session. The benchmark's fake provider streams at a low bitrate, so the 64 MB cap (logged as `Buffer plan: … cap 64 MB`) was never reached; whether it holds 4K without stalls needs the TV.

The first build of this pre-release (run 189) crashed the player on every capped device; see [PLAN-memory-responsiveness.md](PLAN-memory-responsiveness.md).

## 4. Rules that came out of the work

1. **A push to `main` that changes the app is a release** to every device. Docs and tools alone do not build. Work on a branch; check it with **Run workflow** (publishes nothing, uses up a build number).
2. **CI was the only Android compiler** for plans 1 to 4. Since plan 5 a session can build locally when its environment allows `dl.google.com` (the Android SDK and Google's Maven files): `./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease`.
3. **Pure logic gets unit tests in the same commit.** Tests are never deleted to make a build pass.
4. **Holding a key is its own test.** The 1.0.38 slowdown (frames over 100 ms in the Movies grid went from 4 to 28 over 60 presses) passed every unit test and the launch check. It came from starting a coroutine inside the focus callback in `Focusable`. Anything that touches `Focusable`, the grids or the lists is run through the benchmark on a branch, three runs against `main`, before release.
5. **Any doubt about the saved copy of the library means JSON.** Its header carries each JSON file's size and date, each section a checksum, and `LibrarySnapshot.LOGIC` (with a hash test) changes whenever the rules that read names change.
6. **Sync is off until it is set up**, keeps safety copies before a first sync and before applying a merged file, and never blocks playback or start-up.
7. **No secrets** in the repository, commit messages, logs, backups or the benchmark build. Signing and update-token steps in `build.yml` are not touched.
8. **Text shown to the viewer** is plain and short, with the app's existing wording.

## 5. Where the plans differed from what they set out to do

| Plan | Said | Did | Why |
|---|---|---|---|
| 1 | Player split into six classes, `PlayerActivity` under 450 lines | Three classes moved out (1,324 to 1,071 lines; later features brought it to about 1,540) | The rest holds the shared playback state and was too risky without a device |
| 2 | RGB 565 for posters | Dropped | Android 8 and later use hardware bitmaps; it would change nothing |
| 3 | Removals leave a record when they happen | Each screen remembers a fingerprint of every record at the last sync; what has disappeared since is a removal | Catches removals made by code that knows nothing about sync |
| 3 | Pairing with a 6-digit code as the key | The screens swap public keys (ECDH, P-256); the six digits only prove nobody is in the middle | A 6-digit key can be guessed offline |
| 3 | A new token on one screen spreads to the others | Each screen keeps its own token; **Replace the token** on the phone page or **Join again from another screen** | A screen with an expired token can't read the file that would carry the new one |
| 3 | Backup format 3 | Unchanged (format 2); sync keeps its own safety copies | Nothing new needed to be in the backup |
| 4 | Release only if the saved copy is 4 times faster on the default benchmark library | Released on the owner's say after the numbers above | The gate was a poor test at that size: 0.8 s of every start is process start-up |
| Kids ages, Trakt, lists and Media3 1.8 | Three kids age tiers (0–6, 7–9, 10–12) on Home and Watch next | Any age from 0 to 17 from the year of birth, applied everywhere through `Restrictions`; the tier rows are gone | You asked for strict birth-year gating; a check on two surfaces left Movies, Series, Live TV, Search and playback open |
| Kids ages, Trakt, lists and Media3 1.8 | Gemini's Media3 files | Rebuilt from scratch; Gemini's seven files were never pushed | Your choice; it also keeps the work clean of NuvioTV (GPL-3.0) |
| Kids ages, Trakt, lists and Media3 1.8 | A Trakt link on each screen | One sign-in per profile in the sync file, renewed by one screen | Trakt's refresh tokens work once: two screens renewing would sign each other out |
| Kids ages, Trakt, lists and Media3 1.8 | Seamless frame rate through `Surface.setFrameRate` | Media3's own seamless strategy (it already calls `Surface.setFrameRate`); **Off** turns it off and **Always** keeps the old mode switch | Nothing to write twice |
| Safety release | Fix the review's findings (critical and high) in one release | Fixed the ones confirmed in the code; request cancelling shipped in 1.0.135, and sync serialization, pairing session lock, stricter provider parsing, async store/guide reads, kids Home filtering, XMLTV size cap and PBKDF2 v2 PIN verification followed in the hardening release | Kept each release focused while revoking the old sync token straight after a backup |

## 6. Known gaps in what has been checked

* Most of plans 2 to 5 has not been seen on a TV or a phone by the people who wrote it: it is compiled, unit tested, started on an emulator and driven by the scripted benchmark. The owner has since confirmed **Close Relay?** (1.0.114) and **Play on TV** (1.0.115, 21 Nov) on a real TV and phone. The "Check on a device" lists in TODO.md are the remaining check.
* The benchmark covers lists, grids, one live channel and (since plan 5) the guide grid, Search and touch flings. It does not cover the player's retry paths, sync, or pairing.
