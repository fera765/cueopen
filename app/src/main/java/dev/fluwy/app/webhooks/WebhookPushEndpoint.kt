package dev.fluwy.app.webhooks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * POST /hook/<slug>/<token> no servidor local (127.0.0.1): autenticação e limites, sem Android. Puro (JVM).
 * Ordem: webhook existe → token (tempo constante) → ativo → tamanho → HMAC (se configurado) → rate limit → JSON objeto.
 * As respostas nunca ecoam o token.
 */
object WebhookPushEndpoint {
    data class Reply(val code: Int, val body: String, val payload: JsonObject? = null)

    fun check(hook: HubWebhook?, token: String, body: ByteArray, signature: String?, limiter: WebhookRateLimiter, now: Long): Reply {
        // Mesma resposta para slug inexistente e token errado: não revela quais slugs existem.
        if (hook == null || hook.origin != HubWebhook.ORIGIN_PUSH || !WebhookSecurity.tokenEquals(hook.token, token))
            return Reply(403, """{"ok":false,"error":"token inválido"}""")
        if (!hook.enabled) return Reply(503, """{"ok":false,"error":"webhook pausado no app"}""")
        if (body.size > HubWebhook.MAX_PAYLOAD_BYTES) return Reply(413, """{"ok":false,"error":"payload maior que ${HubWebhook.MAX_PAYLOAD_BYTES / 1024} KB"}""")
        if (!WebhookSecurity.signatureOk(hook.hmacSecret, body, signature)) return Reply(401, """{"ok":false,"error":"assinatura HMAC ausente ou inválida (X-Fluwy-Signature: sha256=<hex>)"}""")
        if (!limiter.allow("push|" + hook.slug, hook.ratePerMinute, now)) return Reply(429, """{"ok":false,"error":"muitas chamadas; tente em instantes"}""")
        val o = runCatching { Json.parseToJsonElement(body.decodeToString()) as? JsonObject }.getOrNull()
            ?: return Reply(400, """{"ok":false,"error":"corpo precisa ser um objeto JSON"}""")
        return Reply(200, """{"ok":true}""", o)
    }
}
