package dev.fluwy.app.skills.creator

import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.llm.OpenRouter

/** Liga o skill-creator ao provedor de modelo configurado no app (modelo principal, chamadas sem ferramentas). */
class OpenRouterCreatorModel(private val llm: OpenRouter, private val conversationId: String? = null) : CreatorModel {
    override suspend fun complete(system: String?, user: String, maxTokens: Int, json: Boolean): CreatorReply {
        val msgs = listOfNotNull(system?.let { LlmMessage("system", it) }, LlmMessage("user", user))
        val r = llm.chat(msgs, maxTokens = maxTokens, jsonResponse = json, conversationId = conversationId)
        return CreatorReply(r.content.orEmpty().trim(), r.usage.prompt + r.usage.completion)
    }
}
