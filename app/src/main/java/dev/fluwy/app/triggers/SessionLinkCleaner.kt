package dev.fluwy.app.triggers

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.webhooks.SessionLinkCleanup
import dev.fluwy.app.webhooks.SessionLinkCleanup.Link
import dev.fluwy.app.webhooks.WebhookHub

/** Aplica [SessionLinkCleanup]: na exclusão de um chat e na inicialização (órfãos de exclusões antigas). */
object SessionLinkCleaner {
    /** [deleted] = sessões que acabaram de ser apagadas; null = varre órfãos contra as sessões existentes. */
    fun run(app: FluwyApp, deleted: Set<String>? = null) = runCatching {
        val live = app.store.state.value.sessions.map { it.id }.toSet()
        // Varredura sem lista de sessões carregada (estado ainda vazio) não apaga nada.
        if (deleted == null && live.isEmpty()) return@runCatching
        val gone: (String) -> Boolean = { id -> if (deleted != null) id in deleted else id !in live }
        val q = WebhookHub.queue(app)
        val flowSlugs = dev.fluwy.app.workflow.WorkflowStore.flows.value.flatMap { w -> w.nodes.mapNotNull { it.config["webhook"]?.trim() } }.toSet()
        val p = SessionLinkCleanup.plan(gone,
            q.state().chatTriggers.map { Link(it.id, it.sessionId, it.slug) },
            TriggerStore.load(app).map { Link(it.id, it.sessionId) },
            app.store.state.value.scheduled.map { Link(it.id, it.sourceSessionId) },
            q.state().hooks.map { it.slug }, flowSlugs)
        if (p.empty) return@runCatching
        p.chatTriggerIds.forEach { q.removeChatTrigger(it) }
        p.pollTriggerIds.forEach { TriggerEngine.cancel(app, it); TriggerStore.remove(app, it) }
        p.scheduledIds.forEach { dev.fluwy.app.scheduler.Scheduler.cancel(app, it); app.store.deleteScheduled(it) }
        p.hookSlugs.forEach { WebhookHub.remove(app, it) }
        dev.fluwy.app.webhooks.WebhookAudit.log("limpeza de gatilhos de chats apagados: chat=${p.chatTriggerIds.size} poll=${p.pollTriggerIds.size} agenda=${p.scheduledIds.size} webhooks=${p.hookSlugs.joinToString()}")
    }.onFailure { dev.fluwy.app.diag.ErrorLog.log("triggers", it, "Limpeza de gatilhos de chats apagados") }
}
