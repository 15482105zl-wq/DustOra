package com.kingzcheung.xime.plugin

import android.content.Context
import com.kingzcheung.xime.model.BuiltinModelCatalog
import com.kingzcheung.xime.model.ModelDownloadState
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.plugin.core.lua.LocalLlmHostApi
import com.kingzcheung.xime.plugin.core.lua.LocalLlmStatus
import com.kingzcheung.xime.service.InferenceClient
import com.kingzcheung.xime.service.RewriteLimits
import com.kingzcheung.xime.update.AppUpdater
import java.io.File

/** host.llm：智能整理同一个本地 Qwen3-0.6B，AI 改写六动作共用，不填 API 也能用。 */
class LocalLlmHostApiImpl(context: Context) : LocalLlmHostApi {
    private val app = context.applicationContext
    private val client by lazy { InferenceClient(app) }

    override fun status(): LocalLlmStatus {
        val model = ModelManager.getModel(BuiltinModelCatalog.TIDY_MODEL)
            ?: return LocalLlmStatus(LocalLlmHostApi.STATE_UNSUPPORTED)
        val sizeMb = ((model.files.sumOf { it.sizeBytes } + 512 * 1024) / (1024 * 1024)).toInt()
        // 计费网络判断复用 AppUpdater 那份（NET_CAPABILITY_NOT_METERED）：
        // 面板据此在移动数据下先确认再下载约 379 MB，Wi-Fi 一键下。
        val metered = AppUpdater.isMeteredNetwork(app)
        if (ModelManager.isModelDownloaded(app, model))
            return LocalLlmStatus(LocalLlmHostApi.STATE_READY, sizeMb = sizeMb, metered = metered)
        val downloading = ModelManager.downloadStates.value[model.id] as? ModelDownloadState.Downloading
        return if (downloading != null) LocalLlmStatus(
            LocalLlmHostApi.STATE_DOWNLOADING,
            (downloading.progress.coerceIn(0f, 1f) * 100).toInt(), sizeMb, metered)
        else LocalLlmStatus(LocalLlmHostApi.STATE_MISSING, sizeMb = sizeMb, metered = metered)
    }

    override fun download(): String? {
        val model = ModelManager.getModel(BuiltinModelCatalog.TIDY_MODEL)
            ?: return "找不到本地模型"
        if (!ModelManager.isModelDownloaded(app, model))
            ModelManager.downloadModelInBackground(app, model)
        return null
    }

    override fun rewrite(instruction: String, text: String, timeoutMs: Long): Pair<String?, String?> {
        val dir = ModelManager.getModelStorageDir(app, BuiltinModelCatalog.TIDY_MODEL)
            ?: return null to "本地模型还没下载"
        val path = File(dir, BuiltinModelCatalog.TIDY_MODEL_FILE).absolutePath
        if (!File(path).isFile) return null to "本地模型还没下载"
        val out = client.rewriteTextBlocking(path, instruction, text, timeoutMs)
        // 引擎超限经 AIDL 带标记回固定错误码：原样以同一常量交给插件判断，
        // 说明文案由插件显示，不拿中文文案当协议比对。
        RewriteLimits.parseError(out)?.let {
            return null to if (it == RewriteLimits.TOO_LONG_CODE) LocalLlmHostApi.ERROR_TOO_LONG else it
        }
        return if (out.isNullOrBlank()) null to "本地模型没有结果，再试一次" else out to null
    }
}
