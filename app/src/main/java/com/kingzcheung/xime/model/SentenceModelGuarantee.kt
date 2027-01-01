package com.kingzcheung.xime.model

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

/**
 * 轻量版必定装上整句模型（12-14 他：轻量版用户在推荐配置、设置首页点「以后再说」就一直没有整句模型，打字差还骂他；
 * 安装包嫌大，模型不能打进包里）。
 *
 * 规矩：轻量版手机上任何时候都有一档生效组的整句模型（开关关着是现行三档、打开是 v11 四档），
 * 现行组没有就自己下小模型；新引擎组不自动下载（模型按需下载），没下时明确提示没有模型（[Status.MissingNewEngine]），
 * 不拿旧档存档或内置旧模型冒充新引擎报 Ready：
 * - 不等推荐配置、不问、没有「以后再说」；应用进程一起来、打开键盘、联网时都会查一次（[ensure]）。
 * - 只在 Wi-Fi（不计流量）下自动下载（boss 2026-12-18 定）：移动数据下不自动下载，只在键盘和设置首页提示
 *   「缺少整句模型，连上 Wi-Fi 后自动下载」（[noticeText]），点提示进模型管理可以自己手动下。
 * - 失败自动重试，越等越久，最长 10 分钟一次（[retryDelayMs]）；断点续传由 ModelDownloader 管（backlog-1214 A10）。
 * - 推荐配置里选了完整或精简、正连着 Wi-Fi：直接下选的那一档；没选就下小模型（二十几 MB）。
 * - 正在用的那一档不能删（[deleteDecision]）：模型管理、模型详情、存储清理、推荐配置同一判定，其余已装档都能卸。
 * - 老用户升级后没有整句模型（以前点过「以后再说」或删过）：同样自动补下。
 *
 * 所有布局一个规矩：九键、14 键、26 键、双拼都读同一个 rime/t9_ngram.lm，不按现在用的布局判断要不要。
 * 完整版安装包自带整句模型，不归这里管。
 */
object SentenceModelGuarantee {
    private const val TAG = "SentenceModel"

    sealed interface Status {
        /** 已经有一档整句模型（或完整版，不需要）。 */
        data object Ready : Status
        /** 正在下；[metered]：用的是移动数据或热点。 */
        data class Downloading(val done: Long, val total: Long, val metered: Boolean) : Status
        /**
         * 还没装好、在等下一次自动重试；[offline]：现在没联网；[waitingWifi]：现在是移动数据，
         * 不自动下载，等连上 Wi-Fi 再下（boss 2026-12-18 定）。
         */
        data class Retrying(val total: Long, val offline: Boolean, val waitingWifi: Boolean = false) : Status
        /** 新整句引擎开关开着、却一档 v11 都没下载：现在没有生效的整句模型（旧档存档不算），不自动下载，等用户下载或关开关。 */
        data object MissingNewEngine : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Ready)
    /** 键盘上方提示和设置首页读它；完整版一直是 [Status.Ready]。 */
    val status: StateFlow<Status> = _status

    private val running = AtomicBoolean(false)
    /** 应用起来时已经查过一次；键盘只叫醒它，不自己开头（[wakeUp]）。 */
    @Volatile private var started = false
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 现在能不能自动下载：只在不计流量（Wi-Fi）时下，移动数据只提示不下。 */
    internal fun autoDownloadAllowed(metered: Boolean): Boolean = !metered

    /** 下载进度换成提示用的字节数：逐个文件下载时只报比例、不报字节（bytesDownloaded 恒为 0），按比例算。 */
    internal fun downloading(state: ModelDownloadState.Downloading, total: Long, metered: Boolean): Status.Downloading =
        if (state.totalBytes > 0) Status.Downloading(state.bytesDownloaded.coerceAtLeast(0L), state.totalBytes, metered)
        else Status.Downloading((state.progress.coerceIn(0f, 1f).toDouble() * total).toLong(), total, metered)

    /** 打开键盘、联网时最快多久再试一次：键盘反复开合不能把失败的下载一直重开。 */
    internal const val MIN_GAP_MS = 30_000L
    private val RETRY_DELAYS_MS = longArrayOf(10_000L, 30_000L, 60_000L, 120_000L, 300_000L, 600_000L)

    /** 第 [failures] 次失败后等多久再自动试（不算打开键盘、联网时提前叫醒）。 */
    internal fun retryDelayMs(failures: Int): Long = RETRY_DELAYS_MS[(failures - 1).coerceIn(0, RETRY_DELAYS_MS.size - 1)]

    /** 没联网、等 Wi-Fi 时的等待：固定最长档，不每 30 秒醒一次耗电；连上不计费网络由网络回调直接叫醒。 */
    internal const val WAIT_NETWORK_MS = 600_000L
    internal fun waitNetworkDelayMs(): Long = WAIT_NETWORK_MS

    /** 这一版要不要管：只有轻量版（安装包不带整句模型）。 */
    fun required(): Boolean = required(com.kingzcheung.xime.BuildConfig.BUNDLED_MODELS)
    internal fun required(bundledModels: Boolean): Boolean = !bundledModels

    /** 删一档整句模型的判定（详情页、已安装列表、存储清理、删除总闸共用这一份）。 */
    data class DeleteDecision(val blocked: Boolean, val rule: String, val message: String)

    /**
     * 只有正在用的那一档不能卸，其余已装档都能卸（2.0.67，老板真机四档全装却一档都卸不掉）：
     * 非生效组的档随时能卸；生效组里正在用的那一档不能卸，开关开、关都是这个规矩；
     * 认不出在用档时，只有它是生效组唯一已装档才不给卸。完整版同样这个规矩（[required] 不再放行）。
     * 几档可以并存：下载新档不会自动删掉旧档，不在用的档由用户自己卸载。
     */
    internal fun deleteDecision(
        required: Boolean, id: String, sentenceEngineV11: Boolean,
        downloadedIds: Set<String>, activeId: String?,
    ): DeleteDecision {
        val tiers = CandidateModelAssets.effectiveSentenceTiers(sentenceEngineV11)
        if (id !in tiers) return DeleteDecision(false, "non-effective-group", "")
        if (id == activeId) return DeleteDecision(true, "in-use-tier",
            "这一档正在用，不能卸载。先下载并启用别的档，或切换新整句引擎开关后再卸载。")
        if (activeId == null && downloadedIds.intersect(tiers.toSet()) == setOf(id))
            return DeleteDecision(true, "sole-downloaded-tier",
                "这是手机上唯一一档整句模型，不能卸载。先下载别的档并启用，再卸载这一档。")
        return DeleteDecision(false, "not-in-use", "")
    }

    fun deleteDecision(context: Context, id: String): DeleteDecision {
        val v11 = SettingsPreferences.sentenceEngineV11(context)
        val downloaded = CandidateModelAssets.effectiveSentenceTiers(v11)
            .filter { ModelManager.isModelDownloaded(context, it) }.toSet()
        return deleteDecision(required(), id, v11, downloaded,
            CandidateModelAssets.activeSentenceTierId(context))
    }

    /** 这个模型是不是必须留着；判定同 [deleteDecision]。 */
    fun keepsTier(context: Context, id: String): Boolean = deleteDecision(context, id).blocked
    internal fun keepsTier(
        required: Boolean, id: String, sentenceEngineV11: Boolean = false,
        downloadedIds: Set<String> = emptySet(), activeId: String? = null,
    ): Boolean = deleteDecision(required, id, sentenceEngineV11, downloadedIds, activeId).blocked

    /** 删 [id] 会不会被拦（删除总闸）；判定同 [deleteDecision]。 */
    fun blocksDelete(context: Context, id: String): Boolean = deleteDecision(context, id).blocked
    internal fun blocksDelete(
        required: Boolean, id: String, sentenceEngineV11: Boolean,
        downloadedIds: Set<String>, activeId: String? = null,
    ): Boolean = deleteDecision(required, id, sentenceEngineV11, downloadedIds, activeId).blocked

    /**
     * 生效组有能用的整句模型：装着生效组某一档；或者 rime/ 里有自己放的 t9_ngram.lm（认不出版本，
     * 引擎照样读它），那是用户自己的模型，不去下、也不会一遍遍下了装不上。
     * 非生效组存档、内置旧模型残留在 rime/ 里都不算——开关开着没下 v11 时就是没有模型。
     */
    fun hasTier(context: Context): Boolean =
        CandidateModelAssets.effectiveSentenceTiers(SettingsPreferences.sentenceEngineV11(context))
            .any { ModelManager.isModelDownloaded(context, it) } ||
            // 存档没了、disabled 残留时 rime/ 里装的生效档也算（开关关掉后认 runtime 里的模型）。
            CandidateModelAssets.hasRuntimeSentenceModel(context) ||
            CandidateModelAssets.hasCustomRuntimeSentenceModel(context)

    /**
     * 同步重算提示状态（只看文件大小、不算哈希，主线程可调）：开关切换后立刻调用，
     * 状态按现在的开关和文件重算，旧提示不残留。生效组文件在（存档或 rime/）报 Ready；
     * 新引擎开着没文件报 MissingNewEngine；新引擎关着、完整版靠安装包自带报 Ready；
     * 轻量版没文件时把残留的 MissingNewEngine 换成重试提示，下载/等网络细节由循环接着更新。
     */
    internal fun refreshStatus(context: Context) {
        val v11 = SettingsPreferences.sentenceEngineV11(context)
        val present = CandidateModelAssets.hasSentenceModelFiles(context) ||
            // 新引擎关着时 rime/ 里用户自己放的整句模型引擎照样读，算有模型。
            (!v11 && java.io.File(context.filesDir, "rime/t9_ngram.lm").let { it.isFile && it.length() > 0 })
        _status.value = when {
            present -> Status.Ready
            v11 -> Status.MissingNewEngine
            !required() -> Status.Ready
            _status.value == Status.MissingNewEngine -> Status.Retrying(0, offline = false)
            else -> _status.value
        }
    }

    /**
     * 现在下哪一档：推荐配置里选了别的档、还在排队，就下那一档；否则下小模型。
     * 只在不计流量的网络上调用（[autoDownloadAllowed]）。
     */
    internal fun pickTier(chosen: String?, metered: Boolean): String =
        chosen?.takeIf { !metered && it in CandidateModelCatalog.NGRAM_TIERS } ?: CandidateModelCatalog.NGRAM_LITE

    /** 键盘上方、设置首页的一行提示；装好了为 null。 */
    fun noticeText(status: Status): String? = when (status) {
        Status.Ready -> null
        is Status.Downloading -> {
            val percent = if (status.total > 0) " ${(status.done * 100 / status.total).coerceIn(0, 99)}%" else ""
            val size = if (status.total > 0) SetupGuidePlanner.mbText(status.total) else ""
            val network = if (status.metered) "用移动数据下载，共 $size" else "共 $size"
            "正在下载整句模型$percent（$network）。下完长句才打得准，不用管它，下完自动生效。"
        }
        is Status.Retrying -> {
            val size = if (status.total > 0) "（${SetupGuidePlanner.mbText(status.total)}）" else ""
            when {
                status.offline -> "整句模型还没装好$size：联网后自动下载。没装好前长句不准。"
                status.waitingWifi -> "缺少整句模型$size：连上 Wi-Fi 后自动下载，移动数据下不自动下载；点这里可以自己手动下载。没装好前长句不准。"
                else -> "整句模型还没下完$size：会自动接着下。没装好前长句不准。"
            }
        }
        Status.MissingNewEngine ->
            "新整句引擎已打开，但还没下载新引擎整句模型：现在没有整句模型，长句不准。" +
                "请在模型中心下载一档新引擎整句模型（推荐均衡档），或关掉新整句引擎切回现行模型。"
    }

    /** 查一次：没有整句模型就开始下（已经在下、在等重试时只是提前叫醒）。可以随便多叫，不会重复下。 */
    fun ensure(context: Context) {
        val app = context.applicationContext
        // 先同步重算状态：开关关掉后 MissingNewEngine 提示立刻消失，不等后台循环；
        // 完整版不自动下载也要重算，不然关掉新引擎后提示一直残留。
        refreshStatus(app)
        // 完整版不自动下载；但新引擎开关开着没下 v11 时同样要提示没有模型，不能一直报 Ready。
        if (!required() && !SettingsPreferences.sentenceEngineV11(app)) return
        started = true
        wake.trySend(Unit)
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try { loop(app) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { FileLogger.w(TAG, "整句模型准备出错，下次打开键盘再试：${error.message}") }
            finally { running.set(false) }
        }
    }

    /** 打开键盘时叫一次：在等重试的马上再试。应用进程起来时（[DefaultModelInstaller.start]）已经查过，没查过就不管。 */
    fun wakeUp(context: Context) { if (started) ensure(context) }

    private suspend fun loop(app: Context) {
        // 连上不计费网络（Wi-Fi）直接叫醒等待中的循环；只在循环活着期间注册，结束注销不泄漏。
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { wake.trySend(Unit) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) wake.trySend(Unit)
            }
        }
        runCatching {
            connectivity?.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    .build(), callback)
        }
        try { loopBody(app) } finally {
            runCatching { connectivity?.unregisterNetworkCallback(callback) }
        }
    }

    private suspend fun loopBody(app: Context) {
        var failures = 0
        while (coroutineContext.isActive) {
            // 叫醒这一轮的信号已经用掉；等重试时再来的才算新的。
            wake.tryReceive()
            if (hasTier(app)) {
                if (_status.value != Status.Ready) FileLogger.i(TAG, "整句模型已装好")
                _status.value = Status.Ready
                return
            }
            if (SettingsPreferences.sentenceEngineV11(app)) {
                // 新引擎模型按需下载、不自动下；旧档存档不算数，明说没有模型。
                // 用户下载 v11 或关开关后，下次打开键盘/进设置（ensure/wakeUp）再查。
                _status.value = Status.MissingNewEngine
                return
            }
            if (!required()) {
                _status.value = Status.Ready
                return
            }
            val metered = isMetered(app)
            val chosen = CandidateModelCatalog.NGRAM_TIERS.firstOrNull { DefaultModelInstaller.isPendingDefault(app, it) }
            val model = ModelManager.getModel(pickTier(chosen, metered)) ?: run {
                FileLogger.w(TAG, "模型目录里没有整句模型 ${pickTier(chosen, metered)}"); return
            }
            val total = model.resolvedVersion()?.files?.sumOf { it.sizeBytes } ?: 0L
            if (!isOnline(app)) {
                _status.value = Status.Retrying(total, offline = true)
                waitForWake(waitNetworkDelayMs(), enforceMinGap = false)
                continue
            }
            if (!autoDownloadAllowed(metered)) {
                // 移动数据只提示不下：长等待，连上 Wi-Fi 由网络回调叫醒（见 loop），打开键盘也会叫醒。
                _status.value = Status.Retrying(total, offline = false, waitingWifi = true)
                waitForWake(waitNetworkDelayMs(), enforceMinGap = false)
                continue
            }
            FileLogger.i(TAG, "没有整句模型，自动下载 ${model.id}（${total} B，移动数据=$metered，第 ${failures + 1} 次）")
            _status.value = Status.Downloading(0L, total, metered)
            var complete = false
            var failure: String? = null
            try {
                ModelManager.downloadModel(app, model, { state ->
                    when (state) {
                        is ModelDownloadState.Downloading -> _status.value = downloading(state, total, metered)
                        is ModelDownloadState.Error -> failure = state.message
                        ModelDownloadState.Complete -> complete = true
                        else -> {}
                    }
                })
            } catch (cancelled: CancellationException) {
                // 模型页上点了取消：这一档的下载被停，算一次失败，过一会儿接着下（半截文件留着续传）。
                if (!coroutineContext.isActive) throw cancelled
            }
            if (complete && hasTier(app)) continue
            failures++
            FileLogger.w(TAG, "整句模型 ${model.id} 第 $failures 次没下好，${retryDelayMs(failures) / 1000} 秒后再试")
            _status.value = Status.Retrying(total, offline = false)
            waitForWake(retryDelayMs(failures))
        }
    }

    /** 等到 [ms] 到点，或被提前叫醒。失败重试两次尝试至少隔 [MIN_GAP_MS]；等网络时叫醒即查，连上 Wi-Fi 几秒内开下。 */
    private suspend fun waitForWake(ms: Long, enforceMinGap: Boolean = true) {
        val start = SystemClock.elapsedRealtime()
        withTimeoutOrNull(ms) { wake.receive() }
        if (!enforceMinGap) return
        val waited = SystemClock.elapsedRealtime() - start
        if (waited < MIN_GAP_MS) delay(MIN_GAP_MS - waited)
    }

    private fun capabilities(context: Context): NetworkCapabilities? = runCatching {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
    }.getOrNull()

    private fun isOnline(context: Context): Boolean = capabilities(context)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    private fun isMetered(context: Context): Boolean = capabilities(context)
        ?.let { !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) } == true
}
