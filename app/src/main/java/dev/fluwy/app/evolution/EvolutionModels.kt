package dev.fluwy.app.evolution

import kotlinx.serialization.Serializable

/** Resumo de métricas de uma janela de tarefas (antes/depois de uma mudança). */
@Serializable
data class EvoStats(val tasks: Int = 0, val successRate: Double = 0.0, val avgTokens: Double = 0.0, val avgMs: Double = 0.0, val toolFailsPerTask: Double = 0.0,
    val callsPerTask: Double = 0.0, val repeatsPerTask: Double = 0.0)

/** Um "commit" da camada evolutiva: uma alteração de um módulo, com diff e métricas antes/depois. */
@Serializable
data class EvoCommit(
    val id: String,
    val ts: Long,
    val goal: String,
    val evidence: String,
    val path: String,
    val before: String? = null,
    val after: String? = null,
    val diff: String = "",
    val status: String = CANARIO,
    val canaryTasks: Int = DEFAULT_CANARY,
    val seen: Int = 0,
    val baseline: EvoStats? = null,
    val result: EvoStats? = null,
    val revertOf: String? = null,
    val note: String = "",
) {
    companion object {
        const val CANARIO = "canário"; const val PROMOVIDA = "promovida"; const val REVERTIDA = "revertida"; const val APLICADA = "aplicada"
        const val DEFAULT_CANARY = 5
    }
}

/** Uma tarefa concluída (métrica da série temporal dos gráficos). */
@Serializable
data class EvoMetric(val ts: Long, val success: Boolean, val tokens: Long, val ms: Long, val toolFails: Map<String, Int> = emptyMap(), val type: String = "",
    /** Chamadas de ferramenta e chamadas falhas repetidas (mesma ferramenta+args após falha). */
    val calls: Int = 0, val repeats: Map<String, Int> = emptyMap())

@Serializable
data class EvoState(val enabled: Boolean = false, val disabled: Map<String, String> = emptyMap(), val lastAuto: Long = 0)
