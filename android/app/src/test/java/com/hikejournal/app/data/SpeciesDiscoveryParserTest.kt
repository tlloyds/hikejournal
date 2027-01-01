package com.hikejournal.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeciesDiscoveryParserTest {
    private val discoveryAreas = listOf(
        DiscoveryArea("1", "Alafia River State Park", 27.8, -82.1, "saved_location"),
        DiscoveryArea("2", "Lettuce Lake Trail", 28.1, -82.4, "saved_location"),
        DiscoveryArea("3", "Florida Trail", 28.2, -81.7, "saved_location"),
    )

    @Test
    fun `saved trail search populates before typing and filters by name`() {
        assertEquals(discoveryAreas, filterDiscoveryAreas(discoveryAreas, ""))
        assertEquals(
            listOf(discoveryAreas[1]),
            filterDiscoveryAreas(discoveryAreas, "lettuce"),
        )
        assertTrue(filterDiscoveryAreas(discoveryAreas, "missing").isEmpty())
    }

    @Test
    fun `foreground coordinates are rounded before discovery requests`() {
        assertEquals(28.54, roundedDiscoveryCoordinate(28.53831), 0.000001)
        assertEquals(-81.38, roundedDiscoveryCoordinate(-81.37924), 0.000001)
    }

    @Test
    fun `nearby response preserves frequency attribution and personal progress`() {
        val nearby = parseNearbySpecies(
            """
            {
              "area":{"id":"trail-1","name":"Florida Trail","lat":28.1,"lng":-81.5,"radius_km":10},
              "period":{"target_date":"2026-07-26","label":"Jun · Jul · Aug"},
              "filters":{"iconic_taxon":"Aves"},
              "source":{"from_cache":true,"guidance":"Reporting frequency is not a probability of encounter."},
              "data_density":{"level":"normal","message":""},
              "progress":{"collected_count":1,"total_count":2,"remaining_count":1},
              "taxa":[{
                "taxon_id":123,
                "common_name":"Florida Scrub-Jay",
                "scientific_name":"Aphelocoma coerulescens",
                "iconic_taxon_name":"Aves",
                "observation_count":42,
                "nearby_rank":1,
                "frequency_band":"Often reported",
                "reference_photo":{"url":"https://example.test/jay.jpg","attribution":"© Naturalist","license_code":"cc-by"},
                "collected":false,
                "pending_credit":true
              }]
            }
            """.trimIndent(),
        )

        assertEquals("Florida Trail", nearby.areaName)
        assertEquals(1, nearby.progress.collectedCount)
        assertTrue(nearby.fromCache)
        assertEquals("Often reported", nearby.taxa.single().frequencyBand)
        assertEquals(0, nearby.taxa.single().personalDays)
        assertEquals("cc-by", nearby.taxa.single().referencePhoto?.licenseCode)
        assertTrue(nearby.taxa.single().pendingCredit)
        assertFalse(nearby.taxa.single().collected)
    }

    @Test
    fun `journal evidence survives nearby and saved quest reads without changing public counts`() {
        val json = """
            {"taxa":[
                {"taxon_id":1,"personal_days":3,"observation_count":91,"collected":true},
                {"taxon_id":2,"personal_days":2,"observation_count":0,"collected":true,
                 "frequency_band":"From your journal","collection_photo_url":"mine.jpg","focus_order":1}
            ]}
        """.trimIndent()
        val nearby = parseNearbySpecies(json)
        val saved = parseFieldQuest(json)
        assertEquals(nearby.taxa, saved.taxa)
        assertEquals(listOf(3, 2), saved.taxa.map { it.personalDays })
        assertEquals(listOf(91, 0), saved.taxa.map { it.observationCount })
        assertEquals("mine.jpg", saved.taxa.last().collectionPhotoUrl)
        assertEquals(1, saved.taxa.last().focusOrder)
    }

    @Test
    fun `quest response preserves frozen checklist and focus order`() {
        val quest = parseFieldQuest(
            """
            {
              "id":"quest-1",
              "title":"Wetland birds",
              "status":"active",
              "linked_hike_id":"hike-1",
              "area":{"id":"trail-1","name":"Lake Trail","radius_km":25},
              "period":{"target_date":"2026-07-26","label":"Jun · Jul · Aug"},
              "filters":{"iconic_taxon":"Aves"},
              "progress":{"collected_count":0,"total_count":1,"remaining_count":1},
              "taxa":[{
                "taxon_id":456,
                "common_name":"Limpkin",
                "scientific_name":"Aramus guarauna",
                "nearby_rank":3,
                "frequency_band":"Regularly reported",
                "focus_order":1,
                "collected":false,
                "pending_credit":false
              }]
            }
            """.trimIndent(),
        )

        assertEquals("quest-1", quest.id)
        assertEquals("hike-1", quest.linkedHikeId)
        assertEquals(1, quest.progress.totalCount)
        assertEquals(1, quest.taxa.single().focusOrder)
    }

    @Test
    fun `field briefing species retain nearby preview details`() {
        val briefing = parseFieldBriefing(
            """
            {
              "area":{"id":"trail-1","name":"Florida Trail","radius_km":10},
              "target_date":"2026-08-10",
              "source":{"provider":"HikeJournal + iNaturalist"},
              "period":{"label":"Jul · Aug · Sep"},
              "sections":[{
                "title":"Worth watching for",
                "items":[{
                  "key":"taxon:123",
                  "taxon_id":123,
                  "common_name":"Florida Scrub-Jay",
                  "scientific_name":"Aphelocoma coerulescens",
                  "iconic_taxon_name":"Aves",
                  "reasons":["Often reported here."],
                  "personal_days":5,
                  "nearby_rank":2,
                  "frequency_band":"Often reported",
                  "reference_photo":{"url":"https://example.test/jay.jpg","attribution":"© Naturalist","license_code":"cc-by"},
                  "wikipedia_url":"https://en.wikipedia.org/wiki/Florida_scrub_jay",
                  "wikipedia_summary":"A Florida endemic bird.",
                  "collected":true,
                  "collected_at":"2026-07-20",
                  "collection_photo_url":"https://example.test/my-jay.jpg"
                }]
              }]
            }
            """.trimIndent(),
        )

        val taxon = briefing.sections.single().items.single().toDiscoveryTaxon()

        assertEquals(123L, taxon.taxonId)
        assertEquals(5, taxon.personalDays)
        assertEquals("HikeJournal + iNaturalist", briefing.sourceProvider)
        assertEquals("Often reported", taxon.frequencyBand)
        assertEquals("A Florida endemic bird.", taxon.wikipediaSummary)
        assertEquals("https://example.test/my-jay.jpg", taxon.collectionPhotoUrl)
        assertTrue(taxon.collected)
    }

    @Test
    fun `quest sightings response preserves coordinates and privacy`() {
        val map = parseQuestSightingsMap(
            """
            {
              "quest":{
                "id":"quest-1",
                "title":"Summer lilies",
                "area_name":"Florida Trail, Tosohatchee",
                "lat":28.4985,
                "lng":-80.99675,
                "radius_km":10,
                "period_label":"Jun · Jul · Aug"
              },
              "taxon":{
                "taxon_id":163916,
                "common_name":"Alligator lily",
                "scientific_name":"Hymenocallis palmeri"
              },
              "total_results":33,
              "mapped_count":1,
              "limited":false,
              "source":{"guidance":"Public coordinates only."},
              "sightings":[{
                "id":"384453204",
                "lat":28.5692990957,
                "lng":-80.9994369018,
                "observed_on":"2026-07-23",
                "observer":"csoliz",
                "uri":"https://www.inaturalist.org/observations/384453204",
                "photo_url":"https://images.example/medium.jpg",
                "positional_accuracy_m":14,
                "obscured":true
              }]
            }
            """.trimIndent(),
        )

        assertEquals(33, map.totalResults)
        assertEquals("Alligator lily", map.commonName)
        assertEquals(28.5692990957, map.sightings.single().latitude, 0.0000001)
        assertEquals(14, map.sightings.single().positionalAccuracyMeters)
        assertTrue(map.sightings.single().obscured)
    }
}
