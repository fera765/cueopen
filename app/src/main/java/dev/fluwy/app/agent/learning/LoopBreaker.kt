package dev.fluwy.app.agent.learning

import java.util.concurrent.ConcurrentHashMap

/**
 * Quebra-loop geral de ferramentas. A literatura de agentes é clara: repetir a mesma ação que já falhou leva a
 * "thought loops"; refletir sobre a falha e MUDAR de abordagem é o que quebra o ciclo (Reflexion/CRITIC). Aqui, quando
 * a MESMA ferramenta falha com a MESMA assinatura de erro várias vezes seguidas na mesma sessão, devolvemos uma nota
 * forte forçando diagnóstico + mudança de estratégia, em vez de deixar o agente insistir na chamada idêntica.
 *
 * Só conta erros; um sucesso da ferramenta zera o contador dela. Pura e determinística (testável).
 */
object LoopBreaker {
    /** A partir de quantas falhas idênticas seguidas a nota é emitida. */
    const val THRESHOLD = 2

    private val counts = ConcurrentHashMap<String, MutableMap<String, Int>>()

    /** Assinatura estável do erro: minúsculo, dígitos/ids viram #, espaços colapsados, primeiros 120 chars. */
    fun fingerprint(toolName: String, raw: String): String {
        val norm = raw.lowercase()
            .replace(Regex("[0-9a-f]{8,}"), "#")      // ids/hashes
            .replace(Regex("\\d+"), "#")               // números voláteis (timestamps, tamanhos)
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(120)
        return toolName + "|" + norm
    }

    /** Registra uma falha e devolve quantas vezes seguidas essa assinatura já falhou nesta sessão (>=1). */
    fun recordFailure(sessionId: String, fingerprint: String): Int {
        val m = counts.getOrPut(sessionId) { ConcurrentHashMap() }
        val n = (m[fingerprint] ?: 0) + 1
        m[fingerprint] = n
        return n
    }

    /** Sucesso de uma ferramenta zera as assinaturas dela nesta sessão (a estratégia voltou a funcionar). */
    fun recordSuccess(sessionId: String, toolName: String) {
        counts[sessionId]?.keys?.removeAll { it.startsWith("$toolName|") }
    }

    /** Limpa tudo de uma sessão (fim de tarefa). */
    fun clear(sessionId: String) { counts.remove(sessionId) }

    /** True quando a contagem atingiu o limite e a nota de quebra-loop deve ser injetada. */
    fun shouldBreak(count: Int): Boolean = count >= THRESHOLD
}
