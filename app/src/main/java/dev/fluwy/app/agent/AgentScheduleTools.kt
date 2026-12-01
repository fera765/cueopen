package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.Repeat
import dev.fluwy.app.data.ScheduledTask
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.scheduler.NaturalSchedule
import dev.fluwy.app.scheduler.ScheduleCalc
import dev.fluwy.app.scheduler.ScheduleText
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.ZoneId

/**
 * Tarefas agendadas estilo Grok: `cron_add` aceita linguagem natural (`when`), cron ou at/repeat, mostra o entendimento
 * (regra + próximas execuções) e só cria com `confirmed=true`; `cron_update` pausa, retoma ou edita.
 */
internal object ScheduleDraft {
    /** Monta a tarefa a partir dos argumentos (sem salvar). Erro = mensagem curta para o modelo. */
    fun build(a: JsonObject, sourceSessionId: String?, agentId: String?, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
              base: ScheduledTask? = null): Result<ScheduledTask> = runCatching {
        fun s(k: String) = a[k]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val title = s("title").take(60).ifBlank { base?.title.orEmpty() }
        val prompt = s("prompt").ifBlank { base?.prompt.orEmpty() }
        if (title.isBlank() || prompt.isBlank()) error("informe title e prompt.")
        val whenText = s("when").ifBlank { s("cron").takeIf { it.isNotBlank() }?.let { "cron: $it" }.orEmpty() }
        val t = if (whenText.isNotBlank()) {
            val sp = NaturalSchedule.parse(whenText, now, zone).getOrElse { error(it.message ?: "quando inválido") }
            (base ?: ScheduledTask(title = title, prompt = prompt)).copy(title = title, prompt = prompt, repeat = sp.repeat, cron = sp.cron, startAt = sp.startAt, lastRunAt = null)
        } else if (s("at").isNotBlank()) {
            val at = s("at")
            val start = if (Regex("^\\d\\d?:\\d\\d$").matches(at)) NaturalSchedule.parse("às $at", now, zone).getOrElse { e -> error(e.message ?: "horário inválido") }.startAt
                else runCatching { java.time.LocalDateTime.parse(at.replace(' ', 'T').take(16)).atZone(zone).toInstant().toEpochMilli() }
                    .getOrElse { error("horário inválido em at (\"${at.take(40)}\"); use when, ex.: \"amanhã às 15h\".") }
            if (start < now - 60_000) error("o horário informado já passou.")
            val rep = when (s("repeat").lowercase()) {
                "once" -> Repeat.ONCE; "half_hour" -> Repeat.HALF_HOUR; "hourly" -> Repeat.HOURLY; "weekly" -> Repeat.WEEKLY; "", "daily" -> Repeat.DAILY
                else -> error("repeat deve ser once, half_hour, hourly, daily ou weekly.")
            }
            (base ?: ScheduledTask(title = title, prompt = prompt)).copy(title = title, prompt = prompt, repeat = rep, cron = "", startAt = start)
        } else base?.copy(title = title, prompt = prompt) ?: error("diga quando rodar em when (ex.: \"todo dia às 8h\", \"toda segunda às 9h\", \"amanhã às 15h\").")
        ScheduleCalc.validate(t)?.let { error(it) }
        t.copy(agentId = t.agentId ?: agentId, sourceSessionId = t.sourceSessionId ?: sourceSessionId)
    }

    fun preview(t: ScheduledTask, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
        val next = ScheduleCalc.upcoming(t, now, 3, zone).joinToString(", ") { ScheduleText.at(it, zone) }
        return "\"${t.title}\" — ${ScheduleText.rule(t)}; próximas: ${next.ifBlank { "nenhuma" }}. Tarefa: ${t.prompt.take(200)}"
    }
}

internal fun AgentRunner.cronAddTool(sessionId: String, a: JsonObject): String {
    val draft = ScheduleDraft.build(a, sessionId, store.session(sessionId)?.agentId).getOrElse { return "ERRO: ${it.message}" }
    val summary = ScheduleDraft.preview(draft)
    if (a["confirmed"]?.jsonPrimitive?.booleanOrNull != true) return Prompts.render("schedule.confirm_needed", mapOf("summary" to summary))
    if (store.state.value.scheduled.count { it.enabled } >= 30) return "RECUSADO: já existem 30 tarefas agendadas ligadas. Remova alguma com cron_remove antes de criar outra."
    store.upsertScheduled(draft)
    dev.fluwy.app.scheduler.Scheduler.schedule(ctx, draft)
    store.addItem(sessionId, ChatItem.Step(tool = "cron_add", title = "Agendado: ${draft.title}", args = ScheduleText.rule(draft), result = summary, status = StepStatus.OK))
    return Prompts.render("schedule.created", mapOf("id" to draft.id, "summary" to summary))
}

internal fun AgentRunner.cronUpdateTool(sessionId: String, a: JsonObject): String {
    val id = a["id"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
    val cur = store.state.value.scheduled.firstOrNull { it.id == id } ?: return "ERRO: tarefa agendada não encontrada. Confira o id com cron_list."
    a["enabled"]?.jsonPrimitive?.booleanOrNull?.let { on ->
        if (a.keys.none { it in setOf("title", "prompt", "when", "cron", "at") }) {
            dev.fluwy.app.scheduler.Scheduler.setEnabled(ctx, cur.id, on)
            return "Tarefa \"${cur.title}\" ${if (on) "retomada" else "pausada"}."
        }
    }
    val draft = ScheduleDraft.build(a, cur.sourceSessionId, cur.agentId, base = cur).getOrElse { return "ERRO: ${it.message}" }
    val summary = ScheduleDraft.preview(draft)
    if (a["confirmed"]?.jsonPrimitive?.booleanOrNull != true) return Prompts.render("schedule.confirm_needed", mapOf("summary" to summary))
    val saved = draft.copy(enabled = a["enabled"]?.jsonPrimitive?.booleanOrNull ?: cur.enabled)
    store.upsertScheduled(saved)
    if (saved.enabled) dev.fluwy.app.scheduler.Scheduler.schedule(ctx, saved) else dev.fluwy.app.scheduler.Scheduler.cancel(ctx, saved.id)
    return "Tarefa atualizada: $summary"
}
