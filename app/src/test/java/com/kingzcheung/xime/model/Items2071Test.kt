package com.kingzcheung.xime.model

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.feedback.Feedbacks
import com.kingzcheung.xime.rime.DeploymentFallback
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.rime.RimePaths
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SchemaManifestManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.ui.keyboard.MissingNoticeOncePerBoot
import com.kingzcheung.xime.ui.settings.restoreFromWebDav
import com.kingzcheung.xime.viewmodel.PendingReplace
import com.kingzcheung.xime.viewmodel.dequeueReplace
import com.kingzcheung.xime.viewmodel.enqueueReplace
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 2.0.71 条 1-12：每条一个行为测试（走真实函数/状态，不扫源码字符串），
 * 在 2.0.70 代码上会失败（新路径不存在或旧行为不对）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Items2071Test {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun missing(kind: MissingModels.Kind, id: String = "m") =
        MissingModels.Missing(kind, id, "缺模型", "缺模型，点这里下载")

    /** 条 1：网盘恢复成功把对账结果带回弹窗；失败/没缺不带。 */
    @Test fun item1WebDavRestoreReturnsMissingForDialog() = runBlocking {
        val reconcile = MissingModels.ReconcileResult(
            missing = listOf(missing(MissingModels.Kind.VOICE, SpeechModelCatalog.XASR)),
            turnedOffV11 = true)
        val (message, dialog) = restoreFromWebDav(
            download = { byteArrayOf(1, 2, 3) },
            import = { bytes ->
                assertEquals(3, bytes.size)
                Result.success(reconcile)
            })
        assertEquals("恢复完成，设置已生效", message)
        assertSame(reconcile, dialog)

        val (failMessage, failDialog) = restoreFromWebDav(
            download = { byteArrayOf() },
            import = { Result.failure(IllegalStateException("坏包")) })
        assertTrue(failMessage.contains("恢复失败"))
        assertNull(failDialog)

        val (_, emptyDialog) = restoreFromWebDav(
            download = { byteArrayOf() },
            import = { Result.success(MissingModels.ReconcileResult(emptyList())) })
        assertNull(emptyDialog)
    }

    /** 条 2：移动数据下「现在下载」先确认，总大小按默认下载版合计。 */
    @Test fun item2MeteredConfirmAndTotalBytes() {
        val voice = missing(MissingModels.Kind.VOICE, SpeechModelCatalog.XASR)
        val second = missing(MissingModels.Kind.SECOND_OPINION, CandidateModelCatalog.SECOND_OPINION)
        assertTrue(MissingModels.needsMeteredConfirm(metered = true, listOf(voice)))
        assertFalse(MissingModels.needsMeteredConfirm(metered = false, listOf(voice)))
        assertFalse(MissingModels.needsMeteredConfirm(metered = true, emptyList()))
        val expected = listOf(voice, second).sumOf { item ->
            ModelManager.getModel(item.modelId)!!.downloadableVersions.first().files.sumOf { it.sizeBytes }
        }
        assertTrue(expected > 0)
        assertEquals(expected, MissingModels.totalDownloadBytes(listOf(voice, second)))
    }

    /** 条 3：没关开关不写待下载清单；关了的记下待办，第二意见同口径。 */
    @Test fun item3PendingOnlyWhenSwitchTurnedOff() {
        val prefs = SettingsPreferences.getPrefsPublic(app)
        prefs.edit().remove("missing_models_pending").remove("missing_models_pending_switches").commit()
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, true)
        // 新引擎关着：不催第二意见，对账不关任何开关，不写待下载清单。
        val noTurnOff = MissingModels.reconcileAfterBackupImport(app)
        assertFalse(noTurnOff.turnedOffV11)
        assertFalse(noTurnOff.turnedOffSecond)
        assertTrue(noTurnOff.missing.none { it.kind == MissingModels.Kind.SECOND_OPINION })
        assertTrue("没关开关却写了待下载清单", MissingModels.pendingKinds(app).isEmpty())
        assertTrue(MissingModels.pendingSwitches(app).isEmpty())
        assertTrue(SettingsPreferences.secondOpinionEnabled(app))

        // 两个开关都开着、模型都没有：都关掉并记下待办，下好开回。
        SettingsPreferences.setSentenceEngineV11(app, true)
        val turnedOff = MissingModels.reconcileAfterBackupImport(app)
        assertTrue(turnedOff.missing.any { it.kind == MissingModels.Kind.NEW_ENGINE })
        assertTrue(turnedOff.missing.any { it.kind == MissingModels.Kind.SECOND_OPINION })
        assertFalse(SettingsPreferences.sentenceEngineV11(app))
        assertFalse(SettingsPreferences.secondOpinionEnabled(app))
        assertEquals(
            setOf(MissingModels.Kind.NEW_ENGINE, MissingModels.Kind.SECOND_OPINION),
            MissingModels.pendingSwitches(app))
        assertTrue(MissingModels.pendingKinds(app).contains(MissingModels.Kind.SECOND_OPINION))
        // 待办在时第二意见继续提醒（新引擎关着也算，因为下好会开回）。
        assertTrue(MissingModels.missing(app).any { it.kind == MissingModels.Kind.SECOND_OPINION })
    }

    /** 条 3：只开回记下的开关；没记的不替用户开；新引擎没下好第二意见先不开。 */
    @Test fun item3ReopenOnlyRecordedSwitches() {
        assertEquals(true to true, MissingModels.switchesToReopen(
            setOf(MissingModels.Kind.NEW_ENGINE, MissingModels.Kind.SECOND_OPINION),
            v11Present = true, secondOpinionPresent = true, sentenceEngineV11On = false))
        assertEquals(false to false, MissingModels.switchesToReopen(
            emptySet(), v11Present = true, secondOpinionPresent = true, sentenceEngineV11On = false))
        assertEquals(false to false, MissingModels.switchesToReopen(
            setOf(MissingModels.Kind.SECOND_OPINION),
            v11Present = false, secondOpinionPresent = true, sentenceEngineV11On = false))

        // 真文件在、没记待办：开回函数不动开关。
        val prefs = SettingsPreferences.getPrefsPublic(app)
        prefs.edit().remove("missing_models_pending_switches").commit()
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        fakeModelFiles(CandidateModelCatalog.NGRAM_V11_SMALL)
        fakeModelFiles(CandidateModelCatalog.SECOND_OPINION)
        assertNull(MissingModels.reopenRecordedSwitchesIfReady(app))
        assertFalse("没记待办却替用户开了新引擎", SettingsPreferences.sentenceEngineV11(app))
        assertFalse(SettingsPreferences.secondOpinionEnabled(app))

        // 记了待办、模型下好：两个都开回，待办清掉。
        MissingModels.recordPendingSwitches(app,
            listOf(MissingModels.Kind.NEW_ENGINE, MissingModels.Kind.SECOND_OPINION))
        MissingModels.reopenRecordedSwitchesIfReady(app)
        assertTrue(SettingsPreferences.sentenceEngineV11(app))
        assertTrue(SettingsPreferences.secondOpinionEnabled(app))
        assertTrue(MissingModels.pendingSwitches(app).isEmpty())
    }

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
            // 硬链接进 rime/：装卸认同一份文件（2.0.72 条 2 后装卸失败不清待办，
            // 假文件哈希不对会装卸失败，待办清不掉不是本条要验的）。
            val runtimeFile = File(runtime, file.name)
            runtimeFile.parentFile?.mkdirs()
            if (!runtimeFile.exists()) {
                runCatching { java.nio.file.Files.createLink(runtimeFile.toPath(), target.toPath()) }
                    .onFailure { target.copyTo(runtimeFile, overwrite = true) }
            }
        }
    }

    /** 条 4：正在取消的任务不并入，等收尾后重新发起真能跑完。 */
    @Test fun item4CancellingJobNotJoined() = runBlocking {
        val queue = ModelDownloadQueue(
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default))
        var firstRan = false
        val first = queue.start("m2071") { delay(5_000); firstRan = true }
        delay(50)
        queue.cancel("m2071")
        assertNull("已取消的任务还被返回并入", queue.peek("m2071"))
        assertNotNull(queue.peekCancelling("m2071"))
        var secondRan = false
        val retried = queue.retryAfterCancelling("m2071") {
            queue.start("m2071") { secondRan = true }
        }
        retried.await()
        assertTrue(secondRan)
        assertFalse(firstRan)
        assertTrue(first.isCancelled)
    }

    /** 条 5：替换确认排队逐个弹，不覆盖；同模型重复排只留一份。 */
    @Test fun item5ReplaceQueueDoesNotOverwrite() {
        fun pending(id: String) = PendingReplace(id, id, listOf("x.yaml"), null)
        val (shown1, queue1) = enqueueReplace(null, emptyList(), pending("a"))
        val (shown2, queue2) = enqueueReplace(shown1, queue1, pending("b"))
        assertEquals("a", shown2?.modelId)
        assertEquals(listOf("b"), queue2.map { it.modelId })
        val (shown3, queue3) = enqueueReplace(shown2, queue2, pending("c"))
        assertEquals("a", shown3?.modelId)
        assertEquals(listOf("b", "c"), queue3.map { it.modelId })
        // 同模型重复排不新增（被丢掉的那份调用方释放占位）。
        val (_, queue4) = enqueueReplace(shown3, queue3, pending("b"))
        assertEquals(listOf("b", "c"), queue4.map { it.modelId })
        val (next, rest) = dequeueReplace(queue4)
        assertEquals("b", next?.modelId)
        assertEquals(listOf("c"), rest.map { it.modelId })
    }

    /** 条 6：等部署锁期间被卸载取消的待办，进锁复查后不执行，开关不顶回。 */
    @Test fun item6CancelledWhileWaitingForLockDoesNotReopen() {
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        val outcomes = CopyOnWriteArrayList<Boolean>()
        val done = CountDownLatch(1)
        synchronized(RimeConfigHelper.deploymentLock) {
            SentenceEngineSwitches.request(app, sentenceEngineV11 = true, secondOpinion = false) {
                outcomes += it.applied; done.countDown()
            }
            // 等防抖到点、执行线程卡在部署锁上，再模拟卸载取消。
            Thread.sleep(700)
            SentenceEngineSwitches.cancelPending()
        }
        assertTrue("回调没到", done.await(10, TimeUnit.SECONDS))
        Thread.sleep(300)
        assertEquals(listOf(false), outcomes.toList())
        assertFalse("卸载后开关被顶回打开", SettingsPreferences.sentenceEngineV11(app))
    }

    /** 条 6：卸语音模型不取消待执行的开关请求。 */
    @Test fun item6VoiceUninstallKeepsPendingSwitch() {
        SettingsPreferences.setSentenceEngineV11(app, false)
        SettingsPreferences.setSecondOpinionEnabled(app, false)
        val outcomes = CopyOnWriteArrayList<Boolean>()
        val done = CountDownLatch(1)
        SentenceEngineSwitches.request(app, sentenceEngineV11 = false, secondOpinion = true) {
            outcomes += it.applied; done.countDown()
        }
        val result = ModelManager.deleteModelResult(app, SpeechModelCatalog.XASR, userUninstall = true)
        assertTrue(result.message, result.success)
        assertTrue("开关请求被卸语音取消了", done.await(10, TimeUnit.SECONDS))
        assertEquals(listOf(true), outcomes.toList())
        assertTrue(SettingsPreferences.secondOpinionEnabled(app))
        SettingsPreferences.setSecondOpinionEnabled(app, false)
    }

    /** 条 7：同一开机进程重启不重复提示，下一次开机重新提示。 */
    @Test fun item7NoticeOncePerBootPersisted() {
        var stored: Pair<Int, Set<MissingModels.Kind>>? = null
        fun newStore() = object : MissingNoticeOncePerBoot.Store {
            override fun read() = stored
            override fun write(bootCount: Int, shown: Set<MissingModels.Kind>) { stored = bootCount to shown }
        }
        val voice = listOf(missing(MissingModels.Kind.VOICE))
        assertNotNull(MissingNoticeOncePerBoot.pick(voice, bootCount = 3, newStore()))
        // 模拟进程重启：新 Store 读同一份持久化，同一开机不再提示。
        assertNull(MissingNoticeOncePerBoot.pick(voice, bootCount = 3, newStore()))
        assertEquals(setOf(MissingModels.Kind.VOICE), MissingNoticeOncePerBoot.shownKinds(3, newStore()))
        // 下一次开机重新提示一次。
        assertNotNull(MissingNoticeOncePerBoot.pick(voice, bootCount = 4, newStore()))
        assertNull(MissingNoticeOncePerBoot.pick(voice, bootCount = 4, newStore()))
    }

    /** 条 8：原子复制中途失败原文件不动；assets 复制失败返回 false 不记哈希。 */
    @Test fun item8AtomicCopyFailureKeepsOriginal() {
        val dir = File(app.cacheDir, "copy2071").apply { mkdirs() }
        val target = File(dir, "dict.yaml").apply { writeText("original") }
        val failing = object : InputStream() {
            private var sent = false
            override fun read(): Int {
                if (!sent) { sent = true; return 'x'.code }
                throw IOException("boom")
            }
        }
        assertThrows(IOException::class.java) { RimeConfigHelper.copyStreamAtomic(failing, target) }
        assertEquals("original", target.readText())
        assertTrue(dir.listFiles().orEmpty().none { it.name.startsWith(".asset-copy-") })

        val missingTarget = File(dir, "new.yaml")
        assertFalse(RimeConfigHelper.copyAssetFile(app, "no-such-asset-2071.yaml", missingTarget))
        assertFalse(missingTarget.exists())
    }

    /** 条 9：create/append 并发不互相覆盖，依赖和注册表都齐。 */
    @Test fun item9CreateAppendConcurrentNoLostUpdate() = runBlocking {
        val schemeId = "pkg2071lock"
        val rimeDir = SchemaManager.getRimeDir(app).apply { mkdirs() }
        File(rimeDir, "lock2071.schema.yaml").writeText("schema: lock2071")
        assertTrue(SchemaManifestManager.createManifest(
            app, schemeId, "test", "1", true, listOf("lock2071.schema.yaml")))
        val deps = (1..12).map { "dep$it" }
        deps.map { dep ->
            async(kotlinx.coroutines.Dispatchers.Default) {
                SchemaManifestManager.appendDependencies(app, schemeId, listOf(dep))
                SchemaManifestManager.createManifest(
                    app, schemeId, "test", "1", true, listOf("lock2071.schema.yaml"))
            }
        }.awaitAll()
        val manifest = SchemaManifestManager.loadManifest(app, schemeId)
        assertNotNull(manifest)
        val savedDeps = SchemaManifestManager.jsonArrayToList(
            manifest!!.optJSONArray("dependencies") ?: org.json.JSONArray())
        assertEquals("并发追加依赖丢了：$savedDeps", deps.toSet(), savedDeps.toSet())
        val registry = SchemaManifestManager.loadRegistry(app)
        val entry = registry.getJSONObject("files").getJSONObject("lock2071.schema.yaml")
        assertTrue(SchemaManifestManager.jsonArrayToList(entry.getJSONArray("claimedBy")).contains(schemeId))
    }

    /** 条 10（2.0.72 条 14 更正）：产物备份损坏按源文件重做，卸载照常成功、产物一起删。 */
    @Test fun item10UninstallArtifactBackupFailureRollsBack() = runBlocking {
        val schemeId = "pkg2071artifact"
        val staged = File(app.cacheDir, "staged-$schemeId").apply { mkdirs() }
        File(staged, "artifact2071.schema.yaml").writeText("schema: artifact2071")
        SchemaManifestManager.installStagedFiles(
            app, schemeId, "test", "1", true, staged, listOf("artifact2071.schema.yaml"))
        val build = RimePaths.candidateBuild(app).apply { mkdirs() }
        val artifact = File(build, "artifact2071.prism.bin").apply { writeText("compiled") }
        // 产物备份损坏（版本备份里同哈希文件内容不对）：2.0.72 起按源文件覆盖重做，
        // 不再报失败卡死卸载。源文件备份预先放好正确的。
        fun sha256(file: File) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val versionDir = File(app.filesDir, ".schema-file-versions").apply { mkdirs() }
        val source = File(SchemaManager.getRimeDir(app), "artifact2071.schema.yaml")
        File(versionDir, sha256(source)).writeBytes(source.readBytes())
        val badBackup = File(versionDir, sha256(artifact)).apply { writeText("wrong") }
        val result = SchemaManifestManager.uninstallWithManifest(app, schemeId)
        assertTrue("损坏备份把卸载卡死：${result.message}", result.success)
        assertFalse(source.exists())
        assertFalse(artifact.exists())
        assertFalse("卸载成功临时备份还留着", badBackup.exists())
    }

    /** 条 11（2.0.72 条 15/16 更正）：记账抛异常只记日志不记两次；
     * 部署成功清失败计数，副本没存上把旧副本作废。 */
    @Test fun item11NoteOnceAndSnapshotFailureKeepsCount() {
        var calls = 0
        val note = RimeConfigHelper.RoundNote { calls++; error("note boom") }
        note.note(true) // 记账异常不许把成功变失败
        note.noteException()
        note.note(false)
        assertEquals("记了两次账", 1, calls)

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

    /** 条 12：退出记录查看范围统一放宽（describeExits 与 nativeOrAnrSince 同一常量）。 */
    @Test fun item12ExitReasonsLimitUnified() {
        assertEquals(100, Feedbacks.EXIT_REASONS_LIMIT)
    }
}
