package com.kingzcheung.xime.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import com.kingzcheung.xime.handwriting.HandwritingCandidate
import com.kingzcheung.xime.speech.TidyLlm
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 正在等结果的请求编号，整理和改写各一份、互不取消：新改写只顶掉旧改写，
 * 新整理只顶掉旧整理。两边共用同一个引擎（改写排队、整理忙时快速回规则版），
 * 顶掉对方只会让语音整理无故回退规则版、或改写无故没结果。纯逻辑，单测直接测。
 */
internal class ActiveRequestSlots {
    private val tidy = java.util.concurrent.atomic.AtomicLong(0)
    private val rewrite = java.util.concurrent.atomic.AtomicLong(0)

    /** 登记新整理请求，返回被顶掉的旧整理编号（0 = 没有）。 */
    fun claimTidy(requestId: Long): Long = tidy.getAndSet(requestId)
    /** 登记新改写请求，返回被顶掉的旧改写编号（0 = 没有）。 */
    fun claimRewrite(requestId: Long): Long = rewrite.getAndSet(requestId)
    fun clearTidy(requestId: Long) { tidy.compareAndSet(requestId, 0L) }
    fun clearRewrite(requestId: Long) { rewrite.compareAndSet(requestId, 0L) }
    fun activeTidy(): Long = tidy.get()
    fun activeRewrite(): Long = rewrite.get()
}

/**
 * 整理与改写共用的 binder 有界执行器：最多 [maxThreads] 条线程、队列也有限，
 * 连续请求不一条接一条新建线程。整理也走这里（以前每条整理新建一条守护线程），
 * 但整理不排队：没有空线程时 [submitIfThreadFree] 直接回 null 让整理回规则版，
 * 不留无用排队请求；改写照旧可以排队等。
 * 线程跑哪个请求就叫 inference-binder-请求号（日志和线程转储能对上号），
 * 跑完恢复池名。超时由调用方取消 Future + 发 tidyCancel 清理，这里只管线程不累积。
 */
internal class RewriteBinderExecutor(private val maxThreads: Int = 2) {
    private val pool = java.util.concurrent.ThreadPoolExecutor(
        maxThreads, maxThreads, 30L, TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(maxThreads),
        { r -> Thread(r, "inference-binder-pool").apply { isDaemon = true } },
        java.util.concurrent.ThreadPoolExecutor.AbortPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    /** 已提交还没跑完的任务数（跑着的 + 排队的），整理据此判断有没有空线程。 */
    private val inFlight = java.util.concurrent.atomic.AtomicInteger(0)
    private val submitLock = Any()

    /** 改写提交：可以排队，队列满了抛 RejectedExecutionException。 */
    fun submit(requestId: Long, task: () -> String?): java.util.concurrent.Future<String?> =
        synchronized(submitLock) { submitLocked(requestId, task) }

    /** 整理提交：有空线程才提交，没有直接回 null（回规则版），绝不排队等改写。 */
    fun submitIfThreadFree(requestId: Long, task: () -> String?): java.util.concurrent.Future<String?>? =
        synchronized(submitLock) {
            if (inFlight.get() >= maxThreads) null else submitLocked(requestId, task)
        }

    private fun submitLocked(requestId: Long, task: () -> String?): java.util.concurrent.Future<String?> {
        inFlight.incrementAndGet()
        // 排队中被取消的任务不会跑，inFlight 必须在 done() 里补减，只减一次：
        // 跑过的在 finally 减，没跑就被取消的在 done() 减，减重了执行器会假忙。
        val counted = java.util.concurrent.atomic.AtomicBoolean(true)
        val started = java.util.concurrent.atomic.AtomicBoolean(false)
        fun decOnce() { if (counted.compareAndSet(true, false)) inFlight.decrementAndGet() }
        val future = object : java.util.concurrent.FutureTask<String?>({
            started.set(true)
            val thread = Thread.currentThread()
            val poolName = thread.name
            thread.name = "inference-binder-$requestId"
            try { task() } finally {
                thread.name = poolName
                decOnce()
            }
        }) {
            override fun done() {
                if (isCancelled && !started.get()) decOnce()
            }
        }
        return try {
            pool.execute(future)
            future
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            decOnce()
            throw e
        }
    }

    /** 当前池里线程数（测试断言不累积用）。 */
    fun poolSize(): Int = pool.poolSize
    fun shutdown() { pool.shutdownNow() }
}

class InferenceClient(context: Context) {
    // Shared model engines outlive one IME service instance. Binding through that
    // service leaks its connection when Android recreates the input method.
    private val context = context.applicationContext

    companion object {
        private const val TAG = "InferenceClient"
        const val MODEL_HANDWRITING = "handwriting"
        /** 全进程共用一份：插件宿主可能建多个 InferenceClient，整理+改写线程总数仍封顶 2 条。 */
        private val sharedBinderExecutor = RewriteBinderExecutor(maxThreads = 2)
        /**
         * 编号序列和活跃槽也全进程共用一份：整理走输入法服务的 client、改写走
         * 插件宿主的 client，是两个实例；各记各的编号会撞号（引擎按编号认取消，
         * 撞号就误杀对方），各记各的活跃槽也顶不掉自己上一条。
         * 整理/改写共用一个编号序列（不撞号），活跃槽分开（互不取消）。
         */
        private val requestSeq = java.util.concurrent.atomic.AtomicLong(0)
        private val activeRequests = ActiveRequestSlots()
    }
    @Volatile private var service: IInferenceService? = null
    @Volatile private var bound = false

    /** 服务进程死亡/绑定失效时通知宿主：宿主据此重置本地"已加载"假象实现自愈
     *  （AUTO_CREATE 会自动重启服务，但新进程里模型是空的，客户端标志必须跟着复位）。 */
    @Volatile
    var onDisconnected: (() -> Unit)? = null

    @Volatile
    private var connectLatch = CountDownLatch(1)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = IInferenceService.Stub.asInterface(binder)
            bound = true
            connectLatch.countDown()
            FileLogger.i(TAG, "Connected to InferenceService")
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            bound = false
            onDisconnected?.invoke()
            FileLogger.w(TAG, "InferenceService disconnected (crash?)")
        }

        override fun onBindingDied(name: ComponentName) {
            service = null
            bound = false
            connectLatch.countDown()
            onDisconnected?.invoke()
            FileLogger.e(TAG, "InferenceService binding died")
        }
    }

    /** 服务是否处于可用绑定状态（进程存活且 binder 有效）。 */
    fun isBound(): Boolean = bound && service != null

    suspend fun ensureBound(timeoutMs: Long = 3_000L): Boolean = withContext(Dispatchers.IO) {
        if (isBound()) return@withContext true

        // 服务进程可能崩溃重启：latch 是一次性的，重绑前必须重建，
        // 否则旧 latch 已 countDown 会让 await 立即假成功（实际未连接）
        synchronized(this@InferenceClient) {
            if (isBound()) return@withContext true
            connectLatch = CountDownLatch(1)
            val intent = Intent(context, InferenceService::class.java)
            val ok = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            if (!ok) return@withContext false
        }

        val connected = connectLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
        connected && isBound()
    }

    fun unbind() {
        try {
            context.unbindService(connection)
        } catch (_: Exception) {}
        bound = false
        service = null
    }

    private fun requireService(): IInferenceService {
        return service ?: throw IllegalStateException("InferenceService not bound")
    }

    /** binder 调用失败后重置绑定状态；下一次 ensureBound 会重新 bindService。 */
    private fun invalidateBinding() {
        service = null
        bound = false
    }

    suspend fun loadModel(modelId: String, modelPath: String, extraPath: String = ""): Boolean = withContext(Dispatchers.IO) {
        try {
            requireService().loadModel(modelId, modelPath, extraPath)
        } catch (e: DeadObjectException) {
            invalidateBinding()
            FileLogger.e(TAG, "loadModel($modelId) failed: service died", e)
            false
        } catch (e: Exception) {
            FileLogger.e(TAG, "loadModel($modelId) failed", e)
            false
        }
    }

    suspend fun unloadModel(modelId: String) = withContext(Dispatchers.IO) {
        try {
            requireService().unloadModel(modelId)
        } catch (_: Exception) {}
    }

    suspend fun isModelLoaded(modelId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            requireService().isModelLoaded(modelId)
        } catch (_: Exception) {
            false
        }
    }

    /** 手写识别：客户端传原始笔画，服务端完成预处理与汉字映射，直接返回候选字。 */
    suspend fun recognizeHandwriting(points: FloatArray, strokePointCounts: IntArray, topK: Int): List<HandwritingCandidate> = withContext(Dispatchers.IO) {
        try {
            val result = requireService().recognizeHandwriting(MODEL_HANDWRITING, points, strokePointCounts, topK)
            val candidates = mutableListOf<HandwritingCandidate>()
            for (i in result.indices step 2) {
                val ch = result.getOrNull(i) ?: continue
                val score = result.getOrNull(i + 1)?.toFloatOrNull() ?: continue
                candidates.add(HandwritingCandidate(ch, score))
            }
            candidates
        } catch (e: DeadObjectException) {
            // 服务进程被回收：重置绑定状态，让上层（HandwritingEngine）感知失联并自愈
            invalidateBinding()
            FileLogger.e(TAG, "recognizeHandwriting failed: service died", e)
            emptyList()
        } catch (e: Exception) {
            FileLogger.e(TAG, "recognizeHandwriting failed", e)
            emptyList()
        }
    }

    /** 手写模型原始输出（不按汉字过滤）：字、类序号、概率。 */
    suspend fun recognizeHandwritingRaw(points: FloatArray, strokePointCounts: IntArray, n: Int): List<com.kingzcheung.xime.handwriting.HandwritingRawCandidate> = withContext(Dispatchers.IO) {
        try {
            val result = requireService().recognizeHandwritingRaw(MODEL_HANDWRITING, points, strokePointCounts, n)
            (0 until result.size / 3).mapNotNull { i ->
                val ch = result[i * 3]
                val idx = result[i * 3 + 1].toIntOrNull() ?: return@mapNotNull null
                val score = result[i * 3 + 2].toFloatOrNull() ?: return@mapNotNull null
                com.kingzcheung.xime.handwriting.HandwritingRawCandidate(ch, idx, score)
            }
        } catch (e: DeadObjectException) {
            invalidateBinding()
            FileLogger.e(TAG, "recognizeHandwritingRaw failed: service died", e)
            emptyList()
        } catch (e: Exception) {
            FileLogger.e(TAG, "recognizeHandwritingRaw failed", e)
            emptyList()
        }
    }

    /**
     * 语音整理走本地语言模型：绑定推理进程、限时等结果（预算见 TidyLlm.timeoutMs，
     * 15–20 秒，含首次加载模型），超时就取消并返回 null
     * （调用方回退规则版整理，不卡打字）。模型文件路径由调用方给（下载时已校验哈希）。
     */
    /** 整理结果与是否超时放弃分开报：诊断日志要区分超时和服务自己回空。 */
    internal data class TidyOutcome(val text: String?, val timeout: Boolean)


    /**
     * AI 改写走同一本地模型；阻塞调用方线程（插件 Lua 线程），超时取消。
     * 只顶掉旧改写，不碰正在跑的语音整理（改写在引擎门外排队，整理忙时不等）。
     * binder 调用和整理共用有界执行器（最多 2 条线程），连续请求不新建线程；
     * 超时发 tidyCancel 让引擎停下，并取消 Future 清掉排队中的任务。
     */
    fun rewriteTextBlocking(modelPath: String, instruction: String, text: String, timeoutMs: Long): String? {
        val boundOk = kotlinx.coroutines.runBlocking { ensureBound() }
        if (!boundOk) return null
        val requestId = requestSeq.incrementAndGet()
        val previous = activeRequests.claimRewrite(requestId)
        try {
            val svc = try { requireService() } catch (e: Exception) { return null }
            if (previous != 0L) runCatching { svc.tidyCancel(previous) }
            val future = try {
                sharedBinderExecutor.submit(requestId) { svc.rewriteText(modelPath, instruction, text, requestId) }
            } catch (e: java.util.concurrent.RejectedExecutionException) {
                // 2 条线程 + 队列都满了：这次直接放弃并通知引擎别排队，不再堆任务。
                FileLogger.w(TAG, "rewriteText rejected, executor full")
                runCatching { svc.tidyCancel(requestId) }
                return null
            }
            return try {
                future.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: java.util.concurrent.TimeoutException) {
                runCatching { svc.tidyCancel(requestId) }
                future.cancel(true)
                null
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                runCatching { svc.tidyCancel(requestId) }
                future.cancel(true)
                null
            } catch (e: java.util.concurrent.ExecutionException) {
                if (e.cause is DeadObjectException) invalidateBinding()
                else FileLogger.w(TAG, "rewriteText failed", e.cause ?: e)
                null
            }
        } finally {
            activeRequests.clearRewrite(requestId)
        }
    }

    suspend fun tidyText(modelPath: String, text: String, timeoutMs: Int): String? =
        tidyTextOutcome(modelPath, text, timeoutMs).text

    internal suspend fun tidyTextOutcome(modelPath: String, text: String, timeoutMs: Int): TidyOutcome {
        if (!ensureBound()) return TidyOutcome(null, timeout = false)
        val requestId = requestSeq.incrementAndGet()
        // 只顶掉旧整理，不碰正在跑的改写（两边各一份编号；改写占引擎时整理快速回规则版）。
        val previous = activeRequests.claimTidy(requestId)
        // tidyCancel 在 AIDL 里是 oneway，但 binder 发送本身仍可能在事务缓冲满时阻塞：
        // 放到 IO 线程发，调用方（主线程）不被 :inference 进程拖住。
        if (previous != 0L) withContext(Dispatchers.IO) { runCatching { requireService().tidyCancel(previous) } }
        val startedAt = System.currentTimeMillis()
        // binder 调用是阻塞的，协程取消打不断它：和改写共用同一个有界执行器跑，
        // 结果用 CompletableDeferred 接，不再每条整理新建线程。执行器没有空线程
        // （改写占满）时直接回规则版，不排队留无用请求。超时（或调用方取消）时
        // 取消 Future（排队中的直接跳过）+ 发 tidyCancel，并返回 null 不等阻塞线程
        // ——服务收到取消后自己停，线程随 binder 返回自然结束。
        val result = kotlinx.coroutines.CompletableDeferred<String?>()
        val svc = try {
            requireService()
        } catch (e: Exception) {
            FileLogger.w(TAG, "tidyText failed, fallback to rules", e)
            activeRequests.clearTidy(requestId)
            return TidyOutcome(null, timeout = false)
        }
        val future = try {
            sharedBinderExecutor.submitIfThreadFree(requestId) {
                try {
                    svc.tidyText(modelPath, text, requestId).also { result.complete(it) }
                } catch (e: DeadObjectException) {
                    invalidateBinding()
                    result.complete(null)
                    null
                } catch (e: Exception) {
                    FileLogger.w(TAG, "tidyText failed, fallback to rules", e)
                    result.complete(null)
                    null
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            null
        }
        if (future == null) {
            // 改写把执行器线程占满了：整理不排队等，回规则版。日志只记原因编号。
            FileLogger.i(TAG, "tidy_fallback reason=${TidyLlm.FALLBACK_ENGINE_BUSY}")
            withContext(Dispatchers.IO) { runCatching { svc.tidyCancel(requestId) } }
            activeRequests.clearTidy(requestId)
            return TidyOutcome(null, timeout = false)
        }
        return try {
            val tidied = kotlinx.coroutines.withTimeoutOrNull(timeoutMs.toLong()) { result.await() }
            val timedOut = tidied == null && !result.isCompleted
            if (timedOut) {
                // 超时：立刻取消，不等阻塞线程。result 已完成但为 null 是服务自己回的空，不用取消。
                // 冷加载还是推理超时由引擎按取消时所处阶段记原因编号（2/3），这里只记耗时数字。
                future.cancel(false)
                withContext(Dispatchers.IO) { runCatching { svc.tidyCancel(requestId) } }
                FileLogger.i(TAG, "tidyText timeout after ${System.currentTimeMillis() - startedAt}ms " +
                    "(budget ${timeoutMs}ms, ${text.length} chars), cancelled, fallback to rules")
            } else {
                FileLogger.i(TAG, "tidyText done in ${System.currentTimeMillis() - startedAt}ms " +
                    "(${text.length} chars, result ${if (tidied == null) "null" else "${tidied.length} chars"})")
            }
            TidyOutcome(tidied, timeout = timedOut)
        } catch (e: kotlinx.coroutines.CancellationException) {
            future.cancel(false)
            // 已被取消的协程里 withContext 会立刻抛取消：用 NonCancellable 把取消通知发出去。
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                runCatching { svc.tidyCancel(requestId) }
            }
            FileLogger.i(TAG, "tidyText cancelled after ${System.currentTimeMillis() - startedAt}ms, fallback to rules")
            throw e
        } finally {
            activeRequests.clearTidy(requestId)
        }
    }

    suspend fun processAudioBytes(input: ByteArray, sampleRate: Int = 16000): ByteArray = withContext(Dispatchers.IO) {
        try {
            requireService().processAudioBytes(input, sampleRate)
        } catch (_: Exception) {
            input
        }
    }
}
