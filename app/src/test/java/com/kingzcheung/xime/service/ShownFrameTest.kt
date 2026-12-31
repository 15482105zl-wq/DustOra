package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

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

    /** 落指定版、长按不过期：顶替后 100 ms 落指，按住 5 秒抬手，仍按看清的那一版。 */
    @Test fun pressDownCaptureDoesNotExpireWhileHolding() {
        val shown = ShownFrame()
        val seen = frame(7L, "你", "泥")
        val refined = frame(8L, "泥", "你")
        shown.onShown(seen, 1_000L)
        shown.onShown(refined, 2_000L)
        val capture = CandidatePressCapture()
        // 落指在顶替后 100 ms：捕获看清的那版。
        capture.onDown(0, resolveTappedCandidateSnapshot(refined, shown, global = false, nowMs = 2_100L))
        // 抬手在 5 秒后：窗口早过，捕获照样有效（以前抬手判定会按新版选「泥」）。
        assertEquals(seen, capture.take(0, refined))
        // 取一次就清；位置对不上、编码变了都作废。
        assertNull(capture.take(0, refined))
        capture.onDown(0, seen)
        assertNull(capture.take(1, refined))
        capture.onDown(0, seen)
        assertNull(capture.take(0, refined.copy(inputText = "nin")))
        // 落指在顶替之前：捕获落指时看见的当前版，整理在按住期间换掉也不影响。
        val before = CandidatePressCapture()
        before.onDown(0, seen)
        assertEquals(seen, before.take(0, refined))
    }

    /**
     * 集成：26 键停顿整理后新帧喂进保护帧。
     * 整理完 launchOmission 把 omissionRevision 设成旧版+1，新帧进来时 scheduleOmission
     * 以前在喂 shownFrame 之前就早退，上一版和替换时刻全丢，点击保护断在这条路上。
     */
    @Test fun refinedFrameAfterPauseIsFedToShownFrame() {
        val seen = frame(7L, "你", "泥").copy(inputText = "nihao")
        val refined = frame(8L, "泥", "你").copy(inputText = "nihao")
        val candidateState = androidx.compose.runtime.mutableStateOf(seen)
        // scheduleOmission 每帧先同步 v11 镜像（早退之前），mock 服务要给 prefs，镜像写入注入假的。
        val prefs = mock<android.content.SharedPreferences> {
            on { getBoolean(any(), any()) } doReturn false
        }
        val service = org.mockito.kotlin.mock<XimeInputMethodService> {
            on { this.candidateState } doReturn candidateState
            on { uiState } doReturn androidx.compose.runtime.mutableStateOf(InputUIState())
            on { getSharedPreferences(any(), any()) } doReturn prefs
        }
        val controller = ImeSessionController(service, writeSentenceEngineV11Mirror = {})
        // 注入确定时刻：保护窗口只有 250 ms，靠 Thread.sleep + 真实时钟在 CI 上偶发超窗。
        controller.scheduleOmission(ascii = true, nowMs = 1_000L)
        // 看清首选（显示 >=250 ms）后停顿整理完成：omissionRevision = 旧版+1，新帧发布。
        ImeSessionController::class.java.getDeclaredField("omissionRevision")
            .apply { isAccessible = true }.setLong(controller, 8L)
        candidateState.value = refined
        controller.scheduleOmission(ascii = true, nowMs = 1_400L)
        // 刚顶替就伸手点：按看清的那一版解析。
        assertEquals(seen, controller.candidateSnapshotAtPress(global = false, index = 0, current = refined,
            nowMs = 1_500L))
        // 落指捕获后长按：捕获的是看清的那版，抬手取捕获不过期。
        controller.onCandidatePressDown(0, current = refined, nowMs = 1_500L)
        assertEquals(seen, controller.candidateSnapshotAtPress(global = false, index = 0, current = refined,
            nowMs = 61_500L))
    }

    /** 落指后手势没选成清掉捕获：下一次没落指的选词不误用旧快照。 */
    @Test fun cancelledPressCaptureIsCleared() {
        val seen = frame(7L, "你", "泥")
        val refined = frame(8L, "泥", "你")
        val capture = CandidatePressCapture()
        capture.onDown(0, seen)
        capture.clear()
        assertNull(capture.take(0, refined))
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
