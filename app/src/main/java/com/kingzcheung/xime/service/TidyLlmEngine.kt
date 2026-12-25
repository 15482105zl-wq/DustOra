package com.kingzcheung.xime.service

import android.os.Process
import android.util.Log
import com.kingzcheung.xime.speech.TidyLlm
import net.ladenthin.llama.LlamaIterator
import net.ladenthin.llama.LlamaModel
import net.ladenthin.llama.parameters.InferenceParameters
import net.ladenthin.llama.parameters.ModelParameters
import net.ladenthin.llama.value.Pair
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 整理语言模型引擎，只在 :inference 进程跑（InferenceService 调用）。
 * native 崩溃/OOM 只死推理进程，键盘主进程不受影响，客户端断线自愈重绑。
 * 模型常驻本进程（约 600MB），一次只跑一句；空闲 5 分钟卸载。
 * 模型文件哈希在下载完成时已校验（ModelDownloader 逐文件校验、安装前整包校验），
 * 运行时只比大小，不在请求路径上现算约 397MB 的哈希拖慢首次整理。
 */
internal object TidyLlmEngine {
    private const val TAG = "TidyLlmEngine"
    /** 与 BuiltinModelCatalog 里智能整理模型文件大小一致，运行时只认这个大小。 */
    private const val MODEL_SIZE_BYTES = 396_705_472L
    private const val IDLE_UNLOAD_MS = 5 * 60_000L
    /** 取消后这么久没有新 token 进展，才认定 native 卡死、杀进程自愈。 */
    private const val STUCK_QUIET_MS = 15_000L

    private var model: LlamaModel? = null
    private var loadedPath: String? = null
    @Volatile private var busyId = 0L
    @Volatile private var cancelId = 0L
    @Volatile private var lastUsedMs = 0L
    /** 心跳：请求开始、模型加载完、每出一个 token 都刷新；取消后的杀进程只认它。 */
    @Volatile private var lastProgressMs = 0L
    @Volatile private var currentIterator: LlamaIterator? = null
    /** 已进入 tidy() 还没跑完的请求数（排队中 + 正在跑），卸载前必须为 0。 */
    private val inFlight = AtomicInteger(0)
    /** 排队时就被取消的请求编号：轮到它时直接跳过，不白跑一遍。 */
    private val cancelledIds = java.util.Collections.synchronizedSet(LinkedHashSet<Long>())

    private val idleExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "tidy-idle-unload").apply { isDaemon = true }
    }
    @Volatile private var idleFuture: ScheduledFuture<*>? = null

    fun tidy(modelPath: String, text: String, requestId: Long): String? {
        if (!TidyLlm.shouldUseModel(text)) return null
        val raw = generate(modelPath, TidyLlm.SYSTEM_PROMPT, listOf(
            Pair("user", TidyLlm.EXAMPLE_INPUT),
            Pair("assistant", TidyLlm.EXAMPLE_OUTPUT),
            Pair("user", text.trim())), text, requestId) ?: return null
        return TidyLlm.validate(text, raw)
    }

    /** AI 改写六动作共用同一模型；输出只剥思考块，质量校验在插件 Lua 里。 */
    fun rewrite(modelPath: String, instruction: String, text: String, requestId: Long): String? {
        if (text.isBlank() || text.length > 2000) return null
        val system = "你是文字改写助手。只输出改写后的文字，不要解释，不要思考，不要加引号。" +
            "数字、专有名词和原意必须保留。"
        val raw = generate(modelPath, system, listOf(
            Pair("user", instruction.trim() + "\n\n" + text.trim())), text, requestId) ?: return null
        var out = raw.trim()
        if (out.startsWith("<think>")) {
            val end = out.indexOf("</think>")
            if (end < 0) return null
            out = out.substring(end + 8).trim()
        }
        return out.takeIf { it.isNotEmpty() && "<think>" !in it && "<|" !in it }
    }

    private fun generate(modelPath: String, system: String, messages: List<Pair<String, String>>,
                         text: String, requestId: Long): String? {
        val file = File(modelPath)
        if (!file.isFile || file.length() != MODEL_SIZE_BYTES) return null
        inFlight.incrementAndGet()
        try {
            synchronized(this) {
                if (cancelledIds.remove(requestId)) return null
                busyId = requestId
                cancelId = 0L
                lastProgressMs = System.currentTimeMillis()
                try {
                    val m = ensureLoaded(modelPath) ?: return null
                    lastProgressMs = System.currentTimeMillis()
                    val params = InferenceParameters.empty()
                        .withMessages(system, messages)
                        .withChatTemplateKwargs(mapOf("enable_thinking" to "false"))
                        .withTemperature(0f)
                        .withNPredict((text.length * 3 + 64).coerceIn(64, 1024))
                        .withStopStrings("<|im_end|>", "<|endoftext|>")
                    // 流式逐 token 取：每个 token 都是心跳，取消后据此判断是真卡死还是只是慢。
                    val stream = m.generateChat(params)
                    val iterator = stream.iterator()
                    currentIterator = iterator
                    val raw = StringBuilder()
                    try {
                        while (iterator.hasNext()) {
                            raw.append(iterator.next().text)
                            lastProgressMs = System.currentTimeMillis()
                        }
                    } finally {
                        currentIterator = null
                        runCatching { stream.close() }
                    }
                    return raw.toString()
                } catch (e: Throwable) {
                    Log.w(TAG, "tidy failed, fallback to rules", e)
                    return null
                } finally {
                    busyId = 0L
                    lastUsedMs = System.currentTimeMillis()
                    scheduleIdleUnload()
                }
            }
        } finally {
            inFlight.decrementAndGet()
        }
    }

    /** 调用方须持有本对象锁（tidy 内调用）。 */
    private fun ensureLoaded(modelPath: String): LlamaModel? {
        if (model != null && loadedPath == modelPath) return model
        runCatching { model?.close() }
        model = null; loadedPath = null
        val params = ModelParameters()
            .setModel(modelPath)
            .setCtxSize(2048)
            .setThreads(4)
            .setGpuLayers(0)
            .enableJinja()
            .setChatTemplateKwargs(mapOf("enable_thinking" to "false"))
        val loaded = LlamaModel(params)
        model = loaded; loadedPath = modelPath
        Log.i(TAG, "tidy model loaded")
        return loaded
    }

    /**
     * 客户端超时/放弃：只认请求编号，旧取消不误杀新请求。先请 native 停下当前生成；
     * 停不下来也不马上杀进程——盯心跳，token 还在出说明只是慢，让它跑完释放队列，
     * 连续 [STUCK_QUIET_MS] 没有任何进展才认定卡死、自杀进程自愈。
     * 还在排队没轮到的请求记下编号，轮到时直接跳过。
     */
    fun cancel(requestId: Long) {
        if (busyId != requestId) {
            synchronized(cancelledIds) {
                cancelledIds.add(requestId)
                // 已跑完的请求迟到的取消永远不会被消费，编号只留最近几个防泄漏。
                while (cancelledIds.size > 64) cancelledIds.remove(cancelledIds.first())
            }
            return
        }
        cancelId = requestId
        runCatching { currentIterator?.cancel() }
        Thread {
            while (true) {
                Thread.sleep(2_000L)
                if (busyId != requestId || cancelId != requestId) return@Thread
                if (System.currentTimeMillis() - lastProgressMs > STUCK_QUIET_MS) {
                    Log.w(TAG, "tidy native stuck after cancel (no token progress), killing inference process")
                    Process.killProcess(Process.myPid())
                    return@Thread
                }
            }
        }.apply { isDaemon = true }.start()
    }

    /**
     * 空闲 5 分钟自动卸载，低内存手机不常驻占 600MB。只有一个定时任务，
     * 每次用完取消旧的重新计时；到点后在锁内复核：lastUsed 没变、没有排队/正在跑的
     * 请求，才真卸载（复核在锁内，防检查完、卸载前刚好进来新请求被卸掉又重加载）。
     */
    private fun scheduleIdleUnload() {
        val usedAt = lastUsedMs
        idleFuture?.cancel(false)
        idleFuture = idleExecutor.schedule({
            synchronized(this@TidyLlmEngine) {
                if (busyId == 0L && inFlight.get() == 0 && lastUsedMs == usedAt) {
                    unloadLocked()
                    Log.i(TAG, "tidy model unloaded after idle")
                }
            }
        }, IDLE_UNLOAD_MS, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun unload() {
        idleFuture?.cancel(false)
        idleFuture = null
        unloadLocked()
    }

    /** 调用方须持有本对象锁。 */
    private fun unloadLocked() {
        runCatching { model?.close() }
        model = null; loadedPath = null
    }
}
