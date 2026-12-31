package com.hikejournal.app.ui

import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.Photo
import com.hikejournal.app.data.RoutePoint
import com.hikejournal.app.data.SpeciesLabel
import org.junit.Assert.*
import org.junit.Test

class HikeRecapTest {
    private fun point(x: Double) = RoutePoint(0.0, x)
    private val hike = Hike(
        "a", "Pine trail", "2026-07-12", 4.1, 3600, "2026-07-12T10:00:00Z",
        "Meadow", "Private journal", false, coverUrl = "", photoCount = 10, speciesCount = 5,
        routeSegments = listOf(listOf(point(0.0), point(.01)), listOf(point(.1), point(.13))),
    )
    private fun photo(id: String, x: Double?, name: String = id) = Photo(
        id, hike.id, "file:///$id.jpg", "Private caption", null, null, 0.0, x, null, null,
        "image/jpeg", "ready", species = listOf(SpeciesLabel(name, "", "confirmed", true)),
    )

    @Test fun projectsOntoEdgesByDistanceWithoutJoiningSeparateLegs() {
        val path = RouteReplayPath(hike.routeSegments)
        assertEquals(.125f, path.sightingProgress(point(.005))!!, .0001f)
        assertEquals(.75f, path.sightingProgress(RoutePoint(.0001, .12))!!, .0001f)
        assertTrue(path.sightingProgress(point(.01))!! < path.sightingProgress(point(.1))!!)
        assertNull(path.sightingProgress(point(.05)))
        assertNull(path.sightingProgress(point(Double.NaN)))
        assertNull(path.sightingProgress(RoutePoint(96.0, 0.0)))
        assertNull(path.sightingProgress(point(.9)))
        assertArrayEquals(floatArrayOf(0f, .25f), path.progressBySegment().first(), .0001f)
        assertArrayEquals(floatArrayOf(.25f, 1f), path.progressBySegment().last(), .0001f)
    }

    @Test fun retracedTrailsUseCaptureTimesAndDateLineCrossingsTakeTheShortWay() {
        val story = buildHikeRecap(hike.copy(
            routeSegments = listOf(listOf(point(179.98), point(-179.98), point(179.98))),
            photos = listOf(
                photo("late", 180.0).copy(takenAt = "2026-07-12T10:45:00Z"),
                photo("early", 180.0).copy(takenAt = "2026-07-12T10:15:00Z"),
            )
        ))
        assertEquals(listOf("early", "late"), story.sightings.map { it.name })
        assertEquals(.25f, story.sightings.first().progress!!, .0001f)
        assertEquals(.75f, story.sightings.last().progress!!, .0001f)
    }

    @Test fun usesDistinctConfirmedPhotosWithMappedExamplesFirstAndScientificFallback() {
        val fern = photo("fern", .11, "Fern")
        val recap = buildHikeRecap(hike.copy(photos = listOf(
            photo("unlocated", null), photo("gap", .05), photo("duplicate", null, "fern"),
            fern, photo("wrong", .12).copy(hikeId = "b"),
            photo("movie", .01).copy(url = "file:///video.MP4?token=1"),
            photo("empty", .01).copy(url = ""), photo("unknown", .01, " Unknown Species "),
            photo("same", .12).copy(url = fern.url + "?new"),
            photo("pending", .01).copy(species = listOf(SpeciesLabel("Pine", "", "suggested", true))),
            photo("primary", .003).copy(species = listOf(SpeciesLabel("Oak", "", "confirmed", false),
                SpeciesLabel("unknown", "Quercus alba", "confirmed", true))),
        )))
        assertEquals(listOf("Quercus alba", "Fern", "gap", "unlocated"), recap.sightings.map { it.name })
        assertTrue(recap.sightings.last().progress == null)
        assertEquals(recap.finishAt - RECAP_STOP_MS * 2, recap.stopAt(2))
    }

    @Test fun pausesAtEachSightingThenResumesAndFinishesWithTotals() {
        val recap = buildHikeRecap(hike.copy(photos = listOf(photo("first", .005), photo("next", .12))))
        assertEquals(0f, recap.frame(0).progress)
        val start = recap.stopAt(0)
        val end = start + RECAP_STOP_MS
        assertTrue(recap.frame(start - 100).progress < .125f)
        assertEquals("first", recap.frame(start).stop?.name)
        assertEquals(.125f, recap.frame(end - 1).progress, .00001f)
        assertNull(recap.frame(end).stop)
        assertTrue(recap.frame(end + 100).progress > .125f)
        assertEquals(1f, recap.frame(recap.finishAt).progress)
        assertEquals(0, recap.frame(recap.finishAt).finishMillis)
        assertEquals(listOf("4.10", "1h", "5", "10"), recap.totals.map { it.first })
    }

    @Test fun capsHighlightsAcrossTheTrailAndHandlesOneRemainingSlot() {
        val photos = List(40) { photo("plant$it", it / 4000.0) }
        val recap = buildHikeRecap(hike.copy(photos = photos.reversed()))
        assertEquals(MAX_RECAP_SIGHTINGS, recap.sightings.size)
        assertEquals("plant0", recap.sightings.first().name)
        assertEquals("plant39", recap.sightings.last().name)
        assertTrue(recap.durationMillis < 60_000)
        val mix = photos.take(5) + listOf(photo("bird", null), photo("moss", .05))
        assertEquals(6, buildHikeRecap(hike.copy(photos = mix)).sightings.size)
    }

    @Test fun hidesLocationAndSkipsUnusedTimeWithNoMapOrNoSightings() {
        val route = buildHikeRecap(hike)
        assertTrue(route.mapped)
        assertTrue(route.sightings.isEmpty())
        assertEquals(.5f, route.frame(RECAP_INTRO_MS + 6000).progress)
        val hidden = HikeRecap(hike, route.path, listOf(RecapSighting(photo("Oak", .005), "Oak", "", .5f)), false)
        assertFalse(hidden.mapped)
        assertFalse(hidden.title.contains(hike.title))
        assertEquals(RECAP_INTRO_MS, hidden.stopAt(0))
        assertEquals(RECAP_INTRO_MS + RECAP_STOP_MS, hidden.finishAt)
        val noRoute = buildHikeRecap(hike.copy(routeSegments = emptyList(), photos = listOf(photo("Oak", .005))))
        assertFalse(noRoute.mapped)
        assertNull(noRoute.sightings.single().progress)
        assertEquals("Oak", noRoute.frame(RECAP_INTRO_MS).stop?.name)
    }
}
