package com.kingzcheung.xime.model

import android.content.Context
import android.content.SharedPreferences
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.*

/** 2.0.68 第 10–15 条模型项：串行域、标记中止与发布回滚、删除恢复、开关状态、内置过滤。 */
class CandidateModel2068ItemsTest {
    @get:Rule val temporary = TemporaryFolder()

    private class Stores(private val root: File) {
        private val preferences = mutableMapOf<String, SharedPreferences>()
        fun context(): Context = mock<Context>().also { context ->
            whenever(context.filesDir).thenReturn(root)
            whenever(context.applicationContext).thenReturn(context)
            whenever(context.getSharedPreferences(any(), any())).thenAnswer { call ->
                preferences.getOrPut(call.getArgument(0)) {
                    val values = mutableMapOf<String, Any>()
                    mock<SharedPreferences>().also { prefs ->
                        whenever(prefs.all).thenAnswer { values.toMap() }
                        whenever(prefs.getString(any(), anyOrNull()))
                            .thenAnswer { values[it.getArgument<String>(0)] ?: it.getArgument<String?>(1) }
                        whenever(prefs.getBoolean(any(), any()))
                            .thenAnswer { values[it.getArgument<String>(0)] ?: it.getArgument<Boolean>(1) }
                        whenever(prefs.getLong(any(), any()))
                            .thenAnswer { values[it.getArgument<String>(0)] ?: it.getArgument<Long>(1) }
                        whenever(prefs.getStringSet(any(), anyOrNull()))
                            .thenAnswer { values[it.getArgument<String>(0)] ?: it.getArgument<Set<String>?>(1) }
                        whenever(prefs.edit()).thenAnswer {
                            val pending = mutableMapOf<String, Any?>()
                            val editor = mock<SharedPreferences.Editor>()
                            fun change(call: org.mockito.invocation.InvocationOnMock): SharedPreferences.Editor {
                                pending[call.getArgument(0)] = call.getArgument(1)
                                return editor
                            }
                            whenever(editor.putString(any(), anyOrNull())).thenAnswer(::change)
                            whenever(editor.putBoolean(any(), any())).thenAnswer(::change)
                            whenever(editor.putLong(any(), any())).thenAnswer(::change)
                            whenever(editor.putStringSet(any(), anyOrNull())).thenAnswer(::change)
                            whenever(editor.remove(any())).thenAnswer { pending[it.getArgument(0)] = null; editor }
                            fun save() {
                                pending.forEach { (key, value) ->
                                    if (value == null) values.remove(key) else values[key] = value
                                }
                            }
                            whenever(editor.commit()).thenAnswer { save(); true }
                            doAnswer { save(); null }.whenever(editor).apply()
                            editor
                        }
                    }
                }
            }
        }
    }

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun fixtureModel(id: String = "candidate-2068-${System.nanoTime()}"): Pair<ModelInfo, ModelVersion> {
        val version = ModelVersion("fixture", files = listOf(
            ModelFile("t9_fixture.lm", "not-a-download-url", hash("model"), 5),
            ModelFile("t9_fixture.onnx", "not-a-download-url", hash("rerank"), 6),
        ))
        return ModelInfo(id, "fixture", "", ModelCategory.CANDIDATE, listOf(version)) to version
    }

    private fun writeArchive(context: Context, model: ModelInfo): File =
        ModelStorage.getModelDir(context, model.id).apply {
            mkdirs()
            File(this, "t9_fixture.lm").writeText("model")
            File(this, "t9_fixture.onnx").writeText("rerank")
        }

    // 10：已下载整句档位统计现行三档 + 新引擎四档，删档保护才认得出唯一 v11 档。
    @Test fun downloadedSentenceTierIdsIncludeNewEngineTiers() {
        val downloaded = setOf(CandidateModelCatalog.NGRAM_LITE,
            CandidateModelCatalog.NGRAM_V11_LITE, CandidateModelCatalog.NGRAM_V11_FLAGSHIP)
        assertEquals(downloaded, SetupGuide.downloadedSentenceTierIds { it in downloaded })
        assertEquals(CandidateModelCatalog.ALL_SENTENCE_TIERS.toSet(),
            SetupGuide.downloadedSentenceTierIds { true })
    }

    /** 持着部署锁时 [block] 不能完成；放开后能完成（同一串行域）。 */
    private fun assertBlockedByDeploymentLock(block: () -> Unit) {
        val done = CountDownLatch(1)
        var failure: Throwable? = null
        val thread = Thread {
            try { block() } catch (error: Throwable) { failure = error } finally { done.countDown() }
        }
        synchronized(RimeConfigHelper.deploymentLock) {
            thread.start()
            assertFalse("部署锁还持着就完成了，不在同一串行域", done.await(400, TimeUnit.MILLISECONDS))
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        thread.join(10_000)
        assertNull(failure?.toString(), failure)
    }

    // 11：installDownloaded 与部署/开关/删除同一串行域。
    @Test fun installDownloadedWaitsForDeploymentLock() {
        val context = Stores(temporary.newFolder()).context()
        val (model, version) = fixtureModel()
        writeArchive(context, model)
        assertBlockedByDeploymentLock { CandidateModelAssets.installDownloaded(context, model, version) }
        assertEquals("model", File(context.filesDir, "rime/t9_fixture.lm").readText())
    }

    // 11：removeUnknownRuntimeFiles 同一串行域。
    @Test fun removeUnknownRuntimeFilesWaitsForDeploymentLock() {
        val context = Stores(temporary.newFolder()).context()
        val (model, _) = fixtureModel()
        val runtime = File(context.filesDir, "rime").apply { mkdirs() }
        val unknown = File(runtime, "t9_fixture.lm").apply { writeText("unknown!") }
        assertBlockedByDeploymentLock {
            assertTrue(CandidateModelAssets.removeUnknownRuntimeFiles(context, model))
        }
        assertFalse(unknown.exists())
    }

    // 11：dropSupersededDownloads 同一串行域，锁内复核后删语法增强存档。
    @Test fun dropSupersededDownloadsWaitsForDeploymentLock() {
        val context = Stores(temporary.newFolder()).context()
        val runtime = File(context.filesDir, "rime").apply { mkdirs() }
        // 生效组整句模型在 runtime（按目录大小造稀疏文件），语法增强已被替代。
        val lite = ModelManager.getModel(CandidateModelCatalog.NGRAM_LITE)!!
        lite.downloadableVersions.first().files.forEach { info ->
            java.io.RandomAccessFile(File(runtime, info.name), "rw").use { it.setLength(info.sizeBytes) }
        }
        val grammar = ModelManager.getModel(CandidateModelCatalog.GRAMMAR)!!
        File(runtime, "wanxiang-lts-zh-hans.gram").writeText("grammar")
        val archive = ModelStorage.getModelDir(context, grammar.id).apply {
            mkdirs(); File(this, "wanxiang-lts-zh-hans.gram").writeText("grammar")
        }
        assertBlockedByDeploymentLock { CandidateModelAssets.dropSupersededDownloads(context) }
        assertFalse(archive.exists())
    }

    // 12：开关标记同步失败就中止，别的候选模型也不许先装上。
    @Test fun markerSyncFailureAbortsInstallAvailable() {
        val context = Stores(temporary.newFolder()).context()
        SettingsPreferences.setSentenceEngineV11(context, true)
        val (model, _) = fixtureModel()
        writeArchive(context, model)
        val runtime = File(context.filesDir, "rime").apply { mkdirs() }
        // 标记路径被非空目录占住，标记写不进去。
        File(runtime, CandidateModelAssets.SENTENCE_V11_MARKER).apply {
            mkdirs(); File(this, "occupant").writeText("x")
        }
        assertFalse(CandidateModelAssets.installAvailable(context, listOf(model)))
        assertFalse(File(runtime, "t9_fixture.lm").exists())
        assertFalse(File(runtime, "t9_fixture.onnx").exists())
    }

    // 12：发布一半失败要收尾，已发布的恢复旧文件，不留新旧混合。
    @Test fun publishFailureRollsBackAlreadyPublishedFiles() {
        val version = ModelVersion("v1", files = listOf(
            ModelFile("a/t9_sentence.vocab", "", hash("words"), 5),
            ModelFile("b/t9_sentence.onnx", "", hash("model"), 5),
        ))
        val source = temporary.newFolder().apply {
            File(this, "a/t9_sentence.vocab").apply { parentFile!!.mkdirs(); writeText("words") }
            File(this, "b/t9_sentence.onnx").apply { parentFile!!.mkdirs(); writeText("model") }
        }
        val runtime = temporary.newFolder()
        File(runtime, "a/t9_sentence.vocab").apply { parentFile!!.mkdirs(); writeText("oldwords") }
        val stuckDir = File(runtime, "b").apply { mkdirs() }
        File(stuckDir, "t9_sentence.onnx").writeText("oldmodel")
        // b 目录只读：发布 onnx 时挪不走旧文件；vocab 先发布，必须滚回旧内容。
        assertTrue(stuckDir.setWritable(false))
        try {
            assertThrows(IOException::class.java) {
                installCandidateModel(source, runtime, version) { _, _ -> true }
            }
        } finally {
            stuckDir.setWritable(true)
        }
        assertEquals("oldwords", File(runtime, "a/t9_sentence.vocab").readText())
        assertEquals("oldmodel", File(runtime, "b/t9_sentence.onnx").readText())
        assertEquals(setOf("t9_sentence.vocab"), File(runtime, "a").list()!!.toSet())
        assertEquals(setOf("t9_sentence.onnx"), File(runtime, "b").list()!!.toSet())
    }

    // 12：原来没有的文件发布后失败，要撤掉，不留半套。
    @Test fun publishFailureRemovesNewlyPublishedFiles() {
        val version = ModelVersion("v1", files = listOf(
            ModelFile("a/t9_sentence.vocab", "", hash("words"), 5),
            ModelFile("b/t9_sentence.onnx", "", hash("model"), 5),
        ))
        val source = temporary.newFolder().apply {
            File(this, "a/t9_sentence.vocab").apply { parentFile!!.mkdirs(); writeText("words") }
            File(this, "b/t9_sentence.onnx").apply { parentFile!!.mkdirs(); writeText("model") }
        }
        val runtime = temporary.newFolder()
        val stuckDir = File(runtime, "b").apply { mkdirs() }
        File(stuckDir, "t9_sentence.onnx").writeText("oldmodel")
        assertTrue(stuckDir.setWritable(false))
        try {
            assertThrows(IOException::class.java) {
                installCandidateModel(source, runtime, version) { _, _ -> true }
            }
        } finally {
            stuckDir.setWritable(true)
        }
        assertFalse(File(runtime, "a/t9_sentence.vocab").exists())
        assertEquals("oldmodel", File(runtime, "b/t9_sentence.onnx").readText())
    }

    // 13：删 runtime 一半失败，disabled 不置、已删文件恢复原状。
    @Test fun failedRuntimeRemovalRestoresFilesAndDisabledFlag() {
        val context = Stores(temporary.newFolder()).context()
        val version = ModelVersion("fixture", files = listOf(
            ModelFile("sub/t9_fixture.lm", "not-a-download-url", hash("model"), 5),
            ModelFile("t9_fixture.onnx", "not-a-download-url", hash("rerank"), 6),
        ))
        val model = ModelInfo("candidate-2068-${System.nanoTime()}", "fixture", "",
            ModelCategory.CANDIDATE, listOf(version))
        val runtime = File(context.filesDir, "rime").apply { mkdirs() }
        val removable = File(runtime, "sub/t9_fixture.lm").apply {
            parentFile!!.mkdirs(); writeText("model")
        }
        val stuck = File(runtime, "t9_fixture.onnx").apply { writeText("rerank") }
        CandidateModelAssets.setDisabled(context, model.id, false)
        // runtime 根目录只读：根下的文件删不掉，子目录里的删得掉。
        assertTrue(runtime.setWritable(false))
        try {
            assertFalse(CandidateModelAssets.removeRuntimeCopy(context, model))
        } finally {
            runtime.setWritable(true)
        }
        assertEquals("model", removable.readText())
        assertEquals("rerank", stuck.readText())
        assertFalse(SettingsPreferences.getPrefsPublic(context)
            .getBoolean("candidate_model_disabled_${model.id}", false))
    }

    // 13：存档删失败时 disabled 恢复原状，本地文件入口还在，修好后能重试删掉。
    @Test fun failedArchiveDeletionRestoresDisabledFlagAndEntry() {
        val context = Stores(temporary.newFolder()).context()
        val (model, _) = fixtureModel()
        val archive = writeArchive(context, model)
        val runtime = File(context.filesDir, "rime").apply { mkdirs() }
        File(runtime, "t9_fixture.lm").writeText("model")
        File(runtime, "t9_fixture.onnx").writeText("rerank")
        CandidateModelAssets.setDisabled(context, model.id, false)
        assertTrue(archive.setWritable(false))
        try {
            assertFalse(ModelManager.deleteModel(context, model))
        } finally {
            archive.setWritable(true)
        }
        assertTrue(archive.exists())
        assertFalse(SettingsPreferences.getPrefsPublic(context)
            .getBoolean("candidate_model_disabled_${model.id}", false))
        assertTrue(ModelManager.hasLocalModelFiles(context, model))
        assertTrue(ModelManager.deleteModel(context, model))
        assertFalse(archive.exists())
        assertTrue(SettingsPreferences.getPrefsPublic(context)
            .getBoolean("candidate_model_disabled_${model.id}", false))
    }

    // 14：runtime 里只有生效档（无存档、disabled 残留）也要认，installAvailable 清掉 disabled。
    @Test fun installAvailableRecognisesRuntimeOnlyTier() {
        val context = Stores(temporary.newFolder()).context()
        val version = ModelVersion("fixture", files = listOf(
            ModelFile("t9_ngram.lm", "not-a-download-url", hash("model"), 5),
            ModelFile("t9_rerank.vocab", "not-a-download-url", hash("words"), 5),
            ModelFile("t9_rerank.onnx", "not-a-download-url", hash("rerank"), 6),
        ))
        val model = ModelInfo(CandidateModelCatalog.NGRAM_LITE, "fixture", "",
            ModelCategory.CANDIDATE, listOf(version))
        val runtime = File(context.filesDir, "rime").apply { mkdirs() }
        File(runtime, "t9_ngram.lm").writeText("model")
        File(runtime, "t9_rerank.vocab").writeText("words")
        File(runtime, "t9_rerank.onnx").writeText("rerank")
        CandidateModelAssets.setDisabled(context, model.id, true)

        assertTrue(CandidateModelAssets.installAvailable(context, listOf(model)))
        assertFalse(SettingsPreferences.getPrefsPublic(context)
            .getBoolean("candidate_model_disabled_${model.id}", false))
        assertEquals("model", File(runtime, "t9_ngram.lm").readText())
    }

    // 14：新引擎关掉后状态立刻重算，MissingNewEngine 提示不残留。
    @Test fun turningNewEngineOffClearsMissingNotice() {
        val context = Stores(temporary.newFolder()).context()
        SettingsPreferences.setSentenceEngineV11(context, true)
        SentenceModelGuarantee.ensure(context)
        val deadline = System.currentTimeMillis() + 5_000
        while (SentenceModelGuarantee.status.value != SentenceModelGuarantee.Status.MissingNewEngine &&
            System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(SentenceModelGuarantee.Status.MissingNewEngine, SentenceModelGuarantee.status.value)

        // runtime 里有现行整句模型（用户自己放的也算引擎在读的那份）。
        val runtime = File(context.filesDir, "rime").apply { mkdirs() }
        File(runtime, "t9_ngram.lm").writeText("runtime model")
        val outcome = SentenceEngineSwitches.applyNow(context, sentenceEngineV11 = false, secondOpinion = false)
        assertTrue(outcome.applied)
        assertEquals(SentenceModelGuarantee.Status.Ready, SentenceModelGuarantee.status.value)
        assertNull(SentenceModelGuarantee.noticeText(SentenceModelGuarantee.status.value))
    }

    // 15：新引擎开着时内置旧整句文件一律不许同步，已下 v11 是 disabled 还是 enabled 都一样；
    // 只查 isDisabledAsset 的内置复制路径（ChineseSchemas）也挡得住。关掉新引擎照常放行。
    @Test fun bundledOldSentenceFilesSuppressedWhileNewEngineOn() {
        val context = Stores(temporary.newFolder()).context()
        SettingsPreferences.setSentenceEngineV11(context, true)
        val v11 = ModelManager.getModel(CandidateModelCatalog.NGRAM_V11_SMALL)!!
        val archive = ModelStorage.getModelDir(context, v11.id).apply { mkdirs() }
        v11.downloadableVersions.first().files.forEach { info ->
            java.io.RandomAccessFile(File(archive, info.name), "rw").use { it.setLength(info.sizeBytes) }
        }
        val manifest = listOf("t9_ngram.lm", "t9_rerank.onnx", "t9_rerank.vocab", "basic.dict.yaml")
            .joinToString("\n") { name -> "hash\t1\trime_chinese/$name\t$name" }

        for (disabled in listOf(true, false)) {
            CandidateModelAssets.setDisabled(context, v11.id, disabled)
            val filtered = CandidateModelAssets.filterBundledManifest(context, manifest)
            assertFalse("disabled=$disabled", filtered.contains("t9_ngram.lm"))
            assertFalse("disabled=$disabled", filtered.contains("t9_rerank.onnx"))
            assertFalse("disabled=$disabled", filtered.contains("t9_rerank.vocab"))
            assertTrue(filtered.contains("basic.dict.yaml"))
            assertTrue("disabled=$disabled",
                CandidateModelAssets.isDisabledAsset(context, "t9_ngram.lm"))
        }

        SettingsPreferences.setSentenceEngineV11(context, false)
        CandidateModelAssets.setDisabled(context, v11.id, true)
        assertFalse(CandidateModelAssets.isDisabledAsset(context, "t9_ngram.lm"))
        assertTrue(CandidateModelAssets.filterBundledManifest(context, manifest).contains("t9_ngram.lm"))
    }

    // 追加（boss 截图）：开新引擎/第二意见但对应模型没下载，要引导去下载对应档，不能只开开关干等。
    @Test fun missingDownloadTargetPicksTierToGuideTo() {
        // 新引擎开、一档 v11 都没有：先引导下推荐均衡档（第二意见也缺也先下整句）。
        assertEquals(CandidateModelCatalog.NGRAM_V11_SMALL,
            SentenceEngineSwitches.missingDownloadTarget(true, false, v11Present = false, secondOpinionPresent = false))
        assertEquals(CandidateModelCatalog.NGRAM_V11_SMALL,
            SentenceEngineSwitches.missingDownloadTarget(true, true, v11Present = false, secondOpinionPresent = false))
        // v11 有了、第二意见开着没下：引导下第二意见模型。
        assertEquals(CandidateModelCatalog.SECOND_OPINION,
            SentenceEngineSwitches.missingDownloadTarget(true, true, v11Present = true, secondOpinionPresent = false))
        // 都有模型、或开关关着：不引导。
        assertNull(SentenceEngineSwitches.missingDownloadTarget(true, true, v11Present = true, secondOpinionPresent = true))
        assertNull(SentenceEngineSwitches.missingDownloadTarget(true, false, v11Present = true, secondOpinionPresent = false))
        assertNull(SentenceEngineSwitches.missingDownloadTarget(false, false, v11Present = false, secondOpinionPresent = false))
    }

    @Test fun openingSwitchesWithoutModelsGuidesToDownload() {
        val context = Stores(temporary.newFolder()).context()
        // 没下任何模型就打开新引擎：开关保持打开，结果报缺均衡档供界面跳下载页，不再 message=null 干等。
        val v11Only = SentenceEngineSwitches.applyNow(context, sentenceEngineV11 = true, secondOpinion = false)
        assertTrue(v11Only.applied)
        assertTrue(v11Only.sentenceEngineV11)
        assertEquals(CandidateModelCatalog.NGRAM_V11_SMALL, v11Only.missingModelId)
        assertTrue(v11Only.message!!.contains("下载"))

        // 再打开第二意见（整句仍没下）：仍先引导下整句均衡档。
        val both = SentenceEngineSwitches.applyNow(context, sentenceEngineV11 = true, secondOpinion = true)
        assertTrue(both.applied)
        assertEquals(CandidateModelCatalog.NGRAM_V11_SMALL, both.missingModelId)

        // 关掉开关：不再引导下载。
        val off = SentenceEngineSwitches.applyNow(context, sentenceEngineV11 = false, secondOpinion = false)
        assertTrue(off.applied)
        assertNull(off.missingModelId)
        assertNull(off.message)
    }

    @Test fun secondOpinionMissingGuidesToSecondOpinionModel() {
        val context = Stores(temporary.newFolder()).context()
        // v11 均衡档存档在（按目录大小造稀疏文件，只看大小的判定认它），第二意见没下。
        val v11 = ModelManager.getModel(CandidateModelCatalog.NGRAM_V11_SMALL)!!
        val archive = ModelStorage.getModelDir(context, v11.id).apply { mkdirs() }
        v11.downloadableVersions.first().files.forEach { info ->
            java.io.RandomAccessFile(File(archive, info.name), "rw").use { it.setLength(info.sizeBytes) }
        }
        assertEquals(CandidateModelCatalog.SECOND_OPINION,
            SentenceEngineSwitches.missingDownloadTarget(context, sentenceEngineV11 = true, secondOpinion = true))
        assertNull(SentenceEngineSwitches.missingDownloadTarget(context, sentenceEngineV11 = true, secondOpinion = false))

        // 第二意见模型下到存档后不再引导（runtime 里有也算，这里验存档）。
        val second = ModelManager.getModel(CandidateModelCatalog.SECOND_OPINION)!!
        val secondArchive = ModelStorage.getModelDir(context, second.id).apply { mkdirs() }
        second.downloadableVersions.first().files.forEach { info ->
            java.io.RandomAccessFile(File(secondArchive, info.name), "rw").use { it.setLength(info.sizeBytes) }
        }
        assertNull(SentenceEngineSwitches.missingDownloadTarget(context, sentenceEngineV11 = true, secondOpinion = true))
    }

    // 追加（boss 截图）：完整档默认打勾最新 8 层 r6pro，6 层是旧版变体；用户只下打勾的别下错。
    @Test fun fullTierDefaultsToLatest8Layer() {
        val full = CandidateModelCatalog.models.first { it.id == CandidateModelCatalog.NGRAM }
        assertEquals("v10d-r6pro", full.recommendedVersion()?.version)
        assertEquals("v10d-r6pro", ModelManager.defaultDownloadVersion(full)?.version)
        val dr5 = full.versions.first { it.version == "v10d-dr5pro" }
        assertEquals("v10d-r6pro", dr5.variantOf)
        assertTrue(dr5.changelog.contains("6 层旧版"))
        assertTrue(full.recommendedVersion()!!.changelog.contains("最新 8 层"))
        // 没装、装着 6 层旧版：默认都打勾 8 层；装着 8 层打勾 8 层；亲手锁定旧版才打勾旧版。
        assertEquals("v10d-r6pro", full.defaultSelectedVersion(null, null))
        assertEquals("v10d-r6pro", full.defaultSelectedVersion("v10d-dr5pro", null))
        assertEquals("v10d-r6pro", full.defaultSelectedVersion("v10d-r6pro", null))
        assertEquals("v10d-dr5pro", full.defaultSelectedVersion("v10d-dr5pro", "v10d-dr5pro"))
    }

    // 追加（boss 截图）：点 8 层下载，6 层卡片不显示进度；自动排队的那份也不跟着一起下。
    @Test fun onlyClickedVersionShowsProgressAndAutoDoesNotFollow() {
        assertTrue(com.kingzcheung.xime.ui.settings.modelVersionShowsProgress(
            "v10d-r6pro", "v10d-r6pro", "v10d-r6pro"))
        assertFalse(com.kingzcheung.xime.ui.settings.modelVersionShowsProgress(
            "v10d-r6pro", "v10d-dr5pro", "v10d-r6pro"))
        assertFalse(com.kingzcheung.xime.ui.settings.modelVersionShowsProgress(
            null, "v10d-dr5pro", "v10d-r6pro"))

        val full = CandidateModelCatalog.models.first { it.id == CandidateModelCatalog.NGRAM }
        val r6 = full.versions.first { it.version == "v10d-r6pro" }
        val dr5 = full.versions.first { it.version == "v10d-dr5pro" }
        // 自动排队下 6 层、等锁期间用户装好了 8 层：自动那份作废，不一起下不覆盖。
        assertTrue(ModelAutoUpdater.autoDownloadSupersededWhileWaiting(
            full, dr5, installedVersion = "v10d-r6pro", completionChangedWhileWaiting = true))
        // 没等锁/没装好：照常下。
        assertFalse(ModelAutoUpdater.autoDownloadSupersededWhileWaiting(
            full, dr5, installedVersion = "v10d-r6pro", completionChangedWhileWaiting = false))
        assertFalse(ModelAutoUpdater.autoDownloadSupersededWhileWaiting(
            full, r6, installedVersion = null, completionChangedWhileWaiting = true))
    }

    // 追加（boss）：切换已下载档不重下，共用文件复用。8/6 层共用 lm 只复用不下载，
    // 内容对不上的文件不复用；切回已下档文件全在缓存里时全部复用、一字节不下。
    @Test fun switchingVersionsReusesSharedAndCachedFiles() {
        val lm = ModelFile("t9_ngram.lm", "not-a-download-url", hash("shared-lm"), 9)
        val onnx8 = ModelFile("t9_rerank.onnx", "not-a-download-url", hash("onnx-8"), 6)
        val target8 = ModelVersion("v8", files = listOf(lm, onnx8))
        // 当前存档是 6 层：lm 相同、onnx 不同。切 8 层只复用 lm，onnx 才需要下。
        val archive6 = temporary.newFolder().apply {
            File(this, "t9_ngram.lm").writeText("shared-lm")
            File(this, "t9_rerank.onnx").writeText("onnx-6")
        }
        val staging = temporary.newFolder()
        val reused = ModelDownloader.seedReusableFiles(target8, staging, listOf(archive6))
        assertEquals(setOf("t9_ngram.lm"), reused)
        assertEquals("shared-lm", File(staging, "t9_ngram.lm").readText())
        assertFalse(File(staging, "t9_rerank.onnx").exists())

        // 8 层下过、文件在版本缓存里：切回去全部复用，不用联网。
        val cache8 = temporary.newFolder().apply {
            File(this, "t9_ngram.lm").writeText("shared-lm")
            File(this, "t9_rerank.onnx").writeText("onnx-8")
        }
        val staging2 = temporary.newFolder()
        assertEquals(setOf("t9_ngram.lm", "t9_rerank.onnx"),
            ModelDownloader.seedReusableFiles(target8, staging2, listOf(cache8, archive6)))
        assertEquals("onnx-8", File(staging2, "t9_rerank.onnx").readText())
    }
}
