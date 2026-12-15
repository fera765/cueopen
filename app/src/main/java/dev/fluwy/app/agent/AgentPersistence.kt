package dev.fluwy.app.agent

import dev.fluwy.app.data.SessionStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Modo persistente (sem "clicar continuar"): nas paradas RECUPERÁVEIS do loop, em vez de ficar aguardando o usuário,
 * o agente agenda uma retomada automática curta e segue sozinho — desde que o teto absoluto de segurança do
 * [AgentRunBudget] ainda permita. Paradas que dependem de verdade do usuário (aprovação, credencial, chave inválida,
 * sem crédito) continuam aguardando: ver os pontos preservados em AgentLoop.
 */

/** Retomada persistente curta (parada recuperável comum do loop: passos, truncamento, etc.). */
internal const val PERSIST_RESUME_MS = 30_000L

/** Retomada persistente de longo prazo (limite/erro do provedor depois de esgotadas as rodadas normais). */
internal const val PERSIST_LONG_MS = 30 * 60_000L

/**
 * Teto de rodadas da retomada de longo prazo (~24 h de retomadas de 30 min, além das rodadas curtas normais). Como
 * chamadas que falham não somam custo/tokens, o teto absoluto do [AgentRunBudget] por si só não barraria um 429
 * eterno; este teto garante que o modo persistente nunca vire laço infinito.
 */
internal const val PERSIST_MAX_ROUNDS = 48 + dev.fluwy.app.llm.LlmRecovery.AUTO_RESUME_ROUNDS

/**
 * Atraso de retomada quando as rodadas normais de [scheduleAutoResume] se esgotaram. Com o modo persistente ligado e
 * o orçamento absoluto ainda permitindo, categorias recuperáveis-por-espera (inclui o teto de uso do plano, que
 * classifica como RATE_LIMIT) retomam sozinhas com atraso longo fixo, limitadas por [PERSIST_MAX_ROUNDS]. Categorias
 * que dependem do usuário (chave inválida, sem crédito, modelo inexistente, endpoint) são permanentes e continuam
 * parando; NETWORK é tratado à parte por quem chama. Retorna null quando não deve persistir.
 */
internal fun AgentRunner.persistentResumeDelayMillis(
    sessionId: String, category: dev.fluwy.app.llm.LlmRecovery.Category, round: Int,
): Long? {
    if (!AgentRunBudget.shouldPersist(store.settings.persistentMode, budgetAllowsPersistence(sessionId))) return null
    if (category.permanent || category == dev.fluwy.app.llm.LlmRecovery.Category.NETWORK) return null
    if (round > PERSIST_MAX_ROUNDS) return null
    return PERSIST_LONG_MS
}

/**
 * Foto do gasto desta execução para o teto absoluto. Fora do loop não há acesso ao contador de passos/tempo da
 * execução; usamos custo e tokens acumulados na sessão como proxy de gasto (é o que o teto absoluto mede quando
 * não para por passos/tempo). Chamadas que falham não somam custo/tokens, então a retomada persistente de longo
 * prazo (scheduleAutoResume) tem também um teto de rodadas para nunca virar laço infinito.
 */
internal fun AgentRunner.budgetSnapshot(sessionId: String): AgentRunBudget.Snapshot {
    val s = store.session(sessionId)
    val tokens = (s?.tokensIn ?: 0L) + (s?.tokensOut ?: 0L)
    val cost = s?.costUsd?.takeIf { s.hasPricedUsage && it > 0.0 }
    return AgentRunBudget.Snapshot(steps = 0, elapsedMs = 0L, tokensUsed = tokens, costUsd = cost, progressMark = 0L)
}

/** O teto absoluto de segurança ainda permite continuar sozinho nesta sessão? */
internal fun AgentRunner.budgetAllowsPersistence(sessionId: String): Boolean =
    !AgentRunBudget.absoluteExceeded(budgetSnapshot(sessionId))

/**
 * Se o modo persistente estiver ligado e o orçamento absoluto ainda permitir, agenda uma retomada automática curta
 * (SLEEPING + wakeAt curto, depois continuationDirective automático) e retorna true. Caso contrário retorna false, e
 * quem chamou mantém o comportamento de aguardar o usuário (WAITING_USER). Mesmo padrão de continuação automática já
 * usado em AgentLoop e scheduleAutoResume; reaproveita [AgentRunner.autoResumeJobs] para não duplicar jobs.
 */
internal fun AgentRunner.persistOrWait(sessionId: String, reason: String): Boolean {
    if (!AgentRunBudget.shouldPersist(store.settings.persistentMode, budgetAllowsPersistence(sessionId))) return false
    store.session(sessionId) ?: return false
    if (isRunning(sessionId)) return false
    val wakeAt = System.currentTimeMillis() + PERSIST_RESUME_MS
    store.editSession(sessionId) {
        it.copy(status = SessionStatus.SLEEPING, wakeAt = wakeAt, wakeReason = "modo persistente — $reason")
    }
    store.addItem(sessionId, dev.fluwy.app.data.ChatItem.Step(
        tool = "persistent_resume", title = "Modo persistente: retomando sozinho…",
        args = reason, result = "Sem precisar clicar continuar.", status = dev.fluwy.app.data.StepStatus.OK))
    autoResumeJobs.remove(sessionId)?.cancel()
    autoResumeJobs[sessionId] = scope.launch {
        delay(PERSIST_RESUME_MS)
        autoResumeJobs.remove(sessionId)
        val s = store.session(sessionId) ?: return@launch
        if (s.status != SessionStatus.SLEEPING || s.wakeAt != wakeAt || isRunning(sessionId)) return@launch  // usuário já agiu
        store.editSession(sessionId) { it.copy(wakeAt = null, wakeReason = "") }
        send(sessionId, continuationDirective(sessionId, automatic = true), showUserMessage = false)
    }
    return true
}
