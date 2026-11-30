package dev.fluwy.app.webhooks

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer

/**
 * Filtro estruturado (campo/operador/valor) sobre o payload de um evento.
 * - [parse]: converte uma condição em texto ("só e-mails de fulano", "assunto contém boleto", "total > 100")
 *   em regras, usando os campos do schema; o que não for reconhecido vira fallback de correspondência de texto.
 * - [matches]: avalia. Operadores: eq, neq, contains, not_contains, starts_with, gt, gte, lt, lte, exists.
 * Puro (JVM). O agente normalmente monta as regras; o parser é a rede de segurança e o fallback.
 */
object WebhookFilterLogic {
    val OPS = setOf("eq", "neq", "contains", "not_contains", "starts_with", "gt", "gte", "lt", "lte", "exists")

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

    /** Valor no caminho a.b[0].c (null = não existe). */
    fun at(e: JsonElement, path: String): JsonElement? {
        var cur: JsonElement? = e
        for (seg in path.split('.').filter { it.isNotEmpty() }) {
            val name = seg.substringBefore('[')
            if (name.isNotEmpty()) cur = (cur as? JsonObject)?.get(name)
            Regex("\\[(\\d+)\\]").findAll(seg).forEach { m -> cur = (cur as? JsonArray)?.getOrNull(m.groupValues[1].toInt()) }
            if (cur == null) return null
        }
        return cur
    }

    private fun text(e: JsonElement?): String = when (e) { null, JsonNull -> ""; is JsonPrimitive -> e.content; else -> e.toString() }

    fun ruleMatches(r: FilterRule, payload: JsonElement): Boolean {
        val v = at(payload, r.field)
        if (r.op == "exists") return v != null && v != JsonNull && text(v).isNotBlank()
        val a = norm(text(v)); val b = norm(r.value)
        val an = a.replace(',', '.').toDoubleOrNull(); val bn = b.replace(',', '.').toDoubleOrNull()
        return when (r.op) {
            "eq" -> if (an != null && bn != null) an == bn else a == b
            "neq" -> if (an != null && bn != null) an != bn else a != b
            "contains" -> v != null && b.split('|').map { it.trim() }.filter { it.isNotEmpty() }.any { a.contains(it) }
            "not_contains" -> b.split('|').map { it.trim() }.filter { it.isNotEmpty() }.none { a.contains(it) }
            "starts_with" -> a.startsWith(b)
            "gt" -> an != null && bn != null && an > bn
            "gte" -> an != null && bn != null && an >= bn
            "lt" -> an != null && bn != null && an < bn
            "lte" -> an != null && bn != null && an <= bn
            else -> false
        }
    }

    fun matches(f: WebhookFilter, payload: JsonElement): Boolean {
        val rules = f.rules.filter { it.op in OPS && it.field.isNotBlank() }
        val ruleOk = when {
            rules.isEmpty() -> true
            f.mode == "any" -> rules.any { ruleMatches(it, payload) }
            else -> rules.all { ruleMatches(it, payload) }
        }
        if (!ruleOk) return false
        val words = f.text.split(',', ';').map { norm(it) }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val hay = norm(payload.toString())
        return words.all { hay.contains(it) }
    }

    /** Problemas num filtro proposto (campo fora do schema, operador inválido). */
    fun check(f: WebhookFilter, fields: List<String>): List<String> = f.rules.flatMap { r ->
        listOfNotNull(
            if (r.op !in OPS) "operador inválido: ${r.op} (use ${OPS.joinToString()})" else null,
            if (fields.isNotEmpty() && r.field.substringBefore('[') !in fields) "campo fora do formato de saída: ${r.field}" else null,
        )
    }

    // ---------- parser de condição em texto ----------
    private val SENDER = listOf("from", "sender", "sender_name", "remetente", "de", "author", "autor", "from_email", "chat_name", "contato", "from_name")
    private val SUBJECT = listOf("subject", "assunto", "title", "titulo")
    private val TEXT = listOf("text", "texto", "body", "snippet", "message", "mensagem", "content")
    private val OPWORDS = listOf(">=" to "gte", "<=" to "lte", "!=" to "neq", ">" to "gt", "<" to "lt", "=" to "eq",
        " maior ou igual a " to "gte", " menor ou igual a " to "lte", " maior que " to "gt", " menor que " to "lt", " acima de " to "gt", " abaixo de " to "lt",
        " nao contem " to "not_contains", " contem " to "contains", " comeca com " to "starts_with", " igual a " to "eq", " e igual a " to "eq", " diferente de " to "neq")

    private fun pick(fields: List<String>, cands: List<String>): String? {
        val leaf = fields.associateBy { norm(it.substringAfterLast('.')) }
        return cands.firstNotNullOfOrNull { leaf[norm(it)] } ?: fields.firstOrNull { f -> cands.any { c -> norm(f).contains(c) && c.length >= 4 } }
    }

    /** Campo pelo nome (exato ou folha) ou por sinônimo (assunto → subject, remetente → from…). */
    private fun resolve(fields: List<String>, left: String): String? {
        if (left.isBlank()) return null
        fields.firstOrNull { norm(it) == left || norm(it.substringAfterLast('.')) == left }?.let { return it }
        return when {
            SUBJECT.any { norm(it) == left } -> pick(fields, SUBJECT)
            SENDER.any { norm(it) == left } -> pick(fields, SENDER)
            TEXT.any { norm(it) == left } -> pick(fields, TEXT)
            else -> pick(fields, listOf(left))
        }
    }

    private fun clean(v: String) = v.trim().trim('"', '\'', '“', '”', '.', ' ')

    /** Condição em texto → filtro. Cláusulas separadas por " e " / ";" viram regras (modo all). */
    fun parse(condition: String, fields: List<String>): WebhookFilter {
        val c = " " + norm(condition).replace(Regex("^\\s*(so|somente|apenas)\\s+"), "") + " "
        if (c.isBlank()) return WebhookFilter()
        val rules = mutableListOf<FilterRule>(); val leftovers = mutableListOf<String>()
        for (clause0 in c.split(Regex(";|\\s+e\\s+(?=\\S+\\s+(?:contem|nao contem|=|>|<|maior|menor|igual|diferente|comeca|de|do|da)(?:\\s|$))"))) {
            val clause = " " + clause0.trim() + " "
            if (clause.isBlank()) continue
            // 1) "<campo> <op> <valor>" com campo do schema
            val explicit = OPWORDS.firstNotNullOfOrNull { (w, op) ->
                val i = clause.indexOf(w); if (i < 0) return@firstNotNullOfOrNull null
                val left = clause.substring(0, i).trim().split(Regex("\\s+")).lastOrNull().orEmpty()
                val f = resolve(fields, left)
                f?.let { FilterRule(it, op, clean(clause.substring(i + w.length))) }
            }
            if (explicit != null) { rules += explicit; continue }
            // 2) "de/do/da <quem>" → remetente
            val from = Regex("\\b(?:de|do|da|from)\\s+(.+)").find(clause)
            val subj = Regex("\\b(?:assunto|titulo)\\s+(.+)").find(clause)
            val about = Regex("\\b(?:sobre|com|mencionando|contendo)\\s+(.+)").find(clause)
            if (subj != null) {
                val f = pick(fields, SUBJECT); val v = clean(subj.groupValues[1])
                if (f != null) rules += FilterRule(f, "contains", v) else leftovers += v
            } else if (from != null) {
                val f = pick(fields, SENDER); val v = clean(from.groupValues[1].replace(Regex("^(o|a|contato|usuario)\\s+"), ""))
                if (f != null) rules += FilterRule(f, "contains", v) else leftovers += v
            } else if (about != null) {
                val f = pick(fields, TEXT + SUBJECT); val v = clean(about.groupValues[1])
                if (f != null) rules += FilterRule(f, "contains", v) else leftovers += v
            } else {
                val v = clean(clause)
                if (v.length >= 3 && !Regex("^(emails?|e-mails?|mensage(m|ns)|eventos?|qualquer|todos?|tudo)$").matches(v)) leftovers += v
            }
        }
        return WebhookFilter(rules = rules.filter { it.value.isNotBlank() || it.op == "exists" }, mode = "all", text = leftovers.joinToString(", "))
    }

    /** Resumo legível para confirmar com o usuário. */
    fun summary(f: WebhookFilter): String {
        val opLabel = mapOf("eq" to "é igual a", "neq" to "é diferente de", "contains" to "contém", "not_contains" to "não contém", "starts_with" to "começa com",
            "gt" to ">", "gte" to "≥", "lt" to "<", "lte" to "≤", "exists" to "existe")
        val parts = f.rules.map { "${it.field} ${opLabel[it.op] ?: it.op}" + if (it.op == "exists") "" else " \"${it.value}\"" } +
            listOfNotNull(f.text.takeIf { it.isNotBlank() }?.let { "texto contém \"$it\"" })
        return if (parts.isEmpty()) "qualquer evento" else parts.joinToString(if (f.mode == "any") " OU " else " E ")
    }
}
