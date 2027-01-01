package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.model.CandidateModelCatalog
import com.kingzcheung.xime.model.ModelCategory
import com.kingzcheung.xime.model.ModelInfo
import com.kingzcheung.xime.model.ModelInstallOrigin
import com.kingzcheung.xime.model.ModelVersion
import com.kingzcheung.xime.viewmodel.ModelItemState
import com.kingzcheung.xime.viewmodel.PendingMeteredDownload
import com.kingzcheung.xime.viewmodel.dequeueMetered
import com.kingzcheung.xime.viewmodel.enqueueMetered
import com.kingzcheung.xime.viewmodel.updateAllToast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 详情页版本按钮按版本判已安装；全部更新跳过提示；忽略后不再提示有更新。 */
class ModelVersionActionTest {
    private val model = ModelInfo(
        CandidateModelCatalog.NGRAM, "整句", "", ModelCategory.CANDIDATE,
        versions = listOf("v11b-67m-r7pro", "v10e-34m-dr5pro", "v10d-dr5pro", "v10c-dr5pro")
            .map { ModelVersion(version = it) },
    )

    private fun label(installed: String?, downloaded: Boolean, version: String) =
        modelVersionActionLabel(model, installed, downloaded, model.versions.first { it.version == version })

    @Test fun versionButtonJudgedPerVersion() {
        // 装着 v10d：跨代新版有手动「更新」入口，同代小更新也是「更新」，自己那版「已安装」，更旧的「回退」。
        assertEquals("更新", label("v10d-dr5pro", true, "v11b-67m-r7pro"))
        assertEquals("更新", label("v10d-dr5pro", true, "v10e-34m-dr5pro"))
        assertEquals("已安装", label("v10d-dr5pro", true, "v10d-dr5pro"))
        assertEquals("回退", label("v10d-dr5pro", true, "v10c-dr5pro"))
        // 装了 v11 后回退 v10 有入口。
        assertEquals("已安装", label("v11b-67m-r7pro", true, "v11b-67m-r7pro"))
        assertEquals("回退", label("v11b-67m-r7pro", true, "v10d-dr5pro"))
        // 没装/认不出装着哪版：都是「下载」，不冒充已安装。
        assertEquals("下载", label(null, false, "v11b-67m-r7pro"))
        assertEquals("下载", label(null, true, "v11b-67m-r7pro"))
        assertEquals("下载", label("custom", true, "v11b-67m-r7pro"))
    }

    /** 2.0.68 整句档位详情：已装的那版在用标「在用」、已下载没在用标「已下载」，不冒充已生效。 */
    @Test fun installedVersionLabelFollowsTierInUse() {
        fun tierLabel(inUse: Boolean?, version: String) = modelVersionActionLabel(
            model, "v10d-dr5pro", true,
            model.versions.first { it.version == version }, tierInUse = inUse)
        assertEquals("在用", tierLabel(true, "v10d-dr5pro"))
        assertEquals("已下载", tierLabel(false, "v10d-dr5pro"))
        assertEquals("已安装", tierLabel(null, "v10d-dr5pro"))
        // 其他版本不受在用标记影响：更新/回退入口照旧。
        assertEquals("更新", tierLabel(false, "v10e-34m-dr5pro"))
        assertEquals("回退", tierLabel(true, "v10c-dr5pro"))
    }

    @Test fun hasUpdateStopsNaggingAfterIgnore() {
        fun item(installed: String, ignored: String? = null, pinned: String? = null) = ModelItemState(
            model = model, isDownloaded = true, installedVersion = installed,
            pinnedVersion = pinned, ignoredVersion = ignored,
        )
        assertTrue(item("v10d-dr5pro").hasUpdate)
        // 忽略跨代版但还有同代小更新：仍提示（同代可换）。
        assertTrue(item("v10d-dr5pro", ignored = "v11b-67m-r7pro").hasUpdate)
        // 忽略跨代版且已装同代最新：不再提示。
        assertFalse(item("v10e-34m-dr5pro", ignored = "v11b-67m-r7pro").hasUpdate)
        // 已锁定仍算有更新（手动入口保留）；已装最新版不算。
        assertTrue(item("v10d-dr5pro", pinned = "v10d-dr5pro").hasUpdate)
        assertFalse(item("v11b-67m-r7pro").hasUpdate)
        // 锁定+忽略叠加：还有同代小更新可手动换仍算有更新；只剩被忽略的那一版不再提示。
        assertTrue(item("v10d-dr5pro", ignored = "v11b-67m-r7pro", pinned = "v10d-dr5pro").hasUpdate)
        assertFalse(item("v10e-34m-dr5pro", ignored = "v11b-67m-r7pro", pinned = "v10e-34m-dr5pro").hasUpdate)
    }

    /** 首页计数与详情页同一判定：装着同代变体不报更新，按钮标「切换」不标「回退」。 */
    @Test fun homeCountAndLabelTreatVariantAsSibling() {
        val variantModel = ModelInfo(
            CandidateModelCatalog.NGRAM, "整句", "", ModelCategory.CANDIDATE,
            versions = listOf(
                ModelVersion(version = "v10d-dr5pro"),
                ModelVersion(version = "v10d-r6pro", variantOf = "v10d-dr5pro"),
                ModelVersion(version = "v10c-dr5pro"),
            ),
        )
        fun count(installed: String?) = homeModelUpdateCount(
            listOf(variantModel), mapOf(variantModel.id to installed), emptyMap())
        assertEquals(0, count("v10d-r6pro"))
        assertEquals(0, count("v10d-dr5pro"))
        assertEquals(1, count("v10c-dr5pro"))
        assertEquals(0, count(null))
        fun vlabel(installed: String, version: String) = modelVersionActionLabel(
            variantModel, installed, true, variantModel.versions.first { it.version == version })
        assertEquals("切换", vlabel("v10d-r6pro", "v10d-dr5pro"))
        assertEquals("切换", vlabel("v10d-dr5pro", "v10d-r6pro"))
        assertEquals("回退", vlabel("v10d-dr5pro", "v10c-dr5pro"))
    }

    @Test fun updateAllToastNamesSkips() {
        assertNull(updateAllToast(started = 2, crossGeneration = 0, pinned = 0, unknownGeneration = 0))
        assertEquals(
            "已开始更新 1 个模型；1 个跨代新版未更新，可在模型详情页手动更新；1 个已锁定当前版本，未更新",
            updateAllToast(started = 1, crossGeneration = 1, pinned = 1, unknownGeneration = 0))
        assertEquals(
            "没有可批量更新的模型；2 个跨代新版未更新，可在模型详情页手动更新",
            updateAllToast(started = 0, crossGeneration = 2, pinned = 0, unknownGeneration = 0))
        // 等确认移动数据下载的还没开始下，提示里分开说，不算已开始。
        assertEquals(
            "已开始更新 1 个模型；2 个模型等确认移动数据下载；1 个跨代新版未更新，可在模型详情页手动更新",
            updateAllToast(started = 1, crossGeneration = 1, pinned = 0, unknownGeneration = 0,
                waitingMetered = 2))
        assertEquals(
            "1 个模型等确认移动数据下载",
            updateAllToast(started = 0, crossGeneration = 0, pinned = 0, unknownGeneration = 0,
                waitingMetered = 1))
    }

    /** 全部更新带上几档整句模型时移动数据确认逐个排队，不互相覆盖；同模型不重复排。 */
    @Test fun meteredConfirmationsQueueInsteadOfOverwriting() {
        fun pending(id: String) = PendingMeteredDownload(id, id, 1L, null, false)
        val (shown1, queue1) = enqueueMetered(null, emptyList(), pending("a"))
        assertEquals("a", shown1?.modelId)
        assertTrue(queue1.isEmpty())
        val (shown2, queue2) = enqueueMetered(shown1, queue1, pending("b"))
        assertEquals("a", shown2?.modelId)
        assertEquals(listOf("b"), queue2.map { it.modelId })
        val (_, queue3) = enqueueMetered(shown2, queue2, pending("c"))
        val (_, queue4) = enqueueMetered(shown2, queue3, pending("b"))
        assertEquals(listOf("b", "c"), queue4.map { it.modelId })
        val (next1, rest1) = dequeueMetered(queue4)
        assertEquals("b", next1?.modelId)
        val (next2, rest2) = dequeueMetered(rest1)
        assertEquals("c", next2?.modelId)
        val (next3, rest3) = dequeueMetered(rest2)
        assertNull(next3)
        assertTrue(rest3.isEmpty())
    }
    /** 全部更新排队等移动数据确认：确认完来源仍是系统选定，不被误判手动指定而锁定。 */
    @Test fun meteredQueueKeepsInstallOrigin() {
        val bulk = PendingMeteredDownload("a", "a", 1L, model.versions[1], false,
            ModelInstallOrigin.SYSTEM_SELECTED)
        val detail = PendingMeteredDownload("b", "b", 1L, model.versions[2], false,
            ModelInstallOrigin.USER_SPECIFIED)
        val (shown, queue) = enqueueMetered(null, emptyList(), bulk)
        val (_, queue2) = enqueueMetered(shown, queue, detail)
        assertEquals(ModelInstallOrigin.SYSTEM_SELECTED, shown?.origin)
        val (next, _) = dequeueMetered(queue2)
        assertEquals(ModelInstallOrigin.USER_SPECIFIED, next?.origin)
    }

}
