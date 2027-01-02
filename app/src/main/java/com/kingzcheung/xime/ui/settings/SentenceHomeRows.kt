package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.i18n.Text
import kotlinx.coroutines.launch

/** 整句档位 id → 首页显示的档名。 */
internal fun sentenceTierLabel(modelId: String?): String = when (modelId) {
    com.kingzcheung.xime.model.CandidateModelCatalog.NGRAM_V11_LITE -> "轻量档"
    com.kingzcheung.xime.model.CandidateModelCatalog.NGRAM_V11_SMALL -> "均衡档"
    com.kingzcheung.xime.model.CandidateModelCatalog.NGRAM_V11_ENHANCED -> "增强档"
    com.kingzcheung.xime.model.CandidateModelCatalog.NGRAM_V11_FLAGSHIP -> "旗舰档"
    else -> "未下载"
}

/**
 * 首页「联想与整句」组的新整句引擎、长句第二意见两开关（2.0.73 起只在首页，中文输入里不再重复）。
 * 切换照旧走 SentenceEngineSwitches：防抖串行装卸、与部署互斥、同步开关标记文件，
 * 装卸失败回滚开关并明说，不直接写偏好。没模型打开先弹「去下载／取消」，取消保持关。
 * 「切换档位」是独立按钮，点它只去模型页选档，不触发开关。
 */
@Composable
internal fun SentenceEngineHomeRows(onNavigateToRoute: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sentenceEngineV11 by remember { mutableStateOf(SettingsPreferences.sentenceEngineV11(context)) }
    var secondOpinion by remember { mutableStateOf(SettingsPreferences.secondOpinionEnabled(context)) }
    var sentenceSwitchMessage by remember { mutableStateOf<String?>(null) }
    val tierId = remember(sentenceEngineV11) {
        runCatching { com.kingzcheung.xime.model.CandidateModelAssets.activeSentenceTierId(context) }.getOrNull()
    }
    fun openModelDownload(modelId: String) {
        onNavigateToRoute(SettingsRoutes.modelMarketDetail(modelId))
    }
    fun applySentenceEngineSwitches(v11: Boolean, second: Boolean) {
        sentenceSwitchMessage = null
        com.kingzcheung.xime.model.SentenceEngineSwitches.request(context, v11, second) { outcome ->
            scope.launch {
                sentenceEngineV11 = outcome.sentenceEngineV11
                secondOpinion = outcome.secondOpinion
                sentenceSwitchMessage = outcome.message
                if (outcome.applied) outcome.missingModelId?.let { openModelDownload(it) }
            }
        }
    }
    var pendingMissingSwitch by remember { mutableStateOf<Triple<Boolean, Boolean, String>?>(null) }
    fun requestSentenceEngineSwitches(v11: Boolean, second: Boolean) {
        val prevV11 = SettingsPreferences.sentenceEngineV11(context)
        val prevSecond = SettingsPreferences.secondOpinionEnabled(context)
        val turningOn = (v11 && !prevV11) || (second && !prevSecond)
        val missing = com.kingzcheung.xime.model.SentenceEngineSwitches
            .missingDownloadTarget(context, v11, second)
        if (turningOn && missing != null) {
            pendingMissingSwitch = Triple(v11, second, missing)
            return
        }
        applySentenceEngineSwitches(v11, second)
    }
    pendingMissingSwitch?.let { (v11, second, missingId) ->
        val secondMissing = missingId == com.kingzcheung.xime.model.CandidateModelCatalog.SECOND_OPINION
        AlertDialog(
            onDismissRequest = {
                pendingMissingSwitch = null
                sentenceEngineV11 = SettingsPreferences.sentenceEngineV11(context)
                secondOpinion = SettingsPreferences.secondOpinionEnabled(context)
            },
            title = { Text("还没下载模型") },
            text = { Text(if (secondMissing)
                "打开长句第二意见需要先下载第二意见模型。去下载，下完自动生效；取消则开关保持关闭。"
            else
                "打开新整句引擎需要先下载新引擎整句模型（推荐均衡档）。去下载，下完自动生效；取消则开关保持关闭。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingMissingSwitch = null
                    applySentenceEngineSwitches(v11, second)
                }) { Text("去下载") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingMissingSwitch = null
                    sentenceEngineV11 = SettingsPreferences.sentenceEngineV11(context)
                    secondOpinion = SettingsPreferences.secondOpinionEnabled(context)
                }) { Text("取消") }
            },
        )
    }
    // 新整句引擎一行：标题、当前档位、「切换档位」按钮、开关。按钮与开关各自独立点击。
    Row(
        Modifier.settingsSearchAnchor("新整句引擎").fillMaxWidth()
            .heightIn(min = 58.dp).padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("simple-toggle:新整句引擎"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("新整句引擎", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("当前档位：${sentenceTierLabel(tierId)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(
                    onClick = { onNavigateToRoute(SettingsRoutes.ModelLocal) },
                    modifier = Modifier.testTag("sentence-switch-tier"),
                ) { Text("切换档位") }
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = sentenceEngineV11, colors = settingsSwitchColors(), onCheckedChange = {
            sentenceEngineV11 = it
            requestSentenceEngineSwitches(it, secondOpinion)
        })
    }
    SimpleDivider()
    // 长句第二意见：新引擎没开时置灰并写原因。
    Row(
        Modifier.settingsSearchAnchor("长句第二意见").fillMaxWidth()
            .alpha(if (sentenceEngineV11) 1f else 0.45f)
            .heightIn(min = 58.dp).padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("simple-toggle:长句第二意见"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("长句第二意见", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface)
            Text(if (sentenceEngineV11) "配合新整句引擎，长句再核一遍" else "要先打开「新整句引擎」",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = secondOpinion, enabled = sentenceEngineV11, colors = settingsSwitchColors(),
            onCheckedChange = {
                secondOpinion = it
                requestSentenceEngineSwitches(sentenceEngineV11, it)
            })
    }
    sentenceSwitchMessage?.let { message ->
        Text(message, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
    }
    // 开关已经开着、模型还没下载：留一行可点的引导，点进去下载对应档；下完回来自动消失。
    val missingModelId = remember(sentenceEngineV11, secondOpinion) {
        com.kingzcheung.xime.model.SentenceEngineSwitches
            .missingDownloadTarget(context, sentenceEngineV11, secondOpinion)
    }
    if (missingModelId != null) {
        SimpleDivider()
        SimpleRow(
            if (missingModelId == com.kingzcheung.xime.model.CandidateModelCatalog.SECOND_OPINION)
                "还没下载第二意见模型" else "还没下载新引擎整句模型",
            subtitle = "开关已打开，点这里去下载，下完自动生效",
            status = "去下载", anchor = "还没下载整句模型去下载",
        ) { openModelDownload(missingModelId) }
    }
}
