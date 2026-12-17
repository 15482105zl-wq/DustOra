package com.kingzcheung.xime.service

import android.os.Process
import android.util.Log
import com.kingzcheung.xime.speech.TidyLlm
import net.ladenthin.llama.LlamaModel
import net.ladenthin.llama.parameters.InferenceParameters
import net.ladenthin.llama.parameters.ModelParameters
import net.ladenthin.llama.value.Pair
import java.io.File

/**
 * 整理语言模型引擎，只在 :inference 进程跑（InferenceService 调用）。
 * native 崩溃/OOM 只死推理进程，键盘主进程不受影响，客户端断线自愈重绑。
 * 模型常驻本进程（约 600MB），一次只跑一句；超时被取消后 native 还不返回，
 * 就自杀进程，免得推理线程卡死堵住后面所有整理。
 */
internal object TidyLlmEngine {
    private const val TAG = "TidyLlmEngine"
    private var model: LlamaModel? = null
    private var loadedPath: String? = null
    @Volatile private var busySinceMs = 0L
    @Volatile private var busyId = 0L
    @Volatile private var cancelId = 0L
    @Volatile private var lastUsedMs = 0L

    @Synchronized
    fun tidy(modelPath: String, text: String, requestId: Long): String? {
        if (!TidyLlm.shouldUseModel(text)) return null
        val file = File(modelPath)
        if (!file.isFile || file.length() != 396_705_472L) return null
        busySinceMs = System.currentTimeMillis()
        busyId = requestId
        cancelId = 0L
        return try {
            val m = ensureLoaded(modelPath) ?: return null
            val messages = listOf(
                Pair("user", TidyLlm.EXAMPLE_INPUT),
                Pair("assistant", TidyLlm.EXAMPLE_OUTPUT),
                Pair("user", text.trim()),
            )
            val params = InferenceParameters.empty()
                .withMessages(TidyLlm.SYSTEM_PROMPT, messages)
                .withChatTemplateKwargs(mapOf("enable_thinking" to "false"))
                .withTemperature(0f)
                .withNPredict((text.length * 2 + 32).coerceIn(48, 512))
                .withStopStrings("<|im_end|>", "<|endoftext|>")
            val raw = m.chatCompleteText(params)
            TidyLlm.validate(text, raw)
        } catch (e: Throwable) {
            Log.w(TAG, "tidy failed, fallback to rules", e)
            null
        } finally {
            busySinceMs = 0L
            busyId = 0L
            lastUsedMs = System.currentTimeMillis()
            scheduleIdleUnload()
        }
    }

    @Synchronized
    private fun ensureLoaded(modelPath: String): LlamaModel? {
        if (model != null && loadedPath == modelPath) return model
        if (!verifySha(modelPath)) return null
        runCatching { model?.close() }
        model = null; loadedPath = null
        val params = ModelParameters()
            .setModel(modelPath)
            .setCtxSize(1024)
            .setThreads(4)
            .setGpuLayers(0)
            .enableJinja()
            .setChatTemplateKwargs(mapOf("enable_thinking" to "false"))
        val loaded = LlamaModel(params)
        model = loaded; loadedPath = modelPath
        Log.i(TAG, "tidy model loaded")
        return loaded
    }

    /** 客户端超时/放弃：只认请求编号，旧取消不误杀新请求；卡住超 2 秒自杀进程自愈。 */
    fun cancel(requestId: Long) {
        if (busySinceMs == 0L || busyId != requestId) return
        cancelId = requestId
        Thread {
            Thread.sleep(2_000L)
            if (busySinceMs != 0L && busyId == requestId && cancelId == requestId) {
                Log.w(TAG, "tidy native stuck after cancel, killing inference process")
                Process.killProcess(Process.myPid())
            }
        }.start()
    }

    /** 空闲约 60 秒自动卸载，低内存手机不常驻占 600MB。 */
    private fun scheduleIdleUnload() {
        val usedAt = lastUsedMs
        Thread {
            Thread.sleep(60_000L)
            if (busySinceMs == 0L && lastUsedMs == usedAt) unload()
        }.start()
    }

    private var verifiedPath: String? = null
    private fun verifySha(modelPath: String): Boolean {
        if (verifiedPath == modelPath) return true
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        java.io.FileInputStream(modelPath).use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf); if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        val ok = hex == "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a"
        if (ok) verifiedPath = modelPath
        return ok
    }

    @Synchronized
    fun unload() {
        runCatching { model?.close() }
        model = null; loadedPath = null
    }
}
