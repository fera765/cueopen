package dev.fluwy.app.agent

import dev.fluwy.app.agent.AgentRunner.ToolResult
import dev.fluwy.app.llm.ToolCall

/** Turno do usuário atual (mensagens reais, sem avisos [Sistema]): zera a contagem de repetições bloqueadas. */
internal fun AgentRunner.userTurnOf(sessionId: String): Int =
    store.session(sessionId)?.llm?.count { it.role == "user" && it.content?.startsWith("[Sistema]") != true } ?: 0

/** Antes de executar: chamada idêntica a uma que falhou, ou host já bloqueado, não roda de novo. */
internal fun AgentRunner.ledgerPreCheck(sessionId: String, call: ToolCall): ToolCallLedgerOps.Check {
    val s = store.session(sessionId) ?: return ToolCallLedgerOps.Check.Allow
    val (check, updated) = ToolCallLedgerOps.check(s.toolLedger, call.name, call.argsJson, userTurnOf(sessionId), ledgerStateful(call.name))
    if (updated !== s.toolLedger) store.editSession(sessionId) { it.copy(toolLedger = updated) }
    return check
}

/** Depois de executar: registra sucesso/falha (args sem segredos) na sessão. */
internal fun AgentRunner.ledgerRecord(sessionId: String, call: ToolCall, raw: String, isError: Boolean, blocked: Boolean) {
    if (blocked) return
    val safeArgs = SecretVault.redact(sessionId, call.argsJson)
    store.editSession(sessionId) {
        it.copy(toolLedger = ToolCallLedgerOps.record(it.toolLedger, call.name, safeArgs, raw, isError, System.currentTimeMillis(), ledgerStateful(call.name)))
    }
}

/** isError estruturado: o explícito da ferramenta ou o classificador único sobre o resultado bruto. */
internal fun ToolResult.failed(tool: String): Boolean = isError ?: ToolFailureClassifier.isError(tool, output)

/** Ferramentas de ambiente: o bloqueio de uma chamada idêntica expira após outra chamada bem-sucedida. */
internal fun ledgerStateful(tool: String): Boolean = tool == "shell" ||
    listOf("browser_", "device_", "uic_", "mcp_", "wallet_", "market_", "trade").any { tool.startsWith(it) }

/**
 * Aviso do sistema sobre loop entra no CONTEÚDO do tool_result do lote atual (o modelo ignorava avisos como
 * mensagem role=user). Sem resultado de ferramenta no lote, cai para uma mensagem de usuário.
 */
internal fun appendSystemNoteToToolResult(llm: List<dev.fluwy.app.data.LlmMessage>, note: String, tool: String? = null): List<dev.fluwy.app.data.LlmMessage> {
    val start = ContextPruner.currentBatchStart(llm)
    val idx = (llm.indices.reversed().firstOrNull { it > start && llm[it].role == "tool" && (tool == null || llm[it].name == tool) }
        ?: llm.indices.reversed().firstOrNull { it > start && llm[it].role == "tool" })
        ?: return llm + dev.fluwy.app.data.LlmMessage("user", note)
    return llm.mapIndexed { i, m -> if (i == idx) m.copy(content = (m.content.orEmpty() + "\n\n" + note).trim()) else m }
}
