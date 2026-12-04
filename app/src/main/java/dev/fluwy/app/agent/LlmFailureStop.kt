package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.SessionStatus

/**
 * Teto de falhas SEGUIDAS do modelo por sessão (somando tentativas, troca de chave e fallbacks). Ao chegar em
 * [MAX], o turno para com estado claro e nada continua tentando em segundo plano (antes um 429 de plano gerava
 * retomadas a cada 10 min por horas). Vale igual para chat, workers e gatilhos: todos passam por
 * [callModelWithRecovery]. Um sucesso zera a contagem; "Tentar de novo" também.
 */
object LlmFailureBudget {
    const val MAX = 5
    private val streak = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Registra uma falha; true quando a sessão atingiu o teto e deve parar. */
    fun onFailure(sessionId: String): Boolean = (streak.merge(sessionId, 1, Int::plus) ?: 1) >= MAX
    fun onSuccess(sessionId: String) { streak.remove(sessionId) }
    fun reset(sessionId: String) { streak.remove(sessionId) }
    fun count(sessionId: String): Int = streak[sessionId] ?: 0

    fun stopTitle(model: String, failures: Int, reason: String): String =
        "Parado: o modelo $model falhou $failures vezes — ${reason.ifBlank { "erro do provedor" }}"
}

/** Para o turno: card "Parado" (sem retomada automática), sessão aguardando o usuário. */
internal fun AgentRunner.stopAfterLlmFailures(sessionId: String, model: String, category: dev.fluwy.app.llm.LlmRecovery.Category, detail: String) {
    val failures = LlmFailureBudget.count(sessionId)
    runCatching { dev.fluwy.app.diag.ErrorLog.log("agent", LlmFailureBudget.stopTitle(model, failures, category.label) + ": " + detail.take(200), sessionId, "llm") }
    autoResumeJobs.remove(sessionId)?.cancel()
    autoResumeRound.remove(sessionId)
    store.session(sessionId)?.items?.filterIsInstance<ChatItem.LlmRecovery>()?.filter { it.state == "waiting" }
        ?.forEach { store.replaceItem(sessionId, it.copy(state = "resolved")) }
    store.addItem(sessionId, ChatItem.LlmRecovery(
        provider = dev.fluwy.app.llm.LlmRecovery.providerLabel(store.settings.baseUrl), model = model,
        category = category.label, detail = SecretVault.redact(sessionId, detail).take(220), attempts = failures,
        advice = category.advice, permanent = true, resumeAt = null, stopped = true))
    pendingRecovery.add(sessionId)
    store.editSession(sessionId) { it.copy(status = SessionStatus.WAITING_USER, wakeAt = null, wakeReason = "") }
}
