package com.kingzcheung.xime.ui.keyboard

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kingzcheung.xime.update.AppRelease
import com.kingzcheung.xime.update.AppUpdateState
import com.kingzcheung.xime.update.AppUpdater

/**
 * 键盘上方的新版本提示卡（boss 2026-12-13 批准模板）：标题「发现新版本 X」、更新内容、
 * 三个按钮「立即更新 / 稍后提示 / 不再提示」。只在键盘弹出那一刻由
 * [AppUpdater.onKeyboardShown] 置上：打开时只后台查，查到的新版下次打开才弹，打字中途不蹦。
 * 卡片高度封顶在键盘区可用高度内，更新内容区可滑，三个按钮固定卡底完整可见
 * （2026-12-14 真机：长说明把按钮顶出卡外只露蓝边）。底字走 [keyboardCardColors] 成对取色；
 * 点卡外等同「稍后提示」。
 */
@Composable
internal fun KeyboardUpdatePrompt(modifier: Modifier = Modifier) {
    val prompt by AppUpdater.keyboardPrompt.collectAsStateWithLifecycle()
    val release = prompt ?: return
    val state by AppUpdater.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    KeyboardUpdatePromptOverlay(
        release = release,
        state = state,
        modifier = modifier,
        onScrimClick = {
            if (state is AppUpdateState.Failed) {
                AppUpdater.dismissFailure(); AppUpdater.dismissKeyboardPrompt()
            } else AppUpdater.snoozeKeyboardPrompt(context)
        },
        isMeteredNetwork = { AppUpdater.isMeteredNetwork(context) },
        onDownload = { AppUpdater.download(context, release) },
        onInstall = { file ->
            if (AppUpdater.install(context, file)) AppUpdater.dismissKeyboardPrompt()
        },
        onOpenReleasePage = {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(release.pageUrl))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            AppUpdater.dismissKeyboardPrompt()
        },
        onSnooze = {
            // 下载中/已下好点「稍后提示」只关卡，不记 1 天静默，进度下次弹出照常显示。
            if (state is AppUpdateState.Failed) {
                // 失败态不受「稍后」限制，只记稍后关不掉；关闭就清失败态。
                AppUpdater.dismissFailure(); AppUpdater.dismissKeyboardPrompt()
            } else if (state is AppUpdateState.Downloading || state is AppUpdateState.ReadyToInstall) {
                AppUpdater.dismissKeyboardPrompt()
            } else {
                AppUpdater.snoozeKeyboardPrompt(context)
            }
        },
        onNever = { AppUpdater.neverPromptOnKeyboard(context) },
    )
}

/** 覆盖层：整键盘区遮罩 + 居中卡片，卡片高度按键盘区可用高度封顶（渲染测试直接核这一层）。 */
@Composable
internal fun KeyboardUpdatePromptOverlay(
    release: AppRelease,
    state: AppUpdateState,
    modifier: Modifier = Modifier,
    onScrimClick: () -> Unit = {},
    isMeteredNetwork: () -> Boolean = { false },
    onDownload: () -> Unit = {},
    onInstall: (java.io.File) -> Unit = {},
    onOpenReleasePage: () -> Unit = {},
    onSnooze: () -> Unit = {},
    onNever: () -> Unit = {},
) {
    val cardColors = keyboardCardColors()
    SplitGapTouchCover()
    BoxWithConstraints(
        modifier = modifier
            .background(cardColors.scrim)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onScrimClick,
            )
            .testTag("keyboard-update-prompt"),
        contentAlignment = Alignment.Center,
    ) {
        // 卡片不超键盘区可用高度（上下各留 12dp）：矮键盘/大字号时先压更新内容区，按钮不被顶出去。
        val cardMaxHeight = (maxHeight - 24.dp).coerceAtLeast(0.dp)
        KeyboardUpdatePromptCard(
            release = release,
            state = state,
            cardColors = cardColors,
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .heightIn(max = cardMaxHeight),
            isMeteredNetwork = isMeteredNetwork,
            onDownload = onDownload,
            onInstall = onInstall,
            onOpenReleasePage = onOpenReleasePage,
            onSnooze = onSnooze,
            onNever = onNever,
        )
    }
}

/** 提示卡本体（与状态来源分开，渲染测试直接喂长/短更新内容核按钮可见）。 */
@Composable
internal fun KeyboardUpdatePromptCard(
    release: AppRelease,
    state: AppUpdateState,
    cardColors: KeyboardCardColors,
    modifier: Modifier = Modifier,
    isMeteredNetwork: () -> Boolean = { false },
    onDownload: () -> Unit = {},
    onInstall: (java.io.File) -> Unit = {},
    onOpenReleasePage: () -> Unit = {},
    onSnooze: () -> Unit = {},
    onNever: () -> Unit = {},
) {
    // 按量计费网络下点「立即更新」先确认一次（包约 194MB），确认后才下载。
    var confirmMetered by remember(release.version) { mutableStateOf(false) }
    Card(
        onClick = {},
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.testTag("keyboard-update-prompt-card"),
        colors = CardDefaults.cardColors(containerColor = cardColors.card),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Text(
                text = updatePromptTitle(state, release),
                style = MaterialTheme.typography.titleMedium,
                color = cardColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            // 更新内容可滑且是唯一可压缩的一段：卡片封顶时它先让出高度，
            // 标题和底部按钮行不被挤出卡外；内容短时卡片跟着收矮，不留大片空白。
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .heightIn(max = 180.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("keyboard-update-prompt-notes"),
            ) {
                Text(
                    text = updatePromptBody(state, release),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cardColors.text.copy(alpha = .75f),
                )
            }
            Spacer(Modifier.height(14.dp))
            if (state is AppUpdateState.Failed && !confirmMetered) {
                Row(Modifier.fillMaxWidth().testTag("keyboard-update-prompt-failed-buttons"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            if (release.asset != null) {
                                if (isMeteredNetwork()) confirmMetered = true else onDownload()
                            } else onOpenReleasePage()
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            .testTag("keyboard-update-prompt-retry"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = readableThemeText(
                                MaterialTheme.colorScheme.onPrimary, MaterialTheme.colorScheme.primary),
                        ),
                    ) { Text("重试", maxLines = 1) }
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = onOpenReleasePage,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .testTag("keyboard-update-prompt-release-page"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("打开发布页", color = cardColors.text, maxLines = 1) }
                    Spacer(Modifier.width(4.dp))
                    TextButton(
                        onClick = onSnooze,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .testTag("keyboard-update-prompt-close"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("关闭", color = cardColors.text.copy(alpha = .75f), maxLines = 1) }
                }
            } else if (confirmMetered) {
                val sizeMb = release.asset?.sizeBytes?.takeIf { it > 0 }
                    ?.let { "约 ${(it + 512 * 1024) / (1024 * 1024)}MB" } ?: "约 194MB"
                Text(
                    "当前是按量计费网络，安装包$sizeMb，继续下载会用流量。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cardColors.text,
                    modifier = Modifier.testTag("keyboard-update-prompt-metered"),
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            confirmMetered = false
                            onDownload()
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            .testTag("keyboard-update-prompt-metered-confirm"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = readableThemeText(
                                MaterialTheme.colorScheme.onPrimary, MaterialTheme.colorScheme.primary),
                        ),
                    ) { Text("继续下载", maxLines = 1) }
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { confirmMetered = false },
                        modifier = Modifier.heightIn(min = 48.dp)
                            .testTag("keyboard-update-prompt-metered-cancel"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("取消", color = cardColors.text, maxLines = 1) }
                }
            } else Row(
                Modifier.fillMaxWidth().testTag("keyboard-update-prompt-buttons"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val accent = MaterialTheme.colorScheme.primary
                Button(
                    onClick = {
                        when (val current = state) {
                            is AppUpdateState.ReadyToInstall -> onInstall(current.file)
                            else -> if (release.asset != null) {
                                if (isMeteredNetwork()) confirmMetered = true else onDownload()
                            } else {
                                onOpenReleasePage()
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("keyboard-update-prompt-update"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = readableThemeText(MaterialTheme.colorScheme.onPrimary, accent),
                    ),
                ) {
                    Text(
                        when (state) {
                            is AppUpdateState.Downloading -> "下载中…"
                            is AppUpdateState.ReadyToInstall -> "立即安装"
                            is AppUpdateState.Failed -> "重新下载"
                            else -> "立即更新"
                        },
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = onSnooze,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("keyboard-update-prompt-snooze"),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("稍后提示", color = cardColors.text, maxLines = 1)
                }
                Spacer(Modifier.width(4.dp))
                TextButton(
                    onClick = onNever,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("keyboard-update-prompt-never"),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("不再提示", color = cardColors.text.copy(alpha = .75f), maxLines = 1)
                }
            }
        }
    }
}

private fun updatePromptTitle(state: AppUpdateState, release: AppRelease): String = when (state) {
    is AppUpdateState.Downloading -> "正在下载 ${release.version}"
    is AppUpdateState.ReadyToInstall -> "${release.version} 已下载好"
    is AppUpdateState.Failed -> "${release.version} 下载失败"
    else -> "发现新版本 ${release.version}"
}

private fun updatePromptBody(state: AppUpdateState, release: AppRelease): String = when (state) {
    is AppUpdateState.Downloading -> {
        val percent = if (state.total > 0) (state.downloaded * 100 / state.total).toInt() else 0
        "已下载 $percent%，下好后点「立即安装」。"
    }
    is AppUpdateState.ReadyToInstall -> "点「立即安装」在系统界面确认安装，设置和数据保留。"
    is AppUpdateState.Failed -> state.message + (state.detail?.let { "\n$it" } ?: "")
    else -> releaseNotesExcerpt(release)
        ?: "在应用内直接更新即可，无需卸载，设置和数据保留。"
}

/**
 * 更新内容取发布说明（Release 正文）要点：去掉标题行和 Markdown 记号，留正文行。
 * 取不到返回 null，卡片只写版本号加一句通用话，不编内容。
 */
internal fun releaseNotesExcerpt(release: AppRelease): String? {
    val markdown = release.notes.firstOrNull { it.version == release.version }?.markdown
        ?: release.notes.firstOrNull()?.markdown
        ?: return null
    val lines = markdown.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { line ->
            line.removePrefix("- ").removePrefix("* ")
                .replace(Regex("""\[([^\]]+)\]\([^)]+\)"""), "$1")
                .replace("**", "").replace("`", "")
        }
        .filter { it.isNotEmpty() }
        .take(8)
        .toList()
    return lines.joinToString("\n").ifBlank { null }
}
