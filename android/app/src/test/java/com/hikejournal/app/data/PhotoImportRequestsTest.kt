package com.hikejournal.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoImportRequestsTest {
    @Test
    fun aPhotoStagedDuringTheLastQueueReadRequestsAnotherDrain() {
        val before = PhotoImportRequests().begin()
        assertEquals(PhotoDrainNext.WAIT_FOR_STAGING, before.nextAfterDrain(before))
        val after = before.staged()
        assertEquals(PhotoDrainNext.DRAIN, after.nextAfterDrain(before))
    }

    @Test
    fun finishingOneOfTwoImportsCannotStopTheTransfer() {
        val first = PhotoImportRequests().begin()
        val second = first.begin()
        val firstFinished = second.end()
        assertEquals(PhotoDrainNext.DRAIN, firstFinished.nextAfterDrain(second))
        assertEquals(PhotoDrainNext.WAIT_FOR_STAGING, firstFinished.nextAfterDrain(firstFinished))
        val finished = firstFinished.end()
        assertEquals(PhotoDrainNext.DRAIN, finished.nextAfterDrain(firstFinished))
        assertEquals(PhotoDrainNext.STOP, finished.nextAfterDrain(finished))
    }
}
