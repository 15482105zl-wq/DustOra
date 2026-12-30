package com.kingzcheung.xime.ui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.model.ModelCategory
import com.kingzcheung.xime.model.ModelInfo
import com.kingzcheung.xime.model.ModelVersion
import com.kingzcheung.xime.model.CandidateModelCatalog
import com.kingzcheung.xime.ui.settings.BuiltinOcrModelRow
import com.kingzcheung.xime.ui.settings.ModelLocalRow
import com.kingzcheung.xime.ui.settings.ModelMeteredDownloadDialog
import com.kingzcheung.xime.viewmodel.PendingMeteredDownload
import com.kingzcheung.xime.ui.theme.XimeTheme
import com.kingzcheung.xime.viewmodel.ModelCheckState
import com.kingzcheung.xime.viewmodel.ModelItemState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * B2 模型管理行：名称、类别白话、大小、日期齐，状态是标签 chip（最新/有新版本/检查失败），
 * 内置拍照识别行同样有大小、日期和状态标签，不再只有一句说明。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w460dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModelLocalRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun item(id: String, installed: String, sizeMb: Long = 7) = ModelItemState(
        model = ModelInfo(
            id, "手写模型", "", ModelCategory.HANDWRITING,
            versions = listOf(
                ModelVersion(version = "v2", date = "2026-12-01"),
                ModelVersion(version = "v1", date = "2026-11-01"),
            ),
        ),
        isDownloaded = true,
        diskSize = sizeMb * 1024 * 1024,
        installedVersion = installed,
    )

    @Test fun statusIsAChipAndBuiltinOcrHasSizeDateStatus() {
        rule.setContent {
            XimeTheme(darkTheme = false) {
                Box(Modifier.fillMaxSize().padding(16.dp)) {
                    Column {
                        ModelLocalRow(item("latest-model", "v2"), autoUpdate = false, onDelete = {})
                        ModelLocalRow(item("update-model", "v1"), autoUpdate = false, onDelete = {})
                        ModelLocalRow(
                            item("failed-model", "v2", sizeMb = 9), autoUpdate = false,
                            checkState = ModelCheckState.Failed("检查失败"), onDelete = {},
                        )
                        BuiltinOcrModelRow()
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("model-status:latest-model").assertExists()
        rule.onNodeWithTag("model-status:update-model").assertExists()
        rule.onNodeWithTag("model-status:failed-model").assertExists()
        // chip 容器不合并子文本，标签文字单独数：最新两处（含内置拍照识别）、有新版本/检查失败各一处。
        org.junit.Assert.assertEquals(2, rule.onAllNodesWithText("最新").fetchSemanticsNodes().size)
        org.junit.Assert.assertEquals(1, rule.onAllNodesWithText("有新版本").fetchSemanticsNodes().size)
        org.junit.Assert.assertEquals(1, rule.onAllNodesWithText("检查失败").fetchSemanticsNodes().size)
        // 大小、日期在详情行，类别是白话标签。
        rule.onNodeWithText("约 7 MB · 2026-12-01", substring = true).assertExists()
        org.junit.Assert.assertEquals(3, rule.onAllNodesWithText("手写").fetchSemanticsNodes().size)
        // 内置拍照识别：大小（目录三份合计约 21 MB）、完整版内置说明、状态标签都在。
        rule.onNodeWithTag("builtin-ocr-model").assertExists()
        rule.onNodeWithTag("model-status:builtin-ocr").assertExists()
        rule.onNodeWithText("约 21 MB", substring = true).assertExists()
        rule.onNodeWithText("完整版内置，无需下载", substring = true).assertExists()
        rule.onNodeWithText("拍照识别").assertExists()
    }

    /** 跨代提示行有「忽略此版」和手动「更新」；忽略过这一版后忽略按钮消失。移动数据确认框能渲染。 */
    @Test fun crossGenerationRowHasIgnoreAndMeteredDialogRenders() {
        fun sentence(ignored: String?) = ModelItemState(
            model = ModelInfo(
                CandidateModelCatalog.NGRAM, "整句模型", "", ModelCategory.CANDIDATE,
                versions = listOf(
                    ModelVersion(version = "v11b-67m-r7pro"),
                    ModelVersion(version = "v10d-dr5pro"),
                ),
            ),
            isDownloaded = true,
            diskSize = 7L * 1024 * 1024,
            installedVersion = "v10d-dr5pro",
            ignoredVersion = ignored,
        )
        rule.setContent {
            XimeTheme(darkTheme = false) {
                Column {
                    ModelLocalRow(sentence(null), autoUpdate = true, onDelete = {})
                    ModelMeteredDownloadDialog(
                        PendingMeteredDownload(CandidateModelCatalog.NGRAM, "整句模型",
                            24L * 1024 * 1024, null, false),
                        onConfirm = {}, onDismiss = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("model-ignore:${CandidateModelCatalog.NGRAM}").assertExists()
        rule.onNodeWithTag("model-update:${CandidateModelCatalog.NGRAM}").assertExists()
        rule.onNodeWithText("跨代不自动更新", substring = true).assertExists()
        rule.onNodeWithTag("model-metered-confirm").assertExists()
        rule.onNodeWithText("用移动数据下载？").assertExists()
    }

    @Test fun ignoredCrossGenerationRowHasNoIgnoreButton() {
        rule.setContent {
            XimeTheme(darkTheme = false) {
                ModelLocalRow(
                    ModelItemState(
                        model = ModelInfo(
                            CandidateModelCatalog.NGRAM, "整句模型", "", ModelCategory.CANDIDATE,
                            versions = listOf(
                                ModelVersion(version = "v11b-67m-r7pro"),
                                ModelVersion(version = "v10d-dr5pro"),
                            ),
                        ),
                        isDownloaded = true,
                        installedVersion = "v10d-dr5pro",
                        ignoredVersion = "v11b-67m-r7pro",
                    ),
                    autoUpdate = true, onDelete = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("model-ignore:${CandidateModelCatalog.NGRAM}").assertDoesNotExist()
    }
}
