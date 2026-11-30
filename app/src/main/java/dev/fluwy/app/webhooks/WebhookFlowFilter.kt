package dev.fluwy.app.webhooks

import kotlinx.serialization.json.Json

/**
 * Filtro do nó de fluxo "Webhook do API Hub" (mesmo avaliador dos gatilhos de chat):
 * - `filter_json`: [WebhookFilter] estruturado (editor da UI ou o agente);
 * - `filter`: condição em texto (legado/atalho) → convertida por [WebhookFilterParser] com os campos do schema.
 * Puro (JVM).
 */
object WebhookFlowFilter {
    const val KEY_JSON = "filter_json"
    const val KEY_TEXT = "filter"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun decode(s: String): WebhookFilter? = runCatching { json.decodeFromString(WebhookFilter.serializer(), s) }.getOrNull()
    fun encode(f: WebhookFilter): String = json.encodeToString(WebhookFilter.serializer(), f)

    fun of(config: Map<String, String>, fields: List<String>): WebhookFilter {
        config[KEY_JSON]?.takeIf { it.isNotBlank() }?.let { decode(it) }?.let { return it }
        val text = config[KEY_TEXT].orEmpty().trim()
        return if (text.isEmpty()) WebhookFilter() else WebhookFilterParser.parse(text, fields)
    }

    /** Problemas do filtro do nó (JSON inválido, campo fora do schema, operador/valor inválido). */
    fun validate(config: Map<String, String>, fields: List<String>, types: Map<String, String> = emptyMap()): List<String> {
        val raw = config[KEY_JSON].orEmpty()
        if (raw.isNotBlank() && decode(raw) == null) return listOf("filter_json inválido: use {\"rules\":[{\"field\":\"…\",\"op\":\"contains\",\"value\":\"…\"}],\"mode\":\"all\"}")
        return WebhookFilterLogic.check(of(config, fields), fields, types)
    }

    /** Config do nó com o filtro estruturado gravado (o texto vira só histórico). */
    fun withFilter(config: Map<String, String>, f: WebhookFilter): Map<String, String> =
        if (f.rules.isEmpty() && f.text.isBlank()) config - KEY_JSON - KEY_TEXT else config - KEY_TEXT + (KEY_JSON to encode(f))
}
