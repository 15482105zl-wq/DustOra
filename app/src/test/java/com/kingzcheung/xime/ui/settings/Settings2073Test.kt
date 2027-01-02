package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 2.0.73 设置改版第二步：入口、去重、对照表落位、引导。 */
class Settings2073Test {
    private fun entry(title: String) = SettingsSearchIndex.first { it.title == title }
    private fun src(path: String) = File("src/main/java/com/kingzcheung/xime/$path").readText()

    @Test fun newEntrancesExist() {
        assertEquals(SettingsRoutes.SmartPrediction, entry("联想与整句设置").target)
        assertEquals(SettingsRoutes.MoreKeyboard, entry("更多键盘设置").target)
        assertEquals(SettingsRoutes.ModelLocal, entry("整句模型下载").target)
        val home = src("ui/settings/SettingsHomeGroups.kt")
        assertTrue(home.contains("\"联想与整句设置\""))
        assertTrue(home.contains("\"更多键盘设置\""))
        // 单独的键盘打字子页没有入口：首页不跳旧简版键盘页。
        assertFalse(home.contains("SimpleKeyboard"))
    }

    @Test fun homeSwitchesOnlyOnHome() {
        for (title in listOf("智能联想", "新整句引擎", "长句第二意见", "语音转文本",
            "连续语音", "说完即发", "常说的词", "语音模型")) {
            assertEquals(title, SettingsRoutes.Main, entry(title).target)
        }
        val chinese = src("ui/settings/LayoutInputSettingsScreen.kt")
        assertFalse(chinese.contains("新整句引擎"))
        assertFalse(chinese.contains("长句第二意见"))
        val voice = src("ui/settings/SimpleSettings209.kt")
        assertFalse(voice.contains("\"本地模型\""))
        assertFalse(voice.contains("快速设置（新）"))
    }

    @Test fun duplicatesRemoved() {
        // 候选字号/候选字大小同一设置，只留候选词页一条。
        assertEquals(0, SettingsSearchIndex.count { it.title == "候选字号" })
        assertEquals("${SettingsRoutes.LayoutDisplay}?page=candidates", entry("候选字大小").target)
        // 验证码同一设置，只留剪贴板页一条。
        assertEquals(0, SettingsSearchIndex.count { it.title == "新短信验证码自动复制" })
        assertEquals(SettingsRoutes.SimpleClipboard, entry("验证码自动复制").target)
        // 模型管理只在扩展管理，隐私说明只在隐私与权限。
        assertEquals(SettingsRoutes.ModelLocal, entry("模型").target)
        assertTrue(entry("模型").path.contains("扩展管理"))
        assertEquals(SettingsRoutes.Privacy, entry("隐私说明").target)
        assertTrue(entry("隐私说明").path.contains("隐私与权限"))
        assertFalse(src("ui/settings/AboutScreen.kt").substringBefore("fun PrivacyPolicyContent")
            .contains("隐私策略"))
        // 备份包含项只在备份页，网盘页不再重复。
        assertFalse(src("ui/settings/WebDavSettingsScreen.kt").contains("包含词库和学习记录"))
    }

    @Test fun searchPathsAreUniquePages() {
        for (e in SettingsSearchIndex) {
            assertFalse("${e.title}: ${e.path}", e.path.contains("／"))
            assertFalse("${e.title}: ${e.path}", e.path.contains("键盘 › 更多设置"))
            assertFalse("${e.title}: ${e.path}", e.path.contains("皮肤 › 更多设置"))
        }
        assertEquals("layout_input_qwerty", entry("空格右侧句号键").target)
        assertEquals("layout_input_qwerty", entry("中英混输").target)
        for (title in listOf("长按弹出字母气泡", "英文及其他语言键盘滑动", "退格直接删字", "删字后给同音字")) {
            assertEquals(title, "${SettingsRoutes.LayoutDisplay}?page=gestures", entry(title).target)
        }
        assertEquals(SettingsRoutes.Main, entry("九键 / 26 键 / 手写").target)
        assertEquals(SettingsRoutes.Main, entry("简繁").target)
        assertEquals(SettingsRoutes.ChineseInput, entry("九键按数字也模糊").target)
        assertTrue(entry("拍照识别模型").path.contains("扩展管理 › 模型"))
        assertTrue(entry("后台浮窗").path.contains("扩展管理 › 字幕"))
        assertTrue(entry("有人叫我名字时振动").path.contains("扩展管理 › 字幕"))
        assertEquals(SettingsRoutes.TypoReport, entry("错词反馈").target)
        assertEquals(SettingsRoutes.TypoReport, entry("自动记录错词").target)
    }

    @Test fun voiceModelStatusAndTierButton() {
        assertEquals("已装好", voiceModelStatusText(true))
        assertEquals("还没下载", voiceModelStatusText(false))
        assertTrue(voiceModelSubtitle(false).contains("去下载"))
        val rows = src("ui/settings/SentenceHomeRows.kt")
        assertTrue(rows.contains("TextButton"))
        assertTrue(rows.contains("\"切换档位\""))
        assertTrue(rows.contains("sentence-switch-tier"))
    }

    @Test fun guideOnlyMissingSteps() {
        assertEquals(
            listOf(GuideStep.ENABLE, GuideStep.SWITCH, GuideStep.KEYBOARD, GuideStep.DOWNLOAD, GuideStep.DONE),
            missingGuideSteps(false, false, false, false, false),
        )
        assertEquals(listOf(GuideStep.DONE), missingGuideSteps(true, true, true, true, true))
        assertEquals(
            listOf(GuideStep.DOWNLOAD, GuideStep.DONE),
            missingGuideSteps(true, true, true, true, false),
        )
        assertFalse(guideDownloadEnabled(0))
        assertTrue(guideDownloadEnabled(1))
        val guide = src("ui/settings/GuideSteps.kt")
        assertTrue(guide.contains("136.4 MB"))
        assertTrue(guide.contains("48.5 MB"))
        assertTrue(guide.contains("继续下一步"))
        assertTrue(guide.contains("重试"))
        assertFalse(guide.contains("老用户升级只补缺的步骤"))
        assertFalse(src("ui/settings/SettingsHomeGroups.kt").contains("2.0.73 模板"))
    }

    @Test fun permissionStatusText() {
        assertEquals("已允许", permissionStatusText(true, 34, "android.permission.RECORD_AUDIO"))
        assertEquals("未允许", permissionStatusText(false, 34, "android.permission.RECORD_AUDIO"))
        assertEquals("不用单独允许",
            permissionStatusText(false, 32, "android.permission.POST_NOTIFICATIONS"))
    }
}
