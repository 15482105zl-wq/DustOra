package com.kingzcheung.xime.speech

import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.round

/**
 * C12 语音路径 A/B（手动基准，平时无数据自动跳过）：
 * 旧路 = Paraformer 首遍 + sherpa-onnx SenseVoice 整句定稿（2.0.15 的走法）；
 * 新路 = Paraformer 首遍 + SenseVoice CTC 每帧概率 + EvidenceFusion 逐处融合（现行走法）。
 * 数据由 .github/workflows/benchmark.yml 准备到 externalFiles/speech-eval：
 * paraformer-zh-en-int8/、sensevoice-multilingual-int8/、benchmark.json 和其中列出的 wav。
 * 结果写 speech-eval/benchmark-results.json。模拟器数字只作同机相对比较，不冒充真机。
 */
@RunWith(AndroidJUnit4::class)
class SpeechPathBenchmarkTest {
    private data class Clip(val file: String, val reference: String, val samples: FloatArray)
    private data class Run(
        val name: String,
        val loadMs: Double,
        val baselinePssKb: Long,
        val loadedPssKb: Long,
        val peakPssKb: Long,
        val cer: Double,
        val meanTotalMs: Double,
        val medianTotalMs: Double,
        val meanRefineMs: Double,
        val medianRefineMs: Double,
        val rows: JSONArray,
    )

    @Test fun compareSherpaAndCtcFusionPaths() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.getExternalFilesDir(null), "speech-eval")
        val manifest = File(root, "benchmark.json")
        assumeTrue("Opt-in benchmark data missing: $manifest", manifest.isFile)
        assertTrue("基准要求没有常说的词/细胞词库，免得旧路也切到 CTC", VoiceWords.forFiles(context.filesDir).isEmpty())

        val clips = JSONArray(manifest.readText()).let { array ->
            List(array.length()) { i ->
                val item = array.getJSONObject(i)
                val wav = File(root, item.getString("file"))
                Clip(item.getString("file"), item.getString("reference"), readWav(wav))
            }
        }
        assertTrue("至少要 8 条样本", clips.size >= 8)

        val manager = AsrModelManager(context)
        val base = manager.selection(SpeechModelCatalog.TWO_PASS)
        val firstDir = File(root, SpeechModelCatalog.PARAFORMER)
        val secondDir = File(root, SpeechModelCatalog.SENSEVOICE)
        val streamingSelection = base.copy(firstDir = firstDir, secondDir = secondDir, recognitionLanguage = "zh")
        val oldSelection = streamingSelection.copy(first = null, firstDir = null)
        assertTrue("Paraformer 模型不齐", streamingSelection.ready)
        assertTrue("SenseVoice 模型不齐", oldSelection.ready)

        // 首遍两条路共用同一份结果：先用流式引擎逐条算好，计时也记下。
        val firstPass = LinkedHashMap<String, Pair<String, Double>>()
        SherpaSpeechEngine(context, streamingSelection).use { engine ->
            // 预热一条不计入首遍计时，避免第一次加载/JIT 污染。
            firstPassText(engine, clips.first().samples)
            for (clip in clips) {
                val started = System.nanoTime()
                val text = firstPassText(engine, clip.samples)
                firstPass[clip.file] = text to (System.nanoTime() - started) / 1e6
            }
        }
        settle()

        val old = runPath("sherpa-sensevoice", context, oldSelection, clips, firstPass) { engine, clip, _ ->
            engine.refine(clip.samples)
        }
        settle()
        val current = runPath("ctc-evidence-fusion", context, streamingSelection, clips, firstPass) { engine, clip, first ->
            engine.refineAgainst(clip.samples, first, punctuated = false) ?: engine.refine(clip.samples)
        }

        val result = JSONObject()
            .put("dataset", "AISHELL-1 test first ${clips.size} clips via Hugging Face datasets-server")
            .put("clips", clips.size)
            .put("reference_chars", clips.sumOf { normalize(it.reference).length })
            .put("old", old.toJson())
            .put("current", current.toJson())
        File(root, "benchmark-results.json").writeText(result.toString(2))
        Log.i("DustOraBenchmark", result.toString())
        assertTrue("旧路 CER 异常：${old.cer}", old.cer in 0.0..0.5)
        assertTrue("新路 CER 异常：${current.cer}", current.cer in 0.0..0.5)
    }

    private fun runPath(
        name: String,
        context: android.content.Context,
        selection: AsrModelManager.Selection,
        clips: List<Clip>,
        firstPass: Map<String, Pair<String, Double>>,
        refine: (SherpaSpeechEngine, Clip, String) -> String,
    ): Run {
        val baselinePss = pssKb()
        val loadStarted = System.nanoTime()
        val engine = SherpaSpeechEngine(context, selection)
        try {
            engine.prepareRefinement()
            val loadMs = (System.nanoTime() - loadStarted) / 1e6
            val loadedPss = pssKb()
            var peakPss = loadedPss
            // 预热一条不计分。
            refine(engine, clips.first(), firstPass.getValue(clips.first().file).first)

            var editDistance = 0
            var referenceChars = 0
            val totalTimes = mutableListOf<Double>()
            val refineTimes = mutableListOf<Double>()
            val rows = JSONArray()
            for (clip in clips) {
                val (first, firstMs) = firstPass.getValue(clip.file)
                val started = System.nanoTime()
                val text = refine(engine, clip, first)
                val refineMs = (System.nanoTime() - started) / 1e6
                peakPss = maxOf(peakPss, pssKb())
                val reference = normalize(clip.reference)
                val hypothesis = normalize(text)
                val distance = levenshtein(reference, hypothesis)
                editDistance += distance
                referenceChars += reference.length
                totalTimes += firstMs + refineMs
                refineTimes += refineMs
                rows.put(
                    JSONObject()
                        .put("file", clip.file)
                        .put("reference", clip.reference)
                        .put("first", first)
                        .put("text", text)
                        .put("edit_distance", distance)
                        .put("reference_chars", reference.length)
                        .put("first_ms", round2(firstMs))
                        .put("refine_ms", round2(refineMs))
                        .put("total_ms", round2(firstMs + refineMs)),
                )
                assertTrue("$name ${clip.file} 没出字", text.isNotBlank())
            }
            return Run(
                name = name,
                loadMs = loadMs,
                baselinePssKb = baselinePss,
                loadedPssKb = loadedPss,
                peakPssKb = peakPss,
                cer = if (referenceChars == 0) 0.0 else editDistance.toDouble() / referenceChars,
                meanTotalMs = totalTimes.average(),
                medianTotalMs = median(totalTimes),
                meanRefineMs = refineTimes.average(),
                medianRefineMs = median(refineTimes),
                rows = rows,
            )
        } finally {
            engine.close()
        }
    }

    private fun Run.toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("load_ms", round2(loadMs))
        .put("baseline_pss_kb", baselinePssKb)
        .put("loaded_pss_kb", loadedPssKb)
        .put("peak_pss_kb", peakPssKb)
        .put("loaded_delta_pss_kb", loadedPssKb - baselinePssKb)
        .put("peak_delta_pss_kb", peakPssKb - baselinePssKb)
        .put("cer", round(cer * 10000) / 10000)
        .put("mean_total_ms", round2(meanTotalMs))
        .put("median_total_ms", round2(medianTotalMs))
        .put("mean_refine_ms", round2(meanRefineMs))
        .put("median_refine_ms", round2(medianRefineMs))
        .put("rows", rows)

    private fun firstPassText(engine: SherpaSpeechEngine, samples: FloatArray): String {
        engine.reset()
        var text = ""
        var offset = 0
        while (offset < samples.size) {
            val end = minOf(offset + 3200, samples.size)
            text = engine.accept(samples.copyOfRange(offset, end))
            offset = end
        }
        val finished = engine.finishStream()
        return finished.ifBlank { text }
    }

    private fun readWav(file: File): FloatArray {
        val wav = file.readBytes()
        fun int32(i: Int) = (0..3).fold(0) { value, n -> value or ((wav[i + n].toInt() and 255) shl (8 * n)) }
        require(String(wav, 0, 4) == "RIFF" && String(wav, 8, 4) == "WAVE") { "不是 WAV：$file" }
        var offset = 12
        while (offset + 8 <= wav.size) {
            val size = int32(offset + 4)
            if (String(wav, offset, 4) == "fmt ") {
                require(wav[offset + 8] == 1.toByte() && wav[offset + 10] == 1.toByte()) { "只收单声道 PCM：$file" }
                require(int32(offset + 12) == 16000 && wav[offset + 22] == 16.toByte()) { "只收 16kHz/16bit：$file" }
            }
            if (String(wav, offset, 4) == "data") {
                val pcm = wav.copyOfRange(offset + 8, minOf(offset + 8 + size, wav.size))
                return FloatArray(pcm.size / 2) { i ->
                    (((pcm[i * 2 + 1].toInt() shl 8) or (pcm[i * 2].toInt() and 255)).toShort()).toFloat() / 32768f
                }
            }
            offset += 8 + size + size % 2
        }
        error("WAV 没有 PCM 数据：$file")
    }

    private fun normalize(text: String): String = text.filter { it.isLetterOrDigit() }.lowercase()

    private fun levenshtein(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                current[j] = minOf(
                    previous[j] + 1,
                    current[j - 1] + 1,
                    previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1,
                )
            }
            previous = current
        }
        return previous[b.length]
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        return if (sorted.size % 2 == 1) sorted[sorted.size / 2]
        else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
    }

    private fun pssKb(): Long = runCatching { Debug.getPss().toLong() }.getOrDefault(0L)
    private fun settle() {
        System.gc()
        Thread.sleep(500)
        System.gc()
        Thread.sleep(500)
    }
    private fun round2(value: Double): Double = round(value * 100) / 100
}
