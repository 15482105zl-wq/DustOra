package com.kingzcheung.xime.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingzcheung.xime.model.DownloadMirrors
import com.kingzcheung.xime.model.DownloadRegion
import com.kingzcheung.xime.model.ModelAutoUpdater
import com.kingzcheung.xime.model.ModelCategory
import com.kingzcheung.xime.model.ModelDownloadState
import com.kingzcheung.xime.model.ModelImporter
import com.kingzcheung.xime.model.ModelInfo
import com.kingzcheung.xime.model.ModelInstallOrigin
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.model.ModelVersion
import com.kingzcheung.xime.settings.MarketVersionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ModelItemState(
    val model: ModelInfo,
    val isDownloaded: Boolean = false,
    /** 模型目录里有文件（装好的或下载失败残留的）：有就给卸载入口，认不出版本也删得掉。 */
    val hasLocalFiles: Boolean = false,
    val diskSize: Long = 0,
    val downloadState: ModelDownloadState = ModelDownloadState.Idle,
    /** 正在下的那一版版本号：详情页只在这一版卡片上显示进度，点哪版下哪版。 */
    val downloadingVersion: String? = null,
    /** 本地已下载的模型版本（无则未下载或版本未知） */
    val installedVersion: String? = null,
    /** 输入法目录里和这个候选模型同名、认不出版本的文件（挡着下载的这一版装不上）。 */
    val unknownFiles: List<String> = emptyList(),
    /** 安装日期（模型目录修改时间，毫秒）；发布日期没有时显示它。 */
    val installedAtMs: Long = 0,
    /** 用户特意装的版本（锁定，不被自动/批量更新换掉）；没锁定为 null。 */
    val pinnedVersion: String? = null,
    /** 用户忽略掉的版本（跨代提示上点「忽略此版」）；没忽略为 null。 */
    val ignoredVersion: String? = null,
) {
    /**
     * 是否已有更新：已下载且目录里有比装着的更新的可下载版本。装着的比最新版还新（回退前装的跨代版）不算；
     * 最新版被忽略且没有同代小更新可换时不再提示。已锁定/跨代仍算有更新，手动入口保留。
     */
    val hasUpdate: Boolean
        get() {
            if (!isDownloaded || installedVersion == null) return false
            val latest = ModelAutoUpdater.latestVersion(model) ?: return false
            if (installedVersion == latest.version) return false
            val installed = model.versions.firstOrNull { it.version == installedVersion }
            if (installed != null && !ModelAutoUpdater.isNewer(model, latest, installed)) return false
            // 同代小更新按不看锁定算：锁定+忽略叠加时还有小更新可手动换，仍算有更新；
            // 只剩被忽略的那一版才不再提示。
            // 装着的版本目录里认不出时 pendingUpdate 算不出，用更新按钮真正要装的目标判断：
            // 还有同代小更新够得到就保留「更新」入口，只剩被忽略版才不再提示。
            if (ignoredVersion == latest.version &&
                ModelAutoUpdater.manualUpdateTarget(model, installedVersion, ignoredVersion) == null) return false
            return true
        }
}

/**
 * 「全部更新」跳过了跨代/锁定/认不出代际、或有整句模型等确认移动数据下载时的提示；
 * 都没有返回 null（下载进度本身就是反馈）。[waitingMetered] 是排队等确认的个数，还没开始下，不算已开始。
 */
internal fun updateAllToast(
    started: Int, crossGeneration: Int, pinned: Int, unknownGeneration: Int, waitingMetered: Int = 0,
): String? {
    val skipped = buildList {
        if (crossGeneration > 0) add("$crossGeneration 个跨代新版未更新，可在模型详情页手动更新")
        if (unknownGeneration > 0) add("$unknownGeneration 个新版代际认不出，未更新，可在模型详情页手动更新")
        if (pinned > 0) add("$pinned 个已锁定当前版本，未更新")
    }
    if (skipped.isEmpty() && waitingMetered == 0) return null
    val head = buildList {
        if (started > 0) add("已开始更新 $started 个模型")
        if (waitingMetered > 0) add("$waitingMetered 个模型等确认移动数据下载")
        if (isEmpty()) add("没有可批量更新的模型")
    }
    return (head + skipped).joinToString("；")
}

/**
 * 移动数据确认排队：「全部更新」一次带上几档整句模型时逐个确认，不互相覆盖丢掉。
 * 返回（现在该显示的确认，排队等着的）；同一个模型重复排只留一份。
 */
internal fun enqueueMetered(
    current: PendingMeteredDownload?,
    queued: List<PendingMeteredDownload>,
    next: PendingMeteredDownload,
): Pair<PendingMeteredDownload?, List<PendingMeteredDownload>> = when {
    current == null -> next to queued
    current.modelId == next.modelId || queued.any { it.modelId == next.modelId } -> current to queued
    else -> current to queued + next
}

/** 替换确认排队（2.0.71 条 5）：「全部更新」几个模型都要确认替换时逐个弹，
 * 不互相覆盖——以前后一个直接盖掉前一个，前一个的占位永远不释放，那个模型永久点不动。
 * 同一个模型重复排只留一份，被丢掉的那份由调用方释放占位。 */
internal fun enqueueReplace(
    current: PendingReplace?,
    queued: List<PendingReplace>,
    next: PendingReplace,
): Pair<PendingReplace?, List<PendingReplace>> = when {
    current == null -> next to queued
    current.modelId == next.modelId || queued.any { it.modelId == next.modelId } -> current to queued
    else -> current to queued + next
}

/**
 * 模型页同版本再点放行判定（2.0.72 条 9）：占着的正是要下的这一版、且已真开始
 * （下载中或正在取消等收尾）才放行并入/重试；等确认没开始的不放行（不绕过确认），
 * 不同版本不放行。
 */
internal fun sameVersionMergeAllowed(claimedVersion: String?, wantedVersion: String?, started: Boolean): Boolean =
    claimedVersion != null && claimedVersion == wantedVersion && started

internal fun dequeueReplace(
    queued: List<PendingReplace>,
): Pair<PendingReplace?, List<PendingReplace>> =
    queued.firstOrNull() to queued.drop(1)

/** 当前确认处理完（确认或取消）后，取出排队的下一个显示。 */
internal fun dequeueMetered(
    queued: List<PendingMeteredDownload>,
): Pair<PendingMeteredDownload?, List<PendingMeteredDownload>> =
    queued.firstOrNull() to queued.drop(1)

sealed interface ModelCheckState {
    data object Idle : ModelCheckState
    data object Checking : ModelCheckState
    data class Failed(val message: String) : ModelCheckState
}

data class ModelManagementUiState(
    val models: List<ModelItemState> = emptyList(),
    val isLoading: Boolean = true,
    val toastMessage: String? = null,
    /** 当前选中的模型 id → 版本字符串（空表示默认版本） */
    val selectedVersions: Map<String, String> = emptyMap(),
    /** 分类过滤：null 表示全部 */
    val selectedCategory: ModelCategory? = null,
    /** 正在从本机导入模型文件。 */
    val isImporting: Boolean = false,
    /** 点了获取，但目录里有认不出版本的同名文件：等用户确认替换。 */
    val pendingReplace: PendingReplace? = null,
    /** 整句模型在移动数据下手动下载前等用户确认流量。 */
    val pendingMetered: PendingMeteredDownload? = null,
    /** 模型下载线路偏好。 */
    val downloadRegion: DownloadRegion = DownloadRegion.AUTO,
    /** 自动模式下的判断结果：是否按中国大陆线路下载。 */
    val detectedChina: Boolean = false,
    /** 测试下载渠道开关（2026-12-10 精简改版第三轮）。 */
    val testEnabled: Boolean = false,
    /** 测试下载渠道地址（测试服务器的模型目录）。 */
    val testAddress: String = "",
    val checkState: ModelCheckState = ModelCheckState.Idle,
    /** 上次成功检查更新的时间（毫秒），0 = 还没查过。 */
    val lastCheckMs: Long = 0,
    /** 正在切换到的整句档位 id（2.0.68「使用这一档」）；切换中按钮置灰防连点，没在切为 null。 */
    val switchingTierId: String? = null,
    /** 在用档位变了就加一：界面靠它重算「在用」真值（切档不改变已下载清单，光看清单认不出变化）。 */
    val installedRevision: Int = 0,
) {
    /** 商店里按分类过滤后的模型列表；已全部退役的条目不再提供下载（已下载的仍在模型管理里可删）。 */
    val filteredModels: List<ModelItemState>
        get() = models.filter { it.model.downloadableVersions.isNotEmpty() &&
            (selectedCategory == null || it.model.category == selectedCategory) }
}

/** 获取 [modelId] 前要替换的认不出版本的文件 [files]；[version] 为空时装默认版本。 */
data class PendingReplace(val modelId: String, val modelName: String, val files: List<String>, val version: ModelVersion?,
    /** 版本是谁选的，确认后原样透传：全部更新排队确认完仍是系统选定，不误锁。 */
    val origin: ModelInstallOrigin? = null,
    /** 等确认期间占着的下载位（条 6 同理）：确认后凭令牌下，取消/卸载释放或作废。 */
    val claim: com.kingzcheung.xime.model.ModelDownloadClaims.Claim? = null)

/** 移动数据下手动下载整句模型前的确认：[bytes] 为要下载的总大小。 */
data class PendingMeteredDownload(val modelId: String, val modelName: String, val bytes: Long,
    /** 点击当下解析出的版本（条 6）：确认后就下这一版，不按确认时的选择器/更新状态重算。 */
    val version: ModelVersion?, val replaceUnknown: Boolean,
    /** 版本是谁选的，排队确认后原样透传：全部更新排队确认完仍是系统选定，不误锁。 */
    val origin: ModelInstallOrigin? = null,
    /** 弹窗期间占着的下载位（条 6）：别人点另一版直接拒绝；取消释放，确认凭令牌下。 */
    val claim: com.kingzcheung.xime.model.ModelDownloadClaims.Claim? = null)

class ModelManagementViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext

    private val _uiState = MutableStateFlow(ModelManagementUiState(
        downloadRegion = DownloadMirrors.region(context),
        detectedChina = DownloadMirrors.detectChina(context),
        testEnabled = DownloadMirrors.isTestEnabled(context),
        testAddress = DownloadMirrors.getTestAddress(context),
        lastCheckMs = context.getSharedPreferences("model_check", android.content.Context.MODE_PRIVATE)
            .getLong("last_check_ms", 0),
    ))
    val uiState: StateFlow<ModelManagementUiState> = _uiState.asStateFlow()

    /** 移动数据确认排队等着的（当前显示的在 uiState.pendingMetered）。 */
    private var meteredQueue: List<PendingMeteredDownload> = emptyList()
    /** 替换确认排队等着的（当前显示的在 uiState.pendingReplace，条 5）。 */
    private var replaceQueue: List<PendingReplace> = emptyList()

    init {
        viewModelScope.launch {
            ModelManager.modelsFlow.drop(1).collectLatest { loadModels() }
        }
        viewModelScope.launch {
            var completed = emptySet<String>()
            ModelManager.downloadStates.collectLatest { states ->
                val versions = ModelManager.downloadingVersions.value
                _uiState.update { current ->
                    current.copy(models = current.models.map { item ->
                        val state = states[item.model.id]
                        if (state == null) item else item.copy(
                            downloadState =
                                if (state is ModelDownloadState.Complete) ModelDownloadState.Idle else state,
                            downloadingVersion =
                                if (state is ModelDownloadState.Downloading) versions[item.model.id] else null,
                        )
                    })
                }
                val nowCompleted = states.filterValues { it is ModelDownloadState.Complete }.keys
                if ((nowCompleted - completed).isNotEmpty()) loadModels()
                completed = nowCompleted
            }
        }
        viewModelScope.launch {
            loadModels()
            refreshFromRemote()
        }
    }

    private suspend fun loadModels() {
        // 安装包里本来就有的拍照识别引擎、日语词库和引擎（带模型的安装包）不列出来。
        val packaged = withContext(Dispatchers.IO) { com.kingzcheung.xime.model.packagedPacks(context) }
        val allModels = ModelManager.getAllModels().filterNot { it.id in packaged }
        val versions = withContext(Dispatchers.IO) {
            MarketVersionStore.getAllModelVersions(context)
        }
        val items = allModels.map { model ->
            val downloaded = withContext(Dispatchers.IO) {
                ModelManager.isModelDownloaded(context, model)
            }
            val size = if (downloaded) {
                withContext(Dispatchers.IO) {
                    ModelManager.getModelSizeOnDisk(context, model.id)
                }
            } else 0L
            val installedVersion = if (downloaded) withContext(Dispatchers.IO) {
                ModelManager.installedVersionOf(context, model)?.version
            } ?: versions[model.id] else null
            ModelItemState(
                model = model,
                isDownloaded = downloaded,
                hasLocalFiles = downloaded || withContext(Dispatchers.IO) {
                    ModelManager.hasLocalModelFiles(context, model)
                },
                diskSize = size,
                unknownFiles = if (downloaded) emptyList() else withContext(Dispatchers.IO) {
                    ModelManager.unknownRuntimeFiles(context, model)
                },
                installedVersion = installedVersion,
                installedAtMs = if (downloaded) withContext(Dispatchers.IO) {
                    ModelManager.getModelStorageDir(context, model)?.lastModified() ?: 0L
                } else 0L,
                downloadState = ModelManager.downloadStates.value[model.id]
                    ?.takeUnless { it is ModelDownloadState.Complete } ?: ModelDownloadState.Idle,
                downloadingVersion = ModelManager.downloadingVersions.value[model.id]
                    ?.takeIf { ModelManager.downloadStates.value[model.id] is ModelDownloadState.Downloading },
                // 旧版全部更新误锁的在这里先解开（只解不认领，目录刷新完由自动更新扫描认领其余旧锁定）。
                pinnedVersion = withContext(Dispatchers.IO) {
                    ModelAutoUpdater.migrateLegacyPin(context, model, installedVersion, adoptAsUser = false)
                },
                ignoredVersion = ModelAutoUpdater.ignoredVersion(context, model.id),
            )
        }
        _uiState.update { it.copy(models = items, isLoading = false) }
    }

    private suspend fun refreshFromRemote(force: Boolean = false) {
        _uiState.update { it.copy(isLoading = true, checkState = ModelCheckState.Checking) }
        // 真实异常从目录拉取一路透传回来给失败建议，不新造 IOException 把原因丢掉。
        val result = ModelManager.loadFromRemoteResult(context, force)
        val ok = result.getOrDefault(false)
        if (ok) {
            val now = System.currentTimeMillis()
            context.getSharedPreferences("model_check", android.content.Context.MODE_PRIVATE)
                .edit().putLong("last_check_ms", now).apply()
            _uiState.update { it.copy(checkState = ModelCheckState.Idle, lastCheckMs = now) }
        } else if (!force) {
            // 打开页面时的例行刷新被节流/没网不算检查失败，不打扰。
            _uiState.update { it.copy(checkState = ModelCheckState.Idle) }
        } else {
            // 检查失败不显示已是最新。真实异常复用更新失败建议（NetworkFailureAdvice）并带技术详情；
            // 只有节流等没异常的失败才按网络类型给提示，不编原因。
            val kind = com.kingzcheung.xime.update.updateNetworkKind(context)
            val error = result.exceptionOrNull()
            val message = if (error != null) {
                val advice = com.kingzcheung.xime.update.updateFailureAdvice(
                    kind,
                    com.kingzcheung.xime.update.UpdateFailureStage.CHECK, 0,
                    error,
                    subject = "网上模型目录放在网上",
                    unreachable = "网上模型目录")
                advice.message + (advice.detail?.let { "\n$it" } ?: "")
            } else when (kind) {
                com.kingzcheung.xime.update.UpdateNetworkKind.WIFI ->
                    "检查失败。暂时没能读到网上模型目录，可能是当前网络连不上。" +
                        "可以关掉 Wi-Fi 改用移动数据再试，或者稍后再试。"
                com.kingzcheung.xime.update.UpdateNetworkKind.CELLULAR ->
                    "检查失败。暂时没能读到网上模型目录，可能是当前网络连不上。" +
                        "可以连上 Wi-Fi 再试，或者稍后再试。"
                com.kingzcheung.xime.update.UpdateNetworkKind.UNKNOWN ->
                    "检查失败。暂时没能读到网上模型目录，可以检查网络后稍后再试。"
            }
            _uiState.update { it.copy(checkState = ModelCheckState.Failed(message)) }
        }
        loadModels()
    }

    /** 检查更新（右上角刷新图标和页面顶部按钮同一个动作）。 */
    fun refresh() {
        if (_uiState.value.checkState == ModelCheckState.Checking) return
        viewModelScope.launch { refreshFromRemote(force = true) }
    }

    /**
     * 全部更新：有新版本的已装模型逐个下载。跨代新版、已锁定的、代际认不出的不进批量更新
     * （同代小更新照常换），跳过的在提示里说清，手动逐个更新不受影响。
     */
    fun updateAll() {
        var started = 0
        var waitingMetered = 0
        var crossGeneration = 0
        var pinned = 0
        var unknownGeneration = 0
        // 「全部更新」只处理生效组且已装的在用整句档（5.12）：非生效组存档、没在用的档不自动下，
        // 模型只在用户点哪档时下哪档。其余模型照旧。
        val activeTier = com.kingzcheung.xime.model.CandidateModelAssets.activeSentenceTierId(context)
        _uiState.value.models.filter { it.hasUpdate }.filter { item ->
            item.model.id !in com.kingzcheung.xime.model.CandidateModelCatalog.ALL_SENTENCE_TIERS ||
                item.model.id == activeTier
        }.forEach { item ->
            ModelAutoUpdater.bulkUpdateSkips(
                item.model, item.installedVersion, item.pinnedVersion, item.ignoredVersion,
            ).forEach { skip ->
                when (skip) {
                    ModelAutoUpdater.BulkUpdateSkip.CROSS_GENERATION -> crossGeneration++
                    ModelAutoUpdater.BulkUpdateSkip.PINNED -> pinned++
                    ModelAutoUpdater.BulkUpdateSkip.UNKNOWN_GENERATION -> unknownGeneration++
                }
            }
            val target = ModelAutoUpdater.bulkUpdateTarget(
                item.model, item.installedVersion, item.pinnedVersion, item.ignoredVersion)
            if (target != null) {
                // 移动数据下整句模型先排队等确认，还没开始下，提示里分开说。
                // 全部更新的目标是系统算出的同代小更新：标系统选定，装完不锁定（以前带 version 被误判手动指定）。
                if (downloadModel(item.model.id, target, origin = ModelInstallOrigin.SYSTEM_SELECTED)) started++
                else waitingMetered++
            }
        }
        updateAllToast(started, crossGeneration, pinned, unknownGeneration, waitingMetered)?.let { message ->
            _uiState.update { it.copy(toastMessage = message) }
        }
    }

    /** 跨代提示上点「忽略此版」：这一版不再提示、不进全部更新；更新的一版出来照常提示。 */
    fun ignoreCrossGeneration(modelId: String) {
        val index = _uiState.value.models.indexOfFirst { it.model.id == modelId }
        if (index < 0) return
        val item = _uiState.value.models[index]
        val cross = ModelAutoUpdater.crossGenerationVersion(item.model, item.installedVersion, item.ignoredVersion)
            ?: return
        ModelAutoUpdater.ignoreVersion(context, modelId, cross.version)
        updateModelState(index) { it.copy(ignoredVersion = cross.version) }
        _uiState.update { it.copy(toastMessage = "已忽略 ${cross.version}，不再提示这一版") }
    }

    /** 仅重新检查本地下载状态（不重新拉取远程 index），用于从本地管理页返回后同步。 */
    fun refreshDownloadedState() {
        viewModelScope.launch { loadModels() }
    }

    fun selectVersion(modelId: String, version: String) {
        _uiState.update {
            it.copy(selectedVersions = it.selectedVersions + (modelId to version))
        }
    }

    fun selectCategory(category: ModelCategory?) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    /**
     * [replaceUnknown]：用户在提示框里确认替换认不出版本的同名文件。没确认过、目录里又有这样的文件时，
     * 先弹提示（[pendingReplace]），不直接下载：以前下载完装不上，按钮又回到「获取」，用户看不出原因。
     * 返回是否已开始下载；等确认（移动数据/替换）时返回 false，「全部更新」靠它分开计数。
     */
    fun downloadModel(modelId: String, version: ModelVersion? = null, replaceUnknown: Boolean = false,
                      meteredConfirmed: Boolean = false, origin: ModelInstallOrigin? = null,
                      preClaimed: com.kingzcheung.xime.model.ModelDownloadClaims.Claim? = null): Boolean {
        val index = _uiState.value.models.indexOfFirst { it.model.id == modelId }
        if (index < 0) {
            preClaimed?.let { ModelManager.releaseDownloadClaim(it) }
            refreshDownloadedState(); return false
        }
        val item = _uiState.value.models[index]
        // 点击当下就把要下的版本解析定死（条 6）：移动数据/替换确认后下的就是这一版，
        // 不按确认时的选择器残留或更新状态重算。手动点「更新」直达要装的那一版：
        // 最新版被忽略时装同代小更新；没装时「获取」才按选择器选的版本下。
        val target = version
            ?: if (item.hasUpdate) ModelAutoUpdater.manualUpdateTarget(
                item.model, item.installedVersion, item.ignoredVersion)
            else _uiState.value.selectedVersions[modelId]?.let { versionStr ->
                item.model.versions.firstOrNull { it.version == versionStr }
            } ?: ModelAutoUpdater.latestVersion(item.model)
        // 占位在 ModelManager（条 5）：这个模型已有一版在下/等确认，手动点另一版
        // 直接拒绝并说明，不排队连下。自己确认弹窗占的位凭令牌进来，不算重复。
        if (preClaimed != null && !ModelManager.isDownloadClaimHeld(preClaimed)) {
            _uiState.update { it.copy(toastMessage = "「${item.model.name}」的下载已取消") }
            return false
        }
        val claimedVersion = ModelManager.claimedDownloadVersion(modelId)
        // 同版本已真开始下载（或正在取消等收尾）：放行走 ModelManager 并入/重试
        // （2.0.72 条 9），以前这里先以「已占位」拒绝，走不到并入/重试。
        // 同版本还在等确认（没开始）不放行，不绕过流量/替换确认；不同版本照旧拒绝。
        val sameVersionStarted = preClaimed == null && sameVersionMergeAllowed(
            claimedVersion, target?.version, ModelManager.claimedDownloadStarted(modelId))
        if (preClaimed == null && !sameVersionStarted && (claimedVersion != null ||
                item.downloadState is ModelDownloadState.Downloading ||
                ModelManager.downloadStates.value[modelId] is ModelDownloadState.Downloading)) {
            _uiState.update { it.copy(toastMessage = ModelManager.downloadClaimRejection(
                item.model.name, claimedVersion ?: ModelManager.downloadingVersions.value[modelId],
                target?.version.orEmpty())) }
            return false
        }
        if (target == null) {
            preClaimed?.let { ModelManager.releaseDownloadClaim(it) }
            _uiState.update { it.copy(toastMessage = "「${item.model.name}」暂无可下载版本") }
            return false
        }
        // 版本是谁选的：调用方明说的为准；没明说时，带 version 是详情页亲手指定，
        // 没装时版本选择器选了旧版也是亲手指定；点「更新」/「获取」最新版是系统选定。
        val effectiveOrigin = origin ?: when {
            version != null -> ModelInstallOrigin.USER_SPECIFIED
            !item.hasUpdate && _uiState.value.selectedVersions[modelId] != null ->
                ModelInstallOrigin.USER_SPECIFIED
            else -> ModelInstallOrigin.SYSTEM_SELECTED
        }
        // 整句模型自动下载只走 Wi-Fi；用户手动点下载不受此限，但移动数据下先确认流量。
        if (!sameVersionStarted && !meteredConfirmed &&
            (modelId in com.kingzcheung.xime.model.CandidateModelCatalog.ALL_SENTENCE_TIERS ||
                modelId == com.kingzcheung.xime.model.CandidateModelCatalog.SECOND_OPINION) &&
            com.kingzcheung.xime.update.AppUpdater.isMeteredNetwork(context)) {
            // 弹窗期间就要占位（条 6）：确认前别人点另一版直接拒绝；大小和版本都按
            // 点击当下解析出的 target，确认后下这一版。
            val claim = preClaimed ?: ModelManager.tryClaimDownload(modelId, target.version)
            if (claim == null) {
                _uiState.update { it.copy(toastMessage = ModelManager.downloadClaimRejection(
                    item.model.name, ModelManager.claimedDownloadVersion(modelId), target.version)) }
                return false
            }
            val bytes = target.files.sumOf { it.sizeBytes }
            // 几档一起等确认时排队逐个弹，不互相覆盖。
            val pendingMetered = PendingMeteredDownload(modelId, item.model.name, bytes, target,
                replaceUnknown, effectiveOrigin, claim)
            val (shown, queued) = enqueueMetered(_uiState.value.pendingMetered, meteredQueue, pendingMetered)
            // 同模型已在等确认被去重丢掉时释放这份占位（条 5 同理），不留永久占位。
            if (shown !== pendingMetered && queued.none { it === pendingMetered } &&
                claim !== shown?.claim && queued.none { it.claim === claim })
                ModelManager.releaseDownloadClaim(claim)
            meteredQueue = queued
            _uiState.update { it.copy(pendingMetered = shown) }
            refreshDownloadedState()
            return false
        }
        val unknown = item.unknownFiles
        if (!sameVersionStarted && !replaceUnknown && unknown.isNotEmpty()) {
            val claim = preClaimed ?: ModelManager.tryClaimDownload(modelId, target.version)
            if (claim == null) {
                _uiState.update { it.copy(toastMessage = ModelManager.downloadClaimRejection(
                    item.model.name, ModelManager.claimedDownloadVersion(modelId), target.version)) }
                return false
            }
            // 排队逐个确认，不覆盖前一个（条 5）：覆盖前先释放旧占位那条路也不留，
            // 几个都要确认时一个一个弹，确认/取消后下一个接着弹。
            val pendingReplace = PendingReplace(modelId, item.model.name, unknown, target, effectiveOrigin, claim)
            val (shownReplace, queuedReplace) = enqueueReplace(
                _uiState.value.pendingReplace, replaceQueue, pendingReplace)
            if (shownReplace !== pendingReplace && queuedReplace.none { it === pendingReplace } &&
                claim !== shownReplace?.claim && queuedReplace.none { it.claim === claim })
                ModelManager.releaseDownloadClaim(claim)
            replaceQueue = queuedReplace
            _uiState.update { it.copy(pendingReplace = shownReplace) }
            refreshDownloadedState()
            return false
        }

        // 点击当下同步占位：协程还没跑、界面状态还没置上时，第二次点击另一版也直接拒绝不排队。
        // 同版本已开始的不再占位（条 9）：claim 为 null 进 ModelManager 并入/重试，
        // 占位还是原来那份，结束时不释放别人的位。
        val claim = preClaimed ?: if (sameVersionStarted) null
            else ModelManager.tryClaimDownload(modelId, target.version)
        if (claim == null && !sameVersionStarted) {
            _uiState.update { it.copy(toastMessage = ModelManager.downloadClaimRejection(
                item.model.name, ModelManager.claimedDownloadVersion(modelId), target.version)) }
            return false
        }
        val selectedVersion = target
        // 同步把进度挂到点的这一版，别的版本卡片不显示百分比。
        updateModelState(index) {
            it.copy(downloadState = ModelDownloadState.Downloading(0f, 0, -1),
                downloadingVersion = selectedVersion.version)
        }
        viewModelScope.launch {
          try {
            var downloadError: String? = null
            ModelManager.downloadModel(context, _uiState.value.models[index].model, { state ->
                when (state) {
                    is ModelDownloadState.Downloading -> {
                        updateModelState(index) { it.copy(downloadState = state,
                            downloadingVersion = selectedVersion?.version) }
                    }
                    is ModelDownloadState.Error -> {
                        downloadError = state.message
                        updateModelState(index) { it.copy(downloadState = state,
                            downloadingVersion = null) }
                    }
                    else -> {}
                }
            }, selectedVersion, replaceUnknown = replaceUnknown, preClaimed = claim)

            if (downloadError != null) {
                // 失败原因留在按钮和详情页上，再弹一句：以前这里改回空闲，按钮回到「获取」，看不出发生了什么。
                val unknownNow = withContext(Dispatchers.IO) {
                    ModelManager.unknownRuntimeFiles(context, _uiState.value.models[index].model)
                }
                updateModelState(index) { it.copy(unknownFiles = unknownNow) }
                _uiState.update { s -> s.copy(toastMessage = downloadError) }
            } else {
                val downloaded = withContext(Dispatchers.IO) {
                    ModelManager.isModelDownloaded(context, modelId)
                }
                val size = if (downloaded) {
                    withContext(Dispatchers.IO) {
                        ModelManager.getModelSizeOnDisk(context, modelId)
                    }
                } else 0L
                // 版本由 ModelManager 与最终安装一起记录，UI 不在删除后补写旧下载版本。
                val actualVersion = if (downloaded) withContext(Dispatchers.IO) {
                    MarketVersionStore.getModelVersion(context, modelId)
                } else null
                updateModelState(index) {
                    it.copy(
                        isDownloaded = downloaded,
                        hasLocalFiles = downloaded,
                        diskSize = size,
                        installedVersion = actualVersion,
                        downloadState = ModelDownloadState.Idle,
                        downloadingVersion = null,
                        unknownFiles = if (downloaded) emptyList() else it.unknownFiles,
                    )
                }
                if (downloaded) {
                    // 特意装了旧版本就固定在这一版，不被自动更新换掉；装最新版时解除。
                    withContext(Dispatchers.IO) {
                        val model = _uiState.value.models[index].model
                        ModelAutoUpdater.onUserInstalled(context, model,
                            model.versions.firstOrNull { it.version == actualVersion },
                            origin = effectiveOrigin)
                    }
                    updateModelState(index) {
                        it.copy(
                            pinnedVersion = ModelAutoUpdater.pinnedVersion(context, modelId),
                            ignoredVersion = ModelAutoUpdater.ignoredVersion(context, modelId),
                        )
                    }
                    // 生效组整句档位键盘马上换上（RimeEngine.reloadT9ModelIfChanged），其他候选模型仍要重启输入法。
                    // 非生效组下载只存档禁用，明说切开关后才生效，不假报已生效。
                    val sentence = modelId in com.kingzcheung.xime.model.CandidateModelCatalog.ALL_SENTENCE_TIERS ||
                        modelId == com.kingzcheung.xime.model.CandidateModelCatalog.SECOND_OPINION
                    val effective = sentence &&
                        com.kingzcheung.xime.model.CandidateModelAssets.installsToRuntime(context, modelId)
                    val message = when {
                        effective -> "已安装，已生效"
                        sentence -> "已下载保存，切换到对应引擎开关后生效"
                        ModelManager.getModel(modelId)?.category == com.kingzcheung.xime.model.ModelCategory.CANDIDATE ->
                            "已安装，重新启动输入法后生效"
                        else -> "模型下载完成"
                    }
                    _uiState.update { s -> s.copy(toastMessage = message) }
                }
            }
          } finally {
            // 下载任务结束 ModelManager 已释放占位；这里兜底释放（令牌对不上不动别人的位）。
            claim?.let { ModelManager.releaseDownloadClaim(it) }
          }
        }
        return true
    }

    /**
     * 切到已下载的整句档位并生效（2.0.68「使用这一档」）：走 SentenceEngineSwitches 同一串行域，
     * 不重新下载；切到另一代的档时新整句引擎开关随之开/关。结果弹提示并刷新列表和「在用」标记。
     */
    fun switchSentenceTier(modelId: String) {
        if (_uiState.value.switchingTierId != null) return
        val item = _uiState.value.models.firstOrNull { it.model.id == modelId } ?: return
        if (!item.isDownloaded) return
        _uiState.update { it.copy(switchingTierId = modelId) }
        // 切档与开关同一带序号队列、回调必达（条 7），被盖掉的回调 applied=false 解灰，不用定时兜底。
        com.kingzcheung.xime.model.SentenceEngineSwitches.switchToTier(context, modelId) { outcome ->
            viewModelScope.launch {
                _uiState.update {
                    it.copy(switchingTierId = null, toastMessage = outcome.message,
                        installedRevision = it.installedRevision + 1)
                }
                loadModels()
            }
        }
    }

    fun deleteModel(modelId: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                ModelManager.deleteModelResult(context, modelId, userUninstall = true)
            }
            if (result.success) {
                // 卸载后等确认的弹窗作废（条 8）：占位令牌已失效，弹窗和排队里这一档的都清掉。
                meteredQueue.filter { it.modelId == modelId }
                    .forEach { it.claim?.let { claim -> ModelManager.releaseDownloadClaim(claim) } }
                meteredQueue = meteredQueue.filterNot { it.modelId == modelId }
                // 替换确认排队里这一档的也清掉并释放占位（条 5），当前显示的是这一档时下一个接着弹。
                replaceQueue.filter { it.modelId == modelId }
                    .forEach { it.claim?.let { claim -> ModelManager.releaseDownloadClaim(claim) } }
                replaceQueue = replaceQueue.filterNot { it.modelId == modelId }
                _uiState.value.pendingReplace?.takeIf { it.modelId == modelId }
                    ?.claim?.let { ModelManager.releaseDownloadClaim(it) }
                _uiState.update { state ->
                    val pending = state.pendingMetered
                    state.copy(
                        pendingMetered = if (pending?.modelId == modelId) {
                            val (next, queued) = dequeueMetered(meteredQueue)
                            meteredQueue = queued
                            next
                        } else pending,
                        pendingReplace = if (state.pendingReplace?.modelId == modelId) {
                            val (nextReplace, queuedReplace) = dequeueReplace(replaceQueue)
                            replaceQueue = queuedReplace
                            nextReplace
                        } else state.pendingReplace,
                    )
                }
                withContext(Dispatchers.IO) {
                    MarketVersionStore.removeModelVersion(context, modelId)
                    com.kingzcheung.xime.model.ModelAutoUpdater.onUserDeleted(context, modelId)
                    // 开关对账和 rime/ 装卸已收进 ModelManager.deleteModel，哪条路删都一样，这里不重复做。
                }
                val index = _uiState.value.models.indexOfFirst { it.model.id == modelId }
                if (index >= 0) {
                    updateModelState(index) {
                        it.copy(isDownloaded = false, hasLocalFiles = false, diskSize = 0,
                            installedVersion = null, downloadState = ModelDownloadState.Idle,
                            pinnedVersion = null, ignoredVersion = null)
                    }
                }
                _uiState.update { s -> s.copy(toastMessage = result.message) }
                // 删档后全量重算（5.9）：开关对账可能换了在用档，单项更新会留下旧状态。
                loadModels()
            } else {
                // 拒删显示人话原因（哪条规则拦的），不许只弹「删除失败」。
                _uiState.update { s -> s.copy(toastMessage = result.message) }
                loadModels()
            }
        }
    }

    /** 提示框里点了「替换」：下载并换掉认不出版本的同名文件。 */
    fun confirmReplace() {
        val pending = _uiState.value.pendingReplace ?: return
        // 当前确认处理完，排队的下一个接着弹（条 5），不丢不覆盖。
        val (next, queued) = dequeueReplace(replaceQueue)
        replaceQueue = queued
        _uiState.update { it.copy(pendingReplace = next) }
        downloadModel(pending.modelId, pending.version, replaceUnknown = true, origin = pending.origin,
            preClaimed = pending.claim)
    }

    fun dismissReplace() {
        _uiState.value.pendingReplace?.claim?.let { ModelManager.releaseDownloadClaim(it) }
        val (next, queued) = dequeueReplace(replaceQueue)
        replaceQueue = queued
        _uiState.update { it.copy(pendingReplace = next) }
    }

    fun confirmMeteredDownload() {
        val pending = _uiState.value.pendingMetered ?: return
        // 排队的下一个接着弹确认，不丢。
        val (next, queued) = dequeueMetered(meteredQueue)
        meteredQueue = queued
        _uiState.update { it.copy(pendingMetered = next) }
        // 确认后下点击当下解析出的那一版（pending.version），凭弹窗期间占的位下（条 6）。
        downloadModel(pending.modelId, pending.version, pending.replaceUnknown, meteredConfirmed = true,
            origin = pending.origin, preClaimed = pending.claim)
    }

    fun dismissMeteredDownload() {
        // 取消这一档：释放弹窗期间占的位，排队的下一档照常弹出来问。
        _uiState.value.pendingMetered?.claim?.let { ModelManager.releaseDownloadClaim(it) }
        val (next, queued) = dequeueMetered(meteredQueue)
        meteredQueue = queued
        _uiState.update { it.copy(pendingMetered = next) }
    }

    /** 模型管理里删掉认不出版本的同名文件（用户已确认）。 */
    fun deleteUnknownFiles(modelId: String) {
        val model = ModelManager.getModel(modelId) ?: return
        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) { ModelManager.deleteUnknownRuntimeFiles(context, model) }
            loadModels()
            _uiState.update { s -> s.copy(toastMessage = if (success) "已删除" else "认不出的文件删不掉，请重启输入法后再试") }
        }
    }

    fun setDownloadRegion(region: DownloadRegion) {
        DownloadMirrors.setRegion(context, region)
        _uiState.update { it.copy(downloadRegion = region) }
    }

    /** 测试下载渠道开关：开着时模型先从测试地址下载。 */
    fun setTestEnabled(enabled: Boolean) {
        DownloadMirrors.setTestEnabled(context, enabled)
        _uiState.update { it.copy(testEnabled = enabled) }
    }

    /** 测试下载渠道地址（测试服务器的模型目录）。 */
    fun setTestAddress(address: String) {
        DownloadMirrors.setTestAddress(context, address)
        _uiState.update { it.copy(testAddress = address.trim()) }
    }

    /** 从选中的文件、整合包或文件夹导入；按哈希自动认出属于哪个模型。 */
    fun importDocuments(uris: List<Uri>) = runImport { ModelImporter.importDocuments(context, uris) }

    fun importTree(treeUri: Uri) = runImport { ModelImporter.importTree(context, treeUri) }

    private fun runImport(block: suspend () -> ModelImporter.Report) {
        if (_uiState.value.isImporting) return
        _uiState.update { it.copy(isImporting = true) }
        viewModelScope.launch {
            val message = try { block().message() } catch (e: Exception) { "导入失败：${e.message}" }
            loadModels()
            _uiState.update { it.copy(isImporting = false, toastMessage = message) }
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    private fun updateModelState(index: Int, transform: (ModelItemState) -> ModelItemState) {
        _uiState.update { state ->
            val updated = state.models.toMutableList()
            updated[index] = transform(updated[index])
            state.copy(models = updated)
        }
    }
}
