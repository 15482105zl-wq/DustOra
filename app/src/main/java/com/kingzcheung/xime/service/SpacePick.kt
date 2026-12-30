package com.kingzcheung.xime.service

/** 空格要上屏的候选：哪一版的第几个，见 ImeSessionController.refineForSpace。 */
internal data class SpacePick(val state: CandidateState, val index: Int)

/**
 * 一版候选是什么时候放上候选栏的，用来判断按空格（或伸手点候选）的人有没有可能看过它。
 *
 * 看见一行新出来的字、认清、再决定按哪里，最快也要四分之一秒左右；比 [SEEN_MS] 更早按下的空格，是打完就按，
 * 不是照着候选按的。这时上屏整理后的首选，不会和「看见什么就上屏什么」冲突。
 *
 * 还记着刚被换掉的上一版：上一版已经在屏幕上稳定显示了 [SEEN_MS] 以上、人已经看清瞄准，
 * 却在手指落下前不足 [SEEN_MS] 内被同一编码的异步整理换掉时，点选按上一版解析（见
 * resolveTappedCandidateSnapshot），不让整理偷换手指底下的词。
 */
internal class ShownFrame {
    private var revision = 0L
    private var at = 0L
    private var current: CandidateState? = null
    private var previous: CandidateState? = null
    private var previousShownAt = 0L
    private var replacedAt = 0L

    @Synchronized fun onShown(state: CandidateState, now: Long) {
        if (state.engineRevision == revision && current != null) {
            // 同一版刷新（展开列表补齐等）：显示时刻不重算，上一版记录也不动。
            current = state
            return
        }
        previous = current
        previousShownAt = at
        replacedAt = now
        current = state
        revision = state.engineRevision
        at = now
    }

    /** 不知道的那一版当作还没画出来：没画出来就没人看过。 */
    @Synchronized fun wasSeen(revision: Long, pressedAt: Long): Boolean =
        revision == this.revision && pressedAt - at >= SEEN_MS

    /**
     * 刚被换掉、且换掉前已经看清的那一版：上一版显示了 [SEEN_MS] 以上，
     * 换掉到现在不足 [SEEN_MS]。不符合返回 null（照当前版解析）。
     */
    @Synchronized fun seenBeforeReplaced(now: Long): CandidateState? {
        val seen = previous ?: return null
        if (replacedAt - previousShownAt < SEEN_MS) return null
        if (now - replacedAt !in 0 until SEEN_MS) return null
        return seen
    }

    companion object { const val SEEN_MS = 250L }
}

/**
 * 候选点选的落指捕获：手指落下（down）那一刻就定下按哪一版解析，抬手（up）时照捕获的版选，
 * 不在抬手时重新判定。以前抬手才判定：看清的首选刚被整理顶替、手指在 250 ms 内落下，
 * 按住稍久（长按、犹豫）抬手时窗口已过，就按顶替后的新版选了手指底下换掉的词。
 * 捕获不设过期：按住多久都按落指时看见的那版；只认同一个位置、同一个编码，
 * 编码变了（另一只手又打了字）或位置对不上就作废，照抬手时的当前版解析。
 */
internal class CandidatePressCapture {
    private var index = -1
    private var snapshot: CandidateState? = null

    @Synchronized fun onDown(index: Int, snapshot: CandidateState) {
        this.index = index
        this.snapshot = snapshot
    }

    /** 手势没选成（滑走、长按、取消、抬手在外面）：清掉捕获，免得下一次没落指的选词误用旧快照。 */
    @Synchronized fun clear() {
        snapshot = null
        index = -1
    }

    /** 取走捕获（取一次就清）：位置、编码都对得上才返回捕获的那版，否则 null。 */
    @Synchronized fun take(index: Int, current: CandidateState): CandidateState? {
        val captured = snapshot
        val capturedIndex = this.index
        snapshot = null
        this.index = -1
        return captured?.takeIf { index == capturedIndex && it.inputText == current.inputText }
    }
}
