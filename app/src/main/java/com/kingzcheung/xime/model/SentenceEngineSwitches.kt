package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SpellingDebounce
import com.kingzcheung.xime.util.FileLogger
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 新整句引擎 / 长句第二意见两个开关的切换装卸（设置页开关走这里，不直接写偏好再装卸）：
 * - 快切防抖串行：300ms 内连点只执行最后一次，执行中的装卸不被打断、后一次排队等它完成
 *   （单线程调度器 + [SpellingDebounce] 只留最新请求）；
 * - 与部署互斥：装卸全程持 [RimeConfigHelper.deploymentLock]，部署编译期间不换模型文件，
 *   装卸期间部署等着；装卸本身另有 CandidateModelAssets 的装卸锁与部署时准备模型串行；
 * - 装卸失败回滚开关：偏好和开关标记恢复到切换前并重新装卸，[Outcome.message] 明说，
 *   不留「开关开着、模型没装上」或「开关关了、残留还在生效」的状态。
 * 被后一次切换合并掉的请求不回调（界面状态已经是最后一次的样子）；真正执行的那次才回调，
 * 回调在后台线程，界面收到后切回主线程刷新开关和提示。
 */
object SentenceEngineSwitches {
    /** [applied] 为 false 时两个开关值是回滚后的值，界面照它刷新并显示 [message]。 */
    data class Outcome(
        val sentenceEngineV11: Boolean,
        val secondOpinion: Boolean,
        val applied: Boolean,
        val message: String?,
    )

    private data class Request(
        val context: Context,
        val sentenceEngineV11: Boolean,
        val secondOpinion: Boolean,
        val generation: Long,
        val onDone: (Outcome) -> Unit,
    )

    /** 请求代号：快切时旧操作的结果丢弃，只认最后一次（5.6）。 */
    private val generations = java.util.concurrent.atomic.AtomicLong(0L)
    internal fun isCurrent(generation: Long): Boolean = generation == generations.get()

    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "sentence-engine-switches").apply { isDaemon = true }
    }
    private val debounce = SpellingDebounce<Request>(
        delayMs = 300L,
        schedule = { delayMs, task -> executor.schedule(task, delayMs, TimeUnit.MILLISECONDS) },
        run = { request ->
            val outcome = applyNow(request.context, request.sentenceEngineV11, request.secondOpinion)
            // 执行期间又来了新请求：这次结果已过期，丢弃不回调，界面以最后一次为准。
            if (!isCurrent(request.generation)) return@SpellingDebounce
            runCatching { request.onDone(outcome) }
                .onFailure { FileLogger.w("SentenceSwitches", "开关切换结果回调失败：${it.message}") }
        },
        onFailure = { FileLogger.e("SentenceSwitches", "开关切换装卸失败", it) },
    )

    /** 请求切换到 ([sentenceEngineV11], [secondOpinion])；连点只执行最后一次。 */
    fun request(context: Context, sentenceEngineV11: Boolean, secondOpinion: Boolean, onDone: (Outcome) -> Unit) {
        debounce.request(Request(context.applicationContext, sentenceEngineV11, secondOpinion,
            generations.incrementAndGet(), onDone))
    }

    /** 同步执行一次切换（防抖到点后调用；单测直接调）。 */
    internal fun applyNow(context: Context, sentenceEngineV11: Boolean, secondOpinion: Boolean): Outcome =
        synchronized(RimeConfigHelper.deploymentLock) {
            val previousV11 = SettingsPreferences.sentenceEngineV11(context)
            val previousSecond = SettingsPreferences.secondOpinionEnabled(context)
            SettingsPreferences.setSentenceEngineV11(context, sentenceEngineV11)
            SettingsPreferences.setSecondOpinionEnabled(context, secondOpinion)
            val ok = runCatching { CandidateModelAssets.installAvailable(context) }
                .onFailure { FileLogger.w("SentenceSwitches", "开关切换装卸出错：${it.message}") }
                .getOrDefault(false)
            if (ok) {
                ModelManager.notifyInstalledModelsChanged()
                SentenceModelGuarantee.ensure(context)
                return@synchronized Outcome(sentenceEngineV11, secondOpinion, applied = true, message = null)
            }
            // 装卸没到位：开关回滚到切换前并按旧开关重新装卸，标记随 installAvailable 同步。
            SettingsPreferences.setSentenceEngineV11(context, previousV11)
            SettingsPreferences.setSecondOpinionEnabled(context, previousSecond)
            val rolledBack = runCatching { CandidateModelAssets.installAvailable(context) }
                .getOrDefault(false)
            ModelManager.notifyInstalledModelsChanged()
            SentenceModelGuarantee.ensure(context)
            Outcome(previousV11, previousSecond, applied = false, message = if (rolledBack)
                "模型装卸失败，开关已恢复到切换前。请确认模型已下载完整后再试。"
            else
                "模型装卸失败，开关已恢复到切换前，但模型文件可能没恢复到位，请在模型中心检查整句模型。")
        }
}
