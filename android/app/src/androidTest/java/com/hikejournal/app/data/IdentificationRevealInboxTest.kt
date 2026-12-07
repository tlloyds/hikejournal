package com.hikejournal.app.data

import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentificationRevealInboxTest {
    @Test
    fun reopeningReadsCompletedBatchAndDismissalPreventsReplay() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "reveal-test-${UUID.randomUUID()}"
        val reveal = IdentificationReveal(
            id = "batch:test", isBatch = true, processedCount = 2,
            suggestions = listOf(IdentificationSuggestion("taxon:42", "plants", "")),
            knownAtRequest = emptySet(),
        )
        assertTrue(IdentificationRevealInbox(context).record(owner, reveal))
        val reopened = IdentificationRevealInbox(context)
        assertEquals(listOf(reveal), reopened.pending(owner))
        assertTrue(reopened.pending("$owner-other").isEmpty())
        reopened.acknowledge(owner, reveal.id)
        assertTrue(IdentificationRevealInbox(context).record(owner, reveal))
        assertTrue(IdentificationRevealInbox(context).pending(owner).isEmpty())
    }
}
