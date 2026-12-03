package dev.fluwy.app.webhooks

import kotlinx.serialization.json.JsonElement

/**
 * Auditoria ponta a ponta dos webhooks no ActivityLog (vai para o diagnóstico): evento recebido, para cada destino
 * se casou ou não e por quê, sessão acordada/adiada. Sem segredos: tokens redigidos, payload nunca é gravado.
 */
object WebhookAudit {
    fun short(id: String) = WebhookSecurity.redact(id).take(40)

    fun log(line: String) {
        val l = WebhookSecurity.redact(line).take(600)
        runCatching { dev.fluwy.app.diag.ActivityLog.write("webhook", l) }
        runCatching { android.util.Log.i("FluwyWebhook", l) }
    }

    /** Linhas de roteamento (puro, testável). */
    fun routingLines(slug: String, source: String, id: String, payload: JsonElement, flows: List<WebhookRouter.FlowNode>,
                     chats: List<ChatWebhookTrigger>, targets: List<String>): List<String> {
        val out = mutableListOf("evento recebido slug=$slug origem=$source id=${short(id)} destinos=${targets.size}")
        chats.filter { it.slug == slug }.forEach { t ->
            val why = if (!t.enabled) "gatilho pausado" else WebhookFilterLogic.explain(t.filter, payload)
            out += "  chat gatilho=${t.id} sess=${t.sessionId.take(8)}: " + (if (why == null) "CASOU (${WebhookFilterLogic.summary(t.filter)})" else "não casou — $why")
        }
        flows.filter { it.slug == slug }.forEach { n ->
            val why = if (!n.enabled) "fluxo desativado" else WebhookFilterLogic.explain(n.filter, payload)
            out += "  fluxo ${n.workflowId.take(8)}/${n.nodeId.take(8)}: " + (if (why == null) "CASOU" else "não casou — $why")
        }
        if (chats.none { it.slug == slug } && flows.none { it.slug == slug }) out += if (slug == HubWebhook.WHATSAPP_SLUG) "  nenhum gatilho de chat ou fluxo \"Webhook do API Hub\" usa este webhook (fluxos trigger_whatsapp: ver linhas \"fluxo whatsapp\")"
            else "  nenhum gatilho de chat ou fluxo usa este webhook"
        return out
    }

    fun routing(slug: String, source: String, id: String, payload: JsonElement, flows: List<WebhookRouter.FlowNode>, chats: List<ChatWebhookTrigger>, targets: List<String>) =
        routingLines(slug, source, id, payload, flows, chats, targets).forEach(::log)
}
