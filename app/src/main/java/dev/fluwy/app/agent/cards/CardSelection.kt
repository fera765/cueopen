package dev.fluwy.app.agent.cards

import dev.fluwy.app.data.CardEntry
import dev.fluwy.app.data.ChatItem

/** Mensagem enviada ao agente quando o usuário escolhe um card. O chat mostra só o chip "Selecionado: X" ([dev.fluwy.app.data.ChatVisibility]). */
object CardSelection {
    const val TAG = "[Seleção]"

    fun message(item: ChatItem.Cards, n: Int, e: CardEntry): String =
        "$TAG Escolhi o item ${n + 1} dos resultados \"${item.title.ifBlank { item.kind }}\": ${e.title}" +
            (if (e.price.isNotBlank()) " — ${e.price}" else "") + (if (e.source.isNotBlank()) " — ${e.source}" else "") +
            (if (e.url.isNotBlank()) "\n${e.url}" else "") + (if (e.ref.isNotBlank()) "\n(ref ${e.ref})" else "") +
            "\nSiga com este item. Antes de qualquer compra, pagamento ou ação irreversível, peça minha confirmação."

    /** Título escolhido a partir da mensagem (null se não for uma seleção). */
    fun chosenTitle(text: String): String? {
        val t = text.trimStart()
        if (!t.startsWith(TAG) && !t.startsWith("[SELECAO", true) && !t.startsWith("[Selecao", true)) return null
        val first = t.lineSequence().first()
        val afterColon = first.substringAfter("\": ", "").ifBlank { first.substringAfter("]").substringAfter(":", first.substringAfter("]")) }
        return afterColon.substringBefore(" — ").trim().ifBlank { "item" }
    }
}
