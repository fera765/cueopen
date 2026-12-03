package dev.fluwy.app.agent.learning

/**
 * Ponte dos parâmetros aprendidos ([AutoTune]) para quem não conhece o agente (poll de webhooks, Web APIs).
 * Padrão = sem ajuste; o [AgentLearning] se registra ao ser criado.
 */
object TuneHooks {
    @Volatile var param: (String, Double) -> Double = { _, d -> d }
    @Volatile var onPoll: (String, Boolean, String) -> Unit = { _, _, _ -> }

    /** Multiplicador do intervalo de poll do webhook (1..8). */
    fun pollFactor(slug: String): Double = runCatching { param("poll:$slug", 1.0) }.getOrDefault(1.0).coerceIn(1.0, 8.0)
    /** Multiplicador do tempo máximo da Web API (1..2,5). */
    fun timeoutFactor(slug: String): Double = runCatching { param("timeout:webapi:$slug", 1.0) }.getOrDefault(1.0).coerceIn(1.0, 2.5)
    /** Novas tentativas extras da Web API de leitura (0..2). */
    fun extraRetries(slug: String): Int = runCatching { param("retries:webapi:$slug", 0.0) }.getOrDefault(0.0).toInt().coerceIn(0, 2)
}
