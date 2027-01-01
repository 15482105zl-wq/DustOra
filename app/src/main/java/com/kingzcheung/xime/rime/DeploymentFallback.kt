package com.kingzcheung.xime.rime

import android.content.Context
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 配置回退（2.0.67 第二件 C）：每次部署成功存一份 custom.yaml（rime/ 下全部 *.custom.yaml），
 * 连续 2 次部署失败就换回这份并提示。成功一次清零失败计数。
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

    /** 部署成功：清零计数，存一份当前 custom.yaml。 */
    fun recordSuccess(context: Context) {
        SettingsPreferences.getPrefsPublic(context).edit().remove(KEY_FAILURES).apply()
        synchronized(RimeConfigHelper.deploymentLock) {
            runCatching {
                val rime = rimeDir(context)
                val snapshot = snapshotDir(context).apply { mkdirs() }
                val current = rime.listFiles().orEmpty()
                    .filter { it.isFile && it.name.endsWith(".custom.yaml") }
                val names = current.map { it.name }.toSet()
                snapshot.listFiles().orEmpty()
                    .filter { it.isFile && it.name.endsWith(".custom.yaml") && it.name !in names }
                    .forEach { it.delete() }
                current.forEach { writeAtomic(File(snapshot, it.name), it.readBytes()) }
            }.onFailure { FileLogger.w(TAG, "保存配置副本失败：${it.message}") }
        }
    }

    /**
     * 部署失败：计数加一；连着 2 次失败且有副本时换回副本并提示，返回是否已回退。
     * 回退后计数清零，下一次部署按回退后的配置重新编译。
     */
    fun recordFailure(context: Context): Boolean {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val failures = prefs.getInt(KEY_FAILURES, 0) + 1
        if (!shouldRestore(failures)) {
            prefs.edit().putInt(KEY_FAILURES, failures).apply()
            return false
        }
        val restored = synchronized(RimeConfigHelper.deploymentLock) {
            runCatching {
                val snapshot = snapshotDir(context)
                val files = snapshot.listFiles().orEmpty()
                    .filter { it.isFile && it.name.endsWith(".custom.yaml") }
                if (files.isEmpty()) return@runCatching false
                val rime = rimeDir(context).apply { mkdirs() }
                files.forEach { writeAtomic(File(rime, it.name), it.readBytes()) }
                SettingsPreferences.setDeploymentHash(context, "")
                SettingsPreferences.setDeploymentDone(context, false)
                true
            }.onFailure { FileLogger.w(TAG, "配置回退失败：${it.message}") }
                .getOrDefault(false)
        }
        prefs.edit().remove(KEY_FAILURES).apply()
        if (restored) {
            FileLogger.w(TAG, "连续 $failures 次部署失败，已换回上次部署成功的配置")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(context.applicationContext ?: context,
                    "部署连续失败，已恢复上次成功的配置", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        return restored
    }

    /** 部署一轮的结果记账：成功存副本，失败计数/回退。 */
    fun noteResult(context: Context, success: Boolean) {
        if (success) recordSuccess(context) else recordFailure(context)
    }
}
