package com.kingzcheung.xime.speech

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.util.FileLogger

/**
 * 本地 sherpa-onnx 离线识别后端支持。
 *
 * 模型生命周期：
 * - 打开"使用本地模型"开关时 [warmup] 加载模型并常驻 :asr 服务；
 * - 语音时 [create] 复用后端，切换模型后在工作线程重新加载；
 * - 关闭开关时 [releaseModel] 卸载并解绑服务。
 */
internal object AsrSupport {

    private const val TAG = "AsrSupport"

    @Volatile
    private var warmBackend: OfflineAsrBackend? = null
    @Volatile internal var generation: Long = 0
        private set

    /** 初始化前先登记同一个后端，预热与首次录音无论谁先到都不会创建第二个。 */
    fun create(context: Context): AsrBackend? = warmBackend ?: synchronized(this) {
        warmBackend ?: OfflineAsrBackend(context.applicationContext).also { warmBackend = it }
    }

    fun getLocalName(): String? = "本地离线语音"

    /** 加载本地模型并保持 :asr 服务常驻，直到 [releaseModel]。 */
    fun warmup(context: Context, language: InputLanguage = InputLanguage.CHINESE) {
        if (!com.kingzcheung.xime.settings.SettingsPreferences.isSttKeepEngineAlive(context)) return
        synchronized(this) {
            val backend = warmBackend ?: OfflineAsrBackend(context.applicationContext).also { warmBackend = it }
            if (!backend.initialize(language)) {
                FileLogger.e(TAG, "warmup failed")
                return
            }
            FileLogger.i(TAG, "offline ASR model warmed up and resident")
        }
    }

    /** 最近一次真正用语音的时间戳偏好键（只记时间，不记内容）。 */
    internal const val LAST_VOICE_USED_KEY = "stt_last_voice_used_ms"
    internal const val PRELOAD_RECENT_MS = 7L * 24 * 60 * 60 * 1000
    internal const val PRELOAD_MIN_INTERVAL_MS = 5L * 60 * 1000
    /** 语音模型常驻约 605MB，估算加载所需内存。 */
    internal const val PRELOAD_REQUIRED_BYTES = 650L * 1024 * 1024

    @Volatile private var lastPreloadAtMs: Long = 0
    @Volatile private var preloadInFlight: Boolean = false

    /** 开始录音时记一笔：以后键盘打开只给最近 7 天用过语音的人提前加载。 */
    fun noteVoiceUsed(context: Context, nowMs: Long = System.currentTimeMillis()) {
        runCatching {
            context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
                .edit().putLong(LAST_VOICE_USED_KEY, nowMs).apply()
        }
    }

    /**
     * 提前加载判定（纯函数好测）。返回 0=可以加载，非 0=跳过原因编号：
     * 1 语音没开 2 七天内没用过 3 密码/验证码/无痕 4 低配(空闲1分钟)
     * 5 低内存 6 可用内存不足两倍 7 省电 8 五分钟内已加载过 9 正在加载。
     */
    internal fun preloadSkipReason(
        sttEnabled: Boolean, lastVoiceUsedMs: Long, nowMs: Long,
        sensitiveOrIncognito: Boolean, engineIdleMinutes: Int,
        lowMemory: Boolean, availMemBytes: Long, requiredBytes: Long,
        powerSave: Boolean, lastPreloadAtMs: Long, inFlight: Boolean,
    ): Int = when {
        !sttEnabled -> 1
        lastVoiceUsedMs <= 0L || nowMs - lastVoiceUsedMs !in 0..PRELOAD_RECENT_MS -> 2
        sensitiveOrIncognito -> 3
        engineIdleMinutes == 1 -> 4
        lowMemory -> 5
        availMemBytes < requiredBytes * 2 -> 6
        powerSave -> 7
        inFlight -> 9
        lastPreloadAtMs > 0L && nowMs - lastPreloadAtMs in 0 until PRELOAD_MIN_INTERVAL_MS -> 8
        else -> 0
    }

    /**
     * 键盘打开时提前加载（boss 2026-12-22 开着才加载；2026-12-23 收紧）：
     * 只给最近 7 天用过语音的人加载；密码/验证码/无痕、低配、低内存、省电不加载；
     * 5 分钟最多一次。后台线程调。日志一行只记数字。
     * [sensitiveEditor] 是调用处按键盘弹出那一刻的输入框判的（密码/可见密码/验证码，
     * 见 IncognitoState.isSensitiveEditor / isVerificationCodeEditor）；这里再叠上
     * IncognitoState.active（手动无痕、剪贴板搜索、beginEditor 记下的敏感框），两边任一命中都不加载。
     */
    fun preloadOnKeyboardShown(context: Context, language: InputLanguage, sensitiveEditor: Boolean = false) {
        val startedAt = System.currentTimeMillis()
        val prefs = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val reason = preloadSkipReason(
            sttEnabled = com.kingzcheung.xime.settings.SettingsPreferences.isSttEnabled(context),
            lastVoiceUsedMs = prefs.getLong(LAST_VOICE_USED_KEY, 0L),
            nowMs = startedAt,
            sensitiveOrIncognito = sensitiveEditor ||
                com.kingzcheung.xime.settings.IncognitoState.active,
            engineIdleMinutes = com.kingzcheung.xime.settings.SettingsPreferences
                .getSttEngineIdleMinutes(context),
            lowMemory = mem.lowMemory,
            availMemBytes = mem.availMem,
            requiredBytes = PRELOAD_REQUIRED_BYTES,
            powerSave = pm?.isPowerSaveMode == true,
            lastPreloadAtMs = lastPreloadAtMs,
            inFlight = preloadInFlight,
        )
        // 5 分钟节流只挡重复加载：模型已被系统回收/空闲释放时不在内存，
        // 节流不能把这次预加载也挡掉（boss 按住说话还在「正在准备」）。
        if (reason != 0 && !(reason == 8 && !dictationResident(language))) {
            FileLogger.i(TAG, "preload=skipped reason=$reason ms=0")
            return
        }
        if (dictationResident(language)) {
            FileLogger.i(TAG, "preload=resident reason=0 ms=0")
            return
        }
        preloadInFlight = true
        lastPreloadAtMs = startedAt
        try {
            create(context)
            warmBackend?.preload(language)
            FileLogger.i(TAG, "preload=started reason=0 ms=${System.currentTimeMillis() - startedAt}")
        } catch (e: Exception) {
            FileLogger.w(TAG, "preload=skipped reason=10 ms=${System.currentTimeMillis() - startedAt}")
        } finally {
            preloadInFlight = false
        }
    }

    fun updateRetention() { warmBackend?.syncKeepAlive() }

    /** 按麦克风说 [language] 时模型是否已在内存里；没用过语音（没有后端）就是不在。后台线程调。 */
    fun dictationResident(language: InputLanguage): Boolean = warmBackend?.dictationResident(language) ?: false

    /** 没用过语音时没有后端，什么都不做。 */
    fun keyboardHidden() { warmBackend?.keyboardHidden() }

    /** 卸载常驻模型并解绑 :asr 服务。 */
    fun releaseModel() {
        synchronized(this) {
            val backend = warmBackend
            warmBackend = null
            generation++
            backend?.releaseModel()
            FileLogger.i(TAG, "offline ASR model released")
        }
        VoiceModelResidency.changed()
    }
}
