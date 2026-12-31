package com.kingzcheung.xime.association

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.0.62 联想个人学习调强：权重补满（底表 0.75 + 个人 0.25）、置信 8→3.5、
 * 个人习惯 60 天半衰期衰减（存储带 lastSeen，旧数据迁移补记时间不丢次数）。
 * 数值依据见工作区 eval/ 回放评测。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PersonalLearningDecayTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val file get() = File(app.filesDir, "user_ngram_cache.json")
    private val day = 86_400_000L
    private val t0 = 1_767_225_600_000L

    @Before fun clean() { file.delete() }

    @Test fun fusionWeightsSumToOneAndConfidenceIsLower() {
        assertEquals(1.0f, NgramFusionEngine.BASE_WEIGHT + NgramFusionEngine.USER_WEIGHT, 1e-6f)
        assertEquals(0.25f, NgramFusionEngine.USER_WEIGHT, 1e-6f)
        assertEquals(3.5f, NgramFusionEngine.USER_CONFIDENCE_EVENTS, 1e-6f)
        // 领域词对平滑不跟个人置信走。
        assertEquals(8f, DomainContinuations.DOMAIN_CONFIDENCE_EVENTS, 1e-6f)
    }

    @Test fun effectiveCountHalvesEverySixtyDays() {
        assertEquals(8.0, PersonalLearningData.effectiveCount(8, t0, t0), 1e-9)
        assertEquals(4.0, PersonalLearningData.effectiveCount(8, t0, t0 + 60 * day), 1e-9)
        assertEquals(2.0, PersonalLearningData.effectiveCount(8, t0, t0 + 120 * day), 1e-9)
        // 没记时间（旧数据）或时钟回拨：不衰减，不能把习惯算没。
        assertEquals(8.0, PersonalLearningData.effectiveCount(8, 0L, t0 + 365 * day), 1e-9)
        assertEquals(8.0, PersonalLearningData.effectiveCount(8, t0, t0 - day), 1e-9)
    }

    @Test fun timestampsRoundTripAndOldFilesStillDecode() {
        val data = PersonalLearningData(
            bigrams = listOf(LearnedSequence(listOf("明", "天"), 3, t0)),
            phrases = listOf(PersonalContinuation("明天", "开会", 2, t0 + day)),
        )
        assertEquals(data, PersonalLearningData.decode(data.encode()))
        assertEquals(data, PersonalLearningData.decode(data.encodeForEditing()))
        // 旧版文件没有 lastSeen：照常读入，时间为 0（等首次读入补记）。
        val old = """{"format":"cyime-personal-learning","version":1,
            "bigrams":[{"tokens":["明","天"],"count":3}],"trigrams":[],"recentInputs":[],
            "phrases":[{"context":"明天","text":"开会","count":2}]}"""
        val decoded = PersonalLearningData.decode(old)
        assertEquals(3, decoded.bigrams.single().count)
        assertEquals(0L, decoded.bigrams.single().lastSeenMs)
        assertEquals(2, decoded.phrases.single().count)
        // 坏时间戳整份拒绝，不静默当 0。
        assertThrows(IllegalArgumentException::class.java) {
            PersonalLearningData.decode(old.replace("\"count\":3", "\"count\":3,\"lastSeen\":-1"))
        }
    }

    @Test fun stampedMissingKeepsCountsAndOnlyStampsUntimedRows() {
        val data = PersonalLearningData(
            bigrams = listOf(LearnedSequence(listOf("明", "天"), 3), LearnedSequence(listOf("天", "开"), 2, t0)),
            phrases = listOf(PersonalContinuation("明天", "开会", 2)),
            continuations = listOf(PersonalContinuation("我想", "看看", 5)),
        )
        val stamped = data.stampedMissing(t0 + day)
        assertEquals(listOf(3, 2), stamped.bigrams.map { it.count })
        assertEquals(t0 + day, stamped.bigrams[0].lastSeenMs)
        assertEquals(t0, stamped.bigrams[1].lastSeenMs)
        assertEquals(t0 + day, stamped.phrases.single().lastSeenMs)
        // 导入语料方案不衰减、不补记。
        assertEquals(0L, stamped.continuations.single().lastSeenMs)
        assertSame(stamped, stamped.stampedMissing(t0 + 2 * day))
    }

    @Test fun mergeKeepsWinningTimestampAndReimportDoesNotRefreshIt() {
        val local = PersonalLearningData(phrases = listOf(PersonalContinuation("明天", "开会", 4, t0)))
        val sameFileAgain = PersonalLearningData(phrases = listOf(PersonalContinuation("明天", "开会", 4, 0L)))
        assertEquals(t0, local.mergedWith(sameFileAgain).phrases.single().lastSeenMs)
        val bigger = PersonalLearningData(phrases = listOf(PersonalContinuation("明天", "开会", 9, t0 + day)))
        val merged = local.mergedWith(bigger).phrases.single()
        assertEquals(9, merged.count)
        assertEquals(t0 + day, merged.lastSeenMs)
    }

    @Test fun phraseTableDecaysOldHabitBelowNewOne() {
        val table = TypedPhraseTable()
        table.record("明天", "开会", count = 6, lastSeenMs = t0)
        table.record("明天", "出差", count = 3, lastSeenMs = t0 + 180 * day)
        val fresh = table.predict("明天", nowMs = t0)
        assertEquals("开会", fresh.words.first().first)
        val later = table.predict("明天", nowMs = t0 + 180 * day)
        // 旧习惯 6 次衰减到 0.75，新习惯 3 次：新习惯占比与置信都占优。
        assertEquals("出差", later.words.first().first)
        assertEquals(3.75, later.observations, 1e-9)
        assertEquals("明天", table.entries().single { it.text == "开会" }.context)
        assertEquals(t0, table.entries().single { it.text == "开会" }.lastSeenMs)
    }

    /** 刚打满 2 次的长搭配：毫秒级衰减把有效次数压到 2 以下，也不能被短搭配挤掉（CI 2.0.62 实测）。 */
    @Test fun freshTwiceLongerContextStillSeparatesHabits() {
        val table = TypedPhraseTable()
        table.record("明天", "开会", count = 8, lastSeenMs = t0)
        table.record("学校明天", "放假", count = 2, lastSeenMs = t0)
        val prediction = table.predict("我们学校明天", nowMs = t0 + 60_000L)
        assertEquals("放假", prediction.words.first().first)
        assertEquals(2.0, prediction.observations, 1e-3)
        // 一天后有效次数约 1.977，衰减判定照常：长搭配退为兜底，短搭配占优。
        assertEquals("开会", table.predict("我们学校明天", nowMs = t0 + day).words.first().first)
        // likelySecond 的「至少两次」同理。
        val trie = NgramTrie()
        trie.insert(listOf("智", "能", "联"), count = 8, lastSeenMs = t0)
        trie.insert(listOf("能", "联", "想"), count = 2, lastSeenMs = t0)
        assertEquals("想", trie.likelySecond("智能", "联", t0 + 60_000L)?.first)
    }

    @Test fun trieSharesAndObservationsDecay() {
        val trie = NgramTrie()
        trie.insert(listOf("天", "开"), count = 6, lastSeenMs = t0)
        trie.insert(listOf("天", "气"), count = 3, lastSeenMs = t0 + 180 * day)
        val later = trie.next(listOf("天"), t0 + 180 * day).toMap()
        assertTrue(later.getValue("气") > later.getValue("开"))
        assertEquals(3.75, trie.observations(listOf("天"), t0 + 180 * day), 1e-9)
        assertEquals(t0, trie.getAllEntries().single { it.tokens == listOf("天", "开") }.lastSeenMs)
    }

    @Test fun legacyFileIsStampedOnLoadAndPersisted() = runBlocking<Unit> {
        val legacy = PersonalLearningData(
            bigrams = listOf(LearnedSequence(listOf("明", "天"), 3)),
            phrases = listOf(PersonalContinuation("明天", "开会", 2)),
        )
        file.writeText(legacy.encode())
        var now = t0
        val cache = UserNgramCache(app) { now }.apply { saveDelayMs = 600_000L }
        cache.initialize()
        // 次数不丢，时间补记为读入当刻，且已落盘（下次启动不会重新补记、永远不衰减）。
        assertEquals(3, cache.snapshot().bigrams.single().count)
        assertEquals(t0, cache.snapshot().bigrams.single().lastSeenMs)
        assertEquals(t0, cache.snapshot().phrases.single().lastSeenMs)
        assertTrue(file.readText().contains("\"lastSeen\":$t0"))
        now = t0 + 180 * day
        val reopened = UserNgramCache(app) { now }.apply { saveDelayMs = 600_000L }
        reopened.initialize()
        assertEquals(t0, reopened.snapshot().bigrams.single().lastSeenMs)
        // 180 天后有效观测衰减到八分之一。
        assertEquals(2.0 / 8, reopened.phraseCandidates("明天").observations, 1e-9)
    }

    /** 单次全融合联想 p95 须 ≤10ms（Robolectric/JVM 口径，非真机；回放脚本 Python 复刻 p95 约 0.36ms）。 */
    @Test fun singleFusionP95WithinTenMillis() = runBlocking<Unit> {
        val cache = UserNgramCache(app).apply { saveDelayMs = 600_000L }
        val engine = NgramFusionEngine(app, cache)
        assertTrue(engine.initialize())
        repeat(4) {
            cache.recordInput("明天")
            cache.recordInput("开会", preceding = "明天", previousCommit = "明天")
        }
        val contexts = listOf("一", "我", "你", "今天", "不好", "明天", "我们明天", "晚上回家")
        repeat(50) { for (ctx in contexts) engine.fuseCandidates(ctx, afterWholeWord = ctx.length >= 2) }
        val samples = ArrayList<Long>()
        repeat(100) {
            for (ctx in contexts) {
                val start = System.nanoTime()
                engine.fuseCandidates(ctx, afterWholeWord = ctx.length >= 2)
                samples += System.nanoTime() - start
            }
        }
        samples.sort()
        val p95Ms = samples[(samples.size * 0.95).toInt()] / 1_000_000.0
        println("fuseCandidates p95=${p95Ms}ms n=${samples.size}")
        assertTrue("p95=${p95Ms}ms", p95Ms <= 10.0)
    }

    @Test fun typedHabitStampsNowAndFadesWithClock() = runBlocking<Unit> {
        var now = t0
        val cache = UserNgramCache(app) { now }.apply { saveDelayMs = 600_000L }
        cache.initialize()
        repeat(4) {
            cache.recordInput("明天")
            cache.recordInput("开会", preceding = "明天", previousCommit = "明天")
        }
        assertEquals(t0, cache.snapshot().phrases.single().lastSeenMs)
        assertEquals(4.0, cache.phraseCandidates("明天").observations, 1e-9)
        now = t0 + 60 * day
        assertEquals(2.0, cache.phraseCandidates("明天").observations, 1e-9)
        assertEquals(2.0, cache.observationCount("明天"), 1e-9)
    }
}
