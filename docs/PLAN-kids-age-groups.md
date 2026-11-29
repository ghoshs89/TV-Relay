# Plan: review of ChatGPT's kids plan, then three age groups and three parental-control fixes

## Context
You asked ChatGPT to review the kids code and to merge two kids categories, so there are three instead of four. I checked each claim in its plan against the code at `cca1244` (1.0.178).

**Verdict:** all three defects are real. The age-group change is right. About a third of the plan is unnecessary or would do harm here.

| ChatGPT's claim | In the code | Verdict |
|---|---|---|
| A preschool cue lowers a certificate | `KidsAge.minAge`: `if (preschoolCue && cert <= 6) 0 else cert`. A `6+` or `3+` film in "Disney Junior", or one with "Junior", "JR" or "Baby" in its name, becomes age 0. | **Real.** Fix it. Removing the branch is safe: `certAge` already maps G, TV-Y, U and 0+ to 0, so true all-ages titles stay visible to toddlers. |
| A concurrent lookup can reuse another profile's approval | `KidsAgeMemo` captures the approvals in its stamp, but `judgeTitleAge` reads `kidsApprovals()` live. If the profile changes mid-judgement, B's answer is stored under A's stamp. | **Real but narrow** (a profile switch during a row build). Its fix of a fresh map per generation is heavier than needed: passing the captured approvals and library into the judgement closes it. |
| `NR` / `UNRATED` cancels a parent's approval | The catalog takes the approval path only when the certificate is null. `"NR"` is non-null, so `minAge` runs without approvals and refuses. | **Real.** It also missed a worse variant: `LearnedMeta.put` lets a later `"NR"` (for example from MDBList) **overwrite a saved real certificate** such as `PG`. `TitleCert.read` then never consults TMDB again. |
| Unknown non-blank codes stay hidden even when approved | Today they are hidden either way. | **Partly agree.** Keep them hidden for *category* approvals, but a parent approving *one title* should win, because that is an explicit decision about that title. |
| The setup dialog is misleading | `KidsBlocker.kt:43` says "children's titles when there is none" and "Live TV by type of channel". Both have been wrong since 1.0.177. | **Real.** Rewrite it. |
| Four Home age groups versus three different Movies/Series groups | Home: `KidsAge.bandOf` gives 0–6, 7–9, 10–12 and 13–17. Movies/Series: `BrowseRows.AGE_GROUPS` gives 0–5, 6–10 and 11–17. | **Real.** Unify to 0–9, 10–12 and 13–17 from one definition. |
| Filter before grouping and limit once | `Suggestions.buildKidsByAge` already filters each title with `titleMinAge`, collapses versions, then sorts and limits per group. Movies rows use non-overlapping `ageFrom`/`ageTo`. | **Already how it works.** Changing the definitions is enough. |
| Migrate saved layouts (`kidsAge:0-6`, `kidsAge:7-9`), backups and sync | Age rows are **generated** in `Home.kt:446` from `kidsByAge`; they are never saved in `homeRows`. `HomeLayout.KIDS_BANDS` is unused. | **Not needed.** No migration, no sync or backup impact. |
| Upgrade and sync tests with old devices, benchmark re-runs | No stored data changes. | **Mostly not needed.** Keep one upgrade-over-1.0.178 check. The benchmark is optional (to-do 18 already tracks it). |
| Promote to stable and verify the stable APK | Your standing rule is that 1.0.144 stays Latest until you ask. | **Leave out.** This ships as a pre-release. |

**Also found** (not in ChatGPT's plan): a second, older classifier is still around.
- `KidsAge.classifyAgeBand`, `isKidsEligible`, `TIERS`/`BANDS`/`label`/`eligibleBands`, `Suggestions.kidsBandOf` (no callers) and `HomeLayout.KIDS_BANDS` (unused).
- `classifyAgeBand` is still used only to pick candidate categories in `Suggestions.kidsCandidates`. Each title is still checked with `titleMinAge`, so nothing leaks.
- These are cleaned up so there is one age rule.

## 1. Parental-control fixes (land first, each with a regression test)
1. **Certificates are floors.**
   - `KidsAge.minAge` drops the `preschoolCue` lowering.
   - Preschool cues stay only in `suggestedAge`, the hint shown to parents reviewing unrated titles.
   - PG-type certificates still wait until 13 when the genres don't suit children.
2. **One meaning for "no rating".** New `KidsAge.ratingOf(cert): Rating`, one of:
   - `Age(n)`: a known certificate;
   - `Unrated`: null, blank, `NR`, `UNRATED`, `NOT RATED`, `N/A` or `NONE`;
   - `Unknown`: any other text.
   Where it applies:
   - **Precedence in `LearnedMeta.put` and `TitleCert.read`:** Age beats Unknown, and Unknown beats Unrated. A later `NR` therefore can't erase `PG`, nor turn an unknown code (single-title approval needed) into "unrated" (where a category approval would do).
   - **Two recognised ratings that disagree** (for example `18+` from one service, `PG` from another): keep the **higher** minimum age, whichever arrives first, both when saving (`LearnedMeta.put`) and when the saved value and TMDB's memory differ (`TitleCert.read`). A child's access never depends on which service answered last.
   - `TitleCert.read`: when the saved value is unrated or unknown, it consults TMDB's memory for a recognised rating.
   - `Catalog.judgeTitleAge`:
     - `Unrated` takes the approval path;
     - `Unknown` passes only with a **single-title** approval (not a category one);
     - `Age(n)` is judged by its age.
   - It applies to saved metadata as read, so old saved `"NR"` values are handled without a migration.
3. **No answers across profiles: both races** (ChatGPT's second review found the cache-hit one).
   - **Cache hit:** today `sync` returns stamp A, then B swaps the stamp and fills the map, and A reads B's answer. Stamp check, clearing and the map read become one step under the existing lock.
   - **Cache miss:** judging happens outside the lock, using the captured stamp's approvals and typed movie/series maps (`judgeTitleAge(tv, id, stamp)`, no live reads). The answer is stored under the lock only if that same stamp is still current.
   - **Profile identity before publishing:**
     - `rememberRowHeads` (Movies/Series) and `Suggestions.refresh` (Home rows) record the profile id each build started for.
     - A finished build is shown only if that profile is still the one on screen, otherwise it is dropped.
     - The profile id is also part of the row cache key, so one child's cached rows are never shown to another.
4. **Setup text.** The birth-year dialog and README state that films and series without a usable rating need a parent's approval, and that Live TV shows only the channels a parent allowed.

## 2. Three age groups everywhere
- **One definition:** `KidsAge.GROUPS`, each with an id, a label and inclusive bounds:
  - `kids`: "For kids (0–9)"
  - `preteens`: "For pre-teens (10–12)"
  - `teens`: "For teens (13–17)"
  - plus `groupOf(age)` and `groupsFor(age)` (own group first, then younger).
- **Home:** `bandOf`, `bandLabel` and `bandsFor` are replaced by the groups. Row ids become `kidsAge:kids` and so on; they are generated, so nothing is migrated.
- **Movies and Series:** `BrowseRows.AGE_GROUPS` becomes `KidsAge.GROUPS`. Row ids become `age:kids`, `age:preteens` and `age:teens`. The See-all age band follows.
- **Unchanged:** the child's exact age still decides each title. A 4-year-old and a 9-year-old both see "For kids (0–9)", but a title that suits 9 shows only for the 9-year-old.
- **Cleanup:**
  - Remove `classifyAgeBand`, `isKidsEligible`, `TIERS`, `BANDS`, `normalizeMaxAge`, `label`, `eligibleBands`, `minAgeForCert`, `kidsBandOf` and `HomeLayout.KIDS_BANDS`.
  - Remove `Profile.effectiveKidsAge()` and the unused `kidsMaxAge` argument of `Suggestions.allowed`/`filterFor`. Access already goes through `Restrictions.allowsTitle`. The serialized `kidsMaxAge` profile field stays, for older screens.
  - `kidsCandidates` keeps the `ContentKinds.KIDS` path and uses `KidsAge.categoryCues(name).forChildren` for the name-based one.
  - Update or remove the tests that cover only the removed functions.
- **Docs:** README (three groups, the 4- versus 9-year-old example, and a note that some titles labelled preschool with a 3+ or 6+ certificate now wait for that age), TODO and HISTORY.

## Files
- **Data:** `data/KidsAge.kt`, `data/KidsAgeMemo.kt`, `data/LearnedMeta.kt`, `data/Catalog.kt`, `data/BrowseRows.kt`, `data/HomeLayout.kt`, `data/Models.kt` (remove `Profile.effectiveKidsAge()`, keep the serialized `kidsMaxAge` field)
- **UI:** `ui/Suggestions.kt`, `ui/Home.kt`, `ui/Library.kt` (group ids/labels only), `ui/KidsBlocker.kt`
- **Tests:** `KidsBirthYearTest`, `KidsAgeMemoTest`, `BrowseRowsTest`, plus any tests of the removed classifier
- **Docs:** README, `docs/TODO.md`, `docs/HISTORY.md`

## Verification
- **Unit tests:**
  - **Certificate floors:** for a film and a series with a preschool cue, `3+` is hidden at 2 and shown at 3, and `6+` is hidden at 5 and shown at 6. `G`/`TV-Y` are shown at 2.
  - **Missing ratings:** missing → `NR` → `UNRATED`, with and without approval.
  - **Saved ratings:**
    - A saved `PG` followed by `NR`, and followed by an unknown code, stays `PG`.
    - `18+` then `PG`, and `PG` then `18+`, both end as `18+` (hidden), and stay so after reloading.
    - An unknown code with a **single-title** approval opens and plays (adult-content exclusions still apply). A later `18+` then revokes it.
    - An unknown code followed by `NR`, with only a category approval, stays hidden.
    - A later `18+` hides the title from every kids profile, including one with a single-title approval.
    - The saved-value cases are repeated after reloading the metadata.
  - **Profile isolation:**
    - Deterministic latches cover an in-flight judgement and a competing cache hit for the same title, in both profile orders. Revoking an approval mid-build removes the title.
    - **What the child sees:** profile A's slow build finishes after profile B's rows are showing, and A's title never appears on B's screen. This covers both Home recommendations and the Movies/Series row builder. The publish decision is a small pure helper, so the unit test can drive it, plus a TV instrumented check where feasible.
  - Groups at ages 0, 5, 6, 9, 10, 12, 13 and 17: the right own group, the younger ones, no duplicates. Home and Movies agree.
- **Full suite and build:** `./gradlew :app:testReleaseUnitTest`, lint, and the androidTest compile.
- **CI:** workflow with screenshots (TV navigation tests) and device-check. The screenshot gallery shows the new labels.
- **Gallery:** captured with a teen demo profile and at least one title in each group, so all three labels show.
- **Release:**
  - Check the signed APK installs as an upgrade over 1.0.178 (device-check, plus your TV), keeping profiles and approvals.
  - Publish it as the next pre-release.
  - Confirm 1.0.144 still has GitHub's Latest label; nothing is promoted to stable.
  - The benchmark stays with to-do 18.
- **Plan export:** once approved, copy this plan to `docs/PLAN-kids-age-groups.md` in the repository, commit it with the work, and send it to you as a file.
- **On the TV:**
  - Two kids profiles of different ages: both see "For kids (0–9)", with different titles in it.
  - A parent-approved title with an `NR` rating opens and plays.
  - Switching between the children quickly while rows load shows each child the right rows.
