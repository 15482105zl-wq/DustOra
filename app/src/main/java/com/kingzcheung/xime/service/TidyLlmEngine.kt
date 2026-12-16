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
    @Volatile private var cancelRequestedAtMs = 0L

    @Synchronized
    fun tidy(modelPath: String, text: String): String? {
        if (!TidyLlm.shouldUseModel(text)) return null
        val file = File(modelPath)
        if (!file.isFile || file.length() < 100_000_000L) return null
        busySinceMs = System.currentTimeMillis()
        cancelRequestedAtMs = 0L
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
        }
    }

    @Synchronized
    private fun ensureLoaded(modelPath: String): LlamaModel? {
        if (model != null && loadedPath == modelPath) return model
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

    /** 客户端超时/放弃：native 没取消口，卡住超 2 秒就自杀本进程自愈。 */
    fun cancel() {
        if (busySinceMs == 0L) return
        cancelRequestedAtMs = System.currentTimeMillis()
        Thread {
            Thread.sleep(2_000L)
            if (busySinceMs != 0L && cancelRequestedAtMs != 0L) {
                Log.w(TAG, "tidy native stuck after cancel, killing inference process")
                Process.killProcess(Process.myPid())
            }
        }.start()
    }

    @Synchronized
    fun unload() {
        runCatching { model?.close() }
        model = null; loadedPath = null
    }
}
