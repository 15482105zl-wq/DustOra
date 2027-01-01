package com.kingzcheung.xime.service

/**
 * No key may enter a queue before startup has completed. Deployments invalidate queued input.
 *
 * 部署标记引用计数（5.5）：下载和部署同时进行时，一方完成不能把另一方还没完的标记清掉；
 * 两方都完成才 ready。旧的 deployment(true/false) 调用按计数增减，completeStartup 清零。
 */
internal class InputReadiness(private val uptimeMillis: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private var ready = false
    private var closed = false
    private var generation = 0L
    private var readySince = Long.MAX_VALUE
    private var startupComplete = false
    private var activeDeployments = 0
    private var legacyDeployments = 0
    private var nextToken = 0L
    private val openTokens = mutableSetOf<Long>()

    /** 开始一轮下载/部署，返回票据；[endDeployment] 时交回。 */
    @Synchronized fun beginDeployment(): Long {
        val token = ++nextToken
        if (!closed) {
            openTokens += token
            activeDeployments++
            ready = false
            generation++
        }
        return token
    }

    /** 结束一轮下载/部署；还有别的在跑时不 ready。重复交回同一票据不重复计数。 */
    @Synchronized fun endDeployment(token: Long) {
        if (closed || !openTokens.remove(token)) return
        activeDeployments = (activeDeployments - 1).coerceAtLeast(0)
        if (activeDeployments == 0 && startupComplete && !ready) {
            readySince = uptimeMillis(); ready = true
        }
    }

    @Synchronized fun deployment(active: Boolean) {
        if (closed) return
        if (active) { legacyDeployments++; activeDeployments++; ready = false; generation++ }
        else if (legacyDeployments > 0) {
            legacyDeployments--
            activeDeployments = (activeDeployments - 1).coerceAtLeast(0)
            if (activeDeployments == 0 && startupComplete && !ready) { readySince = uptimeMillis(); ready = true }
        }
    }
    @Synchronized fun completeStartup() {
        if (closed) return
        startupComplete = true
        // 只清旧式计数；下载/部署票据未交回前不放行（2.0.67 5.5）。
        activeDeployments = (activeDeployments - legacyDeployments).coerceAtLeast(0)
        legacyDeployments = 0
        if (activeDeployments == 0) { readySince = uptimeMillis(); ready = true } else ready = false
    }
    @Synchronized fun newEditorSession() { generation++ }
    @Synchronized fun close() { closed = true; ready = false; generation++ }
    @Synchronized fun acceptsEvent(downTime: Long): Boolean = ready && downTime >= readySince
    @Synchronized fun ticket(): Long? = if (ready) generation else null
    @Synchronized fun accepts(ticket: Long): Boolean = ready && generation == ticket
    /** Gate state for a dropped-input log line; no input content. */
    @Synchronized fun describe(): String =
        "ready=$ready startup=$startupComplete closed=$closed gen=$generation deployments=$activeDeployments readyAgoMs=" +
            (if (readySince == Long.MAX_VALUE) "-" else (uptimeMillis() - readySince).toString())
}
