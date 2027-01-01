package com.kingzcheung.xime.model

import android.content.Context
import android.content.SharedPreferences
import com.kingzcheung.xime.settings.MarketVersionStore
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.*

/** 2.0.69 第5-8条：点哪下哪、同步占位、切换不重下、切档不被开关合并覆盖。 */
class ModelSwitch2069ItemsTest {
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

    private fun fixture(id: String): Pair<ModelInfo, Pair<ModelVersion, ModelVersion>> {
        val v1 = ModelVersion("v1", files = listOf(
            ModelFile("shared.bin", "unused", hash("shared"), 6),
            ModelFile("unique.bin", "unused", hash("old-unique"), 10),
        ))
        val v2 = ModelVersion("v2", files = listOf(
            ModelFile("shared.bin", "unused", hash("shared"), 6),
            ModelFile("unique.bin", "unused", hash("new!"), 4),
        ))
        return ModelInfo(id, "fixture", "", ModelCategory.OTHER, listOf(v2, v1)) to (v1 to v2)
    }

    /**
     * 第5+7条：旧版早就装着没进缓存，从安装包/导入装新版时进度挂新版这一版；
     * 覆盖前旧版进缓存、新版装完也进缓存，切回旧版文件全复用不重下。
     */
    @Test fun installLocalPublishesVersionAndCachesOldAndNew() = runBlocking {
        val context = Stores(temporary.newFolder()).context()
        val (model, versions) = fixture("fixture-2069-${System.nanoTime()}")
        val (v1, v2) = versions
        val archive = ModelStorage.getModelDir(context, model.id).apply { mkdirs() }
        File(archive, "shared.bin").writeText("shared")
        File(archive, "unique.bin").writeText("old-unique")
        MarketVersionStore.setModelVersion(context, model.id, "v1")
        assertFalse(ModelDownloader.versionCacheDir(context, model.id, "v1").exists())

        var versionDuringInstall: String? = null
        var stateDuringInstall: ModelDownloadState? = null
        ModelManager.installLocal(context, model, v2) { staging ->
            versionDuringInstall = ModelManager.downloadingVersions.value[model.id]
            stateDuringInstall = ModelManager.downloadStates.value[model.id]
            File(staging, "shared.bin").writeText("shared")
            File(staging, "unique.bin").writeText("new!")
        }

        assertEquals("v2", versionDuringInstall)
        assertTrue(stateDuringInstall is ModelDownloadState.Downloading)
        assertNull(ModelManager.downloadingVersions.value[model.id])
        assertTrue(ModelManager.downloadStates.value[model.id] is ModelDownloadState.Complete)
        assertEquals("old-unique",
            File(ModelDownloader.versionCacheDir(context, model.id, "v1"), "unique.bin").readText())
        assertEquals("new!",
            File(ModelDownloader.versionCacheDir(context, model.id, "v2"), "unique.bin").readText())

        // 切回旧版：缓存里文件齐全，复用清单全中，一字节不用下。
        val staging = temporary.newFolder()
        val reused = ModelDownloader.seedReusableFiles(v1, staging,
            listOf(ModelDownloader.versionCacheDir(context, model.id, "v1")))
        assertEquals(setOf("shared.bin", "unique.bin"), reused)
        assertEquals("old-unique", File(staging, "unique.bin").readText())
    }

    /** 第7条：缓存里同大小但内容不对的旧文件会被重新链，不顶掉正确内容；占用统计硬链接只算一次。 */
    @Test fun staleCacheFileIsRelinkedAndHardLinkCountedOnce() {
        val context = Stores(temporary.newFolder()).context()
        val (model, versions) = fixture("fixture-2069-${System.nanoTime()}")
        val (_, v2) = versions
        val archive = ModelStorage.getModelDir(context, model.id).apply { mkdirs() }
        File(archive, "shared.bin").writeText("shared")
        File(archive, "unique.bin").writeText("new!")
        val cache = ModelDownloader.versionCacheDir(context, model.id, "v2").apply { mkdirs() }
        File(cache, "unique.bin").writeText("bad!") // 同大小、内容错

        ModelDownloader.cacheInstalledVersion(context, model.id, v2)
        assertEquals("new!", File(cache, "unique.bin").readText())

        // 把缓存 shared 换成指向存档的硬链接：占用统计里这 6 字节已算过，不再重复计。
        val cacheShared = File(cache, "shared.bin")
        cacheShared.delete()
        Files.createLink(cacheShared.toPath(), File(archive, "shared.bin").toPath())
        val unique = ModelDownloader.versionCacheUniqueBytes(context, model.id, listOf(archive))
        // unique.bin 在单测里是复制（Os.link 桩），算独有 4 字节；shared 硬链接不重复算。
        assertEquals(4L, unique)
    }

    /** 第7条：归档型模型文件全在版本缓存时直接装，不联网下整个归档。 */
    @Test fun archiveModelFullyCachedInstallsWithoutNetwork() = runBlocking {
        val context = Stores(temporary.newFolder()).context()
        val version = ModelVersion("v1", archiveUrl = "https://invalid.example/model.tar.bz2",
            files = listOf(ModelFile("engine.bin", "", hash("engine"), 6)))
        val model = ModelInfo("fixture-archive-${System.nanoTime()}", "fixture", "",
            ModelCategory.OTHER, listOf(version))
        val cache = ModelDownloader.versionCacheDir(context, model.id, "v1").apply { mkdirs() }
        File(cache, "engine.bin").writeText("engine")

        val states = CopyOnWriteArrayList<ModelDownloadState>()
        ModelDownloader.downloadModel(context, model, { states += it }, version)

        assertTrue(states.last() is ModelDownloadState.Complete)
        assertEquals("engine", File(ModelStorage.getModelDir(context, model.id), "engine.bin").readText())
    }

    /** 第6条：同一模型第二次占位直接拒绝，释放后可再占；别的模型不受影响。
     * 2.0.70 条 5：占位下沉 ModelManager 并带版本号，另一版同样拒绝。 */
    @Test fun downloadClaimRejectsSecondClickUntilReleased() {
        val claims = ModelDownloadClaims()
        val first = claims.tryClaim("model-a", "v1")
        assertNotNull(first)
        assertNull(claims.tryClaim("model-a", "v1"))
        assertNull(claims.tryClaim("model-a", "v2"))
        assertTrue(claims.isClaimed("model-a"))
        assertEquals("v1", claims.claimedVersion("model-a"))
        assertNotNull(claims.tryClaim("model-b", "v1"))
        claims.release(first!!)
        assertFalse(claims.isClaimed("model-a"))
        assertNotNull(claims.tryClaim("model-a", "v2"))
    }

    /** 第8条：切档后马上切开关，切档回调不被合并覆盖；两个切档请求也都回调。 */
    @Test fun tierSwitchIsNotSwallowedBySwitchToggle() {
        val context = Stores(temporary.newFolder()).context()
        val outcomes = CopyOnWriteArrayList<String>()
        val done = CountDownLatch(3)
        SentenceEngineSwitches.switchToTier(context, CandidateModelCatalog.NGRAM_V11_FLAGSHIP) {
            outcomes += "tier1:${it.applied}"; done.countDown()
        }
        // 紧接着开关操作：以前共用防抖会把切档请求顶掉、回调永不到，按钮置灰约 20 秒。
        SentenceEngineSwitches.request(context, sentenceEngineV11 = false, secondOpinion = false) {
            outcomes += "switch:${it.applied}"; done.countDown()
        }
        SentenceEngineSwitches.switchToTier(context, CandidateModelCatalog.NGRAM_V11_LITE) {
            outcomes += "tier2:${it.applied}"; done.countDown()
        }
        assertTrue("回调没到齐：$outcomes", done.await(10, TimeUnit.SECONDS))
        assertEquals(3, outcomes.size)
        assertTrue(outcomes.any { it.startsWith("tier1:") })
        assertTrue(outcomes.any { it.startsWith("tier2:") })
        assertTrue(outcomes.any { it.startsWith("switch:") })
    }
}
