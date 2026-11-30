package dev.fluwy.app.webhooks

import android.content.Context
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.PromptContextPolicy
import dev.fluwy.app.notify.NotificationCenter
import dev.fluwy.app.prompts.Prompts

/**
 * Acorda a sessão de um gatilho de chat com os eventos acumulados (coalescidos numa mensagem só).
 * O payload entra como DADO NÃO CONFIÁVEL (untrustedBlock) — nunca como instrução — e a mensagem lembra
 * que ações externas exigem a aprovação do usuário.
 */
internal object WebhookChatWake {
    fun deliver(ctx: Context, qq: WebhookQueue, triggerId: String, list: List<WebhookDelivery>, now: Long) {
        val t = qq.state().chatTriggers.firstOrNull { it.id == triggerId }
        if (t == null || !t.enabled) { WebhookAudit.log("chat: gatilho $triggerId ausente/pausado; ${list.size} entrega(s) descartada(s)"); list.forEach(qq::done); return }
        when (val d = StormGuard.decide(t, now)) {
            is StormGuard.Decision.Defer -> { WebhookAudit.log("chat: gatilho ${t.id} adiado ${(d.atMs - now) / 1000} s (agrupamento/teto por hora)"); qq.defer(list, d.atMs); return }
            StormGuard.Decision.FireNow -> Unit
        }
        val app = ctx.applicationContext as FluwyApp
        if (app.store.session(t.sessionId) == null) { WebhookAudit.log("chat: sessão ${t.sessionId.take(8)} não existe mais; gatilho ${t.id} removido"); qq.removeChatTrigger(t.id); return }
        val events = list.mapNotNull { qq.event(it.slug, it.eventId) }.sortedBy { it.receivedAt }
        if (events.isEmpty()) { list.forEach(qq::done); return }
        val hook = qq.hook(t.slug)
        val data = events.takeLast(10).joinToString("\n") { e -> "{\"id\":" + kotlinx.serialization.json.JsonPrimitive(e.id) + ",\"recebido_em\":\"" + java.time.Instant.ofEpochMilli(e.receivedAt) + "\",\"payload\":" + e.payload.take(2_000) + "}" }
        val msg = Prompts.render("webhook.chat_wake", mapOf(
            "webhook" to (hook?.name ?: t.slug), "slug" to t.slug, "count" to events.size,
            "condition" to WebhookFilterLogic.summary(t.filter), "instruction" to t.instruction.ifBlank { t.condition },
            "events" to PromptContextPolicy.untrustedBlock("webhook_events", data, 16_000),
            "more" to (if (events.size > 10) "\n… e mais ${events.size - 10} evento(s)." else "")))
        // Grava a entrega ANTES de enviar: se o envio falhar, o erro volta para a fila (retry); se der certo, não repete.
        qq.upsertChatTrigger(StormGuard.record(t, now))
        runCatching { dev.fluwy.app.sandbox.SandboxService.start(app, "Webhook acordou uma conversa") }
        app.agent.sendOrQueue(t.sessionId, msg)
        WebhookAudit.log("chat: sessão ${t.sessionId.take(8)} acordada pelo gatilho ${t.id} com ${events.size} evento(s)")
        list.forEach(qq::done)
        android.util.Log.i("FluwyWebhook", "chat acordado gatilho=${t.id} slug=${t.slug} eventos=${events.size}")
        NotificationCenter.post("⚡ ${hook?.name ?: t.slug}", "${events.size} evento(s) acordaram a conversa", NotificationCenter.Priority.LOW,
            NotificationCenter.Category.TRIGGER, t.sessionId, dedupeKey = "hubhook|${t.id}|${events.last().id}")
    }
}
