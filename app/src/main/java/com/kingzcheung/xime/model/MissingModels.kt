package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.util.FileLogger

/**
 * 缺哪些模型（2.0.69 条 10/11/13 共用一份判定）：键盘上方一行短提示、设置首页每缺一个一行、
 * 导入备份后列清单，都读这里，不各算各的。
 *
 * 算「缺」的口径：
 * - 整句：生效组一档都没有。开关开着缺的是新引擎模型（推荐均衡档）；开关关着、轻量版缺的是
 *   现行整句模型（小档，Wi-Fi 下本来就会自动下载，提示只是让用户看得见、点得进）。
 *   完整版安装包自带现行整句模型，不算缺。
 * - 长句第二意见：新整句引擎开着、第二意见开关开着、模型没下载才算缺（2.0.70 条 12：
 *   新引擎关着时第二意见不起作用，不催下载；开关留着，打开新引擎时再提醒）。
 * - 语音：一个语音识别模型都没下载才算缺，推荐下 X-ASR（与语音页推荐一致）；
 *   下过任意一款（Paraformer/SenseVoice/X-ASR/Zipformer）就不算缺。
 * - 待下载清单（条 10）：导入备份后点「以后再说」的缺失项记下来，开关被对账关掉后
 *   首页和键盘仍继续提醒，直到真下载好才清掉，不因为开关关了提醒就消失。
 */
object MissingModels {
    enum class Kind { SENTENCE, NEW_ENGINE, SECOND_OPINION, VOICE }

    /** [shortText] 键盘上方一行短话（一行放得下、不盖按键）；[title] 首页/备份清单一行标题。 */
    data class Missing(val kind: Kind, val modelId: String, val title: String, val shortText: String)

    /** 语音识别模型全集：下过任意一款就不算缺语音模型。 */
    val VOICE_MODEL_IDS = listOf(
        SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.XASR,
        SpeechModelCatalog.ZIPFORMER, SpeechModelCatalog.ZIPFORMER_JA_INT8, SpeechModelCatalog.ZIPFORMER_JA,
    )

    private fun missingOf(kind: Kind): Missing = when (kind) {
        Kind.NEW_ENGINE -> Missing(kind, CandidateModelCatalog.NGRAM_V11_SMALL,
            "缺新引擎整句模型", "缺新引擎模型，点这里下载")
        Kind.SENTENCE -> Missing(kind, CandidateModelCatalog.NGRAM_LITE,
            "缺整句模型", "缺整句模型，点这里下载")
        Kind.SECOND_OPINION -> Missing(kind, CandidateModelCatalog.SECOND_OPINION,
            "缺第二意见模型", "缺第二意见模型，点这里下载")
        Kind.VOICE -> Missing(kind, SpeechModelCatalog.XASR,
            "缺语音模型", "缺语音模型，点这里下载")
    }

    internal fun missing(
        sentencePresent: Boolean, sentenceEngineV11: Boolean, v11Present: Boolean,
        secondOpinion: Boolean, secondOpinionPresent: Boolean,
        voicePresent: Boolean, bundledModels: Boolean,
    ): List<Missing> = buildList {
        if (sentenceEngineV11 && !v11Present) add(missingOf(Kind.NEW_ENGINE))
        else if (!sentenceEngineV11 && !bundledModels && !sentencePresent) add(missingOf(Kind.SENTENCE))
        // 条 12：新整句引擎关着时不催第二意见模型。
        if (sentenceEngineV11 && secondOpinion && !secondOpinionPresent) add(missingOf(Kind.SECOND_OPINION))
        if (!voicePresent) add(missingOf(Kind.VOICE))
    }

    /** 待下载项现在是不是真还缺（开关关了也算，条 10）；下好了返回 false 并从清单清掉。
     * 第二意见只看模型在不在（2.0.72 条 6）：新引擎关了只是现在不催，
     * 不许把待下载项从清单删掉——以后打开新引擎还要提醒、开回。 */
    internal fun pendingStillMissing(
        kind: Kind, sentencePresent: Boolean, v11Present: Boolean,
        secondOpinionPresent: Boolean, voicePresent: Boolean, bundledModels: Boolean,
    ): Boolean = when (kind) {
        Kind.NEW_ENGINE -> !v11Present
        Kind.SENTENCE -> !bundledModels && !sentencePresent
        Kind.SECOND_OPINION -> !secondOpinionPresent
        Kind.VOICE -> !voicePresent
    }

    /** 待下载项现在要不要提醒（条 6 与删除分开）：第二意见在新引擎关着、又没有
     * 「下好新引擎就开回」的待办时不催，但清单里留着；其余缺了就提醒。 */
    internal fun pendingShouldRemind(
        kind: Kind, sentenceEngineV11: Boolean, reopenV11Pending: Boolean,
    ): Boolean = kind != Kind.SECOND_OPINION || sentenceEngineV11 || reopenV11Pending

    private const val KEY_PENDING = "missing_models_pending"
    /** 对账时被关掉、模型下好要开回的开关（2.0.71 条 3）：只记真关掉的，没关的不记、
     * 下好也不替用户打开。值是 Kind 名（NEW_ENGINE / SECOND_OPINION）。 */
    private const val KEY_PENDING_SWITCHES = "missing_models_pending_switches"

    /** 记下待下载清单（条 10）：和已有的合并，不重复。 */
    fun recordPending(context: Context, missing: List<Missing>) {
        if (missing.isEmpty()) return
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val merged = (prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty() +
            missing.map { it.kind.name }).toSet()
        prefs.edit().putStringSet(KEY_PENDING, merged).commit()
    }

    internal fun pendingKinds(context: Context): List<Kind> =
        SettingsPreferences.getPrefsPublic(context).getStringSet(KEY_PENDING, emptySet()).orEmpty()
            .mapNotNull { name -> Kind.entries.firstOrNull { it.name == name } }
            .sortedBy { it.ordinal }

    internal fun recordPendingSwitches(context: Context, kinds: Collection<Kind>) {
        val switches = kinds.filter { it == Kind.NEW_ENGINE || it == Kind.SECOND_OPINION }
        if (switches.isEmpty()) return
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val merged = (prefs.getStringSet(KEY_PENDING_SWITCHES, emptySet()).orEmpty() +
            switches.map { it.name }).toSet()
        prefs.edit().putStringSet(KEY_PENDING_SWITCHES, merged).commit()
    }

    internal fun pendingSwitches(context: Context): Set<Kind> =
        SettingsPreferences.getPrefsPublic(context).getStringSet(KEY_PENDING_SWITCHES, emptySet()).orEmpty()
            .mapNotNull { name -> Kind.entries.firstOrNull { it.name == name } }.toSet()

    internal fun clearPendingSwitches(context: Context, kinds: Collection<Kind>) {
        if (kinds.isEmpty()) return
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val left = prefs.getStringSet(KEY_PENDING_SWITCHES, emptySet()).orEmpty() - kinds.map { it.name }.toSet()
        prefs.edit().putStringSet(KEY_PENDING_SWITCHES, left).commit()
    }

    /** 用户自己拨过某个开关（2.0.72 条 3）：清掉它的待开回记录，
     * 以后下别的模型不许又替他打开。待下载清单不动，模型缺了照常提醒。 */
    fun userToggledSwitch(context: Context, kind: Kind) = clearPendingSwitches(context, listOf(kind))

    /** 清掉两项待办（待下载清单 + 待开回开关）：每次恢复备份对账先清旧的（条 4）。 */
    internal fun clearAllPending(context: Context) {
        SettingsPreferences.getPrefsPublic(context).edit()
            .remove(KEY_PENDING).remove(KEY_PENDING_SWITCHES).commit()
    }

    private fun clearPending(context: Context, kinds: Collection<Kind>) {
        if (kinds.isEmpty()) return
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val left = prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty() - kinds.map { it.name }.toSet()
        prefs.edit().putStringSet(KEY_PENDING, left).commit()
    }

    /** 按手机上实际文件判定（只看大小、不算哈希，主线程可调）；待下载清单里的继续提醒（条 10）。 */
    fun missing(context: Context): List<Missing> {
        val sentencePresent = CandidateModelAssets.hasSentenceModelFiles(context, sentenceEngineV11 = false)
        val v11 = SettingsPreferences.sentenceEngineV11(context)
        val v11Present = CandidateModelAssets.hasSentenceModelFiles(context, sentenceEngineV11 = true)
        val secondPresent = CandidateModelAssets.hasSecondOpinionFiles(context)
        val voicePresent = VOICE_MODEL_IDS.any { ModelManager.isModelDownloaded(context, it) }
        val bundled = com.kingzcheung.xime.BuildConfig.BUNDLED_MODELS
        val current = missing(
            sentencePresent = sentencePresent,
            sentenceEngineV11 = v11,
            v11Present = v11Present,
            secondOpinion = SettingsPreferences.secondOpinionEnabled(context),
            secondOpinionPresent = secondPresent,
            voicePresent = voicePresent,
            bundledModels = bundled,
        )
        val pending = pendingKinds(context)
        if (pending.isEmpty()) return current
        val reopenPending = pendingSwitches(context)
        val stillMissing = pending.filter {
            pendingStillMissing(it, sentencePresent, v11Present, secondPresent, voicePresent, bundled)
        }
        // 已经下好的待下载项清掉，不再提醒；没下好的留着，哪怕现在不催（条 6）。
        clearPending(context, pending - stillMissing.toSet())
        val extra = stillMissing
            .filter { kind -> current.none { it.kind == kind } }
            .filter { pendingShouldRemind(it, v11, Kind.NEW_ENGINE in reopenPending) }
            .map { missingOf(it) }
        return (current + extra).sortedBy { it.kind.ordinal }
    }

    /**
     * 导入备份后开关对账（条 13）：开关开着但对应模型不在的先关掉，下好再打开，
     * 不留「开关开着、模型没有」的干等状态。返回 (关新引擎, 关第二意见)。
     * 新引擎关着时第二意见开关不动（条 12：不催、也不替用户关）。
     */
    internal fun switchesToTurnOff(
        sentenceEngineV11: Boolean, v11Present: Boolean,
        secondOpinion: Boolean, secondOpinionPresent: Boolean,
    ): Pair<Boolean, Boolean> = Pair(
        sentenceEngineV11 && !v11Present,
        sentenceEngineV11 && secondOpinion && !secondOpinionPresent,
    )

    /**
     * 对账结果（条 11/13）：[missing] 缺什么全列出；[turnedOffV11]/[turnedOffSecond]
     * 只在开关真关掉并装卸到位时才为 true，弹窗文案按它写，不假报已关；
     * 装卸/落盘失败进 [failure] 明说，不吞掉。
     */
    data class ReconcileResult(
        val missing: List<Missing>,
        val turnedOffV11: Boolean = false,
        val turnedOffSecond: Boolean = false,
        val failure: String? = null,
    )

    /**
     * 导入备份成功后调用（条 9：下沉到 BackupManager.importBackup，本地和网盘两条路共用）：
     * 先把缺模型的开关关掉（commit 落盘）并装卸到位，记下待下载清单，再返回结果给界面弹窗
     * （现在下载 / 以后再说）。清单按关开关之前的状态算，用户看得到原来缺的是哪个。
     */
    fun reconcileAfterBackupImport(context: Context): ReconcileResult {
        // 每次对账先清掉旧的两项待办再按本次结果记（2.0.72 条 4）：以前没关开关
        // 直接返回，旧待办还在，下次下好模型会把早就过期的开关开回。
        // 两项待办是本机状态，不随备份导出/导入（BackupManager.DEVICE_STATE_KEYS）。
        clearAllPending(context)
        val before = missing(context)
        val (turnOffV11, turnOffSecond) = switchesToTurnOff(
            sentenceEngineV11 = SettingsPreferences.sentenceEngineV11(context),
            v11Present = CandidateModelAssets.hasSentenceModelFiles(context, sentenceEngineV11 = true),
            secondOpinion = SettingsPreferences.secondOpinionEnabled(context),
            secondOpinionPresent = CandidateModelAssets.hasSecondOpinionFiles(context),
        )
        // 没关任何开关不写待下载清单（2.0.71 条 3）：开关本就关着缺的模型不靠待办提醒，
        // 首页/键盘按当前开关状态算缺什么就够了，写了清单反而关了开关还一直催。
        if (!turnOffV11 && !turnOffSecond) return ReconcileResult(before)
        var failure: String? = null
        val v11Committed = !turnOffV11 || SettingsPreferences.setSentenceEngineV11(context, false)
        val secondCommitted = !turnOffSecond || SettingsPreferences.setSecondOpinionEnabled(context, false)
        if (!v11Committed || !secondCommitted) {
            failure = "开关关闭没能保存，请在设置里手动确认新整句引擎和长句第二意见开关"
            FileLogger.w("MissingModels", "对账关开关落盘失败 v11=$v11Committed second=$secondCommitted")
        }
        // 装卸失败不吞（条 13）：明说未到位，标记同步再试一次，结果也查。
        val installed = runCatching { CandidateModelAssets.installAvailable(context) }
            .onFailure { FileLogger.w("MissingModels", "对账装卸出错：${it.message}") }
            .getOrDefault(false)
        if (!installed) {
            val markersOk = runCatching { CandidateModelAssets.syncSwitchMarkers(context) }
                .getOrDefault(false)
            failure = listOfNotNull(failure,
                "模型装卸未到位" + if (markersOk) "，请在模型中心检查整句模型" else "，开关标记也没同步上，请重启应用后在模型中心检查")
                .joinToString("；")
        }
        // 记下真关掉的开关和待下载清单（条 3）：模型下好只开回这些，没关过的不替用户开。
        // 落盘失败的开关还开着，不记待办（下好也不用开回，本来就开着）。
        val recordedSwitches = listOfNotNull(
            if (turnOffV11 && v11Committed) Kind.NEW_ENGINE else null,
            if (turnOffSecond && secondCommitted) Kind.SECOND_OPINION else null,
        )
        if (recordedSwitches.isNotEmpty()) {
            recordPending(context, before)
            recordPendingSwitches(context, recordedSwitches)
        }
        ModelManager.notifyInstalledModelsChanged()
        SentenceModelGuarantee.ensure(context)
        val done = failure == null
        return ReconcileResult(
            missing = before,
            turnedOffV11 = turnOffV11 && done,
            turnedOffSecond = turnOffSecond && done,
            failure = failure,
        )
    }

    /** 导入弹窗文案（条 11）：按实际缺什么、关了什么写；没关开关就不提开关，失败明说。 */
    internal fun importDialogText(result: ReconcileResult): String = buildString {
        append("备份已恢复，但下面模型还没下载：\n")
        append(result.missing.joinToString("\n") { "· " + it.title })
        val turnedOff = listOfNotNull(
            if (result.turnedOffV11) "新整句引擎" else null,
            if (result.turnedOffSecond) "长句第二意见" else null,
        )
        if (turnedOff.isNotEmpty()) {
            append("\n${turnedOff.joinToString("和")}开关已先关掉，下载好后会自动打开。")
        }
        result.failure?.let { append("\n$it。") }
        append("\n现在下载吗？")
    }

    /** 「现在下载」要下的总大小（条 2 流量确认弹窗写清）：按每个模型默认下载版的文件大小合计。 */
    internal fun totalDownloadBytes(missing: List<Missing>): Long = missing.sumOf { item ->
        ModelManager.getModel(item.modelId)?.downloadableVersions?.firstOrNull()
            ?.files?.sumOf { it.sizeBytes } ?: 0L
    }

    /** 移动数据下点「现在下载」先弹流量确认（条 2），不直接连续下载全部模型。 */
    internal fun needsMeteredConfirm(metered: Boolean, missing: List<Missing>): Boolean =
        metered && missing.isNotEmpty()

    /**
     * 下好后开回哪些开关（条 3）：只开对账时真关掉并记下的；新引擎模型还没下好时
     * 第二意见先不开（开了也不起作用），待办留着，等新引擎下好开回时一起开。
     * 返回 (开新引擎, 开第二意见)。
     */
    internal fun switchesToReopen(
        recorded: Set<Kind>, v11Present: Boolean, secondOpinionPresent: Boolean,
        sentenceEngineV11On: Boolean,
    ): Pair<Boolean, Boolean> {
        val reopenV11 = Kind.NEW_ENGINE in recorded && v11Present
        // 开回第二意见要求新引擎模型确实在（2.0.72 条 5）：只看开关开着，
        // 模型被删了开关还开着时也会把第二意见打开干等。
        val reopenSecond = Kind.SECOND_OPINION in recorded && secondOpinionPresent &&
            v11Present && (sentenceEngineV11On || reopenV11)
        return reopenV11 to reopenSecond
    }

    /**
     * 模型下好后把对账关掉的开关开回（条 3）：「现在下载」、模型页手动下载、导入装好
     * 都走这里，不只认弹窗那条路。没记待办直接返回 null；开回/装卸失败返回人话原因，
     * 待办不清，下次下好或打开页面再试。
     */
    fun reopenRecordedSwitchesIfReady(context: Context): String? {
        val recorded = pendingSwitches(context)
        if (recorded.isEmpty()) return null
        val v11Present = CandidateModelAssets.hasSentenceModelFiles(context, sentenceEngineV11 = true)
        val secondPresent = CandidateModelAssets.hasSecondOpinionFiles(context)
        val (reopenV11, reopenSecond) = switchesToReopen(
            recorded, v11Present, secondPresent, SettingsPreferences.sentenceEngineV11(context))
        if (!reopenV11 && !reopenSecond) return null
        var failure: String? = null
        val reopened = mutableListOf<Kind>()
        if (reopenV11) {
            if (SettingsPreferences.setSentenceEngineV11(context, true)) reopened += Kind.NEW_ENGINE
            else failure = "新整句引擎开关没能保存，请在设置里手动打开"
        }
        if (reopenSecond) {
            if (SettingsPreferences.setSecondOpinionEnabled(context, true)) reopened += Kind.SECOND_OPINION
            else failure = listOfNotNull(failure, "长句第二意见开关没能保存，请在设置里手动打开").joinToString("；")
        }
        if (reopened.isNotEmpty()) {
            val installed = runCatching { CandidateModelAssets.installAvailable(context) }
                .onFailure { FileLogger.w("MissingModels", "开回开关后装卸出错：${it.message}") }
                .getOrDefault(false)
            if (!installed) {
                failure = listOfNotNull(failure, "模型已下载，但装卸未到位，请在模型中心检查整句模型")
                    .joinToString("；")
            }
            // 装卸失败不清待办（2.0.72 条 2）：清了就再没人重试开回，
            // 开关开着、模型没装上干等；留着待办，下次下好/打开新引擎再试。
            if (installed) {
                clearPendingSwitches(context, reopened)
                clearPending(context, reopened)
            }
            ModelManager.notifyInstalledModelsChanged()
            SentenceModelGuarantee.ensure(context)
        }
        return failure
    }

    data class DownloadOutcome(val downloaded: List<Missing>, val failed: List<Missing>, val failure: String? = null) {
        fun message(): String = when {
            failed.isEmpty() && failure == null ->
                "缺的模型已下载好" + if (downloaded.isEmpty()) "" else "（${downloaded.size} 个）"
            downloaded.isEmpty() -> "下载没成功：${failed.joinToString("、") { it.title }}" +
                (failure?.let { "。$it" } ?: "，可在设置首页模型下载里重试")
            else -> "已下好 ${downloaded.size} 个，还缺 ${failed.joinToString("、") { it.title }}" +
                (failure?.let { "。$it" } ?: "，可在设置首页模型下载里重试")
        }
    }

    /**
     * 「现在下载」逐个下完（条 11）：清单里缺的逐个下载，不只下第一个、不重复追问；
     * 下好的从待下载清单清掉，对应开关自动打开并装卸。单个失败不挡后面的。
     */
    suspend fun downloadMissing(context: Context, missing: List<Missing>): DownloadOutcome {
        val downloaded = mutableListOf<Missing>()
        val failed = mutableListOf<Missing>()
        for (item in missing) {
            val model = ModelManager.getModel(item.modelId)
            if (model == null) { failed += item; continue }
            var error: String? = null
            var complete = false
            ModelManager.downloadModel(context, model, { state ->
                when (state) {
                    is ModelDownloadState.Error -> error = state.message
                    ModelDownloadState.Complete -> complete = true
                    else -> {}
                }
            })
            if (complete && error == null) downloaded += item else failed += item
        }
        clearPending(context, downloaded.map { it.kind })
        // 下载好只开回对账时真关掉并记下的开关（2.0.71 条 3）：开关本来就关着、
        // 这次只是补下模型的，不替用户打开。手动下载那条路在 ModelManager 完成时也调同一函数。
        val failure = reopenRecordedSwitchesIfReady(context)
        return DownloadOutcome(downloaded, failed, failure)
    }
}
