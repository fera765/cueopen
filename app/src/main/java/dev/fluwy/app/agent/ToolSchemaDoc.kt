package dev.fluwy.app.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Schema JSON compacto + exemplo para o modelo (Web APIs, ações de conector, erros de argumento). Kotlin puro. */
object ToolSchemaDoc {
    data class Field(val name: String, val type: String, val required: Boolean = false, val enum: List<String> = emptyList(),
                     val default: String = "", val description: String = "")

    /**
     * JSON Schema {type:object, properties, required} a partir dos campos.
     * [closed] = true acrescenta additionalProperties:false (fecha o objeto); use só quando o dispatch
     * já rejeita campos extras (ex.: conector_executar). Deixe aberto onde a execução aceita extras (ex.: Web APIs).
     */
    fun schema(fields: List<Field>, closed: Boolean = false): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            fields.forEach { f -> put(f.name, buildJsonObject {
                if (f.type != "any") put("type", f.type)
                if (f.enum.isNotEmpty()) put("enum", buildJsonArray { f.enum.take(30).forEach { add(JsonPrimitive(it)) } })
                if (f.default.isNotBlank()) put("default", f.default)
            }) }
        })
        put("required", buildJsonArray { fields.filter { it.required }.forEach { add(JsonPrimitive(it.name)) } })
        if (closed) put("additionalProperties", false)
    }

    fun props(schema: JsonObject) = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
    fun required(schema: JsonObject) = (schema["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    /** Exemplo válido: obrigatórios + até 2 opcionais (enum → 1º valor, padrão → padrão). */
    fun example(schema: JsonObject): JsonObject {
        val props = props(schema); val req = required(schema)
        val keys = req + props.keys.filter { it !in req }.take(2)
        return JsonObject(keys.associateWith { k -> sample(k, props[k] as? JsonObject ?: JsonObject(emptyMap())) })
    }

    private fun sample(k: String, p: JsonObject): JsonElement {
        val enum = JsonArgsCoercer.enumOf(p)
        val def = (p["default"] as? JsonPrimitive)?.contentOrNull
        val t = JsonArgsCoercer.typeOf(p)
        if (enum.isNotEmpty()) return JsonPrimitive(enum.first())
        if (!def.isNullOrBlank()) return JsonArgsCoercer.coerceValue(JsonPrimitive(def), p) ?: JsonPrimitive(def)
        return when (t) {
            "integer" -> JsonPrimitive(1); "number" -> JsonPrimitive(1); "boolean" -> JsonPrimitive(true)
            "array" -> JsonArray(emptyList()); "object" -> JsonObject(emptyMap()); "any" -> JsonNull
            else -> JsonPrimitive("<$k>")
        }
    }

    /** Uma linha: schema compacto (sem descrições) + exemplo. */
    fun compact(schema: JsonObject): String = "schema=" + strip(schema) + " exemplo=" + example(schema)

    private fun strip(schema: JsonObject): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(props(schema).mapValues { (_, v) -> (v as? JsonObject)?.let { o -> JsonObject(o.filterKeys { it in setOf("type", "enum", "default") }) } ?: v }))
        put("required", schema["required"] ?: JsonArray(emptyList()))
    }

    /** Erro curto: o que está errado, schema e exemplo correto. Nada é executado. */
    fun error(target: String, errors: List<String>, schema: JsonObject): String =
        "ERRO: $target não foi executada — " + errors.take(6).joinToString("; ") + ".\nUse exatamente: " + compact(schema)
}

/** Parâmetro string com valores fechados (enum): guia o modelo e o JsonArgsCoercer normaliza caixa/acento. */
internal fun enumStr(desc: String, vararg values: String): JsonObject = buildJsonObject {
    put("type", "string")
    put("enum", buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
    if (desc.isNotBlank()) put("description", desc)
}

/** Idem, com a lista de valores vinda de uma constante do código (ex.: MemoryGraph.KINDS). */
internal fun enumStr(desc: String, values: List<String>): JsonObject = enumStr(desc, *values.toTypedArray())

/**
 * Fecha o objeto de parâmetros de cada ferramenta (additionalProperties=false): o modelo para de
 * inventar campos e as wires (OpenAI/Anthropic/Responses/Codex) recebem JSON Schema padrão.
 * Sem strict nas wires e com o validador em modo leve, campo extra/sinônimo continua sendo
 * corrigido ou ignorado na execução — o fechamento guia, não quebra.
 */
internal fun closeToolSchemas(tools: JsonArray): JsonArray = buildJsonArray {
    tools.forEach { el ->
        val o = el as? JsonObject
        val fn = o?.get("function") as? JsonObject
        val params = fn?.get("parameters") as? JsonObject
        if (o == null || fn == null || params == null || "additionalProperties" in params) { add(el); return@forEach }
        val closedParams = JsonObject(params + ("additionalProperties" to JsonPrimitive(false)))
        val closedFn = JsonObject(fn + ("parameters" to closedParams))
        add(JsonObject(o + ("function" to closedFn)))
    }
}
