package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi

/**
 * Decide o modo de uma Web API (puro, testável na JVM). "http" quando o endpoint descoberto é JSON, responde 2xx,
 * é https e não depende de estado da página (parâmetros assinados/voláteis, CSRF); senão "browser".
 */
object WebApiModeAdvisor {
    data class Advice(val mode: String, val reason: String)

    private val VOLATILE = Regex("(?i)[?&](signature|sig|_signature|x-bogus|xbogus|msToken|csrf[^=]*|xsrf[^=]*|nonce|hmac|token|_token|auth|wbi|w_rid|_t|ts|timestamp)=")
    private val STATE_HEADERS = setOf("x-csrf-token", "x-xsrf-token", "authorization", "x-goog-visitor-id", "x-client-transaction-id", "x-signature")

    fun forEndpoint(url: String, status: Int, contentType: String, method: String = "GET", requestHeaders: Collection<String> = emptyList()): Advice {
        if (WebApiHttpGuard.checkUrl(url) != null) return Advice("browser", "URL não é https pública")
        if (status !in 200..299) return Advice("browser", "status $status")
        if (!contentType.contains("json", true)) return Advice("browser", "resposta não é JSON ($contentType)")
        if (method.uppercase() !in setOf("GET", "POST")) return Advice("browser", "método ${method.uppercase()}")
        if (VOLATILE.containsMatchIn(url)) return Advice("browser", "parâmetro assinado/volátil gerado pela página")
        requestHeaders.map { it.lowercase() }.firstOrNull { it in STATE_HEADERS }?.let { return Advice("browser", "exige cabeçalho de estado da página ($it)") }
        return Advice("http", "JSON reproduzível sem estado de página")
    }

    /** Modo efetivo: http só com especificação; qualquer outro valor (ou ausente) = browser. */
    fun effectiveMode(a: WebApi): String = if (a.mode == "http" && a.http != null) "http" else "browser"

    private val PROBE_REQ = Regex("\"url\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"status\"\\s*:\\s*(\\d+)\\s*,\\s*\"type\"\\s*:\\s*\"([^\"]*)\"")

    /** Linhas de recomendação para a saída do webapi_probe (vazio se não houver requisições). */
    fun annotateProbe(output: String): List<String> = PROBE_REQ.findAll(output).take(8).map { m ->
        val (u, st, type) = m.destructured
        val a = forEndpoint(u, st.toInt(), type)
        "- mode=${a.mode} (${a.reason}): ${u.take(160)}"
    }.toList()
}
