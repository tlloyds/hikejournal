# HikeJournal product roadmap

**Implementation status · December 13, 2026 · all 11 requested items implemented**

All eleven tickets are implemented in this working tree in the recommended order. The evidence log records automated and simulator/device results plus the remaining source-coverage and physical-device checks.

**Release · December 13, 2026.** Shared version `0.12.7`, Android build `218`; signed APK/AAB verification and a build 217→218 emulator upgrade passed. Private production database and R2 object backups were validated, the unapplied feature migrations were applied in dependency order, and Cloud Run reports version `0.12.7`. The [GitHub release](https://github.com/tlloyds/hikejournal/releases/tag/v0.12.7) includes the verified Android APK and AAB. See the [release notes](docs/release-notes/0.12.7.md).

The tickets retain the owner's numbering. The table gives the recommended build order. All eleven are requested. The delivery order, interface details and route tolerances are proposed defaults to validate during implementation. Example sightings and numbers are illustrative.

## Give this to the next chat

> Read `AGENTS.md` and review the completed delivery table and evidence log. Preserve existing user data and pending local work. Complete the open database/device/source checks before a release. Do not rebuild or publish artifacts until a release is requested, and follow the platform-specific release process then.

**Baseline.** Reviewed against [Android 0.12.6 build 217](https://github.com/tlloyds/hikejournal/commit/cc9ac8844559f9cba1844000af5f412f385ba43d). At handoff, local main was four commits behind that revision and contained uncommitted documentation. Check the actual starting point. Include the foreground photo transfer service from build 217 in any sign-out work. The [delivery tracks](docs/roadmaps/README.md) cover release readiness. The older web refactor plan is preserved [below](#hikejournal-refactor-roadmap).

## Delivery table

| Order | Ticket and user outcome | Start with | Depends on | State |
| --- | --- | --- | --- | --- |
| 1 | [HJ-01 · Keep offline work through sign-out](#hj-01) | Android, verify iOS | — | Implemented |
| 2 | [HJ-02 · Export the full journal on a computer](#hj-02) | Python script | Independent | Implemented |
| 3 | [HJ-05 · Open the same checklists on every device](#hj-05) | API, Android, iOS | HJ-01 for pending edits | Implemented |
| 4 | [HJ-03 · Review iNaturalist ID changes on mobile](#hj-03) | Shared service, Android, iOS | HJ-01 for pending edits | Implemented |
| 5 | [HJ-07 · Recheck related photos and unresolved IDs](#hj-07) | API, Species Review, Field Briefing | HJ-03 change history | Implemented |
| 6 | [HJ-08 · Find gaps in the Field Guide](#hj-08) | API, Field Guide | HJ-07 follow-ups | Implemented |
| 7 | [HJ-06 · Remember the first time each medal was earned](#hj-06) | Shared rules, API, mobile | Independent | Implemented |
| 8 | [HJ-11 · Browse last month's yearbook and annual editions](#hj-11) | API, Journal | Base independent, integrate HJ-06 | Implemented |
| 9 | [HJ-04 · Compare two recorded routes](#hj-04) | PostGIS, API, Hike Comparison | Independent | Implemented |
| 10 | [HJ-10 · Find new ground and unrecorded trails](#hj-10) | API, Maps, Places | HJ-04 geometry | Implemented |
| 11 | [HJ-09 · Explore a personal botanical atlas](#hj-09) | API, Places, Field Guide | HJ-04 geometry, HJ-08 evidence | Implemented |

Android is the first field client. For shared features, define one owner-scoped API and follow through on both mobile clients. Track each platform separately if delivery is staggered. Keep web compatibility and reuse its existing workflows. HJ-02 runs outside the apps. The yearbook can ship before the spatial work. No billing, store launch, dashboard or general redesign is part of this list.

## Shared decisions

- Use the authenticated canonical user ID. Verify ownership on every object, including linked photos, exported files, cached map tiles with personal overlays, jobs and secondary observations. Use additive migrations, restricted database access and current/previous client compatibility. Include account deletion, cache cleanup and export support for each new data type.
- For offline writes, commit the local change and pending operation together. Carry a stable operation ID, owner, environment and expected revision. Retry with the same ID after a lost response. Recheck ownership before applying a delayed result. Keep pending, failed and synced states visible. Test an upgrade with real pending data in a disposable account.
- Keep the exact ID and rank on every observation. Use the existing parent-species grouping for lifetime counts, with explicit treatment of manual names and genus-only IDs. Count photos, observations, distinct species, visits and miles separately. One photo can contain multiple observations. Ten photos of one plant on a single visit do not establish ten visits.
- Use the best supported observation date and preserve date precision. Prefer a verified observation date, then local photo capture date, then hike date. Label uncertain dates. Keep identification time separate. Include archived outings in lifetime history. Distinguish Everyday sightings from hikes. Recompute affected summaries when records change, including corrections made on web.
- Follow [AGENTS.md](AGENTS.md). Preserve GPS-safe originals, the Android phone-original picker, iOS PhotoKit originals, offline recording, pause boundaries, queued media, captions and private delivery. No task here depends on a new navigation tab or a subscription change.

**Source map.** Android paths below are relative to [the app package](android/app/src/main/java/com/hikejournal/app/). See [iOS Journal](ios/HikeJournal/Modules/Journal/), [iOS Sync](ios/HikeJournal/Modules/Sync/), [mobile API](mobile_api.py), [domain functions](hike_journal/domain/), [services](hike_journal/services/) and [SQL migrations](sql/). Search by symbol since line numbers change between releases.

## HJ-01

### Protect unsynced work during sign-out

**Start here.** Android Settings calls `AppViewModel.signOut` directly. [HikeJournalRepository.signOut](android/app/src/main/java/com/hikejournal/app/data/HikeJournalRepository.kt) invokes `clearLocalAccountData`, which clears [Room tables](android/app/src/main/java/com/hikejournal/app/data/local/OfflineDatabase.kt) and removes staged files. This can discard queued edits, route points, marks and app-owned media. Review [Track B3](docs/roadmaps/TRACK_B_MULTI_USER.md#b3--account-scoped-android-state).

**What the hiker sees.** Tapping Sign out while offline might show “1 unfinished hike, 14 photos and 3 ID decisions are saved only on this phone.” Offer **Stay signed in**, **Sync now** when online, and **Review pending work**. Open the recorder for an active or recoverable hike. Clean sign-out stays simple.

1. First protect every sign-out entry point. Check the underlying stores for active, paused, interrupted and finalizing sessions, staged imports, files awaiting enqueue, pending operations, in-flight requests, retries and items needing attention. A failed read means “Unable to verify sync.” A banner count alone cannot authorize deletion.
2. Serialize the check with new work, including `FieldSync.kt`, WorkManager and `PhotoTransferService.kt`. Stop new writes for the transition, let existing writes settle and check again immediately before cleanup. Keep work intact on cancellation, process death or failed authentication. Keep discard actions out of ordinary sign-out.
3. Separate local stores by server and account, including media, map caches, queued jobs and notifications. After separation, allow **Sign out and keep on this phone** for safely retained work. Reopen it only for the same verified account. Handle expiring credentials and server changes without wiping or transferring data. Keep deliberate account deletion a separate confirmed action.
4. Verify iOS `AuthenticationStore`, `SyncStore.clearAccount`, recording and staged media through the same scenarios. Its store-close path differs from Android. Fix observed gaps and record the evidence.

**Acceptance.** Seed account A offline with a paused hike, marks, photos, video, caption, ID decision and failed upload. Try sign-out during import, lose connectivity during sync, kill and relaunch, expire the session, then sign back in. Verify original file hashes, point counts and single application of each operation. B must never see or upload A's work. Repeat clean sign-out and explicit account deletion with disposable data.

## HJ-02

### Export the full journal on a computer

Deliver a read-only `scripts/export_journal.py` and a short operator guide. Run on a Mac or workstation with trusted server configuration. No phone-side archive, storage burden or new mobile screen. The default export should be usable without HikeJournal. Start with [the existing repository](hike_journal/services/repositories.py), [storage adapter](hike_journal/services/storage.py) and [schema](sql/schema.sql), then check later migrations.

**Proposed invocation**

Set `OWNER_ID` to one canonical user UUID and `EXPORT_DIR` to a new private directory on the computer. The second command resumes the same export if interrupted.

```bash
python3 scripts/export_journal.py --owner-id "$OWNER_ID" --output "$EXPORT_DIR" --media all
python3 scripts/export_journal.py --owner-id "$OWNER_ID" --output "$EXPORT_DIR" --resume
```

- Require one verified owner, a specific environment and a private output directory. Reject ambiguous identities, mismatched resumes and accidental overwrites. Use existing repository and storage services with explicit ownership filters, including legacy rows. Exclude other owners' shared material, credentials, session records, provider secrets and signed URLs from output and logs.
- Write a versioned JSON manifest, lossless structured journal data, UTF-8 CSV tables with stable join keys and a readable index. Include active, archived and Everyday entries, notes, covers, captions, place tags, marks, weather, photos/videos, primary and secondary observations, exact taxa, annotations, identification history, review and publishing references, quests, settings and later tickets' data. Document units, time zones and relationships.
- Save routes as segmented GeoJSON plus available source TCX. Stream stored media into predictable ID-based paths. Record names, MIME types, byte counts and SHA-256 checksums. Identify optimized or unavailable originals accurately. Offer `--media inventory` for a lightweight analysis export. For a redacted analysis option, omit coordinates, tracks, EXIF-bearing files and location-bearing free text by default.
- Page deterministically, bound parallel downloads, checkpoint atomically and verify existing files when resuming. Record snapshot time and detect concurrent edits. Reconcile counts, list missing files and exit with a clear incomplete result on errors. Describe unsynced phone-only items as outside the server snapshot. Revisit after HJ-05 migration.

**Acceptance.** Export two isolated synthetic accounts separately. Include a shared hike, archived record, duplicate file names, one photo with two species, a large video, a missing object and a multi-segment route. Interrupt halfway, resume, reconcile IDs and hashes, open a sample offline and verify zero cross-account rows or secrets. Keep a regression fixture for [Track B6](docs/roadmaps/TRACK_B_MULTI_USER.md#b6--account-lifecycle-export-and-deletion).

## HJ-05

### Sync Places and Species checklists across devices

**What the hiker sees.** Create “Florida orchids” on Android, add two targets offline, reconnect and open the same list on another phone or iPhone. Rename it there. The original phone shows the new title and both additions. A reinstall restores synced lists at the next sign-in. Existing progress and search behavior survive.

**Starting point.** [FieldChecklists.kt](android/app/src/main/java/com/hikejournal/app/data/FieldChecklists.kt) stores JSON under `hikejournal_field_checklists` in SharedPreferences. `HikeJournalRepository.fieldChecklistOwnerScope` uses the signed-in subject or the fallback `local`. `AppViewModel` already makes UUIDs. Follow [the build 216 behavior](docs/release-notes/0.12.5-android-build216-species-checklists.md) and keep checklists separate from Field Quests.

1. Store lists and entries on the server under the canonical owner. Preserve list ID, title, kind, order, entry reference, display names and exact taxon ID. Give entries stable IDs. Enforce per-list uniqueness by place ID or exact taxon/key. Preserve unfamiliar references for repair. Support incremental reads, revisions, per-item edits and deletion records.
2. Migrate **each existing device**. Verify the subject-to-account mapping before importing. Snapshot raw preferences before parsing. Validate imported list and item counts. Copy to durable local storage and queue an idempotent import before the first server refresh can replace anything. Merge by stable IDs. Keep independently created same-title lists. Leave ambiguous `local`, malformed or unmapped data recoverable for explicit review. Mark migration complete only after a server read-back reconciles every entry. Preserve the source during rollback and respect account deletion.
3. Edit locally first. Merge independent additions. A stale edit cannot resurrect a deleted item or list. A deliberate re-add gets a new operation. Resolve concurrent renames explicitly and preserve the competing title. Support a full refresh for a device older than the deletion history. Show last sync, pending changes and retry.
4. Calculate progress from the full journal with the current matching rules, including alternate confirmed taxa under one Field Guide row and legacy place matching. Cache progress for offline use. Recalculate after edits or removals. A partial local catalog must never reset confirmed completion. Keep online search for species outside the guide.

**Acceptance.** Upgrade a populated build 216/217 installation, interrupt each migration stage, repeat import and compare IDs and counts. Test two divergent devices, concurrent additions, delete versus stale edits, same titles, malformed JSON, archived outings, subspecies, offline restart, uninstall after verified sync and a fresh iOS sign-in. Verify account B never receives A's lists.

## HJ-03

### Bring iNaturalist identification updates to mobile

Add **Field Guide → iNaturalist updates → Check for changes**. Show last successful check, progress and a resumable results list. Each result shows the photo, outing, locally saved name and rank, current iNaturalist ID, community ID if different, quality grade, update date and link to the source. Offer **Accept in journal**, **Keep mine** and **Review later**, with explicit selection and a preview for batch changes.

- Trace `run_species_log_inat_sync` and `update_inat_sync_candidates` in [app.py](app.py), `fetch_observations` and `build_observation_sync_candidate` in [inat.py](hike_journal/services/inat.py), and `apply_observation_inat_sync` in [repositories.py](hike_journal/services/repositories.py). Extract shared behavior out of Streamlit session state. Keep the web checker working.
- Scan only the signed-in owner's linked posts using their server-held connection. Deduplicate remote IDs for bounded fetches, retaining **every** local link for grouped posts. A single-value dictionary can lose siblings. Start with a manual check, resumable jobs, paged results, rate-limit backoff and a reconnect path. Keep partial results after a failed batch.
- Compare exact IDs and ranks. Distinguish a refinement, a different taxon, a broader ID, name-only local data and an unavailable remote observation. A missing response cannot clear an ID. Grouped posts show all affected photos before acceptance. Keep mine suppresses the same local/remote pair until either ID changes. Review later stays open.
- Save decisions durably while offline. Revalidate the local revision and remote identity before applying. On conflict, refresh the comparison. Commit the change, exact taxon, prior ID, source and change event atomically. Coordinate with the existing [identification trigger](sql/longitudinal_intelligence_migration.sql) to avoid duplicate history. Preserve notes, media, posting links, geoprivacy and annotations. Refresh dependent guide, maps, ecology, reference data, quests, checklists and reports. Never write to iNaturalist through this action.

**Acceptance.** Extend [iNaturalist fixtures](tests/test_inat.py) with unchanged names, synonyms, subspecies, grouped photos, deleted posts, rate limits, reconnect, token expiry and a concurrent manual edit. Replay an accepted operation and verify one change event, unchanged remote content and a single HJ-07 review opportunity.

## HJ-07

### Second Look and unresolved identifications

**Question to answer.** “I corrected this plant. Where else might I have made the same mistake?” Put **Second Look** inside Species Review with two views, **Related photos** and **Unresolved**. Keep normal photo review fast and leave corrections optional.

> You changed this identification. Two other photos shared the original suggestion. Review them together?

1. **Find related photos.** Trigger on manual corrections and accepted iNaturalist changes, including web changes. Capture the former exact taxon, review group and assignment evidence before the old payload is replaced. Start with `group_photo_ids` in `mobile_api.py` where the photo still has the old ID. Verify actual membership and ownership. A known-species `source_observation_id` can be the first match the server chose. Treat it only as a lead. Put weaker same-place or same-season matches in a separate, opt-in search with an explanation. Never cascade a correction.
2. **Review side by side.** Show the corrected reference, the candidate photo, zoom, date, place, existing ID, alternatives and why it surfaced. Reuse [species comparison](android/app/src/main/java/com/hikejournal/app/ui/SpeciesComparison.kt) and exact-ID editing. Offer **Keep**, **Change ID**, **Leave unresolved** and **Revisit**. Save decisions per change event and candidate so a retry never creates another prompt. Skip already corrected, deleted or inaccessible records.
3. **Allow uncertainty from day one.** Any journal photo or observation can enter Unresolved directly, even without an earlier correction or an iNaturalist suggestion. Save a tentative genus or alternatives, a question, useful evidence and optional place or private pin. A research note can coexist with an existing confirmed ID. Explicitly withdrawing confirmation removes that observation's confirmed credit and publish eligibility while preserving its history. Tentative IDs earn no new checklist or medal credit.
4. **Take the question back outside.** Revisit adds a private task such as “At the boardwalk, photograph the underside of the leaf.” Show the previous photo, question and location in the next relevant Field Briefing and optionally on the offline hike map. Allow **Link new photo**, **Resolve**, **Snooze**, **Dismiss** and **Reopen**. Keep the new photo attached to its own outing. A resolution can correct the old ID with explicit approval. Preserve the question and evidence trail.

**Acceptance.** Correct one of three photos sharing an ID. Keep one sibling, flag the other, reopen offline and link a photo from a later hike. Resolve the question, verify counts and ensure there are no repeat prompts or external writes. Test a standalone unresolved photo, a legitimately mixed group, a stale change, an unlocated record and deletion of the original photo.

## HJ-08

### Manage Field Guide blind spots

**What the hiker sees.** Open **Field Guide → Blind spots** to answer “What documentation would improve my collection?” Each item explains the evidence, opens the relevant photos and offers one concrete next action.

| Example shown to the hiker | Rule | Action |
| --- | --- | --- |
| “12 photos across 5 visits. No flowers tagged.” | Repeated confirmed plant records, no recorded flowering annotation | Inspect older photos or plan a return |
| “Only one outing documents this species.” | One distinct visit, even if it has a dozen photos | Look for a second encounter |
| “All three photos show the leaves.” | All relevant views were explicitly tagged by the owner | Request a whole-plant, flower, fruit or bark view as appropriate |
| “You have June records here, but no winter visits.” | Visit dates show a seasonal sampling gap at a saved place | Add a visit to the plan |
| “Two possible IDs still need evidence.” | An open HJ-07 question | Resume that question |

- Distinguish **unreviewed photos**, **no evidence tagged** and **explicitly checked**. Missing tags say nothing about biological absence. Add optional quick labeling in the photo viewer and a way to review old photos in sequence. Read existing `observation_annotations` and the natural-history endpoint. Preserve simultaneous flowering and fruiting, confidence and provenance. Store photo-view tags separately from plant stages. Keep these controls out of the normal confirmation flow unless opened.
- Start with deterministic rules and a small ranked list. Prioritize open questions, a selected place or planned visit, repeated encounters with gaps and relevant months in the owner's own records. Show the counts and dates behind each suggestion. Filter by place, species, season and gap type. Avoid guessing the subject or judging image quality automatically.
- Let the owner **Tag existing evidence**, **Add to next visit**, **Snooze**, **Dismiss** or mark **Not applicable**. Reuse HJ-07 tasks and deduplicate by owner, subject, place and evidence need. Show only a few relevant tasks in Field Briefing. Recompute after an edit and let a gap reopen if its evidence disappears.

**Acceptance.** A single hike with 20 photos still counts as one visit. Untagged images never become negative findings. A flowering tag closes that gap only. Plant stages stay off animal records. Duplicate taps, changed IDs, offline tagging, snoozes and deleted evidence behave consistently on both devices.

## HJ-06

### Keep a permanent Trail Medals history

Open a medal to see **First earned**, the qualifying outing, species or quest, its photo when available, and current progress. Add a chronological **Medal history** view and an optional share image with the medal, title and date. Use the existing enamel artwork and private sharing controls. Avoid replaying old celebrations after reinstall.

- Keep eligibility derived from [badges.py](hike_journal/domain/badges.py), `data/TrailBadges.kt` and [TrailBadges.swift](ios/Packages/HikeJournalDomain/Sources/HikeJournalDomain/TrailBadges.swift). Compare the 36 catalog IDs and thresholds with shared fixtures before backfilling. Preserve lifetime archive, parent-species, distance, quest and rare-find semantics.
- Add an owner-scoped first-unlock record unique on owner and stable medal ID. Store rule version, crossing time or day when known, time first recorded, evidence type, optional source IDs and a minimal metric snapshot. Evaluate on authoritative changes, including sync and web edits, with retryable reconciliation. Offline progress remains immediate. Deduplicate the eventual synced celebration.
- Backfill in a dry run first. Replay reliable evidence in chronological order with a stable tie-breaker. Distinguish **Earned**, **Estimated from journal** and **Earned earlier · date unknown**. An observation date alone cannot prove when a later identification earned a medal. Incomplete quest or correction history can leave the date unknown. Never assign migration day to old medals or issue a flood of notifications.
- If a correction lowers progress, retain the historical event and show current eligibility separately. Crossing the threshold again must not create a second first unlock. Remove links and private evidence when their source is deleted. Purge history on account deletion. Include history and its precision in HJ-02 and HJ-11.

**Acceptance.** Cross a distance threshold offline, sync twice on two devices, reinstall, correct a species count below a threshold and cross it again. Verify one first-unlock record. Repeat a backfill and check archived outings, ties, incomplete evidence, deleted source photos and zero duplicate celebrations.

## HJ-11

### A monthly and annual naturalist yearbook

**Open Journal → Yearbook → Last month.** On December 12, 2026, that opens **November 2026**. Browse with previous/next, a month picker and a year toggle. Support any previous month or calendar year, including years before the feature shipped. Label an unfinished period **Month so far** or **Year so far**. Make each edition readable on demand without a scheduled job.

**Example monthly edition**

> **November in the field**\
> 6 outings across 4 places · 31.8 miles\
> 87 species photographed · 9 first records\
> Your first record of this orchid came on your fourth visit to the preserve. Open the photo or revisit the outing.

| Page | What to show | Where a tap goes |
| --- | --- | --- |
| Cover | One chosen journal photo, period, short factual highlight | Change cover or open photo |
| On the trail | Outings, miles, active time, places and a route overview | Outing timeline, place or map |
| New to my guide | First-ever records with dates, first-at-place records and a rediscovery after a long gap | Supporting encounter and earlier history |
| The season | Plants tagged budding, flowering or fruiting, repeat visits and a same-month comparison when available | Species, photo evidence or atlas |
| Milestones | Dated medals, completed checklists and quests where completion history exists | Source milestone |
| Next time | Open questions, evidence to collect and optional new ground from HJ-10 | Field Briefing or saved follow-up |

**Build the monthly edition first.** One period query should power both formats. Annual editions add a monthly sequence and highlights. Compute annual distinct counts from the underlying records. Summing monthly species totals would count returning species repeatedly.

- Use the account's chosen report time zone and half-open calendar boundaries. Retain date-only values as dates. Count a hike once on its journal date, each observation on its supported occurrence date and medals by their documented unlock date. Show Everyday records separately with zero hike mileage. Include archived outings and flag incomplete uploads or pending IDs. Skip undated events in date-specific claims.
- Check the owner's entire prior history for a first record, including earlier Everyday sightings. Differentiate first-ever, first at place and first this year. Show a rediscovery only with a prior dated record and an explicit gap. Use recorded visits to put comparisons in context. Avoid implying population change from the number of photos.
- Generate from summaries and bounded thumbnail pages. Use captions and verifiable journal facts. Let the owner change the cover, hide a photo or add a short note. Refresh changed periods and affected later firsts after backfills or corrections. Retain editorial choices where possible. Cache the last opened edition for offline reading.
- Support a previewable share card and a printable PDF for either period. Reuse `ui/HikeShareDialog.kt` and iOS `HikeShareView.swift` where practical. Default shared output to no precise locations, track geometry, EXIF or private notes. Make place names optional. Remove temporary renders after sharing. HJ-02 remains the separate full-data export.

**Acceptance.** Verify January → previous December, leap February, time-zone boundaries, an empty month, a photo-only month, one species across multiple months, a late ID changing a previous first and an unknown medal date. Reconcile a monthly edition and its parent year's distinct totals against a seeded export. Inspect the exported PDF and card for clipping, removed photos and location metadata.

## HJ-04

### Geographic route overlap in Hike Comparison

**What would the score look like?** Select two outings. Above the existing weather and species differences show an overlay with shared sections solid, A-only and B-only in different colors and line patterns, and unclear stretches dotted. Keep the legend tappable, include a text alternative and let a tap on a section show its recorded distance and nearby observations.

> **67% route overlap**\
> 3 of Saturday's 5 miles matched Friday's route (60%).\
> 3 of Friday's 4 miles matched Saturday's route (75%).\
> About 2 miles of Saturday’s walk were outside Friday’s route.

The two percentages show how much of each hike the other one covers. The headline measures how much **recorded distance** fell along the other route. Direction of travel does not matter. A previously walked out-and-back can be a full match even if the other hike walked it only once. Unique trail coverage belongs to HJ-10.

**Proposed calculation, version 1**

1. Use authorized full-resolution segmented geometry from [route imports](sql/hike_route_imports_migration.sql) and [PostGIS](sql/scalable_maps_migration.sql). Respect native and imported TCX breaks. Remove invalid and duplicate points without drawing across gaps. Compute in a suitable local metric projection or with geodesic distances. Reject unsupported extents gracefully.
2. For each valid section of A find nearby sections of B. Start with a **20 m** corridor, compare local headings in either direction and require a sustained match. As calibration defaults, sample at most 5 m apart, accept heading differences within 35° modulo 180°, and require 30 m of continuous agreement. Use original along-track lengths and clip intervals at boundaries. A crossing alone earns no overlap. Flag ambiguous parallel tracks, bad fixes and very short routes. Validate the tolerances with known routes before locking them in.
3. Union matching intervals along each source segment so several nearby candidates can credit each traveled meter at most once. Repeat in reverse. Let `LA` and `LB` be usable measured lengths and `MA`, `MB` the matched lengths. Show `100 × MA / LA`, `100 × MB / LB` and the distance-weighted headline `100 × (MA + MB) / (LA + LB)`. The example gives `100 × 6 / 9 ≈ 67%`. Round only for display. Never use declared TCX mileage with a different geometry denominator.
4. Report excluded or ambiguous distance separately. Withhold an unreliable score with an explanation when coverage is insufficient, including a missing or zero-length route. Keep species and weather comparisons available. Return method version, tolerance, directional lengths and simplified display segments. Cache by owner, both route revisions and algorithm version, and swap labels correctly when the order reverses.

**Integration.** Extend `compare_hikes` at `GET /v1/hikes/{hike_id}/comparison`, [longitudinal.py](hike_journal/domain/longitudinal.py), `ui/LongitudinalScreens.kt` and iOS comparison. Keep the existing Florida Trail highlight independent. Fetch geometry on demand. Avoid recomputing on every map frame.

**Acceptance.** Test identical and reversed tracks, disjoint paths, a perpendicular crossing, GPS jitter, close parallel trails, a detour, repeated laps, partial containment, missing routes, paused gaps and mixed TCX sampling rates. Verify symmetry of the headline, swapped directional values, 0–100 bounds and agreement between map highlights and lengths.

## HJ-10

### Highlight unexplored territory

Offer two distinct answers under **Map → My coverage** and on Place Profiles. Make the distinction visible even when zoomed out.

| Question | Required evidence | Example result |
| --- | --- | --- |
| “What was new on this walk?” | Personal routes through the selected outing | “1.4 miles of new ground in your journal” |
| “What could I explore here next?” | A verified trail network with usable geometry and access information | “2.1 miles of mapped trail without a recorded visit” |

1. **Ship personal coverage first.** Use HJ-04's section matching against the union of earlier owner routes, including archived hikes. For cumulative coverage, count a physical stretch once across repeated walks, laps and out-and-backs. Within a new hike deduplicate repeated new stretches. Match valid section intervals, not whole routes or overlapping buffer areas. Use supported start times for same-day ordering. Mark firsts uncertain when order is unknown. A first visit establishes a baseline.
2. **Add mapped trail gaps.** Audit [location sources](docs/NATIONWIDE_LOCATION_LIBRARY.md) and existing [scenic trail overlays](android/app/src/main/java/com/hikejournal/app/ui/FloridaTrailOverlay.kt). Place names, centroids and map tiles alone cannot establish a trail network. Pilot one preserve with attributable, permitted trail geometry. Store source, version, update date, access status and valid extent. Split and deduplicate eligible centerlines, measure each edge once and clip recorded portions using HJ-04. Show a percentage only when a meaningful denominator exists.
3. **Show the next stretch.** Distinguish recorded, new this outing, mapped without a recording and uncertain using color plus line patterns. Tapping a segment shows distance, previous visits, source and an option to save a follow-up. Preserve existing route, photo, scenic trail and offline pack controls. Label gaps as unrecorded. Suppress restricted or closed suggestions and avoid routing across unmapped terrain. With incomplete data, offer personal coverage only.
4. Process by spatial index and viewport. Cache derived sections by account, route/source revision and algorithm. Invalidate later milestones when an earlier hike is imported, corrected or deleted. Never alter the original recorded route or award extra lifetime hiking distance.

**Acceptance.** On a synthetic 10-mile trail network, walk 3 miles twice and another 2 distinct miles. Show 5 unique miles recorded, 5 unrecorded and 8 miles traveled. Test partial edges, reverse walks, loops, parallel paths, overlaps across preserves, limited coverage, source updates, closures and an area with no usable trail network.

## HJ-09

### Personal botanical atlas

**Question to answer.** “Which plants do I keep finding together along this stretch of trail, and how does that change through the year?” Enter from Place Profile → **Botanical atlas** or a plant's Field Guide record. Start with one familiar preserve. Pan to a section, pick a month or plant, and open the actual photos behind any pattern.

> **Boardwalk bend · 8 recorded visits**\
> You photographed these two plants together on 3 visits. You tagged flowers here in April and fruit in June. View the three outings.

- Start with a private map of confirmed plants, recorded routes and visit coverage. Use stable, versioned spatial units. Prefer established trail sections where available. A proposed fallback is a fixed 100 m grid anchored consistently across years. Do not create new section IDs each time a hike is recorded in reverse. Allow personal labels such as “Boardwalk bend.”
- Assign photos by validated coordinates and an explicit distance/uncertainty policy. Keep uncertain matches reviewable. A place tag can contribute to place totals without locating the plant on a trail. Show unlocated evidence separately. Never assign everything to the trailhead or place centroid. Retain Everyday points without inventing an outing or route.
- For each section and period, report confirmed species, distinct visits, recorded route coverage, observed months, first and latest evidence, life stages and repeat co-occurrence. Count one species per section per outing for repeated patterns. Define a joint record as two species documented in the same section on the same outing. Show supporting dates, photos and the number of recorded visits. Label sparse samples. No record means unknown.
- Add filters for species, month, year, stage, native status and place. Allow two sections or two periods to be compared. Expose exact taxon and region-specific ecology sources. Start with personal records. Add habitat names only from explicit personal annotations or verified mapped sources. Keep claims about weather and seasonal patterns descriptive.
- Link missing evidence to HJ-08 and an exact revisit question to HJ-07. Build server-side spatial summaries, paginate evidence and cache the last viewed area. Keep exact coordinates private in shared output. Recompute affected sections after geotag edits, merges, re-identifications and deletion.

**Acceptance.** Seed repeated hikes, two nearby trails, an out-and-back, clustered photos of one plant, different plants on different days, a photo with two observations and an unlocated sighting. Verify sample counts by hand. Confirm photo drill-down, month filtering, boundary behavior, private account isolation, cached browsing and a correction changing the right sections.

## Validation and handoff log

For each ticket, change **Planned** to **In progress**, then **Implemented** or **Verified** according to evidence. Record the exact remaining platform or field checks. Keep the [release rules](AGENTS.md) separate from product acceptance. Use synthetic accounts and routes for destructive or failure tests. Keep private coordinates, media, credentials and exports out of source control.

| Surface changed | Check before closing the ticket |
| --- | --- |
| Python, shared API or SQL | Run relevant tests under `tests/`, including contract, ownership, history and affected domain suites. Rehearse upgrades, repeat migrations and rollback on a disposable database. Exercise a previous client and web where shared behavior changes. |
| Android | From `android/`, run `./gradlew :app:testDebugUnitTest :app:lintDebug` and relevant device tests with `:app:connectedDebugAndroidTest`. Include a populated upgrade, offline restart and reconnection for persistence changes. |
| iOS | Run affected Swift package tests and the hosted suite via [the iOS workflow](ios/README.md). Check the marketing version against `VERSION` before building. Use `ios/Scripts/sync_version.sh` if needed. Verify physical-device behavior where simulator evidence is insufficient. |
| Maps, media or yearbook | Verify a representative large journal, bounded reads, missing data, offline reopening, readable map alternatives, large text, screen readers and share privacy. Record measured load times and payload sizes. |

**Evidence log template**

| Ticket | Revision and platforms | Migration and rollback | Tests and device evidence | Open checks |
| --- | --- | --- | --- | --- |
| HJ-01 | December 13, 2026 · Android and iOS | No server migration. Local pending work remains account/environment scoped and is fenced until the same owner returns; clean sign-out removes credentials without deleting queued rows or files. | `:app:testDebugUnitTest`, `:app:lintDebug`, connected Android suite 62/62, and hosted iOS suite 89/89 passed. Added account-transition tests; iOS owner-scoped offline-store and authentication tests passed. | Exercise paused recording, pending photo/video, process death, A→B rejection and same-owner resume on physical devices. |
| HJ-02 | December 13, 2026 · Python and storage adapter | No database migration. Read-only export with owner/environment binding, private output, resumable checkpoints and checksums. | Full Python suite passed (670 passed, 1 skipped), including `tests/test_export_journal.py` and storage/export coverage for owner isolation, redaction, route/media inventory, resume validation and streamed downloads. | Run against synthetic server accounts with an interrupted transfer, missing object and representative large journal; inspect a sample export outside the app. |
| HJ-05 | December 13, 2026 · API, Android, iOS | Additive `sql/field_checklists_sync_migration.sql` applied in production; owner-scoped revisions, tombstones and idempotency. Android snapshots and retains old preferences until import read-back reconciles every entry. | Full Python suite, Android unit tests/lint and connected suite 62/62 passed; hosted iOS suite 89/89 passed. Restored production snapshot rehearsal passed twice; production RLS is enabled and forced, with direct anon/authenticated table access revoked. | Verify two synthetic accounts/devices and local-preference reconciliation on real devices. |
| HJ-03 | December 13, 2026 · API, Android, iOS | Additive `sql/inat_review_migration.sql` applied in production; resumable owner-scoped jobs, decision ledger, compare-and-set RPC and atomic journal history. Mobile actions do not write to iNaturalist. | Full Python suite, Android unit/lint/connected suite 62/62, and hosted iOS suite 89/89 passed. Restored production snapshot rehearsal and repeat application passed. | Verify OAuth reconnect, server-held credentials and grouped-photo review on two accounts and physical devices. |
| HJ-07 | December 13, 2026 · API, Android, iOS, SQL | `sql/identification_event_details_migration.sql` and `sql/second_look_migration.sql` applied in production; exact-rank history, private questions, evidence links, review opportunities and idempotent decisions. Candidate decisions never cascade. | Full Python suite, Android unit/lint/connected suite 62/62, iOS model/API suite and hosted suite 89/89 passed. Restored production snapshot rehearsal and repeat application passed. | Exercise offline link/resolve/reopen and verify trigger behavior for web edits and source deletion. |
| HJ-08 | December 13, 2026 · API, Android, iOS, SQL | Additive `sql/field_guide_blind_spots_migration.sql` applied in production; stores photo-view tags and explicit review actions without treating missing tags as biological absence. | Full Python suite, Android unit/lint/connected suite 62/62, parser tests and hosted iOS suite 89/89 passed. Restored production snapshot rehearsal and repeat application passed. | Review suggestions and accessibility on a representative large journal; verify edits/deletions recompute suggestions. |
| HJ-06 | December 13, 2026 · API, Android, iOS, SQL | Additive `sql/trail_medal_history_migration.sql` applied in production; first-unlock history is separate from current eligibility. Historical medal rows were not fabricated at migration time. | Full Python suite, Android unit/lint/connected suite 62/62, medal-domain/model tests and hosted iOS suite 89/89 passed. Restored production snapshot rehearsal and repeat application passed. | Run dry-run and repeat backfill; verify uncertain dates, corrections, deleted evidence and duplicate celebrations. |
| HJ-11 | December 13, 2026 · API, Android, iOS, SQL | Additive `sql/yearbook_migration.sql` applied in production; period editions are derived/cached without rewriting journal history; cover/editorial choices remain owner-scoped. | Full Python suite, Android unit/lint/connected suite 62/62, yearbook parsing/model tests and hosted iOS suite 89/89 passed. Restored production snapshot rehearsal and repeat application passed. | Inspect month/year boundaries, report time zones, PDF/share privacy and rendering for a large synthetic journal. |
| HJ-04 | December 13, 2026 · API, Android, iOS | No migration; compares full-resolution segmented routes using versioned, boundary-clipped metrics and an owner/revision-scoped bounded cache. Detailed directional sections include nearby photo summaries without coordinates. | `tests/test_route_overlap.py`, full Python suite, Android unit/lint/connected suite 62/62, route parser tests and hosted iOS suite 89/89 passed. | Calibrate with curated routes and verify long, paused, looped and mixed-rate imports on physical devices. |
| HJ-10 | December 13, 2026 · API, Android, iOS | No persistent migration; derives personal route coverage and new-vs-prior recorded ground from the owner’s existing routes. No third-party trail network is claimed. | Full Python suite, coverage API/parser tests, Android unit/lint/connected suite 62/62 and hosted iOS suite 89/89 passed. | Validate large journals, route edits/deletions and offline cache behavior; only add mapped-trail gaps when a verified source is selected. |
| HJ-09 | December 13, 2026 · API, Android, iOS | No new persistent atlas rows; fixed 100 m cells and route coverage are derived from existing private records, with unlocated and uncertain evidence kept distinct. | `tests/test_botanical_atlas.py`, full Python suite, Android unit/lint/connected suite 62/62 (including regional-source and section-comparison UI), atlas/coverage model tests and hosted iOS suite 89/89 passed. | Verify regional source coverage, comparison behavior, pagination and route-coverage limits on large journals and physical devices. |

**Production migration record · December 13, 2026.** Supabase had no `supabase_migrations.schema_migrations` history table, so the live schema was inventoried before rollout. Required older prerequisites were present; only the following unapplied, additive files were applied, in this order: `field_checklists_sync_migration.sql`, `inat_review_migration.sql`, `identification_event_details_migration.sql`, `second_look_migration.sql`, `field_guide_blind_spots_migration.sql`, `trail_medal_history_migration.sql`, and `yearbook_migration.sql`. A private custom-format database dump was validated with `pg_restore` and restored into a disposable Supabase Postgres 17 database. All seven migrations applied twice there. After production application, all 17 new tables had RLS enabled and forced, `anon`/`authenticated` had no direct `SELECT` privilege, and `service_role` had the required access. Existing application table row counts matched the restored snapshot; all 17 new tables are empty. The two intended history additions backfilled only known matches, leaving unknown rank values null. No production rows were deleted. Postgres dumps exclude object bytes, so the active R2 object set was exported separately and verified by per-object SHA-256 read-back; the source listing was unchanged during transfer. Supabase Storage was empty, and R2 versioning is disabled, so this backup contains the current object set only. A failed app rollout can be reverted to the prior API revision while retaining this additive schema; destructive schema rollback is not part of routine recovery.

---

# HikeJournal Refactor Roadmap

> Historical product/refactor roadmap. For current release status and next
> work, start with [the active roadmap](docs/roadmaps/CURRENT_STATUS.md).

This roadmap is the practical bridge between "great home-built app" and "stable, flagship-quality product."

## Principles

- Build the flagship surfaces first.
- Stabilize routing and state before adding another large layer of complexity.
- Refactor along real seams, not theoretical purity.
- Keep HikeJournal centered on the archive -> review -> field guide loop.

## Shipped longitudinal layer (v0.7.3)

Photo-led Place Profiles with life-group drill-downs, personal seasonal history,
Field Briefing with public-sightings maps, offline Field Marks, hike comparison,
historical Open-Meteo enrichment, and observation confidence/provenance/history
now share one longitudinal domain layer across Android, the mobile API, and web.
Voice notes and geospatial route-overlap scoring remain future work; see
`docs/longitudinal-intelligence.md` for the exact boundary.
The v0.7.2 patch fixes Android's bodyless weather-enrichment request so the
Journal Add Weather action reaches the companion instead of failing locally.
The v0.7.3 patch hydrates saved weather with the lightweight Library response
and progressively renders Journal photos in larger pages while route data loads
in parallel.

## Phase 1: Flagship Archive

- Goal: make `Library` the centerpiece of the app.
- Why first: it is the primary entry point and the clearest expression of the product.
- Risk: low to medium
- Build first:
  - redesign archive rows and action hierarchy
  - strengthen pagination and grouping UX
  - make standalone sightings feel like a first-class archive lane
  - improve mobile archive scanning
- Stabilize after:
  - extract library helpers from the main app controller
  - centralize archive filtering/grouping utilities

### File targets

- [app.py](app.py)
- [hike_journal/ui/theme.py](hike_journal/ui/theme.py)
- [hike_journal/ui/components.py](hike_journal/ui/components.py)

### Status

- Complete

### What shipped

- Library became a true archive surface instead of a generic list.
- Archive rows, cover-photo presence, and action hierarchy were redesigned.
- Standalone sightings were promoted into their own first-class archive lane.
- Library pagination now applies to outings without treating standalone sightings like just another hike row.
- The top control band was simplified into a clearer archive browsing model:
  - `Everything`
  - `Current outings`
  - `Archived outings`
  - `Everyday`
- Archive actions now read more clearly:
  - primary outing entry
  - supporting map / sightings access
  - separate management action

### Follow-up stabilization still worth doing later

- Extract library helpers from the main controller once the controller/state refactor begins.
- Pull archive filtering/grouping/state into a more dedicated seam.

## Phase 2: Review Inbox

- Goal: turn `Species Review` into a calm, high-throughput review and publish surface.
- Why second: it is the operational heart of the app.
- Risk: medium
- Build first:
  - split review and publish states more clearly
  - improve bulk action ergonomics
  - make alternative iNaturalist suggestions more visual
  - expose posting states more clearly
- Stabilize after:
  - separate selection state logic from rendering
  - extract publishing workflow helpers

### File targets

- [app.py](app.py)
- [hike_journal/services/inat.py](hike_journal/services/inat.py)
- [hike_journal/ui/theme.py](hike_journal/ui/theme.py)

### Status

- In progress

### What is already materially better

- Species Review now has a more compact working header instead of an oversized hero.
- Species Review now separates `Review` and `Publish` into explicit workspace modes instead of always stacking both long flows on one page.
- Review mode now has an explicit queue-state filter, so large queues can be narrowed to waiting / ready / confirmed / rejected work.
- Alternate iNaturalist suggestions are now surfaced inline instead of being buried in a popover.
- Review-state context is clearer at the row level.
- Publishing lane naming and queue structure are more understandable than before.
- Publishing lane now has a clearer queue-state filter, compact summary rail, and denser operator-style row layout.
- Batch actions and posting state visibility are stronger than the earliest version.

### What still does not satisfy the phase goal

- Review and publish are still two long sections stacked on the same page, rather than a truly calm high-throughput inbox.
- Bulk action ergonomics are functional but not yet great for large queues.
- Alternate iNaturalist suggestions exist, but they are not yet visual enough to feel like first-class ranked options.
- Posting state is visible, but not yet woven deeply enough into the triage flow.
- Selection state, pagination state, and workflow logic are still too entangled with rendering.

### What Phase 2 should now focus on

1. Make large-queue work calmer:
   - clearer state grouping
   - faster scan rhythm
   - less repeated chrome
2. Reduce state/render coupling where possible before Phase 5.

## Phase 3: Field Guide

- Goal: make `Species Log` feel like a personal field guide instead of filtered results.
- Why third: it becomes extraordinary once archive and review are already strong.
- Risk: medium
- Build first:
  - move toward master-detail species browsing
  - improve encounter grouping and image discipline
  - add stronger species-level summaries
  - improve viewer handoff from species context
- Stabilize after:
  - pull species-log shaping/grouping into dedicated helpers

### File targets

- [app.py](app.py)
- [hike_journal/ui/components.py](hike_journal/ui/components.py)
- [hike_journal/ui/theme.py](hike_journal/ui/theme.py)

### Status

- In progress

### What is already materially better

- Species Log now behaves more like a field guide and less like a long feed of expandable rows.
- The page now has a master-detail structure:
  - species index on the left
  - focused species record and encounters on the right
- A single species can now stay in focus while you review its encounters, map links, outing links, and reference material.
- Species guide links and summaries are more naturally integrated into the focused record.

### What still does not satisfy the phase goal

- The species index is still fairly utilitarian and could become more visual and more scan-friendly.
- Encounter strips are improved from earlier versions, but they can still feel a bit like app rows rather than beautiful field notes.
- The detail pane could do more with species-level context:
  - posting state
  - richer encounter summaries
  - stronger photo navigation rhythm

### What Phase 3 should now focus on

1. Make the species index feel more like a real field-guide table of contents.
2. Refine encounter presentation so it feels more editorial and less like utility rows.
3. Tighten the species detail pane so the focused record feels unmistakably premium.

## Phase 4: Mobile Shell

- Goal: make the browser experience feel native enough that public/mobile deployment is obvious.
- Why fourth: the information architecture should be settled before we tune the shell around it.
- Risk: medium
- Build first:
  - reduce top-of-page ceremony on small screens
  - tighten tap-target and sticky action behavior
  - improve viewer ergonomics
  - make navigation more thumb-friendly
- Stabilize after:
  - unify responsive patterns across archive, review, map, and viewer

### File targets

- [hike_journal/ui/theme.py](hike_journal/ui/theme.py)
- [app.py](app.py)

## Phase 5: Controller and State Refactor

- Goal: reduce fragility in routing, filters, viewer state, and per-surface orchestration.
- Why now: by this point we will know which abstractions are real.
- Risk: high
- Stabilize first:
  - split page controllers out of the monolithic app controller
  - isolate query-param hydration
  - isolate viewer state and navigation context
  - isolate standalone sightings behavior
- Build after:
  - only small UX upgrades while the seam work is underway

### Status

- In progress

### Stabilization completed

- Moved top-level application orchestration into `hike_journal/application.py`.
- Centralized session defaults in `hike_journal/ui/state.py`.
- Centralized cached repository reads and invalidation in `hike_journal/queries.py`.
- Isolated query-parameter hydration, navigation state, URL construction, and viewer selection in `hike_journal/navigation.py`.
- Isolated standalone-journal activation and record filtering from the main controller.
- Extracted Library, Map, and Species Log renderers behind tested callback contracts.
- Extracted hike Journal and standalone Journal renderers behind one tested `JournalActions` contract.
- Isolated Species Review queue, stage, checkbox, and bulk-selection transitions in `hike_journal/review_state.py`.
- Extracted the Species Review renderer behind a tested `SpeciesReviewActions` contract.
- Characterized publishing classification, filtering, pagination, and selection transitions in `hike_journal/publishing_state.py`.
- Extracted publishing orchestration behind a tested `PublishingActions` contract.
- Removed the Species Log preference-query waterfall by loading main-photo preferences with lightweight observations.
- Added authenticated route verification for Library, Map, Species Log, hike Journal, and standalone Journal.

### Next stabilization seam

1. Replace remaining broad schema fallbacks with explicit capability checks.

### File targets

- [app.py](app.py)
- [hike_journal/services/repositories.py](hike_journal/services/repositories.py)
- [hike_journal/config.py](hike_journal/config.py)

## Phase 6: Data and Safety Cleanup

- Goal: make the app safer and easier to evolve.
- Why last: this is important, but it should follow product-shaping work.
- Risk: medium
- Stabilize first:
  - normalize schema drift
  - audit ownership and visibility rules
  - revisit permissive RLS policies
  - improve test coverage around risky flows

### File targets

- [sql/schema.sql](sql/schema.sql)
- [sql](sql)
- [tests](tests)

## Build vs Stabilize Order

### Build first

1. Library flagship redesign
2. Species Review inbox redesign
3. Species Log field-guide redesign
4. Mobile shell pass

### Stabilize first

1. Controller/state refactor
2. Schema/security/test cleanup

The reasoning is simple: the product already has enough depth. The highest-leverage move now is to make the flagship surfaces exceptional, then do the deeper structural cleanup once we know the product shape we want to preserve.
