package com.hikejournal.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AccountSignOutTransitionTest {
    @Test
    fun localWorkRequiresReviewAndCannotBeClearedByOrdinarySignOut() {
        val review = SignOutReview(
            canVerify = true,
            pendingOperations = 2,
            failedOperations = 1,
            activeHike = true,
            stagedFiles = 3,
            photoImportActive = true,
        )

        assertFalse(review.maySignOut)
        assertTrue(review.summary().contains("active or recoverable hike"))
        assertTrue(review.summary().contains("2 queued or in-flight changes"))
        assertTrue(review.summary().contains("3 staged files"))
    }

    @Test
    fun failedVerificationNeverAuthorizesCleanup() {
        val review = SignOutReview(canVerify = false, readError = "database unavailable")

        assertFalse(review.maySignOut)
        assertTrue(review.summary().contains("Unable to verify sync"))
    }

    @Test
    fun transitionSerializesChecksAndAlwaysReleasesTheWriteFence() = runBlocking {
        AccountSignOutTransition.run {
            assertTrue(AccountSignOutTransition.inProgress)
            val write = runCatching { AccountSignOutTransition.requireWritable() }.exceptionOrNull()
            assertTrue(write is IOException)
        }

        assertFalse(AccountSignOutTransition.inProgress)
        val failure = runCatching {
            AccountSignOutTransition.run { throw IOException("test") }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertFalse(AccountSignOutTransition.inProgress)
    }
}
