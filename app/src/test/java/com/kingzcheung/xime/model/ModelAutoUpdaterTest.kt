package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelAutoUpdaterTest {
    private fun model(vararg versions: ModelVersion) =
        ModelInfo("m", "M", "", ModelCategory.HANDWRITING, versions = versions.toList())

    private val v3 = ModelVersion(version = "v3")
    private val v2 = ModelVersion(version = "v2")
    private val v1 = ModelVersion(version = "v1")

    @Test fun olderInstalledVersionUpdatesToNewest() {
        assertEquals("v3", ModelAutoUpdater.pendingUpdate(model(v3, v2, v1), v1, null)?.version)
    }

    @Test fun newestOrUnknownOrMissingInstallIsLeftAlone() {
        val m = model(v3, v2, v1)
        assertNull(ModelAutoUpdater.pendingUpdate(m, v3, null))
        assertNull(ModelAutoUpdater.pendingUpdate(m, null, null))
        assertNull(ModelAutoUpdater.pendingUpdate(m, ModelVersion(version = "dev"), null))
    }

    @Test fun versionTheUserChoseIsNotReplaced() {
        val m = model(v3, v2, v1)
        assertNull(ModelAutoUpdater.pendingUpdate(m, v2, "v2"))
        // 固定的是另一版（之后又手动装了别的）：照常更新。
        assertEquals("v3", ModelAutoUpdater.pendingUpdate(m, v1, "v2")?.version)
    }

    @Test fun retiredVersionsAreNeverTargetsButAreUpdatedFrom() {
        val retiredTop = ModelVersion(version = "v4", retired = true)
        val m = model(retiredTop, v3, ModelVersion(version = "v2", retired = true))
        assertEquals("v3", ModelAutoUpdater.pendingUpdate(m, ModelVersion(version = "v2"), null)?.version)
        // 装着退役但更新的那版：不降级。
        assertNull(ModelAutoUpdater.pendingUpdate(m, retiredTop, null))
        // 整个条目都退役：不自动下载。
        assertNull(ModelAutoUpdater.pendingUpdate(model(ModelVersion(version = "a", retired = true),
            ModelVersion(version = "b", retired = true)), ModelVersion(version = "b"), null))
    }

    @Test fun catalogHandwritingAndNgramUpdatesAreFound() {
        val hand = BuiltinModelCatalog.models.first { it.id == "ochwpro" }
        for (old in listOf("v1.0", "v1.1"))
            assertEquals("v1.2", ModelAutoUpdater.pendingUpdate(hand, hand.versions.first { it.version == old }, null)?.version)
        val ngram = CandidateModelCatalog.models.first { it.id == CandidateModelCatalog.NGRAM }
        val latest = ModelAutoUpdater.latestVersion(ngram)!!
        for (old in ngram.versions.drop(1).filter { it.variantOf == null })
            assertEquals(latest.version, ModelAutoUpdater.pendingUpdate(ngram, old, null)?.version)
        val grammar = CandidateModelCatalog.models.first { it.id == CandidateModelCatalog.GRAMMAR }
        assertNull(ModelAutoUpdater.pendingUpdate(grammar, grammar.versions.last(), null))
    }

    /** 完整档最新 8 层 v10d-r6pro（默认推荐）与 6 层旧版变体 v10d-dr5pro 同代：互不算更新、不推「更新」、装变体不锁定。 */
    @Test fun sameGenerationVariantIsNotAnUpdate() {
        val ngram = CandidateModelCatalog.models.first { it.id == CandidateModelCatalog.NGRAM }
        val dr5 = ngram.versions.first { it.version == "v10d-dr5pro" }
        val r6 = ngram.versions.first { it.version == "v10d-r6pro" }
        assertFalse(ModelAutoUpdater.isNewer(ngram, dr5, r6))
        assertFalse(ModelAutoUpdater.isNewer(ngram, r6, dr5))
        assertNull(ModelAutoUpdater.pendingUpdate(ngram, r6, null))
        assertNull(ModelAutoUpdater.manualUpdateTarget(ngram, "v10d-r6pro", null))
        assertNull(ModelAutoUpdater.bulkUpdateTarget(ngram, "v10d-r6pro", null))
        // 装着 6 层旧版变体同样不推「更新」到 8 层（同代互不算更新，换版走详情页手动选）。
        assertNull(ModelAutoUpdater.pendingUpdate(ngram, dr5, null))
        assertNull(ModelAutoUpdater.manualUpdateTarget(ngram, "v10d-dr5pro", null))
        assertNull(ModelAutoUpdater.bulkUpdateTarget(ngram, "v10d-dr5pro", null))
        assertNull(ModelAutoUpdater.updateNoteText("v10d-dr5pro", false, true)
            .takeIf { ModelAutoUpdater.isNewer(ngram, dr5, r6) })
        assertFalse(ModelAutoUpdater.shouldPinOnUserInstalled(ngram, r6, ModelInstallOrigin.USER_SPECIFIED))
        assertFalse(ModelAutoUpdater.shouldPinOnUserInstalled(ngram, dr5, ModelInstallOrigin.USER_SPECIFIED))
        // 真有同代新版排在前面时，装变体的照常能更新过去。
        val withNewer = ngram.copy(versions = listOf(ModelVersion(version = "v10e-dr5pro")) + ngram.versions)
        assertEquals("v10e-dr5pro", ModelAutoUpdater.pendingUpdate(withNewer, r6, null)?.version)
    }

    /** 目录跟上游合并后 v11b 排最前：装着 v10 的不静默自动换，手动仍可选；同代小更新照常自动。 */
    @Test fun sentenceModelCrossGenerationIsNotAutoUpdated() {
        fun tier(id: String, vararg versions: String) = ModelInfo(
            id, id, "", ModelCategory.CANDIDATE, versions = versions.map { ModelVersion(version = it) })
        for (id in CandidateModelCatalog.NGRAM_TIERS) {
            val merged = tier(id, "v11b-67m-r7pro", "v10d-dr5pro", "v10e-34m-dr5pro")
            val installed = merged.versions[1]
            assertNull(id, ModelAutoUpdater.pendingUpdate(merged, installed, null))
            // 手动可选：最新版照常是 v11b、可下载，老模型不强制重下。
            assertEquals("v11b-67m-r7pro", ModelAutoUpdater.latestVersion(merged)?.version)
            assertTrue(merged.downloadableVersions.any { it.version == "v11b-67m-r7pro" })
            // 同代小更新照常自动换。
            val sameGen = tier(id, "v10e-34m-dr5pro", "v10d-dr5pro")
            assertEquals("v10e-34m-dr5pro",
                ModelAutoUpdater.pendingUpdate(sameGen, sameGen.versions[1], null)?.version)
            val nextGenSame = tier(id, "v11c-67m-r7pro", "v11b-67m-r7pro")
            assertEquals("v11c-67m-r7pro",
                ModelAutoUpdater.pendingUpdate(nextGenSame, nextGenSame.versions[1], null)?.version)
            // 更老的退役代升到现行代照旧自动换。
            val old = tier(id, "v10d-dr5pro", "v3-ls-tri-c3")
            assertEquals("v10d-dr5pro", ModelAutoUpdater.pendingUpdate(old, old.versions[1], null)?.version)
        }
        // 新引擎四档同守卫：v11 同代小更新自动换，v12 跨代不静默换。
        for (id in CandidateModelCatalog.NGRAM_TIERS_V11) {
            val sameGen = tier(id, "v11c-test", "v11b-test")
            assertEquals(id, "v11c-test",
                ModelAutoUpdater.pendingUpdate(sameGen, sameGen.versions[1], null)?.version)
            val crossGen = tier(id, "v12-test", "v11b-test")
            assertNull(id, ModelAutoUpdater.pendingUpdate(crossGen, crossGen.versions[1], null))
            assertTrue(id, ModelAutoUpdater.isCrossGeneration(crossGen, crossGen.versions[0], crossGen.versions[1]))
        }
        // 非整句模型不受这条影响。
        val other = model(ModelVersion(version = "v11b"), ModelVersion(version = "v10d"))
        assertEquals("v11b", ModelAutoUpdater.pendingUpdate(other, other.versions[1], null)?.version)
        assertEquals("有新版 v11b-67m-r7pro，跨代不自动更新，点「更新」手动更新",
            ModelAutoUpdater.updateNoteText("v11b-67m-r7pro", pinnedMatches = false, enabled = true,
                crossGeneration = true))
    }

    @Test fun failedAttemptsBackOffAndStopAfterLimit() {
        val now = 10L * ModelAutoUpdater.RETRY_INTERVAL_MS
        assertTrue(ModelAutoUpdater.attemptAllowed(null, "v3", now))
        var record = ModelAutoUpdater.nextAttempt(null, "v3", now)
        assertFalse(ModelAutoUpdater.attemptAllowed(record, "v3", now + 1))
        assertTrue(ModelAutoUpdater.attemptAllowed(record, "v3", now + ModelAutoUpdater.RETRY_INTERVAL_MS))
        // 新的版本重新计数。
        assertTrue(ModelAutoUpdater.attemptAllowed(record, "v4", now + 1))
        repeat(ModelAutoUpdater.MAX_ATTEMPTS - 1) { record = ModelAutoUpdater.nextAttempt(record, "v3", now) }
        assertFalse(ModelAutoUpdater.attemptAllowed(record, "v3", now + 100 * ModelAutoUpdater.RETRY_INTERVAL_MS))
        assertEquals("v4|1|5", ModelAutoUpdater.nextAttempt(record, "v4", 5))
    }

    @Test fun isNewerFollowsCatalogOrder() {
        val m = model(v3, v2, v1)
        assertTrue(ModelAutoUpdater.isNewer(m, v3, v1))
        assertFalse(ModelAutoUpdater.isNewer(m, v1, v3))
        assertFalse(ModelAutoUpdater.isNewer(m, v2, v2))
        assertFalse(ModelAutoUpdater.isNewer(m, ModelVersion(version = "x"), v1))
    }

    @Test fun downloadStopsOnMeteredSwitchOffOrPin() {
        // 下载中：开关开、Wi-Fi、没锁定才继续。
        assertTrue(ModelAutoUpdater.stillWanted(enabled = true, unmetered = true, pinned = null, installedVersion = "v1"))
        // 切到移动网络、关掉开关、旧版被锁定，任一都停，旧版不覆盖。
        assertFalse(ModelAutoUpdater.stillWanted(enabled = true, unmetered = false, pinned = null, installedVersion = "v1"))
        assertFalse(ModelAutoUpdater.stillWanted(enabled = false, unmetered = true, pinned = null, installedVersion = "v1"))
        assertFalse(ModelAutoUpdater.stillWanted(enabled = true, unmetered = true, pinned = "v1", installedVersion = "v1"))
        // 锁定记录和装着的版本对不上（残留记录）：不挡这次，不然扫描每轮启动又取消、永远换不了。
        assertTrue(ModelAutoUpdater.stillWanted(enabled = true, unmetered = true, pinned = "v2", installedVersion = "v1"))
    }

    @Test fun updateNoteMatchesBehaviour() {
        assertEquals("有新版 v3，已锁定当前版本，不自动更新",
            ModelAutoUpdater.updateNoteText("v3", pinnedMatches = true, enabled = true))
        // 锁定优先于开关：关着也先说锁定，不误导去开开关。
        assertEquals("有新版 v3，已锁定当前版本，不自动更新",
            ModelAutoUpdater.updateNoteText("v3", pinnedMatches = true, enabled = false))
        assertEquals("有新版 v3，自动更新已关，点「更新」手动更新",
            ModelAutoUpdater.updateNoteText("v3", pinnedMatches = false, enabled = false))
        assertEquals("有新版 v3，连上 Wi-Fi 后自动更新",
            ModelAutoUpdater.updateNoteText("v3", pinnedMatches = false, enabled = true))
    }

    private fun tier(vararg versions: String) = ModelInfo(
        CandidateModelCatalog.NGRAM, "整句", "", ModelCategory.CANDIDATE,
        versions = versions.map { ModelVersion(version = it) })

    /** 代际解析大小写不敏感、v 可有可无；认不出代际不自动换（手动仍可选）。 */
    @Test fun generationParsingAndUnknownGeneration() {
        assertEquals(11, ModelAutoUpdater.sentenceGeneration("V11b-67m-r7pro"))
        assertEquals(11, ModelAutoUpdater.sentenceGeneration("11b"))
        assertEquals(10, ModelAutoUpdater.sentenceGeneration("v10d-dr5pro"))
        assertNull(ModelAutoUpdater.sentenceGeneration("beta"))
        assertNull(ModelAutoUpdater.sentenceGeneration("vX"))
        // 大写/无 v 的跨代照样挡。
        for (next in listOf("V11b-67m-r7pro", "11b-67m-r7pro")) {
            val m = tier(next, "v10d-dr5pro")
            assertNull(next, ModelAutoUpdater.pendingUpdate(m, m.versions[1], null))
            assertTrue(ModelAutoUpdater.isCrossGeneration(m, m.versions[0], m.versions[1]))
        }
        // 装着的大写版本同样认代际：跨代挡、同代小更新照常。
        val upperInstalled = tier("v11b-67m-r7pro", "V10D-dr5pro")
        assertNull(ModelAutoUpdater.pendingUpdate(upperInstalled, upperInstalled.versions[1], null))
        val upperSameGen = tier("V10E-34m-dr5pro", "v10d-dr5pro")
        assertEquals("V10E-34m-dr5pro",
            ModelAutoUpdater.pendingUpdate(upperSameGen, upperSameGen.versions[1], null)?.version)
        // 候选或装着的认不出代际：不自动换。
        val unknownNext = tier("beta", "v10d-dr5pro")
        assertNull(ModelAutoUpdater.pendingUpdate(unknownNext, unknownNext.versions[1], null))
        val unknownInstalled = tier("v10e-34m-dr5pro", "custom")
        assertNull(ModelAutoUpdater.pendingUpdate(unknownInstalled, unknownInstalled.versions[1], null))
        assertEquals("有新版 beta，代际认不出，不自动更新，点「更新」手动更新",
            ModelAutoUpdater.updateNoteText("beta", pinnedMatches = false, enabled = true,
                unknownGeneration = true))
    }

    /** 目录里 v11 排前时，同代小更新 v10e 仍可自动换、提示里两个都说清。 */
    @Test fun sameGenerationUpdateBehindCrossGeneration() {
        val m = tier("v11b-67m-r7pro", "v10e-34m-dr5pro", "v10d-dr5pro")
        assertEquals("v10e-34m-dr5pro",
            ModelAutoUpdater.pendingUpdate(m, m.versions[2], null)?.version)
        assertEquals(
            "有新版 v10e-34m-dr5pro，连上 Wi-Fi 后自动更新；另有跨代新版 v11b-67m-r7pro，不自动更新，点「更新」手动更新",
            ModelAutoUpdater.updateNoteText("v11b-67m-r7pro", pinnedMatches = false, enabled = true,
                crossGeneration = true, pendingVersion = "v10e-34m-dr5pro"))
    }

    /** 忽略此版：只忽略这一版，同代小更新照常，更新的一版出来照常提示。 */
    @Test fun ignoredCrossGenerationVersion() {
        val m = tier("v11b-67m-r7pro", "v10e-34m-dr5pro", "v10d-dr5pro")
        assertEquals("v10e-34m-dr5pro",
            ModelAutoUpdater.pendingUpdate(m, m.versions[2], null, ignored = "v11b-67m-r7pro")?.version)
        assertNull(ModelAutoUpdater.crossGenerationVersion(m, "v10d-dr5pro", ignored = "v11b-67m-r7pro"))
        val onlyCross = tier("v11b-67m-r7pro", "v10d-dr5pro")
        assertNull(ModelAutoUpdater.pendingUpdate(onlyCross, onlyCross.versions[1], null,
            ignored = "v11b-67m-r7pro"))
        assertNull(ModelAutoUpdater.updateNoteText("v11b-67m-r7pro", pinnedMatches = false, enabled = true,
            crossGeneration = true, ignoredMatches = true))
        // 更新的跨代版出来：旧的忽略不挡新提示。
        val newer = tier("v11c-67m-r7pro", "v10d-dr5pro")
        assertEquals("v11c-67m-r7pro",
            ModelAutoUpdater.crossGenerationVersion(newer, "v10d-dr5pro", ignored = "v11b-67m-r7pro")?.version)
        // 装着的版本目录里认不出、代际认得出：跨代提示和忽略入口照常给；代际认不出或装着更新一代则不给。
        assertEquals("v11b-67m-r7pro",
            ModelAutoUpdater.crossGenerationVersion(onlyCross, "v10x-custom")?.version)
        assertNull(ModelAutoUpdater.crossGenerationVersion(onlyCross, "v10x-custom",
            ignored = "v11b-67m-r7pro"))
        assertNull(ModelAutoUpdater.crossGenerationVersion(onlyCross, "custom"))
        assertNull(ModelAutoUpdater.crossGenerationVersion(onlyCross, "v12-custom"))
        assertNull(ModelAutoUpdater.crossGenerationVersion(onlyCross, null))
        // 锁定+忽略叠加：只剩被忽略的那一版不再提；还有同代小更新只提小更新并说清锁定。
        assertNull(ModelAutoUpdater.updateNoteText("v11b-67m-r7pro", pinnedMatches = true, enabled = true,
            crossGeneration = true, ignoredMatches = true))
        assertEquals("有新版 v10e-34m-dr5pro，已锁定当前版本，不自动更新",
            ModelAutoUpdater.updateNoteText("v11b-67m-r7pro", pinnedMatches = true, enabled = true,
                crossGeneration = true, ignoredMatches = true, pendingVersion = "v10e-34m-dr5pro"))
    }

    /** 全部更新：跨代与锁定排除并报跳过原因，同代小更新照常换，其他模型照常换最新版。 */
    @Test fun bulkUpdateExcludesCrossGenerationAndPinned() {
        val cross = tier("v11b-67m-r7pro", "v10d-dr5pro")
        assertNull(ModelAutoUpdater.bulkUpdateTarget(cross, "v10d-dr5pro", null))
        assertEquals(listOf(ModelAutoUpdater.BulkUpdateSkip.CROSS_GENERATION),
            ModelAutoUpdater.bulkUpdateSkips(cross, "v10d-dr5pro", null))
        // 同代小更新在跨代后面：照常换同代，跨代那一版报跳过。
        val sameGen = tier("v11b-67m-r7pro", "v10e-34m-dr5pro", "v10d-dr5pro")
        assertEquals("v10e-34m-dr5pro",
            ModelAutoUpdater.bulkUpdateTarget(sameGen, "v10d-dr5pro", null)?.version)
        assertEquals(listOf(ModelAutoUpdater.BulkUpdateSkip.CROSS_GENERATION),
            ModelAutoUpdater.bulkUpdateSkips(sameGen, "v10d-dr5pro", null))
        // 已锁定整项排除。
        val other = model(v3, v2, v1)
        assertNull(ModelAutoUpdater.bulkUpdateTarget(other, "v1", pinned = "v1"))
        assertEquals(listOf(ModelAutoUpdater.BulkUpdateSkip.PINNED),
            ModelAutoUpdater.bulkUpdateSkips(other, "v1", pinned = "v1"))
        // 其他模型照常换最新版；装着的版本目录里认不出、最新版跨代时也排除。
        assertEquals("v3", ModelAutoUpdater.bulkUpdateTarget(other, "v1", null)?.version)
        assertEquals("v3", ModelAutoUpdater.bulkUpdateTarget(other, "dev", null)?.version)
        assertNull(ModelAutoUpdater.bulkUpdateTarget(cross, "v10x-custom", null))
        assertEquals(listOf(ModelAutoUpdater.BulkUpdateSkip.CROSS_GENERATION),
            ModelAutoUpdater.bulkUpdateSkips(cross, "v10x-custom", null))
        // 被忽略的跨代版不进全部更新，也不再报跳过（用户自己定的）。
        assertNull(ModelAutoUpdater.bulkUpdateTarget(cross, "v10d-dr5pro", null,
            ignored = "v11b-67m-r7pro"))
        assertTrue(ModelAutoUpdater.bulkUpdateSkips(cross, "v10d-dr5pro", null,
            ignored = "v11b-67m-r7pro").isEmpty())
        // 已是最新版：不换、不报跳过。
        assertNull(ModelAutoUpdater.bulkUpdateTarget(other, "v3", null))
        assertTrue(ModelAutoUpdater.bulkUpdateSkips(other, "v3", null).isEmpty())
        // 锁定+忽略叠加：只剩被忽略的跨代版不报跳过；还有同代小更新时报锁定挡下。
        assertTrue(ModelAutoUpdater.bulkUpdateSkips(cross, "v10d-dr5pro", pinned = "v10d-dr5pro",
            ignored = "v11b-67m-r7pro").isEmpty())
        assertEquals(listOf(ModelAutoUpdater.BulkUpdateSkip.PINNED),
            ModelAutoUpdater.bulkUpdateSkips(sameGen, "v10d-dr5pro", pinned = "v10d-dr5pro",
                ignored = "v11b-67m-r7pro"))
        assertNull(ModelAutoUpdater.bulkUpdateTarget(sameGen, "v10d-dr5pro", pinned = "v10d-dr5pro",
            ignored = "v11b-67m-r7pro"))
    }

    /** 释义词典等后台升级的门：开关、Wi-Fi（不计流量）、锁定缺一不换。 */
    @Test fun autoUpgradeGate() {
        assertTrue(ModelAutoUpdater.autoUpgradeAllowed(enabled = true, unmetered = true, pinned = null))
        assertFalse(ModelAutoUpdater.autoUpgradeAllowed(enabled = false, unmetered = true, pinned = null))
        assertFalse(ModelAutoUpdater.autoUpgradeAllowed(enabled = true, unmetered = false, pinned = null))
        assertFalse(ModelAutoUpdater.autoUpgradeAllowed(enabled = true, unmetered = true, pinned = "v11"))
    }

    /** 忽略跨代版后点「更新」：装同代小更新，不装被忽略的那版；没忽略时手动跨代照常。 */
    @Test fun manualUpdateAfterIgnoringCrossGeneration() {
        val m = tier("v11b-67m-r7pro", "v10e-34m-dr5pro", "v10d-dr5pro")
        assertEquals("v10e-34m-dr5pro", ModelAutoUpdater.manualUpdateTarget(
            m, "v10d-dr5pro", ignored = "v11b-67m-r7pro")?.version)
        assertEquals("v11b-67m-r7pro", ModelAutoUpdater.manualUpdateTarget(
            m, "v10d-dr5pro", ignored = null)?.version)
        // 只剩被忽略的那版：没有可装的小更新。
        val onlyCross = tier("v11b-67m-r7pro", "v10d-dr5pro")
        assertNull(ModelAutoUpdater.manualUpdateTarget(
            onlyCross, "v10d-dr5pro", ignored = "v11b-67m-r7pro"))
        // 装着的版本目录里认不出、代际认得出：同代小更新照常给。
        assertEquals("v10e-34m-dr5pro", ModelAutoUpdater.manualUpdateTarget(
            m, "v10x-custom", ignored = "v11b-67m-r7pro")?.version)
    }

    /** 系统选定不锁、用户指定才锁：全部更新装同代小更新不误锁，详情页指定同一版要锁。 */
    @Test fun pinDecisionDistinguishesSystemSelectedAndUserSpecified() {
        val m = tier("v12a-67m-r7pro", "v11b-67m-r7pro", "v10e-34m-dr5pro", "v10d-dr5pro")
        val small = m.versions.first { it.version == "v10e-34m-dr5pro" }
        // 全部更新目标是同代小更新（跨代版不进批量）：系统选定，装完不锁定，不静默停更。
        assertEquals("v10e-34m-dr5pro", ModelAutoUpdater.bulkUpdateTarget(
            m, "v10d-dr5pro", null)?.version)
        assertFalse(ModelAutoUpdater.shouldPinOnUserInstalled(
            m, small, ModelInstallOrigin.SYSTEM_SELECTED))
        // 最新版被忽略时更新按钮装同代小更新：同样系统选定，不锁。
        assertFalse(ModelAutoUpdater.shouldPinOnUserInstalled(
            m, small, ModelInstallOrigin.SYSTEM_SELECTED))
        // 详情页手动指定 v10e：特意装旧版，锁定。
        assertTrue(ModelAutoUpdater.shouldPinOnUserInstalled(
            m, small, ModelInstallOrigin.USER_SPECIFIED))
        // 装最新版不锁；没装成（版本为空）不锁。
        assertFalse(ModelAutoUpdater.shouldPinOnUserInstalled(
            m, m.versions.first(), ModelInstallOrigin.USER_SPECIFIED))
        assertFalse(ModelAutoUpdater.shouldPinOnUserInstalled(
            m, null, ModelInstallOrigin.USER_SPECIFIED))
    }

    /** 手动导入按用户指定算：导入旧版锁定，导入同代变体不锁定。 */
    @Test fun manualImportPinsOldVersionButNotVariant() {
        val m = ModelInfo(CandidateModelCatalog.NGRAM, "", "", ModelCategory.CANDIDATE,
            versions = listOf(
                ModelVersion(version = "v10e-34m-dr5pro"),
                ModelVersion(version = "v10e-r6pro", variantOf = "v10e-34m-dr5pro"),
                ModelVersion(version = "v10d-dr5pro"),
            ))
        assertTrue(ModelAutoUpdater.shouldPinOnUserInstalled(
            m, m.versions.first { it.version == "v10d-dr5pro" },
            ModelInstallOrigin.USER_SPECIFIED))
        assertFalse(ModelAutoUpdater.shouldPinOnUserInstalled(
            m, m.versions.first { it.version == "v10e-r6pro" },
            ModelInstallOrigin.USER_SPECIFIED))
    }

    /** 旧版无来源标记的锁定：全部更新误锁的样子能解开，用户特意装旧版的样子不解。 */
    @Test fun legacyPinMigrationUnlocksOnlyBulkMisLockShape() {
        // 跨代新版在前、装着同代小更新且被锁：全部更新误锁，解开。
        val cross = tier("v11b-67m-r7pro", "v10e-34m-dr5pro", "v10d-dr5pro")
        assertTrue(ModelAutoUpdater.legacyPinLooksMisLocked(
            cross, "v10e-34m-dr5pro", pinned = "v10e-34m-dr5pro"))
        // 之后又有同代小更新时误锁仍解得开（不然永远停更）。
        val newerSmall = tier("v11b-67m-r7pro", "v10f-34m-dr5pro", "v10e-34m-dr5pro")
        assertTrue(ModelAutoUpdater.legacyPinLooksMisLocked(
            newerSmall, "v10e-34m-dr5pro", pinned = "v10e-34m-dr5pro"))
        // 最新版被忽略、装着次新版被锁：全部更新装次新版误锁，解开。
        val other = model(v3, v2, v1)
        assertTrue(ModelAutoUpdater.legacyPinLooksMisLocked(
            other, "v2", pinned = "v2", ignored = "v3"))
        // 最新版能正常更新、装着旧版被锁：用户特意装的，不解。
        assertFalse(ModelAutoUpdater.legacyPinLooksMisLocked(
            other, "v2", pinned = "v2"))
        // 跨代在前、装着更旧的同代版被锁：同样是误锁形状（解开后只自动换同代）。
        assertTrue(ModelAutoUpdater.legacyPinLooksMisLocked(
            cross, "v10d-dr5pro", pinned = "v10d-dr5pro"))
        // 锁定与装着的对不上、没锁定、锁的正是最新版：都不按误锁解。
        assertFalse(ModelAutoUpdater.legacyPinLooksMisLocked(
            cross, "v10d-dr5pro", pinned = "v10e-34m-dr5pro"))
        assertFalse(ModelAutoUpdater.legacyPinLooksMisLocked(
            cross, "v10e-34m-dr5pro", pinned = null))
        assertFalse(ModelAutoUpdater.legacyPinLooksMisLocked(
            cross, "v11b-67m-r7pro", pinned = "v11b-67m-r7pro"))
    }

    @Test fun scansAtMostEverySixHoursAcrossRestarts() {
        val hour = 60 * 60 * 1000L
        val last = 1_000_000_000_000L
        assertTrue(ModelAutoUpdater.scanDue(0L, last))
        assertFalse(ModelAutoUpdater.scanDue(last, last + 10 * 60 * 1000L))
        assertFalse(ModelAutoUpdater.scanDue(last, last + 5 * hour))
        assertTrue(ModelAutoUpdater.scanDue(last, last + 6 * hour))
        // 时钟往回调过：不卡住。
        assertTrue(ModelAutoUpdater.scanDue(last, last - hour))
    }
}
