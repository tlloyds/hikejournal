package com.hikejournal.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewQueueMutationFenceTest {
    @Test
    fun `a decision invalidates an older refresh and blocks duplicate taps`() {
        val fence = ReviewQueueMutationFence()
        val staleRefresh = fence.beginRefresh()

        assertTrue(fence.beginDecision("photo-1"))
        assertFalse(fence.canApplyRefresh(staleRefresh))
        assertFalse(fence.beginDecision("photo-1"))

        fence.finishDecision("photo-1")
        assertTrue(fence.beginDecision("photo-1"))
    }

    @Test
    fun `refresh started during a decision cannot reintroduce the pending item`() {
        val fence = ReviewQueueMutationFence()

        assertTrue(fence.beginDecision("photo-1"))
        val refresh = fence.beginRefresh()

        assertFalse(fence.canApplyRefresh(refresh))
        fence.finishDecision("photo-1")
        assertTrue(fence.canApplyRefresh(fence.beginRefresh()))
    }

    @Test
    fun `deciding one item advances an in-memory sixty photo review queue`() {
        val queue = (1..60).map(::reviewItem)

        val updated = reviewQueueAfterDecision(queue, "photo-30")

        assertEquals(59, updated.size)
        assertFalse(updated.any { it.id == "photo-30" })
        assertEquals("photo-31", updated[29].id)
        assertNull(reviewQueueAfterDecision(updated, "photo-30").firstOrNull { it.id == "photo-30" })
    }

    private fun reviewItem(index: Int) = ReviewItem(
        id = "photo-$index",
        photo = Photo(
            id = "photo-$index",
            hikeId = "hike-1",
            url = "https://example.test/photo-$index.jpg",
            caption = "",
            takenAt = null,
            createdAt = null,
            latitude = null,
            longitude = null,
            width = null,
            height = null,
            contentType = "image/jpeg",
            processingStatus = "in_review",
            species = emptyList(),
        ),
        hikeId = "hike-1",
        hikeTitle = "Test outing",
        hikeDate = "2026-08-10",
        locationName = "",
        state = "pending",
        observationId = "observation-$index",
        candidates = emptyList(),
    )
}
