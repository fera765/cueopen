package dev.fluwy.app.triggers

import android.content.Context
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.MissedPolicy
import dev.fluwy.app.triggers.FireWatchdog.Expect
import dev.fluwy.app.triggers.FireWatchdog.Fix
import dev.fluwy.app.triggers.FireWatchdog.Kind
import dev.fluwy.app.webhooks.HubWebhook
import dev.fluwy.app.webhooks.WebhookHub
import kotlinx.coroutines.launch

/**
 * Aplica [FireWatchdog] aos gatilhos reais: agendas (alarme exato + WorkManager), gatilhos de horário dos fluxos,
 * poll de webhooks (Web API/conector), gatilhos clássicos e o escutador do WhatsApp. Roda no boot, após atualização
 * do app, mudança de hora/fuso, no worker periódico de 15 min e no laço de saúde do Hub (30 s). Cada correção vai
 * para o diagnóstico (ErrorLog + auditoria de webhooks).
 */
object TriggerWatchdog {
    @Volatile private var lastSweep = 0L

    fun sweep(ctx: Context, minGapMs: Long = 25_000) = runCatching {
        val now = System.currentTimeMillis()
        if (now - lastSweep < minGapMs) return@runCatching
        lastSweep = now
        val app = ctx.applicationContext as? FluwyApp ?: return@runCatching
        if (dev.fluwy.app.AppExit.exited(app)) return@runCatching
        warnExact(app)
        val exp = expectations(app)
        val verdicts = FireWatchdog.check(exp, now)
        if (verdicts.isEmpty()) return@runCatching
        var scheduleSync = false
        for (v in verdicts) {
            runCatching {
                when (v.kind) {
                    Kind.SCHEDULE -> scheduleSync = true
                    Kind.WORKFLOW -> {
                        val (wf, node) = v.id.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                        val n = dev.fluwy.app.workflow.WorkflowStore.flows.value.firstOrNull { it.id == wf }?.nodes?.firstOrNull { it.id == node } ?: return@runCatching
                        if (v.fix == Fix.CATCH_UP) dev.fluwy.app.workflow.WorkflowScheduler.fireNow(app, wf, node)
                        else dev.fluwy.app.workflow.WorkflowScheduler.scheduleNext(app, wf, n)
                    }
                    Kind.POLL -> dev.fluwy.app.webhooks.WebhookPollLoop.sync(app)
                    Kind.CLASSIC -> {
                        val t = TriggerStore.get(app, v.id) ?: return@runCatching
                        TriggerEngine.schedule(app, t)
                        if (v.fix == Fix.CATCH_UP) app.applicationScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { TriggerEngine.check(app, t.id) } }
                    }
                    Kind.LISTENER -> dev.fluwy.app.browser.WhatsAppHub.start(app)
                }
            }.onFailure { dev.fluwy.app.diag.ErrorLog.log("watchdog", it, "correção ${v.kind} ${v.id}") }
            dev.fluwy.app.diag.ErrorLog.log("watchdog", "${v.kind} ${v.id}: ${v.reason} → ${v.fix}")
            dev.fluwy.app.webhooks.WebhookAudit.log("watchdog: ${v.kind} ${v.id}: ${v.reason} → ${v.fix}")
        }
        if (scheduleSync) dev.fluwy.app.scheduler.Scheduler.syncAll(app)
    }.onFailure { dev.fluwy.app.diag.ErrorLog.log("watchdog", it, "varredura de gatilhos") }

    @Volatile private var exactWarned = false
    /** Sem SCHEDULE_EXACT_ALARM os alarmes viram inexatos (o Doze pode atrasar): registra uma vez no diagnóstico. */
    private fun warnExact(ctx: Context) {
        if (exactWarned || android.os.Build.VERSION.SDK_INT < 31) return
        val am = ctx.getSystemService(android.app.AlarmManager::class.java) ?: return
        if (!am.canScheduleExactAlarms()) { exactWarned = true; dev.fluwy.app.diag.ErrorLog.log("watchdog", "Permissão de alarmes exatos desligada: horários podem atrasar no modo Doze (Ajustes › Alarmes e lembretes).") }
    }

    internal fun expectations(app: FluwyApp): List<Expect> {
        val out = mutableListOf<Expect>()
        val now = System.currentTimeMillis()
        // Só entra o que TEM próximo disparo calculável (agenda única já executada ou config inválida não gera ruído).
        app.store.state.value.scheduled.filter { it.nextRunAt != null || dev.fluwy.app.scheduler.ScheduleCalc.next(it, now) != null }.forEach { t ->
            out += Expect(t.id, Kind.SCHEDULE, t.enabled, t.nextRunAt, t.lastRunAt, catchUp = t.missedPolicy == MissedPolicy.RUN_ONCE)
        }
        dev.fluwy.app.workflow.WorkflowStore.flows.value.filter { it.enabled }.forEach { w ->
            w.nodes.filter { it.type == "trigger_schedule" }.forEach { n ->
                val st = dev.fluwy.app.workflow.WfScheduleState.get(app, w.id, n.id)
                val next = st.next.takeIf { st.sig == n.config.toSortedMap().toString() }
                if (next == null && dev.fluwy.app.workflow.WfLogic.nextFire(n.config, now, lastFire = st.last) == null) return@forEach
                out += Expect(w.id + "|" + n.id, Kind.WORKFLOW, true, next, st.last)
            }
        }
        WebhookHub.all(app).filter { it.enabled && it.origin == HubWebhook.ORIGIN_POLL && WebhookHub.hasConsumers(app, it.slug) }.forEach { h ->
            out += Expect(h.slug, Kind.POLL, true, h.nextPollAt, h.lastPollAt, dev.fluwy.app.webhooks.WebhookPollPolicy.intervalMs(h),
                alive = dev.fluwy.app.webhooks.WebhookPollLoop.alive(h.slug))
        }
        TriggerStore.load(app).forEach { t ->
            out += Expect(t.id, Kind.CLASSIC, t.enabled, lastFired = t.lastRunAt, intervalMs = t.intervalMinutes.coerceAtLeast(15) * 60_000L)
        }
        if (WebhookHub.wantsWhatsApp(app)) out += Expect("whatsapp", Kind.LISTENER, alive = dev.fluwy.app.browser.WhatsAppHub.status.value != "desligado")
        return out
    }
}
