package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.0.55 第 7、9 项的说明文案：清空连没固定图片一起清、固定和分组保留；
 * 记录关掉只是不留历史，开着同步新复制仍发电脑。话必须说全，免得用户误会。
 */
class ClipboardClearRecordCopyTest {
    @Test fun clearCopySaysImagesGoAndKeptStay() {
        assertTrue(CLIPBOARD_CLEAR_SUBTITLE.contains("图片"))
        assertTrue(CLIPBOARD_CLEAR_SUBTITLE.contains("固定"))
        assertTrue(CLIPBOARD_CLEAR_SUBTITLE.contains("分组"))
        assertTrue(CLIPBOARD_CLEAR_CONFIRM.contains("图片"))
        assertTrue(CLIPBOARD_CLEAR_CONFIRM.contains("固定和分组里的保留"))
        assertTrue(CLIPBOARD_CLEAR_CONFIRM.contains("不能恢复"))
    }

    @Test fun recordCopySaysOffOnlyStopsHistoryNotSync() {
        assertTrue(CLIPBOARD_RECORD_SUBTITLE.contains("关掉只是不留历史"))
        assertTrue(CLIPBOARD_RECORD_SUBTITLE.contains("同步"))
        assertTrue(CLIPBOARD_RECORD_SUBTITLE.contains("发到电脑"))
    }
}
