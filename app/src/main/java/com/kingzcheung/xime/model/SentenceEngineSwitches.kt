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
 * 被后一次开关切换合并掉的开关请求不回调（界面状态已经是最后一次的样子）；真正执行的那次才回调，
 * 回调在后台线程，界面收到后切回主线程刷新开关和提示。切档请求不进开关防抖、单独排队保住，
 * 每次都执行、每次都回调，不被后来的开关操作合并覆盖（界面不用定时兜底解灰）。
 */
object SentenceEngineSwitches {
    /**
     * [applied] 为 false 时两个开关值是回滚后的值，界面照它刷新并显示 [message]。
     * [missingModelId] 非空：开关开着但对应模型还没下载，界面要引导去下载这一档
     * （跳模型详情页），不能只开开关没模型干等（boss 2027-01-01 截图问的正是这个）。
     */
    data class Outcome(
        val sentenceEngineV11: Boolean,
        val secondOpinion: Boolean,
        val applied: Boolean,
        val message: String?,
        val missingModelId: String? = null,
    )

    /**
     * 开关开着却没模型时该引导下载哪一档：新引擎一档 v11 都没有先下推荐均衡档；
     * v11 有了、第二意见开着却没下第二意见模型，引导下第二意见。都有模型或开关关着返回 null。
     */
    internal fun missingDownloadTarget(
        sentenceEngineV11: Boolean, secondOpinion: Boolean,
        v11Present: Boolean, secondOpinionPresent: Boolean,
    ): String? = when {
        sentenceEngineV11 && !v11Present -> CandidateModelCatalog.NGRAM_V11_SMALL
        sentenceEngineV11 && secondOpinion && !secondOpinionPresent -> CandidateModelCatalog.SECOND_OPINION
        else -> null
    }

    /** 同上，按手机上实际文件判定（存档或 rime/ 都算有，只看大小）。 */
    fun missingDownloadTarget(context: Context, sentenceEngineV11: Boolean, secondOpinion: Boolean): String? =
        missingDownloadTarget(
            sentenceEngineV11, secondOpinion,
            v11Present = !sentenceEngineV11 ||
                CandidateModelAssets.hasSentenceModelFiles(context, sentenceEngineV11 = true),
            secondOpinionPresent = CandidateModelAssets.hasSecondOpinionFiles(context),
        )

    private data class Request(
        val context: Context,
        val sentenceEngineV11: Boolean,
        val secondOpinion: Boolean,
        val generation: Long,
        val onDone: (Outcome) -> Unit,
        /** 非空 = 切到这一档整句模型（2.0.68「使用这一档」），开关值由档位所属代决定。 */
        val tierId: String? = null,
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
            // 执行期间又来了新开关请求：这次结果已过期，丢弃不回调，界面以最后一次为准。
            // 切档不占这个代号，开关回调不会被切档顶掉、切档也不会被开关顶掉。
            if (!isCurrent(request.generation)) return@SpellingDebounce
            runCatching { request.onDone(outcome) }
                .onFailure { FileLogger.w("SentenceSwitches", "开关切换结果回调失败：${it.message}") }
        },
        onFailure = { FileLogger.e("SentenceSwitches", "开关切换装卸失败", it) },
    )

    /**
     * 切档单独排队：与开关共用单线程执行器串行装卸，但不合并、不丢弃——
     * 每个请求停手 300ms 后按来序执行并回调，界面置灰只等真回调，不靠定时兜底。
     */
    private val tierQueue = ArrayDeque<Request>()
    private var tierScheduled = false

    private fun enqueueTier(request: Request) {
        synchronized(tierQueue) {
            tierQueue.addLast(request)
            if (tierScheduled) return
            tierScheduled = true
        }
        executor.schedule({ drainTierQueue() }, 300L, TimeUnit.MILLISECONDS)
    }

    private fun drainTierQueue() {
        while (true) {
            val request = synchronized(tierQueue) {
                val next = tierQueue.removeFirstOrNull()
                if (next == null) tierScheduled = false
                next
            } ?: return
            val outcome = runCatching { switchTierNow(request.context, request.tierId!!) }
                .onFailure { FileLogger.e("SentenceSwitches", "切档装卸失败", it) }
                .getOrElse {
                    Outcome(SettingsPreferences.sentenceEngineV11(request.context),
                        SettingsPreferences.secondOpinionEnabled(request.context),
                        applied = false, message = "切换失败，请在模型中心检查整句模型后再试。")
                }
            runCatching { request.onDone(outcome) }
                .onFailure { FileLogger.w("SentenceSwitches", "切档结果回调失败：${it.message}") }
        }
    }

    /** 请求切换到 ([sentenceEngineV11], [secondOpinion])；连点只执行最后一次。 */
    fun request(context: Context, sentenceEngineV11: Boolean, secondOpinion: Boolean, onDone: (Outcome) -> Unit) {
        debounce.request(Request(context.applicationContext, sentenceEngineV11, secondOpinion,
            generations.incrementAndGet(), onDone))
    }

    /**
     * 请求切到已下载的整句档位 [tierId] 并生效（2.0.68 模型列表/详情/已安装列表的「使用这一档」）：
     * 与开关切换同一串行域（防抖、部署锁、装卸锁），不重新下载已下档；
     * 切到另一代的档时新整句引擎开关随之开/关，第二意见开关不动。
     */
    fun switchToTier(context: Context, tierId: String, onDone: (Outcome) -> Unit) {
        enqueueTier(Request(context.applicationContext,
            sentenceEngineV11 = SettingsPreferences.sentenceEngineV11(context),
            secondOpinion = SettingsPreferences.secondOpinionEnabled(context),
            generation = 0L, onDone, tierId = tierId))
    }

    /** 同步切到 [tierId] 一档（防抖到点后调用；单测直接调）。装卸失败回滚开关和选定档。 */
    internal fun switchTierNow(context: Context, tierId: String): Outcome =
        synchronized(RimeConfigHelper.deploymentLock) {
            val previousV11 = SettingsPreferences.sentenceEngineV11(context)
            val previousSecond = SettingsPreferences.secondOpinionEnabled(context)
            val targetV11 = SentenceTierSwitch.targetEngineV11(tierId)
                ?: return@synchronized Outcome(previousV11, previousSecond, applied = false,
                    message = "这一项不是整句模型，不能切换。")
            val model = ModelManager.getModel(tierId)
            val name = model?.name ?: tierId
            // 没下载完整不给切（界面只对已下载档给切换键，这里再挡一道）：不触发下载、不动开关。
            val downloaded = model != null && model.versions.any { version ->
                hasDownloadedModelFiles(ModelStorage.getModelDir(context, tierId), version)
            }
            if (!downloaded) return@synchronized Outcome(previousV11, previousSecond, applied = false,
                message = "「$name」还没下载完整，先下载这一档再切换。")
            if (previousV11 == targetV11 && CandidateModelAssets.activeSentenceTierId(context) == tierId) {
                SettingsPreferences.setPreferredSentenceTier(context, targetV11, tierId)
                return@synchronized Outcome(previousV11, previousSecond, applied = true,
                    message = "正在用「$name」这一档。")
            }
            val previousPreferred = SettingsPreferences.preferredSentenceTier(context, targetV11)
            SettingsPreferences.setSentenceEngineV11(context, targetV11)
            SettingsPreferences.setPreferredSentenceTier(context, targetV11, tierId)
            val ok = runCatching { CandidateModelAssets.installAvailable(context) }
                .onFailure { FileLogger.w("SentenceSwitches", "切档装卸出错：${it.message}") }
                .getOrDefault(false)
            // 装卸报成功还要核对 rime/ 里真的是这一档，不假报已切换。
            if (ok && CandidateModelAssets.activeSentenceTierId(context) == tierId) {
                ModelManager.notifyInstalledModelsChanged()
                SentenceModelGuarantee.ensure(context)
                return@synchronized Outcome(targetV11, previousSecond, applied = true,
                    message = "已切换到「$name」，正在用这一档。")
            }
            // 没切到位：开关和选定档恢复到切换前并按旧状态重新装卸，不留半切换状态。
            SettingsPreferences.setSentenceEngineV11(context, previousV11)
            SettingsPreferences.setPreferredSentenceTier(context, targetV11, previousPreferred)
            val rolledBack = runCatching { CandidateModelAssets.installAvailable(context) }
                .getOrDefault(false)
            ModelManager.notifyInstalledModelsChanged()
            SentenceModelGuarantee.ensure(context)
            Outcome(previousV11, previousSecond, applied = false, message = if (rolledBack)
                "切换到「$name」失败，已恢复到切换前。请确认这一档已下载完整后再试。"
            else
                "切换到「$name」失败，已恢复到切换前，但模型文件可能没恢复到位，请在模型中心检查整句模型。")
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
                // 开关打开但模型没下载：装卸本身算成功（没东西可装），但不能干等——
                // 报出缺哪一档，界面跳模型详情页引导下载，开关保持打开、下完自动生效。
                val missing = missingDownloadTarget(context, sentenceEngineV11, secondOpinion)
                return@synchronized Outcome(sentenceEngineV11, secondOpinion, applied = true,
                    message = when (missing) {
                        CandidateModelCatalog.NGRAM_V11_SMALL ->
                            "新整句引擎已打开，但还没下载新引擎整句模型。去下载一档（推荐均衡档），下完自动生效。"
                        CandidateModelCatalog.SECOND_OPINION ->
                            "长句第二意见已打开，但还没下载第二意见模型。去下载，下完自动生效。"
                        else -> null
                    },
                    missingModelId = missing)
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
