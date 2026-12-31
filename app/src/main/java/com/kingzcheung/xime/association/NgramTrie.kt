package com.kingzcheung.xime.association

data class TrieNode(
    val children: MutableMap<String, TrieNode> = mutableMapOf(),
    var count: Int = 0,
    var frequency: Float = 0f,
    var prefixCount: Int = 0,
    /** 这条接续最近一次打到的时间（毫秒），0 = 旧数据没记；衰减见 [PersonalLearningData.effectiveCount]。 */
    var lastSeenMs: Long = 0L
)

class NgramTrie {
    private val root = TrieNode()
    
    fun insert(ngram: List<String>, count: Int = 1, lastSeenMs: Long = 0L) {
        require(count > 0)
        if (ngram.isEmpty()) return
        
        var node = root
        var isNewPath = false
        
        for (i in ngram.indices) {
            val token = ngram[i]
            
            if (!node.children.containsKey(token)) {
                isNewPath = true
            }
            
            val nextNode = node.children.getOrPut(token) { TrieNode() }
            
            if (isNewPath) {
                nextNode.prefixCount++
            }
            
            node = nextNode
        }
        
        node.count = Math.addExact(node.count, count)
        if (lastSeenMs > node.lastSeenMs) node.lastSeenMs = lastSeenMs
        updateFrequency(node)
    }
    
    private fun updateFrequency(node: TrieNode) {
        if (node.prefixCount > 0) {
            node.frequency = (node.count.toFloat() / node.prefixCount).coerceIn(0f, 1f)
        }
    }
    
    fun getFrequency(ngram: List<String>): Float {
        if (ngram.isEmpty()) return 0f
        
        var node = root
        
        for (token in ngram.dropLast(1)) {
            node = node.children[token] ?: return 0f
        }
        
        val prefixCount = node.children.values.sumOf { it.count.toLong() }
        if (prefixCount == 0L) return 0f
        
        val lastToken = ngram.last()
        val lastNode = node.children[lastToken] ?: return 0f
        
        val frequency = lastNode.count.toFloat() / prefixCount.toFloat()
        
        return frequency.coerceIn(0f, 1f)
    }

    /** 接续占比按衰减后的有效次数算：久没打的接续占比自动变小，新习惯顶上来。 */
    fun next(prefix: List<String>, nowMs: Long = 0L): List<Pair<String, Float>> {
        var node = root
        for (token in prefix) node = node.children[token] ?: return emptyList()
        val weights = node.children.map { (token, child) ->
            token to PersonalLearningData.effectiveCount(child.count, child.lastSeenMs, nowMs)
        }
        val total = weights.sumOf { it.second }
        if (total == 0.0) return emptyList()
        return weights.map { (token, weight) -> token to (weight / total).toFloat() }
    }

    /** Effective (decayed) observations after this prefix; 0 when never seen. */
    fun observations(prefix: List<String>, nowMs: Long = 0L): Double {
        var node = root
        for (token in prefix) node = node.children[token] ?: return 0.0
        return node.children.values.sumOf { PersonalLearningData.effectiveCount(it.count, it.lastSeenMs, nowMs) }
    }

    /**
     * 旧库只存了「智能 → 联」和「能联 → 想」两条三元记录。相邻的两条记录不一定来自同一句，
     * 必须两次以上、第二步至少占四分之三，才允许分出一部分首字概率给整词。
     * 只读两个前缀节点，按两步较少的观测次数封顶，不把推测写入词库。
     */
    internal fun likelySecond(context: String, first: String, nowMs: Long = 0L): Pair<String, Float>? {
        if (context.length != 2 || first.length != 1) return null
        val previous = root.children[context[0].toString()]?.children?.get(context[1].toString()) ?: return null
        val firstNode = previous.children[first] ?: return null
        val firstCount = PersonalLearningData.effectiveCount(firstNode.count, firstNode.lastSeenMs, nowMs)
        // 容差同 TypedPhraseTable：刚打满 2 次不能因毫秒级衰减被判成只打过一次。
        if (firstCount < 2.0 - PersonalLearningData.EFFECTIVE_TWO_EPSILON) return null
        val next = root.children[context[1].toString()]?.children?.get(first)?.children ?: return null
        val weights = next.mapValues { PersonalLearningData.effectiveCount(it.value.count, it.value.lastSeenMs, nowMs) }
        val best = weights.maxByOrNull { it.value } ?: return null
        val count = best.value
        if (count < 2.0 - PersonalLearningData.EFFECTIVE_TWO_EPSILON) return null
        val total = weights.values.sum()
        if (count * 4 < total * 3) return null
        return best.key to (count / maxOf(total, firstCount)).toFloat()
    }
    
    fun getAllEntries(): List<LearnedSequence> {
        val entries = mutableListOf<LearnedSequence>()
        collectEntries(root, emptyList(), entries)
        return entries
    }

    private fun collectEntries(
        node: TrieNode,
        path: List<String>,
        entries: MutableList<LearnedSequence>
    ) {
        if (node.count > 0) {
            entries.add(LearnedSequence(path, node.count, node.lastSeenMs))
        }
        node.children.forEach { (token, childNode) ->
            collectEntries(childNode, path + token, entries)
        }
    }
    
    fun clear() {
        root.children.clear()
        root.count = 0
        root.frequency = 0f
        root.prefixCount = 0
        root.lastSeenMs = 0L
    }
    
    fun size(): Int {
        var count = 0
        fun countNodes(node: TrieNode) {
            count += node.count
            node.children.values.forEach { countNodes(it) }
        }
        countNodes(root)
        return count
    }
}

/** Prefer the most specific observed context; only back off when it has no observations. */
internal fun predictLearnedContinuation(
    bigrams: NgramTrie, trigrams: NgramTrie, tokens: List<String>, nowMs: Long = 0L,
): List<Pair<String, Float>> {
    if (tokens.isEmpty()) return emptyList()
    val longer = if (tokens.size >= 2) trigrams.next(tokens.takeLast(2), nowMs) else emptyList()
    return longer.ifEmpty { bigrams.next(tokens.takeLast(1), nowMs) }
}
