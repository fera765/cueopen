package dev.fluwy.app.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Confere e corrige argumentos contra um JSON Schema simples (properties/required/type/enum), Kotlin puro.
 * Coerção segura: "5"→5, "true"/"sim"→true, 5→"5", texto JSON→objeto/lista, valor solto→[valor], enum sem caixa/acento.
 * Nomes: exato, sem _/-/caixa, sinônimo comum ou parecido (até 2 letras de diferença, único candidato).
 * [strict]: tipo impossível, enum inválido e campo desconhecido viram erro (Web APIs e ações de conector);
 * sem strict só corrige (ferramentas do app aceitam sinônimos próprios).
 */
object JsonArgsCoercer {
    data class Out(val args: JsonObject, val fixes: List<String>, val errors: List<String>)

    private val SYNONYMS = mapOf(
        "q" to "query", "busca" to "query", "search" to "query", "termo" to "query", "pesquisa" to "query",
        "msg" to "message", "mensagem" to "message", "texto" to "text", "body" to "text",
        "para" to "to", "destino" to "to", "destinatario" to "to", "recipient" to "to",
        "limite" to "limit", "max" to "limit", "max_results" to "limit", "quantidade" to "limit", "count" to "limit",
        "pagina" to "page", "assunto" to "subject", "titulo" to "title", "nome" to "name", "url_" to "url", "link" to "url",
        "numero" to "phone", "telefone" to "phone", "number" to "phone", "contato" to "contact",
    )
    private val YES = setOf("true", "sim", "s", "yes", "y", "1", "on", "verdadeiro")
    private val NO = setOf("false", "nao", "não", "n", "no", "0", "off", "falso")
    private val lenient = Json { isLenient = true }

    fun norm(k: String) = java.text.Normalizer.normalize(k, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .lowercase().replace("_", "").replace("-", "").replace(" ", "")

    fun coerce(props: JsonObject, required: List<String>, args: JsonObject, strict: Boolean, ignore: Set<String> = emptySet()): Out {
        val fixes = ArrayList<String>(); val errors = ArrayList<String>()
        val out = LinkedHashMap<String, JsonElement>()
        args.forEach { (k, v) ->
            val target = if (k in props || k in ignore || k.startsWith("__")) k else matchKey(k, props.keys, args.keys)
            if (target != null && target != k) { fixes += "$k→$target"; out[target] = v }
            else if (target == null && strict) errors += "campo desconhecido `$k`"
            else out[k] = v
        }
        for ((k, v) in out.entries.toList()) {
            val p = props[k] as? JsonObject ?: continue
            // Modo leve (ferramentas do app): não embrulha texto em lista nem achata objeto em texto (o código trata).
            if (!strict && ((typeOf(p) == "string" && v !is JsonPrimitive) || (typeOf(p) == "array" && v is JsonPrimitive && !v.content.trim().startsWith("[")))) continue
            val c = coerceValue(v, p)
            if (c == null) { if (strict) errors += "`$k` deveria ser ${typeOf(p)} (veio ${v.toString().take(40)})"; continue }
            if (c != v) { fixes += "$k:${typeOf(p)}"; out[k] = c }
            val enum = enumOf(p)
            if (enum.isNotEmpty() && c is JsonPrimitive) {
                val hit = enum.firstOrNull { it == c.content } ?: enum.firstOrNull { norm(it) == norm(c.content) }
                if (hit == null) { if (strict) errors += "`$k` aceita só: ${enum.joinToString(" | ")}" }
                else if (hit != c.content) { out[k] = JsonPrimitive(hit); fixes += "$k=$hit" }
            }
        }
        val missing = required.filter { r -> out[r].let { it == null || it is JsonNull || (it is JsonPrimitive && it.isString && it.content.isBlank()) } }
        missing.forEach { errors += "faltou `$it` (obrigatório)" }
        return Out(JsonObject(out), fixes, errors)
    }

    private fun matchKey(k: String, keys: Set<String>, present: Set<String>): String? {
        val free = keys.filter { it !in present }
        free.firstOrNull { norm(it) == norm(k) }?.let { return it }
        SYNONYMS[norm(k)]?.let { syn -> free.firstOrNull { norm(it) == norm(syn) } }?.let { return it }
        if (norm(k).length < 4) return null
        val near = free.filter { lev(norm(it), norm(k)) <= 2 }
        return near.singleOrNull()
    }

    fun typeOf(p: JsonObject): String = (p["type"] as? JsonPrimitive)?.contentOrNull ?: if (enumOf(p).isNotEmpty()) "string" else "any"
    fun enumOf(p: JsonObject): List<String> = (p["enum"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    /** Valor convertido para o tipo do campo, ou null se impossível. */
    fun coerceValue(v: JsonElement, p: JsonObject): JsonElement? {
        if (v is JsonNull) return v
        return when (typeOf(p)) {
            "integer" -> when {
                v is JsonPrimitive && !v.isString -> v.contentOrNull?.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 }?.let { JsonPrimitive(it.toLong()) }
                v is JsonPrimitive -> v.content.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 }?.let { JsonPrimitive(it.toLong()) }
                else -> null
            }?.let { if (it.toString() == v.toString()) v else it }
            "number" -> when {
                v is JsonPrimitive && !v.isString && v.doubleOrNull != null -> v
                v is JsonPrimitive -> v.content.trim().replace(',', '.').toDoubleOrNull()?.let { d -> if (d % 1.0 == 0.0) JsonPrimitive(d.toLong()) else JsonPrimitive(d) }
                else -> null
            }
            "boolean" -> when {
                v is JsonPrimitive && !v.isString && v.booleanOrNull != null -> v
                v is JsonPrimitive && !v.isString -> v.content.let { if (it in YES) JsonPrimitive(true) else if (it in NO) JsonPrimitive(false) else null }
                v is JsonPrimitive -> norm(v.content).let { if (it in YES) JsonPrimitive(true) else if (it in NO.map(::norm)) JsonPrimitive(false) else null }
                else -> null
            }
            "string" -> when (v) {
                is JsonPrimitive -> if (v.isString) v else JsonPrimitive(v.content)
                is JsonArray -> if (v.size == 1 && v[0] is JsonPrimitive) JsonPrimitive(v[0].jsonPrimitive.content) else JsonPrimitive(v.toString())
                else -> JsonPrimitive(v.toString())
            }
            "object" -> when (v) {
                is JsonObject -> v
                is JsonPrimitive -> v.contentOrNull?.trim()?.let { t -> if (t.isEmpty()) JsonObject(emptyMap()) else runCatching { lenient.parseToJsonElement(t) as? JsonObject }.getOrNull() }
                else -> null
            }
            "array" -> when (v) {
                is JsonArray -> v
                is JsonPrimitive -> v.contentOrNull?.trim()?.let { t ->
                    if (t.startsWith("[")) runCatching { lenient.parseToJsonElement(t) as? JsonArray }.getOrNull() else JsonArray(listOf(v))
                }
                else -> JsonArray(listOf(v))
            }
            else -> v
        }
    }

    private fun lev(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 3
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}
