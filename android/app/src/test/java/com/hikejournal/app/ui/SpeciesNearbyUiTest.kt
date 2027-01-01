package com.hikejournal.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeciesNearbyUiTest {
    @Test
    fun `saved trail results stay hidden until search text is entered`() {
        assertFalse(shouldShowSavedTrailResults("", hasSelectedArea = false))
        assertFalse(shouldShowSavedTrailResults("   ", hasSelectedArea = false))
        assertTrue(shouldShowSavedTrailResults("mill", hasSelectedArea = false))
        assertFalse(shouldShowSavedTrailResults("Mills Creek", hasSelectedArea = true))
    }

    @Test
    fun `quest target prompt requires only one selection`() {
        assertEquals("Pick at least 1", questTargetPrompt(0))
        assertEquals("Save quest", questTargetPrompt(1))
        assertEquals("Save quest", questTargetPrompt(10))
    }

    @Test
    fun `collected species retain their nearby reporting score`() {
        assertEquals(
            "COLLECTED · REGULARLY REPORTED",
            discoveryStatusLabel(collected = true, frequencyBand = "Regularly reported"),
        )
        assertEquals(
            "LESS OFTEN REPORTED",
            discoveryStatusLabel(collected = false, frequencyBand = "Less often reported"),
        )
    }

    @Test
    fun `nearby personal evidence is distinct from collection elsewhere`() {
        assertEquals("YOUR JOURNAL · 1 DAY NEARBY", discoveryStatusLabel(true, "Often reported", 1))
        assertEquals("YOUR JOURNAL · 3 DAYS NEARBY", discoveryStatusLabel(true, "From your journal", 3))
    }

    @Test
    fun `nearby life-group picker uses readable labels`() {
        assertEquals("All life", iconicTaxonLabel(null))
        assertEquals("Plants", iconicTaxonLabel("Plantae"))
        assertEquals("Birds", iconicTaxonLabel("Aves"))
        assertEquals("Fish", iconicTaxonLabel("Actinopterygii"))
        assertEquals("2 life groups", iconicTaxonLabel(listOf("Plantae", "Aves")))
    }
}
