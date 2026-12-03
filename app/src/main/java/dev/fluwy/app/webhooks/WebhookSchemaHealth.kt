package dev.fluwy.app.webhooks

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Saúde do formato de saída de um webhook. Divergência de formato é aviso (o evento segue roteado), nunca estado de
 * erro do webhook/gatilho; e ao salvar um webhook o schema é conferido contra eventos reais recentes e payloads de
 * teste com campos opcionais nulos/ausentes, para não falhar depois.
 */
object WebhookSchemaHealth {
    private const val PREFIX = "fora do formato"

    fun isSchemaError(err: String?): Boolean = err?.trim()?.startsWith(PREFIX, ignoreCase = true) == true

    /** JSON Schema de objeto a partir de (campo, tipo, descrição): fora de [required], tudo anulável. */
    fun objectSchema(fields: List<Triple<String, String, String>>, required: List<String>): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(fields.associate { (k, t, d) -> k to buildJsonObject {
            put("type", t); put("description", d); if (k !in required) put("nullable", true) } }))
        put("required", JsonArray(required.map { JsonPrimitive(it) }))
    }

    /** Problemas do schema contra amostras (reais e de teste). Vazio = ok. */
    fun check(schema: JsonObject, sample: JsonObject?, recent: List<JsonObject>): List<String> {
        val tests = sample?.let { WebhookSchema.stressPayloads(schema, it) }.orEmpty()
        val real = recent.take(20).flatMapIndexed { i, p -> WebhookSchema.validate(schema, WebhookSchema.normalizePayload(schema, p)).map { "evento real #${i + 1}: $it" } }
        val synth = tests.flatMapIndexed { i, p -> WebhookSchema.validate(schema, WebhookSchema.normalizePayload(schema, p)).map { "teste #${i + 1}: $it" } }
        return (real + synth).distinct().take(10)
    }
}
