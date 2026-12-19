package com.kingzcheung.xime.model

import com.kingzcheung.xime.update.UpdateNetworkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** B2：模型下载失败复用 NetworkFailureAdvice，真实异常透传；非网络失败不给换网络建议。 */
class ModelDownloadFailureTest {
    private val size = 397L * 1024 * 1024

    @Test fun wifiNetworkFailureReusesAdviceWithRealErrorAndModelSize() {
        val text = modelDownloadFailureText(
            UpdateNetworkKind.WIFI, SocketTimeoutException(), size,
        )
        assertTrue(text.contains("下载失败"))
        assertTrue(text.contains("关掉 Wi-Fi 改用移动数据"))
        assertTrue(text.contains("模型约 397 MB"))
        assertTrue(text.contains("技术信息：连接超时"))
        assertFalse(text.contains("安装包"))
    }

    @Test fun httpFailureKeepsRealStatusCode() {
        val text = modelDownloadFailureText(
            UpdateNetworkKind.CELLULAR, IOException("HTTP 503 fetching model"), size,
        )
        assertTrue(text.contains("连上 Wi-Fi 再试"))
        assertTrue(text.contains("技术信息：HTTP 503"))
        assertTrue(isModelNetworkFailure(IOException("x", UnknownHostException("example.com"))))
    }

    @Test fun nonNetworkFailuresKeepTheirOwnText() {
        assertEquals(
            "存储空间不够，清理一些空间后点重试",
            modelDownloadFailureText(UpdateNetworkKind.WIFI, IOException("write failed: ENOSPC"), size),
        )
        assertEquals(
            "下载的文件不完整，请点重试重新下载",
            modelDownloadFailureText(UpdateNetworkKind.WIFI, IOException("模型校验失败：a.onnx"), size),
        )
        assertFalse(isModelNetworkFailure(IOException("模型校验失败：a.onnx")))
    }
}
