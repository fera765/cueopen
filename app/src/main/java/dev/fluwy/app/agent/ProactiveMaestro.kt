package dev.fluwy.app.agent

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.FluwyChat
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.notify.NotificationCenter

/**
 * Maestro proativo — o melhor do Claude Duet e do Grok Bot no chat principal (Fluwy).
 *
 * De tempos em tempos (loop periódico do [dev.fluwy.app.scheduler.AutonomyWorker], a cada 15 min, com cadência de
 * [dev.fluwy.app.data.Settings.proactiveBriefHours] horas), o Fluwy **revisa todas as sessões por conta própria**,
 * sintetiza um **brief** do que concluiu, travou ou precisa da sua decisão, posta esse brief no chat do Fluwy e te
 * **notifica** — como o resumo matinal do Duet. Persistente e proativo como um Bot do Grok, mas com **guardrails**:
 * só RELATA; nunca executa ações irreversíveis por conta própria.
 *
 * [buildBrief] é puro (sem I/O) e por isso testável; [tick] faz o lado com efeitos (ler/gravar estado e notificar).
 */
object ProactiveMaestro {

    data class Brief(val headline: String, val text: String, val needsDecision: Boolean)

    /** Sessões que entram no brief: conversas comuns do usuário (inclui o estúdio de vídeo). Exclui o próprio chat do
     *  Fluwy, workers do exército, fluxos, membros de seção/esquadrão e as sessões-construtoras internas. */
    private fun relevant(s: Session): Boolean =
        !FluwyChat.isFluwy(s.id) &&
            s.sectionId == null && s.squadParentId == null &&
            !s.webApiBuilder && !s.connectorBuilder && !s.scriptBuilder &&
            !s.title.startsWith("[Worker ", ignoreCase = true) &&
            !s.title.startsWith("[Workflow]")

    /** Monta o brief a partir do estado das sessões. `since` = momento do último brief (para "concluídas desde então").
     *  Devolve null quando não há nada que mereça um brief (nenhuma decisão pendente, travamento ou conclusão nova). */
    fun buildBrief(sessions: List<Session>, since: Long, now: Long): Brief? {
        val rel = sessions.filter { relevant(it) }
        val decision = rel.filter { it.status == SessionStatus.WAITING_USER }.sortedByDescending { it.updatedAt }
        val stuck = rel.filter { it.status == SessionStatus.ERROR }.sortedByDescending { it.updatedAt }
        val doneRecent = rel.filter { it.status == SessionStatus.DONE && it.updatedAt >= since }.sortedByDescending { it.updatedAt }
        val running = rel.filter { it.status == SessionStatus.RUNNING }
        if (decision.isEmpty() && stuck.isEmpty() && doneRecent.isEmpty()) return null

        val parts = buildList {
            if (decision.isNotEmpty()) add("${decision.size} esperando decisão")
            if (stuck.isNotEmpty()) add("${stuck.size} travada(s)")
            if (doneRecent.isNotEmpty()) add("${doneRecent.size} concluída(s)")
        }
        val headline = "Brief do Fluwy — " + parts.joinToString(" · ")

        val sb = StringBuilder(headline).append('\n')
        fun section(title: String, list: List<Session>) {
            if (list.isEmpty()) return
            sb.append('\n').append(title).append('\n')
            list.take(6).forEach { sb.append("• ").append(it.title.ifBlank { "Sem título" }).append('\n') }
            if (list.size > 6) sb.append("… e mais ").append(list.size - 6).append('\n')
        }
        section("🟡 Precisa da sua decisão:", decision)
        section("🔴 Travou / deu erro:", stuck)
        section("🟢 Concluídas desde o último brief:", doneRecent)
        if (running.isNotEmpty()) sb.append("\n⏳ ").append(running.size).append(" ainda em andamento.\n")
        sb.append("\n(Só um aviso — não executo ações irreversíveis sozinho. Abra um item para decidir.)")

        return Brief(headline, sb.toString().trim(), needsDecision = decision.isNotEmpty() || stuck.isNotEmpty())
    }

    /** Chamado pelo loop periódico. Respeita a cadência e o opt-in; posta o brief no chat do Fluwy e notifica. */
    fun tick(app: FluwyApp, now: Long = System.currentTimeMillis()) {
        val st = app.store.state.value
        val cfg = st.settings
        if (!cfg.proactiveBrief) return
        val hours = cfg.proactiveBriefHours.coerceIn(1, 72)
        val periodMs = hours * 3_600_000L
        if (cfg.lastProactiveBriefAt != 0L && now - cfg.lastProactiveBriefAt < periodMs) return

        val since = if (cfg.lastProactiveBriefAt == 0L) now - periodMs else cfg.lastProactiveBriefAt
        val brief = buildBrief(st.sessions, since, now)
        // Marca o horário sempre (mesmo sem brief), para não varrer a cada 15 min.
        app.store.updateSettings { it.copy(lastProactiveBriefAt = now) }
        if (brief == null) return

        app.store.update { FluwyChat.ensure(it) }
        app.store.addItem(FluwyChat.ID, ChatItem.Step(tool = "brief", title = brief.headline, args = "", result = brief.text, status = StepStatus.OK))
        runCatching {
            NotificationCenter.post(
                title = brief.headline,
                text = brief.text.take(400),
                priority = if (brief.needsDecision) NotificationCenter.Priority.HIGH else NotificationCenter.Priority.NORMAL,
                category = if (brief.needsDecision) NotificationCenter.Category.QUESTION else NotificationCenter.Category.DONE,
                sessionId = FluwyChat.ID,
                route = "chat/${FluwyChat.ID}",
                routeLabel = "Abrir o Fluwy",
                perChatFocus = true,
            )
        }
        app.store.flush()
    }
}
