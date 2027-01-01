package com.kingzcheung.xime.model

import kotlinx.coroutines.*

/** Owned by the application; cancelling a page's await does not cancel its download. */
internal class ModelDownloadQueue(private val scope: CoroutineScope) {
    private val jobs = mutableMapOf<String, Deferred<Unit>>()
    @Synchronized fun start(id: String, download: suspend () -> Unit): Deferred<Unit> {
        jobs[id]?.takeUnless { it.isCompleted }?.let { return it }
        val job = scope.async(start = CoroutineStart.LAZY) { download() }
        jobs[id] = job
        job.invokeOnCompletion { synchronized(this) { if (jobs[id] === job) jobs.remove(id) } }
        job.start()
        return job
    }

    @Synchronized fun peek(id: String): Deferred<Unit>? = jobs[id]?.takeUnless { it.isCompleted }

    /** 卸载时停掉这个模型正在下的任务（2.0.70 条 8），不让它下完又装回来。 */
    fun cancel(id: String) { peek(id)?.cancel() }
}
