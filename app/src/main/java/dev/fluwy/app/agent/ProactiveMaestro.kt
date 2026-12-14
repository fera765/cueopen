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
 * por padrão só RELATA. Com permissão explícita registrada pelo usuário ([Permission]), pode AGIR sozinho apenas
 * em ações de baixo risco e reversíveis dentro da allowlist de categorias e do orçamento diário; qualquer coisa
 * fora disso vira proposta para aprovação — nunca ação silenciosa. Ação irreversível ou sensível (compra,
 * transferência, exclusão, envio, conta — ver [ActionGate]) nunca é executada pelo maestro, mesmo com permissão.
 *
 * [buildBrief], [decide] e [plan] são puros (sem I/O) e por isso testáveis; [tick] faz o lado com efeitos
 * (ler/gravar estado, executar o permitido via callback e notificar).
 */
object ProactiveMaestro {

    data class Brief(val headline: String, val text: String, val needsDecision: Boolean)

    // ───────────────────────── Proatividade que age, com permissão ─────────────────────────

    /** Categorias que o usuário pode liberar para ação proativa. Todas são, por desenho, de baixo risco e
     *  reversíveis (organizar, lembrar, rascunhar, pesquisar, arquivar cópia, preparar agenda). Categoria fora
     *  desta lista não existe para o maestro: vira proposta, nunca ação. */
    enum class Category(val id: String, val label: String) {
        ORGANIZAR("organizar", "Organizar e arrumar"),
        LEMBRETE("lembrete", "Criar lembretes"),
        RASCUNHO("rascunho", "Preparar rascunhos"),

        /** Pesquisar e resumir. **Só propõe, nunca executa sozinho:** uma pesquisa real exige chamar o modelo
         *  (consome tokens imprevisíveis) e não é reversível, então não há executor determinístico seguro —
         *  o maestro sempre a devolve como proposta para a sua aprovação, mesmo liberada nas permissões. */
        PESQUISA("pesquisa", "Pesquisar e resumir (só propõe)"),
        ARQUIVO("arquivo", "Arquivar cópias e backups"),
        AGENDA("agenda", "Preparar agenda (sem confirmar)");

        companion object {
            fun of(id: String?): Category? = entries.firstOrNull { it.id == id?.trim()?.lowercase() }
        }
    }

    enum class Risk { LOW, MEDIUM, HIGH }

    /** Uma ação candidata levantada na revisão proativa. [reason] é o porquê, em pt-BR, para o registro. */
    data class Candidate(
        val id: String,
        val category: String,
        val title: String,
        val reason: String,
        val tool: String? = null,
        val estimatedTokens: Long = 0,
        val reversible: Boolean = true,
        val risk: Risk = Risk.LOW,
    )

    /** Permissão explícita registrada pelo usuário. Padrão: desligada e vazia (só relata, como antes). */
    data class Permission(
        val enabled: Boolean = false,
        val allowed: Set<Category> = emptySet(),
        val maxActionsPerDay: Int = 0,
        val maxTokensPerDay: Long = 0,
    ) {
        companion object {
            /** Monta a partir dos ids salvos nas configurações; id desconhecido é descartado (falha fechada). */
            fun fromIds(enabled: Boolean, ids: Collection<String>, maxActionsPerDay: Int, maxTokensPerDay: Long): Permission =
                Permission(enabled, ids.mapNotNull { Category.of(it) }.toSet(), maxActionsPerDay.coerceAtLeast(0), maxTokensPerDay.coerceAtLeast(0))
        }
    }

    /** Uso proativo já consumido no dia (ações executadas e tokens gastos). */
    data class Usage(val actions: Int = 0, val tokens: Long = 0)

    sealed interface Decision {
        val candidate: Candidate
        val why: String

        /** Pode executar agora: dentro da permissão, baixo risco, reversível e com orçamento. */
        data class Act(override val candidate: Candidate, override val why: String) : Decision

        /** Não executa: vira proposta aguardando aprovação explícita do usuário. */
        data class Propose(override val candidate: Candidate, override val why: String) : Decision

        /** Nem propõe: duplicada ou inválida. */
        data class Skip(override val candidate: Candidate, override val why: String) : Decision
    }

    /**
     * Política pura do maestro. Ordem das checagens (a mais restritiva vence):
     * duplicada/inválida → Skip; sensível ([ActionGate]), irreversível ou risco acima de baixo → Propose;
     * sem permissão ou categoria fora da allowlist → Propose; orçamento do dia estourado → Propose; senão Act.
     */
    fun decide(candidate: Candidate, permission: Permission, usage: Usage, doneIds: Set<String> = emptySet()): Decision {
        if (candidate.id.isBlank() || candidate.title.isBlank() || candidate.reason.isBlank())
            return Decision.Skip(candidate, "Candidata inválida (sem id, título ou motivo).")
        if (candidate.id in doneIds)
            return Decision.Skip(candidate, "Já foi tratada antes; não repetir.")
        candidate.tool?.let { tool ->
            ActionGate.classifyToolName(tool)?.let { sensitive ->
                return Decision.Propose(candidate, "Ação sensível (${sensitive.label.lowercase()}) nunca é proativa: precisa da sua aprovação.")
            }
        }
        if (!candidate.reversible)
            return Decision.Propose(candidate, "Ação irreversível nunca é executada sem a sua aprovação.")
        if (candidate.risk != Risk.LOW)
            return Decision.Propose(candidate, "Risco ${if (candidate.risk == Risk.MEDIUM) "médio" else "alto"}: só executo sozinho o que é de baixo risco.")
        val category = Category.of(candidate.category)
            ?: return Decision.Propose(candidate, "Categoria “${candidate.category}” não é liberável para ação proativa.")
        if (category == Category.PESQUISA)
            return Decision.Propose(candidate, "Pesquisa exige o modelo e não é reversível: só proponho, nunca executo sozinho.")
        if (!permission.enabled || category !in permission.allowed)
            return Decision.Propose(candidate, "Fora das permissões que você registrou para o Fluwy proativo.")
        if (usage.actions >= permission.maxActionsPerDay)
            return Decision.Propose(candidate, "Orçamento proativo de ações do dia já foi usado (${permission.maxActionsPerDay}).")
        val est = candidate.estimatedTokens.coerceAtLeast(0)
        if (usage.tokens + est > permission.maxTokensPerDay)
            return Decision.Propose(candidate, "Orçamento proativo de tokens do dia não cobre esta ação.")
        return Decision.Act(candidate, "Permitido por você em “${category.label}”, baixo risco e reversível.")
    }

    /** Decide a lista inteira em ordem, debitando o orçamento a cada Act e sem repetir id dentro da lista. */
    fun plan(candidates: List<Candidate>, permission: Permission, usage: Usage, doneIds: Set<String> = emptySet()): List<Decision> {
        var current = usage
        val seen = doneIds.toMutableSet()
        return candidates.map { candidate ->
            val decision = decide(candidate, permission, current, seen)
            seen += candidate.id
            if (decision is Decision.Act)
                current = current.copy(actions = current.actions + 1, tokens = current.tokens + candidate.estimatedTokens.coerceAtLeast(0))
            decision
        }
    }

    /** Resultado de executar uma ação permitida (o executor real é injetado por quem chama o [tick]). */
    data class Outcome(val ok: Boolean, val tokensUsed: Long = 0, val summary: String = "")

    /** Registro do que o maestro fez ou propôs, e por quê — é o que aparece no chat do Fluwy. */
    data class ActionRecord(
        val at: Long,
        val candidateId: String,
        val category: String,
        val title: String,
        val reason: String,
        val decision: String, // "feito" | "proposta" | "falhou"
        val why: String,
        val tokensUsed: Long = 0,
    )

    /** Texto pt-BR do relatório de ações/propostas para anexar ao brief. Null quando não há nada a mostrar. */
    fun buildActionReport(records: List<ActionRecord>): String? {
        if (records.isEmpty()) return null
        val done = records.filter { it.decision == "feito" }
        val failed = records.filter { it.decision == "falhou" }
        val proposals = records.filter { it.decision == "proposta" }
        val sb = StringBuilder()
        if (done.isNotEmpty()) {
            sb.append("✅ Fiz por você (dentro do que você permitiu):\n")
            done.forEach { sb.append("• ").append(it.title).append(" — ").append(it.reason).append('\n') }
        }
        if (failed.isNotEmpty()) {
            sb.append("⚠️ Tentei e não consegui:\n")
            failed.forEach { sb.append("• ").append(it.title).append(" — ").append(it.why).append('\n') }
        }
        if (proposals.isNotEmpty()) {
            sb.append("🟡 Propostas aguardando a sua aprovação (não executei):\n")
            proposals.forEach { sb.append("• ").append(it.title).append(" — ").append(it.why).append('\n') }
        }
        return sb.toString().trim().ifBlank { null }
    }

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
        sb.append("\n(Ações irreversíveis nunca são executadas sem a sua aprovação. Abra um item para decidir.)")

        return Brief(headline, sb.toString().trim(), needsDecision = decision.isNotEmpty() || stuck.isNotEmpty())
    }

    /** Teto de ids já tratados que guardamos nas Settings (anti-repetição) — os mais recentes vencem. */
    const val MAX_HANDLED_IDS = 200

    private fun dayKey(now: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(now))

    /** Estado diário do uso proativo: uso acumulado e ids já tratados, para o dia [day]. */
    data class DailyState(val day: String, val usage: Usage, val handled: Set<String>)

    /**
     * Carrega o uso do dia a partir do que está persistido (Settings). Mesmo dia: mantém uso e ids tratados;
     * dia diferente (ou primeiro uso): zera tudo. Função pura — não toca em I/O — para ser testável.
     */
    fun carryOver(savedDay: String, savedActions: Int, savedTokens: Long, savedHandled: Collection<String>, today: String): DailyState =
        if (today == savedDay) DailyState(today, Usage(savedActions, savedTokens), savedHandled.toSet())
        else DailyState(today, Usage(), emptySet())

    /**
     * Chamado pelo loop periódico. Respeita a cadência e o opt-in; posta o brief no chat do Fluwy e notifica.
     *
     * Com [candidates] + [permission] + [executor] (integração: permissões salvas nas Settings e um executor
     * que só roda ações reversíveis), executa apenas o que [plan] marcar como Act, registra feito/proposta/falha
     * no próprio brief e debita o orçamento do dia. Sem esses parâmetros, comportamento idêntico ao anterior:
     * só relata.
     */
    fun tick(
        app: FluwyApp,
        now: Long = System.currentTimeMillis(),
        candidates: List<Candidate> = emptyList(),
        permission: Permission = Permission(),
        executor: ((Candidate) -> Outcome)? = null,
    ) {
        val st = app.store.state.value
        val cfg = st.settings
        if (!cfg.proactiveBrief) return
        val hours = cfg.proactiveBriefHours.coerceIn(1, 72)
        val periodMs = hours * 3_600_000L
        if (cfg.lastProactiveBriefAt != 0L && now - cfg.lastProactiveBriefAt < periodMs) return

        val since = if (cfg.lastProactiveBriefAt == 0L) now - periodMs else cfg.lastProactiveBriefAt
        val brief = buildBrief(st.sessions, since, now)

        val records = mutableListOf<ActionRecord>()
        if (candidates.isNotEmpty()) {
            synchronized(this) {
                val day = dayKey(now)
                // Uso do dia persistido nas Settings; reseta quando o dia virou (lógica pura em carryOver).
                val carried = carryOver(cfg.proactiveUsageDay, cfg.proactiveUsageActions, cfg.proactiveUsageTokens, cfg.proactiveHandledIds, day)
                var usageToday = carried.usage
                val handledIds = carried.handled.toMutableSet()
                for (decision in plan(candidates, permission, usageToday, handledIds)) {
                    val c = decision.candidate
                    when (decision) {
                        is Decision.Skip -> Unit // duplicada/inválida: nem registra, para não poluir o brief
                        is Decision.Propose -> {
                            handledIds += c.id
                            records += ActionRecord(now, c.id, c.category, c.title, c.reason, "proposta", decision.why)
                        }
                        is Decision.Act -> {
                            handledIds += c.id
                            val outcome = executor?.let { runCatching { it(c) }.getOrNull() }
                            if (outcome?.ok == true) {
                                usageToday = usageToday.copy(
                                    actions = usageToday.actions + 1,
                                    tokens = usageToday.tokens + outcome.tokensUsed.coerceAtLeast(0),
                                )
                                records += ActionRecord(now, c.id, c.category, c.title, c.reason, "feito", decision.why, outcome.tokensUsed.coerceAtLeast(0))
                            } else {
                                // Sem executor ou execução falhou: nunca fingir que fez; volta como proposta.
                                records += ActionRecord(now, c.id, c.category, c.title, c.reason, "falhou",
                                    outcome?.summary?.takeIf { it.isNotBlank() } ?: "Não consegui executar agora; aguardando você.")
                            }
                        }
                    }
                }
                // Grava o uso do dia e os ids tratados (limitados aos mais recentes) de volta nas Settings.
                val handledList = handledIds.toList().takeLast(MAX_HANDLED_IDS)
                app.store.updateSettings {
                    it.copy(
                        proactiveUsageDay = day,
                        proactiveUsageActions = usageToday.actions,
                        proactiveUsageTokens = usageToday.tokens,
                        proactiveHandledIds = handledList,
                    )
                }
            }
        }
        val report = buildActionReport(records)

        // Marca o horário sempre (mesmo sem brief), para não varrer a cada 15 min.
        app.store.updateSettings { it.copy(lastProactiveBriefAt = now) }
        if (brief == null && report == null) return

        val headline = brief?.headline ?: "Fluwy proativo — ações e propostas"
        val text = listOfNotNull(brief?.text, report).joinToString("\n\n")
        val needsDecision = (brief?.needsDecision == true) || records.any { it.decision != "feito" }

        app.store.update { FluwyChat.ensure(it) }
        app.store.addItem(FluwyChat.ID, ChatItem.Step(tool = "brief", title = headline, args = "", result = text, status = StepStatus.OK))
        runCatching {
            NotificationCenter.post(
                title = headline,
                text = text.take(400),
                priority = if (needsDecision) NotificationCenter.Priority.HIGH else NotificationCenter.Priority.NORMAL,
                category = if (needsDecision) NotificationCenter.Category.QUESTION else NotificationCenter.Category.DONE,
                sessionId = FluwyChat.ID,
                route = "chat/${FluwyChat.ID}",
                routeLabel = "Abrir o Fluwy",
                perChatFocus = true,
            )
        }
        app.store.flush()
    }
}
