package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 65：最近图片三档按选择显示，没相册权限不跳回「不显示」，说明里写清原因。 */
class ClipboardRecentImagesChoiceTest {

    @Test fun choiceFollowsSelectionNotPermission() {
        assertEquals(ClipboardRecentImages.OFF, clipboardRecentImagesChoice(false, false))
        assertEquals(ClipboardRecentImages.OFF, clipboardRecentImagesChoice(false, true))
        assertEquals(ClipboardRecentImages.SCREENSHOTS, clipboardRecentImagesChoice(true, false))
        assertEquals(ClipboardRecentImages.WITH_PHOTOS, clipboardRecentImagesChoice(true, true))
    }

    @Test fun subtitleSaysPermissionMissingAndKeptImagesStillShow() {
        assertTrue(clipboardRecentImagesSubtitle(ClipboardRecentImages.SCREENSHOTS, false).contains("还没有相册权限"))
        assertTrue(clipboardRecentImagesSubtitle(ClipboardRecentImages.WITH_PHOTOS, false).contains("暂时看不到"))
        assertTrue(clipboardRecentImagesSubtitle(ClipboardRecentImages.OFF, false).contains("固定和分组里的图片仍显示"))
        assertTrue(clipboardRecentImagesSubtitle(ClipboardRecentImages.SCREENSHOTS, true).contains("刚截的图"))
    }
}
