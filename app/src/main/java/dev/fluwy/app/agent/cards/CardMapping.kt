package dev.fluwy.app.agent.cards

import dev.fluwy.app.agent.ResultCardsParser
import dev.fluwy.app.data.CardEntry
import dev.fluwy.app.workflow.WfExpr
import dev.fluwy.app.workflow.WfExprCtx
import dev.fluwy.app.workflow.WfExprError
import dev.fluwy.app.workflow.WfItem
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Gera muitos cards no aparelho a partir de uma fonte + mapeamento escrito pelo LLM (o modelo não manda os 300 itens).
 * Mapeamento: campo do card → template com expressões n8n (`{{ $json.nome }}`, `{{ $json.preco.toFixed(2) }}`,
 * `R$ {{ $json.price }}`), avaliadas pelo [WfExpr] seguro (sem eval). Sem mapeamento, campos com o mesmo nome do
 * card são copiados; o item de exemplo ([sample]) mostra quais campos o LLM espera preencher.
 */
object CardMapping {
    private val TOKEN = Regex("""\{\{\s*([^\{\}]+?)\s*\}\}""")
    val FIELDS = listOf("title", "subtitle", "image", "price", "oldPrice", "source", "rating", "badge", "url", "date", "ref")

    data class Outcome(val items: List<CardEntry>, val skipped: Int, val errors: List<String>) {
        /** Resumo curto para o modelo (erros limitados). */
        fun summary(): String = buildString {
            append("${items.size} card(s) gerado(s)")
            if (skipped > 0) append(", $skipped linha(s) ignorada(s)")
            if (errors.isNotEmpty()) append(". Erros: ").append(errors.take(3).joinToString("; "))
        }
    }

    /** Valida o mapeamento antes de rodar: campos desconhecidos e `title` obrigatório. */
    fun problems(mapping: Map<String, String>, sample: JsonObject?, firstRow: JsonObject? = null, checkTitle: Boolean = true): List<String> {
        val out = mutableListOf<String>()
        mapping.keys.filter { it !in FIELDS }.forEach { out += "campo desconhecido '$it' (use: ${FIELDS.joinToString()})" }
        if (checkTitle && mapping["title"].isNullOrBlank() && sample?.get("title") == null && firstRow?.get("title") == null) out += "falta mapear 'title'"
        val ctx = WfExprCtx(item = WfItem(sample ?: JsonObject(emptyMap())), input = emptyList())
        mapping.forEach { (f, tpl) ->
            val t = if (tpl.trimStart().startsWith("$") && !tpl.contains("{{")) "{{ $tpl }}" else tpl
            TOKEN.findAll(t).forEach { m ->
                val e = m.groupValues[1]
                if (!e.trimStart().startsWith("$")) out += "$f: use expressões com \$json (ex.: {{ \$json.nome }})"
                else try { WfExpr.eval(e, ctx) } catch (x: WfExprError) { out += "$f: ${x.message}" } catch (x: Exception) { out += "$f: expressão inválida" }
            }
        }
        return out.distinct()
    }

    fun run(rows: List<JsonObject>, mapping: Map<String, String>, sample: JsonObject? = null, max: Int = CardSourceLoader.MAX_ROWS): Outcome {
        val effective = LinkedHashMap<String, String>()
        FIELDS.forEach { f ->
            val m = mapping[f]?.takeIf { it.isNotBlank() }
            when {
                m != null -> effective[f] = m
                sample?.containsKey(f) == true || rows.firstOrNull()?.containsKey(f) == true -> effective[f] = "{{ \$json.$f }}"
            }
        }
        val errors = LinkedHashSet<String>()
        var skipped = 0
        val items = rows.asSequence().take(max).mapIndexedNotNull { i, row ->
            val ctx = WfExprCtx(item = WfItem(row), itemIndex = i, input = emptyList())
            val vals = effective.mapValues { (f, tpl) ->
                runCatching { render(tpl, ctx) }.getOrElse { e -> errors += "$f: ${e.message?.take(80)}"; "" }
            }
            val entry = ResultCardsParser.entry(JsonObject(vals.mapValues { JsonPrimitive(it.value) }))
            if (entry == null) { skipped++; if (errors.size < 5) errors += "linha ${i + 1} sem title"; null } else entry
        }.toList()
        return Outcome(items, skipped, errors.toList())
    }

    /** Template puro (`{{ … }}`) ou atalho `$json.x` sem chaves. */
    private fun render(tpl: String, ctx: WfExprCtx): String {
        val t = if (tpl.trimStart().startsWith("$") && !tpl.contains("{{")) "{{ $tpl }}" else tpl
        if (!t.contains("{{")) return t
        return WfExpr.render(t, ctx)
    }
}
