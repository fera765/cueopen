package dev.fluwy.app.llm

import dev.fluwy.app.llm.wire.ResponsesWire
import java.security.MessageDigest

/**
 * Extras da Responses API por chamada: prompt_cache_key estável por conversa (o prefixo instruções+ferramentas
 * se repete a cada passo, ~30k tokens; com a chave o provedor reaproveita o cache) e omissão dos campos que o
 * Sign in with ChatGPT não aceita. `store` continua false (exigido pelo SIWC), então não há previous_response_id.
 */
object ResponsesExtras {
    /** Desligado em runtime se o provedor recusar o campo (400 citando prompt_cache_key). */
    @Volatile var cacheKeyEnabled = true

    fun cacheKey(conversationId: String?): String? {
        if (!cacheKeyEnabled || conversationId.isNullOrBlank()) return null
        val h = MessageDigest.getInstance("SHA-256").digest(conversationId.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        return "fluwy-$h"
    }

    fun forCall(oauthId: String?, conversationId: String?) = ResponsesWire.Extras(siwc = oauthId == "chatgpt", cacheKey = cacheKey(conversationId))
}
