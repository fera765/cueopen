package dev.fluwy.app.webhooks

import kotlinx.serialization.json.JsonElement

/**
 * Roteamento evento → destinos: nós "Webhook do API Hub" de fluxos ativos (config webhook=<slug>, filtro opcional)
 * e gatilhos de chat ativos cujo filtro casa com o payload. Puro (JVM).
 */
object WebhookRouter {
    data class FlowNode(val workflowId: String, val nodeId: String, val enabled: Boolean, val slug: String, val filter: WebhookFilter = WebhookFilter())

    fun targets(slug: String, payload: JsonElement, flows: List<FlowNode>, chats: List<ChatWebhookTrigger>): List<String> =
        flows.filter { it.enabled && it.slug == slug && WebhookFilterLogic.matches(it.filter, payload) }.map { "flow:${it.workflowId}:${it.nodeId}" } +
            chats.filter { it.enabled && it.slug == slug && WebhookFilterLogic.matches(it.filter, payload) }.map { "chat:${it.id}" }

    /** Id do evento: campo id/messageId/... do payload, senão hash do conteúdo (mesma regra dos gatilhos). */
    fun eventId(payload: JsonElement): String = dev.fluwy.app.triggers.TriggerLogic.itemKey(payload)
}
