package dev.fluwy.app.browser

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Menos falhas por verificação humana nas Web APIs, SEM burlar anti-bot: aqui só há detecção precoce,
 * cache curto (menos requisições) e marcação `needs_human` para o usuário resolver a verificação UMA vez no Browser.
 * Nada aqui resolve captcha, falsifica fingerprint ou troca de identidade. Puro (JVM).
 */
object ChallengeDetect {
    private val BODY = listOf(
        Regex("g-recaptcha|recaptcha/api|hcaptcha\\.com|h-captcha|turnstile|cf-chl|challenge-platform|captcha-form", RegexOption.IGNORE_CASE) to "captcha na página",
        Regex("just a moment\\.\\.\\.|verify you are human|verificando se você é humano|checking your browser", RegexOption.IGNORE_CASE) to "cloudflare: verificação",
        Regex("unusual traffic|tráfego incomum|/sorry/index", RegexOption.IGNORE_CASE) to "google: verificação anti-robô",
        Regex("are you a robot|você é um robô|robot check|type the characters|digite os caracteres|validatecaptcha", RegexOption.IGNORE_CASE) to "verificação anti-robô",
    )

    /**
     * Motivo da verificação/bloqueio, ou null. [status] HTTP, [body] início da resposta, [headers] em minúsculas.
     * 429 sozinho é limite de ritmo (não precisa de humano) — vira backoff, não `needs_human`.
     */
    fun detect(status: Int, body: String, headers: Map<String, String> = emptyMap()): String? {
        val head = body.take(30_000)
        if (headers["cf-mitigated"].equals("challenge", true)) return "cloudflare: verificação"
        BODY.firstOrNull { it.first.containsMatchIn(head) }?.let { return it.second }
        if (status == 403 && headers["server"].orEmpty().contains("cloudflare", true)) return "cloudflare: acesso bloqueado"
        return null
    }

    /** Status que pedem recuo de ritmo por domínio. */
    fun isRateLimit(status: Int) = status == 429 || status == 403 || status == 503

    /** Retry-After em ms (segundos ou ausente). */
    fun retryAfterMs(header: String?): Long? = header?.trim()?.toLongOrNull()?.takeIf { it in 1..3600 }?.times(1000)
}

/** Cache curto de respostas idênticas (mesma API + mesmos args), só para leituras. TTL por API ([WebApi.cacheTtlS]). */
object WebApiResponseCache {
    private const val MAX = 64
    private data class Entry(val at: Long, val ttlMs: Long, val value: String)
    private val map = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Entry>) = size > MAX
    }

    /** Chave estável: ordem dos args não importa; args internos (__*) ficam de fora. */
    fun key(slug: String, args: JsonObject): String =
        slug + "|" + args.entries.filter { !it.key.startsWith("__") }.sortedBy { it.key }
            .joinToString("&") { it.key + "=" + ((it.value as? JsonPrimitive)?.content ?: it.value.toString()) }

    @Synchronized fun get(key: String, now: Long = System.currentTimeMillis()): String? {
        val e = map[key] ?: return null
        if (now - e.at > e.ttlMs) { map.remove(key); return null }
        return e.value
    }

    /** Só guarda sucesso (ok:true) com TTL > 0. */
    @Synchronized fun put(key: String, value: String, ttlS: Int, now: Long = System.currentTimeMillis()) {
        if (ttlS <= 0 || !value.contains("\"ok\":true")) return
        map[key] = Entry(now, ttlS * 1000L, value)
    }

    @Synchronized fun clear() = map.clear()

    /** Marca a resposta servida do cache. */
    fun markCached(v: String): String = if (v.startsWith("{") && !v.contains("\"cached\":")) v.replaceFirst("{", "{\"cached\":true,") else v
}
