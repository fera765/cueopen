package dev.fluwy.app.triggers

import android.content.Context
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.webhooks.HubWebhook
import dev.fluwy.app.webhooks.WebhookFilterLogic
import dev.fluwy.app.webhooks.WebhookHub

/**
 * Fonte única de LEITURA dos gatilhos: junta os gatilhos de webhook dos chats (WebhookQueue — push, poll de Web
 * API/conector, WhatsApp), os gatilhos clássicos (TriggerStore — conector/página) e as agendas com chat de origem.
 * A tela (Agenda › Gatilhos) e as ferramentas do chat (trigger_list, chat_webhook_trigger list, webhook_list) leem daqui,
 * então nunca divergem. O vínculo com a conversa usa [TriggerSessions] (id completo, conversa dona).
 */
object TriggerRegistry {
    fun all(ctx: Context): List<TriggerView> {
        val app = ctx.applicationContext as? FluwyApp
        val hooks = runCatching { WebhookHub.all(ctx) }.getOrDefault(emptyList()).associateBy { it.slug }
        val waStatus = runCatching { dev.fluwy.app.browser.WhatsAppHub.status.value }.getOrDefault("")
        val live = app?.store?.state?.value?.sessions?.map { it.id }?.toSet().orEmpty()
        fun missing(sid: String?) = app != null && live.isNotEmpty() && !sid.isNullOrBlank() && TriggerSessions.resolve(sid, live) == null
        val chats = runCatching { WebhookHub.queue(ctx).state().chatTriggers }.getOrDefault(emptyList()).map { t ->
            val h = hooks[t.slug]
            val err = when {
                missing(t.sessionId) -> "conversa não encontrada"
                t.lastError.isNotBlank() -> t.lastError
                h == null -> "webhook ${t.slug} não existe"
                !h.enabled -> "webhook ${t.slug} desligado"
                t.slug == HubWebhook.WHATSAPP_SLUG && waStatus.startsWith("erro") -> "WhatsApp: $waStatus"
                h.lastError.isNotBlank() -> h.lastError
                else -> null
            }
            val kind = when { t.slug == HubWebhook.WHATSAPP_SLUG -> "whatsapp"; h?.origin == HubWebhook.ORIGIN_POLL -> "poll:" + (h.pollKind.ifBlank { "connector" }); else -> "webhook" }
            TriggerView(t.id, kind, (h?.name ?: t.slug) + " · " + WebhookFilterLogic.summary(t.filter), t.sessionId, t.enabled,
                lastEventAt = t.lastEventAt ?: h?.lastEventAt, lastFiredAt = t.firedAt.maxOrNull(), fired = t.fired, error = err,
                detail = if (t.slug == HubWebhook.WHATSAPP_SLUG) "escutador: ${waStatus.ifBlank { "parado" }}" else "")
        }
        val classic = runCatching { TriggerStore.load(ctx) }.getOrDefault(emptyList()).map { t ->
            TriggerView(t.id, t.source, t.name, t.sessionId, t.enabled, lastEventAt = t.lastEventAt, lastFiredAt = t.lastEventAt,
                fired = t.history.sumOf { it.count }, error = if (missing(t.sessionId)) "conversa não encontrada" else t.lastError,
                detail = "a cada ${t.intervalMinutes} min · última verificação ${TriggerStatus.time(t.lastRunAt)}")
        }
        val sched = app?.store?.state?.value?.scheduled.orEmpty().filter { !it.sourceSessionId.isNullOrBlank() }.map { s ->
            TriggerView(s.id, "agenda", s.title, s.sourceSessionId, s.enabled, lastFiredAt = s.lastRunAt, fired = s.runs.size,
                error = if (s.lastFailed) "última execução falhou" else null, detail = "próximo: ${TriggerStatus.time(s.nextRunAt)}")
        }
        return chats + classic + sched
    }

    /** Gatilhos desta conversa (aceita id curto e conversa de worker/membro: casa pela conversa dona). */
    fun forSession(ctx: Context, sessionId: String): List<TriggerView> {
        val app = ctx.applicationContext as? FluwyApp
        val known = app?.store?.state?.value?.sessions?.map { it.id }.orEmpty()
        val parent: (String) -> String? = { id -> app?.store?.session(id)?.squadParentId }
        return all(ctx).filter { TriggerSessions.sameScope(it.sessionId, sessionId, known, parent) }
    }

    /** Id canônico para gravar um gatilho novo desta conversa. */
    fun canonicalSession(ctx: Context, sessionId: String): String {
        val app = ctx.applicationContext as? FluwyApp ?: return sessionId
        return TriggerSessions.canonical(sessionId, app.store.state.value.sessions.map { it.id }) { app.store.session(it)?.squadParentId }
    }

    fun mine(ctx: Context, sessionId: String, triggerSid: String?): Boolean {
        val app = ctx.applicationContext as? FluwyApp ?: return triggerSid == sessionId
        return TriggerSessions.sameScope(triggerSid, sessionId, app.store.state.value.sessions.map { it.id }) { app.store.session(it)?.squadParentId }
    }
}
