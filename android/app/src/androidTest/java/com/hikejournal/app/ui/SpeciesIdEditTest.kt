package com.hikejournal.app.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.hikejournal.app.data.SpeciesLabel
import com.hikejournal.app.data.SpeciesRecord
import com.hikejournal.app.data.parseSpeciesList
import com.hikejournal.app.ui.theme.HikeJournalTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SpeciesIdEditTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun racerSearchRetagsOlderPhotoWithTheExactSavedSubspecies() {
        val guide = parseSpeciesList(
            """[{"key":"taxon:27137","taxon_id":27137,"common_name":"North American Racer",
                "scientific_name":"Coluber constrictor","rank":"species","encounter_count":3,
                "assignment_taxa":[{"taxon_id":27140,"common_name":"Southern Black Racer",
                "scientific_name":"Coluber constrictor priapus","rank":"subspecies"}]}]""",
        )
        var saved: SpeciesRecord? = null
        composeRule.setContent {
            HikeJournalTheme {
                KnownSpeciesAssignmentDialog(
                    currentSpecies = SpeciesLabel(
                        "North American Racer", "Coluber constrictor", "confirmed", true, 27137,
                    ),
                    species = guide,
                    loading = false,
                    assigning = false,
                    onDismiss = {},
                    onRefresh = {},
                    onAssign = { saved = it },
                    onAssignCustom = { _, _ -> error("A saved taxon must not become a text-only ID") },
                )
            }
        }
        val input = composeRule.onNodeWithText("Common or scientific name")
        input.performTextReplacement("racer")
        composeRule.onNodeWithText("Save ID").assertIsNotEnabled()
        composeRule.onNodeWithText("Southern Black Racer").assertExists()
        input.performTextReplacement("southern black racer")
        composeRule.onNodeWithText("Southern Black Racer").performClick()
        composeRule.onNodeWithText("Save ID").performClick()
        composeRule.runOnIdle {
            assertEquals(27140L, saved?.taxonId)
            assertEquals("Coluber constrictor priapus", saved?.scientificName)
        }
    }
}
