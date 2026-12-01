package dev.fluwy.app.webhooks

import android.os.PowerManager
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.diag.ErrorLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Loop contínuo dos webhooks de poll: uma corrotina por webhook, no processo mantido vivo pelo serviço em primeiro
 * plano (SandboxService, o mesmo do WhatsApp/browser). Intervalo do webhook (padrão 60 s, mínimo 15 s), backoff com
 * jitter e Retry-After vindos de [WebhookPollWorker.pollOutcome]; pausa por economia de bateria só se configurada.
 * Retomado em [WebhookHub.start] (abrir o app, boot, reinício do processo) e vigiado pelo watchdog do WorkManager.
 */
internal object WebhookPollLoop {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val wakes = ConcurrentHashMap<String, Channel<Unit>>()

    fun alive(slug: String) = jobs[slug]?.isActive == true

    /** Acorda o loop do webhook para verificar agora (botão "Verificar agora", mudança de config). */
    fun pokeNow(slug: String) { wakes[slug]?.trySend(Unit) }

    @Synchronized fun sync(app: FluwyApp) {
        val active = WebhookHub.all(app).filter { it.enabled && it.origin == HubWebhook.ORIGIN_POLL }.map { it.slug }.toSet()
        jobs.keys.filter { it !in active }.forEach { jobs.remove(it)?.cancel(); wakes.remove(it) }
        active.forEach { slug ->
            if (jobs[slug]?.isActive == true) return@forEach
            val ch = Channel<Unit>(Channel.CONFLATED); wakes[slug] = ch
            jobs[slug] = scope.launch { run(app, slug, ch) }
        }
        if (active.isNotEmpty()) runCatching { dev.fluwy.app.sandbox.SandboxService.start(app, "Webhooks ativos") }
        runCatching { WebhookPollWorker.ensureWatchdog(app, active.isNotEmpty()) }
    }

    private fun powerSave(app: FluwyApp) = runCatching { app.getSystemService(PowerManager::class.java).isPowerSaveMode }.getOrDefault(false)

    private suspend fun run(app: FluwyApp, slug: String, wake: Channel<Unit>) {
        while (scope.isActive) {
            val h = WebhookHub.find(app, slug) ?: break
            if (!h.enabled || h.origin != HubWebhook.ORIGIN_POLL) break
            val now = System.currentTimeMillis()
            if (WebhookPollPolicy.pausedByBattery(h, powerSave(app))) {
                if (h.pollStatus != "pausado (bateria)") { WebhookHub.queue(app).updateHook(slug) { it.copy(pollStatus = "pausado (bateria)", nextPollAt = null) }; WebhookHub.touch() }
                withTimeoutOrNull(60_000) { wake.receive() }
                continue
            }
            // Sem gatilho/fluxo usando o webhook: não verifica (o diag mostrou Gmail a cada minuto disputando a única aba
            // das Web APIs). A linha de base é refeita quando um consumidor aparecer, sem rajada de eventos antigos.
            if (WebhookPollPolicy.idle(WebhookHub.hasConsumers(app, slug))) {
                if (h.pollStatus != WebhookPollPolicy.IDLE_STATUS) { WebhookHub.queue(app).updateHook(slug) { it.copy(pollStatus = WebhookPollPolicy.IDLE_STATUS, baselineDone = false, nextPollAt = null) }; WebhookHub.touch() }
                val poked = withTimeoutOrNull(60_000) { wake.receive(); true } == true
                if (poked) runCatching { WebhookPollWorker.pollOutcome(app, slug) }
                continue
            }
            val due = maxOf(h.nextPollAt ?: 0L, h.retryUntil)
            if (due > now) {
                // Acordado antes da hora (Verificar agora): roda já, exceto quando a fonte pediu espera (Retry-After).
                val poked = withTimeoutOrNull((due - now).coerceAtMost(60_000)) { wake.receive(); true } == true
                if (!poked || h.retryUntil > System.currentTimeMillis()) continue
            }
            runCatching { WebhookPollWorker.pollOutcome(app, slug) }.onFailure {
                ErrorLog.log("webhooks", it, "loop de poll ($slug)")
                delay(WebhookPollPolicy.backoffMs(WebhookPollPolicy.intervalMs(h), 3))
            }
        }
        kotlinx.coroutines.currentCoroutineContext()[Job]?.let { jobs.remove(slug, it) }
    }
}
