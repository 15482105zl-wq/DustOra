package com.kingzcheung.xime.ui.settings

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File
import java.nio.file.Files

/**
 * 设置整理（一个主题一个页面）：语音/键盘/皮肤/剪贴板四组并入各页「更多设置」；
 * 高级设置层已删，十项分类归位。搜索路径、锚点、键盘菜单长按跳转跟着新位置走，不失效。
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

    @Test fun speakerFilterLegacyFailedKeyIsDroppedNotMigrated() {
        val dir = Files.createTempDirectory("speaker-filter-marker").toFile()
        try {
            val values = mutableMapOf<String, Any>()
            val prefs = mock<SharedPreferences>()
            val editor = mock<SharedPreferences.Editor>()
            whenever(prefs.getBoolean(any<String>(), any<Boolean>())).thenAnswer {
                values[it.getArgument<String>(0)] as Boolean? ?: it.getArgument<Boolean>(1)
            }
            whenever(prefs.edit()).thenReturn(editor)
            whenever(editor.remove(any<String>())).thenAnswer {
                values.remove(it.getArgument<String>(0)); editor
            }

            // 旧偏好键 true、标记文件不存在：不提示、删旧键、不转成文件，提示不永留。
            values[SPEAKER_FILTER_LAST_FAILED_KEY] = true
            assertFalse(readSpeakerFilterLastFailed(dir, prefs))
            assertFalse("旧键应被删掉", values.containsKey(SPEAKER_FILTER_LAST_FAILED_KEY))
            assertFalse("不许把旧键转成标记文件",
                File(dir, SPEAKER_FILTER_LAST_FAILED_KEY).exists())
            // 再读一次还是不提示。
            assertFalse(readSpeakerFilterLastFailed(dir, prefs))

            // 标记文件在（现行 :asr 写入）：提示；旧键顺带清掉，文件留着。
            File(dir, SPEAKER_FILTER_LAST_FAILED_KEY).writeText("1")
            values[SPEAKER_FILTER_LAST_FAILED_KEY] = true
            assertTrue(readSpeakerFilterLastFailed(dir, prefs))
            assertFalse(values.containsKey(SPEAKER_FILTER_LAST_FAILED_KEY))
            assertTrue(File(dir, SPEAKER_FILTER_LAST_FAILED_KEY).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun speakerFilterPendingExpiresAfterSevenDays() {
        val day = 24L * 60 * 60 * 1000
        val now = 100 * day
        assertTrue(speakerFilterPendingValid(true, now - day, now))
        assertTrue(speakerFilterPendingValid(true, now - 7 * day, now))
        // 超过 7 天、没记时刻（老版本留下的）、本来就没标记：都无效。
        assertFalse(speakerFilterPendingValid(true, now - 7 * day - 1, now))
        assertFalse(speakerFilterPendingValid(true, 0L, now))
        assertFalse(speakerFilterPendingValid(false, now, now))
    }

    @Test fun voiceIdleStatusTextReadsMinutes() {
        assertEquals("语音模型空闲 10 分钟后卸载", voiceIdleStatusText(10))
        assertEquals("语音模型空闲 1 分钟后卸载", voiceIdleStatusText(1))
        assertEquals("语音模型常驻内存，不自动卸载", voiceIdleStatusText(0))
    }

    @Test fun movedRowsSearchToTheirNewPage() {
        // 屏蔽外放音方式在首页语音组，搜索落首页并定位那一行。
        val otherAudio = SettingsSearchIndex.single { it.title == "屏蔽外放音方式" }
        assertEquals(SettingsRoutes.Main, otherAudio.target)
        assertEquals("屏蔽外放音方式", otherAudio.anchor)
        assertTrue(otherAudio.path.contains("语音输入"))
        // 过滤旁人声音标实验，锚点仍是原名（说明里的跳转、旧搜索词都认）。
        val filter = SettingsSearchIndex.single { it.anchor == "过滤旁人声音" }
        assertEquals("过滤旁人声音（实验）", filter.title)
        assertEquals(SettingsRoutes.SimpleVoice, filter.target)
        assertTrue(searchSettings("过滤旁人声音").any { it.anchor == "过滤旁人声音" })
        // 所有路径都不再写高级设置。
        for (entry in SettingsSearchIndex) {
            assertTrue("${entry.title} 路径还写着高级设置：${entry.path}", "高级设置" !in entry.path)
            assertTrue("${entry.title} 还跳高级设置/其他设置页",
                entry.target != SettingsRoutes.Advanced && entry.target != SettingsRoutes.Other)
        }
    }

    @Test fun advancedItemsLiveAtTheirNewPlaces() {
        fun entry(title: String) = SettingsSearchIndex.single { it.title == title }
        // 词库管理在辅助工具，联想细项在联想与整句设置。
        assertEquals("设置 › 辅助工具", entry("词库管理").path)
        assertEquals(SettingsRoutes.Dictionary, entry("词库管理").target)
        assertEquals("设置 › 联想与整句", entry("联想与整句设置").path)
        assertEquals(SettingsRoutes.SmartPrediction, entry("联想与整句设置").target)
        assertEquals(SettingsRoutes.BackupSync, entry("备份与同步").target)
        assertEquals("设置 › 备份与同步", entry("备份与恢复").path)
        assertEquals("设置 › 备份与同步", entry("网盘同步").path)
        assertEquals(SettingsRoutes.Extensions, entry("扩展管理").target)
        assertEquals("设置 › 辅助工具 › 扩展管理", entry("AI 改写").path)
        assertEquals("设置 › 辅助工具 › 扩展管理", entry("翻译").path)
        assertEquals(SettingsRoutes.Plugins, entry("全部插件").target)
        // 性能与省电首页一行；界面语言进关于页；关于点版本更新进去。
        assertEquals("设置 › 更多", entry("性能与省电").path)
        assertEquals(SettingsRoutes.Performance, entry("性能与省电").target)
        assertEquals(SettingsRoutes.About, entry("界面语言").target)
        assertEquals(SettingsRoutes.About, entry("关于").target)
        assertEquals(SettingsRoutes.VersionUpdate, entry("版本更新").target)
    }

    @Test fun oldNamesStillFindTheNewEntries() {
        val advanced = searchSettings("高级设置").map { it.title }
        for (title in listOf("备份与同步", "扩展管理", "性能与省电", "词库管理", "联想与整句设置", "界面语言")) {
            assertTrue("搜高级设置找不到 $title：$advanced", title in advanced)
        }
        val plugins = searchSettings("插件管理").map { it.title }
        assertTrue("搜插件管理找不到扩展管理：$plugins", "扩展管理" in plugins)
        assertTrue("搜插件管理找不到全部插件：$plugins", "全部插件" in plugins)
        val recommended = searchSettings("推荐设置")
        assertTrue("搜推荐设置找不到快速设置", recommended.any { it.title == "快速设置" })
        // 说明里的旧指路不失效。
        assertEquals(SettingsRoutes.Extensions, settingsJumpEntry("高级设置 › 其他 › 插件管理")?.target)
        assertEquals(SettingsRoutes.About, settingsJumpEntry("其他设置 › 界面语言")?.target)
        assertEquals(SettingsRoutes.Dictionary, settingsJumpEntry("高级设置 › 词库与同步 › 词库")?.target)
    }

    @Test fun homeEntriesInOrderAndNoDuplicateRecommendationEntries() {
        val main = java.io.File(
            "src/main/java/com/kingzcheung/xime/ui/settings/SettingsMainScreen.kt").readText()
        assertTrue("首页问题反馈卡不在了", "SimpleRow(\"问题反馈\"" in main)
        val groups = java.io.File(
            "src/main/java/com/kingzcheung/xime/ui/settings/SettingsHomeGroups.kt").readText()
        val rows = Regex("HomeGroupTitle\\(" + '"' + "([^" + '"' + "]+)" + '"').findAll(groups).map { it.groupValues[1] }.toList()
        assertEquals(
            listOf("语音输入", "联想与整句", "键盘打字", "辅助工具", "隐私与权限", "更多"),
            rows)
        // 语音转文本页、性能与省电页的重复推荐入口已删，只留首页快速设置。
        for (file in listOf("SpeechToTextSettingsScreen.kt", "PerformanceSettingsScreen.kt")) {
            val source = java.io.File("src/main/java/com/kingzcheung/xime/ui/settings/$file").readText()
            assertTrue("$file 还留着按设备推荐配置入口", "\"按设备推荐配置\"" !in source)
        }
    }

    @Test fun menuLongPressTitlesStillResolve() {
        // 键盘菜单长按跳转按索引标题找条目，搬家后每个标题都还在。
        for ((button, title) in MenuSettingsTitles) {
            assertTrue("$button → $title 不在搜索索引里",
                SettingsSearchIndex.any { it.title == title })
        }
    }

    @Test fun speechToTextPageShowsModelStatusOnlyAndJumpsToModelManagement() {
        // 语音转文本页的模型区只显示状态：下载按钮不再放这里（和语音页、模型管理重复），
        // 未下载的点状态行进模型详情下载，已下载的删除、更新跳模型管理。
        val dir = java.io.File("src/main/java/com/kingzcheung/xime/ui/settings")
        val card = java.io.File(dir, "OfflineModelCard.kt").readText()
        assertTrue("语音转文本页又出现直接下载", "downloadModelInBackground" !in card)
        assertTrue("状态行没跳模型详情下载", "SettingsRoutes.modelMarketDetail" in card)
        assertTrue("没跳模型管理", "SettingsRoutes.ModelLocal" in card)
        val page = java.io.File(dir, "SpeechToTextSettingsScreen.kt").readText()
        assertTrue("语音转文本页没把跳转传给模型区", "ModelSection(onNavigateToRoute)" in page)
        // 跳转路由都在导航图里：模型管理与模型详情。
        assertEquals("model_local", SettingsRoutes.ModelLocal)
        assertEquals("model_market_detail/abc", SettingsRoutes.modelMarketDetail("abc"))
    }

    @Test fun quickSettingsEntryUnchanged() {
        val entry = SettingsSearchIndex.single { it.title == "快速设置" }
        assertEquals(SettingsRoutes.SetupGuide, entry.target)
        assertEquals("快速设置", entry.anchor)
    }
}
