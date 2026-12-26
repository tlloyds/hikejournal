package com.hikejournal.app.ui

import com.hikejournal.app.data.*
import org.junit.Assert.*
import org.junit.Test

class WrappedStoryTest {
    private val edition = parseYearbookSnapshot("""
        {
          "period":{"type":"year","start":"2026-01-01","label":"2026"},
          "summary":{"outing_count":2,"miles":9.4,"place_count":1,"species_count":1,"photo_count":3},
          "outings":[{"id":"a","title":"Pine","hike_date":"2026-02-02","distance_miles":3.2},
                     {"id":"b","title":"Willow","hike_date":"2026-04-06","distance_miles":6.2}],
          "routes":[{"hike_id":"a","route_segments":[[{"lat":27.1,"lng":-80},{"lat":27.6,"lng":-80.1}]]},
                    {"hike_id":"b","route_segments":[[{"lat":27,"lng":-79},{"lat":28,"lng":-78}],
                                                       [{"lat":27,"lng":-80},{"lat":27.1,"lng":-80}]]}],
          "cover":{"photo_id":"hidden"},
          "photos":[{"photo_id":"hidden","url":"https://images.example/p.jpg?old","common_name":"Pine"},
                    {"photo_id":"visible","url":"https://images.example/b.jpg","common_name":"Willow"}],
          "hidden_photo_ids":["hidden"],
          "first_records":[{"photo_id":"hidden","common_name":"Pine"}],
          "monthly_sequence":[{"year":2026,"month":2,"miles":3.2,"species_count":1},
                              {"year":2026,"month":4,"miles":6.2,"species_count":1}]
        }
    """)
    private fun hike(id: String, url: String = "https://images.example/$id.jpg") = Hike(
        id, "Hike $id", "2026-02-02", 4.0, durationSeconds = 3600,
        locationName = "", notes = "", isArchived = false, coverUrl = url, coverPhotoId = "cover-$id",
        photoCount = 25, speciesCount = 3,
    )

    @Test fun matchesOnlyThisEditionsHikesAndKeepsDistinctCounts() {
        val story = buildWrappedStory(edition, listOf(hike("a"), hike("b"), hike("c")))
        val chapters = story.pages.map { it.chapter }
        val trail = chapters.filterIsInstance<Chapter.Trail>().single()
        assertEquals(2, trail.route!!.segments.size)
        assertEquals("Willow", trail.outing.title)
        assertTrue(trail.longest)
        assertEquals(50, story.photoCount)
        assertEquals(7200L, story.seconds)
        assertEquals(1, story.summary.speciesCount)
        assertEquals(4, chapters.filterIsInstance<Chapter.Peak>().single().month.month)
        assertFalse(story.gallery.any { it.photoId == "cover-c" })
        assertEquals(Chapter.Recap, chapters.last())
        assertEquals("2 hikes on Mondays", chapters.filterIsInstance<Chapter.Time>().single().favoriteDay)
    }

    @Test fun neverShowsHiddenImageThroughNewSignedUrlOrDiscovery() {
        val story = buildWrappedStory(edition, listOf(hike("a", "https://images.example/p.jpg?new")))
        assertEquals("visible", story.cover?.photoId)
        assertFalse(story.pages.flatMap { it.frames }.any { it.url.contains("p.jpg") })
        assertNull(story.pages.map { it.chapter }.filterIsInstance<Chapter.Guide>().single().discovery)
        assertEquals(3, story.photoCount)
        assertEquals("field guide photos", story.photoLabel)
    }

    @Test fun preservesLocalCoverAndHiddenPhotosWhenRefreshingUneditedResponse() {
        val edits = YearbookEdits("cover-a", listOf("hidden", "cover-b"), "Rain")
        val refreshed = YearbookEdits.decode(edits.encode()).applyTo(edition)
        val story = buildWrappedStory(refreshed, listOf(hike("a"), hike("b", "https://images.example/other.jpg")))
        assertEquals("cover-a", story.cover?.photoId)
        assertEquals("Rain", refreshed.coverNote)
        assertFalse(story.pages.flatMap { it.frames }.any { it.photoId in edits.hidden })
        assertEquals(YearbookEdits(null, listOf("hidden"), "Rain"), edits.forServer(edition))
    }

    @Test fun emptyMonthDoesNotPlayAndPhotoOnlyMonthOmitsTrailChapters() {
        val empty = parseYearbookSnapshot("""{"period":{"type":"month","start":"2024-02-01"}}""")
        assertTrue(buildWrappedStory(empty, listOf(hike("a"))).pages.isEmpty())
        val photos = empty.copy(summary = empty.summary.copy(photoCount = 2, speciesCount = 1), photos = edition.photos)
        val story = buildWrappedStory(photos, emptyList())
        assertEquals(listOf(Chapter.Cover, Chapter.Guide(null), Chapter.Photos, Chapter.Recap), story.pages.map { it.chapter })
        assertEquals(2, story.totals.size)
        assertEquals("February 2024", periodName(empty.periodType, empty.periodStart))
    }

    @Test fun largeYearKeepsFourPhotosAcrossTheYearAndBoundsRouteDrawing() {
        val outings = List(240) { index ->
            edition.outings.first().copy(id = index.toString(), date = "2026-%02d-01".format(java.util.Locale.US, index / 20 + 1))
        }
        val hikes = outings.map { hike(it.id).copy(hikeDate = it.date) }
        val story = buildWrappedStory(edition.copy(
            summary = edition.summary.copy(outingCount = outings.size),
            outings = outings,
            routes = outings.map { edition.routes.first().copy(hikeId = it.id) },
        ), hikes)
        val reel = story.pages.single { it.chapter == Chapter.Photos }.frames
        assertEquals(4, reel.size)
        assertTrue(reel.first().date < "2026-04-01")
        assertTrue(reel.last().date >= "2026-10-01")
        assertEquals(reel, story.pages.single { it.chapter == Chapter.Photos }.frames)
        assertEquals(12, story.pages.map { it.chapter }.filterIsInstance<Chapter.Distance>().single().routes.size)
        assertEquals(6000, story.photoCount)
    }

    @Test fun hiddenAutoCoverDoesNotSuppressOtherIdentifiableCovers() {
        val story = buildWrappedStory(edition.copy(hiddenPhotoIds = listOf("hike:a")),
            listOf(hike("a").copy(coverPhotoId = null), hike("b", "https://images.example/other.jpg").copy(coverPhotoId = null)))
        val frames = story.pages.flatMap { it.frames }
        assertTrue(frames.any { it.photoId == "hike:b" })
        assertFalse(frames.any { it.photoId == "hike:a" })
    }

    @Test fun ignoresInvalidTracksAndDoesNotInventAMostVisitedPlace() {
        val invalid = listOf(RoutePoint(200.0, 1.0), RoutePoint(3.0, Double.NaN))
        val story = buildWrappedStory(edition.copy(routes = listOf(MapRoute("a", listOf(invalid)))), emptyList())
        val chapters = story.pages.map { it.chapter }
        assertNull(chapters.filterIsInstance<Chapter.Trail>().single().route)
        assertFalse(chapters.any { it is Chapter.Time || it is Chapter.Place })
        assertEquals("59s", trailTime(59))
        assertEquals("10m", trailTime(600))
        assertEquals("36h 5m", trailTime(129900))
    }

    @Test fun usesServerTimeAndAddsOnlyVisibleSpeciesPhotos() {
        val groupPhoto = YearbookPhoto("plant", "2026-01-01", "Fern", "", "", "https://example.test/plant")
        val data = edition.copy(
            summary = edition.summary.copy(outingCount = 114, activeSeconds = 36000, timedHikeCount = 11, speciesCount = 737),
            speciesGroups = listOf(YearbookSpeciesGroup("plants", 500, groupPhoto),
                YearbookSpeciesGroup("animals", 237, null)),
            hiddenPhotoIds = edition.hiddenPhotoIds + "plant",
        )
        val story = buildWrappedStory(data, listOf(hike("a"), hike("b")))
        assertEquals(36000L, story.seconds)
        assertEquals(11, story.timedHikes)
        val groups = story.pages.map { it.chapter }.filterIsInstance<Chapter.SpeciesGroup>()
        assertEquals(listOf(500, 237), groups.map { it.group.speciesCount })
        assertNull(groups.first().group.photo)
        assertFalse(story.pages.flatMap { it.frames }.any { it.photoId == "plant" })
    }

    @Test fun videoOptionsRemovePrivateLocationsAndNotes() {
        val photo = YearbookPhoto("p", "2026-01-01", "Fern", "", "Secret trail", "https://example.test/p", "Secret Park")
        val story = buildWrappedStory(edition.copy(
            coverNote = "Private note", coverPhotoId = "p", photos = listOf(photo),
            outings = edition.outings.map { it.copy(locationName = "Secret Park") },
        ), emptyList())
        val redacted = buildFieldNotesVideoStory(story, WrappedVideoOptions(routesAndPlaces = false))
        assertEquals("", redacted.edition.coverNote)
        assertTrue(redacted.pages.none { it.chapter is Chapter.Place })
        assertTrue(redacted.pages.flatMap { it.frames }.all { it.locationName.isBlank() && it.caption.isBlank() })
        assertTrue(redacted.pages.map { it.chapter }.filterIsInstance<Chapter.Trail>()
            .all { it.route == null && it.outing.locationName.isBlank() && it.outing.title == "A route to remember" })
    }

    @Test fun videoShortensHoldsWithoutCuttingTheSceneReveal() {
        val cover = WrappedPage(Chapter.Cover)
        val distance = WrappedPage(Chapter.Distance(emptyList()))
        assertEquals(3_000, videoDurationMillis(cover))
        assertEquals(4_200, videoDurationMillis(distance))
        assertEquals(1_450f / distance.durationMillis, videoFrameProgress(distance, 1_450f), .001f)
        assertEquals(1f, videoFrameProgress(distance, 4_200f), .001f)
        val photos = WrappedPage(Chapter.Photos, edition.photos + edition.photos)
        assertEquals(.25f, videoFrameProgress(photos, videoDurationMillis(photos) / 4f), .001f)
        assertEquals(1f, videoFrameProgress(photos, videoDurationMillis(photos).toFloat()), .001f)
    }

    @Test fun speciesDiscoveryUsesAnUnusedNamedPhotoAndScientificNamesWhenNeeded() {
        val unnamed = YearbookPhoto("unknown", "2026-01-01", "Unknown species", "", "", "https://example.test/unknown")
        val named = unnamed.copy(photoId = "named", commonName = "Unknown species", scientificName = "Polystichum munitum", url = "https://example.test/named")
        val other = named.copy(photoId = "other", url = "https://example.test/other")
        val story = buildWrappedStory(edition.copy(photos = listOf(unnamed, other, named),
            hiddenPhotoIds = emptyList(), coverPhotoId = "named", firstRecords = emptyList()), emptyList())
        assertEquals("named", story.cover?.photoId)
        assertEquals("other", story.pages.single { it.chapter is Chapter.Guide }.frames.single().photoId)
        assertEquals("Polystichum munitum", speciesDisplayName(named))
        assertEquals("", speciesDisplayName(unnamed))
    }

    @Test fun speciesOverviewAndGroupsUseDifferentPhotos() {
        val cover = YearbookPhoto("cover", "2026-01-01", "Pine", "", "", "https://example.test/cover")
        val fungus = cover.copy(photoId = "fungus", commonName = "Morel", url = "https://example.test/fungus")
        val overview = cover.copy(photoId = "overview", commonName = "Fern", url = "https://example.test/overview")
        val data = edition.copy(
            summary = edition.summary.copy(outingCount = 0, miles = 0.0, activeSeconds = 0, timedHikeCount = 0),
            outings = emptyList(), routes = emptyList(), monthlySequence = emptyList(),
            photos = listOf(cover, fungus, overview), hiddenPhotoIds = emptyList(), coverPhotoId = "cover",
            firstRecords = listOf(edition.firstRecords.first().copy(photoId = "fungus"),
                edition.firstRecords.first().copy(photoId = "overview")),
            speciesGroups = listOf(YearbookSpeciesGroup("fungi", 1, fungus, listOf(fungus))),
        )
        val story = buildWrappedStory(data, emptyList())
        val guide = story.pages.single { it.chapter is Chapter.Guide }
        val group = story.pages.single { it.chapter is Chapter.SpeciesGroup }
        assertEquals("overview", guide.frames.single().photoId)
        assertEquals("fungus", group.frames.single().photoId)
        val ids = story.pages.flatMap { it.frames }.map { it.photoId }
        assertEquals(ids.distinct(), ids)
    }

    @Test fun groupUsesAnAlternateWhenItsFirstPhotoIsAlreadyUsed() {
        val cover = YearbookPhoto("cover", "2026-01-01", "Morel", "", "", "https://example.test/cover")
        val alternate = cover.copy(photoId = "alternate", url = "https://example.test/alternate")
        val data = edition.copy(
            summary = edition.summary.copy(outingCount = 0, miles = 0.0, activeSeconds = 0, timedHikeCount = 0),
            outings = emptyList(), routes = emptyList(), monthlySequence = emptyList(),
            photos = listOf(cover, alternate), hiddenPhotoIds = emptyList(), coverPhotoId = "cover",
            speciesGroups = listOf(YearbookSpeciesGroup("fungi", 1, cover, listOf(cover, alternate))),
        )
        val story = buildWrappedStory(data, emptyList())
        assertEquals("alternate", story.pages.single { it.chapter is Chapter.SpeciesGroup }.frames.single().photoId)
        val single = buildWrappedStory(data.copy(photos = listOf(cover),
            speciesGroups = listOf(YearbookSpeciesGroup("fungi", 1, cover))), emptyList())
        assertTrue(single.pages.single { it.chapter is Chapter.SpeciesGroup }.frames.isEmpty())
    }
}
