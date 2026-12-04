package dev.fluwy.app.llm

import dev.fluwy.app.agent.AdaptiveConcurrency
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Fila global por credencial: agente geral, workers, multi_agents e chamadas rápidas que usam a MESMA conta
 * dividem uma vaga limitada (concorrência adaptativa + intervalo mínimo entre inícios). Também guarda a pausa
 * do teto do plano (APP_CAP): enquanto pausada, nenhuma chamada sai (falha na hora, sem gastar requisição) e a
 * cadeia de modelos passa para outra credencial. Puro (JVM), relógio injetável.
 */
object CredentialGate {
    const val FIRST_PAUSE_MS = 10 * 60_000L
    const val MAX_PAUSE_MS = 60 * 60_000L

    class Gate(maxConcurrent: Int, val minIntervalMs: Long) {
        val concurrency = AdaptiveConcurrency(maxConcurrent)
        private var lastStart = 0L
        @Volatile var pausedUntil = 0L; private set
        private var pauseStep = 0
        @Volatile var lastInfo: RateLimitKind.Info? = null

        /** Quanto esperar antes de iniciar agora (e reserva o horário). */
        fun reserve(now: Long): Long = synchronized(this) {
            val start = maxOf(now, lastStart + minIntervalMs); lastStart = start; start - now
        }

        suspend fun <T> run(clock: () -> Long = System::currentTimeMillis, block: suspend () -> T): T = concurrency.withSlot {
            val wait = reserve(clock())
            if (wait > 0) kotlinx.coroutines.delay(wait)
            block()
        }

        /** Teto do app: pausa 10 → 20 → 40 → 60 min (o ChatGPT não informa o reset). Devolve até quando. */
        fun onAppCap(now: Long, resetAt: Long? = null): Long = synchronized(this) {
            pauseStep++
            val ladder = (FIRST_PAUSE_MS shl (pauseStep - 1).coerceIn(0, 3)).coerceAtMost(MAX_PAUSE_MS)
            pausedUntil = resetAt?.takeIf { it > now } ?: (now + ladder); pausedUntil
        }

        fun onConcurrency() = concurrency.onRateLimit()
        fun onSuccess() = synchronized(this) { pauseStep = 0; pausedUntil = 0; lastInfo = null; concurrency.onSuccess() }
        fun pausedFor(now: Long): Long = (pausedUntil - now).coerceAtLeast(0)
    }

    private val gates = ConcurrentHashMap<String, Gate>()

    /** Chave estável e sem segredo: "oauth:<id>" para credenciais do cofre; hash curto para chaves. */
    fun key(apiKey: String): String = if (apiKey.trim() == dev.fluwy.app.llm.codex.CodexProvider.KEY) "codex" else dev.fluwy.app.llm.auth.ProviderAuth.sentinelId(apiKey)?.let { "oauth:$it" }
        ?: "key:" + MessageDigest.getInstance("SHA-256").digest(apiKey.trim().toByteArray()).take(6).joinToString("") { "%02x".format(it) }

    /** ChatGPT (SIWC/Codex) divide uma cota pequena: 2 simultâneas e 1,5 s entre inícios. Demais: 6 e sem intervalo. */
    fun forKey(key: String): Gate = gates.getOrPut(key) {
        if (key == "oauth:chatgpt" || key.startsWith("codex")) Gate(2, 1_500) else Gate(6, 0)
    }

    fun gate(apiKey: String): Gate = forKey(key(apiKey))

    fun pausedUntil(apiKey: String, now: Long = System.currentTimeMillis()): Long? =
        gates[runCatching { key(apiKey) }.getOrNull() ?: return null]?.pausedUntil?.takeIf { it > now }

    fun reset() = gates.clear()
}
