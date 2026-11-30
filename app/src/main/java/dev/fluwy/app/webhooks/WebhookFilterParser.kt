package dev.fluwy.app.webhooks

import dev.fluwy.app.webhooks.WebhookFilterLogic.norm

/**
 * Condição em texto (pt-BR/en) → [WebhookFilter], usando os campos do schema. Reconhece:
 * - "<campo> <operador> <valor>" com símbolos (>, >=, =, !=) e sinônimos (maior que, acima de, mais de, pelo menos,
 *   no máximo, até, abaixo de, contém, inclui, tem, não contém, sem, começa/termina com, é igual a, é, diferente de,
 *   é um de, corresponde à regex, antes de, depois de, desde, existe, está vazio);
 * - "de/do/da <quem>" → remetente; "assunto <x>" → assunto; "sobre/com/mencionando <x>" → texto;
 * - cláusulas com " e " / ";" (modo all) ou " ou " (modo any).
 * O que não for reconhecido vira fallback de texto. Sempre valide com [WebhookFilterLogic.check] e mostre prévia. Puro (JVM).
 */
object WebhookFilterParser {
    private val SENDER = listOf("from", "sender", "sender_name", "remetente", "de", "author", "autor", "from_email", "chat_name", "contato", "from_name", "quem")
    private val SUBJECT = listOf("subject", "assunto", "title", "titulo")
    private val TEXT = listOf("text", "texto", "body", "snippet", "message", "mensagem", "content", "conteudo", "corpo")
    private val DATE = listOf("date", "data", "created_at", "timestamp", "received_at", "time", "hora", "quando")
    private val VALUE = listOf("total", "valor", "amount", "price", "preco", "value")

    /** Ordem importa: frases mais longas primeiro. */
    private val OPWORDS = listOf(
        ">=" to "gte", "<=" to "lte", "!=" to "neq", "=~" to "regex", ">" to "gt", "<" to "lt", "=" to "eq",
        " maior ou igual a " to "gte", " menor ou igual a " to "lte", " pelo menos " to "gte", " no minimo " to "gte", " no maximo " to "lte",
        " maior que " to "gt", " maior do que " to "gt", " menor que " to "lt", " menor do que " to "lt", " acima de " to "gt", " mais de " to "gt",
        " superior a " to "gt", " abaixo de " to "lt", " menos de " to "lt", " inferior a " to "lt", " ate " to "lte",
        " nao contem " to "not_contains", " nao inclui " to "not_contains", " nao tem " to "not_contains", " sem " to "not_contains",
        " contem " to "contains", " inclui " to "contains", " tem " to "contains", " contains " to "contains",
        " comeca com " to "starts_with", " inicia com " to "starts_with", " starts with " to "starts_with",
        " termina com " to "ends_with", " acaba com " to "ends_with", " ends with " to "ends_with",
        " corresponde a regex " to "regex", " bate com a regex " to "regex", " casa com a regex " to "regex", " regex " to "regex", " matches " to "regex",
        " nao_eh_nenhum_de " to "not_in", " eh_um_de " to "in", " em " to "in",
        " antes de " to "before", " depois de " to "after", " apos " to "after", " desde " to "after", " a partir de " to "after",
        " eh_diferente_de " to "neq", " diferente de " to "neq", " nao_eh " to "neq", " eh_igual_a " to "eq", " igual a " to "eq", " equals " to "eq", " e " to "eq",
    )
    /** Locuções com " e " protegidas antes de separar cláusulas por " e ". */
    private val PHRASES = listOf(" nao e nenhum de " to " nao_eh_nenhum_de ", " e um de " to " eh_um_de ", " e uma de " to " eh_um_de ",
        " e diferente de " to " eh_diferente_de ", " e igual a " to " eh_igual_a ", " nao e " to " nao_eh ")
    private val PHONE = Regex("\\+?\\d[\\d\\s().-]{6,}\\d")
    private val PHONE_CANDS = listOf("chat", "from", "phone", "telefone", "number", "numero", "wa_id", "jid", "author", "sender")
    private val SUFFIX_OPS = listOf(" nao existe " to "not_exists", " esta vazio " to "not_exists", " vazio " to "not_exists", " existe " to "exists", " preenchido " to "exists")

    private fun pick(fields: List<String>, cands: List<String>): String? {
        val leaf = fields.associateBy { norm(it.substringAfterLast('.')) }
        return cands.firstNotNullOfOrNull { leaf[norm(it)] } ?: fields.firstOrNull { f -> cands.any { c -> norm(f).contains(c) && c.length >= 4 } }
    }

    /** Campo pelo nome (exato ou folha) ou por sinônimo (assunto → subject, remetente → from, data → date…). */
    fun resolve(fields: List<String>, left0: String): String? {
        val left = norm(left0).replace(' ', '_')
        if (left.isBlank()) return null
        fields.firstOrNull { norm(it) == left || norm(it.substringAfterLast('.')) == left }?.let { return it }
        return listOf(SUBJECT, SENDER, TEXT, DATE, VALUE).firstOrNull { g -> g.any { norm(it) == left } }?.let { pick(fields, it) } ?: pick(fields, listOf(left))
    }

    private fun clean(v: String) = v.trim().trim('"', '\'', '“', '”', '.', ' ')

    /** Valor de lista "a, b ou c" → "a|b|c". */
    private fun listValue(v: String) = v.split(Regex("\\s*,\\s*|\\s+ou\\s+|\\s*\\|\\s*")).map(::clean).filter { it.isNotEmpty() }.joinToString("|")

    private fun explicit(clause: String, fields: List<String>): FilterRule? {
        SUFFIX_OPS.forEach { (w, op) ->
            val i = clause.indexOf(w)
            if (i > 0) resolve(fields, clause.substring(0, i).trim().split(Regex("\\s+")).lastOrNull().orEmpty())?.let { return FilterRule(it, op) }
        }
        for ((w, op) in OPWORDS) {
            var from = 0
            while (true) {
                val i = clause.indexOf(w, from); if (i < 0) break
                from = i + 1
                val words = clause.substring(0, i).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                // campo pode ter 1 ou 2 palavras ("data de recebimento" → tenta a última e as duas últimas)
                val f = resolve(fields, words.lastOrNull().orEmpty()) ?: resolve(fields, words.takeLast(2).joinToString("_")) ?: continue
                var v = clean(clause.substring(i + w.length))
                if (op == "regex") v = clause.substring(i + w.length).trim().trim('"', '\'', '/')
                if (op in setOf("in", "not_in") || (op in setOf("contains", "eq") && Regex("\\s+ou\\s+|,").containsMatchIn(v))) v = listValue(v)
                if (op in setOf("gt", "gte", "lt", "lte")) v = v.replace(Regex("^(r\\$|\\$)\\s*"), "").replace(Regex("\\s*(reais|real|brl)$"), "")
                val finalOp = if (op == "eq" && '|' in v) "in" else op
                return FilterRule(f, finalOp, v)
            }
        }
        return null
    }

    fun parse(condition: String, fields: List<String>): WebhookFilter {
        val base = PHRASES.fold(" " + norm(condition) + " ") { acc, (a, b) -> acc.replace(a, b) }.trim().replace(Regex("^(so|somente|apenas|quando|se)\\s+"), "")
        if (base.isBlank()) return WebhookFilter()
        val anyMode = Regex("\\s+ou\\s+(?=\\S+\\s+(?:eh_\\S+|contem|nao\\S*|=|>|<|maior|menor|igual|diferente|comeca|termina|de|do|da|antes|depois)(?:\\s|$))").containsMatchIn(" $base ")
        val sep = if (anyMode) Regex(";|\\s+ou\\s+(?=\\S+\\s+(?:eh_\\S+|contem|nao\\S*|=|>|<|maior|menor|igual|diferente|comeca|termina|de|do|da|antes|depois)(?:\\s|$))")
            else Regex(";|\\s+e\\s+(?=\\S+\\s+(?:eh_\\S+|contem|nao\\S*|=|>|<|maior|menor|igual|diferente|comeca|termina|acima|abaixo|de|do|da|antes|depois|tem|inclui)(?:\\s|$))")
        val rules = mutableListOf<FilterRule>(); val leftovers = mutableListOf<String>()
        for (clause0 in (" $base ").split(sep)) {
            val clause = " " + clause0.trim() + " "
            if (clause.isBlank()) continue
            explicit(clause, fields)?.let { rules += it; continue }
            // Telefone ("do número +55 (11) 99999-8888", "contato 11 98888-7777") → op phone no campo de id/remetente.
            PHONE.find(clause)?.let { m ->
                val d = m.value.filter { it.isDigit() }
                val f = pick(fields, PHONE_CANDS)
                if (d.length in 8..15 && f != null) { rules += FilterRule(f, "phone", d); continue }
            }
            val from = Regex("\\b(?:de|do|da|from|enviad[oa]s? por)\\s+(.+)").find(clause)
            val subj = Regex("\\b(?:assunto|titulo)\\s+(.+)").find(clause)
            val about = Regex("\\b(?:sobre|com|mencionando|contendo|falando de)\\s+(.+)").find(clause)
            when {
                subj != null -> add(rules, leftovers, pick(fields, SUBJECT), clean(subj.groupValues[1]))
                from != null -> add(rules, leftovers, pick(fields, SENDER), clean(from.groupValues[1].replace(Regex("^(o|a|contato|usuario)\\s+"), "")))
                about != null -> add(rules, leftovers, pick(fields, TEXT + SUBJECT), clean(about.groupValues[1]))
                else -> {
                    val v = clean(clause)
                    if (v.length >= 3 && !Regex("^(emails?|e-mails?|mensage(m|ns)|eventos?|qualquer|todos?|tudo|novos?)$").matches(v)) leftovers += v
                }
            }
        }
        return WebhookFilter(rules = rules.filter { it.value.isNotBlank() || it.op in setOf("exists", "not_exists") },
            mode = if (anyMode && leftovers.isEmpty()) "any" else "all", text = leftovers.joinToString(", "))
    }

    private fun add(rules: MutableList<FilterRule>, leftovers: MutableList<String>, field: String?, v: String) {
        if (field != null) rules += FilterRule(field, "contains", if (Regex("\\s+ou\\s+").containsMatchIn(v)) listValue(v) else v) else leftovers += v
    }
}
