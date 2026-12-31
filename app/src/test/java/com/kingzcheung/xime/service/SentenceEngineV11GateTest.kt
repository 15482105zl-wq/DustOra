package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.T9InputController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

/** 2.0.64 新整句引擎（v11）接线的门控：开关关时与 2.0.63 一致，开时停顿整理超时不回填、空格照常。 */
class SentenceEngineV11GateTest {

    /** 停顿整理算超过 300 ms：结果丢弃不回填；300 ms 以内照常回填。 */
    @Test fun slowPauseRefinementIsNotBackfilled() {
        assertTrue(shouldBackfillRefinement(sentenceEngineV11 = true, forSpace = false, elapsedMs = 0L))
        assertTrue(shouldBackfillRefinement(sentenceEngineV11 = true, forSpace = false, elapsedMs = 300L))
        assertFalse(shouldBackfillRefinement(sentenceEngineV11 = true, forSpace = false, elapsedMs = 301L))
        assertFalse(shouldBackfillRefinement(sentenceEngineV11 = true, forSpace = false, elapsedMs = 5_000L))
    }

    /** 空格等着上屏的整理（awaited）不受回填门限制，算多久都照常用。 */
    @Test fun spaceRefinementAlwaysBackfills() {
        assertTrue(shouldBackfillRefinement(sentenceEngineV11 = true, forSpace = true, elapsedMs = 301L))
        assertTrue(shouldBackfillRefinement(sentenceEngineV11 = true, forSpace = true, elapsedMs = 5_000L))
    }

    /** 开关关时没有回填门：多慢都照旧回填，和 2.0.63 一样。 */
    @Test fun switchOffKeepsOldBackfill() {
        assertTrue(shouldBackfillRefinement(sentenceEngineV11 = false, forSpace = false, elapsedMs = 5_000L))
        assertTrue(shouldBackfillRefinement(sentenceEngineV11 = false, forSpace = true, elapsedMs = 5_000L))
    }

    /** 分流：v11 开且三个字母以下只按前文重挑；其余（包括开关关）一律旧的查漏键、打反。 */
    @Test fun refineRouteSplitsWordsOnly() {
        assertEquals(RefineRoute.WORDS_ONLY, refineRoute(sentenceEngineV11 = true, wordsOnly = true))
        assertEquals(RefineRoute.OMISSION, refineRoute(sentenceEngineV11 = true, wordsOnly = false))
        assertEquals(RefineRoute.OMISSION, refineRoute(sentenceEngineV11 = false, wordsOnly = true))
        assertEquals(RefineRoute.OMISSION, refineRoute(sentenceEngineV11 = false, wordsOnly = false))
    }

    /** 收多长的编码：开关关时 4..80（旧路），开时 1..80，1..3 个字母也能停顿整理。 */
    @Test fun pauseLengthRangeFollowsSwitch() {
        assertFalse(pauseRefineLengthAllowed(sentenceEngineV11 = false, length = 3))
        assertTrue(pauseRefineLengthAllowed(sentenceEngineV11 = false, length = 4))
        assertTrue(pauseRefineLengthAllowed(sentenceEngineV11 = false, length = 80))
        assertFalse(pauseRefineLengthAllowed(sentenceEngineV11 = false, length = 81))
        assertTrue(pauseRefineLengthAllowed(sentenceEngineV11 = true, length = 1))
        assertTrue(pauseRefineLengthAllowed(sentenceEngineV11 = true, length = 3))
        assertTrue(pauseRefineLengthAllowed(sentenceEngineV11 = true, length = 80))
        assertFalse(pauseRefineLengthAllowed(sentenceEngineV11 = true, length = 0))
        assertFalse(pauseRefineLengthAllowed(sentenceEngineV11 = true, length = 81))
    }

    /** 九键整句打分轮询：v11 开时约 300 ms 封顶；关时原样 100 ms 问一次、问满 40 次。 */
    @Test fun t9PollDeadlineFollowsSwitch() {
        val start = 10_000L
        assertFalse(T9InputController.refinementPollExpired(true, start, start + 299L, attempt = 2))
        assertTrue(T9InputController.refinementPollExpired(true, start, start + 300L, attempt = 2))
        assertTrue(T9InputController.refinementPollExpired(true, start, start + 4_000L, attempt = 2))
        assertFalse(T9InputController.refinementPollExpired(false, start, start + 4_000L, attempt = 39))
        assertTrue(T9InputController.refinementPollExpired(false, start, start + 100L, attempt = 40))
    }

    /** 软键盘所有键都通知让路：空格、标点 commit=true（值得多等），字母、退格、数字、功能键 commit=false。 */
    @Test fun softKeyWaitingCommitCoversAllKeys() {
        assertTrue(softKeyWaitingCommit("space"))
        for (key in listOf(",", ".", ";", "'", "/", "-", "=", "，", "。", "？", "！", "、")) {
            assertTrue("标点 $key 应 commit=true", softKeyWaitingCommit(key))
        }
        for (key in listOf("a", "z", "Q", "2", "9", "delete", "clear", "enter", "toolbar", "mode_change", "abc")) {
            assertFalse("$key 应 commit=false（按下即取消旧计算）", softKeyWaitingCommit(key))
        }
    }

    /** 300 ms 回填门量排队到算完的总时长：排队 400 ms、纯计算 50 ms，照样过期丢弃。 */
    @Test fun backfillGateCountsQueueingTime() {
        val queuedAt = 1_000L
        val finishedAt = queuedAt + 400L + 50L
        assertEquals(450L, refinementElapsedMs(queuedAt, finishedAt))
        assertFalse(shouldBackfillRefinement(
            sentenceEngineV11 = true, forSpace = false,
            elapsedMs = refinementElapsedMs(queuedAt, finishedAt)))
        assertTrue(shouldBackfillRefinement(
            sentenceEngineV11 = true, forSpace = false,
            elapsedMs = refinementElapsedMs(queuedAt, queuedAt + 300L)))
        assertEquals(0L, refinementElapsedMs(2_000L, 1_000L))
    }

    /** 九键 poll 应用前复查：排轮询时没过期、应用时已过截止的结果丢弃；开关关时照旧按次数。 */
    @Test fun t9PollApplyRechecksDeadline() {
        val start = 10_000L
        assertTrue(T9InputController.refinementPollApplyAllowed(true, start, start + 299L, attempt = 1))
        assertFalse(T9InputController.refinementPollApplyAllowed(true, start, start + 300L, attempt = 1))
        assertFalse(T9InputController.refinementPollApplyAllowed(true, start, start + 5_000L, attempt = 1))
        assertTrue(T9InputController.refinementPollApplyAllowed(false, start, start + 5_000L, attempt = 39))
        assertFalse(T9InputController.refinementPollApplyAllowed(false, start, start + 100L, attempt = 40))
    }

    /**
     * 镜像同步在 scheduleOmission 早退之前：ascii（九键同理走早退）帧也同步，
     * 开关开镜像置 true、关掉清回 false，九键轮询封顶才生效。
     */
    @Test fun mirrorSyncsBeforeScheduleOmissionEarlyReturn() {
        var enabled = true
        val prefs = mock<android.content.SharedPreferences> {
            on { getBoolean(any(), any()) } doAnswer { enabled }
        }
        val candidateState = androidx.compose.runtime.mutableStateOf(
            CandidateState(candidates = listOf("你"), inputText = "ni", isComposing = true, engineRevision = 7L))
        val service = mock<XimeInputMethodService> {
            on { this.candidateState } doReturn candidateState
            on { uiState } doReturn androidx.compose.runtime.mutableStateOf(InputUIState())
            on { getSharedPreferences(any(), any()) } doReturn prefs
        }
        var mirror = false
        val controller = ImeSessionController(service, writeSentenceEngineV11Mirror = { mirror = it })
        controller.scheduleOmission(ascii = true, nowMs = 1_000L)
        assertTrue("早退路径也要把镜像同步成 true", mirror)
        enabled = false
        candidateState.value = candidateState.value.copy(engineRevision = 8L)
        controller.scheduleOmission(ascii = true, nowMs = 2_000L)
        assertFalse("开关关掉镜像清回 false", mirror)
    }
}
