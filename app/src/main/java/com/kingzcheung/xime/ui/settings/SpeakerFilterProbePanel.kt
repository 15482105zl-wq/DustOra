package com.kingzcheung.xime.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.model.BuiltinModelCatalog
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.speech.SPEAKER_FILTER_VOICE_COMM_EXPERIMENT_KEY
import com.kingzcheung.xime.speech.SpeakerFilterDecision
import com.kingzcheung.xime.speech.SpeakerFilterGate
import com.kingzcheung.xime.speech.SpeakerFilterProbeState
import com.kingzcheung.xime.speech.speakerFilterFailReasonText
import com.kingzcheung.xime.speech.speakerFilterProbeStatusText
import com.kingzcheung.xime.speech.speakerFilterSegmentLine
import com.kingzcheung.xime.speech.speakerFilterSummaryLine
import com.kingzcheung.xime.ui.i18n.Text
import com.kingzcheung.xime.util.FileLogger
import com.kingzcheung.xime.util.PermissionHelper
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * 过滤旁人声音「测一测（实验）」面板：按住说话，实时看最近 10 段的相似度、
 * 电平差和放行/拦下/直通，松手看汇总。只显示数字，不保存音频和文字，不上传。
 *
 * 判定不另做：直接用正式听写同一套 [SpeakerFilterGate]（同一阈值、同一日志行），
 * 段数据经它的 onSegment/onStatus/onFinished 回调报到面板。
 * 录音参数与 SpeechRecognitionManager.createAudioRecord 一致：16 kHz 单声道
 * PCM16，默认 VOICE_RECOGNITION；近场降噪开着时 VOICE_COMMUNICATION +
 * 降噪 + 回声消除，和正式听写测的是同一条收音链路。
 *
 * 为什么不在设置页走 SpeechRecognitionManager 正式链路：那条链路的声纹门在
 * :asr 进程里，段数据没有跨进程回调，硬接要改 AIDL 并把整套语音识别模型
 * 加载起来、产生识别文字再丢弃。测一测只需要声纹门本身，所以这里在设置
 * 进程临时加载同一个 CAM++ 声纹模型文件喂给同一个门，不识别、不出文字，
 * 面板关闭就释放模型。测试结果不写「上次没生效」标记，免得故意让旁人
 * 说话测出的直通被当成正式听写失败。
 */
@Composable
internal fun SpeakerFilterProbeDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val recorder = remember { SpeakerFilterProbeRecorder(context.applicationContext) }
    val state by recorder.state.collectAsState()
    val running by recorder.running.collectAsState()
    val error by recorder.error.collectAsState()
    var permissionGranted by remember {
        mutableStateOf(PermissionHelper.hasRecordAudioPermission(context))
    }
    var permissionDenied by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionGranted = granted
        permissionDenied = !granted
    }
    var heldMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(running) {
        if (running) {
            val startedAt = SystemClock.elapsedRealtime()
            while (true) {
                heldMs = SystemClock.elapsedRealtime() - startedAt
                delay(100)
            }
        }
    }
    // 面板关闭停录：DisposableEffect 在弹窗离开组合时关录音线程并释放模型，不等用户松手。
    DisposableEffect(recorder) { onDispose { recorder.close() } }
    val voiceComm = remember {
        context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
            .getBoolean(SPEAKER_FILTER_VOICE_COMM_EXPERIMENT_KEY, false)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("测一测（实验）") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "只显示数字，不保存音频和文字，不上传。先安静一下再说话，" +
                        "前 0.75 秒认离手机最近的人，之后每 0.5 秒判一段。" +
                        "电平差正数表示这段比本人低（更远）；相似度 — 表示只按电平判的。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (voiceComm) Text(
                    "近场降噪开着，这次按通话麦克风加降噪测。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    speakerFilterProbeStatusText(state, heldMs, running),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("speaker-filter-probe-status"),
                )
                Spacer(Modifier.height(8.dp))
                if (state.segments.isEmpty()) {
                    Text(
                        "还没有判定段",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("speaker-filter-probe-empty"),
                    )
                } else {
                    // 只显示最近 10 段，旧段汇总里仍计数。
                    state.segments.takeLast(10).forEach { segment ->
                        Text(
                            speakerFilterSegmentLine(segment),
                            style = MaterialTheme.typography.bodyLarge,
                            fontFamily = FontFamily.Monospace,
                            color = when (segment.decision) {
                                SpeakerFilterDecision.PASS -> MaterialTheme.colorScheme.primary
                                SpeakerFilterDecision.BLOCK -> MaterialTheme.colorScheme.error
                                SpeakerFilterDecision.BYPASS -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(vertical = 2.dp)
                                .testTag("speaker-filter-probe-segment-${segment.index}"),
                        )
                    }
                }
                if (state.finished) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        speakerFilterSummaryLine(state),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("speaker-filter-probe-summary"),
                    )
                    Text(
                        "认人：" + if (state.recognized) "成功" else "没成功" +
                            if (state.failReason != null)
                                "，原因：" + speakerFilterFailReasonText(state.failReason) else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (permissionDenied) Text(
                    "没有麦克风权限，测不了。请允许 DustOra 使用麦克风，再按住说话。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (error != null) Text(
                    error!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp).testTag("speaker-filter-probe-error"),
                )
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier.fillMaxWidth().height(64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (running) MaterialTheme.colorScheme.errorContainer
                            else MaterialTheme.colorScheme.primaryContainer,
                        )
                        .pointerInput(permissionGranted) {
                            detectTapGestures(onPress = {
                                if (!permissionGranted) {
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else {
                                    heldMs = 0L
                                    recorder.start()
                                    tryAwaitRelease()
                                    recorder.stop()
                                }
                            })
                        }
                        .testTag("speaker-filter-probe-hold"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        when {
                            !permissionGranted -> "点这里允许麦克风"
                            running -> "正在听，松手看汇总"
                            else -> "按住说话"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (running) MaterialTheme.colorScheme.onErrorContainer
                            else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/**
 * 测一测的录音与判定：一条录音线程读麦克风喂 [SpeakerFilterGate]，
 * 门的输出音频直接丢弃（不识别、不保存）。声纹提取在门自己的提取线程上跑，
 * 模型加载排在提取前面预热；录音线程只做分帧电平分析，不阻塞界面。
 * 松手（[stop]）停录并让门收尾汇总；[close] 同样停录，线程自己释放
 * AudioRecord、音频效果和声纹模型，界面线程不等它。
 */
internal class SpeakerFilterProbeRecorder(private val context: Context) {
    val state = MutableStateFlow(SpeakerFilterProbeState())
    val running = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    @Volatile private var stopRequested = false
    @Volatile private var closed = false
    @Volatile private var thread: Thread? = null
    @Volatile private var record: AudioRecord? = null

    private val extractorLock = Any()
    private var extractor: com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor? = null

    fun start() {
        if (closed || thread?.isAlive == true) return
        stopRequested = false
        state.value = SpeakerFilterProbeState()
        error.value = null
        thread = Thread({ run() }, "SpeakerFilterProbe").apply { isDaemon = true; start() }
    }

    fun stop() {
        stopRequested = true
        // 停掉 AudioRecord 让阻塞中的 read 立刻返回，录音线程随即收尾汇总。
        runCatching { record?.stop() }
    }

    fun close() {
        closed = true
        stop()
    }

    private fun embed(samples: FloatArray): FloatArray? = synchronized(extractorLock) {
        val current = extractor ?: return null
        val stream = current.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            stream.inputFinished()
            if (current.isReady(stream)) current.compute(stream) else null
        } finally {
            stream.release()
        }
    }

    private fun loadExtractor(modelPath: String) = synchronized(extractorLock) {
        if (extractor == null) {
            extractor = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor(
                config = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig(
                    model = modelPath, numThreads = 1,
                ),
            )
        }
    }

    private fun releaseExtractor() = synchronized(extractorLock) {
        runCatching { extractor?.release() }
        extractor = null
    }

    @SuppressLint("MissingPermission") // start 前已查权限，run 里再查一次才建 AudioRecord。
    private fun run() {
        var effects: List<android.media.audiofx.AudioEffect> = emptyList()
        try {
            if (!PermissionHelper.hasRecordAudioPermission(context)) {
                error.value = "没有麦克风权限，测不了。"
                return
            }
            val model = speakerModelFile()
            if (model == null) {
                error.value = "声纹模型没下载好，请先打开过滤旁人声音并下载声纹模型。"
                return
            }
            val voiceComm = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
                .getBoolean(SPEAKER_FILTER_VOICE_COMM_EXPERIMENT_KEY, false)
            val created = createAudioRecord(voiceComm)
            if (created == null) {
                error.value = "麦克风打不开，可能正被别的应用占用，稍后再试。"
                return
            }
            record = created.first
            effects = created.second
            val gate = SpeakerFilterGate(
                embed = { samples -> embed(samples) },
                onFailed = { reason ->
                    FileLogger.w(TAG, "speaker filter probe failed ($reason): passing through this test")
                },
                logLine = { line ->
                    Log.i("CyIME-AsrTiming", line)
                    FileLogger.i(TAG, line)
                },
                onSegment = { event -> state.update { it.applySegment(event) } },
                onStatus = { event -> state.update { it.applyStatus(event) } },
                onFinished = { summary -> state.update { it.applyFinished(summary) } },
                warmup = { loadExtractor(model.absolutePath) },
            )
            gate.warmUp()
            // 按下又立刻松手/关面板：还没开录就别开录了，直接收尾出汇总。
            if (!stopRequested) record?.startRecording()
            running.value = true
            val buffer = ShortArray(SAMPLE_RATE / 10) // 0.1 秒一截，与正式录音一致
            while (!stopRequested) {
                val read = record?.read(buffer, 0, buffer.size) ?: break
                if (read > 0) {
                    // 与 LocalSpeechSession 同一换算；门的输出直接丢弃，不识别不保存。
                    gate.accept(FloatArray(read) { buffer[it].toFloat() / 32768f })
                } else if (read < 0) break
            }
            runCatching { record?.stop() }
            gate.flush() // 收尾判定与汇总，输出同样丢弃
        } catch (e: Exception) {
            FileLogger.w(TAG, "speaker filter probe failed", e)
            if (!closed) error.value = "测一测没跑起来：${e.message ?: "未知错误"}"
        } catch (e: LinkageError) {
            FileLogger.w(TAG, "speaker filter probe runtime missing", e)
            if (!closed) error.value = "声纹运行库加载不了，测不了。"
        } finally {
            running.value = false
            effects.forEach { runCatching { it.release() } }
            runCatching { record?.release() }
            record = null
            releaseExtractor()
        }
    }

    /** 与 :asr 里 speakerFilterGate 同一完整性检查、同一模型文件。 */
    private fun speakerModelFile(): File? {
        if (!ModelManager.isModelDownloaded(context, BuiltinModelCatalog.SPEAKER_MODEL)) return null
        val dir = ModelManager.getModelStorageDir(context, BuiltinModelCatalog.SPEAKER_MODEL)
            ?: return null
        return File(dir, BuiltinModelCatalog.SPEAKER_MODEL_FILE).takeIf { it.isFile }
    }

    /** 与 SpeechRecognitionManager.createAudioRecord 同源同格式同效果，见类注释。 */
    @SuppressLint("MissingPermission") // 调用方 run 已查权限。
    private fun createAudioRecord(
        voiceComm: Boolean,
    ): Pair<AudioRecord, List<android.media.audiofx.AudioEffect>>? {
        val bufferBytes = maxOf(
            SAMPLE_RATE * 2 * 2, // 2 秒 PCM16，与正式录音一致
            AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            ),
        )
        val created = try {
            AudioRecord(
                if (voiceComm) MediaRecorder.AudioSource.VOICE_COMMUNICATION
                else MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
        } catch (_: Exception) {
            return null
        }
        if (created.state != AudioRecord.STATE_INITIALIZED) {
            created.release()
            return null
        }
        val effects = mutableListOf<android.media.audiofx.AudioEffect>()
        if (voiceComm) {
            if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                runCatching {
                    android.media.audiofx.NoiseSuppressor.create(created.audioSessionId)
                        ?.also { it.enabled = true; effects.add(it) }
                }
            }
            if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                runCatching {
                    android.media.audiofx.AcousticEchoCanceler.create(created.audioSessionId)
                        ?.also { it.enabled = true; effects.add(it) }
                }
            }
        }
        return created to effects
    }

    private companion object {
        const val TAG = "SpeakerFilterProbe"
        const val SAMPLE_RATE = 16_000
    }
}
