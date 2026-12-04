package dev.fluwy.app.browser

import kotlinx.serialization.json.JsonObject

/**
 * Cache curto por argumentos das leituras do API Hub: a mesma chamada repetida em poucos segundos (agente refazendo,
 * fluxo em laço) volta da memória em vez de recarregar a página. Só guarda sucesso; nunca APIs sensíveis/de escrita
 * nem o rascunho "teste". Puro (relógio injetável) para teste JVM.
 */
class WebApiCallCache(private val ttlMs: Long = 60_000, private val max: Int = 64, private val now: () -> Long = System::currentTimeMillis) {
    private data class Entry(val at: Long, val value: String)
    private val map = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Entry>?) = size > max
    }

    /** Chave canônica: slug + args em ordem alfabética, ignorando controles internos (timeout, __*). */
    fun key(slug: String, args: JsonObject): String =
        slug + "|" + args.filterKeys { it != "timeout" && !it.startsWith("__") }.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }

    fun cacheable(slug: String, name: String, sensitive: Boolean, args: JsonObject): Boolean =
        name != "teste" && WebApiRetryPolicy.idempotent(slug, sensitive) && args["no_cache"]?.toString()?.trim('"') != "true"

    @Synchronized fun get(k: String): String? = map[k]?.takeIf { now() - it.at < ttlMs }?.value ?: run { map.remove(k); null }

    @Synchronized fun put(k: String, v: String) { if (v.contains("\"ok\":true") && !v.contains("\"needs_human\":true")) map[k] = Entry(now(), v) }

    /** Resposta do cache marcada para quem chama saber que não houve nova carga. */
    fun mark(v: String): String = if (v.startsWith("{") && !v.contains("\"cached\":")) v.replaceFirst("{", "{\"cached\":true,") else v
}
