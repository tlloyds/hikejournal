package com.hikejournal.app.data

/** Prevents older queue refreshes and duplicate taps from undoing a local decision. */
internal class ReviewQueueMutationFence {
    private var generation = 0L
    private val decisionsInFlight = mutableSetOf<String>()

    @Synchronized
    fun beginRefresh(): Long = ++generation

    @Synchronized
    fun beginDecision(photoId: String): Boolean {
        if (!decisionsInFlight.add(photoId)) return false
        generation += 1
        return true
    }

    @Synchronized
    fun finishDecision(photoId: String) {
        decisionsInFlight.remove(photoId)
    }

    @Synchronized
    fun canApplyRefresh(requestGeneration: Long): Boolean =
        requestGeneration == generation && decisionsInFlight.isEmpty()
}

internal fun reviewQueueAfterDecision(queue: List<ReviewItem>, photoId: String): List<ReviewItem> =
    queue.filterNot { it.id == photoId }
