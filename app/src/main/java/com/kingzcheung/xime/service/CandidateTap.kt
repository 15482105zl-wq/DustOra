package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate

/** Only ordinary composing rows can follow a background refinement. */
private fun CandidateState.engineRow(index: Int, global: Boolean): RimeCandidate? {
    if (!isComposing || inputText.isEmpty() || isShowingRecentClipboard || showsCalculator ||
        pendingEnglishText.isNotEmpty()) return null
    if (global) return expandedCandidates.getOrNull(index)
    if (hasPrevPage) return null
    val action = candidateActions.getOrNull(index)
    if (action != null && (action.isPluginCandidate || action.isPrivate || action.glideInput != null)) return null
    return RimeCandidate(candidates.getOrNull(index) ?: return null, candidateComments.getOrNull(index).orEmpty())
}

private inline fun IntRange.uniqueRow(target: RimeCandidate, row: (Int) -> RimeCandidate?): Int? =
    singleOrNull { i -> row(i)?.let { it.text == target.text && it.comment == target.comment } == true }

/** The rendered list was replaced before ACTION_UP or before the queued selection ran.
 * Keep deletion, pinning and other delayed actions on the stricter snapshot check. */
internal fun CandidateState.updatedTapIndex(
    current: CandidateState, index: Int, global: Boolean, refinedRevision: Long?
): Int? {
    val target = engineRow(index, global) ?: return null
    if (engineRevision == current.engineRevision) {
        return index.takeIf { stillOffers(current, index, if (global) target else null) &&
            current.engineRow(index, global) != null }
    }
    if (refinedRevision != current.engineRevision || inputText != current.inputText) return null
    val indices = if (global) current.expandedCandidates.indices else current.candidates.indices
    return indices.uniqueRow(target) { current.engineRow(it, global) }
}

/** The worker can already have a new menu while the UI still shows the old one.
 * Only inspect a bounded window on this rare path. Never drain get_commit or guess an index. */
internal inline fun CandidateState.refinedTapGlobalIndex(
    index: Int, global: Boolean, read: (offset: Int, count: Int) -> List<RimeCandidate>?
): Int? {
    val target = engineRow(index, global) ?: return null
    val oldIndex = if (global) index else candidateActions.getOrNull(index)?.engineIndex ?: index
    val offset = (oldIndex - 8).coerceAtLeast(0)
    val rows = read(offset, 16) ?: return null
    return rows.indices.uniqueRow(target) { rows[it] }?.plus(offset)
}

/**
 * 防「伸手点第一个候选瞬间被异步停顿重排偷换」（上游 0512383c7 按咱们 CandidateTap 机制手建）：
 * 若旧候选帧已在屏幕上稳定显示 >= [ShownFrame.SEEN_MS]（250 ms，眼睛已看清并瞄准），
 * 而手指落点前不足 250 ms 内刚被同一编码的异步重排替换掉，则按用户真正看见并瞄准的旧帧解析选词，
 * 由 [updatedTapIndex] 自动在重排后列表中重定位原词（找不到就作废这次点选，不换成别的词）。
 * 展开页（global）不走这条：展开列表是用户自己翻开看的，照当前版解析。
 */
internal fun resolveTappedCandidateSnapshot(
    current: CandidateState,
    shownFrame: ShownFrame,
    global: Boolean,
    nowMs: Long = android.os.SystemClock.uptimeMillis(),
): CandidateState {
    if (global) return current
    val seen = shownFrame.seenBeforeReplaced(nowMs) ?: return current
    return if (seen.isComposing && current.isComposing && seen.candidates.isNotEmpty() &&
        seen.inputText == current.inputText && seen.engineRevision != current.engineRevision
    ) seen else current
}
