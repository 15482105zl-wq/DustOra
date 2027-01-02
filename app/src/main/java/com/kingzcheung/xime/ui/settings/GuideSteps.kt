package com.kingzcheung.xime.ui.settings

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.model.CandidateModelCatalog
import com.kingzcheung.xime.model.ModelDownloadState
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.speech.SpeechModelCatalog

/** 首次引导五步：启用、切换、选打字方式、下载模型、完成。 */
internal enum class GuideStep { ENABLE, SWITCH, KEYBOARD, DOWNLOAD, DONE }

/**
 * 只补缺的步骤：已经启用/切换/选过键盘/模型都装好的，不再走一遍。
 * 模型缺一个就进下载步；两个都装好跳过下载步。纯函数，可单测。
 */
internal fun missingGuideSteps(
    imeEnabled: Boolean,
    imeSelected: Boolean,
    keyboardChosen: Boolean,
    voiceModelInstalled: Boolean,
    sentenceModelInstalled: Boolean,
): List<GuideStep> = buildList {
    if (!imeEnabled) add(GuideStep.ENABLE)
    if (!imeSelected) add(GuideStep.SWITCH)
    if (!keyboardChosen) add(GuideStep.KEYBOARD)
    if (!voiceModelInstalled || !sentenceModelInstalled) add(GuideStep.DOWNLOAD)
    add(GuideStep.DONE)
}

/** 下载按钮能不能点：至少选了一个还没装好的模型才行；一个没选置灰。 */
internal fun guideDownloadEnabled(selectedMissingCount: Int): Boolean = selectedMissingCount > 0

internal fun isMeteredNetwork(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

internal data class GuideModelRow(
    val id: String,
    val title: String,
    val subtitle: String,
)

internal val GUIDE_MODELS = listOf(
    GuideModelRow(
        SpeechModelCatalog.XASR, "语音模型 X-ASR",
        "中英文说话打字，说完再认一遍、出字带标点，约 136.4 MB",
    ),
    GuideModelRow(
        CandidateModelCatalog.NGRAM_V11_SMALL, "整句模型（均衡档）",
        "长句选词更准，约 48.5 MB",
    ),
)

/**
 * 引导下载步：两个模型可勾选（默认都选），已装好的显示已装好；
 * 下载有进度、失败可重试，下载中可继续下一步；移动数据先确认流量。
 */
@Composable
internal fun GuideDownloadStep(onNext: () -> Unit) {
    val context = LocalContext.current
    val downloadStates by ModelManager.downloadStates.collectAsState()
    val installedRevision by ModelManager.installedRevision.collectAsState()
    val installed = remember(installedRevision) {
        GUIDE_MODELS.associate { it.id to ModelManager.isModelDownloaded(context, it.id) }
    }
    var selected by remember {
        mutableStateOf(GUIDE_MODELS.filter { installed[it.id] != true }.map { it.id }.toSet())
    }
    var confirmMetered by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }

    fun startDownloads() {
        started = true
        selected.forEach { id ->
            if (installed[id] == true) return@forEach
            ModelManager.getModel(id)?.let { ModelManager.downloadModelInBackground(context, it) }
        }
    }

    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
        Text("下载模型", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "下好就能说话打字、长句更准。也可以以后再说，在「扩展管理 › 模型」里随时下载。",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        GUIDE_MODELS.forEach { model ->
            val isInstalled = installed[model.id] == true
            val state = downloadStates[model.id]
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = isInstalled || model.id in selected,
                            enabled = !isInstalled,
                            onCheckedChange = { checked ->
                                selected = if (checked) selected + model.id else selected - model.id
                            },
                            modifier = Modifier.testTag("guide-model-${model.id}"),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(model.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (isInstalled) "已装好" else model.subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    when (state) {
                        is ModelDownloadState.Downloading -> {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { state.progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "正在下载 ${(state.progress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        is ModelDownloadState.Error -> {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "下载失败：${state.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            OutlinedButton(onClick = {
                                ModelManager.getModel(model.id)?.let {
                                    ModelManager.downloadModelInBackground(context, it)
                                }
                            }) { Text("重试") }
                        }
                        else -> Unit
                    }
                }
            }
        }
        val selectedMissing = selected.count { installed[it] != true }
        Button(
            onClick = { if (isMeteredNetwork(context)) confirmMetered = true else startDownloads() },
            enabled = guideDownloadEnabled(selectedMissing),
            modifier = Modifier.fillMaxWidth().testTag("guide-download"),
        ) { Text("下载选中的模型") }
        OutlinedButton(onClick = onNext, modifier = Modifier.fillMaxWidth()) {
            Text(if (started) "继续下一步" else "以后再说")
        }
    }
    if (confirmMetered) {
        AlertDialog(
            onDismissRequest = { confirmMetered = false },
            title = { Text("用移动数据下载？") },
            text = { Text("现在用的是移动数据，下载会消耗流量。确认继续下载吗？") },
            confirmButton = {
                TextButton(onClick = { confirmMetered = false; startDownloads() }) { Text("继续下载") }
            },
            dismissButton = {
                TextButton(onClick = { confirmMetered = false }) { Text("先不下载") }
            },
        )
    }
}
