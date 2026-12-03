package dev.fluwy.app.triggers.guided

import dev.fluwy.app.triggers.guided.GuidedSetup.Opt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Converte o que as ferramentas reais devolvem em opções do assistente (Kotlin puro, testável). */
object GuidedSetupOptions {
    const val MAX = 200

    /** Conversas e grupos do WhatsApp (itens já normalizados pelo SelectModel: id, rótulo, detalhe). */
    fun whatsapp(items: List<Triple<String, String, String>>): List<Opt> =
        items.filter { it.first.isNotBlank() }.map { (id, label, sub) -> Opt(id, label.ifBlank { id }, if (id.endsWith("@g.us")) "grupo" else sub) }.take(MAX)

    private fun JsonElement?.str(): String? = when (this) {
        is JsonPrimitive -> contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        is JsonObject -> (this["email"] ?: this["address"] ?: this["value"]).str()
        else -> null
    }

    /** Remetentes e marcadores dos e-mails recentes (eventos do webhook do Gmail), mais frequentes primeiro. */
    fun gmail(payloads: List<JsonObject>): List<Opt> {
        val from = mutableMapOf<String, Int>(); val labels = mutableMapOf<String, Int>()
        payloads.forEach { p ->
            listOf("from", "sender", "remetente", "from_email").firstNotNullOfOrNull { p[it].str() }?.let { from.merge(it, 1, Int::plus) }
            val l = p["labels"] ?: p["labelIds"] ?: p["label_ids"]
            (l as? JsonArray)?.mapNotNull { it.str() }?.forEach { labels.merge(it, 1, Int::plus) }
        }
        return from.entries.sortedByDescending { it.value }.map { Opt("from:" + it.key, it.key, "remetente") } +
            labels.entries.sortedByDescending { it.value }.filterNot { it.key in setOf("UNREAD", "INBOX") }.map { Opt("label:" + it.key, it.key, "marcador") }
    }

    /** Web APIs do Hub que podem ser lidas (não sensíveis). */
    fun webapis(list: List<Pair<String, String>>): List<Opt> = list.map { (slug, name) -> Opt(slug, name.ifBlank { slug }, slug) }

    /** Contas conectadas: valor = peça|conexão (o mesmo formato do modal "Novo gatilho"). */
    fun connectors(list: List<Triple<String, String, String>>): List<Opt> =
        list.map { (piece, conn, name) -> Opt("$piece|$conn", name.ifBlank { piece.substringAfterLast("piece-") }, piece.substringAfterLast("piece-")) }

    fun hooks(list: List<Pair<String, String>>): List<Opt> = list.map { (slug, name) -> Opt(slug, name.ifBlank { slug }, slug) }
}
