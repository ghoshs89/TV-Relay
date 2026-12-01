# Plan: ratings row, quality badges, watched marks and thumbs, downloads

Asked for after 1.0.203, with a screenshot of another app's film page. This file records what was decided, what was built and what was left out.

## Decisions (from the owner)

| Question | Answer |
|---|---|
| Quality badges | Use the player-badges SVGs although the repository has no licence and some badges show Dolby and IMAX marks. Mitigation: [THIRD-PARTY-ASSETS.md](THIRD-PARTY-ASSETS.md), one swappable folder |
| Rating logos | The official logos |
| Where watched marks and ratings sync | MDBList only. (MDBList no longer syncs with Trakt, so Trakt and Simkl were not used.) |
| Thumbs as numbers | Not for me 3, I like this 8, Love this 10 |

## What MDBList offers (read from its published API description, api.mdblist.com/schema)

- Ratings come in a title's `ratings` array, one entry per source. The array's entries are not typed in the description, so the reader accepts the source names the description and the older reader used (`imdb`, `tmdb`, `trakt`, `letterboxd`, `tomatoes`, `popcorn`/`tomatoesaudience`, `metacritic`, `metacriticuser`, `rogerebert`, `myanimelist`) and reads a value in the source's own range or as a percentage. Certified Fresh and Verified Hot are not published.
- Sync: `POST /sync/watched` and `/sync/watched/remove` (movies, shows with seasons and episodes, by TMDB id, with `watched_at`), `POST /sync/ratings` and `/sync/ratings/remove` (1 to 10 in half steps, with `rated_at`). Limits: 1,000 requests a day on the free tier, and per five minutes 1,000 reads and 300 writes; at most 200 shows per request.
- Authentication: the same `apikey` the ratings use.

## What was built

1. **Ratings row** (`data/RatingSources.kt`, `data/MdbList.kt`, `ui/RatingsUi.kt`): every source kept as 0 to 100 and drawn in its own style; old saved scores are fetched again once; TMDB fallback without a key; certificate box; compact row on Home.
2. **Badges** (`data/QualityBadges.kt`, `ui/QualityBadgesUi.kt`, `assets/badges/`): Choose a source rows, a copy's details, and the player's Stats for nerds from the real stream. A missing picture falls back to words.
3. **Watched and thumbs** (`data/Marks.kt`, `data/MarkActions.kt`, `data/MdbSync.kt`, `ui/MarksUi.kt`): marks per profile, merged between screens as `mark:` items (the later change wins), restored from backups; marking watched finishes the history entry; one grown-up profile sends changes to MDBList in batches, retried with growing waits, counted in the daily budget; kids profiles never send; thumbs nudge Recommended for you.
4. **Downloads** (`data/Downloads.kt`, `data/DownloadCenter.kt`, `DownloadService.kt`, `ui/DownloadsScreen.kt`): resumable (HTTP Range), one at a time, waits while a film plays or on metered connections, refuses a full drive, plays the local file first.

## Left out, and why

- **Android's folder picker as a download place.** Many TVs have no picker; internal storage and every drive Android lists are offered. Storage Access Framework paths would also need a second file-writing path.
- **Downloading TorBox and add-on copies.** Their links carry keys and expire, and the plan was never to save a key.
- **Reading marks back from MDBList** (watched elsewhere). Possible later with `/sync/watched`.
- **Certified Fresh / Verified Hot.** Not in MDBList's data.
- Logos for Roger Ebert, Metacritic users and MyAnimeList (lettered chips instead) and the spilled popcorn (drawn).

## Not tested here

A real USB drive or TV storage; MDBList with a real key (bodies are checked against the description and a local server); how every logo draws on a TV (the screenshots are the check).
