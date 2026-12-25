package com.kingzcheung.xime.util

import android.content.Context
import android.util.Log
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.feedback.FeedbackRecorder
import com.kingzcheung.xime.settings.SettingsPreferences
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.ArrayList
import java.util.concurrent.LinkedBlockingQueue

object FileLogger {
    private const val TAG = "FileLogger"
    private const val MAX_LOG_SIZE = 5 * 1024 * 1024
    private const val MAX_LOG_FILES = 10
    /** 所有 APP 日志合计上限；常驻进程写满单个文件就轮转，不再只在启动时检查。 */
    private const val MAX_TOTAL_LOG_BYTES = 30L * 1024 * 1024
    private val ACTIVE_NAME = Regex("""kime_\d{8}(-[a-z0-9]+)?\.log""")
    private const val QUEUE_CAPACITY = 4096
    private const val RETENTION_CLEAN_INTERVAL_MS = 60L * 60 * 1000
    
    private var logFile: File? = null
    private var logsDir: File? = null
    private var filesDir: File? = null
    /** 上次按 24 小时清理的时间；写入时最多一小时清一次，常驻进程不用等重启。 */
    @Volatile private var lastRetentionCleanAt = 0L
    private var isInitialized = false
    /** 各进程写自己的文件（:asr → kime_日期-asr.log），不再几个进程追加同一个文件。 */
    private var processSuffix = ""
    private var openedDay: LocalDate? = null

    /**
     * 每次打开日志文件（进程启动、跨天、写满换文件）先写的几行设备信息，在 [init] 前设置。
     * 不受调试日志开关限制，公开版也写；只能放设备和版本信息，不能放用户输入的文字。
     */
    @Volatile
    var fileHeader: String = ""

    /** 调试日志总开关：同时控制 v/d/i 级 logcat 和文件日志。
     * 默认关闭；仅 Debug 构建可启用，警告/错误始终保留。 */
    @Volatile
    private var verboseLoggingEnabled = false
    
    private val logQueue = LinkedBlockingQueue<String>(QUEUE_CAPACITY)
    private var writer: BufferedWriter? = null
    private var running = false
    private val writeLock = Any()
    
    // java.time 格式化器线程安全；SimpleDateFormat 在多线程写日志时会写出错乱时间。
    private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val fileDateFormat = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val rotatedFormat = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

    /** 当天正在写的文件名（含其他进程的），清理日志时必须保留。 */
    fun isActiveLogName(name: String, today: LocalDate = LocalDate.now()): Boolean =
        ACTIVE_NAME.matches(name) && name.startsWith("kime_${fileDateFormat.format(today)}")

    /** 崩溃标记文件名前缀：crash-<日志文件名>，和日志放同一目录。带标记的日志留 7 天（[LogRetention.CRASH_RETENTION_MS]）。 */
    private const val CRASH_MARK_PREFIX = "crash-"

    private fun crashMark(file: File): File = File(file.parentFile, CRASH_MARK_PREFIX + file.name)

    private fun isCrashMarked(file: File): Boolean = crashMark(file).isFile

    /**
     * 崩溃处理器用：给当前日志文件留个崩溃标记，清理时这份日志按崩溃日志留 7 天，
     * 不跟普通日志一样 24 小时就删。标记文件只写崩溃时间，不带任何输入内容。
     */
    fun markCrashLog() {
        val file = logFile ?: return
        runCatching { crashMark(file).writeText(System.currentTimeMillis().toString()) }
    }
    
    fun init(context: Context) {
        if (isInitialized) return
        if (!com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(context) && !context.isDeviceProtectedStorage) return
        try {
            filesDir = context.filesDir
            logsDir = File(context.filesDir, "logs")
            if (!logsDir!!.exists()) {
                logsDir!!.mkdirs()
            }
            
            verboseLoggingEnabled = SettingsPreferences.isVerboseLoggingEnabled(context)
            processSuffix = android.app.Application.getProcessName().substringAfter(':', "")
                .lowercase().filter { it.isLetterOrDigit() }.let { if (it.isEmpty()) "" else "-$it" }
            
            openLogFile()
            // 「问题反馈」录日志：每个进程都跟着 files/feedback/live/ACTIVE 开关（见 FeedbackRecorder）。
            runCatching { FeedbackRecorder.init(context.filesDir, processSuffix) }
            cleanExpiredLogs()
            cleanOldLogs()
            cleanOrphanedLogs()
            
            running = true
            Thread({ flusherLoop() }, "log-flusher").also { it.isDaemon = true }.start()
            
            isInitialized = true
            i(TAG, "FileLogger initialized, log file: ${logFile!!.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize FileLogger", e)
        }
    }
    
    private fun openLogFile() = synchronized(writeLock) {
        val day = LocalDate.now()
        val today = fileDateFormat.format(day)
        logFile = File(logsDir!!, "kime_$today$processSuffix.log")
        
        if (logFile!!.exists() && logFile!!.length() > MAX_LOG_SIZE) {
            val ts = rotatedFormat.format(LocalDateTime.now())
            val newLogFile = File(logsDir!!, "kime_$ts$processSuffix.log")
            logFile!!.renameTo(newLogFile)
            logFile = File(logsDir!!, "kime_$today$processSuffix.log")
        }
        
        writer?.close()
        writer = BufferedWriter(FileWriter(logFile, true)).also { w ->
            val header = fileHeader
            if (header.isNotEmpty()) {
                val timestamp = dateFormat.format(LocalDateTime.now())
                header.lineSequence().forEach { w.write("$timestamp [I] $TAG: $it\n") }
                w.flush()
            }
        }
        openedDay = day
    }

    /** 写满单个文件或跨天时换文件，并按数量和总大小清理旧日志。 */
    private fun rotateIfNeeded() {
        val file = logFile ?: return
        if (file.length() <= MAX_LOG_SIZE && openedDay == LocalDate.now()) return
        openLogFile()
        cleanOldLogs()
    }
    
    private fun flusherLoop() {
        val batch = ArrayList<String>(100)
        while (running) {
            try {
                batch.clear()
                batch.add(logQueue.take())
                logQueue.drainTo(batch, 99)

                val w = writer ?: continue
                synchronized(writeLock) {
                    for (line in batch) {
                        w.write(line)
                    }
                    w.flush()
                }
                rotateIfNeeded()
                maybeCleanExpiredLogs()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            } catch (e: Exception) {
                Log.e(TAG, "Log flusher error", e)
            }
        }
    }
    
    fun isInitialized(): Boolean = isInitialized

    /** 运行时切换 verbose 日志（跨进程通过设置项/onStartInput 同步）。 */
    fun setVerboseLoggingEnabled(enabled: Boolean) {
        verboseLoggingEnabled = enabled
    }
    
    /**
     * 要不要拼调试级日志：开发版开了调试日志，或者用户在「问题反馈」里正在录日志（公开版也录，
     * 只写进录制文件，过 LogRedactor 去掉文字，不进平时的日志文件、不进 logcat）。
     */
    fun isVerboseLoggingEnabled(): Boolean = debugVerbose() || FeedbackRecorder.capturing

    private fun debugVerbose(): Boolean = BuildConfig.DEBUG && verboseLoggingEnabled

    private fun verbose(level: Char, tag: String, message: String) {
        if (debugVerbose()) {
            when (level) { 'V' -> Log.v(tag, message); 'D' -> Log.d(tag, message); else -> Log.i(tag, message) }
            writeToFile(level.toString(), tag, message)
        }
        if (FeedbackRecorder.capturing) FeedbackRecorder.offer(level, tag, message)
    }

    fun v(tag: String, message: String) {
        if (isVerboseLoggingEnabled()) verbose('V', tag, message)
    }

    fun d(tag: String, message: String) {
        if (isVerboseLoggingEnabled()) verbose('D', tag, message)
    }

    fun i(tag: String, message: String) {
        if (isVerboseLoggingEnabled()) verbose('I', tag, message)
    }

    /** 高频路径先检查开关，关闭时连字符串插值也不执行。 */
    inline fun i(tag: String, message: () -> String) {
        if (isVerboseLoggingEnabled()) i(tag, message())
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        Log.w(tag, message, throwable)
        val fullMessage = if (throwable != null) {
            "$message\n${throwable.stackTraceToString()}"
        } else {
            message
        }
        writeToFile("W", tag, fullMessage)
    }
    
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        Log.e(tag, message, throwable)
        val fullMessage = if (throwable != null) {
            "$message\n${throwable.stackTraceToString()}"
        } else {
            message
        }
        writeToFile("E", tag, fullMessage)
    }
    
    fun wtf(tag: String, message: String, throwable: Throwable? = null) {
        Log.wtf(tag, message, throwable)
        val fullMessage = if (throwable != null) {
            "$message\n${throwable.stackTraceToString()}"
        } else {
            message
        }
        writeToFile("F", tag, fullMessage)
    }
    
    private fun writeToFile(level: String, tag: String, message: String) {
        if (!isInitialized) return
        if (level != "V" && level != "D" && level != "I" && FeedbackRecorder.capturing) {
            FeedbackRecorder.offer(level[0], tag, message)
        }
        try {
            val timestamp = dateFormat.format(LocalDateTime.now())
            val logLine = "$timestamp [$level] $tag: ${message.take(8192)}\n"
            logQueue.offer(logLine)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to queue log", e)
        }
    }
    
    private fun cleanOldLogs() {
        try {
            logsDir?.let { dir ->
                val logFiles = dir.listFiles()
                    ?.filter { it.name.startsWith("kime_") && it.name.endsWith(".log") }
                    ?.sortedByDescending { it.lastModified() }
                    ?: emptyList()
                
                val now = System.currentTimeMillis()
                var total = 0L
                logFiles.forEachIndexed { index, file ->
                    total += file.length()
                    // 崩溃日志（带 crash- 标记）留 7 天，数量/总量上限也不先删它，过期了连标记一起删。
                    val crash = isCrashMarked(file)
                    val overLimit = !crash && (index >= MAX_LOG_FILES || total > MAX_TOTAL_LOG_BYTES)
                    val expired = now - file.lastModified() >
                        if (crash) LogRetention.CRASH_RETENTION_MS else LogRetention.RETENTION_MS
                    // 其他进程今天正在写的文件不删：删了空间也不释放，新日志还会丢。
                    if ((overLimit || expired) && file != logFile && !isActiveLogName(file.name)) {
                        file.delete()
                        if (crash) crashMark(file).delete()
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clean old logs", e)
        }
    }
    
    fun getCurrentLogFile(): File? = logFile
    
    fun getAllLogFiles(): List<File> {
        return logsDir?.listFiles()
            ?.filter { it.name.startsWith("kime_") && it.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }
    
    fun clearAllLogs() {
        try {
            logsDir?.listFiles()
                ?.filter { it.name.startsWith("kime_") || it.name.startsWith(CRASH_MARK_PREFIX) }
                ?.forEach { it.delete() }
            
            openLogFile()
            
            i(TAG, "All logs cleared")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear logs", e)
        }
    }
    
    private fun cleanOrphanedLogs() {
        try {
            logsDir?.let { dir ->
                dir.listFiles()
                    ?.filter { it.name.endsWith(".log") && !it.name.startsWith("kime_") }
                    ?.forEach { file ->
                        if (file.length() > MAX_LOG_SIZE) {
                            file.delete()
                        }
                    }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clean orphaned logs", e)
        }
    }

    private fun cleanRimeLogs(dir: File) {
        try {
            if (!dir.exists()) return
            rimeLogsToDelete(dir.listFiles()?.toList().orEmpty()).forEach { it.delete() }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clean rime logs", e)
        }
    }

    /**
     * 日志保留（[LogRetention]）：普通日志留 24 小时，带崩溃标记的留 7 天。启动时清一次，
     * 写入时每小时再清（[maybeCleanExpiredLogs]），日志查看器打开前也清（[pruneExpiredLogs]）。
     * 覆盖三处落盘：files/logs（当天文件、写满轮转的 kime_时间.log、日志查看器能看到的孤儿 .log）、
     * files/rime/logs（librime 的 glog 文件，FATAL 的按崩溃日志留 7 天）、
     * files/feedback/live（问题反馈录制，含 .old 轮转文件）。
     * 正在录的当前文件不删（删了后面的日志会丢）；录制的 .old 轮转文件已关，过期照删。
     * 录下存好的段（feedback/recordings）是没提交的反馈片段，在 Feedbacks.prune 里留 7 天。
     */
    private fun cleanExpiredLogs(now: Long = System.currentTimeMillis()) {
        lastRetentionCleanAt = now
        val root = filesDir ?: return
        runCatching {
            logsDir?.let { dir ->
                // 普通日志 24 小时；带崩溃标记的 7 天内不删，过了 7 天连标记一起删。
                LogRetention.deleteExpired(dir, now,
                    include = { it.name.endsWith(".log") },
                    keep = { file ->
                        file == logFile || isActiveLogName(file.name) ||
                            (isCrashMarked(file) && now - file.lastModified() <= LogRetention.CRASH_RETENTION_MS)
                    })
                dir.listFiles()?.filter { it.name.startsWith(CRASH_MARK_PREFIX) }?.forEach { mark ->
                    val log = File(dir, mark.name.removePrefix(CRASH_MARK_PREFIX))
                    if (!log.isFile || now - log.lastModified() > LogRetention.CRASH_RETENTION_MS) {
                        log.delete(); mark.delete()
                    }
                }
            }
        }.onFailure { Log.e(TAG, "Failed to clean expired logs", it) }
        cleanRimeLogs(File(File(root, "rime"), "logs"))
        runCatching {
            val liveActive = FeedbackRecorder.live != null
            LogRetention.deleteExpired(FeedbackRecorder.liveDir(root), now,
                include = { it.name.endsWith(".log") },
                keep = { liveActive && !it.name.endsWith(".old.log") })
        }.onFailure { Log.e(TAG, "Failed to clean expired feedback logs", it) }
    }

    /** 写入时清理：最多一小时一次，检查本身只是一次时间比较。 */
    private fun maybeCleanExpiredLogs() {
        val now = System.currentTimeMillis()
        if (now - lastRetentionCleanAt >= RETENTION_CLEAN_INTERVAL_MS) cleanExpiredLogs(now)
    }

    /** 日志查看器打开前调用：没写日志的常驻进程也不会把超过 24 小时的日志列出来。 */
    fun pruneExpiredLogs() {
        if (isInitialized) cleanExpiredLogs()
    }

    /**
     * librime 用 glog 写日志，文件名是 rime.kime.<主机>.<用户>.log.WARNING.<时间>.<进程号>，不以 .log 结尾，
     * 以前只认 .log，一个都没清过：每次启动引擎都多几个文件。保留最新 [MAX_LOG_FILES] 个，单个超过
     * [MAX_LOG_SIZE] 的删掉；指向最新文件的 rime.kime.WARNING 等链接不动。
     */
    internal fun rimeLogsToDelete(files: List<File>, now: Long = System.currentTimeMillis()): List<File> {
        val logs = files.filter { it.isFile && RIME_LOG.matches(it.name) }.sortedByDescending { it.lastModified() }
        // FATAL 是引擎崩溃留下的，按崩溃日志留 7 天；其余 24 小时。数量/大小上限照旧。
        val expired = LogRetention.expired(logs.filter { ".log.FATAL." !in it.name }, now) +
            LogRetention.expired(logs.filter { ".log.FATAL." in it.name }, now,
                retentionMs = LogRetention.CRASH_RETENTION_MS)
        return (logs.drop(MAX_LOG_FILES) + logs.filter { it.length() > MAX_LOG_SIZE } + expired).distinct()
    }

    private val RIME_LOG = Regex(""".+\.log(\.(INFO|WARNING|ERROR|FATAL)\..+)?""")

    fun reopenLogFile() {
        openLogFile()
    }

    fun flush() {
        writer?.flush()
    }

    /**
     * 同步把队列中尚未落盘的日志全部写出并 flush。
     * 崩溃处理器必须用这个而不是 [flush]：[flush] 只刷 writer，
     * 队列里的行仍依赖后台 flusher 线程，进程即将被杀时会丢失。
     */
    fun flushNow() {
        if (!isInitialized) return
        try {
            val batch = ArrayList<String>(logQueue.size)
            logQueue.drainTo(batch)
            val w = writer ?: return
            synchronized(writeLock) {
                for (line in batch) {
                    w.write(line)
                }
                w.flush()
            }
        } catch (e: Exception) {
            Log.e(TAG, "flushNow failed", e)
        }
    }
}