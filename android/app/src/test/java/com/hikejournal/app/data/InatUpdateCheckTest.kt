package com.hikejournal.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import kotlinx.coroutines.runBlocking

class InatUpdateCheckTest {
    @Test
    fun automaticallyContinuesEveryPageUntilTheCheckCompletes() = runBlocking {
        val progress = mutableListOf<Int>()
        var calls = 0
        val result = advanceInatUpdateCheck(
            startingJob = job(status = "running", checked = 30),
            continueCheck = { id ->
                assertEquals("job-id", id)
                calls += 1
                val checked = (30 + calls * 30).coerceAtMost(95)
                job(status = if (checked == 95) "complete" else "running", checked = checked)
            },
            onProgress = { progress += it.checkedCount },
        )

        assertEquals(3, calls)
        assertEquals(listOf(60, 90, 95), progress)
        assertEquals("complete", result.status)
        assertEquals(95, result.checkedCount)
    }

    @Test
    fun stopsOnPausedJobsSoOnlyAnExplicitRetryStartsAnotherPage() = runBlocking {
        val paused = job(status = "paused", checked = 30)
        var calls = 0

        val result = advanceInatUpdateCheck(paused, continueCheck = { _ ->
            calls += 1
            error("A paused check must not retry automatically")
        })

        assertSame(paused, result)
        assertEquals(0, calls)
    }

    private fun job(status: String, checked: Int) = InatUpdateJob(
        id = "job-id",
        status = status,
        checkedCount = checked,
        totalCount = 95,
        lastSuccessfulCheckAt = null,
        error = null,
        results = emptyList(),
    )
}
