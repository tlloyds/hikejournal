package com.hikejournal.app.ui

import com.hikejournal.app.data.FieldMark
import com.hikejournal.app.data.WeatherSnapshot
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

    @Test fun retainsDistinctPhotosOfTheSameSpeciesAndUsesScientificFallback() {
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
        assertEquals(listOf("Quercus alba", "Fern", "fern", "gap", "unlocated"), recap.sightings.map { it.name })
        assertTrue(recap.sightings.last().progress == null)
        assertEquals(recap.speciesAt - RECAP_STOP_MS * 3, recap.stopAt(2))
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
        assertEquals(listOf("4.10", "1h", "14:38", "5", "10"), recap.totals.map { it.first })
    }

    @Test fun randomSixCanBeResizedOrReshuffledWithoutChangingRouteOrder() {
        val photos = List(40) { photo("plant$it", it / 4000.0) }
        val recap = buildHikeRecap(hike.copy(photos = photos.reversed(), weather = weather))
        val picks = recap.photos
        assertEquals(6, recap.sightings.size)
        assertEquals(40, picks.eligible.size)
        val other = picks.shuffle(kotlin.random.Random(7))
        assertNotEquals(picks.ids.toSet(), other.ids.toSet())
        assertEquals(picks.ids.toSet(), picks.resize(8).resize(6).ids.toSet())
        assertTrue(picks.resize(-1).selected.isEmpty())
        assertEquals(8, picks.resize(9).selected.size)
        for (n in 0..8) {
            val story = recap.copy(photos = picks.resize(n).shuffle())
            assertEquals(n, story.sightings.distinctBy { it.photo.id }.size)
            assertEquals(story.sightings.sortedBy { it.progress }, story.sightings)
            assertTrue(story.durationMillis < 60_000)
            assertEquals(0, story.durationMillis % 50)
            for (i in story.sightings.indices) {
                val start = story.stopAt(i)
                assertEquals(story.sightings[i], story.frame(start).stop)
                assertEquals(story.sightings[i], story.frame(start + story.stopDuration - 1).stop)
                assertNotEquals(story.sightings[i], story.frame(start + story.stopDuration).stop)
            }
            assertEquals(0, story.frame(story.speciesAt).speciesMillis)
            assertEquals(recap.stats, story.stats)
        }
    }

    @Test fun manualPicksCanReachTheWholeHikeAndAreLimitedToEightUniqueEligiblePhotos() {
        val photos = List(14) { photo("oak$it", it / 2000.0, "Oak") } + photo("tail", null)
        val options = buildHikeRecap(hike.copy(photos = photos)).photos
        val manual = options.choose(listOf("foreign", "tail", "oak13", "oak13", "oak3"))
        assertEquals(listOf("oak3", "oak13", "tail"), manual.selected.map { it.photo.id })
        assertEquals(8, options.choose(photos.map { it.id }).selected.size)
        assertTrue(manual.choose(emptyList()).selected.isEmpty())
        assertTrue(manual.resize(4).ids.containsAll(manual.ids))
    }

    @Test fun noIdsAreOptInAndNeverPublishGuessesOrCaptions() {
        val entries = listOf(photo("a", .01).copy(species = emptyList()),
            photo("b", .002).copy(species = listOf(SpeciesLabel("Secret guess", "", "suggested", true))),
            photo("c", null, "Unknown Species"), photo("v", .01).copy(contentType = "video/mp4"),
            photo("empty", .01).copy(url = "", species = emptyList()), photo("foreign", .01).copy(hikeId = "b"))
        val story = buildHikeRecap(hike.copy(photos = entries, speciesCount = 0))
        assertTrue(story.photos.eligible.isEmpty())
        assertTrue(story.photos.choose(listOf("a")).ids.isEmpty())
        val picks = story.photos.allowWithoutIds(true)
        assertEquals(listOf("b", "a", "c"), picks.selected.map { it.photo.id })
        val replay = story.copy(photos = picks)
        assertEquals(0, replay.stats.speciesCount)
        assertEquals("Trail moment", replay.describeFrame(replay.stopAt(0) + 10))
        assertTrue(replay.sightings.all { it.name.isEmpty() && it.scientificName.isEmpty() })
        assertTrue(picks.allowWithoutIds(false).ids.isEmpty())
        assertTrue(picks.resize(0).allowWithoutIds(false).allowWithoutIds(true).ids.isEmpty())
    }

    @Test fun filteringManualPicksDoesNotSubstituteOtherPhotos() {
        val data = listOf(photo("oak", .01), photo("bird", .02), photo("sky", null).copy(species = emptyList()))
        val all = buildHikeRecap(hike.copy(photos = data)).photos.allowWithoutIds(true)
        val manual = all.choose(listOf("sky", "bird"))
        assertEquals(listOf("bird"), manual.allowWithoutIds(false).ids)
        assertEquals(listOf("bird"), manual.allowWithoutIds(false).allowWithoutIds(true).ids)
        assertFalse(all.canShuffle)
        assertNotEquals(manual.ids.toSet(), manual.shuffle().ids.toSet())
    }

    @Test fun hidesLocationAndSkipsUnusedTimeWithNoMapOrNoSightings() {
        val route = buildHikeRecap(hike)
        assertTrue(route.mapped)
        assertTrue(route.sightings.isEmpty())
        assertEquals(.5f, route.frame(RECAP_INTRO_MS + 6000).progress)
        val hidden = HikeRecap(hike, route.path, RecapPhotos.initial(listOf(RecapSighting(photo("Oak", .005), "Oak", "", .5f))), false)
        assertFalse(hidden.mapped)
        assertFalse(hidden.title.contains(hike.title))
        assertEquals(RECAP_INTRO_MS, hidden.stopAt(0))
        assertEquals(RECAP_INTRO_MS + RECAP_STOP_MS, hidden.speciesAt)
        val noRoute = buildHikeRecap(hike.copy(routeSegments = emptyList(), photos = listOf(photo("Oak", .005))))
        assertFalse(noRoute.mapped)
        assertNull(noRoute.sightings.single().progress)
        assertEquals("Oak", noRoute.frame(RECAP_INTRO_MS).stop?.name)
    }

    private val weather = WeatherSnapshot(
        "open-meteo", "archive", "v1", null, null, 12.0, 15.0, 18.0, 14.0,
        2.54, 72.0, 81.0, 16.09344, "Rain",
    )

    @Test fun weatherAndSpeciesChaptersHaveSeekableBoundariesAndFitUnderOneMinute() {
        val story = buildHikeRecap(hike.copy(weather = weather,
            photos = List(8) { photo("plant$it", (it + 1) / 1000.0) }))
        assertEquals(6, story.sightings.size)
        assertTrue(story.durationMillis < 60_000)
        assertEquals(-1, story.frame(RECAP_INTRO_MS - 1).weatherMillis)
        assertEquals(0, story.frame(RECAP_INTRO_MS).weatherMillis)
        assertEquals(RECAP_WEATHER_MS - 1, story.frame(story.routeAt - 1).weatherMillis)
        assertEquals(-1, story.frame(story.routeAt).weatherMillis)
        assertEquals(0f, story.frame(story.routeAt).progress)
        assertEquals(story.sightings.first(), story.frame(story.stopAt(0)).stop)
        assertEquals(-1, story.frame(story.speciesAt - 1).speciesMillis)
        assertEquals(0, story.frame(story.speciesAt).speciesMillis)
        assertEquals(RECAP_SPECIES_MS - 1, story.frame(story.finishAt - 1).speciesMillis)
        assertEquals(0, story.frame(story.finishAt).finishMillis)
        assertEquals(RECAP_FINISH_MS, story.frame(story.durationMillis).finishMillis)
        val hidden = story.copy(weather = null)
        assertEquals(story.durationMillis - RECAP_WEATHER_MS, hidden.durationMillis)
        assertEquals(story.stopAt(0) - RECAP_WEATHER_MS, hidden.stopAt(0))
    }

    @Test fun formatsSavedConditionsInJournalUnitsAndSkipsMissingValues() {
        val values = weather.recapWeather()!!
        assertEquals("54–64°F", values.temperature)
        assertEquals("Rain", values.condition)
        assertTrue(values.credit.contains("Open-Meteo"))
        assertEquals(listOf("Feels like 57°F", "72% humidity", "10 mph wind", "0.10 in precip."), values.details)
        val empty = weather.copy(temperatureMeanC = null, temperatureMinC = Double.NaN, temperatureMaxC = null,
            apparentTemperatureMeanC = null, precipitationTotalMm = -1.0, relativeHumidityMeanPercent = 102.0,
            windSpeedMeanKph = Double.POSITIVE_INFINITY, cloudCoverMeanPercent = null, conditionLabel = "Conditions recorded")
        assertNull(empty.recapWeather())
        assertEquals(RECAP_INTRO_MS, buildHikeRecap(hike.copy(weather = empty)).routeAt)
        assertEquals("32°F", empty.copy(temperatureMeanC = 0.0).recapWeather()!!.temperature)
        assertEquals(listOf("18% cloud cover"), empty.copy(cloudCoverMeanPercent = 18.0).recapWeather()!!.details)
        assertEquals("Snow", empty.copy(conditionLabel = "Snow").recapWeather()!!.condition)
    }

    @Test fun wholeHikeIncludesAllDistinctConfirmedTaxaEvenWithoutHighlightImages() {
        val oak = SpeciesLabel("Oak", "Quercus", "confirmed", true, taxonId = 1, iconicTaxonName = "Plantae")
        val bird = SpeciesLabel("Wren", "", "confirmed", true, taxonId = 2, iconicTaxonName = "Aves")
        val entries = listOf(photo("a", .1).copy(species = listOf(oak, bird)),
            photo("b", null).copy(species = listOf(oak.copy(commonName = "White oak"))),
            photo("c", null).copy(url = "", species = listOf(oak.copy(taxonId = 3, commonName = "Pine"))),
            photo("d", null).copy(species = listOf(bird.copy(taxonId = 5, status = "suggested"))),
            photo("e", null, "Unknown"), photo("video", null).copy(contentType = "video/mp4"))
        val data = hike.copy(speciesCount = 0, photoCount = 6, photos = entries + photo("foreign", null).copy(hikeId = "b"))
        val story = buildHikeRecap(data)
        val recap = story.copy(photos = story.photos.resize(0), showMapAndTitle = false)
        assertEquals(3, recap.stats.speciesCount)
        assertEquals(3, recap.stats.identifiedPhotos)
        assertEquals(listOf("plants" to 2, "birds" to 1), recap.stats.groups)
        assertEquals("3 species observed", recap.describeFrame(recap.speciesAt))
        assertTrue(("6" to "photos & videos") in recap.totals)
        val partial = buildHikeRecap(data.copy(speciesCount = 32, photoCount = 53)).stats
        assertEquals(32, partial.speciesCount)
        assertTrue(partial.groups.isEmpty())
        assertEquals(0, partial.identifiedPhotos)
    }

    @Test fun paceUsesActiveTimeAndSkipsInsufficientDataAndMarkNotes() {
        val mark = FieldMark("m", hike.id, null, "", 0.0, 0.0, null, "note", "secret")
        val recap = buildHikeRecap(hike.copy(distanceMiles = 2.0, durationSeconds = 2410,
            fieldMarks = listOf(mark, mark, mark.copy(id = "other", hikeId = "b"))))
        assertTrue(("20:05" to "avg min/mi") in recap.totals)
        assertTrue(("1" to "field mark") in recap.totals)
        assertFalse(recap.describeFrame(recap.finishAt).contains("secret"))
        val sparse = buildHikeRecap(hike.copy(distanceMiles = null, routeSegments = emptyList(),
            speciesCount = 0, photoCount = 0, durationSeconds = null))
        assertEquals(RECAP_INTRO_MS + RECAP_FINISH_MS, sparse.durationMillis)
        assertTrue(sparse.totals.isEmpty())
    }
}
