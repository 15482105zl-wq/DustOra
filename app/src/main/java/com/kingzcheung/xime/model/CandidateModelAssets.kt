package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Bridge downloaded resources to Rime's resolver without moving existing user resources. */
internal object CandidateModelAssets {
    /**
     * 开关镜像标记（与原生侧的约定，原生只认文件在不在、内容固定 "1\n" 预留）：
     * - [SENTENCE_V11_MARKER] 在 rime/ 里存在 ⇔ 新整句引擎开关打开；
     * - [SECOND_OPINION_MARKER] 存在 ⇔ 新整句引擎和长句第二意见开关都打开。
     * 原生加载 t9_second.onnx 前必须先看 [SECOND_OPINION_MARKER]，标记不在就不加载，
     * 这样关开关后即使 rime/t9_second.onnx 残留（删不掉、用户自己放的）也不会绕过开关生效。
     * Kotlin 侧在每次装卸（[installAvailable]、[installDownloaded]、删模型）前先同步标记，
     * 关开关先撤标记再删文件，装卸失败时标记也始终和开关一致。
     */
    const val SENTENCE_V11_MARKER = "t9_sentence_v11.enabled"
    const val SECOND_OPINION_MARKER = "t9_second.enabled"
    /** 原生侧实际查的关标记（t9_second_switch.h）：存在 = 第二意见关，原生不加载 t9_second.onnx。 */
    const val SECOND_OFF_MARKER = "t9_second.off"
    /** 整句模型在 rime/ 里的三个文件名，两代档位共用。 */
    internal val SENTENCE_RUNTIME_FILES = setOf("t9_ngram.lm", "t9_rerank.onnx", "t9_rerank.vocab")
    /**
     * 装卸互斥：开关切换、部署时准备、删模型后的装卸都走 [installAvailable]，串行执行不互相踩文件。
     * 全局锁序固定为 模型 guard → [RimeConfigHelper.deploymentLock] → 本锁：
     * 下载/导入持 guard 调 [installDownloaded]，删模型先 guard 后部署锁，开关与部署先部署锁后本锁，
     * [dropSupersededDownloads] 先按 id 顺序拿齐候选 guard 再进部署锁和本锁。任何一处都不许反着拿。
     */
    private val installLock = Any()

    private fun disabledKey(id: String) = "candidate_model_disabled_$id"

    /** 把开关状态写成 rime/ 里的标记文件；返回标记是否已和开关一致。 */
    internal fun syncSwitchMarkers(runtime: File, sentenceEngineV11: Boolean, secondOpinion: Boolean): Boolean {
        fun sync(name: String, wanted: Boolean): Boolean {
            val marker = File(runtime, name)
            if (wanted == marker.isFile) return true
            return runCatching {
                if (wanted) {
                    runtime.mkdirs()
                    val temporary = File(runtime, ".$name.${UUID.randomUUID()}.installing")
                    try {
                        temporary.writeText("1\n")
                        Files.move(temporary.toPath(), marker.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                    } finally { temporary.delete() }
                } else marker.delete()
                wanted == marker.isFile
            }.getOrDefault(false)
        }
        val v11Ok = sync(SENTENCE_V11_MARKER, sentenceEngineV11)
        val secondOn = sentenceEngineV11 && secondOpinion
        val secondOk = sync(SECOND_OPINION_MARKER, secondOn)
        // 原生只认开标记（5.10，缺标记默认关）；关标记继续写只为降级旧版时旧原生还认。
        val offOk = sync(SECOND_OFF_MARKER, !secondOn)
        return v11Ok && secondOk && offOk
    }

    fun syncSwitchMarkers(context: Context): Boolean = syncSwitchMarkers(
        File(context.filesDir, "rime"),
        SettingsPreferences.sentenceEngineV11(context),
        SettingsPreferences.secondOpinionEnabled(context))

    /** 生效组里真装进 rime/ 的那一档 id；认不出（没装、拷贝认不出、靠内置）时 null。 */
    fun activeSentenceTierId(context: Context): String? {
        val runtime = File(context.filesDir, "rime")
        val tiers = effectiveSentenceTiers(SettingsPreferences.sentenceEngineV11(context))
        return catalog().filter { it.id in tiers }.firstOrNull { model ->
            !SettingsPreferences.getPrefsPublic(context).getBoolean(disabledKey(model.id), false) &&
                existingDirectory(context, model) == runtime
        }?.id
    }
    private val verifiedRuntime = ConcurrentHashMap<String, List<String>>()
    /** [unknownRuntimeFiles] 认过的大文件：路径 → (大小:修改时间:目录指纹, 是否认不出)，免得每次打开模型页都把一两百 MB 算一遍哈希。 */
    private val unknownChecked = ConcurrentHashMap<String, Pair<String, Boolean>>()
    private const val UNKNOWN_CACHE_MIN_BYTES = 1L shl 20

    /** 候选模型清单：内置的加上网上模型目录补的新版本（[RemoteModelVersions]），按文件认下载时要认得出新版本。 */
    private fun catalog(): List<ModelInfo> =
        ModelManager.getAllModels().filter { model -> CandidateModelCatalog.models.any { it.id == model.id } }

    /** 生效的整句档位组：新整句引擎开关打开用 v11 四档，关着用现行三档。 */
    internal fun effectiveSentenceTiers(sentenceEngineV11: Boolean): List<String> =
        if (sentenceEngineV11) CandidateModelCatalog.NGRAM_TIERS_V11 else CandidateModelCatalog.NGRAM_TIERS

    /** [id] 属于哪一组整句档位；不是整句档位（第二意见、语法增强等）返回 null。 */
    internal fun sentenceTierGroup(id: String): List<String>? = when (id) {
        in CandidateModelCatalog.NGRAM_TIERS -> CandidateModelCatalog.NGRAM_TIERS
        in CandidateModelCatalog.NGRAM_TIERS_V11 -> CandidateModelCatalog.NGRAM_TIERS_V11
        else -> null
    }

    /**
     * [id] 现在该不该装进 rime/：整句档位只装生效组那组，第二意见要新引擎和第二意见开关都打开；
     * 其余候选模型（语法增强等）照旧。非生效组下载只存 models/<id>/ 并禁用，不装 rime/、不删跨组下载。
     */
    internal fun installsToRuntime(id: String, sentenceEngineV11: Boolean, secondOpinionEnabled: Boolean): Boolean = when {
        id in CandidateModelCatalog.ALL_SENTENCE_TIERS -> id in effectiveSentenceTiers(sentenceEngineV11)
        id == CandidateModelCatalog.SECOND_OPINION -> sentenceEngineV11 && secondOpinionEnabled
        else -> true
    }

    fun installsToRuntime(context: Context, id: String): Boolean = installsToRuntime(
        id, SettingsPreferences.sentenceEngineV11(context), SettingsPreferences.secondOpinionEnabled(context))

    /** 组内没在用的档位（下载副本可删）：只算 [activeId] 同组，跨组一律不在里面。 */
    internal fun unusedVariantIds(activeId: String, downloadedIds: Collection<String>): List<String> =
        sentenceTierGroup(activeId).orEmpty().filter { it != activeId && it in downloadedIds }

    fun setDisabled(context: Context, id: String, disabled: Boolean) {
        SettingsPreferences.getPrefsPublic(context).edit().putBoolean(disabledKey(id), disabled).commit()
    }

    internal fun isDisabled(context: Context, id: String): Boolean =
        SettingsPreferences.getPrefsPublic(context).getBoolean(disabledKey(id), false)

    /**
     * 安装包自带的 [name] 不许同步回 rime/：生效组模型被禁用，或新整句引擎开着时的旧整句文件。
     * 只查这一条的内置复制路径（ChineseSchemas.installAssets）和清单过滤共用同一判定。
     */
    fun isDisabledAsset(context: Context, name: String): Boolean {
        // 新引擎开着，安装包自带的旧整句模型一律不许同步回 rime/，已下 v11 处于 disabled、
        // enabled 还是没下载都一样：同步回来界面显示新引擎、实际跑旧模型冒充。
        if (name in SENTENCE_RUNTIME_FILES && SettingsPreferences.sentenceEngineV11(context)) return true
        return catalog().any { model ->
            // 非生效组存着的下载被禁用，但它和生效组同名（t9_ngram.lm 等）：不能据此把安装包自带的那份也滤掉，
            // 不然只下载了非生效组一档、生效组靠内置模型时，内置的会被滤没、整句模型整个消失。
            installsToRuntime(context, model.id) && model.files.any { it.name == name } &&
                isDisabled(context, model.id)
        }
    }

    fun filterBundledManifest(context: Context, manifest: String): String {
        // 新引擎开关开着时，安装包自带的旧整句模型不许同步回 rime/（见 isDisabledAsset）：
        // 没下 v11 时整句模型就是没有，提示去下载（SentenceModelGuarantee）；已下 v11 时
        // 由 installAvailable 装下载的那份，disabled 残留也不能让内置旧文件先覆盖冒充。
        val suppressBundledSentence = SettingsPreferences.sentenceEngineV11(context)
        return manifest.lineSequence()
            .filterNot { line ->
                val name = line.split('\t').getOrNull(3).orEmpty()
                (suppressBundledSentence && name in SENTENCE_RUNTIME_FILES) ||
                    isDisabledAsset(context, name) || hasEnabledDownload(context, name)
            }
            .joinToString("\n")
    }

    /** 用户下载过同名的候选模型（如九键词组模型）时，安装包自带的那份不再同步回 rime/，免得把用户的选择换回去。 */
    private fun hasEnabledDownload(context: Context, name: String): Boolean = catalog().any { model ->
        installsToRuntime(context, model.id) &&
            model.versions.any { version -> version.files.any { it.name == name } } &&
            !SettingsPreferences.getPrefsPublic(context).getBoolean(disabledKey(model.id), false) &&
            model.versions.any { hasDownloadedModelFiles(ModelStorage.getModelDir(context, model.id), it) }
    }

    /** 安装包自带、由 BundledRimeSync 放进 rime/ 的同名文件同样是 CyIME 自己的，用户下载新的一档时可以换掉。 */
    private fun isBundledCopy(context: Context, name: String, file: File): Boolean {
        val manifest = runCatching {
            context.assets.open("rime-bundled-manifest.tsv").bufferedReader().use { it.readText() }
        }.getOrNull() ?: return false
        return isBundledCopy(manifest, name, file)
    }

    /** rime/ 里现在装的正是 [model] 的某一版（按文件认，认过的大文件不重复算哈希）。 */
    private fun runtimeMatches(context: Context, model: ModelInfo): Boolean {
        val runtime = File(context.filesDir, "rime")
        return model.versions.any { version ->
            if (!hasDownloadedModelFiles(runtime, version)) return@any false
            val key = "${runtime.absolutePath}/${model.id}/${version.version}"
            val signature = version.files.map { info ->
                val file = modelDownloadFile(runtime, info.name)
                "${info.name}:${info.sha256}:${file.length()}:${file.lastModified()}"
            }
            if (verifiedRuntime[key] == signature) return@any true
            runCatching { validateDownloadedModel(runtime, version) }.isSuccess.also { valid ->
                if (valid) verifiedRuntime[key] = signature
            }
        }
    }

    fun existingDirectory(context: Context, model: ModelInfo): File? {
        if (model.category != ModelCategory.CANDIDATE) return null
        val runtime = File(context.filesDir, "rime")
        if (model.id in CandidateModelCatalog.ALL_SENTENCE_TIERS ||
            model.id == CandidateModelCatalog.SECOND_OPINION) {
            // 生效且装在 rime/ 里的报 rime/；只存了下载副本的（非生效组、或生效组里没在用的那档）
            // 报 models/<id>/，模型中心才认得出已下载、能删、能看占多少，不会显示「获取」让人重复下。
            if (installsToRuntime(context, model.id) &&
                !SettingsPreferences.getPrefsPublic(context).getBoolean(disabledKey(model.id), false) &&
                runtimeMatches(context, model)) return runtime
            val stored = ModelStorage.getModelDir(context, model.id)
            return stored.takeIf { dir -> model.versions.any { hasDownloadedModelFiles(dir, it) } }
        }
        if (SettingsPreferences.getPrefsPublic(context).getBoolean(disabledKey(model.id), false)) return null
        return runtime.takeIf { runtimeMatches(context, model) }
    }

    /**
     * rime/ 里现在装的正是生效组某一档（按哈希认，不看存档还在不在、disabled 残留清没清）。
     * 开关关掉后靠它认 runtime 里的现行模型，不误报缺模型、也不重复自动下载。会算哈希，只在后台调。
     */
    internal fun hasRuntimeSentenceModel(context: Context, models: List<ModelInfo> = catalog()): Boolean {
        val tiers = effectiveSentenceTiers(SettingsPreferences.sentenceEngineV11(context))
        return models.filter { it.id in tiers }.any { runtimeMatches(context, it) }
    }

    /**
     * 生效组整句模型文件在不在（存档或 rime/，只看大小不算哈希，主线程可调）：
     * 开关切换后同步重算提示状态用，认 runtime 里的模型，提示不残留。
     */
    internal fun hasSentenceModelFiles(
        context: Context,
        sentenceEngineV11: Boolean = SettingsPreferences.sentenceEngineV11(context),
    ): Boolean {
        val tiers = effectiveSentenceTiers(sentenceEngineV11)
        val runtime = File(context.filesDir, "rime")
        return catalog().filter { it.id in tiers }.any { model ->
            model.versions.any { version ->
                hasDownloadedModelFiles(ModelStorage.getModelDir(context, model.id), version) ||
                    hasDownloadedModelFiles(runtime, version)
            }
        }
    }

    /** 第二意见模型文件在不在（存档或 rime/，只看大小）：开关打开没模型时引导下载用，认 runtime 里的那份。 */
    internal fun hasSecondOpinionFiles(context: Context): Boolean {
        val model = catalog().firstOrNull { it.id == CandidateModelCatalog.SECOND_OPINION } ?: return false
        val runtime = File(context.filesDir, "rime")
        return model.versions.any { version ->
            hasDownloadedModelFiles(ModelStorage.getModelDir(context, model.id), version) ||
                hasDownloadedModelFiles(runtime, version)
        }
    }

    /**
     * 把该生效的候选模型装进 rime/：整句只装生效组里一档（用户选定的那档优先，其次 rime/ 里
     * 已经装着的，最后最近下载的，见 SentenceTierSwitch.chooseTier），第二意见只在两个开关
     * 都打开时装；非生效组存着的下载不动、也不装。
     * 生效组一档都没下载时，把 rime/ 里非生效组那份（目录里认得出、或安装包自带的那份）撤下来，
     * 不管它还有没有下载副本——内置旧模型同步回 rime/、删档后残留都不能冒充生效组；
     * 用户自己放的认不出同名文件不碰（第二意见另有开关标记挡原生加载，见 [SECOND_OPINION_MARKER]）。
     * 开关切换时也走这里装卸，再由调用方通知引擎重载（ModelManager.notifyInstalledModelsChanged）。
     * 全程持装卸锁，与部署时准备模型、删模型后的装卸串行。返回生效组/第二意见是否已按开关装卸到位；
     * 非整句候选模型装不上只记日志、不算失败（不能挡键盘启动）。开关切换靠返回值决定回滚。
     */
    fun installAvailable(context: Context, models: List<ModelInfo> = catalog()): Boolean =
        synchronized(installLock) { installAvailableLocked(context, models) }

    private fun installAvailableLocked(context: Context, models: List<ModelInfo>): Boolean {
        // 装卸中断留下的临时文件清掉（5.11 损坏残留）：只清自己的 .installing 临时名，不碰认不出的文件。
        File(context.filesDir, "rime").listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(".") && file.name.endsWith(".installing")) file.delete()
        }
        val sentenceEngineV11 = SettingsPreferences.sentenceEngineV11(context)
        val secondOpinion = SettingsPreferences.secondOpinionEnabled(context)
        val runtime = File(context.filesDir, "rime")
        // 先同步开关标记：关开关先撤标记，原生立刻停用残留文件；后面装卸失败标记也不和开关打架。
        // 标记同步失败就中止，一个模型文件都不动：标记和开关不一致时再装卸，原生会按错标记
        // 加载或停用模型，留下的状态比不装更难收拾。调用方靠返回值回滚开关并重试同步标记。
        if (!syncSwitchMarkers(runtime, sentenceEngineV11, secondOpinion)) {
            com.kingzcheung.xime.util.FileLogger.w("CandidateModels", "开关标记同步失败，模型装卸中止")
            return false
        }
        var ok = true
        // 非整句候选模型照旧逐个装（语法增强等）。
        for (model in models) {
            if (model.id in CandidateModelCatalog.ALL_SENTENCE_TIERS ||
                model.id == CandidateModelCatalog.SECOND_OPINION) continue
            if (SettingsPreferences.getPrefsPublic(context).getBoolean(disabledKey(model.id), false)) continue
            val source = ModelStorage.getModelDir(context, model.id)
            val version = model.versions.firstOrNull { hasDownloadedModelFiles(source, it) } ?: continue
            // A user-owned conflicting resource must never prevent ordinary keyboard startup.
            runCatching { installCandidateModel(source, runtime, version) }
                .onFailure { com.kingzcheung.xime.util.FileLogger.w("CandidateModels", "候选增强未应用：${it.message}") }
        }
        // 整句：生效组只装一档。
        val tiers = effectiveSentenceTiers(sentenceEngineV11)
        val downloaded = models.filter { it.id in tiers }
            .mapNotNull { model ->
                val source = ModelStorage.getModelDir(context, model.id)
                model.versions.firstOrNull { hasDownloadedModelFiles(source, it) }
                    ?.let { Triple(model, source, it) }
            }
            .sortedBy { tiers.indexOf(it.first.id) }
        // 装哪一档：用户选定的那档（点「使用这一档」/刚下载的）优先，其次 rime/ 里已经装着的，
        // 最后最近下载的（SentenceTierSwitch.chooseTier）。选定档在先，切换才不会被
        // 「rime/ 里还是旧档」顶回去；没选过时与旧口径一致，不按档位顺序挑小档。
        val activeId = downloaded.firstOrNull { (model, source, _) ->
            activeVariant(runtime, listOf(model to source)) != null
        }?.first?.id
        val chosenId = SentenceTierSwitch.chooseTier(
            downloaded.map { it.first.id to it.second.lastModified() },
            SettingsPreferences.preferredSentenceTier(context, sentenceEngineV11),
            activeId,
        )
        val chosen = downloaded.firstOrNull { it.first.id == chosenId }
        // 没有存档时 rime/ 里装的生效档（见下面分支）。
        val runtimeTier = if (chosen == null)
            models.firstOrNull { it.id in tiers && runtimeMatches(context, it) } else null
        if (chosen != null) {
            val (model, source, version) = chosen
            runCatching {
                installCandidateModel(source, runtime, version) { name, file ->
                    // 换组时 rime/ 里是非生效组那份、安装包自带的那份，都是自己的文件，直接替换；
                    // 认不出的用户文件保留（装不上算失败，开关切换会回滚并提示）。
                    knownCatalogOwner(name, file) != null || isBundledCopy(context, name, file) ||
                        isEarlierBundledCopy(name, file)
                }
                setDisabled(context, model.id, false)
            }.onFailure {
                ok = false
                com.kingzcheung.xime.util.FileLogger.w("CandidateModels", "整句模型未应用：${it.message}")
            }
            // 装完核对 rime/ 里文件齐全（大小对得上）：内容哈希 installCandidateModel 已验过，
            // 这里再算一遍几百 MB 只会拖慢每次启动。
            if (ok && !hasDownloadedModelFiles(runtime, version)) ok = false
            // 装上哪档就把选定档记成哪档：没选过时靠硬链接/下载时间选的也固定下来，
            // 以后存档目录时间变了（清缓存等）不会自己换档。装失败不记，免得记下没生效的档。
            if (ok) SettingsPreferences.setPreferredSentenceTier(context, sentenceEngineV11, model.id)
        } else if (runtimeTier != null) {
            // 存档没了、rime/ 里装的正是生效组某一档（安装包自带的那份、删档后残留）：
            // 认 runtime 里的模型，清掉 disabled 残留，不撤它、不误报缺模型。
            setDisabled(context, runtimeTier.id, false)
        } else {
            // 生效组没下载：撤下 rime/ 里非生效组那份，免得开关和实际跑的模型对不上。
            // 不要求还有下载副本：内置旧模型、删档残留同样撤；认不出的用户文件保留。
            val nonEffective = models.filter {
                it.id in CandidateModelCatalog.ALL_SENTENCE_TIERS && it.id !in tiers
            }
            for (model in nonEffective) {
                if (!SettingsPreferences.getPrefsPublic(context).getBoolean(disabledKey(model.id), false))
                    setDisabled(context, model.id, true)
            }
            // 按文件名逐个认、删一次，免得几档同名文件重复算哈希。
            nonEffective.flatMap { it.versions }.flatMap { it.files }.map { it.name }.distinct()
                .forEach { name ->
                    val file = modelDownloadFile(runtime, name)
                    if (file.isFile && (nonEffective.any { matchesAnyVersion(it, name, file) } ||
                            isBundledCopy(context, name, file) || isEarlierBundledCopy(name, file)) &&
                        !file.delete()) ok = false
                }
        }
        // 整句装卸没到位就停在这里，不再动第二意见把新旧混合状态叠得更乱；
        // 调用方靠返回值回滚开关、按旧开关重新装卸收尾。
        if (!ok) return false
        // 第二意见：两个开关都打开且已下载才装；否则撤下 rime/ 里认得出的那份，
        // 不要求存档还在（删档后残留也要撤）；认不出的靠开关标记挡原生加载。
        models.firstOrNull { it.id == CandidateModelCatalog.SECOND_OPINION }?.let { model ->
            val source = ModelStorage.getModelDir(context, model.id)
            val version = model.versions.firstOrNull { hasDownloadedModelFiles(source, it) }
            if (installsToRuntime(model.id, sentenceEngineV11, secondOpinion) && version != null) {
                runCatching {
                    installCandidateModel(source, runtime, version) { name, file ->
                        knownCatalogOwner(name, file) != null || isBundledCopy(context, name, file)
                    }
                    setDisabled(context, model.id, false)
                }.onFailure {
                    ok = false
                    com.kingzcheung.xime.util.FileLogger.w("CandidateModels", "第二意见模型未应用：${it.message}")
                }
                if (ok && !hasDownloadedModelFiles(runtime, version)) ok = false
            } else {
                if (!SettingsPreferences.getPrefsPublic(context).getBoolean(disabledKey(model.id), false))
                    setDisabled(context, model.id, true)
                model.versions.flatMap { it.files }.map { it.name }.distinct().forEach { name ->
                    val file = modelDownloadFile(runtime, name)
                    if (file.isFile && matchesAnyVersion(model, name, file) && !file.delete()) ok = false
                }
            }
        }
        return ok
    }

    /**
     * [replaceUnknown]：用户在模型页看过提示、确认替换认不出版本的同名文件（[unknownRuntimeFiles]）。
     * 只有模型页的这一步传 true；自动更新、默认模型准备、启动时应用都不替换用户的文件。
     */
    fun installDownloaded(context: Context, model: ModelInfo, version: ModelVersion, replaceUnknown: Boolean = false) {
        // 与开关切换、部署、删模型同一串行域：部署锁在外、装卸锁在内（锁序见 installLock）。
        // 调用方持模型 guard 时顺序是 guard → 部署锁 → 装卸锁，和删模型一致，不死锁。
        synchronized(RimeConfigHelper.deploymentLock) {
            synchronized(installLock) { installDownloadedLocked(context, model, version, replaceUnknown) }
        }
        // 语法增强清理会走删除总闸（先拿语法模型的 guard），不能在部署/装卸锁里调，
        // 免得和持 guard 等部署锁的下载打架；它自己进同一串行域复核后删。
        if (model.id in CandidateModelCatalog.ALL_SENTENCE_TIERS &&
            installsToRuntime(context, model.id)) dropSupersededGrammar(context)
    }

    private fun installDownloadedLocked(context: Context, model: ModelInfo, version: ModelVersion, replaceUnknown: Boolean) {
        // 先同步开关标记，装卸全程标记和开关一致（见 SECOND_OPINION_MARKER）。
        // 写标记失败要报错回滚（5.10）：标记和开关不一致时原生会误判第二意见开/关，不能装作没事。
        check(syncSwitchMarkers(context)) { "开关标记写入失败，模型未安装，请重试" }
        // 下载哪档就把那一代的选定档记成哪档（2.0.68）：生效组马上装上它，
        // 非生效组切开关过去时也装它，不按存档时间猜。自动更新只下在用档，记的还是它自己。
        SentenceTierSwitch.targetEngineV11(model.id)?.let { groupV11 ->
            SettingsPreferences.setPreferredSentenceTier(context, groupV11, model.id)
        }
        // 非生效组（或第二意见开关没打开）：下载只存 models/<id>/ 并禁用，不装 rime/、不删跨组下载；
        // 切到生效组时由 installAvailable 装上。用户主动下载也不例外，生效与否只看开关。
        if (!installsToRuntime(context, model.id)) {
            setDisabled(context, model.id, true)
            return
        }
        // 用户主动安装时，同名文件若是目录里的已知内容（旧格式、或二选一的另一档）、安装包自带的那份，
        // 或以前的安装包带过的那份，属于 CyIME 自己的文件，直接替换。
        installCandidateModel(ModelStorage.getModelDir(context, model.id), File(context.filesDir, "rime"), version) { name, file ->
            val owner = knownCatalogOwner(name, file)
            if (owner != null && owner.id != model.id) setDisabled(context, owner.id, true)
            owner != null || isBundledCopy(context, name, file) || isEarlierBundledCopy(name, file) || replaceUnknown
        }
        setDisabled(context, model.id, false)
        // 同组别的档不自动删（2.0.67）：几档可以并存，不在用的档由用户在模型中心自己卸载。
    }

    /** 启动时清掉被替代或已停用模型留下的文件，免得空间只增不减。 */
    fun dropSupersededDownloads(context: Context) {
        // 清理失败只少腾空间，不能挡住输入法启动。
        // 同组没在用的整句档不在启动时自动删（2.0.67）：几档并存，用户自己卸载。
        runCatching { dropCandidates(context, listOfNotNull(supersededGrammar(context)) + retiredPresent(context)) }
            .onFailure { com.kingzcheung.xime.util.FileLogger.w("CandidateModels", "清理旧模型失败：${it.message}") }
    }

    /**
     * 在同一串行域里删 [candidates]：先按 id 顺序拿齐候选模型的 guard，再进部署锁和装卸锁，
     * 锁内复核每个候选还该不该删（收集候选到拿锁之间状态可能已变），复核不过的不删。
     * 删除走 ModelManager 总闸，它拿的 guard 和部署锁都是本线程已持有的，可重入。
     */
    private fun dropCandidates(context: Context, candidates: List<ModelInfo>) {
        if (candidates.isEmpty()) return
        ModelManager.withModelGuards(candidates.map { it.id }) {
            synchronized(RimeConfigHelper.deploymentLock) {
                synchronized(installLock) {
                    for (model in candidates) {
                        if (model.id == CandidateModelCatalog.GRAMMAR) {
                            if (supersededGrammar(context) != null &&
                                !ModelManager.deleteModel(context, model))
                                com.kingzcheung.xime.util.FileLogger.w("CandidateModels",
                                    "语法增强已被词组模型取代，但未能删除")
                        } else if (retiredPresent(context).any { it.id == model.id }) {
                            // deleteModel 只删认得的完整版本，下载到一半的残余再由
                            // deleteStoredDownload 整个目录清掉。
                            if (!(ModelManager.deleteModel(context, model) &&
                                    ModelManager.deleteStoredDownload(context, model)))
                                com.kingzcheung.xime.util.FileLogger.w("CandidateModels",
                                    "已停用的 ${model.id} 未能删除")
                        }
                    }
                }
            }
        }
    }

    /**
     * 生效组内几档选一：rime/ 里的 t9_ngram.lm 是哪一档的硬链接，同组另一档留在 models/
     * 的下载（100~200 MB）就不再起作用，删掉。不是硬链接（拷贝安装）时无法确认归属，保持原样。
     */
    fun dropUnusedNgramVariant(context: Context) {
        // 只清生效组内没在用的档位；非生效组存着的下载是切回去要用的，跨组一个也不删。
        val tiers = effectiveSentenceTiers(SettingsPreferences.sentenceEngineV11(context))
        val variants = catalog().filter { it.id in tiers }
        val runtime = File(context.filesDir, "rime")
        val active = activeVariant(runtime, variants.map { it to ModelStorage.getModelDir(context, it.id) })
            ?.takeUnless { SettingsPreferences.getPrefsPublic(context).getBoolean(disabledKey(it.id), false) } ?: return
        val downloadedIds = variants.filter { ModelStorage.getModelDir(context, it.id).exists() }.map { it.id }
        for (otherId in unusedVariantIds(active.id, downloadedIds)) {
            val other = variants.first { it.id == otherId }
            if (!ModelManager.deleteStoredDownload(context, other))
                com.kingzcheung.xime.util.FileLogger.w("CandidateModels", "${other.id} 已被 ${active.id} 替代，但未能删除")
        }
    }

    /** 整个条目都已停用（如九键长句增强）且文件还在的模型；自定义同名文件保留，删除时只删认得的。 */
    private fun retiredPresent(context: Context): List<ModelInfo> = catalog().filter { model ->
        if (model.versions.isEmpty() || !model.versions.all { it.retired }) return@filter false
        // 语法增强在没有九键词组模型时仍参与九键排序，只在装了词组模型后删（supersededGrammar）。
        if (model.id == CandidateModelCatalog.GRAMMAR) return@filter false
        model.versions.flatMap { it.files }.map { it.name }.distinct().any { name ->
            modelDownloadFile(File(context.filesDir, "rime"), name).exists() ||
                modelDownloadFile(ModelStorage.getModelDir(context, model.id), name).exists()
        }
    }

    /**
     * 装了九键词组模型后，解码器用词组模型打分、不再加载语法增强，390 MB 白占空间：自动删掉。
     * 需要时可在商店重新下载（删掉词组模型后它会重新起作用）。
     */
    fun dropSupersededGrammar(context: Context) {
        dropCandidates(context, listOfNotNull(supersededGrammar(context)))
    }

    /** 已被整句模型替代、可以删的语法增强；还该留着时 null。只读判定，删除在 [dropCandidates] 锁内复核。 */
    private fun supersededGrammar(context: Context): ModelInfo? {
        val runtime = File(context.filesDir, "rime")
        val ngramInstalled = catalog()
            .filter { it.id in CandidateModelCatalog.ALL_SENTENCE_TIERS }
            .any { model -> model.versions.any { hasDownloadedModelFiles(runtime, it) } }
        if (!ngramInstalled) return null
        val grammar = catalog().firstOrNull { it.id == CandidateModelCatalog.GRAMMAR } ?: return null
        val modelDir = ModelStorage.getModelDir(context, grammar.id)
        val names = grammar.versions.flatMap { it.files }.map { it.name }.distinct()
        if (names.none { File(runtime, it).isFile || File(modelDir, it).isFile }) return null
        // 用户从文件导入的同版万象模型也会匹配目录哈希，不能据此判定它属于九键。
        if (names.any { name ->
                val file = File(runtime, name)
                file.isFile && !File(modelDir, name).isFile && !isBundledCopy(context, name, file)
            }) return null
        val manifest = File(runtime, ".cyime-bundled-manifest").takeIf { it.isFile }?.readText().orEmpty()
        if (hasExternalGrammarConsumer(runtime,
                com.kingzcheung.xime.rime.RimePaths.activeBuild(context), manifest, names)) return null
        return grammar
    }

    /** rime/t9_ngram.lm 是用户自己放的（目录、安装包都认不出）：引擎照样读它，保底不去覆盖下载。 */
    @Volatile private var customRuntimeChecked: Pair<String, Boolean>? = null
    internal fun hasCustomRuntimeSentenceModel(context: Context): Boolean {
        val file = File(context.filesDir, "rime/t9_ngram.lm")
        if (!file.isFile) return false
        val signature = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        customRuntimeChecked?.takeIf { it.first == signature }?.let { return it.second }
        val custom = knownCatalogOwner("t9_ngram.lm", file) == null &&
            !isBundledCopy(context, "t9_ngram.lm", file) && !isEarlierBundledCopy("t9_ngram.lm", file)
        customRuntimeChecked = signature to custom
        return custom
    }

    private fun matchesAnyVersion(model: ModelInfo, name: String, file: File): Boolean = model.versions.any { version ->
        version.files.any { info -> info.name == name && info.sizeBytes == file.length() &&
            runCatching { verifyModelDigest(file, info.sha256) }.isSuccess }
    }

    private fun knownCatalogOwner(name: String, file: File): ModelInfo? =
        catalog().firstOrNull { matchesAnyVersion(it, name, file) }

    /**
     * rime/ 里和 [model] 同名、却认不出是哪一版的文件：不是模型目录里任何一档的任何一版，也不是安装包带过的那份，
     * 多半是用户自己放的或从别处拷来的。它挡着下载的这一版装不上（[installDownloaded] 默认不覆盖），
     * 模型页要把它列出来，让用户选择替换或删除（11-28：以前不显示，点获取下载完又回到获取，删也删不掉）。
     */
    fun unknownRuntimeFiles(context: Context, model: ModelInfo): List<String> {
        if (model.category != ModelCategory.CANDIDATE) return emptyList()
        val runtime = File(context.filesDir, "rime")
        // 网上模型目录补了新版本后，原来认不出的文件可能认得了。
        val catalogPrint = catalog().flatMap { it.versions }.flatMap { it.files }.joinToString(",") { it.sha256 }.hashCode()
        return model.versions.flatMap { it.files }.map { it.name }.distinct().filter { name ->
            val file = runCatching { modelDownloadFile(runtime, name) }.getOrNull()?.takeIf { it.isFile }
                ?: return@filter false
            val key = "${file.absolutePath}|${model.id}"
            val signature = "${file.length()}:${file.lastModified()}:$catalogPrint"
            unknownChecked[key]?.takeIf { it.first == signature }?.let { return@filter it.second }
            val unknown = !matchesAnyVersion(model, name, file) && knownCatalogOwner(name, file) == null &&
                !isBundledCopy(context, name, file) && !isEarlierBundledCopy(name, file)
            if (file.length() >= UNKNOWN_CACHE_MIN_BYTES) unknownChecked[key] = signature to unknown
            unknown
        }
    }

    /** 用户确认后删掉 [unknownRuntimeFiles] 认出的文件；CyIME 认得的同名文件一个也不动。没有可删的也算成功。 */
    fun removeUnknownRuntimeFiles(context: Context, model: ModelInfo): Boolean =
        // 与安装、开关、部署同一串行域（锁序见 installLock）：认文件和删文件之间不许别人装卸。
        synchronized(RimeConfigHelper.deploymentLock) {
            synchronized(installLock) {
                val runtime = File(context.filesDir, "rime")
                unknownRuntimeFiles(context, model).all { name ->
                    val file = modelDownloadFile(runtime, name)
                    !file.exists() || file.delete()
                }
            }
        }

    /**
     * 显式删除只删哈希认得出属于 [model] 的 rime/ 文件；认不出的（生效组另一档的同名文件、
     * 用户自己放的）留在 rime/，不挡存档删除——以前任一同名文件认不出就整单返回 false，
     * 非生效组存档永远删不掉。认得出但同时属于生效中另一模型的文件（如各档共用的
     * t9_rerank.vocab）也留着，删非生效档不能把生效档的文件带走。
     * 返回认得出且该删的文件是否都删掉了；留下的认不出文件不算失败。
     * 先把要删的文件挪到同目录备份名，全部挪走才真删并置 disabled；任一步失败把已挪的
     * 挪回原处、disabled 不动，模型入口和文件都恢复原状，能重试。
     */
    fun removeRuntimeCopy(context: Context, model: ModelInfo): Boolean {
        val root = File(context.filesDir, "rime")
        // 任一已知版本（含旧格式）都算本条目的内容，才能删掉老版本留下的文件。
        val files = model.versions.flatMap { it.files }.map { it.name }.distinct()
            .map { it to modelDownloadFile(root, it) }
        val removable = runtimeFilesToRemove(files.map { it.first },
            exists = { name -> files.first { it.first == name }.second.isFile },
            matchesMine = { name -> matchesAnyVersion(model, name, files.first { it.first == name }.second) },
            // 生效中另一模型也认这个文件（共用 vocab、同一重排模型）：留给它。
            matchesEffectiveOther = { name ->
                val file = files.first { it.first == name }.second
                catalog().any { other ->
                    other.id != model.id && installsToRuntime(context, other.id) &&
                        matchesAnyVersion(other, name, file)
                }
            })
        val moved = mutableListOf<Pair<File, File>>() // 备份文件 to 原文件
        fun restore() {
            for ((backup, original) in moved.asReversed()) {
                if (backup.exists() && !original.exists() &&
                    runCatching { Files.move(backup.toPath(), original.toPath()) }.isFailure)
                    com.kingzcheung.xime.util.FileLogger.w("CandidateModels",
                        "删除失败后恢复 ${original.name} 没成功，备份留在 ${backup.name}")
            }
        }
        for (name in removable) {
            val file = files.first { it.first == name }.second
            if (!file.exists()) continue
            val backup = File(file.parentFile, ".${file.name}.${UUID.randomUUID()}.backup.installing")
            if (runCatching { Files.move(file.toPath(), backup.toPath()) }.isFailure) {
                restore()
                return false
            }
            moved += backup to file
        }
        // 全部挪走才真删备份；删备份失败同样恢复还没删的，disabled 不置。
        val undeleted = moved.filter { (backup, _) -> backup.exists() && !backup.delete() }
        if (undeleted.isNotEmpty()) {
            moved.retainAll(undeleted.toSet())
            restore()
            return false
        }
        setDisabled(context, model.id, true)
        return true
    }
}

/** [removeRuntimeCopy] 的纯判定：只删存在、哈希认得出属于要删模型、且不属于生效中另一模型的文件。 */
internal fun runtimeFilesToRemove(
    names: List<String>,
    exists: (String) -> Boolean,
    matchesMine: (String) -> Boolean,
    matchesEffectiveOther: (String) -> Boolean,
): List<String> = names.filter { exists(it) && matchesMine(it) && !matchesEffectiveOther(it) }

/** 自定义或外部方案仍引用同一个模型时，保留文件，即使它原本由模型管理页下载。 */
internal fun hasExternalGrammarConsumer(runtime: File, build: File, bundledManifest: String, grammarFiles: List<String>): Boolean {
    val names = grammarFiles.map { it.removeSuffix(".gram") }
    return runtime.listFiles()?.any { source ->
        if (!source.name.endsWith(".schema.yaml") && !source.name.endsWith(".custom.yaml")) return@any false
        if (isBundledCopy(bundledManifest, source.name, source)) return@any false
        // 同时检查编译后的方案，涵盖通过 __include 间接引用的模型。
        listOf(source, File(build, source.name)).any { file ->
            file.isFile && file.useLines { lines -> lines.any { line -> names.any { it in line } } }
        }
    } ?: true
}

/**
 * 以前的公开安装包带过、模型目录里又没有的文件（哈希 to 大小）。安装包换掉或不再带它以后，它留在 rime/ 里继续用
 * （BundledRimeSync 不删包里去掉的文件），但新安装包的清单里已经没有它，会被当成用户自己的同名文件，
 * 下载目录里的九键词组模型时装不上。1.15.73 完整版带的 t9_ngram.lm（110 MB）就是这样。
 * 以后公开包带的九键模型不在模型目录里时，把它加到这里。
 */
internal val EARLIER_BUNDLED_FILES: Map<String, List<Pair<String, Long>>> = mapOf(
    "t9_ngram.lm" to listOf("eaa084e142bdeed0b82fb15969992d7a726a6631f24cc594c81d0b773c91a5da" to 109685746L),
)

/** [file] 是以前的安装包带过的那份（大小和哈希都一致），不是用户自己的文件。 */
internal fun isEarlierBundledCopy(
    name: String, file: File, known: Map<String, List<Pair<String, Long>>> = EARLIER_BUNDLED_FILES,
): Boolean = file.isFile && known[name].orEmpty().any { (sha256, size) ->
    file.length() == size && runCatching { verifyModelDigest(file, sha256) }.isSuccess
}

/** [file] 与安装包清单里同名条目的大小和哈希一致。 */
internal fun isBundledCopy(manifest: String, name: String, file: File): Boolean {
    val entry = manifest.lineSequence().map { it.split('\t') }.firstOrNull { it.size == 4 && it[3] == name } ?: return false
    return file.isFile && file.length() == entry[1].toLongOrNull() &&
        runCatching { verifyModelDigest(file, entry[0]) }.isSuccess
}

/** rime/ 里的词组模型和哪一档的下载是同一个文件（硬链接）；都不是时返回 null。 */
internal fun activeVariant(runtime: File, variants: List<Pair<ModelInfo, File>>): ModelInfo? {
    val name = variants.firstOrNull()?.first?.files?.firstOrNull()?.name ?: return null
    val installed = modelDownloadFile(runtime, name).takeIf { it.isFile } ?: return null
    return variants.firstOrNull { (_, dir) ->
        val stored = modelDownloadFile(dir, name)
        stored.isFile && runCatching { Files.isSameFile(stored.toPath(), installed.toPath()) }.getOrDefault(false)
    }?.first
}

/**
 * [existing] 已校验与 [source] 内容相同：不是同一个文件时，原子地换成 [source] 的硬链接。
 * 换不了（存储不支持硬链接等）就保持原样，内容本来就对，只是少省一份空间。
 */
internal fun relinkSameContent(source: File, existing: File) {
    if (runCatching { Files.isSameFile(source.toPath(), existing.toPath()) }.getOrDefault(true)) return
    val temporary = File(existing.parentFile, ".${existing.name}.${UUID.randomUUID()}.installing")
    try {
        Files.createLink(temporary.toPath(), source.toPath())
        Files.move(temporary.toPath(), existing.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    } catch (_: Exception) {
    } finally { temporary.delete() }
}

/** Validate the complete source before publishing any file; preserve unknown destination content. */
internal fun installCandidateModel(
    source: File, runtime: File, version: ModelVersion,
    /** 已有同名但内容不同的文件可否替换；默认保留（启动时自动应用不替换任何文件）。 */
    canReplace: (name: String, existing: File) -> Boolean = { _, _ -> false },
): Boolean {
    // Installed hardlinks share exactly the already-verified downloaded bytes, without rehashing
    // hundreds of megabytes every time the settings or IME prepares existing resources.
    if (hasDownloadedModelFiles(source, version) && version.files.all { info ->
            runCatching { Files.isSameFile(modelDownloadFile(source, info.name).toPath(),
                modelDownloadFile(runtime, info.name).toPath()) }.getOrDefault(false)
        }) return false
    validateDownloadedModel(source, version)
    val replaced = mutableSetOf<String>()
    val missing = version.files.filter { info ->
        val existing = modelDownloadFile(runtime, info.name)
        if (existing.exists()) {
            // 内容一样却是另一份拷贝（安装包带的那份、或从别处拷来的）：换成指向下载的硬链接，
            // 不然同一个模型白占两份空间（九键词组模型约 200 MB），而且每次启动都要把两份各算一遍哈希。
            try { verifyModelDigest(existing, info.sha256); relinkSameContent(findModelFile(source, version, info.name), existing); false }
            catch (error: IOException) {
                if (!canReplace(info.name, existing))
                    throw IOException("保留已有不同版本的 ${info.name}，未覆盖；请先移走该文件后重试", error)
                replaced += info.name
                true
            }
        } else true
    }
    if (missing.isEmpty()) return false
    runtime.mkdirs()
    val pending = mutableListOf<Triple<File, File, String>>() // 临时文件 to 目标 to 清单名
    val published = mutableListOf<File>()
    val backups = mutableListOf<Pair<File, File>>() // 旧文件备份 to 原目标
    try {
        // Publish the vocabulary before ONNX so an active resolver never sees a model without it.
        for (info in missing.sortedBy { it.name.endsWith(".onnx") }) {
            val input = findModelFile(source, version, info.name)
            val destination = modelDownloadFile(runtime, info.name)
            destination.parentFile?.mkdirs()
            val temporary = File(destination.parentFile, ".${destination.name}.${UUID.randomUUID()}.installing")
            pending += Triple(temporary, destination, info.name)
            try { Files.createLink(temporary.toPath(), input.toPath()) }
            catch (_: Exception) { input.copyTo(temporary, overwrite = true) }
            verifyModelDigest(temporary, info.sha256)
        }
        for ((temporary, destination, name) in pending) {
            // 新文件已全部校验通过，才挪走要替换的旧文件；旧文件先备份不真删，
            // 发布一半失败时能把已发布的撤掉、旧文件挪回，不留新旧混合。
            if (name in replaced && destination.exists()) {
                val backup = File(destination.parentFile,
                    ".${destination.name}.${UUID.randomUUID()}.backup.installing")
                Files.move(destination.toPath(), backup.toPath())
                backups += backup to destination
            }
            // A link publishes atomically without replacing a destination created after preflight.
            try { Files.createLink(destination.toPath(), temporary.toPath()) }
            catch (exists: FileAlreadyExistsException) { throw exists }
            catch (_: UnsupportedOperationException) { Files.move(temporary.toPath(), destination.toPath()) }
            catch (error: IOException) {
                if (destination.exists()) throw error
                // No REPLACE_EXISTING / ATOMIC_MOVE: preserve competing files on linkless storage.
                Files.move(temporary.toPath(), destination.toPath())
            }
            published += destination
        }
        // 全部发布成功才真删旧文件备份；删不掉的 .installing 残留由下次装卸清理。
        backups.forEach { it.first.deleteRecursively() }
        return true
    } catch (error: Throwable) {
        // 收尾（条 15：Error 也一样）：撤掉已发布的新文件，旧文件备份挪回原处，
        // 恢复发布前状态再把原异常抛出去，不留新旧混合。
        for (destination in published.asReversed()) destination.delete()
        for ((backup, destination) in backups.asReversed()) {
            if (backup.exists() && runCatching {
                    if (destination.exists()) destination.delete()
                    Files.move(backup.toPath(), destination.toPath())
                }.isFailure)
                error.addSuppressed(IOException("发布失败后恢复旧的 ${destination.name} 没成功，备份留在 ${backup.name}"))
        }
        throw error
    } finally { pending.forEach { it.first.delete() } }
}
