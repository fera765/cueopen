package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.data.SessionStatus

/**
 * Worker parou pedindo confirmação: espera a decisão do usuário (card no orquestrador) e roda [rerun] do mesmo ponto,
 * quantas vezes ele pedir. Negado → o worker recebe a negativa e segue sem a ação. Cancelamento do usuário propaga.
 */
internal suspend fun AgentRunner.awaitWorkerApprovals(workerId: String, onWait: () -> Unit = {}, onResume: () -> Unit = {}, rerun: suspend () -> Unit) {
    while (true) {
        val pend = WorkerApprovals.pendingFor(workerId) ?: return
        onWait()
        val ok = WorkerApprovals.await(pend.approvalId)
        val sum = (store.session(workerId)?.items?.firstOrNull { it.id == pend.approvalId } as? ChatItem.Approval)?.summary.orEmpty()
        store.editSession(workerId) { it.copy(status = SessionStatus.RUNNING, llm = it.llm + LlmMessage("user",
            dev.fluwy.app.prompts.Prompts.render(if (ok) "runner.5" else "runner.4", mapOf<String, Any?>("summary" to sum, "lb" to "{{")))) }
        onResume()
        rerun()
    }
}
