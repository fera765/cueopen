package dev.fluwy.app.webhooks

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer

/**
 * Filtro estruturado (campo/operador/valor) sobre o payload de um evento — o MESMO avaliador para gatilhos de chat
 * e para o nó de fluxo "Webhook do API Hub".
 * Operadores: eq, neq, contains, not_contains, starts_with, ends_with, gt, gte, lt, lte, exists, not_exists,
 * in, not_in (lista separada por |), regex (seguro, com limites), before, after (datas).
 * [parse] (texto → regras) está em [WebhookFilterParser]. Puro (JVM).
 */
object WebhookFilterLogic {
    val OPS = setOf("eq", "neq", "contains", "not_contains", "starts_with", "ends_with", "gt", "gte", "lt", "lte",
        "exists", "not_exists", "in", "not_in", "regex", "before", "after", "phone")
    /** Campos onde um número de telefone/JID pode estar (op phone procura neles se o campo indicado não casar). */
    private val PHONE_FIELDS = listOf("chat", "from", "author", "sender", "phone", "telefone", "number", "numero", "jid", "wa_id")
    private val NO_VALUE = setOf("exists", "not_exists")
    private val IDX = Regex("\\[(\\d+)\\]")

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

    /** Valor no caminho a.b[0].c (null = não existe). */
    fun at(e: JsonElement, path: String): JsonElement? {
        var cur: JsonElement? = e
        for (seg in path.split('.').filter { it.isNotEmpty() }) {
            val name = seg.substringBefore('[')
            if (name.isNotEmpty()) cur = (cur as? JsonObject)?.get(name)
            IDX.findAll(seg).forEach { m -> cur = (cur as? JsonArray)?.getOrNull(m.groupValues[1].toInt()) }
            if (cur == null) return null
        }
        return cur
    }

    private fun text(e: JsonElement?): String = when (e) { null, JsonNull -> ""; is JsonPrimitive -> e.content; else -> e.toString() }
    private fun alts(b: String) = b.split('|').map { it.trim() }.filter { it.isNotEmpty() }
    private fun num(s: String) = s.replace(Regex("^r\\$\\s*"), "").let { if (Regex("^-?\\d{1,3}(\\.\\d{3})+(,\\d+)?$").matches(it)) it.replace(".", "") else it }.replace(',', '.').toDoubleOrNull()

    fun ruleMatches(r: FilterRule, payload: JsonElement, now: Long = System.currentTimeMillis()): Boolean {
        val v = at(payload, r.field)
        val present = v != null && v != JsonNull && text(v).isNotBlank()
        if (r.op == "exists") return present
        if (r.op == "not_exists") return !present
        // Grupo do WhatsApp: "chat" é o JID do grupo; filtro por número usa o autor (participante).
        val po = payload as? JsonObject
        if (r.op in setOf("eq", "contains", "in", "phone") && text(po?.get("chat")).endsWith("@g.us") &&
            r.field.substringAfterLast('.') in setOf("chat", "from", "sender", "phone", "jid") &&
            alts(r.value).any { it.count(Char::isDigit) >= 8 && PhoneMatch.same(text(po?.get("author")), it) }) return true
        val raw = text(v)
        val a = norm(raw); val b = norm(r.value)
        val an = num(a); val bn = num(b)
        return when (r.op) {
            "eq" -> if (an != null && bn != null) an == bn else a == b
            "neq" -> if (an != null && bn != null) an != bn else a != b
            "contains" -> present && alts(b).any { a.contains(it) || PhoneMatch.same(raw, it) }
            "not_contains" -> alts(b).none { a.contains(it) }
            "starts_with" -> present && alts(b).any { a.startsWith(it) }
            "ends_with" -> present && alts(b).any { a.endsWith(it) }
            "in" -> present && alts(b).any { x -> val xn = num(x); if (an != null && xn != null) an == xn else a == x }
            "not_in" -> alts(b).none { x -> val xn = num(x); if (an != null && xn != null) an == xn else a == x }
            "gt" -> an != null && bn != null && an > bn
            "gte" -> an != null && bn != null && an >= bn
            "lt" -> an != null && bn != null && an < bn
            "lte" -> an != null && bn != null && an <= bn
            "phone" -> PhoneMatch.same(raw, r.value) || PHONE_FIELDS.any { k -> k != r.field && PhoneMatch.same(text((payload as? JsonObject)?.get(k)), r.value) }
            "regex" -> present && SafeRegex.find(r.value, raw)
            "before", "after" -> {
                val t = WebhookDates.parse(raw, now) ?: return false
                val ref = WebhookDates.parse(r.value, now) ?: return false
                if (r.op == "before") t < ref else t > ref
            }
            else -> false
        }
    }

    /** Por que o payload NÃO casa (auditoria): primeira regra que falhou ou o texto ausente; null = casa. */
    fun explain(f: WebhookFilter, payload: JsonElement, now: Long = System.currentTimeMillis()): String? {
        if (matches(f, payload, now)) return null
        val rules = f.rules.filter { it.op in OPS && it.field.isNotBlank() }
        val failed = rules.filterNot { ruleMatches(it, payload, now) }
        if (failed.isNotEmpty() && (f.mode != "any" || failed.size == rules.size))
            return failed.joinToString("; ") { r -> "${r.field} ${OP_LABEL[r.op] ?: r.op} \"${r.value}\" (valor: \"${text(at(payload, r.field)).take(60)}\")" }
        return "texto não contém \"${f.text}\""
    }

    fun matches(f: WebhookFilter, payload: JsonElement, now: Long = System.currentTimeMillis()): Boolean {
        val rules = f.rules.filter { it.op in OPS && it.field.isNotBlank() }
        val ruleOk = when {
            rules.isEmpty() -> true
            f.mode == "any" -> rules.any { ruleMatches(it, payload, now) }
            else -> rules.all { ruleMatches(it, payload, now) }
        }
        if (!ruleOk) return false
        val words = f.text.split(',', ';').map { norm(it) }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val hay = norm(payload.toString())
        return words.all { hay.contains(it) }
    }

    /** Problemas num filtro proposto: operador inválido, campo fora do schema, valor ausente/inválido (número, data, regex). */
    fun check(f: WebhookFilter, fields: List<String>, types: Map<String, String> = emptyMap(), now: Long = System.currentTimeMillis()): List<String> =
        listOfNotNull(if (f.mode !in setOf("all", "any")) "modo inválido: ${f.mode} (use all ou any)" else null) +
        f.rules.flatMap { r ->
            val field = r.field.replace(IDX, "")
            val t = types[field].orEmpty()
            listOfNotNull(
                if (r.op !in OPS) "operador inválido: ${r.op} (use ${OPS.joinToString()})" else null,
                if (fields.isNotEmpty() && field !in fields && r.field.substringBefore('[') !in fields) "campo fora do formato de saída: ${r.field}" else null,
                if (r.op in OPS && r.op !in NO_VALUE && r.value.isBlank()) "valor vazio em ${r.field} ${r.op}" else null,
                if (r.op in setOf("gt", "gte", "lt", "lte") && num(norm(r.value)) == null) "valor não numérico em ${r.field} ${r.op}: ${r.value}" else null,
                if (r.op in setOf("gt", "gte", "lt", "lte") && t.isNotEmpty() && t !in setOf("number", "integer")) "${r.field} é $t; ${r.op} só compara números" else null,
                if (r.op in setOf("before", "after") && WebhookDates.parse(r.value, now) == null) "data inválida em ${r.field} ${r.op}: ${r.value} (use AAAA-MM-DD, DD/MM/AAAA, hoje, ontem, 7d)" else null,
                if (r.op == "regex") SafeRegex.problem(r.value) else null,
            )
        }

    /** Prévia: resumo, problemas e quantos dos [samples] (exemplo + eventos recentes) casam. */
    data class Preview(val summary: String, val problems: List<String>, val matched: Int, val total: Int, val sampleMatches: Boolean)

    fun preview(f: WebhookFilter, fields: List<String>, types: Map<String, String>, sample: JsonElement?, recent: List<JsonElement>, now: Long = System.currentTimeMillis()): Preview {
        val problems = check(f, fields, types, now)
        val hit = if (problems.isEmpty()) recent.count { matches(f, it, now) } else 0
        return Preview(summary(f), problems, hit, recent.size, problems.isEmpty() && sample != null && matches(f, sample, now))
    }

    fun parse(condition: String, fields: List<String>): WebhookFilter = WebhookFilterParser.parse(condition, fields)

    val OP_LABEL = mapOf("eq" to "é igual a", "neq" to "é diferente de", "contains" to "contém", "not_contains" to "não contém", "starts_with" to "começa com",
        "ends_with" to "termina com", "gt" to ">", "gte" to "≥", "lt" to "<", "lte" to "≤", "exists" to "existe", "not_exists" to "não existe",
        "in" to "é um de", "not_in" to "não é nenhum de", "regex" to "casa com a regex", "phone" to "é o telefone", "before" to "antes de", "after" to "depois de")

    /** Resumo legível para confirmar com o usuário. */
    fun summary(f: WebhookFilter): String {
        val parts = f.rules.map { "${it.field} ${OP_LABEL[it.op] ?: it.op}" + if (it.op in NO_VALUE) "" else " \"${it.value}\"" } +
            listOfNotNull(f.text.takeIf { it.isNotBlank() }?.let { "texto contém \"$it\"" })
        return if (parts.isEmpty()) "qualquer evento" else parts.joinToString(if (f.mode == "any") " OU " else " E ")
    }
}
