package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.model.SetupGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 34/39：完成横幅和完成页标题要和实际状态一致，词库没好、有失败项时不说「设置成功」。 */
class SetupWizardStatusTest {
    @Test fun completionTextFollowsDictionaryState() {
        val done = SetupStatus(imeEnabled = true, imeSelected = true)
        // 词库还在准备：只说启用切换完成，不说可以开始输入。
        assertTrue(setupCompletionText(done.copy(preparing = true))!!.contains("词库还在准备"))
        assertTrue(setupCompletionText(done.copy(preparing = false, error = "词库准备失败，请重试"))!!
            .contains("词库准备失败"))
        assertEquals("✓ 设置成功，可以开始输入了",
            setupCompletionText(done.copy(preparing = false, schemas = listOf("全拼"))))
        // 没完成两项不显示横幅。
        assertNull(setupCompletionText(SetupStatus(imeEnabled = true, preparing = false)))
        assertNull(setupCompletionText(SetupStatus()))
    }

    @Test fun resultTitleAndLinesFollowFailures() {
        val ok = SetupGuide.Result(1, 27L * 1024 * 1024, 0, waitingForWifi = false, failed = emptyList())
        assertEquals("✓ 已按推荐设置好", setupResultTitle(ok))
        assertTrue(setupResultLines(ok).single().startsWith("已删除 1 个"))

        val failed = ok.copy(failed = listOf("字幕：说话人识别"), inputFailed = listOf("五笔方案没装上"))
        assertEquals("已按推荐设置，部分未完成", setupResultTitle(failed))
        val lines = setupResultLines(failed)
        assertTrue(lines.any { "删除失败" in it && "已安装的模型" in it })
        assertTrue(lines.any { "五笔方案没装上" in it })

        // 被拦下没删的单独写明，不算已删除。
        val deferred = ok.copy(removed = 0, freedBytes = 0, deferred = listOf("整句模型（完整版）"))
        assertTrue(setupResultLines(deferred).any { "这次没有删除" in it && "自动替换删除" in it })
    }
}
