package dev.fluwy.app.agent

import dev.fluwy.app.data.CardEntry
import dev.fluwy.app.data.ChatItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Valida e limpa os cards do show_cards: só dados estruturados, links/imagens http(s), nada de HTML. */
object ResultCardsParser {
    val KINDS = setOf("product", "news", "website", "search", "service")
    private const val MAX = 12

    private fun clean(s: String, max: Int) = s.replace(Regex("<[^>]+>"), "").replace(Regex("\\s+"), " ").trim().take(max)
    private fun link(s: String) = s.trim().takeIf { it.startsWith("https://") || it.startsWith("http://") }?.take(800).orEmpty()

    /** Um objeto → card limpo (null sem title). Usado também pelos cards gerados de uma fonte ([cards.CardMapping]). */
    fun entry(o: JsonObject): CardEntry? {
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val t = clean(s("title"), 160)
        return if (t.isBlank()) null else CardEntry(
            title = t, subtitle = clean(s("subtitle"), 280), image = link(s("image")), price = clean(s("price"), 40),
            oldPrice = clean(s("oldPrice"), 40), source = clean(s("source"), 60), rating = clean(s("rating"), 20),
            badge = clean(s("badge"), 30), url = link(s("url")), date = clean(s("date"), 40), ref = clean(s("ref"), 80),
        )
    }

    fun parse(kindRaw: String, title: String, itemsEl: JsonElement?): Result<ChatItem.Cards> = runCatching {
        val kind = kindRaw.trim().lowercase().takeIf { it in KINDS } ?: "search"
        val arr = when (itemsEl) {
            is JsonArray -> itemsEl
            // modelos mandam a lista como string (às vezes em cercas ```json, com vírgula final) ou um objeto só
            is JsonPrimitive -> itemsEl.contentOrNull?.let { dev.fluwy.app.agent.cards.CardSourceLoader.lenient(dev.fluwy.app.agent.cards.CardSourceLoader.unwrap(it)).getOrNull() }
                ?.let { it as? JsonArray ?: (it as? kotlinx.serialization.json.JsonObject)?.let { o -> JsonArray(listOf(o)) } }
            is kotlinx.serialization.json.JsonObject -> JsonArray(listOf(itemsEl))
            else -> null
        } ?: error("items precisa ser uma lista de objetos com pelo menos 'title'.")
        val items = arr.mapNotNull { it as? JsonObject }.mapNotNull { entry(it) }.take(MAX)
        if (items.isEmpty()) error("nenhum item válido (cada item precisa de 'title').")
        ChatItem.Cards(kind = kind, title = clean(title, 120), items = items)
    }
}
