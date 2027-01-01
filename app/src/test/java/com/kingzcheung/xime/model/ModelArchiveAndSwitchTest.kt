package com.kingzcheung.xime.model

import android.content.Context
import android.content.SharedPreferences
import com.kingzcheung.xime.settings.SettingsPreferences
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.*

/** 移植复查一：模型存档与开关 4 件（非生效组删存档、删档开关对账、开关标记与残留、切换防抖回滚）。 */
class ModelArchiveAndSwitchTest {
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

    /** 条1：rime/ 里有认不出的同名文件（生效组那份）时，只删认得出的，存档照常删。 */
    @Test fun unknownRuntimeFileDoesNotBlockDeletingTheArchive() {
        val context = Stores(temporary.newFolder()).context()
        val version = ModelVersion("fixture", files = listOf(
            ModelFile("t9_fixture.lm", "not-a-download-url", hash("model"), 5),
            ModelFile("t9_fixture.onnx", "not-a-download-url", hash("rerank"), 6),
        ))
        val model = ModelInfo("candidate-fixture-${System.nanoTime()}", "fixture", "",
            ModelCategory.CANDIDATE, listOf(version))
        val runtime = File(context.filesDir, "rime").apply { mkdirs() }
        val mine = File(runtime, "t9_fixture.lm").apply { writeText("model") }
        val otherGroups = File(runtime, "t9_fixture.onnx").apply { writeText("other!") }
        val archive = ModelStorage.getModelDir(context, model.id).apply {
            mkdirs(); File(this, "t9_fixture.lm").writeText("model")
        }

        assertTrue(ModelManager.deleteModel(context, model))
        assertFalse(mine.exists())
        assertEquals("other!", otherGroups.readText())
        assertFalse(archive.exists())
    }

    @Test fun runtimeFilesToRemoveOnlyTakesRecognisedUnsharedFiles() {
        val names = listOf("mine.lm", "unknown.lm", "shared.vocab", "absent.onnx")
        val removable = runtimeFilesToRemove(names,
            exists = { it != "absent.onnx" },
            matchesMine = { it == "mine.lm" || it == "shared.vocab" },
            matchesEffectiveOther = { it == "shared.vocab" })
        assertEquals(listOf("mine.lm"), removable)
    }

    /** 条2：删档开关对账的纯判定。 */
    @Test fun deletingLastV11OrSecondOpinionTurnsItsSwitchOff() {
        val v11 = CandidateModelCatalog.NGRAM_V11_LITE
        val second = CandidateModelCatalog.SECOND_OPINION
        assertEquals(true to false, switchesToTurnOffAfterDelete(v11, true, true,
            anyV11Downloaded = false, secondOpinionDownloaded = true))
        // 同组还有存档：开关不动，installAvailable 装上那一档。
        assertEquals(false to false, switchesToTurnOffAfterDelete(v11, true, true,
            anyV11Downloaded = true, secondOpinionDownloaded = true))
        assertEquals(false to true, switchesToTurnOffAfterDelete(second, true, true,
            anyV11Downloaded = true, secondOpinionDownloaded = false))
        // 删现行档位不动新引擎开关；开关本就关着不重复关。
        assertEquals(false to false, switchesToTurnOffAfterDelete(
            CandidateModelCatalog.NGRAM_LITE, true, true,
            anyV11Downloaded = false, secondOpinionDownloaded = false))
        assertEquals(false to false, switchesToTurnOffAfterDelete(v11, false, false,
            anyV11Downloaded = false, secondOpinionDownloaded = false))
    }

    /** 条2+4：从 deleteModel 直删第二意见（存储清理/向导同路），开关自动关、标记撤下、残留不生效。 */
    @Test fun deletingSecondOpinionDirectlyTurnsSwitchOffAndDropsMarker() {
        val context = Stores(temporary.newFolder()).context()
        SettingsPreferences.setSentenceEngineV11(context, true)
        SettingsPreferences.setSecondOpinionEnabled(context, true)
        val runtime = File(context.filesDir, "rime").apply { mkdirs() }
        // 认不出的残留删不掉，靠标记挡原生加载。
        val residual = File(runtime, "t9_second.onnx").apply { writeText("residual") }
        File(runtime, CandidateModelAssets.SECOND_OPINION_MARKER).writeText("1\n")
        val archive = ModelStorage.getModelDir(context, CandidateModelCatalog.SECOND_OPINION).apply {
            mkdirs(); File(this, "t9_second.onnx").writeText("archive")
        }
        val model = ModelManager.getModel(CandidateModelCatalog.SECOND_OPINION)!!

        assertTrue(ModelManager.deleteModel(context, model))
        assertFalse(archive.exists())
        assertTrue(SettingsPreferences.sentenceEngineV11(context))
        assertFalse(SettingsPreferences.secondOpinionEnabled(context))
        assertTrue(File(runtime, CandidateModelAssets.SENTENCE_V11_MARKER).isFile)
        assertFalse(File(runtime, CandidateModelAssets.SECOND_OPINION_MARKER).exists())
        assertEquals("residual", residual.readText())
    }

    /** 2.0.67 第一件：开关开着时唯一 v11 档是正在用的，不能卸；关掉开关后成非生效组存档，能卸。 */
    @Test fun deletingLastV11TierTurnsNewEngineOff() {
        val context = Stores(temporary.newFolder()).context()
        SettingsPreferences.setSentenceEngineV11(context, true)
        SettingsPreferences.setSecondOpinionEnabled(context, true)
        val model = ModelManager.getModel(CandidateModelCatalog.NGRAM_V11_LITE)!!
        val archive = ModelStorage.getModelDir(context, CandidateModelCatalog.NGRAM_V11_LITE).apply {
            mkdirs()
            // 按目录里记录的大小造稀疏文件，算真装好的一档（唯一已装档才受保护）。
            model.downloadableVersions.first().files.forEach { info ->
                java.io.RandomAccessFile(File(this, info.name), "rw").use { it.setLength(info.sizeBytes) }
            }
        }

        val refused = ModelManager.deleteModelResult(context, model)
        assertFalse(refused.success)
        assertTrue(refused.message.contains("唯一") || refused.message.contains("正在用"))
        assertTrue(archive.exists())
        // 关掉新引擎开关：这一档成非生效组存档，可以卸载，标记撤下。
        SentenceEngineSwitches.applyNow(context, sentenceEngineV11 = false, secondOpinion = false)
        assertTrue(ModelManager.deleteModel(context, model))
        assertFalse(archive.exists())
        assertFalse(SettingsPreferences.sentenceEngineV11(context))
        val runtime = File(context.filesDir, "rime")
        assertFalse(File(runtime, CandidateModelAssets.SENTENCE_V11_MARKER).exists())
        assertFalse(File(runtime, CandidateModelAssets.SECOND_OPINION_MARKER).exists())
    }

    /** 条4：开关标记约定——存在即开，第二意见标记要两个开关都开。 */
    @Test fun switchMarkersMirrorBothSwitches() {
        val runtime = temporary.newFolder()
        assertTrue(CandidateModelAssets.syncSwitchMarkers(runtime, sentenceEngineV11 = true, secondOpinion = true))
        assertEquals("1\n", File(runtime, CandidateModelAssets.SENTENCE_V11_MARKER).readText())
        assertTrue(File(runtime, CandidateModelAssets.SECOND_OPINION_MARKER).isFile)

        assertTrue(CandidateModelAssets.syncSwitchMarkers(runtime, sentenceEngineV11 = true, secondOpinion = false))
        assertTrue(File(runtime, CandidateModelAssets.SENTENCE_V11_MARKER).isFile)
        assertFalse(File(runtime, CandidateModelAssets.SECOND_OPINION_MARKER).exists())

        // 第二意见开关开着但新引擎关了：标记不在，原生不加载残留。
        assertTrue(CandidateModelAssets.syncSwitchMarkers(runtime, sentenceEngineV11 = false, secondOpinion = true))
        assertFalse(File(runtime, CandidateModelAssets.SENTENCE_V11_MARKER).exists())
        assertFalse(File(runtime, CandidateModelAssets.SECOND_OPINION_MARKER).exists())
    }

    /** 条4：切换装卸成功写标记；装卸失败回滚开关并明说。 */
    @Test fun switchApplyWritesMarkersAndRollsBackOnFailure() {
        val context = Stores(temporary.newFolder()).context()
        val applied = SentenceEngineSwitches.applyNow(context, sentenceEngineV11 = true, secondOpinion = true)
        assertTrue(applied.applied)
        // 2.0.68 开关引导下载：开关开着但一档 v11 都没下载，装卸算成功、同时报缺哪一档引导去下载，不再是无话可说。
        assertTrue(applied.message!!.contains("还没下载"))
        assertEquals(CandidateModelCatalog.NGRAM_V11_SMALL, applied.missingModelId)
        assertTrue(SettingsPreferences.sentenceEngineV11(context))
        val runtime = File(context.filesDir, "rime")
        assertTrue(File(runtime, CandidateModelAssets.SECOND_OPINION_MARKER).isFile)

        // rime 被同名普通文件占住，打开时标记写不进去 = 装卸失败，开关恢复到切换前（关/关）。
        val brokenRoot = temporary.newFolder()
        File(brokenRoot, "rime").writeText("not a directory")
        val broken = Stores(brokenRoot).context()
        val failed = SentenceEngineSwitches.applyNow(broken, sentenceEngineV11 = true, secondOpinion = true)
        assertFalse(failed.applied)
        assertFalse(failed.sentenceEngineV11 || failed.secondOpinion)
        assertFalse(SettingsPreferences.sentenceEngineV11(broken))
        assertFalse(SettingsPreferences.secondOpinionEnabled(broken))
        assertTrue(failed.message!!.contains("已恢复"))
    }

    /** 条4+2.0.70 条7：快切只执行最后一次；被盖掉的回调 applied=false，不报成功。 */
    @Test fun rapidSwitchRequestsCoalesceToTheLastOne() {
        val context = Stores(temporary.newFolder()).context()
        val outcomes = CopyOnWriteArrayList<SentenceEngineSwitches.Outcome>()
        val done = CountDownLatch(3)
        repeat(3) { index ->
            SentenceEngineSwitches.request(context, sentenceEngineV11 = index != 1, secondOpinion = index == 0) {
                outcomes += it
                done.countDown()
            }
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        Thread.sleep(500)
        assertEquals(3, outcomes.size)
        assertEquals(2, outcomes.count { !it.applied })
        val last = outcomes.single { it.applied }
        assertTrue(last.sentenceEngineV11)
        assertFalse(last.secondOpinion)
        assertTrue(SettingsPreferences.sentenceEngineV11(context))
        assertFalse(SettingsPreferences.secondOpinionEnabled(context))
    }

    /** 2.0.68 切档：没下载的档不给切、不动开关；非整句项不给切。 */
    @Test fun switchingToUndownloadedTierIsRefused() {
        val context = Stores(temporary.newFolder()).context()
        val outcome = SentenceEngineSwitches.switchTierNow(
            context, CandidateModelCatalog.NGRAM_V11_FLAGSHIP)
        assertFalse(outcome.applied)
        assertTrue(outcome.message!!.contains("还没下载"))
        assertFalse(SettingsPreferences.sentenceEngineV11(context))
        assertNull(SettingsPreferences.preferredSentenceTier(context, true))

        val notTier = SentenceEngineSwitches.switchTierNow(
            context, CandidateModelCatalog.SECOND_OPINION)
        assertFalse(notTier.applied)
        assertFalse(SettingsPreferences.sentenceEngineV11(context))
    }

    /**
     * 2.0.68 切档装卸失败回滚：存档大小对、内容不对（哈希验不过）时切不过去，
     * 开关和选定档恢复到切换前，不留「开关开着、档没生效」的半切换状态，也不重新下载。
     */
    @Test fun failedTierSwitchRollsBackSwitchAndPreference() {
        val context = Stores(temporary.newFolder()).context()
        SettingsPreferences.setPreferredSentenceTier(
            context, true, CandidateModelCatalog.NGRAM_V11_SMALL)
        val model = ModelManager.getModel(CandidateModelCatalog.NGRAM_V11_LITE)!!
        val archive = ModelStorage.getModelDir(context, CandidateModelCatalog.NGRAM_V11_LITE).apply {
            mkdirs()
            model.downloadableVersions.first().files.forEach { info ->
                java.io.RandomAccessFile(File(this, info.name), "rw").use { it.setLength(info.sizeBytes) }
            }
        }

        val outcome = SentenceEngineSwitches.switchTierNow(
            context, CandidateModelCatalog.NGRAM_V11_LITE)
        assertFalse(outcome.applied)
        assertTrue(outcome.message!!.contains("已恢复"))
        assertFalse(SettingsPreferences.sentenceEngineV11(context))
        assertEquals(CandidateModelCatalog.NGRAM_V11_SMALL,
            SettingsPreferences.preferredSentenceTier(context, true))
        // 存档原样保留：切换失败不删已下载的档，下次修好还能切。
        assertTrue(archive.exists())
    }
}
