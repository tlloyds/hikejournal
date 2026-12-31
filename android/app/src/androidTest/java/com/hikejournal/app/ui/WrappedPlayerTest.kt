package com.hikejournal.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.hikejournal.app.data.parseYearbookSnapshot
import com.hikejournal.app.ui.theme.HikeJournalTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WrappedPlayerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val photo by lazy {
        File(context.cacheDir, "wrapped-hike.jpg").apply {
            instrumentation.context.assets.open("design/hike.jpg").use { input ->
                outputStream().use { input.copyTo(it) }
            }
        }
    }
    private val snapshot by lazy {
        parseYearbookSnapshot("""
            {
              "period":{"type":"year","start":"2026-01-01","label":"2026 · year so far","is_complete":false},
              "summary":{"outing_count":24,"miles":182.6,"active_seconds":274200,"place_count":14,
                "places":[{"name":"Bronson State Forest","outing_count":6}],"species_count":116,"photo_count":457},
              "outings":[{"id":"a","hike_date":"2026-04-12","title":"Prairie Loop Trail","distance_miles":12.2,
                "duration_seconds":15000,"location_name":"Bronson State Forest"}],
              "routes":[{"hike_id":"a","route_segments":[[
                {"lat":28.665,"lng":-81.020},{"lat":28.667,"lng":-81.028},{"lat":28.672,"lng":-81.031},
                {"lat":28.675,"lng":-81.029},{"lat":28.679,"lng":-81.034},{"lat":28.683,"lng":-81.032},
                {"lat":28.685,"lng":-81.021},{"lat":28.672,"lng":-81.018},{"lat":28.666,"lng":-81.021}
              ]]}],
              "cover":{"photo_id":"a1","note":""},
              "photos":[{"photo_id":"a1","date":"2026-04-12","common_name":"Swamp smartweed","url":"${photo.toURI()}"}],
              "first_records":[{"photo_id":"a1","common_name":"Swamp smartweed","date":"2026-04-12"}],
              "monthly_sequence":[${listOf(3, 12, 27, 34, 21, 14, 6, 0, 9, 12, 11, 8).mapIndexed { index, miles ->
                  """{"year":2026,"month":${index+1},"miles":$miles,"outing_count":5}"""
              }.joinToString()}]
            }
        """.trimIndent())
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureWrapped") != "true") return
        SystemClock.sleep(if (name == "3") 5000 else 550)
        rule.mainClock.advanceTimeBy(if (name == "3") 1200 else 300)
        rule.waitForIdle()
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        File(context.cacheDir, "wrapped-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun playsPausesNavigatesAndPreviews() {
        val data = snapshot
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { rule.activity.enableEdgeToEdge() }
        rule.setContent {
            HikeJournalTheme {
                YearbookScreen("year", data.periodStart, data, emptyList(), false, {}, { _, _ -> }, { _, _, _, _ -> })
            }
        }
        rule.mainClock.advanceTimeBy(1400)
        rule.onNodeWithText("2026 Hike Recap").assertIsDisplayed()
        capture("0")
        rule.onNodeWithContentDescription("Pause story").performClick()
        rule.mainClock.advanceTimeBy(8_000)
        rule.onNodeWithText("2026 Hike Recap").assertIsDisplayed()
        rule.onNodeWithContentDescription("Resume story").performClick()
        rule.mainClock.advanceTimeBy(5_600)
        rule.onNodeWithText("182.6").assertIsDisplayed()
        capture("1")
        rule.onNodeWithContentDescription("Pause story").performClick()
        rule.mainClock.advanceTimeBy(100)
        for (index in 2..8) {
            rule.onNodeWithContentDescription("Next chapter").performClick()
            rule.mainClock.advanceTimeBy(1500)
            capture(index.toString())
        }
        rule.onNodeWithText("Share video").performClick()
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("Share your Hike Recap video").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithContentDescription("Recap options").performClick()
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("Share recap").performClick()
        rule.mainClock.autoAdvance = true
        rule.waitUntil(5000) { rule.onAllNodesWithContentDescription("Recap preview").fetchSemanticsNodes().isNotEmpty() }
        capture("share")
        rule.onNode(isToggleable()).performClick().assertIsOff()
        rule.waitUntil(5000) { rule.onAllNodesWithContentDescription("Recap preview").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithContentDescription("Previous chapter").performClick()
        rule.onNodeWithText("field guide photos").assertIsDisplayed()
        rule.onNodeWithContentDescription("Recap options").performClick()
        rule.onNodeWithText("Field log").performClick()
        rule.onNodeWithText("On the trail").assertIsDisplayed()
    }

    @Test fun tapsAndSwipesAdvanceAndHoldDoesNotSkip() {
        val data = snapshot
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HikeJournalTheme {
                YearbookScreen("year", data.periodStart, data, emptyList(), false, {}, { _, _ -> }, { _, _, _, _ -> })
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.onRoot().performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(7000)
        rule.onNodeWithText("2026 Hike Recap").assertIsDisplayed()
        rule.onRoot().performTouchInput { advanceEventTime(7000); up() }
        rule.mainClock.advanceTimeBy(800)
        rule.onNodeWithText("2026 Hike Recap").assertIsDisplayed()
        rule.onRoot().performTouchInput { click(center) }
        rule.mainClock.advanceTimeBy(900)
        rule.onNodeWithText("182.6").assertIsDisplayed()
        rule.onRoot().performTouchInput { swipeRight() }
        rule.mainClock.advanceTimeBy(900)
        rule.onNodeWithText("2026 Hike Recap").assertIsDisplayed()
        rule.onNodeWithContentDescription("Choose period").performClick()
        rule.mainClock.advanceTimeBy(7500)
        rule.onNodeWithText("Last month").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("2026 Hike Recap").assertIsDisplayed()
    }

    @Test fun sharesAnIndividualPage() {
        val data = snapshot
        rule.setContent {
            HikeJournalTheme {
                YearbookScreen("year", data.periodStart, data, emptyList(), false, {}, { _, _ -> }, { _, _, _, _ -> })
            }
        }
        rule.onNodeWithContentDescription("Share this page").performClick()
        rule.onNodeWithText("Share this Hike Recap page").assertIsDisplayed()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithContentDescription("Hike Recap page preview").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Cancel").performClick()
    }

    @Test fun emptyMonthLetsYouChooseThePreviousDecember() {
        val empty = parseYearbookSnapshot("""{"period":{"type":"month","start":"2026-01-01"}}""")
        var selection = ""
        rule.setContent {
            HikeJournalTheme {
                YearbookScreen("month", empty.periodStart, empty, emptyList(), false, {},
                    { type, date -> selection = "$type/$date" }, { _, _, _, _ -> })
            }
        }
        rule.onNodeWithText("No entries for January 2026").assertIsDisplayed()
        rule.onNodeWithText("Choose another period").performClick()
        rule.onNodeWithContentDescription("Previous year").performClick()
        rule.onNodeWithText("Dec").performClick()
        rule.runOnIdle { assertEquals("month/2025-12-01", selection) }
    }

    @Test fun imageAndPdfAreReadableThroughSharingProvider() = runBlocking {
        val story = buildWrappedStory(snapshot, emptyList())
        val card = renderWrappedPoster(context, story, BitmapFactory.decodeFile(photo.path))
        val uri = wrappedFile(context, "jpg") { check(card.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        val poster = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
        assertEquals(1080, poster.width)
        assertEquals(1350, poster.height)
        val pdf = wrappedFile(context, "pdf") { writeWrappedPdf(context, story, it) }
        PdfRenderer(context.contentResolver.openFileDescriptor(pdf, "r")!!).use { renderer ->
            assertEquals(1, renderer.pageCount)
        }
    }
}
