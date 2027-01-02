package com.kingzcheung.xime.model

import kotlinx.coroutines.*

/** Owned by the application; cancelling a page's await does not cancel its download. */
internal class ModelDownloadQueue(private val scope: CoroutineScope) {
    private val jobs = mutableMapOf<String, Deferred<Unit>>()
    /** 卸载/叫停代号（2.0.72 条 7）：cancel 时加一，等待重试的那份代号对不上就不许再下回来。 */
    private val generations = mutableMapOf<String, Long>()
    @Synchronized private fun generation(id: String): Long = generations[id] ?: 0L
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

    /** 还在正常下载（或排队等取消收尾后重试）的任务；已完成、正在取消的都不算（条 4）。 */
    @Synchronized fun peek(id: String): Deferred<Unit>? =
        jobs[id]?.takeUnless { it.isCompleted || it.isCancelled }

    /** 正在取消还没收尾的任务（等它收尾后重试用）。 */
    @Synchronized fun peekCancelling(id: String): Deferred<Unit>? =
        jobs[id]?.takeIf { it.isCancelled && !it.isCompleted }

    /**
     * 等正在取消的任务收尾后重新发起（条 4）：同版本再点不并入已取消任务、也不报错卡住。
     * 排队重试的任务登记进 [jobs]（2.0.72 条 7）：以前没登记，点取消、卸载都取消不了它，
     * 旧任务收尾后模型照样下回来；登记后 cancel 能取消它、同版再点并入它。
     * 真重启前把自己从 [jobs] 摘掉，重启开的新任务照常登记，不并到自己身上死等。
     */
    fun retryAfterCancelling(id: String, restart: () -> Deferred<Unit>): Deferred<Unit> {
        val old = peekCancelling(id) ?: return restart()
        val generation = generation(id)
        lateinit var retry: Deferred<Unit>
        retry = scope.async(start = CoroutineStart.LAZY) {
            runCatching { old.await() }
            synchronized(this@ModelDownloadQueue) {
                if (jobs[id] === retry) jobs.remove(id)
            }
            // 等待期间被卸载/叫停（代号变了）：重试作废，不把删掉的模型下回来（条 7）。
            if (generation(id) == generation) restart().await()
        }
        synchronized(this) {
            // 登记期间又有人登记了新任务（同版并入/重启）：不覆盖它，排队这份作废并入新的。
            val current = jobs[id]
            if (current != null && current !== old && !current.isCompleted && !current.isCancelled) {
                return current
            }
            jobs[id] = retry
        }
        retry.invokeOnCompletion { synchronized(this) { if (jobs[id] === retry) jobs.remove(id) } }
        retry.start()
        return retry
    }

    /** 卸载/叫停时停掉这个模型正在下的任务（2.0.70 条 8），不让它下完又装回来；
     * 代号加一、登记着的排队重试一并取消（2.0.72 条 7）。 */
    fun cancel(id: String) {
        val job = synchronized(this) {
            generations[id] = generation(id) + 1
            jobs[id]
        }
        job?.cancel()
    }
}
