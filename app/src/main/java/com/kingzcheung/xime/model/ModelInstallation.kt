package com.kingzcheung.xime.model

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

internal fun findModelFile(directory: File, version: ModelVersion, name: String): File {
    val direct = modelDownloadFile(directory, name)
    return if (direct.isFile || version.archiveUrl == null) direct else directory.walkTopDown()
        .firstOrNull { it.isFile && it.name == name } ?: direct
}

internal fun hasDownloadedModelFiles(directory: File, version: ModelVersion): Boolean =
    version.files.isNotEmpty() && version.files.all { info ->
        val file = findModelFile(directory, version, info.name)
        file.isFile && file.length() > 0 && (info.sizeBytes <= 0 || file.length() == info.sizeBytes)
    }

/** 优先按记录的市场版本检查，兼容早期尚未保存版本号的完整模型。 */
internal fun installedModelVersion(directory: File, model: ModelInfo, installedVersion: String?): ModelVersion? {
    val recorded = model.versions.firstOrNull { it.version == installedVersion }
    val matches = model.versions.filter { hasDownloadedModelFiles(directory, it) }
    if (matches.size > 1) {
        // 几版大小都对得上（手写模型三版都是 7,001,270 字节，变体与默认版也可能同大小）：
        // 只看大小、或只信记录的版本号，都会认错版（旧版认成最新永远不推更新，
        // 变体认成默认版又反过来报更新）。这时算哈希区分：文件哈希全对上的那版才是装着的；
        // 没有哈希可查的版本不算「对上」，免得它靠空白校验抢先。都对不上才退回记录版/目录第一版。
        val verified = matches.filter { version ->
            version.files.any { it.sha256.isNotBlank() } && version.files.all { info ->
                info.sha256.isBlank() || runCatching {
                    verifyModelDigest(findModelFile(directory, version, info.name), info.sha256)
                }.isSuccess
            }
        }
        if (verified.isNotEmpty()) return verified.firstOrNull { it == recorded } ?: verified.first()
        return matches.firstOrNull { it == recorded } ?: matches.first()
    }
    if (matches.size == 1) return matches.first()
    // 记录的版本文件都在、大小只差一点（上游同版本号重新导出，如声纹模型差 1 字节、权重没变）：
    // 算装着，不逼用户重下几十 MB，也不在模型中心显示未下载。
    if (recorded != null && recorded.files.isNotEmpty() && recorded.files.all { info ->
            val file = findModelFile(directory, recorded, info.name)
            file.isFile && file.length() > 0 &&
                (info.sizeBytes <= 0 || kotlin.math.abs(file.length() - info.sizeBytes) <= 1024L)
        }) return recorded
    return null
}

/** 只串行最终安装与删除，网络下载期间不占用此锁。 */
internal class ModelInstallGuard {
    private var deletionGeneration = 0L
    @Volatile var completionRevision = 0L
        private set

    @Synchronized fun currentGeneration(): Long = deletionGeneration

    @Synchronized fun install(
        generation: Long, staging: File, destination: File,
        isStillRequested: () -> Boolean = { true }, onInstalled: () -> Unit,
    ): Boolean {
        if (generation != deletionGeneration || !isStillRequested()) return false
        installDownloadedModel(staging, destination)
        onInstalled()
        completionRevision++
        return true
    }

    /** Retry a verified cache through the same cancellation/deletion boundary as a download. */
    @Synchronized fun applyExisting(
        generation: Long, isStillRequested: () -> Boolean = { true }, onInstalled: () -> Unit,
    ): Boolean {
        if (generation != deletionGeneration || !isStillRequested()) return false
        onInstalled()
        completionRevision++
        return true
    }

    @Synchronized fun delete(action: () -> Boolean): Boolean {
        deletionGeneration++
        return action()
    }
}

internal fun modelDownloadFile(directory: File, name: String): File {
    val root = directory.canonicalFile
    val file = File(root, name).canonicalFile
    if (name.isBlank() || name.startsWith('/') || name.startsWith('\\') ||
        Regex("^[A-Za-z]:").containsMatchIn(name) || file == root || !file.toPath().startsWith(root.toPath())) {
        throw IOException("模型文件路径超出下载目录")
    }
    return file
}

internal fun verifyModelDigest(file: File, expected: String) {
    if (expected.isBlank()) return // 兼容尚未提供校验值的原版市场条目。
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        var length = input.read(buffer)
        while (length >= 0) {
            if (length > 0) digest.update(buffer, 0, length)
            length = input.read(buffer)
        }
    }
    val actual = digest.digest().joinToString("") { "%02x".format(it) }
    if (!actual.equals(expected, ignoreCase = true)) throw IOException("模型校验失败：${file.name}")
}

internal fun validateDownloadedModel(directory: File, version: ModelVersion) {
    if (version.files.isEmpty()) throw IOException("模型没有文件清单")
    version.files.forEach { info ->
        val direct = modelDownloadFile(directory, info.name)
        val file = if (direct.isFile) direct else directory.walkTopDown()
            .firstOrNull { it.isFile && it.name == info.name } ?: direct
        if (!file.isFile || file.length() == 0L || (info.sizeBytes > 0 && file.length() != info.sizeBytes)) {
            throw IOException("模型文件不完整：${info.name}")
        }
        verifyModelDigest(file, info.sha256)
    }
}

/** 完整下载并校验后才替换，网络失败不会覆盖用户正在使用的市场模型。 */
internal fun installDownloadedModel(staging: File, destination: File) {
    destination.parentFile?.mkdirs()
    val backup = File(destination.parentFile, ".${destination.name}-${UUID.randomUUID()}.previous")
    val hadPrevious = destination.exists()
    if (hadPrevious && !destination.renameTo(backup)) throw IOException("无法保留原模型")
    if (!staging.renameTo(destination)) {
        if (hadPrevious && !backup.renameTo(destination)) {
            throw IOException("安装失败，原模型保留在 ${backup.name}")
        }
        throw IOException("无法安装模型")
    }
    if (hadPrevious) backup.deleteRecursively()
}
