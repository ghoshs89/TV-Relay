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

The screenshots and instructions below follow **Relay 2.0** (the current stable release). Updating directly from any `1.0.x` release brings **TorBox and add-on sources** (with Stremio and Nuvio import, **Episode sources**, and in-player **Switch source**), the **MDBList ratings row and age certificate**, **Mark watched and Rate** thumbs (with optional MDBList sync), **offline downloads** (films, episodes, and whole seasons on USB/network storage on TVs or internal storage on phones), **portrait browsing on phones**, streamlined **Live TV & Movies/Series filters**, improved regional/Bengali suggestions, **Audio · Info**, **Stats for nerds**, the loading poster, and **compact compressed catalog & image storage** and TV focus restoration. Families updating from 1.0.144 are asked once to set each child's year of birth and Live TV channels. [Release notes](https://github.com/ghoshs89/TV-Relay/releases/latest) · [Kids profiles guide](https://github.com/ghoshs89/TV-Relay/wiki/Profiles-and-Parental-Controls)

## Current prerelease

- TV shelves keep the banner tied to the focused poster. Back restores the selected title where possible, and removing a Continue watching card moves focus to a remaining item.
- To set up streaming and metadata sources from a phone, open **Settings → Library & guide → Set up sources with a phone** on the TV. Scan its QR code or open the same setting on your phone and select the TV. Compare the six digits before sending, then approve the changes on the TV.
- Standard backups exclude API keys and configured add-on links. Opt in to a password-protected backup to include selected credentials. API keys and configured add-on links are stored per device in this prerelease.

## Android TV Home preview

The preview Home uses a wider backdrop and a slim translucent navigation rail. Press Left to expand the rail and Right to return to the focused card. Continue watching shows three landscape cards on a standard TV, with remaining time or the next episode. Portrait posters keep their language tags. IMDb and Rotten Tomatoes appear in the hero when available, with more ratings in Details.

Try the [signed 2.0.357 TV Home prerelease](https://github.com/ghoshs89/TV-Relay/releases/tag/v2.0.357). The [TV gallery](https://github.com/ghoshs89/TV-Relay/actions/runs/50213331833/artifacts/17189373756) shows Home with the rail collapsed and expanded, plus focus after removing a title. The [phone gallery](https://github.com/ghoshs89/TV-Relay/actions/runs/50213331833/artifacts/17189252997) shows the episode source picker before and after scrolling. GitHub access may be required for the galleries.

## Episode sources

Open a series, choose a season, then hold OK (or press Menu) on the episode you want and choose **Choose source**; the page's own **Sources** button is for the episode you would play next. On a phone each episode also has a **Sources** button. Without a TorBox key or stream add-on on that screen, Sources says so and offers to open Settings → Library & guide, where each TV and phone keeps its own.

During movie or episode playback, open the player options and choose **Switch source**. Relay keeps the episode queue, playback position and pause state. If the new copy fails before it is ready, Relay tries the previous copy again.

## Navigation and storage

Relay 2.0 restores the selected tab after Android recreates the app, keeps TV focus stable on the page without yanking it back to the sidebar when switching tabs or loading metadata, and gives Live TV labels more room at larger text sizes.

Open **Settings → Storage & performance** to see the artwork, metadata, IPTV catalogue, external TV guide, Live TV pause buffer and downloads measured separately. **Clear artwork and metadata cache** clears saved images and the saved TMDB answers; your library, guide and downloads stay. Relay limits cached artwork to 48 MiB, or 24 MiB on devices that Android classifies as low RAM.

What Relay keeps on the device, and how it stays small:

- **IPTV catalogue:** the provider's six lists are saved gzip-compressed (`get_*.json.gz`), typically a fifth to a tenth of their size. Lists saved by an older version are compressed once, in the background, after the library has loaded.
- **External TV guide:** the XMLTV cache is saved gzip-compressed; an older uncompressed cache still loads.
- **Library copy (`library.snap`):** kept uncompressed on purpose. It exists to make starts fast, and compressing it doubled the time to read it.
- **Artwork:** card posters from TMDB are fetched at the size they are shown (`w185`/`w342`), not `w500` or `original`; backgrounds are decoded at no more than 1280 × 720.
- **TMDB answers:** kept 7 days, at most 400 files (800 on faster devices); old ones are removed at the first lookup of each run.

Focus stays where you left it while languages and details load in the background: rows are no longer rebuilt from scratch, and the sidebar only takes focus when you press Left (or Back).

## Home

On phones, swipe between featured titles and tap **View details**. On TV, move focus to change the artwork, ratings and summary. Open a title for the full ratings list and select **More** to expand a long synopsis.

**Continue watching** shows the time left on a movie or episode. Finish an episode and its card changes to the next available episode. Hold **OK**, press **Menu** or tap **•••** for playback options. Removing a card keeps its playback position. Playing it again brings it back.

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
  <tr><td><b>Find</b></td><td>Movies and Series in rows like a streaming service (the focused title large at the top; Recently added, Top rated, your languages, MDBList and TMDB lists and pinned categories, each with <b>See all</b>) plus <b>Browse all</b>, <b>Filter ▾</b>, and <b>Categories ▾</b>; Live TV with one slim top row (<b>Favourites</b>, <b>Recent</b>, <b>All</b>, <b>Categories ▾</b> with topics and country folders, <b>Sort &amp; filter ▾</b>, <b>Guide</b>, and <b>Find</b>); a ☆ on every channel to make it a favourite in one press, and clickable <b>Cast</b> cards opening actor filmographies in your library</td></tr>
  <tr><td><b>Family</b></td><td>Kids profiles use the child’s year of birth and title ratings. Parents can approve unrated titles, allow specific Live TV channels, and set daily viewing limits and bedtime. Profiles without a year of birth stay locked until a parent sets one, and kids profiles have no access to trailers, downloads, or external sources</td></tr>
  <tr><td><b>Reliability</b></td><td>One entry per channel with automatic fallback to its other versions, backup servers (the ones meant for use with or without a VPN tried first to match), stalled streams reconnect on their own, failures explained in plain words, a library refresh that can't wipe your saved lists, and a ready-to-use copy of the library so channels appear within seconds after a restart</td></tr>
  <tr><td><b>Picture and sound</b></td><td>Refresh-rate matching (seamless or by switching the TV's mode), Dolby and DTS audio, hardware decoders first with FFmpeg software decoders after them (audio, and H.264/HEVC/VP9 video up to 1080p), sources ranked by what the screen shows (HDR10, HDR10+, HLG, Dolby Vision) and whether Atmos reaches the receiver, a "What this device can play" page, Dolby Vision played as HDR10 on TVs that can't show it (profiles 4 and 8; a Profile 5 film needs a Dolby Vision TV), a stereo mix, night mode and volume boost, hardware tunneling, lip-sync adjustment, subtitle style, stream info on start (including which decoders play it: hardware or software, FFmpeg, or passthrough to the receiver)</td></tr>
  <tr><td><b>Several screens</b></td><td>Optional sync keeps profiles, favourites, watch history, kids' viewing time and shared settings the same on every TV and phone you own, through a private GitHub repository of your own, encrypted before it leaves the screen. <b>Play on TV</b> hands what the phone is playing (a channel, a film, an episode, catch-up or Start over) to a TV at home</td></tr>
  <tr><td><b>Ratings</b></td><td>Film and series pages show a row of every score MDBList has, each with its logo (IMDb, TMDB, Trakt, Letterboxd, Rotten Tomatoes critics and audience, Metacritic, and more), and the age certificate in a box. Without an MDBList key the row shows TMDB's score</td></tr>
  <tr><td><b>Quality badges</b></td><td>Choose a source rows, a copy's details and Stats for nerds show badges for resolution, HDR, Dolby Vision, Atmos, DTS, channels, Remux and IMAX instead of a line of text</td></tr>
  <tr><td><b>Watched and thumbs</b></td><td><b>Mark watched</b> on a film, a series, a season or one episode, and <b>Rate</b> with Netflix's three answers (Not for me, I like this, Love this). They sync between your screens, nudge Recommended for you, and can be sent to your MDBList account</td></tr>
  <tr><td><b>Downloads</b></td><td>Save a film, an episode or a whole season on the device for watching later, with or without a connection. Choose once in Settings where they go: a TV saves only to a USB drive, an SD card or a network folder, a phone may also use its own storage</td></tr>
  <tr><td><b>Extras</b></td><td>TMDB artwork and background language/age enrichment, trailers in SmartTube, Morphe, ReVanced or YouTube (a QR code for your phone when none is installed), programme reminders, Continue watching on the Google TV home screen, a phone page for editing your library, backup and restore, in-app updates (stable and beta channels), and optional direct crash and diagnostic report uploads</td></tr>
</table>

## Install

1. Download the APK from the [stable release](https://github.com/ghoshs89/TV-Relay/releases/latest).
2. Open the APK with Android’s package installer. Allow installs from the app opening the APK if Android asks. If Google Play Protect requests a scan, follow the prompts in Android.
3. For future updates, use **Settings → About & diagnostics → Check for app updates**. To receive beta builds, select **Stable and beta pre-releases** under **Update channel** on that device.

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
   Accept the prompt on the TV the first time. The last line lets Relay install its own updates.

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

Relay keeps the guide, search and browse collections in place when you switch tabs. On phones, the **Profile** menu contains My list, Downloads, Settings and profile switching. The Live TV guide shows a channel schedule in portrait, with the timeline on TV and in wider windows.

During playback, **Back** dismisses an open overlay first. With overlays closed, one press returns to where playback started. Open **Channels** in the live player to use **Previous channel** when available. To save a series offline, open **Download…**, then choose **One episode** or **Whole season**.

[Phone download chooser screenshot](docs/screenshots/series-download-phone-preview.jpg) · [UI navigation guide](https://github.com/ghoshs89/TV-Relay/wiki/UI-Modernization-Preview)

## Getting around

**On a TV**, a sidebar on the left holds Search, Home, Live TV, Movies, Series, My list, Downloads, and Settings (the programme guide is **Guide** inside Live TV), with your profile at the top (choose it to switch profile). It shows icons only until you move into it, then widens to show the names. Relay opens straight into Home's rows with the sidebar collapsed. Press **Left** from the left edge of any screen to reach it and **Right** to go back to where you were. Choosing an item opens it and moves focus into that page, closing the sidebar. When an update is ready, **Update** appears at the bottom.

**On a phone**, you can browse in portrait or landscape (**PlayerActivity** switches to landscape during playback). A bar at the bottom holds Home, Live TV, Movies, Series and Search. The top bar has a **Settings** gear (a dot means an update is ready) and your profile's avatar, which opens a sheet with My list, Downloads (with how many you have), Switch profile and Update. **On a tablet** (840 dp and wider), a navigation rail on the left holds every destination, with your profile at its top.

**Back** closes an open panel or window first. Then, on a TV, it goes from anywhere in a page to the sidebar on Home, and from there it asks **Close Relay?**: never more than two presses. In Live TV's channel list, Back first goes up to the top row. On a phone, Back goes to Home, then asks. Android can close Relay in the background: when you come back, the screen you were on (a film's page, say) and your place in it return.

**Home** opens on a large picture of whatever has focus: the backdrop, the title's logo (with a TMDB key) or name, year, genres, rating and a short summary, or for a channel what's on now and next. It waits until you stop on a card, so scrolling quickly costs nothing. Below it are the rows: Continue watching, **Up next**, **Recommended for you**, up to two **Because you watched …** rows, your channels, then the language, newest and top-rated rows. Choose which rows show, and their order, in Settings → Library & guide → Home screen.

**Movies and Series** open on the focused title large at the top, then rows: My list, Recently added, Top rated, *New in* each Home language, your MDBList and TMDB lists, and pinned categories. **Up** and **Down** move between rows, **Left** and **Right** along one; the last card of a row, **See all ›** (on phones, **See all** beside the row's name), opens the whole list as a grid (**Back** returns to the rows). **Browse all** opens the full grid, and **Filter ▾** / **Categories ▾** let you narrow by language, genre, dubbed status, sort order, or category.

**Live TV** keeps one row on top: **Favourites**, **Recent**, **All**, **Categories ▾** (including **Topics** and normalized country folders), **Sort & filter ▾**, **Guide** and **Find**. Press **Right** on a channel to reach its ☆, and OK to make it a favourite (or take it off); holding OK on the channel does the same. In the player, while the controls show, **Up** reaches **Favourite**, **Channels** (the channel list, where each row has a ☆ too) and, on phones, **Play on TV**.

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
| Menu | **Options**: switch source, choose the audio track (language, format, channels) and turn **Stats for nerds** on or off |
| Info | Stats for nerds on or off |
| 0 to 9 | Go to a channel number |
| Play/Pause | Pause or resume live TV; Relay keeps recording behind the scenes (OK also resumes when paused) |
| Left / Right while paused or behind live, Rewind / Fast-Forward | Back / forward by your jump intervals (10 s and 30 s to begin with); going forward past the end returns to live |
| Back | Previous channel; then a large prompt says *Press Back again to leave the player*, and a second Back within about two seconds leaves it |
| Hold OK (in the channel list) | Add or remove the channel from favourites |

**Movies and episodes**

| Button | Action |
|---|---|
| Play/Pause | Pause or resume playback |
| Left / Right, Rewind / Fast-Forward | Back / forward by the sizes set in Settings → Playback & subtitles (10 s and 30 s to begin with). Presses add up: a bar at the bottom shows the total ("+1 min 30 s") and where it lands, without opening the controls |
| OK | Pause or resume, with a short "Paused" / "Playing" bar |
| Down | Show the player controls on Play/Pause. With the controls up, Up and Down move between them and the buttons above (Options, Play on TV) |
| Up or Menu (controls hidden) | The options, opening on **Switch source** (grown-up profiles), then every audio track the stream carries, as language · format · channels (for example "Hindi · Dolby Digital+ 5.1", "English · TrueHD Atmos 7.1"), subtitles, **Playback speed** (0.75× to 2×) and **Stats for nerds** |
| Info | Stats for nerds on or off: resolution and frame rate, codecs, HDR, decoders (hardware or software), audio format and language, bitrate, connection speed, seconds buffered, dropped frames, and where it plays from (host only). It stays on for the rest of the session |
| Back | Hide the controls; otherwise a large prompt says *Press Back again to leave the player* and a second Back within about two seconds leaves it. Your position is saved. |
| While loading | The film's poster (or the episode's picture) fills the screen with the title until the picture starts, also when switching episodes or falling back to another copy |
| OK on the Up next card | In the last 30 seconds a card offers what comes next: the next episode counts down and starts by itself (when **Play next episode** is on); after a film or a finale it suggests your top recommendation, which starts only if you press OK. Back hides the card. |

Pause a video to see its title above the picture. Movies also show the year, episodes show the series and episode details, and catch-up shows the programme and channel. Live TV uses the programme at the paused position when guide data is available and shows the channel name otherwise. The title stays visible after the controls fade and clears when playback resumes.

When you put Relay in the background, a movie or episode you paused stays paused when you return, and playback resumes if the video was playing. A live channel stops its stream in the background so your connection is freed, and tunes in again when you return (on phones, picture-in-picture keeps playing while the screen stays on).

**On a movie or series page:**

- **Mark watched** / **Mark unwatched** and **Rate** are in the second row of buttons. **Rate** offers **Not for me**, **I like this** and **Love this** (and takes your answer back). On a series page the watched button covers the whole series, with another for the open season; hold OK on an episode for **Mark watched**, **Rate**, **Download** and **Play on TV**. Marking something watched finishes it in Continue watching and Up next.
- On a series, choose **Download…**, then **Download an episode** or **Download a season**. **Change season** switches seasons inside the chooser. Confirm the new episode count before starting a season. Episodes already in Downloads keep their current status. Open an episode there to play, resume or retry it. The episode menu also has a direct download shortcut. Films retain their own **Download** button. Kids profiles don't get these buttons.
- **Trailer** appears when your provider or TMDB knows a trailer (a TMDB key finds more, including trailers in the film's own language, for example Hindi or Bengali). When none is known, **Find a trailer** looks for one on YouTube instead.
- Both open the trailer in the first of these that is installed: **SmartTube**, **Morphe**, **ReVanced** (or RVX), then **YouTube**. Back returns to the same page. Browsers are never used. With none of them installed, a **QR code** appears instead: scan it with your phone and the trailer plays there. Relay never plays YouTube itself.
- Neither button appears on kids profiles, because YouTube is outside Relay's kids limits and parent PIN.
- **More like this** at the bottom of the page lists similar titles your provider has (TMDB's recommendations with a key, otherwise the library's own look-alikes). Hold OK on one to mark it **Not interested**.
- **The summary** shows a few lines. When there is more, press **Down** from the buttons to reach it (it says **More**) and **OK** to read all of it; Up and Down scroll a long one. Leftovers that some providers copy from other sites, such as "… Read all" or "See full summary »", are removed: they were never links.

**Closing Relay:** on the main tabs, the profile picker and the sign-in screen, Back asks **Close Relay?** with **Stay in Relay** selected. Back again, or choosing Stay, keeps Relay open; the app closes only when you choose **Close Relay**. On a film or series page Back goes to the list underneath. Inside a Settings category, Back returns to the category menu.

**On Home:** hold OK on a Continue watching card or a Recently watched channel to remove it (Menu works too). On an Up next card it removes the series until you play it again; on a recommendation it offers **Not interested**, which hides that title (every copy of it) from this profile's recommendations. The **Clear all** button at the end of the Continue watching row empties it after a confirmation.

**In the guide grid:** the time window advances every half hour while your selected programme stays in view for as long as it remains in the window. OK on a past show plays it from catch-up, on a current show tunes in, and on a future show sets a reminder. In the Live TV list, **Right** from a channel reaches its ☆ (favourite); the panel beside the list offers Favourite, Guide or Catch-up, Start over, Versions and Options (rename, groups).

## Settings worth knowing

Open **Settings** and choose a category. Back closes the open dialog or returns to the category menu. On TV, press OK to reopen the focused category.

| Category | What you can change |
|---|---|
| **Playback & subtitles** | Audio and subtitle languages, subtitle size and colour, autoplay, skip intervals, sleep timer, pause and rewind for live TV, and **Start on last channel**. **Advanced playback** contains stream format, user agent, **Match TV refresh rate to video** (off, seamless, or switch the TV's mode), **Audio output** (automatic, FFmpeg, or stereo), **Night mode**, **Volume boost**, **Dolby Vision** (play as HDR10 on TVs that can't show it; Profile 5 films need a Dolby Vision TV), **Hardware tunneling**, stream information, and lip-sync. |
| **Library & guide** | Preferred languages, Home rows, pinned and hidden categories, channel groups, guide source and offset, programme reminders, and optional artwork and ratings keys. |
| **Profiles & parental controls** | Switch or manage profiles, set PINs, a kids profile's **year of birth**, hide adult categories, and set viewing limits and bedtime. An active kids profile reopens when Relay restarts. Use **Switch profile** and enter the parent PIN to leave it. |
| **Account & sync** | Provider status, servers, refresh the playlist, sign-in, and household sync and screen management. |
| **Appearance** | Theme, keyboard, and which screen opens at startup. |
| **Backup & phone** | Phone companion and local file backup or restore. Relay asks for confirmation before a restore when sync is on. |
| **About & diagnostics** | Version, **Check for app updates**, **Update channel** (stable only or include beta pre-releases), **Privacy & usage** (anonymous usage stats toggle), **Send diagnostic report**, activity logs, and the library and language report. |

The [library browsing study](docs/BROWSING.md) compares two possible ways to group large Live TV, Movies and Series libraries.

<details>
<summary><b>How languages work</b></summary>

Relay sorts everything into five groups: **English**, **Hindi**, **Bengali** (Indian Bengali only), **South Indian** (Tamil, Telugu, Malayalam and Kannada, including Hindi-dubbed South films) and **Bangladesh**. Everything else is *Other*, and titles Relay can't place are *Unclassified*.

- It reads title tags (`HI - `, `SO-IN - `), category names (`HINDI MOVIES`, `BANGLADESH`), well-known channel names (Star Jalsha, Channel i, Sun TV) and country tags. With a TMDB key, a title's original language is learned the first time you open it.
- Your order decides what comes first in lists, search and the guide. Nothing is filtered out; other languages sit lower down.
- Languages marked **Home row** get a *New in …* row on Home. Live TV's **Categories ▾** has a **By language** section, with Bangladesh directly under Bengali.
- In Live TV, **Filters ▾ → Channel type** narrows the list to **Sports**, **News**, **Movies**, **Kids**, **Documentary**, **Music** or **Entertainment**. Movies and Series have a row per genre and a *New in …* row for each Home language; **Browse all categories** lists everything else.
- Each profile can have its own order (Settings → Library & guide → My languages); profiles without one use the household order chosen during setup.
- If a lot lands in Unclassified, the Library and language report lists the tags and categories it didn't recognise.

</details>

<details>
<summary><b>Kids profiles and ages</b></summary>

A kids profile has a **year of birth**, asked for when the profile is made and changed in Settings → Profiles & parental controls (parent PIN). Its age is this year minus the year of birth, so it goes up on 1 January on every screen at once. A kids profile without a year of birth (for example one made before this version) shows only *Ask a parent to set {name}'s year of birth*, with **Set year of birth** behind the parent PIN and **Switch profile**; nothing else opens and nothing plays.

The same check decides everywhere: Home, Movies, Series, Live TV, Search, My list, detail and cast pages, playback (including channel versions, number keys, reminders, Continue watching and **Play on TV** from a phone).

- **Films and series** pass when their certificate's age is at or below the child's (`G`, `U`, `TV-Y` from 0; `TV-Y7` from 7; `PG` from 9 with a children's or family genre, otherwise 13; `TV-PG` from 11; `12`, `12A` from 12; `PG-13` from 13; `TV-14` from 14; `15` and `16` at those ages; `R`, `TV-MA`, `18` never). The certificate comes from TMDB or MDBList, Relay uses the higher minimum age when the sources disagree. A title labelled preschool with a 3+ or 6+ certificate still waits until that age.
- **After updating from 1.0.144**, a grown-up's Home shows **Set up kids profiles** once: the year of birth and Live TV channels for each child, behind the parent PIN (or **Later**). Until a year of birth is set, a kids profile shows a lock.
- Relay saves learned certificates with each title. When it learns a stricter certificate, the stricter age applies. If a title is refused anyway, a message says why (for example *no age rating, and not approved by a parent*) and the reason is in the log.
- **Titles without a certificate stay hidden until a parent approves them** (fail-closed): Settings → Profiles & parental controls → **Approve titles for …** (parent PIN). Approve a whole children's category at once, or single titles with **Find a title** (each shows the age its name and category suggest). Unfamiliar certificate codes require single-title approval. A title approved on its own shows even if its name has a blocked word; titles in an approved category don't.
- **Horror, adult, crime and gore** words or genres never pass, at any age.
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

- **Backup servers** are tried automatically, both for browsing and during playback. A server that fails is tried last for the next 10 minutes, and while other servers are left to try Relay gives each 5 seconds to connect instead of 15. Servers marked for use with a VPN go first while one is on, the others while it is off.
- **Several versions of a channel** (HD, FHD, HEVC, backup) show as one entry. Your chosen version plays first, otherwise the best quality. If it fails to start, or keeps stalling, Relay switches to the next version on its own. **Versions** in the channel panel lists them all and lets you pick the main one.
- **Stalled streams:** live TV reconnects after 20 seconds of buffering and movies after 30, resuming at the same position. After three tries a channel shows **Retry** and **Next channel** instead of buffering forever.
- **When something fails**, the player says why in plain words after checking your account: login rejected, subscription expired, all your connections in use, the server refusing the stream, or a format the TV can't decode.
- **Pause & rewind** records MPEG-TS channels only; HLS channels play directly, and a `.ts` address that returns an HLS playlist is played as HLS automatically. If a channel doesn't work with the buffer, Relay plays it directly instead.
- **Library refresh** happens once your lists are six hours old, including while Relay stays open. A refresh is checked before it replaces anything: an error page, a cut-off list, or a sudden empty list is rejected and your saved library is kept.

</details>

<details>
<summary><b>Backups and the phone companion</b></summary>

A backup holds profiles, favourites, history, channel groups and renames, sort choices, per-series audio and subtitle choices, reminders and settings. Standard exports exclude API keys and add-on links. With Android 8 or later, enable **Include API keys and add-on credentials** and set a password to include selected keys or links in an encrypted file. Login passwords, PINs and sync credentials are excluded from both formats.

A restore validates the whole file before replacing your data. A damaged backup, including an invalid avatar colour, or a backup from a newer Relay shows an error. A successful restore replaces those items on the device. Export a backup first if you might want the current setup back. PINs already set on the device are kept, and Relay lists any profiles that need a PIN set again. Backups from older versions still restore, without their PINs.

**Restoring while sync is on:** Relay asks first, because the restored items count as changes made on this screen and spread to your other screens. To restore on this screen only, stop syncing on it first, restore, and join again afterwards. Before the first sync and before a merged file from your other screens is applied, Relay saves a safety copy of this screen's data (the last three are kept), so a sync that does something unexpected can be undone by restoring that copy.

Treat backups as personal because they include viewing history. Phone companion backups omit the external guide address because it can contain a provider login.

Open **Settings → Backup & phone → Phone companion** to manage the library, remove add-ons, download logs, or transfer a backup from a phone on the same Wi-Fi. A restore needs confirmation on the TV. The page closes with the TV dialog. To save credentials on your phone, choose **Prepare encrypted backup** on the TV, then download the prepared file from the phone page. Enter the password on the TV when restoring an encrypted backup. The page is plain HTTP on your home network and only answers while the QR code is on the TV screen; it serves up to eight requests at once and drops a connection that doesn't send its request within 3 seconds.

Both the phone companion page and the Play on TV receiver answer only requests addressed to the TV's own address and port, and reject cross-site browser posts, so a web page open on another device can't reach them.

</details>

<details>
<summary><b>Guide search, start over and the home screen</b></summary>

- **Search** shows an *On TV* row: programmes on now (OK to watch) and later (OK sets a reminder). By default it covers channels whose guide Relay has already loaded. **Search the whole TV guide** downloads your provider's full guide for your languages and favourite channels (up to 1,500) every 12 hours. An external XMLTV guide, if set, is searched instead.
- **Start over** in the channel panel plays the current programme from its beginning on channels with catch-up.
- **How Watch next chooses:** it starts from the films you finished, the series you finished an episode of, and your My list, most recent first. With a TMDB key it asks TMDB for recommendations for the last five of them (kept for a week) and keeps only titles your provider has, matched by TMDB number or by title and year. Without a key it ranks your library by the same type (Sports, Kids, Documentary and so on), category, language and years, then rating and how recently it was added. With an MDBList key, saved scores nudge the order: up for Rotten Tomatoes 80% or more (or IMDb 7.5 or more), down below 40%. It never offers anything this profile has watched or started (in any copy), anything a kids profile's age or hidden category rules out, or anything marked Not interested. Titles you rated **Not for me** sink in the list and ones you rated **I like this** or **Love this** rise. Each profile has its own; "Not interested" and Up next choices sync between screens. Nothing about it leaves the screen except the TMDB question, which carries only TMDB's number for the title.
- **Continue watching on the home screen** (Google TV and Android TV): movies and episodes you're partway through appear on the TV's own home screen. Choosing one opens Relay and resumes it on the same profile. Kids profiles and adult categories never appear there.

</details>

## Sync between screens

Optional. With sync on, every TV and phone you have shows the same profiles, favourites, Continue watching, kids' viewing time and shared settings. Stop a film on one screen and the next one offers to resume it. Nothing is on until you set it up, and a screen that is offline just carries on by itself and catches up later.

Relay does not run a server for this. The data lives in **one encrypted file in a private GitHub repository of your own**. Each screen reads and writes that file with a token that can reach only that repository. The file is encrypted on the screen before it leaves (AES-256-GCM), with a household key that stays on your screens and never goes to GitHub, so GitHub holds a file it cannot read.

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

If Relay shows **Sync paused** because it was set up with the app repository, your saved profiles, favourites and history are still on this screen. The household migration is complete for this project. Use these steps if you recover an older backup or still have a screen pointing at the app repository.

1. Export a backup from the screen with the latest viewing history and favourites.
2. On GitHub, delete the old sync token straight away (the one that can write to the app repository). Screens stop syncing; nothing on them is lost.
3. On each screen, go to **Settings → Account & sync → Stop syncing on this screen**, and update Relay.
4. Create a separate private sync repository and a fresh token scoped only to that repository. Turn sync on using the backed-up screen as the first screen.
5. Join the other screens. Check that a favourite and a movie resume position reach a second screen.

</details>

**Turn it on (first screen):** Settings → Account & sync → **Turn on sync** (parent PIN if you have one). Enter the repository as `your-name/relay-sync` and the token in the Relay dialog, then choose **Save**. Relay checks that the repository is private and that the token can write to it, makes the household key, and does the first sync. The window closes when it is on, and Settings shows the status and the list of screens.

**Add another screen:**

1. On the new screen open Settings → Account & sync → **Join sync from another screen**. On a fresh install the sign-in page has **I already use Relay on another screen** instead; a screen that joins signs in by itself.
2. On a screen that already syncs open Settings → Account & sync → **Add a screen** and choose the waiting screen from the list.
3. Both screens now show the same six digits. If they match, press **Yes, they match** on the first screen, then **Join** on the new one. If they differ, press **No** and stop: someone else on your network is getting in the way. The details sent between the screens are sealed with a key worked out from the two screens' own keys, so nothing useful travels in the clear.

The new screen keeps a safety copy of what it had before it joins, then brings its favourites and history together with the others'.

If the screens cannot discover each other, copy the pairing link on the screen that already syncs. If you can get the link into the receiving device's clipboard, choose **Paste pairing link on this device** there, then confirm **Join**. Keep the link private because it grants access to your household sync.

<details>
<summary><b>What is shared and what stays on each screen</b></summary>

| Shared | Combined how |
|---|---|
| Watch history and positions, per profile | The later entry for each title wins. Removing a card on one screen doesn't come back from another |
| Favourites, per profile | Each add or remove counts separately; the later one wins |
| Watched marks and thumbs, per profile | One item per title or episode; the later change wins |
| Profiles: name, colour, kids flag and year of birth, limits, languages, Home rows, **profile PINs and the parent PIN** | The later change wins, per profile. A deleted profile stays deleted |
| A kids profile's year of birth, approved titles and allowed Live TV channels | Kept as one item per profile (since 1.0.188); the later change wins, and a screen still on 1.0.144 can't erase it |
| Kids' viewing time today, and "Allow 30 more minutes" | Added up across screens, so 60 minutes a day means 60 minutes in the whole house |
| Your provider login | The later change wins. Changing servers on one screen reloads the library on the others |
| Audio and subtitle languages, language order and Home languages, hidden and pinned categories, show each channel once, guide address and offset, search the whole guide, scores on posters, hide adult titles, Continue watching on the TV home screen, play next episode, jump sizes, "Are you still watching?" and whether setup is done | The later change wins, one setting at a time. Changing the audio language on one screen and the hidden categories on another keeps both |
| Channel groups, renames, chosen channel versions, sort choices, audio and subtitle choice per series, reminders | The later change wins, per item |

| Stays on each screen | Why |
|---|---|
| Lip-sync, refresh-rate matching, audio output, night mode, volume boost, Dolby Vision, hardware tunneling, stream info, subtitle size, colour and background, theme, keyboard, pause buffer, start screen, start on last channel, sleep timer, live stream format, user agent, update channel, anonymous usage stats, detailed logs | They depend on the TV and the screen |
| API keys and add-on links in the prerelease | Use phone setup or an encrypted backup to transfer selected settings |
| The playlist itself, images, logs, last channel, scroll positions | Each screen downloads and keeps its own |
| Downloads: the files, the queue and where they are saved | They live on one device's storage |

Two households never mix: the file is tied to the provider account, and a screen signed in to a different account refuses to merge and says so.

</details>

<details>
<summary><b>How and when it runs</b></summary>

- The current prerelease checks for household changes about once a minute while open. Pause or exit playback to queue your progress. **Sync now** is available in Settings → Account & sync. An update may wait for an active sync, a library refresh, or network recovery. Stable 2.0.267 checks every ten minutes.
- Relay writes only when something changed, and an idle screen touches the file about once every six hours to show it is still there.
- Two screens changing different things at the same time both win. Two screens changing the same thing: the later change wins, and screens' clocks are compared safely, so a TV whose clock is slow or fast can't win or lose for ever.
- Playback position reaches the other screens when the player closes, not every few seconds.
- **Offline:** nothing breaks. Each screen keeps its own copy, retries after 1, 5 and then 15 minutes, and merges when the network is back. Both screens' changes survive.
- Sync never blocks playback or start-up, and it waits while a slow TV is still reading its library.
- Every change is a commit in your repository, so its history slowly grows (a few kilobytes per change). If you ever want a clean start: stop syncing on every screen, delete the repository, make a new one and a new token, turn sync on from one screen and join the others.

</details>

<details>
<summary><b>Removing a screen, a lost screen, a new token, stopping</b></summary>

- **Remove a screen** (Settings → Account & sync) only takes it off the list. A screen that still has the key puts itself back the next time it syncs.
- **A lost or sold screen:** on a screen you still have, choose **New household key**. The file is sealed again, and a screen with the old key can no longer open it. Because the old token can still change the file even though it can't read it, also make a new GitHub token (as above) and delete the old one in GitHub. Paste the new token on this screen: Settings → Account & sync → **Replace GitHub token**. Then, on each of your other screens, choose **Join again from another screen** (it appears once the status says the key or token no longer works) and add it from this one; the new token travels with the pairing.
- **The token expired or was removed:** the status says *The sync token was refused*. Make a new token as above and enter it in Settings → Account & sync → **Replace GitHub token**. The token is kept on each screen, not in the shared file, so every screen needs it; the quick way is **Join again from another screen** on the others.
- **Stop syncing on this screen** keeps everything on it, forgets the repository, token and key, and takes it off the list. The others keep going. Signing out on a screen that syncs stops sync there too, because the login would otherwise come back from the other screens.
- The token and key are kept in Relay's private storage on each screen, and are removed from every log line. They aren't in backups.

</details>

## Play on TV

On a phone, **Play on TV** starts what you're watching on one of your TVs instead: a live channel, a film or an episode at the same minute (with the next episodes queued after it), or a catch-up show or a programme you started with **Start over**, also at the same minute. The phone then stops, so your provider sees one connection, not two.

- **Where:** the **Play on TV** button at the top of the player (tap the video to show it), on a film's page, on a series page (it sends the episode in the Continue button), and in a Live TV channel's panel. **Hold** an episode card on a series page, or a programme in a channel's Catch-up list, to send that one instead.
- **What it needs:** the phone and the TV both use sync (they're in the same household), they're on the same Wi-Fi, and **Relay is open on the TV**, on any screen. Relay can't start itself on a TV that is off or showing another app.
- **What travels:** only which channel, film, episode or recorded programme to play and where to start, sealed with a key worked out from your household's sync key. No stream address, login or password leaves the phone. The TV plays the item from its own library with its own player, so pause and rewind, backup servers and channel versions all work as usual.
- **Profiles:** the TV plays on the profile open on the TV. A kids profile on the TV refuses anything it couldn't open itself, and so does a profile that has reached its viewing time or bedtime. If the TV is on the profile picker, pick a profile there first.
- **Other households:** a TV only accepts requests sealed with its own household's key, so a friend's phone, or anything else on your Wi-Fi, can't start things on your TVs.

## Sharing Relay with someone else

You can give the APK to a friend or relative. Nothing of yours is in it: no login, no key, no token, and no sync details. What they get is the same app you downloaded from Releases.

- **Their own provider account.** They sign in with their own server, user name and password. Relay does not copy your login to anyone.
- **Their own sync, if they want it.** Sync lives in a private GitHub repository chosen by whoever turns it on, with a token and a household key made on their screens. Your sync and theirs share nothing: different repository, different token, different key. They follow *Sync between screens* with a repository of their own.
- **Never join their screens to yours.** Adding a screen from one of your screens (matching six digits, or a pairing link) gives it your repository, token and key, and it then reads and writes your history. Pair only your own screens.
- **Updates.** The app updates itself from this repository's Releases, so a shared copy follows the builds you publish. If you would rather it didn't, they can switch to a build from their own copy of the repository.
- **A shared provider login.** Sync refuses to merge two screens that are signed in to different provider user names, but it cannot tell two people apart who use the *same* login. Don't share one login between households that sync.

## Optional extras

<details>
<summary><b>Lists in Movies and Series</b></summary>

Movies and Series show these as rows, and under **Browse all categories**, when Relay could fill them from what your provider has:

| From | Lists | Needs |
|---|---|---|
| MDBList | Your lists and lists you imported (up to five) | An MDBList key; each refresh uses about seven of the 900 daily requests |
| TMDB | Trending this week, Top rated, Kids and family | A TMDB key |

Each title is matched to your library by its TMDB number, or by title and year, and the copy in your first language is shown. A list keeps its own order and follows the profile's rules: kids ages, hidden categories and adult categories. Lists with nothing your provider has are left out. Answers are kept for 12 hours.

</details>

<details>
<summary><b>TorBox and add-ons: better copies of your films and series</b></summary>

With a [TorBox](https://torbox.app) account, films and series that are **already in your IPTV library** can also play from better copies: 4K, HDR or Dolby Vision, better sound. Without one, nothing changes: Relay plays your IPTV copies as always.

- **Set up** under Settings → Library & guide → **TorBox and add-ons (optional)** (parent PIN): **Sign in to TorBox** shows a code and a QR code to approve on your phone; nothing to type. One TorBox account per household, shared by sync.
- **Adding add-ons:** **Add add-on** in Relay accepts typing or pasting from the device clipboard. Each add-on has its own **Remove** action. Pasting an add-on's setup page instead of its install link, or a metadata-only add-on, is refused with a note on what to copy instead.
- **AIOStreams and Duck-Tools:** the Relay dialog has buttons that open their setup pages. Set one up with your TorBox key there, then paste its **Install / Manifest** link (ending in `manifest.json`). These are third-party services, not part of Relay or TorBox.
- **Copy TorBox key** (on the TV only) is there so you can paste your key into such a setup page. It goes to the clipboard, which other apps can read, and is cleared after 60 seconds; the log notes the copy, without the key. The phone page never sends the key out.
- **Import from Stremio** copies the stream add-ons from your Stremio account (handy after Duck-Tools QuickStart). Sign in with your Stremio email and password, or paste an authKey (for Google or Apple Stremio logins), on the TV. Relay signs in to Stremio once, reads the add-on list, and signs out again; your Stremio details are never saved, synced or logged. It isn't on the phone page, which runs over plain HTTP on your Wi-Fi.
- **Import from Nuvio** copies your enabled stream add-ons from an official Nuvio account (`api.nuvio.tv`). If your account has multiple unlocked profiles with different add-ons, Relay lets you choose which profile to import (PIN-locked profiles are skipped), attempts to sign out only its temporary session (`scope=local`, leaving your Nuvio TV and phone apps signed in), and never saves your Nuvio email, password, or token.
- **Where copies come from:**
  - **Your own TorBox downloads** (torrents, Usenet and web downloads), matched to the library title by its words in order and the year. A library name in another language (Bengali, Hindi, a dubbed title) is also tried with TMDB's English and original titles.
  - **Stremio-style add-ons you add yourself.** TorBox can't search for new copies on its own (it has no search for apps, and its own Stremio add-on was switched off in May 2026). With only a TorBox key, Relay finds only what is already in your TorBox account. To find copies you don't have yet, add an add-on that works with TorBox, set up with your TorBox key on the add-on's own page (for example AIOStreams or Duck-Tools, see above). Relay ships no add-on addresses of its own.
  - Each add-on's copies appear as soon as it answers, so one slow add-on doesn't hold the list back. An add-on that fails or times out is asked again next time, not remembered as "nothing found". Copies an add-on marks as not yet cached on TorBox show **Download first** and open through **Open anyway**, falling back to IPTV.
  - Add-on addresses can hold your account key, so Relay never shows them in full, never logs them and never puts them in backups.
- **IMDb numbers:** add-ons are asked by a title's IMDb number, which comes from TMDB. When TMDB has none (no sure TMDB match, or no TMDB key) and you have an add-on, Relay asks Cinemeta, Stremio's public catalogue of titles, by title. It accepts only an exactly matching title with the same year, so a film with a common name isn't confused with another. Cinemeta then sees that title's name, and nothing else.
- **Test sources** in the TorBox dialog checks your TorBox key and plan, that your TorBox downloads can be searched, and each add-on, with the time each took. Each add-on is also asked for one well-known test title (a film, or a series' first episode) and the line says how many copies came back, ready and uncached. Nothing is added to TorBox.
- **What was searched:** under the legend, the list says what Relay looked in ("your IPTV and your TorBox downloads"), or which place didn't answer. With detailed logging on, the log has one line per title: how many copies came from each place, TorBox's cache answer and any TorBox error code.
- **On a film or series page:** **Play** starts your IPTV copy straight away when it is the best one. When a better copy exists, Play opens **Choose a source**: every copy, highest resolution first. Each row has a coloured dot, the copy's badges, the **source** it comes from (IPTV, Torrentio, PenguPlay, My TorBox ...), its size and an **i**. The dot means:
  - **Ready** (green): plays at once. TorBox confirmed it is cached, it is already in your TorBox, the add-on marked it cached (`[TB+]`, `⚡`, "Instant"), or it is your own IPTV copy.
  - **Download first** (amber): the service has to download it first. TorBox said it doesn't have it, or the add-on marked it so (`[TB download]`, `⏳`, "Uncached").
  - **Unverified** (grey): the add-on didn't say (a bare `[TB]` says nothing either), or TorBox couldn't be asked just then. It plays directly and may take a moment; if it fails, the next copy, then IPTV.
  - **The legends at the top are filters.** One row for the colours and one for the sources, each with a count. Press one to see only those copies, press it again to see all; a colour and a source can be combined. The list resets when it opens again.
  - **TorBox only judges TorBox copies.** When a link names its torrent (Torrentio and MediaFusion links do) and it is a TorBox link, Relay asks TorBox itself and TorBox's answer wins over the add-on's mark. A Real-Debrid, AllDebrid, Premiumize or Debrid-Link copy keeps its add-on's own mark, because TorBox's cache says nothing about those services. The service is shown in the copy's details.
  - **i** at the end of each row opens that copy's details (Stats for nerds before playing): the release name, where it comes from and why it has its mark, video (resolution, HDR or Dolby Vision profile, codec, remux), audio (format, channels, Atmos), languages, size and average bitrate, whether it fits your measured connection, and whether this TV can play it (and why not). Never the link itself.
  - A copy your TV may not play (for example Dolby Vision profile 5 on a TV without Dolby Vision) says so and goes last. **Sources** on the page opens the same list any time. With detailed logging on, the log has one line per add-on copy: its name, the mark and the reason.
- **Download first** torrent copies are added to TorBox only after you confirm; they use your TorBox downloads and its hourly limit of 60 new downloads.
- **If a copy can't be fetched** (it dropped out of TorBox's cache, a TorBox limit was reached, or the right file isn't in it), Relay tries the next ready copy no better than it (up to three in all), then your IPTV copy. A message says which limit was hit: downloads all busy, daily or monthly limit, too large for the plan.
- **If a copy fails** while playing, Relay switches to your IPTV copy at the same place. History, Continue watching, kids rules and Play on TV always use the library title, never the TorBox link.
- **Kids profiles** see other copies only for titles they may open (the same certificate and approval rules as IPTV); for anything else Relay doesn't even look.
- Links from TorBox are fetched just before playing and kept in memory only. Relay never uses TorBox's permanent links (they contain your key), and never adds anything to your TorBox account until you choose a copy.
- **In a season pack** Relay picks the episode by file name, then by the exact file size the add-on gives, then by SxxEyy; it never trusts the add-on's file number, because TorBox lists files alphabetically. When none of these finds the episode, it says so instead of playing the wrong one.
- Each copy shows its audio languages when the release name gives them (ENG, HIN, BEN, TAM, MULTI…).
- Not yet: the next episode plays from IPTV even when the current one came from TorBox, and TorBox's transcoding (Pro) isn't used.

</details>

<details>
<summary><b>Ratings, and watched marks and thumbs for MDBList</b></summary>

Settings → Library & guide → Ratings and MDBList sync. Add a free MDBList key (mdblist.com: sign in, then Preferences → API). Enter the key in the MDBList API key dialog on the device. Relay reports whether the key works.

**The ratings row.** Film and series pages show every score MDBList has for the title, each with its logo and the score as that site writes it: IMDb 7.4, TMDB 75%, Trakt 75%, Letterboxd 3.7, Rotten Tomatoes critics (a tomato, or a splat below 60%) and audience (popcorn), Metacritic 79, and Metacritic users, Roger Ebert and MyAnimeList where MDBList has them as small lettered chips. Only sources that have a score appear. The Home picture shows IMDb and Rotten Tomatoes. Without an MDBList key the row shows TMDB's score (from your TMDB key) so pages are not empty. Relay's own "x.x/10" is gone. Certified Fresh and Verified Hot are not in MDBList's data, so they are not shown.

- Lookups happen only when you open a title, after the page appears, and never delay Play.
- Scores are saved and checked again after a day for this year's releases, a week for older titles, and three days for titles with no score. Scores saved by an older version are fetched once more so the other sources appear.
- The free key allows 1,000 requests a day. Relay stops at 900 and shows saved scores until the next day. Sending marks to MDBList counts against the same budget.
- **Scores on posters** (on by default) shows the Rotten Tomatoes critics score on posters of titles you've already opened. It never makes extra lookups.
- Titles are matched by their TMDB ID. Without one, Relay searches by title and year and shows a score only when there's exactly one match.

**Watched and thumbs.** They are kept per profile and shared between your screens like favourites. With an MDBList key, **Send watched and thumbs to MDBList** (Settings, below the key) picks one grown-up profile whose marks go to your MDBList account, so a household's viewing doesn't mix in one account; **Off** stops it, and a kids profile never sends anything. What is sent is only the TMDB number, the time and, for a thumb, the number 3 (Not for me), 8 (I like this) or 10 (Love this). Changes are sent a few seconds later in one batch and tried again if the connection fails; a change made offline goes when Relay next starts. Turning sharing off, changing the sharing profile, or replacing the key clears pending sends for the previous selection. Local marks and ratings are kept. Taking a thumb back removes the rating from MDBList. Marks from MDBList are not read back into Relay.

</details>

<details>
<summary><b>Downloads</b></summary>

Settings → Library & guide → Downloads.

- **A TV saves downloads only to external storage:** a USB drive or SD card Android gives Relay a folder on, or a **network folder** chosen with **Choose a folder for downloads** (Android's folder picker; a file-manager app that shows your NAS makes it appear there). Never the TV's own small storage. With nothing connected the **Download** button stays, and says to connect a drive, with a button to this setting; nothing is queued. A phone may also use its own storage. Select **Where downloads are saved** to switch drive; it shows the free space (not known for a network folder). The folder is chosen here once, not per download; a drive's folder is inside Relay's own, so no storage permission is needed.
- **If the drive is unplugged,** its downloads show **Drive not connected** and carry on when it is back; a finished one can't be played until then. Playing such a title uses your IPTV copy. Entries from 1.0.221 or earlier appear under **Previous downloads** for adult profiles. **Forget entry** removes the entry and leaves its file in place. Download again to restore in-app offline playback.
- **Network folders:** free space can't be checked, and a pause resumes when the share supports append and the provider verifies the same file. Relay restarts from the beginning when it cannot safely resume. Keep room for a temporary copy while a download moves into its final filename.
- **Pause downloads while watching** (on): a download holds still while a film or channel plays and carries on afterwards. **Download on Wi-Fi only**: waits while the connection is metered, for phones on mobile data. **Delete a download after I've watched it** (off; the completed local copy goes after you leave the player).
- Downloads run **one at a time**, because IPTV providers limit how many connections an account may use. They carry on in the background with a notification, pick up where they stopped after a dropped connection or a restart, and are refused up front when the drive hasn't room (they keep 100 MB free).
- Files are named `Relay/Movies/Title (Year).mkv` and `Relay/Series/Show/Season 01/S01E02 Title.mkv` inside the chosen folder.
- **Downloads** in the sidebar (More on a phone) lists them with progress; OK plays a finished one, and downloaded episodes of the same show play on in order. Playing a title from its page uses the downloaded file first, so it works offline.
- What is saved is the library's own copy from your provider. Links to the provider carry your login, so they are built when a download starts and never written down or logged. Copies from TorBox and add-ons can't be downloaded yet.
- Kids profiles can't start downloads and see only downloads of titles they may open. Downloads belong to the IPTV account and device where they were made. Switch back to that account to use its queue and files. Downloads are not synced or backed up.
- Android 15 limits how long this kind of background service may run in a day; when the limit is reached, downloads wait and carry on the next time Relay is opened.

</details>

<details>
<summary><b>TMDB artwork and details</b></summary>

Settings → Library & guide → TMDB API key. Enter the key on the device. A free key from themoviedb.org (Settings → API) adds better backdrops, ratings, age certifications, genres, clickable cast filmographies (showing matching movies and series in your library) and trailers to movie and series pages, a full summary where the provider's is cut short, and background language/dubbed classification. Without it, Relay uses your provider's own information. Either the 32-character "API Key" or the longer "API Read Access Token" works, and spaces, quotes or a leading `api_key=` in what you paste are ignored.

</details>

## Troubleshooting

**Logs & diagnostic reports:** Settings → About & diagnostics. Each start also records why the previous run ended (Android's own reason: low memory, a crash in native code, not responding), since a process Android closes leaves no crash report of its own. Important lines (library loads with timings, downloads, errors, playback problems, and the screen freezing) are always saved, so they survive a force-close. **Save detailed logs** adds every detail line for 24 hours, then turns itself off; disk use is capped at about 1 MB. Usernames, passwords, tokens and API keys are removed from every line. Shared logs start with the device's memory and processor, the library size and the main settings.

When a telemetry worker is configured in a build (`RELAY_TELEMETRY_URL`), **Send diagnostic report** uploads the scrubbed log bundle (capped at 256 KB) directly over HTTPS and returns a short 6-character code (such as `#K7P2M9`) — and on non-kids profiles, if the app closed unexpectedly last time, a one-tap prompt offers to send the crash report on the next launch. Your provider login, tokens, API keys, and **provider and external guide server hostnames** are automatically stripped before anything leaves the screen. You can also turn **Share anonymous usage stats** on or off under **Privacy & usage**; when on, it counts only a random screen ID, Relay version, TV/phone model, daily watch minutes, and crash counts — never logins, server addresses, IP addresses, or which channels or titles you watch.

To get the logs off a **TV**, open the phone companion (Settings → Backup & phone), scan the QR code and press **Download logs** on the phone. **Share logs** works directly on phones. With adb: `adb pull /sdcard/Android/data/dev.relay.tv/files/logs/`.

**Refreshing the playlist:** on a TV the sidebar shows a spinner, and *Loading N%* when you open it, and Settings → Account & sync shows the step (downloading, checking, preparing). The percentage is based on how big each list was last time, so the very first download shows megabytes instead. A manual refresh keeps going when you switch tabs. If the refresh is interrupted or fails, Relay continues to show its last complete library. Use **Refresh channels and library** to try again.

**Slow to start with a VPN on (or off):** Settings → Account & sync lists your servers. Each should say whether it is for use with a VPN, and the VPN line should match how the device connects. Press a server to change its mark. The log's header lists the servers too.

**Saved copy of the library:** Relay keeps a ready-to-use copy of your prepared library next to the downloaded lists, so after a restart or an update the channels appear in seconds instead of about a minute. It is written a few seconds after the library is prepared from a download or refresh, and it is ignored (and rewritten) whenever anything about it looks wrong, for example after some updates, so the first start after those takes the long way once. Settings → Account & sync → Refresh channels and library rewrites the saved copy. The logs from Settings → About & diagnostics say at the top whether it was used and, if not, why.

**Updates stopped arriving:** Settings → About & diagnostics (or **Update** at the bottom of the sidebar on a TV, or in the bottom bar on a phone) shows why. **Update channel** lets each screen stay on **Stable only** (the default) or opt in to **Stable and beta pre-releases**. GitHub limits how often an unnamed visitor may ask (60 an hour per network), so several screens on one network checking at once can be told to wait; it clears by itself. If the repository is private, sign in to GitHub, download the latest APK, and install it over your existing copy. See [update access](#update-access).

**Sync status** (Settings → Account & sync): *Sync paused* means this screen still points at the app repository. Follow the [household migration steps](#sync-between-screens). *In sync, N minutes ago* is normal. *Waiting for the network* means the last try couldn't reach GitHub; it retries by itself. *The sync token was refused* or *can't be found with this token*: the token expired, was removed, or doesn't cover the repository; make a new one (Contents: read and write) and enter it in Settings → Account & sync → **Replace GitHub token**. *This screen's sync key doesn't open the file*: the household key was changed; choose **Join again from another screen**. *This screen is signed in to a different provider account*: sync is for one account; sign in with the same one or stop syncing here. *Update Relay on this screen to keep syncing*: another screen has a newer Relay that writes a newer file format; install the update. A message about the repository being public or the token being unable to write appears when sync is turned on; fix the repository or token and try again.

**Phones and TVs:** Relay decides once, when it starts, whether the device is a recent phone (six or more processor cores, plenty of memory, not a TV) or anything else. A recent phone reads more of the library at once, waits less before loading guide text and searching, and fades posters in; a TV keeps the gentler settings it has always had. Buttons are thumb-sized on touch screens only. The first lines of the logs say which was chosen (*Device tier: fast* or *standard*) and the numbers in force.

**Play on TV says no TV was found:** open Relay on the TV (any screen), check the phone and the TV are on the same Wi-Fi (some guest and mesh networks keep devices apart), and that both show sync turned on in Settings → Account & sync.

**No sound or a black picture after a playback change:** turn **Hardware tunneling** off, set **Audio output** back to *Automatic*, or set **Dolby Vision** to *Play as HDR10* (Settings → Playback & subtitles → Advanced playback). Night mode and volume boost work only when Relay decodes the sound itself, not when it goes straight to a sound bar.

**A channel won't play:** try Settings → Playback & subtitles → Advanced playback → Live stream format (MPEG-TS or HLS). If a provider returns an HLS playlist from an MPEG-TS address, Relay plays it as HLS. Pause and rewind uses the MPEG-TS buffer on compatible channels.

## Maintaining Relay

<details>
<summary><b>Signing key</b></summary>

Android installs an update only if it's signed with the same key as the installed app. The key lives in GitHub Secrets, never in the repo. In **Settings → Secrets and variables → Actions**, add:

| Secret | Value |
|---|---|
| `RELAY_KEYSTORE_B64` | The base64 text of `relay-release.jks` |
| `RELAY_KEYSTORE_PASSWORD` | The keystore password |

Every build checks that the APK is signed with this exact key and fails otherwise.

> [!WARNING]
> Keep a copy of the `.jks` file and its password somewhere safe. Losing them means uninstalling and reinstalling Relay on every device.

</details>

<details id="update-access">
<summary><b>Update access for public and private repositories</b></summary>

The standard release uses GitHub's public Releases endpoint. When the app repository is **public**, open **Settings → About & diagnostics → Check for app updates** (no token is needed). When a fork of the repository is **private**, either download the latest APK from Releases and install it over the existing app, or build with `RELAY_UPDATE_REPO` and a fine-grained `RELAY_UPDATE_TOKEN` (`Contents: Read` on that repository only). Android keeps your data when the APK has the same signing key. Household sync uses its own private repository in either case.

</details>

<details>
<summary><b>Optional anonymous usage & log-upload worker</b></summary>

Relay keeps zero secrets in its public APK. If you want anonymous active-screen / watch-time rollups and one-click crash/log uploads with short `#CODE` IDs, deploy [the Cloudflare Worker](tools/telemetry-worker/README.md) on Cloudflare's free tier and set the GitHub Actions repository variable `RELAY_TELEMETRY_URL` (`Settings → Secrets and variables → Actions → Variables`). Your dashboard password (`OWNER_TOKEN`) and optional private GitHub Issue token live strictly inside Cloudflare Worker secrets.

</details>

<details>
<summary><b>Builds and releases</b></summary>

Every push to `main` that changes the app builds it in GitHub Actions and publishes it as release `v1.0.N`. Changes that touch only documentation or tools (any `.md` file, `docs/`, `tools/`) don't make a release. So **a push to `main` publishes a stable release** (marked Latest), while **Run workflow** with **Publish as a GitHub pre-release** ticked publishes a pre-release from any branch. You can also use **Run workflow** in the Actions tab: a run on a feature branch produces a downloadable build artifact, and ticking **Publish as a GitHub pre-release** publishes it as a GitHub Pre-release without notifying **Stable only** users. A run on `main` publishes a full release.

The release pipeline in `.github/workflows/build.yml` uses three jobs (plus two optional manual jobs for gallery screenshots and benchmarks):

| Job | Can write to the repository | Has the signing key | Does |
|---|---|---|---|
| **build** | No | Only until the APK is signed, then deleted | Unit tests, lint, the signed APK, its signature check and SHA-256 |
| **device-check** | No | No | Installs that exact APK on an emulator (below) |
| **publish** (`main` or pre-release) | Yes | No | Checks the APK is byte for byte the one built and signed with the Relay key, then makes the release |

So the emulator and the test scripts never run where the signing key or a write token is. Every action the workflow uses is pinned to an exact commit, with its version in a comment beside it; update both together.

Before anything is published, the build runs the unit tests and lint. A failing test, or a lint issue that would crash on a device (such as an Android call newer than the TV supports), stops the build. The emulator runs the profile, sync, playback and guide regressions against a synthetic provider. It also checks that the signed, shrunk APK starts from a fresh install and upgrades v1.0.144, v1.0.178, v1.0.188, v1.0.221, v1.0.235, v1.0.242 and v1.0.243 in place with a saved profile, kids approvals, favourite, history, resume position and settings intact. Test and lint reports are attached to each run as `reports-1.0.N`.

To refresh the README gallery, start **Actions → Build APK → Run workflow** on a feature branch and select **Capture the README gallery on Android TV and phone emulators**. The gallery jobs run the screenshot test against the fake provider and attach the JPEGs as **gallery-tv** and **gallery-phone**.

A **benchmark** job can run beside the build. It costs about as many GitHub Actions minutes as the build itself, so releases skip it; start it by hand under Actions → Build APK → Run workflow with **Also run the benchmark** ticked. In it, a benchmark variant of the app (`assembleBenchmark`, never published, and the build fails if the release APK contains any of it) is driven on an emulator against a made-up provider (`tools/fake-provider`, 12,000 channels, 40,000 movies, 8,000 series) by `tools/bench/bench.sh`. The job log ends with frame times per screen, list build times, time to first picture, playback stall and buffer-cap counts and three within-run memory snapshots (after playback, after Movies, and at the end), and a cold-start comparison of the saved library copy against the provider's JSON. The run covers Home, Live TV, a live channel, the Movies and Series grids, the guide grid, Search, and touch flings. These numbers are for comparing one build with another and spotting a regression. They are not how fast a TV is: the emulator runs on a shared build server with a software renderer, and a TV's processor is slower in different ways. The job never blocks or delays a release, and a release does not wait for one. To see the same numbers from a real device, turn on **Save detailed logs** under About & diagnostics for a day, use the app as usual, then share the logs: frame timing, list build times and time to first picture are in them.

To build locally (JDK 17 and the Android SDK):

```
./gradlew :app:testReleaseUnitTest
./gradlew :app:lintRelease
./gradlew :app:assembleRelease
```

Without the release key (the `RELAY_KEYSTORE_PATH` and `RELAY_KEYSTORE_PASSWORD` environment variables, or a local `signing.properties`), a local build is signed with a debug key and can't update an installed copy of Relay.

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
  data/             Xtream client with server failover (order by VPN, skip
                    servers that just failed), catalog, local store,
                    backups, restrictions, languages, content-type chips,
                    channel versions, a saved copy of the prepared library for
                    fast start-up, kids limits & age ratings, TMDB and Rotten Tomatoes,
                    background language/age enrichment (MetadataEnricher),
                    trailers and which app opens them, mergeable records and
                    encryption for sync, Watch next rules (Up next, title
                    versions, recommendations, dismissals) and a 7-day TMDB cache
  ui/               Compose screens for TV and phone: the sidebar and phone bar
                    (NavShell), the Home hero, Movies/Series rows with See all and
                    Browse all categories, the slim Live TV top row with
                    Filters ▾, My list, detail pages, cast filmographies
                    (PersonDetail), and Suggestions feeding Watch next & Kids rows
  player/           Media3 player, per-session pause-buffer recorder, stream recovery
  companion/        scoped phone companion web page, library editor, and the small
                    home-network HTTP helpers it shares with Play on TV
  sync/             sync engine, GitHub storage, pairing, status text,
                    and Play on TV (the TV's receiver and the phone's sender)
  telemetry/        opt-in anonymous usage stats and scrubbed crash/log uploads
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

Relay is one Android app (a single process) that talks to your provider, a few optional services and your other screens. It has no server of its own. The drawings below show the parts, how a stream is found and played, how screens stay in sync, and how the library gets on screen at start-up. Folder names are under `app/src/main/java/dev/relay/tv/`.

### The parts

```mermaid
flowchart TB
    PHONE(["Phone browser<br/>QR code, home Wi-Fi"])
    GTV(["Google TV home screen<br/>Continue watching"])

    subgraph APP["Relay app, one process"]
        UI["ui/<br/>Compose screens: Home, Live TV (with Guide grid),<br/>Movies, Series, Cast, Search, Settings"]
        COMP["companion/<br/>web page server for the phone"]
        WN["tv/<br/>WatchNext"]
        PLAYER["player/<br/>Media3 player, stream recovery,<br/>pause buffer"]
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
    META(["TMDB, MDBList"])
    SYNCFILE(["Encrypted sync file<br/>in a GitHub repo"])
    REL(["GitHub Releases<br/>signed APKs"])
    WORKER(["Cloudflare Worker<br/>optional stats &amp; reports"])
    SCREENS(["Other Relay screens"])

    PHONE -->|"sign-in, keys, sync, backup,<br/>library edits, logs"| COMP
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
    TEL -.->|"opt-in / manual upload"| WORKER
    WN -->|"in-progress titles"| GTV
```

| Part | What it does |
|---|---|
| `RelayApp` | Creates the shared pieces once per process: the HTTP client, `Store`, `XtreamApi`, `Catalog`, ratings, `TelemetryTracker`, the VPN watch and the sync runner; sizes the Coil image cache by device tier and trims caches by memory-pressure level (`MemoryTrim`). |
| `data/Catalog` | Holds the whole library in memory and prepares it in stages (channels first, then movies and series), so Live TV is usable before everything is ready. |
| `data/XtreamApi` | All calls to the provider, and the list of stream URLs for the player. |
| `data/Store` | Everything personal: profiles, favourites, history, settings and the login. Sync, backups and the phone page all read and write it. |
| `player/` | A separate activity around Media3, with bundled FFmpeg audio and video decoders (NextLib; after the hardware ones), the device report (`DeviceCapsProbe`: decoders, the screen's HDR types, the audio route), buffer settings (`BufferPlan`, with tier-aware byte caps), per-session pause-buffer recording and automatic HLS-over-`.ts` playback. |
| `player/PlayerChrome`, `PlayerViewModel` | Media3's control bar stays a View (`res/layout/relay_player_controls.xml`) for the remote's speed. Everything around it (the Options bar, the failure panel, the timeshift bar, Up next and the reminder) is one Compose layer drawn from `PlayerChromeState`, which `PlayerViewModel` owns. `PlayerKeys.handoff` moves focus between the two toolkits, and every panel keeps the remote inside it. |
| `sync/` | Keeps screens the same through one encrypted file; also pairing a new screen, and Play on TV: on a TV with Relay open it listens on the home network for a phone of the same household. |
| `companion/` | A scoped web server for backup transfer, library editing, add-on removal and log download. Its plain HTTP helpers (`LanHttp`) are shared with the Play on TV receiver. |
| `ui/Type`, `ui/Palette`, `ui/BrandColors` | The text scale and colours every screen uses. Screens don't write their own sizes or hex colours (`DesignTokensTest` checks); other companies' rating colours live in `BrandColors`. |
| `telemetry/` | Sends opt-in daily usage rollups and user-triggered, scrubbed crash and diagnostic log uploads to the optional Cloudflare Worker (`tools/telemetry-worker/`). |
| `update/` | Compares the installed build number with the latest GitHub Release (or pre-release, when opted in), verifies the downloaded package and signing key, and installs the APK. |
| `tv/` | Puts movies and episodes in progress on the Google TV home screen; choosing one opens Relay at `relay://resume`. |
| `lists/`, `data/CuratedLists` | Lists from MDBList and TMDB matched to the library for Movies and Series. |
| `data/BrowseRows`, `ui/Library` | The Movies and Series rows and their See all grids; rows are built off the screen thread with `buildTitleHead`, which stops early. |
| `data/KidsAge`, `data/Access` | Kids ages from the year of birth, and the one check (`Restrictions`) every list and every way into playback goes through. |

### Finding a server and playing a stream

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
    Note over A,B: Joining: screen B gets the repo, token and key from screen A,<br/>by network discovery on the home network or a pairing link
    A->>A: A favourite or watched title changes in Store
    A->>F: Read the file (encrypted, AES-256-GCM)
    A->>A: Merge item by item: the newest change wins, removals are remembered
    A->>F: Write the merged file, only if nobody else wrote meanwhile
    B->>F: Read the file on its next sync
    B->>B: Merge, then apply what it lacked to its own Store
    B->>F: Write back only if it had something the file lacked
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
    P->>P: Stop playing, so the provider sees one connection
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

Built with Jetpack Compose, Media3 ExoPlayer, NextLib's FFmpeg audio and video decoders for Media3 (GPL-3.0), OkHttp, Coil and kotlinx.serialization. The wordmark uses Space Grotesk (SIL Open Font License).

This product uses the TMDB API but is not endorsed or certified by TMDB. Ratings are provided through MDBList. The rating logos (IMDb, Rotten Tomatoes, Metacritic, Trakt, Letterboxd, TMDB) are trademarks or artwork of their owners; Relay is not affiliated with them. Where each file came from and its licence status is in [docs/THIRD-PARTY-ASSETS.md](docs/THIRD-PARTY-ASSETS.md).

Relay is for personal use and comes with no licence to redistribute.
