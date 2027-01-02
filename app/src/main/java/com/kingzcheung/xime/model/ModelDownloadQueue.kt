package com.kingzcheung.xime.model

import kotlinx.coroutines.*

/** Owned by the application; cancelling a page's await does not cancel its download. */
internal class ModelDownloadQueue(private val scope: CoroutineScope) {
    private val jobs = mutableMapOf<String, Deferred<Unit>>()
    @Synchronized fun start(id: String, download: suspend () -> Unit): Deferred<Unit> {
        // 正在取消的任务不许再并入（2.0.71 条 4）：并进去等一个已取消的任务，
        // 界面一直挂「下载中」下不完。取消中的当没有，重新开一份。
        jobs[id]?.takeUnless { it.isCompleted || it.isCancelled }?.let { return it }
        val job = scope.async(start = CoroutineStart.LAZY) { download() }
        jobs[id] = job
        job.invokeOnCompletion { synchronized(this) { if (jobs[id] === job) jobs.remove(id) } }
        job.start()
        return job
    }

    /** 还在正常下载的任务；已完成、正在取消的都不算（条 4：不返回已取消的任务）。 */
    @Synchronized fun peek(id: String): Deferred<Unit>? =
        jobs[id]?.takeUnless { it.isCompleted || it.isCancelled }

    /** 正在取消还没收尾的任务（等它收尾后重试用）。 */
    @Synchronized fun peekCancelling(id: String): Deferred<Unit>? =
        jobs[id]?.takeIf { it.isCancelled && !it.isCompleted }

    /** 等正在取消的任务收尾后重新发起（条 4）：同版本再点不并入已取消任务、也不报错卡住。 */
    fun retryAfterCancelling(id: String, restart: () -> Deferred<Unit>): Deferred<Unit> {
        val old = peekCancelling(id) ?: return restart()
        return scope.async {
            runCatching { old.await() }
            restart().await()
        }
    }

    /** 卸载时停掉这个模型正在下的任务（2.0.70 条 8），不让它下完又装回来。 */
    fun cancel(id: String) { peek(id)?.cancel() }
}
