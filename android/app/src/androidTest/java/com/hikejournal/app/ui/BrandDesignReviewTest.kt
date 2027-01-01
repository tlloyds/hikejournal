package com.hikejournal.app.ui

import android.view.View
import android.view.ViewGroup
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.geometry.LatLng
import java.util.concurrent.atomic.AtomicReference
import android.graphics.Bitmap
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.isDisplayed
import androidx.lifecycle.Lifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import com.hikejournal.app.AppState
import com.hikejournal.app.data.*
import com.hikejournal.app.ui.theme.HikeJournalTheme
import com.hikejournal.app.ui.theme.Parchment
import java.io.File
import java.time.Instant
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Exercise the actual composables with local fixtures; no account or production writes. */
class BrandDesignReviewTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val imageUrl: String by lazy {
        val file = File(context.cacheDir, "brand-design-hike.jpg")
        instrumentation.context.assets.open("design/hike.jpg").use { source -> file.outputStream().use { source.copyTo(it) } }
        file.toURI().toString()
    }
    private val hike get() = Hike("design-hike", "Bronson Pine Walk", "2026-11-10", 5.7,
        locationName = "Charles H. Bronson State Forest", notes = "A quiet morning on the trail.",
        isArchived = false, coverUrl = imageUrl, photoCount = 16, speciesCount = 8)
    private val photo get() = Photo("design-photo", hike.id, imageUrl.removePrefix("file:"), "Along the pine trail", "2026-11-10", null,
        28.65, -81.02, 800, 800, "image/jpeg", "complete", species = emptyList())
    private val species get() = SpeciesRecord("smartweed", 1, "Swamp smartweed", "Persicaria hydropiperoides",
        "species", "Plantae", "", "", 4, 2, listOf(hike.id), emptyMap(), emptyMap(), emptyMap(),
        "2026-11-10", imageUrl)
    private val review get() = ReviewItem("design-review", photo, hike.id, hike.title, hike.hikeDate,
        hike.locationName, "pending", null, emptyList())

    @Composable private fun Frame(destination: TopDestination, content: @Composable () -> Unit) {
        HikeJournalTheme {
            Box(Modifier.fillMaxSize().background(Parchment)) {
                content()
                TopNavigation(destination, {}, Modifier.align(Alignment.BottomCenter),
                    onAdd = if (destination == TopDestination.Archive) ({}) else null)
            }
        }
    }
    private fun capture(name: String) {
        rule.waitForIdle()
        // Let Coil's local-file request and Android's native window reach the display.
        instrumentation.waitForIdleSync()
        SystemClock.sleep(800)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/HikeJournal-design-review")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        instrumentation.uiAutomation.takeScreenshot().let { bitmap ->
            context.contentResolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    private fun assertHeadingFits(text: String) {
        rule.onAllNodesWithText(text)[0].assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            val results = mutableListOf<TextLayoutResult>()
            action(results)
            val layout = results.single()
            assertFalse("Heading clipped: $text, size=${layout.size}, width=${layout.didOverflowWidth}, height=${layout.didOverflowHeight}, right=${layout.getLineRight(0)}", layout.hasVisualOverflow)
        }
    }

    @Test fun hikesHeaderSearchAndNavigation() {
        rule.setContent { Frame(TopDestination.Archive) {
            LibraryScreen(AppState(hikes = listOf(hike, hike.copy(id = "older", title = "Hidden Pond")), isLoading = false),
                null, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        } }
        assertHeadingFits("HikeJournal")
        rule.onNodeWithContentDescription("Add hike or everyday sighting").assertIsDisplayed()
        capture("01-hikes")
        rule.onNodeWithText("Hidden Pond").performScrollTo().assertIsDisplayed()
        capture("27-hikes-list")
    }

    @Composable private fun FieldGuide(
        records: List<SpeciesRecord>,
        preferences: SpeciesCollectionPreferences = SpeciesCollectionPreferences(),
        nearby: NearbySpecies? = null,
        onSave: (List<Long>) -> Unit = {},
        loadSpecies: suspend (String, Boolean) -> SpeciesRecord = { key, _ -> records.first { it.key == key } },
        onPreferences: (SpeciesCollectionPreferences) -> Unit = {},
    ) {
        Frame(TopDestination.Species) {
            SpeciesIndexScreen(
                species = records, hikes = listOf(hike), locations = emptyList(), locationsLoading = false,
                fieldChecklists = emptyList(), unassignedFieldChecklists = emptyList(), unassignedChecklistNeedsReview = false,
                discoveryAreas = emptyList(), nearbySpecies = nearby, quests = emptyList(),
                questMapQuest = null, questMapTaxon = null, questSightingsMap = null, initialNearbyAreaName = null,
                loading = false, discoveryLoading = false, savingQuest = false, offline = false, discoveryNotice = null,
                questMapLoading = false, questMapNotice = null, onRefresh = {}, onRefreshDiscovery = {}, onOpenDiscovery = {},
                onOpenChecklists = {}, onCreateChecklist = { _, _ -> null }, onUpdateChecklist = {},
                onDeleteChecklist = {}, onAdoptUnassignedChecklists = {}, searchChecklistSpecies = { emptyList() },
                onLoadNearby = { _, _, _, _, _, _, _ -> }, onSaveQuest = { _, _, ids, _ -> onSave(ids) }, onSaveQuestFocus = { _, _ -> },
                onRenameQuest = { _, _ -> }, onArchiveQuest = {}, onDeleteQuest = {}, onOpenNearbyMap = { _, _ -> },
                onOpenQuestMap = { _, _ -> }, onRefreshQuestMap = {}, onCloseQuestMap = {}, onInitialAreaConsumed = {},
                collectionPreferences = preferences, onCollectionPreferencesChange = onPreferences,
                loadSpeciesForComparison = loadSpecies, onOpenSpecies = { _, _, _ -> })
        }
    }

    @Test fun fieldGuideAndTabs() {
        rule.setContent { FieldGuide(listOf(species)) }
        assertHeadingFits("Field Guide")
        rule.onNodeWithText("Jump to…").assertDoesNotExist()
        rule.onNodeWithContentDescription("Species quick jump").assertDoesNotExist()
        capture("02-field-guide")
        rule.onNodeWithText("FIELD QUESTS").performClick()
        rule.onNodeWithText("Field Quests").assertIsDisplayed()
    }

    @Test fun nearbyJournalSightingCanBeSelectedForAQuest() {
        val nearby = parseNearbySpecies("""
            {"area":{"id":"lake","name":"Lake Trail","radius_km":10},
             "period":{"target_date":"2026-08-10","label":"Jul · Aug · Sep"},
             "progress":{"total_count":1,"collected_count":1},
             "taxa":[{"taxon_id":37,"common_name":"Limpkin","scientific_name":"Aramus guarauna",
                      "personal_days":2,"collected":true,"frequency_band":"From your journal",
                      "match_reason":"You recorded this near Lake Trail on 2 days.",
                      "collection_photo_url":"$imageUrl"}]}
        """)
        var saved = emptyList<Long>()
        rule.setContent { FieldGuide(listOf(species), nearby = nearby, onSave = { saved = it }) }
        rule.onNodeWithText("NEARBY").performClick()
        val list = rule.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("Limpkin"))
        rule.onNodeWithText("YOUR JOURNAL · 2 DAYS NEARBY").assertIsDisplayed()
        rule.onNodeWithText("Limpkin").performClick()
        rule.onNodeWithText("You recorded this near Lake Trail on 2 days.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("Select").performClick()
        rule.onNodeWithText("Save quest").performClick()
        rule.runOnIdle { assertTrue(saved == listOf(37L)) }
    }

    @Test fun journalBriefingShowsSeasonalEvidenceAndPublicMapLabel() {
        val briefing = parseFieldBriefing("""
            {"area":{"name":"Lake Trail","radius_km":10},"target_date":"2026-08-10",
             "period":{"label":"Jul · Aug · Sep"},"source":{"provider":"HikeJournal + iNaturalist"},
             "sections":[{"title":"From your journal","items":[
                {"key":"taxon:37","taxon_id":37,"common_name":"Limpkin","personal_days":2,
                 "reference_photo":{"url":"$imageUrl"},"collected":true,"collection_photo_url":"$imageUrl",
                 "reasons":["You recorded this near Lake Trail on 2 days."]}]}]}
        """)
        rule.setContent { HikeJournalTheme { FieldBriefingScreen(briefing, false, {}, {}, {}) } }
        rule.onNodeWithText("Your journal + iNaturalist", substring = true).assertIsDisplayed()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("iNaturalist map"))
        rule.onNodeWithText("You recorded this near Lake Trail on 2 days.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Species details").performClick()
        rule.onNodeWithText("YOUR OBSERVATION").assertIsDisplayed()
    }

    @Test fun fieldGuideEdibleFilterKeepsSpeciesWithToxicParts() {
        val source = FoodUseSource(
            "Field Guide fixture", "1", "https://example.test/plants",
            "Fixture author", "Fixture publisher", "Fixture license", null, "",
        )
        val coralBean = species.copy(
            key = "coral-bean", taxonId = 123L, commonName = "Coral bean", scientificName = "Erythrina herbacea",
            edibility = EdibilityReference(
                123L, "Erythrina herbacea", "species", "fixture", FoodUseStatus.Documented, ToxicityStatus.DocumentedConcern,
                false, true, listOf("Flowers"), null, null, listOf(source), Instant.now().plusSeconds(300), true,
                listOf(
                    PlantPartEvidence("Flowers", PlantPartEvidenceKind.Edible, null, source),
                    PlantPartEvidence("Seeds", PlantPartEvidenceKind.Toxic, null, source),
                ),
            ),
            edibilityReferenceEnabled = true,
            edibilityDatasetVersion = "fixture",
        )
        rule.setContent { FieldGuide(listOf(coralBean, species)) }
        val guideList = rule.onNode(hasScrollToIndexAction())
        guideList.performScrollToNode(hasText("Toxic parts"))
        rule.onNodeWithText("Coral bean").assertIsDisplayed()
        rule.onNode(hasText("Edible parts") and hasText("Toxic parts")).assertIsDisplayed()
        capture("28-field-guide-edibility")
        val edibleFilter = hasText("Edible") and isSelectable()
        guideList.performScrollToNode(edibleFilter)
        rule.onNode(edibleFilter).performClick()
        guideList.performScrollToNode(hasText("Toxic parts"))
        rule.onNodeWithText("Coral bean").assertIsDisplayed()
        rule.onNodeWithText("Swamp smartweed").assertDoesNotExist()
        guideList.performScrollToNode(edibleFilter)
        rule.onNode(edibleFilter).performClick()
        guideList.performScrollToNode(hasText("Swamp smartweed"))
        rule.onNodeWithText("Swamp smartweed").assertIsDisplayed()
    }

    @Test fun fieldGuideComparesTwoSpeciesAcrossSearchesAndReturnsToSelection() {
        val white = species.copy(
            key = "white-wood-aster", commonName = "White wood aster", scientificName = "Eurybia divaricata",
        )
        val blue = species.copy(
            key = "blue-wood-aster", commonName = "Blue wood aster", scientificName = "Symphyotrichum cordifolium",
        )
        val newEngland = species.copy(
            key = "new-england-aster", commonName = "New England aster", scientificName = "Symphyotrichum novae-angliae",
            coverUrl = "",
        )
        val preferences = mutableStateOf(SpeciesCollectionPreferences(query = "white wood"))
        rule.setContent { FieldGuide(listOf(white, blue, newEngland), preferences.value) { preferences.value = it } }

        fun reveal(record: SpeciesRecord) = (isToggleable() and hasText(record.commonName)).let { row ->
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(row)
            rule.onNode(row).assertIsDisplayed()
        }

        rule.onNodeWithText("Compare").performClick()
        rule.onNodeWithText("Compare species").assertIsNotEnabled()
        reveal(white).performClick()
        rule.onNodeWithText("Compare species").assertIsNotEnabled()
        rule.runOnIdle { preferences.value = preferences.value.copy(query = "Symphyotrichum") }
        reveal(blue).performClick()
        reveal(newEngland).assertIsNotEnabled()
        rule.onNodeWithText("Compare species").assertIsDisplayed().assertIsEnabled().performClick()

        val firstPhoto = rule.onNodeWithContentDescription("Field photo of ${white.commonName}").assertIsDisplayed()
        val secondPhoto = rule.onNodeWithContentDescription("Field photo of ${blue.commonName}").assertIsDisplayed()
        val left = firstPhoto.getUnclippedBoundsInRoot()
        val right = secondPhoto.getUnclippedBoundsInRoot()
        assertTrue(left.right < right.left)
        val widthDifference = (left.right - left.left) - (right.right - right.left)
        assertTrue(left.top == right.top && abs(widthDifference.value) < 1f)
        val inComparison = hasAnyAncestor(isDialog())
        rule.onNode(inComparison and hasText(white.scientificName)).assertIsDisplayed()
        rule.onNode(inComparison and hasText(blue.scientificName)).assertIsDisplayed()
        capture("species-compare")

        rule.onNodeWithContentDescription("Back to species selection").performClick()
        rule.onNodeWithContentDescription("Remove ${white.commonName}").assertIsDisplayed().performClick()
        rule.onNodeWithText("Compare species").assertIsNotEnabled()
        reveal(newEngland).performClick()
        rule.onNodeWithText("Compare species").performClick()
        rule.onNodeWithText("No photo").assertIsDisplayed()
        rule.onNode(inComparison and hasText(newEngland.scientificName)).assertIsDisplayed()
        rule.onNodeWithContentDescription("Back to species selection").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Compare species").assertDoesNotExist()
    }

    @Test fun speciesComparisonSwipesEachGalleryAndCanRetryOneSide() {
        val first = species.copy(key = "first", commonName = "First species")
        val second = species.copy(key = "second", commonName = "Second species")
        fun encounters(count: Int): List<Encounter> = List(count) { index ->
            Encounter(photo.copy(id = "still-$index", url = imageUrl), hike.id, hike.title, hike.hikeDate, "", null)
        }
        val left = encounters(3)
        val clip = left.first().copy(photo = photo.copy(id = "clip", contentType = "video/mp4", url = "fixture.mp4"))
        val rightResponse = CompletableDeferred<Unit>()
        rule.setContent {
            FieldGuide(listOf(first, second), loadSpecies = { key, forceRefresh ->
                if (key == first.key) {
                    first.copy(encounters = listOf(clip) + left + left.first())
                } else {
                    rightResponse.await()
                    check(forceRefresh) { "Fixture photo request failed" }
                    second.copy(encounters = encounters(2))
                }
            })
        }

        rule.onNodeWithText("Compare").performClick()
        listOf(first, second).forEach { record ->
            val row = isToggleable() and hasText(record.commonName)
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(row)
            rule.onNode(row).performClick()
        }
        rule.onNodeWithText("Compare species").performClick()
        val firstGallery = rule.onNodeWithContentDescription("Photos of ${first.commonName}")
        val secondGallery = rule.onNodeWithContentDescription("Photos of ${second.commonName}")
        fun position(number: Int, total: Int) = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, "Photo $number of $total",
        )
        firstGallery.assert(position(1, 3))
        secondGallery.assert(position(1, 1))
        firstGallery.performTouchInput { swipeLeft() }.assert(position(2, 3))
        secondGallery.assert(position(1, 1))

        rightResponse.complete(Unit)
        rule.onNodeWithContentDescription("Retry photos of ${second.commonName}").performClick()
        secondGallery.assert(position(1, 2))
        secondGallery.performTouchInput { swipeLeft() }.assert(position(2, 2))
        firstGallery.assert(position(2, 3))
        firstGallery.performTouchInput { swipeRight() }.assert(position(1, 3))
        secondGallery.assert(position(2, 2))
    }

    @Test fun fieldGuideJumpIsOnDemandAndFollowsSelectedSort() {
        val records = (0 until 52).map { index ->
            species.copy(
                key = "field-$index",
                commonName = "${'A' + index / 2} field species ${index.toString().padStart(3, '0')}",
                scientificName = "${'Z' - index / 2} latin name ${index.toString().padStart(3, '0')}",
                encounterCount = index + 1,
            )
        }
        val preferences = mutableStateOf(SpeciesCollectionPreferences())
        rule.setContent { FieldGuide(records, preferences.value) { preferences.value = it } }
        rule.onNodeWithText("Jump to…").assertIsDisplayed()
        rule.onNodeWithContentDescription("Species quick jump").assertDoesNotExist()
        capture("22-field-guide-clean-index")
        rule.onNodeWithText("Jump to…").performClick()
        rule.onNodeWithText("Jump to species").assertIsDisplayed()
        capture("23-field-guide-jump-sheet")
        rule.onNodeWithContentDescription("Species jump choices").performScrollToIndex(25)
        rule.onNodeWithContentDescription("Jump to Z").performClick()
        rule.onNodeWithText("Jump to species").assertDoesNotExist()
        rule.waitUntil(5_000) { rule.onNodeWithText("Z field species 050").isDisplayed() }
        rule.onNodeWithContentDescription("Species quick jump").assertDoesNotExist()
        capture("24-field-guide-after-jump")

        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        rule.runOnIdle { preferences.value = preferences.value.copy(sort = SpeciesSort.ScientificName) }
        rule.onNodeWithText("Jump to…").performClick()
        rule.onNodeWithContentDescription("Species jump choices").performScrollToIndex(25)
        rule.onNodeWithContentDescription("Jump to Z").performClick()
        rule.waitUntil(5_000) { rule.onNodeWithText("A field species 000").isDisplayed() }
        rule.onNodeWithText("Jump to species").assertDoesNotExist()

        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        rule.runOnIdle { preferences.value = preferences.value.copy(sort = SpeciesSort.MostRecent) }
        rule.onNodeWithText("Jump to…").performClick()
        rule.onNodeWithContentDescription("Jump to item 52").performClick()
        rule.waitUntil(5_000) { rule.onNodeWithText("Z field species 051").isDisplayed() }
        rule.onNodeWithText("Jump to species").assertDoesNotExist()
    }

    @Test fun hikesShortcutLabelsStaySingleLineOnCompactWidths() {
        val width = mutableStateOf(320.dp)
        val fontScale = mutableStateOf(1f)
        var plans = 0
        var medals = 0
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale.value)) {
                HikeJournalTheme {
                    Box(Modifier.width(width.value).statusBarsPadding()) {
                        LibraryActionStrip({ plans++ }, { medals++ })
                    }
                }
            }
        }
        for (phoneWidth in listOf(320.dp, 360.dp, 393.dp)) {
            for (scale in listOf(1f, 1.3f)) {
                rule.runOnIdle { width.value = phoneWidth; fontScale.value = scale }
                for (label in listOf("PLAN MY NEXT HIKE", "VIEW MY TRAIL MEDALS")) {
                    rule.onNodeWithText(label).assertIsDisplayed()
                        .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                            val results = mutableListOf<TextLayoutResult>()
                            action(results)
                            val layout = results.single()
                            org.junit.Assert.assertEquals("Wrapped $label at $phoneWidth / $scale", 1, layout.lineCount)
                            assertFalse("Clipped $label at $phoneWidth / $scale: size=${layout.size}, width=${layout.didOverflowWidth}, height=${layout.didOverflowHeight}, font=${layout.layoutInput.style.fontSize}, line=${layout.layoutInput.style.lineHeight}, paragraph=${layout.multiParagraph.width}, intrinsic=${layout.multiParagraph.maxIntrinsicWidth}", layout.hasVisualOverflow)
                        }
                }
                if (phoneWidth == 320.dp) capture(if (scale == 1f) "20-hikes-shortcuts-320" else "21-hikes-shortcuts-large-type")
            }
        }
        rule.onNodeWithText("PLAN MY NEXT HIKE").performClick()
        rule.onNodeWithText("VIEW MY TRAIL MEDALS").performClick()
        org.junit.Assert.assertEquals(1, plans)
        org.junit.Assert.assertEquals(1, medals)
    }

    @Test fun reviewActionsAndSafetyFooter() {
        rule.setContent { Frame(TopDestination.Review) {
            SpeciesReviewScreen(listOf(review), false, null, null, false, null, true, false,
                {}, { _, _, _ -> }, {}, {}, {}, {}, {}, {})
        } }
        assertHeadingFits("Species Review")
        rule.onNodeWithText("Batch ID").assertDoesNotExist()
        capture("03-review-header")
        rule.onNodeWithText("Identify this sighting").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Skip for now").performScrollTo()
        capture("04-review-actions")
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        rule.onNodeWithText(IdentificationSafetyNotice.Reminder).assertIsDisplayed()
        capture("14-review-footer")
    }

    @Test fun batchIdIsAvailableOnlyOnWaitingObservationsWithMultipleWaitingIds() {
        val queue = mutableStateOf(listOf(review))
        val offline = mutableStateOf(false)
        val second = review.copy(id = "second-waiting", photo = photo.copy(id = "second-photo"))
        val third = review.copy(id = "third-waiting", photo = photo.copy(id = "third-photo"))
        rule.setContent { Frame(TopDestination.Review) {
            SpeciesReviewScreen(queue.value, false, null, null, false, null, true, offline.value,
                {}, { _, _, _ -> }, {}, {}, {}, {}, {}, {})
        } }
        rule.onNodeWithText("Batch ID").assertDoesNotExist()
        // Suggested observations do not offer batch identification, even while
        // two other observations are waiting for their first suggestion.
        rule.runOnIdle {
            queue.value = listOf(review.copy(candidates = listOf(
                ReviewCandidate(1, "Swamp smartweed", "Persicaria hydropiperoides", 0.9),
            )), second, third)
        }
        rule.onNodeWithText("Batch ID").assertDoesNotExist()
        rule.runOnIdle { queue.value = listOf(review, second); offline.value = true }
        rule.onNodeWithText("Batch ID").performScrollTo().assertIsNotEnabled()
        rule.runOnIdle { offline.value = false }
        rule.onNodeWithText("Batch ID").performScrollTo().assertIsEnabled()
        capture("19-review-batch-id")
        rule.onNodeWithText("Batch ID").performClick()
        rule.onNodeWithText("Plan batch IDs").assertIsDisplayed()
    }

    @Test fun publishTabsAndPublicConfirmation() {
        var submitted = false
        val item = PublishItem("publish", photo, hike.id, hike.title, hike.hikeDate, hike.locationName, 1,
            species.commonName, species.scientificName, "ready", null, "", null, false, listOf("publish"), 1)
        rule.setContent { Frame(TopDestination.Publish) {
            PublishingScreen(PublishQueue(true, 1, 0, 0, listOf(item)), listOf(hike), false, null, false, null, null, false,
                {}, { _, _ -> submitted = true }, { _, _ -> }, {}, {}, {})
        } }
        assertHeadingFits("Publish")
        capture("05-publish-header")
        rule.onNodeWithText("Publish now").performScrollTo()
        rule.onNodeWithText("Publish now").assertIsDisplayed().performClick()
        capture("06-publish-confirmation")
        rule.waitUntil(5_000) { rule.onNodeWithText("Publish publicly").isDisplayed() }
        rule.onNodeWithText("Publish publicly").assertIsDisplayed()
        assertFalse("Opening confirmation must not publish", submitted)
        capture("06-publish-confirmation")
    }

    @Test fun trailMedalSheetHasNoCloseAction() {
        rule.setContent { HikeJournalTheme {
            BadgesScreen(AppState(hikes = listOf(hike), species = listOf(species), isLoading = false), false, {}, {})
        } }
        assertHeadingFits("Trail Medals")
        rule.onNodeWithText("0 of 36 earned · Lifetime progress").assertDoesNotExist()
        capture("07-medals")
        rule.onNodeWithText("First Footfall").performClick()
        rule.onNodeWithText("Close").assertDoesNotExist()
        capture("08-medal-sheet")
    }

    @Test fun speciesAndPlaceWordmarks() {
        val encounters = listOf("Bronson Pine Walk", "Hidden Pond Wetland Loop", "Chuluota to Bronson roads").mapIndexed { index, title ->
            Encounter(photo.copy(id = "detail-photo-$index"), hike.id, title, hike.hikeDate, hike.locationName, hike.hikeDate)
        }
        val detailed = species.copy(encounterCount = encounters.size, hikeCount = encounters.size, encounters = encounters)
        var openedPhoto: Photo? = null
        rule.setContent { HikeJournalTheme {
            SpeciesDetailScreen(detailed, listOf(detailed), null, false, {}, {}, { openedPhoto = it })
        } }
        assertHeadingFits("HikeJournal")
        rule.onNodeWithText(IdentificationSafetyNotice.Reminder).assertDoesNotExist()
        capture("09-species-detail")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(encounters.last().hikeTitle))
        rule.onNodeWithText(encounters.last().hikeTitle).assertIsDisplayed()
        rule.onNodeWithText(IdentificationSafetyNotice.Reminder).assertDoesNotExist()
        capture("25-species-field-records")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(encounters.first().hikeTitle))
        rule.onNodeWithText(encounters.first().hikeTitle).performClick()
        org.junit.Assert.assertEquals(encounters.first().photo.id, openedPhoto?.id)
    }

    @Test fun speciesSummaryRemainsVisibleWhileFieldRecordsLoadAndCanRetry() {
        val loading = mutableStateOf(true)
        val failed = mutableStateOf(false)
        val visible = mutableStateOf(species)
        val encounter = Encounter(photo, hike.id, hike.title, hike.hikeDate, hike.locationName, hike.hikeDate)
        rule.setContent {
            HikeJournalTheme {
                SpeciesDetailScreen(
                    visible.value, listOf(species), null, loading.value, {}, {}, {},
                    onRetry = if (failed.value) ({ failed.value = false; loading.value = true }) else null,
                )
            }
        }
        rule.onNodeWithText(species.commonName).assertIsDisplayed()
        rule.onNodeWithContentDescription("Share species").assertIsNotEnabled()
        rule.runOnIdle { loading.value = false; failed.value = true }
        val list = rule.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("Retry"))
        rule.onNodeWithText("Couldn’t load field records.").assertIsDisplayed()
        rule.onNodeWithText("Retry").performClick()
        rule.onNodeWithText("Retry").assertDoesNotExist()
        rule.runOnIdle {
            visible.value = species.copy(encounters = listOf(encounter))
            loading.value = false
        }
        list.performScrollToNode(hasText(hike.title))
        rule.onNodeWithText(hike.title).assertIsDisplayed()
    }

    @Test fun placeProfileWordmark() {
        rule.setContent { HikeJournalTheme {
            PlaceProfileScreen(null, true, hike.locationName, imageUrl, false, "1 of 5", 7, false,
                {}, {}, {}, {}, {}, {}, {}, null, null)
        } }
        assertHeadingFits("HikeJournal")
        rule.onNodeWithText("PLACE PROFILE · 1 of 5").assertIsDisplayed()
        capture("10-place-profile")
    }

    @Test fun botanicalAtlasShowsRegionalSourcesAndComparesSections() {
        val atlas = parseBotanicalAtlas(
            """
            {
              "filters":{"year":2026,"ecology_status":null},"offset":0,"limit":100,
              "grid_meters":100,"total_cell_count":2,"assigned_photo_observations":2,
              "uncertain_photo_observations":0,"unlocated_photo_observations":0,
              "route_coverage_complete":true,"guidance":"No record means unknown.",
              "cells":[
                {"cell_id":"grid:1","grid_x":1,"grid_y":1,"center_lat":28,"center_lng":-82,
                 "species_count":1,"visit_count":1,"everyday_count":0,"uncertain_count":0,"route_meters":100,
                 "species":[{"species_key":"taxon:42","taxon_id":42,"common_name":"Sundew",
                   "scientific_name":"Drosera example","visit_count":1,"months":[4],"phenophases":["flowering"],
                   "ecology_label":"native","ecology_region_code":"US-FL","ecology_place_name":"Florida",
                   "ecology_source":"iNaturalist","ecology_source_url":"https://www.inaturalist.org/taxa/42",
                   "photos":[],"uncertain_photos":[]}],"cooccurrences":[]},
                {"cell_id":"grid:2","grid_x":2,"grid_y":1,"center_lat":28.001,"center_lng":-82,
                 "species_count":1,"visit_count":2,"everyday_count":0,"uncertain_count":0,"route_meters":200,
                 "species":[{"species_key":"taxon:42","taxon_id":42,"common_name":"Sundew",
                   "scientific_name":"Drosera example","visit_count":2,"months":[5],"phenophases":[],
                   "ecology_label":"native","ecology_region_code":"US-FL","ecology_place_name":"Florida",
                   "ecology_source":"iNaturalist","ecology_source_url":"https://www.inaturalist.org/taxa/42",
                   "photos":[],"uncertain_photos":[]}],"cooccurrences":[]}
              ],"unlocated_evidence":[],"places_without_coordinates":[]
            }
            """.trimIndent(),
        )
        rule.setContent {
            HikeJournalTheme {
                BotanicalAtlasScreen("Wetland", atlas, false, false, null, {}, { _, _, _, _, _, _ -> })
            }
        }

        val atlasList = rule.onNode(hasScrollToIndexAction())
        atlasList.performScrollToNode(hasText("Compare this section"))
        rule.onNodeWithText("Compare this section").performClick()
        atlasList.performScrollToNode(hasText("Compare this section"))
        rule.onNodeWithText("Compare this section").performClick()
        atlasList.performScrollToNode(hasText("SECTION COMPARISON"))
        rule.onNodeWithText("SECTION COMPARISON").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Shared confirmed plants: Sundew").assertIsDisplayed()
        rule.onAllNodesWithText("Source: iNaturalist")[0].performScrollTo().assertIsDisplayed()
    }

    @Test fun compactDiscoveryCelebration() {
        val celebration = buildConfirmedSpeciesCelebration(
            ReviewCandidate(100, "Swamp smartweed", species.scientificName, 0.9, "Plantae"),
            photo.copy(url = imageUrl), photo.takenAt, emptyList(),
        )!!
        var continued = false
        rule.setContent { HikeJournalTheme {
            FieldCelebrationDialog(celebration) { continued = true }
        } }
        rule.onNodeWithText(celebration.detail).assertIsDisplayed()
        rule.onNodeWithText("Continue").assertIsDisplayed()
        capture("11-discovery")
        rule.onNodeWithText("Continue").performClick()
        org.junit.Assert.assertTrue(continued)
    }
    @Test fun sightingsMapRendersImageryAndPhotoInspector() {
        val location = LatLng(28.65, -81.02)
        val sighting = Sighting("map-photo", hike.id, hike.title, hike.hikeDate, hike.locationName,
            imageUrl, "Flower beside the trail", "2026-11-10", location.latitude, location.longitude,
            "Swamp smartweed", species.scientificName, true, thumbnailUrl = "file:/missing-thumbnail.jpg")
        rule.setContent { Frame(TopDestination.Map) {
            SightingsMapScreen(listOf(sighting), emptyList(), 1,
                MapBounds(-81.025, 28.645, -81.015, 28.655), emptySet(), false, null, {},
                { _, _, _, _, _ -> }, {}, {}, null)
        } }
        val map = AtomicReference<MapLibreMap>()
        rule.runOnIdle {
            findMapView(rule.activity.window.decorView)!!.getMapAsync { loaded ->
                loaded.getStyle { map.set(loaded) }
            }
        }
        rule.waitUntil(15_000) { map.get() != null }
        rule.waitUntil(10_000) { map.get().cameraPosition.zoom > 10 }
        SystemClock.sleep(4000)
        capture("12-sightings-map")
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        var x = 0
        var y = 0
        rule.runOnIdle {
            val view = findMapView(rule.activity.window.decorView)!!
            val offset = IntArray(2)
            view.getLocationOnScreen(offset)
            val point = map.get().projection.toScreenLocation(location)
            x = point.x.toInt() + offset[0]
            y = point.y.toInt() + offset[1]
        }
        capture("map-after-resume")
        instrumentation.uiAutomation.executeShellCommand("input tap $x $y").use {
            java.io.FileInputStream(it.fileDescriptor).use { input -> input.readBytes() }
        }
        rule.waitForIdle()
        rule.waitUntil(5_000) { rule.onNodeWithText("Swamp smartweed").isDisplayed() }
        rule.onNodeWithText("Swamp smartweed").assertIsDisplayed()
        capture("13-map-photo")
    }

    @Test fun reviewTitleFitsCompactPhoneWidth() {
        rule.setContent { HikeJournalTheme {
            Box(Modifier.width(320.dp)) {
                BrandScreenHeader("Species Review", "1 to decide · 1 need ID", actions = {
                    androidx.compose.material3.IconButton(onClick = {}) { androidx.compose.material3.Text("R") }
                })
            }
        } }
        assertHeadingFits("Species Review")
    }

    @Test fun googleSignInUsesBrandHeaderAndKeepsAction() {
        var signInRequested = false
        rule.setContent { HikeJournalTheme {
            GoogleSetupGate(false, null, { signInRequested = true })
        } }
        assertHeadingFits("HikeJournal")
        capture("15-google-sign-in")
        rule.onAllNodesWithText("Sign in with Google")[1].assertIsDisplayed().performClick()
        org.junit.Assert.assertTrue(signInRequested)
    }

    @Test fun stateSetupUsesBrandAndRequiresSelection() {
        var chosenState: String? = null
        rule.setContent { HikeJournalTheme { LocationLibrarySetupGate { chosenState = it } } }
        assertHeadingFits("HikeJournal")
        rule.onNodeWithText("Load places").assertIsNotEnabled()
        rule.onNodeWithText("State").performClick()
        rule.onNodeWithText("Florida").performScrollTo().performClick()
        rule.onNodeWithText("Load places").assertIsEnabled()
        capture("16-state-setup")
        rule.onNodeWithText("Load places").performClick()
        org.junit.Assert.assertEquals("FL", chosenState)
    }

    @Test fun firstRunGuideUsesBrandHeader() {
        rule.setContent { HikeJournalTheme { GettingStartedScreen({}, {}) } }
        assertHeadingFits("HikeJournal")
        rule.onNodeWithText("Next").assertIsDisplayed()
        capture("17-getting-started")
    }

    @Test fun safetyEntryUsesBrandHeaderAndVisibleAction() {
        rule.setContent { HikeJournalTheme { IdentificationSafetyScreen(onAcknowledge = {}) } }
        assertHeadingFits("HikeJournal")
        rule.onNodeWithText("Acknowledge and continue").assertIsDisplayed()
        capture("18-safety-entry")
    }

    private fun findMapView(view: View): MapView? {
        if (view is MapView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findMapView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

}
