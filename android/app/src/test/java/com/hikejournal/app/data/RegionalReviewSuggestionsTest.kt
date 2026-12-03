package com.hikejournal.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RegionalReviewSuggestionsTest {
    @Test
    fun `regional evidence remains separate from computer vision confidence`() {
        val item = parseReviewQueue(
            """
            [{
              "id":"photo-1",
              "photo":{"id":"photo-1","url":"https://example.test/photo.jpg"},
              "candidates":[{
                "taxon_id":27137,
                "common_name":"North American Racer",
                "scientific_name":"Coluber constrictor",
                "confidence":0.91,
                "regional_suggestions":[{
                  "taxon_id":27140,
                  "common_name":"Southern Black Racer",
                  "scientific_name":"Coluber constrictor ssp. priapus",
                  "rank":"subspecies",
                  "observation_count":7,
                  "radius_km":50
                }]
              }]
            }]
            """.trimIndent(),
        ).single().candidates.single()

        assertEquals(0.91, item.confidence!!, 0.0001)
        assertEquals(27140L, item.regionalSuggestions.single().taxonId)
        assertEquals("subspecies", item.regionalSuggestions.single().rank)
        assertEquals(7, item.regionalSuggestions.single().observationCount)
    }
}
