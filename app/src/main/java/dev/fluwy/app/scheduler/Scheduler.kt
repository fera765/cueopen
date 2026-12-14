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

/** Palavras que, no título, sugerem que a conversa é sobre marcar compromisso/evento (candidata AGENDA). */
private val AGENDA_HINTS = listOf("agenda", "reunião", "reuniao", "evento", "compromisso", "marcar", "agendar", "calendário", "calendario")

/** Título derivado (curto) a partir da primeira mensagem do usuário, para sessões sem título (candidata ORGANIZAR). */
private fun derivedTitle(s: dev.fluwy.app.data.Session): String {
    val first = s.items.filterIsInstance<dev.fluwy.app.data.ChatItem.User>().firstOrNull()?.text?.trim().orEmpty()
    return first.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(48).ifBlank { "Conversa sem título" }
}

/**
 * Candidatas proativas levantadas deterministicamente da revisão de sessões (sem chamada ao modelo,
 * custo zero de tokens). Todas reversíveis e de baixo risco:
 * - LEMBRETE: decisão esperando há mais de 12 h → notificação;
 * - RASCUNHO: tarefa travada em erro → rascunho de investigação (nota desativada na base de conhecimento);
 * - ORGANIZAR: sessão sem título com conteúdo → definir um título derivado da 1ª mensagem (reversível: volta a vazio);
 * - ARQUIVO: sessão DONE antiga sem cópia → snapshot em KnowledgeItem desativado (padrão do RASCUNHO);
 * - AGENDA: conversa sobre compromisso sem nota de agenda → rascunho de agenda desativado (NUNCA cria evento real).
 * PESQUISA não entra: exige modelo/tokens e não é reversível, então só é proposta (ver ProactiveMaestro.Category.PESQUISA).
 * O id carrega sessão + updatedAt: a mesma situação não é tratada duas vezes, e uma mudança
 * nova na sessão gera candidata nova. Quem decide executar/propor é a política do dev.fluwy.app.agent.ProactiveMaestro.
 */
private fun proactiveCandidates(app: FluwyApp, now: Long = now()): List<dev.fluwy.app.agent.ProactiveMaestro.Candidate> {
    val sessions = app.store.state.value.sessions.filter { s ->
        !dev.fluwy.app.data.FluwyChat.isFluwy(s.id) && s.sectionId == null && s.squadParentId == null &&
            !s.webApiBuilder && !s.connectorBuilder && !s.scriptBuilder &&
            !s.title.startsWith("[Worker ", ignoreCase = true) && !s.title.startsWith("[Workflow]")
    }
    val knowledgeTitles = app.store.state.value.knowledge.map { it.title }.toSet()
    fun cand(prefix: String, s: dev.fluwy.app.data.Session, category: dev.fluwy.app.agent.ProactiveMaestro.Category, title: String, reason: String) =
        dev.fluwy.app.agent.ProactiveMaestro.Candidate("$prefix:${s.id}:${s.updatedAt}", category.id, title, reason)

    val waiting = sessions
        .filter { it.status == dev.fluwy.app.data.SessionStatus.WAITING_USER && now - it.updatedAt >= 12 * 3_600_000L }
        .sortedBy { it.updatedAt }
        .map { s -> cand("lembrete", s, dev.fluwy.app.agent.ProactiveMaestro.Category.LEMBRETE,
            "Lembrar da decisão pendente em “${s.title.ifBlank { "Sem título" }}”",
            "A conversa está esperando a sua decisão há mais de 12 horas.") }
    val stuck = sessions
        .filter { it.status == dev.fluwy.app.data.SessionStatus.ERROR }
        .sortedBy { it.updatedAt }
        .map { s -> cand("rascunho", s, dev.fluwy.app.agent.ProactiveMaestro.Category.RASCUNHO,
            "Rascunho de investigação de “${s.title.ifBlank { "Sem título" }}”",
            "A tarefa travou em erro; deixo um rascunho desativado com o contexto para você revisar.") }
    val untitled = sessions
        .filter { it.title.isBlank() && it.items.any { i -> i is dev.fluwy.app.data.ChatItem.User } }
        .sortedBy { it.updatedAt }
        .map { s -> cand("organizar", s, dev.fluwy.app.agent.ProactiveMaestro.Category.ORGANIZAR,
            "Dar um título para a conversa sem nome",
            "A conversa está sem título; derivo um da primeira mensagem (dá para apagar depois).") }
    val archivable = sessions
        .filter { it.status == dev.fluwy.app.data.SessionStatus.DONE && now - it.updatedAt >= 7 * 24 * 3_600_000L &&
            "Arquivo — ${s0Title(it)}" !in knowledgeTitles }
        .sortedBy { it.updatedAt }
        .map { s -> cand("arquivo", s, dev.fluwy.app.agent.ProactiveMaestro.Category.ARQUIVO,
            "Arquivar cópia de “${s.title.ifBlank { "Sem título" }}”",
            "Conversa concluída há mais de 7 dias sem cópia; guardo um snapshot desativado na base de conhecimento.") }
    val agenda = sessions
        .filter { s -> AGENDA_HINTS.any { s.title.contains(it, ignoreCase = true) } &&
            "Rascunho de agenda — ${s.title.ifBlank { "Sem título" }}" !in knowledgeTitles }
        .sortedBy { it.updatedAt }
        .map { s -> cand("agenda", s, dev.fluwy.app.agent.ProactiveMaestro.Category.AGENDA,
            "Preparar rascunho de agenda de “${s.title.ifBlank { "Sem título" }}”",
            "A conversa fala de compromisso; deixo um rascunho de agenda desativado (não crio evento de verdade).") }
    return (waiting + stuck + untitled + archivable + agenda).take(10)
}

/** Título usado para a cópia de arquivo de uma sessão (precisa bater com o executor de ARQUIVO). */
private fun s0Title(s: dev.fluwy.app.data.Session): String = s.title.ifBlank { "Sem título" }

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
        dev.fluwy.app.agent.ProactiveMaestro.Category.ORGANIZAR -> {
            // Reversível: só dá nome a quem está sem título; se já tem, não mexe. Desfazer = apagar o título.
            if (session.title.isNotBlank())
                return dev.fluwy.app.agent.ProactiveMaestro.Outcome(true, summary = "A conversa já tinha título; não mexi.")
            val novo = derivedTitle(session)
            app.store.editSession(session.id) { if (it.title.isBlank()) it.copy(title = novo) else it }
            dev.fluwy.app.agent.ProactiveMaestro.Outcome(true, summary = "Título definido: “$novo” (dá para apagar quando quiser).")
        }
        dev.fluwy.app.agent.ProactiveMaestro.Category.ARQUIVO -> {
            // Reversível: cópia desativada na base de conhecimento (nunca entra no contexto); desfazer = apagar.
            val title = "Arquivo — ${s0Title(session)}"
            if (app.store.state.value.knowledge.any { it.title == title })
                return dev.fluwy.app.agent.ProactiveMaestro.Outcome(true, summary = "Cópia já existia; não dupliquei.")
            val snapshot = session.items.takeLast(40)
                .mapNotNull { i ->
                    when (i) {
                        is dev.fluwy.app.data.ChatItem.User -> "Você: " + i.text.take(300)
                        is dev.fluwy.app.data.ChatItem.Assistant -> "Fluwy: " + i.text.take(300)
                        else -> null
                    }
                }.joinToString("\n")
            app.store.upsertKnowledge(
                dev.fluwy.app.data.KnowledgeItem(
                    title = title,
                    content = buildString {
                        append("Cópia de arquivo criada pelo Fluwy proativo (desativada: não entra no contexto até você ativar).\n\n")
                        append("Conversa concluída: ").append(s0Title(session)).append('\n')
                        if (snapshot.isNotBlank()) append('\n').append(snapshot)
                    },
                    enabled = false,
                )
            )
            dev.fluwy.app.agent.ProactiveMaestro.Outcome(true, summary = "Snapshot arquivado desativado na base de conhecimento.")
        }
        dev.fluwy.app.agent.ProactiveMaestro.Category.AGENDA -> {
            // Reversível e seguro: só uma NOTA de agenda desativada; nunca cria evento real no calendário.
            val title = "Rascunho de agenda — ${s0Title(session)}"
            if (app.store.state.value.knowledge.any { it.title == title })
                return dev.fluwy.app.agent.ProactiveMaestro.Outcome(true, summary = "Rascunho de agenda já existia; não dupliquei.")
            app.store.upsertKnowledge(
                dev.fluwy.app.data.KnowledgeItem(
                    title = title,
                    content = buildString {
                        append("Rascunho de agenda criado pelo Fluwy proativo (desativado; NÃO é um evento real no calendário).\n\n")
                        append("Conversa: ").append(s0Title(session)).append('\n')
                        append("\nPróximos passos sugeridos: abrir a conversa, confirmar data/hora e, só então, criar o evento de verdade.")
                    },
                    enabled = false,
                )
            )
            dev.fluwy.app.agent.ProactiveMaestro.Outcome(true, summary = "Rascunho de agenda salvo desativado (sem criar evento).")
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
