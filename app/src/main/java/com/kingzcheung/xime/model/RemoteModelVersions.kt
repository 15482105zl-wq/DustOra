package com.kingzcheung.xime.model

import android.content.Context
import android.os.SystemClock
import java.io.File

/**
 * 网上模型目录（store/models/index.yaml，魔搭和 GitHub 各一份）里内置模型的新版本（11-19）。
 *
 * 以前模型版本只写在 App 里（[BuiltinModelCatalog]），重新训练的手写模型要发新版 App 才看得到。现在打开模型管理、
 * Wi-Fi 下自动更新检查时读这份目录：内置模型有更新的版本就排在最前面，显示「更新」，下载、核对、替换照旧。
 * 只认 App 里已有的模型，只收每个文件（和压缩包）都写了 sha256、地址都是 https 的版本；读不到目录时照旧只用内置版本。
 * 读到的目录在本机存一份，下次启动先用它：没网时已经换上的新版本照样认得出。
 */
internal object RemoteModelVersions {
    private const val CACHE = "remote_models_index.yaml"
    /** 打开模型管理、网络变化都会调到：两次联网读目录至少隔这么久。 */
    private const val MIN_INTERVAL_MS = 10 * 60 * 1000L
    @Volatile private var lastFetch = 0L

    /**
     * [remote] 里 [builtin] 没有的版本放到最前面（目录里越靠前越新）；不认识的模型、没写全校验值的版本不要。
     * 网上目录只给数据（#498）：带程序库的模型（拍照识别引擎、日语引擎）只用 App 里写死的版本，
     * 网上的版本里有程序文件的也不要。下载哪份原生代码不能由服务器决定。
     */
    fun merge(builtin: List<ModelInfo>, remote: List<ModelInfo>): List<ModelInfo> {
        val byId = remote.groupBy { it.id }
        return builtin.map { model ->
            if (model.versions.any(::carriesCode)) return@map model
            // 全退役的模型不许远程复活：上游索引还列着也不能把已停用的模型重新推给用户自动下载。
            if (model.downloadableVersions.isEmpty()) return@map model
            val remoteVersions = byId[model.id].orEmpty().flatMap { it.versions }
            // 远程对 App 已有版本只许补 retired / variantOf 标记（文件清单仍以 App 内置为准，
            // 服务器改不了已发版版本的下载内容）：标了退役的立刻离开可下载列表，
            // 标了变体的按变体排，不再冒充最新版。
            val builtinVersions = model.versions.map { version ->
                val marks = remoteVersions.filter { it.version == version.version }
                if (marks.isEmpty()) version else version.copy(
                    retired = version.retired || marks.any { it.retired },
                    variantOf = version.variantOf
                        ?: marks.firstNotNullOfOrNull { it.variantOf?.takeIf(String::isNotBlank) },
                )
            }
            val known = model.versions.mapTo(HashSet()) { it.version }
            val extra = remoteVersions
                .filter { it.version.isNotBlank() && !it.retired && it.version !in known && pinned(it) && !carriesCode(it) &&
                    generationAllowed(model.id, it.version) &&
                    fileSetAllowed(model, it) &&
                    !coveredByBuiltin(it, model.versions) }
                .distinctBy { it.version }
            if (extra.isEmpty() && builtinVersions == model.versions) return@map model
            // 排在最前面的才算最新版：普通新版照旧排最前；同代变体排到它指向的默认版后面，
            // 代际比内置最新版还低的排到最后（留作手动回退，自动更新按目录顺序不会选它，
            // 不会把装着的现行代静默降回去）。
            val latestGeneration = builtinVersions.firstOrNull { !it.retired }
                ?.let { ModelAutoUpdater.sentenceGeneration(it.version) }
            fun lowerGeneration(version: ModelVersion): Boolean {
                if (model.id !in CandidateModelCatalog.ALL_SENTENCE_TIERS) return false
                val generation = ModelAutoUpdater.sentenceGeneration(version.version) ?: return false
                return latestGeneration != null && generation < latestGeneration
            }
            val merged = extra.filter { it.variantOf == null && !lowerGeneration(it) }
                .toMutableList()
            merged += builtinVersions
            for (version in extra.filter { it.variantOf != null || lowerGeneration(it) }) {
                val target = version.variantOf?.let { of ->
                    merged.indexOfFirst { it.version == of }
                } ?: -1
                if (target >= 0) merged.add(target + 1, version) else merged += version
            }
            // 内置版本被远程标成变体、又排在它指向的默认版前面时，挪到默认版后面，
            // 免得它继续占着最新版、自动更新把人换到变体上。
            for (variant in merged.filter { it.variantOf != null }) {
                val at = merged.indexOf(variant)
                val target = merged.indexOfFirst { it.version == variant.variantOf }
                if (target >= 0 && at < target) {
                    merged.removeAt(at)
                    merged.add(merged.indexOfFirst { it.version == variant.variantOf } + 1, variant)
                } else if (target < 0 && merged.firstOrNull { !it.retired } == variant &&
                    merged.any { !it.retired && it.variantOf == null }) {
                    // 指向的默认版不在目录里：变体不许单独占最新版，挪到最后仍可手动选。
                    merged.removeAt(at)
                    merged += variant
                }
            }
            model.copy(versions = merged)
        }
    }

    /**
     * 网上这一版的文件 App 里某个在用的版本都带着（同名同 sha256）：它不是更新的版本，只是 App 发版前目录里的旧写法。
     * 1.16.11 内置整句模型 v10d-dr5pro = v10d 的 t9_ngram.lm + 重排两个文件，目录里还只写着 v10d（只有 .lm）：
     * 不挡的话 v10d 排到最前面成了「最新」，Wi-Fi 下自动把 v10d-dr5pro「更新」成少了重排的 v10d。
     */
    internal fun coveredByBuiltin(version: ModelVersion, builtin: List<ModelVersion>): Boolean {
        if (version.files.isEmpty()) return false
        val wanted = version.files.map { it.name to it.sha256.lowercase() }
        return builtin.any { known ->
            known.files.map { it.name to it.sha256.lowercase() }.toSet().containsAll(wanted)
        }
    }

    /**
     * 整句模型代际过滤（2.0.64）：现行三档只收 10 代及以前的版本，网上目录把 v11 版写进旧 ID
     * 也进不来，不会静默换代；新引擎四档只收 11 代，旧版和下一代都不要（下一代等发新版 App 再上）。
     * 第二意见（v2-orth35）和非整句模型不按整句代际过滤。现行档版本号认不出代际时照旧收，
     * 自动更新那边另有认不出就不静默换的守卫（ModelAutoUpdater.autoUpdateBlocked）。
     */
    internal fun generationAllowed(id: String, version: String): Boolean {
        val generation = ModelAutoUpdater.sentenceGeneration(version)
        return when (id) {
            // 认不出代际的远程版不进现行档：叫 2026-final 的新一代版不能绕过跨代防线。
            in CandidateModelCatalog.NGRAM_TIERS -> generation != null && generation <= 10
            in CandidateModelCatalog.NGRAM_TIERS_V11 -> generation == 11
            else -> true
        }
    }

    /**
     * 远程新版的文件名集合必须和内置可下载版一致（5.13，整句档和第二意见）：
     * 少一个重排文件、多一个没见过的文件，整版不要。哈希由 [pinned] 核对格式、
     * 下载时逐文件验 sha256；同名版本的文件清单以 App 内置为准，服务器改不了。
     * 其它模型照旧（文件构成随版本变是常事）。
     */
    internal fun fileSetAllowed(model: ModelInfo, version: ModelVersion): Boolean {
        if (model.id !in CandidateModelCatalog.ALL_SENTENCE_TIERS &&
            model.id != CandidateModelCatalog.SECOND_OPINION) return true
        val expected = model.downloadableVersions.firstOrNull()?.files?.map { it.name }?.toSet()
            ?: return false
        return version.files.map { it.name }.toSet() == expected
    }

    internal fun pinned(version: ModelVersion): Boolean {
        if (version.retired || version.files.isEmpty()) return false
        val archive = version.archiveUrl
        if (archive != null && (!https(archive) || !sha(version.sha256) || !version.archiveMirrors.all(::https))) return false
        // 文件清单重名会后写覆盖先写、校验必挂，整版不要。
        if (version.files.map { it.name }.distinct().size != version.files.size) return false
        return version.files.all { file ->
            sha(file.sha256) && file.sizeBytes > 0 && (archive != null || https(file.downloadUrl)) && file.mirrors.all(::https)
        }
    }

    private val CODE = Regex("""\.(so|dex|jar|apk|odex|vdex|oat)$""", RegexOption.IGNORE_CASE)

    /** 这个版本里有程序文件（原生库、dex、jar、安装包）。 */
    internal fun carriesCode(version: ModelVersion): Boolean = version.files.any { CODE.containsMatchIn(it.name) }

    private fun sha(value: String) = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    private fun https(url: String) = url.startsWith("https://")

    /** 本机存的那份目录；没有或坏了时为空。 */
    fun cached(context: Context): List<ModelInfo> = runCatching {
        File(context.filesDir, CACHE).takeIf { it.isFile }?.readText()?.let(ModelIndexLoader::parseModelsIndex)
    }.getOrNull().orEmpty()

    /** 联网读一次目录并存下来；刚读过返回 null（照旧用手上的）；读不到把真实失败抛出去，不吞。 */
    fun refresh(context: Context, force: Boolean = false): List<ModelInfo>? {
        val now = SystemClock.elapsedRealtime()
        if (!force && lastFetch != 0L && now - lastFetch < MIN_INTERVAL_MS) return null
        lastFetch = now
        // 模型目录跟上游（boss 定版），不读本仓库 store/models 那份旧拷贝。
        val text = ModelIndexLoader.fetchIndexText(com.kingzcheung.xime.settings.UPSTREAM_STORE_BASE_URLS)
        val models = ModelIndexLoader.parseModelsIndex(text).takeIf { it.isNotEmpty() }
            ?: throw java.io.IOException("网上模型目录内容无法解析")
        runCatching {
            val file = File(context.filesDir, CACHE)
            val tmp = File(context.filesDir, "$CACHE.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
        return models
    }
}
