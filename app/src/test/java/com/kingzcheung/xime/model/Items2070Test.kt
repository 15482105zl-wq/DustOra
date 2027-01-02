package com.kingzcheung.xime.model

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.feedback.Feedbacks
import com.kingzcheung.xime.rime.DeploymentFallback
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SchemaManifestManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.MissingNoticeOncePerBoot
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 2.0.70 条 1-15：每条至少一个能在旧代码上失败的测试（行为或源码扫描）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Items2070Test {
    @get:Rule val temporary = TemporaryFolder()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun source(path: String): String {
        val candidates = listOf(File("src/main/java/$path"), File("app/src/main/java/$path"))
        return candidates.first { it.isFile }.readText()
    }

    private fun allMainSources(): List<Pair<String, String>> {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        return root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }
            .map { it.path to it.readText() }.toList()
    }

    /** 条 1：registry/manifest 不许 writeText 直写，updateBuiltinAssets 整段进部署锁。 */
    @Test fun item1RegistryManifestNeverWrittenDirectly() {
        val offenders = allMainSources().flatMap { (path, text) ->
            text.lines().filter {
                Regex("""(registry|manifest)\w*\.write(Text|Bytes)\(""").containsMatchIn(it) ||
                    Regex("""get(Registry|Manifest)File\([^)]*\)\.write(Text|Bytes)\(""").containsMatchIn(it)
            }.map { "$path: $it" }
        }
        assertTrue("registry/manifest 直写残留：$offenders", offenders.isEmpty())
        val helper = source("com/kingzcheung/xime/rime/RimeConfigHelper.kt")
        assertTrue(helper.contains("synchronized(deploymentLock) { updateBuiltinAssetsLocked"))
        assertTrue(helper.contains("SchemaManifestManager.writeJsonAtomic(registryFile"))
        assertTrue(helper.contains("SchemaManifestManager.writeJsonAtomic(manifestFile"))
    }

    /** 条 2：部署抛非取消异常先记一次失败再抛出；取消不记；成功不记。 */
    @Test fun item2DeploymentExceptionIsRecordedOnceAndRethrown() = runBlocking {
        var noted = 0
        val failure = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                RimeConfigHelper.deploymentRound(cleanup = {}, onException = { noted++ }) {
                    error("boom")
                }
            }
        }
        assertEquals("boom", failure.message)
        assertEquals(1, noted)

        noted = 0
        assertThrows(CancellationException::class.java) {
            runBlocking {
                RimeConfigHelper.deploymentRound(cleanup = {}, onException = { noted++ }) {
                    throw CancellationException("stop")
                }
            }
        }
        assertEquals(0, noted)

        val ok = RimeConfigHelper.deploymentRound(cleanup = {}, onException = { noted++ }) { 42 }
        assertEquals(42, ok)
        assertEquals(0, noted)
        // 四条部署路和直接调用都接了记账。
        val helper = source("com/kingzcheung/xime/rime/RimeConfigHelper.kt")
        assertTrue(helper.split("onException = { note.noteException() }").size - 1 >= 4)
        assertTrue(helper.contains("if (noteRoundResult) runCatching { DeploymentFallback.noteResult(context, false) }"))
    }

    private fun installPackage(packageId: String, fileName: String, content: String) = runBlocking {
        val staged = File(app.cacheDir, "staged-$packageId").apply { mkdirs() }
        File(staged, fileName).writeText(content)
        SchemaManifestManager.installStagedFiles(app, packageId, "test", "1", true, staged, listOf(fileName))
    }

    /** 条 3：清单文件在注册表缺条目不许报成功，文件和清单都留着能重试。 */
    @Test fun item3UninstallMissingRegistryEntryFails() = runBlocking {
        installPackage("pkg2070missing", "missing2070.schema.yaml", "schema: missing2070")
        val registryFile = SchemaManifestManager.getRegistryFile(app)
        val registry = org.json.JSONObject(registryFile.readText())
        registry.getJSONObject("files").remove("missing2070.schema.yaml")
        registryFile.writeText(registry.toString())
        val result = SchemaManifestManager.uninstallWithManifest(app, "pkg2070missing")
        assertFalse(result.message, result.success)
        assertTrue(result.message.contains("缺条目"))
        assertTrue(File(SchemaManager.getRimeDir(app), "missing2070.schema.yaml").isFile)
        assertNotNull(SchemaManifestManager.loadManifest(app, "pkg2070missing"))
    }

    /** 条 3：文件删不掉报失败并回滚，注册表和清单恢复卸载前。 */
    @Test fun item3UninstallDeleteFailureRollsBack() = runBlocking {
        installPackage("pkg2070delete", "delete2070.schema.yaml", "schema: delete2070")
        val target = File(SchemaManager.getRimeDir(app), "delete2070.schema.yaml")
        assertTrue(target.delete())
        // 目标变成非空目录：delete() 必然失败。
        File(target, "inner.txt").apply { parentFile.mkdirs(); writeText("x") }
        val registryBefore = SchemaManifestManager.loadRegistry(app).toString()
        val result = SchemaManifestManager.uninstallWithManifest(app, "pkg2070delete")
        assertFalse(result.message, result.success)
        assertTrue(result.message.contains("删不掉"))
        assertEquals(registryBefore, SchemaManifestManager.loadRegistry(app).toString())
        assertNotNull(SchemaManifestManager.loadManifest(app, "pkg2070delete"))
        assertTrue(File(target, "inner.txt").isFile)
    }

    /** 条 3/4：卸载读判定写删整段进锁；收尾同一把 packageMutex；备份复制进锁原子写。 */
    @Test fun item34UninstallAndCleanupHoldLocks() {
        val manifest = source("com/kingzcheung/xime/settings/SchemaManifestManager.kt")
        val uninstall = manifest.substringAfter("fun uninstallWithManifestLocked")
            .substringBefore("removeBuildArtifacts")
        assertTrue(uninstall.contains("CustomYamlLock.locked {"))
        assertTrue(uninstall.indexOf("CustomYamlLock.locked") < uninstall.indexOf("manifestFile.readText()"))
        val backup = manifest.substringAfter("fun copyToBuiltinBackup").substringBefore("\n    /**")
        assertTrue(backup.contains("CustomYamlLock.locked"))
        assertTrue(backup.contains("CellDictionaryStore.copyAtomic"))
        val manager = source("com/kingzcheung/xime/settings/SchemaManager.kt")
        val uninstallPackage = manager.substringAfter("suspend fun uninstallPackage")
            .substringBefore("suspend fun deleteSchemaFiles")
        assertTrue(uninstallPackage.contains("packageMutex.withLock"))
        assertTrue(uninstallPackage.contains("uninstallWithManifestLocked"))
        assertTrue(uninstallPackage.indexOf("packageMutex.withLock") <
            uninstallPackage.indexOf("removeInstalledMarketId"))
    }

    /** 条 5：占位按模型 id 带版本，另一版拒绝并说明；条 6：等确认占位同理。 */
    @Test fun item56ClaimRejectsOtherVersionWithExplanation() {
        val claims = ModelDownloadClaims()
        val claim = claims.tryClaim("model-x", "v2")
        assertNotNull(claim)
        assertNull(claims.tryClaim("model-x", "v1"))
        assertNull(claims.tryClaim("model-x", "v2"))
        val rejection = ModelManager.downloadClaimRejection("整句模型", "v2", "v1")
        assertTrue(rejection.contains("v2"))
        assertTrue(rejection.contains("等这一版下完"))
        // 弹窗期间占位保存点击时解析的版本，确认凭令牌。
        val version = ModelVersion("v2")
        val pending = com.kingzcheung.xime.viewmodel.PendingMeteredDownload(
            "model-x", "整句模型", 100L, version, false, claim = claim)
        assertEquals("v2", pending.version?.version)
        assertTrue(claims.isHeld(pending.claim!!))
        val vm = source("com/kingzcheung/xime/viewmodel/ModelManagementViewModel.kt")
        assertTrue(vm.contains("PendingMeteredDownload(modelId, item.model.name, bytes, target"))
        assertTrue(vm.contains("tryClaimDownload(modelId, target.version)"))
    }

    /** 条 7：切档和开关同一带序号队列，最后一次点击为准，被盖掉的回调不报成功。 */
    @Test fun item7SwitchAndTierShareSequencedQueueLastClickWins() {
        val outcomes = CopyOnWriteArrayList<String>()
        val done = CountDownLatch(3)
        SentenceEngineSwitches.request(app, sentenceEngineV11 = true, secondOpinion = true) {
            outcomes += "switch-on:${it.applied}"; done.countDown()
        }
        SentenceEngineSwitches.switchToTier(app, CandidateModelCatalog.NGRAM_V11_FLAGSHIP) {
            outcomes += "tier:${it.applied}"; done.countDown()
        }
        SentenceEngineSwitches.request(app, sentenceEngineV11 = false, secondOpinion = false) {
            outcomes += "switch-off:${it.applied}"; done.countDown()
        }
        assertTrue("回调没到齐：$outcomes", done.await(10, TimeUnit.SECONDS))
        assertEquals(listOf("switch-on:false", "tier:false", "switch-off:true"), outcomes.toList())
        assertFalse(SettingsPreferences.sentenceEngineV11(app))
        assertFalse(SettingsPreferences.secondOpinionEnabled(app))
    }

    /** 条 8：卸载取消待执行开关请求，300ms 后不顶回打开；占位令牌作废下不回来。 */
    @Test fun item8CancelPendingSwitchAndClaimInvalidation() {
        SettingsPreferences.setSentenceEngineV11(app, false)
        val outcomes = CopyOnWriteArrayList<Boolean>()
        SentenceEngineSwitches.request(app, sentenceEngineV11 = true, secondOpinion = false) {
            outcomes += it.applied
        }
        SentenceEngineSwitches.cancelPending()
        Thread.sleep(600)
        assertEquals(listOf(false), outcomes.toList())
        assertFalse(SettingsPreferences.sentenceEngineV11(app))

        val claims = ModelDownloadClaims()
        val claim = claims.tryClaim("model-y", "v1")!!
        claims.invalidate("model-y")
        assertFalse(claims.isHeld(claim))
        val manager = source("com/kingzcheung/xime/model/ModelManager.kt")
        assertTrue(manager.contains("SentenceEngineSwitches.cancelPending()"))
        assertTrue(manager.contains("cancelDownload(model.id)"))
    }

    /** 条 9：对账下沉 importBackup，本地与网盘共用；网盘恢复走 importBackup。 */
    @Test fun item9ReconcileInsideImportBackupSharedByWebDav() {
        val backup = source("com/kingzcheung/xime/settings/BackupManager.kt")
        val importBackup = backup.substringAfter("suspend fun importBackup")
            .substringBefore("internal fun rollbackFailureMessage")
        assertTrue(importBackup.contains("MissingModels.reconcileAfterBackupImport(context)"))
        val webdav = source("com/kingzcheung/xime/ui/settings/WebDavSettingsScreen.kt")
        assertTrue(webdav.contains("BackupManager.importBackup(context, bytes)"))
        assertTrue(webdav.contains("MissingModelsAfterImportDialog"))
        val local = source("com/kingzcheung/xime/ui/settings/BackupSettingsScreen.kt")
        assertFalse(local.contains("MissingModels.reconcileAfterBackupImport(context)"))
    }

    /** 条 10：点以后再说记下待下载清单，开关关着首页/键盘读的 missing() 仍提醒。 */
    @Test fun item10PendingMissingStillRemindedAfterSwitchOff() {
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        MissingModels.recordPending(app, listOf(
            MissingModels.Missing(MissingModels.Kind.NEW_ENGINE,
                CandidateModelCatalog.NGRAM_V11_SMALL, "缺新引擎整句模型", "缺新引擎模型，点这里下载")))
        assertTrue(MissingModels.pendingKinds(app).contains(MissingModels.Kind.NEW_ENGINE))
        val missing = MissingModels.missing(app)
        assertTrue("待下载项应继续提醒：$missing",
            missing.any { it.kind == MissingModels.Kind.NEW_ENGINE })
    }

    /** 条 11：弹窗文案按实际缺什么、关了什么写，缺多个全列；现在下载逐个下完不只第一个。 */
    @Test fun item11DialogTextAndDownloadAllSequentially() = runBlocking {
        val missing = listOf(
            MissingModels.Missing(MissingModels.Kind.NEW_ENGINE, "no-such-1", "缺新引擎整句模型", "x"),
            MissingModels.Missing(MissingModels.Kind.VOICE, "no-such-2", "缺语音模型", "x"),
        )
        val text = MissingModels.importDialogText(
            MissingModels.ReconcileResult(missing, turnedOffV11 = true, turnedOffSecond = false))
        assertTrue(text.contains("缺新引擎整句模型"))
        assertTrue(text.contains("缺语音模型"))
        assertTrue(text.contains("新整句引擎开关已先关掉"))
        assertFalse(text.contains("长句第二意见"))
        val noSwitch = MissingModels.importDialogText(MissingModels.ReconcileResult(missing))
        assertFalse(noSwitch.contains("已先关掉"))
        // 逐个下：两个都试（模型不存在都进 failed），不只下第一个就停。
        val outcome = MissingModels.downloadMissing(app, missing)
        assertEquals(2, outcome.failed.size)
        assertTrue(outcome.downloaded.isEmpty())
    }

    /** 条 12：新整句引擎关着时不催第二意见；对账也不替用户关第二意见开关。 */
    @Test fun item12SecondOpinionNotPushedWhenEngineOff() {
        val off = MissingModels.missing(
            sentencePresent = true, sentenceEngineV11 = false, v11Present = false,
            secondOpinion = true, secondOpinionPresent = false,
            voicePresent = true, bundledModels = true)
        assertTrue(off.none { it.kind == MissingModels.Kind.SECOND_OPINION })
        val on = MissingModels.missing(
            sentencePresent = true, sentenceEngineV11 = true, v11Present = true,
            secondOpinion = true, secondOpinionPresent = false,
            voicePresent = true, bundledModels = true)
        assertTrue(on.any { it.kind == MissingModels.Kind.SECOND_OPINION })
        assertEquals(false to false, MissingModels.switchesToTurnOff(
            sentenceEngineV11 = false, v11Present = false,
            secondOpinion = true, secondOpinionPresent = false))
    }

    /** 条 13：装卸失败不吞、不仍说已关；开关落盘 commit。 */
    @Test fun item13ReconcileFailureNotClaimedAsTurnedOffAndCommit() {
        val text = MissingModels.importDialogText(MissingModels.ReconcileResult(
            missing = listOf(MissingModels.Missing(
                MissingModels.Kind.NEW_ENGINE, "x", "缺新引擎整句模型", "x")),
            turnedOffV11 = false, failure = "模型装卸未到位，请在模型中心检查整句模型"))
        assertTrue(text.contains("装卸未到位"))
        assertFalse(text.contains("已先关掉"))
        val missing = source("com/kingzcheung/xime/model/MissingModels.kt")
        assertTrue(missing.contains("turnedOffV11 = turnOffV11 && done"))
        assertFalse(missing.contains("runCatching { CandidateModelAssets.installAvailable(context) }\n            ModelManager"))
        val prefs = source("com/kingzcheung/xime/settings/SettingsPreferences.kt")
        assertTrue(prefs.contains("putBoolean(KEY_SENTENCE_ENGINE_V11, enabled).commit()"))
        assertTrue(prefs.contains("putBoolean(KEY_SECOND_OPINION_ENABLED, enabled).commit()"))
    }

    /** 条 14：失败计数先存后清；首页返回刷新；键盘同项每开机一次；缓存单文件失败不连累。 */
    @Test fun item14SmallItems() {
        val fallback = source("com/kingzcheung/xime/rime/DeploymentFallback.kt")
        val recordFailure = fallback.substringAfter("fun recordFailure")
        assertTrue(recordFailure.indexOf("putInt(KEY_FAILURES, failures).commit()") <
            recordFailure.indexOf("restoreSnapshot"))
        val recordSuccess = fallback.substringAfter("fun recordSuccess")
            .substringBefore("fun recordFailure")
        assertTrue(recordSuccess.indexOf("snapshotCurrent") <
            recordSuccess.indexOf("remove(KEY_FAILURES)"))

        val home = source("com/kingzcheung/xime/ui/settings/SettingsMainScreen.kt")
        assertTrue(home.contains("LaunchedEffect(installedRevision, downloadStates)"))

        val voice = MissingModels.Missing(MissingModels.Kind.VOICE, "v", "缺语音模型", "x")
        val sentence = MissingModels.Missing(MissingModels.Kind.SENTENCE, "s", "缺整句模型", "x")
        // 同一开机内 pick 不重复返回同一项（2.0.71 条 7 起按开机次数持久化）。
        var stored: Pair<Int, Set<MissingModels.Kind>>? = null
        val store = object : MissingNoticeOncePerBoot.Store {
            override fun read() = stored
            override fun write(bootCount: Int, shown: Set<MissingModels.Kind>) { stored = bootCount to shown }
        }
        val first = MissingNoticeOncePerBoot.pick(listOf(voice, sentence), 7, store)
        val second = MissingNoticeOncePerBoot.pick(listOf(voice, sentence), 7, store)
        assertTrue(first == null || second == null || first.kind != second.kind)
        assertNull(MissingNoticeOncePerBoot.pick(listOfNotNull(first, second), 7, store))

        // 缓存：b.bin 目标是非空目录必然失败，a.bin 照常留进缓存。
        val archive = temporary.newFolder("archive")
        val runtime = temporary.newFolder("runtime")
        val cache = temporary.newFolder("cache")
        File(archive, "a.bin").writeText("aaaa")
        File(archive, "b.bin").writeText("bbbb")
        File(cache, "b.bin/inner.txt").apply { parentFile.mkdirs(); writeText("x") }
        val version = ModelVersion("v1", files = listOf(
            ModelFile("a.bin", "", "", 4), ModelFile("b.bin", "", "", 4)))
        val cached = ModelDownloader.cacheVersionFiles(archive, runtime, cache, version)
        assertEquals(setOf("a.bin"), cached)
        assertEquals("aaaa", File(cache, "a.bin").readText())
    }

    /** 条 14 行为：连着两轮失败计数落盘并回退成功后清零。 */
    @Test fun item14FailureCountPersistedThenClearedAfterRestore() {
        val prefs = SettingsPreferences.getPrefsPublic(app)
        val rime = File(app.filesDir, "rime").apply { mkdirs() }
        val snapshot = File(app.filesDir, "config-fallback").apply { mkdirs() }
        File(snapshot, "default.custom.yaml").writeText("snapshot")
        File(rime, "default.custom.yaml").writeText("broken")
        prefs.edit().putInt("deployment_consecutive_failures", 1).commit()
        assertTrue(DeploymentFallback.recordFailure(app))
        assertEquals("snapshot", File(rime, "default.custom.yaml").readText())
        assertEquals(0, prefs.getInt("deployment_consecutive_failures", 0))
    }

    /** 条 15：反馈页返回刷新、installCandidateModel 对 Error 回滚、崩溃重入原子、退出记录上限放宽。 */
    @Test fun item15SmallItems() {
        assertTrue(Feedbacks.EXIT_REASONS_LIMIT > 20)
        val feedback = source("com/kingzcheung/xime/ui/settings/FeedbackScreen.kt")
        assertTrue(feedback.contains("repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {\n            crashNoticeAt"))
        val candidate = source("com/kingzcheung/xime/model/CandidateModelAssets.kt")
        val install = candidate.substringAfter("internal fun installCandidateModel")
        assertTrue(install.contains("catch (error: Throwable)"))
        val application = source("com/kingzcheung/xime/XimeApplication.kt")
        assertTrue(application.contains("AtomicBoolean(false)"))
        assertTrue(application.contains("compareAndSet(false, true)"))

        // Error 也回滚：已发布的新文件在 Error 时撤掉、旧文件恢复。
        val sourceDir = temporary.newFolder("src2070")
        val runtime = temporary.newFolder("runtime2070")
        File(sourceDir, "a.bin").writeText("new-a")
        File(sourceDir, "b.bin").writeText("new-b")
        File(runtime, "b.bin").writeText("old-b!")
        val version = ModelVersion("v1", files = listOf(
            ModelFile("a.bin", "", "eb087a81ad5b9b33e836750b8ca913107257aa6a4ad6c98b6b3806ad931c6f0d", 5),
            ModelFile("b.bin", "", "6ae725813d3c3aaaa1bcd8b15c4707b4f5aa2a529ea089af5d350e14c21c4647", 5)))
        assertThrows(AssertionError::class.java) {
            installCandidateModel(sourceDir, runtime, version) { _, _ -> throw AssertionError("boom") }
        }
        assertFalse(File(runtime, "a.bin").exists())
        assertEquals("old-b!", File(runtime, "b.bin").readText())
    }
}
