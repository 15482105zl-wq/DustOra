package com.kingzcheung.xime.clipboard

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The user's saved phrases （常用语）, in their own preference file: clearing or trimming clipboard
 * history never touches them, and they are not part of clipboard sync or export.
 */
class CommonPhraseStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _phrases = MutableStateFlow(
        CommonPhraseOps.sorted(CommonPhraseCodec.decode(prefs.getString(KEY_PHRASES, null))))
    val phrases: StateFlow<List<CommonPhrase>> = _phrases.asStateFlow()

    val migratedFromGroups: Boolean get() = prefs.getBoolean(KEY_MIGRATED, false)

    /** Backup restore rewrites prefs file directly; refresh memory copy. */
    @Synchronized fun reload() {
        _phrases.value = CommonPhraseOps.sorted(CommonPhraseCodec.decode(prefs.getString(KEY_PHRASES, null)))
    }

    @Synchronized private fun save(next: List<CommonPhrase>): Boolean {
        val sorted = CommonPhraseOps.sorted(next)
        if (sorted == _phrases.value) return true
        val ok = prefs.edit().putString(KEY_PHRASES, CommonPhraseCodec.encode(sorted)).commit()
        if (ok) _phrases.value = sorted
        return ok
    }

    /** Adds [text] last; false when blank or the write failed. Same text twice is allowed. */
    @Synchronized fun add(text: String, category: String = ""): Boolean {
        var id = "p" + System.currentTimeMillis().toString(36)
        while (_phrases.value.any { it.id == id }) id += "x"
        val next = CommonPhraseOps.added(_phrases.value, id, text, category, System.currentTimeMillis())
            ?: return false
        return save(next)
    }

    @Synchronized fun edit(id: String, text: String, category: String): Boolean =
        CommonPhraseOps.edited(_phrases.value, id, text, category)?.let { save(it) } ?: false

    @Synchronized fun delete(id: String): Boolean = save(CommonPhraseOps.removed(_phrases.value, id))

    /** 多选删除：一批一起删，一次落盘。 */
    @Synchronized fun deleteAll(ids: Collection<String>): Boolean =
        save(_phrases.value.filterNot { it.id in ids })

    /** The dragged order of the visible phrases; see [CommonPhraseOps.reordered]. */
    @Synchronized fun reorder(ids: List<String>): Boolean = save(CommonPhraseOps.reorderedSlots(_phrases.value, ids))

    /**
     * One-time migration from the old clipboard groups. Writes the migrated phrases (merged after
     * any already here) and the done flag in one commit; false leaves everything untouched so the
     * next start retries and the groups keep their records.
     */
    @Synchronized fun migrateOnce(migrated: List<CommonPhrase>): Boolean {
        if (migratedFromGroups) return true
        val existing = _phrases.value
        val fresh = migrated.filter { phrase -> existing.none { it.id == phrase.id } }
            .mapIndexed { index, phrase ->
                phrase.copy(sortOrder = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1 + index)
            }
        val next = CommonPhraseOps.sorted(existing + fresh)
        val ok = prefs.edit()
            .putString(KEY_PHRASES, CommonPhraseCodec.encode(next))
            .putBoolean(KEY_MIGRATED, true)
            .commit()
        if (ok) _phrases.value = next
        return ok
    }

    companion object {
        /** 备份恢复认这个文件和这个键（BackupManager），名字只在这里定一份。 */
        internal const val PREFS_NAME = "common_phrases"
        internal const val KEY_PHRASES = "phrases"
        private const val KEY_MIGRATED = "migrated_from_clipboard_groups"

        @Volatile private var instance: CommonPhraseStore? = null

        fun getInstance(context: Context): CommonPhraseStore = instance ?: synchronized(this) {
            instance ?: CommonPhraseStore(context.applicationContext).also { instance = it }
        }
    }
}
