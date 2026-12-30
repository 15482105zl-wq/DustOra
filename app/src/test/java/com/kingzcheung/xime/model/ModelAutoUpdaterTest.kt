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
        for (old in ngram.versions.drop(1)) assertEquals(latest.version, ModelAutoUpdater.pendingUpdate(ngram, old, null)?.version)
        val grammar = CandidateModelCatalog.models.first { it.id == CandidateModelCatalog.GRAMMAR }
        assertNull(ModelAutoUpdater.pendingUpdate(grammar, grammar.versions.last(), null))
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
        // 锁定的是另一版（之后手动装了别的）：不挡这次。
        assertFalse(ModelAutoUpdater.stillWanted(enabled = true, unmetered = true, pinned = "v2", installedVersion = "v1"))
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
