package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import com.kingzcheung.xime.settings.MarketVersionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

object ModelManager {

    private const val TAG = "ModelManager"
    private val downloads = ModelDownloadQueue(kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))
    private val _installedRevision = MutableStateFlow(0L)
    val installedRevision: StateFlow<Long> = _installedRevision
    fun notifyInstalledModelsChanged() { _installedRevision.update { it + 1 } }

    /**
     * 模型装好完成钩子（2.0.72 条 1）：把对账关掉并记下的开关开回。
     * 每条完成路径都调（内置安装、本地导入都走 installLocal/installBundled，
     * applyExisting、排队合并已装、安装包取回、联网下载完成），以前本地导入/
     * 内置安装和 applyExisting 没调，下好开关也不开回。
     * 返回失败原因（成功 null）：不许把返回值丢掉（条 2），失败挂到这个模型的
     * 下载状态上显示给用户，调用方有进度回调/报告的再带出去。
     */
    private fun onModelInstalled(context: Context, modelId: String, version: String? = null): String? {
        val failure = runCatching { MissingModels.reopenRecordedSwitchesIfReady(context) }
            .onFailure { FileLogger.w(TAG, "开回记下开关失败：${it.message}") }
            .getOrElse { "模型已装好，但开关没能开回，请在设置里手动打开新整句引擎和长句第二意见" }
        if (failure != null) publishDownloadState(modelId, ModelDownloadState.Error(failure), version)
        return failure
    }

    /** 智能联想增强包落盘/删除后让联想引擎重载，自动生效（见 AssociationManager.onAssociationPackChanged）。 */
    private fun onModelFilesChanged(id: String) {
        if (id == BuiltinModelCatalog.ASSOCIATION_LARGE)
            com.kingzcheung.xime.association.AssociationManager.onAssociationPackChanged()
    }

    /** 返回开回开关的失败原因（成功 null），调用方决定怎么显示（条 2）。 */
    internal suspend fun installBundled(context: Context, entry: org.json.JSONObject): String? {
        val id = entry.getString("id")
        val model = requireNotNull(getModel(id))
        val target = model.versions.first { it.version == entry.getString("version") }
        val guard = installGuards.getOrPut(id) { ModelInstallGuard() }
        val generation = guard.currentGeneration()
        return downloadLocks.getOrPut(id) { Mutex() }.withLock {
            // 已装着同一版或更新的版本就不动；装着旧版时换成安装包里的新版（自动更新从安装包取回也走这里）。
            ModelStorage.migrateLegacyForModel(context, id)
            val installed = installedVersionOf(context, model)
            if (installed != null && !ModelAutoUpdater.isNewer(model, target, installed)) {
                // 旧版早就装着、从没进过版本缓存：趁这次确认把它留进缓存，切走再切回不重下。
                ModelDownloader.cacheInstalledVersion(context, id, installed)
                // 模型本来就在也算装好路径（条 1）：待开回的开关趁这次开回。
                return@withLock onModelInstalled(context, id, installed.version)
            }
            // 换成安装包里的新版前，先把正在装的旧版留进版本缓存，覆盖后切回旧版不重下。
            if (installed != null) ModelDownloader.cacheInstalledVersion(context, id, installed)
            val root = ModelStorage.getModelsRoot(context).apply { mkdirs() }
            val staging = File(root, ".bundle-$id-${java.util.UUID.randomUUID()}").apply { mkdirs() }
            publishDownloadState(id, ModelDownloadState.Downloading(0f, 0, -1), target.version)
            try {
                val files = entry.getJSONArray("files")
                check((0 until files.length()).map { files.getJSONObject(it).getString("name") }.toSet() == target.files.map { it.name }.toSet())
                for (i in 0 until files.length()) {
                    val info = files.getJSONObject(i)
                    val name = info.getString("name")
                    val file = modelDownloadFile(staging, name)
                    file.parentFile?.mkdirs()
                    context.assets.open("bundled-models/$id/$name").use { input -> file.outputStream().use { input.copyTo(it) } }
                    check(file.length() == info.getLong("size")) { "内置模型文件不完整：$name" }
                    verifyModelDigest(file, info.getString("sha256"))
                }
                validateDownloadedModel(staging, target)
                check(guard.install(generation, staging, ModelStorage.getModelDir(context, id)) {
                    MarketVersionStore.setModelVersion(context, id, target.version)
                }) { "内置模型安装已取消：$id" }
                ModelDownloader.cacheInstalledVersion(context, id, target)
                publishDownloadState(id, ModelDownloadState.Complete, target.version)
                notifyInstalledModelsChanged()
                onModelFilesChanged(id)
                onModelInstalled(context, id, target.version)
            } catch (error: Exception) {
                publishDownloadState(id, ModelDownloadState.Error(error.message ?: "内置模型准备失败"), target.version)
                throw error
            } finally { if (staging.exists()) staging.deleteRecursively() }
        }
    }

    /**
     * 安装用户从本机提供的模型文件：[fill] 把文件放进暂存目录，之后与网络下载走同一套
     * 校验（文件清单、大小、sha256）和替换流程，校验不过不会覆盖已安装的模型。
     */
    /** 返回开回开关的失败原因（成功 null），导入报告带给用户看（条 2）。 */
    internal suspend fun installLocal(context: Context, model: ModelInfo, version: ModelVersion,
        replaceUnknown: Boolean = false, fill: (File) -> Unit): String? {
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        val generation = guard.currentGeneration()
        return downloadLocks.getOrPut(model.id) { Mutex() }.withLock {
            val root = ModelStorage.getModelsRoot(context).apply { mkdirs() }
            val staging = File(root, ".import-${model.id}-${java.util.UUID.randomUUID()}").apply { mkdirs() }
            // 从安装包取回/本地导入也挂正在装的这一版，进度不串到别的版本卡片上。
            publishDownloadState(model.id, ModelDownloadState.Downloading(0f, 0, -1), version.version)
            try {
                fill(staging)
                validateDownloadedModel(staging, version)
                // 覆盖存档前把旧版留进版本缓存（旧版可能从没进过缓存），切回旧版不重下。
                cacheCurrentlyInstalled(context, model)
                check(guard.install(generation, staging, ModelStorage.getModelDir(context, model.id)) {
                    if (model.category == ModelCategory.CANDIDATE)
                        CandidateModelAssets.installDownloaded(context, model, version, replaceUnknown)
                    MarketVersionStore.setModelVersion(context, model.id, version.version)
                }) { "模型导入已取消：${model.id}" }
                ModelDownloader.cacheInstalledVersion(context, model.id, version)
                publishDownloadState(model.id, ModelDownloadState.Complete, version.version)
                notifyInstalledModelsChanged()
                onModelInstalled(context, model.id, version.version)
            } catch (error: Exception) {
                // 失败别把「正在装这一版」挂住：清掉进度，调用方照旧收到异常决定重试/下载。
                publishDownloadState(model.id, ModelDownloadState.Idle)
                throw error
            } finally { if (staging.exists()) staging.deleteRecursively() }
        }
    }

    fun isModelReady(context: Context, id: String): Boolean {
        ModelStorage.migrateLegacyForModel(context, id)
        return isModelDownloaded(context, id)
    }

    private var initialized = false
    private val _modelsFlow = kotlinx.coroutines.flow.MutableStateFlow<List<ModelInfo>>(BuiltinModelCatalog.models)
    private val downloadLocks = ConcurrentHashMap<String, Mutex>()
    private val installGuards = ConcurrentHashMap<String, ModelInstallGuard>()
    private val _downloadStates = MutableStateFlow<Map<String, ModelDownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, ModelDownloadState>> = _downloadStates

    /**
     * 每个模型正在下的那一版（模型 id → 版本号）：详情页只在这一版的卡片上显示进度，
     * 点哪版下哪版、进度只挂那一版，不让另一版卡片也显示百分比像一起下。
     */
    private val _downloadingVersions = MutableStateFlow<Map<String, String>>(emptyMap())
    val downloadingVersions: StateFlow<Map<String, String>> = _downloadingVersions

    private fun publishDownloadState(id: String, state: ModelDownloadState, version: String? = null) {
        _downloadStates.update { it + (id to state) }
        _downloadingVersions.update { current ->
            if (state is ModelDownloadState.Downloading && version != null) current + (id to version)
            else if (state is ModelDownloadState.Downloading) current
            else current - id
        }
    }

    /**
     * 把当前存档里装着的那一版留进版本缓存：旧版本是缓存功能上线前装的、或从安装包/导入装的，
     * 都可能从没进过缓存；覆盖存档前先留一份，切回这一版直接复用不重下。认不出版本就不留。
     */
    internal fun cacheCurrentlyInstalled(context: Context, model: ModelInfo) {
        val archive = ModelStorage.getModelDir(context, model.id)
        val installed = installedModelVersion(archive, model, MarketVersionStore.getModelVersion(context, model.id))
            ?: installedVersionOf(context, model) ?: return
        ModelDownloader.cacheInstalledVersion(context, model.id, installed)
    }

    /** 随应用发布、离线可用的模型清单。 */
    val modelsFlow: kotlinx.coroutines.flow.StateFlow<List<ModelInfo>> = _modelsFlow

    fun initialize() {
        if (initialized) return
        initialized = true
        FileLogger.i(TAG, "ModelManager initialized")
    }

    /** 不可变快照，避免下载页刷新期间修改正在遍历的清单。 */
    private fun allModels(): List<ModelInfo> = _modelsFlow.value

    fun getAllModels(): List<ModelInfo> = allModels()

    /**
     * 没指定版本时下载哪一版：可下载列表的第一版。目录第一版可能是已退役的
     * （只留着认旧文件），不能因为调用方没带版本就把退役版下回来。
     */
    internal fun defaultDownloadVersion(model: ModelInfo): ModelVersion? =
        model.downloadableVersions.firstOrNull()

    fun getModel(id: String): ModelInfo? = allModels().find { it.id == id }

    fun getModelsByCategory(category: ModelCategory): List<ModelInfo> =
        allModels().filter { it.category == category }

    /** 本机缓存或联网目录已经进过内存；A5 后台读缓存不能再盖掉用户抢先联网读到的新目录。 */
    @Volatile private var remoteCatalogLoaded = false

    /** 启动时用本机存的网上模型目录（[RemoteModelVersions]）补上内置模型的新版本；没有时只用内置版本。 */
    fun loadCachedRemote(context: Context) {
        synchronized(this) {
            if (remoteCatalogLoaded) return
            remoteCatalogLoaded = true
            val remote = RemoteModelVersions.cached(context)
            if (remote.isNotEmpty()) _modelsFlow.value = RemoteModelVersions.merge(BuiltinModelCatalog.models, remote)
        }
    }

    /** 联网读网上模型目录，内置模型有新版本时列出来；读不到时保持原样，内置版本始终离线可用。 */
    /** 返回是否真读到了网上目录（检查失败时为 false，不许报已是最新）。 */
    suspend fun loadFromRemote(context: Context, force: Boolean = false): Boolean =
        loadFromRemoteResult(context, force).getOrDefault(false)

    /**
     * 同 [loadFromRemote]，但读不到目录时把真实异常带回来（模型管理检查失败给建议用）；
     * 成功但为 false 是刚读过被节流、照旧用手上的目录。取消照旧往外抛，不包进 Result。
     */
    suspend fun loadFromRemoteResult(context: Context, force: Boolean = false): Result<Boolean> {
        val remote = try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                RemoteModelVersions.refresh(context.applicationContext ?: context, force)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        } ?: return Result.success(false)
        synchronized(this) {
            remoteCatalogLoaded = true
            _modelsFlow.value = RemoteModelVersions.merge(BuiltinModelCatalog.models, remote)
        }
        return Result.success(true)
    }


    fun isModelDownloaded(context: Context, id: String): Boolean {
        val model = getModel(id) ?: return false
        return isModelDownloaded(context, model)
    }

    fun isModelDownloaded(context: Context, model: ModelInfo): Boolean {
        // 检测前先尝试迁移旧路径模型到统一目录，保证已下载的旧版可用
        ModelStorage.migrateLegacyForModel(context, model.id)
        val dir = getModelStorageDir(context, model) ?: return false
        if (!dir.exists()) return false

        return installedModelVersion(dir, model, MarketVersionStore.getModelVersion(context, model.id)) != null
    }

    /** 实际装着的版本（按文件内容认，老版本留下的文件也能认出），未安装为 null。 */
    fun installedVersionOf(context: Context, model: ModelInfo): ModelVersion? {
        val dir = getModelStorageDir(context, model)?.takeIf { it.exists() } ?: return null
        return installedModelVersion(dir, model, MarketVersionStore.getModelVersion(context, model.id))
    }

    /** rime/ 里和候选模型 [model] 同名、认不出版本的文件名（见 [CandidateModelAssets.unknownRuntimeFiles]）；其他模型为空。 */
    fun unknownRuntimeFiles(context: Context, model: ModelInfo): List<String> =
        if (model.category == ModelCategory.CANDIDATE) CandidateModelAssets.unknownRuntimeFiles(context, model) else emptyList()

    /** 用户在模型管理里确认删除认不出版本的同名文件；和安装互斥，CyIME 认得的文件不动。 */
    fun deleteUnknownRuntimeFiles(context: Context, model: ModelInfo): Boolean {
        if (model.category != ModelCategory.CANDIDATE) return false
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        val success = synchronized(guard) { CandidateModelAssets.removeUnknownRuntimeFiles(context, model) }
        if (success) notifyInstalledModelsChanged()
        return success
    }

    fun getModelStorageDir(context: Context, model: ModelInfo): File? {
        // A downloaded candidate cache is not installed until Rime can actually read it.
        if (model.category == ModelCategory.CANDIDATE) return CandidateModelAssets.existingDirectory(context, model)
        return ModelStorage.getModelDir(context, model.id)
    }

    fun getModelStorageDir(context: Context, id: String): File? {
        val model = getModel(id) ?: return null
        return getModelStorageDir(context, model)
    }

    /**
     * 模型目录里有没有文件（装好的、下载失败残留的、认不出版本的都算）。
     * 详情页据此给卸载入口：下载失败后文件残留在盘上、[isModelDownloaded] 认不出版本时，
     * 以前只有「重试」、删不掉（boss 2026-12-24 声纹模型截图）。
     */
    fun hasLocalModelFiles(context: Context, model: ModelInfo): Boolean {
        // 候选模型还要看存档目录：删除一半失败（rime/ 已删、存档删不掉）时入口不能消失，
        // 不然存档成了删不掉的孤儿。存档里有文件就算本地有文件，能重试卸载。
        val dirs = listOfNotNull(getModelStorageDir(context, model),
            ModelStorage.getModelDir(context, model.id).takeIf { model.category == ModelCategory.CANDIDATE })
        return dirs.any { dir -> dir.isDirectory && dir.walkTopDown().any { it.isFile } }
    }

    /**
     * 按 id 顺序拿齐几个模型的 guard 再执行 [block]（锁序 guard → 部署锁 → 装卸锁，
     * 见 CandidateModelAssets.installLock）。批量清理用，顺序固定免得两个批量互相等 guard。
     */
    internal fun <T> withModelGuards(ids: Collection<String>, block: () -> T): T {
        val guards = ids.distinct().sorted().map { installGuards.getOrPut(it) { ModelInstallGuard() } }
        fun nested(index: Int): T =
            if (index >= guards.size) block() else synchronized(guards[index]) { nested(index + 1) }
        return nested(0)
    }

    fun getModelSizeOnDisk(context: Context, id: String): Long {
        val model = getModel(id) ?: return 0
        val dir = getModelStorageDir(context, model) ?: return 0
        if (!dir.exists()) return 0

        val version = installedModelVersion(dir, model, MarketVersionStore.getModelVersion(context, model.id)) ?: return 0
        val installedBytes = version.files.sumOf { fileInfo ->
            val file = findModelFile(dir, version, fileInfo.name)
            if (file.exists()) file.length() else 0
        }
        // 版本缓存里其他版本的独有文件也占着空间，一并算进这个模型；与存档/rime 硬链接共用的只算一次。
        val counted = version.files.map { findModelFile(dir, version, it.name) } +
            listOf(ModelStorage.getModelDir(context, model.id))
        return installedBytes + ModelDownloader.versionCacheUniqueBytes(context, model.id, counted)
    }

    fun getDownloadedModels(context: Context): List<ModelInfo> {
        return allModels().filter { isModelDownloaded(context, it) }
    }

    suspend fun downloadModel(
        context: Context,
        id: String,
        onProgress: (ModelDownloadState) -> Unit
    ) {
        val model = getModel(id)
        if (model == null) {
            onProgress(ModelDownloadState.Error("未知模型: $id"))
            return
        }
        downloadModel(context, model, onProgress)
    }

    /** 下载占位（条 5）：界面点击、移动数据确认弹窗都先在这里占，下载任务结束释放。 */
    private val downloadClaims = ModelDownloadClaims()
    /** 正在下的任务是不是手动下载（条 4）：自动更新的任务被手动点同版本并入后升级成手动，
     * 自动更新停（切移动/关开关）不许把手动下载一起取消。 */
    private val manualDownloads = ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicBoolean>()

    internal fun isManualDownload(modelId: String): Boolean = manualDownloads[modelId]?.get() == true

    private val downloadClaimLock = Any()
    /** 卸载代号（2.0.72 条 7）：卸载时在 downloadClaimLock 内加一；等收尾重试重启前
     * 在同一把锁内复查，卸载夹在复查和重启之间也下不回来。 */
    private val downloadGenerations = mutableMapOf<String, Long>()
    private fun downloadGeneration(modelId: String): Long = downloadGenerations[modelId] ?: 0L

    /** 自动更新叫停下载（条 4）：手动下载（或已被手动并入升级的）不取消，返回是否真取消了。
     * 判定和取消都在 downloadClaimLock 内（2.0.72 条 8）：手动并入升级手动标记也在同一把锁内，
     * 以前锁外判定、锁内升级，自动叫停能夹在中间把刚升级成手动的下载取消掉。 */
    internal fun cancelAutoDownload(modelId: String): Boolean = synchronized(downloadClaimLock) {
        if (isManualDownload(modelId)) return@synchronized false
        downloads.cancel(modelId)
        true
    }

    /** 这个模型正被哪一版占着（下载中或等确认）；没占为 null。界面拒绝第二版时说明用。 */
    fun claimedDownloadVersion(modelId: String): String? = downloadClaims.claimedVersion(modelId)

    /** 点击当下同步占位；已被另一版（或同版等确认）占着返回 null，调用方拒绝并说明。 */
    internal fun tryClaimDownload(modelId: String, version: String): ModelDownloadClaims.Claim? =
        downloadClaims.tryClaim(modelId, version)

    internal fun releaseDownloadClaim(claim: ModelDownloadClaims.Claim) = downloadClaims.release(claim)

    internal fun isDownloadClaimHeld(claim: ModelDownloadClaims.Claim): Boolean = downloadClaims.isHeld(claim)

    /** 占着的下载真开始了没有（2.0.72 条 9）：同版手动点击并入已开始的任务/等收尾重试，
     * 等确认的占位还没开始，不能绕过确认并入。 */
    internal fun claimedDownloadStarted(modelId: String): Boolean = downloadClaims.claimedStarted(modelId)

    /** 拒绝第二版时的人话说明（条 5：直接拒绝并说明，不静默排队）。 */
    internal fun downloadClaimRejection(modelName: String, claimedVersion: String?, wantedVersion: String): String =
        if (claimedVersion != null && claimedVersion != wantedVersion)
            "「$modelName」正在下载 $claimedVersion 版，等这一版下完再点其他版本"
        else "「$modelName」$wantedVersion 版已经在下载或等确认，不重复下载"

    /** 等正在取消的任务收尾后重启（条 7）：重启前在 downloadClaimLock 内复查卸载代号，
     * 等待期间卸载过就作废，不把删掉的模型下回来。调用方持 downloadClaimLock。 */
    private fun retryAfterCancellingLocked(
        context: Context, model: ModelInfo, onProgress: (ModelDownloadState) -> Unit,
        version: ModelVersion?, onlyIfDefaultPending: Boolean, replaceUnknown: Boolean,
        stillWanted: (() -> Boolean)?, preClaimed: ModelDownloadClaims.Claim?,
    ): kotlinx.coroutines.Deferred<Unit> {
        val generation = downloadGeneration(model.id)
        return downloads.retryAfterCancelling(model.id) {
            synchronized(downloadClaimLock) {
                if (downloadGeneration(model.id) != generation) {
                    onProgress(ModelDownloadState.Idle)
                    kotlinx.coroutines.CompletableDeferred(Unit)
                } else downloadModelInBackground(context, model, onProgress, version,
                    onlyIfDefaultPending, replaceUnknown, stillWanted, preClaimed)
            }
        }
    }

    /** 并入已开始的同版任务（条 9）：完成时把最终状态报给并入的调用方，
     * 不然它等完只知道结束了，下好还是失败看不出来。 */
    private fun mergedJob(
        job: kotlinx.coroutines.Deferred<Unit>, modelId: String,
        onProgress: (ModelDownloadState) -> Unit,
    ): kotlinx.coroutines.Deferred<Unit> {
        job.invokeOnCompletion { cause ->
            when {
                cause is CancellationException -> onProgress(ModelDownloadState.Idle)
                cause != null -> onProgress(ModelDownloadState.Error(cause.message ?: "下载失败"))
                else -> onProgress(
                    (_downloadStates.value[modelId] as? ModelDownloadState.Error)
                        ?: ModelDownloadState.Complete)
            }
        }
        return job
    }

    fun downloadModelInBackground(context: Context, model: ModelInfo,
        onProgress: (ModelDownloadState) -> Unit = {}, version: ModelVersion? = null,
        onlyIfDefaultPending: Boolean = false,
        /** 用户在模型页确认替换认不出版本的同名文件（[unknownRuntimeFiles]）；只有模型页传 true。 */
        replaceUnknown: Boolean = false,
        /**
         * 自动更新传：下载中变成 false（切到移动网络、关掉自动更新、旧版被锁定）就停下，
         * 已下的暂存不装、旧版不覆盖。手动下载不传，照常下完。
         */
        stillWanted: (() -> Boolean)? = null,
        /** 点击/确认弹窗时已经占好的位（条 6）；令牌失效（期间卸载过）直接拒绝，不重新占。 */
        preClaimed: ModelDownloadClaims.Claim? = null): kotlinx.coroutines.Deferred<Unit> {
        val app = context.applicationContext
        val targetVersion = (version ?: defaultDownloadVersion(model))?.version.orEmpty()
        val manual = stillWanted == null
        synchronized(downloadClaimLock) {
            val claim = when {
                preClaimed != null -> preClaimed.takeIf {
                    it.modelId == model.id && it.version == targetVersion && downloadClaims.isHeld(it)
                } ?: run {
                    onProgress(ModelDownloadState.Error("「${model.name}」的下载已取消"))
                    return kotlinx.coroutines.CompletableDeferred(Unit)
                }
                else -> downloadClaims.tryClaim(model.id, targetVersion) ?: run {
                    // 同版已经在下：并到那个任务等它下完，不重复下、也不报错。
                    // 手动并入自动更新的任务时升级成手动（条 4），自动停不连累手动。
                    if (downloadClaims.claimedVersion(model.id) == targetVersion) {
                        downloads.peek(model.id)?.let {
                            if (manual) manualDownloads[model.id]?.set(true)
                            return mergedJob(it, model.id, onProgress)
                        }
                        // 同版任务正在取消（条 4）：不并入已取消任务，等它收尾后重新下这一版，
                        // 不让界面一直挂「下载中」。
                        if (downloads.peekCancelling(model.id) != null) {
                            return retryAfterCancellingLocked(context, model, onProgress, version,
                                onlyIfDefaultPending, replaceUnknown, stillWanted, preClaimed)
                        }
                    }
                    // 同一模型已有一版在下/排队/等确认：第二版直接拒绝并说明（条 5），
                    // 不进下载锁排队连下两版。自动下载同样拒绝，下轮扫描再试。
                    onProgress(ModelDownloadState.Error(
                        downloadClaimRejection(model.name, downloadClaims.claimedVersion(model.id), targetVersion)))
                    return kotlinx.coroutines.CompletableDeferred(Unit)
                }
            }
            if (claim.started) {
                // 同版重复请求（占位令牌同一份）：并到正在下的任务，不新开一份。
                downloads.peek(model.id)?.let {
                    if (manual) manualDownloads[model.id]?.set(true)
                    return mergedJob(it, model.id, onProgress)
                }
                if (downloads.peekCancelling(model.id) != null) {
                    return retryAfterCancellingLocked(context, model, onProgress, version,
                        onlyIfDefaultPending, replaceUnknown, stillWanted, preClaimed)
                }
            }
            claim.started = true
            val manualFlag = java.util.concurrent.atomic.AtomicBoolean(manual)
            manualDownloads[model.id] = manualFlag
            // 自动更新的 stillWanted 包一层：被手动并入升级后不再停（条 4）。
            val effectiveStillWanted = stillWanted?.let { wanted -> { manualFlag.get() || wanted() } }
            val job = downloads.start(model.id) {
                if (!installFromPackage(app, model, onProgress, version, onlyIfDefaultPending, replaceUnknown, effectiveStillWanted))
                    performDownload(app, model, onProgress, version, onlyIfDefaultPending, replaceUnknown, effectiveStillWanted)
            }
            job.invokeOnCompletion {
                downloadClaims.release(claim)
                manualDownloads.remove(model.id, manualFlag)
            }
            return job
        }
    }

    /** 卸载时停下载并作废占位（条 8）：下载中的任务取消，等确认的令牌失效。 */
    internal fun cancelDownload(modelId: String) {
        // 代号作废、取消任务、作废占位同一把锁（条 7）：等收尾重试的重启复查也在
        // 这把锁内，卸载后重试下不回来；手动重新点击是新代号，照常能下。
        synchronized(downloadClaimLock) {
            downloadGenerations[modelId] = downloadGeneration(modelId) + 1
            downloads.cancel(modelId)
            downloadClaims.invalidate(modelId)
        }
        if (_downloadStates.value[modelId] is ModelDownloadState.Downloading)
            publishDownloadState(modelId, ModelDownloadState.Idle)
    }

    /**
     * 完整版安装包里带着这个模型（设置向导或用户删掉了手机上的那份）：直接从安装包取回，不联网。
     * 包里没有、或取回失败时返回 false，照常下载。
     */
    private suspend fun installFromPackage(context: Context, model: ModelInfo, onProgress: (ModelDownloadState) -> Unit,
        version: ModelVersion?, onlyIfDefaultPending: Boolean, replaceUnknown: Boolean,
        stillWanted: (() -> Boolean)? = null): Boolean {
        val target = version ?: defaultDownloadVersion(model) ?: return false
        val source = BundledModelInstaller.packagedSource(context, model, target, replaceUnknown) ?: return false
        // 自动更新已停（切移动/关开关/锁定）：不从安装包换，也不落到联网下载。
        if (stillWanted?.invoke() == false) {
            publishDownloadState(model.id, ModelDownloadState.Idle)
            onProgress(ModelDownloadState.Idle)
            return true
        }
        if (onlyIfDefaultPending && !DefaultModelInstaller.isPendingDefault(context, model.id)) {
            publishDownloadState(model.id, ModelDownloadState.Idle)
            onProgress(ModelDownloadState.Idle)
            return true
        }
        return try {
            // 点哪版下哪版：从安装包取回也把进度挂到 target 这一版，不串到别的版本卡片上。
            val starting = ModelDownloadState.Downloading(0f, 0, -1)
            publishDownloadState(model.id, starting, target.version)
            onProgress(starting)
            source()
            // 取回的这一版留进版本缓存（installLocal/installBundled 已留，这里兜早退路径），切走再切回不重下。
            if (MarketVersionStore.getModelVersion(context, model.id) == target.version)
                ModelDownloader.cacheInstalledVersion(context, model.id, target)
            publishDownloadState(model.id, ModelDownloadState.Complete, target.version)
            onModelFilesChanged(model.id)
            val reopenFailure = onModelInstalled(context, model.id, target.version)
            onProgress(reopenFailure?.let { ModelDownloadState.Error(it) } ?: ModelDownloadState.Complete)
            true
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) {
            FileLogger.w(TAG, "从安装包取回 ${model.id} 失败，改为下载：${error.message}")
            false
        }
    }

    suspend fun downloadModel(context: Context, model: ModelInfo,
        onProgress: (ModelDownloadState) -> Unit, version: ModelVersion? = null,
        onlyIfDefaultPending: Boolean = false, replaceUnknown: Boolean = false,
        stillWanted: (() -> Boolean)? = null,
        preClaimed: ModelDownloadClaims.Claim? = null) {
        downloadModelInBackground(context, model, onProgress, version, onlyIfDefaultPending,
            replaceUnknown, stillWanted, preClaimed).await()
    }

    private suspend fun performDownload(
        context: Context,
        model: ModelInfo,
        onProgress: (ModelDownloadState) -> Unit,
        version: ModelVersion?,
        onlyIfDefaultPending: Boolean,
        replaceUnknown: Boolean = false,
        stillWanted: (() -> Boolean)? = null,
    ) {
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        val generation = guard.currentGeneration()
        val completionBeforeRequest = guard.completionRevision
        // 自动准备与市场点击同一模型时串行；仅合并排队期间已完成的同版本下载。
        downloadLocks.getOrPut(model.id) { Mutex() }.withLock {
            if (onlyIfDefaultPending && !DefaultModelInstaller.isPendingDefault(context, model.id)) {
                onProgress(ModelDownloadState.Idle)
                return@withLock
            }
            // 排队等锁期间自动更新停了：不开始下，旧版原样留着。
            if (stillWanted?.invoke() == false) {
                publishDownloadState(model.id, ModelDownloadState.Idle)
                onProgress(ModelDownloadState.Idle)
                return@withLock
            }
            val target = version ?: defaultDownloadVersion(model)
            if (target == null) {
                // 全部版本已退役：没有可下载的，不许退回目录第一版把退役版下回来。
                val state = ModelDownloadState.Error("暂无可下载版本")
                publishDownloadState(model.id, state)
                onProgress(state)
                return@withLock
            }
            val installed = MarketVersionStore.getModelVersion(context, model.id)
            if (guard.completionRevision != completionBeforeRequest && target != null &&
                installed == target.version && hasDownloadedModelFiles(ModelStorage.getModelDir(context, model.id), target) &&
                (model.category != ModelCategory.CANDIDATE || isModelDownloaded(context, model))) {
                ModelDownloader.cacheInstalledVersion(context, model.id, target)
                publishDownloadState(model.id, ModelDownloadState.Complete, target.version)
                val reopenFailure = onModelInstalled(context, model.id, target.version)
                onProgress(reopenFailure?.let { ModelDownloadState.Error(it) } ?: ModelDownloadState.Complete)
                return@withLock
            }
            // 自动下载排队期间用户已亲手装好一版（点哪版下哪版）：自动这份不再下，
            // 不跟用户点的那版一起下、更不覆盖回去。
            if (stillWanted != null && ModelAutoUpdater.autoDownloadSupersededWhileWaiting(
                    model, target, installed,
                    completionChangedWhileWaiting = guard.completionRevision != completionBeforeRequest)) {
                publishDownloadState(model.id, ModelDownloadState.Idle)
                onProgress(ModelDownloadState.Idle)
                return@withLock
            }
            // 下新版前先把装着的旧版留进版本缓存：旧版可能从没进过缓存，覆盖后切回不重下。
            cacheCurrentlyInstalled(context, model)
            val starting = ModelDownloadState.Downloading(0f, 0, -1)
            publishDownloadState(model.id, starting, target.version)
            onProgress(starting)
            try {
                if (model.category == ModelCategory.CANDIDATE && target != null &&
                    runCatching { validateDownloadedModel(ModelStorage.getModelDir(context, model.id), target) }.isSuccess) {
                    // A previous runtime conflict must not force another large network download.
                    val applied = guard.applyExisting(generation,
                        isStillRequested = { stillWanted?.invoke() != false &&
                            (!onlyIfDefaultPending || DefaultModelInstaller.isPendingDefault(context, model.id)) }) {
                        CandidateModelAssets.installDownloaded(context, model, target, replaceUnknown)
                        MarketVersionStore.setModelVersion(context, model.id, target.version)
                    }
                    var state: ModelDownloadState =
                        if (applied) ModelDownloadState.Complete else ModelDownloadState.Idle
                    publishDownloadState(model.id, state, target.version)
                    if (applied) {
                        ModelDownloader.cacheInstalledVersion(context, model.id, target)
                        notifyInstalledModelsChanged(); onModelFilesChanged(model.id)
                        onModelInstalled(context, model.id, target.version)
                            ?.let { state = ModelDownloadState.Error(it) }
                    }
                    onProgress(state)
                    return@withLock
                }
                ModelDownloader.downloadModel(context, model, { state ->
                    // 下载中自动更新停了（切移动/关开关/锁定）：立刻停，已下的留作断点续传，旧版不覆盖。
                    if (state is ModelDownloadState.Downloading && stillWanted?.invoke() == false)
                        throw CancellationException("自动更新已停")
                    publishDownloadState(model.id, state, target.version)
                    var progressState = state
                    if (state is ModelDownloadState.Complete) {
                        onModelInstalled(context, model.id, target.version)
                            ?.let { progressState = ModelDownloadState.Error(it) }
                        // 日语词库下好马上解开、引擎设为只读，不等下次 Rime 准备。
                        com.kingzcheung.xime.settings.JapanesePack.afterInstall(context, model.id)
                        // 轻量版下好汉字手写模型时，生僻字模板一起下。
                        com.kingzcheung.xime.handwriting.HandwritingRarePack.afterInstall(context, model)
                        notifyInstalledModelsChanged()
                        onModelFilesChanged(model.id)
                    }
                    onProgress(progressState)
                }, target, install = { staging, destination ->
                    guard.install(generation, staging, destination,
                        isStillRequested = { stillWanted?.invoke() != false &&
                            (!onlyIfDefaultPending || DefaultModelInstaller.isPendingDefault(context, model.id)) }) {
                        if (model.category == ModelCategory.CANDIDATE && target != null) {
                            CandidateModelAssets.installDownloaded(context, model, target, replaceUnknown)
                        }
                        if (target != null) MarketVersionStore.setModelVersion(context, model.id, target.version)
                    }
                })
                // 装好这一版就留一份进版本缓存：切到另一版再切回来不重下（共用文件硬链接不占双份）。
                if (MarketVersionStore.getModelVersion(context, model.id) == target.version)
                    ModelDownloader.cacheInstalledVersion(context, model.id, target)
            } catch (cancelled: CancellationException) {
                if (_downloadStates.value[model.id] is ModelDownloadState.Downloading)
                    publishDownloadState(model.id, ModelDownloadState.Idle)
                throw cancelled
            } catch (error: Exception) {
                val state = ModelDownloadState.Error(modelDownloadFailureText(context, error, target?.files?.sumOf { it.sizeBytes } ?: 0L))
                publishDownloadState(model.id, state, target.version)
                onProgress(state)
            }
        }
    }

    /** 只删 models/ 里的下载副本，不碰 rime/ 里正在用的同名文件；用于被另一档替代的模型。 */
    internal fun deleteStoredDownload(context: Context, model: ModelInfo): Boolean {
        cancelDownload(model.id)
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        // 锁序 guard → 部署锁（见 CandidateModelAssets.installLock），和删模型、下载一致。
        return synchronized(guard) {
            synchronized(com.kingzcheung.xime.rime.RimeConfigHelper.deploymentLock) {
                guard.delete {
                    val dir = ModelStorage.getModelDir(context, model.id)
                    val success = !dir.exists() || dir.deleteRecursively()
                    if (success) {
                        MarketVersionStore.removeModelVersion(context, model.id)
                        notifyInstalledModelsChanged()
                        onModelFilesChanged(model.id)
                        publishDownloadState(model.id, ModelDownloadState.Idle)
                    }
                    success
                }
            }
        }
    }

    /** 删除结果：失败带人话原因（界面直接显示，不许只弹「删除失败」）。 */
    data class DeleteResult(val success: Boolean, val message: String)

    fun deleteModel(context: Context, id: String, userUninstall: Boolean = false): Boolean =
        deleteModelResult(context, id, userUninstall).success

    fun deleteModelResult(context: Context, id: String, userUninstall: Boolean = false): DeleteResult {
        val model = getModel(id) ?: return DeleteResult(false, "没有这个模型，无法卸载")
        return deleteModelResult(context, model, userUninstall)
    }

    fun deleteModel(context: Context, model: ModelInfo, userUninstall: Boolean = false): Boolean =
        deleteModelResult(context, model, userUninstall).success

    /**
     * [userUninstall]：用户亲手卸载（模型页/存储清理/设置向导）。这类卸载要取消待执行的
     * 开关/切档请求（条 8），不许 300ms 后待办又把开关顶回打开；装卸内部删被替代的档
     * 不传，免得把正在执行的开关切换误判成被覆盖。
     */
    fun deleteModelResult(context: Context, model: ModelInfo, userUninstall: Boolean = false): DeleteResult {
        // 开关、删除、部署同一串行域（5.6/5.8）：保底判定在锁内重算，并发删两档不会删光，
        // 删一半失败留下的残留下次还能重试（整目录删，不要求文件齐全）。
        // 锁序 guard → 部署锁（见 CandidateModelAssets.installLock）：下载持 guard 装模型时
        // 也按这个顺序拿部署锁，反着拿会死锁。被保底拦下时不进 guard.delete，不误伤在下的下载。
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        return synchronized(guard) {
            synchronized(com.kingzcheung.xime.rime.RimeConfigHelper.deploymentLock) {
            val decision = SentenceModelGuarantee.deleteDecision(context, model.id)
            if (decision.blocked) {
                FileLogger.i(TAG, "拒删模型 ${model.id} 文件=${model.files.joinToString(",") { it.name }} 规则=${decision.rule}：${decision.message}")
                return@synchronized DeleteResult(false, decision.message)
            }
            // 真要删了：先取消待执行的开关/切档请求和这个模型正在下的任务（条 8），
            // 不让待办 300ms 后把开关顶回打开、也不让下载下完又装回来。
            // 只有卸整句或第二意见模型才取消待执行开关（2.0.71 条 6）：
            // 卸语音等无关模型不许把用户刚点的开关/切档待办取消掉。
            if (userUninstall && (model.id in CandidateModelCatalog.ALL_SENTENCE_TIERS ||
                    model.id == CandidateModelCatalog.SECOND_OPINION))
                SentenceEngineSwitches.cancelPending()
            cancelDownload(model.id)
            val wasDisabled = model.category == ModelCategory.CANDIDATE &&
                CandidateModelAssets.isDisabled(context, model.id)
            var failure: String? = null
            val success = guard.delete {
                if (model.category == ModelCategory.CANDIDATE && !CandidateModelAssets.removeRuntimeCopy(context, model)) {
                    failure = "「${model.name}」正在用的文件删不掉，请重启输入法后再卸载"
                    return@delete false
                }
                val dir = if (model.category == ModelCategory.CANDIDATE) ModelStorage.getModelDir(context, model.id)
                    else getModelStorageDir(context, model) ?: run {
                        failure = "「${model.name}」没有可卸载的文件"
                        return@delete false
                    }
                // 整目录删：只删认得的版本文件会留下下载失败的残留和认不出版本的文件。
                val deleted = !dir.exists() || dir.deleteRecursively()
                if (!deleted) {
                    val left = dir.walkTopDown().filter { it.isFile }.take(5).joinToString(",") { it.name }
                    failure = "「${model.name}」有文件删不掉（$left），请重启输入法后再卸载"
                }
                if (deleted) {
                    if (model.category == ModelCategory.ASR) com.kingzcheung.xime.speech.OptimizedEncoder.forget(context, model.id)
                    if (model.id == BuiltinModelCatalog.SPEAKER_MODEL) {
                        com.kingzcheung.xime.settings.SettingsPreferences.setSttSpeakerFilter(context, false)
                        File(context.filesDir, "speaker_filter_last_failed").delete()
                        context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE).edit()
                            .putBoolean("speaker_filter_pending_enable", false)
                            .remove("speaker_filter_pending_enable_at")
                            .remove("speaker_filter_last_failed").apply()
                    }
                    MarketVersionStore.removeModelVersion(context, model.id)
                    // 版本缓存一并清掉：卸载就真删，不留一份占空间、也不让已删的档被复用回来。
                    File(ModelStorage.getModelsRoot(context), ".version-cache/${model.id}").deleteRecursively()
                    DefaultModelInstaller.markHandled(context, model.id)
                    // 删档收尾统一在这里对账，哪条路删都一样。
                    val reconcileFailure = reconcileSwitchesAfterDelete(context, model.id)
                    if (reconcileFailure != null) failure = reconcileFailure
                    notifyInstalledModelsChanged()
                    onModelFilesChanged(model.id)
                    publishDownloadState(model.id, ModelDownloadState.Idle)
                }
                deleted
            }
            if (!success) {
                // 删失败恢复原状：disabled 回到删之前，入口不消失，下次还能重试。
                // （rime/ 文件的恢复在 removeRuntimeCopy 里，存档还在时 hasLocalModelFiles 认存档。）
                if (model.category == ModelCategory.CANDIDATE)
                    CandidateModelAssets.setDisabled(context, model.id, wasDisabled)
                FileLogger.i(TAG, "删除模型失败 ${model.id} 文件=${model.files.joinToString(",") { it.name }} 原因=$failure")
                DeleteResult(false, failure ?: "「${model.name}」卸载失败，请重试")
            } else if (failure != null) {
                FileLogger.i(TAG, "模型已删但收尾失败 ${model.id} 原因=$failure")
                DeleteResult(true, failure!!)
            } else DeleteResult(true, "模型已删除")
            }
        }
    }

    /** 删档后开关对账（见 [deleteModel]）；返回收尾失败的人话原因，成功为 null。 */
    private fun reconcileSwitchesAfterDelete(context: Context, deletedId: String): String? {
        if (deletedId !in CandidateModelCatalog.ALL_SENTENCE_TIERS &&
            deletedId != CandidateModelCatalog.SECOND_OPINION) return null
        val prefs = com.kingzcheung.xime.settings.SettingsPreferences
        val (turnOffV11, turnOffSecond) = switchesToTurnOffAfterDelete(
            deletedId = deletedId,
            sentenceEngineV11 = prefs.sentenceEngineV11(context),
            secondOpinion = prefs.secondOpinionEnabled(context),
            anyV11Downloaded = CandidateModelCatalog.NGRAM_TIERS_V11.any { isModelDownloaded(context, it) },
            secondOpinionDownloaded = isModelDownloaded(context, CandidateModelCatalog.SECOND_OPINION),
        )
        if (turnOffV11) prefs.setSentenceEngineV11(context, false)
        if (turnOffSecond) prefs.setSecondOpinionEnabled(context, false)
        // installAvailable 返回值必须处理（5.7）：失败清残留标记、明确提示，不装作已对账。
        val ok = runCatching { CandidateModelAssets.installAvailable(context) }
            .onFailure { FileLogger.w(TAG, "删档后装卸出错：${it.message}") }
            .getOrDefault(false)
        if (ok) return null
        runCatching { CandidateModelAssets.syncSwitchMarkers(context) }
        FileLogger.w(TAG, "删档后模型装卸未到位 deleted=$deletedId v11=${prefs.sentenceEngineV11(context)} second=${prefs.secondOpinionEnabled(context)}")
        return "模型已删除，但剩余模型装卸未到位，请在模型中心检查整句模型"
    }
}

/**
 * 删掉 [deletedId] 后要不要自动关开关：v11 档位删光了关新引擎开关，第二意见删了关第二意见开关。
 * 还剩同组存档、或删的是现行档位时开关不动（installAvailable 会装上剩下的那档）。
 */
internal fun switchesToTurnOffAfterDelete(
    deletedId: String,
    sentenceEngineV11: Boolean,
    secondOpinion: Boolean,
    anyV11Downloaded: Boolean,
    secondOpinionDownloaded: Boolean,
): Pair<Boolean, Boolean> = Pair(
    deletedId in CandidateModelCatalog.NGRAM_TIERS_V11 && sentenceEngineV11 && !anyV11Downloaded,
    deletedId == CandidateModelCatalog.SECOND_OPINION && secondOpinion && !secondOpinionDownloaded,
)

/**
 * 模型下载占位（2.0.70 条 5：从界面下沉到 ModelManager，按模型 id）：
 * 同一模型同时只许一个版本下载或排队等确认（移动数据弹窗期间也占着，条 6），
 * 第二版直接拒绝、不排队连下。占位带版本号和令牌：释放/确认时认令牌，
 * 卸载取消后旧令牌失效，确认弹窗再点也不会把删掉的模型下回来（条 8）。
 */
class ModelDownloadClaims {
    data class Claim(val modelId: String, val version: String, val token: Long) {
        /** 下载任务真开始了没有：等确认的占位还没开始，别人同版点击也不能绕过确认直接下。 */
        @Volatile var started: Boolean = false
    }

    private val claimed = mutableMapOf<String, Claim>()
    private var nextToken = 0L

    @Synchronized fun tryClaim(modelId: String, version: String): Claim? {
        if (modelId in claimed) return null
        return Claim(modelId, version, ++nextToken).also { claimed[modelId] = it }
    }

    @Synchronized fun claimedVersion(modelId: String): String? = claimed[modelId]?.version

    @Synchronized fun claimedStarted(modelId: String): Boolean = claimed[modelId]?.started == true

    @Synchronized fun isClaimed(modelId: String): Boolean = modelId in claimed

    @Synchronized fun isHeld(claim: Claim): Boolean = claimed[claim.modelId]?.token == claim.token

    @Synchronized fun release(claim: Claim) {
        if (claimed[claim.modelId]?.token == claim.token) claimed.remove(claim.modelId)
    }

    /** 卸载时作废这个模型的占位（等确认的、下载中的都算），旧令牌从此无效。 */
    @Synchronized fun invalidate(modelId: String) { claimed.remove(modelId) }
}
