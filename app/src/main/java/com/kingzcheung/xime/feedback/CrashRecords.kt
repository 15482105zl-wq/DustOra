package com.kingzcheung.xime.feedback

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import com.kingzcheung.xime.model.CandidateModelAssets
import com.kingzcheung.xime.platform.AndroidPlatform
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 崩溃记录收集与连崩自动保护（2.0.67 第二件 A/B）。
 *
 * 启动时把系统留着的 CRASH_NATIVE、ANR、CRASH 三类退出记录（所有进程、旧记录也取）
 * 写到应用私有目录 files/crash-records/：每条一份说明 .txt，trace 原样按二进制存 .bin
 * （安卓 12 以上原生崩溃 trace 是 tombstone protobuf，不能当文本读）。
 * 设置里「导出崩溃记录」把它们打成一个 zip 分享出去。
 *
 * 连崩保护：依据系统退出记录，10 分钟内 2 次崩溃或 ANR，下次启动在引擎初始化之前
 * 自动关掉「新整句引擎」和「第二意见」并提示。用户划掉应用、系统清理内存不算。
 */
object CrashRecords {
    private const val TAG = "CrashRecords"
    private const val PREFS = "crash_records"
    private const val KEY_LAST_HANDLED = "last_handled_exit_at"
    private const val KEY_NOTICE = "protection_notice_at"
    const val WINDOW_MS = 10 * 60 * 1000L
    private const val MAX_KEPT = 50

    /** 一条退出记录的最小信息（纯逻辑判定用）。 */
    data class Exit(val timestamp: Long, val reason: Int)

    /**
     * 要不要触发连崩保护：最新一条崩溃/ANR 之前 10 分钟内还有一条，且最新一条
     * 比上次已处理的新（同一批崩溃只关一次开关，用户重新打开后不再被旧记录关掉）。
     */
    internal fun shouldProtect(exits: List<Exit>, lastHandledAt: Long): Boolean {
        val crashes = exits.filter {
            it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                it.reason == ApplicationExitInfo.REASON_ANR ||
                it.reason == ApplicationExitInfo.REASON_CRASH
        }.sortedBy { it.timestamp }
        val latest = crashes.lastOrNull() ?: return false
        if (latest.timestamp <= lastHandledAt) return false
        return crashes.any { it.timestamp < latest.timestamp && latest.timestamp - it.timestamp <= WINDOW_MS }
    }

    fun dir(context: Context): File = File(context.filesDir, "crash-records")

    /**
     * 启动时同步做连崩保护判定（引擎初始化之前调用）：触发时关两个开关、同步标记、
     * 留提示。返回是否触发。只读退出记录列表，不读 trace，不挡启动太久。
     */
    fun protectIfRepeatedCrashes(context: Context): Boolean {
        if (AndroidPlatform.sdk < Build.VERSION_CODES.R) return false
        val app = context.applicationContext ?: context
        val exits = runCatching { exitInfos(app).map { Exit(it.timestamp, it.reason) } }
            .getOrDefault(emptyList())
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!shouldProtect(exits, prefs.getLong(KEY_LAST_HANDLED, 0L))) return false
        val latest = exits.maxOf { it.timestamp }
        prefs.edit().putLong(KEY_LAST_HANDLED, latest)
            .putLong(KEY_NOTICE, System.currentTimeMillis()).apply()
        val wasOn = SettingsPreferences.sentenceEngineV11(app) ||
            SettingsPreferences.secondOpinionEnabled(app)
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        runCatching { CandidateModelAssets.syncSwitchMarkers(app) }
        FileLogger.w(TAG, "10 分钟内 2 次崩溃或 ANR，已自动关掉新整句引擎和第二意见（原开关开着=$wasOn）")
        return true
    }

    /** 连崩保护提示的时间；0 表示没有待提示。界面显示后调用 [clearNotice]。 */
    fun noticeAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_NOTICE, 0L)

    fun clearNotice(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_NOTICE).apply()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun exitInfos(context: Context): List<ApplicationExitInfo> {
        val am = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        // pid=0 取所有进程，maxNum=0 取系统还留着的全部。
        return am.getHistoricalProcessExitReasons(context.packageName, 0, 0)
    }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        else -> "REASON_$reason"
    }

    /**
     * 把系统留着的崩溃/ANR 记录写到私有目录（已存过的不重复写）。返回新存条数。
     * trace 按二进制原样保存，不当文本读。
     */
    @WorkerThread
    fun collect(context: Context): Int {
        if (AndroidPlatform.sdk < Build.VERSION_CODES.R) return 0
        val app = context.applicationContext ?: context
        val infos = runCatching { exitInfos(app) }.getOrDefault(emptyList())
            .filter {
                it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                    it.reason == ApplicationExitInfo.REASON_ANR ||
                    it.reason == ApplicationExitInfo.REASON_CRASH
            }
        val target = dir(app).apply { mkdirs() }
        var saved = 0
        for (info in infos) {
            val base = "${info.timestamp}-${info.pid}-${reasonName(info.reason)}"
            val meta = File(target, "$base.txt")
            if (meta.isFile) continue
            runCatching {
                val trace = File(target, "$base.bin")
                var traceBytes = 0L
                info.traceInputStream?.use { input ->
                    trace.outputStream().use { output -> traceBytes = input.copyTo(output) }
                }
                if (traceBytes == 0L) trace.delete()
                meta.writeText(buildString {
                    append("time=").append(info.timestamp).append('\n')
                    append("process=").append(info.processName).append('\n')
                    append("pid=").append(info.pid).append('\n')
                    append("reason=").append(reasonName(info.reason)).append('\n')
                    append("status=").append(info.status).append('\n')
                    append("importance=").append(info.importance).append('\n')
                    append("pssKb=").append(info.pss).append('\n')
                    append("rssKb=").append(info.rss).append('\n')
                    append("description=").append(info.description.orEmpty()).append('\n')
                    append("traceFile=").append(if (traceBytes > 0) trace.name else "").append('\n')
                    append("traceBytes=").append(traceBytes).append('\n')
                    append("appVersion=").append(com.kingzcheung.xime.BuildConfig.VERSION_NAME).append('\n')
                })
                saved++
            }.onFailure { FileLogger.w(TAG, "保存崩溃记录失败 $base：${it.message}") }
        }
        prune(target)
        if (saved > 0) FileLogger.w(TAG, "新保存崩溃记录 $saved 条")
        return saved
    }

    private fun prune(target: File) {
        val metas = target.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".txt") }
            .sortedByDescending { it.name }
        metas.drop(MAX_KEPT).forEach { meta ->
            meta.delete()
            File(target, meta.name.removeSuffix(".txt") + ".bin").delete()
        }
    }

    /**
     * 生成一个可分享的崩溃记录文件（zip：说明 + 二进制 trace + 索引）。
     * 先收集一次系统记录再打包；一条都没有也生成带索引说明的文件，明说没有记录。
     */
    @WorkerThread
    fun exportFile(context: Context): File {
        val app = context.applicationContext ?: context
        collect(app)
        val source = dir(app)
        val files = source.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }
        val out = File(app.filesDir, "crash-records-export.zip")
        val tmp = File(app.filesDir, "crash-records-export.zip.tmp")
        ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("index.txt"))
            zip.write(buildString {
                append("DustOra 崩溃记录\n")
                append("appVersion=").append(com.kingzcheung.xime.BuildConfig.VERSION_NAME).append('\n')
                append("exportedAt=").append(System.currentTimeMillis()).append('\n')
                append("records=").append(files.count { it.name.endsWith(".txt") }).append('\n')
                if (files.isEmpty()) append("系统没有留着的崩溃或 ANR 记录。\n")
                files.forEach { append(it.name).append(' ').append(it.length()).append('\n') }
            }.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            for (file in files) {
                zip.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        if (!tmp.renameTo(out)) {
            out.delete()
            check(tmp.renameTo(out)) { "崩溃记录文件生成失败" }
        }
        return out
    }
}
