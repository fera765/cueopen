package dev.fluwy.app.browser

/**
 * Trava por site enquanto houver verificação humana pendente (diag10: 9 chamadas mercadolivre_busca em ~6 s com o
 * card aberto — toques repetidos em Concluir reexecutavam a chamada a cada toque, e outros caminhos não viam a
 * pendência porque ela era por conversa). Fica no WebApiHub.call, por onde passam agente, workers, fluxos, gatilhos,
 * webhooks e o Hub. Nada aqui contorna a verificação: só evita bater de novo no site até o usuário resolvê-la.
 * Puro (JVM).
 */
object HostVerificationGate {
    /** Intervalo mínimo entre conferências do botão Concluir para o mesmo site. */
    const val CHECK_COOLDOWN_MS = 10_000L
    /** Pendência esquecida sozinha depois disso (o card continua; a próxima chamada real reabre a trava se preciso). */
    const val MAX_HOLD_MS = 30 * 60_000L
    /** Argumento interno que marca a conferência pedida pelo usuário (Concluir). */
    const val CHECK_ARG = "__verify_check"

    private data class Hold(val since: Long, val lastCheck: Long)
    private val holds = HashMap<String, Hold>()

    fun hostKey(url: String): String =
        url.substringAfter("://", url).substringBefore('/').substringBefore('?').substringBefore(':').lowercase()
            .removePrefix("www.").let { h -> h.split('.').takeLast(if (h.endsWith(".com.br") || h.endsWith(".co.uk")) 3 else 2).joinToString(".") }

    @Synchronized fun hold(url: String, now: Long = System.currentTimeMillis()) {
        val k = hostKey(url).ifBlank { return }
        holds[k] = holds[k]?.copy(lastCheck = now) ?: Hold(now, now)
    }

    @Synchronized fun release(url: String) { holds.remove(hostKey(url)) }

    @Synchronized fun pending(url: String, now: Long = System.currentTimeMillis()): Boolean {
        val k = hostKey(url)
        val h = holds[k] ?: return false
        if (now - h.since > MAX_HOLD_MS) { holds.remove(k); return false }
        return true
    }

    /**
     * Pode executar agora? Sem pendência: sim. Com pendência: só a conferência do usuário ([userCheck]) e no máximo
     * uma a cada [CHECK_COOLDOWN_MS].
     */
    @Synchronized fun allow(url: String, userCheck: Boolean, now: Long = System.currentTimeMillis()): Boolean {
        if (!pending(url, now)) return true
        if (!userCheck) return false
        val k = hostKey(url)
        val h = holds.getValue(k)
        if (now - h.lastCheck < CHECK_COOLDOWN_MS) return false
        holds[k] = h.copy(lastCheck = now)
        return true
    }

    /** Resposta sem rede enquanto a verificação está pendente (mantém needs_human para o card único). */
    fun blockedJson(slug: String, url: String): String =
        "{\"api\":\"" + slug + "\",\"ok\":false,\"blocked\":true,\"needs_human\":true,\"pending_verification\":true,\"url\":\"" +
            url.replace("\"", "%22") + "\",\"error\":\"verificação humana pendente em " + hostKey(url) +
            "; nenhuma requisição foi feita\",\"hint\":\"Aguarde o usuário concluir a verificação no card.\"}"

    @Synchronized fun resetForTests() = holds.clear()
}
