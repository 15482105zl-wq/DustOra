package com.kingzcheung.xime.model

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.rime.DeploymentFallback
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.rime.RimePaths
import com.kingzcheung.xime.settings.BackupManager
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SchemaManifestManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.viewmodel.sameVersionMergeAllowed
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 2.0.72 条 1-16：每条一个行为测试（走真实函数/状态，不扫源码字符串），
 * 在 2.0.71 代码上会失败（旧行为不对或新路径不存在）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Items2072Test {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun sha256(file: File) = MessageDigest.getInstance("SHA-256")
        .digest(file.readBytes()).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun clearPending() {
        SettingsPreferences.getPrefsPublic(app).edit()
            .remove("missing_models_pending").remove("missing_models_pending_switches").commit()
    }

    /** 假模型文件（只对大小）并硬链接进 rime/，装卸认同一份文件不验哈希。 */
    private fun fakeModelFiles(modelId: String) {
        val model = ModelManager.getModel(modelId) ?: return
        val version = model.downloadableVersions.firstOrNull() ?: return
        val dir = ModelStorage.getModelDir(app, modelId).apply { mkdirs() }
        val runtime = File(app.filesDir, "rime").apply { mkdirs() }
        for (file in version.files) {
            val target = File(dir, file.name)
            target.parentFile?.mkdirs()
            if (!target.isFile || target.length() != file.sizeBytes) {
                RandomAccessFile(target, "rw").use { it.setLength(file.sizeBytes) }
            }
            val runtimeFile = File(runtime, file.name)
            runtimeFile.parentFile?.mkdirs()
            if (!runtimeFile.exists()) {
                runCatching { Files.createLink(runtimeFile.toPath(), target.toPath()) }
                    .onFailure { target.copyTo(runtimeFile, overwrite = true) }
            }
        }
    }

    private fun fixtureModel(id: String): Pair<ModelInfo, ModelVersion> {
        val version = ModelVersion("v1", files = listOf(
            ModelFile("fixture.bin", "unused", hash("fixture"), 7)))
        return ModelInfo(id, "fixture", "", ModelCategory.OTHER, listOf(version)) to version
    }

    /** 条 1：本地导入（installLocal）完成调开回钩子，记下的开关自动打开。 */
    @Test fun item1InstallLocalReopensRecordedSwitches() = runBlocking {
        clearPending()
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        fakeModelFiles(CandidateModelCatalog.NGRAM_V11_SMALL)
        fakeModelFiles(CandidateModelCatalog.SECOND_OPINION)
        MissingModels.recordPendingSwitches(app,
            listOf(MissingModels.Kind.NEW_ENGINE, MissingModels.Kind.SECOND_OPINION))
        val (model, version) = fixtureModel("fixture-2072-${System.nanoTime()}")
        val failure = ModelManager.installLocal(app, model, version) { staging ->
            File(staging, "fixture.bin").writeText("fixture")
        }
        assertNull(failure)
        assertTrue("本地导入下好开关没开回", SettingsPreferences.sentenceEngineV11(app))
        assertTrue(SettingsPreferences.secondOpinionEnabled(app))
        assertTrue(MissingModels.pendingSwitches(app).isEmpty())
    }

    /** 条 2：装卸失败不清待办，失败原因返回并挂到下载状态显示。 */
    @Test fun item2InstallFailureKeepsPendingAndSurfaces() = runBlocking {
        clearPending()
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        fakeModelFiles(CandidateModelCatalog.NGRAM_V11_SMALL)
        fakeModelFiles(CandidateModelCatalog.SECOND_OPINION)
        MissingModels.recordPending(app, listOf(
            MissingModels.Missing(MissingModels.Kind.NEW_ENGINE, "x", "缺", "缺")))
        MissingModels.recordPendingSwitches(app, listOf(MissingModels.Kind.NEW_ENGINE))
        // 开关标记位置被非空目录占住：installAvailable 同步标记失败返回 false。
        val marker = File(app.filesDir, "rime/${CandidateModelAssets.SENTENCE_V11_MARKER}")
        marker.delete()
        marker.mkdirs(); File(marker, "block").writeText("x")
        try {
            val failure = MissingModels.reopenRecordedSwitchesIfReady(app)
            assertNotNull("装卸失败没报原因", failure)
            assertEquals("装卸失败把待办清了",
                setOf(MissingModels.Kind.NEW_ENGINE), MissingModels.pendingSwitches(app))
            assertTrue(MissingModels.pendingKinds(app).contains(MissingModels.Kind.NEW_ENGINE))
            // ModelManager 完成钩子不丢返回值：导入报告/下载状态带失败原因。
            SettingsPreferences.setSentenceEngineV11(app, false)
            val (model, version) = fixtureModel("fixture-2072b-${System.nanoTime()}")
            val importFailure = ModelManager.installLocal(app, model, version) { staging ->
                File(staging, "fixture.bin").writeText("fixture")
            }
            assertNotNull("导入完成把开回失败丢了", importFailure)
            assertTrue(ModelManager.downloadStates.value[model.id] is ModelDownloadState.Error)
            assertEquals(setOf(MissingModels.Kind.NEW_ENGINE), MissingModels.pendingSwitches(app))
        } finally {
            marker.deleteRecursively()
        }
    }

    /** 条 3：用户自己拨过某个开关，清掉它的待开回，另一个待办留着。 */
    @Test fun item3UserToggleClearsPendingSwitch() {
        clearPending()
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        fakeModelFiles(CandidateModelCatalog.SECOND_OPINION)
        MissingModels.recordPendingSwitches(app,
            listOf(MissingModels.Kind.NEW_ENGINE, MissingModels.Kind.SECOND_OPINION))
        // 用户亲手打开第二意见（新引擎仍关）：第二意见待办清掉，新引擎待办留着。
        val outcome = SentenceEngineSwitches.applyNow(app, sentenceEngineV11 = false, secondOpinion = true)
        assertTrue(outcome.message, outcome.applied)
        assertEquals(setOf(MissingModels.Kind.NEW_ENGINE), MissingModels.pendingSwitches(app))
        SettingsPreferences.setSecondOpinionEnabled(app, false)
    }

    /** 条 4：每次恢复对账先清旧待办；两项待办不随备份导出/导入。 */
    @Test fun item4ReconcileClearsOldPendingAndBackupStrips() {
        clearPending()
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        MissingModels.recordPending(app, listOf(
            MissingModels.Missing(MissingModels.Kind.SECOND_OPINION, "x", "缺", "缺")))
        MissingModels.recordPendingSwitches(app, listOf(MissingModels.Kind.SECOND_OPINION))
        // 没关任何开关也先清旧待办，不留过期记录。
        MissingModels.reconcileAfterBackupImport(app)
        assertTrue("旧待下载清单还在", MissingModels.pendingKinds(app).isEmpty())
        assertTrue("旧待开回还在", MissingModels.pendingSwitches(app).isEmpty())
        // 备份导出/导入共用的 stripDeviceState 剔掉两项本机待办，其余键保留。
        val json = JSONObject()
            .put("missing_models_pending", JSONObject().put("t", "ss").put("v", JSONArray(listOf("VOICE"))))
            .put("missing_models_pending_switches", JSONObject().put("t", "ss").put("v", JSONArray(listOf("NEW_ENGINE"))))
            .put("keep_me", JSONObject().put("t", "b").put("v", true))
        val stripped = JSONObject(BackupManager.stripDeviceState(json.toString()))
        assertFalse(stripped.has("missing_models_pending"))
        assertFalse(stripped.has("missing_models_pending_switches"))
        assertTrue(stripped.has("keep_me"))
    }

    /** 条 5：开回第二意见要求新引擎模型确实在，只看开关开着不算。 */
    @Test fun item5ReopenSecondRequiresV11Present() {
        assertEquals(false to false, MissingModels.switchesToReopen(
            setOf(MissingModels.Kind.SECOND_OPINION),
            v11Present = false, secondOpinionPresent = true, sentenceEngineV11On = true))
        assertEquals(false to true, MissingModels.switchesToReopen(
            setOf(MissingModels.Kind.SECOND_OPINION),
            v11Present = true, secondOpinionPresent = true, sentenceEngineV11On = true))
    }

    /** 条 6：只剩第二意见待办时关新引擎不删待下载项；手动打开新引擎调开回。 */
    @Test fun item6SecondPendingKeptAndManualOpenReopens() {
        clearPending()
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        fakeModelFiles(CandidateModelCatalog.NGRAM_V11_SMALL)
        fakeModelFiles(CandidateModelCatalog.SECOND_OPINION)
        // 模型其实在时待下载项会被清（下好了）；这里验的是模型不在的口径判定 +
        // 手动打开的开回。先删第二意见存档让它真缺，再记待办。
        val secondDir = ModelStorage.getModelDir(app, CandidateModelCatalog.SECOND_OPINION)
        val runtime = File(app.filesDir, "rime")
        val secondModel = ModelManager.getModel(CandidateModelCatalog.SECOND_OPINION)!!
        secondModel.downloadableVersions.first().files.forEach {
            File(secondDir, it.name).delete(); File(runtime, it.name).delete()
        }
        MissingModels.recordPending(app, listOf(
            MissingModels.Missing(MissingModels.Kind.SECOND_OPINION,
                CandidateModelCatalog.SECOND_OPINION, "缺第二意见模型", "缺第二意见模型，点这里下载")))
        MissingModels.recordPendingSwitches(app, listOf(MissingModels.Kind.SECOND_OPINION))
        // 新引擎关着：现在不催，但待下载项不从清单删除。
        assertTrue(MissingModels.missing(app).none { it.kind == MissingModels.Kind.SECOND_OPINION })
        assertTrue("不催就把待下载项删了",
            MissingModels.pendingKinds(app).contains(MissingModels.Kind.SECOND_OPINION))
        // 第二意见下好后用户手动打开新引擎：开回第二意见，待办清掉。
        fakeModelFiles(CandidateModelCatalog.SECOND_OPINION)
        val outcome = SentenceEngineSwitches.applyNow(app, sentenceEngineV11 = true, secondOpinion = false)
        assertTrue(outcome.message, outcome.applied)
        assertTrue("手动打开新引擎没开回第二意见", SettingsPreferences.secondOpinionEnabled(app))
        assertTrue(MissingModels.pendingSwitches(app).isEmpty())
    }

    /** 条 7：取消中排队重下的任务登记在册，取消/卸载能作废，不下回来。 */
    @Test fun item7QueuedRetryRegisteredAndCancellable() = runBlocking {
        val queue = ModelDownloadQueue(
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default))
        val first = queue.start("m2072") { delay(5_000) }
        delay(50)
        queue.cancel("m2072")
        var restarted = false
        val retry = queue.retryAfterCancelling("m2072") {
            restarted = true
            queue.start("m2072") { }
        }
        assertSame("排队重试任务没登记进 jobs", retry, queue.peek("m2072"))
        queue.cancel("m2072")
        runCatching { retry.await() }
        delay(100)
        assertFalse("取消后排队任务还把模型下回来", restarted)
        assertTrue(first.isCancelled)
        assertTrue(retry.isCancelled)
    }

    /** 条 8：手动并入升级后自动叫停不取消（判定/升级/取消同一把锁）。 */
    @Test fun item8CancelAutoDoesNotCancelManualMerged() = runBlocking {
        val (model, version) = fixtureModel("fixture-2072c-${System.nanoTime()}")
        // 先用 installLocal 占住下载锁，让自动下载排队等锁、任务登记着。
        val fillStarted = CountDownLatch(1)
        val releaseFill = CountDownLatch(1)
        val installing = async(kotlinx.coroutines.Dispatchers.Default) {
            ModelManager.installLocal(app, model, version) { staging ->
                File(staging, "fixture.bin").writeText("fixture")
                fillStarted.countDown()
                releaseFill.await(10, TimeUnit.SECONDS)
            }
        }
        assertTrue(fillStarted.await(10, TimeUnit.SECONDS))
        val auto = ModelManager.downloadModelInBackground(app, model, {}, version,
            stillWanted = { true })
        // 手动同版本并入：升级成手动。
        val manual = ModelManager.downloadModelInBackground(app, model, {}, version)
        assertSame(auto, manual)
        assertFalse("自动叫停把手动并入的下载取消了", ModelManager.cancelAutoDownload(model.id))
        assertFalse(auto.isCancelled)
        releaseFill.countDown()
        installing.await()
        runCatching { auto.await() }
        Unit
    }

    /** 条 9：同版本已开始放行并入/重试，等确认/不同版本照旧拒绝。 */
    @Test fun item9SameVersionMergeAllowedOnlyWhenStarted() {
        assertTrue(sameVersionMergeAllowed("v1", "v1", started = true))
        assertFalse("等确认没开始就放行绕过确认", sameVersionMergeAllowed("v1", "v1", started = false))
        assertFalse(sameVersionMergeAllowed("v1", "v2", started = true))
        assertFalse(sameVersionMergeAllowed(null, "v1", started = true))
    }

    /** 条 10：刷新内置清单备份失败不提交清单，下次刷新补上。 */
    @Test fun item10RefreshBackupFailureDoesNotCommit() = runBlocking {
        val name = "korean.schema.yaml"
        val rime = SchemaManager.getRimeDir(app).apply { mkdirs() }
        app.assets.open("rime_letters/$name").use { input ->
            File(rime, name).outputStream().use { input.copyTo(it) }
        }
        // 备份目标被非空目录占住：copyToBuiltinBackup 必失败。
        val backup = File(SchemaManager.getMarketDir(app, "builtin"), name)
        backup.deleteRecursively(); backup.mkdirs(); File(backup, "block").writeText("x")
        try {
            SchemaManifestManager.refreshBuiltinManifest(app)
            val files = SchemaManifestManager.loadRegistry(app).optJSONObject("files") ?: JSONObject()
            assertFalse("备份失败文件已算登记", files.has(name))
        } finally {
            backup.deleteRecursively()
        }
        SchemaManifestManager.refreshBuiltinManifest(app)
        val files = SchemaManifestManager.loadRegistry(app).getJSONObject("files")
        assertTrue("下次刷新没补登记", files.has(name))
        assertTrue("备份没补上", backup.isFile)
    }

    /** 条 11：内容相等也要对账补记哈希、清单条目和备份。 */
    @Test fun item11EqualContentReconcilesRecord() {
        val dir = File(app.cacheDir, "equal2072").apply { mkdirs() }
        val target = File(dir, "dict.yaml").apply { writeText("same content") }
        val entry = JSONObject().put("sha256", "old-hash").put("size", 1)
            .put("claimedBy", JSONArray(listOf("builtin")))
        val manifestEntries = JSONObject()
        val backupDir = File(dir, "backup")
        assertTrue(RimeConfigHelper.reconcileEqualBuiltinFile(
            target, "dict.yaml", entry, manifestEntries, backupDir))
        val hash = sha256(target)
        assertEquals(hash, entry.getString("sha256"))
        assertEquals(hash, manifestEntries.getJSONObject("dict.yaml").getString("sha256"))
        assertEquals("same content", File(backupDir, "dict.yaml").readText())
        // 对账完再调不重复改。
        assertFalse(RimeConfigHelper.reconcileEqualBuiltinFile(
            target, "dict.yaml", entry, manifestEntries, backupDir))
    }

    /** 条 12：default.custom.yaml 原子写，写失败原文件不动。 */
    @Test fun item12DefaultCustomAtomicWrite() {
        val dir = File(app.cacheDir, "custom2072").apply { mkdirs() }
        val custom = File(dir, "default.custom.yaml").apply { writeText("original") }
        // 有旧内容时原样写回，不读 assets。
        RimeConfigHelper.writeDefaultCustomAtomic("previous".toByteArray(),
            { error("不该读 assets") }, custom)
        assertEquals("previous", custom.readText())
        // 从 assets 写。
        RimeConfigHelper.writeDefaultCustomAtomic(null,
            { "from asset".byteInputStream() }, custom)
        assertEquals("from asset", custom.readText())
        // 中途失败原文件不动、不留半截。
        val failing = object : InputStream() {
            private var sent = false
            override fun read(): Int {
                if (!sent) { sent = true; return 'x'.code }
                throw java.io.IOException("boom")
            }
        }
        assertThrows(Exception::class.java) {
            RimeConfigHelper.writeDefaultCustomAtomic(null, { failing }, custom)
        }
        assertEquals("from asset", custom.readText())
    }

    private fun installPkg(schemeId: String, vararg names: String) = runBlocking {
        val staged = File(app.cacheDir, "staged-$schemeId").apply { mkdirs() }
        names.forEach { File(staged, it).writeText("content-$it") }
        SchemaManifestManager.installStagedFiles(app, schemeId, "test", "1", true, staged, names.toList())
    }

    /** 条 13：卸载成功删临时备份；回滚完成也删产物备份。 */
    @Test fun item13UninstallAndRollbackDeleteBackups() = runBlocking {
        val versionDir = File(app.filesDir, ".schema-file-versions")
        // 成功卸载：源文件+产物备份都不留。
        installPkg("pkg2072ok", "ok2072.schema.yaml")
        val build = RimePaths.candidateBuild(app).apply { mkdirs() }
        val artifact = File(build, "ok2072.prism.bin").apply { writeText("compiled-ok") }
        val source = File(SchemaManager.getRimeDir(app), "ok2072.schema.yaml")
        val sourceBackup = File(versionDir, sha256(source))
        val artifactBackup = File(versionDir, sha256(artifact))
        val ok = SchemaManifestManager.uninstallWithManifest(app, "pkg2072ok")
        assertTrue(ok.message, ok.success)
        assertFalse("卸载成功源文件备份还留着", sourceBackup.exists())
        assertFalse("卸载成功产物备份还留着", artifactBackup.exists())

        // 回滚：第二个文件删不掉触发回滚，产物恢复、产物临时备份删掉。
        installPkg("pkg2072rb", "rb2072.schema.yaml", "rb2072b.schema.yaml")
        val rbArtifact = File(build, "rb2072.prism.bin").apply { writeText("compiled-rb") }
        val rbArtifactBackup = File(versionDir, sha256(rbArtifact))
        val blocker = File(SchemaManager.getRimeDir(app), "rb2072b.schema.yaml")
        blocker.delete(); blocker.mkdirs(); File(blocker, "block").writeText("x")
        try {
            val failed = SchemaManifestManager.uninstallWithManifest(app, "pkg2072rb")
            assertFalse(failed.success)
            assertEquals("compiled-rb", rbArtifact.readText())
            assertTrue(File(SchemaManager.getRimeDir(app), "rb2072.schema.yaml").isFile)
            assertFalse("回滚完成产物临时备份还留着", rbArtifactBackup.exists())
        } finally {
            blocker.deleteRecursively()
        }
    }

    /** 条 14：已存在但损坏的备份用源文件原子覆盖重做，卸载不卡死。 */
    @Test fun item14CorruptBackupHealedOnUninstall() = runBlocking {
        installPkg("pkg2072heal", "heal2072.schema.yaml")
        val source = File(SchemaManager.getRimeDir(app), "heal2072.schema.yaml")
        val versionDir = File(app.filesDir, ".schema-file-versions").apply { mkdirs() }
        File(versionDir, sha256(source)).writeText("corrupt")
        val result = SchemaManifestManager.uninstallWithManifest(app, "pkg2072heal")
        assertTrue("损坏备份把卸载卡死：${result.message}", result.success)
        assertFalse(source.exists())
    }

    /** 条 15：部署记账抛异常只记日志，不把成功变失败、不记两次。 */
    @Test fun item15NoteFailureDoesNotFailDeployment() {
        var calls = 0
        val note = RimeConfigHelper.RoundNote { calls++; error("note boom") }
        note.note(true) // 不许抛
        note.noteException()
        note.note(false)
        assertEquals(1, calls)
    }

    /** 条 16：部署成功清失败计数；副本没存上把旧副本作废。 */
    @Test fun item16SuccessClearsCountAndInvalidatesOldSnapshot() {
        val prefs = SettingsPreferences.getPrefsPublic(app)
        prefs.edit().putInt("deployment_consecutive_failures", 1).commit()
        val snapshot = File(app.filesDir, "config-fallback")
        snapshot.deleteRecursively()
        snapshot.writeText("not a directory")
        try {
            DeploymentFallback.recordSuccess(app)
            assertEquals("部署成功没清失败计数", 0,
                prefs.getInt("deployment_consecutive_failures", 0))
            assertFalse("副本没存上旧副本没作废", snapshot.exists())
        } finally {
            snapshot.deleteRecursively()
            prefs.edit().remove("deployment_consecutive_failures").commit()
        }
    }
}
