package com.hikejournal.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.mutableStateOf
import com.hikejournal.app.data.Photo
import com.hikejournal.app.data.ReviewCandidate
import com.hikejournal.app.data.ReviewConfirmationCelebrations
import com.hikejournal.app.data.ReviewItem
import com.hikejournal.app.data.CelebrationHighlight
import com.hikejournal.app.data.CelebrationKind
import com.hikejournal.app.data.FieldCelebration
import com.hikejournal.app.ui.theme.HikeJournalTheme
import org.junit.Rule
import org.junit.Test

class FieldCelebrationDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun individualDiscoveriesShowAcceptedNamesAndAdvanceTheTotal() {
        val tracker = ReviewConfirmationCelebrations(emptyList())
        fun accept(id: String, taxonId: Long, commonName: String): FieldCelebration {
            val photo = Photo(
                id = id, hikeId = "hike-1", url = "", caption = "",
                takenAt = "2026-12-28", createdAt = "2026-12-28",
                latitude = null, longitude = null, width = null, height = null,
                contentType = "image/jpeg", processingStatus = "in_review", species = emptyList(),
            )
            val candidate = ReviewCandidate(taxonId, commonName, "Example $taxonId", 0.95, "Plantae")
            val item = ReviewItem(id, photo, "hike-1", "Trail", "2026-12-28", "Forest",
                "pending", "observation-$id", listOf(candidate))
            return checkNotNull(tracker.onConfirmed(candidate, item))
        }
        val first = accept("one", 100, "New fern")
        val second = accept("two", 101, "New orchid")
        val current = mutableStateOf<FieldCelebration?>(first)
        composeRule.setContent {
            HikeJournalTheme {
                current.value?.let { celebration ->
                    FieldCelebrationDialog(celebration, onDismiss = {
                        current.value = if (celebration == first) second else null
                    })
                }
            }
        }
        composeRule.onNodeWithText("New fern").assertIsDisplayed()
        composeRule.onNodeWithText("1").assertIsDisplayed()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.onNodeWithText("New orchid").assertIsDisplayed()
        composeRule.onNodeWithText("2").assertIsDisplayed()
    }

    @Test
    fun reviewActionIsFullyDisplayedWithoutScrolling() {
        composeRule.setContent {
            HikeJournalTheme {
                FieldCelebrationDialog(
                    celebration = FieldCelebration(
                        id = "batch:test",
                        kind = CelebrationKind.Identification,
                        eyebrow = "THE FIELD NOTES ARE IN",
                        title = "5 possible new species",
                        detail = "Review the suggestions to add confirmed finds to your Field Guide. " +
                            "4 plants · 1 insect are new possibilities in this batch. " +
                            "The 4-photo group did not reach consensus; saved individual suggestions instead.",
                        highlights = listOf(
                            CelebrationHighlight("56", "photos read"),
                            CelebrationHighlight("27", "unique IDs"),
                            CelebrationHighlight("5", "possible new"),
                        ),
                        actionLabel = "Review discoveries",
                    ),
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Review discoveries").assertIsDisplayed()
    }
}
