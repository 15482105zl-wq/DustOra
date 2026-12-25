package com.kingzcheung.xime.service

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.kingzcheung.xime.speech.AsrMemoryPressure
import com.kingzcheung.xime.speech.AsrModelManager
import com.kingzcheung.xime.speech.DictationDiagnostics
import com.kingzcheung.xime.speech.DictationInterruptKind
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.speech.LocalSpeechSession
import com.kingzcheung.xime.speech.CaptionDictationArbiter
import com.kingzcheung.xime.speech.ResidentSpeechSessionOwner
import com.kingzcheung.xime.speech.SherpaSpeechEngine
import com.kingzcheung.xime.speech.SpeakerFilterGate
import com.kingzcheung.xime.speech.SpeechBoundary
import com.kingzcheung.xime.speech.SpeechModelSelection
import com.kingzcheung.xime.speech.SpeechTuningRecorder
import com.kingzcheung.xime.speech.caption.KnownVoices
import com.kingzcheung.xime.speech.SherpaQwen3Recognizer
import com.kingzcheung.xime.speech.ThirdPassGate
import com.kingzcheung.xime.speech.caption.CaptionCorrector
import com.kingzcheung.xime.speech.caption.CaptionSpeechSession
import com.kingzcheung.xime.speech.caption.EmbeddingSource
import com.kingzcheung.xime.speech.caption.SpeakerTracker
import com.kingzcheung.xime.util.FileLogger
import com.kingzcheung.xime.settings.InputLanguage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Model weights and both decode workers live in :asr, never on the keyboard UI thread. */
class AsrInferenceService : Service() {
    companion object {
        /** Bind with this action to get the live-caption contract instead of dictation. */
        const val ACTION_CAPTION = "com.kingzcheung.xime.service.CAPTION"
    }
    private val lock = Any()
    private val idleHandler = Handler(Looper.getMainLooper())
    private val sessions = ResidentSpeechSessionOwner().also { owner ->
        owner.onResidencyChanged = { broadcastResidency() }
    }
    /** 输入法登记的「模型装入/卸掉」通知（键盘语音图标变色，用户 12-07）。 */
    private val residencyCallbacks = android.os.RemoteCallbackList<IAsrResidencyCallback>()

    private fun broadcastResidency() {
        // RemoteCallbackList 的一轮广播不能嵌套：加载和释放可能在两个线程上同时结束。
        synchronized(residencyCallbacks) {
            val count = residencyCallbacks.beginBroadcast()
            try {
                for (i in 0 until count) try { residencyCallbacks.getBroadcastItem(i).onResidencyChanged() } catch (_: Exception) { }
            } finally { residencyCallbacks.finishBroadcast() }
        }
    }
    private var keepAlive = false
    // 语音内存阶梯（毫秒，0 = 永不）：先卸 SenseVoice 第二遍，再卸全部。默认等于原来的 60 秒全部释放。
    private var refinerIdleMs = 60_000L
    private var engineIdleMs = 60_000L
    @Volatile private var saveTuningAudio = false
    @Volatile private var wholeSentenceFinal = false
    @Volatile private var speakerFilter = false
    /** 正在听写的会话（点面板关闭本次过滤时找它）；会话结束不清，下一次开始覆盖。 */
    @Volatile private var currentSession: LocalSpeechSession? = null
    @Volatile private var wholeSentenceFinalizer = SpeechModelSelection.DEFAULT_WHOLE_FINALIZER
    /** 最近一次语音输入用的模型；结束后据此在后台准备 Zipformer 的快速加载副本。 */
    @Volatile private var lastDictation: AsrModelManager.Selection? = null
    // Opt-in only; keyed by the client's session binder, like pushed PCM.
    private val recorders = ConcurrentHashMap<IBinder, SpeechTuningRecorder>()
    private val generation = AtomicLong()
    // Captions and dictation share one engine slot; the keyboard mic wins, automatic captions wait.
    private val arbiter = CaptionDictationArbiter<ICaptionCallback>(sessions) { it.asBinder() }
    private val captionOwner get() = arbiter.captionOwner
    private val captionGeneration = AtomicLong()
    private val speakerTracker = SpeakerTracker()
    private val embeddingSource = EmbeddingSource { samples -> embed(samples) }
    private var speakerExtractor: com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor? = null
    private var speakerModelPath: String? = null
    private val idleRelease = Runnable {
        synchronized(lock) {
            // 空闲释放到点记一行：active=1 说明撞上正在听写（守卫会挡住真释放），排查打断看这行。
            android.util.Log.i("CyIME-AsrTiming", DictationDiagnostics.dictationInterruptLine(
                DictationInterruptKind.IDLE_RELEASE,
                "detail=engine_idle active=${if (sessions.isIdle) 0 else 1} " +
                    "caption=${if (captionOwner != null) 1 else 0} keep_alive=${if (keepAlive) 1 else 0}"))
            if (!keepAlive && captionOwner == null) {
                sessions.release(onlyIfIdle = true)
                if (sessions.isIdle) releaseSpeakerModel()
            }
        }
    }
    // 字幕模式开着时自己要用 SenseVoice，不在阶梯里卸掉。
    private val refinerRelease = Runnable {
        synchronized(lock) {
            android.util.Log.i("CyIME-AsrTiming", DictationDiagnostics.dictationInterruptLine(
                DictationInterruptKind.IDLE_RELEASE,
                "detail=refiner_idle active=${if (sessions.isIdle) 0 else 1} " +
                    "caption=${if (captionOwner != null) 1 else 0}"))
            if (captionOwner == null) sessions.releaseRefinementIfIdle {
                FileLogger.i("AsrInferenceService", "idle ladder: second pass released, streaming model kept")
            }
        }
    }

    private fun cancelIdleRelease() {
        idleHandler.removeCallbacks(idleRelease)
        idleHandler.removeCallbacks(refinerRelease)
    }

    private fun embed(samples: FloatArray): FloatArray? = synchronized(lock) {
        // Hold the lock for the whole extraction: releasing/reloading the model mid-compute
        // is a native use-after-release. Release waits for this short extraction instead.
        val extractor = speakerExtractor ?: return@synchronized null
        val stream = extractor.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            stream.inputFinished()
            if (extractor.isReady(stream)) extractor.compute(stream) else null
        } finally { stream.release() }
    }

    private fun seedKnownVoices() {
        for (voice in KnownVoices.list(this)) KnownVoices.print(this, voice.id)?.let { speakerTracker.seedKnown(voice.id, it) }
    }

    /** The holder's voiceprint: 192 floats in app-private storage, never backed up or uploaded. */
    private fun selfPrintFile() = java.io.File(java.io.File(filesDir, "speaker").apply { mkdirs() }, "self.f32")
    private fun readSelfPrint(): FloatArray? = runCatching {
        val bytes = selfPrintFile().takeIf { it.isFile }?.readBytes() ?: return null
        val buffer = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        FloatArray(bytes.size / 4) { buffer.float }
    }.getOrNull()
    private fun writeSelfPrint(print: FloatArray) {
        val buffer = java.nio.ByteBuffer.allocate(print.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        print.forEach(buffer::putFloat)
        val file = selfPrintFile()
        val temp = java.io.File(file.parentFile, "self.f32.tmp")
        temp.writeBytes(buffer.array())
        temp.renameTo(file)
    }

    private fun loadSpeakerModel(path: String) = synchronized(lock) {
        if (speakerModelPath == path && speakerExtractor != null) return@synchronized
        releaseSpeakerModel()
        // No AssetManager: the model lives in filesDir, like the recognizers.
        speakerExtractor = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor(
            config = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig(model = path, numThreads = 1))
        speakerModelPath = path
    }

    private fun releaseSpeakerModel() = synchronized(lock) {
        try { speakerExtractor?.release() } catch (_: Exception) { }
        speakerExtractor = null
        speakerModelPath = null
    }

    /** 过滤旁人声音失败标记：失败写 true、认人成功清 false，设置页读它提示上次没生效。 */
    private fun setSpeakerFilterLastFailed(failed: Boolean) {
        // :asr must not write kime_settings: its cached copy would overwrite settings the
        // main process changed since. A one-byte file is the cross-process marker instead.
        runCatching {
            val f = java.io.File(filesDir, "speaker_filter_last_failed")
            if (failed) f.writeText("1") else f.delete()
        }
    }

    /**
     * 过滤没生效（模型缺失/加载失败）：不静默——写失败标记、记一行汇总日志，
     * 并复用已有面板提示回调告诉用户已按普通方式输入；音频照常直通不丢字。
     */
    private fun speakerFilterUnavailable(reason: String, onNotice: () -> Unit) {
        setSpeakerFilterLastFailed(true)
        val summary = "speaker_filter_summary recognized=0 passed=0 blocked=0 blocked_self_suspect=0 fail_reason=$reason"
        android.util.Log.i("CyIME-AsrTiming", summary)
        FileLogger.w("AsrInferenceService", "speaker filter unavailable ($reason): passing through; $summary")
        onNotice()
    }

    /**
     * 这次听写用的声纹门（过滤旁人声音）：开关开着且 CAM++ 声纹模型完整才给。
     * 完整性检查与设置页用同一个函数 [com.kingzcheung.xime.model.ModelManager.isModelDownloaded]
     * （按版本文件大小核对，不是只看文件在不在）；没下好不静默，
     * 见 [speakerFilterUnavailable]。模型不在会话创建线程同步加载：建门后立刻
     * [SpeakerFilterGate.warmUp]，加载排到提取线程上先跑，加载耗时不计入判定
     * 超时；加载失败由门按 model_load_failed 本次直通并提示，同样不静默。
     * 认人期音频原样先行不阻塞；声纹只活在这次会话的内存里，不写盘不备份不上传。
     * 日志只记数字。
     */
    private fun speakerFilterGate(onNotice: () -> Unit): SpeakerFilterGate? {
        if (!speakerFilter) return null
        val modelManager = com.kingzcheung.xime.model.ModelManager
        val dir = modelManager
            .getModelStorageDir(this, com.kingzcheung.xime.model.BuiltinModelCatalog.SPEAKER_MODEL)
        val model = dir?.let { java.io.File(it, com.kingzcheung.xime.model.BuiltinModelCatalog.SPEAKER_MODEL_FILE) }
        if (!modelManager.isModelDownloaded(this, com.kingzcheung.xime.model.BuiltinModelCatalog.SPEAKER_MODEL) ||
            model == null || !model.isFile
        ) {
            speakerFilterUnavailable("model_missing", onNotice)
            return null
        }
        val modelPath = model.absolutePath
        return SpeakerFilterGate(
            embed = { samples -> embed(samples) },
            onNotice = onNotice,
            onFailed = { reason ->
                setSpeakerFilterLastFailed(true)
                FileLogger.w("AsrInferenceService", "speaker filter failed ($reason): passing through this session")
            },
            onRecognized = { setSpeakerFilterLastFailed(false) },
            logLine = { line ->
                android.util.Log.i("CyIME-AsrTiming", line)
                FileLogger.i("AsrInferenceService", line)
            },
            // 预热在提取线程加载模型（排在认人提取前面），不在会话创建线程同步等。
            warmup = { loadSpeakerModel(modelPath) },
        ).also { it.warmUp() }
    }

    private fun scheduleRelease() {
        synchronized(lock) {
            cancelIdleRelease()
            if (!sessions.isIdle) return
            com.kingzcheung.xime.speech.TranscribeArbiter.setKeyboardBusy(false)
            val engineMs = if (keepAlive) 0L else engineIdleMs
            // 第一级只有早于全部释放时才有意义。
            if (refinerIdleMs > 0 && (engineMs == 0L || refinerIdleMs < engineMs))
                idleHandler.postDelayed(refinerRelease, refinerIdleMs)
            if (engineMs > 0) idleHandler.postDelayed(idleRelease, engineMs)
        }
    }

    private val binder = object : IInferenceAsrService.Stub() {
        override fun startAsr(modelId: String, callback: IInferenceAsrCallback): Boolean =
            startSession(modelId, null, callback)
        override fun startAsrForLanguage(modelId: String, languageId: String, callback: IInferenceAsrCallback): Boolean {
            val language = InputLanguage.fromId(languageId)
            if (language == null || language == InputLanguage.UNSPECIFIED) {
                callback.onError("当前方案未标注可用的语音语言")
                return false
            }
            return startSession(modelId, language, callback)
        }
        private fun startSession(modelId: String, language: InputLanguage?, callback: IInferenceAsrCallback): Boolean {
            com.kingzcheung.xime.speech.TranscribeArbiter.setKeyboardBusy(true)
            arbiter.dictationStarting()?.let { yielded ->
                captionGeneration.incrementAndGet()
                sessions.cancel(yielded.asBinder())
                try { yielded.onHold(true) } catch (_: Exception) { }
            }
            try { return startDictation(modelId, language, callback) }
            finally { arbiter.dictationStartDone(); resumeHeldCaption() }
        }
        private fun startDictation(modelId: String, language: InputLanguage?, callback: IInferenceAsrCallback): Boolean {
            cancelIdleRelease()
            val token = generation.incrementAndGet()
            val startedAt = SystemClock.elapsedRealtime()
            var constructed = false
            var modelLoadMs = 0L
            recorders.remove(callback.asBinder())?.close("replaced", "")
            return try {
                val manager = AsrModelManager(this@AsrInferenceService)
                val (selection, wholeSentence) = dictationSelection(manager, modelId, language, wholeSentenceFinal, wholeSentenceFinalizer)
                val recorder = if (saveTuningAudio) SpeechTuningRecorder(
                    java.io.File(getExternalFilesDir(null) ?: filesDir, "speech_tuning"), mapOf(
                        "mode" to selection.mode, "language" to (language?.id ?: ""),
                        "device" to com.kingzcheung.xime.platform.AndroidPlatform.deviceLabel,
                        "app_version" to com.kingzcheung.xime.BuildConfig.VERSION_NAME,
                        "whole_sentence" to wholeSentence,
                        "finalizer" to (selection.finalizerDir?.name ?: ""),
                    )).also { recorders[callback.asBinder()] = it } else null
                val selectedAt = SystemClock.elapsedRealtime()
                val firstText = java.util.concurrent.atomic.AtomicBoolean(false)
                val ready = sessions.start(selection.key,
                    createEngine = {
                        constructed = true
                        val loadingAt = SystemClock.elapsedRealtime()
                        try { SherpaSpeechEngine(this@AsrInferenceService, selection) }
                        finally { modelLoadMs = SystemClock.elapsedRealtime() - loadingAt }
                    },
                    createSession = { engine ->
                        val gate = speakerFilterGate {
                            if (generation.get() == token) try { callback.onSpeakerFilterRejected() } catch (_: Exception) { }
                        }
                        val pipeline = SpeechModelSelection.pipeline(selection.mode,
                            selection.recognitionLanguage == "zh" || language == InputLanguage.ENGLISH, wholeSentence,
                            selection.finalizerDir != null,
                            if (selection.finalizerDir != null) SpeechModelCatalog.XASR
                            else SpeechModelCatalog.SENSEVOICE)
                        LocalSpeechSession(engine,
                        onText = { text ->
                            // Release builds too: `adb logcat -s CyIME-AsrTiming` measures the delay to the first words.
                            if (text.isNotEmpty() && firstText.compareAndSet(false, true)) android.util.Log.i("CyIME-AsrTiming",
                                "first text ${SystemClock.elapsedRealtime() - startedAt} ms after start mode=${selection.mode}")
                            recorder?.text(text)
                            if (generation.get() == token) try { callback.onPartialResult(text) } catch (_: Exception) { }
                        },
                        onError = { message ->
                            recorder?.error(message)
                            if (generation.get() == token) try { callback.onError(message) } catch (_: Exception) { }
                        },
                        onRegion = { id, samples, boundary -> recorder?.region(id, samples, boundary) },
                        wholeSentence = wholeSentence,
                        speakerFilter = gate,
                        // 极速版：说话中的字一个一个出（不改文字，只改节奏）。
                        pace = true,
                        // 极速版：接着说话时不回头改上一段，结束时一起改。
                        holdLateCorrections = true,
                        diagnosticScheme = DictationDiagnostics.schemeName(pipeline.preview, pipeline.finalizer),
                        diagnosticFilterEnabled = speakerFilter,
                        diagnosticFilterBypass = speakerFilter && gate == null,
                        ).also { currentSession = it } },
                    owner = callback.asBinder(), isActive = { generation.get() == token })
                val readyAt = SystemClock.elapsedRealtime()
                val modelState = if (constructed) "loaded" else if (ready) "resident" else "superseded"
                android.util.Log.i("CyIME-AsrTiming", "start ready=$ready model=$modelState modelMs=$modelLoadMs " +
                    "totalMs=${readyAt - startedAt} mode=${selection.mode}")
                FileLogger.i("AsrInferenceService", "start ready=$ready model=$modelState " +
                    "selectionMs=${selectedAt - startedAt} modelMs=$modelLoadMs " +
                    "sessionWaitMs=${readyAt - selectedAt - modelLoadMs} totalMs=${readyAt - startedAt} " +
                    "whole=$wholeSentence speakerFilter=$speakerFilter xasr=${selection.finalizerDir != null} lang=${selection.recognitionLanguage}")
                if (!ready) { scheduleRelease(); recorders.remove(callback.asBinder())?.close("not_started", "") }
                else lastDictation = selection
                ready
            } catch (e: Exception) {
                FileLogger.e("AsrInferenceService", "startAsr failed", e)
                recorders.remove(callback.asBinder())?.close("start_failed", "")
                if (generation.get() == token) callback.onError(startFailureMessage(e))
                scheduleRelease()
                false
            } catch (e: LinkageError) {
                FileLogger.e("AsrInferenceService", "startAsr runtime missing", e)
                if (generation.get() == token) callback.onError(com.kingzcheung.xime.speech.SpeechStartProblems.runtimeMissing(e.message))
                scheduleRelease()
                false
            }
        }
        override fun pushAsrAudio(session: IBinder, audioData: ByteArray) {
            sessions.acceptPcm(audioData, session)
            recorders[session]?.audio(audioData)
        }
        override fun stopAsr(session: IBinder): String {
            val token = generation.get()
            FileLogger.d("AsrInferenceService", "stop generation=$token idle=${sessions.isIdle}")
            val text = sessions.finish(session) {
                generation.compareAndSet(token, token + 1)
                scheduleRelease()
                lastDictation?.let { com.kingzcheung.xime.speech.OptimizedEncoder.prepareLater(this@AsrInferenceService, it) }
            } ?: ""
            recorders.remove(session)?.close("stop", text)
            resumeHeldCaption()
            return text
        }
        override fun cancelAsr(session: IBinder) {
            FileLogger.d("AsrInferenceService", "cancel generation=${generation.get()} idle=${sessions.isIdle}")
            val token = generation.get()
            if (sessions.cancel(session)) generation.compareAndSet(token, token + 1)
            recorders.remove(session)?.close("cancel", "")
            scheduleRelease()
            resumeHeldCaption()
        }
        override fun releaseAsr(session: IBinder) {
            FileLogger.d("AsrInferenceService", "release generation=${generation.get()} idle=${sessions.isIdle}")
            val token = generation.get()
            if (sessions.release(owner = session)) {
                generation.compareAndSet(token, token + 1)
                cancelIdleRelease()
            }
            if (sessions.isIdle) com.kingzcheung.xime.speech.TranscribeArbiter.setKeyboardBusy(false)
            resumeHeldCaption()
        }
        override fun setSaveTuningAudio(enabled: Boolean) {
            saveTuningAudio = enabled
        }
        override fun setWholeSentenceFinal(enabled: Boolean) {
            wholeSentenceFinal = enabled
        }
        override fun setSpeakerFilter(enabled: Boolean) {
            speakerFilter = enabled
        }
        override fun disableSpeakerFilterForSession() {
            currentSession?.disableSpeakerFilter()
        }
        override fun setWholeSentenceFinalizer(modelId: String?) {
            wholeSentenceFinalizer = SpeechModelSelection.wholeFinalizer(modelId)
        }
        override fun onKeyboardHidden() {
            val memory = android.app.ActivityManager.MemoryInfo()
            try { getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(memory) ?: return }
            catch (_: Exception) { return }
            if (!AsrMemoryPressure.isTight(memory.availMem, memory.threshold, memory.totalMem, memory.lowMemory)) return
            synchronized(lock) {
                android.util.Log.i("CyIME-AsrTiming", DictationDiagnostics.dictationInterruptLine(
                    DictationInterruptKind.MEMORY_RECLAIM,
                    "detail=keyboard_hidden avail_mb=${memory.availMem shr 20} " +
                        "active=${if (sessions.isIdle) 0 else 1} caption=${if (captionOwner != null) 1 else 0}"))
                if (captionOwner != null || !sessions.isIdle) return
                FileLogger.w("AsrInferenceService", "keyboard hidden, memory tight (avail=${memory.availMem shr 20} MB " +
                    "threshold=${memory.threshold shr 20} MB total=${memory.totalMem shr 20} MB): releasing voice models")
                releaseIdleModels()
            }
        }
        override fun releaseIdleModelsNow(): Boolean = synchronized(lock) {
            android.util.Log.i("CyIME-AsrTiming", DictationDiagnostics.dictationInterruptLine(
                DictationInterruptKind.MEMORY_RECLAIM,
                "detail=release_now active=${if (sessions.isIdle) 0 else 1} " +
                    "caption=${if (captionOwner != null) 1 else 0}"))
            if (captionOwner != null || !sessions.isIdle) return false
            FileLogger.i("AsrInferenceService", "release requested from settings: releasing voice models")
            releaseIdleModels()
            true
        }
        override fun memoryKb(): Long = com.kingzcheung.xime.settings.MemoryStats.selfPssKb() ?: 0L
        override fun setKeepModelAlive(keep: Boolean) = synchronized(lock) {
            keepAlive = keep
            cancelIdleRelease()
            if (sessions.isIdle) scheduleRelease()
        }
        override fun isDictationResident(modelId: String, languageId: String, wholeSentence: Boolean, finalizerId: String?): Boolean {
            val resident = sessions.residentKey ?: return false
            val language = InputLanguage.fromId(languageId)?.takeUnless { it == InputLanguage.UNSPECIFIED } ?: return false
            return try {
                val manager = AsrModelManager(this@AsrInferenceService)
                dictationSelection(manager, modelId, language, wholeSentence, SpeechModelSelection.wholeFinalizer(finalizerId)).first.key == resident
            } catch (_: Exception) { false }
        }
        override fun setResidencyCallback(callback: IAsrResidencyCallback?) {
            callback?.let(residencyCallbacks::register)
        }
        override fun setIdleLadder(refinerIdleSeconds: Int, engineIdleSeconds: Int) = synchronized(lock) {
            refinerIdleMs = refinerIdleSeconds.coerceAtLeast(0) * 1000L
            engineIdleMs = engineIdleSeconds.coerceAtLeast(0) * 1000L
            keepAlive = engineIdleMs == 0L
            cancelIdleRelease()
            if (sessions.isIdle) scheduleRelease()
        }
    }
    /** Dictation is over: captions put on hold for it start again (they restart themselves). */
    private fun resumeHeldCaption() {
        val held = arbiter.takeResumable() ?: return
        try { held.onHold(false) } catch (_: Exception) { }
    }

    /** 「二次校正」用的 Qwen3-ASR 目录（字幕页在 start 前设好）；空 = 不校正。 */
    @Volatile private var correctionDir = ""

    /** 字幕二次校正：日语不校（Qwen3 在日语会议上比 SenseVoice 差，12-07 实测 63% vs 48%）。 */
    private fun captionCorrector(languageId: String): CaptionCorrector? {
        val dir = java.io.File(correctionDir.ifEmpty { return null })
        if (languageId == "ja" || !dir.isDirectory) return null
        val hotwords = SherpaQwen3Recognizer.defaultHotwords(this)
        val power = getSystemService(POWER_SERVICE) as? android.os.PowerManager
        return CaptionCorrector(
            open = {
                val qwen = SherpaQwen3Recognizer(dir, hotwords = hotwords, numThreads = 3)
                object : CaptionCorrector.Recognizer {
                    override fun decode(samples: FloatArray) = qwen.decode(samples)
                    override fun close() = qwen.close()
                }
            },
            gate = ThirdPassGate.forContext(this),
            tooHot = {
                com.kingzcheung.xime.platform.AndroidPlatform.thermalStatus && power != null &&
                    power.currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE
            },
        )
    }

    private val captionBinder = object : ICaptionService.Stub() {
        override fun setCorrection(modelDir: String) { correctionDir = modelDir }
        override fun start(modelId: String, speakerModelPath: String, callback: ICaptionCallback): Boolean =
            startLanguage(modelId, "zh", speakerModelPath, callback)
        override fun startLanguage(modelId: String, languageId: String, speakerModelPath: String, callback: ICaptionCallback): Boolean {
            cancelIdleRelease()
            val token = captionGeneration.incrementAndGet()
            val owner = callback.asBinder()
            // Claimed before the model load, so dictation sees captions from the start.
            if (!arbiter.claimCaption(callback)) {
                try { callback.onHold(true) } catch (_: Exception) { }
                // Dictation may have ended between the check and the hold.
                resumeHeldCaption()
                return false
            }
            return try {
                // The language is the user's choice on the caption page, never auto-detected: detection
                // turned accented Mandarin into Japanese. Japanese is ReazonSpeech Zipformer alone (user
                // 2026-10-21: no SenseVoice pass, it still wrote other languages); English is SenseVoice in English.
                val manager = AsrModelManager(this@AsrInferenceService)
                val base = manager.selection(modelId, null)
                val selection = when (languageId) {
                    "ja" -> base.copy(secondDir = null, recognitionLanguage = "ja")
                    "en" -> base.copy(recognitionLanguage = "en")
                    else -> base.copy(recognitionLanguage = "zh").let { zh ->
                        // 中文字幕没 SenseVoice 时给流式预览挂 X-ASR 定稿：纠错带标点回来。
                        if (zh.secondDir == null && zh.finalizerDir == null && zh.first != null)
                            manager.xasrDir()?.let { zh.copy(finalizerDir = it) } ?: zh
                        else zh
                    }
                }
                check(selection.ready) { "所选语音模型尚未完整下载" }
                val tracker = if (speakerModelPath.isNotEmpty() && java.io.File(speakerModelPath).isFile) {
                    loadSpeakerModel(speakerModelPath)
                    readSelfPrint()?.let(speakerTracker::seedSelf)
                    seedKnownVoices()
                    speakerTracker
                } else null
                val listener = object : CaptionSpeechSession.Listener {
                    override fun onSegment(id: Long, text: String, startMs: Long, endMs: Long, boundary: SpeechBoundary, confirmed: Boolean, event: String) {
                        if (captionGeneration.get() == token) try { callback.onSegment(id, text, startMs, endMs, boundary.ordinal, confirmed, event) } catch (_: Exception) { }
                    }
                    override fun onSpeaker(id: Long, speakerId: Int, confident: Boolean) {
                        if (captionGeneration.get() == token) try { callback.onSpeaker(id, speakerId, confident) } catch (_: Exception) { }
                    }
                    override fun onError(message: String) {
                        if (captionGeneration.get() == token) try { callback.onError(message) } catch (_: Exception) { }
                    }
                }
                val startedAt = SystemClock.elapsedRealtime()
                val ready = sessions.start(selection.key,
                    createEngine = { SherpaSpeechEngine(this@AsrInferenceService, selection) },
                    createSession = { engine -> CaptionSpeechSession(engine, tracker, tracker?.let { embeddingSource }, listener,
                        corrector = captionCorrector(languageId)) },
                    owner = owner, isActive = { captionGeneration.get() == token })
                FileLogger.i("AsrInferenceService", "caption start ready=$ready speaker=${tracker != null} totalMs=${SystemClock.elapsedRealtime() - startedAt}")
                if (ready) {
                    try { owner.linkToDeath({ if (captionOwner == owner) { arbiter.dropCaption(owner); sessions.cancel(owner); scheduleRelease() } }, 0) } catch (_: Exception) { }
                } else { releaseCaptionClaim(owner, token); scheduleRelease() }
                ready
            } catch (e: Exception) {
                releaseCaptionClaim(owner, token)
                FileLogger.e("AsrInferenceService", "caption start failed", e)
                if (captionGeneration.get() == token) try { callback.onError(e.message ?: "离线语音模型加载失败") } catch (_: Exception) { }
                scheduleRelease()
                false
            } catch (e: LinkageError) {
                releaseCaptionClaim(owner, token)
                if (captionGeneration.get() == token) try { callback.onError("识别运行库无法加载：${e.message}") } catch (_: Exception) { }
                scheduleRelease()
                false
            }
        }
        private fun dropCaption(session: IBinder) = arbiter.dropCaption(session)
        private fun releaseCaptionClaim(owner: IBinder, token: Long) = arbiter.releaseClaim(owner) { captionGeneration.get() == token }
        override fun push(session: IBinder, audioData: ByteArray) = sessions.acceptPcm(audioData, session)
        override fun isHeld(session: IBinder): Boolean = arbiter.isHeld(session)
        override fun stop(session: IBinder) {
            dropCaption(session)
            sessions.finish(session) { scheduleRelease() }
        }
        override fun cancel(session: IBinder) {
            if (sessions.cancel(session)) captionGeneration.incrementAndGet()
            dropCaption(session)
            scheduleRelease()
        }
        override fun mergeSpeakers(from: Int, into: Int): Boolean = speakerTracker.merge(from, into).isNotEmpty() || from in speakerTracker.speakerIds
        override fun reassignSegment(segmentId: Long, speakerId: Int) = speakerTracker.reassign(segmentId, speakerId)
        override fun setSpeakerIgnored(speakerId: Int, ignored: Boolean) = speakerTracker.setIgnored(speakerId, ignored)
        override fun setSpeakerNamed(speakerId: Int, named: Boolean) = speakerTracker.setNamed(speakerId, named)
        override fun setStrictness(level: Int) = speakerTracker.setStrictness(level)
        override fun setPeopleCount(count: Int) { speakerTracker.maxPeople = count }
        override fun resetSpeakers() { speakerTracker.reset(); readSelfPrint()?.let(speakerTracker::seedSelf); seedKnownVoices() }
        override fun rememberSpeaker(speakerId: Int, name: String): Int {
            val context = this@AsrInferenceService
            val id = if (KnownVoices.isKnown(speakerId)) speakerId else KnownVoices.nextId(context)
            val print = speakerTracker.remember(speakerId, id) ?: return -1
            KnownVoices.save(context, id, name, print)
            return id
        }
        override fun forgetSpeaker(knownId: Int) { speakerTracker.forget(knownId); KnownVoices.remove(this@AsrInferenceService, knownId) }
        override fun markSelf(speakerId: Int) { speakerTracker.markSelf(speakerId)?.let(::writeSelfPrint) }
        override fun forgetSelf() { speakerTracker.forgetSelf(); selfPrintFile().delete() }
    }
    /**
     * 系统缺内存时按阶梯提前释放：先卸 SenseVoice 第二遍，内存很紧或进程进了后台列表再全部卸掉。
     * 正在说话或字幕模式开着时一律不动。
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        synchronized(lock) {
            // 系统回收内存撞上正在听写时原代码直接返回不卸模型；记一行证明撞过、没真卸。
            android.util.Log.i("CyIME-AsrTiming", DictationDiagnostics.dictationInterruptLine(
                DictationInterruptKind.MEMORY_RECLAIM,
                "detail=trim_memory level=$level active=${if (sessions.isIdle) 0 else 1} " +
                    "caption=${if (captionOwner != null) 1 else 0}"))
            if (captionOwner != null || !sessions.isIdle) return
            val all = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
            val refiner = !all && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
            // 写明卸了什么：以前只记级别，看日志分不清模型是不是被这一下卸掉的。
            FileLogger.w("AsrInferenceService", "trim level=$level release=${if (all) "all" else if (refiner) "second pass" else "none"}")
            if (refiner) sessions.releaseRefinementIfIdle()
            if (all) releaseIdleModels()
        }
    }

    /** 调用方持有 [lock]，且已确认没在说话、字幕没开。 */
    private fun releaseIdleModels() {
        cancelIdleRelease()
        sessions.release(onlyIfIdle = true)
        releaseSpeakerModel()
    }

    override fun onBind(intent: Intent): IBinder = if (intent.action == ACTION_CAPTION) captionBinder else binder
    override fun onDestroy() {
        if (!sessions.isIdle) android.util.Log.i("CyIME-AsrTiming", DictationDiagnostics.dictationInterruptLine(
            DictationInterruptKind.MEMORY_RECLAIM, "detail=service_destroy active=1"))
        generation.incrementAndGet()
        captionGeneration.incrementAndGet()
        arbiter.clear()
        cancelIdleRelease()
        sessions.release()
        releaseSpeakerModel()
        residencyCallbacks.kill()
        super.onDestroy()
    }
}

/** 已经换成用户能看懂的话的启动失败（见 [com.kingzcheung.xime.speech.SpeechStartProblems]）。 */
private class SpeechStartProblem(message: String) : IllegalStateException(message)

/** 这次要用的模型：不支持这门语言、没下载完时直接说清，并指向语音设置。 */
internal fun startSelection(manager: AsrModelManager, modelId: String, language: InputLanguage?): AsrModelManager.Selection {
    val chosen = try { manager.selection(modelId, language) } catch (e: IllegalArgumentException) {
        throw SpeechStartProblem(language?.let { com.kingzcheung.xime.speech.SpeechStartProblems.languageUnsupported(it.displayName) }
            ?: com.kingzcheung.xime.speech.SpeechStartProblems.loadFailed(e.message))
    }
    if (!chosen.ready) throw SpeechStartProblem(com.kingzcheung.xime.speech.SpeechStartProblems.modelMissing(language?.displayName))
    return chosen
}

/**
 * 按麦克风时真正装进内存的模型：[startSelection] 再按整句定稿换定稿模型。录音开始和「图标变色」的查询共用这一条，
 * 两边算出的 key 才对得上。第二项是这次是否整句定稿。
 */
internal fun dictationSelection(
    manager: AsrModelManager, modelId: String, language: InputLanguage?, wholeSentenceOn: Boolean, finalizer: String,
): Pair<AsrModelManager.Selection, Boolean> {
    val chosen = startSelection(manager, modelId, language)
    // 整句定稿用于中文、英文、日语（规则见 SpeechModelSelection.wholeSentenceApplies，设置页同一条）：
    // 日语只有 SenseVoice 单独用时走这条（日语 Zipformer 是滚动预览，不走），它自带的标点才留得住；
    // X-ASR 只挂中英（wholeSentenceFinalizer 里另有守卫），日语不会挂上 X-ASR。
    val wholeLanguage = chosen.recognitionLanguage == "zh" ||
        language == InputLanguage.ENGLISH || language == InputLanguage.JAPANESE
    val wholeSentence = wholeSentenceOn &&
        SpeechModelSelection.wholeSentenceApplies(chosen.mode, wholeLanguage)
    return (if (wholeSentence) manager.wholeSentenceFinalizer(chosen, finalizer, language) else chosen) to wholeSentence
}

internal fun startFailureMessage(error: Exception): String =
    if (error is SpeechStartProblem) error.message.orEmpty() else com.kingzcheung.xime.speech.SpeechStartProblems.loadFailed(error.message)
