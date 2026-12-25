package com.kingzcheung.xime.speech

import java.util.Locale

/**
 * 过滤旁人声音「测一测（实验）」的段数据：[SpeakerFilterGate] 判定到哪一步，
 * 就把同一份数字经回调报出来，面板只显示、不另做判定。
 * 只含数字（相似度、电平差、判定、认人结果），不含音频、不含文字。
 *
 * 计数口径按这段音频最后的下场算：判定先报一次（被判拦的第一段先扣住，
 * 显示「拦下」），下场变了再按同一个 [SpeakerFilterSegmentEvent.index] 报一次
 * 覆盖——扣住段被下一段放行证实是旁人，静音下送，仍是「拦下」；连续两段
 * 被拒自恢复、判定超时/失败直通时，扣住段与等判定段原样放行，改记「直通」。
 * 认人期音频原样先行、还没分段判定，不计段；认人失败直接直通时总段可以是 0，
 * 原因在汇总里写明。直通之后不再分段判定，也不再报段。
 */

/** 一段最后（或暂时）的下场：放行 / 拦下 / 直通。 */
internal enum class SpeakerFilterDecision { PASS, BLOCK, BYPASS }

/**
 * 一段判定数字。[similarity] 为 null 表示没走声纹、只按电平判的
 * （pass_level_fast / block_level_fast）或等判定中途直通。
 * [levelGapDb] = 本人电平 − 这段电平：正数 = 这段比本人低（离手机更远），
 * 负数 = 这段比本人高。[code] 是日志里的 decision 原词，方便对日志。
 */
internal data class SpeakerFilterSegmentEvent(
    val index: Int,
    val similarity: Float?,
    val levelGapDb: Float,
    val decision: SpeakerFilterDecision,
    val code: String,
)

/**
 * 认人进度：每次查可信度报一次（[enrollWaitedMs] 是可信度不够多等了多久，
 * [enrollGapDb] 是最响窗口比中位电平高多少 dB），认到本人报一次，
 * 本次直通（[failReason] 非空）报一次。认到本人之后直通时 [recognized] 仍为 true。
 */
internal data class SpeakerFilterStatusEvent(
    val recognized: Boolean,
    val enrollWaitedMs: Long,
    val enrollGapDb: Float?,
    val failReason: String?,
)

/** 一次按住结束的汇总（与日志 speaker_filter_summary 同一份计数）。 */
internal data class SpeakerFilterSummary(
    val recognized: Boolean,
    val passed: Int,
    val blocked: Int,
    val blockedSelfSuspect: Int,
    /** none = 没失败；too_short / untrusted_enroll / embed_timeout 等见 [speakerFilterFailReasonText]。 */
    val failReason: String,
)

/** 面板状态：段按 index 覆盖更新，汇总计数从段下场现算，空状态全零不崩。 */
internal data class SpeakerFilterProbeState(
    val segments: List<SpeakerFilterSegmentEvent> = emptyList(),
    val recognized: Boolean = false,
    val enrollWaitedMs: Long = 0L,
    val enrollGapDb: Float? = null,
    val failReason: String? = null,
    /** 本次已直通（之后不再判定）；说话太短结束不算直通。 */
    val bypassed: Boolean = false,
    val finished: Boolean = false,
    val blockedSelfSuspect: Int = 0,
) {
    val total: Int get() = segments.size
    val passed: Int get() = segments.count { it.decision == SpeakerFilterDecision.PASS }
    val blocked: Int get() = segments.count { it.decision == SpeakerFilterDecision.BLOCK }
    val bypassedSegments: Int get() = segments.count { it.decision == SpeakerFilterDecision.BYPASS }

    fun applySegment(event: SpeakerFilterSegmentEvent): SpeakerFilterProbeState {
        val next = segments.filterNot { it.index == event.index } + event
        return copy(segments = next.sortedBy { it.index })
    }

    fun applyStatus(event: SpeakerFilterStatusEvent): SpeakerFilterProbeState = copy(
        recognized = recognized || event.recognized,
        enrollWaitedMs = event.enrollWaitedMs,
        enrollGapDb = event.enrollGapDb ?: enrollGapDb,
        failReason = event.failReason ?: failReason,
        bypassed = bypassed || event.failReason != null,
    )

    fun applyFinished(summary: SpeakerFilterSummary): SpeakerFilterProbeState = copy(
        recognized = summary.recognized,
        failReason = summary.failReason.takeIf { it != "none" } ?: failReason,
        finished = true,
        blockedSelfSuspect = summary.blockedSelfSuspect,
    )
}

/** 一段的下场说白话：「直通」是行话，普通用户看不懂，写明是没判断出来直接放过去。 */
internal fun speakerFilterDecisionText(decision: SpeakerFilterDecision): String = when (decision) {
    SpeakerFilterDecision.PASS -> "通过了"
    SpeakerFilterDecision.BLOCK -> "拦下了"
    SpeakerFilterDecision.BYPASS -> "没判断出来，直接放过去了"
}

/** 失败原因说人话；认不出的原词原样给，方便对日志。 */
internal fun speakerFilterFailReasonText(reason: String?): String = when (reason) {
    null, "none" -> "无"
    "too_short" -> "说话太短，还没认到人就松手了"
    "untrusted_enroll" -> "分不出离手机最近的人（可能只有电影声或多人同时说话）"
    "embed_timeout" -> "声纹判定超时"
    "embed_failed" -> "声纹提取失败"
    "model_load_failed" -> "声纹模型加载失败"
    "model_missing" -> "声纹模型没下载"
    "consecutive_rejects" -> "连续两段没认出本人，可能认错了人"
    "disabled_by_user" -> "本次已手动关闭过滤"
    else -> reason
}

/**
 * 详细数据里一段一行，也说白话（2.0.42）：相似度写成「像你的声音百分之几」，
 * 电平差写成音量比你高还是低多少。没比声音的是只看音量就判了的段。
 */
internal fun speakerFilterSegmentLine(event: SpeakerFilterSegmentEvent): String {
    val voice = event.similarity?.let { "像你的声音 ${Math.round(it * 100)}%" } ?: "没比声音，只看了音量"
    val gap = event.levelGapDb
    val volume = when {
        gap >= 0.05f -> "音量比你低 ${String.format(Locale.US, "%.1f", gap)} 分贝"
        gap <= -0.05f -> "音量比你高 ${String.format(Locale.US, "%.1f", -gap)} 分贝"
        else -> "音量和你差不多"
    }
    return "第 ${event.index + 1} 段：$voice，$volume，${speakerFilterDecisionText(event.decision)}"
}

/** 松手汇总一句话：总段、通过、拦下、没判断出来直接放过去，四样都写全、说白话。 */
internal fun speakerFilterSummaryLine(state: SpeakerFilterProbeState): String =
    "一共测了 ${state.total} 段：通过 ${state.passed} 段，拦下 ${state.blocked} 段，" +
        "没判断出来直接放过去 ${state.bypassedSegments} 段"

/**
 * 面板顶部状态行：认人是否成功、已等多久。[heldMs] 是按住时长（面板计时），
 * 认人可信度多等的毫秒在状态事件里，等待时一并写明。
 */
internal fun speakerFilterProbeStatusText(
    state: SpeakerFilterProbeState,
    heldMs: Long,
    recording: Boolean,
): String {
    val held = String.format(Locale.US, "%.1f", heldMs / 1000.0)
    return when {
        state.bypassed -> "没判断出来，后面的声音直接放过去了：${speakerFilterFailReasonText(state.failReason)}（按住 $held 秒）"
        state.recognized -> "已认到本人（按住 $held 秒）"
        state.finished -> "没认到人：${speakerFilterFailReasonText(state.failReason)}（按住 $held 秒）"
        recording -> {
            val gap = state.enrollGapDb?.let { String.format(Locale.US, "，最响处比周围高 %.1f dB", it) } ?: ""
            "认人中，已等 $held 秒$gap"
        }
        else -> "还没开始，按住下面按钮说话"
    }
}

/**
 * 面板默认白话结果（普通用户不用看详细数字）：总段、通过、拦下、没判断出来
 * 直接放过去都写全（2.0.42，原来直通段没提、被拦还写的是拿不准的段数，
 * 对不上账）。拿不准是不是你自己的段单独一句，不混进拦下数里。
 * 认不到人明确写原因和怎么办，不留空白。最多两行，面板状态区高度不变。
 */
internal fun speakerFilterProbePlainLines(state: SpeakerFilterProbeState): List<String> {
    if (state.finished && !state.recognized) {
        return listOf("没听到你的声音，声音太小或太远，试着离手机近一点，或关掉近场降噪")
    }
    val lines = mutableListOf(
        "一共测了 ${state.total} 段：通过 ${state.passed} 段，拦下 ${state.blocked} 段")
    val notes = mutableListOf<String>()
    if (state.bypassedSegments > 0) notes.add("没判断出来、直接放过去 ${state.bypassedSegments} 段")
    if (state.blockedSelfSuspect > 0) notes.add("有 ${state.blockedSelfSuspect} 段拿不准是不是你自己")
    if (notes.isNotEmpty()) lines.add(notes.joinToString("；"))
    return lines
}
