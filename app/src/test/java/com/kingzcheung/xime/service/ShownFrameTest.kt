package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShownFrameTest {
    private fun frame(revision: Long, vararg candidates: String) = CandidateState(
        candidates = candidates.toList(), candidateComments = candidates.map { "ni" },
        inputText = "ni", isComposing = true, engineRevision = revision,
    )

    /** 打完马上按空格：候选刚换上，来不及看，上屏整理后的首选。 */
    @Test fun aSpaceRightAfterTheLastLetterDidNotReadTheCandidates() {
        val shown = ShownFrame()
        shown.onShown(frame(7L, "你"), 1_000L)
        assertFalse(shown.wasSeen(7L, 1_060L))
        assertFalse(shown.wasSeen(7L, 1_249L))
    }

    /** 看清了才按：上屏看见的那个。 */
    @Test fun aLaterSpaceCommitsWhatWasOnScreen() {
        val shown = ShownFrame()
        shown.onShown(frame(7L, "你"), 1_000L)
        assertTrue(shown.wasSeen(7L, 1_250L))
        assertTrue(shown.wasSeen(7L, 9_000L))
    }

    /** 又打了字母，时间从新的一版算起；还没画出来的那一版没人看过。 */
    @Test fun everyNewListStartsOver() {
        val shown = ShownFrame()
        shown.onShown(frame(7L, "你"), 1_000L)
        shown.onShown(frame(8L, "泥"), 1_500L)
        assertFalse(shown.wasSeen(8L, 1_600L))
        assertFalse(shown.wasSeen(9L, 5_000L))
        assertFalse(ShownFrame().wasSeen(3L, 5_000L))
    }

    /** 看清的首选刚被整理顶替、手指已经伸过去了：点选按看清的那一版解析。 */
    @Test fun tapRightAfterASeenFrameWasReplacedResolvesAgainstTheSeenFrame() {
        val shown = ShownFrame()
        val seen = frame(7L, "你", "泥")
        val refined = frame(8L, "泥", "你")
        shown.onShown(seen, 1_000L)
        shown.onShown(refined, 2_000L)
        assertEquals(seen, shown.seenBeforeReplaced(2_100L))
        assertEquals(seen, resolveTappedCandidateSnapshot(refined, shown, global = false, nowMs = 2_100L))
        // 顶替后已经看清新版了：照新版解析。
        assertNull(shown.seenBeforeReplaced(2_250L))
        assertEquals(refined, resolveTappedCandidateSnapshot(refined, shown, global = false, nowMs = 2_250L))
        // 展开页不走这条。
        assertEquals(refined, resolveTappedCandidateSnapshot(refined, shown, global = true, nowMs = 2_100L))
    }

    /** 上一版还没看清就被换掉（打字途中）：不保护，照当前版解析。 */
    @Test fun tapAfterAnUnseenFrameWasReplacedUsesTheCurrentFrame() {
        val shown = ShownFrame()
        shown.onShown(frame(7L, "你"), 1_000L)
        val refined = frame(8L, "泥")
        shown.onShown(refined, 1_100L)
        assertNull(shown.seenBeforeReplaced(1_150L))
        assertEquals(refined, resolveTappedCandidateSnapshot(refined, shown, global = false, nowMs = 1_150L))
        // 编码已经变了（又打了字母）：上一版不算同一编码的顶替。
        val nextKeys = refined.copy(inputText = "nin", engineRevision = 9L)
        shown.onShown(frame(7L, "你"), 2_000L)
        shown.onShown(nextKeys, 3_000L)
        assertEquals(nextKeys, resolveTappedCandidateSnapshot(nextKeys, shown, global = false, nowMs = 3_100L))
    }
}
