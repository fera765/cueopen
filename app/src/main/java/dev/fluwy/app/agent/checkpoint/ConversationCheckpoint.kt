package dev.fluwy.app.agent.checkpoint

import dev.fluwy.app.agent.ActionGate
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.Session
import kotlinx.serialization.Serializable

/**
 * Estado da conversa no instante ANTES de uma mensagem do usuário: base para "Editar e reenviar" com revert.
 * Guarda só índices e ids (o conteúdo dos arquivos fica em [WorkspaceCheckpoints]).
 */
@Serializable
data class ConversationCheckpoint(
    val userItemId: String,
    val time: Long,
    val itemCount: Int,
    val llmCount: Int,
    val summary: String,
    val compactions: Int,
    val scheduledIds: List<String> = emptyList(),
    val pollTriggerIds: List<String> = emptyList(),
    val chatTriggerIds: List<String> = emptyList(),
    val workflowIds: List<String> = emptyList(),
    val agentMemory: List<String> = emptyList(),
    val memoryIds: List<String> = emptyList(),
)

object ConversationRevert {
    /**
     * Sessão como estava antes de [cp]: itens da UI e LlmMessages a partir da mensagem são removidos. Se houve
     * compactação depois do ponto, o índice do histórico não vale mais: volta o resumo daquele momento e um histórico
     * vazio (o resumo já cobre o que veio antes). Se a mensagem não está mais na sessão, devolve null.
     */
    fun truncate(s: Session, cp: ConversationCheckpoint): Session? {
        val idx = s.items.indexOfFirst { it.id == cp.userItemId }
        if (idx < 0) return null
        val llm = if (s.compactions == cp.compactions && cp.llmCount <= s.llm.size) s.llm.take(cp.llmCount) else emptyList()
        return s.copy(items = s.items.take(idx), llm = llm, summary = cp.summary, compactions = cp.compactions,
            wakeAt = null, wakeReason = "")
    }

    /** Itens da UI que serão desfeitos (a mensagem e tudo depois). */
    fun itemsAfter(s: Session, userItemId: String): List<ChatItem> {
        val idx = s.items.indexOfFirst { it.id == userItemId }
        return if (idx < 0) emptyList() else s.items.drop(idx)
    }

    /**
     * Ações externas já executadas depois do ponto (não podem ser desfeitas): aprovações usadas/aprovadas e passos
     * concluídos de ferramentas que enviam, publicam, pagam, transferem, apagam fora do workspace ou mexem em conta.
     */
    fun externalActions(after: List<ChatItem>): List<String> {
        val out = LinkedHashSet<String>()
        after.forEach { i ->
            when (i) {
                is ChatItem.Approval -> if (i.state == "approved" || i.state == "used") out += i.summary.take(140)
                is ChatItem.Step -> if (i.status == dev.fluwy.app.data.StepStatus.OK && i.tool !in LOCAL_TOOLS) {
                    val cat = ActionGate.classify(i.tool, i.title.ifBlank { i.args })
                    if (cat != null) out += "${cat.label}: ${i.title.ifBlank { i.tool }}".take(140)
                }
                is ChatItem.PixQr -> out += "Cobrança Pix gerada: ${i.description.ifBlank { i.keyLabel }}".take(140)
                else -> Unit
            }
        }
        return out.toList()
    }

    /** Ferramentas cujo efeito é só local (desfeito pelo checkpoint): não entram no aviso. */
    private val LOCAL_TOOLS = setOf("file_write", "file_edit", "file_read", "file_list", "file_search", "shell", "notes_write",
        "notes_read", "plan", "update_plan", "exploration_note", "show_cards", "show_ui", "model_switch", "memory_save", "memory_delete")
}
