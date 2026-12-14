package dev.fluwy.app.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.RunStatus
import dev.fluwy.app.data.ScheduledRun
import dev.fluwy.app.data.ScheduledTask
import dev.fluwy.app.data.now
import java.util.concurrent.TimeUnit

/**
 * Tarefas agendadas: cada agenda tem UM alarme (AlarmManager, exato quando permitido) no
 * próximo disparo calculado por [ScheduleCalc]. O alarme enfileira a execução como trabalho
 * único (`schedrun_<id>`, KEEP = nunca duas em paralelo) e já reagenda o seguinte.
 * [syncAll] (abertura do app, boot, a cada 15 min) recupera disparos perdidos conforme a política.
 */
object Scheduler {
    const val ACTION = "com.fluwy.bot.SCHEDULED_FIRE"
    const val EXTRA_ID = "id"
    private fun legacyName(id: String) = "sched_$id"
    private fun runName(id: String) = "schedrun_$id"

    private fun pi(ctx: Context, id: String): PendingIntent {
        val i = Intent(ctx, ScheduleAlarmReceiver::class.java).setAction(ACTION).putExtra(EXTRA_ID, id)
            .setData(android.net.Uri.parse("fluwy://sched/$id"))
        return PendingIntent.getBroadcast(ctx, id.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** (Re)calcula o próximo disparo, grava em `nextRunAt` e arma o alarme (ou cancela). */
    fun schedule(ctx: Context, t: ScheduledTask) {
        val app = ctx.applicationContext as? FluwyApp
        val next = if (t.enabled) ScheduleCalc.next(t, now() - 1) else null
        app?.store?.patchScheduled(t.id) { it.copy(nextRunAt = next) }
        arm(ctx, t.id, next)
    }

    internal fun arm(ctx: Context, id: String, at: Long?) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val p = pi(ctx, id)
        if (at == null) { am.cancel(p); return }
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    fun cancel(ctx: Context, id: String) {
        arm(ctx, id, null)
        val wm = WorkManager.getInstance(ctx)
        wm.cancelUniqueWork(legacyName(id))
        wm.cancelUniqueWork(runName(id))
        wm.cancelAllWorkByTag(legacyName(id))
    }

    /** Executa já (fora do horário). Se já houver execução ativa, é ignorado (dedup). */
    fun runNow(ctx: Context, id: String) = enqueueRun(ctx, id, manual = true)

    internal fun enqueueRun(ctx: Context, id: String, manual: Boolean) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(runName(id), ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ScheduledWorker>().setInputData(workDataOf("id" to id, "manual" to manual))
                .addTag(legacyName(id)).build())
    }

    /** Pausa (mantém histórico) ou retoma (recalcula o próximo disparo a partir de agora). */
    fun setEnabled(ctx: Context, id: String, on: Boolean) {
        val app = ctx.applicationContext as? FluwyApp ?: return
        app.store.patchScheduled(id) { it.copy(enabled = on) }
        app.store.state.value.scheduled.firstOrNull { it.id == id }?.let { schedule(ctx, it) }
    }

    /** Alinha todos os alarmes; aplica a política de disparos perdidos. */
    fun syncAll(ctx: Context) {
        val app = ctx.applicationContext as? FluwyApp ?: return
        val wm = WorkManager.getInstance(ctx)
        val t0 = now()
        app.store.state.value.scheduled.forEach { t ->
            wm.cancelUniqueWork(legacyName(t.id))  // migra agendas antigas do WorkManager periódico
            val w = ScheduleCalc.onWake(t, t0)
            if (w.runMissed) {
                enqueueRun(ctx, t.id, manual = false)
            } else if (t.enabled && t.nextRunAt != null && t.nextRunAt < t0 - ScheduleCalc.MISSED_GRACE_MS) {
                app.store.patchScheduled(t.id) { it.copy(runs = ScheduleCalc.appendRun(it.runs,
                    ScheduledRun(startedAt = t.nextRunAt, status = RunStatus.SKIPPED, error = "Disparo perdido (aparelho desligado ou em economia); pulado pela política."))) }
            }
            app.store.patchScheduled(t.id) { it.copy(nextRunAt = w.next) }
            arm(ctx, t.id, w.next)
        }
    }
}

/**
 * Candidatas proativas levantadas deterministicamente da revisão de sessões (sem chamada ao modelo,
 * custo zero de tokens). Só duas, ambas reversíveis e de baixo risco:
 * - decisão esperando há mais de 12 h → lembrete (notificação);
 * - tarefa travada em erro → rascunho de investigação (nota desativada na base de conhecimento).
 * O id carrega sessão + updatedAt: a mesma situação não é tratada duas vezes, e uma mudança
 * nova na sessão gera candidata nova. Quem decide executar/propor é a política do dev.fluwy.app.agent.ProactiveMaestro.
 */
private fun proactiveCandidates(app: FluwyApp, now: Long = now()): List<dev.fluwy.app.agent.ProactiveMaestro.Candidate> {
    val sessions = app.store.state.value.sessions.filter { s ->
        !dev.fluwy.app.data.FluwyChat.isFluwy(s.id) && s.sectionId == null && s.squadParentId == null &&
            !s.webApiBuilder && !s.connectorBuilder && !s.scriptBuilder &&
            !s.title.startsWith("[Worker ", ignoreCase = true) && !s.title.startsWith("[Workflow]")
    }
    val waiting = sessions
        .filter { it.status == dev.fluwy.app.data.SessionStatus.WAITING_USER && now - it.updatedAt >= 12 * 3_600_000L }
        .sortedBy { it.updatedAt }
        .map { s ->
            dev.fluwy.app.agent.ProactiveMaestro.Candidate(
                id = "lembrete:${s.id}:${s.updatedAt}",
                category = dev.fluwy.app.agent.ProactiveMaestro.Category.LEMBRETE.id,
                title = "Lembrar da decisão pendente em “${s.title.ifBlank { "Sem título" }}”",
                reason = "A conversa está esperando a sua decisão há mais de 12 horas.",
            )
        }
    val stuck = sessions
        .filter { it.status == dev.fluwy.app.data.SessionStatus.ERROR }
        .sortedBy { it.updatedAt }
        .map { s ->
            dev.fluwy.app.agent.ProactiveMaestro.Candidate(
                id = "rascunho:${s.id}:${s.updatedAt}",
                category = dev.fluwy.app.agent.ProactiveMaestro.Category.RASCUNHO.id,
                title = "Rascunho de investigação de “${s.title.ifBlank { "Sem título" }}”",
                reason = "A tarefa travou em erro; deixo um rascunho desativado com o contexto para você revisar.",
            )
        }
    return (waiting + stuck).take(10)
}

/**
 * Executor conservador do maestro: só as duas ações reversíveis de [proactiveCandidates], e só
 * se a categoria estiver de fato liberada (defesa em profundidade além da política). Qualquer
 * outra categoria não tem executor seguro aqui e falha sem fingir execução — vira proposta.
 * Nenhuma ação chama o modelo nem sai do aparelho.
 */
private fun executeProactive(
    app: FluwyApp,
    permission: dev.fluwy.app.agent.ProactiveMaestro.Permission,
    candidate: dev.fluwy.app.agent.ProactiveMaestro.Candidate,
): dev.fluwy.app.agent.ProactiveMaestro.Outcome {
    val category = dev.fluwy.app.agent.ProactiveMaestro.Category.of(candidate.category)
    if (category == null || category !in permission.allowed)
        return dev.fluwy.app.agent.ProactiveMaestro.Outcome(false, summary = "Categoria não liberada nas suas permissões proativas.")
    val sessionId = candidate.id.split(":").getOrNull(1)
    val session = app.store.state.value.sessions.firstOrNull { it.id == sessionId }
        ?: return dev.fluwy.app.agent.ProactiveMaestro.Outcome(false, summary = "A conversa dessa ação não existe mais.")
    return when (category) {
        dev.fluwy.app.agent.ProactiveMaestro.Category.LEMBRETE -> {
            dev.fluwy.app.notify.NotificationCenter.post(
                title = "Decisão pendente no Fluwy",
                text = "“${session.title.ifBlank { "Sem título" }}” está esperando a sua decisão.",
                priority = dev.fluwy.app.notify.NotificationCenter.Priority.NORMAL,
                category = dev.fluwy.app.notify.NotificationCenter.Category.QUESTION,
                sessionId = session.id,
                route = "chat/${session.id}",
                routeLabel = "Abrir a conversa",
                perChatFocus = true,
            )
            dev.fluwy.app.agent.ProactiveMaestro.Outcome(true, summary = "Lembrete enviado.")
        }
        dev.fluwy.app.agent.ProactiveMaestro.Category.RASCUNHO -> {
            val title = "Rascunho de investigação — ${session.title.ifBlank { "Sem título" }}"
            if (app.store.state.value.knowledge.any { it.title == title })
                return dev.fluwy.app.agent.ProactiveMaestro.Outcome(true, summary = "Rascunho já existia; não dupliquei.")
            val lastError = session.items.filterIsInstance<dev.fluwy.app.data.ChatItem.Error>()
                .lastOrNull()?.text?.take(600).orEmpty()
            app.store.upsertKnowledge(
                dev.fluwy.app.data.KnowledgeItem(
                    title = title,
                    content = buildString {
                        append("Rascunho criado pelo Fluwy proativo (desativado: não entra no contexto até você ativar).\n\n")
                        append("Conversa: ").append(session.title.ifBlank { "Sem título" }).append('\n')
                        if (lastError.isNotBlank()) append("Último erro: ").append(lastError).append('\n')
                        append("\nPróximos passos sugeridos: abrir a conversa, conferir o erro e pedir para continuar ou ajustar a abordagem.")
                    },
                    enabled = false,
                )
            )
            dev.fluwy.app.agent.ProactiveMaestro.Outcome(true, summary = "Rascunho salvo desativado na base de conhecimento.")
        }
        else -> dev.fluwy.app.agent.ProactiveMaestro.Outcome(false, summary = "Ainda não tenho um executor seguro para essa categoria; fica como proposta.")
    }
}

/** Alarme da agenda: enfileira a execução (dedup) e arma o próximo disparo imediatamente. */
class ScheduleAlarmReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (dev.fluwy.app.AppExit.exited(context)) return
        val id = intent.getStringExtra(Scheduler.EXTRA_ID) ?: return
        val app = context.applicationContext as? FluwyApp ?: return
        val t = app.store.state.value.scheduled.firstOrNull { it.id == id } ?: return Scheduler.arm(context, id, null)
        if (!t.enabled) return Scheduler.arm(context, id, null)
        val fired = now()
        // Reagenda primeiro: o próximo disparo não depende do sucesso desta execução.
        val next = ScheduleCalc.next(t.copy(lastRunAt = fired), fired)
        app.store.patchScheduled(id) { it.copy(nextRunAt = next) }
        Scheduler.arm(context, id, next)
        Scheduler.enqueueRun(context, id, manual = false)
    }
}

/**
 * Garantia de vida dos agentes autônomos: a cada 15 min o WorkManager acorda o app (se o Android
 * tiver matado o processo), o que reinicia o loop de heartbeats e o serviço em foreground.
 */
class AutonomyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (dev.fluwy.app.AppExit.exited(applicationContext)) return Result.success()
        dev.fluwy.app.scheduler.Heartbeat.rescheduleAll(applicationContext)
        runCatching { Scheduler.syncAll(applicationContext) }
        dev.fluwy.app.triggers.TriggerWatchdog.sweep(applicationContext, minGapMs = 0)
        // Maestro proativo: revisa as sessões e entrega o brief quando está na hora (respeita opt-in e cadência).
        // Sem categorias liberadas nas configurações, comportamento idêntico ao anterior: só relata.
        // Com permissão registrada, age apenas nas candidatas reversíveis de baixo risco abaixo,
        // dentro do orçamento diário; o resto vira proposta no brief.
        runCatching {
            val app = applicationContext as FluwyApp
            val cfg = app.store.state.value.settings
            if (cfg.proactiveAllowedCategories.isEmpty()) {
                dev.fluwy.app.agent.ProactiveMaestro.tick(app)
            } else {
                val permission = dev.fluwy.app.agent.ProactiveMaestro.Permission.fromIds(
                    enabled = cfg.proactiveBrief,
                    ids = cfg.proactiveAllowedCategories,
                    maxActionsPerDay = cfg.proactiveMaxActionsPerDay,
                    maxTokensPerDay = cfg.proactiveMaxTokensPerDay,
                )
                dev.fluwy.app.agent.ProactiveMaestro.tick(
                    app,
                    candidates = proactiveCandidates(app),
                    permission = permission,
                    executor = { candidate -> executeProactive(app, permission, candidate) },
                )
            }
        }
        return Result.success()
    }
    companion object {
        fun ensure(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("autonomy", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AutonomyWorker>(15, TimeUnit.MINUTES).build())
        }
    }
}

/** Após reiniciar o celular, atualizar o app ou mudar hora/fuso: religa agentes, alarmes, fluxos, webhooks e gatilhos. */
class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        // criar a Application já chama startAutonomy(); aqui só garantimos o worker
        if (dev.fluwy.app.AppExit.exited(context)) return
        AutonomyWorker.ensure(context)
        dev.fluwy.app.scheduler.Heartbeat.rescheduleAll(context)
        runCatching { Scheduler.syncAll(context) }
        // Fluxos: religa os alarmes dos gatilhos de horário (o sistema apaga alarmes ao reiniciar).
        runCatching { dev.fluwy.app.workflow.WorkflowStore.init(context.filesDir); dev.fluwy.app.workflow.WorkflowScheduler.syncAll(context) }
        // Webhooks do API Hub: retoma o loop de poll, a fila e (se o usuário deixou ligado) o túnel.
        runCatching { dev.fluwy.app.webhooks.WebhookHub.start(context) }
        // Gatilhos clássicos (conector/página): o WorkManager persiste, mas reafirma após atualização/mudança de hora.
        runCatching { dev.fluwy.app.triggers.TriggerStore.load(context).filter { it.enabled }.forEach { dev.fluwy.app.triggers.TriggerEngine.schedule(context, it) } }
        dev.fluwy.app.triggers.TriggerWatchdog.sweep(context, minGapMs = 0)
    }
}


/** Marcador que o agente usa numa execução agendada sem novidades (sem notificação). */
object QuietRun {
    const val MARKER = "[SEM_NOVIDADES]"
    fun isQuiet(finalReply: String?): Boolean = finalReply?.contains(MARKER) == true
    fun strip(text: String): String = text.replace(MARKER, "").trim()
}
