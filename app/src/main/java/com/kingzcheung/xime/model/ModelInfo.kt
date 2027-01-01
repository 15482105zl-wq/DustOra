package com.kingzcheung.xime.model

enum class ModelCategory {
    CANDIDATE,
    ASR,
    HANDWRITING,
    /** 声纹模型：字幕模式分说话人用，不是语音识别模型。 */
    SPEAKER,
    /**
     * 某种语言打字要下载的数据：补全词表、词库、转换引擎、手写模板。模型页「语言」一栏只放这些，
     * 每一项归哪种语言登记在 [com.kingzcheung.xime.settings.LanguagePacks]（LanguagePackPlacementTest 把关）。
     */
    LANGUAGE,
    OTHER
}

data class ModelFile(
    val name: String,
    val downloadUrl: String,
    val sha256: String = "",
    val sizeBytes: Long = 0,
    /** 内容完全相同的其他下载地址；按 [DownloadMirrors] 的线路偏好排序后依次尝试。 */
    val mirrors: List<String> = emptyList(),
)

/** 单个模型版本：文件清单 + 归档 + 元信息。 */
data class ModelVersion(
    val version: String = "",
    val date: String = "",
    val changelog: String = "",
    val files: List<ModelFile> = emptyList(),
    val archiveUrl: String? = null,
    val size: String = "",
    val sha256: String = "",
    /** 与 [archiveUrl] 内容相同的其他归档地址。 */
    val archiveMirrors: List<String> = emptyList(),
    /** 已退役：只用来认出、删除设备上的旧文件，商店不再提供下载。 */
    val retired: Boolean = false,
    /** 同代可选变体指向的推荐版（如整句完整档 6 层旧版 v10d-dr5pro 之于最新 8 层 v10d-r6pro）：
     * 两者同代、只是配置不同，互不算更新，装变体也不锁定。null 表示普通版本。 */
    val variantOf: String? = null,
)

data class ModelInfo(
    val id: String,
    val name: String,
    val description: String,
    val category: ModelCategory,
    val versions: List<ModelVersion> = emptyList(),
    val size: String = ""
) {
    /** 默认取第一个版本（索引中第一个为最新）。 */
    fun resolvedVersion(): ModelVersion? = versions.firstOrNull()

    /** 兼容访问器：委托到默认版本，现有 ModelManager/ModelDownloader 逻辑不感知版本。 */
    val files: List<ModelFile> get() = resolvedVersion()?.files ?: emptyList()
    val archiveUrl: String? get() = resolvedVersion()?.archiveUrl

    /** 商店里可下载的版本；全部退役的条目不在商店出现，只在模型管理里供删除。 */
    val downloadableVersions: List<ModelVersion> get() = versions.filterNot { it.retired }

    /** 默认推荐版：可下载列表第一版（目录越靠前越新，如完整档最新 8 层 v10d-r6pro）。 */
    fun recommendedVersion(): ModelVersion? = downloadableVersions.firstOrNull()

    /**
     * 详情页/卡片默认打勾的版本：默认推荐最新版（boss 2027-01-01：默认打勾还是 6 层旧的，
     * 用户只下打勾的，会下错）；只有用户亲手锁定了装着的旧版才打勾那一版，尊重他的选择。
     * 装着推荐版时打勾推荐版（退出重进不跳回旧版）。
     */
    fun defaultSelectedVersion(installedVersion: String?, pinnedVersion: String?): String =
        pinnedVersion?.takeIf {
            it == installedVersion && downloadableVersions.any { v -> v.version == it }
        } ?: recommendedVersion()?.version ?: installedVersion.orEmpty()
}

sealed class ModelDownloadState {
    data object Idle : ModelDownloadState()
    data class Downloading(
        val progress: Float,
        val bytesDownloaded: Long,
        val totalBytes: Long
    ) : ModelDownloadState()
    data class Error(val message: String) : ModelDownloadState()
    data object Complete : ModelDownloadState()
}
