package com.kingzcheung.xime.clipboard

import java.util.Base64

/**
 * One saved phrase （常用语）: the user's own reusable text, kept apart from clipboard history.
 * [category] is "" for the plain list, or the name of the clipboard group it was migrated from.
 * [sortOrder] is the user's order inside the whole list (lower first).
 */
data class CommonPhrase(
    val id: String,
    val text: String,
    val category: String = "",
    val sortOrder: Int = 0,
    val createdAt: Long = 0L,
)

/** Pure list operations for [CommonPhrase]s; the store persists what these return. */
internal object CommonPhraseOps {
    /** In display order: the user's order, then oldest first for ties. */
    fun sorted(phrases: List<CommonPhrase>): List<CommonPhrase> =
        phrases.sortedWith(compareBy({ it.sortOrder }, { it.createdAt }, { it.id }))

    /** Categories in first-use order, "" (the plain list) not included. */
    fun categories(phrases: List<CommonPhrase>): List<String> =
        sorted(phrases).map { it.category }.filter { it.isNotEmpty() }.distinct()

    /** A new phrase goes last. Blank text is refused (null). */
    fun added(phrases: List<CommonPhrase>, id: String, text: String, category: String, now: Long): List<CommonPhrase>? {
        val clean = text.trim()
        if (clean.isEmpty() || phrases.any { it.id == id }) return null
        val order = (phrases.maxOfOrNull { it.sortOrder } ?: -1) + 1
        return phrases + CommonPhrase(id, clean, category.trim(), order, now)
    }

    /** Edit in place: order and creation time stay. Blank text is refused (null). */
    fun edited(phrases: List<CommonPhrase>, id: String, text: String, category: String): List<CommonPhrase>? {
        val clean = text.trim()
        if (clean.isEmpty() || phrases.none { it.id == id }) return null
        return phrases.map { if (it.id == id) it.copy(text = clean, category = category.trim()) else it }
    }

    fun removed(phrases: List<CommonPhrase>, id: String): List<CommonPhrase> =
        phrases.filterNot { it.id == id }

    /**
     * The dragged order of the visible [ids] (one category): they take each other's places, phrases
     * outside the category keep theirs.
     */
    fun reorderedSlots(phrases: List<CommonPhrase>, ids: List<String>): List<CommonPhrase> {
        val sorted = sorted(phrases)
        val byId = sorted.associateBy { it.id }
        val listed = ids.distinct().mapNotNull(byId::get)
        if (listed.size != ids.distinct().size) return phrases
        val slots = sorted.indices.filter { sorted[it].id in ids.toSet() }
        val next = sorted.toMutableList()
        slots.forEachIndexed { index, slot -> next[slot] = listed[index] }
        return next.mapIndexed { index, phrase -> phrase.copy(sortOrder = index) }
    }

    /** The dragged order of the visible [ids]; phrases not listed keep their place after them. */
    fun reordered(phrases: List<CommonPhrase>, ids: List<String>): List<CommonPhrase> {
        val byId = phrases.associateBy { it.id }
        val listed = ids.distinct().mapNotNull(byId::get)
        val rest = sorted(phrases).filter { it.id !in ids.toSet() }
        return (listed + rest).mapIndexed { index, phrase -> phrase.copy(sortOrder = index) }
    }
}

/** A clipboard text record offered to the one-time group → phrase migration. */
internal data class MigratableRecord(val id: Long, val text: String, val timestamp: Long, val sensitive: Boolean)

/**
 * Builds the phrases migrated from the old clipboard groups: every group's text records, in group
 * order, each group keeping its name as the category; inside a group the dragged order first, then
 * newest first (the order the group tab showed). Sensitive and blank records never migrate, and the
 * same text in the same category migrates once. Returns the phrases and the record keys that
 * migrated (those leave their group; image members stay grouped in the clipboard).
 */
internal fun migrateGroupsToPhrases(
    state: ClipboardGroupState,
    records: List<MigratableRecord>,
): Pair<List<CommonPhrase>, Set<String>> {
    val byId = records.associateBy { it.id }
    val phrases = mutableListOf<CommonPhrase>()
    val migratedKeys = mutableSetOf<String>()
    val seen = mutableSetOf<Pair<String, String>>()
    for (group in state.groups) {
        val memberIds = state.members.filterValues { it == group.id }.keys
            .mapNotNull { key -> key.removePrefix("text:").takeIf { it != key }?.toLongOrNull() }
        val order = state.recordOrder[group.id].orEmpty()
            .mapNotNull { key -> key.removePrefix("text:").takeIf { it != key }?.toLongOrNull() }
        val ordered = memberIds.sortedWith(compareBy(
            { id -> order.indexOf(id).takeIf { it >= 0 } ?: Int.MAX_VALUE },
            { id -> -(byId[id]?.timestamp ?: 0L) },
        ))
        for (id in ordered) {
            val record = byId[id] ?: continue
            val text = record.text.trim()
            if (record.sensitive || text.isEmpty()) continue
            if (!seen.add(group.name to text)) continue
            phrases += CommonPhrase(
                id = "mig:$id", text = text, category = group.name,
                sortOrder = phrases.size, createdAt = record.timestamp,
            )
            migratedKeys += "text:$id"
        }
    }
    return phrases to migratedKeys
}

/** Preference encoding: one phrase per line, tab-separated, text and category Base64 so any text fits. */
internal object CommonPhraseCodec {
    fun encode(phrases: List<CommonPhrase>): String = phrases.joinToString("\n") { phrase ->
        listOf(phrase.id, b64(phrase.text), b64(phrase.category),
            phrase.sortOrder.toString(), phrase.createdAt.toString()).joinToString("\t")
    }

    fun decode(raw: String?): List<CommonPhrase> = raw.orEmpty().lineSequence().mapNotNull { line ->
        val parts = line.split("\t")
        if (parts.size != 5 || parts[0].isEmpty()) return@mapNotNull null
        val text = unb64(parts[1]) ?: return@mapNotNull null
        val category = unb64(parts[2]) ?: return@mapNotNull null
        CommonPhrase(parts[0], text, category,
            parts[3].toIntOrNull() ?: return@mapNotNull null,
            parts[4].toLongOrNull() ?: return@mapNotNull null)
    }.distinctBy { it.id }.toList()

    private fun b64(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun unb64(raw: String): String? = runCatching {
        String(Base64.getDecoder().decode(raw), Charsets.UTF_8)
    }.getOrNull()
}
