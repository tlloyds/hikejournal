package com.hikejournal.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LongitudinalParserTest {
    @Test
    fun `place profile keeps seasonal months and visit progression`() {
        val profile = parsePlaceProfile(
            """
            {
              "location":{"id":"place-1","name":"Oak Flat","lat":28.1,"lng":-82.2},
              "summary":{"first_visit":"2024-02-01","latest_visit":"2026-02-01","outing_count":2,"total_distance_miles":5.5,"total_duration_seconds":7200,"observation_count":4,"species_count":3},
              "taxon_counts":[{"name":"Plantae","count":2}],
              "taxon_groups":[{"name":"Plantae","count":2,"species":[{"key":"taxon:1","taxon_id":1,"common_name":"Pink sundew","scientific_name":"Drosera capillaris","iconic_taxon_name":"Plantae","encounter_count":3,"reference_photo_url":"https://example.test/sundew.jpg"}]}],
              "seasonal_history":{"observation_count":4,"months":[{"month":2,"label":"Feb","count":4,"relative_intensity":1.0}],"years":[],"guidance":"Your observations."},
              "visits":[{"hike_id":"hike-2","title":"Return","hike_date":"2026-02-01","distance_miles":3.0,"observation_count":2,"species_count":2,"new_species_count":1,"cumulative_species_count":3,"cover_url":""}],
              "routes":[{"hike_id":"hike-2","route_segments":[[{"lat":28.0,"lng":-82.0},{"lat":28.1,"lng":-81.9}]]}],
              "guidance":"Your records."
            }
            """.trimIndent(),
        )

        assertEquals("Oak Flat", profile.name)
        assertEquals(28.1, profile.latitude!!, 0.001)
        assertEquals(3, profile.speciesCount)
        assertEquals(4, profile.seasonalHistory.months.single().count)
        assertEquals(3, profile.visits.single().cumulativeSpeciesCount)
        assertEquals("Pink sundew", profile.taxonGroups.single().species.single().commonName)
        assertEquals("https://example.test/sundew.jpg", profile.taxonGroups.single().species.single().referencePhotoUrl)
        assertEquals("hike-2", profile.routes.single().hikeId)
        assertEquals(2, profile.routes.single().segments.single().size)
    }

    @Test
    fun `briefing retains deterministic reasons`() {
        val briefing = parseFieldBriefing(
            """
            {
              "area":{"id":"place-1","name":"Oak Flat","lat":28.1,"lng":-82.2,"radius_km":10},
              "period":{"label":"Jul–Sep"},
              "target_date":"2026-08-09",
              "guidance":"Frequency is not probability.",
              "research_questions":[{"id":"question-1","question":"Photograph the leaf underside","status":"open","tentative_name":"Orchid","evidence":"Check the vein pattern","revisit_on":"2026-09-01","anchor_photo":{"url":"https://example.test/old.jpg","thumbnail_url":"https://example.test/old-thumb.jpg"}}],
              "sections":[{"title":"Seasonal returns","items":[{"key":"taxon:1","taxon_id":1,"common_name":"Pink sundew","scientific_name":"Drosera capillaris","iconic_taxon_name":"Plantae","section":"Seasonal returns","reasons":["You recorded this around this time in 2025."],"reference_photo":{"url":"https://example.test/photo.jpg","attribution":"Jane Naturalist","license_code":"CC-BY"}}]}]
            }
            """.trimIndent(),
        )

        assertEquals("Oak Flat", briefing.areaName)
        assertEquals("place-1", briefing.areaId)
        assertEquals(28.1, briefing.latitude!!, 0.001)
        assertEquals("Jul–Sep", briefing.periodLabel)
        assertEquals("Seasonal returns", briefing.sections.single().title)
        assertTrue(briefing.sections.single().items.single().reasons.single().contains("2025"))
        assertEquals("Jane Naturalist", briefing.sections.single().items.single().referencePhotoAttribution)
        assertEquals("question-1", briefing.researchQuestions.single().id)
        assertEquals("https://example.test/old-thumb.jpg", briefing.researchQuestions.single().anchorPhotoThumbnailUrl)
    }

    @Test
    fun `hike parser includes synced field marks`() {
        val hike = parseHike(
            """
            {"id":"hike-1","title":"Marked route","field_marks":[{"id":"mark-1","hike_id":"hike-1","recording_session_id":"session-1","marked_at":"2026-08-09T12:00:00Z","lat":28.1,"lng":-82.1,"accuracy_meters":8.0,"mark_type":"wildlife","note":"Owl"}],"weather":{"provider":"open-meteo","provider_dataset":"forecast_best_match","algorithm_version":"route-centroid-interval-v1","temperature_min_c":25.0,"temperature_mean_c":27.0,"temperature_max_c":29.0,"precipitation_total_mm":0.6,"relative_humidity_mean_percent":74.0,"condition_label":"Rain"}}
            """.trimIndent(),
        )

        assertEquals("wildlife", hike.fieldMarks.single().markType)
        assertEquals("Owl", hike.fieldMarks.single().note)
        assertEquals("Rain", hike.weather?.conditionLabel)
        assertEquals(29.0, hike.weather?.temperatureMaxC!!, 0.001)
    }

    @Test
    fun `comparison keeps weather when only one hike is enriched`() {
        val comparison = parseHikeComparison(
            """
            {"hike_a":{"id":"a","hike_date":"2026-08-09"},"hike_b":{"id":"b","hike_date":"2025-08-09"},"species":{"shared":[],"only_a":[],"only_b":[]},"weather":{"hike_a":{"provider":"open-meteo","condition_label":"Overcast","temperature_mean_c":27.0},"hike_b":null}}
            """.trimIndent(),
        )

        assertEquals("Overcast", comparison.weatherA?.conditionLabel)
        assertEquals(null, comparison.weatherB)
    }

    @Test
    fun `comparison species keep their encounter thumbnails`() {
        val comparison = parseHikeComparison(
            """
            {"hike_a":{"id":"a"},"hike_b":{"id":"b"},"species":{"shared":[{"key":"taxon:1","taxon_id":1,"common_name":"Sundew","reference_photo_url":"https://example.test/sundew.jpg"}],"only_a":[],"only_b":[]}}
            """.trimIndent(),
        )

        assertEquals("https://example.test/sundew.jpg", comparison.shared.single().referencePhotoUrl)
    }

    @Test
    fun `comparison parses route overlap and accessible line coordinates`() {
        val comparison = parseHikeComparison(
            """
            {"hike_a":{"id":"a"},"hike_b":{"id":"b"},"route_overlap":{"reliable":true,"status":"complete","headline_percent":66.7,"guidance":"Directional lengths.","route_a":{"length_meters":1609.3,"matched_meters":965.6,"percent":60},"route_b":{"length_meters":1609.3,"matched_meters":1207,"percent":75},"segments":[{"id":"a:0","route":"a","state":"shared","distance_meters":804.6,"coordinates":[{"lat":28,"lng":-82},{"lat":28.01,"lng":-82}],"nearby_photos":[{"id":"photo-1","url":"https://example.test/thumb.jpg","species_names":["Example plant"],"distance_meters":8.2}]}]}}
            """.trimIndent(),
        )

        assertEquals(66.7, comparison.routeOverlap?.headlinePercent)
        assertEquals(60.0, comparison.routeOverlap?.routeAPercent)
        assertEquals(2, comparison.routeOverlap?.segments?.single()?.coordinates?.size)
        assertEquals("a:0", comparison.routeOverlap?.segments?.single()?.id)
        assertEquals(804.6, comparison.routeOverlap?.segments?.single()?.distanceMeters)
        assertEquals("Example plant", comparison.routeOverlap?.segments?.single()?.nearbyPhotos?.single()?.speciesNames?.single())
    }

    @Test
    fun `botanical atlas preserves grid evidence and unlocated records`() {
        val atlas = parseBotanicalAtlas(
            """
            {"filters":{"year":2026,"month":4,"taxon_id":42,"phenophase":"flowering","ecology_status":"native"},"grid_meters":100,"total_cell_count":1,"assigned_photo_observations":2,"uncertain_photo_observations":1,"unlocated_photo_observations":1,"route_coverage_complete":true,"guidance":"No record means unknown.","cells":[{"cell_id":"grid:1","grid_x":10,"grid_y":20,"center_lat":28.123,"center_lng":-82.234,"species_count":1,"visit_count":2,"everyday_count":0,"uncertain_count":1,"route_meters":150,"species":[{"species_key":"taxon:42","taxon_id":42,"common_name":"Sundew","scientific_name":"Drosera example","visit_count":2,"months":[4],"phenophases":["flowering"],"ecology_label":"native","ecology_region_code":"US-FL","ecology_place_name":"Florida","ecology_source":"iNaturalist","ecology_source_url":"https://www.inaturalist.org/taxa/42","photos":[{"id":"photo-1","url":"https://example.test/thumb.jpg","caption":"Flower"}],"uncertain_photos":[]}],"cooccurrences":[]}],"unlocated_evidence":[{"species_key":"taxon:42","common_name":"Sundew","date":"2026-04-01","place_name":"Marsh","photo":{"id":"photo-u","url":"https://example.test/u.jpg"}}]}
            """.trimIndent(),
        )

        assertEquals(100.0, atlas.gridMeters, 0.001)
        assertEquals(42L, atlas.taxonId)
        assertEquals("native", atlas.ecologyStatus)
        assertEquals("Sundew", atlas.cells.single().species.single().commonName)
        assertEquals("US-FL", atlas.cells.single().species.single().ecologyRegionCode)
        assertEquals("https://www.inaturalist.org/taxa/42", atlas.cells.single().species.single().ecologySourceUrl)
        assertEquals("photo-1", atlas.cells.single().species.single().photos.single().id)
        assertEquals("photo-u", atlas.unlocatedEvidence.single().photo?.id)
    }

    @Test
    fun `personal coverage keeps unavailable mapped trail gaps explicit`() {
        val coverage = parsePersonalCoverage(
            """{"hike_id":"hike-1","status":"complete","reliable":true,"new_ground_miles":1.4,"current_traveled_miles":3.0,"unique_recorded_miles_nearby":5.0,"traveled_miles_nearby":8.0,"nearby_prior_route_count":2,"mapped_trail_gap_available":false,"guidance":"Personal coverage only.","segments":[{"id":"coverage:0","state":"new_this_outing","distance_meters":2253.1,"coordinates":[{"lat":28,"lng":-82},{"lat":28.01,"lng":-82}]}]}""",
        )

        assertEquals(1.4, coverage.newGroundMiles, 0.001)
        assertEquals(8.0, coverage.traveledMilesNearby, 0.001)
        assertEquals(false, coverage.mappedTrailGapAvailable)
        assertEquals("new_this_outing", coverage.segments.single().state)
    }

    @Test
    fun `second look keeps revision evidence and private question photos`() {
        val snapshot = parseSecondLookSnapshot(
            """
            {
              "candidates":[{"id":"candidate-1","former_taxon_id":42,"former_name":"Old ID","former_rank":"species","match_reason":"same_confirmed_taxon","related_revision":"2026-12-01T12:00:00Z","changed":{"id":"obs-1","photo_id":"photo-1","common_name":"New ID","rank":"species","status":"confirmed","updated_at":"2026-12-01T12:00:00Z","photo":{"id":"photo-1","url":"https://example.test/a.jpg","thumbnail_url":"https://example.test/a-thumb.jpg"}},"related":{"id":"obs-2","photo_id":"photo-2","common_name":"Old ID","rank":"species","status":"confirmed","updated_at":"2026-12-02T12:00:00Z","photo":{"id":"photo-2","url":"https://example.test/b.jpg"}}}],
              "questions":[{"id":"question-1","question":"Check the leaf underside","status":"open","tentative_name":"Orchid","evidence":"Leaf shape","anchor_photo":{"id":"photo-3","url":"https://example.test/c.jpg"},"photos":[]}]
            }
            """.trimIndent(),
        )

        assertEquals("2026-12-01T12:00:00Z", snapshot.candidates.single().relatedRevision)
        assertEquals("https://example.test/b.jpg", snapshot.candidates.single().related.photo?.url)
        assertEquals("Check the leaf underside", snapshot.questions.single().question)
        assertEquals("photo-3", snapshot.questions.single().anchorPhoto?.id)
    }

    @Test
    fun `blind spots parse supporting photos without coordinates`() {
        val snapshot = parseBlindSpotsSnapshot(
            """
            {"guidance":"No record means unknown.","suggestions":[{"subject_key":"taxon:42:one_visit","gap_type":"one_visit","title":"Only one outing","reason":"One visit","next_action":"Look again","photo_count":20,"visit_count":1,"photos":[{"id":"photo-1","url":"https://example.test/a.jpg","thumbnail_url":"https://example.test/a-thumb.jpg","checked":true,"view_tags":["leaf"]}]}]}
            """.trimIndent(),
        )

        val gap = snapshot.suggestions.single()
        assertEquals("taxon:42:one_visit", gap.subjectKey)
        assertEquals(20, gap.photoCount)
        assertEquals(1, gap.visitCount)
        assertEquals(listOf("leaf"), gap.photos.single().viewTags)
    }

    @Test
    fun `trail medal history keeps first unlock separate from current eligibility`() {
        val history = parseTrailMedalHistory(
            """
            {"medals":[
              {"badge_id":"distance_10","title":"Ten miles","requirement":"Walk ten miles","eligible_now":false,
               "first_unlock":{"earned_at":"2026-10-03T15:00:00Z","date_precision":"exact","evidence_type":"route","source_hike_id":"hike-4"}},
              {"badge_id":"species_10","title":"Ten species","requirement":"Find ten species","eligible_now":true,"first_unlock":null}
            ]}
            """.trimIndent(),
        )

        assertEquals(2, history.medals.size)
        assertEquals(false, history.medals[0].eligibleNow)
        assertEquals("exact", history.medals[0].firstUnlock?.datePrecision)
        assertEquals("hike-4", history.medals[0].firstUnlock?.sourceHikeId)
        assertEquals(true, history.medals[1].eligibleNow)
        assertEquals(null, history.medals[1].firstUnlock)
    }

    @Test
    fun `yearbook retains period totals evidence and private editorial choices`() {
        val snapshot = parseYearbookSnapshot(
            """
            {
              "period":{"type":"month","start":"2026-11-01","end_exclusive":"2026-12-01","label":"November 2026","time_zone":"America/New_York","is_complete":true},
              "summary":{"outing_count":2,"miles":5.4,"active_seconds":7200,"place_count":1,"species_count":3,"photo_count":4,"everyday_species_count":1,"undated_confirmed_count":2,"places":[{"name":"Oak Flat","outing_count":2}]},
              "outings":[{"id":"hike-1","title":"Boardwalk","hike_date":"2026-11-04","distance_miles":2.2,"duration_seconds":3600,"location_name":"Oak Flat","is_archived":true}],
              "cover":{"photo_id":"photo-1","note":"A rainy walk.","photo":{"photo_id":"photo-1","url":"https://example.test/cover.jpg"}},
              "hidden_photo_ids":["photo-2"],
              "photos":[{"photo_id":"photo-1","date":"2026-11-04","common_name":"Pink sundew","scientific_name":"Drosera capillaris","url":"https://example.test/cover.jpg"}],
              "first_records":[{"species_key":"taxon:42","taxon_id":42,"common_name":"Pink sundew","date":"2026-11-04","photo_id":"photo-1","hike_id":"hike-1","first_type":"first_ever"}],
              "first_at_place":[],"first_this_year":[],"rediscoveries":[],
              "season":{"phenophase_counts":{"flowering":1},"species":[{"species_key":"taxon:42","name":"Pink sundew","phases":["flowering"],"photo_ids":["photo-1"]}]},
              "milestones":[],"open_questions":[],"monthly_sequence":[],"guidance":"Counts use dated journal records."
            }
            """.trimIndent(),
        )

        assertEquals("November 2026", snapshot.label)
        assertEquals(2, snapshot.summary.outingCount)
        assertEquals(5.4, snapshot.summary.miles, 0.001)
        assertEquals("photo-1", snapshot.coverPhotoId)
        assertEquals(listOf("photo-2"), snapshot.hiddenPhotoIds)
        assertEquals("first_ever", snapshot.firstRecords.single().firstType)
        assertEquals(1, snapshot.phenophaseCounts["flowering"])
        assertEquals("photo-1", snapshot.photos.single().photoId)
    }
}
