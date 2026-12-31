package com.kingzcheung.xime.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    /** [latest] 是 GitHub 上最新的正式版；没有任何正式版时为 null。 */
    data class UpToDate(val latest: String?) : AppUpdateState
    data class Available(val release: AppRelease) : AppUpdateState
    data class Downloading(val release: AppRelease, val downloaded: Long, val total: Long) : AppUpdateState
    data class ReadyToInstall(val release: AppRelease, val file: File) : AppUpdateState
    data class Failed(val message: String, val release: AppRelease?, val detail: String? = null) : AppUpdateState
}

/**
 * 应用内检查更新：GitHub Releases 与仓库里的静态版本清单（四条 jsDelivr 加 raw）
 * 多地址并行查、带时间戳绕缓存，取版本最大的；两边都失败才报错、不报「已是最新」。
 * 两条线路都只指向 DustOra 仓库，不走魔搭副本（那是上游的）。
 * 下载先走 jsDelivr 分块备用包（逐块验、拼回验整包哈希），下不动再换 GitHub 直链；
 * 核对哈希和签名后交给系统安装程序。
 * Android 不允许普通应用静默安装，每次都由用户在系统界面里点「安装」。自动检查默认打开（只查不下载），手动关过的保持关。
 */
object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val PREFS = "app_update"
    private const val KEY_AUTO = "auto_check"
    private const val KEY_LAST_CHECK = "last_check_ms"
    /** 用户点了「跳过此版本」的版本；不比它新的版本不在设置首页提示，关于页手动检查照常显示。 */
    private const val KEY_SKIPPED = "skipped_version"
    /** 键盘提示里点了「不再提示」的版本：这一版永远不再在键盘上弹，新版本再弹。 */
    private const val KEY_NEVER_PROMPT = "never_prompt_version"
    /** 键盘提示里点了「稍后提示」的版本和下次可再提示的时间（1 天后）。 */
    private const val KEY_SNOOZE_VERSION = "snooze_prompt_version"
    private const val KEY_SNOOZE_UNTIL = "snooze_prompt_until_ms"
    /** 已查到的最新版本（落盘）：进程被杀重启后、节流期内也能在键盘上提示，不用等下次检查。 */
    private const val KEY_LATEST = "latest_release_json"
    /** 自动检查节流：每天查一次（键盘弹出、打开设置共用；boss 2026-12-13 定）。 */
    internal const val AUTO_INTERVAL_MS = 24L * 60 * 60 * 1000
    /** 「稍后提示」后隔多久再在键盘上提示同一版本。 */
    internal const val SNOOZE_MS = 24L * 60 * 60 * 1000
    /** 下载前至少留出的余量，免得把存储塞满。 */
    private const val SPACE_MARGIN = 64L * 1024 * 1024

    /**
     * 老人版是单独打的包，换成公开包会丢掉老人版的界面，不给更新入口。
     * 从 F-Droid 装的也不给：更新走商店（[storeManaged]）。
     */
    val supported: Boolean get() = !BuildConfig.ELDER && !storeManaged

    /** 由 F-Droid 一类商店安装，见 [AppUpdateCatalog.isStoreInstaller]；进程启动时由 [init] 读一次。 */
    @Volatile
    var storeManaged: Boolean = false
        private set

    @Volatile private var initialized = false

    /**
     * 恢复安装来源、跳过版本和上次查到的新版。A5 起进程启动时在后台调用；
     * 用户抢先打开键盘或设置页时入口会再叫一次，这里保证只真正读一次。
     */
    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        storeManaged = AppUpdateCatalog.isStoreInstaller(installerOf(context))
        _skipped.value = prefs(context).getString(KEY_SKIPPED, null)
        // 上次查到的新版落了盘：进程重启后先恢复，键盘弹出就能提示，不等下一次检查。
        if (_state.value is AppUpdateState.Idle) {
            loadPersistedLatest(context)?.let { _state.value = AppUpdateState.Available(it) }
        }
    }

    /** 把已查到的最新版本落盘；没有新版时清掉。只存提示和下载要用的字段。 */
    private fun persistLatest(context: Context, release: AppRelease?) {
        val editor = prefs(context).edit()
        if (release == null) {
            editor.remove(KEY_LATEST)
        } else {
            val json = org.json.JSONObject()
                .put("version", release.version).put("tag", release.tag).put("pageUrl", release.pageUrl)
            fun assetJson(asset: AppReleaseAsset) = org.json.JSONObject()
                .put("name", asset.name).put("url", asset.url)
                .put("size", asset.sizeBytes).put("sha256", asset.sha256 ?: org.json.JSONObject.NULL)
                .put("mirrors", org.json.JSONArray(asset.mirrors))
                .also { obj ->
                    asset.mirror?.let { mirror ->
                        obj.put("mirror", org.json.JSONObject()
                            .put("chunkSize", mirror.chunkSize)
                            .put("chunks", org.json.JSONArray(mirror.chunks.map { chunk ->
                                org.json.JSONObject().put("name", chunk.name)
                                    .put("size", chunk.sizeBytes).put("sha256", chunk.sha256)
                                    .put("ref", chunk.ref)
                            })))
                    }
                }
            release.asset?.let { json.put("asset", assetJson(it)) }
            release.otherEdition?.let { json.put("other", assetJson(it)) }
            json.put("notes", org.json.JSONArray(release.notes.map {
                org.json.JSONObject().put("version", it.version).put("markdown", it.markdown)
            }))
            editor.putString(KEY_LATEST, json.toString())
        }
        editor.apply()
    }

    private fun loadPersistedLatest(context: Context): AppRelease? {
        val raw = prefs(context).getString(KEY_LATEST, null) ?: return null
        return runCatching {
            val json = org.json.JSONObject(raw)
            fun asset(key: String): AppReleaseAsset? = json.optJSONObject(key)?.let { a ->
                AppReleaseAsset(
                    name = a.getString("name"), url = a.getString("url"),
                    sizeBytes = a.optLong("size", 0L),
                    sha256 = a.optString("sha256").takeIf { it.isNotBlank() && it != "null" },
                    mirrors = a.optJSONArray("mirrors")?.let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                    }.orEmpty(),
                    // 落盘的分块清单按同一套校验重新解析，对不上就当没有、回退直链。
                    mirror = a.optJSONObject("mirror")?.let { m ->
                        // 旧落盘（2.0.39）ref 在顶层、新落盘每块自带 ref，两种都认。
                        val legacyRef = m.optString("ref")
                        val chunks = m.optJSONArray("chunks")?.let { arr ->
                            (0 until arr.length()).mapNotNull { i ->
                                arr.optJSONObject(i)?.let { c ->
                                    MirrorChunk(c.optString("name"), c.optLong("size", 0L),
                                        c.optString("sha256").lowercase(),
                                        c.optString("ref").ifBlank { legacyRef })
                                }
                            }
                        }.orEmpty()
                        val size = a.optLong("size", 0L)
                        MirrorManifest(m.optLong("chunkSize", 0L), chunks)
                            .takeIf { manifest ->
                                manifest.chunkSize in 1..20_000_000L &&
                                    chunks.isNotEmpty() &&
                                    chunks.all { it.sizeBytes in 1..20_000_000L &&
                                        it.sha256.matches(Regex("[0-9a-f]{64}")) &&
                                        it.ref.matches(Regex("[0-9a-f]{40}")) &&
                                        it.name.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+/part-[0-9]{3}\\.bin")) } &&
                                    chunks.sumOf { it.sizeBytes } == size &&
                                    chunks.dropLast(1).all { it.sizeBytes == manifest.chunkSize } &&
                                    chunks.groupBy { it.ref }.values.all { shard ->
                                        shard.sumOf { it.sizeBytes } <= 50_000_000L }
                            }
                    },
                )
            }
            val notes = json.optJSONArray("notes")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { ReleaseNote(it.optString("version"), it.optString("markdown")) }
                }
            }.orEmpty()
            AppRelease(
                version = json.getString("version"), tag = json.getString("tag"),
                pageUrl = json.optString("pageUrl", AppUpdateCatalog.RELEASES_PAGE),
                asset = asset("asset"),
                notes = notes, otherEdition = asset("other"),
            ).takeIf { AppUpdateCatalog.isNewer(it.version, BuildConfig.VERSION_NAME) }
        }.getOrNull()
    }

    private fun installerOf(context: Context): String? = try {
        val pm = context.packageManager
        if (com.kingzcheung.xime.platform.AndroidPlatform.installSource) pm.getInstallSourceInfo(context.packageName).installingPackageName
        else @Suppress("DEPRECATION") pm.getInstallerPackageName(context.packageName)
    } catch (_: Exception) {
        null
    }

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state

    private val _skipped = MutableStateFlow<String?>(null)
    /** 跳过的版本，见 [KEY_SKIPPED]。 */
    val skipped: StateFlow<String?> = _skipped

    fun isSkipped(release: AppRelease, skipped: String? = _skipped.value): Boolean =
        skipped != null && AppUpdateCatalog.compareVersions(release.version, skipped) <= 0

    fun skip(context: Context, version: String) {
        prefs(context).edit().putString(KEY_SKIPPED, version).apply()
        _skipped.value = version
    }

    fun clearSkip(context: Context) {
        if (_skipped.value == null) return
        prefs(context).edit().remove(KEY_SKIPPED).apply()
        _skipped.value = null
    }

    private val _keyboardPrompt = MutableStateFlow<AppRelease?>(null)
    /**
     * 键盘上方要弹的更新提示。只在键盘弹出那一刻由 [onKeyboardShown] 置上：
     * 检查结果在打字中途回来也不往上蹦，等下次弹出键盘再提示，不打断输入。
     */
    val keyboardPrompt: StateFlow<AppRelease?> = _keyboardPrompt

    /**
     * 这一版现在该不该在键盘上提示。纯判定，单测覆盖：
     * 自动检查关了不提示；跳过/不再提示的版本不提示；「稍后提示」未到时间不提示。
     */
    internal fun shouldPromptOnKeyboard(
        release: AppRelease,
        autoEnabled: Boolean,
        sensitiveEditor: Boolean = false,
        skipped: String?,
        neverPrompt: String?,
        snoozeVersion: String?,
        snoozeUntilMs: Long,
        nowMs: Long,
    ): Boolean {
        if (!autoEnabled) return false
        // 密码/验证码/支付类输入框不弹提示，不打断敏感输入。
        if (sensitiveEditor) return false
        if (skipped != null && AppUpdateCatalog.compareVersions(release.version, skipped) <= 0) return false
        if (neverPrompt != null && AppUpdateCatalog.compareVersions(release.version, neverPrompt) <= 0) return false
        if (snoozeVersion == release.version && nowMs < snoozeUntilMs) return false
        return true
    }

    /** 键盘提示所处阶段：还没下、下载中、已下好、下载失败。 */
    internal enum class KeyboardPromptPhase { AVAILABLE, DOWNLOADING, READY, FAILED }

    /**
     * 打开键盘这一刻该弹哪一版（纯判定，单测覆盖）：只认打开之前就已查到并落盘的 [pending]；
     * 打开后后台检查查到的新版不走这里，要等下次打开键盘再弹。
     * 下载中/已下好/下载失败每个阶段只弹一次（[alreadyShown] 为这一阶段已经弹过）：
     * 以前这三态绕过稍后/不再提示，每次打开输入法都弹「正在下载…已下载 28%」（boss 真机）。
     * 进度随时能在设置更新页看；下好提示安装也只弹一次。
     * 敏感输入框和「不再提示」对所有阶段都生效；稍后/跳过只挡还没开始下的提示，
     * 用户已经点了下载的，下好/失败那一次照常弹。
     */
    internal fun promptForKeyboardOpen(
        pending: AppRelease?,
        phase: KeyboardPromptPhase,
        sensitiveEditor: Boolean,
        skipped: String?,
        neverPrompt: String?,
        snoozeVersion: String?,
        snoozeUntilMs: Long,
        nowMs: Long,
        alreadyShown: Boolean = false,
    ): AppRelease? {
        val release = pending ?: return null
        if (sensitiveEditor) return null
        if (neverPrompt != null && AppUpdateCatalog.compareVersions(release.version, neverPrompt) <= 0) return null
        if (alreadyShown) return null
        return when (phase) {
            KeyboardPromptPhase.AVAILABLE -> release.takeIf {
                shouldPromptOnKeyboard(
                    it, autoEnabled = true, sensitiveEditor = false, skipped = skipped,
                    neverPrompt = neverPrompt, snoozeVersion = snoozeVersion,
                    snoozeUntilMs = snoozeUntilMs, nowMs = nowMs,
                )
            }
            KeyboardPromptPhase.DOWNLOADING,
            KeyboardPromptPhase.READY,
            KeyboardPromptPhase.FAILED -> release
        }
    }

    /**
     * 键盘上已经弹过/被压下的「版本|阶段」：下载中、下好、失败各记一次，弹过不再弹；
     * 取消下载、关掉失败提示时记 AVAILABLE，免得刚关掉下次打开又弹「发现新版本」。
     * 只记内存：进程重启后下载任务也已不在，状态回到未下载，按稍后/不再提示的落盘记录走。
     */
    private val shownKeyboardPrompts = mutableSetOf<String>()

    private fun keyboardPromptKey(version: String, phase: KeyboardPromptPhase) = "$version|${phase.name}"

    private fun markKeyboardPromptShown(version: String, phase: KeyboardPromptPhase) {
        synchronized(shownKeyboardPrompts) { shownKeyboardPrompts += keyboardPromptKey(version, phase) }
    }

    private fun keyboardPromptAlreadyShown(version: String, phase: KeyboardPromptPhase): Boolean =
        synchronized(shownKeyboardPrompts) { keyboardPromptKey(version, phase) in shownKeyboardPrompts }

    private fun clearKeyboardPromptShown(version: String) {
        synchronized(shownKeyboardPrompts) {
            shownKeyboardPrompts.removeAll { it.startsWith("$version|") }
        }
    }

    /** 状态变到 [phase] 时提示卡正开着：这一阶段算已弹过，关掉键盘再打开不重弹。 */
    private fun markShownIfPromptOpen(version: String, phase: KeyboardPromptPhase) {
        if (_keyboardPrompt.value?.version == version) markKeyboardPromptShown(version, phase)
    }

    /**
     * 键盘弹出时调用（输入法窗口显示）：先看手头有没有之前已查到并落盘的新版，有就把提示置上；
     * 再按每天一次节流在后台查一次（不卡键盘弹出）。这次查到的新版不在当次弹，
     * 等下次打开键盘才提示（boss 2026-12-14 改回），打字中途绝不蹦出来。
     * 自动检查关了就不查不弹；敏感输入框（密码/支付）不弹；检查失败不打扰。
     */
    fun onKeyboardShown(context: Context, sensitiveEditor: Boolean = false) {
        val app = context.applicationContext
        init(app)
        if (!supported) return
        if (!isAutoCheckEnabled(app)) {
            _keyboardPrompt.value = null
            return
        }
        val pending = when (val current = _state.value) {
            is AppUpdateState.Available -> current.release
            is AppUpdateState.Downloading -> current.release
            is AppUpdateState.ReadyToInstall -> current.release
            is AppUpdateState.Failed -> current.release
            else -> loadPersistedLatest(app)?.also { _state.value = AppUpdateState.Available(it) }
        }
        val phase = when (_state.value) {
            is AppUpdateState.Downloading -> KeyboardPromptPhase.DOWNLOADING
            is AppUpdateState.ReadyToInstall -> KeyboardPromptPhase.READY
            is AppUpdateState.Failed -> KeyboardPromptPhase.FAILED
            else -> KeyboardPromptPhase.AVAILABLE
        }
        val p = prefs(app)
        val prompt = promptForKeyboardOpen(
            pending = pending,
            phase = phase,
            sensitiveEditor = sensitiveEditor, skipped = _skipped.value,
            neverPrompt = p.getString(KEY_NEVER_PROMPT, null),
            snoozeVersion = p.getString(KEY_SNOOZE_VERSION, null),
            snoozeUntilMs = p.getLong(KEY_SNOOZE_UNTIL, 0L),
            nowMs = System.currentTimeMillis(),
            alreadyShown = pending != null && keyboardPromptAlreadyShown(pending.version, phase),
        )
        _keyboardPrompt.value = prompt
        // 下载中/下好/失败这一阶段弹过就记下，下次打开键盘不重弹；还没开始下的不记，
        // 没做选择关掉键盘，下次打开照常提示，直到点了稍后/不再提示/立即更新。
        if (prompt != null && phase != KeyboardPromptPhase.AVAILABLE) {
            markKeyboardPromptShown(prompt.version, phase)
        }
        checkIfDue(app)
    }

    /** 「稍后提示」：关掉本次，同一版本 1 天后再在键盘上提示。 */
    fun snoozeKeyboardPrompt(context: Context) {
        val release = _keyboardPrompt.value ?: return
        prefs(context).edit()
            .putString(KEY_SNOOZE_VERSION, release.version)
            .putLong(KEY_SNOOZE_UNTIL, System.currentTimeMillis() + SNOOZE_MS)
            .apply()
        _keyboardPrompt.value = null
    }

    /** 「不再提示」：这一版永远不再在键盘上弹，新版本再弹。 */
    fun neverPromptOnKeyboard(context: Context) {
        val release = _keyboardPrompt.value ?: return
        prefs(context).edit().putString(KEY_NEVER_PROMPT, release.version).apply()
        _keyboardPrompt.value = null
    }

    /** 提示卡上的关闭（下载中取消等场景只关卡，不记稍后/不再提示）。 */
    fun dismissKeyboardPrompt() {
        _keyboardPrompt.value = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // 检查和下载各用各的任务：自动检查在跑时用户点下载不能被挡下，
    // 下载在跑时自动检查也不能被挡下，取消下载只取消下载那一个。
    @androidx.annotation.VisibleForTesting
    internal var checkJob: Job? = null
    @androidx.annotation.VisibleForTesting
    internal var downloadJob: Job? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isAutoCheckEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, true)

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO, enabled).apply()
        if (enabled) checkIfDue(context) else _keyboardPrompt.value = null
    }

    /** 打开设置/弹出键盘时调用：清掉已经装上的旧安装包；开了自动检查且离上次超过一天才去查。 */
    fun checkIfDue(context: Context) {
        val app = context.applicationContext
        init(app)
        scope.launch { cleanupInstalled(app) }
        if (!supported || !isAutoCheckEnabled(app)) return
        val last = prefs(app).getLong(KEY_LAST_CHECK, 0L)
        if (!isAutoCheckDue(last, System.currentTimeMillis())) return
        check(app, manual = false)
    }

    /**
     * 自动检查到没到时间：离上次记录满 [AUTO_INTERVAL_MS] 才查。纯判定，单测覆盖。
     * 自动检查失败时把上次记录往前挪到「失败时刻减去（一天减一小时）」（见 [check]），
     * 于是失败后 1 小时再试，不用等满一天；时钟往回跳（间隔为负）照旧立即查。
     */
    internal fun isAutoCheckDue(lastCheckMs: Long, nowMs: Long): Boolean =
        (nowMs - lastCheckMs) !in 0 until AUTO_INTERVAL_MS

    /** 自动检查失败时不打扰，保持原状态；手动检查把失败原因显示出来。 */
    fun check(context: Context, manual: Boolean = true) {
        val app = context.applicationContext
        init(app)
        if (!supported || checkJob?.isActive == true) return
        checkJob = scope.launch {
            if (manual) _state.value = AppUpdateState.Checking
            try {
                val latest = fetchLatest()
                prefs(app).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
                val newer = latest?.takeIf { AppUpdateCatalog.isNewer(it.version, BuildConfig.VERSION_NAME) }
                persistLatest(app, newer)
                // 正在下载/已下好/下载失败是用户已经点了更新的：自动检查结果不许覆盖，提示卡不回退。
                val busy = _state.value is AppUpdateState.Downloading ||
                    _state.value is AppUpdateState.ReadyToInstall ||
                    _state.value is AppUpdateState.Failed
                if (manual || !busy) {
                    // 手动检查是用户主动问的：之前取消/关失败压下的这一版提示恢复。
                    if (manual && newer != null) {
                        synchronized(shownKeyboardPrompts) {
                            shownKeyboardPrompts.remove(
                                keyboardPromptKey(newer.version, KeyboardPromptPhase.AVAILABLE))
                        }
                    }
                    _state.value = if (newer != null) AppUpdateState.Available(newer)
                        else AppUpdateState.UpToDate(latest?.version)
                    // 已是最新（比如刚更新完）：键盘提示撤掉。
                    if (_state.value is AppUpdateState.UpToDate) _keyboardPrompt.value = null
                    // 查到新版只落盘（persistLatest 已存），不在当次打开里弹；
                    // 下次打开键盘时 onKeyboardShown 读落盘的最新版再提示，打字中途绝不蹦。
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.w(TAG, "检查更新失败：${e.message}")
                if (manual) _state.value = failedState(app, e, UpdateFailureStage.CHECK, null)
                // 自动检查失败不打扰，但别等满一天：把上次检查时间往前挪，
                // 1 小时后下次打开键盘/设置就再试（isAutoCheckDue 按一天节流算）。
                else prefs(app).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis() - (AUTO_INTERVAL_MS - 60L * 60 * 1000)).apply()
            }
        }
    }

    /**
     * 只查咱们 fork，多地址并行（boss 2026-12-24 定）：GitHub Releases API 与静态版本清单
     * （四条 jsDelivr 加 raw）同时查、都带时间戳绕缓存，取版本最大的、同版本合并分块清单；
     * 两边都失败才把 GitHub 那次的错误抛出去，绝不拿失败当「已是最新」。不走魔搭副本（那是上游的）。
     */
    private suspend fun fetchLatest(): AppRelease? = AppUpdateCatalog.resolveLatest(
        current = BuildConfig.VERSION_NAME,
        first = { fetchFrom() },
        second = {
            try {
                fetchFromStatic()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.w(TAG, "静态版本清单也查不到：${e.message}")
                throw e
            }
        },
    )

    private fun fetchFrom(): AppRelease? {
        // 并行检查里 GitHub 这条也不能久等：整条 15 秒封顶，静态清单那条 5 秒就回来。
        val shortClient = client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
        val builder = Request.Builder().header("User-Agent", "DustOra/${BuildConfig.VERSION_NAME}")
        builder.url("${AppUpdateCatalog.RELEASES_API}&t=${System.currentTimeMillis()}")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
        shortClient.newCall(builder.build()).execute().use { response ->
            if (response.code == 403 || response.code == 429) throw IOException("rate-limited")
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return AppUpdateCatalog.latest(response.body.string(), BuildConfig.BUNDLED_MODELS, Build.SUPPORTED_ABIS.toList(),
                current = BuildConfig.VERSION_NAME)
        }
    }

    private suspend fun fetchFromStatic(): AppRelease {
        // 四个 jsDelivr 域名与 raw 全部并行全查取版本最大的（单条旧缓存不能判「已是最新」），
        // 每条带时间戳绕缓存、5 秒短超时。
        // 日志只记域名和结果，不记用户信息。
        val shortClient = client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
        return AppUpdateCatalog.newestFromStatic(BuildConfig.VERSION_NAME) { url ->
            val host = android.net.Uri.parse(url).host ?: url
            try {
                val request = Request.Builder().url("$url?t=${System.currentTimeMillis()}")
                    .header("User-Agent", "DustOra/${BuildConfig.VERSION_NAME}").build()
                shortClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val release = AppUpdateCatalog.latestFromStatic(response.body.string(), BuildConfig.BUNDLED_MODELS,
                        Build.SUPPORTED_ABIS.toList(), current = BuildConfig.VERSION_NAME)
                        ?: throw IOException("静态版本清单解析失败")
                    FileLogger.i(TAG, "静态清单 $host 成功：${release.version}")
                    release
                }
            } catch (e: Exception) {
                FileLogger.w(TAG, "静态清单 $host 失败：${e.message}")
                throw e
            }
        }
    }

    fun isMeteredNetwork(context: Context): Boolean = try {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        capabilities != null && !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    } catch (_: Exception) { false }

    // 缓存目录：不进备份，空间紧张时系统可以清掉，大不了重新下载。
    private fun updatesDir(context: Context) = File(context.cacheDir, "updates")

    /** 下载安装包；断了再点会接着上次的进度下。 */
    fun download(context: Context, release: AppRelease) {
        val asset = release.asset ?: return
        if (downloadJob?.isActive == true) return
        val app = context.applicationContext
        // 新一轮下载：这一版各阶段的「已弹过」清掉重新计；提示卡正开着点的下载，
        // 下载中这一阶段就算弹过了，关掉键盘再打开不重弹进度。
        clearKeyboardPromptShown(release.version)
        markShownIfPromptOpen(release.version, KeyboardPromptPhase.DOWNLOADING)
        downloadJob = scope.launch {
            val dir = updatesDir(app).apply { mkdirs() }
            // 只留这一个版本的文件。
            dir.listFiles()?.filter { it.name != asset.name && it.name != asset.name + ".part" }?.forEach { it.delete() }
            val target = File(dir, asset.name)
            val partial = File(dir, asset.name + ".part")
            try {
                if (!(target.isFile && target.length() == asset.sizeBytes && digestMatches(target, asset.sha256))) {
                    target.delete()
                    val needed = asset.sizeBytes - partial.length().coerceAtMost(asset.sizeBytes) + SPACE_MARGIN
                    if (dir.usableSpace in 0 until needed) throw IOException("ENOSPC")
                    if (asset.sizeBytes > 0 && partial.length() > asset.sizeBytes) partial.delete()
                    fetchVerified(release, asset, partial)
                    if (!partial.renameTo(target)) throw IOException("无法保存安装包")
                }
                verifyApk(app, target)?.let { problem ->
                    target.delete()
                    _state.value = AppUpdateState.Failed(problem, release)
                    markShownIfPromptOpen(release.version, KeyboardPromptPhase.FAILED)
                    return@launch
                }
                _state.value = AppUpdateState.ReadyToInstall(release, target)
                // 下好时提示卡正开着：安装提示算已弹过这一次，之后打开键盘不重弹。
                markShownIfPromptOpen(release.version, KeyboardPromptPhase.READY)
            } catch (e: CancellationException) {
                _state.value = AppUpdateState.Available(release)
                throw e
            } catch (e: Exception) {
                FileLogger.w(TAG, "下载更新失败：${e.message}")
                _state.value = failedState(app, e, UpdateFailureStage.DOWNLOAD, release)
                markShownIfPromptOpen(release.version, KeyboardPromptPhase.FAILED)
            }
        }
    }

    /** 用户点了失败提示的「关闭」：清掉失败状态，回到未检查；下次手动检查照常。 */
    fun dismissFailure() {
        val failed = _state.value as? AppUpdateState.Failed ?: return
        // 关掉失败提示后别在下次打开键盘时又弹「发现新版本」；手动检查或新版出来再提示。
        failed.release?.let { markKeyboardPromptShown(it.version, KeyboardPromptPhase.AVAILABLE) }
        _state.value = AppUpdateState.Idle
    }

    fun cancelDownload() {
        val current = _state.value
        downloadJob?.cancel()
        if (current is AppUpdateState.Downloading) {
            _state.value = AppUpdateState.Available(current.release)
            // 刚取消下载，下次打开键盘别马上又弹「发现新版本」；手动检查或新版出来再提示。
            markKeyboardPromptShown(current.release.version, KeyboardPromptPhase.AVAILABLE)
            if (_keyboardPrompt.value?.version == current.release.version) _keyboardPrompt.value = null
        }
    }

    /**
     * 下载顺序（boss 2026-12-24 定）：有分块备用包先走 jsDelivr 分块（逐块下、逐块验
     * 大小和 SHA-256、拼回整包），下不动或整包校验不过再换 GitHub 直链 [AppReleaseAsset.url]，
     * 最后才是其他备用线路。几条路下的是同一个文件，换路时接着已下的部分续传；
     * 没有 sha256 时不走分块也不换线路，免得拼进别处的内容。
     */
    private suspend fun fetchVerified(release: AppRelease, asset: AppReleaseAsset, partial: File) {
        val startedMs = System.currentTimeMillis()
        var firstError: Exception? = null
        val mirror = asset.mirror?.takeIf { !asset.sha256.isNullOrBlank() }
        if (mirror != null && (asset.sizeBytes <= 0 || partial.length() < asset.sizeBytes)) {
            try {
                fetchMirrorChunks(release, asset, mirror, partial)
                if (asset.sizeBytes > 0 && partial.length() != asset.sizeBytes) throw IOException("不完整")
                if (!digestMatches(partial, asset.sha256)) {
                    partial.delete()
                    throw IOException("校验失败")
                }
                FileLogger.i(TAG, "update_download_ok route=mirror chunks=${mirror.chunks.size} elapsed_ms=${System.currentTimeMillis() - startedMs} size=${partial.length()} fallback=0")
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                FileLogger.w(TAG, "分块备用包下载失败，换 GitHub 直链：${e.message}")
                firstError = e
                if (partial.length() > asset.sizeBytes && asset.sizeBytes > 0) partial.delete()
            }
        }
        val urls = listOf(asset.url) + if (asset.sha256.isNullOrBlank()) emptyList() else asset.mirrors
        for (url in urls) {
            try {
                // 上次已下完但没校验完时不再请求（越界续传会得到 416）。
                if (asset.sizeBytes <= 0 || partial.length() < asset.sizeBytes) fetchApk(release, asset, url, partial)
                if (asset.sizeBytes > 0 && partial.length() != asset.sizeBytes) throw IOException("不完整")
                if (!digestMatches(partial, asset.sha256)) {
                    partial.delete()
                    throw IOException("校验失败")
                }
                FileLogger.i(TAG, "update_download_ok route=direct chunks=0 elapsed_ms=${System.currentTimeMillis() - startedMs} size=${partial.length()} fallback=${if (firstError != null) 1 else 0}")
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                FileLogger.w(TAG, "从 $url 下载失败：${e.message}")
                if (firstError == null) firstError = e
                if (partial.length() > asset.sizeBytes && asset.sizeBytes > 0) partial.delete()
            }
        }
        throw firstError ?: IOException("没有下载地址")
    }

    /**
     * 逐块下备用包拼进 [partial]：已拼好的整块不重下（[partial] 先截到整块边界，
     * 半块丢掉重下这一块）；每块在四个 jsDelivr 域名间轮换重试，下到临时文件验完
     * 大小和 SHA-256 才拼进去，坏块不进整包。整包哈希在 [fetchVerified] 里再验一次。
     */
    private suspend fun fetchMirrorChunks(
        release: AppRelease, asset: AppReleaseAsset, mirror: MirrorManifest, partial: File,
    ) {
        val chunkTemp = File(partial.parentFile, partial.name + ".chunk")
        var doneBytes = 0L
        var startIndex = 0
        // 已有进度只认整块：找到 partial 长度覆盖到的整块数，多出的半块截掉。
        while (startIndex < mirror.chunks.size &&
            doneBytes + mirror.chunks[startIndex].sizeBytes <= partial.length()) {
            doneBytes += mirror.chunks[startIndex].sizeBytes
            startIndex++
        }
        if (partial.isFile && partial.length() != doneBytes) {
            java.io.RandomAccessFile(partial, "rw").use { it.setLength(doneBytes) }
        }
        val timestamp = System.currentTimeMillis()
        for (index in startIndex until mirror.chunks.size) {
            val chunk = mirror.chunks[index]
            val hosts = mirror.chunkUrls(index, timestamp)
            var chunkError: IOException? = null
            var fetched = false
            // 每块从不同域名起步轮换，单个域名缓存旧/挂了不拖住整包。
            for (attempt in hosts.indices) {
                val url = hosts[(index + attempt) % hosts.size]
                try {
                    chunkTemp.delete()
                    downloadToFile(release, asset, chunk, url, chunkTemp, doneBytes)
                    if (chunkTemp.length() != chunk.sizeBytes) throw IOException("分块不完整")
                    if (!digestMatches(chunkTemp, chunk.sha256)) throw IOException("分块校验失败")
                    FileOutputStream(partial, true).use { out ->
                        chunkTemp.inputStream().use { it.copyTo(out) }
                    }
                    fetched = true
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    FileLogger.w(TAG, "分块 ${chunk.name} 从 $url 下载失败：${e.message}")
                    chunkError = e
                }
            }
            chunkTemp.delete()
            if (!fetched) throw chunkError ?: IOException("分块下载失败")
            doneBytes += chunk.sizeBytes
            _state.value = AppUpdateState.Downloading(release, doneBytes, asset.sizeBytes)
        }
    }

    /**
     * 把分块 [chunk] 从 [url] 整份下到 [target]（不续传），进度按 [baseBytes] 加已下字节报。
     * 写入按这一块的声明大小封顶（见 [copyCappedChunk]），不再只按整包剩余量算：
     * 服务器多给的字节在这一块就拦下，不等拼进整包才发现。
     */
    private suspend fun downloadToFile(
        release: AppRelease, asset: AppReleaseAsset, chunk: MirrorChunk,
        url: String, target: File, baseBytes: Long,
    ) {
        val builder = Request.Builder().url(url).header("User-Agent", "DustOra/${BuildConfig.VERSION_NAME}")
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            var lastReport = 0L
            val context = currentCoroutineContext()
            response.body.byteStream().use { input ->
                FileOutputStream(target, false).use { output ->
                    copyCappedChunk(
                        input, output, chunk.sizeBytes,
                        checkActive = { context.ensureActive() },
                    ) { downloaded ->
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 200) {
                            lastReport = now
                            _state.value = AppUpdateState.Downloading(
                                release, baseBytes + downloaded, asset.sizeBytes)
                        }
                    }
                }
            }
        }
    }

    /**
     * 把分块内容从 [input] 写进 [output]，按块封顶：已写加本次读到的超过声明的
     * [chunkSizeBytes] 就立刻抛 [IOException]，超出的那一读不落盘、后面的也不再读。
     * 正好等于声明大小照常写完。返回写出的字节数。纯拷贝循环，假流单测覆盖。
     */
    internal fun copyCappedChunk(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        chunkSizeBytes: Long,
        checkActive: () -> Unit = {},
        onProgress: (downloaded: Long) -> Unit = {},
    ): Long {
        val buffer = ByteArray(64 * 1024)
        var downloaded = 0L
        while (true) {
            checkActive()
            val read = input.read(buffer)
            if (read < 0) break
            if (downloaded + read > chunkSizeBytes)
                throw IOException("Download larger than expected")
            output.write(buffer, 0, read)
            downloaded += read
            onProgress(downloaded)
        }
        return downloaded
    }

    private suspend fun fetchApk(release: AppRelease, asset: AppReleaseAsset, url: String, partial: File) {
        val offset = if (partial.isFile) partial.length() else 0L
        val builder = Request.Builder().url(url).header("User-Agent", "DustOra/${BuildConfig.VERSION_NAME}")
        if (offset > 0) builder.header("Range", "bytes=$offset-")
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            // 服务器不认续传时从头下。
            // A 206 from the wrong offset would splice a corrupt package: verify Content-Range.
            val rangeStart = response.header("Content-Range")
                ?.substringAfter("bytes ", "")?.substringBefore('-')?.toLongOrNull()
            val append = offset > 0 && response.code == 206 && rangeStart == offset
            var downloaded = if (append) offset else 0L
            val total = asset.sizeBytes.takeIf { it > 0 } ?: (response.body.contentLength().takeIf { it > 0 }?.plus(downloaded) ?: -1L)
            _state.value = AppUpdateState.Downloading(release, downloaded, total)
            var lastReport = 0L
            response.body.byteStream().use { input ->
                FileOutputStream(partial, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (total > 0 && downloaded + read > total)
                            throw IOException("Download larger than expected")
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 200) {
                            lastReport = now
                            _state.value = AppUpdateState.Downloading(release, downloaded, total)
                        }
                    }
                }
            }
        }
    }

    private fun digestMatches(file: File, sha256: String?): Boolean {
        if (sha256.isNullOrBlank()) return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == sha256.lowercase()
    }

    /** 装之前先自己看一遍：是 DustOra、比现在的新、签名一致；否则系统安装程序只会报一句看不懂的冲突。 */
    private fun verifyApk(context: Context, apk: File): String? {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return "下载的安装包打不开，请重新下载"
        if (archive.packageName != context.packageName) return "下载的文件不是 DustOra 安装包"
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        if (archive.longVersionCode <= installed.longVersionCode) return "下载的安装包不比现在装的新，不用更新"
        val newSigners = archive.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
        val oldSigners = installed.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
        // 个别系统读不出安装包的签名时交给系统安装程序把关。
        if (!newSigners.isNullOrEmpty() && !oldSigners.isNullOrEmpty() && newSigners != oldSigners) {
            return "安装包的签名和现在装的不一样，不能覆盖安装"
        }
        return null
    }

    /**
     * 交给系统安装程序。还没允许「安装未知应用」时先打开那一页，返回 false；用户允许后回来再点一次。
     */
    fun install(context: Context, file: File): Boolean {
        val pm = context.packageManager
        if (!pm.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            _state.value = AppUpdateState.Failed("找不到系统安装程序", (_state.value as? AppUpdateState.ReadyToInstall)?.release)
            false
        }
    }

    /** 装上新版后，下载目录里不比现在新的安装包都删掉。 */
    private fun cleanupInstalled(context: Context) {
        updatesDir(context).listFiles()?.forEach { file ->
            val version = AppUpdateCatalog.versionOfApk(file.name)
            if (version == null || AppUpdateCatalog.compareVersions(version, BuildConfig.VERSION_NAME) <= 0) file.delete()
        }
    }

    /**
     * 失败状态：网络类失败按当前网络给建议（Wi-Fi 换移动数据、移动数据连 Wi-Fi、
     * 判断不出或开着 VPN 只写通用一句），大小读实际安装包；存储不够、校验不过
     * 这类和网络无关的照旧写明原因。检查失败绝不显示成「已是最新」。
     */
    private fun failedState(
        context: Context,
        error: Throwable,
        stage: UpdateFailureStage,
        release: AppRelease?,
    ): AppUpdateState.Failed {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        val text = chain.mapNotNull { it.message }.joinToString(" ")
        return when {
            "ENOSPC" in text || "No space left" in text ->
                AppUpdateState.Failed("存储空间不够，清理一些空间后重试", release)
            "校验失败" in text || "不完整" in text ->
                AppUpdateState.Failed("下载的安装包不完整，请重试", release)
            else -> {
                val advice = updateFailureAdvice(
                    updateNetworkKind(context), stage, release?.asset?.sizeBytes ?: 0L, error,
                )
                AppUpdateState.Failed(advice.message, release, advice.detail)
            }
        }
    }
}
