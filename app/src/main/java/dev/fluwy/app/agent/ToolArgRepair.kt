package dev.fluwy.app.agent

import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Autocorreção de chamadas ANTES de executar (Kotlin puro), para o modelo errar menos:
 *  (a) tipos óbvios: "5"→5, "true"→true, valor único→[valor], objeto JSON em texto→objeto;
 *  (b) nome de argumento parecido (snake/camel, sem acento, distância pequena) → nome do esquema;
 *  (c) nome de ferramenta inexistente/oculto → erro curto com o nome certo e um exemplo mínimo (e o grupo é carregado).
 * Ferramentas de conector (uic_*, mcp_*) só recebem a correção de tipos.
 */
object ToolArgRepair {
    data class Fix(val argsJson: String, val fixes: List<String> = emptyList())
    data class Unexposed(val message: String, val loadGroup: String?)

    private val json = Json { isLenient = true }

    private fun params(schema: JsonObject?): JsonObject? =
        (schema?.get("function") as? JsonObject)?.get("parameters") as? JsonObject ?: schema?.takeIf { it.containsKey("properties") }

    fun repair(tool: String, schema: JsonObject?, argsJson: String): Fix {
        val p = params(schema) ?: return Fix(argsJson)
        val props = p["properties"] as? JsonObject ?: return Fix(argsJson)
        val args = runCatching { json.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return Fix(argsJson)
        val external = tool.startsWith("uic_") || tool.startsWith("mcp_")
        val fixes = ArrayList<String>()
        val out = LinkedHashMap<String, JsonElement>()
        args.forEach { (k, v) ->
            val target = if (external || k in props) k else alias(k, props.keys, args.keys) ?: k
            if (target != k) fixes += "$k→$target"
            out[target] = v
        }
        for ((k, v) in out.entries.toList()) {
            val ps = props[k] as? JsonObject ?: continue
            val type = JsonArgsCoercer.typeOf(ps)
            if (type == "string" && v !is JsonPrimitive) continue // não achata objeto em texto: o código da ferramenta decide
            val c = JsonArgsCoercer.coerceValue(v, ps) ?: continue
            if (c != v) { out[k] = c; fixes += "$k:$type" }
        }
        return if (fixes.isEmpty()) Fix(argsJson) else Fix(JsonObject(out).toString(), fixes)
    }

    /** Chave normalizada: sem acento, minúsculas, sem _/-/espaço (camelCase e snake_case coincidem). */
    fun key(k: String) = JsonArgsCoercer.norm(k)

    fun alias(k: String, keys: Set<String>, present: Set<String>): String? {
        val free = keys.filter { it !in present }
        free.firstOrNull { key(it) == key(k) }?.let { return it }
        if (key(k).length < 4) return null
        return free.filter { ToolErrorHints.dist(key(it), key(k)) <= 2 }.singleOrNull()
    }

    /** Exemplo mínimo de chamada gerado do esquema (só obrigatórios, ou o exemplo completo se não houver). */
    fun example(name: String, schema: JsonObject?): String {
        val p = params(schema) ?: return "{\"name\":\"$name\",\"arguments\":{}}"
        val full = ToolSchemaDoc.example(p)
        val req = ToolSchemaDoc.required(p)
        val args = if (req.isEmpty()) full else buildJsonObject { req.forEach { r -> full[r]?.let { put(r, it) } } }
        return buildJsonObject { put("name", JsonPrimitive(name)); put("arguments", args) }.toString()
    }

    private fun nameOf(t: JsonElement) = ((t as? JsonObject)?.get("function") as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull }

    /**
     * Chamada a ferramenta fora da lista deste passo. Devolve null quando não há nada melhor a dizer
     * (o chamador mantém a recusa padrão).
     */
    fun unexposed(name: String, exposed: Set<String>, catalog: JsonArray?, groupOf: (String) -> String? = ToolContextPlanner::groupOf): Unexposed? {
        val byName = catalog.orEmpty().mapNotNull { t -> nameOf(t)?.let { it to (t as JsonObject) } }.toMap()
        fun hidden(tool: String): Unexposed? {
            val g = groupOf(tool) ?: return null
            if (g == "core") return null
            return Unexposed(Prompts.render("tool_repair.hidden_loaded", mapOf("name" to tool, "group" to g, "example" to example(tool, byName[tool]))), g)
        }
        if (name in byName && name !in exposed) return hidden(name)
        val known = (exposed + byName.keys).toSet()
        val best = known.firstOrNull { key(it) == key(name) } ?: ToolErrorHints.similar(name, known, 1).firstOrNull() ?: return null
        if (best !in exposed) return hidden(best)?.let { h ->
            h.copy(message = Prompts.render("tool_repair.renamed", mapOf("name" to name, "tool" to best, "example" to example(best, byName[best]))) + " " + h.message)
        }
        return Unexposed(Prompts.render("tool_repair.renamed", mapOf("name" to name, "tool" to best, "example" to example(best, byName[best]))), null)
    }
}
