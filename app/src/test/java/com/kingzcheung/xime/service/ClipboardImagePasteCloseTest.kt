package com.kingzcheung.xime.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 68：图片上屏后自动关闭剪贴板，只在成功、开关开着、当前在剪贴板页时关。 */
class ClipboardImagePasteCloseTest {

    @Test fun closesOnlyOnSuccessWithSwitchOnClipboardPage() {
        assertTrue(clipboardImagePasteClosesBoard(true, closesAfterPaste = true, onClipboardPage = true))
        assertFalse(clipboardImagePasteClosesBoard(true, closesAfterPaste = false, onClipboardPage = true))
        assertFalse(clipboardImagePasteClosesBoard(true, closesAfterPaste = true, onClipboardPage = false))
        assertFalse(clipboardImagePasteClosesBoard(false, closesAfterPaste = true, onClipboardPage = true))
        assertFalse(clipboardImagePasteClosesBoard(null, closesAfterPaste = true, onClipboardPage = true))
    }
}
