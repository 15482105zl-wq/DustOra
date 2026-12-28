package com.kingzcheung.xime.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.widget.Toast
import com.kingzcheung.xime.speech.AsrBackendFactory
import com.kingzcheung.xime.speech.DictationDiagnostics
import com.kingzcheung.xime.speech.DictationEndReason
import com.kingzcheung.xime.speech.RecognitionState
import com.kingzcheung.xime.speech.SpeechRecognitionManager
import com.kingzcheung.xime.speech.SpeechSegment
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.util.FileLogger

class VoiceRecognitionHandler(
    private val context: Context,
    private val onStateChanged: (InputUIState) -> Unit,
    private val getState: () -> InputUIState,
    private val getInputConnection: () -> InputConnection?,
    /**
     * 一次语音会话收尾完成。第一个参数 true 表示识别正常完成（最终结果或超时兜底的部分结果已处理），
     * false 表示识别出错或会话被丢弃；第二个参数表示这次会话实际提交了非空白文字。
     * 宿主挂在收尾后的滑右“发送或换行”只在两个都为 true 时执行：识别成功但没出字（最终结果为空/纯空白）
     * 和识别出错一样不发送，但两者仍分开报，宿主不必把没出字当失败处理。
     */
    private val onVoiceComplete: (Boolean, Boolean) -> Unit = { _, _ -> },
    /** 录音停止即恢复工具栏；最终文本仍允许后台收尾。 */
    private val onRecordingStopped: () -> Unit = {},
    private val onAmplitudeChanged: (Float) -> Unit = {},
    private val onSpectrumChanged: (FloatArray) -> Unit = {},
    /** 语音向输入框写入 composing 文本时回调（标记 composing 区域存在，供 endComposingInputBox 判断）。 */
    private val onComposingWritten: () -> Unit = {},
    /** manager 工厂，供测试注入 mock。 */
    private val managerFactory: (Context) -> SpeechRecognitionManager = { SpeechRecognitionManager(it) },
    /** 超时调度器，供测试注入并手动推进。 */
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    /**
     * 「繁体输出」开着（或当前是注音）时返回简转繁函数（和打字同一张 OpenCC 表），否则 null：
     * 中文语音的预览、上屏都按它出正体。每次出字时取，设置中途改了下一句起生效。
     */
    private val traditionalConverter: () -> ((String) -> String)? = { null },
    /**
     * 每次开始说话、取输入框之前调用：宿主借此定下这次写进哪个框（键盘自己的翻译栏、剪贴板搜索等，见 [VoiceTarget]），
     * 说完前不换。
     */
    private val onSessionStart: () -> Unit = {},
    /** 单调时钟（毫秒），供收尾预算扣减与测试推进。 */
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    /**
     * 一段识别文字定稿上屏（工具栏听写的每一句、按住说话的整句）：宿主借此开始
     * 说完即发的倒计时、语音纠错自动记忆的盯守。临时预览不算，不回调。
     */
    private val onVoiceTextCommitted: (String) -> Unit = {},
    /** 新的临时结果到了（用户接着说话）：宿主借此取消说完即发的倒计时。 */
    private val onVoicePartialActivity: () -> Unit = {},
    /** 过滤旁人声音连续两段没认出本人：说话面板提示点按关闭本次过滤。 */
    private val onSpeakerFilterRejected: () -> Unit = {},
) {
    companion object {
        private const val TAG = "VoiceRecognition"

        /**
         * 松手后等待 ASR 引擎最终结果的超时。引擎 stop 后处理尾点通常 1~2s；
         * 超时仍未收到则回退提交已收到的部分结果。
         */
        private const val FINISH_TIMEOUT_MS = 3000L
    }

    private lateinit var speechRecognitionManager: SpeechRecognitionManager

    var textBeforeVoiceInput = ""
    var textLengthBeforeVoiceInput = 0

    /** 用户点说话面板提示关闭过滤：本次按住不再过滤。 */
    fun disableSpeakerFilterForSession() {
        diagFilterBypass = true
        if (::speechRecognitionManager.isInitialized) speechRecognitionManager.disableSpeakerFilterForSession()
    }

    fun initialize() {
        FileLogger.i(TAG, "Initializing speech recognition system")

        speechRecognitionManager = managerFactory(context)
        speechRecognitionManager.segmentedTextCallback = { parts, partial ->
            val raw = parts.joinToString(" ") { it.text }
            if (partial) handlePartialResult(raw, parts) else receiveFinal(raw, parts)
        }
        speechRecognitionManager.noticeCallback = { showVoiceNotice(it) }
        speechRecognitionManager.speakerFilterRejectedCallback = { onSpeakerFilterRejected() }

        speechRecognitionManager.setCallbacks(
            onResult = { text ->
                receiveFinal(text, null)
            },
            onPartialResult = { text ->
                handlePartialResult(text)
            },
            onStateChange = { state ->
                handleSpeechStateChange(state)
            },
            onError = { error, userVisible ->
                handleSpeechError(error, userVisible)
            },
            onAmplitude = { amplitude ->
                handleAmplitudeUpdate(amplitude)
            },
            onSpectrum = { spectrum ->
                handleSpectrumUpdate(spectrum)
            }
        )

        val providerName = resolveProviderName()

        onStateChanged(getState().copy(voicePluginName = providerName))
        FileLogger.i(TAG, "STT provider: $providerName")
        // 本地模型不随键盘预热：首次点麦克风时才按需加载（数百 MB），“保持引擎常驻”只保留用过的模型。
    }

    private val delayedPreStartRunnable = Runnable {
        val language = getState().voiceKeyboardLanguages.recognitionLanguage
        if (::speechRecognitionManager.isInitialized && language != InputLanguage.UNSPECIFIED) {
            speechRecognitionManager.startPreStart()
        }
    }

    fun startDelayedPreStart(delayMs: Long = 150) {
        mainHandler.removeCallbacks(delayedPreStartRunnable)
        mainHandler.postDelayed(delayedPreStartRunnable, delayMs)
    }

    fun cancelPreStart() {
        mainHandler.removeCallbacks(delayedPreStartRunnable)
        if (::speechRecognitionManager.isInitialized) {
            speechRecognitionManager.cancelPreStart()
        }
    }

    fun startRecognition() {
        if (!::speechRecognitionManager.isInitialized) {
            Log.e(TAG, "speechRecognitionManager not initialized")
            onStateChanged(getState().copy(
                isVoiceMode = false,
                voiceSticky = false,
                voiceRecognitionState = RecognitionState.ERROR
            ))
            return
        }

        val languages = getState().voiceKeyboardLanguages
        val language = languages.recognitionLanguage
        // 语音参考的用户词：过时了就在后台重写，下一次加载识别模型时用上（VoiceUserWords）。
        VoiceUserWords.refreshIfStale(context)
        if (inputLanguage != null && inputLanguage != language) endInputSession()
        // 上一次会话若还在收尾等待中（快速再次开始），直接废弃收尾状态。那份最终结果会随新会话作废，先把已显示的字上屏，
        // 免得它留在组字区里被这一次的临时结果盖掉（2026-11-16 用户：重按会盖掉前一次）。
        if (finishing && !sessionAbandoned) commitPendingOnRelease()
        finishing = false
        finishDeadlineMs = 0L
        mainHandler.removeCallbacks(finishTimeoutRunnable)
        suppressDuplicateFinal = false
        sessionAbandoned = false
        // 先定下这次写进哪个框，下面的光标前文字按它取。
        onSessionStart()
        inputSession = getState().inputSessionId
        inputLanguages = languages
        wholeSentenceOfSession = null
        requestedRecordingLanguage = language
        toolbarSession = getState().voiceSticky
        toolbarText.reset()
        toolbarSentencePrefix = null
        lastToolbarFinal = ""
        lastPartialText = ""
        sessionCommittedText = false
        recentDictation = ""
        dictationCaret = null

        textBeforeVoiceInput = getInputConnection()?.getTextBeforeCursor(1000, 0)?.toString() ?: ""
        textLengthBeforeVoiceInput = textBeforeVoiceInput.length
        voiceStartCursor = cursorOf(getInputConnection())
        lastKnownHostCaret = voiceStartCursor
        val providerName = resolveProviderName()
        onStateChanged(getState().copy(voicePluginName = providerName))

        // 转换表第一次用要从文件加载：开始说话时在后台先载好，第一个临时结果不在主线程等。
        if (!traditionalWarmed && language == InputLanguage.CHINESE) traditionalConverter()?.let { convert ->
            traditionalWarmed = true
            Thread({ convert("语音") }, "voice-traditional-warm").start()
        }

        // 上一次会话还没记结束行就又开始（快速重按）：先给上一次记一行（原因用已定的，如松手收尾中），不丢。
        logDictationEnd(diagPendingReason)
        diagActive = true
        diagStartMs = clockMs()
        diagLastVoicedMs = -1L
        diagFilter = SettingsPreferences.isSttSpeakerFilter(context)
        diagFilterBypass = false
        diagSendAfter = SettingsPreferences.isSttAutoSend(context)
        diagPendingReason = DictationEndReason.OTHER
        diagScheme = null
        diagPauseParams = null

        speechRecognitionManager.startRecognition(language)
    }

    private var traditionalWarmed = false
    /** 繁体输出时把语音纠错词表也转成正体：表里原来用简体写的条目照样配得上转换后的文字。 */
    private var traditionalRules: Pair<String, String> = "" to ""

    fun stopRecognition() {
        if (::speechRecognitionManager.isInitialized) {
            // 会话已丢弃（换了输入框等）：结果不会再上屏，模型加载中存着的录音也不必再认
            if (sessionAbandoned) speechRecognitionManager.cancelRecognition()
            else speechRecognitionManager.stopRecognition()
        }
        // handleFinalResult is now called from within handleSpeechResult
        // when the final stopRecognition result arrives
    }

    /** Independent of UI flags: pre-start/model loading can own resources before voice UI appears. */
    fun endInputSession() {
        abandonSession()
        cancelPreStart()
        if (::speechRecognitionManager.isInitialized) speechRecognitionManager.cancelRecognition()
    }

    fun release() {
        abandonSession(DictationEndReason.ENGINE_RELEASED)
        cancelPreStart()
        if (::speechRecognitionManager.isInitialized) {
            speechRecognitionManager.release()
        }
    }

    fun isInitialized(): Boolean = ::speechRecognitionManager.isInitialized

    private fun resolveProviderName(): String {
        // 本地识别是唯一后端：显示本地引擎名
        val localName = AsrBackendFactory.getLocalName()
        if (localName != null) return localName
        return "未配置"
    }

    private var inputSession: Long? = null
    private var inputLanguages: VoiceKeyboardLanguages? = null
    private var requestedRecordingLanguage: InputLanguage? = null
    /** 语音连续失败次数（豆包式自动下载，2026-12-10 精简改版第三轮）：成功一次清零，满 3 次触发检查。 */
    private var consecutiveVoiceFailures = 0
    private val inputLanguage: InputLanguage? get() = inputLanguages?.recognitionLanguage
    // Keep Chinese dictated-punctuation editing across its English keyboard side.
    // This text convention must never select or constrain the acoustic recognizer.
    private val normalizationLanguage: InputLanguage? get() = inputLanguages?.let {
        if (it.nativeLanguage == InputLanguage.CHINESE) InputLanguage.CHINESE else it.recognitionLanguage
    }

    /** English/native keyboard switches are editing actions within the same voice session. */
    fun onInputLanguageChanged() {
        if (inputLanguages == null || sessionAbandoned) cancelPreStart()
        else if (acceptsInputSession() && !finishing) {
            val next = getState().voiceKeyboardLanguages
            if (requestedRecordingLanguage != next.language && ::speechRecognitionManager.isInitialized) {
                speechRecognitionManager.switchRecognitionLanguage(next.recognitionLanguage)
                requestedRecordingLanguage = next.recognitionLanguage
            }
        }
    }

    private fun acceptsInputSession(): Boolean {
        val state = getState()
        if ((inputSession == null || inputSession == state.inputSessionId) &&
            (inputLanguages?.accepts(state.voiceKeyboardLanguages) != false)) return true
        // restartInput 也可能不经 onFinishInput；不允许旧录音继续作用于新会话。
        if (!sessionAbandoned) {
            abandonSession()
            cancelPreStart()
            if (::speechRecognitionManager.isInitialized) speechRecognitionManager.cancelRecognition()
            completeVoice(false, sessionCommittedText)
        }
        return false
    }

    private var toolbarSession = false
    private val toolbarText = StreamingVoiceText()
    private var lastToolbarFinal = ""
    private var toolbarSentencePrefix: String? = null
    private var lastPartialText = ""
    /** 这次会话实际提交过非空白文字（最终结果、超时兜底的部分结果）；临时预览不算。 */
    private var sessionCommittedText = false
    private var lastAmplitudeUpdate = 0L
    private var smoothedAmplitude = 0f
    private var smoothedSpectrum = FloatArray(16)
    // 抬起时已提交当前识别文本后，置真以忽略随后可能迟到的重复最终结果
    private var suppressDuplicateFinal = false
    // 松手收尾中：已停止送音，等待引擎吐出最终结果（超时由 finishTimeoutRunnable 兜底）
    @Volatile
    private var finishing = false
    // 输入法窗口隐藏等场景：丢弃本会话，迟到结果不得写入任何输入框
    private var sessionAbandoned = false
    /**
     * 这次会话走不走整句定稿：每个会话只问一次。说话中每出一次预览都要规整一次文字，整句定稿关着时要查调度表、
     * 逐个看模型文件在不在（[SettingsPreferences.isSttWholeSentence]），不能每次预览都查。下次开始说话时重新问。
     */
    private var wholeSentenceOfSession: Boolean? = null
    private var errorToast: Toast? = null

    private val finishTimeoutRunnable = Runnable { onFinishTimeout() }

    private var finishDeadlineMs: Long = 0L
    private var lastKnownHostCaret: Int? = null

    // ---- 听写诊断日志（只记数字/枚举，不记文字）----
    // 一次会话只记一行 scope=session；段级（停顿/时长上限）在 :asr 的 LocalSpeechSession 另记。
    private var diagActive = false
    private var diagStartMs = 0L
    private var diagLastVoicedMs = -1L
    private var diagFilter = false
    private var diagFilterBypass = false
    private var diagSendAfter = false
    private var diagPendingReason = DictationEndReason.OTHER
    private var diagScheme: String? = null
    private var diagPauseParams: String? = null

    /** 后端 start 后才有方案/停顿参数快照，趁会话还活着抓一份，免得释放后读不到。 */
    private fun captureDiagBackend() {
        if (!::speechRecognitionManager.isInitialized) return
        if (diagScheme == null) diagScheme = speechRecognitionManager.diagnosticScheme()
        if (diagPauseParams == null) diagPauseParams = speechRecognitionManager.diagnosticPauseParams()
    }

    private fun logDictationEnd(reason: DictationEndReason) {
        if (!diagActive) return
        diagActive = false
        captureDiagBackend()
        val now = clockMs()
        val line = DictationDiagnostics.dictationEndLine(
            scope = "session",
            reason = reason,
            durationMs = (now - diagStartMs).coerceAtLeast(0L),
            // 最后一段人声按振幅阈值估（VoiceAutoSend.SPEAKING_AMPLITUDE 同档）；没测到记 -1。
            lastVoicedAgoMs = if (diagLastVoicedMs < 0L) -1L else (now - diagLastVoicedMs).coerceAtLeast(0L),
            pauseParams = diagPauseParams,
            filter = diagFilter,
            filterBypass = diagFilterBypass,
            sendAfter = diagSendAfter,
            scheme = diagScheme,
        )
        Log.i("CyIME-AsrTiming", line)
        FileLogger.i(TAG, line)
    }

    /** 会话收尾统一出口：先记诊断行（只记一次），再照旧通知宿主。 */
    private fun completeVoice(recognized: Boolean, hasText: Boolean,
                              reason: DictationEndReason = diagPendingReason) {
        logDictationEnd(reason)
        onVoiceComplete(recognized, hasText)
    }

    /** 输入法隐藏/切换输入框时调用：丢弃当前会话的未识别文本，忽略迟到的最终结果 */
    fun abandonPendingOnManualInput() { if (finishing) abandonSession() }

    fun abandonSession(reason: DictationEndReason = DictationEndReason.OTHER) {
        logDictationEnd(reason)
        sessionAbandoned = true
        toolbarText.reset()
        toolbarSentencePrefix = null
        finishing = false
        finishDeadlineMs = 0L
        mainHandler.removeCallbacks(finishTimeoutRunnable)
        lastPartialText = ""
    }

    /** 无痕状态/密码框/剪贴板搜索激活时调用：在线校正已删，无在途请求可取消，本地识别不受影响。 */
    fun onIncognitoChanged(active: Boolean) {
        // 无操作：本地识别与定稿不走在线校正。
    }

    /**
     * 宿主报告光标或选区变化：收尾等待期间，若用户主动移动了光标、选中了文字或脱离了原预览组合区，
     * 立即放弃写入，绝不调用 deleteSurroundingText 误删或覆盖用户文字。
     */
    fun onEditorSelectionChanged(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        if (sessionAbandoned || toolbarSession || TerminalEditor.active) return
        if (!finishing) {
            if (inputSession != null && newSelStart == newSelEnd && newSelStart >= 0) {
                lastKnownHostCaret = newSelStart
            }
            return
        }
        if (newSelStart < 0 || newSelEnd < 0) return
        if (newSelStart != newSelEnd) {
            cancelPendingWriteOnSelectionChange()
            return
        }
        if (lastPartialText.isNotEmpty()) {
            val validComposingEcho = candidatesStart >= 0 &&
                candidatesEnd >= candidatesStart &&
                newSelStart == candidatesEnd &&
                (candidatesEnd - candidatesStart) == lastPartialText.length &&
                (voiceStartCursor == null || candidatesStart == voiceStartCursor)
            if (!validComposingEcho) {
                cancelPendingWriteOnSelectionChange()
            }
            return
        }
        val expectedCaret = lastKnownHostCaret ?: voiceStartCursor
        if ((expectedCaret != null && newSelStart != expectedCaret) ||
            (oldSelStart >= 0 && oldSelStart == oldSelEnd && newSelStart != oldSelStart)
        ) {
            cancelPendingWriteOnSelectionChange()
        }
    }

    private fun cancelPendingWriteOnSelectionChange() {
        val wasWaiting = finishing
        abandonSession()
        if (wasWaiting) completeVoice(false, sessionCommittedText)
    }

    /** 说话开始时的光标位置（读不到为 null），上滑取消时用来算这次写进了多少字。 */
    private var voiceStartCursor: Int? = null

    private fun cursorOf(ic: InputConnection?): Int? = ic?.getExtractedText(ExtractedTextRequest(), 0)
        ?.takeIf { it.startOffset >= 0 && it.selectionEnd >= 0 }?.let { it.startOffset + it.selectionEnd }

    /**
     * 按住空格说话上滑取消：工具栏语音是边说边上屏的，把这次写进输入框的字删掉；组合区里的临时结果清掉；
     * 之后迟到的结果一律丢弃。手指一直按在空格上，这期间用户改不了输入框，新写的字都紧挨在光标前。
     */
    fun discardSession() {
        val ic = getInputConnection()
        // 终端里字已经发出去，不能再发退格去删。
        if (ic != null && !TerminalEditor.active) {
            ic.beginBatchEdit()
            try {
                if (toolbarSession) spokenLength(ic).takeIf { it > 0 }?.let { ic.deleteSurroundingText(it, 0) }
                else if (lastPartialText.isNotEmpty()) { ic.setComposingText("", 1); ic.finishComposingText() }
            } finally { ic.endBatchEdit() }
        }
        abandonSession()
    }

    /** 这次说话写进输入框的字数；核对不上就返回 0，宁可留下字也不误删说话前的内容。 */
    private fun spokenLength(ic: InputConnection): Int {
        val before = textBeforeVoiceInput
        val start = voiceStartCursor
        val now = cursorOf(ic)
        if (start != null && now != null) {
            val spoken = now - start
            if (spoken <= 0) return 0
            // 删掉这段后光标前必须正好接回说话前的字。
            val tail = before.takeLast(32)
            val seen = ic.getTextBeforeCursor(spoken + tail.length, 0)?.toString() ?: return 0
            return if (seen.length == spoken + tail.length && seen.startsWith(tail)) spoken else 0
        }
        // 读不到光标位置：说话前光标前的字没读满（已到开头）时，现在光标前 = 原来的字 + 这次说的字。
        if (before.length >= 1000) return 0
        val seen = ic.getTextBeforeCursor(before.length + 4000, 0)?.toString() ?: return 0
        return if (seen.startsWith(before)) seen.length - before.length else 0
    }

    // 语音按钮长按抬起时调用：立即提交当前已识别的文本（不依赖可能被断连竞态吞掉的异步最终结果）
    fun commitPendingOnRelease() {
        if (!acceptsInputSession()) return
        if (sessionAbandoned || suppressDuplicateFinal) return
        if (toolbarSession) {
            if (lastPartialText.isNotBlank()) {
                getInputConnection()?.let { updateToolbarText(it, applyFillerRemoval(lastPartialText), final = true) }
            }
            toolbarText.reset()
            toolbarSentencePrefix = null
            lastPartialText = ""
            suppressDuplicateFinal = true
            return
        }
        val ic = getInputConnection()
        val partial = lastPartialText
        Log.d(TAG, "commitPendingOnRelease: ic=${ic != null}, suppress=$suppressDuplicateFinal")
        if (ic == null) return
        if (partial.isEmpty()) return
        val finalText = applyFillerRemoval(partial)
        commitFinal(ic, finalText, partial)
        suppressDuplicateFinal = true
        lastPartialText = ""
    }

    /**
     * 松手/点按结束语音的收尾入口：停止送音后等待引擎最终结果，而不是立即提交
     * 部分结果——本地引擎需一点时间处理尾点，立即提交会把未处理完的语音截断。
     * 收到最终结果正常提交；超时（[FINISH_TIMEOUT_MS]）才回退提交部分结果。
     * 完成路径（最终结果/超时/错误）统一经 onVoiceComplete 通知宿主恢复键盘。
     */
    fun finishRecognition() {
        if (!::speechRecognitionManager.isInitialized) return
        if (finishing) return
        diagPendingReason = DictationEndReason.USER_RELEASE
        captureDiagBackend()
        if (sessionAbandoned) {
            speechRecognitionManager.stopRecognition()
            return
        }
        if (!toolbarSession && lastPartialText.isEmpty() && !speechRecognitionManager.enginePreparing()) {
            // 无已识别文本且引擎已就绪（没说话/极短语音）：无内容可等，直接结束。
            // 引擎还在加载（空闲释放后第一次按住）时不能走这里：录音在排队，
            // 直接结束会把整句作废，必须走下面等最终结果的收尾。
            speechRecognitionManager.stopRecognition()
            completeVoice(true, sessionCommittedText)
            return
        }
        finishing = true
        // 收尾期间保持"正在识别..."显示：引擎 stop 过程中的 IDLE 状态由
        // handleSpeechStateChange 过滤，直到最终结果/超时才结束
        onStateChanged(getState().copy(voiceRecognitionState = RecognitionState.PROCESSING))
        val finishBudgetMs = speechRecognitionManager.finishTimeoutMs + 500
        finishDeadlineMs = clockMs() + finishBudgetMs
        mainHandler.removeCallbacks(finishTimeoutRunnable)
        mainHandler.postDelayed(finishTimeoutRunnable, finishBudgetMs)
        speechRecognitionManager.stopRecognition()
        if (toolbarSession) onRecordingStopped()
    }

    private fun onFinishTimeout() {
        if (!acceptsInputSession()) return
        if (!finishing) return
        finishing = false
        finishDeadlineMs = 0L
        mainHandler.removeCallbacks(finishTimeoutRunnable)
        Log.d(TAG, "finish timeout: committing partial result as fallback")
        // 超时未收到最终结果：提交已收到的部分结果兜底（会话已丢弃时内部直接跳过）
        // A transport timeout is not an empty recognition result. Preserve the visible
        // partial; the recognizer language was already validated at session start.
        // commitPendingOnRelease also rejects late finals after this fallback.
        commitPendingOnRelease()
        // 松手后等最终结果超时兜底：诊断原因记 send_after_speech_wait，与正常松手区分。
        completeVoice(true, sessionCommittedText, DictationEndReason.SEND_AFTER_SPEECH_WAIT)
    }

    private fun receiveFinal(text: String, parts: List<SpeechSegment>?) {
        if (!acceptsInputSession() || sessionAbandoned) return
        // 收到一次有效的最终结果，连续失败计数清零（自动下载的另一半）。
        if (text.isNotBlank()) consecutiveVoiceFailures = 0
        handleSpeechResult(text, parts)
    }

    private fun handleSpeechResult(text: String, parts: List<SpeechSegment>? = null) {
        if (!acceptsInputSession()) return

        if (toolbarSession && (sessionAbandoned || suppressDuplicateFinal)) return
        val wasFinishing = finishing
        if (finishing) {
            // 收尾中收到最终结果：取消超时兜底，正常提交完整结果
            finishing = false
            mainHandler.removeCallbacks(finishTimeoutRunnable)
        }

        if (sessionAbandoned) {
            sessionAbandoned = false
            lastPartialText = ""
            completeVoice(false, sessionCommittedText)
            return
        }

        if (suppressDuplicateFinal) {
            // 抬起时已提交，忽略迟到的重复最终结果
            suppressDuplicateFinal = false
            lastPartialText = ""
            completeVoice(true, sessionCommittedText)
            return
        }

        val cleanText = normalizeResult(text, parts, isFinal = true)
        // 引擎把出错写成最终结果文字（"错误:..."）：不算识别成功，宿主挂在收尾后的发送动作不执行。
        val isErrorText = text.trimStart().startsWith("错误:") || text.trimStart().startsWith("错误：")
        if (toolbarSession) {
            // 部分引擎 stop 时重发上一句 final；没有新 partial 时只保留一次。
            if (cleanText.isNotEmpty() && !isErrorText &&
                !(wasFinishing && lastPartialText.isEmpty() && cleanText == lastToolbarFinal)) {
                getInputConnection()?.let { updateToolbarText(it, cleanText, final = true) }
                lastToolbarFinal = cleanText
            } else if (cleanText.isEmpty() && lastPartialText.isNotEmpty() && !SettingsPreferences.isSttUseLocal(context)) {
                // 在线引擎最后给空结果、把已显示的临时结果定稿留下：以实际提交的文字为准，算出了字。
                getInputConnection()?.let { updateToolbarText(it, applyFillerRemoval(lastPartialText), final = true) }
            }
            if (cleanText.isEmpty() && SettingsPreferences.isSttUseLocal(context)) {
                getInputConnection()?.let { toolbarText.update(it, "") }
            }
            toolbarText.reset()
            toolbarSentencePrefix = null
            lastPartialText = ""
            if (wasFinishing) {
                suppressDuplicateFinal = true
                completeVoice(!isErrorText, sessionCommittedText,
                    if (isErrorText) DictationEndReason.ENGINE_ERROR else diagPendingReason)
            }
            return
        }
        val ic = getInputConnection()
        if (ic != null && cleanText.isEmpty() && SettingsPreferences.isSttUseLocal(context)) {
            ic.setComposingText("", 1); ic.finishComposingText()
        }
        if (ic != null && cleanText.isNotEmpty() && !isErrorText) {
            // 终端里临时结果没写进去（见 handlePartialResult），整句按新文字上屏。
            commitFinal(ic, cleanText, if (TerminalEditor.active) "" else lastPartialText)
        }
        lastPartialText = ""

        if (!wasFinishing) {
            // 用户尚未松手就收到 final：流式在线插件按句回调属正常行为，该句已上屏，
            // 会话继续，等松手才结束。绝不能触发 onVoiceComplete——它会把
            // isVoiceMode/voiceRecordingStarted 清零，松手时容器的停止条件
            // （isVoiceMode || isRecording）全部失效，录音线程会一直在后台运行。
            return
        }
        completeVoice(!isErrorText, sessionCommittedText,
                    if (isErrorText) DictationEndReason.ENGINE_ERROR else diagPendingReason)
    }
    
    // 增量语音模式：先结束 composing，再只提交增量，避免重复与整段重写。
    private fun commitFinal(ic: InputConnection, finalText: String, partial: String) {
        if (finalText.isNotBlank()) sessionCommittedText = true
        val committed = finalText
        com.kingzcheung.xime.stats.TypingStats.onCommit(finalText, isPaste = false,
            source = com.kingzcheung.xime.stats.TypingStatsData.Source.VOICE)
        ic.finishComposingText()
        if (partial.isNotEmpty() && finalText.startsWith(partial)) {
            val remainder = finalText.substring(partial.length)
            if (remainder.isNotEmpty()) {
                ic.commitText(remainder, 1)
            } else {
                Log.d(TAG, "commitFinal: remainder empty, only finished composing")
            }
        } else {
            // 最终结果与部分结果不一致：删除已上屏的部分，再提交完整结果
            if (partial.isNotEmpty()) {
                ic.deleteSurroundingText(partial.length, 0)
            }
            ic.commitText(finalText, 1)
        }
        if (committed.isNotBlank()) onVoiceTextCommitted(committed)
    }
    
    // 引擎逐句返回时，只在下一句真正开始后插入一个分隔空格；句尾不留空格。
    private fun updateToolbarText(ic: InputConnection, text: String, final: Boolean = false) {
        // 临时预览不算出了字：最终结果为空时预览会被清掉，那时滑右不能发送。只有定稿提交才记。
        if (final && text.isNotBlank()) sessionCommittedText = true
        if (toolbarSentencePrefix == null) {
            val preceding = if (lastToolbarFinal.isNotEmpty())
                ic.getTextBeforeCursor(lastToolbarFinal.length, 0)?.toString() else null
            // 长停顿不再自动换行（boss 2026-12-14）：下一句接着写，只按「停顿处加空格」决定加不加空格。
            toolbarSentencePrefix = if (preceding == lastToolbarFinal && !preceding.isNullOrEmpty() &&
                // 「停顿处加空格」关掉时，挨着中文的两句之间也不加空格（英文两句之间照加）。
                (SettingsPreferences.isSttPauseSpace(context) || !isCjkText(preceding.last()) && text.firstOrNull()?.let(::isCjkText) != true)) " " else ""
        }
        toolbarText.update(ic, toolbarSentencePrefix.orEmpty() + text)
        recentDictation = toolbarSentencePrefix.orEmpty() + text
        dictationCaret = toolbarText.writeEnd
        if (final && text.isNotBlank()) onVoiceTextCommitted(text)
    }

    /** 工具栏听写最近写进输入框的字和写完后的光标位置：宿主重启输入框后靠它们回到原处接着写。 */
    private var recentDictation = ""
    private var dictationCaret: Int? = null

    /**
     * 宿主在听写中重启了同一个输入框（B 站评论框写满一行时重设文字，光标被放回开头；11-06 用户：说着说着
     * 自己停了、光标飘到最前面）：核对听写写过的字还在原处，就把光标放回去、接上新的输入会话，听写继续。
     * [hostCarets] 是重启前宿主最近报来的光标（新的在前）。核对不上返回 false，由调用方照旧结束听写。
     */
    fun continueAfterHostRestart(hostCarets: List<Int>): Boolean {
        if (!::speechRecognitionManager.isInitialized || inputSession == null || sessionAbandoned || finishing ||
            suppressDuplicateFinal || TerminalEditor.active) return false
        val ic = getInputConnection() ?: return false
        // 按住说话的临时结果在组合区里：重启时框架把它定成了正文，要重新标回组合区，否则下一次临时结果会重复写一遍。
        val composing = !toolbarSession && lastPartialText.isNotEmpty()
        val tail = if (composing) lastPartialText else recentDictation.takeIf { it.isNotBlank() }?.takeLast(8).orEmpty()
        val candidates = listOfNotNull(dictationCaret.takeIf { toolbarSession }) + hostCarets
        val at = ic.restoreDictationPosition(candidates, tail, composing) ?: return false
        if (composing) onComposingWritten()
        FileLogger.w(TAG, "host restarted the field during dictation: resumed at=$at " +
            "toolbar=$toolbarSession composing=$composing")
        inputSession = getState().inputSessionId
        return true
    }

    /**
     * 宿主重启了应用的输入框，可这次听写写的是键盘自己的框（翻译栏），框还开着：听写不受影响，接上新的输入会话。
     * 正在收尾或会话已作废时返回 false，由调用方照旧结束听写。
     */
    fun continueInOwnField(): Boolean {
        if (!::speechRecognitionManager.isInitialized || inputSession == null || sessionAbandoned || finishing ||
            suppressDuplicateFinal) return false
        inputSession = getState().inputSessionId
        return true
    }

    /**
     * 工具栏听写（点麦克风、长按空格锁定）中焦点换了框：已经写出去的字留在原来的框，之后的字写进 [switch] 换到的框。
     * 按住说话、收尾中时不换（手指按着键、字在等最终结果）。
     */
    fun retarget(switch: () -> Boolean) {
        if (!::speechRecognitionManager.isInitialized || inputSession == null || sessionAbandoned || finishing ||
            suppressDuplicateFinal || !toolbarSession) return
        if (!switch()) return
        toolbarText.detach()
        // 宿主重启后接着写、上滑取消要删的字都只认新框里的。
        recentDictation = ""
        dictationCaret = null
        val ic = getInputConnection()
        textBeforeVoiceInput = ic?.getTextBeforeCursor(1000, 0)?.toString() ?: ""
        textLengthBeforeVoiceInput = textBeforeVoiceInput.length
        voiceStartCursor = cursorOf(ic)
        lastKnownHostCaret = voiceStartCursor
        FileLogger.i(TAG, "dictation target changed mid-session")
    }

    private fun normalizeResult(text: String, parts: List<SpeechSegment>?, isFinal: Boolean = false): String {
        val language = normalizationLanguage ?: getState().inputProfile.language
        val segments = parts ?: listOf(SpeechSegment(text, inputLanguage ?: language, false))
        val automatic = SettingsPreferences.isSttAutoPunctuation(context)
        val local = SettingsPreferences.isSttUseLocal(context)
        val localSentences = local && (wholeSentenceOfSession
            ?: SettingsPreferences.isSttWholeSentence(context).also { wholeSentenceOfSession = it })
        val marks = voiceMarks()
        // 预览和定稿走同一条转换，说到一半出的 300 和说完的 325 是同一种写法，不会中文、数字来回跳。
        val arabicNumbers = SettingsPreferences.isSttArabicNumbers(context)
        // 繁体输出：识别器只出简体，中文结果按打字同一张表转成正体；预览和定稿同一条路，不会先简后繁地跳。
        val traditional = if (language == InputLanguage.CHINESE) traditionalConverter() else null
        // 语音纠错放在最后：词表里写的是用户看到的结果(已转好数字、标点和繁体)；预览和定稿同样替换，不会先出错词再跳。
        val corrections = if (SettingsPreferences.isSttCorrections(context))
            VoiceCorrections.of(SettingsPreferences.getSttCorrectionsText(context).let { rules ->
                if (traditional == null || rules.isEmpty()) rules
                else traditionalRules.takeIf { it.first == rules }?.second ?: traditional(rules).also { traditionalRules = rules to it }
            }) else null
        // 定稿时记一笔标点走了哪条路（不记文字本身）：下次有人说没有标点，日志里能看出是识别没出标点还是这里没留。
        if (isFinal) FileLogger.i(TAG, "voice punctuation: auto=$automatic local=$local whole=$localSentences " +
            "segments=${segments.joinToString { "${it.language.id}/server=${it.serverPunctuation}/marks=${it.text.any { c -> c in "，。？！、；,.?!;" }}" }}")
        return segments.mapIndexed { index, part ->
            // 本地整句定稿在中文、英文、日语都带模型标点，「自动加标点」开着就留；
            // 段语言是「未标注语言」时也按中文识别，标点一样留（#415）。
            val keep = voiceKeepMarks(automatic, part.serverPunctuation, localSentences, part.language)
            normalizeVoiceText(part.text, language, keep, if (index == segments.lastIndex) marks else marks.copy(trailing = true),
                arabicNumbers)
        } .let { parts -> joinVoiceSegments(parts) }
            .let { formatVoiceScript(it, SettingsPreferences.isSttPauseSpace(context), traditional) }
            // 口水词去除只在定稿上屏前做，预览照旧出原样；只处理中文（VoiceFillerWords 里判）。
            .let { if (isFinal) applyFillerRemoval(it) else it }
            // 上屏排版在口水词之后、纠错之前：删词留下的双空格/句首小写一并收拾，
            // 预览没有口水词这一步属既有差异；纠错词表写法优先，换出的写法不再排版。
            .let { formatVoiceLayout(it) }
            .let { corrections?.apply(it) ?: it }
    }

    private fun voiceMarks() = VoiceMarks(comma = SettingsPreferences.isSttPunctuationComma(context),
        period = SettingsPreferences.isSttPunctuationPeriod(context), question = SettingsPreferences.isSttPunctuationQuestion(context),
        trailing = SettingsPreferences.isSttPunctuationTrailing(context))

    private fun handlePartialResult(text: String, parts: List<SpeechSegment>? = null) {
        captureDiagBackend()
        if (!acceptsInputSession()) return
        if (sessionAbandoned || suppressDuplicateFinal) return
        val cleanText = normalizeResult(text, parts)
        if (cleanText == lastPartialText) return
        lastPartialText = cleanText
        if (cleanText.isNotBlank()) onVoicePartialActivity()

        val ic = getInputConnection()
        if (ic != null) {
            if (toolbarSession) {
                updateToolbarText(ic, cleanText)
            } else if (!TerminalEditor.active) {
                // 终端收到组合区文字就直接发出去，之后每次改写都会再发一遍：临时结果只显示在键盘上。
                onComposingWritten()
                ic.setComposingText(cleanText, 1)
            }
        }
        onStateChanged(getState().copy(voiceRecognizedText = cleanText))
    }

    private fun handleSpeechStateChange(state: RecognitionState) {
        if (!acceptsInputSession()) return
        Log.d(TAG, "Speech state changed: $state")
        if (toolbarSession && (sessionAbandoned || suppressDuplicateFinal)) return
        if (state == RecognitionState.LISTENING && !toolbarSession) {
            lastPartialText = ""
            suppressDuplicateFinal = false
            sessionAbandoned = false
        }
        // 收尾等待最终结果期间，引擎 stop 产生的 IDLE 不覆盖"正在识别..."显示
        if (finishing && state == RecognitionState.IDLE) {
            // 本地（包括空结果）都会发 final。
            return
        }
        onStateChanged(getState().copy(voiceRecognitionState = state))
    }

    private fun handleSpeechError(error: String, userVisible: Boolean) {
        if (!acceptsInputSession()) return
        // Provider errors may echo the request or recognized text; show the detail only to the user.
        FileLogger.e(TAG, "Speech recognition failed")
        // 连续失败 3 次：模型没下好、WiFi 下，后台自动下载当次语音的模型（豆包式，2026-12-10 精简改版第三轮）。
        consecutiveVoiceFailures++
        maybeAutoDownloadVoiceModel()
        val wasFinishing = finishing
        if (toolbarSession) commitPendingOnRelease()
        finishing = false
        finishDeadlineMs = 0L
        mainHandler.removeCallbacks(finishTimeoutRunnable)
        lastPartialText = ""
        if (!wasFinishing) {
            // 用户尚未松手时引擎报错：UI 经 onVoiceComplete 恢复后松手停止链即失效，
            // 必须在这里显式停止录音（释放麦克风/引擎连接）；置抑制标志丢弃错误后
            // 可能迟到的部分结果，避免键盘恢复后文字继续往外蹦。
            suppressDuplicateFinal = true
            if (::speechRecognitionManager.isInitialized) {
                speechRecognitionManager.stopRecognition()
            }
        }
        if (userVisible && error.isNotBlank()) {
            errorToast?.cancel()
            errorToast = Toast.makeText(context, error, Toast.LENGTH_LONG)
            errorToast?.show()
        }
        completeVoice(false, sessionCommittedText, DictationEndReason.ENGINE_ERROR)
        if (userVisible && error.isNotBlank()) showVoiceNotice(error)
    }

    /** 语音连续失败满 3 次：当次语言的模型还没下好、且在 WiFi 下，后台自动下载（豆包式）。模型已下好、没 WiFi、语言未定时什么都不做；触发后计数清零，下 3 次失败再检查。 */
    private fun maybeAutoDownloadVoiceModel() {
        if (consecutiveVoiceFailures < 3) return
        consecutiveVoiceFailures = 0
        val language = requestedRecordingLanguage ?: getState().voiceKeyboardLanguages.recognitionLanguage
        if (language == InputLanguage.UNSPECIFIED) return
        val modelId = runCatching {
            com.kingzcheung.xime.speech.AsrModelManager(context).getSelectedModelId(language)
        }.getOrNull() ?: return
        val model = com.kingzcheung.xime.model.ModelManager.getModel(modelId) ?: return
        if (com.kingzcheung.xime.model.ModelManager.isModelDownloaded(context, model)) return
        if (!isWifiConnected()) return
        FileLogger.i(TAG, "Voice failed 3 times, auto-downloading model $modelId on WiFi")
        com.kingzcheung.xime.model.ModelManager.downloadModelInBackground(context, model)
    }

    private fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return false
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return false
        return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
    }

    private val clearVoiceNotice = Runnable { onStateChanged(getState().copy(voiceNotice = null)) }

    /** 键盘上的一行提示：有的手机（如 vivo）会拦下输入法的 Toast，语音出错不能悄无声息。 */
    fun showVoiceNotice(message: String) {
        mainHandler.removeCallbacks(clearVoiceNotice)
        onStateChanged(getState().copy(voiceNotice = message))
        // 带「点这里去设置」的多留一会儿，来得及点（11-25）。
        mainHandler.postDelayed(clearVoiceNotice,
            if (com.kingzcheung.xime.speech.SpeechStartProblems.opensSettings(message)) 10_000 else 5000)
    }

    /** 口水词去除开关开着才删；关着原样返回。 */
    private fun applyFillerRemoval(text: String): String =
        if (!SettingsPreferences.isSttFillerWords(context)) text
        else VoiceFillerWords.remove(text, SettingsPreferences.getSttFillerMode(context),
            VoiceFillerWords.parseCustom(SettingsPreferences.getSttFillerCustomText(context)))

    private fun handleAmplitudeUpdate(amplitude: Float) {
        if (diagActive && amplitude >= VoiceAutoSend.SPEAKING_AMPLITUDE) diagLastVoicedMs = clockMs()
        val now = System.currentTimeMillis()
        if (now - lastAmplitudeUpdate < 80) return
        lastAmplitudeUpdate = now
        smoothedAmplitude = smoothedAmplitude * 0.45f + amplitude * 0.55f
        onAmplitudeChanged(smoothedAmplitude)
    }

    private fun handleSpectrumUpdate(spectrum: FloatArray) {
        val smoothed = smoothedSpectrum
        for (i in spectrum.indices) {
            smoothed[i] = smoothed[i] * 0.5f + spectrum[i] * 0.5f
        }
        onSpectrumChanged(smoothed.copyOf())
    }
}

/**
 * 拼接逐段识别结果：全角标点后不加空格（你好。 Hello. -> 你好。Hello.），
 * 其余段间加一个空格。标点集与 SpeechSegmentation 整句定稿保留的全角标点一致，
 * 含省略号 …（「等等……下一句」不许拼成「等等…… 下一句」）。
 */
internal fun joinVoiceSegments(parts: List<String>): String =
    parts.filter(String::isNotEmpty).fold("") { acc, part ->
        when {
            acc.isEmpty() -> part
            acc.last() in "，。？！、；：…" -> acc + part
            else -> "$acc $part"
        }
    }
