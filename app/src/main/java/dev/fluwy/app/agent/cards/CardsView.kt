package dev.fluwy.app.agent.cards

import dev.fluwy.app.data.CardEntry
import dev.fluwy.app.data.ChatItem
import java.text.Normalizer

/** Regras puras da exibição adaptativa dos cards (inline × tela cheia, busca e filtro). */
object CardsView {
    const val INLINE_MAX = 8

    data class Inline(val shown: List<IndexedValue<CardEntry>>, val hidden: Int)

    fun inline(items: List<CardEntry>, max: Int = INLINE_MAX): Inline =
        Inline(items.withIndex().take(max).toList(), (items.size - max).coerceAtLeast(0))

    fun selectable(c: ChatItem.Cards) = c.kind == "product" || c.kind == "service"

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** Filtros disponíveis: fontes distintas (loja/site), na ordem em que aparecem. */
    fun sources(items: List<CardEntry>): List<String> = items.map { it.source }.filter { it.isNotBlank() }.distinct().take(20)

    /** Busca (todas as palavras em título/subtítulo/fonte/preço, sem acento) + filtro de fonte. Mantém o índice original. */
    fun filter(items: List<CardEntry>, query: String, source: String?): List<IndexedValue<CardEntry>> {
        val words = norm(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        return items.withIndex().filter { (_, e) ->
            (source.isNullOrBlank() || e.source == source) &&
                (words.isEmpty() || norm("${e.title} ${e.subtitle} ${e.source} ${e.price} ${e.ref}").let { h -> words.all { it in h } })
        }
    }

    /** Altura fixa do card por tipo (todos da linha alinhados). */
    fun cardHeightDp(kind: String): Int = if (kind == "product") 330 else 330  // folga para 2 linhas de meta e fonte maior
}
