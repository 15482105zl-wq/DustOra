package com.kingzcheung.xime.service

import com.kingzcheung.xime.keyboard.HANDWRITING_SCHEMA_ID
import com.kingzcheung.xime.keyboard.underlyingPage
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.rime.T9InputController
import com.kingzcheung.xime.rime.buildT9DisplayState
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.InputScheme
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.isPunctuationWidthSwitch
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.ui.keyboard.isHandwritingSchema
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** CyIME 引擎补丁里的选项：全角默认只换全角标点表；开着时上屏的字母、数字、空格也改成全角（日文全角英数）。 */
internal const val FULL_SHAPE_ASCII_OPTION = "cyime_full_shape_ascii"

/**
 * 字母键盘停一下后要不要让引擎补查一遍。26 键全拼补漏键和打反两种，各跟自己的开关（关掉时方案补丁已让引擎不查）；
 * 双拼补少打一个键、同一个键多按一下、两个键打反，后两种和设置页一样要先开着邻键纠错。
 */
internal fun pauseLookupWanted(
    doublePinyin: Boolean, neighbor: Boolean, typo: (com.kingzcheung.xime.settings.SpellingPatches.Typo) -> Boolean,
): Boolean {
    val omission = typo(com.kingzcheung.xime.settings.SpellingPatches.Typo.OMISSION)
    val swap = typo(com.kingzcheung.xime.settings.SpellingPatches.Typo.TRANSPOSITION)
    return if (!doublePinyin) omission || swap
        else omission || (neighbor && (swap || typo(com.kingzcheung.xime.settings.SpellingPatches.Typo.EXTRA)))
}

/**
 * 停顿纠错查的输入：26 键只有小写字母；14 键只有合并键的大写代表字母（QETUOADGJZCB）和 l、m。
 * 14 键里选过拼音后出现的单个精确字母（小写 a、s 等）纠错索引不认，这时不查。
 */
internal fun pauseInputLetters(input: String, merged14: Boolean): Boolean =
    if (merged14) input.all { it in "QETUOADGJZCBlm" } else input.all { it in 'a'..'z' }

/** 停顿整理算超过这么久就不回填了：人已经看清旧候选，再换首选只会顶替（2.0.64）。空格等着上屏的不受此限。 */
internal const val REFINE_BACKFILL_DEADLINE_MS = 300L

/** 停一下整理走哪条：三个字母以下只按前文重挑首选（wordsOnly），更长的查漏键、打反并整句重排。开关关时一律旧路。 */
internal enum class RefineRoute { OMISSION, WORDS_ONLY }

internal fun refineRoute(sentenceEngineV11: Boolean, wordsOnly: Boolean): RefineRoute =
    if (sentenceEngineV11 && wordsOnly) RefineRoute.WORDS_ONLY else RefineRoute.OMISSION

/** 停顿整理收多长的编码：旧路 4..80；v11 开时 1..80，1..3 个字母走只按前文重挑首选那条。 */
internal fun pauseRefineLengthAllowed(sentenceEngineV11: Boolean, length: Int): Boolean =
    length in (if (sentenceEngineV11) 1..80 else 4..80)

/**
 * 整理结果要不要回填界面。v11 开、不是空格等着上屏、且算了超过 [REFINE_BACKFILL_DEADLINE_MS] 的，
 * 结果丢弃：不刷新候选栏、不推进 omissionRevision。引擎那边的版本照常升并记进 refinement 链，
 * 这样界面上还显示着的旧版被点时仍能按文字对到新版的同一候选，不会选错字（会话快照保护）。
 */
internal fun shouldBackfillRefinement(sentenceEngineV11: Boolean, forSpace: Boolean, elapsedMs: Long): Boolean =
    !sentenceEngineV11 || forSpace || elapsedMs <= REFINE_BACKFILL_DEADLINE_MS

/**
 * 软键盘按键按下时通知引擎让路的口径：所有键都通知（字母、退格、数字、功能键按下就让旧的
 * 停顿整理收手，不让这一键排在它后面等）；空格和标点要上屏首选，值得多等几十毫秒把整句
 * 找完，按 commit=true，其余 commit=false。和实体键盘同一口径（见 onKeyDown）。
 */
internal fun softKeyWaitingCommit(key: String): Boolean = key == "space" || isLiteralPunctuation(key)

/** 整理从排上按键队列到算完的总时长（含排队等按键线程的那段）：300 ms 回填门量的是这个，不是纯计算。 */
internal fun refinementElapsedMs(queuedAtMs: Long, finishedAtMs: Long): Long =
    (finishedAtMs - queuedAtMs).coerceAtLeast(0L)

/** 方案里也有、但由设置页开关决定的 Rime 开关：不从 user.yaml 恢复，见 [ImeSessionController.applyCandidateOptions]。 */
private val SETTING_SWITCHES = setOf("traditionalization", "emoji")

/** 词库是简体、「繁体输出」靠 traditionalization 显示繁体的方案；学词要按简体对词条（#698）。 */
internal val SIMPLIFIED_DICTIONARY_SCHEMES = setOf(
    InputScheme.PINYIN, InputScheme.DOUBLE_PINYIN, InputScheme.WUBI, InputScheme.WUBI_PINYIN, InputScheme.STROKE,
)

/**
 * 输入会话组合/UI 更新与方案开关。
 *
 * 承载 Rime composition 到候选栏状态的映射（applyComposition/updateUIWithResult）、
 * 方案名称/开关刷新与切换、T9 切离提交等逻辑。共享状态通过 service 引用访问。
 */
internal class ImeSessionController(
    private val service: XimeInputMethodService,
    /** v11 镜像写入处；单测注入假的，免得碰 RimeEngine（其伴生对象初始化要加载原生库）。 */
    private val writeSentenceEngineV11Mirror: (Boolean) -> Unit =
        { service.rimeEngine.sentenceEngineV11Enabled = it },
) {
    private var omissionJob: kotlinx.coroutines.Job? = null
    private var omissionRevision = 0L
    private val omissionPause = OmissionPause()
    /** 旧帧归属随显示调用传入；编码回显已不再借用旧帧，见 [com.kingzcheung.xime.rime.t9RawPreedit]。 */
    private var t9PreeditOwner: Pair<Long, String>? = null

    /**
     * 最近一次交给界面的引擎原始输入（九键是数字串）。九键的 candidateState.inputText 是回显（hua），
     * 九键滑行要按前面已打的数字挑同形编码（先打 hua 再划 xing），得用这个（11-23 平板实测出 华中）。
     */
    @Volatile var engineInput: String = ""
        private set
    private val t9DigitPreeditLog = T9DigitPreeditLog()

    /** 这一版候选还没整理（停顿还没到）。空格先到时由 [refineForSpace] 接着做。只在主线程读写。
     *  [wordsOnly]：三个字母以下，v11 开时只按前文重挑首选，不查漏键和打反。 */
    private class Unrefined(val state: CandidateState, val session: Long, val wordsOnly: Boolean = false)
    private var unrefined: Unrefined? = null
    private val shownFrame = ShownFrame()
    private val pressCapture = CandidatePressCapture()
    private var spaceDownAt = 0L

    /** 读 v11 开关并同步到引擎镜像（T9 轮询、按键让路通知靠镜像判断）。每次排整理/空格整理前读，设置改了立刻生效。 */
    private fun sentenceEngineV11(): Boolean =
        SettingsPreferences.sentenceEngineV11(service)
            .also(writeSentenceEngineV11Mirror)

    /**
     * 软键盘任意键按下（空格除外，它走 [onSpaceDown]）：先同步镜像再通知引擎让旧整理收手，
     * 口径见 [softKeyWaitingCommit]。以前只有实体键盘和软键盘空格通知，软键盘打字母、退格、
     * 标点时旧计算不取消，这一键得排在它后面等。只在主线程调用，通知本身不加锁。
     */
    internal fun onSoftKeyDown(key: String) {
        sentenceEngineV11()
        service.rimeEngine.noteKeyWaiting(commit = softKeyWaitingCommit(key))
    }

    /** 展开页要读候选了：先同步镜像再通知，放宽再拼的那一遍马上收手，不让读列表排在它后面。 */
    internal fun onExpandedListWaiting() {
        sentenceEngineV11()
        service.rimeEngine.noteListWaiting()
    }

    /** internal 供集成测试驱动保护帧喂数据；生产只在 applyComposition/updateUIWithResult 里调。
     *  [nowMs] 只供测试注入确定时刻（保护窗口只有 250 ms，靠真实时钟在 CI 上会偶发超窗）。 */
    internal fun scheduleOmission(ascii: Boolean, nowMs: Long = android.os.SystemClock.uptimeMillis()) {
        val state = service.candidateState.value
        val now = nowMs
        // 保护帧喂数据必须在下面早退之前：停顿整理完 launchOmission 把 omissionRevision 设成
        // 旧版+1，新帧的 engineRevision 正好等于它，以前在这里直接 return，新帧从没记进
        // shownFrame——上一版（看清的那版）和替换时刻全丢，点击保护在 26 键停顿整理这条路上是断的。
        shownFrame.onShown(state, now)
        // 镜像同步必须在下面所有早退之前：九键、英文、非组字等路径都在这里早退，以前镜像只在
        // 走到停顿整理那条路上才同步，纯九键用户镜像永远是初值 false，轮询 300 ms 封顶不生效；
        // 开关关掉后镜像也清不回 false。每次新帧都读一遍设置写镜像，关掉即清 false。
        val v11 = sentenceEngineV11()
        if (state.engineRevision == omissionRevision) return
        omissionRevision = state.engineRevision
        omissionJob?.cancel()
        unrefined = null
        omissionPause.onComposition(state.inputText.length, now)
        val ui = service.uiState.value
        val profile = ui.inputProfile
        // 哪些布局停一下后补：26 键全拼/双拼（11-16）、14 键全拼（11-20，输入是大写代表字母 QETUOADGJZCB，l、m 单独）、
        // 乱序十七这类每键一个字母的合并键盘。由 LayoutFeatures 按布局能力定，没做的（合并键双拼、自建合并键等）在那里登记。
        val doublePinyin = profile.scheme == com.kingzcheung.xime.settings.InputScheme.DOUBLE_PINYIN
        val traits = com.kingzcheung.xime.settings.LayoutTraits.of(profile.layout)
        val merged14 = profile.scheme == com.kingzcheung.xime.settings.InputScheme.PINYIN &&
            traits.tap == com.kingzcheung.xime.settings.TapCode.MERGED_CAPITAL
        // 不用整理就早退（镜像已在上面同步，九键轮询封顶靠它，不受这里早退影响）。
        if (ascii || !service.isChineseMode || !state.isComposing || state.hasPrevPage ||
            profile.language != InputLanguage.CHINESE ||
            !com.kingzcheung.xime.settings.LayoutFeatures.supports(
                com.kingzcheung.xime.settings.LayoutFeature.PAUSE_CORRECTION, profile, traits) ||
            profile.mode != com.kingzcheung.xime.settings.InputMode.KEYBOARD ||
            !pauseInputLetters(state.inputText, merged14)) return
        if (!pauseRefineLengthAllowed(v11, state.inputText.length)) return
        // 停顿后只补漏键和打反两种读法（双拼、14 键还有多键）：都关了就不再算一遍（引擎也不查，这里省掉这次调用）。
        // 14 键全拼停一下后引擎还要拿词组模型拼的整句和首选比一次（方案里的 t9/model_sentences_on_pause），纠错都关了也要算。
        // v11 开时同理：纠错都关了，整句重排和第二模型还在停顿这一步里，不能跟着一起不做（关掉的那几种引擎自己不查）。
        if (!v11 && !merged14 && !pauseLookupWanted(doublePinyin || merged14, SettingsPreferences.getPrefsPublic(service).getBoolean("neighbor_correction", true)) {
                com.kingzcheung.xime.settings.SpellingPatches.typo(service, it)
            }) return
        // 三个字母以下只按前面的字重挑一次首选（v11 开时）；更长的不管纠错开没开都整理。
        val waiting = Unrefined(state, ui.inputSessionId, wordsOnly = state.inputText.length < 4)
        unrefined = waiting
        // 停顿按自己的打字节奏算，打字途中不补算；补算占着引擎时退格和下一键都得等（见 OmissionPause）。
        launchOmission(waiting, omissionPause.delayMs())
    }

    /** 按分流做一次整理。在按键线程上调用。[awaited]：空格等着上屏，后面的键不打断它（v11 开时才进原生）。 */
    private fun refine(waiting: Unrefined, awaited: Boolean): Boolean =
        when (refineRoute(sentenceEngineV11(), waiting.wordsOnly)) {
            RefineRoute.WORDS_ONLY -> service.rimeEngine.refineWords(waiting.state.engineRevision)
            RefineRoute.OMISSION -> service.rimeEngine.refineOmission(waiting.state.engineRevision, awaited)
        }

    /** [forSpace]：空格按下时提前整理，抬手就要上屏，按 awaited 算，不受 300 ms 回填门限制。 */
    private fun launchOmission(waiting: Unrefined, delayMs: Long, forSpace: Boolean = false) {
        val state = waiting.state
        val length = state.inputText.length
        omissionJob = service.serviceScope.launch(Dispatchers.Main.immediate) {
            kotlinx.coroutines.delay(delayMs)
            if (service.uiState.value.inputSessionId != waiting.session ||
                !state.hasSameSelectionSource(service.candidateState.value) || service.inputCommands.hasPendingCommands ||
                !omissionPause.withinBudget(length, android.os.SystemClock.uptimeMillis()))
                return@launch
            if (unrefined === waiting) unrefined = null
            // 计时从排上按键队列那一刻起（含排队等按键线程）：以前进了 dispatcher 才计时，
            // 队列里等了多久不算，300 ms 回填门量不到排队，算完早已过期还照样回填顶替首选。
            val queuedAtMs = android.os.SystemClock.uptimeMillis()
            val changed = withContext(service.keyProcessingDispatcher) {
                refine(waiting, awaited = forSpace)
            }
            val elapsedMs = refinementElapsedMs(queuedAtMs, android.os.SystemClock.uptimeMillis())
            noteRefined(length, elapsedMs, changed)
            // 300 ms 回填门：停顿整理算太久，结果丢弃，不回填、不推进 omissionRevision（见 shouldBackfillRefinement）。
            if (changed && shouldBackfillRefinement(sentenceEngineV11(), forSpace, elapsedMs) &&
                service.uiState.value.inputSessionId == waiting.session &&
                service.candidateState.value.engineRevision == state.engineRevision) {
                omissionRevision = state.engineRevision + 1
                service.updateUI()
            }
        }
    }

    private fun noteRefined(length: Int, elapsedMs: Long, changed: Boolean) {
        if (elapsedMs < 0) return
        omissionPause.onRefined(length, elapsedMs, android.os.SystemClock.uptimeMillis())
        if (KeyLatencyProbe.enabled) android.util.Log.d(KeyLatencyProbe.TAG, "refine len=$length ms=$elapsedMs changed=$changed")
    }

    /**
     * 空格按下（还没抬手）：最后一个字母刚打完、停顿还没到时，现在就整理，抬手时多半已经算完，不用等。
     * 候选已经给人看了一会儿的不提前算，见 [ShownFrame]。只在主线程调用。
     */
    internal fun onSpaceDown() {
        val now = android.os.SystemClock.uptimeMillis()
        spaceDownAt = now
        // 空格要上屏首选：正在找整句的停顿整理多等它一会儿（v11 开时才通知原生）。
        sentenceEngineV11()
        service.rimeEngine.noteKeyWaiting(commit = true)
        val waiting = unrefined ?: return
        if (shownFrame.wasSeen(waiting.state.engineRevision, now)) return
        omissionJob?.cancel()
        launchOmission(waiting, 0L, forSpace = true)
    }

    /** 这次空格是什么时候按下的：按下和抬手分开报的键盘用按下的时刻，别的入口用现在。只在主线程调用。 */
    internal fun takeSpacePress(now: Long = android.os.SystemClock.uptimeMillis()): Long {
        val down = spaceDownAt
        spaceDownAt = 0L
        return if (now - down in 0..SPACE_HOLD_MS) down else now
    }

    /**
     * 候选栏手指落下（down）那一刻定版：若刚在 <250 ms 内被停顿整理顶替了已看清（>=250 ms）的首选，
     * 捕获换掉前看见的那一版；落指时还没顶替的，捕获落指时看见的当前版。
     * 判定在落指不在抬手：按住多久都不过期，抬手照捕获的版选（见 [CandidatePressCapture]）。
     */
    internal fun onCandidatePressDown(
        index: Int,
        current: CandidateState = service.candidateState.value,
        nowMs: Long = android.os.SystemClock.uptimeMillis(),
    ) {
        pressCapture.onDown(index, resolveTappedCandidateSnapshot(current, shownFrame, global = false, nowMs))
    }

    /** 落指后手势没选成（滑走、长按、取消）：清掉捕获，不留给下一次选词误用。 */
    internal fun onCandidatePressCancel() = pressCapture.clear()

    /** 抬手选词时取落指捕获的那一版；没有捕获（无障碍点击、手柄等没落指的入口）才按现在判定。 */
    internal fun candidateSnapshotAtPress(
        global: Boolean,
        index: Int? = null,
        current: CandidateState = service.candidateState.value,
        nowMs: Long = android.os.SystemClock.uptimeMillis(),
    ): CandidateState {
        if (!global && index != null) pressCapture.take(index, current)?.let { return it }
        return resolveTappedCandidateSnapshot(current, shownFrame, global, nowMs)
    }

    /**
     * 空格要上屏的那一版候选（[index] 是空格指着的位置）。在按键线程上调用，后面的键都排在它后面。
     *
     * - 刚打完最后一个字母就按空格：候选栏还是没整理过的那一版，人也来不及看，先整理再上屏整理后的首选。
     *   以前直接上屏没整理的首选，打得越快越不准。
     * - 按空格时停顿整理正好在算，或者最后一个字母的结果还没画出来：引擎里的候选已经是新的一版，
     *   以前这次空格会作废，看上去就是「按了空格没反应」。现在按新的一版上屏；人已经看清了旧首选的，
     *   仍然上屏他看见的那个。
     */
    internal suspend fun refineForSpace(shown: CandidateState, index: Int, pressedAt: Long): SpacePick {
        val engine = service.rimeEngine
        if (!shown.isComposing && engine.readQueuedInput().isNullOrEmpty()) return SpacePick(shown, index)
        val session = service.uiState.value.inputSessionId
        val seen = index != 0 || shownFrame.wasSeen(shown.engineRevision, pressedAt)
        if (!seen && engine.isCandidateRevisionCurrent(shown.engineRevision)) {
            if (isT9Schema(service.uiState.value.currentSchemaId)) refineT9ForSpace(shown.engineRevision)
            else {
                val waiting = withContext(Dispatchers.Main) {
                    unrefined?.takeIf {
                        it.session == session && it.state.engineRevision == shown.engineRevision &&
                            omissionPause.withinBudget(it.state.inputText.length, android.os.SystemClock.uptimeMillis())
                    }?.also { unrefined = null; omissionJob?.cancel() }
                }
                if (waiting != null) {
                    val started = android.os.SystemClock.uptimeMillis()
                    // 空格等着上屏：awaited 照常整理，不受 300 ms 回填门限制；短编码走只按前文重挑。
                    val changed = refine(waiting, awaited = true)
                    val elapsedMs = android.os.SystemClock.uptimeMillis() - started
                    withContext(Dispatchers.Main) {
                        noteRefined(waiting.state.inputText.length, elapsedMs, changed)
                        if (changed) omissionRevision = shown.engineRevision + 1
                    }
                }
            }
        }
        val kept = SpacePick(shown, index)
        if (engine.isCandidateRevisionCurrent(shown.engineRevision) || engine.readQueuedInput().isNullOrEmpty()) return kept
        val refined = if (seen) engine.refinedRevision(shown.engineRevision) else null
        if (!service.refreshComposition()) return kept
        val latest = service.candidateState.value
        // 看清了才按的：整理后还在这一页就选它；不在了照旧不上屏，不换成别的词。
        if (refined != null) return shown.updatedTapIndex(latest, index, false, refined)?.let { SpacePick(latest, it) } ?: kept
        return SpacePick(latest, 0)
    }

    /** 九键的整句重排在后台线程算，通常打完最后一键几十毫秒内就好；最多等 [T9_SPACE_WAIT_MS]。 */
    private suspend fun refineT9ForSpace(revision: Long) {
        val engine = service.rimeEngine
        val v11 = sentenceEngineV11()
        val deadline = android.os.SystemClock.uptimeMillis() + T9_SPACE_WAIT_MS
        var state = engine.t9RefinementState()
        while (state == 1 && android.os.SystemClock.uptimeMillis() < deadline) {
            kotlinx.coroutines.delay(5)
            state = engine.t9RefinementState()
        }
        val ranked = if (state == 2) engine.refineQueuedT9Result(revision, awaited = v11) else null
        // v11 开时空格上屏前再按前面的字重挑一次首选（打的是一个词时靠这一步）；关着时与 2.0.63 一样到此为止。
        if (v11) engine.refineWords(ranked?.engineRevision ?: revision)
    }

    private companion object {
        const val SPACE_HOLD_MS = 1500L
        const val T9_SPACE_WAIT_MS = 80L
    }

    private var wordsFixJob: kotlinx.coroutines.Job? = null

    /**
     * 英文单词方案（Rime cyime_english）：补全按前一个词排、打的不是词时首选后面给改正词，规矩见 [EnglishWordsCandidates]，
     * 纠错和前后词表与直接上屏的英文同一份（AssociationService）。在后台算，算完候选栏还是这一帧才换。
     */
    private fun scheduleWordsFixes(input: String, asciiMode: Boolean, hasPrevPage: Boolean) {
        wordsFixJob?.cancel()
        val ui = service.uiState.value
        if (asciiMode || hasPrevPage || ui.currentSchemaId != com.kingzcheung.xime.settings.InputModes.ENGLISH_WORDS ||
            ui.inputTarget.isInternal) return
        val shown = service.candidateState.value
        val words = shown.candidates
        val plan = EnglishWordsCandidates.plan(input, words, shown.learnedCandidates)?.takeIf { it.needsWork } ?: return
        val session = ui.inputSessionId
        wordsFixJob = service.serviceScope.launch(Dispatchers.Default) {
            var previousRead = false
            var previous: String? = null
            suspend fun previousWord(): String? {
                if (!previousRead) {
                    previous = withContext(Dispatchers.Main) {
                        val before = service.currentInputConnection
                            ?.getTextBeforeCursor(EnglishPreviousWord.SPAN + input.length, 0)?.toString().orEmpty()
                        // 组字区在输入框里时光标前带着正在打的字母。
                        EnglishPreviousWord.before(before, input) ?: EnglishPreviousWord.before(before, "")
                    }
                    previousRead = true
                }
                return previous
            }
            val fixes = if (plan.typedIsWord) emptyList() else com.kingzcheung.xime.association.AssociationService.englishWordFixes(
                service, input, com.kingzcheung.xime.association.TypoCorrection.LIMIT) { previousWord() }
            val costs = if (plan.movable.size < 2) null else com.kingzcheung.xime.association.AssociationService.englishContextCosts(
                service, previousWord(), plan.movable.map { words[it] })
            val order = EnglishWordsCandidates.order(words.size, plan.movable, costs)
            withContext(Dispatchers.Main) {
                val now = service.candidateState.value
                if (service.uiState.value.inputSessionId != session || now.engineRevision != shown.engineRevision ||
                    now.inputText != input || now.candidates != words) return@withContext
                val rows = EnglishWordsCandidates.apply(words, now.candidateComments, now.candidateActions, order, fixes)
                    ?: return@withContext
                service.candidateState.value = now.copy(
                    candidates = rows.texts, candidateComments = rows.comments, candidateActions = rows.actions)
            }
        }
    }

    internal fun applyComposition(
        composition: com.kingzcheung.xime.rime.RimeComposition,
        pluginActions: List<CandidateAction> = emptyList(),
        t9PluginInjections: List<T9CandidateInjection> = emptyList(),
    ) {
        if (suppressFieldComposition()) return
        val inputText = composition.input
        val codeInInputBox = TerminalEditor.inputTextLocation(service) == SettingsPreferences.INPUT_TEXT_INPUT_BOX
        // 日语罗马音显示归一化：末尾未拼完的字母按按下的键显示（与 updateUIWithResult 同一出口规则）
        val preeditText = service.japaneseInputController.normalizePreedit(inputText, composition.preedit)
        val candidatesWithComments = composition.candidates.toList()
        val isAsciiMode = composition.isAsciiMode
        val hasNextPage = composition.hasNextPage
        val hasPrevPage = composition.hasPrevPage

        val pendingEnglish = service.candidateState.value.pendingEnglishText

        val (filteredTexts, filteredComments) = if (isAsciiMode) {
            val filtered = candidatesWithComments.filterNot { candidate ->
                candidate.text.any { it.code in 0x4E00..0x9FFF }
            }
            filtered.map { it.text } to filtered.map { it.comment }
        } else {
            candidatesWithComments.map { it.text } to candidatesWithComments.map { it.comment }
        }

        val isT9Schema = isT9Schema(service.uiState.value.currentSchemaId)
        // T9 候选词过滤：根据左侧选择历史过滤不匹配的候选词
        val (t9FilteredTexts, t9FilteredComments) = if (isT9Schema) {
            service.keyboardCallbacks?.onFilterT9Candidates?.invoke(filteredTexts, filteredComments)
                ?: (filteredTexts to filteredComments)
        } else {
            filteredTexts to filteredComments
        }
        var displayText: String
        val displayCandidates: List<String>
        val displayComments: List<String>
        val isComposing: Boolean
        var t9CandidateActions: List<CandidateAction> = emptyList()
        if (isT9Schema) {
            // 显示当前帧的拼音；尚未转换的按键也保留，不能让新增或删除后仍挂着上一帧。
            val ui = service.uiState.value
            val owner = ui.inputSessionId to ui.currentSchemaId
            val previous = service.candidateState.value
            val rawPreedit = com.kingzcheung.xime.rime.t9RawPreedit(preeditText, inputText,
                previous.preeditText, previous.isComposing, t9PreeditOwner == owner)
            t9PreeditOwner = if (inputText.isEmpty()) null else owner
            if (inputText.isNotEmpty() && preeditText.any { it.isDigit() }) t9DigitPreeditLog.note(
                inputText.length, preeditText.count { it.isDigit() }, candidatesWithComments.size,
                candidatesWithComments.firstOrNull()?.comment?.count { it != ' ' && it != '\'' } ?: 0,
                rawPreedit.isNotEmpty())
            FileLogger.i(XimeInputMethodService.TAG) {
                "T9 display: enginePreedit='$preeditText' rawPreedit='$rawPreedit' input='$inputText' partials=${service.t9PartialSegments.size}"
            }
            // preedit 转换由 C++ t9_filter 完成，Kotlin 侧直接使用引擎输出的 preedit
            val display = buildT9DisplayState(
                service.t9PartialSegments.map { it.text }, rawPreedit, inputText, t9FilteredTexts, t9FilteredComments
            )
            displayText = display.displayText
            // T9 插件候选按引擎锚点插入（transformForT9 已把插件输出顺序折叠为
            // anchorEngineIndex；编码命中→锚 0→第二候选位，内容命中→跟随对应候选；
            // 无锚点追加末尾）。引擎段 actions 用平行 index 引用（T9 点击走引擎分支，
            // 不实际消费 engineIndex，仅用于插件候选分流）
            val baseCands = display.displayCandidates
            val baseComments = display.displayComments
            val byAnchor = t9PluginInjections.filter { it.contactName == null && it.glideInput == null }.groupBy { it.anchorEngineIndex }
            val mergedCands = ArrayList<String>(baseCands.size + t9PluginInjections.size)
            val mergedComments = ArrayList<String>(mergedCands.size)
            val mergedActions = ArrayList<CandidateAction>(mergedCands.size)
            byAnchor[null]?.filter { it.panelCommit }?.forEach { inj ->
                mergedCands.add(inj.snapshot.text)
                mergedComments.add(inj.snapshot.comment)
                mergedActions.add(CandidateAction.plugin(inj.snapshot.text, true))
            }
            for ((idx, cand) in baseCands.withIndex()) {
                byAnchor[idx]?.forEach { inj ->
                    mergedCands.add(inj.snapshot.text)
                    mergedComments.add(inj.snapshot.comment)
                    mergedActions.add(CandidateAction.plugin(inj.snapshot.text, inj.panelCommit))
                }
                mergedCands.add(cand)
                mergedComments.add(baseComments.getOrElse(idx) { "" })
                mergedActions.add(CandidateAction.engine(idx))
            }
            byAnchor[null]?.filterNot { it.panelCommit }?.forEach { inj ->
                mergedCands.add(inj.snapshot.text)
                mergedComments.add(inj.snapshot.comment)
                mergedActions.add(CandidateAction.plugin(inj.snapshot.text, inj.panelCommit))
            }
            // 九键滑行的备选（#214）：插在首选之后；已经分段上屏了一部分时不给（这一笔已不是整个组合）。
            if (service.t9PartialSegments.isEmpty() && mergedCands.isNotEmpty()) {
                val glide = t9PluginInjections.filter { it.glideInput != null && it.snapshot.text !in mergedCands }
                glide.forEachIndexed { i, inj ->
                    mergedCands.add(1 + i, inj.snapshot.text)
                    mergedComments.add(1 + i, inj.snapshot.comment)
                    mergedActions.add(1 + i, CandidateAction.glide(inj.snapshot.text, inj.glideInput!!))
                }
            }
            // 通讯录的人名（不学习）：已经分段上屏了一部分时不给，免得只上屏名字丢了前面的字。
            val contacts = if (service.t9PartialSegments.isNotEmpty()) emptyList() else t9PluginInjections.mapNotNull { inj ->
                inj.contactName?.let { com.kingzcheung.xime.contacts.ContactItem(inj.snapshot.text, inj.snapshot.comment) }
            }
            val rows = com.kingzcheung.xime.contacts.ContactCandidates.merge(
                com.kingzcheung.xime.contacts.CandidateRows(mergedCands, mergedComments, mergedActions), contacts,
            )
            displayCandidates = rows.texts
            displayComments = rows.comments
            isComposing = display.isComposing
            t9CandidateActions = rows.actions
        } else {
            // 非 T9 方案：preeditText 用引擎回显（带音节分隔符，如全拼 ni'hao）供候选栏展示；
            // inputText 保留原始键入串（无分隔）——空格/切模式等提交路径会把它直接上屏，
            // 不能混入回显字符。历史上曾整体用 input 规避自装双拼插件的展开编码显示，
            // 代价是全拼丢失分隔符；现仅显示层恢复 librime 标准回显。
            displayText = if (preeditText.isNotEmpty()) preeditText else inputText
            displayCandidates = filteredTexts
            displayComments = filteredComments
            isComposing = inputText.isNotEmpty()
        }

        displayText = com.kingzcheung.xime.rime.editablePreeditText(displayText, service.uiState.value.currentSchemaId, isAsciiMode, inputText)
        // 用户开始实际输入时，清除候选栏中残留的 inline suggestions
        if (displayText.isNotEmpty() || displayCandidates.isNotEmpty()) {
            service.dismissInlineSuggestions()
        }

        engineInput = inputText
        service.candidateState.value = service.candidateState.value.copy(
            traceEventId = composition.traceEventId,
            engineRevision = composition.engineRevision,
            // T9 保持合成显示态同源；非 T9 仅显示层用 preedit 回显，inputText 保留原始键入串
            inputText = if (isT9Schema) displayText else inputText,
            preeditText = displayText,
            candidates = displayCandidates,
            candidateComments = displayComments,
            learnedCandidates = candidatesWithComments.filter { it.learned }.mapTo(HashSet()) { it.text },
            correctedCandidates = candidatesWithComments.filter { it.correction.isNotEmpty() }.associate { it.text to it.correction },
            isComposing = isComposing,
            // 刚打 @ 给的邮箱后缀（默认关）不是英文补全，跟着这次刷新留着。
            associationCandidates = if ((isAsciiMode || !service.isChineseMode) && pendingEnglish.isEmpty() &&
                !EmailSuffixes.isSuggestionList(service.candidateState.value.associationCandidates)) emptyList()
                else service.candidateState.value.associationCandidates,
            isShowingRecentClipboard = false,
            hasNextPage = hasNextPage,
            hasPrevPage = hasPrevPage,
            // 候选词变换映射（全键盘 pluginActions / T9 平行 actions；防御空）
            candidateActions = if (isT9Schema) t9CandidateActions else pluginActions
        )
        if (isAsciiMode != service.uiState.value.isAsciiMode) {
            FileLogger.i(XimeInputMethodService.TAG, "applyComposition: ascii ${service.uiState.value.isAsciiMode}->$isAsciiMode")
        }
        scheduleWordsFixes(inputText, isAsciiMode, hasPrevPage)
        // 展开态时刷新跨页全量候选并重置页码（编码已变化）
        scheduleOmission(isAsciiMode)
        service.refreshExpandedCandidates()
        // composing 快照 → 插件（input_changed 事件；T9 与候选栏同源显示态）
        service.pluginEvents.dispatchInputChanged(if (isT9Schema) displayText else inputText)

        if (pendingEnglish.isNotEmpty() && !service.isSecretEditor() && service.supportsEnglishCandidateReplace() &&
            !EmailSuffixes.isSuggestionList(service.candidateState.value.associationCandidates)) {
            service.keyRouter.requestEnglishCompletions(service.candidateState.value)
        }

        if (codeInInputBox && !service.uiState.value.toolPanelInputFocused) {
            val ic = service.currentInputConnection
            if (isComposing && displayText.isNotEmpty()) {
                showInputBoxComposition(ic, displayText)
            } else {
                service.endComposingInputBox()
            }
        }
    }

    /** 九键「下一项」换了高亮：输入框模式里的编码跟着换成高亮候选的拼音。 */
    internal fun refreshInputBoxComposition() {
        if (TerminalEditor.inputTextLocation(service) != SettingsPreferences.INPUT_TEXT_INPUT_BOX ||
            service.uiState.value.toolPanelInputFocused) return
        val state = service.candidateState.value
        val text = state.shownPreedit(service.uiState.value.inputProfile)
        if (state.isComposing && text.isNotEmpty()) showInputBoxComposition(service.currentInputConnection, text)
    }

    /** 在输入框模式向编辑器写入编码文本。 */
    private fun showInputBoxComposition(ic: android.view.inputmethod.InputConnection?, displayText: String) {
        // Android may detach the editor while a queued candidate snapshot is being delivered.
        if (ic == null) return
        // Typing into the keyboard's own field (clipboard search, tool panel, quick send): the pinyin
        // belongs there, never in the app behind it. 26-key search wrote it into the app's field and it
        // stayed after search closed (10-30 device check); all three callers pass through here.
        if (service.uiState.value.inputTarget.isInternal) return
        // 日语光标在读音中间：竖线不写进输入框，输入框的光标放在那里（11-05 用户反馈）。
        val caret = displayText.indexOf(PREEDIT_CARET)
        if (caret >= 0 && service.uiState.value.inputProfile.capabilities.japaneseConversion) {
            showInputBoxCompositionWithCaret(ic, displayText.removeRange(caret, caret + 1), caret)
            return
        }
        if (service.keepInlineEditCaret(displayText)) return
        // 第二参数为 1：光标相对编码起始偏移 1 个字符，使光标落在编码末尾，
        // 避免传 displayText.length 时被 AOSP 钳制到整段文本末尾（光标跑到最右边）。
        // 标记输入框存在 composing 区域：endComposingInputBox 仅在此标记下执行 setComposingText("") 清空，
        // 否则该调用会在光标处插入空串，光标处有选中文字时等于删除选区。
        ic.beginBatchEdit()
        try {
            if (ic.setComposingText(displayText, 1)) service.markInputBoxComposing(displayText)
        } finally {
            ic.endBatchEdit()
        }
    }

    /** 写读音后把输入框光标挪到读音里第 [caret] 个字后面（setComposingText 只能把光标放在两头）；放进同一批编辑避免光标在末尾闪一下。 */
    private fun showInputBoxCompositionWithCaret(ic: android.view.inputmethod.InputConnection, text: String, caret: Int) {
        ic.beginBatchEdit()
        try {
            if (!ic.setComposingText(text, 1)) return
            service.markInputBoxComposing(text)
            val value = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull() ?: return
            if (value.startOffset < 0 || value.selectionStart != value.selectionEnd) return
            val position = value.startOffset + value.selectionStart - (text.length - caret)
            if (position >= 0 && ic.setSelection(position, position)) service.moveInlineCompositionCaret(caret)
        } finally {
            ic.endBatchEdit()
        }
    }

    internal fun updateUIWithResult(
        result: com.kingzcheung.xime.rime.RimeProcessResult,
        pluginActions: List<CandidateAction> = emptyList(),
        updateInputBoxComposition: Boolean = true,
    ) {
        if (suppressFieldComposition()) return
        val isAsciiMode = result.isAsciiMode
        val candidatesWithComments = result.candidates
        // 日语罗马音显示归一化：末尾未拼完的字母按按下的键显示（引擎回显会给 っ / ん），
        // 与退格单位同源。放在出口而不是按键路径，刷新（updateUI/applyComposition）才不打回原回显。
        val preeditText = service.japaneseInputController.normalizePreedit(result.inputText, result.preeditText)

        val pendingEnglish = service.candidateState.value.pendingEnglishText

        val (filteredTexts, filteredComments) = if (isAsciiMode) {
            val filtered = candidatesWithComments.filterNot { candidate ->
                candidate.text.any { it.code in 0x4E00..0x9FFF }
            }
            filtered.map { it.text } to filtered.map { it.comment }
        } else {
            candidatesWithComments.map { it.text } to candidatesWithComments.map { it.comment }
        }

        // 非 T9 方案（如双拼）使用原始输入文本显示，
        // 避免显示 rime speller 展开后的编码（如双拼 i → ch）
        val isT9Schema = isT9Schema(service.uiState.value.currentSchemaId)
        // T9 候选词过滤：根据左侧选择历史（全拼/简拼）过滤不匹配的候选词
        val (t9FilteredTexts, t9FilteredComments) = if (isT9Schema) {
            service.keyboardCallbacks?.onFilterT9Candidates?.invoke(filteredTexts, filteredComments)
                ?: (filteredTexts to filteredComments)
        } else {
            filteredTexts to filteredComments
        }
        var displayText: String
        val displayCandidates: List<String>
        val displayComments: List<String>
        val isComposing: Boolean
        if (isT9Schema) {
            // 只用当前帧，退格或分词后不能把上一次的分隔符带回来。
            val rawPreedit = if (result.inputText.isEmpty()) "" else preeditText.ifEmpty { result.inputText }
            val display = buildT9DisplayState(
                service.t9PartialSegments.map { it.text }, rawPreedit, result.inputText, t9FilteredTexts, t9FilteredComments
            )
            displayText = display.displayText
            displayCandidates = display.displayCandidates
            displayComments = display.displayComments
            isComposing = display.isComposing
        } else {
            // 非 T9 方案：preeditText 用引擎回显（带音节分隔符，如全拼 ni'hao），空则回退 input；
            // inputText 保留原始键入串供提交路径直接上屏（见 applyComposition 注释）。
            displayText = if (preeditText.isNotEmpty()) preeditText else result.inputText
            displayCandidates = filteredTexts
            displayComments = filteredComments
            isComposing = result.inputText.isNotEmpty()
        }

        displayText = com.kingzcheung.xime.rime.editablePreeditText(displayText, service.uiState.value.currentSchemaId, isAsciiMode, result.inputText)
        // 用户开始实际输入时，清除候选栏中残留的 inline suggestions
        if (displayText.isNotEmpty() || displayCandidates.isNotEmpty()) {
            service.dismissInlineSuggestions()
        }

        engineInput = result.inputText
        service.candidateState.value = service.candidateState.value.copy(
            engineRevision = result.engineRevision,
            inputText = if (isT9Schema) displayText else result.inputText,
            preeditText = displayText,
            candidates = displayCandidates,
            candidateComments = displayComments,
            learnedCandidates = candidatesWithComments.filter { it.learned }.mapTo(HashSet()) { it.text },
            correctedCandidates = candidatesWithComments.filter { it.correction.isNotEmpty() }.associate { it.text to it.correction },
            isComposing = isComposing,
            // 刚打 @ 给的邮箱后缀（默认关）不是英文补全，跟着这次刷新留着。
            associationCandidates = if ((isAsciiMode || !service.isChineseMode) && pendingEnglish.isEmpty() &&
                !EmailSuffixes.isSuggestionList(service.candidateState.value.associationCandidates)) emptyList()
                else service.candidateState.value.associationCandidates,
            isShowingRecentClipboard = false,
            hasNextPage = result.hasNextPage,
            hasPrevPage = result.hasPrevPage,
            // 候选词变换映射（T9 不接入变换，防御清空；ascii 时调用方不产生 actions）
            candidateActions = if (isT9Schema) emptyList() else pluginActions
        )
        service.uiState.value = service.uiState.value.copy(isAsciiMode = isAsciiMode)
        scheduleWordsFixes(result.inputText, isAsciiMode, result.hasPrevPage)
        // 展开态时刷新跨页全量候选并重置页码（编码已变化）
        scheduleOmission(isAsciiMode)
        service.refreshExpandedCandidates()
        // 候选展开页：编码删空（候选与联想均空）时自动收起，不留空页
        service.maybeCollapseCandidatePage()
        // composing 快照 → 插件（input_changed 事件；空编码表示本轮输入结束）
        service.pluginEvents.dispatchInputChanged(if (isT9Schema) displayText else result.inputText)

        if (pendingEnglish.isNotEmpty() && !service.isSecretEditor() && service.supportsEnglishCandidateReplace() &&
            !EmailSuffixes.isSuggestionList(service.candidateState.value.associationCandidates)) {
            service.keyRouter.requestEnglishCompletions(service.candidateState.value)
        }

        // 在键盘自己的输入栏里打字（翻译栏等）：编码在栏里，不去动应用输入框（翻译栏写在那里的译文是组合区，
        // 这里收尾会把它定下来，下一次译文就接在后面了）。
        if (updateInputBoxComposition && !service.uiState.value.toolPanelInputFocused &&
            TerminalEditor.inputTextLocation(service) == SettingsPreferences.INPUT_TEXT_INPUT_BOX) {
            val ic = service.currentInputConnection
            if (isComposing && displayText.isNotEmpty()) {
                showInputBoxComposition(ic, displayText)
            } else {
                service.endComposingInputBox()
            }
        }
    }

    private val schemaRefreshRevision = java.util.concurrent.atomic.AtomicLong()

    internal fun updateSchemaName() {
        val revision = schemaRefreshRevision.incrementAndGet()
        val context = service
        service.serviceScope.launch(Dispatchers.IO) {
            val page = service.keyboardViewModel.page.value
            val isHandwritingMode = (page.underlyingPage() as? com.kingzcheung.xime.keyboard.KeyboardPage.Main)?.type == com.kingzcheung.xime.keyboard.MainType.HANDWRITING
            val engineSchemaId = service.rimeEngine.getCurrentSchema()
            // session 未就绪时 getCurrentSchema() 返回空串：用持久化方案兜底，
            // 避免空值覆盖已正确的 currentSchemaId/schemaName 导致键盘退化为全键盘
            val currentSchemaId = when {
                // 引擎已切到非手写方案时以引擎为准：键盘若仍停留手写页（部署期间
                // fallback 的残留），钉死 handwriting 会让 UI 与引擎永久脱节，
                // 表现为选完方案后键盘卡在手写页
                engineSchemaId.isNotEmpty() && !isHandwritingSchema(engineSchemaId) -> engineSchemaId
                // 手写页在态时报告当前持久化的手写方案 id（内置为 handwriting，
                // 第三方手写方案报告其自身 id，方案名/图标显示才正确）
                isHandwritingMode -> SettingsPreferences.getCurrentSchema(context)
                    .takeIf { isHandwritingSchema(it) } ?: HANDWRITING_SCHEMA_ID
                engineSchemaId.isNotEmpty() -> engineSchemaId
                else -> SettingsPreferences.getCurrentSchema(context)
            }
            val name = SchemaManager.getSchemaDisplayName(context, currentSchemaId)

            val schemas = SchemaManager.keyboardMenuSchemas(context)

            withContext(Dispatchers.Main) {
                if (revision != schemaRefreshRevision.get()) return@withContext
                service.uiState.value = service.uiState.value.copy(
                    schemaName = name ?: currentSchemaId,
                    currentSchemaId = currentSchemaId,
                    schemas = schemas
                )
                refreshSchemaSwitches()
            }
        }
    }

    /** 读取当前引擎方案 `switches` 的实际取值，组装成菜单栏可展示的状态。 */
    private fun loadSchemaSwitches(schemaId: String): List<com.kingzcheung.xime.viewmodel.SchemaSwitchUiState> {
        if (schemaId.isEmpty()) return emptyList()
        val defs = SchemaManager.getSchemaSwitches(service, schemaId)
        // 不能取英文态下恒为半角的值：切回中文不会重新读取，角标就会显示半角而实际上屏全角。
        val fullPunctuation = service.textCommit.punctuationWidthChoice()
        // 全角/半角是标点宽度的唯一入口：方案里的 full_shape / half_shape / ascii_punct
        //（含 options 选项组）不再作为独立菜单项重复列出；引擎选项改由 applyPunctuationWidth 同步。
        val switches = defs.filterNot { isPunctuationWidthSwitch(it) }.map { def ->
            val index = when {
                def.name.isNotEmpty() && def.states.isNotEmpty() ->
                    if (service.rimeEngine.getOption(def.name)) minOf(1, def.states.size - 1) else 0
                def.options.isNotEmpty() -> {
                    val active = def.options.indexOfFirst { service.rimeEngine.getOption(it) }
                    if (active < 0) 0 else active
                }
                else -> 0
            }
            com.kingzcheung.xime.viewmodel.SchemaSwitchUiState(
                name = def.name,
                options = def.options,
                states = def.states,
                abbrev = def.abbrev,
                currentIndex = index
            )
        }
        // All layouts, including schemas without a native full_shape switch, share this control.
        return switches + com.kingzcheung.xime.viewmodel.SchemaSwitchUiState(
            name = "full_shape", states = listOf("半角", "全角"), currentIndex = if (fullPunctuation) 1 else 0)
    }

    /** 在引擎线程上刷新菜单栏方案开关状态。 */
    internal fun refreshSchemaSwitches() {
        service.serviceScope.launch(service.keyProcessingDispatcher) {
            val schemaId = service.rimeEngine.getCurrentSchema()
            val switches = loadSchemaSwitches(schemaId)
            withContext(Dispatchers.Main) {
                service.uiState.value = service.uiState.value.copy(schemaSwitches = switches)
            }
        }
    }

    /** Share the punctuation preference and serialize the shortcut with typed keys. */
    internal fun togglePunctuationWidth(notifyAscii: Boolean = false) {
        service.keyRouter.postRimeJob {
            if (service.uiState.value.isAsciiMode) {
                if (notifyAscii) withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(service, "英文模式使用半角标点", android.widget.Toast.LENGTH_SHORT).show()
                }
                return@postRimeJob
            }
            val full = !service.textCommit.isFullWidthPunctuation()
            SettingsPreferences.setPunctuationFullWidth(service, full)
            applyPunctuationWidth(asciiMode = false)
            service.updateUI()
            refreshSchemaSwitches()
        }
    }

    /** 菜单栏方案开关点击：切换引擎选项并刷新状态。 */
    internal fun toggleSchemaSwitch(sw: com.kingzcheung.xime.viewmodel.SchemaSwitchUiState) {
        if (sw.name == "full_shape" || sw.name == "ascii_punct") { togglePunctuationWidth(); return }
        service.serviceScope.launch(service.keyProcessingDispatcher) {
            if (sw.name == "ascii_mode") {
                service.schemaController.switchInputMethod()
            } else if (sw.name.isNotEmpty()) {
                val newValue = !service.rimeEngine.getOption(sw.name)
                service.rimeEngine.setOption(sw.name, newValue)
                persistSchemaOption(sw.name, newValue)
                service.updateUI()
            } else if (sw.options.isNotEmpty()) {
                val nextIndex = (sw.currentIndex + 1) % sw.options.size
                sw.options.forEachIndexed { i, opt ->
                    service.rimeEngine.setOption(opt, i == nextIndex)
                    persistSchemaOption(opt, i == nextIndex)
                }
                service.updateUI()
            }
            refreshSchemaSwitches()
        }
    }

    /**
     * 把用户持久化的标点宽度选择写回引擎选项，让菜单/键面显示与实际输出同源。
     *
     * 全角/半角只作用于中文与日文：英文（ASCII）模式固定半角，只清掉全角字符输出
     * （ascii_punct 在英文态由 ascii_composer 接管，不动它，退出英文后中文标点不会被改写）。
     * 用户从未选择过宽度时界面按全角显示，引擎也清掉 ascii_punct 和它对齐：雾凇的 ascii_punct 会存进用户目录，
     * 笔画等方案不在开方案时复位，英文态留下的半角会一直带到中文里（#460）。
     *
     * @param asciiMode 权威的中英状态，由调用方给出；不要读 uiState，切换方案/退出英文时
     *   uiState 尚未同步，会误判成英文而把中文键盘按半角处理。
     */
    internal fun applyPunctuationWidth(asciiMode: Boolean) {
        // 中文的全角只管标点：候选里的英文、数字和空格照候选栏显示的半角上屏（GitHub 不会变成 ＧｉｔＨｕｂ）。
        // 日文的全角英数是常用写法，仍由引擎整段转成全角。
        val language = InputLanguage.forSchema(service.rimeEngine.getCurrentSchema())
        val japanese = language == InputLanguage.JAPANESE
        service.rimeEngine.setOption(FULL_SHAPE_ASCII_OPTION, japanese)
        // 英文单词方案不开 ascii 也是英文：和英文模式一样固定半角，不随中文的全角选择。
        if (asciiMode || language == InputLanguage.ENGLISH) {
            service.rimeEngine.setOption("full_shape", false)
            return
        }
        if (!SettingsPreferences.hasPunctuationFullWidth(service)) {
            service.rimeEngine.setOption("ascii_punct", false)
            return
        }
        val full = SettingsPreferences.punctuationFullWidth(service, true)
        service.rimeEngine.setOption("ascii_punct", !full)
        service.rimeEngine.setOption("full_shape", full)
    }

    /**
     * 设置页里直接改 Rime 候选的开关写进引擎，按键路径、打开输入框和设置监听共用一处，设置是唯一来源：
     * 中英混输、繁体输出（雾凇系方案是 traditionalization；仓颉码表是繁体，反过来用 simplification）、
     * 时间日期候选（选项是反的）、候选里显示表情、打符号名出符号、希腊字母、生僻字。只在值不同时写，返回是否有改动。
     * [persist] 时把方案开关 traditionalization、emoji 同步进 user.yaml：librime 自己重建会话时按
     * switcher/save_options 从那里恢复，旧值不能再盖过设置。按键路径不写文件。
     */
    internal fun applyCandidateOptions(
        scheme: InputScheme = service.uiState.value.inputProfile.scheme,
        persist: Boolean = false,
    ): Boolean {
        if (!RimeEngine.isInitialized()) return false
        val prefs = SettingsPreferences.getPrefsPublic(service)
        val traditional = prefs.getBoolean(KeyboardInputPreferences.TRADITIONAL_OUTPUT_KEY, false)
        // 繁体输出时学词、减学习按简体对词条（#698）。只对词库是简体、靠 traditionalization 显示繁体的中文方案：
        // 仓颉、注音码表本身是繁体，日语等其他语言和自定义编码的词库不一定是简体，都不转。
        service.rimeEngine.learnAsSimplified = traditional &&
            service.uiState.value.inputProfile.language == com.kingzcheung.xime.settings.InputLanguage.CHINESE &&
            scheme in SIMPLIFIED_DICTIONARY_SCHEMES
        // 日语长音键：默认 L 键就是 ー；选了单独的 ー 键时 L 是字母 l。翻译器读选项，显示与退格读同一个值。
        val lLetter = !com.kingzcheung.xime.ui.keyboard.JapaneseLongVowelKey.fromName(
            prefs.getString(KeyboardInputPreferences.JAPANESE_LONG_VOWEL_KEY, null)).lIsLongVowel
        com.kingzcheung.xime.rime.japaneseLIsLongVowel = !lLetter
        val options = buildList {
            add("cyime_mixed_input" to prefs.getBoolean(KeyboardInputPreferences.MIXED_INPUT_KEY, false))
            add("traditionalization" to traditional)
            if (scheme == InputScheme.CANGJIE) add("simplification" to !traditional)
            if (scheme == InputScheme.ZHUYIN) {
                add("zh_tw" to true) // 声调表使用台湾字形，简体输出在声调筛选后转换。
                add("zhuyin_simplified" to !traditional) // 注音也跟「繁体输出」：关时转简体。
            }
            add("_cyime_datetime_off" to !prefs.getBoolean(KeyboardInputPreferences.DATETIME_CANDIDATES_KEY, false))
            add("emoji" to prefs.getBoolean(KeyboardInputPreferences.CANDIDATE_EMOJI_KEY, true))
            add("cyime_symbol_names" to prefs.getBoolean(KeyboardInputPreferences.SYMBOL_NAMES_KEY, true))
            add("cyime_chemical_formulas" to prefs.getBoolean(KeyboardInputPreferences.CHEMICAL_FORMULAS_KEY, false))
            add("cyime_greek_letters" to prefs.getBoolean(KeyboardInputPreferences.GREEK_LETTERS_KEY, false))
            val cylmAlternative = prefs.getBoolean(KeyboardInputPreferences.CYLM_LONG_ALTERNATIVE_KEY, false)
            if (persist || cylmAlternative) add("cyime_cylm_alternative" to cylmAlternative)
            add("cyime_rare_chars" to prefs.getBoolean(KeyboardInputPreferences.RARE_CHARACTERS_KEY, false))
            // 日文汉字、韩文汉字、粤语字（11-20 从生僻字分出来），同一个 lua 按各自的选项查各自的表。
            add("cyime_japanese_kanji" to KeyboardInputPreferences.splitFromRare(prefs, KeyboardInputPreferences.JAPANESE_KANJI_KEY))
            add("cyime_korean_hanja" to KeyboardInputPreferences.splitFromRare(prefs, KeyboardInputPreferences.KOREAN_HANJA_KEY))
            add("cyime_cantonese_chars" to KeyboardInputPreferences.splitFromRare(prefs, KeyboardInputPreferences.CANTONESE_CHARACTERS_KEY))
            // 九键停一下后的数字纠错跟「拼音纠错」的开关走：按到上下左右的键跟邻键纠错，两个数字按反跟顺序纠错
            // （设置页里它要先开邻键纠错），少按一个跟漏键纠错。选项为真 = 关，没写过时都开。
            val neighbor = prefs.getBoolean("neighbor_correction", true)
            add("_cyime_digit_tap_off" to !neighbor)
            add("_cyime_digit_swap_off" to
                !(neighbor && com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.TRANSPOSITION)))
            add("_cyime_digit_omission_off" to
                !com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.OMISSION))
            // 九键打字时纠错（11-30，单独开关，默认关）：t9_pinyin 的 translator/cyime_merged_neighbor_option 读这个选项，
            // 选项为真 = 开（和上面几个反过来，没写过时是关）。关着时引擎不查纠错，和没有这个功能一样快。
            add("cyime_t9_typing_correction" to
                prefs.getBoolean(KeyboardInputPreferences.T9_TYPING_CORRECTION_KEY, false))
            // 双拼停一下后的纠错跟同样三个开关走：少打一个键跟漏键纠错，同一个键多按一下跟多键纠错，两个键打反跟顺序纠错
            // （后两个在设置页里要先开邻键纠错）。
            add("_cyime_pause_omission_off" to
                !com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.OMISSION))
            add("_cyime_pause_extra_off" to
                !(neighbor && com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.EXTRA)))
            add("_cyime_pause_swap_off" to
                !(neighbor && com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.TRANSPOSITION)))
            // 14 键打字时的邻键纠错（固定键位表，见 pinyin_14jian 的 cyime_merged_key_neighbors）跟「邻键纠错」走。
            add("_cyime_merged_neighbor_off" to !neighbor)
            add("_cyime_l_letter" to lLetter)
        }
        var changed = false
        for ((name, value) in options) {
            if (service.rimeEngine.getOption(name) != value) {
                service.rimeEngine.setOption(name, value)
                changed = true
            }
            if (persist && name in SETTING_SWITCHES && service.rimeEngine.getUserConfigBool("var/option/$name") != value) {
                service.rimeEngine.setUserConfigBool("var/option/$name", value)
            }
        }
        return changed
    }

    /** 将方案选项状态写入 librime user.yaml（var/option/<name>）。 */
    internal fun persistSchemaOption(name: String, value: Boolean) {
        if (service.editorInputPolicy.scoped && name == "ascii_mode") return
        if (RimeEngine.isInitialized()) {
            service.rimeEngine.setUserConfigBool("var/option/$name", value)
        }
    }

    /** 从 librime user.yaml 恢复方案选项（中/西、简/繁等），在切换方案后调用。 */
    internal fun restorePersistedSchemaOptions() {
        if (!RimeEngine.isInitialized()) return
        val schemaId = service.rimeEngine.getCurrentSchema()
        if (schemaId.isEmpty()) return
        val rimeAsciiBefore = service.rimeEngine.isAsciiMode()
        val defs = SchemaManager.getSchemaSwitches(service, schemaId)
        val scheme = com.kingzcheung.xime.settings.InputProfiles.describe(schemaId).scheme
        // 方案写的默认值（reset）只给导入的方案用；APK 自带的方案保持原来的行为（没切过就是关），不改内置默认。
        val useDeclaredDefault = !SchemaManager.isBundledSchema(service, schemaId)
        for (def in defs) {
            // 标点宽度不从 user.yaml 恢复：它的权威来源是用户的「全角／半角」选择，
            // 由 applyPunctuationWidth 统一回写（否则这里会把用户选择覆盖成旧值）。
            if (isPunctuationWidthSwitch(def)) continue
            // 简繁、表情也不从 user.yaml 恢复：权威来源是设置页的开关，由下面的 applyCandidateOptions 写回。
            if (def.name in SETTING_SWITCHES || def.name == "simplification" && scheme == InputScheme.CANGJIE) continue
            if (def.name == "zh_tw" && scheme == InputScheme.ZHUYIN) continue
            if (def.name.isNotEmpty()) {
                // 导入的方案用户没切过（user.yaml 里没有这一项）就按方案写的默认值（reset），不能一律当成关：
                // 导入的声笔 sbxm 写 pro_char reset: 1（单字），原来被改成 0（词组）（GitHub #105）。
                val key = "var/option/${def.name}"
                val value = if (service.rimeEngine.getUserConfigString(key) != null) service.rimeEngine.getUserConfigBool(key)
                    else useDeclaredDefault && def.reset == 1
                service.rimeEngine.setOption(def.name, value)
            } else if (def.options.isNotEmpty()) {
                val activeIndex = def.options.indexOfFirst { service.rimeEngine.getUserConfigBool("var/option/$it") }
                if (activeIndex >= 0) {
                    def.options.forEachIndexed { i, opt -> service.rimeEngine.setOption(opt, i == activeIndex) }
                }
            }
        }
        // A disabled language may still be the real Rime fallback for the virtual English mode.
        if (com.kingzcheung.xime.settings.InputLanguage.forSchema(schemaId) !in
            com.kingzcheung.xime.settings.LanguagePreferences.enabled(service)) {
            service.rimeEngine.setOption("ascii_mode", true)
            persistSchemaOption("ascii_mode", true)
        }
        service.editorInputPolicy.engineAsciiOverride()?.let { service.rimeEngine.setOption("ascii_mode", it) }
        applyPunctuationWidth(service.rimeEngine.isAsciiMode())
        // 切方案后 uiState 可能还没跟上，使用引擎刚刚切到的方案。
        applyCandidateOptions(scheme = scheme, persist = true)
        val rimeAsciiAfter = service.rimeEngine.isAsciiMode()
        if (rimeAsciiBefore != rimeAsciiAfter) {
            FileLogger.i(XimeInputMethodService.TAG, "restorePersistedSchemaOptions: ascii $rimeAsciiBefore -> $rimeAsciiAfter (ui=${service.uiState.value.isAsciiMode})")
        }
    }

    /**
     * T9 键盘切换离开时：提交右侧候选词列表首位候选词并清理 T9 和 Rime 状态。
     * 运行在 keyProcessingDispatcher 线程。
     */
    internal suspend fun commitFirstCandidateAndClearT9() {
        // 「下一项」换了高亮：先走空格那条路上屏高亮的候选，剩下的编码再按首选上屏（用户 10-27：处处跟高亮一致）。
        val snapshot = service.candidateState.value
        snapshot.modeChangeCandidateIndex(service.uiState.value.inputProfile)?.let {
            service.keyRouter.selectCandidateAsync(it, snapshot = snapshot)
        }
        service.textCommit.commitCompositionAndLiteral()
    }

    /** Late engine snapshots cannot reopen composition in a field that requires literal input. */
    private fun suppressFieldComposition(): Boolean {
        val state = service.uiState.value
        if (!service.editorInputPolicy.directInput || state.inputTarget.isInternal) return false
        service.uiState.value = state.copy(isAsciiMode = true)
        engineInput = ""
        val candidates = service.candidateState.value
        if (!candidates.isShowingRecentClipboard) service.candidateState.value = CandidateState()
        return true
    }

}

/**
 * 九键编码里还有没转成字母的数字（整串没有出整句，首选只盖住前面一段）时记一行 W 日志，
 * 只记长度和个数，不记按键和文字；同一串只记一次，最多每 2 秒一行。11-10 录屏「突然什么都输入不了」用。
 */
internal class T9DigitPreeditLog(private val now: () -> Long = { android.os.SystemClock.uptimeMillis() }) {
    private var lastAt = Long.MIN_VALUE / 2
    private var lastInput = -1

    fun note(inputLength: Int, digits: Int, candidates: Int, topSpellingLetters: Int, borrowed: Boolean) {
        val t = now()
        if (inputLength == lastInput || t - lastAt < 2_000L) return
        lastAt = t
        lastInput = inputLength
        com.kingzcheung.xime.util.FileLogger.w("T9Display", "digit preedit: input_len=$inputLength " +
            "digits_left=$digits candidates=$candidates top_spelling_letters=$topSpellingLetters borrowed=$borrowed")
    }
}
