package com.kingzcheung.xime.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.ui.theme.CyMotion
import com.kingzcheung.xime.model.BuiltinModelCatalog
import com.kingzcheung.xime.model.CandidateModelCatalog
import com.kingzcheung.xime.model.FuzzyHabit
import com.kingzcheung.xime.model.InputPlan
import com.kingzcheung.xime.model.KeyboardWay
import com.kingzcheung.xime.model.SetupAnswers
import com.kingzcheung.xime.model.SetupFacts
import com.kingzcheung.xime.model.SetupGuide
import com.kingzcheung.xime.model.SetupGuidePlanner
import com.kingzcheung.xime.model.SetupItem
import com.kingzcheung.xime.model.SetupPlan
import com.kingzcheung.xime.model.SetupSource
import com.kingzcheung.xime.model.TypingWay
import com.kingzcheung.xime.model.VoiceUse
import kotlinx.coroutines.Dispatchers
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 按设备推荐配置：首次设置完成后出现一次，之后从设置首页「快速设置」进入。
 * 先问打字习惯（全拼／双拼哪一种／五笔、26 键／14 键／九键、分不清的读音）和用法（语音、字幕），再按设备情况给出
 * 打字方式要改的几项和要留、要下载、可以删的模型，全部用白话说明；只有点了“按推荐设置”才改设置和删文件。
 *
 * 引导页原则（用户 10-30）：字要大，选项卡要大，选中的那个一目了然（底色、粗边框、打勾三样一起变），
 * 过渡放慢到看得清（[CyMotion.GUIDE]），不靠小圆点或开关位置让人猜选了哪个。
 */
@Composable
fun SetupGuideScreen(firstRun: Boolean, onDone: () -> Unit, onOpenPerformance: (() -> Unit)? = null,
    /** 「更多配置」里的几行跳转（剪贴板同步、键盘尺寸、性能与省电）；不给就不列。 */
    onOpenRoute: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 从这页点进「性能与省电」等页面再返回时，这个界面会重新组合，remember 的回答全没了（用户 11-12）。
    // 回答、要删的模型、开关和完成页存在跟着这一页走的 ViewModel 里，回来照原样接着显示。
    val draft: SetupGuideDraft = viewModel()
    var facts by remember { mutableStateOf(draft.facts) }
    var answers by remember { mutableStateOf(draft.answers) }
    var applying by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf(draft.result) }
    var allowMetered by remember { mutableStateOf(draft.allowMetered) }
    var hideDoublePinyin by remember { mutableStateOf(draft.hideDoublePinyin) }
    LaunchedEffect(Unit) {
        val read = withContext(Dispatchers.IO) { SetupGuide.readFacts(context) }
        facts = read
        // 回来时设备情况重新读（期间可能下好了模型），已经选过的回答不换成推荐值。
        if (answers == null) answers = SetupGuidePlanner.suggest(read)
    }
    val plan = remember(facts, answers) {
        val f = facts; val a = answers
        if (f != null && a != null) SetupGuidePlanner.plan(f, a) else null
    }
    // 默认全部勾上“删掉”；换了回答，可删的那几项变了就重新全选；没变（如从别的页面回来）留着原来的勾选。
    val removable = plan?.remove?.map { it.id }?.toSet().orEmpty()
    var removeIds by remember(removable) { mutableStateOf(draft.removeIdsFor(removable) ?: removable) }
    SideEffect {
        draft.facts = facts
        draft.answers = answers
        draft.result = result
        draft.allowMetered = allowMetered
        draft.hideDoublePinyin = hideDoublePinyin
        draft.keepRemoveIds(removable, removeIds)
    }
    SetupGuideContent(
        facts = facts, plan = plan, removeIds = removeIds, allowMetered = allowMetered,
        applying = applying, result = result, firstRun = firstRun,
        hideDoublePinyin = hideDoublePinyin, onHideDoublePinyin = { hideDoublePinyin = it },
        onOpenPerformance = onOpenPerformance,
        onAnswers = { answers = it },
        onToggleRemove = { id, on -> removeIds = if (on) removeIds + id else removeIds - id },
        onAllowMetered = { allowMetered = it },
        onApply = {
            plan?.let { current ->
                applying = true
                scope.launch {
                    result = withContext(Dispatchers.IO) {
                        SetupGuide.apply(context, current, removeIds, allowMetered, hideDoublePinyin)
                    }
                    applying = false
                }
            }
        },
        onSkip = { SetupGuide.markShown(context); onDone() },
        onDone = onDone,
        scroll = draft.scroll,
    )
}

/**
 * 推荐配置页上已经选了的东西：在设置里跟着这一页的返回栈项，在首次设置里跟着 Activity。
 * 去「性能与省电」「更多配置」里的跳转页再回来不丢；关掉这一页（返回栈弹出）才清掉，下次进来照推荐重新选。
 */
class SetupGuideDraft : ViewModel() {
    var facts: SetupFacts? = null
    var answers: SetupAnswers? = null
    var result: SetupGuide.Result? = null
    var allowMetered: Boolean = false
    var hideDoublePinyin: Boolean = SetupGuidePlanner.HIDE_OTHER_DOUBLE_PINYIN_BY_DEFAULT
    val scroll = ScrollState(0)
    private var removable: Set<String>? = null
    private var removeIds: Set<String> = emptySet()

    /** 可删的还是同一批时返回上次的勾选。 */
    fun removeIdsFor(removable: Set<String>): Set<String>? = removeIds.takeIf { this.removable == removable }
    fun keepRemoveIds(removable: Set<String>, removeIds: Set<String>) {
        this.removable = removable
        this.removeIds = removeIds
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SetupGuideContent(
    facts: SetupFacts?,
    plan: SetupPlan?,
    removeIds: Set<String>,
    allowMetered: Boolean,
    applying: Boolean,
    result: SetupGuide.Result?,
    firstRun: Boolean,
    onAnswers: (SetupAnswers) -> Unit,
    onToggleRemove: (String, Boolean) -> Unit,
    onAllowMetered: (Boolean) -> Unit,
    onApply: () -> Unit,
    onSkip: () -> Unit,
    onDone: () -> Unit,
    hideDoublePinyin: Boolean = SetupGuidePlanner.HIDE_OTHER_DOUBLE_PINYIN_BY_DEFAULT,
    onHideDoublePinyin: (Boolean) -> Unit = {},
    /** 首次设置时不给：先走完这一页。 */
    onOpenPerformance: (() -> Unit)? = null,
    scroll: ScrollState = rememberScrollState(),
) {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text("快速设置", style = GuideText.heading()) },
                navigationIcon = {
                    if (!firstRun) IconButton(onClick = onDone) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = { if (firstRun && result == null) TextButton(onClick = onSkip) { Text("以后再说", style = GuideText.body()) } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(scroll).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Text("一键推荐：先看清会改什么，确认后才改。",
                style = GuideText.body(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (facts == null || plan == null) {
                Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }
            } else if (result != null) {
                DeviceSection(facts, onOpenPerformance)
                ResultSection(result, onDone)
                Spacer(Modifier.height(24.dp))
            } else {
                // 只三块：这台手机一句话、按推荐会做的事、大按钮；一问一答已删，确认后才改。
                GuideHeading("这台${facts.device}")
                Text(tierNames.getValue(facts.performanceTier) + "，" +
                    listOfNotNull(facts.memoryBytes?.let { "内存 ${(it + SetupGuidePlanner.GIB / 2) / SetupGuidePlanner.GIB} GB" },
                        facts.freeBytes?.let { "剩余空间 ${SetupGuidePlanner.gbText(it)}" }).joinToString("，"),
                    style = GuideText.body(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                GuideHeading("按推荐设置会做的事")
                GuideCard {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        plan.input.lines.forEach { Text(it, style = GuideText.body()) }
                        // 35：要删掉按勾选算，被拦下这次删不掉的不算，和下面汇总同一口径。
                        val blockedIds = SetupGuidePlanner.blockedRemoveIds(facts, plan)
                        Text("要下载 ${SetupGuidePlanner.mbText(plan.downloadBytes)}，要删掉 ${SetupGuidePlanner.mbText(plan.selectedFreedBytes(removeIds, blockedIds))}。",
                            style = GuideText.body())
                        plan.deferredRemove(removeIds, blockedIds).takeIf { it.isNotEmpty() }?.let { deferred ->
                            Text("${deferred.joinToString("、") { it.title }}这次先不删：它正在用或它是唯一一档整句模型，这次先留着；新档下好并启用后，可在已安装列表里手动卸载，不计入上面要删掉的空间。",
                                style = GuideText.body(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        plan.notes.forEach { Text(it, style = GuideText.body(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                if (facts.metered && facts.online && plan.downloadBytes > 0) GuideCard {
                    GuideSwitchRow(title = "使用移动数据下载",
                        subtitle = "需下载 ${SetupGuidePlanner.mbText(plan.downloadBytes)}。关闭后将在连接 Wi-Fi 时自动下载。",
                        checked = allowMetered, tag = "setup-metered", onCheckedChange = onAllowMetered)
                }
                Button(onClick = onApply, enabled = !applying,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("setup-guide-apply")) {
                    if (applying) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text("正在整理…", style = GuideText.optionTitle())
                    } else Text("按推荐设置", style = GuideText.optionTitle())
                }
                Text(if (firstRun) "点「以后再说」后，本页不再自动弹出，可随时在设置首页「快速设置」重新打开；" +
                    "同时将开始下载默认模型（手写和语音等），使用移动数据时等连上 Wi-Fi 再下载。"
                    else "以后可以随时重新设置。",
                    style = GuideText.note(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** 引导页字号：比普通设置页大一档。 */
private object GuideText {
    @Composable fun heading(): TextStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
    @Composable fun optionTitle(): TextStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp, lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold)
    @Composable fun body(): TextStyle = MaterialTheme.typography.bodyLarge
    @Composable fun note(): TextStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp)
}

@Composable
private fun GuideHeading(text: String) {
    Text(text, style = GuideText.heading(), color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun GuideCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().animateContentSize(tween(CyMotion.GUIDE, easing = CyMotion.Standard)), content = content)
    }
}

@Composable
private fun DeviceSection(facts: SetupFacts, onOpenPerformance: (() -> Unit)?) {
    GuideHeading("这台${facts.device}")
    GuideCard {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // 和「性能与省电」的“本机配置推荐”同一个判断、同一个叫法。
            Text(tierNames.getValue(facts.performanceTier) +
                if (facts.performanceTier == com.kingzcheung.xime.runtime.adaptation.PerformanceTier.LOW) "，优先省内存" else "",
                style = GuideText.optionTitle())
            val hardware = buildList {
                facts.memoryBytes?.let { add("内存 ${(it + SetupGuidePlanner.GIB / 2) / SetupGuidePlanner.GIB} GB") }
                facts.cores?.let { add("$it 核") }
                facts.maxCpuKHz?.let { add("最高 ${"%.1f".format(it / 1_000_000.0)} GHz") }
            }
            if (hardware.isNotEmpty()) FactLine(hardware.joinToString("，"))
            // 档位按这个定，主频、核数只是显示（和「性能与省电」的「CPU 实测」同一句）。
            FactLine("CPU 实测 " + cpuLine(facts.cpu, null, running = false))
            facts.availMemoryBytes?.let { FactLine("现在可用内存 ${SetupGuidePlanner.gbText(it)}") }
            facts.soc?.let { FactLine("处理器 $it") }
            facts.freeBytes?.let { FactLine("剩余空间 ${SetupGuidePlanner.gbText(it)}") }
            FactLine("网络 " + when { !facts.online -> "未联网"; facts.metered -> "移动数据"; else -> "Wi-Fi" })
            facts.language?.let { FactLine("系统语言 $it") }
        }
        onOpenPerformance?.let { open ->
            GuideDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).testTag("setup-open-performance")
                .clickable(role = Role.Button, onClick = open).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("性能与省电", style = GuideText.optionTitle())
                    Text("按键动效、炫光和语音模型的内存保留时间", style = GuideText.body(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FactLine(text: String) {
    Text(text, style = GuideText.body(), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * 一个大选项卡：至少 76dp 高，整张卡可点。选中时底色、2dp 主题色边框和右侧打勾一起慢慢变过去，
 * 没选中的是浅底、细边框、空心圆；读屏按单选按钮报“已选中”。
 */
@Composable
private fun GuideOption(selected: Boolean, title: String, subtitle: String, tag: String, multi: Boolean = false,
    extra: (@Composable (Color) -> Unit)? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        tween(CyMotion.GUIDE, easing = CyMotion.Standard), label = "guide-option-container")
    val edge by animateColorAsState(if (selected) colors.primary else colors.outlineVariant,
        tween(CyMotion.GUIDE, easing = CyMotion.Standard), label = "guide-option-edge")
    val edgeWidth by animateDpAsState(if (selected) 2.dp else 1.dp, tween(CyMotion.GUIDE, easing = CyMotion.Standard),
        label = "guide-option-edge-width")
    val content by animateColorAsState(if (selected) colors.onPrimaryContainer else colors.onSurface,
        tween(CyMotion.GUIDE, easing = CyMotion.Standard), label = "guide-option-content")
    val shape = RoundedCornerShape(16.dp)
    Surface(shape = shape, color = container, border = BorderStroke(edgeWidth, edge),
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp).testTag(tag).clip(shape)
            .then(if (multi) Modifier.toggleable(selected, role = Role.Checkbox, onValueChange = { onClick() })
                else Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick))) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = GuideText.optionTitle(), color = content)
                if (subtitle.isNotEmpty()) Text(subtitle, style = GuideText.body(), color = content.copy(alpha = 0.8f))
                extra?.invoke(content)
            }
            Spacer(Modifier.width(16.dp))
            CheckBadge(selected)
        }
    }
}

@Composable
private fun CheckBadge(selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (selected) colors.primary else Color.Transparent,
        tween(CyMotion.GUIDE, easing = CyMotion.Standard), label = "guide-check-fill")
    val ring by animateColorAsState(if (selected) colors.primary else colors.outline,
        tween(CyMotion.GUIDE, easing = CyMotion.Standard), label = "guide-check-ring")
    Box(Modifier.size(32.dp).clip(CircleShape).background(fill).border(2.dp, ring, CircleShape),
        contentAlignment = Alignment.Center) {
        AnimatedVisibility(selected,
            enter = scaleIn(tween(CyMotion.GUIDE, easing = CyMotion.Enter), initialScale = 0.4f) + fadeIn(tween(CyMotion.GUIDE)),
            exit = scaleOut(tween(CyMotion.GUIDE, easing = CyMotion.Exit), targetScale = 0.4f) + fadeOut(tween(CyMotion.GUIDE))) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(22.dp))
        }
    }
}

/** 一个问题：标题（可带一段说明）＋竖排的大选项卡（不并排，手机上每张卡都够宽）。 */
@Composable
internal fun <T> GuideQuestion(title: String, options: List<Triple<T, String, String>>, selected: T, tagPrefix: String,
    note: String? = null, onSelect: (T) -> Unit) {
    GuideHeading(title)
    note?.let { Text(it, style = GuideText.body(), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { (value, optionTitle, subtitle) ->
            GuideOption(selected == value, optionTitle, subtitle, "$tagPrefix:$value") { onSelect(value) }
        }
    }
}

internal fun setupResultTitle(result: SetupGuide.Result): String =
    if (result.failed.isEmpty() && result.inputFailed.isEmpty()) "✓ 已按推荐设置好"
    else "已按推荐设置，部分未完成"

/** 完成页每一行（39）：失败、被拦下没删的都单独写明，不混在完成口吻里。纯函数，可单测。 */
internal fun setupResultLines(result: SetupGuide.Result): List<String> = buildList {
    if (result.removed > 0) add("已删除 ${result.removed} 个不需要的模型，释放 ${SetupGuidePlanner.mbText(result.freedBytes)}。")
    if (result.deferred.isNotEmpty()) add("${result.deferred.joinToString("、")}这次没有删除：它正在用或它是唯一一档整句模型；新档下好并启用后，可在已安装列表里手动卸载。")
    // 写明是哪些模型在下载（语音、联想…），不只写多少 MB。
    if (result.downloading > 0) add(if (result.waitingForWifi)
        "${SetupGuidePlanner.kindsText(result.downloadingIds)}还需下载 ${SetupGuidePlanner.mbText(result.downloading)}，连接 Wi-Fi 后将自动下载。"
        else "正在后台下载${SetupGuidePlanner.kindsText(result.downloadingIds)}（${SetupGuidePlanner.mbText(result.downloading)}），完成后即可使用。")
    if (result.unpackingIds.isNotEmpty())
        add("正在从安装包提取${SetupGuidePlanner.kindsText(result.unpackingIds)}，完成后即可使用。")
    if (result.failed.isNotEmpty()) add("以下模型删除失败：${result.failed.joinToString("、")}。请在“设置 › 辅助工具 › 扩展管理 › 模型”中重试。")
    addAll(result.inputDone)
    addAll(result.inputFailed)
}

@Composable
private fun ResultSection(result: SetupGuide.Result, onDone: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(setupResultTitle(result), style = GuideText.heading(), color = MaterialTheme.colorScheme.onPrimaryContainer)
            setupResultLines(result).forEach { Text(it, color = MaterialTheme.colorScheme.onPrimaryContainer, style = GuideText.body()) }
        }
    }
    Button(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("完成", style = GuideText.optionTitle()) }
}

@Composable
private fun GuideDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

@Composable
private fun GuideSwitchRow(title: String, subtitle: String, checked: Boolean, tag: String, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).testTag(tag)
        .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = GuideText.optionTitle())
            Text(subtitle, style = GuideText.body(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}
