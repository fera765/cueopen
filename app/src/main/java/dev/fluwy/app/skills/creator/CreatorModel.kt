package dev.fluwy.app.skills.creator

/**
 * Porta de modelo do skill-creator. Cada chamada é isolada (sem histórico do chat): o app liga ao cliente LLM
 * configurado ([OpenRouterCreatorModel]); os testes JVM usam um fake.
 */
interface CreatorModel {
    suspend fun complete(system: String?, user: String, maxTokens: Int = 4_000, json: Boolean = false): CreatorReply
}

data class CreatorReply(val text: String, val tokens: Long = 0)
