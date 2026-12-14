package dev.fluwy.app.connectors

import dev.fluwy.app.agent.JsonArgsCoercer
import dev.fluwy.app.agent.ToolSchemaDoc
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Schema JSON dos `campos` de uma ação de conector (Activepieces), gerado das props do próprio registro, com cache
 * por conector/ação: conector_acoes repetido devolve só o schema compacto (menos tokens) e conector_executar valida
 * os campos antes de rodar. Kotlin puro (sem rede).
 */
object ConnectorSchema {
    private val cache = ConcurrentHashMap<String, JsonObject>()
    private val seen = ConcurrentHashMap.newKeySet<String>()

    fun key(piece: String, action: String) = "$piece/$action"
    fun cached(piece: String, action: String): JsonObject? = cache[key(piece, action)]
    fun put(piece: String, action: String, schema: JsonObject) { cache[key(piece, action)] = schema }

    /** true se esta conversa já recebeu os campos desta ação (a próxima vez vai só o schema compacto). */
    fun alreadySeen(sessionId: String, piece: String, action: String): Boolean = !seen.add("$sessionId|${key(piece, action)}")

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    fun type(apType: String): String = when (apType.uppercase()) {
        "NUMBER" -> "number"
        "CHECKBOX" -> "boolean"
        "ARRAY", "MULTI_SELECT_DROPDOWN", "STATIC_MULTI_SELECT_DROPDOWN" -> "array"
        "JSON", "OBJECT", "DYNAMIC" -> "object"
        "DROPDOWN" -> "any"
        else -> "string"
    }

    /** Schema a partir de `props` da ação (MARKDOWN é só nota e fica de fora). */
    fun fromProps(props: JsonObject): JsonObject = ToolSchemaDoc.schema(props.entries.mapNotNull { (k, v) ->
        val o = v as? JsonObject ?: return@mapNotNull null
        val t = o.s("type")
        if (t == "MARKDOWN") return@mapNotNull null
        val enum = if (t == "STATIC_DROPDOWN") ((o["options"] as? JsonObject)?.get("options") as? JsonArray)
            ?.mapNotNull { ((it as? JsonObject)?.get("value") as? JsonPrimitive)?.contentOrNull }.orEmpty() else emptyList()
        val hasDefault = o["defaultValue"]?.let { it !is JsonNull } == true
        ToolSchemaDoc.Field(k, type(t), o.s("required") == "true" && !hasDefault, enum,
            (o["defaultValue"] as? JsonPrimitive)?.contentOrNull.orEmpty())
    }, closed = true)

    /** Campos corrigidos ou erro curto com schema e exemplo (nada é executado). */
    fun check(piece: String, action: String, schema: JsonObject, campos: JsonObject): Pair<JsonObject, String?> {
        if (ToolSchemaDoc.props(schema).isEmpty()) return campos to null
        val c = JsonArgsCoercer.coerce(ToolSchemaDoc.props(schema), ToolSchemaDoc.required(schema), campos, strict = true)
        return if (c.errors.isEmpty()) c.args to null
        else campos to ToolSchemaDoc.error("conector_executar $piece/$action", c.errors, schema) + "\n(campos = esse objeto)"
    }
}
