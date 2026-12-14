# Relay to-do list

## Checks before stable promotion (verified on device before `main` promotion)

- Verified on physical hardware before promoting `v1.0.242` to `main`: interrupt/resume episode downloads on USB/network storage, disconnect/reconnect destination, offline playback, account isolation across provider switches, and multi-device Nuvio import session persistence (`scope=local`).


Nothing here is started until it's asked for. Newest additions at the top of each section.

The plans so far are finished. What they did, measured and learned is in [HISTORY.md](HISTORY.md); their full text is in the repository's history (`git log -- docs/PLAN-5.md docs/PLAN-6.md docs/PLAN-7.md`, and the same for the older plan files).

## For you to do (nobody else can)

| # | What | Notes |
|---|---|---|
| D | **Old update token, if not done yet** | Every screen is past 1.0.110, so delete the old update token on GitHub and the `RELAY_UPDATE_TOKEN` secret. |
| B | **Device checks, on the TV and on the phone** | The lists under "Check on a device". Seen working on your TV and phone so far: **Close Relay?** on Back (1.0.114), **Play on TV** for a channel from the phone (1.0.115, 21 Nov). Still to look at: the phone player full screen and touch sizes (1.0.110), the catch-up and series additions to Play on TV (1.0.116), the trailer QR code and the summary (1.0.117), and the plan 4 start-up timings for the measurements table in HISTORY.md. |
| C | Delete the scratch branches on GitHub | `p2`, `p2base`, `p2r`, `p2s`, `p3base`, `p4base`, `p4base-big`, `pB`, `pC`, `pE1`, `pE2`, `pFA`, `pFB`, `pFC`, `plan3`, `plan4`, `plan4-big`, `plan4-exec`. |

## To do

On the physical TV, check the signed upgrade from 1.0.178, switch between two kids profiles with different approvals, and play a parent-approved title marked NR. See [the kids age-group plan](PLAN-kids-age-groups.md).

| # | Item | Notes |
|---|---|---|
| 23 | Sources: next episode from the same source | Today the next episode plays from IPTV even when the current one came from TorBox or an add-on. Match the next episode by the add-on's `bingeGroup` (plan item 8); needs its own tests around the Up next card and queue. |
| 22 | Sources: TorBox transcode (Pro) | `stream/createstream` for files the TV can't play natively (Dolby Vision 5 without Dolby Vision, TrueHD without a receiver). Needs a recorded answer from a real Pro account first (plan item 9). |
| 21 | Paused-movie position test on the emulator | `ReliabilityTest.movieKeepsPlayingOrPausedAcrossStopAndStart` failed once (run 196: "Paused movie moved by 304ms", limit 250) and passed on re-run with the same code; it reads the position right after `pause()`, while the playback thread can still be slightly ahead on a slow emulator. If it fails again, read the position after the player reports paused instead of widening the limit. |
| 14 | Optional protocol bumps after all screens update | Once every screen in the household runs the hardening release or newer: switch `ParentPin.hash` default output from `v1` to `v2$` PBKDF2 (verification already accepts both), and optionally add a commitment message before key exchange in `Pairing` (`/pair/*`). |
| 19 | See all focus on a TV | After See all, focus sometimes ends on the sidebar's profile item a moment after landing on the first poster (TV emulator, runs 174–175); Right goes back into the grid. Find what moves it. |
| 16 | MDBList list format | MDBList's API documentation couldn't be read from the build session, so the list parser accepts every shape seen in its other answers and treats a bare `id` only as a hint (a copy found by it must agree on year and title). With a real key, check that **Movies → Categories ▾** shows your MDBList lists with the right titles; if a list is missing or wrong, the detailed-log line "N of M lists have titles your provider has" and one recorded answer are enough to fix it. |
| 18 | Live TV after the player, Movies grid going up | Pre-release 1.0.192, three runs (HISTORY §3): Home fling is back at about 20 ms (20 / 92 / 20). Holding Up in Live TV right after leaving the player is still 197–249 ms; the side-panel debounce didn't change it, so look at what returning from the player does (focus restore, the list's recomposition, image reloads, a GC after the player is released). Holding Up through the Movies A–Z grid is 143–205 ms, newly visible now that the stretch scrolls. The cold-start gate's 4× ratio still needs re-basing. |
| 15 | **Unified top-bar navigation & Categories modal** | Done in the updated pre-release: Live TV, Movies and Series now share Home's single-rail navigation with a top browse bar, **Categories ▾** modal picker, and compact Hero strip (the legacy inner category rail has been removed, and `Guide` lives directly inside **Live TV → Guide grid**). |
| 2 | Guide grid: draw only the programmes on screen (plan 5, U4) | Each row builds every programme in an 11 hour window. Needs a benchmark run before and after; the guide stretches now exist. |
| 3 | Player recovery (plan 5, B1) | Add an automatic retry for a film after a transient network drop (direct live streams now stop in the background and re-tune cleanly on return). |
| 4 | **Finish splitting the player code** | Done so far (1.0.30): kids limit timing, audio and subtitle choices, failure panel, pause bar and its arithmetic, reminder banner, number entry and the picture-in-picture ratio are separate classes with tests. `PlayerActivity.kt` is about 1,540 lines. Not done: live channel switching and recovery (`LiveSession`), the pause buffer controller (`TimeshiftController`) and view construction (`PlayerViews`). After the player checks in B. |
| 5 | Up next card and last five channels | Plan 2 items D6 and D4. With to-do 4. |
| 6 | Phone layout on short screens (plan 5, P7) and double-tap to skip (P8) | P7 after a look at the phone: a phone on its side is only about 360 to 410 dp tall. |
| 7 | Media session on phones (plan 5, Q5) | Lock-screen, headset and picture-in-picture controls. Needs one more Media3 library. |
| 8 | Tune the fast tier from a phone log | The phone's shorter waits in `data/DeviceTier.kt` are first guesses. |
| 9 | Real baseline profile (plan 2 item A4) | The profile in the repo is a wildcard list. A generated one needs a Macrobenchmark run. |
| 10 | Plan 4 leftovers | The first start after an update was 3 to 35% slower on the emulator (cause not found); the saved copy's channel read. Both need the TV log. |
| 11 | Benchmark: a phone-shaped emulator pass and a `detail-open-and-back` stretch | Touch flings were added to the existing run in plan 5; a separate phone profile was not. |
| 13 | **Stay close to live** | With pause & rewind on, each stream hiccup leaves the picture about 3 s further behind live for good (0:24 behind in the 18 Nov screenshot). Plan: play slightly faster (about 1.1×) until close to live when the viewer didn't pause or rewind, jump to live past about 30 s, and measure "behind live" by time instead of by data. Channels sending Dolby or DTS straight to a sound bar can only jump. |
| 14 | Plan 10 leftovers | TV Settings as two panes (list and page side by side); a **See all** button in each TV row's header without changing what Up and Down reach between rows. |
| 12 | Sync, later polish | Pairing link shown as a QR code on a TV; a hint under a Continue watching card that came from another screen; an extra pull when a detail page opens; WebDAV if you would rather keep the data at home. |

## Check on a device

Plan 10 (TV and phone navigation; prerelease after 2.0.297):

| Item | What to look for |
|---|---|
| Live remote | Up / CH+ next channel, Down / CH− previous; OK pauses (where pause & rewind is on) and shows the controls; Left the channel list; Right the controls. Volume and mute don't move focus. |
| Film remote | Left/Right several times: the bar at the bottom adds up ("+1 min 30 s") and lands once; OK pauses with a short bar; Down opens the controls; Up the top bar. |
| Start and Back | Relay opens on Home's first row with the sidebar narrow. Choosing Movies in the sidebar moves focus into Movies. From any page, Back → sidebar on Home → Close Relay?. In Live TV's list, Back first goes to the top row. |
| Dialogs | Live categories, Sort & filter, Movies/Series filter and categories, season picker and Continue watching's See all open on the current choice, never on Close. |
| Process death | Open a film's page, put Relay in the background, run `adb shell am kill dev.relay.tv`, return: the film's page and its Back to Home come back. |
| Phone and tablet | Top bar gear and avatar sheet (My list, Downloads count, Switch profile); a tablet shows the rail; the player's channel list fits and closes on a tap beside it; the phone guide plays on a tap on what is on now. |

Plan 9 (storage, focus, alignment; prerelease after 1.0.259):

| Item | What to look for |
|---|---|
| Storage | After the first start on a large playlist, Settings → Storage & performance shows a much smaller IPTV catalogue and external guide. **Clear artwork and metadata cache** empties artwork and metadata, not the library. |
| Focus while browsing | Browse Home, Movies, Series, Live TV / Guide and My list for a few minutes while artwork and languages load: focus never jumps to the sidebar or to Home. Left still opens the sidebar; Back still reaches it. |
| Phone | The series Download dialog's buttons are not cut short; a paused film shows the picture, not the loading poster; Stats for nerds fits in landscape. |

Ratings, quality badges, watched marks and thumbs, and downloads (pre-release after 1.0.203, [PLAN-ratings-downloads-marks.md](PLAN-ratings-downloads-marks.md)), on the TV with your MDBList key; the phone for the second half:

| Item | What to look for |
|---|---|
| Offline playback (fix pass on 1.0.217) | Download a film, turn Wi-Fi off, play it from its page and from Downloads: it starts, and Stats for nerds (Info key) says **Source Downloaded**. Before the fix it streamed from the provider and failed offline. |
| Finishing a film | With MDBList sync on for your profile, watch a film to the end: a few seconds later it is on mdblist.com as watched. With **Delete a download after I've watched it** on, its download is gone after you leave the player. |
| Ratings row | A film page shows a row of logos with scores (IMDb, TMDB, Trakt, Letterboxd, Rotten Tomatoes, Metacritic where MDBList has them) and the age certificate in a box; Relay's own "x.x/10" is gone. Check each logo draws (the TMDB, Trakt and IMDb ones are the likeliest to look wrong). The first time after updating, titles you saw before fetch their other scores. |
| No key | Remove the MDBList key: the row shows only TMDB's score with the TMDB logo. |
| Quality badges | Choose a source: each row shows badges (4K, Dolby Vision, Atmos, Remux ...) instead of text; **i** on a copy shows them larger; Stats for nerds in the player shows badges for what is really playing. |
| Mark watched | **Mark watched** on a film moves it out of Continue watching; on a series, the series, a season and one episode (hold OK on an episode) each mark the right episodes; the card says **Watched**. A second screen shows the same after sync. |
| Rate | **Rate** → Not for me / I like this / Love this; the button then shows your answer; taking it back clears it. A Not for me title sinks in Recommended for you. |
| MDBList sync | Settings → Library & guide → **Send watched and thumbs to MDBList**: pick your grown-up profile. Mark a film watched and give it **Love this**; a few seconds later mdblist.com shows it watched and rated 10. Rate another **Not for me** (3) and take one back (removed on MDBList). A kids profile is never offered. |
| Downloads need a drive (TV) | On a TV with no USB drive: **Download** on a film shows "Connect a drive to download" with a button to Settings, and nothing is queued. Plug in a USB drive: Settings → Downloads names it with its free space, **Download** now works, and the file is under `Relay/Movies/` on the drive. |
| Unplug the drive | Unplug it mid-download: it pauses as "Drive not connected", and carries on when plugged back in. A finished download shows the same until then. |
| Network folder | Settings → **Choose a folder for downloads**: pick a share your file manager shows (SMB, NAS). A film downloads into it and plays from there; pause and resume may restart if the share does not accept appending. |
| Choose a source | Colour dots, the two legend rows: press **Ready** and only green copies stay, press it again and all return; press a source (Torrentio, PenguPlay, IPTV) the same. A Torrentio Real-Debrid copy shows the add-on's own mark, not TorBox's. |
| Why it closed | After a close you did not cause, the next log has an "Exit:" line with Android's reason (low memory, native crash …). |
| Download a film | Settings → Library & guide → Downloads: pick a USB drive (a phone may also pick this device). On a film page choose **Download**: the button counts up, a notification shows, and the file appears under `Android/data/dev.relay.tv/files/Relay/Movies/`. Turn the network off: **Downloads** in the sidebar plays it, and so does the film page. |
| Season and episode | **Download season** queues every episode of the open season; they run one at a time; downloaded episodes play on in order. Pause, resume and remove from the list. Restart Relay mid-download: it carries on from where it stopped. |
| Pause while watching | With **Pause downloads while watching** on, a running download stops while a film plays and carries on after. |
| Full drive | Choose a drive with little space: the download fails at once with "Not enough space: needs … MB, has … MB". |
| Kids | A kids profile has no Download buttons and sees only downloads of titles it may open. |

TorBox and add-on sources ([PLAN-sources.md](PLAN-sources.md)), on the TV with your TorBox account:

| Item | What to look for |
|---|---|
| Sign in | Settings → Library & guide → **TorBox and add-ons (optional)** → **Sign in to TorBox**: approve the code on the phone; the dialog shows your plan. The key appears nowhere on screen or in the log. |
| Search line | With only TorBox signed in, open a film: the list says "Searched your IPTV and your TorBox downloads…", and the log line (detailed logging) reads `Sources m:…: IPTV 1 · My TorBox n · add-ons none …`. |
| My TorBox | A film already in your TorBox account (torrent, Usenet or web download) shows as **My TorBox**; a Bengali or Hindi library title finds its English-named download. |
| Add-on from the phone | **From my phone**: paste the address of a Stremio-style add-on you use with TorBox; the phone shows the add-on's name and host only. 4K copies then appear for films you don't own. |
| Source marks | Choose a source shows Ready / Download first / Unverified / IPTV chips that match what happens: Ready starts at once, Download first asks before adding, Unverified plays but may take a moment. With detailed logging on, each add-on copy has a line with its name, mark and reason; send one if a mark is wrong. |
| i on a copy | Right from a row reaches **i**; it shows release, origin, reason, video, audio, size, bitrate and whether this TV plays it. |
| Audio · Info | On a film with several audio tracks (a dubbed film), Menu or Up opens the list; choosing one switches the sound, and the next episode of a series keeps it. |
| Stats for nerds | Info key (or Audio · Info → Stats for nerds): the overlay updates every second; buffer and connection numbers move; dropped frames count up on a struggling stream. |
| Poster while loading | Starting a film or the next episode shows the poster and title until the picture appears. |
| Add-ons, named | TorBox dialog → **Add add-on** → **Open AIOStreams** / **Open Duck-Tools** (or the phone page buttons). Set one up, paste its `manifest.json` link: it is added, not replacing others; **Remove** takes out just that one. Pasting the setup page itself is refused with a hint. |
| Import from Stremio | Phone page or TV: Stremio email and password (or authKey) → stream add-ons appear in the list; the log says only that an import ran. |
| Copy TorBox key | TV: the key is on the clipboard, then gone after 60 s. Phone page: **Copy saved TorBox key** pastes it. The log shows that it was copied, never the key. |
| Uncached add-on copies | An add-on copy marked ⏳ / Uncached shows ◷; choosing it asks **Open anyway**, and a failure plays IPTV. |
| IMDb from Cinemeta | With an add-on set, open a film whose page says "No confident match" in the log's Ratings line: its Sources log line ends `IMDb Cinemeta`, and add-on copies appear when Cinemeta has the exact title and year. |
| Test sources | TorBox dialog → **Test sources**: lines for TorBox (plan, time), your downloads (searchable), and each add-on (name, host, types, time). |
| Next copy | If a ready copy has dropped out of TorBox's cache, choosing it moves on to the next one with a short message, then to IPTV. |
| A ready 4K copy | A film with a cached 4K copy: Play opens **Choose a source**, 4K at the top with ●, and it plays. **Sources** on the page shows the same list. |
| IPTV is best | A title with no better copy: Play starts IPTV at once, as before. |
| Needs fetching | A ◷ copy asks **Add to TorBox?** and adds it only after you confirm. |
| Fallback | Start a TorBox copy, then cut the network briefly or wait for a failure: "That copy didn't play. Trying your IPTV copy…" and IPTV continues at the same place. |
| Kids | On a kids profile, Sources appears only for titles the profile may open. |
| No key | Remove TorBox and add-ons: detail pages look and play exactly as before. |

The memory and responsiveness pre-release ([PLAN-memory-responsiveness.md](PLAN-memory-responsiveness.md)), on a TV with a remote (and a phone in landscape):

| Item | What to look for |
|---|---|
| 4K 10-minute soak | Play a 4K channel for 10 minutes, leave to Movies, and scroll rows and **See all**: no stalls and no low-memory close. With detailed logs on, check for `Buffer plan:` and whether `Buffer byte cap reached` appeared without stalls. |
| TV Home button return | Open Movies, press the remote's **Home** button, then reopen Relay right away: Movies rows show immediately without a 3–4 second rebuild (the log shows `onTrimMemory(20): CHEAP_ONLY`, keeping heavy row caches intact until real memory pressure). |
| Live TV after the player | Leave a live channel and hold **Up** through the channel list: check whether scrolling feels smooth and note the right-hand panel settles cleanly after you stop. |
| Home fling | Scroll or fling across Home rows: smooth transitions between wide Continue watching / Up next rows, channel tiles and poster rows. |

The pre-releases on `modern-watch-next` (1.0.147 to 1.0.153), on the TV with the remote and on a phone in landscape:

| Item | What to look for |
|---|---|
| Sidebar & top browse bar | TV sidebar lists Profile, Search, Home, Live TV, Movies, Series, My list, Settings (no top-level **Guide** tab). Left from Live TV channel rows, Movies grid or Series grid reaches the sidebar cleanly; **Categories ▾** opens the category modal, and **Live TV → Guide grid** opens the timeline guide. |
| Phone bar | Home, Live TV, Movies, Series, Search and More (My list, Settings, Switch profile) all open, nothing is cut off. |
| Home hero | Scroll quickly across a row (on Home, Movies or Series): nothing stutters, and the picture changes once you stop. With a TMDB key, the title's logo, age certification and summary show; Hindi-dubbed Hollywood films show a `Hindi dubbed` label. |
| Kids approvals and channels | On a kids profile: unrated titles are gone until **Approve titles for …** approves a category or a title; Live TV is empty until **Live TV channels for …** allows some (**Allow suggested up to age N** fills it from recognised children's channels). Movies/Series show character icons and Watch again / age-group / Learn & discover / Music rows. |
| Kids year of birth | An existing kids profile shows *Ask a parent to set the year of birth* and nothing else until **Set year of birth** (parent PIN). Set born 2020 (age 6), then born 2013 (age 13): Home, Movies, Series, Live TV, Search and My list change to match; an over-age title can't be opened or played, including with **Play on TV** from a phone. A new kids profile can't be saved without a year. |
| Movies and Series rows | Movies and Series open on a large picture of the focused title, then rows (Recently added, Top rated, New in your languages, Dubbed, genres, MDBList and TMDB lists, pinned categories). Up/Down between rows and Left/Right along one feel quick on a big library; **See all ›** opens the grid and Back returns to the same row; **Browse all categories** opens any category; a kids profile sees only rows and titles for its age. |
| One-press favourites | Live TV: Right on a channel reaches its ☆, OK adds or removes it. In the player, with the controls up, **Up** reaches **Favourite** and **Channels**; the channel list has a ☆ on every row. |
| Decoders in stream info | When a stream starts, the stream info names the decoders, e.g. *video c2.amlogic.hevc.decoder (hardware)* and *audio FFmpeg ac3 (software)* or *passthrough to receiver*. |
| Picture and sound | On TV speakers: **Night mode** and **Volume boost +6 dB** are audible; **Audio output → Stereo** against Automatic on a 5.1 film; **Match TV refresh rate → Seamless** on a 24 fps film; **Hardware tunneling** on a 4K film; **Dolby Vision → Play as HDR10** on a Dolby Vision stream, if your playlist has one. |
| Clickable cast | On any Movie or Series detail page, tap an actor in **Cast**: their filmography screen opens with bio and matching movies/series in your library; Back returns focus to that actor card. |
| Dubbed & Live TV categories | Under **Movies**, open **Hindi**, **English** and **Dubbed**: Hindi-dubbed Hollywood titles appear under **English** (and **Dubbed**) instead of cluttering **Hindi**, while South Indian titles stay in **South Indian**. Under **Live TV → Categories ▾**, `IN`/`IND`/`INDIA` variants merge into one **India** group and English channels like Star Movies or WION appear under **English**. |
| Up next | Finish an episode: the next one appears in **Up next**, not in Continue watching. Hold OK to remove it; it returns after you play that series again. |
| Recommendations | **Recommended for you** and **Because you watched …** appear after finishing a film or two; nothing already watched shows. Hold OK → **Not interested** removes it at once, and it stays away on another screen after a sync. |
| Detail pages | Full-width picture, logo or title, Play/Resume, Start over, Trailer, My list, Play on TV; clickable cast with photos (TMDB key); seasons and episode cards; **More like this** at the bottom. |
| Trailers | With SmartTube installed, Trailer opens SmartTube; without SmartTube, Morphe, ReVanced or YouTube in that order; with none, the QR code. Which app opened is in the log ("Opened in …"). |
| End-of-film card | In the last 30 seconds of an episode, "Up next in N s" counts down; OK starts it now, Back hides it. After a film, the card suggests a recommendation that starts only with OK. |
| Older screens | A screen still on 1.0.144 keeps syncing with a beta screen, without "Update Relay on this screen to keep syncing". |
| Before stable (to-do 20) | A film whose cast repeats a name opens without closing Relay; **Audio output → Stereo** plays a 5.0 channel; a kids profile edited on a 1.0.144 screen keeps its year of birth, approvals and channels on the newer screens. |

For the beta pre-release rollout, try the following on a TV with a remote and on a phone in landscape.

| Check | What to look for |
|---|---|
| Content-type and language chips | In Live TV, pick **Sports** or **News**, then **All**: the channel list filters immediately and keeps D-pad focus predictable. In Movies and Series, combine a language chip with a genre chip (**Action**, **Comedy**, **Kids**). |
| Usage stats & diagnostic upload | After setting `RELAY_TELEMETRY_URL`, open About & diagnostics: **Share anonymous usage stats** clearly explains what is sent vs never collected; **Send diagnostic report** returns a 6-char `#CODE` and appears on `/dashboard` without provider URLs or credentials. |
| Live TV background and PiP | Press Home on a TV while a live channel plays: audio stops and the connection closes; reopen Relay and the channel tunes back in. On a phone, Home enters picture-in-picture; locking the screen stops the live stream. |
| Kids and hidden-category guards | Hide a category or switch to a kids profile: titles and channels in blocked categories disappear from Home rows, Favourites, History, reminders and channel versions. |
| PIN cooldown | Enter a wrong PIN five times: the dialog waits 30 seconds before accepting another try, and existing household PINs continue to sync with 1.0.135 screens. |

For 1.0.135, try the following on a TV with a remote and on a phone in landscape.

| Check | What to look for |
|---|---|
| Pause titles | Pause a movie, the next episode, a catch-up programme, and rewound live TV. The title stays after controls fade and clears on resume. A long title wraps above the picture. |
| Settings | Open a category, open and dismiss a dialog, then press Back. The previously opened category has focus. Confirm subtitle preferences, parental PIN prompts, and backup entry points. |
| Household sync | Delete one favourite and one resume entry while a second screen changes different entries. Sync twice, then deliberately add a removed favourite back. |
| Live format | Open a channel that returns an HLS playlist from a `.ts` address. Switch to an MPEG-TS channel and check that pause and rewind still work. |


The safety release (1.0.126):

| Item | What to look for |
|---|---|
| Keys-only phone page | Settings → Library & guide → TMDB API key → **Send from my phone** (parent PIN first when one is set). The phone page shows only the keys form; a key still saves. Opening the page's address with `/restore` or `/backup.json` on the end says the page can't do that. |
| Other phone pages | The sign-in screen's page shows only sign-in; **Turn on sync** shows only sync; Settings → Backup & phone → Phone companion still shows everything. |
| Play on TV with pause & rewind on | With **Pause & rewind** on and a channel playing on the TV, send another channel from the phone. On the TV, the new channel can still be paused and rewound a minute later. |
| Picture-in-picture on a phone | Play a channel, press Home: the picture keeps playing in a small window. |
| Settings after joining | A screen that joins sync keeps the household's API keys, guide address and languages, even if its subtitle size was changed first. |

For the reliability release, verify parent PIN switching and cancellation on a TV remote, guide focus during a half-hour rollover, and picture-in-picture and live pause-and-rewind when backgrounding on a phone. The household migration to a separate private repository has been confirmed.

Trailers and the summary (1.0.117):

| Item | What to look for |
|---|---|
| Trailer QR on a TV | On a film or series page with a trailer, **Trailer** shows a QR code and nothing opens on the TV. Scanning it with a phone opens the trailer in YouTube on the phone. Back or **Close** returns to the page with focus on the button. The same for **Find a trailer**. |
| Trailer on a phone | **Trailer** still opens the YouTube app. |
| The summary | On BB.Bakshi (or any title whose summary ended in "Read all"), that text is gone and a cut summary ends with "…". Down from the buttons reaches a long summary, which says **More**; OK shows the whole text, Up and Down scroll it, Back closes it. A short summary is skipped by the remote as before. |

Play on TV (first build that contains it). Phone and TV in the same sync household, on the same Wi-Fi, Relay open on the TV:

| Item | What to look for |
|---|---|
| Live channel | Play a live channel on the phone, tap the video, **Play on TV**, choose the TV. Within a few seconds the TV tunes it, Up and Down move through that channel's category, and the phone's player closes with *Playing on …*. |
| Film | Watch a film on the phone to about 42 minutes and send it: the TV continues at about the same minute. The same from the film's page with **Play on TV**. |
| Episode | Send an episode from the phone's player: the TV continues it, and the next episode follows on the TV. |
| Channel panel | In Live TV on the phone, open a channel's panel and use **Play on TV**. |
| Kids profile on the TV | With a kids profile open on the TV, sending a channel from an adult category is refused, and the phone says why. |
| TV on the profile picker | The phone says to pick a profile on the TV first. |
| Relay closed on the TV | The phone finds no TV and says what to check. |
| Something already playing on the TV | A film playing on the TV keeps its position in Continue watching when the phone sends something else. |
| Not shown where it shouldn't be | No Play on TV button on a TV, or on a phone without sync. A phone of another household (your friend's) lists none of your TVs. |
| Catch-up and Start over | Play a catch-up show on the phone (or a programme with **Start over**), tap the video, **Play on TV**: the TV continues it at the same minute. |
| Series page | **Play on TV** beside **Continue S… E…** sends that episode at the same place; holding an episode card sends that episode. |
| Catch-up list | In a channel's panel, **Catch-up**, hold a past programme: Play on TV sends it. A short press still plays it on the phone. |
| A TV not yet updated | A TV still on 1.0.115 asks to update Relay when it is sent a catch-up show, and still accepts channels, films and episodes. |


Plan 6 (1.0.112), on a TV and a phone you use with a VPN:

| Step | What to look for |
|---|---|
| 1 | Phone page → paste the provider's whole message → Send to TV. Settings → Account & sync lists four servers: two "Without VPN", two "With VPN". |
| 2 | VPN off: tune a channel. Settings → Account & sync shows a "Without VPN" server in use and the VPN line says Off. |
| 3 | VPN on: tune another channel. It starts within about 5 seconds; a "With VPN" server is in use and the VPN line says On. |
| 4 | If either step is slow, send the log: its header lists every server with its mark and state. |

Plan 7 (first build that contains it), on a phone and a TV:

| Item | What to look for |
|---|---|
| Closing Relay | On Home press Back: **Close Relay?** appears with **Stay in Relay** selected. Press Back again: the question goes away and Relay stays. Press Back twice quickly several times: Relay never closes. Choose **Close Relay** with OK (or a tap): it closes. Try it on each tab, on the profile picker and on the sign-in screen. |
| Detail pages | On a film or series page, Back still returns to the list, with no question. |
| Leaving the player | Press Back once in a film and in a live channel: a large centred prompt reads *Press Back again to leave the player*. A second press within about two seconds leaves; waiting lets it disappear. |
| Updates without a token | Settings → About & diagnostics shows the update state with no "token" message; with a newer release published it offers the update and installs it. |

Plan 5 (first build that contains it), on the **phone**. Turn on Settings → About & diagnostics → **Save detailed logs** first, and send the log afterwards (**Share logs** works on phones):

| Item | What to look for |
|---|---|
| Player fills the screen | No status bar or gesture bar over the video. Nothing (channel name, stream info, Channels button, pause bar) hidden behind the camera cut-out. Turn the phone to the other landscape side: still right. A swipe from the edge shows the bars for a moment. |
| After a dialog | Open the audio or subtitle menu in the player and close it: the bars go away again. |
| Picture-in-picture | Leave with Home while a film plays, come back: full screen again, bars hidden. |
| Headphones | Pull out or switch off headphones during playback: it pauses. |
| Touch sizes | The Live TV toolbar chips, the A to Z letters and the buttons in the channel panel are easy to hit with a thumb. Say if the taller toolbar leaves too few channel rows. |
| Overlay sizes | The channel name, stream info and failure panel look the same size as on the TV, not smaller. |
| Flings | Fling Live TV → All channels, Movies, Home and the guide grid. Posters fade in on a fast phone. |
| Typing | Search and Find in Live TV answer sooner after the last letter than on the TV. |
| The log | The top has a *Device tier:* line; it should say *fast* on a recent phone. *Frames* lines end with *late for a 120 Hz screen* when frames were late. |

Plan 5, on the **TV** (nothing should feel different except where listed):

| Item | What to look for |
|---|---|
| The log | *Device tier: standard* with the same numbers as before (lists at once 3, guide wait 350/120 ms, images 8/4, refresh after 20 s). |
| A to Z | Live TV → All channels → Sort: A–Z. No pause when the list appears; the letter strip jumps to the right place. |
| Opening a title | Open a film (with a TMDB key), press Back: the grid is as you left it, not dimmed and rebuilt. |
| Home | Rows *New in Hindi* and the like appear without holding up scrolling. |
| Search | The second and later searches are quicker than the first. Memory in the log after a search: say if it is much above 180 MB. |
| Pinned categories | Pin a category, open a channel from it, press Back: focus returns to the pinned row, not the one under its country. |
| Player | Overlays, margins and the failure panel look exactly as before. |

Plan 4 (first build that contains it; see Done). Run this routine once after installing the release, so the numbers are comparable with the table in [HISTORY.md](HISTORY.md) section 2. Run it on the TV, and once on the phone too:

| Step | What to do and look for |
|---|---|
| 1 | Settings → About & diagnostics → **Save detailed logs** on. |
| 2 | Install the update (the first start after it takes the long way once, about a minute, and writes the saved copy a few seconds after the lists are ready). Then unplug the TV for 10 seconds, so the next start is a real cold one. Open Relay and wait until channels show; this start should take seconds, not a minute. |
| 3 | Open Live TV → All channels and scroll for 20 seconds. Open the guide. Open Movies, then Series. Search for a channel name. Tune three channels. Nothing should stutter more than before. |
| 4 | Next day, when the library is more than 6 hours old, open Relay from cold again and leave it on Home for 2 minutes. This catches the refresh: it starts about 20 seconds after launch and should leave the first minute of browsing smooth. |
| 5 | Settings → Backup & phone, scan the QR code, press **Download logs** on the phone and attach the file. The top of the log has a *Library snapshot:* line (used, or not used and why) and the library lines say *Library from saved copy in … ms*. |

Fill the "After plan 4" column of the table in [HISTORY.md](HISTORY.md) section 2 from that log. Targets: channels on screen 10 s or less after process start (was 56.4 s), all lists 15 s or less (was 62.7 s), memory after load 160 MB or less (was 151 MB), refresh peak no higher than 241 MB.

Plan 3 (first build that contains it; see Done):

| Item | What to look for |
|---|---|
| Keys from the phone (F) | Settings → Library & guide → TMDB API key (or Rotten Tomatoes scores) → **Send from my phone**. Scan, paste a good key and a bad one. The phone and the TV both say whether each was accepted; the TV window closes after a good key; scores and artwork appear on a movie page. |
| Trailers (G) | Since 1.0.117, on a TV **Trailer** and **Find a trailer** show a QR code instead of opening YouTube (see the row at the top of this list). On a phone they open YouTube and Back returns to the same page; on a phone without YouTube the QR code appears. No button on a kids profile. |
| Nothing looks different after the storage change (H1) | Remove a Continue watching card, add and remove a favourite, change a setting, restart Relay: everything is as you left it. Kids viewing time still counts and still stops at the limit. |
| Turn on sync (H2) | Make the private repository and token (README, *Sync between screens*). Settings → Account & sync → Turn on sync, scan, paste. The status says *In sync*; change a favourite and a commit appears in the repository within about a minute. Sync stays off until you do this. |
| Add a second screen (H3) | On the new TV: Settings → Account & sync → Join sync from another screen (or the sign-in page's *I already use Relay on another screen*). On the first: Add a screen. Check: the new TV is listed within a few seconds (does discovery work on your Wi-Fi?), both show the same six digits, Join signs the new TV in by itself and shows the same Continue watching, favourites, keys and languages. |
| Hand-over | Stop a film on one screen, open it on the other: it resumes near the same place. Remove a Continue watching card on one; it doesn't come back from the other. |
| Offline | Switch Wi-Fi off on one screen, change things on both, switch it back on: both sets of changes survive. |
| Lost screen | On a screen, **New household key**; another screen then shows that its key no longer opens the file and offers **Join again from another screen**. |
| Kids time across screens | A kids profile with 60 minutes a day: 30 minutes on each TV ends the day. |
| Speed on a TV | The sync status shows the last time and size in the logs; with Save detailed logs on, check no list or playback stutter lines appear around a sync, especially right after the app opens. |

Plans 1 and 2:

| Item | What to look for |
|---|---|
| Hold OK (1.0.38) | On Home, holding OK on a Continue watching card asks to remove it; in the Live TV list, holding OK on a channel adds or removes the favourite and shows a message. A short press still plays. If holding does nothing on this remote, say which remote it is. |
| Coming back (1.0.38) | After Back from the player or a details page, focus returns to the card or channel you came from, in Home, Movies, Series and Live TV. |
| Zapping (1.0.38) | Up and Down in a live channel show a picture sooner than before. If channels now stutter or stall right after tuning, the smaller start buffer (1 s for live) is too small for the provider; the numbers are in `player/BufferPlan.kt`. |
| Category changes (1.0.38) | Switching category in Movies or Series keeps the old grid dimmed until the new one is ready instead of flashing "Loading…". |
| Posters (1.0.39) | Scrolling a large category stays smooth, and images no longer fade in while scrolling. Colour depth was not reduced, so quality should be unchanged. |
| Jump sizes, Clear all, Sleep timer, Are you still watching? (1.0.41, 1.0.42) | Settings → Playback & subtitles has the new rows; Clear all on Continue watching asks first; the sleep warning appears a minute before the end and any key adds time; the question appears after three episodes in a row. |

Older checks:

| Item | What to look for |
|---|---|
| TV performance after 1.0.22 | Refresh finishes with a rising percentage; Live TV opens and scrolls without freezing. If not, Download logs from the phone companion. |
| Continue watching on the Google TV home screen | Entries appear for a movie or episode watched past a minute; choosing one resumes it. |
| Show each channel once | HD, FHD and backup versions of a channel merge correctly with this provider's names; Versions lists them. |
| Search the whole TV guide | How long the provider's full guide takes to download, and whether On TV results look right. |
| Live TV after 1.0.24 to 1.0.31 | Zapping with Up/Down, number entry, Back flip to the previous channel, HD/FHD/backup fallback when a channel fails, pause and rewind live, the Versions list. |
| Player after 1.0.30 | A movie resumes where it stopped, next episode plays, remembered audio and subtitles per series, kids limit warning and Time's up panel, failure panel Retry and Next channel, reminder banner (OK to watch, Back to dismiss). |
| Movies and Series lists | Opening a category and My list is quick, Home rails don't jump while scrolling, Search feels instant. |
| Screens that changed in 1.0.28 | Text size and icons read well at 4K from the couch, the channel panel buttons, the Retry bar when a list fails to load, the star badge. |
| Remove and Start over (1.0.29) | Long-press or Menu on a Continue watching card removes it and its Google TV home entry; the current programme in the guide grid offers Watch live or Start over. |

## Done

| Release | What |
|---|---|
| **1.0.188 (stable)** | Everything since 1.0.144 goes stable: sidebar and Netflix-style rows, Watch next, kids profiles by year of birth with three age groups, parent approvals and allowed Live TV channels, Media3 1.8 playback, decoder names, Trakt removed. Before release, the last review's fixes (see [PLAN-stable.md](PLAN-stable.md)): Cast row crash, kids set-up synced in its own item so 1.0.144 screens can't wipe it, TMDB matched by title and year, kids Home off the screen thread, Stereo for every channel count, Dolby Vision Profile 5 refused instead of pink, safer saves, and a one-time **Set up kids profiles** prompt for families updating from 1.0.144. Device-check upgrades in place from 1.0.178 and 1.0.144; benchmark in HISTORY §3. |
| 1.0.178 (pre-release) | Kids profiles: films a row offered no longer close the moment they open. Their certificate was only in TMDB's memory cache, which trimmed itself as the child moved across cards; a certificate is now saved with the title the first time it is seen. A refused title says why on screen and in the log. Live TV and **Live TV channels for …** no longer freeze for seconds on a kids profile, and kids Movies and Series rows build faster (each title judged once). |
| 1.0.177 (pre-release) | Kids profiles fail-closed: films and series without a certificate hidden until a parent approves them (whole categories or single titles), Live TV only for channels a parent allowed (known children's channels suggested with an age); TV-PG from 11; kids Movies and Series pages with character icons and rows (Watch again, age groups, Learn & discover, Music). Live TV down to one top row with Filters ▾. Text capped on cards and the hero after a 4 s stall in a TV log. See all opens with focus on the first poster. |
| 1.0.173 (pre-release) | Trakt removed (its sign-in didn't work; each screen deletes what it saved for Trakt once). Movies and Series browse in rows, Netflix-style, with See all and Browse all categories (the chip rows are gone). Channels, Favourite and Play on TV above the player's controls are reachable with the remote. A ☆ on every channel row in Live TV and in the player's channel list. Stream info names the decoders. |
| 1.0.167 (pre-release) | TV navigation fixed: in Movies and Series, Down from the filter chips reaches the posters and Up from the first row returns to the chips (the hero strip's gap made Android's focus search jump into the sidebar; reproduced and checked with a new TV emulator test). Lists no longer write language or certificate data onto titles. Trakt apps without a Client Secret (developer.trakt.tv) work. |
| 1.0.153 (pre-release) | Kids profiles by year of birth (age from 0 to 17, going up every 1 January) applied to every list and every way into playback, with a lock until a year is set; Trakt (one sign-in per profile shared by sync with a single renewing screen, scrobbling, My list mirrored to the watchlist, phone-page set-up); lists from Trakt, MDBList and TMDB in Movies and Series and a Trakt watchlist row on Home; Watch next blending Trakt and MDBList; Media3 1.8 with DASH, hardware decoders first, Dolby Vision as HDR10, stereo mix, night mode, volume boost, tunneling and seamless refresh rate. |
| 1.0.148 (pre-release) | Follow-up fixes on `modern-watch-next`: Back on Home after visiting Guide, player Up next card controls/progress/series recommendations, reactive Live hero EPG, off-main-thread TMDB disk cache, O(N) anchor-word TMDB matching without allocating the Search index, TV sidebar Right focus handoff, non-English TMDB logos, `tmdbId == "0"` guard, ReVanced Music/manager exclusion, and seed/stamp hardening. |
| 1.0.147 (pre-release) | Left sidebar on TVs and a bottom bar on phones; a Modern Home with a hero that follows focus; Up next, Recommended for you, Because you watched and More like this (TMDB with a key, the library's own ranking without); new detail pages with cast and episode cards; a countdown card at the end of episodes; trailers open in SmartTube, Morphe, ReVanced or YouTube, with the QR code when none is installed. |
| 1.0.144 | Merged from `next-release` (pre-release 1.0.143): content-type filter chips in Live TV and genre and language chips in Movies and Series; kids and hidden categories applied across Home, favourites, history, details, reminders and channel versions; sync set-up, joining and background syncs no longer overlap; pairing lock; update downloads only from GitHub and checked for version and signing key; external guides capped at 256 MB; provider messages ignore billing and support links; live channels stop in the background; optional usage stats and diagnostic report upload (needs `RELAY_TELEMETRY_URL` in the build) |
| 1.0.139 | Per-screen **Update channel** (Stable only, or Stable and beta pre-releases) in About & diagnostics; **Run workflow** can publish a pre-release |
| 1.0.135 | Shows the current title on pause, groups Settings by task, preserves concurrent sync edits and deletions, cancels interrupted provider requests, and plays HLS returned by `.ts` addresses. Removed the former household sync file from the app repository after migration. |
| 1.0.126 | Safety release from the Gemini review: a joining screen no longer overwrites the household's shared settings; each phone page serves only what its screen opened it for, and only under the TV's own address; one folder per pause-buffer recording and safer trimming; picture-in-picture kept current on phones; the release workflow split into build, device-check and publish, with the signing key and write access kept apart and every action pinned |
| 1.0.117 | On a TV, **Trailer** and **Find a trailer** show a QR code to watch the trailer on your phone (phones still open YouTube). Long summaries on film and series pages can be reached with the remote and opened in full; leftovers such as "… Read all" from the provider's text are removed |
| 1.0.116 | **Play on TV** also takes catch-up shows and programmes watched with Start over (at the same minute), and series pages get a Play on TV button for the next episode; hold an episode card or a programme in a channel's Catch-up list to send that one |
| 1.0.115 | **Play on TV**: a phone hands what it is playing (a live channel, a film at the same minute, an episode with the next ones queued) to a TV of the same sync household that has Relay open; the TV plays it from its own library under its own profile, and the phone stops. Nothing but the item and position travels, sealed with a key from the household sync key |
| 1.0.114 | Plan 7: Back asks **Close Relay?** before the app closes (Stay is selected; Back again keeps Relay open); the player says in large type that a second Back leaves the player; updates no longer need a token now the repository is public, and new builds carry none; README section on sharing the APK with someone else. |
| 1.0.113 | Three fixes from the 12 Nov review and TV log: a screen that joins sync no longer adds a second profile of the same name (its own "Me" becomes the household's, with its favourites and history); a failed request about one channel or title no longer makes Relay treat the whole server as down for 10 minutes; the provider's guide is downloaded once at start-up, not twice. Profiles already doubled are not merged: delete the spare one in Settings → Profiles & parental controls. |
| 1.0.112 | Plan 6: every one of the provider's servers can be marked for use with or without a VPN (read from a pasted message, set on the phone page, or changed in Settings → Account & sync); Relay tries the servers that suit the connection first and notices a VPN going on or off; a server that fails is tried last for 10 minutes and the next server is tried after 5 seconds instead of 15; marking a server never reloads the library. The benchmark job now runs only when started by hand, to save Actions minutes. |
| 1.0.110 | Plan 5, in part: a device tier so recent phones use shorter waits and wider limits while TVs keep theirs; the player fills the screen on phones, keeps clear of the camera cut-out and pauses when headphones disconnect; touch-size buttons; frame counting that knows the screen's refresh rate; the A to Z strip, Home language rows and learned languages off the screen thread; quicker repeat searches; guide, Search and touch stretches in the benchmark. |
| 1.0.108 | Plan 4: Relay keeps a ready-to-use copy of the prepared library, so a restart or an update shows channels in seconds instead of about a minute (the first start after an update that changed how names are read still takes the long way once); channel text work cleans each name once; refreshes reuse what they already know about unchanged items and wait 20 seconds after start-up; the screen-freeze watcher no longer reports the app being frozen by Android as a stall; the TV log read and the measurements table filled (TODO rows 2 and 3). Summary in [HISTORY.md](HISTORY.md) |
| 1.0.91 | Plan 3: API keys sent from the phone, Trailer and Find a trailer buttons, optional sync between screens (profiles, favourites, history, kids' time, shared settings; encrypted file in your own private GitHub repository; pairing by matching six digits). Summary in [HISTORY.md](HISTORY.md) |
| 1.0.77 | Holding Up through a poster grid back to its old speed (found by the benchmark; see [HISTORY.md](HISTORY.md) rule 4) |
| 1.0.42 | Sleep timer and "Are you still watching?" (settings, tested rules, pause panel) |
| 1.0.41 | Hold OK favourites a channel; Clear all on Continue watching; jump sizes for Left and Right; playlist byte-order mark fix |
| 1.0.39 | Poster grid and images: own image network pool, cards keyed by id, per-title ratings updates |
| 1.0.38 | Hold OK works on a remote; cheaper focus handling; live starts with a 1 s buffer; saves and history writes off the screen thread; list builds that can be cancelled; stale grid kept while a category loads; benchmark job disk fix |
| 1.0.33 | Frame and list timing in the log; benchmark build and scripted emulator run in CI |
| 1.0.31 | Lint list cleared (every kept exception explained next to the code), SearchSettings split into Search and Settings |
| 1.0.30 | Player split, part 1: kids limits, tracks, failure panel, pause bar, reminder banner, number entry, with tests; README note on the update token |
| 1.0.29 | Remove from Continue watching and Recently watched; Start over from the guide grid |
| 1.0.28 | Clearer text and icons, tidier channel panel, Retry bar when a list fails to load |
| 1.0.27 | Channels show before movies and series finish loading; big lists read at once; less memory |
| 1.0.26 | Movies, Series, Home and Search lists built in the background |
| 1.0.25 | Smoother scrolling in Live TV and the guide |
| 1.0.24 | Live TV lists built off the screen thread, play entries built only when needed |
| 1.0.23 | Repo private again; update token replaced with a read-only one limited to this repo |
| 1.0.22 | Faster loading on TVs, refresh percentage, logs that explain problems, Download logs on the phone companion |
| 1.0.20 | Batches 4 to 7 |

## Ideas (parked)

| Idea | Notes |
|---|---|
| Google Cast | Parked on 21 Nov 2026 in favour of **Play on TV** (built in 1.0.115). Cast would hand the stream address, which holds the provider login, to a Chromecast; many provider formats (MPEG-TS live, MKV films, plain `http`) don't play on Google's receiver; and pause & rewind, channel versions, backup servers and kids' limits would not apply there. Worth it only for screens that can't run Relay, starting with HLS channels on a real Chromecast. |
| Stremio add-ons with Real-Debrid and TorBox | Parked by the owner on 12 Nov 2026. Sketch: "More sources" on movie and episode pages from the owner's own add-on URLs (direct links only), then the debrid clouds as a row, then add-on catalogs. Needs IMDb ids (through the TMDB lookup), an audio-codec answer for DTS and TrueHD files, and add-on URLs treated as secrets. |
