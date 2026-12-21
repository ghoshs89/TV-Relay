<p align="center">
  <img src="docs/banner.png" alt="Relay" width="480">
</p>

<p align="center">
  Live TV, catch-up, films, and series on Android TV, Google TV, and Android phones.
</p>

<p align="center">
  <a href="https://github.com/ghoshs89/TV-Relay/releases/latest"><b>Download stable</b></a>
  &nbsp;·&nbsp; <a href="https://github.com/ghoshs89/TV-Relay/releases">All releases</a>
  &nbsp;·&nbsp; <a href="#install">Install</a>
  &nbsp;·&nbsp; <a href="https://github.com/ghoshs89/TV-Relay/wiki">Documentation</a>
</p>

Relay plays the channels and titles your **Xtream Codes provider** supplies. You’ll need an Android 7.0 or newer device and your provider’s server URL, username, and password. After signing in, choose a profile and open Live TV, Movies, or Series.

This guide covers **Relay 2.0.373** (`c933883`). [Release notes](https://github.com/ghoshs89/TV-Relay/releases/tag/v2.0.373) · [Kids profiles guide](https://github.com/ghoshs89/TV-Relay/wiki/Profiles-and-Parental-Controls)

## What's new in 2.0.373

- TV shelves keep the banner tied to the focused poster. Back restores the selected title where possible, and removing a Continue watching card moves focus to a remaining item.
- Save downloads to removable storage or a network folder on TV. During film or episode playback, grown-ups can open **Options → Search external subtitles** without installing an add-on.
- To transfer streaming add-ons and API keys, open **Settings → Library & guide → Set up sources with a phone** on the TV. In this release the row appears only after an MDBList key is set on that screen. Scan the TV's QR code with Relay on the phone, or use the same row there if available. Compare the six digits and approve the changes on the TV. Network folders have a separate setup in Downloads.

## Android TV Home

Home uses a wider backdrop and a slim translucent navigation rail. Press Left to expand the rail and Right to return to the focused card. Continue watching uses landscape cards. Portrait posters keep their language tags. IMDb and Rotten Tomatoes appear in the hero when available, with more ratings in Details.

**Historical preview · 18 December 2026.** These galleries accompany the [2.0.357 TV Home prerelease](https://github.com/ghoshs89/TV-Relay/releases/tag/v2.0.357). The [TV gallery](https://github.com/ghoshs89/TV-Relay/actions/runs/50213331833/artifacts/17189373756) shows Home with the rail collapsed and expanded, plus focus after removing a title. The [phone gallery](https://github.com/ghoshs89/TV-Relay/actions/runs/50213331833/artifacts/17189252997) shows the episode source picker before and after scrolling. GitHub access may be required and artifacts can expire.

## Episode sources

Open a series, choose a season, then hold OK (or press Menu) on the episode you want and choose **Choose source**. The page's own **Sources** button is for the episode you would play next. On a phone each episode also has a **Sources** button. Without a TorBox key or stream add-on on that screen, Sources says so and offers to open Settings → Library & guide, where each TV and phone keeps its own.

During movie or episode playback, open **Options** and choose **Switch source**. Relay keeps the episode queue, playback position and pause state. If the new copy fails before it is ready, Relay tries the previous copy again.

## Navigation and storage

Relay normally opens on Home. You can change the start screen in Settings. A restored tab, a playback shortcut or a link can take you elsewhere.

**Settings → Storage & performance** shows artwork, metadata, IPTV catalogue, external guide, Live TV pause buffer and downloads separately. **Clear artwork cache** clears saved images. **Clear temporary files** is a separate action. Artwork disk limits are 24 MiB for Lightweight, 48 MiB for Balanced and 96 MiB for High quality. Auto chooses Lightweight when RAM or storage is low and Balanced otherwise. Changes to the artwork limit take effect at the next restart.

Relay keeps these files on the device.

- **IPTV catalogue** — The six provider lists use gzip (`get_*.json.gz`). Relay compresses older lists in the background after loading the library.
- **External TV guide** — Relay reads older caches, saves compressed XMLTV and indexes programmes in SQLite.
- **Library copy** — Relay keeps `library.snap` uncompressed for quick startup.
- **Artwork** — TMDB image sizes depend on the source and layout. They include widths of 185, 342, 500 and 780 pixels. Landscape Home backdrops use up to 1280 pixels across.
- **TMDB answers** — Entries expire on read after seven days. Relay trims the cache to its file and byte limits on the first write and every 50 writes thereafter.

On TV, Relay remembers the focused title as posters widen and details load. If the page can no longer take focus, the sidebar can take it instead. Rating updates wait to reorder **Recommended for you** while you browse those rows. Dismissals and Kids restrictions still apply immediately.

## Home

On phones, swipe between featured titles and tap **View details**. On TV, move focus to change the artwork, ratings and summary. Open a title for the full ratings list and select **More** to expand a long synopsis.

**Continue watching** shows the time left on a movie or episode. In the combined view, a finished episode can give way to the next episode once Relay knows which one comes next. Hold **OK**, press **Menu** or tap **•••** for playback options. Removing a card keeps its playback position. Playing it again brings it back.

Under **Settings → Library & guide → Home screen**, choose whether to include next episodes in Continue watching or keep **Up next** separate. Both rows must be enabled for the combined view. Customized layouts keep separate rows until you opt in. Phones also have a **Rotate featured titles** switch.

Ratings depend on available TMDB and MDBList data. TheReviewMonk is pending verification of a supported data source.

## Documentation

- [Getting started](https://github.com/ghoshs89/TV-Relay/wiki/Getting-Started) covers installation, provider sign-in, and navigation.
- [The player](https://github.com/ghoshs89/TV-Relay/wiki/The-Player) covers choosing audio, Stats for nerds and the loading poster.
- [TorBox and add-ons](https://github.com/ghoshs89/TV-Relay/wiki/TorBox-and-Add-ons) covers better copies of your films and series and the mark on each.
- [Architecture and data flow](https://github.com/ghoshs89/TV-Relay/wiki/Architecture-and-Data-Flow) follows the catalog, guide, playback, and viewing state.
- [Authentication and privacy](https://github.com/ghoshs89/TV-Relay/wiki/Authentication-and-Privacy) explains provider credentials, PINs, the phone companion, and optional services.
- [Household sync and Play on TV](https://github.com/ghoshs89/TV-Relay/wiki/Household-Sync-and-Play-on-TV) covers pairing, encrypted sync, and playback handoff.
- [Troubleshooting](https://github.com/ghoshs89/TV-Relay/wiki/Troubleshooting) covers sign-in, missing content, playback, updates, and reporting problems.

## Screenshots

These historical demo images show the gallery as of 13 December 2026, including the phone download chooser and Kids screens below. Labels and layouts may differ in 2.0.373.

<table>
  <tr>
    <td width="50%"><a href="docs/screenshots/home.jpg"><img src="docs/screenshots/home.jpg" alt="Continue watching and recommendations on Home"></a><br><sub><b>Home</b> · continue watching, recommendations and the sidebar</sub></td>
    <td width="50%"><a href="docs/screenshots/live-tv.jpg"><img src="docs/screenshots/live-tv.jpg" alt="Live TV: the top row and the channel list"></a><br><sub><b>Live TV</b> · the top row (Favourites, Recent, All, Categories ▾, Sort &amp; filter ▾, Guide, Find) and the channel list</sub></td>
  </tr>
  <tr>
    <td width="50%"><a href="docs/screenshots/guide.jpg"><img src="docs/screenshots/guide.jpg" alt="Live programme listings on a timeline"></a><br><sub><b>Guide</b> · live programme listings on a timeline</sub></td>
    <td width="50%"><a href="docs/screenshots/settings.jpg"><img src="docs/screenshots/settings.jpg" alt="Eight categories for common and advanced controls"></a><br><sub><b>Settings</b> · eight categories for common and advanced controls</sub></td>
  </tr>
  <tr>
    <td width="50%"><a href="docs/screenshots/movies.jpg"><img src="docs/screenshots/movies.jpg" alt="Movies in rows, with a hero for the focused title"></a><br><sub><b>Movies</b> · rows with See all, Filter ▾, and Categories ▾</sub></td>
    <td width="50%"><a href="docs/screenshots/series.jpg"><img src="docs/screenshots/series.jpg" alt="Series in rows, with a hero for the focused title"></a><br><sub><b>Series</b> · rows with See all, Filter ▾, and Categories ▾</sub></td>
  </tr>
  <tr>
    <td width="50%"><a href="docs/screenshots/movie-detail.jpg"><img src="docs/screenshots/movie-detail.jpg" alt="A film page with the ratings row, the age certificate, and buttons for Play, Sources, Mark watched, Rate and Download"></a><br><sub><b>Film page</b> · the ratings row with each source's logo, the age certificate, Play, <b>Sources</b> when TorBox or an add-on is set, <b>Mark watched</b>, <b>Rate</b> and <b>Download</b></sub></td>
    <td width="50%"><a href="docs/screenshots/sources.jpg"><img src="docs/screenshots/sources.jpg" alt="Choose a source: copies with quality badges and Ready, Download first, Unverified and IPTV marks"></a><br><sub><b>Choose a source</b> · a coloured dot for each copy (green ready, amber download first, grey unverified), the source it comes from, and badges for its resolution, HDR, audio and channels; the chips at the top filter by Ready only or source</sub></td>
  </tr>
  <tr>
    <td width="50%"><a href="docs/screenshots/source-details.jpg"><img src="docs/screenshots/source-details.jpg" alt="One copy's details: release, origin, video, audio, size and bitrate"></a><br><sub><b>i on a copy</b> · release, why it has its mark, video, audio, size, bitrate and whether this TV plays it</sub></td>
    <td width="50%"><a href="docs/screenshots/audio-info.jpg"><img src="docs/screenshots/audio-info.jpg" alt="Options lists each audio track in the stream"></a><br><sub><b>Options</b> · every audio track (here English and Hindi) and <i>Stats for nerds</i></sub></td>
  </tr>
  <tr>
    <td width="50%"><a href="docs/screenshots/stats-for-nerds.jpg"><img src="docs/screenshots/stats-for-nerds.jpg" alt="Stats for nerds over a paused picture"></a><br><sub><b>Stats for nerds</b> · source, video, decoders, audio, bitrate, connection, buffer and dropped frames</sub></td>
    <td width="50%"><a href="docs/screenshots/player-paused.jpg"><img src="docs/screenshots/player-paused.jpg" alt="The title and release year above the video"></a><br><sub><b>Paused on TV</b> · the title and release year above the video</sub></td>
  </tr>
  <tr>
    <td width="50%"><a href="docs/screenshots/thumbs.jpg"><img src="docs/screenshots/thumbs.jpg" alt="Rate: Not for me, I like this, Love this"></a><br><sub><b>Rate</b> · Netflix's three answers; they sync between your screens and can go to MDBList</sub></td>
    <td width="50%"><a href="docs/screenshots/downloads.jpg"><img src="docs/screenshots/downloads.jpg" alt="The Downloads screen with a finished download"></a><br><sub><b>Downloads</b> · saved on the device for watching later, with or without a connection</sub></td>
  </tr>
  <tr>
    <td width="50%"><a href="docs/screenshots/phone-paused.jpg"><img src="docs/screenshots/phone-paused.jpg" alt="The title and touch controls in landscape"></a><br><sub><b>Paused on phone</b> · the title and touch controls in landscape</sub></td>
    <td width="50%"><a href="docs/screenshots/phone-audio-info.jpg"><img src="docs/screenshots/phone-audio-info.jpg" alt="Options on a phone in landscape"></a><br><sub><b>Options on phone</b> · the same panel, scrolling on a short screen</sub></td>
  </tr>
</table>

<sub>Captured on Android TV and Android phone emulators with a demo playlist and a made-up add-on, so no real titles or accounts appear. The scores are made up for the demo films.</sub>

## Features

<table>
  <tr><td><b>Watch</b></td><td>Live TV with pause and rewind (and timeline <b>Guide</b> inside Live TV), catch-up, movies and series with resume, the current title while paused, next episode with a countdown card, and picture-in-picture on phones</td></tr>
  <tr><td><b>Watch next</b></td><td>Up next (the episode after the one you finished), Recommended for you and "Because you watched …" rows built from each profile's own viewing (including similar regional/language films), More like this on every film and series page; with a TMDB key they use TMDB's recommendations, always limited to what your provider has. With an MDBList key, well reviewed titles move up a little. On kids profiles, suggestions and Kids Home rows follow the child's age</td></tr>
  <tr><td><b>Your languages</b></td><td>English, Hindi and Bengali first by default, then South Indian and Bangladesh; Hindi-dubbed Hollywood films classify under English, with a <b>Dubbed</b> filter and a <i>Hindi dubbed</i> label on the title's page; every other language stays accessible lower down</td></tr>
  <tr><td><b>Find</b></td><td>Browse Movies and Series by category, language, recent additions, ratings and pinned lists. Use <b>See all</b> to open a row or <b>Cast</b> to find other titles in your library. Live TV includes favourites, recent channels, categories, sorting, filters and search. On TV, switch between <b>List</b> and <b>Guide</b>.</td></tr>
  <tr><td><b>Family</b></td><td>Kids profiles use the child’s year of birth and title ratings. Parents can approve unrated titles, allow specific Live TV channels, and set daily viewing limits and bedtime. Profiles without a year of birth stay locked until a parent sets one, and kids can play permitted completed downloads. They can't manage downloads, choose external sources, search external subtitles or open trailers</td></tr>
  <tr><td><b>Reliability</b></td><td>Optional channel grouping, fallback to other versions and backup servers, automatic retries, playback diagnostics and a saved library for faster restarts</td></tr>
  <tr><td><b>Picture and sound</b></td><td>Refresh-rate matching, HDR and audio compatibility checks, stereo mix, night mode, volume boost, hardware tunneling, lip-sync and subtitle styling. Decoding depends on the device, format and audio mode. ARM builds include FFmpeg audio and video decoders. Known video sizes above 1920×1088 exceed Relay's software video limit, so 4K and cinema crops favour hardware decoding.</td></tr>
  <tr><td><b>Several screens</b></td><td>Optional sync keeps profiles, favourites, watch history, kids' viewing time and shared settings the same on every TV and phone you own, through a private GitHub repository of your own, encrypted before it leaves the screen. <b>Play on TV</b> hands what the phone is playing (a channel, a film, an episode, catch-up or Start over) to a TV at home</td></tr>
  <tr><td><b>Ratings</b></td><td>Film and series pages show supported scores returned by MDBList, each with its logo (IMDb, TMDB, Trakt, Letterboxd, Rotten Tomatoes critics and audience, Metacritic, and more), and the age certificate in a box. Without an MDBList key the row can show TMDB's score when available</td></tr>
  <tr><td><b>Quality badges</b></td><td>Choose a source rows, a copy's details and Stats for nerds show badges for resolution, HDR, Dolby Vision, Atmos, DTS, channels, Remux and IMAX instead of a line of text</td></tr>
  <tr><td><b>Watched and thumbs</b></td><td><b>Mark watched</b> on a film, a series, a season or one episode, and <b>Rate</b> with Netflix's three answers (Not for me, I like this, Love this). They sync between your screens, nudge Recommended for you, and can be sent to your MDBList account</td></tr>
  <tr><td><b>Downloads</b></td><td>Save movies, episodes or whole seasons. TVs require removable storage or a validated SMB network folder. Phones can also use device storage. Playback from a share requires a LAN connection.</td></tr>
  <tr><td><b>Extras</b></td><td>TMDB artwork and background language/age enrichment, trailers in SmartTube, Morphe, ReVanced or YouTube (a QR code for your phone when none is installed), programme reminders, Continue watching on the Google TV home screen, a phone page for editing your library, backup and restore, in-app updates (stable and beta channels), and diagnostic uploads in builds with a configured endpoint</td></tr>
</table>

## Install

1. Download the APK from the [stable release](https://github.com/ghoshs89/TV-Relay/releases/latest).
2. Open the APK with Android’s package installer. Allow installs from the app opening the APK if Android asks. If Google Play Protect requests a scan, follow the prompts in Android.
3. For future updates, use **Settings → About & diagnostics → Check for app updates**. To receive beta builds, select **Stable and beta pre-releases** under **Update channel** on that device. In-place upgrades require the same package, a compatible signing key and a suitable version code. The release checks cover selected earlier builds.

<details>
<summary><b>On a TV, from a computer (adb)</b></summary>

1. On the TV: Settings → System → About → select **Android TV OS build** seven times to unlock Developer options.
2. Settings → System → Developer options → turn on **USB debugging**.
3. Find the TV's IP address in Settings → Network & Internet.
4. On the computer:
   ```
   adb connect 192.168.x.x:5555
   adb install -r Relay-2.0.N.apk
   adb shell appops set dev.relay.tv REQUEST_INSTALL_PACKAGES allow
   ```
   Accept the prompt on the TV the first time. The last command allows Relay to request installation of updates. Follow Android's prompts to finish installing.

   If `adb connect` is refused on a newer Google TV, turn on **Wireless debugging** instead. Run `adb pair IP:PAIRING_PORT` with the code it shows, then `adb connect IP:PORT`. The two ports are different; use the ones on the TV's screen.

</details>

<details>
<summary><b>On a TV, without a computer</b></summary>

Install *Send Files to TV* on your phone and the TV, send the APK, and open it on the TV with a file manager. Allow installs from that app when asked. The first time Relay updates itself, Android asks you to allow Relay to install apps as well.

</details>

<details>
<summary><b>On a phone</b></summary>

Open the APK from the Releases page and allow your browser to install apps when Android asks.

</details>

## First run

1. Enter a name for the playlist, the server address, any backup servers (comma separated), your username and password. Enter these details in Relay on the device you are setting up.
2. Relay checks the login and downloads your channels, movies, and series. First-load time depends on the provider and the size of the library. Later starts can use the saved catalog.
3. Pick or create a profile.
4. Set up your library (once, skippable): put your languages in order and untick Live TV countries you never watch. Both can be changed later in Settings → Library & guide.

If your provider gives separate addresses for use with and without a VPN, enter all of them on the sign-in screen (pasting the provider's whole message marks which are for a VPN). Relay then tries the servers that suit the device's connection first and keeps the others as a last resort, and it notices when a VPN is turned on or off. Settings → Account & sync lists every server with its mark and state; press one to change its mark.

### Tab navigation and playback shortcuts

Relay keeps the guide, search and browse collections in place when you switch tabs. On phones, the **Profile** menu contains My list, Downloads, Switch profile and Update. Tap the gear at the top for Settings. The Live TV guide shows a channel schedule in portrait, with the timeline on TV and in wider windows.

During playback, **Back** dismisses an open overlay first. With overlays closed, one press returns to where playback started. Open **Channels** in the live player to use **Previous channel** when available. To save a series offline, open **Download…**, then choose **One episode** or **Whole season**.

[Phone download chooser screenshot](docs/screenshots/series-download-phone-preview.jpg) · [UI navigation guide](https://github.com/ghoshs89/TV-Relay/wiki/UI-Modernization-Preview)

## Getting around

**On a TV**, a sidebar on the left holds Search, Home, Live TV, Movies, Series, My list, Downloads, and Settings (the programme guide is **Guide** inside Live TV), with your profile at the top (choose it to switch profile). It shows icons only until you move into it, then widens to show the names. The default Home view starts with the sidebar collapsed. Press **Left** from the first card in a row to reach it and **Right** to go back to where you were. Choosing an item opens it and moves focus into that page, closing the sidebar. When an update is ready, **Update** appears at the bottom.

**On a phone**, you can browse in portrait or landscape (**PlayerActivity** switches to landscape during playback). A bar at the bottom holds Home, Live TV, Movies, Series and Search. The top bar has a **Settings** gear (a dot means an update is ready) and your profile's avatar, which opens a sheet with My list, Downloads (with how many you have), Switch profile and Update. **On a tablet** (840 dp and wider), a navigation rail on the left holds every destination, with your profile at its top.

**Back** closes the open panel first. A detail page, the Live TV list or the guide grid can take extra presses. On TV, return to the Home sidebar and press Back to see **Close Relay?**. At the root of Home on a phone, Android handles Back.

**Home** shows the focused title's artwork and summary, or what's on now and next for a channel. Relay briefly delays detail and rating lookups as you move between cards. Rows include **Continue watching**, **Up next**, **Recommended for you**, up to two **Because you watched …** rows, channels and language picks. Choose the rows and their order in **Settings → Library & guide → Home screen**.

**Movies and Series** open on the focused title large at the top, then rows: My list, Recently added, Top rated, *New in* each Home language, your MDBList and TMDB lists, and pinned categories. **Up** and **Down** move between rows, **Left** and **Right** along one; the last card of a row, **See all ›** (on phones, **See all** beside the row's name), opens the whole list as a grid (**Back** returns to the rows). **Browse all** opens the full grid, and **Filter ▾** / **Categories ▾** let you narrow by language, genre, dubbed status, sort order, or category.

**Live TV** has **Favourites**, **Recent**, **All**, **Categories ▾** (topics and country folders), **Sort & filter ▾** and **Find**. On TV, choose **List** or **Guide**. Press **Right** on a channel to reach its ☆ and OK to toggle it, or hold OK on the channel. With the player controls open, press **Up** for **Favourite**, **Channels** and, on phones, **Play on TV**.

**My list** collects the films and series you added with **My list** on their page and your favourite channels, with chips to show one kind. Hold OK on an item to remove it.

## Remote controls

**Live TV**

| Button | Action |
|---|---|
| Up / Channel + | Next channel in the list you opened |
| Down / Channel − | Previous channel |
| OK | Pause or resume (Relay keeps recording behind the scenes) and show the controls; where the channel can't be paused, just the controls |
| Left | Channel list over the video |
| Right | Player controls, with **Options** (audio and subtitle tracks) above them |
| Menu | Open **Options** for audio, subtitles and **Stats for nerds** |
| Info | Stats for nerds on or off |
| 0 to 9 | Go to a channel number |
| Play/Pause | Pause or resume live TV; Relay keeps recording behind the scenes (OK also resumes when paused) |
| Left / Right while paused or behind live, Rewind / Fast-Forward | Back / forward by your jump intervals (10 s and 30 s to begin with); going forward past the end returns to live |
| Back | Close the overlay or leave the player. Use **Channels → Previous channel** to switch back. |
| Hold OK (in the channel list) | Add or remove the channel from favourites |

**Movies and episodes**

| Button | Action |
|---|---|
| Play/Pause | Pause or resume playback |
| Left / Right, Rewind / Fast-Forward | Back / forward by the sizes set in Settings → Playback & subtitles (10 s and 30 s to begin with). Presses add up: a bar at the bottom shows the total ("+1 min 30 s") and where it lands, without opening the controls |
| OK | Pause or resume, with a short "Paused" / "Playing" bar |
| Down | Show the player controls on Play/Pause. With the controls up, Up and Down move between them and the buttons above (Options, Play on TV) |
| Up or Menu (controls hidden) | Open **Options** for audio tracks, subtitles, **Playback speed** (0.75× to 2×) and **Stats for nerds**. Grown-ups can also choose **Switch source** and **Search external subtitles**. |
| Info | Stats for nerds on or off: resolution and frame rate, codecs, HDR, decoders (hardware or software), audio format and language, bitrate, connection speed, seconds buffered, dropped frames, and where it plays from (host only). It stays on for the rest of the session |
| Back | Dismiss the overlay or, if none is open, save your position and leave the player |
| While loading | The film's poster (or the episode's picture) fills the screen with the title until the picture starts, also when switching episodes or falling back to another copy |
| OK on the Up next card | Start the suggested title. In the final 30 seconds of a film or episode at least five minutes long, Relay can suggest a film or count down to the next episode when **Play next episode** is on. Back hides the card. |

Pause a video to see its title above the picture. Movies also show the year, episodes show the series and episode details, and catch-up shows the programme and channel. Live TV uses the programme at the paused position when guide data is available and shows the channel name otherwise. The title stays visible after the controls fade and clears when playback resumes.

When you put Relay in the background, a movie or episode you paused stays paused when you return, and playback resumes if the video was playing. A live channel stops its stream in the background so your connection is freed, and tunes in again when you return (on phones, picture-in-picture keeps playing while the screen stays on).

**On a movie or series page:**

- **Mark watched** / **Mark unwatched** and **Rate** are in the second row of buttons. **Rate** offers **Not for me**, **I like this** and **Love this** (and takes your answer back). On a series page the watched button covers the whole series, with another for the open season; hold OK on an episode for **Mark watched**, **Rate**, **Download** and **Play on TV**. Marking something watched finishes it in Continue watching and Up next.
- On a series, choose **Download…**, then **One episode** or **Whole season**. **Change season** switches seasons inside the chooser. Confirm the new episode count before starting a season. Episodes already in Downloads keep their current status. Open an episode there to play, resume or retry it. The episode menu also has a direct download shortcut. Films retain their own **Download** button. Kids profiles don't get these buttons.
- **Trailer** appears when your provider or TMDB knows a trailer (a TMDB key finds more, including trailers in the film's own language, for example Hindi or Bengali). When none is known, **Find a trailer** looks for one on YouTube instead.
- Both open the trailer in the first of these that is installed: **SmartTube**, **Morphe**, **ReVanced** (or RVX), then **YouTube**. Back returns to the same page. Browsers are never used. With none of them installed, a **QR code** appears instead: scan it with your phone and the trailer plays there. Relay never plays YouTube itself.
- Neither button appears on kids profiles, because YouTube is outside Relay's kids limits and parent PIN.
- **More like this** at the bottom of the page lists similar titles your provider has (TMDB's recommendations with a key, otherwise the library's own look-alikes). Hold OK on one to mark it **Not interested**.
- **The summary** shows a few lines. When there is more, press **Down** from the buttons to reach it (it says **More**) and **OK** to read all of it; Up and Down scroll a long one. Leftovers that some providers copy from other sites, such as "… Read all" or "See full summary »", are removed: they were never links.

**Closing Relay** — At the TV close prompt, **Stay in Relay** is selected. Choose **Close Relay** to exit. Back on a film or series page returns to the list. Back inside a Settings category returns to the category menu.

**On Home:** hold OK on a Continue watching card or a Recently watched channel to remove it (Menu works too). On an Up next card it removes the series until you play it again; on a recommendation it offers **Not interested**, which hides that title (every copy of it) from this profile's recommendations. The **Clear all** button at the end of the Continue watching row empties it after a confirmation.

**In the guide grid:** the time window advances every half hour while your selected programme stays in view for as long as it remains in the window. OK on a past show plays it from catch-up, on a current show tunes in, and on a future show sets a reminder. In the Live TV list, **Right** from a channel reaches its ☆ (favourite); the panel beside the list offers Favourite, Guide or Catch-up, Start over, Versions and Options (rename, groups).

## Settings worth knowing

Open **Settings** and choose a category. Back closes the open dialog or returns to the category menu. On TV, press OK to reopen the focused category.

| Category | What you can change |
|---|---|
| **Playback & subtitles** | Audio and subtitle languages, subtitle size and colour, **OpenSubtitles v3**, autoplay, skip intervals, sleep timer, pause and rewind for live TV, and **Start on last channel**. **Advanced playback** contains stream format, user agent, **Match TV refresh rate to video** (off, seamless, or switch the TV's mode), **Audio output** (automatic, FFmpeg, or stereo), **Night mode**, **Volume boost**, **Dolby Vision** (HDR10 fallback for compatible profiles only), **Hardware tunneling**, stream information, and lip-sync. |
| **Library & guide** | Preferred languages, Home rows, pinned and hidden categories, channel groups, guide source and offset, programme reminders, optional artwork and ratings keys, **Sources & add-ons** (TorBox plus sectioned Stream, Catalog & recommendation, and Subtitle add-ons with direct AIOStreams, Duck-Tools, Recommendr, AIOMetadata, and Stremio/Nuvio import), and **Set up sources with a phone**. |
| **Storage & downloads** | Space used by each cache and your downloads, cache profile, pause buffer limit, cleanup actions, download location (USB or SMB network folder on TV, local or SAF folder on phone), Wi-Fi-only and auto-delete download rules, and **Open downloads**. |
| **Profiles & parental controls** | Switch or manage profiles, set PINs, a kids profile's **year of birth**, hide adult categories, and set viewing limits and bedtime. An active kids profile reopens when Relay restarts. Use **Switch profile** and enter the parent PIN to leave it. |
| **Account & sync** | Provider status, servers, refresh the playlist, sign-in, and household sync and screen management. |
| **Appearance** | Theme, keyboard, and which screen opens at startup. |
| **Backup & phone** | Phone companion and local file backup or restore. Relay asks for confirmation before a restore when sync is on. |
| **About & diagnostics** | Version, **Check for app updates**, **Update channel** (stable only or include beta pre-releases), **Privacy & usage** and diagnostic uploads where configured, activity logs, and the library and language report. |

The [library browsing study](docs/BROWSING.md) compares two possible ways to group large Live TV, Movies and Series libraries.

<details>
<summary><b>How languages work</b></summary>

Relay sorts everything into five groups: **English**, **Hindi**, **Bengali** (Indian Bengali only), **South Indian** (Tamil, Telugu, Malayalam and Kannada, including Hindi-dubbed South films) and **Bangladesh**. Everything else is *Other*, and titles Relay can't place are *Unclassified*.

- It reads title tags (`HI - `, `SO-IN - `), category names (`HINDI MOVIES`, `BANGLADESH`), well-known channel names (Star Jalsha, Channel i, Sun TV) and country tags. With a TMDB key, a title's original language is learned the first time you open it.
- Your order decides what comes first in lists, search and the guide. Nothing is filtered out; other languages sit lower down.
- Languages marked **Home row** get a *New in …* row on Home. Live TV's **Categories ▾** has a **By language** section, with Bangladesh directly under Bengali.
- In Live TV, **Sort & filter ▾ → Channel type** narrows the list to **Sports**, **News**, **Movies**, **Kids**, **Documentary**, **Music** or **Entertainment**. Movies and Series have a row per genre and a *New in …* row for each Home language. **Browse all categories** lists everything else.
- Each profile can have its own order (Settings → Library & guide → My languages); profiles without one use the household order chosen during setup.
- If a lot lands in Unclassified, the Library and language report lists the tags and categories it didn't recognise.

</details>

<details>
<summary><b>Kids profiles and ages</b></summary>

Set a child's **year of birth** when creating a kids profile or change it under **Settings → Profiles & parental controls** with the parent PIN. Each screen uses its local calendar year minus the year of birth, capped at 17. Without a birth year the profile stays locked. Choose **Set year of birth** or **Switch profile**.

The same check decides everywhere: Home, Movies, Series, Live TV, Search, My list, detail and cast pages, playback (including channel versions, number keys, reminders, Continue watching and **Play on TV** from a phone).

- **Films and series** use the stricter known age from TMDB and MDBList. Examples include G/U/TV-Y at 0, TV-Y7 at 7, PG at 9, TV-PG at 11, 12/12A at 12, PG-13 at 13 and TV-14 at 14. Ages 9–12 can rise to 13 depending on category and genre. Missing genre names can qualify at the original age. R, TV-MA and 18 are blocked.
- **After updating from 1.0.144**, a grown-up's Home shows **Set up kids profiles** once: the year of birth and Live TV channels for each child, behind the parent PIN (or **Later**). Until a year of birth is set, a kids profile shows a lock.
- Relay saves learned certificates with each title. When it learns a stricter certificate, the stricter age applies. If a title is refused anyway, a message says why (for example *no age rating, and not approved by a parent*) and the reason is in the log.
- **Unrated titles** stay hidden until a parent approves them under **Settings → Profiles & parental controls → Approve titles for …**. Approve a children's category or use **Find a title** for individual approval. An unfamiliar certificate requires individual approval.
- A blocked word or genre can rule out a title even in an approved category. Individual approval can override this for missing or unrecognised ratings. Adult categories and known age limits still apply.
- **Live TV shows only the channels a parent allowed** (fail-closed): Settings → Profiles & parental controls → **Live TV channels for …**. Relay recognises well-known children's channels by name (Baby TV, Nick Jr, Disney Junior, CBeebies for little ones; Cartoon Network, Nickelodeon, Disney Channel, PBS Kids, Pogo for kids; Nicktoons, Disney XD for tweens) and **Allow suggested up to age N** adds them at once; **Find a channel** adds any other. A programme's rating changes by the hour and providers rarely send one, so no channel is let through by its name or category.
- Movies and Series show only children's categories under 13, and any category without a blocked word from 13 (each title is still checked).
- Home, Movies and Series use **For kids (0–9)**, **For pre-teens (10–12)** and **For teens (13–17)**. The child's own group appears first, followed by younger groups with eligible titles. A four-year-old and a nine-year-old share the same row label. A title rated for age nine appears only for the nine-year-old.
- **Movies and Series on a kids profile** show round character icons (what the child watches) above rows: **Watch again**, the applicable age groups, **Learn & discover**, **Music**, Recently added and your lists. The layout follows a kids-player plan worked out with Gemini: the same sections for every child, the age filtering behind the scenes.

<table>
  <tr>
    <td width="33%"><a href="docs/screenshots/kids-kids.jpg"><img src="docs/screenshots/kids-kids.jpg" alt="For kids, ages 0 to 9, in the Movies tab"></a><br><sub>For kids (0–9)</sub></td>
    <td width="33%"><a href="docs/screenshots/kids-preteens.jpg"><img src="docs/screenshots/kids-preteens.jpg" alt="For pre-teens, ages 10 to 12, in the Movies tab"></a><br><sub>For pre-teens (10–12)</sub></td>
    <td width="33%"><a href="docs/screenshots/kids-teens.jpg"><img src="docs/screenshots/kids-teens.jpg" alt="For teens, ages 13 to 17, in the Movies tab"></a><br><sub>For teens (13–17)</sub></td>
  </tr>
</table>

<sub>Captured with a teen demo profile and synthetic titles on the Android TV emulator.</sub>

Screens still on 1.0.144 don't know the year of birth and keep their old kids rules. Since 1.0.188 the year of birth, approved titles and allowed channels sync as their own item, which 1.0.144 screens keep untouched, so editing the profile there no longer erases the set-up. On the first start after updating from 1.0.144, a grown-up's Home shows **Set up kids profiles** once (year of birth and Live TV channels for each child, behind the parent PIN, or **Later**).

</details>

<details>
<summary><b>How Relay stays up when your provider doesn't</b></summary>

- **Backup servers** are tried automatically. Relay favours servers matching your VPN status and moves recently failed servers back within each group. Earlier provider API attempts use a shorter connection timeout.
- **Several versions of a channel** (HD, FHD, HEVC, backup) can share one entry when channel grouping is enabled. Your chosen version plays first, otherwise the best quality. If it fails to start, or keeps stalling, Relay switches to the next version on its own. **Versions** in the channel panel lists them all and lets you pick the main one.
- **Stalled streams** trigger automatic retries. Live TV uses separate limits for initial buffering, later stalls and a frozen picture. Movies and episodes have a 30-second buffering limit and can resume at the saved position.
- **When something fails**, Relay checks your account when possible. Likely causes include login rejected, subscription expired, all your connections in use, the server refusing the stream, or a format the TV can't decode.
- **Pause & rewind** records MPEG-TS channels only; HLS channels play directly, and a `.ts` address that returns an HLS playlist is played as HLS automatically. If a channel doesn't work with the buffer, Relay plays it directly instead.
- **Library refresh** happens once your lists are six hours old, including while Relay stays open. A refresh is checked before it replaces anything: an error page, a cut-off list, or a sudden empty list is rejected and your saved library is kept.

</details>

<details>
<summary><b>Backups and the phone companion</b></summary>

A backup includes profiles, favourites, history, watched marks, dismissals, channel groups and renames, sort choices, per-series track choices, reminders and settings. Standard exports, including those downloaded by phone, omit API keys, add-on links, the external guide URL and SMB connections. Both formats exclude the IPTV login, PINs, household token and sync key.

On Android 8 or later, choose **Include credentials in a password-protected backup** and select the keys, links or guide address to transfer. **SMB folders and sign-in details** are a separate choice in `RELAY-BACKUP-3` and include their passwords. Check for unreadable connections before exporting. Relay skips connections it can't decrypt.

Back up the receiving screen first. Relay checks the backup format and data before replacing them. It keeps existing local PINs and lists profiles that need one set again. Older backups can restore without their PINs.

When unlocking a protected backup, choose which credentials to restore. Relay saves selected SMB connections under new local IDs with the receiving device's Keystore. Test each restored folder and save it on the TV before use. If the rest of the restore fails, check for imported connections before retrying.

**Restoring while sync is on** — Relay asks first. Shared changes can reach the other screens. For strictly local changes, stop syncing and stay disconnected. Joining again can merge the restored data. Relay tries to save a safety copy at first sync and before eligible incoming changes about six hours apart. It keeps the newest three.

Treat backups as personal. Even a standard backup contains viewing history.

Open **Settings → Backup & phone → Phone companion** on the TV. Scan the QR code on a trusted home network to edit the library, remove add-ons, download logs or transfer a backup in a browser. For a protected export, choose **Prepare encrypted backup** on the TV first. Confirm restores and enter the password on the TV. The page uses plain HTTP and closes with the dialog.

Enter provider sign-in details and household sync credentials in Relay. Phone-to-TV setup for sources and SMB uses separate, sealed app-to-app messages. Compare the codes on both screens before sending. The sealed message limit is 16 KiB.

The companion handles up to eight requests at once. Headers have a three-second deadline and the body has its own timeout. The companion and Play on TV check the destination address and port and reject mismatched browser origins on POST. Clients can still connect and send requests without an Origin header.

</details>

<details>
<summary><b>Guide search, start over and the home screen</b></summary>

- **Search** shows an *On TV* row: programmes on now (OK to watch) and later (OK sets a reminder). By default it covers channels whose guide Relay has already loaded. **Search the whole TV guide** downloads your provider's full guide for your languages and favourite channels (up to 1,500) every 12 hours. An external XMLTV guide, if set, is searched instead.
- **Start over** in the channel panel plays the current programme from its beginning on channels with catch-up.
- **Recommendations** draw on films watched at least 60%, series with a finished episode and My list. Up to five recent picks help match titles in your library by genre, language, category and year. With a key, Relay can also ask TMDB for recommendations. Your thumbs and saved MDBList scores influence **Recommended for you**. Profile restrictions and dismissals apply. Household sync includes **Not interested** and Up next choices. Rating lookups and household sync are separate requests.
- **Continue watching on the TV home screen** can show movies and episodes from 60 seconds in until just before 95% complete. Kids profiles and restricted titles are excluded. Relay ignores a link for a different profile.

</details>

## Sync between screens

Sync is optional. Each screen keeps a local copy of profiles, favourites, Continue watching, kids' viewing time and shared settings. After the screens exchange changes, you can resume a film on another one. Offline screens catch up later.

Each screen encrypts the household file with AES-256-GCM before writing it to **a private GitHub repository of your own**. The household key stays on your screens. Limit the token to that repository when you create it. Relay checks the repository and available permission information, but only you can control the token's full scope.

<details>
<summary><b>What you need to make once (about five minutes, on a computer or a phone)</b></summary>

1. On GitHub, make a **private** repository, for example `relay-sync`. Tick **Add a README file** so it isn't empty. **Do not use this app's own repository:** every screen keeps the sync token, and a token that can write here could change the app that all your screens install.
2. GitHub → your avatar → **Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token**.
3. Name it `Relay sync`, pick the longest expiry offered, and under Repository access choose **Only select repositories** and pick the sync repository.
4. Repository permissions → **Contents: Read and write**. Nothing else. Relay's own updates need no token.
5. Copy the token (it starts with `github_pat_`). GitHub shows it once.

</details>

<details>
<summary><b>Move sync to a separate private repository</b></summary>

If Relay shows **Sync paused** because it was set up with the app repository, your saved profiles, favourites and history are still on this screen. Use these steps if you recover an older backup or still have a screen pointing at the app repository.

1. Export a backup from the screen with the latest viewing history and favourites.
2. On GitHub, delete the old sync token straight away (the one that can write to the app repository). Screens stop syncing; nothing on them is lost.
3. On each screen, go to **Settings → Account & sync → Stop syncing on this screen**, and update Relay.
4. Create a separate private sync repository and a fresh token scoped only to that repository. Turn sync on using the backed-up screen as the first screen.
5. Join the other screens. Check that a favourite and a movie resume position reach a second screen.

</details>

**Turn it on (first screen):** Settings → Account & sync → **Turn on sync** (parent PIN if you have one). Enter the repository as `your-name/relay-sync` and the token in the Relay dialog, then choose **Save**. Relay checks the repository, makes the household key and runs the first sync. The window closes when it is on, and Settings shows the status and the list of screens.

**Add another screen:**

1. On the new screen open Settings → Account & sync → **Join sync from another screen**. On a fresh install the sign-in page has **I already use Relay on another screen** instead; a screen that joins signs in by itself.
2. On a screen that already syncs open Settings → Account & sync → **Add a screen** and choose the waiting screen from the list.
3. Both screens now show the same six digits. If they match, press **Yes, they match** on the first screen, then **Join** on the new one. If they differ, press **No** and stop: someone else on your network is getting in the way. The details sent between the screens are sealed with a key worked out from the two screens' own keys, so nothing useful travels in the clear.

The joining screen tries to save a safety copy before merging local favourites and history with the household.

If the screens cannot discover each other, copy the pairing link on the screen that already syncs. If you can get the link into the receiving device's clipboard, choose **Paste pairing link on this device** there, then confirm **Join**. Keep the link private because it grants access to your household sync.

<details>
<summary><b>What is shared and what stays on each screen</b></summary>

| Shared | Combined how |
|---|---|
| Watch history and positions, per profile | The later playback session takes priority, then its latest updates. Relay keeps up to 400 entries per profile. |
| Favourites, per profile | Each add or remove counts separately; the later one wins |
| Watched marks and thumbs, per profile | One item per title or episode; the later change wins |
| Name, colour, kids flag, limits, languages, Home rows and profile PINs | The later change wins per profile. The parent PIN and profile order are separate records. |
| A kids profile's year of birth, approved titles and allowed Live TV channels | Kept as one item per profile (since 1.0.188); the later change wins, and a screen still on 1.0.144 can't erase it |
| Kids' viewing time today and **Allow 30 more minutes** | Today's use adds up across devices. Each profile has one shared expiry for extra time. |
| Your provider login | The later change wins. Changing servers on one screen reloads the library on the others |
| Language choices and order, Home languages, categories, channel versions, XMLTV URL and offset, guide search, poster scores, adult filter, TV home screen, autoplay, jump sizes, still-watching prompt, setup status, MDBList sharing profile and source play policy | The later change wins per setting. The guide address can contain credentials. |
| Channel edits, ordering, sorting, reminders and series track choices | Channel groups and renames travel together. Pinned categories and favourite order each travel as a list. Sorts, reminders and series choices have separate records. |

| Stays on each screen | Why |
|---|---|
| Lip-sync, refresh-rate matching, audio output, night mode, volume boost, Dolby Vision, hardware tunneling, stream info, subtitle size, colour and background, theme, keyboard, pause buffer, start screen, start on last channel, sleep timer, live stream format, user agent, update channel, usage preference, detailed logs | They depend on the TV and the screen |
| TMDB, MDBList and TorBox keys, add-on links and disabled add-ons | Set up each screen or transfer selected credentials through phone pairing or a protected backup. |
| OpenSubtitles v3 switch, source quality and format preferences, cache profile and featured rotation | Tune these for each device. |
| The playlist itself, images, logs, last channel, scroll positions | Each screen downloads and keeps its own |
| Downloads, queue, destination, download rules and SMB validation | Each screen manages its own records, even when two devices use the same share. |

**Check the provider before joining.** Relay compares trimmed, lowercased usernames. A fresh screen can join without a login. The same username on different providers can pass the check and mix unrelated viewing history. Pair only screens in your own household.

</details>

<details>
<summary><b>How and when it runs</b></summary>

- While open, Relay checks about once a minute and briefly groups nearby changes. **Sync now** is in Settings → Account & sync. A busy screen, library refresh or network outage can delay the exchange.
- Relay writes only when something changed, and an idle screen touches the file about once every six hours to show it is still there.
- Separate records can merge independently. Edits to the same record normally use the later change, subject to the history rule above. Removal markers expire after 180 days, so a screen offline longer than that can bring an old item back.
- Films and episodes save progress periodically and on pause or exit. A later sync can share those positions.
- Offline screens keep their own data. Relay retries after 1, 5 and then 15 minutes.
- Network work runs in the background. Relay can defer sync during library loading. It reads and applies local state on the main thread.
- One write can include several changes in a single GitHub commit. Relay checks the file revision before writing so it can retry a concurrent edit.

</details>

<details>
<summary><b>Removing a screen, a lost screen, a new token, stopping</b></summary>

- **Remove a screen** (Settings → Account & sync) only takes it off the list. A screen that still has the key puts itself back the next time it syncs.
- **A lost or sold screen:** on a screen you still have, choose **New household key**. The file is sealed again, and a screen with the old key can no longer open it. Because the old token can still change the file even though it can't read it, also make a new GitHub token (as above) and delete the old one in GitHub. Paste the new token on this screen: Settings → Account & sync → **Replace GitHub token**. Then, on each of your other screens, choose **Join again from another screen** (it appears once the status says the key or token no longer works) and add it from this one; the new token travels with the pairing.
- **The token expired or was removed:** the status says *The sync token was refused*. Make a new token as above and enter it in Settings → Account & sync → **Replace GitHub token**. The token is kept on each screen, not in the shared file, so every screen needs it; the quick way is **Join again from another screen** on the others.
- **Stop syncing on this screen** keeps local viewing data and clears the repository, token and key. Relay also tries to remove the screen from the shared list. Other screens keep syncing. Signing out stops sync on that screen too.
- Relay stores the token and key privately and masks known secrets in logs. Review logs before sharing them.

</details>

## Play on TV

On a phone, **Play on TV** hands a live channel, movie, episode, catch-up programme or **Start over** session to a TV at home. The phone stops after the TV acknowledges the request. The streams can briefly overlap. If the reply is lost, check the phone before starting another stream.

- **Where:** the **Play on TV** button at the top of the player (tap the video to show it), on a film's page, on a series page (it sends the episode in the Continue button), and in a Live TV channel's panel. **Hold** an episode card on a series page, or a programme in a channel's Catch-up list, to send that one instead.
- **What it needs:** the phone and the TV both use sync (they're in the same household), they're on the same Wi-Fi, and **Relay is open on the TV**, on any screen. Relay can't start itself on a TV that is off or showing another app.
- **What travels:** only which channel, film, episode or recorded programme to play and where to start, sealed with a key worked out from your household's sync key. No stream address, login or password leaves the phone. The TV plays the item from its own library with its own player, so pause and rewind, backup servers and channel versions all work as usual.
- **Profiles:** the TV plays on the profile open on the TV. A kids profile on the TV refuses anything it couldn't open itself, and so does a profile that has reached its viewing time or bedtime. If the TV is on the profile picker, pick a profile there first.
- **Other households:** a TV only accepts requests sealed with its own household's key, so a friend's phone, or anything else on your Wi-Fi, can't start things on your TVs.

## Sharing Relay with someone else

Share the [official release link](https://github.com/ghoshs89/TV-Relay/releases/latest). The published 2.0.373 APK contains no personal account details or embedded update token. A custom build can include a token.

- **Their own provider account.** Each household should sign in with its own server, username and password.
- **Their own sync, if they want it.** Follow [Sync between screens](#sync-between-screens) with a separate private repository, token and household key.
- **Never join their screens to yours.** Adding a screen from one of your screens (matching six digits, or a pairing link) gives it your repository, token and key, and it then reads and writes your history. Pair only your own screens.
- **Updates.** Relay checks this repository's Releases and prompts for installation through Android.
- **Provider usernames.** Matching usernames can pass the sync check even on different providers. Keep separate households in separate sync repositories.

## Optional extras

<details>
<summary><b>Lists in Movies and Series</b></summary>

Movies and Series show these as rows, and under **Browse all categories**, when Relay could fill them from what your provider has:

| From | Lists | Needs |
|---|---|---|
| MDBList | Up to five of your own or imported lists | An MDBList key. Request counts and service limits can vary. |
| TMDB | Trending this week, Top rated, Kids and family | A TMDB key |

Each title is matched to your library by its TMDB number, or by title and year, and the copy in your first language is shown. A list keeps its own order and follows the profile's rules: kids ages, hidden categories and adult categories. Lists with nothing your provider has are left out. Answers are kept for 12 hours.

</details>

<details>
<summary><b>TorBox and add-ons: better copies of your films and series</b></summary>

With a [TorBox](https://torbox.app) account, films and series that are **already in your IPTV library** can also play from better copies: 4K, HDR or Dolby Vision, better sound. Without one, nothing changes: Relay plays your IPTV copies as always.

- In **Settings → Library & guide → TorBox and add-ons (optional)**, choose **Sign in to TorBox** and approve the code on your phone. Configure TorBox separately on each device. Household sync excludes the key.
- **Adding add-ons:** **Add add-on** in Relay accepts typing or pasting from the device clipboard. Each add-on has its own **Remove** action. Pasting an add-on's setup page instead of its install link, or a metadata-only add-on, is refused with a note on what to copy instead.
- **AIOStreams and Duck-Tools:** the Relay dialog has buttons that open their setup pages. Set one up with your TorBox key there, then paste its **Install / Manifest** link (ending in `manifest.json`). These are third-party services, not part of Relay or TorBox.
- **Copy TorBox key** appears when a key is configured. Treat the clipboard as private. Other apps may be able to read it before it clears.
- **Import from Stremio** can bring in stream and subtitle add-ons. Sign in inside Relay or paste an authKey. Relay tries to sign out of the session it creates. A pasted authKey belongs to an existing session. The browser companion has no Stremio sign-in form.
- **Import from Nuvio** copies your enabled stream and subtitle add-ons from an official Nuvio account (`api.nuvio.tv`). If your account has multiple unlocked profiles with different add-ons, Relay lets you choose which profile to import (PIN-locked profiles are skipped), attempts to sign out only its temporary session (`scope=local`, leaving your Nuvio TV and phone apps signed in), and never saves your Nuvio email, password, or token.
- **Where copies come from:**
  - **Your own TorBox downloads** (torrents, Usenet and web downloads), matched to the library title by its words in order and the year. A library name in another language (Bengali, Hindi, a dubbed title) is also tried with TMDB's English and original titles.
  - **Stream add-ons you install.** Relay bundles no stream add-ons. A TorBox key alone searches your account. To find other copies, install a compatible stream add-on. The built-in OpenSubtitles v3 service searches only for subtitles.
  - Results appear as each add-on answers. Relay can retry an unavailable add-on on a later search. An uncached copy can require confirmation before TorBox downloads it.
  - Add-on links can contain your key. They stay out of sync and standard backups. You can transfer them through sealed phone setup or a password-protected backup.
- **IMDb numbers** identify the title for add-ons. Relay can use an ID it already knows, look one up through TMDB or search Cinemeta, Stremio's public catalogue. It can try alternate title spellings after removing provider tags. Cinemeta matching checks the normalised title and available year. Without a year, a unique title match can qualify.
- **Test sources** in the TorBox dialog checks your TorBox key and plan, that your TorBox downloads can be searched, and each add-on, with the time each took. Each add-on is also asked for one well-known test title (a film, or a series' first episode) and the line says how many copies came back, ready and uncached. Nothing is added to TorBox.
- **What was searched:** under the legend, the list says what Relay looked in ("your IPTV and your TorBox downloads"), or which place didn't answer. With detailed logging on, the log has one line per title: how many copies came from each place, TorBox's cache answer and any TorBox error code.
- **Play** can start your IPTV copy or open **Choose a source**, depending on your settings and the available copies. Ranking considers readiness, compatibility, quality and your preferences. Rows show the source, badges, size, an **i** button and a status.
  - **Ready** (green): plays at once. TorBox confirmed it is cached, it is already in your TorBox, the add-on marked it cached (`[TB+]`, `⚡`, "Instant"), or it is your own IPTV copy.
  - **Download first** (amber): the service has to download it first. TorBox said it doesn't have it, or the add-on marked it so (`[TB download]`, `⏳`, "Uncached").
  - **Unverified** (grey): the add-on didn't say (a bare `[TB]` says nothing either), or TorBox couldn't be asked just then. It plays directly and may take a moment; if it fails, the next copy, then IPTV.
  - **The legends at the top are filters.** One row for the colours and one for the sources, each with a count. Press one to see only those copies, press it again to see all; a colour and a source can be combined. The list resets when it opens again.
  - **TorBox only judges TorBox copies.** When a link names its torrent (Torrentio and MediaFusion links do) and it is a TorBox link, Relay asks TorBox itself and TorBox's answer wins over the add-on's mark. A Real-Debrid, AllDebrid, Premiumize or Debrid-Link copy keeps its add-on's own mark, because TorBox's cache says nothing about those services. The service is shown in the copy's details.
  - **i** at the end of each row opens that copy's details (Stats for nerds before playing): the release name, where it comes from and why it has its mark, video (resolution, HDR or Dolby Vision profile, codec, remux), audio (format, channels, Atmos), languages, size and average bitrate, whether it fits your measured connection, and whether this TV can play it (and why not). Never the link itself.
  - Relay flags copies the device may struggle to play, such as Dolby Vision profile 5 without Dolby Vision support. Open **Sources** to compare copies yourself.
- **Download first** torrents use your TorBox account and its limits. Confirm before adding one.
- When a copy can't be fetched, Relay can try other eligible ready or unverified copies within the quality limit, up to three attempts in all, then IPTV.
- During playback Relay can try backup links. When they run out, the failure panel can offer **Play IPTV copy** or another source. History and Continue watching stay with the library title.
- Kids profiles cannot choose external sources or search for external subtitles. Their usual restrictions apply to playback, including completed downloads.
- Links from TorBox are fetched just before playing and kept in memory only. Relay never uses TorBox's permanent links (they contain your key), and never adds anything to your TorBox account until you choose a copy.
- **In a season pack** Relay picks the episode by file name, then by the exact file size the add-on gives, then by SxxEyy; it never trusts the add-on's file number, because TorBox lists files alphabetically. When none of these finds the episode, it says so instead of playing the wrong one.
- Each copy shows its audio languages when the release name gives them (ENG, HIN, BEN, TAM, MULTI…).
- For the next episode, Relay can look ahead for a matching release and use IPTV as a fallback.

</details>

<details>
<summary><b>External subtitles for films and episodes</b></summary>

On a grown-up profile, open **Options → Search external subtitles** during a movie or episode, including direct IPTV and add-on playback. **Settings → Playback & subtitles → OpenSubtitles v3** is on by default on each screen. No personal key or add-on installation is needed.

Only an explicit search queries the built-in [OpenSubtitles v3](https://opensubtitles-v3.strem.io) service alongside eligible installed subtitle add-ons. Relay skips duplicate providers and subtitle URLs. If you installed OpenSubtitles separately, check that entry too. A disabled duplicate can suppress the built-in search, and an alternative endpoint can still run as an installed add-on when the built-in switch is off.

Relay uses a known IMDb ID when available. Otherwise it may send title searches to TMDB or Cinemeta. Subtitle providers receive the movie's IMDb ID or `imdbId:season:episode`. Preferred languages and release-name matches help rank results. Choose **Show more** to expand the list. Relay tries to restore the previous track if the new one fails.

</details>

<details>
<summary><b>Ratings, and watched marks and thumbs for MDBList</b></summary>

Settings → Library & guide → Ratings and MDBList sync. Add a free MDBList key (mdblist.com: sign in, then Preferences → API). Enter the key in the MDBList API key dialog on the device. Relay reports whether the key works.

**The ratings row.** Movie and series pages show supported scores returned for the title, including IMDb, TMDB, Trakt, Letterboxd, Rotten Tomatoes and Metacritic. Home shows a shorter selection. Without an MDBList key, Relay can show a TMDB score when TMDB data is available.

- Relay can look up ratings when you open details or pause on a Home title for about 450 milliseconds.
- Scores are saved and checked again after a day for this year's releases, a week for older titles, and three days for titles with no score. Scores saved by an older version are fetched once more so the other sources appear.
- Relay budgets 900 requests per day for ratings and marks. It can show saved scores when the budget runs out or the service limits requests.
- **Scores on posters** is on by default and uses saved Rotten Tomatoes critics scores.
- Titles are matched by their TMDB ID. Without one, Relay searches by title and year and shows a score only when there's exactly one match.

**Watched and thumbs** stay with each profile and can sync between screens. With an MDBList key, choose one grown-up profile under **Send watched and thumbs to MDBList**. Relay sends the TMDB number and time, plus season and episode for episode history. Thumbs use 3 (Not for me), 8 (I like this) or 10 (Love this). Taking a thumb back removes the rating from MDBList.

Relay batches changes and retries after connection failures. Choosing **Off**, changing the sharing profile or replacing the key clears previous pending sends. Local marks stay in Relay. Kids profiles never send marks, and Relay does not import marks from MDBList.

</details>

<details>
<summary><b>Downloads</b></summary>

Open **Settings → Library & guide → Downloads → Where downloads are saved**. On TV you can also open **Downloads → Download storage**.

**On TV**, downloads require external storage. Relay uses its own folder browser. It never opens Android's system folder picker on TV.

- **USB drive or SD card** — Choose a mounted, writable drive, browse or create a subfolder inside Relay's app folder and select **Use this folder**. TV internal storage and adopted storage Android reports as non-removable are excluded. Eligible folders previously authorised through Android can still work.
- **Network folder** — Choose **Add SMB network folder**. Enter a connection name, server, share, username, password and optional domain. If the hostname also resolves to a public IPv6 address, enter the server's LAN IPv4 address. **Test connection** checks access, lists the folder and writes, renames, reads and removes a test file. Check the negotiated protocol, security and available space. Use **Browse folders** to pick or create a subfolder, then **Save & use for downloads**.
- **Set up with phone** — Choose this on the TV. On a grown-up profile in the phone app, open **Settings → Library & guide → Downloads → Set up a TV network folder**. Select the TV, compare the codes and send the details. This uses sealed app pairing. Review, test and save on the TV. Relay encrypts the saved connection with Android Keystore.
- **No drive available?** Connect a removable drive and choose **Refresh storage**, or set up SMB. Relay won't queue a download to a different drive if your selected folder is missing.

**SMB requirements** — Relay connects on TCP port 445 to private IPv4 or unique local IPv6 addresses. Carrier-grade NAT addresses qualify only on a local interface subnet. Relay checks all DNS answers and connects directly to a checked address.

Relay supports SMB 2.1, 3.0, 3.0.2 and 3.1.1. Signing is required by default. SMB3 encryption is optional. Enable **Require SMB3 encryption** if your server requires it or the connection may be refused. Guest access, SMB1 and DFS referrals are disabled. On Android 11 (API 30) and other devices without native AES-CMAC, Relay can use its RFC 4493 signing fallback.

**On a phone**, you can use device storage, removable storage or **Choose a folder for downloads** through Android's Storage Access Framework (SAF) folder picker when available. The normal phone SMB setup sends details to a TV. In 2.0.373 a missing drive can also expose the TV storage dialog on a phone.

**Downloading and playing**

- Choose the provider copy or an available external source for a movie, episode or season. Relay downloads one file at a time with a notification. It checks for a 100 MiB margin where space is known and checks again during transfer when the total is unknown.
- **Pause downloads while watching** starts on. **Download on Wi-Fi only** waits for an unmetered connection. **Delete a download after I've watched it** starts off.
- Names follow the selected format, for example `Relay/Movies/Title (Year).mkv` or `Relay/Series/Show/Season 01/S01E02 Title.mp4`. SMB writes a temporary `.part` file and renames it in the same folder, adding a number on collision. A failed rename doesn't make a second copy.
- Open **Downloads** in the TV sidebar or **Profile → Downloads** on a phone. Select an entry to see its destination and available space where known, play, pause, resume, retry or remove it. Reconnect storage before deleting so Relay can reach the file. **Forget entry** under **Previous downloads** leaves older files in place.
- After a disconnect, reconnect the drive or share and refresh storage. Waiting transfers can resume when Relay rechecks availability. Resume depends on the partial file's length, the source still matching and the server supporting byte ranges. Otherwise Relay may restart the transfer or ask you to retry.
- Relay plays completed SMB downloads directly from the share, so the LAN must be available. If the download can't be opened at launch, Relay asks before streaming the IPTV copy. You can cancel and reconnect instead.
- Downloads belong to this device and IPTV account. Kids can play completed titles they are allowed to open. Only grown-ups can manage downloads. Files, queue and ownership records stay out of backups and household sync. A protected backup can transfer SMB connections separately. Restoring a connection doesn't import existing files.
- Android 15 limits daily background service time. If Relay reaches the limit, reopen the app to let waiting downloads continue.

</details>

<details>
<summary><b>TMDB artwork and details</b></summary>

Settings → Library & guide → TMDB API key. Enter the key on the device. A free key from themoviedb.org (Settings → API) adds better backdrops, ratings, age certifications, genres, clickable cast filmographies (showing matching movies and series in your library) and trailers to movie and series pages, a full summary where the provider's is cut short, and background language/dubbed classification. Without it, Relay uses your provider's own information. Either the 32-character "API Key" or the longer "API Read Access Token" works, and spaces, quotes or a leading `api_key=` in what you paste are ignored.

</details>

## Troubleshooting

**Logs** — Open **Settings → About & diagnostics**. Android 11 and later can report why the previous process ended. Relay writes important entries in the background to two rotating files of about 512 KiB each. A sudden exit can lose recent lines. **Save detailed logs** adds detail for 24 hours. Shared logs include device, library and settings information.

Relay masks known credentials, provider login paths, SMB addresses and paths, and omits recognised SMB exception details from ordinary logs. Logs can still contain titles, IMDb or episode IDs and unexpected third-party text. Review them before sharing.

**Privacy & usage** — The published 2.0.373 APK has no telemetry endpoint. It sends neither usage totals nor diagnostic reports, even if **Share anonymous usage stats** displays **On**.

In builds configured with `RELAY_TELEMETRY_URL`, the usage preference defaults to **On**. Daily totals include a random screen ID, app version, model, Android API level, sessions, app time, separate Live TV and on-demand viewing times and crash counts. You can turn this off under **Privacy & usage**. **Send diagnostic report** is a separate manual action that uploads up to 256 KiB of scrubbed logs and returns a code supplied by the service.

To get the logs off a **TV**, open the phone companion (Settings → Backup & phone), scan the QR code and press **Download logs** on the phone. **Share logs** works directly on phones. With adb: `adb pull /sdcard/Android/data/dev.relay.tv/files/logs/`.

**Refreshing the playlist:** on a TV the sidebar shows a spinner, and *Loading N%* when you open it, and Settings → Account & sync shows the step (downloading, checking, preparing). The percentage is based on how big each list was last time, so the very first download shows megabytes instead. A manual refresh keeps going when you switch tabs. If the refresh is interrupted or fails, Relay continues to show its last complete library. Use **Refresh channels and library** to try again.

**Slow to start with a VPN on (or off):** Settings → Account & sync lists your servers. Each should say whether it is for use with a VPN, and the VPN line should match how the device connects. Press a server to change its mark. The log's header lists the servers too.

**Saved library** — Relay saves a prepared copy after a download or refresh to speed up later starts. When the copy is missing, damaged or incompatible, Relay rebuilds it from the lists. Startup time varies with the library and device. **Settings → Account & sync → Refresh channels and library** refreshes the copy. The log header reports whether Relay used it.

**Updates stopped arriving?** Check **Settings → About & diagnostics** or **Update** at the bottom of the TV sidebar or in **Profile** on a phone. Each screen defaults to **Stable only** and can select **Stable and beta pre-releases**. If GitHub limits requests, wait before checking again. For private builds, see [update access](#update-access).

**Sync status** (Settings → Account & sync): *Sync paused* means this screen still points at the app repository. Follow the [household migration steps](#sync-between-screens). *In sync, N minutes ago* is normal. *Waiting for the network* means the last try couldn't reach GitHub; it retries by itself. *The sync token was refused* or *can't be found with this token*: the token expired, was removed, or doesn't cover the repository; make a new one (Contents: read and write) and enter it in Settings → Account & sync → **Replace GitHub token**. *This screen's sync key doesn't open the file*: the household key was changed; choose **Join again from another screen**. *This screen is signed in to a different provider account*: sync is for one account; sign in with the same one or stop syncing here. *Update Relay on this screen to keep syncing*: another screen has a newer Relay that writes a newer file format; install the update. A message about the repository being public or the token being unable to write appears when sync is turned on; fix the repository or token and try again.

**Device tier** — The startup log shows **fast**, **standard** or **constrained TV**. Fast requires a non-TV device with at least six cores, a heap limit of 256 MiB or more and no low-RAM flag. A TV is constrained with 3 GiB of RAM or less, Android's low-RAM flag, or a 32-bit process with a heap limit of 384 MiB or less. Relay limits simultaneous library, guide and artwork requests on those TVs. Other devices use standard settings.

**Play on TV says no TV was found:** open Relay on the TV (any screen), check the phone and the TV are on the same Wi-Fi (some guest and mesh networks keep devices apart), and that both show sync turned on in Settings → Account & sync.

**No sound or a black picture after a playback change:** turn **Hardware tunneling** off, set **Audio output** back to *Automatic*, or set **Dolby Vision** to *Play as HDR10* (Settings → Playback & subtitles → Advanced playback). Night mode and volume boost work only when Relay decodes the sound itself, not when it goes straight to a sound bar.

**A channel won't play:** try Settings → Playback & subtitles → Advanced playback → Live stream format (MPEG-TS or HLS). If a provider returns an HLS playlist from an MPEG-TS address, Relay plays it as HLS. Pause and rewind uses the MPEG-TS buffer on compatible channels.

## Maintaining Relay

<details>
<summary><b>Signing key</b></summary>

Official updates use the same signing key as the installed release. The release workflow reads two GitHub Actions secrets.

| Secret | Value |
|---|---|
| `RELAY_KEYSTORE_B64` | The base64 text of `relay-release.jks` |
| `RELAY_KEYSTORE_PASSWORD` | The keystore password |

The release workflow verifies the signing certificate after the build and again before publication. Local builds without the release key use debug signing.

> [!WARNING]
> Keep a copy of the `.jks` file and its password somewhere safe. Losing them means uninstalling and reinstalling Relay on every device.

</details>

<details id="update-access">
<summary><b>Update access for public and private repositories</b></summary>

The official release checks GitHub's public Releases endpoint without a token. Use **Settings → About & diagnostics → Check for app updates** and follow Android's installation prompts. For a private fork, download a compatible signed APK manually or build with `RELAY_UPDATE_REPO` and a read-only `RELAY_UPDATE_TOKEN` scoped to that repository. Anyone with that custom APK can extract the embedded token. Household sync uses a separate repository and token.

</details>

<details>
<summary><b>Optional usage and diagnostic upload worker</b></summary>

The published 2.0.373 APK leaves `RELAY_TELEMETRY_URL` empty. To enable uploads in another build, deploy [the Cloudflare Worker](tools/telemetry-worker/README.md) and set that Actions repository variable. Keep `OWNER_TOKEN` and any private GitHub issue token in Worker secrets. Disclose the default-on usage preference and the separate manual log upload to users of configured builds.

</details>

<details>
<summary><b>Builds and releases</b></summary>

Successful release builds use `v2.0.N`, where N is the GitHub Actions run number. Pushes to `main` publish a stable release marked Latest after the checks pass. Changes confined to Markdown, `docs/` and `tools/` skip the push workflow.

**Run workflow** with **Publish as a GitHub pre-release** selected publishes a prerelease from any branch, including `main`. Without that option a manual run on `main` publishes stable and a feature branch produces downloadable artifacts only.

The release path in `.github/workflows/build.yml` has three main jobs. Manual runs can also request screenshots and a benchmark.

| Job | Can write to the repository | Has the signing key | Does |
|---|---|---|---|
| **build** | No | Available for signing, then removed | Release unit tests, lint, Android test compilation, signed APK, signature, version, benchmark-class exclusion, size and SHA-256 checks |
| **device-check** | No | No | Runs debug instrumentation and tests fresh installation and upgrades of the signed release |
| **publish** (`main` or pre-release) | Yes | No | Checks the APK is byte for byte the one built and signed with the Relay key, then makes the release |

Emulators run separately from signing and publication. Workflow actions are pinned to commit hashes with version comments. Update the pin and comment together.

CI runs release unit tests, release lint and `compileDebugAndroidTestKotlin`. The lint gate checks the critical IDs in `.github/lint-gate.py` independently of the total count. The size gate warns above 15,800,000 bytes and fails above 16,500,000. Reports are attached as `reports-2.0.N`.

On an API 30 x86_64 emulator, debug instrumentation exercises the app against a synthetic provider. Signed APK checks cover a fresh start and upgrades from 1.0.144, 1.0.178, 1.0.188, 1.0.221, 1.0.235, 1.0.242, 1.0.243, 1.0.246, 1.0.263, 2.0.267 and 2.0.288. The upgrade checks cover profiles, Kids approvals, favourites, history, settings and selected migration cases. A confirmed ADB transport loss allows one clean emulator retry. Assertion failures stop the run.

For new screenshots, select **Capture the README gallery on Android TV and phone emulators** under **Actions → Build APK → Run workflow**. The API 34 TV and API 30 phone jobs use the fake provider and attach JPEGs as **gallery-tv** and **gallery-phone**. Publication requires the gallery to succeed if requested. A skipped gallery is allowed.

The optional **Also run the benchmark** job builds `assembleBenchmark` and runs `tools/bench/bench.sh` on an emulator against the fake provider. Use the frame times, playback, memory and startup measurements to compare builds. Physical TV performance can differ. Publication runs independently of the benchmark.

For a local release check, use JDK 17 and the Android SDK.

```
./gradlew :app:testReleaseUnitTest
./gradlew :app:lintRelease
./gradlew :app:assembleRelease
```

Without the release key supplied through `RELAY_KEYSTORE_PATH` and `RELAY_KEYSTORE_PASSWORD` or local `signing.properties`, a debug-signed local APK cannot update an official install.

For the local contributor checks, run `./gradlew testDebugUnitTest lintRelease compileDebugAndroidTestKotlin`.

</details>

<details>
<summary><b>App icon and TV banner</b></summary>

The launcher icon, themed icon, legacy icons and TV banner are all generated from one drawing by `tools/icon/build_icon.py`. Run it from the repo root (instructions at the top of the script), then commit the changed files under `app/src/main/res` and `docs/banner.png`.

</details>

<details>
<summary><b>Project layout</b></summary>

```
app/src/main/java/dev/relay/tv/
  RelayApp.kt       app-wide singletons: HTTP client, store, API, catalog,
                    ratings, telemetry
  MainActivity.kt   navigation root and splash
  DownloadService.kt  foreground transfers and download recovery
  data/             Xtream login and server ordering, catalog and snapshot,
                    XMLTV SQLite index, profiles, backups, parental controls,
                    ratings, recommendations, source and subtitle lookup,
                    download queue and device, USB and Android folder sinks
  data/smb/         LAN checks, SMB client, Keystore credentials, sealed
                    pairing payloads and remote download sink
  lists/            curated lists from MDBList and TMDB
  ui/               Compose screens for TV and phone, Home and Suggestions,
                    library and guide, download storage and pairing dialogs
  player/           Media3 playback, SmbDataSource, subtitle attachment,
                    stream recovery and per-session Live TV pause buffer
  companion/        temporary LAN HTTP server for the phone browser,
                    pairing routes and shared LAN request checks
  sync/             household merge, GitHub storage, pairing and Play on TV
  telemetry/        usage totals and manual log uploads in configured builds
  tv/               Google TV home screen (Continue watching)
  update/           in-app updater (stable and pre-release channels)
  net/              whether the device's connection goes through a VPN
app/src/test/       unit tests
app/src/androidTest/  emulator tests: reliability, settings navigation, updater,
                    and documentation screenshots
tools/icon/         icon and banner generator
tools/fake-provider/  made-up Xtream provider for the benchmark and emulator tests
tools/bench/        benchmark driver and report
tools/telemetry-worker/  optional Cloudflare Worker + D1 dashboard for usage and reports
app/src/benchmark/  sign-in to the made-up provider, benchmark build only
.github/            build, release, screenshot and benchmark workflow, lint gate,
                    emulator reliability and screenshot runners
docs/               banner and screenshots, BROWSING.md (library grouping study),
                    TODO.md (what is open and what to check on a device),
                    HISTORY.md (what the earlier plans did and found),
                    PLAN-*.md (current and recent plans), browsing/ (study images)
```

</details>

## Architecture

Relay runs in one Android process. It talks directly to the provider, optional services and other screens. It hosts temporary LAN services for the phone companion, pairing and playback handoff. The diagrams use package names under `app/src/main/java/dev/relay/tv/`.

### The parts

```mermaid
flowchart TB
    PHONE(["Phone browser<br/>QR code, home Wi-Fi"])
    GTV(["Google TV home screen<br/>Continue watching"])

    subgraph APP["Relay app, one process"]
        UI["ui/<br/>Compose screens: Home, Live TV (with Guide grid),<br/>Movies, Series, Cast, Search, Settings"]
        COMP["companion/<br/>web page server for the phone"]
        WN["tv/<br/>WatchNext"]
        PLAYER["player/<br/>Media3, SmbDataSource,<br/>stream recovery and pause buffer"]
        DOWNLOAD["DownloadService<br/>and download queue"]
        SOURCE["Source and subtitle lookup"]
        CATALOG["data/Catalog<br/>the library in memory"]
        RATINGS["data/Ratings, Tmdb,<br/>MdbList, Trailers"]
        STORE["data/Store<br/>profiles, favourites, history,<br/>settings, login"]
        API["data/XtreamApi<br/>provider calls, server order"]
        SYNC["sync/<br/>merge engine, pairing,<br/>Play on TV receiver"]
        UPD["update/<br/>in-app updater"]
        TEL["telemetry/<br/>usage rollups &amp;<br/>diagnostic uploads"]
    end

    DISK[("App storage<br/>library lists and saved copy,<br/>settings, guide, logs, pause buffer")]
    PROV(["IPTV provider<br/>several servers"])
    META(["TMDB, MDBList, Cinemeta"])
    ADDONS(["TorBox and installed add-ons"])
    SUBS(["OpenSubtitles v3"])
    LOCAL[("Device, USB or authorised Android folder")]
    NAS[("SMB share on the LAN")]
    SYNCFILE(["Encrypted sync file<br/>in a GitHub repo"])
    REL(["GitHub Releases<br/>signed APKs"])
    WORKER(["Cloudflare Worker<br/>optional stats &amp; reports"])
    SCREENS(["Other Relay screens"])

    PHONE -->|"backup, library edits, add-on removal, logs"| COMP
    SCREENS -->|"sealed source or SMB setup"| COMP
    UI --> DOWNLOAD
    UI --> SOURCE
    PLAYER -->|"explicit subtitle search"| SOURCE
    SOURCE --> META
    SOURCE --> ADDONS
    SOURCE --> SUBS
    SOURCE -->|"selected copy"| DOWNLOAD
    DOWNLOAD --> LOCAL
    DOWNLOAD --> NAS
    PLAYER -->|"read file"| LOCAL
    PLAYER -->|"seekable reads"| NAS
    UI -->|"play"| PLAYER
    UI -->|"lists"| CATALOG
    UI --> RATINGS
    UI --> STORE
    COMP --> STORE
    COMP --> CATALOG
    WN --> STORE
    PLAYER -->|"stream URLs"| API
    PLAYER -->|"watch position"| STORE
    PLAYER -.->|"play time"| TEL
    PLAYER ==>|"video and audio"| PROV
    CATALOG -->|"download, refresh"| API
    CATALOG --> DISK
    STORE --> DISK
    STORE --> TEL
    API ==>|"lists, guide, login"| PROV
    RATINGS --> META
    SYNC <--> STORE
    SYNC <-->|"read, merge, write"| SYNCFILE
    SCREENS <--> SYNCFILE
    SCREENS -->|"Play on TV<br/>home Wi-Fi, sealed"| SYNC
    SYNC -->|"play on this TV"| PLAYER
    UPD -->|"check, download"| REL
    TEL -.->|"configured builds only"| WORKER
    WN -->|"in-progress titles"| GTV
```

| Part | What it does |
|---|---|
| `RelayApp` | Creates the shared pieces once per process: the HTTP client, `Store`, `XtreamApi`, `Catalog`, ratings, `TelemetryTracker`, the VPN watch and the sync runner; sizes the Coil image cache by device tier and trims caches by memory-pressure level (`MemoryTrim`). |
| `data/Catalog` | Holds the whole library in memory and prepares it in stages (channels first, then movies and series), so Live TV is usable before everything is ready. |
| `data/XtreamApi` | Provider login, library and guide requests, server order and playback URLs. |
| `data/Store` | Profiles, favourites, history, settings and provider login. The download queue and encrypted SMB records have separate storage. |
| `DownloadService`, `data/smb/` | Write downloads, check partial files and finish SMB transfers with a server-side rename. SMB credentials are encrypted per connection with Android Keystore. |
| `data/SourcesLookup` | Resolves alternative video copies and queries eligible subtitle providers on request. |
| `player/` | A separate Media3 activity handles playback, device capabilities, tier-aware buffering, Live TV recording, HLS detection and subtitle selection. ARM builds include NextLib FFmpeg decoders. Selection depends on format, hardware and settings. `SmbDataSource` reads directly from a share through an opaque download ID. |
| `player/PlayerChrome`, `PlayerViewModel` | Media3's control bar stays a View (`res/layout/relay_player_controls.xml`) for the remote's speed. Everything around it (the Options bar, the failure panel, the timeshift bar, Up next and the reminder) is one Compose layer drawn from `PlayerChromeState`, which `PlayerViewModel` owns. `PlayerKeys.handoff` moves focus between the two toolkits, and every panel keeps the remote inside it. |
| `sync/` | Keeps screens the same through one encrypted file; also pairing a new screen, and Play on TV: on a TV with Relay open it listens on the home network for a phone of the same household. |
| `companion/` | A scoped web server for backup transfer, library editing, add-on removal and log download. Its plain HTTP helpers (`LanHttp`) are shared with the Play on TV receiver. |
| `ui/Type`, `ui/Palette`, `ui/BrandColors` | The text scale and colours every screen uses. Screens don't write their own sizes or hex colours (`DesignTokensTest` checks); other companies' rating colours live in `BrandColors`. |
| `telemetry/` | In configured builds, sends pseudonymous daily totals when enabled (default on) and diagnostic logs on request. The published 2.0.373 endpoint is empty. |
| `update/` | Compares the installed build number with the latest GitHub Release (or pre-release, when opted in), verifies the downloaded package and signing key, and prompts for installation. |
| `tv/` | Puts movies and episodes in progress on the Google TV home screen; choosing one opens Relay at `relay://resume`. |
| `lists/`, `data/CuratedLists` | Lists from MDBList and TMDB matched to the library for Movies and Series. |
| `data/BrowseRows`, `ui/Library` | The Movies and Series rows and their See all grids; rows are built off the screen thread with `buildTitleHead`, which stops early. |
| `data/KidsAge`, `data/Access` | Kids ages from the year of birth, and the one check (`Restrictions`) every list and every way into playback goes through. |

### Finding an IPTV server and playing a provider stream

```mermaid
flowchart TB
    PICK["A channel, movie or episode is chosen"] --> URLS["XtreamApi builds one stream URL per server"]
    VPN["net/VpnWatch<br/>is a VPN on?"] --> ORDER
    HEALTH["HostHealth<br/>which servers answered or failed"] --> ORDER
    MARKS["Server marks in the login<br/>with VPN, without VPN, any"] --> ORDER
    ORDER["HostOrder<br/>suitable servers first, last good one leading,<br/>recently failed ones last"] --> URLS
    URLS --> PLAY["PlayerActivity<br/>Media3 ExoPlayer"]
    PLAY --> OK{"Picture?"}
    OK -->|"yes"| WATCH["Playing<br/>position saved to Store"]
    OK -->|"no, or it stalls"| RECOVER["Recovery<br/>reconnect, then the next server"]
    RECOVER --> PLAY
    WATCH -->|"live TV"| SHIFT["Timeshift<br/>records to the cache so live TV can be paused"]
    WATCH -->|"movies and episodes on a TV"| NEXT["WatchNext<br/>Continue watching on Google TV"]
```

### Sync between screens

```mermaid
sequenceDiagram
    participant A as Screen A
    participant F as Sync file (GitHub repo)
    participant B as Screen B
    Note over A,B: Screen B joins with the repo, token and key from screen A<br/>through local pairing or a private pairing link
    A->>A: A favourite or watched title changes in Store
    A->>F: Read the file (encrypted, AES-256-GCM)
    A->>A: Merge records using playback sessions for history and retain removals for up to 180 days
    A->>F: Write the merged file, only if nobody else wrote meanwhile
    B->>F: Read the file on its next sync
    B->>B: Merge, then apply what it lacked to its own Store
    B->>F: Write back changed records or a periodic presence update
```

### Play on TV

```mermaid
sequenceDiagram
    participant P as Phone (Relay)
    participant T as TV (Relay open, same household)
    Note over P,T: Both hold the household sync key. The TV announces itself on the home network<br/>with a tag worked out from that key; the phone lists only its own household's TVs.
    P->>P: Build the request: channel, film, episode or catch-up, and where to start
    P->>T: Send it sealed (AES-GCM, a key worked out from the household key)
    T->>T: Open it, check it is recent and not a repeat
    T->>T: Look the item up in its own library, check the profile open on the TV
    T->>T: Play it with its own player and its own login
    T-->>P: "Playing on Living room TV", or why not
    P->>P: Stop after acknowledgment (brief overlap is possible)
```

No stream address, user name or password is in the request: the TV builds the address from its own login.

### How the library gets on screen

```mermaid
flowchart TB
    START(["App start"]) --> SNAP{"Saved copy of the library<br/>present and valid?"}
    SNAP -->|"yes"| READ["Read the saved copy:<br/>library and prepared facts"]
    SNAP -->|"no: missing, damaged,<br/>lists or rules changed"| JSON{"Provider lists<br/>saved as JSON?"}
    JSON -->|"no"| DL["Download six lists<br/>from the provider"]
    JSON -->|"yes"| PARSE["Read and check the lists"]
    DL --> PARSE
    PARSE --> DERIVE["Work out per item: language,<br/>channel versions, quality, sort keys"]
    DERIVE --> SHOW["Channels on screen,<br/>then movies and series"]
    READ --> SHOW
    DERIVE -.->|"a few seconds later"| WRITE["Write a new saved copy"]
    SHOW --> OLD{"Library older<br/>than 6 hours?"}
    OLD -->|"no"| DONE(["Done"])
    OLD -->|"yes, 20 s after start"| REFRESH["Download again in the background"]
    REFRESH --> REUSE["Check the new lists and reuse<br/>the facts for unchanged items"]
    REUSE --> SWAP["Swap the new lists in"]
    SWAP -.-> WRITE
```

## Credits

Built by [Soumalya Ghosh](https://github.com/ghoshs89) with contributions from [Aindrila Ghosh](https://github.com/aindrila-ghosh), alongside AI development assistance from [OpenAI ChatGPT](https://chatgpt.com/) ([Codex](https://openai.com/codex/)), [Google Gemini](https://gemini.google.com/) and [Anthropic Claude](https://claude.ai/).

Relay runs on Android API 24 and later. It compiles against and targets API 35. It uses Kotlin, Jetpack Compose, Media3 ExoPlayer 1.8.0, NextLib 1.8.0-0.9.0 FFmpeg decoders (GPL-3.0), OkHttp, Coil 2.7.0 and kotlinx.serialization. SMBJ 0.15.0 uses platform JCE with `bcprov-jdk18on` excluded. The wordmark uses Space Grotesk (SIL Open Font License).

This product uses the TMDB API but is not endorsed or certified by TMDB. Ratings are provided through MDBList. The rating logos (IMDb, Rotten Tomatoes, Metacritic, Trakt, Letterboxd, TMDB) are trademarks or artwork of their owners; Relay is not affiliated with them. Where each file came from and its licence status is in [docs/THIRD-PARTY-ASSETS.md](docs/THIRD-PARTY-ASSETS.md).

Relay is for personal use. This project grants no permission to redistribute Relay. The licences of its third-party components apply to those components.
