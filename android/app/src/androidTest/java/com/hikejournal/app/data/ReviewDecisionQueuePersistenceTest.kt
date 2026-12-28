package com.hikejournal.app.data

import androidx.test.platform.app.InstrumentationRegistry
import com.hikejournal.app.data.local.OfflineDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ReviewDecisionQueuePersistenceTest {
    @Test
    fun largeDecisionQueueSurvivesDeferredSyncRetryAndDatabaseReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        OfflineDatabase.closeForTesting()
        context.deleteDatabase(DATABASE_NAME)
        try {
            val queue = FieldOperationQueue(context)
            val decisions = (1..60).map(::reviewItem)
            decisions.forEach { item ->
                queue.queueReview(
                    item = item,
                    action = "confirm",
                    candidate = ReviewCandidate(
                        taxonId = 9000L + item.id.substringAfter('-').toLong(),
                        commonName = "Species ${item.id}",
                        scientificName = "Species ${item.id}",
                        confidence = 0.91,
                    ),
                    scheduleSync = false,
                )
            }

            assertEquals(60, queue.pendingReviewPhotoIds().size)
            val dao = OfflineDatabase.get(context).operations()
            val attentionOperation = dao.find(OperationKind.ReviewDecision, "photo-30")
            assertNotNull(attentionOperation)
            dao.updateState(
                id = attentionOperation!!.id,
                state = "needs_attention",
                attemptCount = 1,
                updatedAt = System.currentTimeMillis(),
                lastError = "The connection was interrupted.",
            )
            val failedStatus = queue.status.first()
            assertEquals(59, failedStatus.pendingReviewDecisionCount)
            assertEquals(1, failedStatus.reviewDecisionAttentionCount)
            assertEquals(60, queue.pendingReviewPhotoIds().size)

            queue.retryAttention(scheduleSync = false)
            assertEquals("queued", dao.find(OperationKind.ReviewDecision, "photo-30")?.state)
            assertEquals(60, queue.status.first().pendingReviewDecisionCount)
            assertEquals(0, queue.status.first().reviewDecisionAttentionCount)

            OfflineDatabase.closeForTesting()
            val restoredQueue = FieldOperationQueue(context)
            assertEquals(60, restoredQueue.pendingReviewPhotoIds().size)
            assertEquals((9001L..9060L).toSet(), restoredQueue.pendingCreditTaxonIds())
            assertEquals(60, OfflineDatabase.get(context).operations().listAll().size)
        } finally {
            OfflineDatabase.closeForTesting()
            context.deleteDatabase(DATABASE_NAME)
        }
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

    private companion object {
        const val DATABASE_NAME = "hikejournal-field.db"
    }
}
