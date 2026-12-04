package dev.fluwy.app.llm

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Transforma um 429/503 classificado em falha com a mensagem e a espera certas (e atualiza a fila da credencial). */
object LlmLimitErrors {
    private fun hhmm(t: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

    /** Mensagem + retryable + espera; null quando não é limite. Puro exceto pelo estado de [CredentialGate]. */
    fun failure(code: Int, text: String, headers: Map<String, String>, apiKey: String, model: String, now: Long = System.currentTimeMillis()): LlmRequestFailure? {
        if (code != 429 && code != 503) return null
        val info = RateLimitKind.classify(code, text, headers, now) ?: return null
        val gate = CredentialGate.gate(apiKey)
        gate.lastInfo = info
        val safe = RateLimitKind.safeHeaders(headers)
        runCatching { dev.fluwy.app.diag.ErrorLog.log("llm", "limite ${info.kind} http=$code code=${info.code.ifBlank { "-" }} modelo=$model headers=$safe") }
        return when (info.kind) {
            RateLimitKind.Kind.APP_CAP -> {
                val until = gate.onAppCap(now, info.resetAtMs)
                LlmRequestFailure(
                    "HTTP 429 — Teto de uso do seu plano do ChatGPT para este app atingido (o ChatGPT não informa quando libera; " +
                        "pauso esta conta e testo de novo às ${hhmm(until)}). Veja em ChatGPT › Configurações › Uso.",
                    retryable = false, retryAfterMillis = until - now,
                )
            }
            RateLimitKind.Kind.BURST -> {
                val wait = info.retryAfterMs ?: 5_000L
                LlmRequestFailure("HTTP 429 — limite de requisições por minuto do provedor; tento de novo em ${(wait / 1000).coerceAtLeast(1)}s.", retryable = true, retryAfterMillis = wait)
            }
            RateLimitKind.Kind.CONCURRENCY -> {
                gate.onConcurrency()
                LlmRequestFailure("HTTP 429 — pedidos simultâneos demais nesta conta; serializando as chamadas.", retryable = true, retryAfterMillis = info.retryAfterMs ?: 2_000L)
            }
            RateLimitKind.Kind.QUOTA -> LlmRequestFailure("HTTP 429 — a conta do provedor está sem créditos/cota (insufficient_quota).", retryable = false)
            RateLimitKind.Kind.UNAVAILABLE -> LlmRequestFailure("HTTP 503 — uso do plano indisponível agora; tento de novo mais tarde.", retryable = true, retryAfterMillis = info.retryAfterMs ?: 30_000L)
        }
    }

    /** Conta pausada pelo teto: falha na hora (0 requisições) para a cadeia passar a outro modelo/credencial. */
    fun pausedFailure(apiKey: String, now: Long = System.currentTimeMillis()): LlmRequestFailure? {
        val until = CredentialGate.pausedUntil(apiKey, now) ?: return null
        return LlmRequestFailure("HTTP 429 — conta pausada pelo teto de uso do plano até ${hhmm(until)} (sem nova requisição).", retryable = false, retryAfterMillis = until - now)
    }
}
