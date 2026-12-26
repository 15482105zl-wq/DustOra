package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.twotone.Download
import com.kingzcheung.xime.service.VoicePunctuationPreset
import com.kingzcheung.xime.service.VoicePunctuationSwitches
import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.model.*
import com.kingzcheung.xime.speech.AsrModelManager
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.speech.SpeechModelSelection
import com.kingzcheung.xime.speech.SpeechPlanner
import com.kingzcheung.xime.speech.SpeechScenario
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 每种语言一组：默认由调度器按已下载的语音包和实测效果定（[AsrModelManager.plannedDictation]），
 * 也可以在每种语言下自己指定组合来试；这里说明现在怎么认。
 * 模型下载只在模型管理：这里只显示还没下载的包的状态，点状态行进模型详情下载，
 * 已下载模型的删除、更新在「本地模型」一行跳模型管理（[SettingsRoutes.ModelLocal]）。
 */
@Composable
internal fun OfflineModelCard(onNavigateToRoute: (String) -> Unit = {}) {
    val context = LocalContext.current
    val manager = remember { AsrModelManager(context) }
    val models by ModelManager.modelsFlow.collectAsState()
    val downloads by ModelManager.downloadStates.collectAsState()
    var ready by remember { mutableStateOf(emptySet<String>()) }
    var plans by remember { mutableStateOf(emptyMap<InputLanguage, com.kingzcheung.xime.speech.SpeechPlan?>()) }
    var actuals by remember { mutableStateOf(emptyMap<InputLanguage, com.kingzcheung.xime.speech.ActualVoicePlan?>()) }
    var refineReady by remember { mutableStateOf(false) }
    var captionsRefined by remember { mutableStateOf(false) }
    // 手动指定（他 12-14 22:47：「我现在根本不知道哪个场景用哪个模型好，我必须自己试过 测试过才知道结果」）：
    // 每个场景默认「自动」，也可以指定一个组合来试；每一项后面小字写表里的实测数（错字率、速度）。
    var choiceVersion by remember { mutableStateOf(0) }
    var autoPlans by remember { mutableStateOf(emptyMap<InputLanguage, com.kingzcheung.xime.speech.SpeechPlan?>()) }
    var manual by remember { mutableStateOf(emptyMap<InputLanguage, String?>()) }
    var choiceRows by remember { mutableStateOf(emptyMap<InputLanguage, List<ChoiceRow>>()) }
    var qwen by remember { mutableStateOf(emptyMap<SpeechScenario, String?>()) }
    var qwenNumbers by remember { mutableStateOf(emptyMap<SpeechScenario, kotlin.Pair<String, String>>()) }
    // 「高级：自己选模型组合」展开状态（按语言）；没手动指定过默认收起。
    var advancedOpen by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    // 组合用不了时的提示（按语言）：点下去没选上要明说为什么，不静默没反应。
    var comboHint by remember { mutableStateOf(emptyMap<String, String>()) }
    var transcribeOpen by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { ModelManager.loadFromRemote(context) } }
    LaunchedEffect(models, downloads, choiceVersion) {
        ready = withContext(Dispatchers.IO) {
            val packs = SpeechModelSelection.primaryIds.filter { runCatching { manager.selection(it).ready }.getOrDefault(false) }.toSet()
            if (runCatching { manager.isXasrReady() }.getOrDefault(false)) packs + SpeechModelCatalog.XASR else packs
        }
        plans = withContext(Dispatchers.IO) { listOf(InputLanguage.CHINESE, InputLanguage.ENGLISH, InputLanguage.JAPANESE).associateWith { manager.plannedDictation(it) } }
        actuals = withContext(Dispatchers.IO) { InputLanguage.speech.associateWith {
            runCatching { manager.actualVoicePlan(it) }.getOrNull() } }
        refineReady = withContext(Dispatchers.IO) { runCatching { manager.isQwen3Ready() }.getOrDefault(false) }
        captionsRefined = withContext(Dispatchers.IO) { manager.captionRefinerDir("zh") != null }
    }
    LaunchedEffect(models, downloads, choiceVersion) {
        withContext(Dispatchers.IO) {
            val languages = InputLanguage.speech.filter { manager.dictationChoices(it).isNotEmpty() }
            autoPlans = languages.associateWith { manager.autoDictation(it) }
            manual = languages.associateWith { manager.manualDictation(it) }
            choiceRows = languages.associateWith { language ->
                val code = when (language) { InputLanguage.CHINESE -> "zh"; InputLanguage.JAPANESE -> "ja"; else -> "en" }
                manager.dictationChoices(language)
                    // 旧的中文 Zipformer 已不提供下载：没下载就不列（与 Windows 相同）。
                    .filter { !it.startsWith("zipformer:") || manager.choiceDownloaded(it) }
                    .map { ChoiceRow(it, SpeechPlanner.label(it), manager.choiceDownloaded(it), manager.choiceNumbers(it, code)) }
            }
            qwen = listOf(SpeechScenario.FILE, SpeechScenario.CAPTION).associateWith { manager.manualQwen(it) }
            // 千问在这两条路径上都是经把关器替换、不和 SenseVoice 融合，所以「用」那一项按不融合取数；字幕的初稿
            // （流式 + SenseVoice）是逐处融合的，录音转文字的初稿走旧的把关器、不融合。
            qwenNumbers = QWEN_ROWS.associate { it.scenario to (manager.pathNumbers(it.scenario, it.off, it.offFused) to manager.pathNumbers(it.scenario, it.on, false)) }
        }
    }
    // 没开日语不列「日语语音」（用户 11-22）；韩语语音（#453）同样只在开了韩语时列出。
    val shownLanguages = remember { InputLanguage.speech.filter {
        when (it) {
            InputLanguage.JAPANESE -> com.kingzcheung.xime.settings.LanguagePreferences.japaneseOn(context)
            in InputLanguage.senseVoiceOnly -> it in com.kingzcheung.xime.settings.LanguagePreferences.enabled(context)
            else -> true
        } } }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        shownLanguages.forEach { language ->
            SettingsSection(title = "${language.displayName}语音") {
                Column(Modifier.fillMaxWidth().testTag("speech-language:${language.id}").padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("现在怎么认", style = MaterialTheme.typography.bodyLarge)
                    Text(actuals[language]?.takeIf { it.usable }?.wayText
                        ?: speechPlanSummary(language, plans[language], ready),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val rows = choiceRows[language].orEmpty()
                if (rows.isNotEmpty()) {
                    val picked = manual[language]
                    val auto = autoPlans[language]
                    // 专业模型组合列表收进「高级」：新用户在语音页选推荐/边说边出字/说完再出字就够；
                    // 老用户已经手动指定了组合的自动展开，功能不丢。
                    val advanced = advancedOpen[language.id] ?: (picked != null)
                    Row(Modifier.fillMaxWidth().clickable {
                        advancedOpen = advancedOpen + (language.id to !advanced)
                    }
                        .testTag("speech-advanced:${language.id}")
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("高级：自己选模型组合", style = MaterialTheme.typography.bodyLarge)
                            Text("想研究每个组合错字率、速度再点开；平时在语音页选推荐就行",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(if (advanced) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = if (advanced) "收起" else "展开")
                    }
                    if (advanced) {
                        ChoiceRadio("自动（按实测）", "按已下载的模型自动挑最准的",
                            picked == null, "speech-choice:${language.id}:auto") {
                            comboHint = comboHint - language.id
                            manager.setManualDictation(language, null); choiceVersion++ }
                        if (picked != null && !com.kingzcheung.xime.speech.VoicePlan.representable(picked, language.id)) {
                            ChoiceRadio("自定义（旧）", "以前选的组合，保持原样不改", true,
                                "speech-choice:${language.id}:legacy") { comboHint = comboHint + (language.id to "这是以前选的组合，保持原样；想改就点下面的实时出字或说完整句纠错。") }
                        }
                        // 按阶段选：实时出字 / 说完整句纠错，写回现有手动组合字符串。
                        // 自动时照实际在用的显示（英文自动也可能是 Paraformer 实时），不留空。
                        val preview = if (picked != null)
                            com.kingzcheung.xime.speech.VoicePlan.stagePreview(picked)
                            else com.kingzcheung.xime.speech.VoicePlan.stagePreviewActual(actuals[language]?.mode)
                        val final = if (picked != null)
                            com.kingzcheung.xime.speech.VoicePlan.stageFinal(picked)
                            else com.kingzcheung.xime.speech.VoicePlan.stageFinalActual(actuals[language])
                        fun applyStages(pre: String?, fin: String?) {
                            val problem = com.kingzcheung.xime.speech.VoicePlan
                                .comboProblem(language.id, pre, fin)
                            if (problem != null) {
                                comboHint = comboHint + (language.id to problem)
                                return
                            }
                            val manual = com.kingzcheung.xime.speech.VoicePlan.manualOf(pre, fin)!!
                            comboHint = comboHint - language.id
                            manager.setManualDictation(language, manual); choiceVersion++
                        }
                        if (picked == null) Text("现在是自动，下面照实际在用的显示；点任意一项改成自己选。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                        comboHint[language.id]?.let { hint ->
                            Text(hint, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                                    .testTag("speech-combo-hint:${language.id}"))
                        }
                        val previewOptions = buildList {
                            add(null to "不用")
                            if (language != InputLanguage.JAPANESE) add(SpeechModelCatalog.PARAFORMER to "Paraformer")
                            // Zipformer（旧版）只认中文，英文、日语不列，免得点了选不上。
                            if (language == InputLanguage.CHINESE && SpeechModelCatalog.ZIPFORMER in ready)
                                add(SpeechModelCatalog.ZIPFORMER to "Zipformer（旧版）")
                            if (language == InputLanguage.JAPANESE) {
                                add(SpeechModelCatalog.ZIPFORMER_JA_INT8 to "Zipformer 日语轻量")
                                add(SpeechModelCatalog.ZIPFORMER_JA to "Zipformer 日语原版")
                            }
                        }
                        Text("实时出字", style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        previewOptions.forEach { (id, name) ->
                            val detail = if (id == null) "说完才出字" else
                                speechModelFacts(id) + if (id in ready) " · 已下载" else " · 未下载，点一下去下载"
                            ChoiceRadio(name, detail, preview == id,
                                "speech-stage-preview:${language.id}:${id ?: "none"}") {
                                if (id != null && id !in ready) onNavigateToRoute(SettingsRoutes.modelMarketDetail(id))
                                else if (picked == null && id == preview) Unit // 已是自动实际值
                                else applyStages(id, final)
                            }
                        }
                        val finalOptions = buildList {
                            add(null to "不用")
                            if (language != InputLanguage.JAPANESE) add(SpeechModelCatalog.XASR to "X-ASR（默认）")
                            add(SpeechModelCatalog.SENSEVOICE to "SenseVoice")
                            if (language != InputLanguage.JAPANESE) add("sensevoice+xasr" to "SenseVoice + X-ASR")
                        }
                        Text("说完整句纠错", style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        finalOptions.forEach { (id, name) ->
                            val need = when (id) { "sensevoice+xasr" -> listOf(SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.XASR)
                                null -> emptyList(); else -> listOf(id) }
                            val miss = need.firstOrNull { it !in ready }
                            val detail = when {
                                id == null -> "不纠错，没有标点"
                                miss != null -> speechModelFacts(miss) + " · 未下载，点一下去下载"
                                // 实话：两个不会先后都跑。整句定稿开着 X-ASR 定稿，关着 SenseVoice 纠错。
                                id == "sensevoice+xasr" ->
                                    "两个都要下载；整句定稿开着用 X-ASR 定稿，关着用 SenseVoice 纠错，不会先后都跑 · 已下载"
                                else -> need.joinToString("、") { speechModelFacts(it) } + " · 已下载"
                            }
                            ChoiceRadio(name, detail, final == id,
                                "speech-stage-final:${language.id}:${id ?: "none"}") {
                                if (miss != null) onNavigateToRoute(SettingsRoutes.modelMarketDetail(miss))
                                else if (picked == null && id == final) Unit
                                else applyStages(preview, id)
                            }
                        }
                        var detailOpen by remember(language.id) { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth().clickable { detailOpen = !detailOpen }
                            .testTag("speech-choice-detail:${language.id}")
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("详情（错字率、耗时）", style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f))
                            Icon(if (detailOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                contentDescription = if (detailOpen) "收起" else "展开")
                        }
                        if (detailOpen) {
                            Text(SpeechPlanner.autoRowDetail(auto), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                            rows.forEach { row ->
                                Text(row.label + "：" + row.numbers, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                            }
                        }
                    }
                }
                val missing = speechPacks(language).filter { it !in ready }
                if (missing.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    missing.forEach { id ->
                        ModelStatusAction(id, downloads) {
                            onNavigateToRoute(SettingsRoutes.modelMarketDetail(id))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        // 千问（精修）：录音转文字整段精修；字幕要不要也精修由调度器按这台手机的实测速度定，不给开关（speech-arch-1214）。
        SettingsSection(title = "录音转文字") {
            Column(Modifier.fillMaxWidth().settingsSearchAnchor("精修语音包").testTag("speech-refine-row")
                .padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("精修", style = MaterialTheme.typography.bodyLarge)
                Text(when {
                    !refineReady -> "录音转文字先出初稿，下载后再整段听一遍、改掉错字。不影响平时语音输入"
                    captionsRefined -> "已下载：录音转文字和实时字幕都会再听一遍、改掉错字"
                    else -> "已下载：录音转文字会整段再听一遍、改掉错字。这台手机算不过来实时字幕，字幕不用它"
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!refineReady) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                ModelStatusAction(SpeechModelCatalog.QWEN3_ASR_06B, downloads) {
                    onNavigateToRoute(SettingsRoutes.modelMarketDetail(SpeechModelCatalog.QWEN3_ASR_06B))
                }
            }
            // 千问再听一遍收起折叠，和中文/英文语音的高级区一样点开展开；手动指定过的自动展开。
            val transcribeAdvanced = transcribeOpen ?: qwen.values.any { it != null }
            Row(Modifier.fillMaxWidth().clickable { transcribeOpen = !transcribeAdvanced }
                .testTag("speech-advanced:transcribe")
                .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("高级：千问再听一遍", style = MaterialTheme.typography.bodyLarge)
                    Text("录音转文字、实时字幕各自指定用或不用；平时不用点开",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(if (transcribeAdvanced) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (transcribeAdvanced) "收起" else "展开")
            }
            if (transcribeAdvanced) QWEN_ROWS.forEach { group ->
                val value = qwen[group.scenario]
                Column(Modifier.fillMaxWidth().then(if (group.scenario == SpeechScenario.FILE) Modifier.settingsSearchAnchor("千问再听一遍") else Modifier)
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    Text(group.title, style = MaterialTheme.typography.bodyLarge)
                }
                ChoiceRadio("自动（按实测）", "这种语言千问更准、手机算得过来、又已下载才用", value == null,
                    "speech-qwen:${group.scenario.id}:auto") { manager.setManualQwen(group.scenario, null); choiceVersion++ }
                ChoiceRadio("不用", qwenNumbers[group.scenario]?.first.orEmpty(), value == AsrModelManager.QWEN_OFF,
                    "speech-qwen:${group.scenario.id}:off") { manager.setManualQwen(group.scenario, AsrModelManager.QWEN_OFF); choiceVersion++ }
                ChoiceRadio("千问再听一遍" + if (refineReady) "" else "（未下载）", qwenNumbers[group.scenario]?.second.orEmpty(),
                    value == AsrModelManager.QWEN_ON, "speech-qwen:${group.scenario.id}:on") {
                    manager.setManualQwen(group.scenario, AsrModelManager.QWEN_ON); choiceVersion++ }
            }
            Spacer(Modifier.height(8.dp))
        }
        // 已下载模型的删除、更新只在模型管理，这里只给状态入口，不再重复一套下载区。
        SettingsSection(title = "本地模型") {
            SettingsItem(icon = Icons.TwoTone.Download, title = "本地模型",
                subtitle = "下载和管理只在模型管理，这里只看状态",
                status = "去模型管理", searchKey = "本地模型",
                onClick = { onNavigateToRoute(SettingsRoutes.ModelLocal) }, showArrow = true)
        }
        Text("默认按已下载的语音包和实测效果自动安排；也可以在每种语言下自己指定，指定了就照它用。下次说话时生效。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 听写手动列表的一行：组合（调度表写法）、模型名、下没下载、表里的实测数。 */
internal class ChoiceRow(val id: String, val label: String, val downloaded: Boolean, val numbers: String)

/** 千问再听一遍的一组：不用 / 用 各是哪个组合（算小字用，和这个场景实际跑的顺序一致）。 */
internal class QwenRow(val scenario: SpeechScenario, val title: String, val off: String, val offFused: Boolean, val on: String)

internal val QWEN_ROWS = listOf(
    QwenRow(SpeechScenario.FILE, "录音转文字的千问再听", "paraformer:sensevoice", false, "paraformer:sensevoice,qwen3"),
    QwenRow(SpeechScenario.CAPTION, "实时字幕的千问再听", "paraformer:sensevoice", true, "paraformer:sensevoice,qwen3"))

/** 单选的一行：标题 + 小字。 */
@Composable
private fun ChoiceRadio(title: String, detail: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(tag)
        .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
        .padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 这种语言能用上的语音包（下载后调度器会用到）。 */
internal fun speechPacks(language: InputLanguage): List<String> = when (language) {
    InputLanguage.CHINESE -> listOf(SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.XASR)
    InputLanguage.ENGLISH -> listOf(SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.XASR)
    InputLanguage.JAPANESE -> listOf(SpeechModelCatalog.ZIPFORMER_JA_INT8, SpeechModelCatalog.SENSEVOICE)
    else -> listOf(SpeechModelCatalog.SENSEVOICE)
}

/** 现在怎么认，用说话的人看得懂的话，不写模型名。 */
internal fun speechPlanSummary(language: InputLanguage, plan: com.kingzcheung.xime.speech.SpeechPlan?, ready: Set<String>): String {
    if (plan != null) {
        // 日语 Zipformer 是整句模型，说话时反复重认出预览，停顿后才定稿。
        val live = if (plan.draft == null) "停顿后出字" else if (language == InputLanguage.JAPANESE) "说话中先出预览，停顿后定稿" else "边说边出字"
        // 实话：没有初稿时停顿后那一遍就是第一次认字，不是「再认一遍、逐字对照」；
        // 有初稿才谈得上再认，融合的才说逐字对照。
        val after = when {
            plan.draft == null || plan.steps.isEmpty() -> ""
            plan.finalModel == "xasr" -> "，停顿后整句再认一遍定稿"
            plan.steps.any { it.fuse } -> "，每次停顿后再认一遍，逐字对照着改"
            else -> "，每次停顿后整句再认一遍"
        }
        return live + after
    }
    return when {
        speechPacks(language).none { it in ready } -> "还没有可用的语音包"
        language == InputLanguage.JAPANESE -> "说话中先出预览，停顿后定稿"
        SpeechModelCatalog.PARAFORMER in ready && SpeechModelCatalog.SENSEVOICE in ready && language != InputLanguage.JAPANESE ->
            "边说边出字，每次停顿后再认一遍"
        else -> "停顿后出字"
    }
}

/** Factual file sizes and output timing; do not invent cross-device latency, RAM or accuracy scores. */
internal fun speechModelFacts(id: String): String = when (id) {
    SpeechModelCatalog.PARAFORMER -> "中英 · 边说边出字 · 226 MB"
    SpeechModelCatalog.SENSEVOICE -> "中英日粤韩 · 停顿后出字 · 228 MB"
    SpeechModelCatalog.ZIPFORMER -> "中文 · 边说边出字 · 133 MB"
    SpeechModelCatalog.ZIPFORMER_JA_INT8 -> "日语 · 说话中先出预览 · 153 MB"
    SpeechModelCatalog.ZIPFORMER_JA -> "日语 · 说话中先出预览 · 586 MB"
    SpeechModelCatalog.XASR -> "中英 · 说完整句定稿 · 136 MB"
    SpeechModelCatalog.QWEN3_ASR_06B -> "录音转文字精修 · 838 MB"
    else -> ""
}

/** 语音包的叫法：说它能做什么，不写模型名。 */
internal fun speechPackName(id: String): String = when (id) {
    SpeechModelCatalog.PARAFORMER -> "边说边出字"
    SpeechModelCatalog.SENSEVOICE -> "停顿后校正（中英日粤韩）"
    SpeechModelCatalog.XASR -> "中英定稿更准"
    SpeechModelCatalog.ZIPFORMER_JA_INT8, SpeechModelCatalog.ZIPFORMER_JA -> "日语识别"
    SpeechModelCatalog.ZIPFORMER -> "边说边出字（旧版）"
    SpeechModelCatalog.QWEN3_ASR_06B -> "精修"
    else -> "语音包"
}

/**
 * 还没下载的语音包只显示状态：点一行进模型详情下载（下载、删除、更新都在模型管理那边做，
 * 模型管理页只列已下载的，没下载的包在详情页才有下载入口）。下载中显示进度，失败显示原因。
 */
@Composable
private fun ModelStatusAction(id: String, downloads: Map<String, ModelDownloadState>, onOpenModel: () -> Unit) {
    val name = speechPackName(id)
    when (val state = downloads[id]) {
        is ModelDownloadState.Downloading -> {
            LinearProgressIndicator(progress = { state.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().clickable(onClick = onOpenModel)
                .testTag("speech-model-status:$id").padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("「$name」语音包下载中 ${(state.progress * 100).toInt()}%",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("去模型管理", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
        else -> {
            Row(Modifier.fillMaxWidth().clickable(onClick = onOpenModel)
                .testTag("speech-model-status:$id").padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (state is ModelDownloadState.Error) "「$name」语音包下载失败"
                    else "「$name」语音包未下载 (${speechModelFacts(id).substringAfterLast(" · ")})",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("去下载", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
            if (state is ModelDownloadState.Error) Text(state.message, color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * 语音标点（2026-12-13 对照豆包补快捷选项）：顶部四选一，选哪项就把组合写进原有六个开关；
 * 原有开关收进「高级」折叠，手动改后与任何预设对不上就显示「自定义」。
 * 现状默认值（自动加标点关、停顿处加空格开）正好是「空格代替标点」那一组，见 [VoicePunctuationPreset]。
 */
@Composable
internal fun SpeechPunctuationSettings() {
    val context = LocalContext.current
    var switches by remember { mutableStateOf(VoicePunctuationSwitches(
        autoPunctuation = SettingsPreferences.isSttAutoPunctuation(context),
        comma = SettingsPreferences.isSttPunctuationComma(context),
        period = SettingsPreferences.isSttPunctuationPeriod(context),
        question = SettingsPreferences.isSttPunctuationQuestion(context),
        trailing = SettingsPreferences.isSttPunctuationTrailing(context),
        pauseSpace = SettingsPreferences.isSttPauseSpace(context),
    )) }
    var advancedOpen by remember { mutableStateOf(false) }
    // 搜索直达标点子项时自动展开「高级」（2.0.10）。
    val punctFocus = SettingsSearchFocus.request
    androidx.compose.runtime.LaunchedEffect(punctFocus) {
        if (punctFocus != null && punctFocus.keys.any {
                it in setOf("自动加标点", "停顿处加空格", "逗号、顿号、分号", "句号", "问号、感叹号", "末尾的标点")
            }) advancedOpen = true
    }
    fun apply(next: VoicePunctuationSwitches) {
        switches = next
        SettingsPreferences.setSttAutoPunctuation(context, next.autoPunctuation)
        SettingsPreferences.setSttPunctuationComma(context, next.comma)
        SettingsPreferences.setSttPunctuationPeriod(context, next.period)
        SettingsPreferences.setSttPunctuationQuestion(context, next.question)
        SettingsPreferences.setSttPunctuationTrailing(context, next.trailing)
        SettingsPreferences.setSttPauseSpace(context, next.pauseSpace)
    }
    val preset = VoicePunctuationPreset.of(switches)
    Column(Modifier.settingsSearchAnchor("标点方式").selectableGroup()) {
        listOf(
            VoicePunctuationPreset.SMART to ("智能添加标点" to "按意思自动加标点，句末也带"),
            VoicePunctuationPreset.SPACE to ("空格代替标点" to "不加标点，停顿处空一格"),
            VoicePunctuationPreset.NO_TRAILING to ("句末不加标点" to "中间保留标点，整段最后不带"),
            VoicePunctuationPreset.CUSTOM to ("自定义" to "自己逐项开关，在下面「高级」里改"),
        ).forEach { (option, texts) ->
            Row(Modifier.fillMaxWidth().testTag("speech-punctuation-preset:${option.id}")
                .selectable(preset == option, role = Role.RadioButton) {
                    // 自定义不写开关，只把「高级」展开让人逐项改；改完对不上预设就停在自定义。
                    option.switches?.let(::apply) ?: run { advancedOpen = true }
                }
                .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(preset == option, onClick = null)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(texts.first, style = MaterialTheme.typography.bodyLarge)
                    Text(texts.second, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    HorizontalDivider(modifier = Modifier.padding(start = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    Row(Modifier.fillMaxWidth().testTag("speech-punctuation-advanced")
        .clickable { advancedOpen = !advancedOpen }
        .padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("高级", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(if (advancedOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = if (advancedOpen) "收起" else "展开")
    }
    if (!advancedOpen) return
    Row(Modifier.fillMaxWidth().settingsSearchAnchor("自动加标点").testTag("speech-auto-punctuation")
        .toggleable(value = switches.autoPunctuation, role = Role.Switch,
            onValueChange = { apply(switches.copy(autoPunctuation = it)) })
        .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("自动加标点", style = MaterialTheme.typography.bodyLarge)
            Text("按意思自动加标点",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = switches.autoPunctuation, onCheckedChange = null,
            colors = settingsSwitchColors())
    }
    // 只带一部分标点：自动加标点开着时逐项一行开关，默认全开；关掉的那类按「停顿处加空格」留空格或不留。
    if (switches.autoPunctuation) listOf(
        Triple("逗号、顿号、分号", switches.comma, { v: Boolean -> switches.copy(comma = v) }),
        Triple("句号", switches.period, { v: Boolean -> switches.copy(period = v) }),
        Triple("问号、感叹号", switches.question, { v: Boolean -> switches.copy(question = v) }),
        Triple("末尾的标点", switches.trailing, { v: Boolean -> switches.copy(trailing = v) }),
    ).forEach { (title, kept, change) ->
        HorizontalDivider(modifier = Modifier.padding(start = 32.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Row(Modifier.fillMaxWidth().settingsSearchAnchor(title).testTag("speech-auto-punctuation:$title")
            .toggleable(value = kept, role = Role.Switch, onValueChange = { apply(change(it)) })
            .padding(start = 32.dp, top = 12.dp, end = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(when {
                    title == "末尾的标点" -> if (kept) "整段话最后保留句号、问号等标点。" else "整段话最后不带标点，中间的保留。"
                    kept -> "保留模型打的$title。"
                    else -> "不带$title。"
                },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = kept, onCheckedChange = null, colors = settingsSwitchColors())
        }
    }
    HorizontalDivider(modifier = Modifier.padding(start = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    Row(Modifier.fillMaxWidth().settingsSearchAnchor("停顿处加空格").testTag("speech-pause-space")
        .toggleable(value = switches.pauseSpace, role = Role.Switch,
            onValueChange = { apply(switches.copy(pauseSpace = it)) })
        .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("停顿处加空格", style = MaterialTheme.typography.bodyLarge)
            Text(if (switches.pauseSpace) "说话停顿、没加标点的地方空一格。" else "中文里不加空格；英文单词之间照常空一格。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = switches.pauseSpace, onCheckedChange = null, colors = settingsSwitchColors())
    }
}

/** 数字转阿拉伯数字：别人提的需求，默认关(VoiceNumbers)。 */
@Composable
internal fun SpeechNumberSettings() {
    val context = LocalContext.current
    var arabic by remember { mutableStateOf(SettingsPreferences.isSttArabicNumbers(context)) }
    Row(Modifier.fillMaxWidth().settingsSearchAnchor("数字转阿拉伯数字").testTag("speech-arabic-numbers")
        .toggleable(value = arabic, role = Role.Switch,
            onValueChange = { arabic = it; SettingsPreferences.setSttArabicNumbers(context, it) })
        .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("数字转阿拉伯数字", style = MaterialTheme.typography.bodyLarge)
            Text("将口述数字转换为阿拉伯数字，例如 325、3.5、50%",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = arabic, onCheckedChange = null, colors = settingsSwitchColors())
    }
}
