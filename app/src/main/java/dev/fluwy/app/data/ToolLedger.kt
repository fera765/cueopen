package dev.fluwy.app.data

import kotlinx.serialization.Serializable

/** Uma chamada de ferramenta lembrada (args já sem segredos). */
@Serializable
data class ToolCallRecord(val tool: String, val args: String, val at: Long, val error: String = "")

/** Assinatura (ferramenta + args normalizados) que falhou: não é reexecutada enquanto os args não mudarem. */
@Serializable
data class FailedSignature(
    val tool: String,
    val sig: String,
    val args: String,
    val at: Long,
    val error: String,
    /** Ferramenta de ambiente: o bloqueio expira depois de outra chamada bem-sucedida (o ambiente pode ter mudado). */
    val stateful: Boolean = false,
    val successSeqAt: Long = 0,
    /** Repetições bloqueadas no turno do usuário [hitsTurn]. */
    val hits: Int = 0,
    val hitsTurn: Int = 0,
)

@Serializable
data class BlockedHost(val host: String, val at: Long, val reason: String)

/** Estado de falhas por sessão: sobrevive a novas mensagens do usuário e à compactação. */
@Serializable
data class ToolLedger(
    val lastOk: Map<String, ToolCallRecord> = emptyMap(),
    val lastFail: Map<String, ToolCallRecord> = emptyMap(),
    val failed: List<FailedSignature> = emptyList(),
    val hosts: List<BlockedHost> = emptyList(),
    val successSeq: Long = 0,
)
