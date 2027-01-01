package com.hikejournal.app.ui

import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.hikejournal.app.data.FieldMark
import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.Photo
import com.hikejournal.app.data.RoutePoint
import com.hikejournal.app.data.SpeciesLabel
import com.hikejournal.app.data.WeatherSnapshot
import com.hikejournal.app.ui.theme.HikeJournalTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HikeRecapTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val capture get() = InstrumentationRegistry.getArguments().getString("captureRecap") == "true"
    private val hike by lazy {
        val file = File(context.cacheDir, "sighting.jpg")
        instrumentation.context.assets.open("design/hike.jpg").use { source ->
            file.outputStream().use { source.copyTo(it) }
        }
        val photo = Photo("p", "test", file.toURI().toString(), "private", null, null, 28.679, -81.034,
            null, null, "image/jpeg", "ready",
            species = listOf(SpeciesLabel("Swamp smartweed", "Persicaria hydropiperoides", "confirmed", true,
                iconicTaxonName = "Plantae")))
        // Exercise groups and full-hike stats with only one displayable image.
        val records = listOf("Pine" to "Plantae", "Oak" to "Plantae", "Heron" to "Aves", "Wren" to "Aves",
            "Monarch" to "Insecta", "Puffball" to "Fungi", "Pine" to "Plantae", "Oak" to "Plantae")
        val photos = records.mapIndexed { i, (name, group) -> photo.copy(id = "record-$i", url = "",
            species = listOf(SpeciesLabel(name, "", "confirmed", true, iconicTaxonName = group))) }
        Hike("test", "Prairie Loop Trail", "2026-04-12", 3.92, 5230,
            locationName = "Private location", notes = "Personal notes", isArchived = false, coverUrl = "",
            photoCount = 9, speciesCount = 7, photos = listOf(photo) + photos,
            weather = WeatherSnapshot("open-meteo", "archive", "v1", null, null, 19.0, 21.0, 24.0, 23.0,
                0.0, 71.0, 32.0, 13.0, "Partly cloudy"),
            fieldMarks = List(3) { FieldMark("m$it", "test", null, "", 28.68, -81.03, null, "note", "private") },
            routeSegments = listOf(listOf(
                RoutePoint(28.665, -81.020), RoutePoint(28.667, -81.028), RoutePoint(28.672, -81.031),
                RoutePoint(28.675, -81.029), RoutePoint(28.679, -81.034), RoutePoint(28.683, -81.032),
                RoutePoint(28.685, -81.021), RoutePoint(28.672, -81.018), RoutePoint(28.666, -81.021)
            )))
    }

    @Test fun shareOpensSeekableReplayWithPrivacyControlsAndPreservesImageSelection() {
        val data = hike
        val story = buildHikeRecap(data)
        rule.setContent { HikeJournalTheme { HikeShareDialog(data, onDismiss = {}) } }
        rule.onNodeWithText("No keepsake").performClick()
        if (capture) {
            android.os.SystemClock.sleep(650)
            instrumentation.uiAutomation.takeScreenshot().save("share")
        }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Play Hike Recap").performClick()
        rule.waitUntil(25_000) {
            rule.mainClock.advanceTimeBy(32)
            rule.onAllNodesWithContentDescription("Pause recap").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Pause recap").performClick()
        rule.mainClock.autoAdvance = true
        fun seek(position: Int) {
            rule.onNodeWithContentDescription("Seek recap").performSemanticsAction(SemanticsActions.SetProgress) {
                it(position.toFloat())
            }
        }
        seek(RECAP_INTRO_MS + 1500)
        rule.onNodeWithContentDescription("Trail weather, Partly cloudy, 66–75°F", substring = true).assertIsDisplayed()
        seek(story.speciesAt + 2000)
        rule.onNodeWithContentDescription("7 species observed").assertIsDisplayed()
        seek(story.finishAt + 1500)
        rule.onNodeWithContentDescription("3 field marks", substring = true).assertIsDisplayed()
        seek(story.stopAt(0) + 2000)
        rule.onNodeWithContentDescription("Swamp smartweed").assertIsDisplayed()
        if (capture) {
            android.os.SystemClock.sleep(750)
            instrumentation.uiAutomation.takeScreenshot().save("player")
        }
        rule.onNodeWithText("Options").performClick()
        rule.onNodeWithText("Include route and hike title").performClick().assertIsOff()
        rule.onNodeWithText("Include trail weather").performScrollTo().performClick().assertIsOff()
        rule.onNodeWithContentDescription("Fewer photos").performScrollTo().performClick()
        rule.onNodeWithContentDescription("0 of 8 photos selected").assertIsDisplayed()
        rule.onNodeWithContentDescription("More photos").performClick()
        rule.onNodeWithContentDescription("1 of 8 photos selected").assertIsDisplayed()
        rule.onNodeWithContentDescription("Fewer photos").performClick()
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithContentDescription("A day on the trail").assertIsDisplayed()
        val monitor = instrumentation.addMonitor(IntentFilter(Intent.ACTION_CHOOSER),
            Instrumentation.ActivityResult(0, null), true)
        try {
            rule.onNodeWithText("Share video").assertIsDisplayed().performClick()
            rule.waitUntil(90_000) { monitor.hits == 1 }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        rule.onNodeWithContentDescription("Close Hike Recap").performClick()
        rule.onNodeWithText("Share 0 images").assertIsNotEnabled()
    }

    private fun galleryHike(): Hike {
        val source = hike.photos.first()
        val photos = List(10) { index ->
            val file = File(context.cacheDir, "moment-$index.jpg")
            File(java.net.URI(source.url)).copyTo(file, overwrite = true)
            source.copy(id = "moment-$index", url = file.toURI().toString(),
                species = if (index == 8) emptyList() else source.species)
        }
        return hike.copy(photos = photos, photoCount = 10, speciesCount = 1)
    }

    @Test fun shufflePickEightAndReopenWithTheSameManualChoices() {
        val data = galleryHike().copy(routeSegments = emptyList())
        rule.setContent { HikeJournalTheme { HikeRecapDialog(data) {} } }
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Options").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Seek recap").performSemanticsAction(SemanticsActions.SetProgress) { it(1000f) }
        rule.onNodeWithText("Options").performClick()
        rule.onNodeWithContentDescription("6 of 8 photos selected").assertExists()
        rule.onNodeWithText("Allow photos without IDs").performScrollTo().assertIsOff().performClick()
        rule.onNodeWithText("Shuffle").performScrollTo().assertIsEnabled().performClick()
        repeat(2) { rule.onNodeWithContentDescription("More photos").performScrollTo().performClick() }
        rule.onNodeWithContentDescription("More photos").assertIsNotEnabled()
        if (capture) {
            android.os.SystemClock.sleep(500)
            instrumentation.uiAutomation.takeScreenshot().save("options")
        }
        rule.onNodeWithText("Choose photos").performScrollTo().performClick()
        rule.onNodeWithText("Clear").performClick()
        fun tile(index: Int) = rule.onNodeWithContentDescription(", photo $index of 10", substring = true)
        val grid = rule.onNode(hasScrollToIndexAction())
        grid.performScrollToIndex(8)
        tile(9).performClick()
        grid.performScrollToIndex(0)
        for (i in 1..7) tile(i).performClick()
        tile(8).assertIsNotEnabled()
        tile(9).assertIsSelected()
        if (capture) {
            android.os.SystemClock.sleep(450)
            instrumentation.uiAutomation.takeScreenshot().save("picker")
        }
        rule.onNodeWithText("Use 8 photos").assertIsDisplayed().performClick()
        rule.onNodeWithText("Done").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("0:00 / 0:46").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Seek recap").performSemanticsAction(SemanticsActions.SetProgress) {
            it(34_500f)
        }
        rule.onNodeWithContentDescription("Trail moment").assertIsDisplayed()
        rule.onNodeWithText("Options").performClick()
        rule.onNodeWithText("Choose photos").performScrollTo().performClick()
        grid.performScrollToIndex(8)
        tile(9).assertIsSelected()
        tile(8).assertIsNotSelected()
        rule.onNodeWithText("Clear").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Allow photos without IDs").performScrollTo().assertIsOn().performClick()
        rule.onNodeWithContentDescription("7 of 8 photos selected").assertExists()
        rule.onNodeWithText("Done").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("0:00 / 0:45").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun replacingTheSelectionLoadsOnlyChosenPhotosAndReusesExistingImages() = runBlocking {
        val story = buildHikeRecap(galleryHike())
        val before = loadRecapPhotos(context, story.sightings)
        val newIds = listOf(story.photos.ids.first(), "moment-8")
        val changed = story.photos.allowWithoutIds(true).choose(newIds)
        val loaded = loadRecapPhotos(context, changed.selected, before)
        assertEquals(newIds.toSet(), loaded.keys)
        assertSame(before.getValue(newIds.first()), loaded.getValue(newIds.first()))
        assertTrue(loadRecapPhotos(context, emptyList(), loaded).isEmpty())
    }

    @Test fun portraitVideoIncludesEightChosenPhotosAndFinaleWithoutMetadata() = runBlocking {
        val original = buildHikeRecap(galleryHike())
        val ids = (1..8).map { "moment-$it" }
        val story = original.copy(photos = original.photos.allowWithoutIds(true).choose(ids))
        val assets = prepareHikeRecap(context, story)
        assertEquals(ids.toSet(), assets.photos.keys)
        assertEquals(58_000, story.durationMillis)
        assertEquals("Trail moment", story.describeFrame(story.stopAt(7) + 1800))
        assertTrue(assets.track.single().all { it.x in 0f..720f && it.y in 0f..1280f })
        val file = newRecapFile(context, "mp4")
        val reader = MediaMetadataRetriever()
        try {
            exportHikeRecap(context, story, assets, file) {}
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            reader.setDataSource(context, uri)
            assertEquals("720", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
            assertEquals("1280", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
            assertNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
            assertNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            assertEquals(story.durationMillis.toDouble(), reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toDouble(), 100.0)
            fun frame(ms: Int) = reader.getFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)!!
            val weather = frame(RECAP_INTRO_MS + 2200)
            val travel = frame(story.routeAt + 2000)
            val species = frame(story.speciesAt + 2500)
            val sighting = frame(story.stopAt(0) + 1800)
            val unidentified = frame(story.stopAt(7) + 1800)
            val end = frame(story.durationMillis - 500)
            assertFalse(sighting.sameAs(unidentified))
            assertFalse(travel.sameAs(weather))
            assertFalse(species.sameAs(sighting))
            assertFalse(species.sameAs(end))
            assertFalse(travel.sameAs(sighting))
            assertFalse(sighting.sameAs(end))
            if (capture) {
                weather.save("weather")
                species.save("species")
                travel.save("travel")
                sighting.save("sighting")
                unidentified.save("unidentified")
                end.save("end")
                frame(1000).save("intro")
                frame(story.stopAt(0) + 600).save("pin")
                file.copyTo(File(context.cacheDir, "recap-preview.mp4"), overwrite = true)
            }
        } finally {
            reader.release()
            file.delete()
        }
    }

    @Test fun dateLineRouteDrawsOfflineAndHonorsRecordingGaps() = runBlocking {
        val data = hike.copy(photos = emptyList(), routeSegments = listOf(
            listOf(RoutePoint(0.0, 179.98), RoutePoint(0.0, 179.99)),
            listOf(RoutePoint(0.0, -179.99), RoutePoint(0.0, -179.98)),
        ))
        val story = buildHikeRecap(data)
        val assets = prepareHikeRecap(context, story)
        assertNull(assets.satellite)
        assertEquals(2, assets.track.size)
        val bitmap = Bitmap.createBitmap(VIDEO_WIDTH, VIDEO_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val renderer = HikeRecapRenderer(context, story, assets)
        renderer.draw(canvas, 0)
        val gap = bitmap.getPixel(360, 640)
        renderer.draw(canvas, story.speciesAt - 1)
        assertEquals(gap, bitmap.getPixel(360, 640))
        assertEquals(0xFFD0FA83.toInt(), bitmap.getPixel(150, 640))
        assertEquals(0xFFD0FA83.toInt(), bitmap.getPixel(550, 640))
        bitmap.recycle()
    }

    @Test fun missingMediaStillRendersAndHiddenMapCannotAffectPixels() = runBlocking {
        val missing = hike.photos.first { it.id == "p" }.copy(url = "file:///missing.jpg")
        val story = buildHikeRecap(hike.copy(photos = listOf(missing), routeSegments = emptyList()))
        val assets = prepareHikeRecap(context, story)
        assertTrue(assets.photos.isEmpty())
        val original = buildHikeRecap(hike)
        val privateStory = original.copy(showMapAndTitle = false, photos = original.photos.resize(0), weather = null)
        val hidden = privateStory.copy(hike = hike.copy(title = "Other place"), path = story.path)
        val excluded = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFFF00FF.toInt()) }
        val loaded = HikeRecapRenderer(context, privateStory, assets.copy(photos = mapOf("p" to excluded), satellite = excluded))
        val empty = HikeRecapRenderer(context, hidden, assets)
        val actual = Bitmap.createBitmap(VIDEO_WIDTH, VIDEO_HEIGHT, Bitmap.Config.ARGB_8888)
        val expected = Bitmap.createBitmap(VIDEO_WIDTH, VIDEO_HEIGHT, Bitmap.Config.ARGB_8888)
        for (time in listOf(1000, privateStory.speciesAt + 1500, privateStory.finishAt + 1500)) {
            loaded.draw(Canvas(actual), time)
            empty.draw(Canvas(expected), time)
            assertTrue("Excluded assets or title visible at $time ms", expected.sameAs(actual))
        }
        actual.recycle()
        expected.recycle()
        excluded.recycle()
    }

    private fun Bitmap.save(name: String) {
        File(context.cacheDir, "recap-$name.png").outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
