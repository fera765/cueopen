package dev.fluwy.app.agent

import dev.fluwy.app.data.SelectOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Lista dinâmica (ask_select): converte itens de qualquer fonte (lista do modelo, resultado de Web API, arquivos) em
 * opções id/rótulo, filtra pela busca e monta a resposta só com os ids escolhidos. Puro: testável na JVM.
 */
object SelectModel {
    const val MAX_ITEMS = 800
    val SOURCES = setOf("whatsapp_contacts", "whatsapp_groups", "whatsapp_chats", "files")

    private fun JsonElement?.s(): String? = (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
    private val ID_KEYS = listOf("id", "_serialized", "chat_id", "number", "phone", "path", "url", "slug", "email", "name", "title")
    private val LABEL_KEYS = listOf("label", "name", "title", "nome", "subject", "path", "number", "id")
    private val SUB_KEYS = listOf("sub", "description", "number", "phone", "email", "url", "snippet")

    fun option(e: JsonElement): SelectOption? = when (e) {
        is JsonPrimitive -> e.s()?.let { SelectOption(it, it) }
        is JsonObject -> {
            val id = ID_KEYS.firstNotNullOfOrNull { e[it].s() }
            val label = LABEL_KEYS.firstNotNullOfOrNull { e[it].s() } ?: id
            if (id == null || label == null) null
            else SelectOption(id.take(200), label.take(120), SUB_KEYS.firstNotNullOfOrNull { k -> e[k].s()?.takeIf { it != label && it != id } }.orEmpty().take(120))
        }
        else -> null
    }

    fun parseItems(arr: JsonArray?): List<SelectOption> = arr.orEmpty().mapNotNull { option(it) }.distinctBy { it.id }.take(MAX_ITEMS)

    /** Resultado JSON de ferramenta/Web API: usa `results`, `items`, `data` ou o próprio array. */
    fun fromResult(json: String): List<SelectOption> = runCatching {
        when (val r = Json.parseToJsonElement(json)) {
            is JsonArray -> parseItems(r)
            is JsonObject -> parseItems(listOf("results", "items", "data", "contacts", "groups", "files").firstNotNullOfOrNull { r[it] as? JsonArray })
            else -> emptyList()
        }
    }.getOrDefault(emptyList())

    fun filter(items: List<SelectOption>, query: String): List<SelectOption> {
        val q = query.trim().lowercase()
        return if (q.isEmpty()) items else items.filter { it.label.lowercase().contains(q) || it.sub.lowercase().contains(q) || it.id.lowercase().contains(q) }
    }

    /** "Selecionar todos" aplica só aos itens visíveis (filtrados); se todos já estão marcados, desmarca. */
    fun toggleAll(selected: Set<String>, visible: List<SelectOption>): Set<String> {
        val ids = visible.map { it.id }.toSet()
        return if (ids.isNotEmpty() && selected.containsAll(ids)) selected - ids else selected + ids
    }

    /** Seleção final, na ordem da lista e só com ids que existem (nada inventado pela UI). */
    fun answer(items: List<SelectOption>, selected: Set<String>, multi: Boolean): List<String> =
        items.map { it.id }.filter { it in selected }.let { if (multi) it else it.take(1) }

    /** Fonte válida: conhecida ou webapi:<slug>. */
    fun validSource(src: String) = src in SOURCES || Regex("^webapi:[a-z0-9_]{2,60}$").matches(src)
}
