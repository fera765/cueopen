package dev.fluwy.app.workflow

import dev.fluwy.app.data.WebApiParam
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json

// Montagem do JSON "args" do nó API Hub a partir dos campos do painel (aceita {{...}}).

object WfApiHubArgs {
    fun parse(json: String): JsonObject = runCatching { Json.parseToJsonElement(json.ifBlank { "{}" }) as JsonObject }.getOrDefault(JsonObject(emptyMap()))

    /** Valor do campo como texto (string sem aspas; número/booleano/objeto como JSON). */
    fun fieldValue(args: JsonObject, name: String): String = args[name]?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: it.toString() }.orEmpty()

    /** Converte o texto digitado: com {{...}} fica string; número/booleano/JSON viram o tipo do parâmetro. */
    fun typed(raw: String, type: String): JsonElement {
        val v = raw.trim()
        if (v.contains("{{")) return JsonPrimitive(raw)
        return when (type.lowercase()) {
            "number", "integer", "int" -> v.toLongOrNull()?.let { JsonPrimitive(it) } ?: v.toDoubleOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(raw)
            "boolean", "bool" -> when (v.lowercase()) { "true", "sim" -> JsonPrimitive(true); "false", "não", "nao" -> JsonPrimitive(false); else -> JsonPrimitive(raw) }
            "object", "array", "json" -> runCatching { Json.parseToJsonElement(v) }.getOrElse { JsonPrimitive(raw) }
            else -> JsonPrimitive(raw)
        }
    }

    /** Atualiza um argumento; vazio remove. Chaves que não são parâmetros da API são preservadas. */
    fun set(current: String, params: List<WebApiParam>, name: String, raw: String): String {
        val args = parse(current).toMutableMap()
        if (raw.isBlank()) args.remove(name) else args[name] = typed(raw, params.firstOrNull { it.name == name }?.type ?: "string")
        return JsonObject(args).toString()
    }

    /** Parâmetros obrigatórios ainda vazios. */
    fun missing(current: String, params: List<WebApiParam>): List<String> {
        val a = parse(current)
        return params.filter { it.required && fieldValue(a, it.name).isBlank() }.map { it.name }
    }
}
