package com.kingzcheung.xime.ui.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kingzcheung.xime.model.MissingModels
import com.kingzcheung.xime.model.SentenceModelGuarantee
import com.kingzcheung.xime.service.CandidateState
import kotlinx.coroutines.delay

/** 打开键盘后提示显示多久。 */
private const val NOTICE_MS = 5_000L

/**
 * 缺模型提示同一项每次开机只提示一次（2.0.70 条 14）：进程内记下提示过的项，
 * 每次打开键盘不再重复弹同一条；缺的项变了（新缺一项）那一项照常提示一次。
 * 下载进度提示不在此列（下完就没了）。
 */
internal object MissingNoticeOncePerBoot {
    private val shown = mutableSetOf<MissingModels.Kind>()
    /** 挑第一个这次开机还没提示过的缺项并记下；都提示过返回 null。 */
    @Synchronized fun pick(missing: List<MissingModels.Missing>): MissingModels.Missing? {
        val next = missing.firstOrNull { it.kind !in shown } ?: return null
        shown += next.kind
        return next
    }
    @Synchronized fun shownKinds(): Set<MissingModels.Kind> = shown.toSet()
}

/**
 * 缺模型时键盘顶上一行短提示（2.0.69 条 10：整句、第二意见、语音都算，一行短话如
 * 「缺语音模型，点这里下载」；点了直达对应模型下载页；右边 ✕ 可点掉；只占顶上一行、不盖按键）。
 *
 * 同一项每次开机只提示一次（条 14），显示 [NOTICE_MS] 毫秒就收起、点掉也算提示过：
 * 它盖在工具栏上，一直挂着工具栏就一直点不到。正在下载整句模型时显示下载进度一行。
 * 这一行有候选、联想或剪贴板内容时不显示；和语音提示、「已忘记…撤销」同一个位置，那两条在时让给它们。
 * 所有布局（九键、14 键、26 键、双拼、手写、英文）都显示。
 * 每次打开键盘顺便叫一次 [SentenceModelGuarantee.wakeUp]：在等重试的马上再试（两次至少隔 30 秒）。
 */
@Composable
internal fun BoxScope.KeyboardSentenceModelNoticeLayer(
    candidateState: State<CandidateState>,
    inputSessionId: Long,
    allowed: Boolean,
    keyTextColor: Color,
    keyboardBgColor: Color,
    keyboardContext: android.content.Context,
) {
    var fresh by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    LaunchedEffect(inputSessionId) {
        SentenceModelGuarantee.wakeUp(keyboardContext)
        dismissed = false
        fresh = true
        delay(NOTICE_MS)
        fresh = false
    }
    val status by SentenceModelGuarantee.status.collectAsState()
    // 缺哪个报哪个（整句优先，其次第二意见、语音）；正在下载整句模型时报进度，点进去看进度。
    val missing by produceState(emptyList<MissingModels.Missing>(), status, inputSessionId) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { MissingModels.missing(keyboardContext) }.getOrDefault(emptyList())
        }
    }
    val downloading = status as? SentenceModelGuarantee.Status.Downloading
    // 同一项每次开机只提示一次（条 14）：挑还没提示过的第一项；真正显示出来才记下，
    // 被候选行挡住没显示的不算提示过，下次打开键盘还能提醒。
    val missingNotice = missing.firstOrNull { it.kind !in MissingNoticeOncePerBoot.shownKinds() }
    val notice = when {
        downloading != null -> SentenceModelGuarantee.noticeText(downloading)
        else -> missingNotice?.shortText
    } ?: return
    val targetModelId = when {
        downloading != null -> com.kingzcheung.xime.model.CandidateModelCatalog.NGRAM_LITE
        else -> missingNotice?.modelId
    } ?: return
    val rowInUse = candidateState.value.let { it.isComposing || it.inputText.isNotEmpty() ||
        it.candidates.isNotEmpty() || it.associationCandidates.isNotEmpty() }
    val visible = allowed && fresh && !dismissed && !rowInUse
    LaunchedEffect(visible, missingNotice?.kind, inputSessionId) {
        if (visible && downloading == null && missingNotice != null)
            MissingNoticeOncePerBoot.pick(listOf(missingNotice))
    }
    if (!visible) return
    Box(Modifier.matchParentSize().then(Modifier.zIndex(21f)), contentAlignment = Alignment.TopCenter) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(8.dp)
                .background(keyboardBgColor.copy(alpha = 0.95f), RoundedCornerShape(8.dp))
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Text(notice, color = keyTextColor, fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable {
                    // 点提示直达对应模型下载页（缺语音进语音模型页、缺新引擎进均衡档页）。
                    keyboardContext.startActivity(com.kingzcheung.xime.service.settingsActivityIntent(keyboardContext,
                        com.kingzcheung.xime.ui.settings.SettingsRoutes.modelMarketDetail(targetModelId)))
                }.testTag("sentence-model-notice"))
            Text("✕", color = keyTextColor, fontSize = 13.sp,
                modifier = Modifier.clickable { dismissed = true }
                    .padding(horizontal = 8.dp, vertical = 2.dp)
                    .testTag("sentence-model-notice-dismiss"))
        }
    }
}
