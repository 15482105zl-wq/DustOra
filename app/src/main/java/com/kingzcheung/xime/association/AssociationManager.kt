package com.kingzcheung.xime.association

import android.content.Context
import android.util.Log
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object AssociationManager {
    private const val TAG = "AssociationManager"
    
    @Volatile
    private var fusionEngine: NgramFusionEngine? = null
    private val mutex = Mutex()
    private val generation = java.util.concurrent.atomic.AtomicLong()
    internal val learningGeneration: Long get() = generation.get()
    
    private var learningCache: UserNgramCache? = null
    private fun learningCache(ctx: Context): UserNgramCache = synchronized(this) {
        val app = ctx.applicationContext
        // 关闭联想后仍可导入学习数据。同目录复用尚未落盘的学习，切换数据目录时不能写回旧位置。
        learningCache?.takeIf { it.belongsTo(app) } ?: UserNgramCache(app).also { learningCache = it }
    }
    
    suspend fun initialize(ctx: Context): Boolean {
        if (!com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(ctx)) return false
        val token = generation.get()
        if (fusionEngine != null) return true
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (token != generation.get()) return@withLock false
                if (fusionEngine != null) return@withLock true
                if (!SettingsPreferences.isSmartPredictionEnabled(ctx)) return@withLock false
                try {
                    val engine = NgramFusionEngine(ctx.applicationContext, learningCache(ctx))
                    if (!engine.initialize()) return@withLock false
                    synchronized(this@AssociationManager) {
                        if (token != generation.get()) return@withLock false
                        fusionEngine = engine
                    }
                    true
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (e: Exception) {
                    FileLogger.e(TAG, "Failed to initialize AssociationManager: ${e.message}", e)
                    false
                }
            }
        }
    }
    
    /** [afterWholeWord]: the last commit was a phrase of two or more characters; see [BaseAssociationModel.predict]. */
    suspend fun predict(contextText: String, topK: Int = 20, afterWholeWord: Boolean = false): List<AssociationCandidate> = withContext(Dispatchers.Default) {
        val engine = fusionEngine ?: mutex.withLock { fusionEngine } ?: return@withContext emptyList()
        
        // 联想只用内置 n-gram 联想表和个人学习（11-02 起不再用神经联想模型：离线对比几乎不加分，
        // 却要单独下载、占内存、键盘收起后重载）。
        try {
            val fusedCandidates = engine.fuseCandidates(contextText, afterWholeWord)
            
            usableCandidates(fusedCandidates).take(topK)
            
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
        } catch (e: Exception) {
            Log.e(TAG, "Prediction failed", e)
            emptyList()
        }
    }
    
    /**
     * 去掉不能当联想词的候选：模型在英文字母后会“续写”单个字母（e → n s r i…）；学过的句尾标点会被当成
     * 下一个“词”预测出来（打完“吗”总冒出 ？" ），只有标点和空白的候选一律不出（表情照常）。
     */
    internal fun usableCandidates(candidates: List<AssociationCandidate>): List<AssociationCandidate> =
        candidates.filterNot { candidate ->
            val text = candidate.text
            (text.length == 1 && text[0].let { c -> c in 'a'..'z' || c in 'A'..'Z' }) ||
                text.codePoints().allMatch { Character.isWhitespace(it) || isPunctuation(it) }
        }

    private fun isPunctuation(codePoint: Int): Boolean = when (Character.getType(codePoint).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
        Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
        Character.OTHER_PUNCTUATION -> true
        else -> false
    }

    /** [preceding]、[previousCommit] 见 [UserNgramCache.recordInput]。 */
    fun recordInput(text: String, preceding: String = "", previousCommit: String = "", wordContext: String = "") {
        fusionEngine?.recordUserInput(text, preceding, previousCommit, wordContext)
    }
    
    /** Keyboard hidden: save typed observations now (typing saves at most every 30 s). */
    fun flushLearning() {
        synchronized(this) { learningCache }?.flush()
    }

    suspend fun saveUserData() {
        checkNotNull(learningCache) { "学习数据尚未加载" }.save()
    }

    /** 导出备份前把还没落盘的联想学习写下去（打字最多 30 秒才存一次，不写会漏最近学的）；没加载过就没什么可写。 */
    suspend fun flushLearningForBackup(ctx: Context) {
        val cache = synchronized(this) { learningCache }?.takeIf { it.belongsTo(ctx.applicationContext) } ?: return
        runCatching { cache.initialize(); cache.save() }
            .onFailure { FileLogger.w(TAG, "flush learning for backup failed: ${it.message}") }
    }

    /** 备份恢复盖了学习文件后重读内存，恢复的学习立刻生效、不会被旧内存盖回去。 */
    suspend fun reloadLearning(ctx: Context) {
        learningCache(ctx).reloadFromDisk()
    }

    suspend fun learningData(ctx: Context): PersonalLearningData {
        val cache = learningCache(ctx)
        cache.initialize()
        return cache.snapshot()
    }

    suspend fun importLearningData(ctx: Context, data: PersonalLearningData, merge: Boolean) {
        val cache = learningCache(ctx)
        cache.initialize()
        cache.importData(data, merge)
    }
    
    /** 联想开着时复用上屏词表，关闭时只读切词所需的资源，不开启联想或写入个人学习。 */
    internal suspend fun importLexicon(ctx: Context): LearningLexicon = withContext(Dispatchers.IO) {
        fusionEngine?.let { return@withContext it.learningLexicon }
        val table = try {
            NgramFusionEngine.openTextAsset(ctx.applicationContext, WordContinuationTable.ASSET).use(WordContinuationTable::read)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
        } catch (e: Exception) {
            Log.e(TAG, "Word continuation table failed to load for text import", e)
            null
        }
        // prepareWordAssociations 会跳过基础表已有的二字上文。少了它们，「明天开会」会被切成「明天开 / 会」。
        // 增强包下载了就用它的底表二字上文，和联想实际用的表一致；没下载用内置表。
        val knownPair = AssociationPack.twoCharacterContexts(
            com.kingzcheung.xime.model.ModelStorage.getModelDir(
                ctx.applicationContext, com.kingzcheung.xime.model.BuiltinModelCatalog.ASSOCIATION_LARGE)) ?: try {
            NgramFusionEngine.openTextAsset(ctx.applicationContext, BaseAssociationModel.ASSET)
                .use(BaseAssociationModel::readTwoCharacterContexts)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
        } catch (e: Exception) {
            Log.e(TAG, "Base contexts failed to load for text import", e)
            null
        }
        LearningLexicon.load(ctx.applicationContext, table, knownPair)
    }

    fun getCacheSize(): Int = fusionEngine?.getCacheSize() ?: 0
    
    fun isInitialized(): Boolean = fusionEngine != null
    
    /**
     * 智能联想增强包下载完成/删除后调用：释放已初始化的引擎，
     * 下一次联想请求重新初始化，按磁盘现状加载增强包或回退内置表，自动生效，
     * 不用收起键盘或重启输入法。个人学习缓存在 learningCache 里，不随引擎释放丢失。
     */
    fun onAssociationPackChanged() = release()

    @Synchronized fun release() {
        generation.incrementAndGet()
        fusionEngine = null
    }

}
