package com.kingzcheung.xime.ui.settings

/**
 * 设置搜索的例外表（12-08）：设置页上的每一行都必须能在 [SettingsSearchIndex] 里搜到，
 * SettingsSearchCoverageTest 扫设置页源码，没进索引又不在这里的行会让测试失败。
 *
 * 新加设置时正常做法是在 [SettingsSearchIndex] 补一条，不是往这里加。
 * 只有确实不该搜到的才写在这里，并写清为什么；行删了或改名了，这里对不上也会失败。
 */
internal object SettingsSearchExempt {
    /** 标题写死、故意不进搜索的行：标题 → 理由。 */
    val rows: Map<String, String> = mapOf(
        "输入偏好" to "跨端备份恢复时弹出的对话框里的选项，不在设置页上",
        "外观与显示" to "跨端备份恢复时弹出的对话框里的选项，不在设置页上",
        "个人数据" to "跨端备份恢复时弹出的对话框里的选项，不在设置页上",
        "已更新提示" to "更新后首页临时出现的提示，看过就没了；更新内容搜「更新内容」",
        "等连上 Wi-Fi 再下载模型" to "首页临时提示，只在有模型等 Wi-Fi 时出现",
        "启用" to "每个插件自己页面上的开关，插件名才是搜索词",
        // 精简改版入口已砍、页面与路由保留的行：搜不到是故意的，页面还在、以后可能恢复。
        "Ctrl + 空格" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "单独轻按 Shift" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "工具快捷键" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "Ctrl / Alt 组合键" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "候选翻页" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "减号和等号" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "中括号" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "逗号和句号" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "显示工具栏" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "工具栏位置" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "工具栏按钮" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "候选跟随光标" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "在候选窗显示联想词" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "自动避开输入区域" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "靠边停靠" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "底部候选" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "锁定工具栏位置" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "鼠标侧键" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "手柄操作" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "游戏直通" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "按应用直通" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        // 上游 1.16.10 物理键盘页新增的行，同样不进搜索（与上面同一批）。
        "方向键" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "显示屏幕键盘" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "展开工具栏" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "中英文标点" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "设置按钮" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "自定义符号" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "收起时保留自定义符号" to "入口已砍（精简改版）：物理键盘页保留，暂不进搜索",
        "记录打字统计" to "入口已砍（精简改版）：打字统计页保留，暂不进搜索",
        "包含词库和学习记录" to "入口已砍（精简改版）：备份页与 WebDAV 页保留，暂不进搜索",
        "包含剪贴板历史" to "入口已砍（精简改版）：备份页与 WebDAV 页保留，暂不进搜索",
        "管理符号预设" to "入口已砍（精简改版）：备份页保留，暂不进搜索",
        "WebDAV 云端备份" to "入口已砍（精简改版）：备份页保留，暂不进搜索",
        "CPU 实测" to "入口已砍（精简改版）：性能与省电页保留，暂不进搜索",
        "防止被系统清理" to "入口已砍（精简改版）：性能与省电页保留，暂不进搜索",
        "语音再认一遍空闲后释放" to "入口已砍（精简改版）：性能与省电页保留，暂不进搜索",
        "语音模型空闲后全部释放" to "入口已砍（精简改版）：性能与省电页保留，暂不进搜索",
        // 精简改版第三轮入口已砍、页面与路由保留的行：搜不到是故意的，页面还在、以后可能恢复。
        "双拼直接辅助" to "入口已砍（精简改版）：辅助码页保留，暂不进搜索",
        // 上游 1.16.10 把「笔画与声调辅助」拆成下面 6 行，同样不进搜索；旧标题已不在页面上，随拆分删掉。
        "大写字母输入形码" to "入口已砍（精简改版）：辅助码页保留，暂不进搜索",
        "笔画筛选" to "入口已砍（精简改版）：辅助码页保留，暂不进搜索",
        "键盘滑动筛笔画" to "入口已砍（精简改版）：辅助码页保留，暂不进搜索",
        "声调筛选" to "入口已砍（精简改版）：辅助码页保留，暂不进搜索",
        "分号键引导辅助码" to "入口已砍（精简改版）：辅助码页保留，暂不进搜索",
        "候选栏显示「辅」键" to "入口已砍（精简改版）：辅助码页保留，暂不进搜索",
        "数字键直接打声调" to "入口已砍（精简改版）：辅助码页保留，暂不进搜索",
        "形码" to "入口已砍（精简改版）：辅助码页保留，暂不进搜索",
        "自动更新词库" to "入口已砍（精简改版）：细胞词库页保留，暂不进搜索",
        "分类词库英文候选" to "入口已砍（精简改版）：细胞词库页保留，暂不进搜索",
        "新建分组" to "入口已砍（精简改版）：剪贴板分组页保留，暂不进搜索",
        "通过网盘同步" to "入口已砍（精简改版）：剪贴板同步页保留，暂不进搜索",
        "启用所选服务" to "入口已砍（精简改版）：剪贴板同步页保留，暂不进搜索",
        "键盘开着时一直拉取" to "入口已砍（精简改版）：剪贴板同步页保留，暂不进搜索",
        "WebDAV 同步与备份" to "入口已砍（精简改版）：剪贴板同步页保留，暂不进搜索",
        "拉取间隔" to "入口已砍（精简改版）：剪贴板同步页保留，暂不进搜索",
        "同步剪贴板" to "入口已砍（精简改版）：剪贴板同步页保留，暂不进搜索",
        "分组" to "剪贴板分组页的列表标题，整页「剪贴板分组」能搜到",
        "表情" to "物理键盘「工具栏按钮」下的子开关，搜「工具栏按钮」定位到这一组",
    )

    /**
     * 标题是拼出来的行（键为「文件名: 源码里的表达式」）→ 这一行可能出现的全部标题，每个都要能搜到。
     */
    val dynamicTitles: Map<String, () -> List<String>> = mapOf(
        "LayoutInputSettingsScreen.kt: typo.title" to { com.kingzcheung.xime.settings.SpellingPatches.Typo.entries.map { it.title } },
        "LayoutInputSettingsScreen.kt: title" to { listOf("邻键纠错强度", "九键纠错强度") },
        "OfflineModelCard.kt: title" to { listOf("逗号、顿号、分号", "句号", "问号、感叹号", "末尾的标点") },
        "LayoutDisplaySettingsScreen.kt: category.title" to { LayoutInputCategory.entries.map { it.title } },
        "LayoutDisplaySettingsScreen.kt: KEY_EDITOR_TITLE" to { listOf(KEY_EDITOR_TITLE) },
        "LayoutDisplaySettingsScreen.kt: keyboardPanelTitle(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.RESIZE)" to
            { listOf(keyboardPanelTitle(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.RESIZE)) },
        "LayoutDisplaySettingsScreen.kt: keyboardPanelTitle(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.ARRANGE)" to
            { listOf(keyboardPanelTitle(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.ARRANGE)) },
    )

    /** 标题是拼出来的、故意不进搜索的行 → 理由。 */
    val dynamicReasons: Map<String, String> = mapOf(
        "LayoutInputSettingsScreen.kt: item.title" to "模糊音每一对一行（z 和 zh…），搜「模糊音」或「zh」定位到模糊音那一组",
        "AppUpdateSettings.kt: \"改下\${editionName(other)}\"" to "版本更新里换另一种安装包的按钮，名字跟着当前版本变；搜「检查更新」到那一组",
        "AppUpdateSettings.kt: \"DustOra \${release.version} 可以更新\"" to "有新版本时才出现的提示",
        "LanguageSettingsScreen.kt: \"导入方案的语言:\${schema.schemaId}\"" to "每个导入的方案一行，名字是用户自己的方案；搜「导入方案的语言」到语言与方案页",
        "ClipboardGroupSettingsScreen.kt: tab.label" to "用户自己建的剪贴板分组，名字是用户起的",
        "MoreSettingsScreen.kt: \"高级设置：\$title\"" to "高级设置六组标题，组里的行都能搜到",
        "ExternalGlideSettings.kt: \"导入方案滑行 \$id\"" to "每个导入方案一行，名字来自方案",
    )
}
