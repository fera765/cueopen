package dev.fluwy.app.agent

import java.util.Locale

/**
 * Orçamento de uma execução do loop do agente geral: checkpoints visíveis em vez de teto
 * silencioso, e pausa pedindo "continue" em vez de loop infinito. Puro (JVM), sem Android.
 *
 * Desenho (melhor dos dois mundos):
 * - Tarefa longa legítima NÃO morre num teto baixo: a cada limiar cruzado (passos, tempo,
 *   custo — ou tokens, quando o preço é desconhecido) registra-se um checkpoint visível com
 *   passos/tempo/custo/tokens agregados da execução e o agente segue sozinho, desde que
 *   tenha havido progresso mensurável desde o checkpoint anterior.
 * - Limiar cruzado SEM progresso mensurável pausa e pede "continue": gastar mais uma janela
 *   inteira sem trazer informação nova nem concluir fase do plano é o sinal de desperdício
 *   que os detectores de loop (repetição fina) podem não pegar em tarefas muito longas.
 * - Teto absoluto alto de segurança pausa mesmo com progresso: 2.000 passos, 12 h de
 *   execução ativa ou US$ 50 de custo conhecido nesta execução (50 M de tokens quando o
 *   preço é desconhecido). É alto o bastante para qualquer tarefa real de um turno e baixo
 *   o bastante para nunca virar uma conta/espera sem dono; o usuário retoma com "continue",
 *   que abre uma nova época de orçamento — consentimento explícito, não corte silencioso.
 *
 * Quem tem teto próprio (worker, nó Agente de fluxo) usa [effectiveMaxSteps] com o override
 * respeitado; esta política de checkpoints vale para o chat geral sem override. O modo
 * contínuo não passa por aqui: ele já dorme e acorda em ciclos visíveis.
 */
object AgentRunBudget {
    const val CHECKPOINT_EVERY_STEPS = 200
    const val CHECKPOINT_EVERY_MS = 2L * 60 * 60 * 1000
    const val CHECKPOINT_EVERY_COST_USD = 5.0
    /** Só quando o custo é desconhecido: sem preço, tokens são o proxy de gasto. */
    const val CHECKPOINT_EVERY_TOKENS = 5_000_000L

    const val ABSOLUTE_MAX_STEPS = 2_000
    const val ABSOLUTE_MAX_MS = 12L * 60 * 60 * 1000
    const val ABSOLUTE_MAX_COST_USD = 50.0
    const val ABSOLUTE_MAX_TOKENS = 50_000_000L

    enum class Trigger { PASSOS, TEMPO, CUSTO, TOKENS }
    enum class Decision { CONTINUAR, CHECKPOINT, PAUSAR }
    enum class Reason { NENHUM, LIMIAR_COM_PROGRESSO, LIMIAR_SEM_PROGRESSO, TETO_ABSOLUTO }

    /**
     * Foto da execução até aqui. [costUsd] null = preço desconhecido nesta execução.
     * [progressMark] é um contador monotônico de progresso mensurável (rodadas que trouxeram
     * informação nova + fases do plano concluídas); passos/tokens sozinhos NÃO são progresso.
     */
    data class Snapshot(
        val steps: Int,
        val elapsedMs: Long,
        val tokensUsed: Long,
        val costUsd: Double?,
        val progressMark: Long,
    )

    /** Onde o último checkpoint (ou o início da execução) ficou. */
    data class State(
        val lastSteps: Int = 0,
        val lastElapsedMs: Long = 0,
        val lastCostUsd: Double = 0.0,
        val lastTokens: Long = 0,
        val lastProgressMark: Long = 0,
        val checkpoints: Int = 0,
    ) {
        companion object {
            fun initial(progressMark: Long) = State(lastProgressMark = progressMark)
        }
    }

    data class Verdict(
        val decision: Decision,
        val reason: Reason,
        val triggers: Set<Trigger>,
        val state: State,
    )

    /** Teto de passos efetivo: override de worker/fluxo é respeitado; sem override, o teto absoluto. */
    fun effectiveMaxSteps(maxStepsOverride: Int?): Int =
        maxStepsOverride?.coerceAtLeast(1) ?: ABSOLUTE_MAX_STEPS

    /** Teto absoluto de segurança estourado por passos/tempo/custo/tokens (mesma regra de [evaluate]). */
    fun absoluteExceeded(s: Snapshot): Boolean =
        s.steps >= ABSOLUTE_MAX_STEPS ||
            s.elapsedMs >= ABSOLUTE_MAX_MS ||
            (s.costUsd != null && s.costUsd >= ABSOLUTE_MAX_COST_USD) ||
            (s.costUsd == null && s.tokensUsed >= ABSOLUTE_MAX_TOKENS)

    /**
     * Regra pura da retomada persistente (ver AgentPersistence/scheduleAutoResume): só continua sozinho quando o
     * modo persistente está ligado E o orçamento absoluto ainda permite. Isolada aqui para teste JVM puro.
     */
    fun shouldPersist(persistent: Boolean, budgetOk: Boolean): Boolean = persistent && budgetOk

    fun evaluate(s: Snapshot, state: State): Verdict {
        val absolute = buildSet {
            if (s.steps >= ABSOLUTE_MAX_STEPS) add(Trigger.PASSOS)
            if (s.elapsedMs >= ABSOLUTE_MAX_MS) add(Trigger.TEMPO)
            if (s.costUsd != null && s.costUsd >= ABSOLUTE_MAX_COST_USD) add(Trigger.CUSTO)
            if (s.costUsd == null && s.tokensUsed >= ABSOLUTE_MAX_TOKENS) add(Trigger.TOKENS)
        }
        if (absolute.isNotEmpty())
            return Verdict(Decision.PAUSAR, Reason.TETO_ABSOLUTO, absolute, advance(s, state))

        val crossed = buildSet {
            if (s.steps - state.lastSteps >= CHECKPOINT_EVERY_STEPS) add(Trigger.PASSOS)
            if (s.elapsedMs - state.lastElapsedMs >= CHECKPOINT_EVERY_MS) add(Trigger.TEMPO)
            if (s.costUsd != null && s.costUsd - state.lastCostUsd >= CHECKPOINT_EVERY_COST_USD) add(Trigger.CUSTO)
            if (s.costUsd == null && s.tokensUsed - state.lastTokens >= CHECKPOINT_EVERY_TOKENS) add(Trigger.TOKENS)
        }
        if (crossed.isEmpty()) return Verdict(Decision.CONTINUAR, Reason.NENHUM, emptySet(), state)

        val progressed = s.progressMark > state.lastProgressMark
        return if (progressed) Verdict(Decision.CHECKPOINT, Reason.LIMIAR_COM_PROGRESSO, crossed, advance(s, state))
        else Verdict(Decision.PAUSAR, Reason.LIMIAR_SEM_PROGRESSO, crossed, advance(s, state))
    }

    private fun advance(s: Snapshot, state: State) = State(
        lastSteps = s.steps,
        lastElapsedMs = s.elapsedMs,
        lastCostUsd = s.costUsd ?: state.lastCostUsd,
        lastTokens = s.tokensUsed,
        lastProgressMark = maxOf(state.lastProgressMark, s.progressMark),
        checkpoints = state.checkpoints + 1,
    )

    /** Linha de agregados da execução, para o checkpoint visível e para a pausa. */
    fun summaryLine(s: Snapshot): String {
        val parts = mutableListOf("${s.steps} passos", formatDuration(s.elapsedMs))
        s.costUsd?.let { parts += "US$ ${formatDecimal(it)}" }
        parts += "${formatTokens(s.tokensUsed)} tokens"
        return parts.joinToString(" · ")
    }

    fun checkpointText(s: Snapshot): String =
        "Progresso detectado desde o último checkpoint; seguindo automaticamente. " +
            "Pausa de segurança nesta execução em $ABSOLUTE_MAX_STEPS passos, " +
            "${formatDuration(ABSOLUTE_MAX_MS)} de execução ativa ou US$ ${formatDecimal(ABSOLUTE_MAX_COST_USD)} de custo conhecido."

    fun pauseText(s: Snapshot, verdict: Verdict): String = when (verdict.reason) {
        Reason.TETO_ABSOLUTO ->
            "Pausa de segurança do orçamento da execução (${summaryLine(s)}): atingi o teto absoluto " +
                "(${triggerNames(verdict.triggers)}). Nada foi perdido — envie \"continue\" para abrir uma nova " +
                "janela de orçamento e seguir de onde parou."
        else ->
            "Pausei para não gastar à toa (${summaryLine(s)}): cruzei um limiar de orçamento " +
                "(${triggerNames(verdict.triggers)}) sem progresso mensurável desde o último checkpoint. " +
                "Envie \"continue\" para seguir mesmo assim, ou ajuste o pedido/abordagem."
    }

    private fun triggerNames(triggers: Set<Trigger>): String = triggers.joinToString(", ") {
        when (it) {
            Trigger.PASSOS -> "passos"
            Trigger.TEMPO -> "tempo"
            Trigger.CUSTO -> "custo"
            Trigger.TOKENS -> "tokens"
        }
    }

    fun formatDuration(ms: Long): String {
        val minutes = ms / 60_000
        return when {
            minutes < 60 -> "$minutes min"
            minutes % 60 == 0L -> "${minutes / 60} h"
            else -> "${minutes / 60} h ${minutes % 60} min"
        }
    }

    fun formatTokens(tokens: Long): String = when {
        tokens >= 1_000_000 -> "${formatDecimal(tokens / 1_000_000.0)} M"
        tokens >= 1_000 -> "${formatDecimal(tokens / 1_000.0)} mil"
        else -> tokens.toString()
    }

    private fun formatDecimal(v: Double): String =
        String.format(Locale("pt", "BR"), "%.2f", v).trimEnd('0').trimEnd(',')
}
