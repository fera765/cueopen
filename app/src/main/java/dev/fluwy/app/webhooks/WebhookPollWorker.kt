package dev.fluwy.app.webhooks

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.browser.WebApiHub
import dev.fluwy.app.connectors.HubConnectors
import dev.fluwy.app.diag.ErrorLog
import dev.fluwy.app.triggers.TriggerLogic
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.TimeUnit

/**
 * Origem "poll". A verificação ([poll]) roda no loop contínuo ([WebhookPollLoop], dentro do serviço em primeiro plano).
 * Este Worker é só a REDE DE SEGURANÇA (watchdog a cada 15 min): religa o hub/loop se o processo voltou sem ele e
 * roda direto os webhooks atrasados. Gera um evento por item NOVO (TriggerLogic.diff; a 1ª verificação só registra a base).
 */
class WebhookPollWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as FluwyApp
        if (dev.fluwy.app.AppExit.exited(app)) return Result.success()
        runCatching { WebhookHub.start(app) }
        WebhookPollLoop.sync(app)
        val now = System.currentTimeMillis()
        WebhookHub.all(app).filter { it.enabled && it.origin == HubWebhook.ORIGIN_POLL && WebhookPollPolicy.overdue(it, now) && !WebhookPollLoop.alive(it.slug) && WebhookHub.hasConsumers(app, it.slug) }
            .forEach { runCatching { poll(app, it.slug) } }
        return Result.success()
    }

    companion object {
        private val locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
        private const val WATCHDOG = "hubhook-watchdog"
        private fun legacyWork(slug: String) = "hubhook-poll-$slug"

        /** Watchdog único (só existe enquanto houver webhook de poll ativo). */
        fun ensureWatchdog(ctx: Context, any: Boolean) {
            val wm = WorkManager.getInstance(ctx)
            if (!any) { wm.cancelUniqueWork(WATCHDOG); return }
            wm.enqueueUniquePeriodicWork(WATCHDOG, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WebhookPollWorker>(15, TimeUnit.MINUTES).build())
        }

        /** Remove o agendamento antigo (1 worker de 15 min por webhook). */
        fun cancel(ctx: Context, slug: String) = WorkManager.getInstance(ctx).cancelUniqueWork(legacyWork(slug))

        data class Outcome(val ok: Boolean, val summary: String, val retryAfterMs: Long? = null)

        /** Uma verificação; grava estado/próxima execução e devolve um resumo legível. */
        suspend fun poll(app: FluwyApp, slug: String): String = pollOutcome(app, slug).summary

        suspend fun pollOutcome(app: FluwyApp, slug: String): Outcome = locks.getOrPut(slug) { Mutex() }.withLock {
            val h = WebhookHub.find(app, slug) ?: return Outcome(false, "webhook não existe")
            if (!h.enabled || h.origin != HubWebhook.ORIGIN_POLL) return Outcome(false, "pausado")
            val q = WebhookHub.queue(app)
            val now = System.currentTimeMillis()
            q.updateHook(slug) { it.copy(pollStatus = "verificando") }; WebhookHub.touch()
            val items = runCatching {
                val input0 = runCatching { Json.parseToJsonElement(h.input) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
                val out = if (h.pollKind == "webapi") {
                    val api = WebApiHub.find(app, h.webApiSlug)?.takeIf { it.enabled } ?: error("Web API ${h.webApiSlug} não existe ou está desligada")
                    if (api.sensitive) error("Web API ${h.webApiSlug} é ação externa; poll só usa leitura")
                    WebApiHub.call(app, api, input0).also { if (!it.contains("\"ok\":true")) error(it.take(400)) }
                } else {
                    val input = if (h.baselineDone) WebhookPollPolicy.incrementalInput(h.piece, input0, h.cursorSec) else input0
                    HubConnectors.run(app.store, h.piece, h.action, input, h.connection, full = true)
                        .also { if (it.startsWith("ERRO") || it.trimStart().startsWith("❌") || it.trimStart().startsWith("⏳")) error(it.take(400)) }
                }
                TriggerLogic.items(TriggerLogic.payload(out)).filterIsInstance<JsonObject>()
            }.getOrElse { e ->
                val raw = e.message.orEmpty()
                val msg = WebhookSecurity.redact(raw).take(300)
                val ra = WebhookPollPolicy.retryAfterMs(raw)
                val nx = WebhookPollPolicy.next(h, now, ok = false, retryAfterMs = ra)
                q.updateHook(slug) { it.copy(lastPollAt = now, lastError = msg, failures = it.failures + 1, nextPollAt = nx.at,
                    retryUntil = if (ra != null) nx.at else 0, pollStatus = nx.status) }
                WebhookHub.touch()
                ErrorLog.log("webhooks", "poll falhou ($slug, falha ${h.failures + 1}): $msg")
                runCatching { dev.fluwy.app.agent.learning.TuneHooks.onPoll(slug, false, raw) }
                return Outcome(false, "erro: $msg", ra)
            }
            runCatching { dev.fluwy.app.agent.learning.TuneHooks.onPoll(slug, true, "") }
            val d = TriggerLogic.diff(items, h.seen, "")
            val nx = WebhookPollPolicy.next(h, now, ok = true, retryAfterMs = null)
            q.updateHook(slug) { it.copy(seen = d.seen, baselineDone = true, lastPollAt = now, lastError = "", failures = 0, retryUntil = 0,
                nextPollAt = nx.at, pollStatus = nx.status, cursorSec = now / 1000) }
            WebhookHub.touch()
            if (!h.baselineDone) return Outcome(true, "linha de base registrada (${items.size} itens já existentes)")
            d.fresh.take(50).forEach { WebhookHub.ingest(app, slug, it as JsonObject, "poll") }
            Outcome(true, if (d.fresh.isEmpty()) "sem novidades" else "${d.fresh.size} evento(s) novo(s)")
        }
    }
}
