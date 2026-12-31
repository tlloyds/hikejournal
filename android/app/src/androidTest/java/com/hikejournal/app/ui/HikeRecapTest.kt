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
import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.Photo
import com.hikejournal.app.data.RoutePoint
import com.hikejournal.app.data.SpeciesLabel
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
            species = listOf(SpeciesLabel("Swamp smartweed", "Persicaria hydropiperoides", "confirmed", true)))
        Hike("test", "Prairie Loop Trail", "2026-04-12", 3.92, 5230,
            locationName = "Private location", notes = "Personal notes", isArchived = false, coverUrl = "",
            photoCount = 12, speciesCount = 4, photos = listOf(photo),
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
        rule.onNodeWithContentDescription("Seek recap").performSemanticsAction(SemanticsActions.SetProgress) {
            it(story.stopAt(0) + 2000f)
        }
        rule.onNodeWithContentDescription("Swamp smartweed").assertIsDisplayed()
        if (capture) {
            android.os.SystemClock.sleep(750)
            instrumentation.uiAutomation.takeScreenshot().save("player")
        }
        rule.onNodeWithText("Options").performClick()
        rule.onNodeWithText("Include route and hike title").performClick().assertIsOff()
        rule.onNodeWithText("Swamp smartweed").performScrollTo().performClick().assertIsOff()
        rule.onNodeWithText("Include sighting photos (0)").performScrollTo().assertIsOff().performClick()
        rule.onNodeWithText("Swamp smartweed").performScrollTo().assertIsOn()
        rule.onNodeWithText("Include sighting photos (1)").performScrollTo().assertIsOn().performClick()
        rule.onNodeWithText("Include sighting photos (0)").assertIsOff()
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

    @Test fun portraitVideoIncludesRouteSightingAndFinaleWithoutMetadata() = runBlocking {
        val story = buildHikeRecap(hike)
        val assets = prepareHikeRecap(context, story)
        assertNotNull(assets.photos["p"])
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
            val travel = frame(4500)
            val sighting = frame(story.stopAt(0) + 1800)
            val end = frame(story.durationMillis - 500)
            assertFalse(travel.sameAs(sighting))
            assertFalse(sighting.sameAs(end))
            if (capture) {
                travel.save("travel")
                sighting.save("sighting")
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
        renderer.draw(canvas, story.finishAt - 1)
        assertEquals(gap, bitmap.getPixel(360, 640))
        assertEquals(0xFFD0FA83.toInt(), bitmap.getPixel(150, 640))
        assertEquals(0xFFD0FA83.toInt(), bitmap.getPixel(550, 640))
        bitmap.recycle()
    }

    @Test fun missingMediaStillRendersAndHiddenMapCannotAffectPixels() = runBlocking {
        val missing = hike.photos.single().copy(url = "file:///missing.jpg")
        val story = buildHikeRecap(hike.copy(photos = listOf(missing), routeSegments = emptyList()))
        val assets = prepareHikeRecap(context, story)
        assertTrue(assets.photos.isEmpty())
        val privateStory = HikeRecap(hike, RouteReplayPath(hike.routeSegments), emptyList(), false)
        val hidden = HikeRecap(story.hike.copy(title = "Other place"), story.path, emptyList(), false)
        fun render(recap: HikeRecap): Bitmap {
            val bitmap = Bitmap.createBitmap(VIDEO_WIDTH, VIDEO_HEIGHT, Bitmap.Config.ARGB_8888)
            HikeRecapRenderer(context, recap, assets).draw(Canvas(bitmap), 1000)
            return bitmap
        }
        assertTrue(render(privateStory).sameAs(render(hidden)))
    }

    private fun Bitmap.save(name: String) {
        File(context.cacheDir, "recap-$name.png").outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
