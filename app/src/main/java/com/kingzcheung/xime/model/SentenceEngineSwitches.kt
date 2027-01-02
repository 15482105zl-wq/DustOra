package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 新整句引擎 / 长句第二意见两个开关的切换装卸（设置页开关走这里，不直接写偏好再装卸）：
 * - 切档和开关同一个带序号队列（条 7）：300ms 内连点只执行最后一次点击，
 *   被盖掉的回调 applied=false 不报成功；执行中的装卸不被打断、后一次排队等它完成；
 * - 与部署互斥：装卸全程持 [RimeConfigHelper.deploymentLock]，部署编译期间不换模型文件，
 *   装卸期间部署等着；装卸本身另有 CandidateModelAssets 的装卸锁与部署时准备模型串行；
 * - 装卸失败回滚开关：偏好和开关标记恢复到切换前并重新装卸，[Outcome.message] 明说，
 *   不留「开关开着、模型没装上」或「开关关了、残留还在生效」的状态。
 * 被盖掉的请求也回调（applied=false、message=null），界面置灰不用定时兜底解灰；
 * 回调在后台线程，界面收到后切回主线程刷新开关和提示。卸载时 [cancelPending]
 * 取消待办（条 8），不许待办把开关顶回打开。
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

    /**
     * 切档和开关走同一个带序号的队列（2.0.70 条 7）：每次点击序号加一，300ms 防抖内
     * 只执行最后一次点击；被盖掉的请求（还没执行的、执行中被新点击盖掉的）回调
     * applied=false、message=null，不许报成功。以前切档单独排队，开关点完切档又执行，
     * 最后生效的不是最后一次点击。
     */
    private val generations = java.util.concurrent.atomic.AtomicLong(0L)
    internal fun isCurrent(generation: Long): Boolean = generation == generations.get()

    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "sentence-engine-switches").apply { isDaemon = true }
    }
    private val queueLock = Any()
    private var pending: Request? = null
    private var pendingFuture: java.util.concurrent.ScheduledFuture<*>? = null

    /** 分配代号和入队同一把锁（2.0.71 条 6）：以前代号在锁外分配，两次点击能乱序入队、
     * 卸载取消夹在分配和入队之间时请求还能在取消后入队，300ms 后把开关顶回打开。 */
    private fun submit(build: (Long) -> Request) {
        val superseded: Request?
        synchronized(queueLock) {
            val request = build(generations.incrementAndGet())
            superseded = pending
            pending = request
            pendingFuture?.cancel(false)
            pendingFuture = executor.schedule({ fire(request.generation) }, 300L, TimeUnit.MILLISECONDS)
        }
        superseded?.let { callbackSuperseded(it) }
    }

    private fun fire(generation: Long) {
        val request = synchronized(queueLock) {
            val taken = pending?.takeIf { it.generation == generation } ?: return
            pending = null
            pendingFuture = null
            taken
        }
        val outcome = runCatching {
            // 进部署锁后复查代号（条 6）：等锁期间卸载取消了待办，这次就不许再执行，
            // 不然卸载收尾关掉的开关又被顶回打开。复查和执行在同一把部署锁内。
            synchronized(RimeConfigHelper.deploymentLock) {
                if (!isCurrent(request.generation)) {
                    Outcome(SettingsPreferences.sentenceEngineV11(request.context),
                        SettingsPreferences.secondOpinionEnabled(request.context),
                        applied = false, message = null)
                } else if (request.tierId != null) switchTierNow(request.context, request.tierId)
                else applyNow(request.context, request.sentenceEngineV11, request.secondOpinion)
            }
        }.onFailure { FileLogger.e("SentenceSwitches", "开关/切档装卸失败", it) }
            .getOrElse {
                Outcome(SettingsPreferences.sentenceEngineV11(request.context),
                    SettingsPreferences.secondOpinionEnabled(request.context),
                    applied = false, message = "切换失败，请在模型中心检查整句模型后再试。")
            }
        // 执行期间又来了新点击：这次已被盖掉，回调不许报成功，界面以最后一次为准。
        val reported = if (isCurrent(request.generation)) outcome
            else outcome.copy(applied = false, message = null, missingModelId = null)
        runCatching { request.onDone(reported) }
            .onFailure { FileLogger.w("SentenceSwitches", "开关/切档结果回调失败：${it.message}") }
    }

    private fun callbackSuperseded(request: Request) {
        val intendedV11 = request.tierId?.let { SentenceTierSwitch.targetEngineV11(it) }
            ?: request.sentenceEngineV11
        runCatching {
            request.onDone(Outcome(intendedV11, request.secondOpinion, applied = false, message = null))
        }.onFailure { FileLogger.w("SentenceSwitches", "被覆盖请求回调失败：${it.message}") }
    }

    /**
     * 卸载时取消待执行的开关/切档请求（条 8）：待办作废并回调 applied=false，
     * 执行中的那次序号也作废、回调不报成功，不许 300ms 内又把开关顶回打开。
     */
    fun cancelPending() {
        // 代号作废和清待办同一把锁（条 6），和分配代号/入队互斥，不留夹缝。
        val superseded = synchronized(queueLock) {
            generations.incrementAndGet()
            val taken = pending
            pending = null
            pendingFuture?.cancel(false)
            pendingFuture = null
            taken
        }
        superseded?.let { callbackSuperseded(it) }
    }

    /** 请求切换到 ([sentenceEngineV11], [secondOpinion])；与切档同一队列，最后一次点击为准。 */
    fun request(context: Context, sentenceEngineV11: Boolean, secondOpinion: Boolean, onDone: (Outcome) -> Unit) {
        submit { generation -> Request(context.applicationContext, sentenceEngineV11, secondOpinion,
            generation, onDone) }
    }

    /**
     * 请求切到已下载的整句档位 [tierId] 并生效（2.0.68 模型列表/详情/已安装列表的「使用这一档」）：
     * 与开关切换同一带序号队列（条 7），不重新下载已下档；
     * 切到另一代的档时新整句引擎开关随之开/关，第二意见开关不动。
     */
    fun switchToTier(context: Context, tierId: String, onDone: (Outcome) -> Unit) {
        submit { generation -> Request(context.applicationContext,
            sentenceEngineV11 = SettingsPreferences.sentenceEngineV11(context),
            secondOpinion = SettingsPreferences.secondOpinionEnabled(context),
            generation = generation, onDone, tierId = tierId) }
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
                // 用户亲手切档拨动了新引擎开关，清它的待开回（2.0.72 条 3）；
                // 手动打开新引擎时调一次开回（条 6）：只剩第二意见待办、模型在就开回。
                if (targetV11 != previousV11) MissingModels.userToggledSwitch(context, MissingModels.Kind.NEW_ENGINE)
                val reopenFailure = if (targetV11)
                    runCatching { MissingModels.reopenRecordedSwitchesIfReady(context) }
                        .onFailure { FileLogger.w("SentenceSwitches", "开回第二意见出错：${it.message}") }
                        .getOrElse { "长句第二意见开关没能开回，请在设置里手动打开" } else null
                ModelManager.notifyInstalledModelsChanged()
                SentenceModelGuarantee.ensure(context)
                return@synchronized Outcome(targetV11,
                    SettingsPreferences.secondOpinionEnabled(context), applied = true,
                    message = listOfNotNull("已切换到「$name」，正在用这一档。", reopenFailure)
                        .joinToString(" "))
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
                // 用户自己拨过的开关清待开回（2.0.72 条 3），没拨的那个待办留着；
                // 手动打开新引擎时调一次开回（条 6）：只剩第二意见待办、模型在就开回。
                if (sentenceEngineV11 != previousV11)
                    MissingModels.userToggledSwitch(context, MissingModels.Kind.NEW_ENGINE)
                if (secondOpinion != previousSecond)
                    MissingModels.userToggledSwitch(context, MissingModels.Kind.SECOND_OPINION)
                val reopenFailure = if (sentenceEngineV11)
                    runCatching { MissingModels.reopenRecordedSwitchesIfReady(context) }
                        .onFailure { FileLogger.w("SentenceSwitches", "开回第二意见出错：${it.message}") }
                        .getOrElse { "长句第二意见开关没能开回，请在设置里手动打开" } else null
                ModelManager.notifyInstalledModelsChanged()
                SentenceModelGuarantee.ensure(context)
                // 开关打开但模型没下载：装卸本身算成功（没东西可装），但不能干等——
                // 报出缺哪一档，界面跳模型详情页引导下载，开关保持打开、下完自动生效。
                val secondNow = SettingsPreferences.secondOpinionEnabled(context)
                val missing = missingDownloadTarget(context, sentenceEngineV11, secondNow)
                return@synchronized Outcome(sentenceEngineV11, secondNow, applied = true,
                    message = reopenFailure ?: when (missing) {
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
