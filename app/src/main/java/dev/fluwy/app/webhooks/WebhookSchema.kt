package dev.fluwy.app.webhooks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * Formato de saída de um webhook. Aceita JSON Schema (type/properties/required) ou um EXEMPLO do payload
 * (o schema é inferido dele). Valida o payload: campos obrigatórios e tipos; campos extras são tolerados. Puro (JVM).
 */
object WebhookSchema {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String): JsonObject? = runCatching { json.parseToJsonElement(text.trim()) as? JsonObject }.getOrNull()

    fun isJsonSchema(o: JsonObject): Boolean = (o["type"] as? JsonPrimitive)?.content == "object" && o["properties"] is JsonObject

    /** Schema normalizado (sempre JSON Schema). null = texto inválido. */
    fun normalize(text: String): JsonObject? {
        val o = parse(text) ?: return null
        return if (isJsonSchema(o)) o else infer(o)
    }

    fun infer(e: JsonElement): JsonObject = when (e) {
        is JsonObject -> buildJsonObject {
            put("type", "object")
            put("properties", JsonObject(e.mapValues { infer(it.value) }))
            // Campo nulo no exemplo: opcional e anulável (o tipo real é desconhecido).
            put("required", JsonArray(e.filterValues { it !is JsonNull }.keys.map { JsonPrimitive(it) }))
        }
        is JsonArray -> buildJsonObject { put("type", "array"); e.firstOrNull()?.let { put("items", infer(it)) } }
        JsonNull -> buildJsonObject { put("type", ""); put("nullable", true) }
        is JsonPrimitive -> buildJsonObject { put("type", typeOf(e)) }
    }

    /** Tipo declarado (aceita "type": ["string","null"]). */
    fun typeName(schema: JsonObject): String = when (val ty = schema["type"]) {
        is JsonPrimitive -> ty.content
        is JsonArray -> ty.mapNotNull { (it as? JsonPrimitive)?.content }.firstOrNull { it != "null" }.orEmpty()
        else -> ""
    }

    fun nullable(schema: JsonObject): Boolean = (schema["nullable"] as? JsonPrimitive)?.booleanOrNull == true ||
        (schema["type"] as? JsonArray)?.any { (it as? JsonPrimitive)?.content == "null" } == true || typeName(schema) == "null"

    private fun required(schema: JsonObject) = (schema["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty().toSet()

    /** Remove campos nulos que o schema não exige (null em opcional = ausente), em qualquer nível. */
    fun normalizePayload(schema: JsonObject, payload: JsonElement): JsonElement = when (payload) {
        is JsonObject -> {
            val props = schema["properties"] as? JsonObject ?: JsonObject(emptyMap()); val req = required(schema)
            JsonObject(payload.filter { (k, v) -> v !is JsonNull || k in req }.mapValues { (k, v) -> (props[k] as? JsonObject)?.let { normalizePayload(it, v) } ?: v })
        }
        is JsonArray -> (schema["items"] as? JsonObject)?.let { s -> JsonArray(payload.map { normalizePayload(s, it) }) } ?: payload
        else -> payload
    }

    /** Payloads de teste para um schema: o exemplo, com opcionais nulos e com opcionais ausentes. */
    fun stressPayloads(schema: JsonObject, sample: JsonObject): List<JsonObject> {
        val req = required(schema)
        return listOf(sample, JsonObject(sample.mapValues { (k, v) -> if (k in req) v else JsonNull }), JsonObject(sample.filterKeys { it in req }))
    }

    fun typeOf(e: JsonElement): String = when (e) {
        is JsonObject -> "object"; is JsonArray -> "array"; JsonNull -> "null"
        is JsonPrimitive -> when {
            e.isString -> "string"
            e.booleanOrNull != null -> "boolean"
            e.content.toLongOrNull() != null -> "integer"
            e.doubleOrNull != null -> "number"
            else -> "string"
        }
    }

    private fun typeOk(expected: String, actual: String) = expected == actual || (expected == "number" && actual == "integer") || expected.isEmpty()

    /** Erros de validação (vazio = válido). */
    fun validate(schema: JsonObject, payload: JsonElement, path: String = "$"): List<String> {
        val type = typeName(schema)
        val actual = typeOf(payload)
        if (payload is JsonNull) return if (nullable(schema) || type.isEmpty()) emptyList() else listOf("$path: nulo (esperado $type)")
        if (!typeOk(type, actual)) return listOf("$path: tipo $actual (esperado $type)")
        val out = mutableListOf<String>()
        if (payload is JsonObject) {
            val props = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
            val req = required(schema)
            req.forEach { k -> if (k !in payload) out += "$path.$k: obrigatório e ausente" }
            // Nulo em campo opcional conta como ausente (não é erro).
            props.forEach { (k, s) -> val v = payload[k]; if (v != null && s is JsonObject && !(v is JsonNull && k !in req)) out += validate(s, v, "$path.$k") }
        }
        if (payload is JsonArray) (schema["items"] as? JsonObject)?.let { s -> payload.take(20).forEachIndexed { i, v -> out += validate(s, v, "$path[$i]") } }
        return out
    }

    /** Caminhos de campos (a.b, a.c[0].d) com tipo — para sugerir {{ $json.campo }} e montar filtros. */
    fun fields(schema: JsonObject, prefix: String = ""): List<Pair<String, String>> {
        val props = schema["properties"] as? JsonObject ?: return emptyList()
        return props.flatMap { (k, s) ->
            val so = s as? JsonObject ?: return@flatMap emptyList()
            val p = if (prefix.isEmpty()) k else "$prefix.$k"
            val t = typeName(so)
            listOf(p to t) + if (t == "object") fields(so, p) else emptyList()
        }
    }

    fun expressions(schema: JsonObject): List<String> = fields(schema).map { "{{ \$json." + it.first + " }}" }

    /** Exemplo gerado a partir do schema (quando não há sample). */
    fun sampleOf(schema: JsonObject): JsonElement = when (typeName(schema)) {
        "object" -> JsonObject((schema["properties"] as? JsonObject).orEmpty().mapValues { (_, s) -> (s as? JsonObject)?.let(::sampleOf) ?: JsonNull })
        "array" -> JsonArray(listOfNotNull((schema["items"] as? JsonObject)?.let(::sampleOf)))
        "integer" -> JsonPrimitive(1); "number" -> JsonPrimitive(1.5); "boolean" -> JsonPrimitive(true)
        "string" -> JsonPrimitive((schema["example"] as? JsonPrimitive)?.content ?: "exemplo")
        else -> JsonNull
    }

    /** Resumo legível para o modelo/UI: "campo (tipo)" por linha. */
    fun describe(schema: JsonObject): String = fields(schema).joinToString("\n") { "· ${it.first} (${it.second})" }.ifBlank { "(sem campos)" }
}
