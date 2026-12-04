package dev.fluwy.app.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Lê um 429/503 de verdade (corpo + headers) em vez de tratar todo 429 como "limite do plano".
 * Fontes: developers.openai.com/siwc (errors-and-recovery) e o padrão OpenAI (`x-ratelimit-*`, `Retry-After`).
 * Puro (JVM).
 */
object RateLimitKind {
    enum class Kind {
        /** Teto do plano do ChatGPT para este app (subscription_sharing_usage_limit_exceeded). O ChatGPT não informa quando libera. */
        APP_CAP,
        /** Limite por minuto/rajada: espera Retry-After (ou reset do header) e tenta de novo. */
        BURST,
        /** Pedidos simultâneos demais na mesma credencial: serializa. */
        CONCURRENCY,
        /** Sem créditos/cota (insufficient_quota): repetir não adianta. */
        QUOTA,
        /** Serviço do plano indisponível agora (503): backoff limitado. */
        UNAVAILABLE,
    }

    data class Info(val kind: Kind, val code: String, val retryAfterMs: Long?, val resetAtMs: Long?)

    private val json = Json { ignoreUnknownKeys = true }

    /** Código do erro: error.code → error.type → detail → "". */
    fun errorCode(body: String): String {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return ""
        val err = root["error"] as? JsonObject
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return err?.s("code")?.ifBlank { err.s("type") }?.ifBlank { null } ?: root.s("detail")
    }

    /** null = não é limite (ex.: 500). [headers] com nomes em minúsculas. */
    fun classify(http: Int, body: String, headers: Map<String, String>, now: Long = System.currentTimeMillis()): Info? {
        val code = errorCode(body)
        val low = (code + " " + body.take(400)).lowercase()
        val retry = retryAfterMs(headers, now)
        val kind = when {
            code == "subscription_sharing_usage_limit_exceeded" || low.contains("usage_limit_exceeded") || low.contains("usagelimitexceeded") -> Kind.APP_CAP
            code == "insufficient_quota" || low.contains("insufficient_quota") -> Kind.QUOTA
            code == "subscription_sharing_usage_unavailable" || code == "subscription_sharing_user_unavailable" -> Kind.UNAVAILABLE
            low.contains("concurren") || low.contains("too many requests in flight") -> Kind.CONCURRENCY
            http == 429 || code.contains("rate_limit") || low.contains("ratelimitexceeded") -> Kind.BURST
            else -> return null
        }
        return Info(kind, code, retry, retry?.let { now + it })
    }

    /** Retry-After (s ou data), retry-after-ms, ou o maior x-ratelimit-reset-* ("1s", "6m0s", "20ms"). */
    fun retryAfterMs(headers: Map<String, String>, now: Long = System.currentTimeMillis()): Long? {
        headers["retry-after-ms"]?.trim()?.toLongOrNull()?.let { return it.coerceAtLeast(0) }
        LlmRetryPolicy.retryAfterMillis(headers["retry-after"], now)?.let { return it }
        return listOfNotNull(headers["x-ratelimit-reset-requests"], headers["x-ratelimit-reset-tokens"])
            .mapNotNull { duration(it) }.maxOrNull()
    }

    /** "6m0s" / "1.5s" / "20ms" / "2h" → ms. */
    fun duration(v: String): Long? {
        val s = v.trim().lowercase()
        if (s.isEmpty()) return null
        s.toDoubleOrNull()?.let { return (it * 1000).toLong() }
        var total = 0.0; var matched = false
        Regex("([0-9.]+)(ms|h|m|s)").findAll(s).forEach { m ->
            val n = m.groupValues[1].toDoubleOrNull() ?: return@forEach
            matched = true
            total += when (m.groupValues[2]) { "ms" -> n; "s" -> n * 1000; "m" -> n * 60_000; else -> n * 3_600_000 }
        }
        return if (matched) total.toLong() else null
    }

    private val SAFE = Regex("^(retry-after(-ms)?|x-ratelimit-.*|x-request-id|openai-processing-ms|openai-version|x-codex-.*|cf-ray|date)$")
    private val SECRET = Regex("auth|cookie|token|key|secret|session", RegexOption.IGNORE_CASE)

    /** Headers que podem ir para o diagnóstico (nunca Authorization/Cookie/qualquer coisa com token). */
    fun safeHeaders(headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { k -> SAFE.matches(k.lowercase()) && !SECRET.containsMatchIn(k.removePrefix("x-ratelimit-")) }.toSortedMap()
}
