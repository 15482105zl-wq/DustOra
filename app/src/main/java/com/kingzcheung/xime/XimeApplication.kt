package com.kingzcheung.xime

import android.app.Application
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.kingzcheung.xime.plugin.ExtensionManager
import com.kingzcheung.xime.plugin.PluginConfigStoreImpl
import com.kingzcheung.xime.util.FileLogger
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.model.ModelRuntime
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.ui.keyboard.AppFonts
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class XimeApplication : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(16 * 1024 * 1024)
                    .build()
            }
            .apply {
                if (com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(this@XimeApplication)) {
                    diskCache {
                        DiskCache.Builder()
                            .directory(cacheDir.resolve("coil_cache"))
                            .maxSizeBytes(32L * 1024 * 1024)
                            .build()
                    }
                }
            }
            .build()
    }
    
    companion object {
        private const val TAG = "XimeApplication"
    }
    
    private val applicationScope = CoroutineScope(Dispatchers.IO)
    private var unlockedInitialized = false
    private var cancelDirectBootUnlock: (() -> Unit)? = null
    
    override fun onCreate() {
        super.onCreate()

        FileLogger.fileHeader = com.kingzcheung.xime.platform.AndroidPlatform.diagnosticHeader(
            "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        )
        // 语音、联想、文字识别进程也记崩溃：以前只有主进程登记，模型进程闪退时日志里什么都没有。
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        // 重入保护用原子操作（条 15）：几个线程同时崩、或记日志本身再崩，只让第一个
        // 进来记，其余直接交默认处理器，不互相踩日志文件、不无限重入。
        val crashHandling = java.util.concurrent.atomic.AtomicBoolean(false)
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (!crashHandling.compareAndSet(false, true)) {
                defaultHandler?.uncaughtException(thread, throwable)
                return@setDefaultUncaughtExceptionHandler
            }
            try {
                FileLogger.e("CrashHandler", "Uncaught exception on thread: ${thread.name}", throwable)
                FileLogger.flushNow()
                // 这份日志是崩溃日志，留标记按 7 天保留（普通日志 24 小时）。
                FileLogger.markCrashLog()
                // 「问题反馈」正在录：把录制队列写完；一直记着时留个记号，下次打开主进程存下这一段。
                com.kingzcheung.xime.feedback.FeedbackRecorder.flushNow()
                com.kingzcheung.xime.feedback.FeedbackRecorder.noteCrash(thread.name, throwable)
            } catch (_: Throwable) {
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
        // Model services run in separate processes. They must not copy/deploy the
        // same Rime directory or load the keyboard/plugin runtime a second time.
        val processName = getProcessName()
        if (processName != packageName) {
            if (com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(this)) {
                FileLogger.init(this)
                com.kingzcheung.xime.service.CpuUsageLog.registerChild(this, processName)
            }
            return
        }
        // 键盘和设置页都收起后把用完的 Java 堆还给系统（见 HeapReclaim）。仅注册纯内存回调，避免解锁补跑时重复注册。
        registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                com.kingzcheung.xime.service.HeapReclaim.onActivityStarted()
                // 键盘收着时设置页开着：那段 CPU 记成 app-ui，不算收起后偷跑（见 CpuUsageLog）。
                com.kingzcheung.xime.service.CpuUsageLog.onActivityStarted(activity.javaClass.name)
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                com.kingzcheung.xime.service.HeapReclaim.onActivityStopped()
                com.kingzcheung.xime.service.CpuUsageLog.onActivityStopped(activity.javaClass.name)
            }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
        if (!com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(this)) {
            Log.w(TAG, "Direct Boot active: deferring credential-encrypted app startup until user unlock")
            cancelDirectBootUnlock = com.kingzcheung.xime.platform.DirectBoot.registerUnlockOnce(this) {
                ensureUnlockedInitialized()
            }
            return
        }
        ensureUnlockedInitialized()
    }

    /**
     * 凭据加密区已解锁后执行的完整主进程初始化（幂等）：
     * 常规已解锁启动在 [onCreate] 内同步执行；重启后锁屏首次唤起键盘时延后至 [android.content.Intent.ACTION_USER_UNLOCKED] 执行。
     */
    @Synchronized
    internal fun ensureUnlockedInitialized() {
        if (unlockedInitialized || !com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(this)) return
        unlockedInitialized = true
        cancelDirectBootUnlock?.invoke()
        cancelDirectBootUnlock = null

        FileLogger.init(this)
        // 连崩自动保护（2.0.67）：引擎初始化之前判定，10 分钟内 2 次崩溃/ANR 就关新引擎和第二意见。
        val crashProtected = runCatching {
            com.kingzcheung.xime.feedback.CrashRecords.protectIfRepeatedCrashes(this)
        }.onFailure { FileLogger.w(TAG, "连崩保护判定失败：${it.message}") }.getOrDefault(false)
        if (crashProtected) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(this,
                    "检测到连续崩溃，已自动关掉新整句引擎和第二意见。可在设置里导出崩溃记录。",
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
        SettingsPreferences.initializeIncognitoForVersion(this, BuildConfig.VERSION_CODE)
        // 上次为什么结束（被划掉、被清理、崩溃）写进日志，见 LastProcessExit。问系统要走一次跨进程调用，放后台。
        if (com.kingzcheung.xime.platform.AndroidPlatform.processExitReasons) applicationScope.launch {
            com.kingzcheung.xime.platform.LastProcessExit.log(this@XimeApplication)
        }
        // 先于任何下载、导入和词库准备列出上次中断的残留，后台删除。
        // 同步列残留（删除在后台）：必须在 DefaultModelInstaller、词库准备和任何下载之前列完（A1）。
        com.kingzcheung.xime.settings.StorageHousekeeping.sweepAtStartup(this, applicationScope)
        // 锁屏时建的 Coil 加载器没有磁盘缓存且只建一次；解锁后重建带缓存的（A4）。
        runCatching { coil.Coil.setImageLoader(newImageLoader()) }
        com.kingzcheung.xime.model.DeviceDefaults.initialize(this)
        // A5：反馈记录、本机缓存的模型目录、更新状态和默认模型启动都不决定解锁后第一帧键盘长什么样，
        // 放到同一条后台顺序里，免得锁屏输完密码后主线程还要读几份文件和偏好。顺序不能乱：
        // 缓存目录先读完，DefaultModelInstaller 才启动；同步残留清扫仍在它们之前列完。
        scheduleDeferredUnlockedWork()
        com.kingzcheung.xime.settings.LanguagePreferences.initialize(this)
        com.kingzcheung.xime.ui.theme.VisualStyles.current = SettingsPreferences.getVisualStyle(this)
        com.kingzcheung.xime.ui.theme.KeyShapes.current = SettingsPreferences.getKeyShape(this)
        applicationScope.launch {
            try {
                // 桌面图标固定一个入口：旧版切换过图标的升级用户，启动时只留默认入口。
                com.kingzcheung.xime.ui.theme.LauncherIcons.ensureDefaultEntry(this@XimeApplication)
            } catch (e: RuntimeException) {
                FileLogger.e(TAG, "Unable to migrate launcher icon", e)
            }
        }
        AppFonts.initialize(this)

        val isDebug = BuildConfig.DEBUG
        PluginManager.configStoreFactory =
            PluginManager.PluginConfigStoreFactory { app, pluginId ->
                PluginConfigStoreImpl(app, pluginId)
            }
        PluginManager.wsHostApiFactory = { pluginId ->
            com.kingzcheung.xime.plugin.ws.WsHostApiImpl(this, pluginId)
        }
        PluginManager.httpHostApiFactory = { pluginId ->
            com.kingzcheung.xime.plugin.http.HttpHostApiImpl(this, pluginId)
        }
        PluginManager.sseHostApiFactory = { pluginId ->
            com.kingzcheung.xime.plugin.http.SseHostApiImpl(this, pluginId)
        }
        PluginManager.cryptoHostApiFactory = {
            com.kingzcheung.xime.plugin.crypto.CryptoHostApiImpl()
        }
        PluginManager.quickSendHostApiFactory = { _ ->
            com.kingzcheung.xime.plugin.QuickSendHostApiImpl()
        }
        PluginManager.clipboardHostApiFactory = { _ ->
            com.kingzcheung.xime.plugin.ClipboardHostApiImpl(this)
        }
        PluginManager.offlineTranslateHostApiFactory = { _ ->
            com.kingzcheung.xime.translate.OfflineTranslateHostApiImpl(this)
        }
        PluginManager.localLlmHostApiFactory = { _ ->
            com.kingzcheung.xime.plugin.LocalLlmHostApiImpl(this)
        }
        com.kingzcheung.xime.clipboard.sync.WindowsDevices.initialize(this)
        PluginManager.initialize(this) {
            // Windows 剪贴板同步不再内置预装（2.0.27）：已装用户保留、不强删，
            // 新装/卸载后不再自动装回来；想用的人去扩展市场装。
            if (isDebug) {
                PluginManager.installPluginsFromAssetsForDebug("plugins")
            }
            
            PluginManager.loadEnabledPlugins()
            // 装着的翻译、字幕这些随包插件比安装包里的旧：直接用包里的升级。
            com.kingzcheung.xime.settings.XimeIndexSource.updateBundledPlugins(this@XimeApplication)
            // 随包预装插件（正式版）：只预装 translate 并启用；caption、contacts 跟上游一样不内置
            // （已装保留、不自动卸载，没装的去插件市场手动安装；AI 改写同样不预装）。
            com.kingzcheung.xime.settings.BundledPluginsInstaller.installPreinstalled(this@XimeApplication)
            // 字幕是插件且不内置：启动时不自动装，只按插件状态放出或收起字幕的入口。
            com.kingzcheung.xime.ui.caption.CaptionPlugin.migrateOnce(this@XimeApplication)
            // 日语不再是插件（12-14，和别的语言一样在「语言与方案」开关）：装着的日语插件收掉一次，日语开关和词库不动。
            com.kingzcheung.xime.settings.JapanesePlugin.retireOnce(this@XimeApplication)
            com.kingzcheung.xime.transcribe.TranscribePlugin.sync(this@XimeApplication)
        }
        // 轻量版不带生僻字手写模板（1.16）：下过手写模型的老用户升级后马上补下。
        applicationScope.launch {
            runCatching { com.kingzcheung.xime.handwriting.HandwritingRarePack.migrateOnce(this@XimeApplication) }
                .onFailure { FileLogger.e(TAG, "生僻字手写模板补下载失败", it) }
        }
        
        ExtensionManager.initialize(this)

        // 从 xime.yaml 加载配色方案
        KeyboardThemes.initFromConfig(this)

        // 从 xime.yaml 的 style 读取默认主题和显示模式
        // color_scheme 可指定 dynamic（Material You 动态配色，仅 Android 12+，
        // 低版本 getThemeById 自动回退到内置配色）
        SettingsPreferences.defaultKeyboardTheme = KeysConfigHelper.loadDefaultThemeId(this)
        SettingsPreferences.defaultDarkMode = KeysConfigHelper.loadDefaultDarkMode(this)
        SettingsPreferences.applyForkThemeDefaults(this)
        SettingsPreferences.migrateSttUseLocalOnce(this)

        // 初始化模型运行时（内存管理 + 生命周期）
        ModelRuntime.attach(this)

        preInitializeRimeEngine()
    }

    /**
     * 解锁后不挡第一帧的初始化（A5）。每一项单独兜底：一项失败不能拖住后面的默认模型启动。
     * 首帧要用的语言、视觉样式、字体、主题、插件上下文和模型运行时仍在 [ensureUnlockedInitialized] 同步完成。
     */
    private fun scheduleDeferredUnlockedWork() {
        applicationScope.launch {
            runCatching { com.kingzcheung.xime.feedback.Feedbacks.init(this@XimeApplication) }
                .onFailure { FileLogger.e(TAG, "反馈记录初始化失败", it) }
            // 系统留着的崩溃/ANR 记录存到私有目录（2.0.67），旧记录也取。
            runCatching { com.kingzcheung.xime.feedback.CrashRecords.collect(this@XimeApplication) }
                .onFailure { FileLogger.e(TAG, "崩溃记录收集失败", it) }
            // 网上模型目录存在本机的那份：先于默认模型启动，自动更新才能认出已换上的新版模型。
            runCatching { com.kingzcheung.xime.model.ModelManager.loadCachedRemote(this@XimeApplication) }
                .onFailure { FileLogger.e(TAG, "本机缓存的模型目录读取失败", it) }
            runCatching { com.kingzcheung.xime.update.AppUpdater.init(this@XimeApplication) }
                .onFailure { FileLogger.e(TAG, "更新状态恢复失败", it) }
            runCatching { com.kingzcheung.xime.model.DefaultModelInstaller.start(this@XimeApplication) }
                .onFailure { FileLogger.e(TAG, "默认模型启动失败", it) }
        }
    }

    private fun preInitializeRimeEngine() {
        if (RimeEngine.isInitialized()) {
            return
        }
        
        applicationScope.launch {
            try {
                RimeConfigHelper.prepareAutomatically(this@XimeApplication)

            } catch (e: Exception) {
                Log.e(TAG, "Failed to pre-initialize Rime engine", e)
            }
        }
    }
}
