# HikeJournal Android design audit

December 1, 2026 · Android 0.12.3 · build 212 · revision 530e966

**Owner review, December 1.** Hikes, Publish, Sightings Map and Trail Medals are approved as shipped. The approved refinements to Field Guide, Species Review, journal covers, celebrations, sharing, planning pages, tracking and scientific names are implemented in the Android working tree. The themed launcher also uses the supplied single-color leaf artwork.

[Side-by-side visual comparison](android-artboard-comparison.jpg) · [Android theme](../../android/app/src/main/java/com/hikejournal/app/ui/theme/Theme.kt) · [Brand assets and Android conventions](../../design/hikejournal-brand/README.md)

## Basis for the verdicts

I reviewed the 20-page Illustrator file, the two brand boards, the mobile screen exports, the supplied logo and icon artwork, the current Compose screen implementations and the packaged fonts in the 0.12.3 APK. The mobile references cover six destinations, with two additional medal-sheet states. Website.jpg depicts the website. On Artboard 14 the finished Sightings Map masthead sits above a reference screenshot of the older map interface.

The comparison image uses archived 0.8.49 Android captures. Android Debug Bridge could not open its local listener in this session, so the current revision was audited through source and resources. Wrapping at large font scales, bitmap appearance under launcher masks, exact crops on different devices and current screen dimensions still need on-device verification. Sample species, dates, progress totals and photos vary with journal data. I judged image placement, crop behavior and legibility.

## Shared design decisions

| Element | Finding | Disposition |
|---|---|---|
| UI typography | The Illustrator file names Quicksand-Light and the Quicksand variable font. Android maps the derived family to real 350, 400, 500, 600 and 700 weights. All five files match the APK byte for byte. | Keep Quicksand for navigation, controls, page titles and supporting copy. Use bold selectively to restore hierarchy. |
| Editorial typography | Hero titles in the artboards visibly use a serif. Android uses Cormorant Garamond and ships the 400, 600 and 700 files. The exact serif family used for the artwork could not be established. | Keep the existing serif treatment. Exact family approval requires the designer’s identification. |
| Palette and texture | Forest #324223 and fern #AECE76 are present in the supplied vectors. The Android theme also has trail orange #D17D42 and parchment #F5F1E7. The shared header uses the green contour image. The artboards use pure white for specific sections. | Apply white to the Species Review decision panel so the parchment footer is distinct. Follow the owner decisions below for each main screen. |
| Small orange text | White on Trail is 3.12:1. Trail on Parchment is 2.77:1. These combinations occur on hero badges and list metadata. | For improved readability, the existing TrailBadge #A6552D with white gives 5.30:1. TrailText #97512A on parchment gives 5.28:1. This is an intentional accessibility adjustment to the brighter artwork. Keep bright orange for the large add action. |
| Navigation icons | All ten green and white Android vector path lists match the corresponding supplied SVG paths exactly. The app selects fern for the current destination and white artwork for the others. | Keep the artwork and active-state behavior. |
| Symbol and lettering | The normal launcher and shared page mark use the fern-outline leaf with forest fill and white bars. The exported horizontal logo has custom uppercase HIKE JOURNAL lettering on two lines alongside the leaf. Android draws a single-line HikeJournal in bold Quicksand. The project documents this as a deliberate Android convention. The Hikes JPG itself uses the older “Hiking Journal” wording. | Keep the Android convention unless Theresa’s exported lockup should govern branded placements. If exact artwork is required, change BrandWordmark and both bitmap share renderers together. Keep ordinary page titles, such as Field Guide, as live text. |
| Themed launcher | The standard and round adaptive icons now have a dedicated monochrome layer drawn from the supplied single-color leaf path. | Resource compilation and linking passed. The appearance under light and dark launcher masks still needs a device check. |

## Your decisions and their status

| Screen | Decision | Result |
|---|---|---|
| Hikes | Accepted as shipped | Current search band, header, actions, list and navigation approved. |
| Field Guide | Three approved changes | Collection common names now use Quicksand Bold (700). The right-hand count uses forest #324223. The idle search outline uses the same forest as the focused outline. |
| Species Review | Separate the Important footer | The decision panel above the footer now has a white background. The footer retains parchment #F5F1E7. This works for both waiting-for-ID and candidate-selection states. |
| Publish | Accepted as shipped | All tabs, confirmation, typography, surfaces and action order approved. |
| Sightings Map | Accepted as shipped | Its compact toolbar is the Android reference for related maps. |
| Trail Medals | Accepted as shipped | Gallery, navigation, earned sheet and locked sheet approved. |
| Individual hike and Everyday journal | Larger wordmark implemented | Both use JournalHero. Its outer 20dp inset now leaves 160 × 52dp available for the leaf and lettering. |

### Individual hike and Everyday journal comparison

![Current and proposed wordmark space over the same journal cover photo](journal-header-comparison.png)

The **hero** is the large cover photo at the top of an individual journal. The **wordmark** is the leaf and “HikeJournal” in its lower-left corner. The dotted line shows the space available to draw them. Both examples use the same cover, a 330dp-high header, a 20dp inset and default text scaling. The illustration isolates the branding and omits the toolbar controls.

The left image reconstructs the earlier layout. Padding reduced the available area to 120 × 12dp. The right image illustrates the implemented layout. The inset surrounds the 160 × 52dp allocation, the leaf draws at about 30dp and the lettering at about 17sp at default scale. Both images are layout reconstructions.

## Discoveries, returning species and milestones

All four events render through FieldCelebrationDialog. On a photo-backed card the top panel shows one to three real photos. Below it the species/event title uses Cormorant, the explanatory copy and labels use Quicksand, and the surface is forest. Photo-backed cards now show the supplied leaf beside the event label. An event without photos centers the wordmark on the contour artwork. The [earlier New Species capture](../release-evidence/android-v0.8.49-discovery-copy/new-species.png) documents the previous appearance.

| User-visible event | Implemented treatment |
|---|---|
| **Welcome Back** | Leaf beside the rediscovery label, fern Continue button and forest lettering. The sighting photo, days-apart count and encounter count stay prominent. |
| **New to your Field Guide / New Species** | Shared leaf and button treatment. Earned medals use their catalog ID to display the corresponding Trail Medals seal. Progress toward a future medal uses text. |
| **The Field Notes Are In / possible new species** | One to three photos appear above the review action. The green contour is visible in any panel whose photo is absent or fails to load. |
| **Trail Milestone / first or nth hike** | The celebration shows the earned hike medal alongside its title and requirement. Its colors and symbol come from the same renderer as the medal gallery. |

Forest lettering on the fern action has calculated contrast of **6.13:1**, up from **2.68:1** for Paper on Trail orange.

## Place profiles and related field pages

| Screen or state | Implemented treatment |
|---|---|
| Place profile with visits | The visit cover, shaded photo, leaf wordmark and editorial place name sit above the parchment weather, gauges, routes and history sections. |
| Place profile without a usable cover | Theresa’s contour artwork fills the header while a cover is loading, absent or unavailable. |
| Field briefing | The first illustrated species supplies the header when available. The contour supplies the fallback. |
| Hike comparison | The same header uses the outing cover or contour. The three field pages now use a 360dp minimum height and can grow for a long title or larger system text. |

[Shared place-page implementation](../../android/app/src/main/java/com/hikejournal/app/ui/LongitudinalScreens.kt) · [Archived planning profile](../release-evidence/android-v0.8.49-design-alignment/screens/10-place-profile.webp) · [Celebration renderer](../../android/app/src/main/java/com/hikejournal/app/ui/FieldCelebrationDialog.kt) · [Event definitions](../../android/app/src/main/java/com/hikejournal/app/data/Celebrations.kt)

## Remaining Android screens and overlays

“Good” here means the implementation follows the established Android typography, color and imagery conventions. These are source-level judgments. Recommendations for these screens extend the closest relevant design, and have a different basis from a direct artboard discrepancy.

| Screen or state | Verdict | Evidence and action |
|---|---|---|
| Google sign-in | Good under the Android wordmark convention | Patterned setup header, shared type and fern primary action. The operating-system account selector has its own styling. |
| State selection | Good | Same setup header and type hierarchy as sign-in, with state selection and location controls. |
| Getting Started walkthrough | Good | Repeated patterned header, page counter, progress and CTA form a consistent set across the guide. |
| Identification Safety · first run and Settings | Explicit font exception | Body, acknowledgement and reminder use Source Sans 3 at real medium/semibold weights. The title uses Cormorant. The original change was made for readability. To standardize, compare Quicksand 500/600 at the same 18sp/28sp before adopting it. The shared reminder also affects Review, Publish and direct photo identification. |
| Hike journal and Everyday journal detail | Implemented | The larger wordmark treatment is illustrated above. |
| Create entry, hike editor, add media and delete confirmation | Good | Themed sheets, editorial headings, neutral form surfaces and clear primary actions. Existing and new hikes share the editor. |
| Phone-original media picker and album grid | Good | Thumbnail-first grid, brand selection state and clear empty/permission views. Preserve the GPS-safe LocalMediaPickerDialog and LocalMediaLibrary path. |
| Photo/video detail, fullscreen viewer and player | Good as a media surface | The dark surround and photo overlays keep the image readable. Detail uses the leaf and brand text styles. Maintain dark media controls. |
| Direct photo ID and assign/edit known species | Good with safety-font exception | Themed candidate selection and search dialogs. The direct ID reminder inherits the safety-specific family. |
| Nearby Field List | Good | Same branded header and tabs as Collection. Discovery rows preserve a regular observation photo or reference specimen, italic scientific name and frequency. Keep the distinction between an observed and reference photo. |
| Field Quests · list, quest detail and taxon preview | Good | Saved quests show the lead taxon image, a FIELD QUEST fallback tile and focus progress. In the taxon preview, the YOUR OBSERVATION and REFERENCE SPECIMEN labels correctly distinguish photo origins. Rename, archive and delete can retain their themed dialogs. |
| Species detail and edibility section | Implemented | Species photo, editorial common name, italic taxonomy and themed evidence labels fit. The food-use popup reached from a photo now uses an italic scientific-name subtitle. Keep the existing warnings, source links and meaning of status colors. |
| Compare species | Good | Parchment, patterned toolbar and two balanced specimen columns match the visual language. A smaller back toolbar is appropriate for a comparison dialog. |
| Hike, life group and observation filters, sort and selection sheets | Good | Themed selection controls and editorial headings. The parent screen carries the brand masthead. |
| Plan a visit / place browser | Good | The themed picker uses editorial heading and search. |
| Choose outings to compare | Good | The themed comparison picker precedes the full comparison page assessed above. |
| Hike map / photo location | Good | Compact translucent moss header, outing title, back and layer controls follow the accepted map convention. |
| Nearby and quest sightings maps | Implemented | The compact map toolbar now uses an italic scientific-name subtitle matching the discovery row that opens it. Keep sighting/route colors distinct. |
| Map display, offline packs and selected-photo preview | Good | Themed sheets/preview preserve imagery, selection and map visibility. These controls do not need separate full-size headers. |
| Live tracking, preflight and field mark | Implemented | The large MARK action now uses a fern button with forest text alongside the leaf, forest controls and semantic GPS colors. Keep pause, end and GPS state colors distinct. |
| Route replay | Good | Dark map overlays, light controls and playback accents suit a map-first view. App-drawn mile numbers use system sans-serif. Treat route numerals as map symbology and keep them readable at three digits. |
| Review batch ID and Publish batch planner | Good | Secondary workflows inherit the parent screen’s theme and use editorial section headings. Preserve action availability, progress and feedback when changing parent panels. |
| Tracking notification | Good | Uses a dedicated small tracking glyph and forest accent. Android controls the system notification typography and layout. |
| Share outing | Implemented | The preview and photo selection sit under the compact Android wordmark. The primary action uses forest text on fern. |
| Share day / multiple hikes | Implemented | The outing-share header and button treatment carry through to multi-hike selection, per-outing keepsakes and photo counts. |
| Share species | Implemented | The species share dialog uses the same compact wordmark and fern primary action. |
| Exported keepsake cards | Good | The actual bitmap renderers load the leaf, packaged Quicksand and Cormorant. Preserve those assets in the exported image. The dialog changes apply to the share interface. |
| Settings, add place, trail overlays, gauge finder, sync attention and confirmations | Good | Themed dialogs/sheets and editorial headings provide consistent utility screens. Keep the Settings, add-place and gauge forms quiet. Their forest actions, themed type and status-specific warnings are appropriate for utility dialogs. |
| Library/journal loading, empty media and empty queues | Good | Loading indicators and empty headings inherit the theme. Empty library uses the mountain illustration. Review and Publish supply queue-specific empty states. No additional masthead is needed. |
| Inline sync strip, retry/discard, errors and notices | Good | The strip carries status semantics and opens a themed attention sheet. Preserve the distinct warning and retry treatments. |
| Food-use detail popup | Implemented | Its scientific-name subtitle now uses the italic treatment from the species record. Keep its parchment panel, evidence text and source links. |
| Onboarding walkthrough pages | Good across all four | Intro, tracking, recording a find and revisiting/sharing repeat the same patterned header, moss icon on lichen, bold Quicksand title and step progress. |

## Verification

- Compiled all changed Android production Kotlin files with the Kotlin 2.0.21 Compose compiler against the project’s cached debug classpath. The compiler reported the existing location API deprecation in SpeciesScreens.
- Ran 88 JVM tests covering the UI logic, discoveries, medal thresholds, sharing, tracking and species data. All passed, including checks for the catalog IDs on earned species and hike medals.
- Compiled the Android resource directory and linked it with AAPT2 against Android API 36, including the standard and round adaptive icons. Checked the diff for whitespace errors.
- A full Gradle build was attempted. The sandbox blocked the daemon’s local socket, and ADB listed no connected device. Current-device screenshots, launcher mask appearance and large-text rendering still need a visual check.

## Source entry points

All paths below are under android/app/src/main/java/com/hikejournal/app/ui unless noted.

| Area | Source |
|---|---|
| Brand, font roles and navigation | Branding.kt, theme/Theme.kt, TopNavigation.kt |
| Hikes, journal, setup, settings and route visibility | HikeJournalApp.kt · LibraryScreen, SearchLine, JournalHero and the TopNavigation visibility condition |
| Guide, Review and Publish | SpeciesScreens.kt · SpeciesIndexRow and SpeciesHero. SpeciesReviewScreen.kt · no-candidates panel. PublishingScreen.kt · observation card and confirmation. |
| Maps and medals | SightingsMapScreen.kt, HikeMapScreen.kt, QuestSightingsMapScreen.kt, BadgesScreen.kt · MedalSeal and BadgeDetailSheet |
| Exceptions and bitmap outputs | IdentificationSafetyScreen.kt, HikeShareDialog.kt, SpeciesShareDialog.kt, android/app/src/main/res/mipmap-anydpi-v26 |
