package com.hikejournal.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldChecklistProgressTest {
    @Test
    fun speciesProgressMatchesExactIdAndAlternateConfirmedTaxa() {
        val record = parseSpecies(
            """{
                "key":"taxon:101",
                "taxon_id":101,
                "common_name":"Orchid",
                "scientific_name":"Orchidaceae example",
                "rank":"species",
                "assignment_taxa":[{"taxon_id":202,"common_name":"Exact variety","scientific_name":"Orchidaceae example var. exacta","rank":"variety"}]
            }""".trimIndent(),
        )
        val hikes = emptyList<Hike>()

        assertTrue(FieldChecklistEntry(referenceId = "taxon:101", name = "Orchid").isComplete(
            FieldChecklistKind.Species, hikes, listOf(record),
        ))
        assertTrue(FieldChecklistEntry(referenceId = "inat:202", name = "Exact variety", taxonId = 202).isComplete(
            FieldChecklistKind.Species, hikes, listOf(record),
        ))
        assertFalse(FieldChecklistEntry(referenceId = "inat:303", name = "Unknown", taxonId = 303).isComplete(
            FieldChecklistKind.Species, hikes, listOf(record),
        ))
    }

    @Test
    fun placeProgressUsesExactPlaceAndOnlyUsesLegacyNameWhenNoIdWasSaved() {
        val linked = parseHike(
            """{"id":"linked","title":"Hike","hike_date":"2026-06-01","location_name":"Old label","primary_location_id":"place-1","primary_location_name":"River Preserve"}""",
        )
        val legacy = parseHike(
            """{"id":"legacy","title":"Archive","hike_date":"2020-04-02","location_name":"Pine Preserve","is_archived":true}""",
        )

        assertTrue(FieldChecklistEntry(referenceId = "place-1", name = "River Preserve").isComplete(
            FieldChecklistKind.Places, listOf(linked), emptyList(),
        ))
        assertTrue(FieldChecklistEntry(referenceId = "new-id", name = "Pine Preserve").isComplete(
            FieldChecklistKind.Places, listOf(legacy), emptyList(),
        ))
        assertFalse(FieldChecklistEntry(referenceId = "new-id", name = "Old label").isComplete(
            FieldChecklistKind.Places, listOf(linked), emptyList(),
        ))
    }
}
