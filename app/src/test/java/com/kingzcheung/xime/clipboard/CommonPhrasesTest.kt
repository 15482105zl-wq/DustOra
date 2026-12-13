package com.kingzcheung.xime.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommonPhrasesTest {
    private fun phrase(id: String, text: String, category: String = "", order: Int = 0, at: Long = 0) =
        CommonPhrase(id, text, category, order, at)

    @Test fun addEditDeleteAndBlankRefused() {
        var phrases = emptyList<CommonPhrase>()
        phrases = CommonPhraseOps.added(phrases, "p1", " 马上接人 ", "", 100)!!
        phrases = CommonPhraseOps.added(phrases, "p2", "接人了", "工作", 200)!!
        assertEquals(listOf("马上接人", "接人了"), phrases.map { it.text })
        assertEquals(listOf(0, 1), phrases.map { it.sortOrder })
        assertNull(CommonPhraseOps.added(phrases, "p3", "   ", "", 300))
        assertNull(CommonPhraseOps.added(phrases, "p1", "重复 id", "", 300))

        phrases = CommonPhraseOps.edited(phrases, "p1", "马上到", "工作")!!
        assertEquals("马上到", phrases.first { it.id == "p1" }.text)
        assertEquals("工作", phrases.first { it.id == "p1" }.category)
        assertEquals(100L, phrases.first { it.id == "p1" }.createdAt)
        assertNull(CommonPhraseOps.edited(phrases, "p1", " ", ""))
        assertNull(CommonPhraseOps.edited(phrases, "missing", "x", ""))

        phrases = CommonPhraseOps.removed(phrases, "p1")
        assertEquals(listOf("p2"), phrases.map { it.id })
    }

    @Test fun reorderAllAndWithinCategorySlots() {
        val phrases = listOf(
            phrase("a", "甲", "工作", 0), phrase("b", "乙", "", 1),
            phrase("c", "丙", "工作", 2), phrase("d", "丁", "", 3),
        )
        assertEquals(listOf("d", "c", "b", "a"),
            CommonPhraseOps.reordered(phrases, listOf("d", "c", "b", "a")).map { it.id })
        // Dragging inside one category swaps only that category's places.
        assertEquals(listOf("c", "b", "a", "d"),
            CommonPhraseOps.reorderedSlots(phrases, listOf("c", "a")).map { it.id })
        assertEquals(listOf(0, 1, 2, 3),
            CommonPhraseOps.reorderedSlots(phrases, listOf("c", "a")).map { it.sortOrder })
        assertEquals(phrases, CommonPhraseOps.reorderedSlots(phrases, listOf("c", "missing")))
    }

    @Test fun codecRoundTripsTabsNewlinesAndEmoji() {
        val phrases = listOf(
            phrase("p1", "第一行\n第二行\t带制表", "工作", 0, 100),
            phrase("p2", "⏰6点左右 [福]去通辽", "", 1, 200),
        )
        assertEquals(phrases, CommonPhraseCodec.decode(CommonPhraseCodec.encode(phrases)))
        assertTrue(CommonPhraseCodec.decode(null).isEmpty())
        assertTrue(CommonPhraseCodec.decode("broken line").isEmpty())
    }

    @Test fun categoriesInFirstUseOrder() {
        val phrases = listOf(
            phrase("a", "甲", "工作", 0), phrase("b", "乙", "", 1),
            phrase("c", "丙", "家人", 2), phrase("d", "丁", "工作", 3),
        )
        assertEquals(listOf("工作", "家人"), CommonPhraseOps.categories(phrases))
    }

    @Test fun migrationKeepsGroupNamesOrderAndSkipsSensitiveAndImages() {
        val state = ClipboardGroupState(
            groups = listOf(ClipboardGroup("g1", "常用语"), ClipboardGroup("g2", "工作")),
            members = mapOf(
                "text:1" to "g1", "text:2" to "g1", "text:3" to "g1",
                "text:4" to "g2", "text:5" to "g2", "image:content://a" to "g2",
            ),
            recordOrder = mapOf("g1" to listOf("text:2", "text:1")),
        )
        val records = listOf(
            MigratableRecord(1, "马上接人", 100, sensitive = false),
            MigratableRecord(2, "接人了", 200, sensitive = false),
            MigratableRecord(3, "123456", 300, sensitive = true),
            MigratableRecord(4, "麻烦发一下发票抬头", 400, sensitive = false),
            MigratableRecord(5, "麻烦发一下发票抬头", 500, sensitive = false),
        )
        val (phrases, keys) = migrateGroupsToPhrases(state, records)
        // Group order, dragged order inside the group, category = group name; the password and the
        // duplicate stay behind, the image member is not a phrase.
        assertEquals(listOf("接人了", "马上接人", "麻烦发一下发票抬头"), phrases.map { it.text })
        assertEquals(listOf("常用语", "常用语", "工作"), phrases.map { it.category })
        assertEquals(listOf(0, 1, 2), phrases.map { it.sortOrder })
        assertEquals(setOf("text:1", "text:2", "text:4"), keys)
    }

    @Test fun migrationWithNoGroupsIsEmpty() {
        val (phrases, keys) = migrateGroupsToPhrases(ClipboardGroupState(), emptyList())
        assertTrue(phrases.isEmpty())
        assertTrue(keys.isEmpty())
    }

    @Test fun phrasesAreIndependentOfClipboardHistory() {
        // Clearing clipboard history removes clipboard records and group membership; the phrase
        // list is a separate value and comes through untouched.
        val state = ClipboardGroupState(
            groups = listOf(ClipboardGroup("g1", "常用语")),
            members = mapOf("text:1" to "g1"),
        )
        val (phrases, keys) = migrateGroupsToPhrases(
            state, listOf(MigratableRecord(1, "马上接人", 100, sensitive = false)))
        val afterClear = state.assigned(keys, null).withoutGroup("g1")
        assertTrue(afterClear.members.isEmpty())
        assertEquals(listOf("马上接人"), phrases.map { it.text })
        assertEquals(phrases, CommonPhraseCodec.decode(CommonPhraseCodec.encode(phrases)))
    }
}
