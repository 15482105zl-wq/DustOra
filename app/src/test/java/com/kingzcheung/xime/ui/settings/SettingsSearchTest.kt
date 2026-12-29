package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.text.TextRange

class SettingsSearchTest {
    private fun titles(q: String) = searchSettings(q).map { it.title }

    @Test fun typingStatsBackupIsFoundFromBothSides() {
        for (q in listOf("打字统计 备份", "统计 恢复", "统计丢了")) {
            assertTrue(q, titles(q).any { it == "导出备份" || it == "从备份恢复" || it == "打字统计" })
        }
        assertTrue(titles("打字统计 导出").contains("导出备份"))
        assertTrue(titles("打字统计 恢复").contains("从备份恢复"))
    }

    @Test fun portableSearchLeadsToTheJsonSection() {
        for (q in listOf("跨端", "JSON", "选词记忆")) {
            val entry = searchSettings(q).first { it.title == "跨端备份（JSON）" }
            assertEquals(SettingsRoutes.Backup, entry.target)
            assertEquals(entry.title, entry.anchor)
        }
    }

    @Test fun gifSearchOpensTheImagePicker() {
        assertTrue("用自己的图片" in titles("gif"))
    }

    @Test fun emojiReturnHasItsOwnSearchableSwitch() {
        for (query in listOf("emoji", "表情锁定", "非锁定", "输入界面")) {
            assertTrue(query, "选完 Emoji 自动返回" in titles(query))
        }
    }

    @Test fun inputRecommendationEmojiSwitchIsSearchable() {
        // 输入推荐只加 Emoji 表情一个开关（颜文字/图片表情不加），搜「输入推荐」和「Emoji 表情」都要找到它。
        for (query in listOf("输入推荐", "Emoji 表情", "表情推荐")) {
            val entry = searchSettings(query).firstOrNull { it.title == "Emoji 表情" }
            assertTrue(query, entry != null)
            assertEquals(query, SettingsRoutes.SmartPrediction, entry!!.target)
            assertEquals(query, "输入推荐", entry.section)
        }
        assertFalse(SettingsSearchIndex.any { it.title in listOf("颜文字", "图片表情") })
    }

    @Test fun enterBehaviorAndPhoneShortcutFindTheSendSwitch() {
        for (query in listOf("换行变空格", "回车变空格", "发送不了", "发不出去", "Ctrl+Enter")) {
            assertTrue(query, "回车发送" in titles(query))
        }
    }

    @Test fun oldKeyLightNamesPointToTheSingleLightingControl() {
        for (query in listOf("按下亮起", "键内炫光", "仅亮灭", "按键反馈")) {
            val entry = searchSettings(query).single { it.target == SettingsRoutes.KeyEffect && it.title == "键面光效" }
            assertEquals("键面光效", entry.anchor)
        }
        assertTrue("键帽回弹" in titles("按键动效"))
        assertFalse(SettingsSearchIndex.any { it.target == SettingsRoutes.KeyEffect && it.title in listOf("按下亮起", "键内炫光", "按键动效") })
    }

    @Test fun layoutManagementIsReachableWithThePreviousName() {
        for (query in listOf("布局管理", "自定义布局", "布局排序")) {
            assertTrue(searchSettings(query).any { it.title == "布局管理" && it.target == SEARCH_TARGET_CUSTOM_LAYOUT })
        }
    }

    @Test fun candidateEmphasisIsSearchable() {
        for (name in listOf("太黑", "首选词", "候选字", "字重", "加粗")) assertTrue(name, "突出显示选中词" in titles(name))
        for (name in listOf("英文补全单词", "单词补全", "英文补全")) assertEquals(name, "英文补全建议", titles(name).first())
    }

    @Test fun everydayWordsFindTheSwitch() {
        // 用户以为九键长按坏了：搜“长按”要能找到九键拂动。
        assertTrue("拂动选字母" in titles("长按"))
        assertTrue("数字框自动数字键盘" in titles("验证码"))
        assertTrue("按键反馈" in titles("振动"))
    }

    @Test fun englishWordsFindTheGlossSetting() {
        // 用户 10-30：想在中文键盘里选英文单词，搜“单词”“英文”找不到要选「释义」的那一项。
        for (q in listOf("单词", "英文单词", "选英文", "下一项")) assertEquals(q, "候选注释内容", titles(q).first())
        assertTrue("候选注释内容" in titles("英文"))
    }

    /** 11-02 整理：中文输出、拼音纠错、模糊音收进「中文输入」页，英文输入单独一页；搜到的都去那一页。 */
    @Test fun chineseAndEnglishInputItemsOpenTheirOwnPages() {
        // 精简改版：日语整套已砍，「日文汉字」行已从索引里删掉，不再断言它。
        val chinese = listOf("繁体输出", "生僻字", "韩文汉字", "粤语字", "时间日期候选", "候选里显示表情", "打符号名出符号", "化学式", "希腊字母",
            "邻键纠错", "双拼邻键纠错", "九键按数字也模糊", "模糊音也用于双拼", "模糊音")
        val english = listOf("网址、邮箱框自动切英文", "选词后自动加空格", "标点后自动加空格", "拼错时给正确的词", "单独的 i 改成 I",
            "打 @ 时给邮箱后缀")
        for (title in chinese) SettingsSearchIndex.single { it.title == title }.let {
            assertEquals(title, SettingsRoutes.ChineseInput, it.target)
            assertEquals(title, "设置 › 键盘 › 更多设置 › 中文输入", it.path)
        }
        for (title in english) SettingsSearchIndex.single { it.title == title }.let {
            assertEquals(title, SettingsRoutes.EnglishInput, it.target)
            assertEquals(title, "设置 › 键盘 › 更多设置 › 英文输入", it.path)
        }
        assertEquals(SettingsRoutes.ChineseInput, settingsJumpEntry("语言与方案 › 中文输入")?.target)
    }

    /** 精简改版：自定义方案导入已砍，搜「导入方案」不再出导入入口；已安装的方案仍在。 */
    @Test fun importSchemeIsGoneFromSearch() {
        assertTrue(searchSettings("导入方案").none { it.title == "导入方案" })
        assertTrue("已安装的方案" in titles("方案"))
    }

    @Test fun titleMatchesComeFirst() {
        assertEquals("拂动选字母", titles("拂动").first())
    }

    @Test fun allTermsMustMatchAndBlankFindsNothing() {
        // 精简改版：日语整套已砍，「假名方向提示」行已从索引里删掉；改用还在的两词查询验“每个词都要匹配上”。
        // 「中文输入」整页排第一：标题前缀 115 + 关键词里有“模糊音” 60 = 175；
        // 「模糊音」单项排第二：路径里有“中文” 40 + 标题精确 130 = 170。两词都匹配上了，
        // 只是整页条目分更高——搜“中文 模糊音”先出整页，再出单项。
        assertEquals("中文输入", titles("中文 模糊音").first())
        assertEquals("模糊音", titles("中文 模糊音")[1])
        assertTrue(titles("中文 模糊音").none { it == "按键反馈" })
        assertTrue(titles("   ").isEmpty())
        assertTrue(titles("不存在的设置词").isEmpty())
    }

    @Test fun layoutSubPagesExistAndEveryPageIsSearchable() {
        val pages = LayoutDisplayPages.map { it.first }.toSet()
        val linked = SettingsSearchIndex.mapNotNull { it.target.substringAfter("?page=", "").ifEmpty { null } }.toSet()
        assertEquals(pages, linked)
    }

    /** 「时长与距离」默认收起：里面每一项搜到都要能让它自动展开（用户 10-31）。 */
    @Test fun foldedTimingItemsExpandOnSearch() {
        val folded = SettingsSearchIndex.filter { it.section == "时长与距离" }.map { it.title }
        assertEquals(TIMING_SEARCH_KEYS - "时长与距离", folded.toSet())
    }

    /** 精简改版：滑行输入入口已砍，搜滑行不再出滑行页与三项开关。 */
    @Test fun glideSettingsAreGoneFromSearch() {
        assertTrue(searchSettings("滑行输入").none { it.title == "滑行输入" })
        for (title in listOf("英文滑行", "中文滑行", "九键滑行", "滑行时实时显示词", "逐字删除中文滑行", "贡献滑行轨迹", "自动贡献")) {
            assertTrue("$title 还在搜索里", searchSettings(title).none { it.title == title })
        }
    }

    /** 新设置树：每项只出现一处，路径都从首页（设置）或更多设置开始。 */
    @Test fun everySettingLivesInOnePlaceUnderTheNewGroups() {
        val dup = SettingsSearchIndex.groupBy { it.title }.filterValues { it.size > 1 }.keys
        assertTrue("重复：$dup", dup.isEmpty())
        val groups = setOf("设置")
        val stray = SettingsSearchIndex.filter { it.path.substringBefore(" › ") !in groups }.map { it.title }
        assertTrue("不在新分组下：$stray", stray.isEmpty())
    }

    /** 说明里的词、同义说法、语音输入常见的同音错字都能找到。 */
    @Test fun descriptionsSynonymsAndVoiceTypos() {
        assertEquals("触觉反馈模式", titles("触觉反馈").first())
        assertTrue("触觉反馈模式" in titles("震动"))
        assertTrue("点按振动" in titles("震动强度"))
        assertTrue("点按振动" in titles("按键振动振幅"))
        assertTrue("空格两侧的标点" in titles("拳角"))
        assertTrue("空格两侧的标点" in titles("板角"))
        // 精简改版：物理键盘页入口已砍，「靠边停靠」已从索引里清掉（豁免表 SettingsSearchExempt.kt），搜“扶窗”不再有它。
        assertTrue("深浅色" in titles("夜间模式"))
        assertTrue("深浅色" in titles("显示模式"))
        assertTrue("主题颜色" in titles("配色方案"))
        assertTrue("智能整理" in titles("整理"))
        assertTrue("跟随全角半角" in titles("全角半角"))
        assertTrue("玻璃效果" in titles("毛玻璃"))
        assertTrue("剪贴板排列" in titles("剪切板"))
        // 12-07 去掉的旧选项名照样搜得到，指到「外观」那组。
        assertTrue("剪贴板排列" in titles("卡片显示行数"))
        assertTrue("剪贴板排列" in titles("图片高度"))
        assertTrue("最近图片" in titles("最近截图"))
        assertTrue("我的短语" in titles("快捷短语"))
    }

    /** 开着「繁体输出」搜设置：繁体字按简体找（10-31 新用户模拟里搜“十四鍵”什么都没找到）。 */
    @Test fun traditionalCharactersFindSimplifiedSettings() {
        assertEquals(titles("繁体输出"), titles("繁體輸出"))
        assertTrue("繁体输出" in titles("繁體"))
        assertTrue("繁体输出" in titles("注音轉簡體"))
        assertEquals(titles("14键"), titles("十四鍵"))
        assertTrue(titles("十四鍵").isNotEmpty())
        assertTrue("剪贴板排列" in titles("剪貼板"))
    }

    /** 「时间日期候选」按说法能搜到（用户 10-31 要的功能）。 */
    @Test fun timeAndDateCandidatesAreSearchable() {
        assertTrue("时间日期候选" in titles("当前时间"))
        assertTrue("时间日期候选" in titles("日期"))
    }

    /** 「打符号名出符号」按符号名和说法能搜到。 */
    @Test fun symbolNameCandidatesAreSearchable() {
        assertTrue("打符号名出符号" in titles("加号"))
        assertTrue("打符号名出符号" in titles("符号名"))
        assertTrue("打符号名出符号" in titles("带圈数字"))
        assertTrue("打符号名出符号" in titles("①"))
    }

    /** 「希腊字母」按字母名和说法能搜到。 */
    @Test fun greekLetterCandidatesAreSearchable() {
        assertTrue("希腊字母" in titles("希腊"))
        assertTrue("希腊字母" in titles("西塔"))
        assertTrue("希腊字母" in titles("alpha"))
    }

    /** 14 键默认没启用：搜“14键”要能找到启用它的「已安装的方案」，不只是 14 键的手势设置。 */
    @Test fun fourteenKeySearchFindsWhereToEnableIt() {
        assertTrue("已安装的方案" in titles("14键"))
        assertTrue("已安装的方案" in titles("启用14键"))
    }

    /** 词没有连着出现时按相邻两字近似匹配：“候选字号”“按键声音大小”这类自己组的说法。 */
    @Test fun nearMatchesFindSettingsWithoutExactWords() {
        assertEquals("候选字号", titles("候选字号").first())
        assertTrue("音量大小" in titles("按键声音大小"))
        assertTrue("长按语言键" in titles("语言键长按时间"))
        // 只沾一个字的不算：太宽的近似会把整张列表都翻出来。
        assertTrue(titles("键盘高度调节").size < 5)
    }

    /** 「数字行」：用户说法「数字栏」「平板一排数字」都能找到。 */
    @Test fun numberRowIsSearchable() {
        assertTrue("数字行" in titles("数字栏"))
        assertTrue("数字行" in titles("平板 一排数字"))
    }

    /** 11-01 整理：新功能和用户自己的说法都能找到。 */
    @Test fun newFeaturesAndEverydayWordsAreSearchable() {
        assertTrue("中英混输" in titles("中英混打"))
        assertTrue("拍照识别模型" in titles("OCR"))
        assertTrue("拍照识别模型" in titles("拍照识字"))
        assertTrue("逗号键分词" in titles("隔音符"))
        assertTrue("生僻字" in titles("罕用字"))
        assertTrue("按键音色" in titles("案件音色"))
        assertTrue("浅色遮罩" in titles("变暗"))
        assertTrue("深色遮罩" in titles("背景暗度"))
        assertTrue("数字转阿拉伯数字" in titles("阿拉伯数字"))
        assertTrue("数字转阿拉伯数字" in titles("中文数字"))
        assertTrue("语音纠错" in titles("纠错"))
        assertTrue("语音纠错" in titles("同音字"))
        assertTrue("数字后标点自动半角" in titles("数字 标点 半角"))
        assertTrue("左右滑展开距离" in titles("左右滑 灵敏度"))
    }

    /** 11-09 反馈：按「取消候选按钮」「关闭候选按钮」找候选栏最左边的取消键，排第一。 */
    @Test fun candidateCancelButtonFoundByOtherWordOrders() {
        for (q in listOf("取消候选按钮", "关闭候选按钮", "候选时取消按钮", "取消候选", "关闭候选", "关闭按钮")) {
            assertEquals(q, "显示 ‹ 取消键", titles(q).first())
        }
        assertTrue("关联想用 ⊗" in titles("取消联想"))
        assertEquals("显示 ‹ 取消键", titles("候选栏取消按钮").first())
        assertEquals("关联想用 ⊗", titles("联想关闭键用叉号").first())
        assertTrue("键盘尺寸与位置" in titles("单手模式"))
    }

    /** 字幕是插件（11-05）：装着时搜到字幕插件页里的设置；没装时这些换成一条「字幕」去插件市场。 */
    @Test fun captionSettingsFollowThePlugin() {
        val found = searchSettings("字幕")
        assertTrue(found.any { it.title == "自动保存字幕" && it.target == CAPTION_PLUGIN_TARGET })
        assertEquals(found, withCaptionPluginState(found, captionActive = true))
        val offered = withCaptionPluginState(found, captionActive = false)
        assertTrue(offered.none { it.target == CAPTION_PLUGIN_TARGET })
        assertEquals(1, offered.count { it.target == SettingsRoutes.MarketPlugins && it.title == "字幕" })
        // 搜别的不受影响。
        val other = searchSettings("繁体输出")
        assertEquals(other, withCaptionPluginState(other, captionActive = false))
    }

    /** AI 改写、翻译没装时搜索去插件市场装，不进死页；装了照常进插件页（停用也能在那里启用）。 */
    @Test fun aiRewriteAndTranslateSearchFollowInstallState() {
        val aiTarget = pluginPageRoute("com.kingzcheung.xime.plugin.ai_rewrite")
        val translateTarget = pluginPageRoute(TRANSLATE_PLUGIN_ID)
        // 搜「翻译」也会带出 AI 改写（关键词里有翻译），按 target 去重再数。
        val found = (searchSettings("AI 改写") + searchSettings("翻译")).distinctBy { it.target }
        assertTrue(found.any { it.target == aiTarget })
        assertTrue(found.any { it.target == translateTarget })
        // 都没装：两条都换成去插件市场，标题不变、位置不变。
        val offered = withPluginInstallState(found, installedIds = emptySet())
        assertTrue(offered.none { it.target == aiTarget || it.target == translateTarget })
        assertEquals(1, offered.count { it.title == "AI 改写" && it.target == SettingsRoutes.MarketPlugins })
        assertEquals(1, offered.count { it.title == "翻译" && it.target == SettingsRoutes.MarketPlugins })
        assertEquals(found.map { it.title }, offered.map { it.title })
        // 只装了翻译：翻译进插件页，AI 改写仍去市场。
        val partial = withPluginInstallState(found, installedIds = setOf(TRANSLATE_PLUGIN_ID))
        assertTrue(partial.any { it.target == translateTarget })
        assertTrue(partial.none { it.target == aiTarget })
        // 都装了：原样。
        assertEquals(found, withPluginInstallState(found,
            installedIds = setOf("com.kingzcheung.xime.plugin.ai_rewrite", TRANSLATE_PLUGIN_ID)))
        // 搜别的不受影响。
        val other = searchSettings("繁体输出")
        assertEquals(other, withPluginInstallState(other, installedIds = emptySet()))
    }

    /**
     * 定位的锚点必须真被页面注册（43）：以前只验字符串在源码里出现过，标题写在说明文字里、
     * 行本身没挂 settingsSearchAnchor 也能过，点开就定位不到。现在三路对：
     * 扫描器认出的行（SettingsRowScanner，含包装组件）、SettingsSection 的分组标题/searchKey、
     * 动态标题表（纠错、标点等拼出来的行名）和语音页按语言拼的分组名。
     */
    @Test fun everyAnchorIsReallyRegistered() {
        val dir = java.io.File("src/main/java/com/kingzcheung/xime/ui/settings")
        val files = dir.listFiles { f -> f.extension == "kt" }!!.associate { it.name to it.readText() }
        val registered = SettingsRowScanner.scan(files).mapNotNull { it.key }.toMutableSet()
        // 分组：SettingsSection(title = "…") / SettingsSection("…") / searchKey = "…" 注册的是整组。
        val sectionCall = Regex("SettingsSection\\(\\s*(?:title\\s*=\\s*)?\"([^\"]+)\"")
        val sectionKey = Regex("SettingsSection\\([^)]*?searchKey\\s*=\\s*\"([^\"]+)\"", RegexOption.DOT_MATCHES_ALL)
        files.values.forEach { text ->
            sectionCall.findAll(text).forEach { registered += it.groupValues[1] }
            sectionKey.findAll(text).forEach { registered += it.groupValues[1] }
        }
        registered += SettingsSearchExempt.dynamicTitles.values.flatMap { it() }
        // 语音转文本页每种语言一组，标题按语言名拼出来（中文语音、英文语音…）。
        registered += com.kingzcheung.xime.settings.InputLanguage.speech.map { "${it.displayName}语音" }
        val missing = SettingsSearchIndex.flatMap { listOfNotNull(it.anchor, it.section) }.distinct()
            .filter { it !in registered }
        assertTrue("这些锚点没有行或分组真注册，点开定位不到：$missing", missing.isEmpty())
    }

    @Test fun focusPrefersTheRowAndFallsBackToItsGroup() {
        val entry = SettingsSearchIndex.first { it.title == "移动光标时振动" }
        // 行此刻不显示（不能移动光标时）：只有组在页面上。组不能抢先认领（42：懒加载页里
        // 具体行可能还在下面没翻出来），等兜底时间过了组才亮。
        SettingsSearchFocus.open(entry)
        val first = SettingsSearchFocus.request!!
        SettingsSearchFocus.register("光标与空格")
        assertFalse(SettingsSearchFocus.claim("光标与空格", first))
        assertFalse("只看到组时懒加载页还要继续往下翻找具体行", SettingsSearchFocus.primaryShown(first))
        assertTrue(SettingsSearchFocus.claim("光标与空格", first, first.at + SEARCH_SECTION_FALLBACK_MS))
        assertNull(SettingsSearchFocus.request)
        // 行和组都在：组让给行，行亮一次后请求清空。
        SettingsSearchFocus.open(entry)
        val second = SettingsSearchFocus.request!!
        SettingsSearchFocus.register("移动光标时振动")
        assertFalse(SettingsSearchFocus.claim("光标与空格", second))
        assertTrue(SettingsSearchFocus.claim("移动光标时振动", second))
        assertFalse(SettingsSearchFocus.claim("移动光标时振动", second))
        SettingsSearchFocus.unregister("光标与空格")
        SettingsSearchFocus.unregister("移动光标时振动")
        // 整页条目不带定位。
        SettingsSearchFocus.open(SettingsSearchIndex.first { it.title == "主题与外观" })
        assertNull(SettingsSearchFocus.request)
    }

    @Test fun composingPinyinIsNotSearched() {
        // 11-11：编码显示在输入框时，没选字的 wu'hen 不能拿去搜。
        assertEquals("", committedSearchText("wu'hen", TextRange(0, 6)))
        assertEquals("无", committedSearchText("无hen", TextRange(1, 4)))
        assertEquals("无痕", committedSearchText("无痕", null))
        assertEquals("无痕", committedSearchText("无痕", TextRange(2, 2)))
        // 输入法给的范围越界也不崩。
        assertEquals("无", committedSearchText("无h", TextRange(1, 9)))
        // 实际搜的词：拼音搜不到就不拿去搜；整段能搜到（别的输入法边拼英文边搜）照旧。
        assertEquals("", searchTextFor("wu'hen", TextRange(0, 6)))
        assertEquals("字号", searchTextFor("字号", null))
        assertTrue(searchSettings("字号").isNotEmpty())
        assertEquals("字号", searchTextFor("字号", TextRange(1, 2)))
    }

    @Test fun `english screen finds settings by the English names it shows`() {
        val english = com.kingzcheung.xime.ui.i18n.UiTranslations.parse(java.io.File("src/main/assets/i18n/en.tsv").readText())
        assertTrue(searchSettings("theme", english = english).any { it.title == "主题与外观" })
        assertTrue(searchSettings("key label", english = english).any { it.title == "按键字号" })
        // 中文照样能搜，没有英文表时英文词搜不到页面标题。
        assertTrue(searchSettings("主题", english = english).any { it.title == "主题与外观" })
        assertFalse(searchSettings("appearance").any { it.title == "主题与外观" })
    }

    /** Cloud 5 / 2.0.27：九个常用词搜到第一条就直达对应页（目标路由对得上）。 */
    @Test fun nineCommonSearchesLandOnTheirPage() {
        val expected = listOf(
            "词库" to SettingsRoutes.Dictionary,
            "智能联想" to SettingsRoutes.SmartPrediction,
            "备份" to SettingsRoutes.BackupSync,
            "网盘" to SettingsRoutes.WebDav,
            "界面语言" to SettingsRoutes.About,
            "AI 改写" to pluginPageRoute("com.kingzcheung.xime.plugin.ai_rewrite"),
            "翻译" to pluginPageRoute("com.kingzcheung.xime.plugin.translate"),
            "插件" to SettingsRoutes.MarketPlugins,
            "性能与省电" to SettingsRoutes.Performance,
        )
        for ((query, target) in expected) {
            val first = searchSettings(query).firstOrNull()
            assertEquals("搜「$query」第一条应直达 $target，实际 ${first?.title} -> ${first?.target}",
                target, first?.target)
        }
        // 界面语言直达关于页并定位到那一行。
        assertEquals("界面语言", searchSettings("界面语言").first().anchor)
        // Windows 剪贴板同步：三个词都能搜到它；高准确模式指到三项单选。
        for (q in listOf("Windows", "同步", "电脑")) {
            assertTrue("搜「$q」应能找到 Windows 剪贴板同步",
                searchSettings(q).any { it.title == "Windows 剪贴板同步" })
        }
        val high = searchSettings("高准确模式").first()
        assertEquals(SettingsRoutes.SimpleVoice, high.target)
        assertEquals("语音怎么出字", high.anchor)
    }

    /** 2.0.43：搜索路径与一步步点按入口一致（按键与手势/候选词在键盘布局页里）。 */
    @Test fun searchPathsMatchTapEntries() {
        fun pathOf(title: String) = SettingsSearchIndex.first { it.title == title }.path
        assertEquals("设置 › 皮肤 › 更多设置 › 键盘布局", pathOf("按键与手势"))
        assertEquals("设置 › 皮肤 › 更多设置 › 键盘布局 › 按键与手势", pathOf("长按空格"))
        assertEquals("设置 › 皮肤 › 更多设置 › 键盘布局 › 候选词", pathOf("候选词"))
        assertEquals("设置 › 皮肤 › 更多设置 › 键盘布局", pathOf("底部留白校准"))
        assertEquals("设置 › 键盘 › 更多设置", pathOf("键盘尺寸与位置"))
        assertEquals(SettingsRoutes.SetupGuide, SettingsSearchIndex.first { it.title == "快速设置" }.target)
    }

    /** 40：搜官方网站点开是外链，不再跳回设置首页没反应。 */
    @Test fun officialSiteSearchOpensExternalLink() {
        val entry = searchSettings("官方网站").first { it.title == "官方网站" }
        assertEquals(SEARCH_TARGET_OFFICIAL_SITE, entry.target)
        assertEquals("external:https://dustan.lovable.app", entry.target)
        assertNull(entry.anchor)
        assertTrue(searchSettings("官网").any { it.title == "官方网站" })
    }

    /** 41：结果超过一页不静默截断，底部写明总数和未显示条数。 */
    @Test fun searchResultsFooterSaysWhatIsHidden() {
        assertNull(searchResultsFooter(30, 30))
        assertNull(searchResultsFooter(5, 5))
        assertEquals("共 50 条，还有 20 条未显示，点这里显示全部", searchResultsFooter(50, 30))
        assertEquals("共 50 条，点这里收起", searchResultsFooter(50, 50))
        assertTrue("搜键盘结果应超过一页", searchSettings("键盘").size > SEARCH_RESULT_PAGE)
    }

    /** 94：常用语在键盘面板管理，设置搜索不再指到剪贴板面板设置页。 */
    @Test fun commonPhrasesNotIndexedToClipboardPanelSettings() {
        assertTrue(SettingsSearchIndex.none { it.title == "常用语" })
        assertTrue(searchSettings("常用语").none { it.target == SettingsRoutes.ClipboardPanel })
    }

    /**
     * 43：每条索引点开后定位请求里的键就是它的 anchor、section（先具体行后分组），
     * 具体行能认领且只认领一次；整页条目不带定位。不是只验字符串在源码里出现过。
     */
    @Test fun everyEntryFocusKeysMatchItsAnchorAndSection() {
        for (entry in SettingsSearchIndex) {
            SettingsSearchFocus.open(entry)
            val keys = listOfNotNull(entry.anchor, entry.section)
            if (keys.isEmpty()) {
                assertNull(entry.title, SettingsSearchFocus.request)
                continue
            }
            val request = SettingsSearchFocus.request!!
            assertEquals(entry.title, keys, request.keys)
            SettingsSearchFocus.register(keys.first())
            assertTrue(entry.title, SettingsSearchFocus.primaryShown(request))
            assertTrue(entry.title, SettingsSearchFocus.claim(keys.first(), request))
            assertFalse(entry.title, SettingsSearchFocus.claim(keys.first(), request))
            SettingsSearchFocus.unregister(keys.first())
            assertNull(entry.title, SettingsSearchFocus.request)
        }
    }
}
