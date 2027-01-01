package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 2.0.68：字幕、通讯录跟上游一样不内置预装，只预装翻译；已装保留、没装去插件市场手动安装。 */
class BundledPluginsInstallerTest {
    @Test fun onlyTranslateIsPreinstalled() {
        assertEquals(
            listOf("com.kingzcheung.xime.plugin.translate"),
            BundledPluginsInstaller.PREINSTALLED,
        )
        assertFalse("字幕不再预装", "com.kingzcheung.xime.plugin.caption" in BundledPluginsInstaller.PREINSTALLED)
        assertFalse("通讯录不再预装", "com.kingzcheung.xime.plugin.contacts" in BundledPluginsInstaller.PREINSTALLED)
    }
}
