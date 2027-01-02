package com.kingzcheung.xime.rime

import android.content.Context
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 配置回退（2.0.67 第二件 C）：每次部署成功存一份 custom.yaml（rime/ 下全部 *.custom.yaml），
 * 连续 2 轮部署失败就换回这份并提示。成功一轮清零失败计数。
 * 计数按「轮」记：调用方一轮部署只记一次（见 RimeConfigHelper.prepareEngine 等），
 * 轮内重试（换英文词库、补内置方案再编）不重复计数。
 */
internal object DeploymentFallback {
    private const val TAG = "DeploymentFallback"
    private const val KEY_FAILURES = "deployment_consecutive_failures"
    const val FAILURES_BEFORE_RESTORE = 2

    internal fun shouldRestore(consecutiveFailures: Int): Boolean =
        consecutiveFailures >= FAILURES_BEFORE_RESTORE

    private fun snapshotDir(context: Context): File = File(context.filesDir, "config-fallback")
    private fun rimeDir(context: Context): File = File(context.filesDir, "rime")

    private fun writeAtomic(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val temp = File.createTempFile(".fallback-", ".tmp", file.parentFile)
        try {
            temp.outputStream().use { it.write(bytes); it.fd.sync() }
            Files.move(temp.toPath(), file.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally { temp.delete() }
    }

    private fun customYamls(dir: File): List<File> =
        dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".custom.yaml") }

    private fun moveAtomic(source: File, target: File) {
        Files.move(source.toPath(), target.toPath(),
            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** 把 [sourceDir] 里的 custom.yaml 逐个原子改名进 [target]，[target] 里多出来的删掉。 */
    private fun swapIn(target: File, sourceDir: File) {
        val files = customYamls(sourceDir).sortedBy { it.name }
        files.forEach { moveAtomic(it, File(target, it.name)) }
        val names = files.map { it.name }.toSet()
        customYamls(target).filter { it.name !in names }.forEach {
            check(it.delete()) { "无法删除多余的 ${it.name}" }
        }
    }

    /**
     * 把 [target] 的 custom.yaml 集合整体换成 [sources] 的样子：先在同级暂存目录把新集合
     * 备齐（逐个读出、写好、落盘），再整体换入。备齐阶段失败 [target] 一点没动；换入
     * 中途失败按事先备份的原集合原样换回，不留写一半的集合。
     */
    private fun replaceCustomYamlSet(target: File, sources: List<File>) {
        val parent = target.absoluteFile.parentFile ?: target.absoluteFile
        parent.mkdirs()
        val staging = Files.createTempDirectory(parent.toPath(), ".config-fallback-staging-").toFile()
        val backup = Files.createTempDirectory(parent.toPath(), ".config-fallback-backup-").toFile()
        try {
            sources.sortedBy { it.name }.forEach {
                writeAtomic(File(staging, it.name), it.readBytes())
            }
            val existedBefore = target.isDirectory
            if (existedBefore) {
                customYamls(target).forEach { writeAtomic(File(backup, it.name), it.readBytes()) }
            }
            target.mkdirs()
            check(target.isDirectory) { "配置目录不可用：${target.name}" }
            try {
                swapIn(target, staging)
            } catch (failure: Exception) {
                runCatching { swapIn(target, backup) }
                    .onFailure { failure.addSuppressed(it) }
                if (!existedBefore) target.delete()
                throw failure
            }
        } finally {
            staging.deleteRecursively()
            backup.deleteRecursively()
        }
    }

    /** 把 [rime] 当前的 custom.yaml 集合原样存进 [snapshot]：副本里多出来的删掉。调用方持部署锁。 */
    internal fun snapshotCurrent(rime: File, snapshot: File) {
        replaceCustomYamlSet(snapshot, customYamls(rime))
    }

    /**
     * 把 [rime] 的 custom.yaml 集合换回 [snapshot] 的样子：先在暂存目录备齐再整体换入，
     * 写一半失败不破坏现有集合（见 [replaceCustomYamlSet]）。
     * 副本目录不存在（从没部署成功过）返回 false；副本是空的也有效（成功那轮一个 custom.yaml 都没有），
     * 这时把 rime 里的全删掉。调用方持部署锁。
     */
    internal fun restoreSnapshot(rime: File, snapshot: File): Boolean {
        if (!snapshot.isDirectory) return false
        replaceCustomYamlSet(rime, customYamls(snapshot))
        return true
    }

    /** 部署一轮成功：清零计数，存一份当前 custom.yaml。计数读写与存副本都在部署锁内，计数 commit 落盘。 */
    fun recordSuccess(context: Context) {
        synchronized(RimeConfigHelper.deploymentLock) {
            // 先存副本再清计数（2.0.70 条 14）：清完计数进程被杀、副本没存上，
            // 下一轮失败又从零数，回退永远凑不满。
            val saved = runCatching { snapshotCurrent(rimeDir(context), snapshotDir(context)) }
                .onFailure { FileLogger.w(TAG, "保存配置副本失败：${it.message}") }
                .isSuccess
            if (!saved) {
                // 副本没存上就把旧副本作废（2.0.72 条 16）：留着旧副本，
                // 以后连续失败会回退到更早的配置，覆盖已经成功的这一轮。
                runCatching { snapshotDir(context).deleteRecursively() }
                    .onFailure { FileLogger.w(TAG, "作废旧配置副本失败：${it.message}") }
            }
            // 部署成功就清失败计数（2.0.72 条 16，更正 2.0.71 条 11）：副本没存上也清。
            if (!SettingsPreferences.getPrefsPublic(context).edit().remove(KEY_FAILURES).commit()) {
                FileLogger.w(TAG, "部署失败计数清零落盘失败")
            }
        }
    }

    /**
     * 部署一轮失败：计数加一；连着 2 轮失败且有副本时换回副本并提示，返回是否已回退。
     * 计数读-改-写与回退都在部署锁内，不和另一轮的记账互相覆盖，计数 commit 落盘
     * （进程紧接着被杀也不能丢）。回退成功才清零计数，下一次部署按回退后的配置
     * 重新编译；回退失败（没副本或换入出错）不清计数，下一轮失败继续累计、再试回退。
     */
    fun recordFailure(context: Context): Boolean {
        var failures = 0
        val restored = synchronized(RimeConfigHelper.deploymentLock) {
            val prefs = SettingsPreferences.getPrefsPublic(context)
            failures = prefs.getInt(KEY_FAILURES, 0) + 1
            // 先把计数存下再试回退、回退成功才清（条 14）：回退中途进程被杀，
            // 计数还在，下次启动接着数、继续试回退，不从头来。
            if (!prefs.edit().putInt(KEY_FAILURES, failures).commit()) {
                FileLogger.w(TAG, "部署失败计数落盘失败")
            }
            if (!shouldRestore(failures)) return@synchronized false
            val done = runCatching {
                if (!restoreSnapshot(rimeDir(context), snapshotDir(context))) return@runCatching false
                SettingsPreferences.setDeploymentHash(context, "")
                SettingsPreferences.setDeploymentDone(context, false)
                true
            }.onFailure { FileLogger.w(TAG, "配置回退失败：${it.message}") }
                .getOrDefault(false)
            if (done && !prefs.edit().remove(KEY_FAILURES).commit()) {
                FileLogger.w(TAG, "部署失败计数清零落盘失败")
            }
            done
        }
        if (restored) {
            FileLogger.w(TAG, "连续 $failures 轮部署失败，已换回上次部署成功的配置")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(context.applicationContext ?: context,
                    "部署连续失败，已恢复上次成功的配置", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        return restored
    }

    /** 部署一轮的结果记账：成功存副本，失败计数/回退。一轮只调一次。 */
    fun noteResult(context: Context, success: Boolean) {
        if (success) recordSuccess(context) else recordFailure(context)
    }
}
