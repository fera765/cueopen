package dev.fluwy.app.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * "ok:true" sem dado nenhum (results vazio, count 0 ou data nula) virava sucesso silencioso: o agente achava que
 * não existia resultado quando a página tinha parado num intersticial. Aqui vira resultado vazio EXPLÍCITO.
 */
object WebApiEmptyResult {
    fun isEmpty(o: JsonObject): Boolean {
        if ((o["ok"] as? JsonPrimitive)?.contentOrNull != "true" || o["dry_run"] != null) return false
        val results = o["results"]
        if (results is JsonArray) return results.isEmpty()
        if ((o["count"] as? JsonPrimitive)?.intOrNull == 0) return true
        if ("data" in o) { val d = o["data"]; return d == null || d is JsonNull || (d is JsonArray && d.isEmpty()) || (d is JsonPrimitive && d.isString && d.content.isBlank()) }
        return false
    }

    /**
     * Quantos itens reais o código extraiu: data como lista, data.results/items/… ou o primeiro array não vazio,
     * ou 1 para um objeto com conteúdo. Antes só data.results contava e APIs com outro formato viravam "captcha".
     */
    fun countItems(data: kotlinx.serialization.json.JsonElement?): Int = when (data) {
        null, is JsonNull -> 0
        is JsonArray -> data.size
        is JsonPrimitive -> if (data.isString && data.content.isBlank()) 0 else 1
        is JsonObject -> listOf("results", "items", "data", "list", "products", "messages", "rows", "entries")
            .firstNotNullOfOrNull { (data[it] as? JsonArray)?.takeIf { a -> a.isNotEmpty() }?.size }
            ?: data.values.firstNotNullOfOrNull { (it as? JsonArray)?.takeIf { a -> a.isNotEmpty() }?.size }
            ?: if (data.values.any { it is JsonPrimitive && it !is JsonNull && it.content.isNotBlank() && it.content != "0" && it.content != "false" }) 1 else 0
    }

    /** Acrescenta empty:true + hint ao envelope quando vazio; senão devolve igual. */
    fun mark(res: String, hint: String): String {
        val o = runCatching { Json.parseToJsonElement(res) as? JsonObject }.getOrNull() ?: return res
        if (!isEmpty(o) || o["empty"] != null) return res
        return JsonObject(o + mapOf("empty" to JsonPrimitive(true), "hint" to JsonPrimitive(hint))).toString()
    }
}
