package dev.fluwy.app.webhooks

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.random.Random

/**
 * Regras do loop de poll (sem Android): intervalo, backoff exponencial com jitter, Retry-After/429 da fonte,
 * pausa por economia de bateria e consulta incremental (Gmail "after:"). Puro (JVM).
 */
object WebhookPollPolicy {
    const val MIN_INTERVAL_S = 15
    const val DEFAULT_INTERVAL_S = 60
    const val MAX_INTERVAL_S = 24 * 3600
    private const val MAX_BACKOFF_MS = 30 * 60_000L
    /** Sobreposição da consulta incremental (relógios e atrasos de indexação da fonte); o diff elimina repetidos. */
    const val CURSOR_OVERLAP_S = 600L

    /** Intervalo do usuário × ajuste aprendido (só espaça, 1..8×, após falhas; ver AutoTune). */
    fun intervalMs(h: HubWebhook): Long = (h.intervalSeconds.let { if (it <= 0) DEFAULT_INTERVAL_S else it }.coerceIn(MIN_INTERVAL_S, MAX_INTERVAL_S) * 1000L *
        dev.fluwy.app.agent.learning.TuneHooks.pollFactor(h.slug)).toLong().coerceAtMost(MAX_INTERVAL_S * 1000L)

    /** Espera após [failures] falhas seguidas: intervalo × 2^(n-1), teto 30 min, jitter ±20 %. */
    fun backoffMs(baseMs: Long, failures: Int, rnd: Random = Random.Default): Long {
        if (failures <= 0) return baseMs
        val exp = (baseMs shl (failures - 1).coerceIn(0, 16)).coerceAtMost(MAX_BACKOFF_MS).coerceAtLeast(baseMs)
        val jitter = (exp * 0.2 * (rnd.nextDouble() * 2 - 1)).toLong()
        return (exp + jitter).coerceAtLeast(MIN_INTERVAL_S * 1000L)
    }

    /**
     * Pedido de espera da fonte no texto do erro/envelope: `retry_after_s`, `Retry-After: N`, `retry in N s`
     * ou HTTP 429/“rate limit” (sem número → 60 s). Devolve ms a esperar, ou null.
     */
    fun retryAfterMs(text: String): Long? {
        val t = text.lowercase()
        Regex("retry_after_s\"?\\s*[:=]\\s*\"?(\\d{1,6})").find(t)?.let { return it.groupValues[1].toLong() * 1000 }
        Regex("retry-after\"?\\s*[:=]\\s*\"?(\\d{1,6})").find(t)?.let { return it.groupValues[1].toLong() * 1000 }
        Regex("(?:retry|tente novamente) (?:in|em) (\\d{1,6}) ?s").find(t)?.let { return it.groupValues[1].toLong() * 1000 }
        if (Regex("\\b429\\b|rate.?limit|too many requests|quota").containsMatchIn(t)) return 60_000
        return null
    }

    data class Next(val at: Long, val status: String)

    /** Quando rodar de novo após uma verificação: OK → intervalo; erro → backoff; limite da fonte → max(Retry-After, backoff). */
    fun next(h: HubWebhook, now: Long, ok: Boolean, retryAfterMs: Long?, rnd: Random = Random.Default): Next {
        val base = intervalMs(h)
        if (ok) return Next(now + base, "aguardando")
        val b = backoffMs(base, h.failures + 1, rnd)
        if (retryAfterMs != null) return Next(now + maxOf(retryAfterMs, b).coerceAtMost(6 * 3600_000L), "limite da fonte")
        return Next(now + b, "recuo após ${h.failures + 1} falha(s)")
    }

    /** Pausa por bateria só se o usuário configurou (pauseOnPowerSave) e o aparelho está em economia. */
    const val IDLE_STATUS = "em espera (nenhum gatilho usa)"
    fun idle(hasConsumers: Boolean) = !hasConsumers

    fun pausedByBattery(h: HubWebhook, powerSave: Boolean) = h.pauseOnPowerSave && powerSave

    /** Atrasado o bastante para o watchdog (WorkManager) agir: 2 intervalos + 2 min sem verificar. */
    fun overdue(h: HubWebhook, now: Long): Boolean {
        val next = h.nextPollAt ?: return h.lastPollAt == null || now - h.lastPollAt > 2 * intervalMs(h) + 120_000
        return now > next + intervalMs(h) + 120_000
    }

    private val QUERY_KEYS = listOf("q", "query", "search", "search_query", "consulta")

    /**
     * Consulta incremental: para Gmail (ou qualquer conector cujo campo de busca use a sintaxe do Gmail) com cursor,
     * acrescenta `after:<epoch s>` (com sobreposição) ao campo de busca existente; sem campo de busca ou sem cursor
     * devolve o input igual (o diff por id cuida do resto). historyId não é exposto pelo conector.
     */
    fun incrementalInput(piece: String, input: JsonObject, cursorSec: Long): JsonObject {
        if (cursorSec <= 0 || !piece.lowercase().contains("gmail")) return input
        val key = QUERY_KEYS.firstOrNull { input[it] is JsonPrimitive } ?: return input
        val q = (input[key] as JsonPrimitive).contentOrNull.orEmpty()
        if (Regex("\\b(after|newer_than):").containsMatchIn(q)) return input
        val after = (cursorSec - CURSOR_OVERLAP_S).coerceAtLeast(1)
        return JsonObject(input + (key to JsonPrimitive((q.trim() + " after:$after").trim())))
    }
}
