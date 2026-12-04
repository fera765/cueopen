package dev.fluwy.app.agent

import dev.fluwy.app.agent.checkpoint.ConversationCheckpoint
import dev.fluwy.app.agent.checkpoint.ConversationRevert
import dev.fluwy.app.agent.checkpoint.WorkspaceCheckpoints
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.SessionStatus
import kotlinx.serialization.json.Json
import java.io.File

/**
 * "Editar mensagem" com revert: cada mensagem do usuário grava um checkpoint (conversa + workspace). Ao reenviar
 * uma mensagem editada, a conversa volta ao estado anterior a ela — histórico (UI e LLM), arquivos do workspace,
 * plano, NOTES.md, gatilhos/agendas/fluxos criados por esta conversa e memórias/lições gravadas depois — e a
 * mensagem nova é enviada. Ações externas já feitas não voltam: [previewRevert] as lista para o aviso.
 */
private val cpJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

private fun AgentRunner.cpFile(sessionId: String, userItemId: String) =
    File(sandbox.workspaceFor(sessionId), ".fluwy/checkpoints/conv-$userItemId.meta")

internal fun AgentRunner.workspaceCheckpoints(sessionId: String) = WorkspaceCheckpoints(sandbox.workspaceFor(sessionId))

/** Rápido (só ids e índices): chamado em send(), antes de a mensagem entrar na sessão. */
internal fun AgentRunner.recordConversationCheckpoint(sessionId: String, userItemId: String) = runCatching {
    val s = store.session(sessionId) ?: return@runCatching
    val st = store.state.value
    val q = runCatching { dev.fluwy.app.webhooks.WebhookHub.queue(ctx).state().chatTriggers }.getOrDefault(emptyList())
    val cp = ConversationCheckpoint(
        userItemId = userItemId, time = System.currentTimeMillis(), itemCount = s.items.size, llmCount = s.llm.size,
        summary = s.summary, compactions = s.compactions,
        scheduledIds = st.scheduled.filter { it.sourceSessionId == sessionId }.map { it.id },
        pollTriggerIds = runCatching { dev.fluwy.app.triggers.TriggerStore.load(ctx) }.getOrDefault(emptyList()).filter { it.sessionId == sessionId }.map { it.id },
        chatTriggerIds = q.filter { it.sessionId == sessionId }.map { it.id },
        workflowIds = dev.fluwy.app.workflow.WorkflowStore.flows.value.map { it.id },
        agentMemory = store.generalAgent().memory,
        memoryIds = st.memories.map { it.id },
    )
    cpFile(sessionId, userItemId).apply { parentFile?.mkdirs() }.writeText(cpJson.encodeToString(ConversationCheckpoint.serializer(), cp))
}.onFailure { dev.fluwy.app.diag.ErrorLog.log("agent", it, "checkpoint da conversa") }

/** Cópia leve dos arquivos (roda no job da mensagem, antes de o agente agir). */
internal fun AgentRunner.snapshotWorkspace(sessionId: String, userItemId: String) = runCatching {
    workspaceCheckpoints(sessionId).snapshot(userItemId)
}.onFailure { dev.fluwy.app.diag.ErrorLog.log("agent", it, "checkpoint do workspace") }

private fun AgentRunner.loadCheckpoint(sessionId: String, userItemId: String): ConversationCheckpoint? =
    cpFile(sessionId, userItemId).takeIf { it.isFile }?.let { f -> runCatching { cpJson.decodeFromString(ConversationCheckpoint.serializer(), f.readText()) }.getOrNull() }

/** O que o revert faria: para a confirmação. null = esta mensagem não tem checkpoint (mensagem antiga). */
data class RevertPreview(val externalActions: List<String>, val filesRestored: Int, val filesDeleted: Int, val filesNotRestored: List<String>, val itemsRemoved: Int)

fun AgentRunner.previewRevert(sessionId: String, userItemId: String): RevertPreview? {
    val s = store.session(sessionId) ?: return null
    loadCheckpoint(sessionId, userItemId) ?: return null
    val after = ConversationRevert.itemsAfter(s, userItemId)
    val files = runCatching { workspaceCheckpoints(sessionId).plan(userItemId) }.getOrNull()
    return RevertPreview(ConversationRevert.externalActions(after), files?.restored?.size ?: 0, files?.deleted?.size ?: 0,
        files?.notRestored.orEmpty(), after.size)
}

/** Reverte até antes de [userItemId] e envia [newText] no lugar. Devolve uma mensagem de erro ou null. */
fun AgentRunner.editAndResend(sessionId: String, userItemId: String, newText: String): String? {
    val s = store.session(sessionId) ?: return "Conversa não encontrada."
    val cp = loadCheckpoint(sessionId, userItemId) ?: return "Esta mensagem é anterior aos pontos de restauração; não dá para reverter."
    val user = s.items.firstOrNull { it.id == userItemId } as? ChatItem.User ?: return "Mensagem não encontrada."
    stop(sessionId)
    val truncated = ConversationRevert.truncate(s, cp) ?: return "Mensagem não encontrada."
    val later = ConversationRevert.itemsAfter(s, userItemId).filterIsInstance<ChatItem.User>().map { it.id }
    // Arquivos
    val files = runCatching { workspaceCheckpoints(sessionId).restore(userItemId) }
        .onFailure { dev.fluwy.app.diag.ErrorLog.log("agent", it, "restaurar checkpoint do workspace") }.getOrNull()
    // Gatilhos, agendas e fluxos criados por esta conversa depois do ponto
    store.state.value.scheduled.filter { it.sourceSessionId == sessionId && it.id !in cp.scheduledIds }.forEach {
        runCatching { dev.fluwy.app.scheduler.Scheduler.cancel(ctx, it.id) }; store.deleteScheduled(it.id)
    }
    runCatching { dev.fluwy.app.triggers.TriggerStore.load(ctx) }.getOrDefault(emptyList())
        .filter { it.sessionId == sessionId && it.id !in cp.pollTriggerIds }
        .forEach { runCatching { dev.fluwy.app.triggers.TriggerEngine.cancel(ctx, it.id) }; dev.fluwy.app.triggers.TriggerStore.remove(ctx, it.id) }
    runCatching {
        val q = dev.fluwy.app.webhooks.WebhookHub.queue(ctx)
        q.state().chatTriggers.filter { it.sessionId == sessionId && it.id !in cp.chatTriggerIds }.forEach { q.removeChatTrigger(it.id) }
    }
    val laterText = ConversationRevert.itemsAfter(s, userItemId).joinToString("\n") { i ->
        when (i) { is ChatItem.Step -> i.args + " " + i.result; is ChatItem.Assistant -> i.text; else -> "" }
    }
    dev.fluwy.app.workflow.WorkflowStore.flows.value.filter { it.id !in cp.workflowIds && laterText.contains(it.id) }.forEach {
        runCatching { dev.fluwy.app.workflow.WorkflowScheduler.cancel(ctx, it.id) }; dev.fluwy.app.workflow.WorkflowStore.delete(it.id)
    }
    // Memórias e lições gravadas depois do ponto (por esta conversa)
    val newMem = store.state.value.memories.filter { it.id !in cp.memoryIds && it.createdAt >= cp.time && (it.sessionId == sessionId || it.sessionId == null) }
    if (newMem.isNotEmpty()) store.deleteMemories(newMem.map { it.id }.toSet())
    if (store.generalAgent().memory.any { it !in cp.agentMemory }) store.editGeneralAgent { a -> a.copy(memory = a.memory.filter { it in cp.agentMemory }) }
    // Histórico
    store.editSession(sessionId) { truncated.copy(status = SessionStatus.IDLE) }
    LlmFailureBudget.reset(sessionId)
    runCatching { workspaceCheckpoints(sessionId).drop(later) }
    later.forEach { cpFile(sessionId, it).delete() }
    runCatching {
        dev.fluwy.app.diag.ErrorLog.log("agent", "Revert por edição: ${ConversationRevert.itemsAfter(s, userItemId).size} item(ns) removido(s), " +
            "arquivos restaurados=${files?.restored?.size ?: 0} apagados=${files?.deleted?.size ?: 0} sem cópia=${files?.notRestored?.size ?: 0}", sessionId, "edit_revert")
    }
    send(sessionId, newText, attachments = user.attachments, quotedReply = user.replyTo)
    return null
}
