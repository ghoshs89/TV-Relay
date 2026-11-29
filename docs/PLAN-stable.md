# Road to stable: last review of the pre-release

## Context

Stable is **1.0.144**. The pre-release on `modern-watch-next` (**1.0.182**) is more than 50 commits and about 7,000 lines ahead, and all of it reaches stable users at once. Before going stable, the changes since `v1.0.144` were reviewed in three read-only passes (player and media; data, sync and upgrade; screens and kids access). The most serious findings were checked again by hand. On 29 Nov every finding was re-checked against the 1.0.182 code; the status column says what is true there.

**Verdict (29 Nov, first pass):** not ready. Five must-fix items, four of them not kids-specific: a crash, a sync problem with 1.0.144 screens, a wrong-certificate source and a stall.

**Released (30 Nov):** stable **1.0.188**, the same app code as release candidate 1.0.184, after the gate below passed (upgrade from 1.0.178 and 1.0.144, three benchmark runs). The on-device checks are still yours to do.

**Status before release (30 Nov):** every must-fix and should-fix item is fixed on `modern-watch-next` and goes out as the release candidate, together with the parent set-up prompt. What is left is the release gate below.

**What is fine:** no kids profile can *open* or *play* anything it shouldn't. Every way in still goes through `Restrictions.admit` / `allowsTitle`: Search, More like this, cast pages, Up next, Continue watching, My list, the hero and Play on TV were all checked. The kids rating and profile-isolation defects found in ChatGPT's review were fixed in 1.0.182 (see [PLAN-kids-age-groups.md](PLAN-kids-age-groups.md)).

## Decisions

- **Kids profiles after upgrading from 1.0.144 stay locked** (fail-closed) until a parent sets the year of birth. Kids Live TV stays empty until channels are allowed.
  - On the first start after the upgrade, a one-time **Set up kids profiles** screen behind the parent PIN walks through each child: year of birth, then Live TV channels. **Later** dismisses it, and the lock screen still offers the same.
  - The release notes explain it.
- **The three age groups** (Kids 0–9, Pre-teens 10–12, Teens 13–17) ship in stable; they are already in 1.0.182.

## Findings

### Must fix before stable

| # | Where | Problem | Status on 1.0.182 |
|---|---|---|---|
| M1 | `ui/Details.kt:533` | The Cast row uses the actor's name as its list key. TMDB lists an actor once per role, and a provider's cast text can repeat a name. A duplicate key makes the list throw, so opening that title's page **crashes Relay on every profile**. | Fixed in the release candidate |
| M2 | Kids ratings | A preschool word lowered a 3+/6+ certificate to 0; `NR`/`UNRATED` skipped parent approvals; the kids age memo could serve one profile's answer to another. | **Fixed in 1.0.182** |
| M3 | `data/SyncDoc.kt`, `data/SyncCodec.kt`, `data/Store.kt:163` | A profile syncs as one record and the newer copy wins. A 1.0.144 screen that edits a kids profile (name, limits, Home rows) writes it back **without** year of birth, approvals and allowed channels, wiping the parent's set-up on every screen. A screen that upgrades late can do the same through `addWatchNextRows`. It fails closed: the child is locked out, never let in. Replaces to-do 17. | Fixed in the release candidate |
| M4 | `data/Tmdb.kt:94-95, 135` | Without a TMDB number, a title is cached as `movie:<title>` with no year, and the search takes the first result. Two films with the same name share one certificate, which then decides kids access and is saved with the title. | Fixed in the release candidate |
| M5 | `ui/Home.kt:597-630` | On a kids profile, the New and Top rated movie and series rows filter the whole library inside `remember`, on the screen thread. Few titles pass, so the 30-title limit never stops the scan: up to 166,000 titles, again each time a language or certificate is learned. Stalls, or "Relay isn't responding". | Fixed in the release candidate |

### Should fix

| # | Where | Problem | Status |
|---|---|---|---|
| P1 | `player/AudioProcessors.kt:126, 135` | **Audio output → Stereo** has no mix for 3-, 4-, 5- or 7-channel sound (AC-3 3/2 without LFE, AAC 5.0, quad, 6.1). Media3 1.8 then fails playback. The 5.1 mix is also about 10 dB quieter than Automatic. | Fixed in the release candidate |
| P2 | `player/RelayMediaCodecSelector.kt:22` | **Dolby Vision → Automatic** sends Profile 5 (no HDR10 base layer) to the HEVC decoder on TVs without Dolby Vision, so the picture is pink and green; 1.0.144 refused it cleanly. Only profiles 4, 7 and 8 should fall back to HEVC. | Fixed in the release candidate |
| P3 | `player/AudioProcessors.kt:83-85` | Volume boost and night mode switch to a new audio format before the old one has drained, so a live channel that changes format (5.1 to stereo at an ad break) clicks. | Fixed in the release candidate |
| D1 | `RelayApp.kt:134-139` | The allowed-channels set and the list it came from are two plain fields read from several threads, so a sibling's channels can apply for a moment. (The approvals pair was fixed in 1.0.182.) | Fixed in the release candidate |
| D2 | `data/Catalog.kt:1039, 1052` | `learned_meta.json` and the learned-languages file are written in place. A power cut mid-write loses every learned certificate, and two saves can finish out of order. | Fixed in the release candidate |
| D3 | `data/Tmdb.kt:87`, `RelayApp.kt:148` | Every cache or disk hit that has a certificate clears the whole kids memo, so kids rows are judged again and again during background enrichment. | Fixed in the release candidate |
| D4 | `data/Catalog.kt:928` | Learned metadata loads lazily and may load on the screen thread the first time it is read. | Fixed in the release candidate |
| U1 | `ui/Library.kt:237, 437` | **Categories ▾** inside See all keeps the row's hidden type, dubbed and age filters, so the new category can show nothing or the wrong titles, for adult profiles too. | Fixed in the release candidate |
| U2 | `ui/Live.kt:235` | The Live TV channel list doesn't follow a change to the allowed channels while it is open. Movies and Series rows, See all and Watch next follow approvals since 1.0.182. Home and My list rows not re-checked. | Fixed in the release candidate |
| U3 | `ui/KidsParental.kt:161` | **Approve titles → Find a title** searches about 220,000 titles on the screen thread. | Fixed in the release candidate |

### Minor

Fixed in the release candidate: the stream info decoder name, video-only decoder ordering, both Up next card issues, the metadata worker start, and the Home row repeats. Left as they are: Stereo and AC-4 passthrough (documented), 1.0.144 screens re-applying sync (goes away as screens update), the MDBList retry (limited by the daily cap and the 429 pause) and the See all focus retry (to-do 19). The Stereo mix keeps its level, scaled so it never passes full scale; **Volume boost** makes up the difference.

- **Stream info:** keeps showing the previous channel's audio decoder after a channel change.
- **Decoder order:** the hardware-first sort also reorders audio decoders, undoing two of Media3's device workarounds (raw PCM, FLAC). It should reorder video only.
- **Up next card:**
  - Back hides it before closing the controls, so leaving takes three presses.
  - It stays on screen under a time-limit or still-watching panel.
- **Stereo:** doesn't stop passthrough for AC-4, which FFmpeg can't decode. Documented only.
- **1.0.144 screens:** re-apply the same sync data on every run. Noise only; it goes away once every screen has upgraded.
- **Background metadata worker:** a title queued just as it finishes waits for the next batch.
- **MDBList:** a deleted list is asked for again on every refresh; remember the failure for 12 hours.
- **See all focus:** the focus retry can pull focus back from the sidebar while a large list loads. It should stop once the user moves. Same area as to-do 19.
- **Home Recently added and Top rated rows:** use the title id as the list key without removing repeats, so a provider listing an id twice crashes Home. This dates from before 1.0.144; the fix is one line.

## Work, in order

1. **Sync:** the kids set-up gets its own sync record (M3).
   - Year of birth, approvals and allowed channels go into a `kids:<profileId>` record with its own time. 1.0.144 keeps records it doesn't know.
   - New screens always take a profile's kids fields from that record, so an edit on an older screen can't wipe them.
   - `addWatchNextRows` stops stamping its change as an edit.
2. **Crash and data:**
   - M1: the Cast row is keyed by TMDB id or name, with repeats removed.
   - M4: the year goes in the TMDB key, and a search hit is kept only if its year agrees (±1).
   - D1, D2, D4, and the Home row repeats.
3. **Parent set-up prompt** after the upgrade (see Decisions).
4. **Speed and screens:**
   - M5: the four Home rows are built off the screen thread, like "New in &lt;language&gt;".
   - U1, U2, U3 and D3.
5. **Player:**
   - P1: stereo mixes for 1 to 8 channels, louder but never over full scale.
   - P2, P3, and the cheap minor fixes.
6. **Docs and release notes,** including what families moving from 1.0.144 will see.

## Release gate

1. **Unit tests** for each fix above, then the full suite, the lint gate, a release build and the instrumented-test compile.
2. **CI on a release candidate** (pre-release), with device-check, TV and phone screenshots and the benchmark ticked.
   - Device-check also tests **upgrading over 1.0.144** (a second signed baseline beside 1.0.126).
   - The benchmark runs **three times** against 1.0.144 (to-do 18). Home fling and Search typing regressions are looked at before going on.
3. **On the TV and a phone:**
   - Upgrade over 1.0.144 and check the set-up prompt.
   - Open a film whose cast repeats a name.
   - Scroll kids Home quickly.
   - Use **Find a title** in Approve titles.
   - Play a 5.0 channel with **Audio output → Stereo**.
   - Edit a kids profile on a 1.0.144 screen and check its set-up survives on the new screens.
4. **Going stable, only when you say go:**
   - Fast-forward `main` to `modern-watch-next`. `main` is already part of its history, so nothing is rewritten.
   - The push to `main` publishes a normal release with GitHub's Latest label.
   - Check the APK is attached and signed, installs over 1.0.144, and is offered by the in-app updater on a Stable-only screen.
