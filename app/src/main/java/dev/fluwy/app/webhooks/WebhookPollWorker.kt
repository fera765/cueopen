package dev.fluwy.app.webhooks

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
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
 * Origem "poll": verifica a fonte (Web API do Hub ou ação de leitura de conector) a cada X min e gera um evento por
 * item NOVO (TriggerLogic: diff por id/hash; a 1ª verificação só registra a linha de base).
 */
class WebhookPollWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as FluwyApp
        if (dev.fluwy.app.AppExit.exited(app)) return Result.success()
        poll(app, inputData.getString("slug") ?: return Result.failure())
        return Result.success()
    }

    companion object {
        private val locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
        private fun work(slug: String) = "hubhook-poll-$slug"

        fun sync(ctx: Context, h: HubWebhook) {
            val wm = WorkManager.getInstance(ctx)
            if (h.origin != HubWebhook.ORIGIN_POLL || !h.enabled) { wm.cancelUniqueWork(work(h.slug)); return }
            wm.enqueueUniquePeriodicWork(work(h.slug), ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<WebhookPollWorker>(h.intervalMinutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
                    .setInputData(workDataOf("slug" to h.slug)).build())
        }

        fun cancel(ctx: Context, slug: String) = WorkManager.getInstance(ctx).cancelUniqueWork(work(slug))
        fun runNow(ctx: Context, slug: String) = WorkManager.getInstance(ctx).enqueue(OneTimeWorkRequestBuilder<WebhookPollWorker>().setInputData(workDataOf("slug" to slug)).build())

        /** Uma verificação; devolve um resumo legível. */
        suspend fun poll(app: FluwyApp, slug: String): String = locks.getOrPut(slug) { Mutex() }.withLock {
            val h = WebhookHub.find(app, slug) ?: return "webhook não existe"
            if (!h.enabled || h.origin != HubWebhook.ORIGIN_POLL) return "pausado"
            val now = System.currentTimeMillis()
            val items = runCatching {
                val input = runCatching { Json.parseToJsonElement(h.input) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
                val out = if (h.pollKind == "webapi") {
                    val api = WebApiHub.find(app, h.webApiSlug)?.takeIf { it.enabled } ?: error("Web API ${h.webApiSlug} não existe ou está desligada")
                    if (api.sensitive) error("Web API ${h.webApiSlug} é ação externa; poll só usa leitura")
                    WebApiHub.call(app, api, input).also { if (!it.contains("\"ok\":true")) error(it.take(300)) }
                } else {
                    HubConnectors.run(app.store, h.piece, h.action, input, h.connection, full = true)
                        .also { if (it.startsWith("ERRO") || it.trimStart().startsWith("❌") || it.trimStart().startsWith("⏳")) error(it.take(300)) }
                }
                TriggerLogic.items(TriggerLogic.payload(out)).filterIsInstance<JsonObject>()
            }.getOrElse { e ->
                val msg = WebhookSecurity.redact(e.message.orEmpty()).take(300)
                WebhookHub.persist(app, h.copy(lastPollAt = now, lastError = msg))
                ErrorLog.log("webhooks", "poll falhou ($slug): $msg")
                return "erro: $msg"
            }
            val d = TriggerLogic.diff(items, h.seen, "")
            if (!h.baselineDone) {
                WebhookHub.persist(app, h.copy(seen = d.seen, baselineDone = true, lastPollAt = now, lastError = ""))
                return "linha de base registrada (${items.size} itens já existentes)"
            }
            WebhookHub.persist(app, h.copy(seen = d.seen, lastPollAt = now, lastError = ""))
            d.fresh.take(50).forEach { WebhookHub.ingest(app, slug, it as JsonObject, "poll") }
            if (d.fresh.isEmpty()) "sem novidades" else "${d.fresh.size} evento(s) novo(s)"
        }
    }
}
