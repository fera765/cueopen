package dev.fluwy.app.triggers

import android.content.Context
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.triggers.NewTriggerLogic.Source
import dev.fluwy.app.webhooks.ChatWebhookTrigger
import dev.fluwy.app.webhooks.HubWebhook
import dev.fluwy.app.webhooks.WebhookAudit
import dev.fluwy.app.webhooks.WebhookFilterLogic
import dev.fluwy.app.webhooks.WebhookHub
import dev.fluwy.app.webhooks.WebhookSchema

/**
 * Salva o rascunho do modal "Novo gatilho":
 * webhook → gatilho de chat no webhook escolhido; Web API/conector → webhook de poll contínuo + gatilho de chat;
 * página web → gatilho clássico (agendador do Android).
 */
object NewTriggerSave {
    /** Prévia do filtro gerado da condição em texto. */
    fun preview(ctx: Context, d: NewTriggerLogic.Draft): String {
        if (d.condition.isBlank()) return "Sem condição: qualquer evento novo acorda a conversa."
        val fields = if (d.source == Source.WEBHOOK) WebhookHub.find(ctx, d.target)?.let { WebhookSchema.fields(WebhookHub.schemaOf(it)).map { f -> f.first } }.orEmpty() else emptyList()
        return "Filtro: " + WebhookFilterLogic.summary(WebhookFilterLogic.parse(d.condition, fields))
    }

    suspend fun save(app: FluwyApp, d0: NewTriggerLogic.Draft): String {
        val d = d0.copy(sessionId = TriggerRegistry.canonicalSession(app, d0.sessionId))
        val agentId = app.store.session(d.sessionId)?.agentId
        if (d.source == Source.SITE) {
            val t = Trigger(name = d.name.trim(), sessionId = d.sessionId, agentId = agentId, source = "site", url = d.url.trim(),
                filter = d.condition.trim(), instruction = d.instruction.trim(), intervalMinutes = (d.intervalS / 60).coerceAtLeast(15))
            TriggerStore.upsert(app, t); TriggerEngine.schedule(app, t)
            return TriggerEngine.check(app, t.id)
        }
        val slug = if (d.source == Source.WEBHOOK) d.target else {
            val id = java.util.UUID.randomUUID().toString()
            val h = HubWebhook(slug = NewTriggerLogic.pollSlug(id), name = d.name.trim().take(60), description = "Criado pelo gatilho \"${d.name.trim()}\"",
                origin = HubWebhook.ORIGIN_POLL, eventSchema = "{\"type\":\"object\",\"properties\":{}}",
                pollKind = if (d.source == Source.WEBAPI) "webapi" else "connector",
                webApiSlug = if (d.source == Source.WEBAPI) d.target else "",
                piece = if (d.source == Source.CONNECTOR) d.target.substringBefore('|') else "",
                connection = if (d.source == Source.CONNECTOR) d.target.substringAfter('|', "") else "",
                action = d.action, input = (NewTriggerLogic.input(d.fields, d.values, d.advanced) ?: kotlinx.serialization.json.JsonObject(emptyMap())).toString(),
                intervalSeconds = d.intervalS)
            WebhookHub.save(app, h); h.slug
        }
        val h = WebhookHub.find(app, slug) ?: return "webhook não encontrado"
        val fields = WebhookSchema.fields(WebhookHub.schemaOf(h)).map { it.first }
        val t = ChatWebhookTrigger(sessionId = d.sessionId, slug = slug, condition = d.condition.trim().take(300),
            filter = WebhookFilterLogic.parse(d.condition.trim(), fields), instruction = d.instruction.trim().take(800))
        WebhookHub.queue(app).upsertChatTrigger(t); WebhookHub.kick()
        WebhookAudit.log("gatilho de chat criado (tela) id=${t.id} slug=$slug sess=${d.sessionId.take(8)} quando: ${WebhookFilterLogic.summary(t.filter)}")
        if (slug == HubWebhook.WHATSAPP_SLUG) runCatching { dev.fluwy.app.browser.WhatsAppHub.start(app) }
        return "ativo em ${h.name}"
    }
}
