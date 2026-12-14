package com.kingzcheung.xime.update

import kotlinx.coroutines.Job
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 自动检查的节流与重试：成功等一天，失败 1 小时后再试；检查与下载任务分开，取消下载不误伤检查。 */
class AppUpdaterCheckRetryTest {

    private val hourMs = 60L * 60 * 1000

    @Test
    fun autoCheckFailureRetriesAfterOneHour() {
        // check() 自动检查失败分支把上次检查时间记成失败时刻减去（一天减一小时），
        // isAutoCheckDue 按一天节流算，效果就是失败后 1 小时再试。
        val failedAt = 10_000_000_000L
        val lastCheck = failedAt - (AppUpdater.AUTO_INTERVAL_MS - hourMs)
        assertFalse(AppUpdater.isAutoCheckDue(lastCheck, failedAt))
        assertFalse(AppUpdater.isAutoCheckDue(lastCheck, failedAt + 59 * 60 * 1000L))
        assertTrue(AppUpdater.isAutoCheckDue(lastCheck, failedAt + hourMs))
    }

    @Test
    fun autoCheckSuccessWaitsOneDay() {
        val checkedAt = 10_000_000_000L
        assertFalse(AppUpdater.isAutoCheckDue(checkedAt, checkedAt))
        assertFalse(AppUpdater.isAutoCheckDue(checkedAt, checkedAt + AppUpdater.AUTO_INTERVAL_MS - 1))
        assertTrue(AppUpdater.isAutoCheckDue(checkedAt, checkedAt + AppUpdater.AUTO_INTERVAL_MS))
    }

    @Test
    fun clockMovedBackwardsChecksImmediately() {
        // 上次记录在未来（时钟往回跳）：照旧立即查，不被节流挡住。
        val now = 10_000_000_000L
        assertTrue(AppUpdater.isAutoCheckDue(now + hourMs, now))
    }

    @Test
    fun cancelDownloadOnlyCancelsDownloadJob() {
        val check = Job()
        val download = Job()
        AppUpdater.checkJob = check
        AppUpdater.downloadJob = download
        try {
            AppUpdater.cancelDownload()
            assertTrue(download.isCancelled)
            assertTrue(check.isActive)
        } finally {
            check.cancel()
            AppUpdater.checkJob = null
            AppUpdater.downloadJob = null
        }
    }
}
