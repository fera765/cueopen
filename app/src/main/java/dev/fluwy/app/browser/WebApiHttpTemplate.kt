package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApiHttpSpec
import dev.fluwy.app.data.WebApiParam
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder

/** Montagem da requisição a partir do template e mapeamento da resposta (puro, testável na JVM). */
object WebApiHttpTemplate {
    data class Built(val method: String, val url: String, val headers: Map<String, String>, val body: String?, val contentType: String?)

    private val VAR = Regex("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\}\\}")

    private fun argValue(name: String, args: JsonObject, params: List<WebApiParam>): String {
        val v = args[name]
        return when {
            v == null || v is JsonNull -> params.firstOrNull { it.name == name }?.default.orEmpty()
            v is JsonPrimitive -> v.content
            else -> v.toString()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun jsonEsc(s: String) = JsonPrimitive(s).toString().removeSurrounding("\"")

    /** Troca `{{param}}` pelo valor codificado por [encode]; `{{secret:x}}` fica para o cofre. */
    fun render(t: String, args: JsonObject, params: List<WebApiParam>, encode: (String) -> String): String =
        VAR.replace(t) { m -> encode(argValue(m.groupValues[1], args, params)) }

    fun build(spec: WebApiHttpSpec, args: JsonObject, params: List<WebApiParam> = emptyList()): Built {
        val method = spec.method.uppercase()
        var url = render(spec.url.trim(), args, params, ::enc)
        val q = spec.query.mapNotNull { (k, v) -> render(v, args, params) { it }.takeIf { it.isNotEmpty() }?.let { enc(k) + "=" + enc(it) } }
        if (q.isNotEmpty()) url += (if (url.contains('?')) "&" else "?") + q.joinToString("&")
        val headers = spec.headers.mapValues { (_, v) -> render(v, args, params) { it.replace("\r", "").replace("\n", " ") } }
        val body = spec.body.takeIf { it.isNotBlank() }?.let { b ->
            when (spec.bodyType) {
                "json" -> render(b, args, params, ::jsonEsc).also { runCatching { Json.parseToJsonElement(it) }.getOrElse { e -> throw IllegalArgumentException("body JSON inválido depois do template: ${e.message?.take(120)}") } }
                "form" -> render(b, args, params, ::enc)
                else -> render(b, args, params) { it }
            }
        }
        val ct = body?.let { when (spec.bodyType) { "json" -> "application/json; charset=utf-8"; "form" -> "application/x-www-form-urlencoded; charset=utf-8"; else -> "text/plain; charset=utf-8" } }
        return Built(method, url, headers, body, ct)
    }

    // ---------------- JSONPath simples: $, .chave, ['chave'], [n], [*] e .* ----------------
    private val TOKEN = Regex("\\.([A-Za-z_$][A-Za-z0-9_$-]*)|\\.\\*|\\[(\\d+)\\]|\\[\\*\\]|\\['([^']*)'\\]|\\[\"([^\"]*)\"\\]")

    fun select(root: JsonElement, path: String): List<JsonElement> {
        val p = path.trim().let { if (it.startsWith("$")) it.substring(1) else if (it.isEmpty()) "" else ".$it" }
        var cur = listOf(root)
        var i = 0
        while (i < p.length) {
            val m = TOKEN.find(p, i)?.takeIf { it.range.first == i } ?: throw IllegalArgumentException("JSONPath inválido perto de \"${p.substring(i).take(20)}\"")
            val key = m.groupValues[1].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
            cur = cur.flatMap { e ->
                when {
                    m.value == ".*" || m.value == "[*]" -> when (e) { is JsonArray -> e; is JsonObject -> e.values.toList(); else -> emptyList() }
                    m.groupValues[2].isNotEmpty() -> listOfNotNull((e as? JsonArray)?.getOrNull(m.groupValues[2].toInt()))
                    else -> listOfNotNull((e as? JsonObject)?.get(key))
                }
            }
            i = m.range.last + 1
        }
        return cur
    }

    /** Lista de resultados: [resultsPath] (um array vira seus itens) e, se houver, [fields] por item. */
    fun map(root: JsonElement, resultsPath: String, fields: Map<String, String>, max: Int = 200): List<JsonElement> {
        val sel = select(root, resultsPath)
        val items = if (sel.size == 1 && sel[0] is JsonArray) (sel[0] as JsonArray).toList() else sel
        return items.take(max).map { item ->
            if (fields.isEmpty()) item
            else JsonObject(fields.mapValues { (_, path) -> select(item, path).let { r -> when (r.size) { 0 -> JsonNull; 1 -> r[0]; else -> JsonArray(r) } } })
        }
    }
}
