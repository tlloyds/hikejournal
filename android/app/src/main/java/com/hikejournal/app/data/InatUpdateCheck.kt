package com.hikejournal.app.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun advanceInatUpdateCheck(
    startingJob: InatUpdateJob,
    continueCheck: suspend (String) -> InatUpdateJob,
    onProgress: (InatUpdateJob) -> Unit = {},
): InatUpdateJob {
    var job = startingJob
    while (job.status == "running") {
        currentCoroutineContext().ensureActive()
        job = continueCheck(job.id)
        onProgress(job)
    }
    return job
}
