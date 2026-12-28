package com.hikejournal.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CelebrationsTest {
    @Test
    fun `batch reveal distinguishes possible new species from confirmed records`() {
        val known = listOf(species(1, "Known bird", "Aves"))
        val status = batchStatus(
            reviewItem("one", 1, "Known bird", "Aves"),
            reviewItem("two", 2, "New fern", "Plantae"),
            reviewItem("three", 3, "New jay", "Aves"),
        )

        val celebration = buildReviewBatchCelebration(status, known)

        assertEquals("2 possible new species", celebration?.title)
        assertEquals("2", celebration?.highlights?.last()?.value)
        assertEquals(
            listOf("https://example.test/two.jpg", "https://example.test/three.jpg"),
            celebration?.imageUrls,
        )
    }

    @Test
    fun `single fresh recommendation celebrates before confirmation and skips known species`() {
        val item = reviewItem("one", 1, "New fern", "Plantae")
        val reveal = checkNotNull(item.singleIdentificationReveal())
        val sameResult = checkNotNull(item.copy(observationId = "different").singleIdentificationReveal())

        assertEquals(reveal.id, sameResult.id)
        assertEquals("A possible new species", buildIdentificationCelebration(reveal, emptyList())?.title)
        val nowKnown = listOf(species(1, "Known fern", "Plantae"))
        assertNull(buildIdentificationCelebration(reveal, nowKnown))
        assertEquals(
            "A possible new species",
            buildIdentificationCelebration(reveal.withKnownSpecies(emptySet()), nowKnown)?.title,
        )
        assertNull(item.copy(candidates = emptyList()).singleIdentificationReveal())
    }

    @Test
    fun `completed chunks preserve result snapshots across reload and dedupe across chunks`() {
        val first = reviewItem("one", 1, "New fern", "Plantae")
        val duplicate = reviewItem("two", 1, "New fern", "Plantae")
        val second = reviewItem("three", 2, "New jay", "Aves")
        val partial = SpeciesReviewBatchCheckpoint().withCompletedChunk(batchStatus(first))
        val restored = partial.copy(
            suggestions = org.json.JSONArray(partial.suggestions.toSuggestionJson().toString())
                .identificationSuggestions(),
        )
        val checkpoint = restored.withCompletedChunk(batchStatus(duplicate, second))
        val original = checkpoint.toReveal("request-1").withKnownSpecies(emptySet())

        val decoded = IdentificationReveal.decode(original.id, original.encode())
        val celebration = buildIdentificationCelebration(decoded, listOf(species(1, "Now accepted", "Plantae")))

        assertEquals(original, decoded)
        assertEquals("batch:request-1", decoded.id)
        assertEquals(3, decoded.processedCount)
        assertEquals("2 possible new species", celebration?.title)
        assertEquals(listOf(first.photo.url, second.photo.url), celebration?.imageUrls)
    }

    @Test
    fun `review confirmations survive guide cache invalidation and count each species only once`() {
        val known = listOf(species(1, "Known bird", "Aves").copy(latestSeen = "2026-08-09"))
        val first = reviewItem("first", 2, "New fern", "Plantae")
        val duplicate = reviewItem("duplicate", 2, "New fern", "Plantae")
        val next = reviewItem("next", 3, "New jay", "Aves")
        val tracker = ReviewConfirmationCelebrations(known)

        // The batch's possible-new dialog is separate and never consumes an
        // actual new-species celebration when the user accepts a suggestion.
        assertEquals("2 possible new species",
            buildReviewBatchCelebration(batchStatus(first, duplicate, next), known)?.title)
        val firstCelebration = tracker.onConfirmed(first.candidates.first(), first)
        assertEquals(CelebrationKind.Discovery, firstCelebration?.kind)
        assertEquals("New fern", firstCelebration?.title)
        assertEquals("2", firstCelebration?.highlights?.first()?.value)
        assertEquals(listOf(first.photo.url), firstCelebration?.imageUrls)
        assertNull(tracker.onConfirmed(duplicate.candidates.first(), duplicate))
        val nextCelebration = tracker.onConfirmed(next.candidates.first(), next)
        assertEquals("New jay", nextCelebration?.title)
        assertEquals("3", nextCelebration?.highlights?.first()?.value)
        val old = reviewItem("known", 1, "Known bird", "Aves")
        assertNull(tracker.onConfirmed(old.candidates.first(), old))
    }

    @Test
    fun `empty loaded guide is valid and pending local confirmations are not rediscovered`() {
        val first = reviewItem("first", 1, "First species", "Plantae")
        val next = reviewItem("next", 2, "Second species", "Aves")
        val empty = ReviewConfirmationCelebrations(emptyList())
        assertEquals("1", empty.onConfirmed(first.candidates.first(), first)?.highlights?.first()?.value)
        val restarted = ReviewConfirmationCelebrations(emptyList(), setOf(1L))
        assertNull(restarted.onConfirmed(first.candidates.first(), first))
        assertEquals("2", restarted.onConfirmed(next.candidates.first(), next)?.highlights?.first()?.value)
        restarted.updateGuide(listOf(species(1, "First species", "Plantae"), species(2, "Second species", "Aves")))
        val third = reviewItem("third", 3, "Third species", "Fungi")
        assertEquals("3", restarted.onConfirmed(third.candidates.first(), third)?.highlights?.first()?.value)
    }

    @Test
    fun `twenty fifth species unlocks field guide badge`() {
        val existing = List(24) { index -> species(index.toLong(), "Plant $index", "Plantae") }
        val celebration = buildConfirmedSpeciesCelebration(
            candidate = ReviewCandidate(100, "New fern", "Example fern", 0.9, "Plantae"),
            photo = photo("new", "2026-08-10"),
            observedOn = "2026-08-10",
            existingSpecies = existing,
        )

        assertEquals("New fern", celebration?.title)
        assertEquals("Curious Naturalist", celebration?.badgeTitle)
        assertEquals("species_25", celebration?.earnedBadgeId)
        assertEquals("25", celebration?.highlights?.first()?.value)
    }

    @Test
    fun `return after sixty days gets rediscovery moment`() {
        val known = species(1, "Scrub-jay", "Aves").copy(latestSeen = "2026-06-01")

        val celebration = buildConfirmedSpeciesCelebration(
            candidate = ReviewCandidate(1, "Scrub-jay", "Aphelocoma example", 0.9, "Aves"),
            photo = photo("return", "2026-08-10"),
            observedOn = "2026-08-10",
            existingSpecies = listOf(known),
        )

        assertNotNull(celebration)
        assertEquals("WELCOME BACK", celebration?.eyebrow)
        assertEquals("70", celebration?.highlights?.first()?.value)

        assertNull(
            buildConfirmedSpeciesCelebration(
                candidate = ReviewCandidate(1, "Scrub-jay", "Aphelocoma example", 0.9, "Aves"),
                photo = photo("soon", "2026-06-20"),
                observedOn = "2026-06-20",
                existingSpecies = listOf(known),
            )
        )
    }

    @Test
    fun `fiftieth hike earns milestone celebration`() {
        val previous = List(49) { index -> hike("hike-$index") }
        val fiftieth = hike("hike-50").copy(title = "Pine Ridge")

        val celebration = buildHikeMilestoneCelebration(previous, listOf(fiftieth) + previous, fiftieth)

        assertEquals("50th hike logged!", celebration?.title)
        assertEquals("Half-Century Hiker", celebration?.badgeTitle)
        assertEquals("hikes_50", celebration?.earnedBadgeId)
    }

    private fun photo(id: String, date: String) = Photo(
        id = id,
        hikeId = "hike-1",
        url = "https://example.test/$id.jpg",
        caption = "",
        takenAt = date,
        createdAt = date,
        latitude = null,
        longitude = null,
        width = null,
        height = null,
        contentType = "image/jpeg",
        processingStatus = "in_review",
        species = emptyList(),
    )

    private fun species(taxonId: Long, name: String, iconicTaxonName: String) = SpeciesRecord(
        key = "taxon:$taxonId",
        taxonId = taxonId,
        commonName = name,
        scientificName = "Example $taxonId",
        rank = "species",
        iconicTaxonName = iconicTaxonName,
        wikipediaUrl = "",
        wikipediaSummary = "",
        encounterCount = 1,
        hikeCount = 1,
        hikeIds = listOf("hike-1"),
        hikeEncounterCounts = emptyMap(),
        hikeCoverUrls = emptyMap(),
        hikeLatestSeen = emptyMap(),
        latestSeen = "2026-06-01",
        coverUrl = "",
    )

    private fun reviewItem(id: String, taxonId: Long, name: String, group: String) = ReviewItem(
        id = id,
        photo = photo(id, "2026-08-10"),
        hikeId = "hike-1",
        hikeTitle = "Trail",
        hikeDate = "2026-08-10",
        locationName = "Preserve",
        state = "pending",
        observationId = "observation-$id",
        candidates = listOf(ReviewCandidate(taxonId, name, "Example $taxonId", 0.9, group)),
    )

    private fun batchStatus(vararg items: ReviewItem) = ReviewBatchStatus(
        jobId = "job-1",
        state = "completed",
        totalPhotos = items.size,
        processedCount = items.size,
        processedPhotoIds = items.map { it.id },
        currentPhotoNumber = items.size,
        currentPhotoId = null,
        totalGroups = items.size,
        currentGroup = items.size,
        groupedCount = 0,
        individualCount = items.size,
        warnings = emptyList(),
        error = null,
        items = items.toList(),
    )

    private fun hike(id: String) = Hike(
        id = id,
        title = "Trail $id",
        hikeDate = "2026-08-10",
        distanceMiles = 2.0,
        locationName = "Preserve",
        notes = "",
        isArchived = false,
        coverUrl = "",
        photoCount = 0,
        speciesCount = 0,
    )
}
