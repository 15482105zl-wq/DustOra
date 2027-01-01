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
 * 设置里「导出崩溃记录」把它们连同原生崩溃日志 native_crash.log 打成一个 zip 分享出去。
 *
 * 旧版原生信号处理器把处理器恢复成默认再重发信号，系统只记 REASON_SIGNALED、
 * 不生成 tombstone，这类闪退以前认不出来。现在处理器恢复安装前的原处理器再重发
 * （系统照常生成 tombstone、记 CRASH_NATIVE）；同时兜底认旧记录：SIGNALED 且
 * native_crash.log 在同一时段有新记录的，也算原生崩溃。单纯 SIGNALED（被系统
 * 或用户用信号结束）不算；已被 CRASH_NATIVE 认领的日志不再配 SIGNALED，
 * 一次崩溃不算两次。
 *
 * 连崩保护：依据系统退出记录，10 分钟内 2 次崩溃或 ANR，下次启动在引擎初始化之前
 * 自动关掉「新整句引擎」和「第二意见」并提示。用户划掉应用、系统清理内存不算。
 */
object CrashRecords {
    private const val TAG = "CrashRecords"
    private const val PREFS = "crash_records"
    private const val KEY_LAST_HANDLED = "last_handled_exit_at"
    private const val KEY_NOTICE = "protection_notice_at"
    private const val KEY_MARKER_SYNC_FAILED = "protection_marker_sync_failed"
    const val WINDOW_MS = 10 * 60 * 1000L
    /** SIGNALED 与 native_crash.log 记录配对的时段：处理器写完日志立刻重发信号，
     *  系统记的退出时间只差 tombstone 生成的几秒；放宽到 5 分钟容忍慢设备。 */
    internal const val SIGNALED_MATCH_WINDOW_MS = 5 * 60 * 1000L
    private const val MAX_KEPT = 50

    /** 一条退出记录的最小信息（纯逻辑判定用）。 */
    data class Exit(val timestamp: Long, val reason: Int, val pid: Int = 0)

    internal fun isCrashReason(reason: Int): Boolean =
        reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
            reason == ApplicationExitInfo.REASON_ANR ||
            reason == ApplicationExitInfo.REASON_CRASH

    /**
     * 退出记录里算崩溃/ANR 的那些（按时间排好）：CRASH_NATIVE、ANR、CRASH，
     * 外加与 native_crash.log 记录同一时段配上的 SIGNALED。
     * 每条原生日志只配一条 SIGNALED（取时间最接近的），同一条日志不能把
     * 两次信号结束都算成崩溃；单纯 SIGNALED、没有原生日志佐证的不算。
     * 新处理器下系统已记 CRASH_NATIVE 的那次崩溃，日志先被它认领扣掉，
     * 不能再配上附近一条无关 SIGNALED 把一次崩溃算两次。
     */
    internal fun crashExits(exits: List<Exit>, nativeCrashTimes: List<Long>): List<Exit> {
        val crashes = exits.filter { isCrashReason(it.reason) }.toMutableList()
        val signaled = exits.filter { it.reason == ApplicationExitInfo.REASON_SIGNALED }
            .toMutableList()
        val unclaimedNative = nativeCrashTimes.toMutableList()
        for (crash in crashes.filter { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE }) {
            val claimed = unclaimedNative
                .filter { kotlin.math.abs(it - crash.timestamp) <= SIGNALED_MATCH_WINDOW_MS }
                .minByOrNull { kotlin.math.abs(it - crash.timestamp) } ?: continue
            unclaimedNative.remove(claimed)
        }
        for (nativeAt in unclaimedNative.sorted()) {
            val hit = signaled
                .filter { kotlin.math.abs(it.timestamp - nativeAt) <= SIGNALED_MATCH_WINDOW_MS }
                .minByOrNull { kotlin.math.abs(it.timestamp - nativeAt) } ?: continue
            signaled.remove(hit)
            crashes += hit
        }
        return crashes.sortedBy { it.timestamp }
    }

    /**
     * 要不要触发连崩保护：最新一条崩溃/ANR 之前 10 分钟内还有一条，且最新一条
     * 比上次已处理的新（同一批崩溃只关一次开关，用户重新打开后不再被旧记录关掉）。
     */
    internal fun shouldProtect(
        exits: List<Exit>,
        lastHandledAt: Long,
        nativeCrashTimes: List<Long> = emptyList(),
    ): Boolean {
        val crashes = crashExits(exits, nativeCrashTimes)
        val latest = crashes.lastOrNull() ?: return false
        if (latest.timestamp <= lastHandledAt) return false
        return crashes.any { it.timestamp < latest.timestamp && latest.timestamp - it.timestamp <= WINDOW_MS }
    }

    /** native_crash.log 里每条记录的时间（新格式行首 time=<毫秒>）；旧格式没有时间，认不出不算。 */
    internal fun parseNativeCrashTimes(logText: String): List<Long> =
        Regex("""(?m)^time=(\d+)\b""").findAll(logText)
            .mapNotNull { it.groupValues[1].toLongOrNull() }.toList()

    /** 原生信号处理器写的崩溃日志（与 FileLogger 同放 files/logs/）。 */
    fun nativeCrashLogFile(context: Context): File = File(context.filesDir, "logs/native_crash.log")

    internal fun nativeCrashTimes(context: Context): List<Long> =
        runCatching { parseNativeCrashTimes(nativeCrashLogFile(context).readText()) }
            .getOrDefault(emptyList())

    /** 开关标记同步：失败重试几次，还失败返回 false 让调用方提示，不能默默吞掉。 */
    internal fun syncMarkersWithRetry(attempts: Int = 3, sync: () -> Boolean): Boolean {
        repeat(attempts.coerceAtLeast(1)) {
            if (runCatching(sync).getOrDefault(false)) return true
        }
        return false
    }

    fun dir(context: Context): File = File(context.filesDir, "crash-records")

    /**
     * 启动时同步做连崩保护判定（引擎初始化之前调用）：触发时关两个开关、同步标记、
     * 留提示。返回是否触发。只读退出记录列表，不读 trace，不挡启动太久。
     */
    fun protectIfRepeatedCrashes(context: Context): Boolean {
        if (!AndroidPlatform.processExitReasons) return false
        val app = context.applicationContext ?: context
        val exits = runCatching { exitInfos(app).map { Exit(it.timestamp, it.reason, it.pid) } }
            .getOrDefault(emptyList())
        val nativeTimes = nativeCrashTimes(app)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!shouldProtect(exits, prefs.getLong(KEY_LAST_HANDLED, 0L), nativeTimes)) return false
        // latest 只取崩溃类记录：拿全部退出记录的最大值会把划掉应用之类的
        // 非崩溃退出也记成已处理，之后真崩溃可能被误判成旧记录不再保护。
        val latest = crashExits(exits, nativeTimes).maxOf { it.timestamp }
        val wasOn = SettingsPreferences.sentenceEngineV11(app) ||
            SettingsPreferences.secondOpinionEnabled(app)
        // 先同步关掉两个开关（commit 落盘），再记已处理：顺序反了时进程在
        // 两步之间再崩，下次启动会以为处理过了、带着开着的开关继续崩。
        // 关开关落盘失败就不记已处理，下次启动重试。
        val switchesOff = SettingsPreferences.disableSentenceEngineAndSecondOpinionCommit(app) ||
            SettingsPreferences.disableSentenceEngineAndSecondOpinionCommit(app)
        if (!switchesOff) {
            FileLogger.w(TAG, "连崩保护关开关落盘失败，未记已处理，下次启动重试")
            return false
        }
        // 开关标记（原生侧认的文件）必须和开关一致：检查返回值，失败重试，
        // 还失败就记下来在提示里告诉用户，不能默默吞掉。
        val markersOk = syncMarkersWithRetry { CandidateModelAssets.syncSwitchMarkers(app) }
        if (!markersOk) {
            FileLogger.w(TAG, "连崩保护后开关标记同步失败（已重试），提示用户手动确认")
        }
        val handled = prefs.edit().putLong(KEY_LAST_HANDLED, latest)
            .putLong(KEY_NOTICE, System.currentTimeMillis())
            .putBoolean(KEY_MARKER_SYNC_FAILED, !markersOk)
            .commit()
        if (!handled) {
            // 开关已关但已处理没落盘：下次启动会再走一遍（关开关、同步标记都幂等），安全。
            FileLogger.w(TAG, "连崩保护已处理记录落盘失败，下次启动再走一遍")
        }
        FileLogger.w(TAG, "10 分钟内 2 次崩溃或 ANR，已自动关掉新整句引擎和第二意见（原开关开着=$wasOn，标记同步=$markersOk）")
        return true
    }

    /** 连崩保护提示的时间；0 表示没有待提示。用户点掉提示时才调用 [clearNotice]。 */
    fun noticeAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_NOTICE, 0L)

    /** 连崩保护时开关标记同步是否失败（提示里要单独告诉用户）。 */
    fun markerSyncFailed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_MARKER_SYNC_FAILED, false)

    fun clearNotice(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_NOTICE).remove(KEY_MARKER_SYNC_FAILED).apply()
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
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        else -> "REASON_$reason"
    }

    /**
     * 把系统留着的崩溃/ANR 记录写到私有目录（已存过的不重复写）。返回新存条数。
     * trace 按二进制原样保存，不当文本读。
     */
    @WorkerThread
    fun collect(context: Context): Int {
        if (!AndroidPlatform.processExitReasons) return 0
        val app = context.applicationContext ?: context
        val allInfos = runCatching { exitInfos(app) }.getOrDefault(emptyList())
        // 与连崩保护同一口径：SIGNALED 要有同一时段的 native_crash.log 记录才算。
        val crashKeys = crashExits(
            allInfos.map { Exit(it.timestamp, it.reason, it.pid) }, nativeCrashTimes(app))
            .map { it.timestamp to it.pid }.toSet()
        val infos = allInfos.filter { (it.timestamp to it.pid) in crashKeys }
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
     * 生成一个可分享的崩溃记录文件（zip：说明 + 二进制 trace + native_crash.log + 索引）。
     * 先收集一次系统记录再打包；一条都没有也生成带索引说明的文件，明说没有记录。
     * native_crash.log 是原生信号处理器自己写的（信号、调用栈、各 so 加载地址），
     * 系统没留 tombstone 时它是唯一的原生崩溃证据，必须带上。
     */
    @WorkerThread
    fun exportFile(context: Context): File {
        val app = context.applicationContext ?: context
        collect(app)
        val source = dir(app)
        val files = source.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }
        val nativeLog = nativeCrashLogFile(app).takeIf { it.isFile && it.length() > 0 }
        val out = File(app.filesDir, "crash-records-export.zip")
        val tmp = File(app.filesDir, "crash-records-export.zip.tmp")
        ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("index.txt"))
            zip.write(buildString {
                append("DustOra 崩溃记录\n")
                append("appVersion=").append(com.kingzcheung.xime.BuildConfig.VERSION_NAME).append('\n')
                append("exportedAt=").append(System.currentTimeMillis()).append('\n')
                append("records=").append(files.count { it.name.endsWith(".txt") }).append('\n')
                if (files.isEmpty() && nativeLog == null) append("系统没有留着的崩溃或 ANR 记录。\n")
                files.forEach { append(it.name).append(' ').append(it.length()).append('\n') }
                nativeLog?.let { append(it.name).append(' ').append(it.length()).append('\n') }
            }.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            for (file in files) {
                zip.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            if (nativeLog != null && files.none { it.name == nativeLog.name }) {
                zip.putNextEntry(ZipEntry(nativeLog.name))
                nativeLog.inputStream().use { it.copyTo(zip) }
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
