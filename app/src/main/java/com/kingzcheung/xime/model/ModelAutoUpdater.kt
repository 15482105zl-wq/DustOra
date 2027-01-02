package com.kingzcheung.xime.model

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 已装模型自动换新版：新版应用的模型目录里，某个已经装着的模型有了更新的版本（重新训练的手写模型、九键词组模型、
 * 语音模型等），连着不计流量的网络（Wi-Fi）时在后台下载新版本，和手动更新走同一套下载、核对和整体替换；
 * 下载或核对失败时原来的模型原样保留，不用先删再下。
 *
 * 不自动更新：没装的模型、整个已停用的模型、用户在模型中心特意装的旧版本、自用版的九键词组模型（打包器带的个人模型），
 * 以及整句模型跨代换版（装着 v10 系、目录里有了 v11 系）：新一代先不静默换，用户在模型中心手动可选，
 * 老模型照常能用、不强制重下。同代小更新（v10d→v10e、v11b→v11c）照常自动换，目录里跨代新版排在前面也不挡同代小更新；
 * 整句版本号认不出代际时同样不自动换。「全部更新」和自动更新同一口径：跨代、已锁定、被忽略的版本不进批量更新，只提示。
 * 新模型在下次加载时生效：手写键盘收起再打开；词组模型装好后键盘马上换上（RimeEngine.reloadT9ModelIfChanged）。
 */
/**
 * 这次装的版本是谁选的。只有 [USER_SPECIFIED]（详情页点某个版本、版本选择器选旧版）装好后才锁定；
 * [SYSTEM_SELECTED]（「全部更新」算出的同代小更新、点「更新」按钮、自动更新）装的不是最新版也不锁，
 * 不然全部更新装完同代小更新会被误判成手动指定而锁定、之后静默停更。
 */
enum class ModelInstallOrigin { SYSTEM_SELECTED, USER_SPECIFIED }

object ModelAutoUpdater {
    private const val TAG = "ModelAutoUpdate"
    private const val PREFS = "model_auto_update"
    private const val KEY_ENABLED = "enabled"
    private const val PIN_PREFIX = "pinned_"
    /** 锁定来源标记：只有用户在详情页/版本选择器亲手指定的版本才写 [PIN_SOURCE_USER]。 */
    private const val PIN_SOURCE_PREFIX = "pinned_source_"
    internal const val PIN_SOURCE_USER = "user"
    private const val IGNORED_PREFIX = "ignored_"
    private const val ATTEMPT_PREFIX = "attempt_"

    /** 同一个新版本最多自动试几次；之后只在模型中心手动更新。 */
    internal const val MAX_ATTEMPTS = 3
    /** 两次自动尝试同一个新版本至少隔多久。 */
    internal const val RETRY_INTERVAL_MS = 6 * 60 * 60 * 1000L
    /**
     * 两次检查至少隔多久，按墙上时间记在 [KEY_LAST_SCAN]，进程重启也不重查。
     * 以前是 10 分钟、只记在内存：Wi-Fi 信号一变网络回调就来，常驻的输入法进程每 10 分钟拉一次模型目录、
     * 解析一遍，进程每次重启又重查（用户 11-19：耗电、费流量）。新模型最晚 6 小时后自动下，同失败重试间隔。
     */
    internal const val SCAN_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val KEY_LAST_SCAN = "last_scan_at"
    /** 进程刚启动时先让键盘和词库加载完。 */
    private const val STARTUP_DELAY_MS = 30_000L

    /** 下载新版后手机上至少还剩这么多空间才自动更新。 */
    private const val FREE_SPACE_RESERVE = 500L * 1024 * 1024

    private val running = AtomicBoolean(false)
    @Volatile private var scanJob: Job? = null
    @Volatile private var lastScan = 0L
    @Volatile private var firstScanDone = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) start(context, force = true)
        // 关掉开关：正在自动下载的立刻停，旧版不覆盖（监控循环也会查，这里先叫停整轮）。
        else scanJob?.cancel()
    }

    /**
     * 这次自动下载还要不要继续：开关开着、连着不计流量的网络、装着的旧版没被锁定。
     * 下载中切到移动网络、关掉开关、或用户特意装回旧版锁定它，都停下，旧版不覆盖。
     */
    internal fun stillWanted(enabled: Boolean, unmetered: Boolean, pinned: String?, installedVersion: String?): Boolean =
        // 锁定记录和装着的版本对不上（残留记录）不算锁定：不然扫描每轮启动又立刻取消、永远换不了。
        enabled && unmetered && (pinned == null || pinned != installedVersion)

    private fun stillWanted(app: Context, model: ModelInfo, installedVersion: String?): Boolean =
        stillWanted(isEnabled(app), onUnmeteredNetwork(app), pinnedVersion(app, model.id), installedVersion)

    /** 后台自动换版的门（释义词典旧版升级等共用）：开关开着、连着不计流量的网络、没被锁定，缺一不换。 */
    internal fun autoUpgradeAllowed(enabled: Boolean, unmetered: Boolean, pinned: String?): Boolean =
        // 这条门没有「装着的版本」可比（释义词典旧版升级）：有锁定记录就挡，不套 stillWanted 的对不上放行。
        enabled && unmetered && pinned == null

    /** 现在能不能后台自动换 [id]：同 [autoUpgradeAllowed]，读当前开关、网络和锁定状态。 */
    fun canAutoUpdateNow(context: Context, id: String): Boolean =
        autoUpgradeAllowed(isEnabled(context), onUnmeteredNetwork(context), pinnedVersion(context, id))

    /** 模型目录里可下载的最新版本（目录里第一个没退役的）。 */
    internal fun latestVersion(model: ModelInfo): ModelVersion? = model.downloadableVersions.firstOrNull()

    /** 同代可选变体与它的推荐版：只是配置不同（如最新 8 层/6 层旧版重排），互不算新旧。 */
    internal fun isVariantSibling(candidate: ModelVersion, installed: ModelVersion): Boolean =
        candidate.variantOf == installed.version || installed.variantOf == candidate.version

    /**
     * 自动下载排队等锁期间，用户已经亲手装好了同一模型的一版（点哪版下哪版）：
     * 自动这一份就别再下了，不然用户点 8 层、自动排队的那份 6 层跟着一起下还覆盖回去。
     * 装着的正是目标版、是目标的同代变体、或不比目标旧，都算已被用户那份取代。
     */
    internal fun autoDownloadSupersededWhileWaiting(
        model: ModelInfo, target: ModelVersion,
        installedVersion: String?, completionChangedWhileWaiting: Boolean,
    ): Boolean {
        if (!completionChangedWhileWaiting || installedVersion == null) return false
        if (installedVersion == target.version) return true
        val installed = model.versions.firstOrNull { it.version == installedVersion } ?: return false
        return isVariantSibling(target, installed) || !isNewer(model, target, installed)
    }

    /** [candidate] 比 [installed] 新：目录里越靠前越新；认不出的版本不算更新的；同代变体互不算更新。 */
    internal fun isNewer(model: ModelInfo, candidate: ModelVersion, installed: ModelVersion): Boolean {
        if (isVariantSibling(candidate, installed)) return false
        val c = model.versions.indexOfFirst { it.version == candidate.version }
        val i = model.versions.indexOfFirst { it.version == installed.version }
        return c >= 0 && i >= 0 && c < i
    }

    /**
     * 整句模型版本号的代：v10d-dr5pro → 10，v11b-67m-r7pro → 11；大小写不敏感、开头的 v 可有可无
     * （V11b、11b 都认）；认不出返回 null。
     */
    internal fun sentenceGeneration(version: String): Int? =
        Regex("(?i)^v?(\\d+)").find(version.trim())?.groupValues?.get(1)?.toIntOrNull()

    /**
     * 整句模型跨代：装着 v10 系（或更新的一代）、候选版是再下一代。目录跟上游读、合并后新版排最前，
     * 不拦的话 Wi-Fi 下会把现有 v10 静默换成 v11b；新一代效果没定论前先防住，手动更新不受影响。
     * 更老的（v3/v4 退役版）升到现行代照旧自动换，不在这条里。代际认不出时不算跨代，另走 [autoUpdateBlocked]。
     */
    internal fun isCrossGeneration(model: ModelInfo, candidate: ModelVersion, installed: ModelVersion): Boolean {
        if (model.id !in CandidateModelCatalog.ALL_SENTENCE_TIERS) return false
        val from = sentenceGeneration(installed.version) ?: return false
        val to = sentenceGeneration(candidate.version) ?: return false
        return from >= 10 && to > from
    }

    /**
     * 整句模型这次自动换被挡：跨代，或装着的/候选的版本号认不出代际（认不出就不静默换，手动仍可选）。
     * 非整句模型永远不挡，其他模型照常自动换。
     */
    internal fun autoUpdateBlocked(model: ModelInfo, candidate: ModelVersion, installed: ModelVersion): Boolean {
        if (model.id !in CandidateModelCatalog.ALL_SENTENCE_TIERS) return false
        val from = sentenceGeneration(installed.version)
        val to = sentenceGeneration(candidate.version)
        if (from == null || to == null) return true
        return from >= 10 && to > from
    }

    /**
     * 该自动换成的版本；不用换时返回 null。[pinned] 是用户特意装的版本，[ignored] 是用户忽略掉的版本。
     * 目录里跨代新版排最前时跳过它，继续找同代小更新（v11b 在前、v10e 在后，装着 v10d 照常自动换 v10e）。
     */
    internal fun pendingUpdate(
        model: ModelInfo, installed: ModelVersion?, pinned: String?, ignored: String? = null,
    ): ModelVersion? {
        installed ?: return null
        if (pinned != null && pinned == installed.version) return null
        return model.downloadableVersions.firstOrNull {
            it.version != ignored && isNewer(model, it, installed) && !autoUpdateBlocked(model, it, installed)
        }
    }

    /**
     * 跨代提示要指的那一版：最新版跨代、比装着的新、且没被忽略时返回它；其余 null。
     * 装着的版本目录里认不出、但代际认得出（如 v10x-custom）也算跨代，提示和「忽略此版」照常给，
     * 和「全部更新」排除它的口径一致；代际认不出则不算跨代（另走认不出代际的提示）。
     */
    internal fun crossGenerationVersion(
        model: ModelInfo, installedVersion: String?, ignored: String? = null,
    ): ModelVersion? {
        val latest = latestVersion(model) ?: return null
        if (installedVersion == null || latest.version == ignored) return null
        val known = model.versions.firstOrNull { it.version == installedVersion }
        if (known != null && !isNewer(model, latest, known)) return null
        val installed = known ?: ModelVersion(version = installedVersion)
        return latest.takeIf { isCrossGeneration(model, it, installed) }
    }

    /**
     * 手动点「更新」要装的那一版：最新版没被忽略就装最新版（手动跨代照常）；
     * 最新版被忽略时装同代小更新，绝不把忽略掉的那一版装上、也不清掉忽略。
     * 详情页手动指定版本不走这里（downloadModel 带 version 并标 USER_SPECIFIED 时原样装并锁定；
     * 「全部更新」带的是系统算出的目标，标 SYSTEM_SELECTED，装完不锁）。
     */
    internal fun manualUpdateTarget(
        model: ModelInfo, installedVersion: String?, ignored: String?,
    ): ModelVersion? {
        val latest = latestVersion(model) ?: return null
        val installedKnown = installedVersion?.let { v -> model.versions.firstOrNull { it.version == v } }
        // 最新版不比装着的新（装着的就是最新版、装着同代变体如 6 层旧版、或装着比目录还新的退役版）：
        // 不是更新，别把人「更新」回默认版或降回去；只看还有没有别的同代小更新够得到。
        if (installedKnown != null && !isNewer(model, latest, installedKnown))
            return pendingUpdate(model, installedKnown, null, ignored)
        if (latest.version != ignored) return latest
        val installed = installedKnown
        if (installed != null) return pendingUpdate(model, installed, null, ignored)
        val synthetic = ModelVersion(version = installedVersion ?: return null)
        return model.downloadableVersions.firstOrNull {
            it.version != ignored && !autoUpdateBlocked(model, it, synthetic) &&
                // 装着的版本目录里认不出时只认同代小更新，不把更老一代当更新装回去。
                (model.id !in CandidateModelCatalog.ALL_SENTENCE_TIERS ||
                    sentenceGeneration(it.version) == sentenceGeneration(synthetic.version))
        }
    }

    /** 「全部更新」没带上某个模型的原因；提示文案按这个分类。 */
    internal enum class BulkUpdateSkip { PINNED, CROSS_GENERATION, UNKNOWN_GENERATION }

    /** 最新版是不是比装着的新：装着的版本目录里认不出时，只要和最新版不同就按有更新算（照旧口径）。 */
    private fun hasNewerLatest(model: ModelInfo, installedVersion: String): Boolean {
        val latest = latestVersion(model) ?: return false
        if (latest.version == installedVersion) return false
        val installed = model.versions.firstOrNull { it.version == installedVersion } ?: return true
        return isNewer(model, latest, installed)
    }

    /**
     * 「全部更新」给这个模型换成的版本；不换时 null。口径和自动更新一致：已锁定不换，
     * 跨代/认不出代际/被忽略的版本不进批量更新，但同代小更新照常换。手动逐个点「更新」不受影响。
     */
    internal fun bulkUpdateTarget(
        model: ModelInfo, installedVersion: String?, pinned: String?, ignored: String? = null,
    ): ModelVersion? {
        installedVersion ?: return null
        if (pinned != null && pinned == installedVersion) return null
        val installed = model.versions.firstOrNull { it.version == installedVersion }
        if (installed != null) return pendingUpdate(model, installed, pinned, ignored)
        // 装着的版本目录里认不出：最新版被忽略时同代小更新照常批量换（和更新按钮同一目标）；
        // 最新版没被忽略时不是跨代、代际认得出才批量换。
        val latest = latestVersion(model) ?: return null
        if (latest.version == installedVersion) return null
        if (latest.version == ignored) return manualUpdateTarget(model, installedVersion, ignored)
        if (autoUpdateBlocked(model, latest, ModelVersion(version = installedVersion))) return null
        return latest
    }

    /**
     * 「全部更新」跳过了这个模型的哪些部分（用来提示用户）：锁定整项跳过；最新版跨代或认不出代际时
     * 即使同代小更新照常换，跨代那一版也算跳过要说一声；被忽略的版本是用户自己定的，不再提示。
     */
    internal fun bulkUpdateSkips(
        model: ModelInfo, installedVersion: String?, pinned: String?, ignored: String? = null,
    ): List<BulkUpdateSkip> {
        installedVersion ?: return emptyList()
        if (!hasNewerLatest(model, installedVersion)) return emptyList()
        val latest = latestVersion(model) ?: return emptyList()
        // 最新版被忽略、又没有同代小更新可换：用户自己定的，不报跳过（哪怕同时锁定着）。
        // 还有同代小更新时锁定照常报——那一版是被锁定挡下的。
        if (latest.version == ignored) {
            if (manualUpdateTarget(model, installedVersion, ignored) == null) return emptyList()
        }
        if (pinned != null && pinned == installedVersion) return listOf(BulkUpdateSkip.PINNED)
        if (latest.version == ignored) return emptyList()
        val installed = model.versions.firstOrNull { it.version == installedVersion }
            ?: ModelVersion(version = installedVersion)
        return when {
            isCrossGeneration(model, latest, installed) -> listOf(BulkUpdateSkip.CROSS_GENERATION)
            autoUpdateBlocked(model, latest, installed) -> listOf(BulkUpdateSkip.UNKNOWN_GENERATION)
            else -> emptyList()
        }
    }

    /** 这个新版本还能不能自动试：没试过、或试过不到 [MAX_ATTEMPTS] 次且离上次超过 [RETRY_INTERVAL_MS]。 */
    internal fun attemptAllowed(record: String?, version: String, now: Long): Boolean {
        val parts = record?.split('|') ?: return true
        if (parts.size != 3 || parts[0] != version) return true
        val count = parts[1].toIntOrNull() ?: return true
        val last = parts[2].toLongOrNull() ?: return true
        // 时钟被往回调过时不卡住。
        return count < MAX_ATTEMPTS && (now - last >= RETRY_INTERVAL_MS || now < last)
    }

    internal fun nextAttempt(record: String?, version: String, now: Long): String {
        val parts = record?.split('|')
        val count = if (parts?.size == 3 && parts[0] == version) parts[1].toIntOrNull() ?: 0 else 0
        return "$version|${count + 1}|$now"
    }

    fun pinnedVersion(context: Context, id: String): String? = prefs(context).getString(PIN_PREFIX + id, null)

    /** 锁定来源标记；旧版锁定的没有标记，返回 null（见 [migrateLegacyPin]）。 */
    fun pinnedSource(context: Context, id: String): String? =
        prefs(context).getString(PIN_SOURCE_PREFIX + id, null)

    /**
     * 旧版没有来源标记的锁定是不是「全部更新」误锁的（纯判定）：锁定的正是装着的版本、不是最新版，
     * 且最新版进不了批量更新（跨代/代际认不出/被忽略）——全部更新当时装的同代小更新正好长这样，
     * 装完被误判成详情页手动指定而锁定。最新版能正常批量换时旧锁定按用户特意装的算，不解。
     * 详情页亲手指定同代最新小更新、同时又有跨代新版的，旧记录和误锁分不开，会一并解开：
     * 解开后也只自动换同代小更新，跨代照常不静默换，用户可在详情页重新指定锁定。
     */
    internal fun legacyPinLooksMisLocked(
        model: ModelInfo, installedVersion: String?, pinned: String?, ignored: String? = null,
    ): Boolean {
        if (pinned == null || pinned != installedVersion) return false
        val latest = latestVersion(model) ?: return false
        if (pinned == latest.version) return false
        if (model.downloadableVersions.none { it.version == pinned }) return false
        if (latest.version == ignored) return true
        return autoUpdateBlocked(model, latest, ModelVersion(version = pinned))
    }

    /**
     * 一次性迁移旧版无来源标记的锁定：像全部更新误锁的解开，其余认作用户指定并补上来源标记，
     * 之后不再重判（[adoptAsUser] 为 false 时只解误锁、不认领：目录还没刷新到最新时先不下定论，
     * 等自动更新扫描拉完目录再认领）。没装着的残留锁定直接清掉。返回迁移后还锁着的版本。
     */
    fun migrateLegacyPin(
        context: Context, model: ModelInfo, installedVersion: String?, adoptAsUser: Boolean = true,
    ): String? {
        val pinned = pinnedVersion(context, model.id) ?: return null
        // 旧版把同代变体当旧版锁定过：解开，不然真有新版也永远不自动换。
        if (model.versions.firstOrNull { it.version == pinned }?.variantOf != null) {
            prefs(context).edit().remove(PIN_PREFIX + model.id).remove(PIN_SOURCE_PREFIX + model.id).apply()
            return null
        }
        if (pinnedSource(context, model.id) != null) return pinned
        val editor = prefs(context).edit()
        return when {
            (adoptAsUser && installedVersion == null) ||
                legacyPinLooksMisLocked(model, installedVersion, pinned, ignoredVersion(context, model.id)) -> {
                editor.remove(PIN_PREFIX + model.id).remove(PIN_SOURCE_PREFIX + model.id).apply()
                FileLogger.i(TAG, "${model.id} 旧锁定 $pinned 疑似全部更新误锁，已解开")
                null
            }
            adoptAsUser -> {
                editor.putString(PIN_SOURCE_PREFIX + model.id, PIN_SOURCE_USER).apply()
                pinned
            }
            else -> pinned
        }
    }

    /** 用户忽略掉的版本（跨代提示上点「忽略此版」）：只忽略这一版，更新的一版出来照常提示。 */
    fun ignoredVersion(context: Context, id: String): String? = prefs(context).getString(IGNORED_PREFIX + id, null)

    /** 忽略 [version] 这一版：不再提示、不进「全部更新」，同代小更新照常；详情页手动装它不受影响。 */
    fun ignoreVersion(context: Context, id: String, version: String) {
        prefs(context).edit().putString(IGNORED_PREFIX + id, version).apply()
    }

    /**
     * 装好后要不要锁定这一版（纯逻辑）：只有用户亲手指定的旧版才锁（详情页点某个版本、
     * 版本选择器选旧版）；系统选定的（全部更新的同代小更新、更新按钮目标、自动更新）
     * 装的不是最新版也不锁。装最新版不锁（并解除旧锁定）。
     */
    internal fun shouldPinOnUserInstalled(
        model: ModelInfo,
        version: ModelVersion?,
        origin: ModelInstallOrigin,
    ): Boolean {
        if (origin != ModelInstallOrigin.USER_SPECIFIED) return false
        // 同代可选变体不是旧版：装它不锁定，以后真有新版照常自动换。
        if (version?.variantOf != null) return false
        val latest = latestVersion(model) ?: return false
        return version != null && version.version != latest.version
    }

    /** 用户在模型中心装好了 [version]：亲手指定的旧版固定住、不自动换；其余解除锁定。 */
    fun onUserInstalled(
        context: Context,
        model: ModelInfo,
        version: ModelVersion?,
        origin: ModelInstallOrigin = ModelInstallOrigin.SYSTEM_SELECTED,
    ) {
        val editor = prefs(context).edit().remove(ATTEMPT_PREFIX + model.id)
        val ignored = ignoredVersion(context, model.id)
        if (shouldPinOnUserInstalled(model, version, origin)) {
            editor.putString(PIN_PREFIX + model.id, version!!.version)
                .putString(PIN_SOURCE_PREFIX + model.id, PIN_SOURCE_USER)
        } else {
            editor.remove(PIN_PREFIX + model.id).remove(PIN_SOURCE_PREFIX + model.id)
        }
        // 手动装了被忽略的那一版，忽略就作废；装别的版本不影响对那一版的忽略。
        if (version != null && version.version == ignored) {
            editor.remove(IGNORED_PREFIX + model.id)
        }
        editor.apply()
    }

    fun onUserDeleted(context: Context, id: String) {
        prefs(context).edit().remove(PIN_PREFIX + id).remove(PIN_SOURCE_PREFIX + id).remove(IGNORED_PREFIX + id)
            .remove(ATTEMPT_PREFIX + id).apply()
    }

    /**
     * 旧版本说明文案，和开关副标题、实际行为对齐：锁定不覆盖、跨代不静默换、关了手动更新、开着连 Wi-Fi 自动更新。
     * [pendingVersion] 是能自动/批量换的同代小更新（跨代新版排前面时也有）；最新版被忽略且没有同代小更新时返回 null，不再提示。
     */
    internal fun updateNoteText(
        latestVersion: String, pinnedMatches: Boolean, enabled: Boolean, crossGeneration: Boolean = false,
        ignoredMatches: Boolean = false, pendingVersion: String? = null, unknownGeneration: Boolean = false,
    ): String? {
        fun pendingNote(version: String) =
            if (enabled) "有新版 $version，连上 Wi-Fi 后自动更新"
            else "有新版 $version，自动更新已关，点「更新」手动更新"
        return when {
            // 被忽略的那一版不再提，哪怕同时锁定着；还有同代小更新时只提小更新、并说清锁定。
            ignoredMatches && pendingVersion == null -> null
            ignoredMatches && pinnedMatches -> "有新版 $pendingVersion，已锁定当前版本，不自动更新"
            pinnedMatches -> "有新版 $latestVersion，已锁定当前版本，不自动更新"
            ignoredMatches -> pendingNote(pendingVersion!!)
            crossGeneration && pendingVersion != null ->
                "${pendingNote(pendingVersion)}；另有跨代新版 $latestVersion，不自动更新，点「更新」手动更新"
            crossGeneration -> "有新版 $latestVersion，跨代不自动更新，点「更新」手动更新"
            unknownGeneration && pendingVersion != null ->
                "${pendingNote(pendingVersion)}；另有新版 $latestVersion，代际认不出，不自动更新，点「更新」手动更新"
            unknownGeneration -> "有新版 $latestVersion，代际认不出，不自动更新，点「更新」手动更新"
            !enabled -> "有新版 $latestVersion，自动更新已关，点「更新」手动更新"
            else -> "有新版 $latestVersion，连上 Wi-Fi 后自动更新"
        }
    }

    /** 模型管理里旧版本后面的一句说明。 */
    fun updateNote(context: Context, model: ModelInfo, installedVersion: String?): String? {
        val latest = latestVersion(model) ?: return null
        val installed = model.versions.firstOrNull { it.version == installedVersion } ?: return null
        if (!isNewer(model, latest, installed)) return null
        val pinned = pinnedVersion(context, model.id)
        val ignored = ignoredVersion(context, model.id)
        val cross = isCrossGeneration(model, latest, installed)
        return updateNoteText(
            latest.version, pinned == installed.version, isEnabled(context), cross,
            ignoredMatches = ignored == latest.version,
            // 同代小更新按不看锁定算：锁定+忽略叠加时靠它判断还有没有可提的小更新，
            // 文案分支里锁定优先，不会误说成会自动换。
            pendingVersion = pendingUpdate(model, installed, null, ignored)?.version
                ?.takeIf { it != latest.version },
            unknownGeneration = !cross && autoUpdateBlocked(model, latest, installed),
        )
    }

    /** 自动更新/全部更新能不能处理这个模型（5.12）：整句档只处理生效组在用档，其余模型照旧。 */
    internal fun autoUpdateEligible(modelId: String, activeSentenceTierId: String?): Boolean =
        modelId !in CandidateModelCatalog.ALL_SENTENCE_TIERS || modelId == activeSentenceTierId

    /** 连着不计流量的网络（Wi-Fi、有线）。没联网或按流量计费都不算。 */
    private fun onUnmeteredNetwork(context: Context): Boolean = try {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    } catch (_: Exception) { false }

    /** 离上次检查（墙上时间）够久了；时钟往回调过也算到期。 */
    internal fun scanDue(lastScanAt: Long, now: Long): Boolean =
        lastScanAt <= 0L || now < lastScanAt || now - lastScanAt >= SCAN_INTERVAL_MS

    /** 应用启动、网络变化时调用；不在 Wi-Fi、关掉了或刚查过时直接返回。 */
    fun start(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        val now = SystemClock.elapsedRealtime()
        // 网络回调很频繁：内存里先挡一道，不用每次都读设置、查网络。
        if (!force && lastScan != 0L && now - lastScan < SCAN_INTERVAL_MS) return
        if (!isEnabled(app) || !onUnmeteredNetwork(app)) return
        val wallNow = System.currentTimeMillis()
        val lastAt = prefs(app).getLong(KEY_LAST_SCAN, 0L)
        // 还没到期：内存里记成上次检查的时刻，到期后第一次网络回调就查。
        if (!force && !scanDue(lastAt, wallNow)) { lastScan = now - (wallNow - lastAt); return }
        if (!running.compareAndSet(false, true)) return
        lastScan = now
        prefs(app).edit().putLong(KEY_LAST_SCAN, wallNow).apply()
        scanJob = scope.launch {
            try {
                if (!firstScanDone) { delay(STARTUP_DELAY_MS); firstScanDone = true }
                scan(app)
            } catch (cancelled: CancellationException) {
                // 关掉自动更新开关叫停这一轮，不是失败。
                throw cancelled
            } catch (error: Exception) {
                FileLogger.w(TAG, "自动更新模型失败，下次联网重试：${error.message}")
            } finally { running.set(false) }
        }
    }

    private suspend fun scan(app: Context) {
        ModelManager.initialize()
        // 网上模型目录里有更新的版本（不用升级 App 就能换新模型）。
        ModelManager.loadFromRemote(app)
        val activeTier = CandidateModelAssets.activeSentenceTierId(app)
        for (model in ModelManager.getAllModels()) {
            if (!isEnabled(app) || !onUnmeteredNetwork(app)) return
            // 自动更新只处理生效组且已装的在用整句档（5.12）：存档和没在用的档不自动下载。
            if (!autoUpdateEligible(model.id, activeTier)) continue
            if (ModelManager.downloadStates.value[model.id] is ModelDownloadState.Downloading) continue
            val installed = ModelManager.installedVersionOf(app, model)
            // 目录已拉完：旧版无来源标记的锁定在这里一次性迁移，误锁解开后本轮就能继续自动换。
            val pinned = migrateLegacyPin(app, model, installed?.version, adoptAsUser = true)
            val target = pendingUpdate(model, installed, pinned,
                ignoredVersion(app, model.id)) ?: continue
            // 新旧两份要同时放得下，再给手机留点余地；空间不够不算一次尝试。
            val bytes = target.files.sumOf { it.sizeBytes }
            val free = ModelStorage.getModelsRoot(app).apply { mkdirs() }.usableSpace
            if (free < bytes + FREE_SPACE_RESERVE) continue
            val prefs = prefs(app)
            val record = prefs.getString(ATTEMPT_PREFIX + model.id, null)
            val wallNow = System.currentTimeMillis()
            if (!attemptAllowed(record, target.version, wallNow)) continue
            prefs.edit().putString(ATTEMPT_PREFIX + model.id, nextAttempt(record, target.version, wallNow)).commit()
            FileLogger.i(TAG, "${model.id}: ${installed?.version} → ${target.version}")
            if (!downloadAuto(app, model, installed?.version, target)) {
                // 下载中停的（切移动/关开关/锁定）不算一次失败尝试：退回计数，下次连 Wi-Fi 再试。
                val editor = prefs.edit()
                if (record == null) editor.remove(ATTEMPT_PREFIX + model.id)
                else editor.putString(ATTEMPT_PREFIX + model.id, record)
                editor.commit()
                return
            }
            if (ModelManager.installedVersionOf(app, model)?.version == target.version) {
                prefs.edit().remove(ATTEMPT_PREFIX + model.id).commit()
                onReplaced(app, model)
                FileLogger.i(TAG, "${model.id} 已更新到 ${target.version}")
            }
        }
    }

    /**
     * 自动下载一个模型，下载中盯着 [stillWanted]：切到移动网络、关掉开关、旧版被锁定，
     * 立刻取消下载（已下的留作断点续传），暂存不装、旧版不覆盖，返回 false。
     * 正常下完（成功或失败）返回 true。整轮被叫停时也把下载一并取消，不留后台下载。
     */
    private suspend fun downloadAuto(app: Context, model: ModelInfo, installedVersion: String?,
        target: ModelVersion): Boolean {
        val deferred = ModelManager.downloadModelInBackground(app, model, {}, target,
            stillWanted = { stillWanted(app, model, installedVersion) })
        try {
            while (!deferred.isCompleted) {
                if (!stillWanted(app, model, installedVersion)) {
                    // 自动更新不许取消手动下载（2.0.71 条 4）：这个任务已被手动并入
                    // 升级成手动时不取消、不等它，手动下载照常下完，自动这轮先退。
                    if (!ModelManager.cancelAutoDownload(model.id)) {
                        FileLogger.i(TAG, "${model.id} 已是手动下载，自动更新不取消")
                        return false
                    }
                    runCatching { deferred.await() }
                    FileLogger.i(TAG, "${model.id} 自动更新已停（切移动/关开关/锁定），旧版保留")
                    return false
                }
                delay(500L)
            }
            deferred.await()
            return true
        } catch (cancelled: CancellationException) {
            // 整轮叫停也只取消自动下载本身，不连累已升级成手动的任务（条 4）。
            ModelManager.cancelAutoDownload(model.id)
            if (!stillWanted(app, model, installedVersion)) return false
            throw cancelled
        }
    }

    /** 换好后让下次加载用新模型；自己写的手写模板保留。 */
    private fun onReplaced(context: Context, model: ModelInfo) {
        if (model.id == "ochwpro" && !com.kingzcheung.xime.handwriting.HandwritingEngine.personalModelFile(context).isFile) {
            com.kingzcheung.xime.handwriting.HandwritingTemplates.onBaseModelUpdated()
        }
    }
}
