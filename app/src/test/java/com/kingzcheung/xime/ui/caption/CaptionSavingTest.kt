package com.kingzcheung.xime.ui.caption

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionSavingTest {
    @Test fun `a line calling any of the holder's names buzzes, other lines do not`() {
        val names = "老王 王叔，爷爷"
        assertTrue(callsName("老王，过来吃饭了", names))
        assertTrue(callsName("爷爷你看这个", names))
        assertTrue(callsName("王叔在家吗？", names))
        assertFalse(callsName("今天天气不错", names))
        assertFalse(callsName("今天天气不错", " ,，"))
        assertTrue(callsName("Hi Tom, are you there", "tom"))
    }

    @Test fun `a transcript line is speaker, clock and words`() {
        val line = transcriptLine(null, 0L, "你好")
        assertTrue(line.startsWith("说话的人  ") && line.endsWith("  你好"))
    }

    @Test fun `without speakers only the words are copied, in paragraphs like the screen`() {
        val t = TranscriptBuilder()
        t.add(null, 0L, 1_000L, "今天开会。")
        t.add(null, 2_000L, 3_000L, "先说预算。")
        // A pause longer than the screen's paragraph gap starts a new line.
        t.add(null, 3_000L + PARAGRAPH_GAP_MS, 9_000L, "下一个话题。")
        t.addReply("我（写）", "好的")
        t.add(null, 10_000L, 11_000L, "继续。")
        org.junit.Assert.assertEquals("今天开会。先说预算。\n下一个话题。\n我（写）：好的\n继续。\n", t.toString())
        assertFalse(t.toString().contains("说话的人"))
    }

    @Test fun `told-apart speakers keep name and time, and a copy continues where it stopped`() {
        val t = TranscriptBuilder()
        t.add("第 1 个人", 0L, 1_000L, "你好")
        t.add(null, 1_500L, 2_000L, "嗯")
        val more = t.copy()
        more.add(null, 2_500L, 3_000L, "对")
        val lines = more.toString().lines()
        assertTrue(lines[0].startsWith("第 1 个人  ") && lines[0].endsWith("  你好"))
        org.junit.Assert.assertEquals("嗯对", lines[1])
        org.junit.Assert.assertEquals("", TranscriptBuilder().toString())
        // The copy does not change the original.
        org.junit.Assert.assertEquals(2, t.toString().lines().filter { it.isNotEmpty() }.size)
        assertTrue(t.toString().endsWith("嗯\n"))
    }

    @Test fun `records are kept three days`() {
        org.junit.Assert.assertEquals(259_200_000L, CaptionAutoSave.KEEP_MS)
    }

    @Test fun `only this app's own caption files are pruned after three days`() {
        val now = 10L * CaptionAutoSave.KEEP_MS
        val old = now - CaptionAutoSave.KEEP_MS - 1
        // 本应用生成的：过期删，没过期留；同名时系统加的 (1) 也算本应用的。
        assertTrue(shouldPruneCaption("字幕_2026-12-20_093015.txt", old, now))
        assertTrue(shouldPruneCaption("字幕_2026-12-20_093015 (1).txt", old, now))
        assertFalse(shouldPruneCaption("字幕_2026-12-28_093015.txt", now - 1, now))
        // 用户自己放在同一文件夹里的文件：再旧也不删。
        assertFalse(shouldPruneCaption("会议记录.txt", old, now))
        assertFalse(shouldPruneCaption("字幕_备份.txt", old, now))
        assertFalse(shouldPruneCaption("字幕_2026-12-20.txt", old, now))
        assertFalse(shouldPruneCaption("字幕_2026-12-20_093015.docx", old, now))
        assertFalse(isOwnCaptionFileName("我的字幕_2026-12-20_093015.txt"))
    }

    @Test fun `new segment with auto-save off asks first and never claims saved`() {
        assertEquals(NewSegmentAction.ConfirmDiscard, newSegmentAction(autoSaveOn = false, hasContent = true))
        assertEquals(NewSegmentAction.SaveThenClear, newSegmentAction(autoSaveOn = true, hasContent = true))
        assertEquals(NewSegmentAction.ClearOnly, newSegmentAction(autoSaveOn = false, hasContent = false))
        assertEquals(NewSegmentAction.ClearOnly, newSegmentAction(autoSaveOn = true, hasContent = false))
        assertFalse(newSegmentToast(saved = false).contains("已保存"))
        assertTrue(newSegmentToast(saved = true).contains("已保存"))
    }

    @Test fun `opening caption records only reads state, saving is manual`() {
        assertEquals(CaptionSaveState.Empty, captionSaveState(hasContent = false, savedWhere = null))
        assertEquals(CaptionSaveState.Unsaved, captionSaveState(hasContent = true, savedWhere = null))
        assertEquals(CaptionSaveState.Saved, captionSaveState(hasContent = true, savedWhere = "下载/DustOra字幕/字幕_2026-12-29_080000.txt"))
    }

    @Test fun `manual save then new captions are not shown as saved`() {
        val where = "下载/DustOra字幕/字幕_2026-12-29_080000.txt"
        // 自动保存关着：手动保存后又有新字幕，文件里没有，提示还没保存。
        assertEquals(CaptionSaveState.SavedThenChanged,
            captionSaveState(hasContent = true, savedWhere = where, changedSinceSave = true, autoSaveOn = false))
        // 没有新变化仍是已保存；自动保存开着时排队的写入会更新，仍算已保存。
        assertEquals(CaptionSaveState.Saved,
            captionSaveState(hasContent = true, savedWhere = where, changedSinceSave = false, autoSaveOn = false))
        assertEquals(CaptionSaveState.Saved,
            captionSaveState(hasContent = true, savedWhere = where, changedSinceSave = true, autoSaveOn = true))
    }

    @Test fun `japanese captions translate to chinese and read in japanese`() {
        assertEquals("ja" to "zh", captionTranslateDirection("今日はいい天気ですね", "ja"))
        assertEquals("ja" to "zh", captionTranslateDirection("ありがとう", "zh"))
        // 日语字幕里只有汉字的句子也按日语翻。
        assertEquals("ja" to "zh", captionTranslateDirection("東京", "ja"))
        assertEquals("zh" to "en", captionTranslateDirection("今天天气不错", "zh"))
        assertEquals("en" to "zh", captionTranslateDirection("Good morning", "en"))
        assertEquals(java.util.Locale.JAPANESE, captionSpeechLocale("今日はいい天気ですね", "ja"))
        // 有假名就是日语，字幕语言不是日语也照旧按日语念。
        assertEquals(java.util.Locale.JAPANESE, captionSpeechLocale("ありがとう", "zh"))
        // 日语字幕里只有汉字的句子，朗读和翻译一样按日语，不用中文语音念。
        assertEquals(java.util.Locale.JAPANESE, captionSpeechLocale("東京", "ja"))
        // 同样的汉字句在中文字幕里仍是中文语音。
        assertEquals(java.util.Locale.SIMPLIFIED_CHINESE, captionSpeechLocale("東京", "zh"))
        assertEquals(java.util.Locale.SIMPLIFIED_CHINESE, captionSpeechLocale("今天天气不错", "zh"))
        assertEquals(java.util.Locale.US, captionSpeechLocale("Good morning", "en"))
        assertEquals(java.util.Locale.US, captionSpeechLocale("Good morning", "ja"))
    }
}
