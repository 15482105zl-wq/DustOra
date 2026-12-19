package com.kingzcheung.xime.update

import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 更新失败按当前网络给建议；检查失败不许说成已是最新。 */
class NetworkFailureAdviceTest {
    private val size = 95L * 1024 * 1024

    @Test fun wifiDownloadSuggestsMobileDataWithRealSize() {
        val a = updateFailureAdvice(UpdateNetworkKind.WIFI, UpdateFailureStage.DOWNLOAD, size, IOException("HTTP 503"))
        assertTrue(a.message.contains("下载失败"))
        assertTrue(a.message.contains("关掉 Wi-Fi 改用移动数据"))
        assertTrue(a.message.contains("约 95 MB"))
        assertTrue(a.detail!!.contains("HTTP 503"))
    }

    @Test fun wifiCheckSuggestsMobileDataWithoutSize() {
        val a = updateFailureAdvice(UpdateNetworkKind.WIFI, UpdateFailureStage.CHECK, 0, SocketTimeoutException())
        assertTrue(a.message.contains("检查失败"))
        assertTrue(a.message.contains("关掉 Wi-Fi 改用移动数据"))
        assertFalse(a.message.contains("MB"))
        assertFalse(a.message.contains("已是最新"))
        assertTrue(a.detail!!.contains("超时"))
    }

    @Test fun modelCatalogCheckDoesNotCallItInstallPackage() {
        val a = updateFailureAdvice(
            UpdateNetworkKind.WIFI, UpdateFailureStage.CHECK, 0, SocketTimeoutException(),
            subject = "网上模型目录放在网上", unreachable = "网上模型目录",
        )
        assertTrue(a.message.contains("网上模型目录放在网上"))
        assertFalse(a.message.contains("安装包"))
        assertFalse(a.message.contains("已是最新"))
    }

    @Test fun cellularSuggestsWifi() {
        for (stage in UpdateFailureStage.entries) {
            val a = updateFailureAdvice(UpdateNetworkKind.CELLULAR, stage, size, IOException("Connection reset"))
            assertTrue(a.message.contains("连上 Wi-Fi 再试"))
            assertTrue(a.detail!!.contains("连接被重置"))
        }
    }

    @Test fun unknownOrVpnGivesNoSpecificAdvice() {
        for (stage in UpdateFailureStage.entries) {
            val a = updateFailureAdvice(UpdateNetworkKind.UNKNOWN, stage, size, IOException("rate-limited"))
            assertTrue(a.message.contains("网络有时连不上 GitHub，稍后再试"))
            assertFalse(a.message.contains("关掉 Wi-Fi"))
            assertFalse(a.message.contains("连上 Wi-Fi"))
            assertFalse(a.message.contains("已是最新"))
        }
    }
}
