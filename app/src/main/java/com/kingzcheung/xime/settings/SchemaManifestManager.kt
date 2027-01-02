package com.kingzcheung.xime.settings

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class FileConflictInfo(
    val fileName: String,
    val existingSha256: String,
    val newSha256: String,
    val claimedBy: List<String>,
) {
    val isRealConflict: Boolean get() = existingSha256 != newSha256
}

data class UninstallResult(
    val success: Boolean,
    val deletedFiles: Int = 0,
    val manifestExisted: Boolean = true,
    val message: String = "",
)

/**
 * 方案文件清单管理系统：
 * - 全局注册表 (.registry.json)：记录 rime/ 下每个文件被哪些方案声明拥有
 * - 方案清单 (.manifests/{schemeId}.json)：记录单个方案安装的全部文件
 *
 * 用于文件冲突检测、精准卸载、依赖共享追踪。
 */
object SchemaManifestManager {
    private const val TAG = "SchemaManifestManager"
    private const val REGISTRY_FILE = ".registry.json"
    private const val MANIFESTS_DIR = ".manifests"
    private const val REGISTRY_VERSION = 1
    internal val packageMutex = Mutex()
    private const val LOCAL_OWNER = "__local__"

    fun getRegistryFile(context: Context): File =
        File(context.filesDir, REGISTRY_FILE)

    fun getManifestsDir(context: Context): File =
        File(context.filesDir, MANIFESTS_DIR)

    fun getManifestFile(context: Context, schemeId: String): File =
        File(getManifestsDir(context), "$schemeId.json")

    // ── Registry ──

    suspend fun loadRegistry(context: Context): JSONObject = withContext(Dispatchers.IO) {
        loadRegistrySync(context)
    }

    /** 同步读注册表（调用方已持部署锁时用，不切线程免得锁留在旧线程上）。 */
    private fun loadRegistrySync(context: Context): JSONObject {
        val file = getRegistryFile(context)
        return if (!file.exists()) {
            JSONObject().apply {
                put("version", REGISTRY_VERSION)
                put("files", JSONObject())
            }
        } else {
            try {
                JSONObject(file.readText())
            } catch (e: Exception) {
                Log.w(TAG, "registry corrupted, resetting", e)
                JSONObject().apply {
                    put("version", REGISTRY_VERSION)
                    put("files", JSONObject())
                }
            }
        }
    }

    /**
     * registry/manifest 一律原子写：临时文件写好落盘再原子改名，中途被杀不留半截 JSON
     * （半截会被 loadRegistry 当损坏重置、所有权全丢）。写整段进 deploymentLock，
     * 和部署编译、custom.yaml 写同一把锁；回滚的 save 也走这里、不在锁外。
     */
    internal fun writeJsonAtomic(file: File, text: String) =
        CellDictionaryStore.writeAtomic(file, text)

    private fun saveRegistryLocked(context: Context, registry: JSONObject) {
        CustomYamlLock.locked { writeJsonAtomic(getRegistryFile(context), registry.toString(2)) }
    }

    // ── Per-scheme Manifest ──

    suspend fun loadManifest(context: Context, schemeId: String): JSONObject? = withContext(Dispatchers.IO) {
        loadManifestSync(context, schemeId)
    }

    private fun loadManifestSync(context: Context, schemeId: String): JSONObject? {
        val file = getManifestFile(context, schemeId)
        if (!file.exists()) return null
        return try {
            JSONObject(file.readText())
        } catch (e: Exception) {
            Log.w(TAG, "manifest for $schemeId corrupted", e)
            null
        }
    }

    private fun saveManifestLocked(context: Context, schemeId: String, manifest: JSONObject) {
        CustomYamlLock.locked { writeJsonAtomic(getManifestFile(context, schemeId), manifest.toString(2)) }
    }

    private fun deleteManifestLocked(context: Context, schemeId: String) {
        CustomYamlLock.locked { getManifestFile(context, schemeId).delete() }
    }

    suspend fun deleteManifest(context: Context, schemeId: String) {
        withContext(Dispatchers.IO) { deleteManifestLocked(context, schemeId) }
    }

    // ── SHA256 helper ──

    internal fun fileSha256(file: File): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                DigestInputStream(input, digest).use { dis ->
                    val buffer = ByteArray(8192)
                    while (dis.read(buffer) != -1) { }
                }
            }
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } catch (e: Exception) {
            Log.w(TAG, "sha256 failed for ${file.name}", e)
            null
        }
    }

    // ── Conflict Detection ──

    /**
     * 检测待安装方案与已安装方案的文件冲突。
     * 仅报告真正冲突（同名不同内容）；同内容视为共享依赖自动放行。
     *
     * @param newFileSha256 待安装方案中各目标文件的 sha256 映射。
     *   从市场包的归档内容计算得到，而非从 rime/ 目录下已有文件计算。
     * @param overwriteUserConfig 为 true 时（本地主动导入压缩包），会覆盖的个人配置
     *   （如 `xime.custom.yaml`、`<schema>.custom.yaml`、`themes/`）也纳入冲突列表，避免静默整份替换（#1122）。
     */
    suspend fun detectConflicts(
        context: Context,
        schemeId: String,
        targetFiles: List<String>,
        newFileSha256: Map<String, String> = emptyMap(),
        overwriteUserConfig: Boolean = false,
    ): List<FileConflictInfo> = withContext(Dispatchers.IO) {
        val registry = loadRegistry(context)
        val files = registry.optJSONObject("files") ?: JSONObject()
        val conflicts = mutableListOf<FileConflictInfo>()
        for (fileName in targetFiles) {
            if (isProtectedSystemFile(fileName)) continue
            val target = safeTarget(SchemaManager.getRimeDir(context), fileName)
            val willOverwriteUserConfig = overwriteUserConfig && isImportableUserConfig(fileName)
            if (!target.isFile || (isUserDataFile(fileName) && !willOverwriteUserConfig)) continue
            val existingHash = fileSha256(target) ?: error("无法校验 $fileName")
            val newHash = newFileSha256[fileName] ?: continue
            val entry = files.optJSONObject(fileName)
            val owners = entry?.optJSONArray("claimedBy")?.let(::jsonArrayToList).orEmpty()
            // 单包升级可以替换自身未修改的文件；共有、用户改写文件或本地导入会覆盖的个人配置必须单独确认。
            val ownUnmodified = !willOverwriteUserConfig && owners == listOf(schemeId) && existingHash == entry?.optString("sha256")
            if (existingHash != newHash && !ownUnmodified) {
                val defaultOwner = if (willOverwriteUserConfig) "个人配置" else "本地文件"
                conflicts.add(FileConflictInfo(fileName, existingHash, newHash,
                    owners.filter { it != LOCAL_OWNER }.ifEmpty { listOf(defaultOwner) }))
            }
        }
        conflicts
    }

    internal fun safeTarget(root: File, relative: String): File {
        require(relative.isNotBlank() && !relative.contains('\\')) { "无效路径: $relative" }
        val target = File(root, relative).canonicalFile
        require(target.toPath().startsWith(root.canonicalFile.toPath()) && target != root.canonicalFile) {
            "文件超出方案目录: $relative"
        }
        return target
    }

    private fun versionFile(context: Context, hash: String): File {
        require(hash.matches(Regex("[0-9a-f]{64}")))
        return File(context.filesDir, ".schema-file-versions/$hash")
    }

    private fun keepVersion(context: Context, source: File): String {
        val hash = fileSha256(source) ?: error("无法备份 ${source.name}")
        val backup = versionFile(context, hash)
        if (!backup.isFile || fileSha256(backup) != hash) {
            // 备份路径被写成目录也算损坏（条 14）：删掉再按源文件重抄。
            if (backup.exists() && !backup.isFile) backup.deleteRecursively()
            backup.parentFile!!.mkdirs()
            // 备份损坏自愈（2.0.72 条 14）：同哈希备份内容不对（半截/写坏）时以前
            // 只校验报错、永远堵死卸载；源文件还在，按源覆盖重抄再验。
            // 原子复制：中途被杀不留半截的版本备份。
            CellDictionaryStore.copyAtomic(source, backup)
        }
        check(fileSha256(backup) == hash) { "备份校验失败: ${source.name}" }
        return hash
    }

    /** 删掉注册表已不引用的版本备份（条 13）；删不掉只记日志，不把已成功的卸载报失败。 */
    private fun deleteUnreferencedVersions(context: Context, hashes: Collection<String>, entries: JSONObject) {
        if (hashes.isEmpty()) return
        val referenced = mutableSetOf<String>()
        fun collect(entry: JSONObject) {
            entry.optString("sha256").takeIf { it.isNotEmpty() }?.let { referenced += it }
            val history = entry.optJSONArray("previous") ?: return
            for (i in 0 until history.length()) history.optJSONObject(i)?.let(::collect)
        }
        for (name in entries.keys()) entries.optJSONObject(name)?.let(::collect)
        for (hash in hashes.distinct()) {
            if (hash in referenced) continue
            runCatching { versionFile(context, hash).delete() }
                .onFailure { Log.w(TAG, "清理版本备份失败: $hash", it) }
        }
    }

    /**
     * 仅发布已验证的暂存文件。失败时恢复原文件、清单和注册表。调用方持有 packageMutex。
     * [overwriteUserConfig]：用户自己导入的包（非市场）里带的个人配置照样覆盖已有文件，
     * 和单文件导入一致；市场包更新不动用户已有的个人配置。
     */
    internal suspend fun installStagedFiles(
        context: Context, schemeId: String, displayName: String, version: String,
        fromMarket: Boolean, staged: File, targets: List<String>,
        overwriteUserConfig: Boolean = false,
    ): List<String> = CustomYamlLock.locked {
        // 读注册表/清单、发布文件、写回整段进部署锁（2.0.71 条 9 同理）：
        // 以前读在锁外、save 在锁外，并发 create/refresh 能互相覆盖注册表。
        val rimeDir = SchemaManager.getRimeDir(context)
        val registryBefore = loadRegistrySync(context).toString()
        val manifestBefore = loadManifestSync(context, schemeId)?.toString()
        val priorFiles = linkedMapOf<String, String?>()
        val installed = mutableListOf<String>()
        val registry = JSONObject(registryBefore)
        val entries = registry.optJSONObject("files") ?: JSONObject()
        try {
            // 发布进 rime/ 的整段与部署同一把锁：包里可能带 *.custom.yaml，
            // 部署编译读文件时这边换文件会编出不一致的方案。锁序 packageMutex → deploymentLock
            //（installPackageFromMarketDir 里 setEnabledSchemas 本来就是这个顺序）。
            CustomYamlLock.locked {
            for (name in targets.distinct()) {
                if (isProtectedSystemFile(name)) continue
                val source = safeTarget(staged, name)
                val dest = safeTarget(rimeDir, name)
                if (!source.isFile) continue
                if (isUserDataFile(name) && dest.exists() && !(overwriteUserConfig && isImportableUserConfig(name))) continue
                val previousHash = if (dest.isFile) keepVersion(context, dest) else null
                priorFiles[name] = previousHash
                if (previousHash != null) {
                    val entry = entries.optJSONObject(name) ?: JSONObject().apply {
                        put("claimedBy", JSONArray(listOf(LOCAL_OWNER)))
                    }
                    // 用户修改过当前文件：另存为本地层，卸载市场版本时可还原这些修改。
                    if (entry.has("sha256") && entry.optString("sha256") != previousHash) {
                        val history = entry.optJSONArray("previous") ?: JSONArray()
                        history.put(JSONObject(entry.toString()).apply { remove("previous") })
                        entry.put("previous", history)
                        entry.put("claimedBy", JSONArray(listOf(LOCAL_OWNER)))
                    }
                    entry.put("sha256", previousHash)
                    entry.put("size", dest.length())
                    entries.put(name, entry)
                }
                if (previousHash != fileSha256(source)) {
                    dest.parentFile!!.mkdirs()
                    // 临时文件+原子改名，不先截断原文件（可能是 custom.yaml）。
                    CellDictionaryStore.copyAtomic(source, dest)
                }
                installed.add(name)
            }
            }
            registry.put("files", entries)
            saveRegistryLocked(context, registry)
            check(createManifestLocked(context, schemeId, displayName, version, fromMarket, installed)) {
                "无法保存安装清单"
            }
            return@locked installed
        } catch (failure: Exception) {
            // 回滚写回 rime/ 与 registry/manifest 的 save 同一段在部署锁内、原子写，
            // 不在锁外单独 save（部署可能正读着清单编译）。
            CustomYamlLock.locked {
                for ((name, hash) in priorFiles) {
                    val dest = safeTarget(rimeDir, name)
                    if (hash == null) dest.delete()
                    else CellDictionaryStore.copyAtomic(versionFile(context, hash), dest)
                }
                saveRegistryLocked(context, JSONObject(registryBefore))
                if (manifestBefore == null) deleteManifestLocked(context, schemeId)
                else saveManifestLocked(context, schemeId, JSONObject(manifestBefore))
            }
            throw failure
        }
    }

    // ── Create Manifest After Installation ──

    /**
     * 安装成功后，为方案创建文件清单并更新全局注册表。
     * @param extractedFiles 安装到 rime/ 的文件相对路径列表
     */
    suspend fun createManifest(
        context: Context,
        schemeId: String,
        displayName: String,
        version: String = "",
        fromMarket: Boolean = true,
        extractedFiles: List<String>,
        dependencyIds: List<String> = emptyList(),
    ): Boolean = withContext(Dispatchers.IO) {
        // 读清单/注册表、改、写回整段进部署锁（2.0.71 条 9）。
        CustomYamlLock.locked {
            createManifestLocked(context, schemeId, displayName, version, fromMarket, extractedFiles, dependencyIds)
        }
    }

    /** [createManifest] 的锁内本体，调用方已持部署锁。 */
    private fun createManifestLocked(
        context: Context,
        schemeId: String,
        displayName: String,
        version: String = "",
        fromMarket: Boolean = true,
        extractedFiles: List<String>,
        dependencyIds: List<String> = emptyList(),
    ): Boolean {
        return try {
            val rimeDir = SchemaManager.getRimeDir(context)
            val fileEntries = loadManifestSync(context, schemeId)?.optJSONObject("files") ?: JSONObject()

            for (fileName in extractedFiles) {
                val file = File(rimeDir, fileName)
                if (!file.exists()) continue
                val sha256 = fileSha256(file) ?: continue
                fileEntries.put(fileName, JSONObject().apply {
                    put("sha256", sha256)
                    put("size", file.length())
                })
            }

            // 已有的依赖清单保留合并（条 9 并发实测抓到）：createManifest 没带依赖时
            // 以前整份覆盖清单，把 appendDependencies 刚追加的依赖全抹掉。
            val existingDeps = loadManifestSync(context, schemeId)?.optJSONArray("dependencies")
                ?.let(::jsonArrayToList).orEmpty()
            val mergedDeps = (existingDeps + dependencyIds).distinct()
            val manifest = JSONObject().apply {
                put("schemeId", schemeId)
                put("displayName", displayName)
                put("version", version)
                put("installedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
                put("fromMarket", fromMarket)
                put("legacy", false)
                put("files", fileEntries)
                if (mergedDeps.isNotEmpty()) {
                    put("dependencies", JSONArray(mergedDeps))
                }
            }
            saveManifestLocked(context, schemeId, manifest)

            // 更新全局注册表
            val registry = loadRegistrySync(context)
            val allFiles = registry.optJSONObject("files") ?: JSONObject()
            val keysIt = fileEntries.keys()
            while (keysIt.hasNext()) {
                val fn = keysIt.next() as String
                val fe = fileEntries.getJSONObject(fn)
                val existing = allFiles.optJSONObject(fn)
                if (fn !in extractedFiles) continue
                val history = existing?.optJSONArray("previous") ?: JSONArray()
                // 重装同一个包不会产生卸载后复活的旧包层。
                val keptHistory = JSONArray()
                for (i in 0 until history.length()) {
                    val layer = history.getJSONObject(i)
                    val owners = jsonArrayToList(layer.optJSONArray("claimedBy") ?: JSONArray()) - schemeId
                    if (owners.isNotEmpty()) keptHistory.put(JSONObject(layer.toString()).put("claimedBy", JSONArray(owners)))
                }
                val previousOwners = existing?.optJSONArray("claimedBy")?.let(::jsonArrayToList).orEmpty() - schemeId
                val sameContent = existing?.optString("sha256") == fe.getString("sha256")
                if (!sameContent && previousOwners.isNotEmpty()) {
                    keptHistory.put(JSONObject(existing!!.toString()).apply {
                        remove("previous")
                        put("claimedBy", JSONArray(previousOwners))
                    })
                }
                allFiles.put(fn, JSONObject().apply {
                    put("sha256", fe.getString("sha256"))
                    put("size", fe.getLong("size"))
                    put("claimedBy", JSONArray((if (sameContent) previousOwners else emptyList()) + schemeId))
                    put("previous", keptHistory)
                })
            }

            registry.put("files", allFiles)
            saveRegistryLocked(context, registry)

            Log.i(TAG, "manifest created for $schemeId: ${fileEntries.length()} files")
            true
        } catch (e: Exception) {
            Log.e(TAG, "failed to create manifest for $schemeId", e)
            false
        }
    }

    /** 在安装依赖后，把依赖包 id 追加到主方案的清单中。 */
    suspend fun appendDependencies(
        context: Context,
        schemeId: String,
        depIds: List<String>,
    ) {
        if (depIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            try {
                // 读-改-写整段进部署锁（条 9），不和 create/卸载并发互相覆盖。
                CustomYamlLock.locked {
                val manifest = loadManifestSync(context, schemeId) ?: return@locked
                val existing = mutableListOf<String>()
                val depsArray = manifest.optJSONArray("dependencies")
                if (depsArray != null) {
                    for (i in 0 until depsArray.length()) {
                        existing.add(depsArray.getString(i))
                    }
                }
                val merged = (existing + depIds).distinct()
                manifest.put("dependencies", JSONArray(merged))
                saveManifestLocked(context, schemeId, manifest)
                }
            } catch (e: Exception) {
                Log.e(TAG, "appendDependencies failed for $schemeId", e)
            }
        }
    }

    // ── Uninstall Using Manifest ──

    /** 逐文件移除所有权；恢复被覆盖版本，保留共有文件与个人配置。 */
    suspend fun uninstallWithManifest(context: Context, schemeId: String): UninstallResult =
        packageMutex.withLock {
            withContext(Dispatchers.IO) { uninstallWithManifestLocked(context, schemeId) }
        }

    /**
     * 同 [uninstallWithManifest]，调用方已持 [packageMutex]（卸载收尾要在同一把锁内做完，条 4）。
     * 读清单/注册表、判定、写文件、删清单整段进部署锁（[CustomYamlLock] 就是 deploymentLock
     * 的 synchronized，嵌套可重入，锁内再调 saveRegistryLocked 等不会死锁）：以前读和判定在
     * 锁外，部署/安装并发改了注册表，这边还按旧判定删文件、写回旧注册表。
     * 清单里的文件在注册表里缺条目、或文件/清单删不掉，一律报失败并回滚，不报成功。
     */
    internal fun uninstallWithManifestLocked(context: Context, schemeId: String): UninstallResult {
        if (schemeId == BUILTIN_PACKAGE_ID) return UninstallResult(false, message = "内置方案不可卸载")
        return try {
            CustomYamlLock.locked {
                val manifestFile = getManifestFile(context, schemeId)
                if (!manifestFile.isFile) return@locked UninstallResult(
                    false, manifestExisted = false, message = "方案清单不存在")
                val manifest = runCatching { JSONObject(manifestFile.readText()) }.getOrNull()
                    ?: return@locked UninstallResult(false, message = "方案清单已损坏，无法卸载")
                val registryFile = getRegistryFile(context)
                val registry = if (registryFile.isFile)
                    runCatching { JSONObject(registryFile.readText()) }.getOrNull() ?: JSONObject()
                        .apply { put("version", REGISTRY_VERSION); put("files", JSONObject()) }
                else JSONObject().apply { put("version", REGISTRY_VERSION); put("files", JSONObject()) }
                val registryBefore = registry.toString()
                val entries = registry.optJSONObject("files") ?: JSONObject()
                val files = manifest.optJSONObject("files") ?: JSONObject()
                var deleted = 0
                val changes = linkedMapOf<String, String?>()
                val backups = linkedMapOf<String, String?>()
                val missingEntries = mutableListOf<String>()
                for (name in files.keys()) {
                    val entry = entries.optJSONObject(name)
                    if (entry == null) { missingEntries += name; continue }
                    val target = safeTarget(SchemaManager.getRimeDir(context), name)
                    val owners = jsonArrayToList(entry.optJSONArray("claimedBy") ?: JSONArray()) - schemeId
                    val history = entry.optJSONArray("previous") ?: JSONArray()
                    val kept = mutableListOf<JSONObject>()
                    for (i in 0 until history.length()) {
                        val layer = history.getJSONObject(i)
                        val layerOwners = jsonArrayToList(layer.optJSONArray("claimedBy") ?: JSONArray()) - schemeId
                        if (layerOwners.isNotEmpty()) kept.add(JSONObject(layer.toString()).put("claimedBy", JSONArray(layerOwners)))
                    }
                    val modified = target.isFile && fileSha256(target) != entry.optString("sha256")
                    if (isUserDataFile(name) || modified) {
                        entry.put("claimedBy", JSONArray(owners + LOCAL_OWNER))
                        entry.put("previous", JSONArray(kept))
                        if (target.isFile) entry.put("sha256", fileSha256(target))
                    } else if (owners.isNotEmpty()) {
                        entry.put("claimedBy", JSONArray(owners))
                        entry.put("previous", JSONArray(kept))
                    } else if (kept.isNotEmpty()) {
                        val restored = kept.removeAt(kept.lastIndex)
                        val hash = restored.getString("sha256")
                        val backup = versionFile(context, hash)
                        check(backup.isFile && fileSha256(backup) == hash) { "恢复文件缺失: $name" }
                        changes[name] = hash
                        restored.put("previous", JSONArray(kept))
                        entries.put(name, restored)
                    } else {
                        changes[name] = null
                        entries.remove(name)
                    }
                }
                // 缺条目不许报成功：清单说这个包装了这些文件，注册表却没有，
                // 按缺失跳过会把文件留在盘上、清单却删了，再也卸不掉。
                check(missingEntries.isEmpty()) {
                    "注册表缺条目，无法确认文件归属：${missingEntries.joinToString("、")}"
                }
                // 编译产物纳入备份（2.0.71 条 10）：删一半失败回滚时产物也要恢复，
                // 以前产物删了就没了，源文件恢复了键盘还读不到编译产物。
                val artifactBackups = linkedMapOf<String, String>()
                try {
                    val buildDir = com.kingzcheung.xime.rime.RimePaths.candidateBuild(context)
                    for (artifact in buildArtifactFiles(SchemaManager.getRimeDir(context), buildDir,
                        changes.filterValues { it == null }.keys)) {
                        artifactBackups[artifact.name] = keepVersion(context, artifact)
                    }
                    for ((name, hash) in changes) {
                        val target = safeTarget(SchemaManager.getRimeDir(context), name)
                        backups[name] = if (target.isFile) keepVersion(context, target) else null
                        if (hash == null) {
                            if (target.exists()) {
                                check(target.delete()) { "文件删不掉: $name" }
                                deleted++
                            }
                        } else {
                            target.parentFile!!.mkdirs()
                            CellDictionaryStore.copyAtomic(versionFile(context, hash), target)
                        }
                    }
                    registry.put("files", entries)
                    writeJsonAtomic(registryFile, registry.toString(2))
                    check(manifestFile.delete()) { "方案清单删不掉: $schemeId" }
                    // 删掉的方案、词库在 build 里的编译产物一起删（11-17 平板卸载万象后 build 里还剩 17 个）。
                    val cleaned = removeBuildArtifacts(SchemaManager.getRimeDir(context),
                        com.kingzcheung.xime.rime.RimePaths.candidateBuild(context),
                        changes.filterValues { it == null }.keys)
                    if (cleaned > 0) Log.i(TAG, "Removed $cleaned build artifacts of $schemeId")
                    // 卸载成功后删掉回滚备份（2.0.72 条 13）：产物/源文件备份只为回滚，
                    // 成功后还留着永久占空间；注册表里还引用的（previous 层/当前层）保留。
                    deleteUnreferencedVersions(context,
                        (backups.values + artifactBackups.values).filterNotNull(), entries)
                } catch (failure: Throwable) {
                    // 抓 Throwable 回滚后抛出（条 10）：Error 也不能留删一半的状态。
                    // 回滚：已删/已换的文件按备份恢复，注册表和清单写回卸载前；
                    // 回滚本身某一步失败记 suppressed，不盖掉原始失败。
                    val restoredHashes = mutableListOf<String>()
                    for ((name, hash) in backups) {
                        runCatching {
                            val target = safeTarget(SchemaManager.getRimeDir(context), name)
                            if (hash == null) {
                                if (target.exists()) check(target.delete()) { "回滚时删不掉: $name" }
                            } else CellDictionaryStore.copyAtomic(versionFile(context, hash), target)
                        }.onSuccess { hash?.let { restoredHashes += it } }
                            .onFailure { failure.addSuppressed(it) }
                    }
                    // 编译产物按备份恢复（条 10）。
                    val buildDir = com.kingzcheung.xime.rime.RimePaths.candidateBuild(context)
                    for ((artifactName, hash) in artifactBackups) {
                        runCatching {
                            buildDir.mkdirs()
                            CellDictionaryStore.copyAtomic(versionFile(context, hash), File(buildDir, artifactName))
                        }.onSuccess { restoredHashes += hash }
                            .onFailure { failure.addSuppressed(it) }
                    }
                    val registryRestored = runCatching {
                        saveRegistryLocked(context, JSONObject(registryBefore))
                    }.onFailure { failure.addSuppressed(it) }.isSuccess
                    runCatching { saveManifestLocked(context, schemeId, manifest) }
                        .onFailure { failure.addSuppressed(it) }
                    // 回滚完成后删掉临时备份（2.0.72 条 13）：只删已恢复成功那几份，
                    // 注册表还引用的保留；没恢复成功的备份留着还能人工恢复。
                    // 注册表没写回就不删，引用关系说不准。
                    if (registryRestored) {
                        val restoredEntries = JSONObject(registryBefore).optJSONObject("files") ?: JSONObject()
                        deleteUnreferencedVersions(context, restoredHashes, restoredEntries)
                    }
                    throw failure
                }
                UninstallResult(true, deletedFiles = deleted, message = "已卸载，其他模式与个人配置已保留")
            }
        } catch (e: Exception) {
            Log.e(TAG, "uninstall failed for $schemeId", e)
            UninstallResult(false, message = "卸载失败: ${e.message}")
        }
    }

    /**
     * [removedSources] 是卸载时删掉的源文件（rime 目录下的相对路径）。按文件名去掉 .schema.yaml / .dict.yaml / .yaml
     * 得到名字，删掉 [build]（正在编的那份）里同名的编译产物。rime 目录顶层同名的方案、词库、配置还在（别的包也在用）时不删。
     */
    /** 卸载这些源文件时要删的编译产物清单（备份和删除共用同一份判定，条 10）。 */
    internal fun buildArtifactFiles(rimeDir: File, build: File, removedSources: Collection<String>): List<File> {
        if (!build.isDirectory) return emptyList()
        val artifacts = mutableListOf<File>()
        for (path in removedSources) {
            // 词库常放在子目录（dicts/xxx.dict.yaml），编译产物按文件名落在 build 顶层。
            val name = path.substringAfterLast('/')
            val stem = when {
                name.endsWith(".schema.yaml") -> name.removeSuffix(".schema.yaml")
                name.endsWith(".dict.yaml") -> name.removeSuffix(".dict.yaml")
                name.endsWith(".custom.yaml") -> continue
                name.endsWith(".yaml") -> name.removeSuffix(".yaml")
                else -> continue
            }
            // 待删的源文件本身不算「还在用」：备份产物时源文件还没删（条 10），
            // 别的包同名文件还在时才保留产物。
            if (stem.isEmpty() || stem == "default" || listOf(".schema.yaml", ".dict.yaml", ".yaml").any {
                File(rimeDir, stem + it).exists() && (stem + it) !in removedSources
            }) continue
            for (suffix in listOf(".schema.yaml", ".yaml", ".prism.bin", ".table.bin", ".reverse.bin")) {
                val artifact = File(build, stem + suffix)
                if (artifact.isFile && artifact !in artifacts) artifacts += artifact
            }
        }
        return artifacts
    }

    internal fun removeBuildArtifacts(rimeDir: File, build: File, removedSources: Collection<String>): Int {
        var removed = 0
        for (artifact in buildArtifactFiles(rimeDir, build, removedSources)) {
            // 删不掉要报出来（条 3）：静默留下旧编译产物，卸载报了成功键盘还读旧的。
            check(artifact.delete()) { "编译产物删不掉: ${artifact.name}" }
            removed++
        }
        return removed
    }

    /** 检查一个文件是否列入受保护列表（不被方案覆盖和追踪）。 */
    fun isProtectedSystemFile(name: String): Boolean {
        val base = name.substringAfterLast('/')
        return base == "default.yaml" ||
               base == "xime.yaml" ||
               name.startsWith("build/")
    }

    // ── Migration ──

    private const val KEY_MIGRATION_VERSION = "manifest_migration_version"
    private const val MIGRATION_VERSION_CURRENT = 3
    internal const val BUILTIN_PACKAGE_ID = "builtin"

    /**
     * 为旧版已安装方案创建/合并遗留清单。
     * v1 → v2：把旧版单条 per-schema 清单合并成一个 `builtin` 包。
     */
    /**
     * 确保 market/builtin/ 目录存在，若不存在则从已安装的内置方案文件创建。
     * 仅在首次或目录缺失时执行。
     */
    private fun ensureBuiltinBackup(context: Context) {
        run {
            val builtinDir = SchemaManager.getMarketDir(context, BUILTIN_PACKAGE_ID)
            if (builtinDir.exists() && builtinDir.listFiles()?.isNotEmpty() == true) return
            try {
                val rimeDir = SchemaManager.getRimeDir(context)
                builtinDir.mkdirs()
                val manifestFile = getManifestFile(context, BUILTIN_PACKAGE_ID)
                if (!manifestFile.exists()) return
                val manifest = JSONObject(manifestFile.readText())
                val files = manifest.optJSONObject("files") ?: return
                val keys = files.keys()
                while (keys.hasNext()) {
                    val fn = keys.next() as String
                    val src = File(rimeDir, fn)
                    copyToBuiltinBackup(src, builtinDir, fn)
                }
            } catch (e: Exception) {
                Log.e(TAG, "failed to backup builtin", e)
            }
        }
    }

    /** 迁移 .manifests/ 和 .registry.json 从 rime/ 到 filesDir/。 */
    private fun migrateManifestsLocation(context: Context) {
        val rimeDir = SchemaManager.getRimeDir(context)
        val oldManifests = File(rimeDir, MANIFESTS_DIR)
        val oldRegistry = File(rimeDir, REGISTRY_FILE)
        val newManifests = getManifestsDir(context)
        val newRegistry = getRegistryFile(context)

        try {
            if (oldManifests.exists() && !newManifests.exists()) {
                oldManifests.renameTo(newManifests)
                Log.i(TAG, "Migrated .manifests/ from rime/ to filesDir/")
            } else if (oldManifests.exists()) {
                oldManifests.deleteRecursively()
                Log.i(TAG, "Removed old rime/.manifests/ (already at new location)")
            }

            if (oldRegistry.exists() && !newRegistry.exists()) {
                oldRegistry.renameTo(newRegistry)
                Log.i(TAG, "Migrated .registry.json from rime/ to filesDir/")
            } else if (oldRegistry.exists()) {
                oldRegistry.delete()
                Log.i(TAG, "Removed old rime/.registry.json (already at new location)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to migrate manifests location", e)
        }
    }

    suspend fun migrateLegacySchemas(context: Context) {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val prevVersion = prefs.getInt(KEY_MIGRATION_VERSION, 0)

        withContext(Dispatchers.IO) {
            try {
              // 迁移读-改-写整段进部署锁（2.0.71 条 9）：清单/注册表位置迁移、builtin
              // 备份、refresh、旧清单清理、归入 builtin 一整段，不和安装/卸载并发互相覆盖。
              CustomYamlLock.locked {
                // v3: 把 .manifests/ 和 .registry.json 从 rime/ 移到 filesDir/
                migrateManifestsLocation(context)

                // 确保 market/builtin/ 存在（迁移前没有此目录的旧版本会在此补齐）
                ensureBuiltinBackup(context)

                // 每次启动将 untracked 文件追加到 builtin 清单（APP 更新后新文件不会被旧清单追踪）
                refreshBuiltinManifestInternal(context)

                if (prevVersion >= MIGRATION_VERSION_CURRENT) return@locked

                val rimeDir = SchemaManager.getRimeDir(context)
                getManifestsDir(context).mkdirs()
                var changed = false

                // 清理旧的 per-schema 清单（非 market、非 import、非 builtin）
                val manifestDir = getManifestsDir(context)
                if (manifestDir.exists()) {
                    manifestDir.listFiles { f -> f.name.endsWith(".json") }?.forEach { file ->
                        try {
                            val m = JSONObject(file.readText())
                            val id = m.getString("schemeId")
                            if (m.optBoolean("fromMarket", false)) return@forEach
                            if (id == BUILTIN_PACKAGE_ID) return@forEach
                            if (id.startsWith("import_")) return@forEach
                            file.delete()
                            changed = true
                        } catch (_: Exception) { }
                    }
                }

                // 扫描 rime/ 下所有文件，归入 builtin 包（排除系统文件与用户数据）
                val allFilesInRime = mutableSetOf<String>()
                rimeDir.walkTopDown().forEach { f ->
                    if (!f.isFile) return@forEach
                    val relPath = f.toRelativeString(rimeDir).replace('\\', '/')
                    if (isProtectedSystemFile(relPath)) return@forEach
                    if (isUserDataFile(relPath)) return@forEach
                    if (!matchesBundledAsset(context, relPath, f)) return@forEach
                    allFilesInRime.add(relPath)
                }
                if (allFilesInRime.isNotEmpty()) {
                    val fileEntries = JSONObject()

                    val builtinDir = SchemaManager.getMarketDir(context, BUILTIN_PACKAGE_ID)
                    builtinDir.mkdirs()
                    for (fn in allFilesInRime) {
                        val file = File(rimeDir, fn)
                        if (!file.exists()) continue
                        val sha256 = fileSha256(file) ?: continue
                        fileEntries.put(fn, JSONObject().apply {
                            put("sha256", sha256)
                            put("size", file.length())
                        })
                        copyToBuiltinBackup(file, builtinDir, fn)
                    }

                    if (fileEntries.length() == 0) return@locked

                    val manifest = JSONObject().apply {
                        put("schemeId", BUILTIN_PACKAGE_ID)
                        put("displayName", "系统内置方案")
                        put("version", "")
                        put("installedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
                        put("fromMarket", false)
                        put("legacy", true)
                        put("files", fileEntries)
                    }
                    saveManifestLocked(context, BUILTIN_PACKAGE_ID, manifest)

                    val registry = loadRegistrySync(context)
                    val allFiles = registry.optJSONObject("files") ?: JSONObject()
                    val keysIt = fileEntries.keys()
                    while (keysIt.hasNext()) {
                        val fn = keysIt.next() as String
                        val fe = fileEntries.getJSONObject(fn)
                        allFiles.put(fn, JSONObject().apply {
                            put("sha256", fe.getString("sha256"))
                            put("size", fe.getLong("size"))
                            put("claimedBy", JSONArray(listOf(BUILTIN_PACKAGE_ID)))
                        })
                    }
                    registry.put("files", allFiles)
                    saveRegistryLocked(context, registry)
                    changed = true
                }

                if (changed) {
                    Log.i(TAG, "migration v2: consolidated into '$BUILTIN_PACKAGE_ID'")
                }

                prefs.edit().putInt(KEY_MIGRATION_VERSION, MIGRATION_VERSION_CURRENT).apply()
              }
            } catch (e: Exception) {
                Log.e(TAG, "legacy migration failed", e)
            }
        }
    }

    // ── Market Package Listing ──

    /** 判断文件是否为用户数据或系统配置（不应被清单追踪，卸载时不应被删除）。 */
    private fun isUserDataFile(relPath: String): Boolean {
        if (relPath.startsWith("build/")) return true
        if (relPath.contains(".userdb/")) return true
        if (relPath.endsWith(".custom.yaml")) return true
        if (relPath == "installation.yaml") return true
        if (relPath == "custom_phrase.txt") return true
        if (relPath == "xime.custom.yaml") return true
        // themes/ 存放用户导入或自定义的背景图片，不应被清单追踪
        if (relPath.startsWith("themes/")) return true
        // 日语 azooKey 词典（随 APK 解压，几千个文件）和它的学习记录，不归方案包管理
        if (relPath.startsWith("azookey/")) return true
        return false
    }

    /**
     * 用户主动导入时可以覆盖的个人配置：方案补丁 *.custom.yaml（含 xime.custom.yaml 键盘/皮肤配置）和 themes/ 背景图。
     * default.custom.yaml 记着启用的方案列表，不随压缩包覆盖；学习记录、installation.yaml、编译产物一律不覆盖。
     */
    internal fun isImportableUserConfig(relPath: String): Boolean =
        (relPath.endsWith(".custom.yaml") && relPath != "default.custom.yaml") || relPath.startsWith("themes/")

    internal val bundledAssetRoots = listOf("rime", "rime_chinese", "rime_japanese", "rime_letters", "rime_ice")

    internal fun matchesBundledAsset(context: Context, path: String, file: File): Boolean {
        val currentHash = fileSha256(file) ?: return false
        return bundledAssetRoots.any { root ->
            runCatching {
                context.assets.open("$root/$path").use { SchemaManager.streamSha256(it) } == currentHash
            }.getOrDefault(false)
        }
    }

    /** 受控内置迁移完成后同步所有权与恢复源，避免新内容被误判为个人修改。读-改-写整段在部署锁内、原子写。 */
    internal fun recordBuiltinReplacement(context: Context, relative: String, destination: File) {
        CustomYamlLock.locked {
            val registryFile = getRegistryFile(context)
            val registry = runCatching { JSONObject(registryFile.readText()) }.getOrNull() ?: return@locked
            val entries = registry.optJSONObject("files") ?: return@locked
            val entry = entries.optJSONObject(relative) ?: return@locked
            if (jsonArrayToList(entry.optJSONArray("claimedBy") ?: JSONArray()) != listOf(BUILTIN_PACKAGE_ID)) return@locked
            val hash = fileSha256(destination) ?: return@locked
            val manifestFile = getManifestFile(context, BUILTIN_PACKAGE_ID)
            val manifest = runCatching { JSONObject(manifestFile.readText()) }.getOrNull() ?: return@locked
            val manifestFiles = manifest.optJSONObject("files") ?: return@locked
            entry.put("sha256", hash).put("size", destination.length())
            manifestFiles.put(relative, JSONObject().put("sha256", hash).put("size", destination.length()))
            copyToBuiltinBackup(destination, SchemaManager.getMarketDir(context, BUILTIN_PACKAGE_ID), relative)
            writeJsonAtomic(manifestFile, manifest.toString(2))
            writeJsonAtomic(registryFile, registry.toString(2))
        }
    }

    /** 启动升级只允许更新仍由 builtin 单独管理且未被用户修改的旧文件。 */
    internal fun canUpdateBuiltinFile(entry: JSONObject?, currentHash: String?): Boolean =
        entry != null && currentHash != null && entry.optString("sha256") == currentHash &&
            jsonArrayToList(entry.optJSONArray("claimedBy") ?: JSONArray()) == listOf(BUILTIN_PACKAGE_ID)

    /** 备份文件到 market/builtin/，确保嵌套路径的父目录存在（如 lua/t9_preedit.lua）。 */
    internal fun copyToBuiltinBackup(src: File, builtinDir: File, relPath: String) {
        // 与部署同一把锁、原子复制（2.0.70 条 4）：以前锁外 copyTo 直写截断，
        // 并发读备份（恢复/迁移）能读到半截；调用方已持锁时 synchronized 可重入。
        CustomYamlLock.locked {
            if (!src.exists()) return@locked
            val dest = File(builtinDir, relPath)
            dest.parentFile?.mkdirs()
            CellDictionaryStore.copyAtomic(src, dest)
        }
    }

    /**
     * 扫描 rime/ 下未被任何包（registry）追踪的文件，追加到 builtin 清单和注册表中。
     *
     * APP 更新后新版 assets 可能新增了文件，但 builtin 清单仅在首次迁移时创建一次，
     * 新增文件不会被追踪，导致卸载 builtin 包时删不干净。每次安装前调用此函数，
     * 可确保所有内置文件都在清单中。
     *
     * 用户数据文件（.userdb/、*.custom.yaml、installation.yaml、custom_phrase.txt）
     * 不会被追踪，确保卸载时不被误删。
     */
    suspend fun refreshBuiltinManifest(context: Context) {
        withContext(Dispatchers.IO) {
            try {
                // 读注册表/清单、扫描、写回整段进部署锁（条 9）。
                CustomYamlLock.locked { refreshBuiltinManifestInternal(context) }
            } catch (e: Exception) {
                // 备份/刷新失败不应中断安装流程或导致崩溃，只记录日志
                Log.e(TAG, "refreshBuiltinManifest failed", e)
            }
        }
    }

    /** 调用方持部署锁（条 9）。 */
    private fun refreshBuiltinManifestInternal(context: Context) {
        val rimeDir = SchemaManager.getRimeDir(context)
        if (!rimeDir.exists()) return

        val registry = loadRegistrySync(context)
        val allFiles = registry.optJSONObject("files") ?: JSONObject()

        // 找出 rime/ 中未被任何包追踪且非用户数据的文件
        val untracked = mutableMapOf<String, File>()
        rimeDir.walkTopDown().forEach { f ->
            if (!f.isFile) return@forEach
            val relPath = f.toRelativeString(rimeDir).replace('\\', '/')
            if (isProtectedSystemFile(relPath)) return@forEach
            if (isUserDataFile(relPath)) return@forEach
            if (allFiles.has(relPath)) return@forEach
            if (!matchesBundledAsset(context, relPath, f)) return@forEach
            untracked[relPath] = f
        }

        val existingManifest = loadManifestSync(context, BUILTIN_PACKAGE_ID)
        val fileEntries = existingManifest?.optJSONObject("files") ?: JSONObject()

        // 同步 registry 中 builtin 声明的文件到 manifest（防止 manifest 与 registry 不同步）
        val keysIt = allFiles.keys()
        while (keysIt.hasNext()) {
            val fn = keysIt.next() as String
            if (fileEntries.has(fn)) continue
            val entry = allFiles.optJSONObject(fn) ?: continue
            val claimants = entry.optJSONArray("claimedBy")
            if (claimants != null && jsonArrayToList(claimants).contains(BUILTIN_PACKAGE_ID)) {
                fileEntries.put(fn, JSONObject().apply {
                    put("sha256", entry.optString("sha256", ""))
                    put("size", entry.optLong("size", 0))
                })
            }
        }

        if (untracked.isEmpty() && fileEntries.length() == (existingManifest?.optJSONObject("files")?.length() ?: 0)) return

        for ((relPath, file) in untracked) {
            val sha256 = SchemaManager.fileSha256(file) ?: continue
            fileEntries.put(relPath, JSONObject().apply {
                put("sha256", sha256)
                put("size", file.length())
            })
            allFiles.put(relPath, JSONObject().apply {
                put("sha256", sha256)
                put("size", file.length())
                put("claimedBy", JSONArray(listOf(BUILTIN_PACKAGE_ID)))
            })
        }

        // 先备份成功再提交清单/注册表（2.0.72 条 10）：以前先 save 再 copyToBuiltinBackup，
        // 备份失败时文件已被记成已追踪，下次刷新 untracked 为空直接返回，备份永不重试。
        val builtinDir = SchemaManager.getMarketDir(context, BUILTIN_PACKAGE_ID)
        builtinDir.mkdirs()
        for ((relPath, file) in untracked) {
            copyToBuiltinBackup(file, builtinDir, relPath)
        }

        // 更新或创建 builtin 清单
        if (existingManifest != null) {
            existingManifest.put("files", fileEntries)
            saveManifestLocked(context, BUILTIN_PACKAGE_ID, existingManifest)
        } else {
            val manifest = JSONObject().apply {
                put("schemeId", BUILTIN_PACKAGE_ID)
                put("displayName", "系统内置方案")
                put("version", "")
                put("installedAt",
                    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
                put("fromMarket", false)
                put("legacy", true)
                put("files", fileEntries)
            }
            saveManifestLocked(context, BUILTIN_PACKAGE_ID, manifest)
        }

        registry.put("files", allFiles)
        saveRegistryLocked(context, registry)

        Log.i(TAG, "refreshBuiltinManifest: added ${untracked.size} untracked files")
    }

    data class MarketPackageInfo(
        val packageId: String,
        val displayName: String,
        val version: String,
        val schemaCount: Int,
        val fileCount: Int,
    )

    /** 获取所有已安装方案的包信息（从清单目录读取）。 */
    suspend fun getInstalledPackages(context: Context): List<MarketPackageInfo> = withContext(Dispatchers.IO) {
        val manifestDir = getManifestsDir(context)
        if (!manifestDir.exists()) return@withContext emptyList()

        manifestDir.listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { file ->
                try {
                    val manifest = JSONObject(file.readText())
                    val files = manifest.optJSONObject("files") ?: JSONObject()
                    val schemaCount = files.keys().asSequence().count { key ->
                        (key as String).endsWith(".schema.yaml")
                    }
                    val id = manifest.getString("schemeId")
                    MarketPackageInfo(
                        packageId = id,
                        displayName = manifest.optString("displayName", id),
                        version = manifest.optString("version", ""),
                        schemaCount = schemaCount,
                        fileCount = files.length(),
                    )
                } catch (_: Exception) { null }
            }?.sortedBy { it.displayName } ?: emptyList()
    }

    // ── Utilities ──

    internal fun jsonArrayToList(arr: JSONArray): List<String> {
        val result = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            result.add(arr.getString(i))
        }
        return result
    }
}
