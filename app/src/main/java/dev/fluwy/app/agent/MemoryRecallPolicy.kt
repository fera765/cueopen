package dev.fluwy.app.agent

import dev.fluwy.app.data.MemoryItem

/** Seleção determinística de memórias por escopo, relevância e orçamento de caracteres. */
internal object MemoryRecallPolicy {
    fun select(
        memories: List<MemoryItem>,
        query: String,
        agentId: String?,
        k: Int = 8,
        maxChars: Int = 2_400,
        sharedGroupId: String? = null,
    ): List<MemoryItem> {
        if (k <= 0 || maxChars <= 0) return emptyList()
        val pool = memories.filter { LinceContext.visible(it, agentId, sharedGroupId) }
        // Recall híbrido (BM25 + TF-IDF + n-gramas + sinônimos): entende paráfrase e
        // erro de digitação sem embeddings; abaixo do limiar, não injeta no prompt.
        val byId = pool.associateBy { it.id }
        val ranked = HybridRecall.rank(
            query,
            pool.map { HybridRecall.Doc(it.id, it.text, it.title, it.tags, it.uses) },
        ).mapNotNull { byId[it.id] }
        // Memórias recentes do escopo próprio continuam recuperáveis sem correspondência lexical.
        val recentAgent = if (agentId == null) emptyList() else pool
            .filter { it.agentId == agentId && it.shareGroupId == null }
            .sortedByDescending { it.createdAt }
            .take(3)
        val recentShared = if (sharedGroupId == null) emptyList() else pool
            .filter { it.shareGroupId == sharedGroupId }
            .sortedByDescending { it.createdAt }
            .take(3)
        val candidates = (ranked + recentAgent + recentShared).distinctBy { it.id }.take(k)
        var used = 0
        return candidates.filter { item ->
            val cost = item.text.length + item.tags.sumOf(String::length)
            if (used + cost > maxChars) false else {
                used += cost
                true
            }
        }
    }
}
