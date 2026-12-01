package dev.fluwy.app.agent.cards

import dev.fluwy.app.agent.ResultCardsParser
import dev.fluwy.app.data.ChatItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * show_cards com muitos itens: `source` (arquivo do workspace — .fluwy/out, JSON/CSV/JSONL — e `items_path`),
 * `mapping` (campo → template `{{ $json.x }}`) e `items` com 1 item de exemplo. O app gera todos os cards localmente.
 */
object CardsFromSource {
    data class Built(val cards: ChatItem.Cards, val report: String)

    fun build(kind: String, title: String, args: JsonObject, workspace: File): Result<Built> = runCatching {
        val src = args["source"]
        val (path, itemsPath) = when (src) {
            is JsonPrimitive -> (src.contentOrNull.orEmpty()) to str(args["items_path"])
            is JsonObject -> str(src["path"]) to str(src["items_path"]).ifBlank { str(args["items_path"]) }
            else -> error("source precisa ser o caminho de um arquivo do workspace (JSON, JSONL ou CSV)")
        }
        val mapping = mappingOf(args["mapping"])
        val sample = sampleOf(args["items"])
        val syntax = CardMapping.problems(mapping, sample, checkTitle = false)
        if (syntax.isNotEmpty()) error("mapeamento inválido: " + syntax.take(4).joinToString("; "))
        val rows = CardSourceLoader.loadFile(workspace, path, itemsPath).getOrThrow()
        val titleProblems = CardMapping.problems(mapping, sample, rows.firstOrNull())
        if (titleProblems.isNotEmpty()) error("mapeamento inválido: " + titleProblems.take(4).joinToString("; ") + " (campos da fonte: " + rows.first().keys.take(12).joinToString() + ")")
        val out = CardMapping.run(rows, mapping, sample)
        if (out.items.isEmpty()) error("nenhum card válido gerado (${out.summary()}). Confira o mapeamento com uma linha da fonte.")
        val base = ResultCardsParser.parse(kind, title, JsonArray(listOf(JsonObject(mapOf("title" to JsonPrimitive("x")))))).getOrThrow()
        Built(base.copy(items = out.items), out.summary())
    }

    private fun str(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** `mapping` como objeto ou texto JSON. */
    fun mappingOf(e: JsonElement?): Map<String, String> {
        val o = when (e) {
            is JsonObject -> e
            is JsonPrimitive -> e.contentOrNull?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            else -> null
        } ?: return emptyMap()
        return o.mapValues { str(it.value) }.filterValues { it.isNotBlank() }
    }

    private fun sampleOf(e: JsonElement?): JsonObject? = when (e) {
        is JsonArray -> e.firstOrNull() as? JsonObject
        is JsonObject -> e
        else -> null
    }
}
