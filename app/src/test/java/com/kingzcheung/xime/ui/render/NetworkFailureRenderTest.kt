package com.kingzcheung.xime.ui.render

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.keyboard.KeyboardUpdatePromptOverlay
import com.kingzcheung.xime.ui.settings.AppUpdateHomeNotice
import com.kingzcheung.xime.ui.settings.AppUpdateSection
import com.kingzcheung.xime.ui.settings.ModelCheckSection
import com.kingzcheung.xime.ui.theme.XimeTheme
import com.kingzcheung.xime.update.AppRelease
import com.kingzcheung.xime.update.AppReleaseAsset
import com.kingzcheung.xime.update.AppUpdateState
import com.kingzcheung.xime.update.ReleaseNote
import com.kingzcheung.xime.update.UpdateFailureStage
import com.kingzcheung.xime.update.UpdateNetworkKind
import com.kingzcheung.xime.update.updateFailureAdvice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.SocketTimeoutException

/**
 * C3：网络失败建议在四个真实入口的样子——关于页、设置首页、键盘提示卡、模型管理。
 * 平时只断言文案和按钮；设 CYIME_RENDER_OUT 时另存四张真实 Compose 渲染图。
 * 失败态绝不能出现「已是最新」。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w460dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkFailureRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val asset = AppReleaseAsset(
        name = "DustOra-2.0.24-arm64-v8a.apk",
        url = "https://github.com/15482105zl-wq/DustOra/releases/download/2.0.24/DustOra-2.0.24-arm64-v8a.apk",
        sizeBytes = 86L * 1024 * 1024,
        sha256 = null,
    )
    private val release = AppRelease(
        version = "2.0.24",
        tag = "2.0.24",
        pageUrl = "https://github.com/15482105zl-wq/DustOra/releases/tag/2.0.24",
        asset = asset,
        notes = listOf(ReleaseNote("2.0.24", "- 解锁后打开键盘更顺。")),
    )
    private val advice = updateFailureAdvice(
        UpdateNetworkKind.WIFI, UpdateFailureStage.DOWNLOAD, asset.sizeBytes, SocketTimeoutException(),
    )
    private val failed = AppUpdateState.Failed(advice.message, release, advice.detail)
    // 模型管理查的是网上目录，不是安装包；截图照生产调用的检查阶段和说法。
    private val modelAdvice = updateFailureAdvice(
        UpdateNetworkKind.WIFI, UpdateFailureStage.CHECK, 0, SocketTimeoutException(),
        subject = "网上模型目录放在网上", unreachable = "网上模型目录",
    )
    private val modelFailed = modelAdvice.message + "\n" + modelAdvice.detail

    private fun shot(name: String) {
        val out = System.getenv("CYIME_RENDER_OUT")?.takeIf { it.isNotBlank() } ?: return
        File(out).mkdirs()
        val root = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { root.draw(android.graphics.Canvas(bitmap)) }
        File(out, "network-failure-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun assertFailureButtons() {
        rule.onNodeWithText("重试").assertExists()
        rule.onNodeWithText("打开发布页").assertExists()
        rule.onNodeWithText("关闭").assertExists()
        rule.onNodeWithText("已是最新", substring = true).assertDoesNotExist()
    }

    @Test fun failureAdviceRendersAtEveryEntry() {
        val page = mutableIntStateOf(0)
        rule.setContent {
            XimeTheme(darkTheme = false) {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Text(
                        listOf("关于页 · 版本更新", "设置首页 · 版本更新", "键盘上方提示卡", "模型管理 · 模型更新")[page.intValue],
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(Modifier.height(16.dp))
                    when (page.intValue) {
                        0 -> AppUpdateSection(stateOverride = failed)
                        1 -> AppUpdateHomeNotice(
                            state = failed, release = release, onShowNotes = {}, onOpenAbout = {},
                        )
                        2 -> Box(Modifier.size(428.dp, 420.dp)) {
                            KeyboardUpdatePromptOverlay(
                                release = release, state = failed, modifier = Modifier.size(428.dp, 420.dp),
                            )
                        }
                        else -> ModelCheckSection(
                            checking = false, failed = modelFailed, lastCheckMs = 0L,
                            hasUpdates = false, onRefresh = {}, onUpdateAll = {},
                        )
                    }
                }
            }
        }

        rule.waitForIdle()
        rule.onNodeWithText("关掉 Wi-Fi 改用移动数据再试", substring = true).assertExists()
        assertFailureButtons()
        shot("about")

        rule.runOnIdle { page.intValue = 1 }
        rule.waitForIdle()
        rule.onNodeWithText("关掉 Wi-Fi 改用移动数据再试", substring = true).assertExists()
        assertFailureButtons()
        shot("home")

        rule.runOnIdle { page.intValue = 2 }
        rule.waitForIdle()
        rule.onNodeWithText("2.0.24 下载失败").assertExists()
        rule.onNodeWithText("关掉 Wi-Fi 改用移动数据再试", substring = true).assertExists()
        rule.onNodeWithTag("keyboard-update-prompt-retry").assertExists()
        rule.onNodeWithTag("keyboard-update-prompt-release-page").assertExists()
        rule.onNodeWithTag("keyboard-update-prompt-close").assertExists()
        rule.onNodeWithText("已是最新", substring = true).assertDoesNotExist()
        shot("keyboard")

        rule.runOnIdle { page.intValue = 3 }
        rule.waitForIdle()
        rule.onNodeWithTag("model-check-status").assertTextEquals(modelFailed)
        rule.onNodeWithTag("model-check-update").assertExists()
        rule.onNodeWithText("已是最新", substring = true).assertDoesNotExist()
        shot("model")
    }
}
