# Third-party logos and badges

Relay ships small pictures that belong to other people: the logos of the rating sites next to a
title's scores, and the quality badges (4K, Dolby Vision, Atmos ...) beside a stream. They are
trademarks or copyrighted artwork of their owners. Relay is not affiliated with, endorsed by or
sponsored by any of them; the pictures are used only to say where a score comes from or what a
stream contains.

Everything below sits in two folders, `app/src/main/assets/logos/` and `app/src/main/assets/badges/`.
Nothing else in the app refers to them by anything but file name, so any of them can be replaced
(or removed) in one commit without touching code. If you own one of these marks and want it taken out,
open an issue and it goes in the next build.

## Rating logos (`assets/logos/`)

| File | What it is | Where it came from | Status |
|---|---|---|---|
| `imdb.svg` | IMDb logo | Wikimedia Commons, `File:IMDB Logo 2016.svg` (<https://upload.wikimedia.org/wikipedia/commons/6/69/IMDB_Logo_2016.svg>) | Tagged public domain (text logo), marked trademarked |
| `tomato-fresh.svg` | Rotten Tomatoes, fresh tomato | Commons, `File:Rotten Tomatoes.svg` (`.../commons/5/5b/Rotten_Tomatoes.svg`) | Tagged public domain (text logo), marked trademarked |
| `tomato-rotten.svg` | Rotten Tomatoes, splat | Commons, `File:Rotten Tomatoes rotten.svg` (`.../commons/5/52/Rotten_Tomatoes_rotten.svg`) | Tagged public domain (text logo), marked trademarked |
| `popcorn-full.svg` | Rotten Tomatoes, audience popcorn | Commons, `File:Rotten Tomatoes positive audience.svg` (`.../commons/d/da/Rotten_Tomatoes_positive_audience.svg`) | Tagged public domain (text logo), marked trademarked |
| `metacritic.svg` | Metacritic | Commons, `File:Metacritic.svg` (`.../commons/2/20/Metacritic.svg`) | Tagged public domain (text logo) |
| `trakt.svg` | Trakt | Commons, `File:Trakt.tv-favicon.svg` (`.../commons/3/3d/Trakt.tv-favicon.svg`) | Tagged public domain (text logo), marked trademarked |
| `letterboxd.svg` | Letterboxd's three dots | Commons, `File:Letterboxd-Logo-H-Pos-RGB.svg` (`.../commons/b/b7/Letterboxd-Logo-H-Pos-RGB.svg`); only the SVG's view box was narrowed so just the dots show | Tagged public domain (text logo), marked trademarked |
| `tmdb.svg` | The Movie Database | Commons, `File:Tmdb.new.logo.svg` (`.../commons/8/89/Tmdb.new.logo.svg`) | Tagged CC BY-SA 4.0 on Commons; TMDB also asks apps to credit it (see below) |

Roger Ebert, Metacritic users and MyAnimeList have no logo file: they are shown as a small lettered
chip. The "spilled" popcorn for a low audience score is drawn in code (no file was available).

"Public domain (text logo)" is how Wikimedia Commons classifies logos too simple to be copyrighted
in the US. It does not remove the trademark.

**TMDB credit:** "This product uses the TMDB API but is not endorsed or certified by TMDB."

## Quality badges (`assets/badges/`)

The badge pictures are from the **player-badges** project by skoruppa
(<https://github.com/skoruppa/player-badges>), taken from its pre-built `output/player-badge.json`
(<https://raw.githubusercontent.com/skoruppa/player-badges/main/output/player-badge.json>), where the
text has already been turned into outlines so no font is needed. Files:

`1080p 1440p 480p 4k 720p 8k` (resolution), `dv hdr10p hdr10 hlg hdr` (HDR),
`atmos truehd ddp dd dtsx dtshdma dtshd dts flac opus aac ac4` (audio), `71 51 20 10` (channels),
`remux bluray webdl webrip hdtv dvdrip dvdscr cam r5` (source), `imax-e imax seadex` (special).

**Status:** that repository has **no licence file**, so by default its files are all rights reserved
by their author. Relay uses them at the owner's discretion; the project owner chose to include them
anyway. Asking the author to add a licence would settle this (an issue on their repository is the
place for it). If the author objects, delete
`assets/badges/` and the badges row falls back to plain text such as "4K DV Atmos".

Some badges show other companies' marks: Dolby (Vision, Atmos, Digital, TrueHD), DTS, IMAX and
HDR10+ / HLG are trademarks of their owners.

## Changing or removing a picture

- To replace a file, drop a new SVG with the same name into the folder.
- To drop one, delete the file: a missing logo shows nothing (badges show their text instead).
- This file must stay in step with the folders; the build has a unit test that fails when a file in
  `assets/logos/` or `assets/badges/` is not listed here.
