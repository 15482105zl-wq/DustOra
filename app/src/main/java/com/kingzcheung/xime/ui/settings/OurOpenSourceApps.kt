package com.kingzcheung.xime.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.ui.i18n.Text

/**
 * 设置首页「官方网站」上面一行的「我们的开源应用」：点开弹窗介绍同作者的
 * DustSkip 与 DustGo，下载与源码都指向各自的 GitHub 仓库。文案只写功能与
 * 开源说明，不写销售用语；版本号与仓库地址只在这一处维护。
 */
internal data class OurOpenSourceApp(
    val name: String,
    val version: String,
    val paragraphs: List<String>,
    val repoUrl: String,
    /** 下载直连该版本正式包的安装包文件，不跳发布页；升版时与 version 一起改。 */
    val downloadUrl: String,
)

internal val OurOpenSourceApps: List<OurOpenSourceApp> = listOf(
    OurOpenSourceApp(
        name = "DustSkip",
        version = "1.7.12",
        paragraphs = listOf(
            "DustSkip 是一款安卓辅助工具，包含四项功能：自动跳过开屏广告、通知朗读、来电免打扰、运营商组件静默。四项功能各自独立开关，可按需要分别启用。",
            "自动跳过开屏广告：应用启动出现开屏广告时，自动点击跳过按钮，规则持续维护。",
            "通知朗读：收到通知时朗读通知内容，只朗读用户勾选的应用，可随时停止。",
            "来电免打扰：来电时按设定处理，减少来电打扰。",
            "运营商组件静默：支持部分品牌的运营商组件静默：vivo、OPPO、一加、realme、魅族，以及联通 SystemHelper；另支持小米两个厂商数据组件。部分机型未实机验证，华为、荣耀专属组件暂不支持。",
            "Dust 岛：通知以岛形卡片呈现的效果正在测试中，尚未进入正式版，正式版 1.7.12 不包含此功能。",
            "开源说明：源码公开于 GitHub 仓库 15482105zl-wq/DustSkip，发布版本与更新说明在仓库的 Releases 页面。",
        ),
        repoUrl = "https://github.com/15482105zl-wq/DustSkip",
        downloadUrl = "https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.12/dustskip-v1.7.12.apk",
    ),
    OurOpenSourceApp(
        name = "DustGo",
        version = "1.0.9",
        paragraphs = listOf(
            "DustGo 是谷歌框架助手，用于检测手机上谷歌服务框架、Google Play 服务与 Google Play 商店的安装情况：缺少哪一项、安装是否可用，逐项显示，并按顺序引导安装，安装完成后重新检测确认。",
            "不同品牌处理方式不同：vivo、iQOO 机型先检查系统设置中的 Google 入口，有入口时只需安装 Google Play 商店；华为机型提供 GBox 方案；其他机型按服务框架、Google Play 服务、Google Play 商店的顺序安装。",
            "应用内提供安装包下载与进度显示，并可检测谷歌服务的连通情况。",
            "开源说明：源码公开于 GitHub 仓库 15482105zl-wq/DustGo，采用 Apache-2.0 许可证，发布版本与更新说明在仓库的 Releases 页面。",
        ),
        repoUrl = "https://github.com/15482105zl-wq/DustGo",
        downloadUrl = "https://github.com/15482105zl-wq/DustGo/releases/download/v1.0.9/DustGo-v1.0.9.apk",
    ),
)

@Composable
internal fun OurOpenSourceAppsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("我们的开源应用") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                    .testTag("our-open-source-apps"),
            ) {
                Text(
                    "以下应用与 DustOra 由同一作者开发维护，源码公开在 GitHub，可查看源码、发布记录与更新说明。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OurOpenSourceApps.forEachIndexed { index, app ->
                    Spacer(Modifier.height(16.dp))
                    if (index > 0) {
                        HorizontalDivider()
                        Spacer(Modifier.height(16.dp))
                    }
                    Text(
                        "${app.name} ${app.version}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    app.paragraphs.forEach { paragraph ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            paragraph,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row {
                        TextButton(
                            onClick = { open(app.downloadUrl) },
                            modifier = Modifier.testTag("our-app-download:${app.name}"),
                        ) { Text("下载") }
                        TextButton(
                            onClick = { open(app.repoUrl) },
                            modifier = Modifier.testTag("our-app-source:${app.name}"),
                        ) { Text("查看源码") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
