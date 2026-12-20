package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 语音转文本设置页内的本地模型区块：只显示状态，下载、删除、更新跳转模型管理。
 */
internal object OfflineAsrSettingsSupport {
    @Composable
    fun ModelSection(onNavigateToRoute: (String) -> Unit = {}) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
        ) {
            OfflineModelCard(onNavigateToRoute)
        }
    }
}
