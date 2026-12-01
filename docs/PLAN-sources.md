# TorBox and add-on sources

## Status (30 Nov)

Built on `modern-watch-next` for the next pre-release; stable 1.0.188 is not touched.

| Work order item | State |
|---|---|
| 1–3 Model, parser, ranking, add-on and TorBox clients, TMDB `external_ids` | Done, with unit tests (recorded answers in MockWebServer; no real keys) |
| 4 Settings, phone page, sync, secrets, device-code sign-in | Done |
| 5 Detail pages and the Sources sheet (legend, Play rule, confirm before fetching) | Done |
| 6 Playback: headers per address, IPTV fallback at the same position | Done |
| 7 Fake add-on in `tools/fake-provider`; `SourcesDeviceTest` on the emulator | Done. TorBox itself is covered by unit tests only (its address is fixed) |
| 8 Next episode by `bingeGroup` | Deferred (TODO 23): the next episode continues from IPTV |
| 9 TorBox transcode (Pro) | Deferred (TODO 22): needs a recorded answer from a real Pro account |
| 10 Docs | README "TorBox and add-ons", TODO device checks, HISTORY note, this file |

## After the first TV test (1 Dec)

A log from 1.0.198 on the TV showed 9 of 11 titles finding only the IPTV copy, each lookup over in 100 to 400 ms.

| Finding | Source | What changed |
|---|---|---|
| No add-on was set, so only "My TorBox" (the household's own downloads) was searched | The log: no add-on saved, lookups too quick for any add-on | The Sources list and the log now say what was searched |
| TorBox has no search for apps | TorBox's developer guide (`TorBox-App/ai-skills`, `torbox-api/SKILL.md`): "TorBox does not offer a search API. Do not call `search-api.torbox.app`" | Relay doesn't call it; finding new copies needs an add-on |
| TorBox's own Stremio add-on is gone | TorBox changelog v8.4.4 (20 May 2026): "Disables the Stremio Addon"; not back by v9.3.1 | Help text in the app, phone page, README and wiki corrected; Relay names no add-on |
| NuvioTV uses the same pipeline | Research on NuvioTV and TorBox provided by the user (NuvioTV, NuvioMobile and NuvioDesktop issues; no NuvioTV code read or used) | Design unchanged; the edge cases below adopted |
| Alternative hashes answered under the canonical hash | NuvioDesktop #1145 | Map one-hash answers back; re-check missing hashes one at a time (up to 10) |
| 429 also means account limits | TorBox error table | `ACTIVE_LIMIT`, `MONTHLY_LIMIT`, `COOLDOWN_LIMIT`, `DAILY_BANDWIDTH_LIMIT_EXCEEDED` get their own messages; 503 retried once |
| Device codes end (`ITEM_NOT_FOUND`, `DEVICE_CODE_USED`) | TorBox device-code docs | Sign-in stops with "The code expired" |
| `fileIdx` points at the wrong episode (TorBox lists files alphabetically) | NuvioMobile #1734 | File name, then exact `videoSize`, then SxxEyy; no guess for an episode |
| Unfetchable copy should move on | NuvioTV 1.2.0-beta.2 | Next ready copy no better than the chosen one (up to 3), then IPTV |
| Three-letter language tags dropped | NuvioTV #4230 | Languages read in both forms (codes only in capitals) and shown on each row |
| `createtorrent` adds items to the dashboard | NuvioTV #2250 | Unchanged: Relay adds only when a copy is chosen, never ahead of time |
| My TorBox matching | Our own review | Words in order at the start of a name or before its year or season; apostrophes; Bengali and Hindi vowel signs; TMDB titles; Usenet and web downloads |

## Marks, audio, Stats for nerds, poster, and Gemini's second zip (1 Dec)

The user found the marks wrong both ways and hard to tell apart. Causes: an add-on link with no cache mark defaulted to Ready; `TB+` followed by a space wasn't matched; a failed TorBox cache check left torrent copies as needs-fetching. Now:

| Change | Detail |
|---|---|
| Unverified state | Add-on links that don't say, mixed marks, or TorBox couldn't be asked. Ranked Ready > IPTV > Unverified > Download first at equal quality; plays directly with fallback |
| Marker reading | Cached: `[TB+]`, `TB+`, `[TB⚡]`, `⚡`, "Instant", "Cached". Not cached: `[TB download]`, `[TB⏳]`, `⏳`, `⌛`, `⬇`, "Uncached", "Not cached". A bare `[TB]` says nothing (Torrentio writes `[TB+]`/`[TB download]`, AIOStreams `[TB⚡]`/`[TB⏳]`) |
| TorBox asked directly | When a link names its torrent (`infoHash`, or a 40-hex path segment as in Torrentio and MediaFusion links), TorBox's answer wins |
| Reasons and log | Each copy carries why it has its mark; one detailed log line per add-on copy (name, mark, reason; never the link) |
| Chips | Ready (green), Download first (amber), Unverified (grey), IPTV (blue); the legend uses the same chips |
| i on each copy | `SourceFacts`: release, origin, reason, short hash and host, video, audio, languages, size, average bitrate, connection fit, playability and why |

Gemini's second zip (on 1.0.202), taken: phone page without key export or Stremio credentials; `SourceHeaders` origin-scoped add-on headers; add-on identity hash for IDs; bounded, clearable add-on cache; 10-add-on limit for manual adds and imports; per-file matching of film packs. Not taken: its README (an older copy) and AI Studio files.

## Gemini's add-on update (1 Dec)

A zip built on `91300d0` (1.0.201). Decisions by the user: name and link AIOStreams and Duck-Tools; keep Import from Stremio as written (email and password or authKey, phone page and TV).

| Taken | Notes |
|---|---|
| Progressive add-on results | Each add-on's copies appear as it answers |
| Failures not cached | A 504 or timeout is asked again next time; the log names the reason |
| Manifest 10 s, streams 18 s, 20 s per add-on | Aggregators take 7 to 14 s |
| Setup-page, HTML and metadata-only checks | Refused with what to copy instead |
| Uncached direct links (⏳, "Uncached", `[TB Download]`) | ◷ and **Open anyway**, then IPTV |
| NFKC before parsing | "𝟒𝐊" reads as 4K |
| Test sources with a test title | Counts copies, ready and uncached; adds nothing to TorBox |
| Add instead of replace; Remove per add-on; Add add-on on the TV | |
| AIOStreams and Duck-Tools buttons | User's choice |
| Import from Stremio | User's choice; signs out after a login; nothing saved |
| Copy TorBox key (TV clipboard, phone page) | Kept for the add-on set-up flow; hardened below |

| Added in review | Why |
|---|---|
| Stremio email, password and authKey masked in the log while an import runs | A Stremio error or crash report can't carry them |
| Key copy logged (never the key) | So a hand-off is visible in the log |
| TV clipboard cleared after 60 s | Other apps can read the clipboard |

| Not taken | Why |
|---|---|
| AI Studio's Gradle and wrapper files | Standing rule; the zip also lacks `gradlew` |
| Its `.gitignore` | Drops the ignores for signing keys and `relay-sync.bin` |
| `.aistudio/`, `metadata.json`, `public/`, `.env.example`, `wiki/` | AI Studio project files; the wiki is pushed by the user |

## Gemini's plan 5 review (1 Dec)

Gemini's plan was written against 1.0.188; most of it was already in 1.0.200.

| Taken | Why |
|---|---|
| Cinemeta IMDb fallback | Add-ons can't be asked without an IMDb number. Exact normalised title plus the same year; without a year, a single exact match only. Asked only when an add-on is set and TMDB has none. |
| Test sources | Shows at once whether the key, the user's downloads and each add-on answer. |
| Log names the words searched | "0 of yours searched" read as "nothing searched". |
| Own downloads counted by having files | TorBox's docs: `download_state` isn't a completion signal; `files` is empty until finished. |
| TMDB titles for older cached pages | Answers cached before 1.0.200 have no `titles`. |
| Add-on answers kept 10 minutes | Reopening a page doesn't ask every add-on again. |

| Not taken | Why |
|---|---|
| `fileIdx` as a file-pick fallback | TorBox lists files alphabetically, so `fileIdx` is what plays the wrong episode (NuvioMobile #1734). For an episode Relay says "not the right file" instead. |
| SxxEyy before `videoSize` | An exact size is stronger: a pack can hold one episode in two qualities. |
| Paging all of `/torrents/mylist` | TorBox's own search (`downloads/search`) covers all three download types server-side; paging full lists with files is heavy on a 2 GB TV (NuvioMobile #1216). |
| "Cached"/"Uncached" text per row | The legend (● ◷ ▣) was the user's choice. |
| Caching play links | Used once, right away; keeping them longer only keeps a secret in memory longer. |
| Add-on toggles and ordering | Copies from all add-ons are ranked together; order changes nothing. |
| Exponential back-off on 503 | One retry after 1.5 s; longer looks like a hang to someone holding a remote. |
| Next episode by `bingeGroup` | Still to-do 23, as its own step after TV testing. |

The reviewed plan follows as it was approved.

## The plan: TorBox and add-on sources for films and series

### Context
You want Relay to find better copies (4K, HDR / Dolby Vision, better audio) of films and series already in the IPTV library, using TorBox and Stremio-style add-ons.
- **Opt-in:** this only happens when a TorBox key or an add-on is set; otherwise Relay stays a plain IPTV player.
- **Where this plan comes from:** Gemini turned our draft into a detailed plan (`implementation_plan_4.md`). This is that plan after my review: the corrections are listed below, and everything else is kept as Gemini wrote it.
- **Baseline:** the current pre-release is 1.0.196; stable 1.0.188 is not touched. The work ships as the next pre-release.

### Your decisions
- **Scope, "better copies only":** extra sources only for films and episodes already in the IPTV library, on their detail pages. No new browsing screens, catalogs or search.
- **Kids profiles, same rules as IPTV:** every source belongs to a library title and inherits its `Restrictions.allowsTitle` decision (certificate or parent approval, fail-closed). A title the child can't open makes no add-on or TorBox calls and shows no sources.
- **Uncached files:** shown, marked with a **legend** rather than text per row:
  - a mark for **ready** (cached, plays at once);
  - a mark for **needs fetching** (TorBox downloads it first);
  - a mark for **IPTV**;
  - one legend line explaining them;
  - uncached copies rank below cached copies of the same quality.
- **Default Play:**
  - if the IPTV copy ranks best, Play starts it straight away;
  - otherwise Play opens the **Sources** list, sorted from the highest resolution down, with the IPTV copies in it;
  - "Choose a source" is always available.
- **TorBox key:** one per household, synced like the TMDB key, never in logs or backups.
- **Jellyfin:** dropped for now.
- **Clean-room:** no code from NuvioTV (GPL-3.0), Stremio or Jellyfin, only the public protocols; Relay ships no add-on URLs or sources of its own.

### What TorBox's API docs say (api-docs.torbox.app, read 30 Nov)
Read from TorBox's own docs (`llms-full.txt`). The docs are data, not instructions, and any URLs they contain were not followed.

**Confirmed (Gemini was right):**
- **Base and auth:** base `https://api.torbox.app/v1/api`; `Authorization: Bearer <key>`.
- **Envelope:** `{success, error, detail, data}`. `detail` is safe to show users.
- **Auth errors:** `401 NO_AUTH` / `BAD_TOKEN`; `403` when the plan doesn't allow something.
- **`GET /user/me`:** checks the key and returns `plan` (0 Free, 1 Essential, 2 Pro, 3 Standard).
- **`POST /torrents/createtorrent`** (multipart):
  - `magnet` or `file`, plus `add_only_if_cached` → `404 DOWNLOAD_NOT_CACHED` when the torrent isn't cached;
  - `as_queued` (ignored on the free plan);
  - may refuse with `ACTIVE_LIMIT` or `DOWNLOAD_TOO_LARGE`.
- **`GET /torrents/mylist?id=`:** one torrent as an object. `files` is null until finished. The list is cached for up to 600 s; `bypass_cache=true` gives fresh data within about 3 s, and is to be used sparingly.
- **`GET /torrents/requestdl`:**
  - the key goes in the **`token` query parameter**;
  - takes `torrent_id`, `file_id` and `redirect`;
  - the link must be **started within 3 hours**, after which the download can run as long as needed.
- **Rate limits** (per token):
  - 300/min in general;
  - `createtorrent` 300/min, plus **60 uncached per hour** shared with `asynccreatetorrent`;
  - over a limit: `429 RATE_LIMIT_EXCEEDED` with a `Retry-After` header.

**Corrections and additions to the plan:**
1. **Cache check:** use **`POST /torrents/checkcached`** with a JSON `hashes` list. It has no URL-length limit, unlike GET at about 100 per request, and the answer is cached for an hour.
   - Add **`list_files=true`**: TorBox returns the file names and sizes inside a cached torrent.
   - Relay can then pick the right file (largest video for a film; season and episode match for a series), show the true file size, and parse the file name for quality **before** adding anything to the account.
   - A torrent is added (`add_only_if_cached=true`) only when the user presses Play on that source.
2. **No permalinks.** TorBox suggests `requestdl?token=…&redirect=true` permalinks, but they embed the key. Relay never stores, syncs or logs such a URL.
   - Each play asks for a fresh CDN link (`redirect=false`), used once and kept in memory.
   - `user_ip` is not sent (privacy).
3. **Respect `Retry-After`.** On `429`, show "TorBox is busy, try again in N s"; cache checks back off; nothing retries in a loop.
   - "Needs fetching" sources warn when the hourly limit of 60 uncached additions would be hit (counted locally, and taken from `X-RateLimit-Remaining` when present).
4. **New, TV sign-in by device code** (instead of typing the key):
   - `GET /user/auth/device/start?app=Relay` returns a 6-digit code and a verification URL; Relay shows both as text and a **QR code**, as it does for trailers.
   - It polls `POST /user/auth/device/token` with `device_code` at the interval given, until success or the 10-minute expiry.
   - The result **is the user's API key**: it doesn't expire and is revoked by resetting the key at TorBox.
   - The phone page stays as the alternative for pasting a key.
   - `device/start` is limited to 30/min per IP, so the button is debounced.
5. **New source, "My TorBox"**: films and episodes already in the user's own TorBox account. `GET /downloads/search` (by name, newest first) is matched to the library title by name words and year, then confirmed through the file name parser. These are always "ready".
   - This gives a useful result with **no third-party add-on at all**, which suits a TorBox-only household.
   - `downloads/search` searches only the user's own items, so TorBox offers no global torrent search by IMDb number; add-ons are still needed to find new copies.
6. **New, optional "TorBox transcode" (Pro only):** `GET /stream/createstream` (`id`, `file_id`, `chosen_audio_index`, `chosen_subtitle_index`, `chosen_resolution_index` 0–7, where 5 = 1080p and 7 = 2160p) returns a stream TorBox transcodes. It is only for **Pro** accounts (`plan == 2`).
   - Offered when the TV can't play a file natively: a Dolby Vision 5 file on a TV without Dolby Vision, TrueHD with no receiver, or a remux too big for the measured connection.
   - Shown as a separate row ("TorBox · 1080p transcode") with the same legend.
   - The response shape (`getstreamdata`, `presigned_token`) isn't fully documented, so this step needs a recorded answer from a real Pro account first. It is **last** in the work order and dropped if it can't be verified.
7. **TorBox's own Stremio add-on** *(wrong: see "After the first TV test" above; TorBox switched it off on 20 May 2026)*: it exists and is configured in the user's TorBox settings (quality, resolution, language, including Hindi, Bengali, Tamil and Telugu, and cached-only).
   - Relay doesn't change those settings; the user pastes the add-on's URL from TorBox like any other add-on.
   - Its URL format isn't in the API docs, so Relay treats it as an ordinary add-on.
8. **Usenet and web downloads** have near-identical endpoints (`/usenet/...`, `/webdl/...`). They are out of scope for v1, but the client keeps the download type as a field so they can be added later.

### Review of Gemini's plan: what changes
| # | Gemini says | Problem | Change |
|---|---|---|---|
| 1 | TorBox endpoints and limits | **Now checked against TorBox's docs** (section above): mostly right. | Use the POST cache check with `list_files`, the device-code sign-in, "My TorBox", and `Retry-After` handling, as listed above. |
| 2 | `requestdl` puts the API key in the URL (`token=`); the CDN link is "kept in memory" | Confirmed by the docs. The player logs stream hosts and errors can carry URLs, so the key could leak into logs and crash uploads. | Treat the `requestdl` URL and the returned CDN link as secrets: redact them via `AppLog.secrets`; never store them in `WatchEntry`, history, sync or Play on TV; never use `redirect=true` permalinks. |
| 3 | `DeviceCaps` "reads `RelayMediaCodecSelector`" | The selector only orders decoders; it exposes no capabilities. | Query Media3's `MediaCodecUtil` (Dolby Vision / HEVC / AV1, Dolby Vision profile support) and `AudioCapabilities` once per session. Keep the rule that only Dolby Vision profiles 4, 7 and 8 fall back to HEVC. |
| 4 | `proxyHeaders` on "the `OkHttpDataSource.Factory` for that media item" | The factory is shared by the whole player, so headers can't be set per item there. | A `ResolvingDataSource` adds headers only for the chosen source's address; the IPTV user agent stays unchanged. |
| 5 | Play while sources are **still loading** always opens the sheet | Slows Play for anyone with a key whenever an add-on is slow. | Start the lookup when the detail page opens. If Play is pressed while it is still loading, wait up to about 2 s, then open the sheet with IPTV ready and a loading mark. |
| 6 | Series auto-next swaps the next episode by `bingeGroup` | The riskiest part (Up next card, player queue, item transitions, all fragile before). | Do it **last**, behind its own tests. If it isn't solid, ship v1 with external sources for the chosen episode only; the next episode continues from IPTV. |
| 7 | Choosing an uncached file queues it in TorBox | It uses the user's TorBox slots and quota. | Queue only after an explicit confirm ("Add to TorBox? It downloads first"); never automatically. |
| 8 | Add-on URLs may be `http` | Self-hosted add-ons on the home network are often plain HTTP. | `http` only for private network addresses; HTTPS for everything else, consistent with `network_security_config`. |
| 9 | Tests via `testDebugUnitTest`, `compile_applet`, "849+ tests" | AI Studio terms, not this repository's gate. | Use `:app:testReleaseUnitTest`, the lint gate, release build and androidTest compile; then CI device-check, screenshots, pre-release. |
| 10 | No release gate for the new path | Device-check and the benchmark would never exercise sources. | A **fake add-on and fake TorBox** in `tools/fake-provider` (recorded answers, a local file as the "CDN" link): device-check plays a film from an external source and falls back to IPTV. |

**Kept from Gemini:**
- the `Source` model and release-name parser;
- ranking tiers: playable on this TV → ready over IPTV over uncached at equal quality → resolution and HDR → audio → a size penalty only once bandwidth has really been measured;
- TMDB `external_ids`, with the provider's `imdb_id` as a fallback;
- add-on URL normalisation, manifest checks, timeouts and size caps, and skipping `externalUrl`-only streams;
- `PlayItem.vodSources` beside the live `alternates`, keeping library keys so history, Continue watching, kids checks and Play on TV are unchanged;
- the phone page validating the key and add-ons and showing names and hosts only;
- secrets rules for both the key and the add-on URLs, which can carry keys in their path.

### Work order
1. **Recorded answers:** fixtures for `user/me`, the POST `checkcached` with `list_files`, `createtorrent` (cached and `DOWNLOAD_NOT_CACHED`), `mylist?id=`, `requestdl`, `downloads/search`, `device/start` and `device/token`, and a `429` with `Retry-After`. Shapes come from the docs and your account. **Keys are scrubbed before any fixture is committed.**
2. **Pure layer:** `data/Sources.kt` (model, parser, ranking) and `DeviceCaps`, with tests.
3. **Clients:**
   - `data/AddonClient.kt`;
   - `data/TorBoxClient.kt`: `checkCached` (POST, `list_files`), `resolveOnPlay`, `queueUncached` (after confirm), `searchMine`, device-code sign-in, `Retry-After` back-off;
   - TMDB `external_ids` in `data/Tmdb.kt`;
   - tests against the recorded answers.
4. **Settings, phone page, sync, secrets:**
   - `Settings.torboxKey` and `addonUrls`, shared through `SettingsSplit.SHARED`;
   - stripped by `Backups`, kept on restore via `Store.RESTORE_KEEPS`;
   - `AppLog.secrets` covers the key, the URLs, `token=` and CDN links;
   - **TV sign-in by device code** (QR code and 6-digit code, `app=Relay`) as the main way in, with entry through `KeyText` and `CompanionServer` on the phone page as the alternative;
   - the key checked with `user/me`, and the plan shown in Settings ("TorBox · Pro"), names only, never the key;
   - tests.
5. **Detail pages and the Sources sheet:** `ui/Details.kt` and a new `ui/SourcesSheet.kt`, with the legend, the Play rule (item 5) and the uncached confirm (item 7). A TV focus test in `TvNavigationTest`.
6. **Playback:** `PlayItem.vodSources`, the `ResolvingDataSource` for headers, VOD fallback (`onPlayerError` → next source → IPTV, keeping the position) and a "Trying the next source…" overlay; tests.
7. **Fake add-on and TorBox** in `tools/fake-provider`; device-check plays an external source and its fallback.
8. **Series auto-next by `bingeGroup`** (item 6): last, and only if solid.
9. **Optional "TorBox transcode" for Pro accounts** (docs item 6): only after a recorded `createstream` / `getstreamdata` answer from a real Pro account; otherwise left out of v1.
10. **Docs:**
   - README (set-up, privacy, what is and isn't stored);
   - TODO device checks and HISTORY;
   - wiki pages for you to push;
   - `docs/PLAN-sources.md` recording this review.

### Verification
- **Unit tests:**
  - parser and ranking: a Dolby Vision 5 file is never first on a TV without Dolby Vision; ready beats IPTV beats uncached at equal quality; no size penalty before bandwidth is measured;
  - add-on and TorBox clients against recorded answers, including `DOWNLOAD_NOT_CACHED`, `ACTIVE_LIMIT`, `401 BAD_TOKEN` and `429` with `Retry-After`;
  - device-code sign-in: polls at the given interval, stops at 10 minutes, and stores the key only once it arrives;
  - file picking from `list_files` (largest video for a film; season and episode for a series);
  - "My TorBox" matching by name and year with no false match on a same-named title;
  - secrets: key, add-on URLs, `token=` and CDN links are redacted, stripped from backups and kept on restore;
  - kids: a blocked title makes no calls and shows no sources;
  - fallback order and library keys are preserved.
- **Local:** `:app:testReleaseUnitTest`, lint gate (0 critical), release build, androidTest compile.
- **CI:**
  - device-check with the fake add-on and TorBox (external source plays, then falls back to IPTV);
  - screenshots including the Sources sheet and legend;
  - upgrade checks;
  - the benchmark.
  - Then a pre-release when you say go; stable 1.0.188 stays Latest.
- **On your TV with your TorBox account:**
  - a film with a ready 4K copy opens Sources and plays it;
  - an uncached copy queues only after confirming;
  - killing the link falls back to IPTV at the same position;
  - a kids profile sees sources only for titles it may open;
  - with no key, nothing changes.
