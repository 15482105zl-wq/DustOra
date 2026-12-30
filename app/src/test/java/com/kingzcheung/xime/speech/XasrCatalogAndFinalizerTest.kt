package com.kingzcheung.xime.speech

import com.kingzcheung.xime.model.DownloadMirrors
import org.junit.Assert.*
import org.junit.Test

/** X-ASR 整句定稿：目录里解包文件的哈希/大小是上游归档实测值，定稿选择与服务实际运行一致。 */
class XasrCatalogAndFinalizerTest {
    @Test fun `xasr archive files carry their real sha256 and size`() {
        val model = SpeechModelCatalog.models.first { it.id == SpeechModelCatalog.XASR }
        val version = model.versions.single()
        assertEquals("2026-06-03", version.version)
        assertEquals(
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" +
                "models/speech/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03.tar.bz2",
            version.archiveUrl)
        assertEquals("5d02c36d7b44e886b7c8f0d8e051f8713acab96c264bb6ef9e718be39a6a2224", version.sha256)
        assertEquals(
            listOf(DownloadMirrors.CYIME_MODELSCOPE +
                "models/speech/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03.tar.bz2"),
            version.archiveMirrors)
        // 按上游归档解包实测（归档 sha256 与上面钉住的一致）：改版时四件一起换，不许留空哈希/零大小。
        assertEquals(
            listOf(
                Triple("encoder-epoch-99-avg-1.int8.onnx",
                    "7f6aa62056efd8af9da13e0faa81cd3f284d2fb2e3b63de56fd2dfd3450910dc", 161015713L),
                Triple("decoder-epoch-99-avg-1.onnx",
                    "72f47405d3c1033bebccbef82f90071e7b4ba3e71b9c986f2b74244b25723aed", 11309084L),
                Triple("joiner-epoch-99-avg-1.int8.onnx",
                    "aedb7fa697b2ab43f20499826fff7c997eea7d67db77be97769aeeeb726e63b3", 2581422L),
                Triple("tokens.txt",
                    "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c", 58806L),
            ),
            version.files.map { Triple(it.name, it.sha256, it.sizeBytes) })
        assertEquals(AsrModelManager.XASR_FILES, version.files.map { it.name })
    }

    @Test fun `xasr finalizes whole Chinese sentences only when chosen downloaded and switched on`() {
        val c = SpeechModelCatalog
        // 选了 X-ASR 定稿、已下载、整句定稿开着：流式预览、SenseVoice 单独、X-ASR 单独都由它定稿。
        for (mode in listOf(c.TWO_PASS, c.ZIPFORMER_TWO_PASS, c.SENSEVOICE, c.PARAFORMER, c.XASR)) {
            val pipeline = SpeechModelSelection.pipeline(mode, chinese = true, wholeSentenceOn = true,
                xasrReady = true, wholeFinalizer = c.XASR)
            assertEquals(mode, c.XASR, pipeline.finalizer)
            assertTrue(mode, pipeline.wholeSentence)
            assertTrue(mode, SpeechModelSelection.xasrFinalizes(mode, chinese = true, wholeSentenceOn = true))
        }
        // 没下载不挂 X-ASR：有 SenseVoice 校正的照旧 SenseVoice 定稿，Paraformer 单独照旧自己出字。
        assertEquals(c.SENSEVOICE, SpeechModelSelection.pipeline(c.TWO_PASS, true, true,
            xasrReady = false, wholeFinalizer = c.XASR).finalizer)
        assertEquals(c.PARAFORMER, SpeechModelSelection.pipeline(c.PARAFORMER, true, true,
            xasrReady = false, wholeFinalizer = c.XASR).finalizer)
        // 整句定稿关着或非中文：X-ASR 不接管（英文照旧 SenseVoice 校正）。
        assertFalse(SpeechModelSelection.xasrFinalizes(c.TWO_PASS, chinese = true, wholeSentenceOn = false))
        assertFalse(SpeechModelSelection.xasrFinalizes(c.TWO_PASS, chinese = false, wholeSentenceOn = true))
        assertEquals(c.SENSEVOICE, SpeechModelSelection.pipeline(c.TWO_PASS, chinese = false,
            wholeSentenceOn = true, xasrReady = true, wholeFinalizer = c.XASR).finalizer)
        // 没选 X-ASR（默认 SenseVoice）时下载了也不接管。
        assertEquals(c.SENSEVOICE, SpeechModelSelection.pipeline(c.TWO_PASS, true, true,
            xasrReady = true, wholeFinalizer = c.SENSEVOICE).finalizer)
    }
}
