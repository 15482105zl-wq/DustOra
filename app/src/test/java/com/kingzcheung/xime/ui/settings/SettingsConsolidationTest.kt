package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置整理（一个主题一个页面）：语音/键盘/皮肤/剪贴板四组并入各页「更多设置」，
 * 高级设置只剩词库与同步、其他。搜索路径、锚点、键盘菜单长按跳转跟着新位置走，不失效。
 */
class SettingsConsolidationTest {

    @Test fun speakerFilterStatusTextCoversThreeStates() {
        assertEquals("模型已就绪", speakerFilterStatusText(modelReady = true, downloadingPercent = null, lastFailed = false))
        assertEquals("模型已就绪 · 上次没生效", speakerFilterStatusText(modelReady = true, downloadingPercent = null, lastFailed = true))
        assertTrue(speakerFilterStatusText(modelReady = false, downloadingPercent = null, lastFailed = false).contains("未下载"))
        assertTrue(speakerFilterStatusText(modelReady = false, downloadingPercent = 40, lastFailed = false).contains("40%"))
        // 还没查到（null）且没在下载时按已就绪写，不吓人。
        assertEquals("模型已就绪", speakerFilterStatusText(modelReady = null, downloadingPercent = null, lastFailed = false))
    }

    @Test fun voiceIdleStatusTextReadsMinutes() {
        assertEquals("语音模型空闲 10 分钟后卸载", voiceIdleStatusText(10))
        assertEquals("语音模型空闲 1 分钟后卸载", voiceIdleStatusText(1))
        assertEquals("语音模型常驻内存，不自动卸载", voiceIdleStatusText(0))
    }

    @Test fun movedRowsSearchToTheirNewPage() {
        // 屏蔽外放音方式：行搬到语音页，搜索直接落语音页并定位那一行，不再去高级设置。
        val otherAudio = SettingsSearchIndex.single { it.title == "屏蔽外放音方式" }
        assertEquals(SettingsRoutes.SimpleVoice, otherAudio.target)
        assertEquals("屏蔽外放音方式", otherAudio.anchor)
        assertTrue(otherAudio.path.contains("更多语音设置"))
        // 过滤旁人声音标实验，锚点仍是原名（说明里的跳转、旧搜索词都认）。
        val filter = SettingsSearchIndex.single { it.anchor == "过滤旁人声音" }
        assertEquals("过滤旁人声音（实验）", filter.title)
        assertEquals(SettingsRoutes.SimpleVoice, filter.target)
        assertTrue(searchSettings("过滤旁人声音").any { it.anchor == "过滤旁人声音" })
        // 四组行路径都在各页「更多设置」下，不再写高级设置。
        for (title in listOf("本地模型", "语音转文本", "键盘大小", "工具栏", "手写设置",
            "布局与显示", "剪贴板分组", "剪贴板同步", "语言与方案", "输入模式", "手写", "剪贴板面板")) {
            val entry = SettingsSearchIndex.first { it.title == title }
            assertTrue("$title 路径还写着高级设置：${entry.path}", !entry.path.startsWith("高级设置"))
        }
        // 高级设置剩下的两组路径不变。
        for (title in listOf("备份与恢复", "网盘同步", "性能与省电", "关于")) {
            val entry = SettingsSearchIndex.first { it.title == title }
            assertTrue("$title 路径：${entry.path}", entry.path.startsWith("高级设置"))
        }
    }

    @Test fun menuLongPressTitlesStillResolve() {
        // 键盘菜单长按跳转按索引标题找条目，搬家后每个标题都还在。
        for ((button, title) in MenuSettingsTitles) {
            assertTrue("$button → $title 不在搜索索引里",
                SettingsSearchIndex.any { it.title == title })
        }
    }

    @Test fun quickSettingsEntryUnchanged() {
        val entry = SettingsSearchIndex.single { it.title == "快速设置" }
        assertEquals(SettingsRoutes.Main, entry.target)
        assertEquals("快速设置", entry.anchor)
    }
}
