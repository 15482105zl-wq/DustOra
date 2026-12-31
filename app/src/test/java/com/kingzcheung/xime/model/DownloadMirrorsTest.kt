package com.kingzcheung.xime.model

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DownloadMirrorsTest {
    private val hf = "https://huggingface.co/csukuangfj/m/resolve/abc/tokens.txt"
    private val github = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/a.tar.bz2"
    private val modelscope = "https://www.modelscope.cn/models/bikeand/asr/resolve/master/a.tar.bz2"

    @Test fun chinaPrefersDomesticMirrorsThenOriginals() {
        assertEquals(listOf("https://hf-mirror.com/csukuangfj/m/resolve/abc/tokens.txt", hf),
            DownloadMirrors.candidates(hf, emptyList(), preferDomestic = true))
        assertEquals(listOf(modelscope, github), DownloadMirrors.candidates(github, listOf(modelscope), preferDomestic = true))
    }

    @Test fun overseasKeepsOriginalFirstButStillFallsBackToDomestic() {
        assertEquals(listOf(hf, "https://hf-mirror.com/csukuangfj/m/resolve/abc/tokens.txt"),
            DownloadMirrors.candidates(hf, emptyList(), preferDomestic = false))
        assertEquals(listOf(github, modelscope), DownloadMirrors.candidates(github, listOf(modelscope), preferDomestic = false))
    }

    /** hf-mirror 大文件常被限速：同一个文件魔搭也有时，国内先走魔搭；海外仍先走原站。 */
    @Test fun chinaTriesModelScopeBeforeHfMirror() {
        val mirror = "https://hf-mirror.com/csukuangfj/m/resolve/abc/tokens.txt"
        val ms = "https://www.modelscope.cn/models/Cyletix/cyime-model/resolve/master/models/speech/tokens.txt"
        assertEquals(listOf(ms, mirror, hf, github), DownloadMirrors.candidates(hf, listOf(github, ms), preferDomestic = true))
        assertEquals(listOf(hf, github, ms, mirror), DownloadMirrors.candidates(hf, listOf(github, ms), preferDomestic = false))
    }

    /** 语音模型两百多 MB，国内第一条必须是魔搭，不能只有 hf-mirror。 */
    @Test fun voiceModelsStartFromModelScopeInChina() {
        val voice = listOf("paraformer-zh-en-int8", "sensevoice-multilingual-int8")
        val firsts = BuiltinModelCatalog.models.filter { it.id in voice }.flatMap { model ->
            model.versions.flatMap { v -> v.files.map { DownloadMirrors.candidates(it.downloadUrl, it.mirrors, preferDomestic = true).first() } }
        }
        assertEquals(5, firsts.size)
        assertTrue(firsts.toString(), firsts.all { it.startsWith(DownloadMirrors.CYIME_MODELSCOPE) })
    }

    @Test fun blankAndDuplicateAddressesAreDropped() {
        assertEquals(listOf(github), DownloadMirrors.candidates(github, listOf("", github), preferDomestic = true))
        assertTrue(DownloadMirrors.candidates("", emptyList(), preferDomestic = true).isEmpty())
    }

    /** 测试下载渠道（2026-12-10 精简改版第三轮）：测试地址是模型目录，按原地址的文件名拼，排首位。 */
    @Test fun testAddressGoesFirst() {
        val test = "https://test.example.com/models/"
        assertEquals("https://test.example.com/models/a.tar.bz2", DownloadMirrors.testCandidate(github, test))
        assertEquals("https://test.example.com/models/a.tar.bz2",
            DownloadMirrors.testCandidate(github, "https://test.example.com/models"))
        assertEquals("https://test.example.com/models/tokens.txt", DownloadMirrors.testCandidate(hf, test))
        assertNull(DownloadMirrors.testCandidate(github, ""))
        assertNull(DownloadMirrors.testCandidate(github, "   "))
        assertNull(DownloadMirrors.testCandidate("https://example.com/", test))
    }

    /** 声纹模型魔搭上还是旧文件（哈希与目录钉住的新文件对不上），镜像已撤，只剩上游一条线路。 */
    @Test fun speakerModelHasNoModelScopeMirrorUntilItMatchesThePinnedHash() {
        val speaker = BuiltinModelCatalog.models.first { it.id == BuiltinModelCatalog.SPEAKER_MODEL }
        val file = speaker.versions.single().files.single()
        assertEquals("e6af4d4c444f3dab01d991bb9b7d5af98eb979e329f6c8880a19d5553561ed25", file.sha256)
        assertEquals(28281139L, file.sizeBytes)
        assertTrue(file.mirrors.toString(), file.mirrors.none { it.startsWith(DownloadMirrors.CYIME_MODELSCOPE) })
        assertEquals(listOf(file.downloadUrl),
            DownloadMirrors.candidates(file.downloadUrl, file.mirrors, preferDomestic = true))
    }

    /**
     * GitHub 在国内常下不动：商店里每个还能下载的文件都要有一条国内线路（魔搭或 HuggingFace 国内镜像）。
     * 例外一是声纹模型：魔搭副本是旧文件、哈希对不上，挂上也只会校验失败（见上一条测试），
     * 魔搭更新到新文件后把镜像加回、例外一并去掉。
     * 例外二是智能联想增强包四文件：文件只托管在自有仓库 association-pack 孤儿分支，
     * 走 jsDelivr 四个域名加 raw 共五条线路（逐字节相同、sha256 校验）；jsDelivr 国内备案
     * 已撤销、国内直连不稳，不算国内线路，魔搭仓库是上游的、上面没有这份包的副本，
     * 不能挂一条不存在的魔搭地址凑数。增强包是可选的：下不到照旧用内置联想表。
     * 以后真把包传上自有魔搭/HF 仓库并核对哈希，再加国内镜像、去掉这组例外。
     */
    @Test fun everyDownloadableModelHasADomesticRoute() {
        val missing = BuiltinModelCatalog.models.flatMap { model ->
            model.versions.filterNot { it.retired }.flatMap { version ->
                val archive = version.archiveUrl
                if (archive != null) {
                    listOf(model.id to DownloadMirrors.candidates(archive, version.archiveMirrors, preferDomestic = true))
                } else version.files.map { file ->
                    "${model.id}/${file.name}" to DownloadMirrors.candidates(file.downloadUrl, file.mirrors, preferDomestic = true)
                }
            }
        }.filterNot { (_, urls) ->
                urls.firstOrNull()?.let(DownloadMirrors::isDomestic) == true }.map { it.first }
        assertEquals(listOf(
            "speaker-campplus-zh/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx",
            "association-large/lccc-large-base-v2.bin",
            "association-large/lccc-large-base-v2.completions.gz",
            "association-large/lccc-large-words-v2.gz",
            "association-large/lccc-large-two-words-v2.gz",
        ), missing)
    }

    /** 魔搭文件已挪到 models/<分类>/（旧根路径全 404）：三份目录的魔搭地址都得带分类；
     *  停用整句四版上游已删镜像、声纹哈希对不上，两者都不许挂魔搭镜像。 */
    @Test fun modelScopeAddressesCarryTheirCategory() {
        val catalogs = BuiltinModelCatalog.models + CandidateModelCatalog.models +
            com.kingzcheung.xime.speech.SpeechModelCatalog.models
        val urls = catalogs.flatMap { model -> model.versions.flatMap { version ->
            version.archiveMirrors + version.files.flatMap { listOf(it.downloadUrl) + it.mirrors }
        } }.filter { it.startsWith(DownloadMirrors.CYIME_MODELSCOPE) }
        assertTrue(urls.size.toString(), urls.size >= 55)
        val category = Regex("^models/(sentence|speech|handwriting|ocr|translate|words)/[^/]+$")
        assertEquals(urls.filterNot { category.matches(it.removePrefix(DownloadMirrors.CYIME_MODELSCOPE)) },
            emptyList<String>())
        for (gone in listOf("t9_ngram-v3-ls-tri-jue1105-c3", "t9_ngram-v3-ls-tri-c3",
            "t9_ngram-v4-ls-p5e-8-c3", "t9_ngram-v10d-s1", "3dspeaker_")) {
            assertTrue(gone, urls.none { gone in it })
        }
    }

    @Test fun localImportMatchesOnlyCompleteVerifiedVersions() {
        val a = File("a"); val b = File("b"); val archive = File("c")
        val files = ModelInfo("files", "文件模型", "", ModelCategory.OTHER, versions = listOf(ModelVersion("v1",
            files = listOf(ModelFile("x.onnx", "u", "AA"), ModelFile("vocab.json", "u", "bb")))))
        val partial = ModelInfo("partial", "缺文件", "", ModelCategory.OTHER, versions = listOf(ModelVersion("v1",
            files = listOf(ModelFile("y.onnx", "u", "aa"), ModelFile("z.json", "u", "zz")))))
        val unverified = ModelInfo("unverified", "无哈希", "", ModelCategory.OTHER, versions = listOf(ModelVersion("v1",
            files = listOf(ModelFile("x.onnx", "u", "")))))
        val packed = ModelInfo("packed", "归档模型", "", ModelCategory.ASR, versions = listOf(ModelVersion("v1",
            archiveUrl = "u", sha256 = "CC", files = listOf(ModelFile("tokens.txt", "")))))

        val matches = ModelImporter.matchModels(listOf(files, partial, unverified, packed),
            mapOf("aa" to a, "bb" to b, "cc" to archive))

        assertEquals(listOf("files", "packed"), matches.map { it.model.id })
        assertEquals(mapOf("x.onnx" to a, "vocab.json" to b), matches[0].files)
        assertEquals(archive, matches[1].archive)
    }
}
