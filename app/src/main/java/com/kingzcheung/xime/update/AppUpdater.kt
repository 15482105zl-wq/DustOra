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
    data class Failed(val message: String, val release: AppRelease?) : AppUpdateState
}

/**
 * 应用内检查更新：先查 GitHub Releases，查不到（限流或连不上）再读仓库里的静态版本清单（经 jsDelivr 分发），
 * 下载同版本类型（轻量版 / 完整版）的安装包，核对哈希和签名后交给系统安装程序。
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

    fun init(context: Context) {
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
            release.asset?.let { asset ->
                json.put("asset", org.json.JSONObject().put("name", asset.name).put("url", asset.url)
                    .put("size", asset.sizeBytes).put("sha256", asset.sha256 ?: org.json.JSONObject.NULL)
                    .put("mirrors", org.json.JSONArray(asset.mirrors)))
            }
            release.otherEdition?.let { asset ->
                json.put("other", org.json.JSONObject().put("name", asset.name).put("url", asset.url)
                    .put("size", asset.sizeBytes).put("sha256", asset.sha256 ?: org.json.JSONObject.NULL)
                    .put("mirrors", org.json.JSONArray(asset.mirrors)))
            }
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
                asset = if (privateBuild) null else asset("asset"),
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

    /** 自用版：只查不装，见 [fetchLatest]。 */
    val privateBuild: Boolean get() = BuildConfig.DEV_TOOLS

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

    /** 键盘当前开着没有、打开后打过字没有、是不是敏感框：检查结果回来时决定当次弹还是等下次。 */
    @Volatile private var keyboardVisible = false
    @Volatile private var typedSinceShown = false
    @Volatile private var shownSensitiveEditor = false

    /**
     * 检查结果回来时该不该在当前这次打开里直接弹（boss 2026-12-14 定版）：
     * 键盘开着且还没开始打字就当次弹；已经打上字了等下次打开，不打断。纯判定，单测覆盖。
     */
    internal fun shouldPromptImmediately(
        keyboardVisible: Boolean,
        typedSinceShown: Boolean,
    ): Boolean = keyboardVisible && !typedSinceShown

    /** 键盘打开后有按键输入：之后查到新版不再当次弹，等下次打开。 */
    fun noteKeyboardInput() {
        if (keyboardVisible) typedSinceShown = true
    }

    fun onKeyboardHidden() {
        keyboardVisible = false
        typedSinceShown = false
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

    /**
     * 键盘弹出时调用（输入法窗口显示）：先看手头有没有已查到的新版（内存或落盘的），有就把提示置上；
     * 再按每天一次节流在后台查一次（不卡键盘弹出）。检查结果回来时还没开始打字就当次弹，
     * 已经打上字了等下次打开（boss 2026-12-14 定版）。
     * 自动检查关了就不查不弹；敏感输入框（密码/支付）不弹；检查失败不打扰。
     */
    fun onKeyboardShown(context: Context, sensitiveEditor: Boolean = false) {
        keyboardVisible = true
        typedSinceShown = false
        shownSensitiveEditor = sensitiveEditor
        if (!supported) return
        val app = context.applicationContext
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
        val p = prefs(app)
        _keyboardPrompt.value = pending?.takeIf {
            // 正在下载/已下好/下载失败的是用户已经点了更新的，照常显示进度，不受稍后/不再提示限制。
            _state.value !is AppUpdateState.Available || shouldPromptOnKeyboard(
                it, autoEnabled = true, sensitiveEditor = sensitiveEditor, skipped = _skipped.value,
                neverPrompt = p.getString(KEY_NEVER_PROMPT, null),
                snoozeVersion = p.getString(KEY_SNOOZE_VERSION, null),
                snoozeUntilMs = p.getLong(KEY_SNOOZE_UNTIL, 0L),
                nowMs = System.currentTimeMillis(),
            )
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
        if (!supported || checkJob?.isActive == true) return
        val app = context.applicationContext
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
                    _state.value = if (newer != null) AppUpdateState.Available(newer)
                        else AppUpdateState.UpToDate(latest?.version)
                    // 已是最新（比如刚更新完）：键盘提示撤掉。
                    if (_state.value is AppUpdateState.UpToDate) _keyboardPrompt.value = null
                    // 查到新版：键盘开着且还没打字，当次直接弹；已打字等下次打开。
                    if (newer != null && shouldPromptImmediately(keyboardVisible, typedSinceShown) &&
                        isAutoCheckEnabled(app)
                    ) {
                        val p = prefs(app)
                        if (shouldPromptOnKeyboard(
                                newer, autoEnabled = true, sensitiveEditor = shownSensitiveEditor,
                                skipped = _skipped.value,
                                neverPrompt = p.getString(KEY_NEVER_PROMPT, null),
                                snoozeVersion = p.getString(KEY_SNOOZE_VERSION, null),
                                snoozeUntilMs = p.getLong(KEY_SNOOZE_UNTIL, 0L),
                                nowMs = System.currentTimeMillis(),
                            )
                        ) {
                            _keyboardPrompt.value = newer
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.w(TAG, "检查更新失败：${e.message}")
                if (manual) _state.value = AppUpdateState.Failed(failureText(e), null)
                // 自动检查失败不打扰，但别等满一天：把上次检查时间往前挪，
                // 1 小时后下次打开键盘/设置就再试（isAutoCheckDue 按一天节流算）。
                else prefs(app).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis() - (AUTO_INTERVAL_MS - 60L * 60 * 1000)).apply()
            }
        }
    }

    /**
     * 只查咱们 fork：先 GitHub Releases API；限流或连不上时改读仓库里的静态版本清单（jsDelivr）。
     * 两条线路都失败才把 GitHub 那次的错误抛出去。不走魔搭副本（那是上游的）。
     */
    private fun fetchLatest(): AppRelease? {
        return try {
            fetchFrom()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FileLogger.w(TAG, "GitHub 查不到更新，换静态版本清单：${e.message}")
            try {
                fetchFromStatic()
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                FileLogger.w(TAG, "静态版本清单也查不到：${e2.message}")
                throw e
            }
        }?.let { latest ->
            // 自用版（打包器「装到我的设备」）带个人九键模型、CyLM 和私有释义，公开包覆盖上去会把它们换掉：
            // 只提示有新版，不给一键下载安装，点了去发布页。
            if (privateBuild) latest.copy(asset = null) else latest
        }
    }

    private fun fetchFrom(): AppRelease? {
        val builder = Request.Builder().header("User-Agent", "DustOra/${BuildConfig.VERSION_NAME}")
        builder.url(AppUpdateCatalog.RELEASES_API)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 403 || response.code == 429) throw IOException("rate-limited")
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return AppUpdateCatalog.latest(response.body.string(), BuildConfig.BUNDLED_MODELS, Build.SUPPORTED_ABIS.toList(),
                current = BuildConfig.VERSION_NAME)
        }
    }

    private fun fetchFromStatic(): AppRelease? {
        val request = Request.Builder()
            .url(AppUpdateCatalog.STATIC_LATEST_URL)
            .header("User-Agent", "DustOra/${BuildConfig.VERSION_NAME}")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return AppUpdateCatalog.latestFromStatic(response.body.string(), BuildConfig.BUNDLED_MODELS,
                Build.SUPPORTED_ABIS.toList(), current = BuildConfig.VERSION_NAME)
                ?: throw IOException("静态版本清单解析失败")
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
                    return@launch
                }
                _state.value = AppUpdateState.ReadyToInstall(release, target)
            } catch (e: CancellationException) {
                _state.value = AppUpdateState.Available(release)
                throw e
            } catch (e: Exception) {
                FileLogger.w(TAG, "下载更新失败：${e.message}")
                _state.value = AppUpdateState.Failed(failureText(e), release)
            }
        }
    }

    fun cancelDownload() {
        val current = _state.value
        downloadJob?.cancel()
        if (current is AppUpdateState.Downloading) _state.value = AppUpdateState.Available(current.release)
    }

    /**
     * 先用 [AppReleaseAsset.url]，下不动或校验不过再换备用线路。两边是同一个文件，换线路时接着已下的部分续传；
     * 没有 sha256 时不换线路，免得拼进别处的内容。
     */
    private suspend fun fetchVerified(release: AppRelease, asset: AppReleaseAsset, partial: File) {
        val urls = listOf(asset.url) + if (asset.sha256.isNullOrBlank()) emptyList() else asset.mirrors
        var firstError: Exception? = null
        for (url in urls) {
            try {
                // 上次已下完但没校验完时不再请求（越界续传会得到 416）。
                if (asset.sizeBytes <= 0 || partial.length() < asset.sizeBytes) fetchApk(release, asset, url, partial)
                if (asset.sizeBytes > 0 && partial.length() != asset.sizeBytes) throw IOException("不完整")
                if (!digestMatches(partial, asset.sha256)) {
                    partial.delete()
                    throw IOException("校验失败")
                }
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

    private suspend fun fetchApk(release: AppRelease, asset: AppReleaseAsset, url: String, partial: File) {
        val offset = if (partial.isFile) partial.length() else 0L
        val builder = Request.Builder().url(url).header("User-Agent", "DustOra/${BuildConfig.VERSION_NAME}")
        if (offset > 0) builder.header("Range", "bytes=$offset-")
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            // 服务器不认续传时从头下。
            val append = offset > 0 && response.code == 206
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

    private fun failureText(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        val text = chain.mapNotNull { it.message }.joinToString(" ")
        return when {
            chain.any { it is java.net.UnknownHostException || it is java.net.ConnectException ||
                it is java.net.SocketTimeoutException || it is javax.net.ssl.SSLException } ->
                "连不上 GitHub，请检查网络后重试，或点上面的「查看最新版本」在浏览器里下载"
            "rate-limited" in text -> "GitHub 暂时限制了查询次数，过一会儿再试"
            "ENOSPC" in text || "No space left" in text -> "存储空间不够，清理一些空间后重试"
            "校验失败" in text || "不完整" in text -> "下载的安装包不完整，请重试"
            else -> "失败：${chain.firstNotNullOfOrNull { it.message } ?: "未知原因"}"
        }
    }
}
