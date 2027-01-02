package com.kingzcheung.xime.settings

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.net.Uri
import com.kingzcheung.xime.BuildConfig
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 本地备份与恢复：备份包只写到用户用系统文件选择器选定的位置，不经过插件或服务器。
 *
 * 备份包格式（v2，兼容 v1：`_xime_backup/` 前缀外的条目一律视为 rime 目录相对路径）：
 * - `_xime_backup/manifest.json`                    格式版本、应用版本、是否含个人数据
 * - `_xime_backup/settings.json`                    设置项（kime_settings，类型保留，剔除设备状态键）
 * - `_xime_backup/prefs/<name>.json`                其他设置文件（[SETTINGS_PREFS]）
 * - `_xime_backup/files/<path>`                     filesDir 下的设置/学习文件（[isFilesEntry]）
 * - `_xime_backup/cells/<name>`                     导入、下载的分类词库（[isCellEntry]），不论是否勾选个人数据
 * - `_xime_backup/clipboard.json`                   剪贴板文字记录（[ClipboardExport] 的 JSON，见 [clipboardBackupItems]），
 *   恢复时合并进剪贴板，已有的不重复；旧版恢复不认识这个条目，会跳过
 * - `_xime_backup/typing_stats.txt`                打字统计（只有数字，[TYPING_STATS_ENTRY]），总会带；恢复时合并进现在的统计，
 *   同一份备份恢复几次不会重复加（[com.kingzcheung.xime.stats.TypingStats.restoreBackup]）；旧版恢复会跳过
 * - 包根的 rime 文件：`*.custom.yaml`、自定义布局方案、themes/ 背景图；
 *   勾选个人数据时另含 userdb（自造词与调频）、自定义短语与个人词库
 * - v1 的插件条目（plugin_configs/、plugins.xml、plugins/）仍可恢复，本地备份不再生成
 * - 以后的版本换了前缀和几个名字（[NewerBackupNames]）：读备份包的地方都先经过 [incomingEntry]，那样的备份包这一版也恢复得了
 *
 * 恢复走 [BackupRestoreTransaction]：先完整校验再落盘，失败回滚。
 */
object BackupManager {

    private const val TAG = "BackupManager"

    /** 备份包内元数据条目前缀（保留字，rime 目录不应有同名顶层文件）。 */
    const val META_PREFIX = "_xime_backup/"

    /** 备份包里的条目名：以后的版本用新前缀（[NewerBackupNames.META_PREFIX]）写的元数据条目当成 [META_PREFIX] 的，别的原样。读备份包的地方都先经过它。 */
    internal fun incomingEntry(name: String): String =
        if (name.startsWith(NewerBackupNames.META_PREFIX)) META_PREFIX + name.removePrefix(NewerBackupNames.META_PREFIX) else name

    const val FORMAT_VERSION = 2

    /** 设置项 SharedPreferences 文件名（SettingsPreferences.PREFS_NAME，此处避免依赖私有常量）。 */
    internal const val PREFS_NAME_SETTINGS = "kime_settings"

    /** 除 kime_settings 外随备份保存的设置文件（字幕显示、手写公式模式、模型下载源）。 */
    internal val SETTINGS_PREFS = listOf("caption_mode", "handwriting", "model_download_source",
        com.kingzcheung.xime.clipboard.CommonPhraseStore.PREFS_NAME)

    /**
     * 只带其中几个键的设置文件：clipboard_board 里还存着固定条目（pins），备份只带卡片文字大小、平铺/列表和图片占用上限。
     * card_max_lines 只为旧备份里的「1 行」恢复成列表（12-07 起行数、图片高度、张数都不再是设置）。
     */
    internal val PARTIAL_PREFS = mapOf("clipboard_board" to setOf("card_max_lines", "card_text_percent", "list_layout", "image_cache_mb"))

    /** 语音出字方式/手动组合所在的设置文件（AsrModelManager 的 asr_model）。 */
    internal const val VOICE_PREFS_NAME = "asr_model"

    /**
     * asr_model 里随备份走的键：手动组合 choice_*（听写各语言、千问开关）和旧的模型选择
     * selected_model / selected_model_<语言>。「推荐」就是没有 choice 键，所以导出总写这一条目
     * （哪怕是空的），恢复时先清本机这几个键再写备份里的——备份是推荐、恢复后也回到推荐，
     * 不留本机旧的手动组合。旧备份没有这一条目，恢复时不动本机语音选择。
     */
    internal fun isVoiceChoiceKey(key: String): Boolean =
        key == "selected_model" || key.startsWith("selected_model_") || key.startsWith("choice_")

    /** 只带一部分键的设置文件（固定键集或按前缀认的语音选择）。 */
    internal fun isPartialPrefs(name: String): Boolean = name in PARTIAL_PREFS || name == VOICE_PREFS_NAME

    /** 部分备份的设置文件只留允许的键，其余键导出不写、导入不认。 */
    internal fun partialPrefsData(name: String, json: String): String = when {
        name == VOICE_PREFS_NAME -> keepKeys(json) { isVoiceChoiceKey(it) }
        name in PARTIAL_PREFS -> keepKeys(json, PARTIAL_PREFS.getValue(name))
        else -> json
    }

    /** 只留 [keys] 里的键（[prefsToJson] 格式）。 */
    internal fun keepKeys(json: String, keys: Set<String>): String = keepKeys(json) { it in keys }

    /** 只留 [keep] 认的键（[prefsToJson] 格式）。 */
    internal fun keepKeys(json: String, keep: (String) -> Boolean): String {
        val root = org.json.JSONObject(json)
        root.keys().asSequence().toList().filter { !keep(it) }.forEach { root.remove(it) }
        return root.toString()
    }

    /** 描述本机部署/安装状态或指向未备份插件的键：导出不写，导入不覆盖（另含 `device_` 前缀的本机硬件判定和 [BOTTOM_CALIBRATION_KEYS]）。 */
    internal val DEVICE_STATE_KEYS = setOf(
        "deployment_done", "builtin_schemas_merged", "deployment_hash", "rime_assets_version",
        "setup_completed", "installed_market_ids",
        "clipboard_sync_enabled", "clipboard_sync_plugin_id", "backup_plugin_id",
        // 缺模型待下载/待开回是本机状态（2.0.72 条 4）：不随备份导出/导入，
        // 换机恢复后按本机模型重新对账记。
        "missing_models_pending", "missing_models_pending_switches"
    )

    private const val MAX_ARCHIVE_BYTES = 256L * 1024 * 1024

    private val BACKUP_SUBDIRS = setOf("learning-profiles", "handwriting_templates", "handwriting_training", "voice")

    private val HANDWRITING_FILES = setOf(
        "handwriting_templates/latin.json", "handwriting_templates/kana_och.json", "handwriting_training/samples.jsonl")

    /** filesDir 下允许经 `_xime_backup/files/` 往返的文件。 */
    internal fun isFilesEntry(relative: String, personal: Boolean): Boolean = when {
        relative == "custom-keyboard-layouts.json" -> true
        relative == DoublePinyinSchemes.FILE -> true
        relative == "user_ngram_cache.json" -> personal
        relative.startsWith("learning-profiles/") && relative.endsWith(".json") &&
            relative.count { it == '/' } == 1 -> personal
        // 手写：边写边学的模板和训练页录的样本
        relative in HANDWRITING_FILES -> personal
        // 语音用户词与手填词（个人数据）
        relative == "voice/user_words.txt" || relative == "voice/manual_words.txt" -> personal
        else -> false
    }

    /** 剪贴板记录在备份包里的条目。 */
    internal const val CLIPBOARD_ENTRY = META_PREFIX + "clipboard.json"

    /**
     * 备份带哪些剪贴板记录（用户 11-11 转述「备份不包括剪贴板」）：固定的和分组里的总是带；普通历史只在打开
     * 「包含剪贴板历史」时带。记下的密码（敏感）一律不带；图片不带（存在缓存目录，系统随时可能清）。
     */
    internal fun clipboardBackupItems(items: List<com.kingzcheung.xime.clipboard.ClipboardItem>, includeHistory: Boolean,
        inGroup: (com.kingzcheung.xime.clipboard.ClipboardItem) -> Boolean): List<com.kingzcheung.xime.clipboard.ClipboardItem> =
        com.kingzcheung.xime.clipboard.ClipboardExport.order(
            items.filter { !it.sensitive && (includeHistory || it.isPinned || inGroup(it)) }, includePinned = true)

    /** 本机要备份的剪贴板记录，写成 JSON；没有可带的或读不到时为 null（不影响其余备份）。 */
    private fun clipboardBackupJson(context: Context, includeHistory: Boolean): String? = runCatching {
        val groups = com.kingzcheung.xime.clipboard.ClipboardGroupStore.getInstance(context).state.value
        val all = kotlinx.coroutines.runBlocking {
            com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context).exportItems()
        }
        val items = clipboardBackupItems(all, includeHistory) { groups.groupOf("text:${it.id}") != null }
        if (items.isEmpty()) return@runCatching null
        java.io.StringWriter().also { out ->
            com.kingzcheung.xime.clipboard.ClipboardExport.write(items,
                com.kingzcheung.xime.clipboard.ClipboardExportFormat.JSON, out, System.currentTimeMillis()) { item ->
                groups.groupOf("text:${item.id}")?.name
            }
        }.toString()
    }.onFailure { Log.w(TAG, "clipboard backup skipped", it) }.getOrNull()

    /** 备份包里的剪贴板记录；没有（旧备份）或太大时为 null。 */
    internal fun clipboardEntry(bytes: ByteArray): String? =
        metaTextEntry(bytes, CLIPBOARD_ENTRY, com.kingzcheung.xime.clipboard.ClipboardImport.MAX_FILE_BYTES.toLong())

    /**
     * 打字统计在备份包里的条目（用户 12-13 转述：1.16.10 回退要卸载重装，统计全没了，备份里也没有）。
     * 只有计数，没有打过的文字，所以不看「包含词库和学习记录」，总会带。不放进 `files/`：旧版恢复见到不认识的 `files/` 条目会整包报错，
     * 放在元数据根下旧版会跳过。恢复不走文件覆盖：统计在输入法进程内存里，盖了文件也会被下一次写盘盖回去，改由 [importBackup] 合并。
     */
    internal const val TYPING_STATS_ENTRY = META_PREFIX + "typing_stats.txt"

    /** 备份包里的打字统计文本；旧备份没有、或大得不像统计时为 null。 */
    internal fun typingStatsEntry(bytes: ByteArray): String? = metaTextEntry(bytes, TYPING_STATS_ENTRY, MAX_TYPING_STATS_BYTES)

    /** 打字统计文件正常几十 KB（按天明细最多 400 天），超过这个就不认。 */
    private const val MAX_TYPING_STATS_BYTES = 4L * 1024 * 1024

    /** 本机打字统计写成备份条目；没有统计或读不到时为 null（不影响其余备份）。 */
    private fun typingStatsBackupText(context: Context): String? = runCatching {
        com.kingzcheung.xime.stats.TypingStats.backupText(context)
    }.onFailure { Log.w(TAG, "typing stats backup skipped", it) }.getOrNull()

    private fun metaTextEntry(bytes: ByteArray, entryName: String, maxBytes: Long): String? =
        ZipInputStream(bytes.inputStream()).use { input ->
            generateSequence { input.nextEntry }.firstOrNull { incomingEntry(it.name) == entryName } ?: return null
            val out = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                out.write(chunk, 0, read)
                if (out.size() > maxBytes) return null
            }
            out.toString(Charsets.UTF_8.name())
        }

    /** 分类词库目录（[CellDictionaryManager.store]）。 */
    internal const val CELLS_DIR = "cell-dictionaries"

    /**
     * 导入、下载的分类词库：词库文件、英文词表、启用状态和词条更新。随 APK 的内置词库不带，装好会自己补上。
     * 放在 `_xime_backup/cells/` 下：旧版恢复不认识这个目录会跳过，新备份在旧版上其余内容照样能恢复。
     */
    internal fun isCellEntry(name: String): Boolean =
        !name.contains('/') && !name.contains('\\') && !name.startsWith("cell_builtin_") && (name == "state.json" ||
            (name.startsWith("cell_") && (name.endsWith(".dict.yaml") || name.endsWith(".en.txt"))) ||
            (name.startsWith("word-updates-") && name.endsWith(".json")))

    /** rime 目录中属于设置（总是导出）的文件。 */
    internal fun isRimeSettingsFile(relative: String): Boolean =
        (!relative.contains('/') && relative.endsWith(".custom.yaml")) ||
            (!relative.contains('/') && relative.startsWith("custom_pinyin_") && relative.endsWith(".schema.yaml")) ||
            relative.startsWith("themes/")

    /** rime 目录中属于个人词库与学习数据的文件。 */
    internal fun isRimePersonalFile(relative: String): Boolean {
        val first = relative.substringBefore('/')
        // leveldb 的锁和运行日志不是数据，恢复时覆盖反而有害
        if (first.endsWith(".userdb")) return relative.substringAfterLast('/') !in setOf("LOCK", "LOG", "LOG.old")
        // 日语 azooKey 的学习记录（词典本身随 APK，不备份）
        if (relative.startsWith("azookey/memory/")) return true
        if (relative.contains('/')) return false
        return relative.endsWith(".userdb.txt") ||
            (relative.startsWith("custom_phrase") && relative.endsWith(".txt")) ||
            relative == "cyime_pins.txt" || relative == EnglishWordMemory.FILE_NAME || relative == EnglishWordMemory.DEMOTED_FILE_NAME ||
            // 删掉的现算整句（同一串编码不再首选，SentenceBlockList）
            relative == SentenceBlockList.FILE_NAME ||
            // 设置页「删掉的候选」：旧版本长按删掉、现在还屏蔽着的候选（九键、26 键各一份）
            relative == "t9-suppressed-v1.txt" || relative == "cyime-hidden-candidates.txt" ||
            // 补充词库生成的 user_cyime_cells_* 由补充词库设置重建，不算个人词库
            (relative.startsWith("user_") && !relative.startsWith("user_cyime_cells_") && relative.endsWith(".dict.yaml"))
    }

    /** 列出本地备份要写入的文件：条目名 → 源文件（纯 JVM，便于单测）。 */
    internal fun localBackupFiles(filesDir: File, includePersonal: Boolean): List<Pair<String, File>> {
        val result = mutableListOf<Pair<String, File>>()
        val rimeDir = File(filesDir, "rime")
        rimeDir.walkTopDown().filter { it.isFile }.forEach { file ->
            val relative = file.relativeTo(rimeDir).path.replace('\\', '/')
            if (isRimeSettingsFile(relative) || (includePersonal && isRimePersonalFile(relative))) {
                result += relative to file
            }
        }
        filesDir.walkTopDown()
            .onEnter { it == filesDir || (it.parentFile == filesDir && it.name in BACKUP_SUBDIRS) }
            .filter { it.isFile }
            .forEach { file ->
                val relative = file.relativeTo(filesDir).path.replace('\\', '/')
                if (isFilesEntry(relative, includePersonal)) result += (META_PREFIX + "files/" + relative) to file
            }
        File(filesDir, CELLS_DIR).listFiles().orEmpty()
            .filter { it.isFile && isCellEntry(it.name) }
            .forEach { result += (META_PREFIX + "cells/" + it.name) to it }
        return result.sortedBy { it.first }
    }

    /**
     * 选词记录（`*.userdb`，leveldb 目录）在输入法开着时一直在写：拷到一半赶上它整理文件，包里就缺了新文件，
     * 导出照样说成功，恢复时才发现记录坏了。先整份拷到 [temp]，拷完核对目录没换过文件，换过就重拷；
     * 日志文件只会往后加，加了不算变（leveldb 自己会丢掉末尾没写完的那条）。一直在变时报错，不写出坏备份。
     * （上游 ec7e7a92）
     */
    internal fun copyUserDbs(
        files: List<Pair<String, File>>,
        temp: File,
        copy: (File, File) -> Unit = { from, to -> from.copyTo(to, overwrite = true) },
    ): List<Pair<String, File>> {
        fun isUserDb(name: String) = !name.startsWith(META_PREFIX) && name.substringBefore('/').endsWith(".userdb") && '/' in name
        val (databases, others) = files.partition { isUserDb(it.first) }
        val copied = databases.groupBy({ it.first.substringBeforeLast('/') }, { it.second.parentFile!! }).flatMap { (prefix, dirs) ->
            val source = dirs.first()
            fun state() = source.listFiles().orEmpty().filter { it.isFile && isRimePersonalFile("$prefix/${it.name}") }
                .associate { it.name to if (it.name.endsWith(".log")) null else it.length() to it.lastModified() }
            val target = File(temp, prefix)
            repeat(USER_DB_COPY_ATTEMPTS) {
                target.deleteRecursively()
                check(target.mkdirs()) { "无法创建备份暂存目录" }
                val before = state()
                val complete = try {
                    before.keys.forEach { name -> copy(File(source, name), File(target, name)) }
                    true
                } catch (gone: java.io.IOException) {
                    // 拷的时候被整理掉了才重来；文件还在却读不出（存储满、损坏）照实报。
                    if (state() == before) throw gone
                    false
                }
                if (complete && state() == before) return@flatMap before.keys.map { "$prefix/$it" to File(target, it) }
            }
            throw java.io.IOException("选词记录正在写入，请稍后再备份")
        }
        return (others + copied).sortedBy { it.first }
    }

    private const val USER_DB_COPY_ATTEMPTS = 5

    /**
     * 底部位置、留白、调低和键盘量到的底部诊断是按这台机器的导航方式和屏幕定的：
     * 带到别的机器上就是错的（12-13 群友：手机导出的设置导进 OPPO 平板，没调过却带着手机的「留白 11 dp」，
     * 横屏键盘底下时有时无一条白线）。导出不写，导入不覆盖，换机器后按新机器自动判断。
     * 横竖屏分开记的值带 `@portrait`/`@landscape` 后缀，一起算。
     */
    private val BOTTOM_CALIBRATION_KEYS = setOf(
        SettingsPreferences.KEY_KEYBOARD_BOTTOM_PADDING_DP,
        SettingsPreferences.KEY_KEYBOARD_BOTTOM_LOWERING_DP,
        SettingsPreferences.KEY_KEYBOARD_BOTTOM_EDGE_LOWERING_DP,
        SettingsPreferences.KEY_KEYBOARD_BOTTOM_LOWERING_LIMIT_DP,
        SettingsPreferences.KEY_KEYBOARD_BOTTOM_DIAGNOSTIC,
        SettingsPreferences.KEY_KEYBOARD_BOTTOM_POSITION,
        SettingsPreferences.KEY_EDGE_TO_EDGE_KEYBOARD,
    )

    internal fun isBottomCalibrationKey(key: String): Boolean =
        key.substringBefore('@') in BOTTOM_CALIBRATION_KEYS

    internal fun stripDeviceState(json: String): String {
        val root = org.json.JSONObject(json)
        root.keys().asSequence().toList()
            .filter { it in DEVICE_STATE_KEYS || it.startsWith("device_") || isBottomCalibrationKey(it) }
            .forEach { root.remove(it) }
        return root.toString()
    }

    /** 关闭「包含词库和学习记录」导出时，一并剔除存在主设置里的外语/直上屏选词学习键。 */
    internal fun stripPersonalLearningPrefs(json: String): String {
        val root = org.json.JSONObject(json)
        root.keys().asSequence().toList()
            .filter(com.kingzcheung.xime.association.DirectWordLearning::isLearningPrefKey)
            .forEach { root.remove(it) }
        return root.toString()
    }

    /**
     * 写本地备份包到 [output]，返回写入的文件数（不含设置 JSON）。[clipboard]：剪贴板记录 JSON，null 不写；
     * [typingStats]：打字统计文本（[TYPING_STATS_ENTRY]），null 不写。
     */
    fun writeLocalBackup(context: Context, output: OutputStream, includePersonal: Boolean, clipboard: String? = null,
        typingStats: String? = null): Int {
        val settingsPrefs = context.getSharedPreferences(PREFS_NAME_SETTINGS, Context.MODE_PRIVATE)
        if (!KeySettingsBackup.canonical(prefsToJson(settingsPrefs))) {
            runCatching {
                KeysConfigHelper.loadConfig(context)
                LetterSwipeBindings.load(context, false)
            }
        }
        val strippedSettings = stripDeviceState(prefsToJson(settingsPrefs))
        val settings = if (includePersonal) strippedSettings else stripPersonalLearningPrefs(strippedSettings)
        val keySnapshot = KeySettingsBackup.canSnapshotInArchive(settings)
        val temp = File(context.cacheDir, "backup-${java.util.UUID.randomUUID()}")
        return try {
            val files = copyUserDbs(localBackupFiles(context.filesDir, includePersonal), temp)
            writeArchive(context, output, includePersonal, settings, keySnapshot, files, clipboard, typingStats)
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun writeArchive(context: Context, output: OutputStream, includePersonal: Boolean, settings: String,
        keySnapshot: Boolean, files: List<Pair<String, File>>, clipboard: String?, typingStats: String?): Int {
        ZipOutputStream(output).use { zos ->
            fun put(name: String, bytes: ByteArray) {
                zos.putNextEntry(ZipEntry(name)); zos.write(bytes); zos.closeEntry()
            }
            val manifest = org.json.JSONObject()
                .put("app", "CyIME")
                .put("format", FORMAT_VERSION)
                .put("versionName", BuildConfig.VERSION_NAME)
                .put("versionCode", BuildConfig.VERSION_CODE)
                .put("createdAt", System.currentTimeMillis())
                .put("personalData", includePersonal)
            if (keySnapshot) manifest.put("keySettingsSnapshot", KeySettingsBackup.SNAPSHOT_VERSION)
            put(META_PREFIX + "manifest.json", manifest.toString(2).toByteArray(Charsets.UTF_8))
            put(META_PREFIX + "settings.json", settings.toByteArray(Charsets.UTF_8))
            SETTINGS_PREFS.forEach { name ->
                val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                if (prefs.all.isNotEmpty()) put(META_PREFIX + "prefs/$name.json", prefsToJson(prefs).toByteArray(Charsets.UTF_8))
            }
            PARTIAL_PREFS.forEach { (name, keys) ->
                val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                if (prefs.all.keys.any { it in keys })
                    put(META_PREFIX + "prefs/$name.json", keepKeys(prefsToJson(prefs), keys).toByteArray(Charsets.UTF_8))
            }
            // 语音出字方式/手动组合总带（哪怕空的=推荐）：恢复时据此清掉本机旧手动组合，见 isVoiceChoiceKey。
            put(META_PREFIX + "prefs/$VOICE_PREFS_NAME.json",
                partialPrefsData(VOICE_PREFS_NAME,
                    prefsToJson(context.getSharedPreferences(VOICE_PREFS_NAME, Context.MODE_PRIVATE)))
                    .toByteArray(Charsets.UTF_8))
            clipboard?.let { put(CLIPBOARD_ENTRY, it.toByteArray(Charsets.UTF_8)) }
            typingStats?.let { put(TYPING_STATS_ENTRY, it.toByteArray(Charsets.UTF_8)) }
            files.forEach { (name, file) ->
                zos.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        Log.i(TAG, "Local backup written: files=${files.size} personal=$includePersonal")
        return files.size
    }

    /** 导出到用户选择的文档 Uri。 */
    fun exportTo(context: Context, uri: Uri, includePersonal: Boolean, includeClipboardHistory: Boolean = false): Result<Int> = runCatching {
        if (includePersonal) flushLearningForBackup(context)
        val clipboard = clipboardBackupJson(context, includeClipboardHistory)
        val typingStats = typingStatsBackupText(context)
        // 先在本机写完整，再动用户选的文件：选的常是上一份备份，边做边写时中途失败，旧的那份也毁了。（上游 6a2dec8d）
        // 最后拷贝这一步 openOutputStream(uri, "wt") 一打开就截断旧文件，拷贝中途失败照样毁旧备份，
        // 所以写之前先把旧内容留底、写完回读校验，失败把旧内容写回去（见 writeExportedFile）。
        val archive = File.createTempFile("backup-", ".zip", context.cacheDir)
        try {
            val count = archive.outputStream().buffered().use { writeLocalBackup(context, it, includePersonal, clipboard, typingStats) }
            writeExportedFile(context, uri, archive)
            count
        } finally {
            archive.delete()
        }
    }.onFailure { Log.e(TAG, "exportTo failed", it) }

    /**
     * 把本机已写完整的 [source] 写进用户选的文件，不毁掉它原来的内容。
     * 系统文件选择器给的 Uri 没法原子替换：openOutputStream(uri, "wt") 一打开就先截断，
     * 拷贝中途失败（存储满、云盘断线）旧备份就成了半截。所以顺序是：
     * 1. 先把旧内容整份留底到本机（读不到、或大过备份上限就停下，旧文件原样不动，请另选新文件）；
     * 2. 写新内容，写完回读逐字节校验；
     * 3. 任何一步失败，把留底的旧内容写回去再校验，报错里明说已恢复；
     *    连写回都失败时把旧内容留在应用 filesDir/exports/ 里，报错里写清文件名，不许假装没事。
     */
    internal fun writeExportedFile(context: Context, uri: Uri, source: File) {
        // 留底放持久目录不放缓存：写到一半进程被杀，缓存可能被清、没人恢复；
        // 持久留底下次启动能发现并提示用户（见 residualExportSnapshots）。
        val keepDir = File(context.filesDir, "exports").apply { mkdirs() }
        // 文件名里嵌目标键：同一目标持续失败（字幕自动保存反复写同一文件）时只留最新一份，
        // 不越积越多。先把新留底写完整，再删同目标的旧留底（见 pruneStaleSameTarget）。
        val targetKey = exportTargetKey(uri.toString())
        val snapshot = File(keepDir, residualSnapshotName(targetKey, System.currentTimeMillis()))
        var settled = false
        try {
            // 留底阶段失败时原文件还没动过，半截留底直接删，不留残留误报「导出被中断」；
            // 字幕自动保存反复失败也不会越积越多。
            try {
                snapshotOldExport(context, uri, snapshot)
            } catch (failure: Exception) {
                snapshot.delete()
                throw failure
            }
            // 新留底已完整落盘，这才删同目标旧留底；留底阶段失败时旧的还在，不先删后写。
            pruneStaleSameTarget(keepDir, RESIDUAL_PREFIX, targetKey, keepName = snapshot.name)
            replaceExportedFile(source, snapshot,
                openOutput = { context.contentResolver.openOutputStream(uri, "wt") ?: error("无法写入所选位置") },
                openInput = { context.contentResolver.openInputStream(uri) },
                keepDir = keepDir,
                onSettled = { settled = true },
                targetKey = targetKey)
        } finally {
            // 只有写成/恢复成/旧内容已另行保留时才删留底；其余情况留着，下次启动提示。
            if (settled) snapshot.delete()
        }
    }

    /** 导出中途留底的文件名前缀：残留说明上次导出可能被中断。 */
    internal const val RESIDUAL_PREFIX = "导出中途留底-"

    /** 恢复失败时另存的旧文件前缀：同样要在残留清单里看得见、删得掉。 */
    internal const val KEPT_PREFIX = "导出失败保留的旧文件-"

    /** 导出目标的键（Uri 的哈希前段）：嵌进留底文件名，同目标的新旧留底认得出来。 */
    internal fun exportTargetKey(target: String): String =
        "t" + java.security.MessageDigest.getInstance("SHA-256")
            .digest(target.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(24)

    internal fun residualSnapshotName(targetKey: String, nowMs: Long): String =
        "$RESIDUAL_PREFIX$targetKey-$nowMs.bak"

    internal fun keptExportName(targetKey: String, nowMs: Long): String =
        "$KEPT_PREFIX$targetKey-$nowMs.bak"

    /**
     * 同一目标、同一类（留底/保留）里该删的旧文件（纯逻辑）：只留 [keepName] 这一份最新。
     * 没嵌目标键的旧版文件认不出目标，不碰（残留清单里用户自己删）。
     */
    internal fun staleSameTarget(
        files: List<File>, prefix: String, targetKey: String, keepName: String,
    ): List<File> = files.filter {
        it.isFile && it.name != keepName && it.name.startsWith("$prefix$targetKey-")
    }

    /** 新的一份已落盘后，删同目标同类的旧文件；删不掉不影响本次导出，下次成功再清。 */
    internal fun pruneStaleSameTarget(dir: File, prefix: String, targetKey: String, keepName: String) {
        val files = dir.listFiles()?.toList() ?: return
        staleSameTarget(files, prefix, targetKey, keepName).forEach { runCatching { it.delete() } }
    }

    /** [dir] 里的导出中途留底（纯逻辑，便于单测）。 */
    internal fun residualSnapshotsIn(dir: File): List<File> =
        dir.listFiles { f ->
            f.isFile && (f.name.startsWith(RESIDUAL_PREFIX) || f.name.startsWith(KEPT_PREFIX))
        }
            ?.sortedBy { it.lastModified() } ?: emptyList()

    /** 上次导出中途被中断留下的旧内容留底；有就该提示用户，别静默删。 */
    fun residualExportSnapshots(context: Context): List<File> =
        residualSnapshotsIn(File(context.filesDir, "exports"))

    /** 本机文件安全替换：先写同目录临时文件再改名，失败旧文件原样不动。 */
    internal fun copyLocalFileSafely(source: File, dest: File) {
        dest.parentFile?.mkdirs()
        val temp = File(dest.parentFile, ".${dest.name}.tmp-${System.nanoTime()}")
        try {
            source.inputStream().use { input ->
                temp.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            if (!temp.renameTo(dest)) error("无法替换文件 ${dest.name}")
        } finally {
            temp.delete()
        }
    }

    /** [copyLocalFileSafely] 的字节版。 */
    internal fun writeLocalBytesSafely(dest: File, bytes: ByteArray) {
        dest.parentFile?.mkdirs()
        val temp = File(dest.parentFile, ".${dest.name}.tmp-${System.nanoTime()}")
        try {
            temp.writeBytes(bytes)
            if (!temp.renameTo(dest)) error("无法替换文件 ${dest.name}")
        } finally {
            temp.delete()
        }
    }

    /** [writeExportedFile] 的字节版（按键备份、跨端备份）：先落本机临时文件再走同一条路。 */
    internal fun writeExportedBytes(context: Context, uri: Uri, bytes: ByteArray) {
        val source = File.createTempFile("export-", ".tmp", context.cacheDir)
        try {
            source.writeBytes(bytes)
            writeExportedFile(context, uri, source)
        } finally {
            source.delete()
        }
    }

    /** 旧内容留底：读不到或超过备份上限就抛错，此时还没动过所选文件。 */
    private fun snapshotOldExport(context: Context, uri: Uri, snapshot: File) {
        val input = context.contentResolver.openInputStream(uri)
            ?: error("无法读取所选文件原来的内容，为免毁掉旧备份已停止导出，请另选一个新文件")
        input.use { from ->
            snapshot.outputStream().buffered().use { to ->
                val chunk = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = from.read(chunk)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_ARCHIVE_BYTES) {
                        "所选文件原来的内容超过 ${MAX_ARCHIVE_BYTES / 1024 / 1024} MB，无法留底，" +
                            "为免毁掉它已停止导出，请另选一个新文件"
                    }
                    to.write(chunk, 0, read)
                }
            }
        }
    }

    /**
     * [writeExportedFile] 的纯逻辑部分（便于单测）：[snapshot] 是旧内容留底，
     * 写 [source] 失败或回读对不上就把 [snapshot] 写回去；写回也失败时把旧内容
     * 留在 [keepDir] 并在异常里明说。成功返回，失败抛 [java.io.IOException]。
     */
    internal fun replaceExportedFile(
        source: File,
        snapshot: File,
        openOutput: () -> OutputStream,
        openInput: () -> java.io.InputStream?,
        keepDir: File,
        onSettled: () -> Unit = {},
        targetKey: String? = null,
    ) {
        fun writeAndVerify(file: File) {
            openOutput().use { out -> file.inputStream().use { it.copyTo(out) } }
            val back = openInput() ?: error("写完无法回读所选文件校验")
            back.use { input ->
                if (!sameBytes(input, file)) error("写完回读与要写的内容不一致")
            }
        }
        try {
            writeAndVerify(source)
            onSettled()
        } catch (failure: Exception) {
            Log.e(TAG, "export write failed, restoring previous content", failure)
            try {
                writeAndVerify(snapshot)
            } catch (restoreFailure: Exception) {
                keepDir.mkdirs()
                val kept = File(keepDir,
                    if (targetKey != null) keptExportName(targetKey, System.currentTimeMillis())
                    else "$KEPT_PREFIX${System.currentTimeMillis()}.bak")
                val keptOk = copyKeptExport(snapshot, kept)
                if (keptOk) {
                    onSettled()
                    // 新保留文件已完整落盘，再删同目标旧保留文件：持续失败也只留最新一份。
                    if (targetKey != null) {
                        pruneStaleSameTarget(keepDir, KEPT_PREFIX, targetKey, keepName = kept.name)
                    }
                }
                Log.e(TAG, "export restore failed, old content kept=${kept.absolutePath} ok=$keptOk", restoreFailure)
                throw java.io.IOException(
                    "导出失败（${failure.message ?: failure.javaClass.simpleName}），" +
                        "把所选文件恢复成导出前的内容也失败了（${restoreFailure.message ?: restoreFailure.javaClass.simpleName}）。" +
                        if (keptOk) "旧内容已留在应用里：exports/${kept.name}，请先别卸载应用，换个位置重新导出后再处理它。"
                        else "旧内容也没能留在应用里，所选文件可能已经损坏。", failure)
            }
            onSettled()
            throw java.io.IOException(
                "导出失败（${failure.message ?: failure.javaClass.simpleName}），" +
                    "所选文件已恢复为导出前的内容，旧备份还在。", failure)
        }
    }

    /**
     * 把旧内容留底拷成保留文件；拷贝失败的半截立刻删——持续失败（字幕自动保存）时
     * 不越积越多，半截也不是能恢复的旧内容，留着只会误报残留。
     */
    internal fun copyKeptExport(snapshot: File, kept: File,
        copy: (File, File) -> Unit = { from, to -> from.copyTo(to, overwrite = true) }): Boolean =
        runCatching { copy(snapshot, kept) }
            .onFailure { runCatching { kept.delete() } }.isSuccess

    /** 流与文件逐字节相同（回读校验用）。 */
    private fun sameBytes(input: java.io.InputStream, file: File): Boolean =
        file.inputStream().buffered().use { expected ->
            val a = ByteArray(64 * 1024)
            val b = ByteArray(64 * 1024)
            while (true) {
                val readA = readFully(input, a)
                val readB = readFully(expected, b)
                if (readA != readB) return false
                if (readA == 0) return true
                if (!a.copyOf(readA).contentEquals(b.copyOf(readB))) return false
            }
            @Suppress("UNREACHABLE_CODE") true
        }

    private fun readFully(input: java.io.InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    /** 备份包字节，内容和「导出备份」一样（WebDAV 上传用）。 */
    fun archiveBytes(context: Context, includePersonal: Boolean, includeClipboardHistory: Boolean): ByteArray {
        if (includePersonal) flushLearningForBackup(context)
        val clipboard = clipboardBackupJson(context, includeClipboardHistory)
        val typingStats = typingStatsBackupText(context)
        return java.io.ByteArrayOutputStream().also { writeLocalBackup(context, it, includePersonal, clipboard, typingStats) }.toByteArray()
    }

    /** 从别处（WebDAV）下载的备份包：太大或不是 CyIME 备份时拒绝，和 [readBackup] 同一条规矩。 */
    fun checkDownloadedBackup(bytes: ByteArray): ByteArray {
        require(bytes.size <= MAX_ARCHIVE_BYTES) { "备份文件过大" }
        require(isCyimeBackup(bytes)) { unrecognizedBackupMessage(bytes, downloaded = true) }
        return bytes
    }

    /** 联想学习在内存里最多 30 秒才落盘：导出前先写下去，备份才带得全最近学的。 */
    private fun flushLearningForBackup(context: Context) {
        runCatching {
            kotlinx.coroutines.runBlocking {
                com.kingzcheung.xime.association.AssociationManager.flushLearningForBackup(context)
            }
        }.onFailure { Log.w(TAG, "flush learning before backup failed", it) }
    }

    /** 读取用户选择的备份包；不是 CyIME 备份时拒绝，避免把任意 zip 解进 rime 目录。 */
    fun readBackup(context: Context, uri: Uri): Result<ByteArray> = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                total += read
                require(total <= MAX_ARCHIVE_BYTES) { "备份文件过大" }
                buffer.write(chunk, 0, read)
            }
            buffer.toByteArray()
        } ?: error("无法读取所选文件")
        require(isCyimeBackup(bytes)) { unrecognizedBackupMessage(bytes) }
        bytes
    }

    internal fun isKeySettingsBackupJson(bytes: ByteArray): Boolean =
        detectJsonBackupKind(bytes) == KeySettingsBackup.FORMAT

    internal fun isPortableBackupJson(bytes: ByteArray): Boolean =
        detectJsonBackupKind(bytes) == PORTABLE_JSON_KIND

    /** 「跨端备份（JSON）」的类型名（[detectJsonBackupKind]）。 */
    internal const val PORTABLE_JSON_KIND = "cyime-portable"

    /**
     * 用户在「从备份恢复」里选的文件是不是那两种 JSON 备份（[KeySettingsBackup.FORMAT] / [PORTABLE_JSON_KIND]）；手机 ZIP 备份或认不出时 null。
     * 12-13 P0 排查：1.16.11 只读一次 read()、只认 64 KB 以内的 JSON，大一点的按键备份、跨端备份不会自动分流，
     * read() 一次读不满时小文件也认不出。这里循环读满：开头是 ZIP（PK）立刻停；不是 `{` 开头的也立刻停；
     * 是 JSON 就读到 [PortableBackup.MAX_BYTES] 为止（各自的读取再按各自上限校验）。
     */
    internal fun probeJsonBackupKind(input: java.io.InputStream): String? {
        val head = readUpTo(input, 4)
        if (head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return null
        val first = head.firstOrNull { it != ' '.code.toByte() && it != '\n'.code.toByte() && it != '\r'.code.toByte() &&
            it != '\t'.code.toByte() && it != 0xEF.toByte() && it != 0xBB.toByte() && it != 0xBF.toByte() }
        if (first != null && first != '{'.code.toByte()) return null
        val all = head + readUpTo(input, PortableBackup.MAX_BYTES - head.size + 1)
        if (all.size > PortableBackup.MAX_BYTES) return null
        return detectJsonBackupKind(all)
    }

    /** 读到 [limit] 字节或读完为止；read() 一次不保证读满，要循环。 */
    internal fun readUpTo(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val read = input.read(chunk, 0, minOf(chunk.size, limit - out.size()))
            if (read < 0) break
            out.write(chunk, 0, read)
        }
        return out.toByteArray()
    }

    private fun detectJsonBackupKind(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > PortableBackup.MAX_BYTES) return null
        val firstNonWs = bytes.firstOrNull { it != ' '.code.toByte() && it != '\n'.code.toByte() &&
            it != '\r'.code.toByte() && it != '\t'.code.toByte() && it != 0xEF.toByte() &&
            it != 0xBB.toByte() && it != 0xBF.toByte() } ?: return null
        if (firstNonWs != '{'.code.toByte()) return null
        return runCatching {
            val root = org.json.JSONObject(bytes.toString(Charsets.UTF_8))
            when {
                root.optString("format") == KeySettingsBackup.FORMAT -> KeySettingsBackup.FORMAT
                root.has("schema") && root.has("phrases") -> PORTABLE_JSON_KIND
                else -> null
            }
        }.getOrNull()
    }

    internal fun unrecognizedBackupMessage(bytes: ByteArray, downloaded: Boolean = false): String = when (detectJsonBackupKind(bytes)) {
        KeySettingsBackup.FORMAT ->
            "所选文件是旧的「自定义按键备份」（.cyime-keys.json），请在「从备份恢复」里选它恢复"
        PORTABLE_JSON_KIND ->
            "所选文件是「跨端备份（JSON）」，请使用下方「跨端备份（JSON） → 导入 JSON」恢复"
        else -> if (downloaded) "此文件不是有效的 DustOra 备份" else "所选文件不是 DustOra 备份"
    }

    internal fun isCyimeBackup(bytes: ByteArray): Boolean = runCatching {
        ZipInputStream(bytes.inputStream()).use { input ->
            generateSequence { input.nextEntry }.any { incomingEntry(it.name) == META_PREFIX + "settings.json" }
        }
    }.getOrDefault(false)

    /**
     * 恢复后重新部署 Rime 并刷新自定义布局缓存，使设置立即生效。
     * 12-13 P0 排查：以前文件写进去以后布局或方案加载失败，只报「已写入，但…失败」，坏设置留在机器上，键盘可能就此起不来。
     * 现在写进去之前的文件和设置留一份（[BackupRestoreTransaction.Receipt]），加载或部署失败就整份退回去再部署一次，
     * 报「恢复失败，已退回恢复前的设置」。全部成功才算恢复完成。
     */
    /**
     * 恢复成功后顺带做缺模型对账（2.0.70 条 9）：本地文件和网盘（WebDAV）两条路都走这里，
     * 对账不再只挂在本地恢复的界面上。结果带缺失清单/关了哪些开关，界面据此弹窗；
     * 对账本身失败不算恢复失败，失败原因在结果里明说（条 13）。
     */
    suspend fun importBackup(
        context: Context, bytes: ByteArray,
    ): Result<com.kingzcheung.xime.model.MissingModels.ReconcileResult> {
        val receipt = restoreArchiveKeepingUndo(context, bytes).getOrElse { return Result.failure(it) }
        val reloadFailure = runCatching { reloadAfterRestore(context, bytes) }.exceptionOrNull()
        val deployed = reloadFailure == null &&
            runCatching { com.kingzcheung.xime.rime.RimeConfigHelper.redeploy(context) }.getOrDefault(false)
        if (reloadFailure == null && deployed) {
            receipt.discard()
            mergeClipboardAfterRestore(context, bytes)
            val reconcile = runCatching {
                com.kingzcheung.xime.model.MissingModels.reconcileAfterBackupImport(context)
            }.onFailure { Log.w(TAG, "missing model reconcile after restore failed", it) }
                .getOrElse {
                    com.kingzcheung.xime.model.MissingModels.ReconcileResult(
                        missing = runCatching {
                            com.kingzcheung.xime.model.MissingModels.missing(context)
                        }.getOrDefault(emptyList()),
                        failure = "缺模型对账没完成，请在设置首页检查模型下载",
                    )
                }
            return Result.success(reconcile)
        }
        val why = reloadFailure?.let { "布局或按键配置加载失败：${it.message ?: it.javaClass.simpleName}" } ?: "输入方案重新部署失败"
        Log.w(TAG, "restore rolled back: $why", reloadFailure)
        // 退回会整份覆盖 *.custom.yaml，和恢复时一样与部署同一把锁（5.4）。
        val undone = synchronized(com.kingzcheung.xime.rime.RimeConfigHelper.deploymentLock) {
            com.kingzcheung.xime.rime.RimeEngine.getInstance().restoreUserData { receipt.rollback() }
        }
        val rollbackReloadOk = runCatching { reloadAfterRestore(context, bytes) }
            .onFailure { Log.w(TAG, "reload after rollback failed", it) }
            .isSuccess
        val rollbackDeployed = rollbackReloadOk &&
            runCatching { com.kingzcheung.xime.rime.RimeConfigHelper.redeploy(context) }
                .onFailure { Log.w(TAG, "redeploy after rollback failed", it) }
                .getOrDefault(false)
        return Result.failure(Exception(rollbackFailureMessage(why, undone, rollbackDeployed)))
    }

    internal fun rollbackFailureMessage(why: String, undone: Result<Unit>, rollbackDeployed: Boolean): String = when {
        undone.isFailure -> "恢复失败（$why），退回恢复前的设置也没成功：${undone.exceptionOrNull()?.message ?: "未知错误"}"
        rollbackDeployed -> "恢复失败（$why），已退回恢复前的设置，键盘照旧可用"
        else -> "恢复失败（$why），已退回恢复前的设置，但输入方案重新部署未完成，请重启输入法或手动重新部署"
    }

    private suspend fun reloadAfterRestore(context: Context, bytes: ByteArray) {
        com.kingzcheung.xime.association.DirectWordLearning.clearCache()
        CustomKeyboardLayouts.load(context)
        // 自定义双拼只备份键位表，方案文件按它重新生成。
        DoublePinyinSchemes.install(context, SchemaManager.getRimeDir(context))
        KeysConfigHelper.loadConfig(context)
        com.kingzcheung.xime.clipboard.CommonPhraseStore.getInstance(context).reload()
        // 备份里带了联想学习文件才重读内存（旧备份没这条目就不动本机学习）：
        // 不重读的话内存旧数据下一次保存会把恢复进来的盖回去。重读后立刻生效，不用重启。
        if (hasLearningEntry(bytes)) {
            com.kingzcheung.xime.association.AssociationManager.reloadLearning(context)
        }
        // 常说的词、短语、个人词库恢复后，语音参考词表跟着重写，下一次说话就用新的。
        com.kingzcheung.xime.service.VoiceUserWords.refreshNow(context)
    }

    /** 备份包里有没有联想学习条目（user_ngram_cache.json）。 */
    internal fun hasLearningEntry(bytes: ByteArray): Boolean = runCatching {
        ZipInputStream(bytes.inputStream()).use { input ->
            generateSequence { input.nextEntry }.any {
                incomingEntry(it.name) == META_PREFIX + "files/user_ngram_cache.json"
            }
        }
    }.getOrDefault(false)

    /** 剪贴板记录、打字统计合并进来，已有的不重复；这一步失败不算恢复失败。只在恢复成功后做（合并的记录退不回去）。 */
    private suspend fun mergeClipboardAfterRestore(context: Context, bytes: ByteArray) {
        runCatching {
            clipboardEntry(bytes)?.let { json ->
                com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context)
                    .importItems(com.kingzcheung.xime.clipboard.ClipboardImport.parse(json))
            }
        }.onFailure { Log.w(TAG, "restore clipboard failed", it) }
        // 打字统计合并进现在的（不覆盖，重装后新打的不丢）；这一步失败也不算恢复失败。
        runCatching {
            typingStatsEntry(bytes)?.let { com.kingzcheung.xime.stats.TypingStats.restoreBackup(context, it) }
        }.onFailure { Log.w(TAG, "restore typing stats failed", it) }
    }

    /**
     * 常用语恢复的空保护：备份里的常用语是空的（没有 phrases 键、空串，或解不出一句）而本机已有，
     * 就把 phrases 键从要写的数据里摘掉、保留本机的，其余键（如迁移标记）照旧恢复；备份里有
     * 常用语、或本机本来就没有，都原样照旧。旧备份没有 common_phrases 条目时事务根本不调到这里。
     * 只在恢复备份内容时用：回滚快照（replace）不走这里，快照什么样就原样写回什么样。
     * 恢复后的 reload（[reloadAfterRestore]）从 prefs 重读，保留下来的本机常用语照常显示。
     */
    internal fun commonPhrasesRestoreData(incoming: ByteArray, localPhrases: String?): ByteArray {
        if (com.kingzcheung.xime.clipboard.CommonPhraseCodec.decode(localPhrases).isEmpty()) return incoming
        val key = com.kingzcheung.xime.clipboard.CommonPhraseStore.KEY_PHRASES
        val incomingPhrases = parsePrefs(incoming)[key] as? String
        if (incomingPhrases != null &&
            com.kingzcheung.xime.clipboard.CommonPhraseCodec.decode(incomingPhrases).isNotEmpty()) return incoming
        val root = org.json.JSONObject(incoming.toString(Charsets.UTF_8))
        root.remove(key)
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    internal fun preferenceStore(context: Context): BackupPreferenceStore = object : BackupPreferenceStore {
        override fun validate(json: ByteArray) { parsePrefs(json) }
        override fun snapshot(name: String) = prefsToJson(context.getSharedPreferences(name, Context.MODE_PRIVATE)).toByteArray()
        override fun restore(name: String, json: ByteArray, replace: Boolean, replaceKeyPrefs: Boolean) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            // 回滚快照（replace）原样写回；备份内容不覆盖本机部署状态
            val data = when {
                replace -> json
                name == PREFS_NAME_SETTINGS -> stripDeviceState(json.toString(Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
                // 只认允许的键，备份包写不进固定条目；语音选择也只认 choice_*/selected_model*
                isPartialPrefs(name) -> partialPrefsData(name, json.toString(Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
                // 备份里常用语为空而本机已有：不覆盖，保留本机（见 commonPhrasesRestoreData）
                name == com.kingzcheung.xime.clipboard.CommonPhraseStore.PREFS_NAME ->
                    commonPhrasesRestoreData(json, runCatching {
                        prefs.getString(com.kingzcheung.xime.clipboard.CommonPhraseStore.KEY_PHRASES, null)
                    }.getOrNull())
                else -> json
            }
            val removeKeys = when {
                name == PREFS_NAME_SETTINGS && !replace ->
                    // 旧备份恢复后羽毛图标要重新插一次菜单。
                    (if (replaceKeyPrefs) prefs.all.keys.filter(KeySettingsBackup::owns).toSet()
                     else emptySet()) + "quick_actions_smart_tidy_inserted"
                // 备份带了语音选择条目：先清本机旧的出字方式/手动组合再写备份里的，
                // 备份是「推荐」（没有 choice 键）恢复后也回到推荐，不留旧手动组合。
                name == VOICE_PREFS_NAME && !replace -> prefs.all.keys.filter(::isVoiceChoiceKey).toSet()
                else -> emptySet()
            }
            restorePrefsJson(prefs, data, replace, removeKeys)
            if (name == PREFS_NAME_SETTINGS) {
                com.kingzcheung.xime.association.DirectWordLearning.clearCache()
            }
        }
    }

    /** 和 [restoreArchive] 一样写进去，但留着写之前的文件和设置，调用方确认能用了再 [BackupRestoreTransaction.Receipt.discard]。 */
    internal fun restoreArchiveKeepingUndo(context: Context, bytes: ByteArray): Result<BackupRestoreTransaction.Receipt> =
        // 恢复会整份覆盖 *.custom.yaml，与部署同一把锁（5.4）。
        synchronized(com.kingzcheung.xime.rime.RimeConfigHelper.deploymentLock) {
            restoreArchiveKeepingUndoLocked(context, bytes)
        }

    private fun restoreArchiveKeepingUndoLocked(context: Context, bytes: ByteArray): Result<BackupRestoreTransaction.Receipt> {
        val filesDir = context.filesDir
        val store = preferenceStore(context)
        var receipt: BackupRestoreTransaction.Receipt? = null
        return com.kingzcheung.xime.rime.RimeEngine.getInstance().restoreUserData {
            BackupRestoreTransaction.begin(filesDir, store, bytes).map { receipt = it }
        }.map { receipt ?: error("恢复没有留下回退记录") }
            .onFailure { e -> Log.e(TAG, "restoreArchiveKeepingUndo failed", e) }
    }

    /** 校验 zip 条目路径并解压覆盖（rime 文件 + META 元数据路由），Android 入口。 */
    fun restoreArchive(context: Context, bytes: ByteArray): Result<Unit> =
        synchronized(com.kingzcheung.xime.rime.RimeConfigHelper.deploymentLock) {
            restoreArchiveLocked(context, bytes)
        }

    private fun restoreArchiveLocked(context: Context, bytes: ByteArray): Result<Unit> {
        val filesDir = context.filesDir
        val store = preferenceStore(context)
        return com.kingzcheung.xime.rime.RimeEngine.getInstance().restoreUserData {
            BackupRestoreTransaction.restore(filesDir, store, bytes)
        }.onSuccess {
            Log.i(TAG, "Restore done -> ${filesDir.path}")
        }.onFailure { e ->
            Log.e(TAG, "restoreArchive failed", e)
        }
    }

    // ---- prefs 备份/恢复（JSON，类型保留：b/i/l/f/s/ss） ----

    /** 序列化 prefs 全部键值（插件配置值为密文字符串，原样存取，不在备份链路解密）。 */
    fun prefsToJson(prefs: SharedPreferences): String {
        val root = org.json.JSONObject()
        for ((key, value) in prefs.all) {
            val entry = org.json.JSONObject()
            when (value) {
                is Boolean -> entry.put("t", "b").put("v", value)
                is Int -> entry.put("t", "i").put("v", value)
                is Long -> entry.put("t", "l").put("v", value)
                is Float -> entry.put("t", "f").put("v", value.toDouble())
                is String -> entry.put("t", "s").put("v", value)
                is Set<*> -> entry.put("t", "ss").put("v", org.json.JSONArray(value))
                else -> continue
            }
            root.put(key, entry)
        }
        return root.toString()
    }

    /** 按 [prefsToJson] 的类型标注恢复 prefs（合并写，不删除备份中不存在的新增键）。 */
    internal fun parsePrefs(json: ByteArray): Map<String, Any> {
        val root = org.json.JSONObject(json.toString(Charsets.UTF_8))
        return root.keys().asSequence().associateWith { key ->
            val entry = root.getJSONObject(key)
            when (entry.getString("t")) {
                "b" -> entry.getBoolean("v")
                "i" -> entry.getInt("v")
                "l" -> entry.getLong("v")
                "f" -> entry.getDouble("v").toFloat()
                "s" -> entry.getString("v")
                "ss" -> entry.getJSONArray("v").let { arr ->
                    (0 until arr.length()).mapTo(mutableSetOf()) { arr.getString(it) }
                }
                else -> error("不支持的设置类型: $key")
            }
        }
    }

    fun restorePrefsJson(
        prefs: SharedPreferences,
        json: ByteArray,
        replace: Boolean = false,
        removeKeys: Set<String> = emptySet(),
    ) {
        val values = parsePrefs(json)
        val editor = prefs.edit()
        if (replace) editor.clear()
        removeKeys.forEach { editor.remove(it) }
        values.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        check(editor.commit()) { "写入设置失败" }
    }

    /** 文件管理导出的设置条目；插件配置可能含密码，插件及其注册表一律不打包。 */
    internal fun collectMetaEntries(context: Context): List<Pair<String, ByteArray>> {
        val entries = mutableListOf<Pair<String, ByteArray>>()
        val settingsPrefs = context.getSharedPreferences(PREFS_NAME_SETTINGS, Context.MODE_PRIVATE)
        entries += (META_PREFIX + "settings.json") to
            stripDeviceState(prefsToJson(settingsPrefs)).toByteArray(Charsets.UTF_8)
        return entries
    }
}
