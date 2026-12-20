package com.kingzcheung.xime.ui.settings

import androidx.compose.runtime.Composable

/**
 * 离线语音设置区块。
 * 离线 ASR 已集成进主版本，始终支持。
 */
object OfflineAsrSettings {

    /** 当前构建是否包含离线语音功能 */
    fun isSupported(): Boolean = true

    /** 本地模型状态卡片：只显示状态并跳转模型管理，不在这里下载。 */
    @Composable
    fun ModelSection(onNavigateToRoute: (String) -> Unit = {}) {
        OfflineAsrSettingsSupport.ModelSection(onNavigateToRoute)
    }
}
