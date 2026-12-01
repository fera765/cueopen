package dev.fluwy.app.agent

import dev.fluwy.app.data.LlmMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Repara o protocolo antes de qualquer POST: cada assistant.tool_calls é seguido por exatamente
 * um resultado para cada ID, em ordem. Resultado ausente vira marcador explícito de interrupção
 * (não de sucesso); resultados órfãos/duplicados são descartados.
 */
object ToolCallHistoryNormalizer {
    private data class CallRef(val id: String, val name: String?, val origId: String = id)
    private val json = Json { ignoreUnknownKeys = true }

    fun normalize(messages: List<LlmMessage>): List<LlmMessage> {
        val output = ArrayList<LlmMessage>(messages.size)
        val globallySeenCallIds = HashSet<String>()
        var pending = emptyList<CallRef>()
        var results = emptyMap<String, LlmMessage>()

        fun flushPending() {
            if (pending.isEmpty()) return
            pending.forEach { call ->
                output += results[call.id] ?: LlmMessage(
                    role = "tool",
                    content = "interrupted/cancelled: nenhum resultado foi gravado para esta chamada antes da continuação da conversa. " +
                        "A execução da ferramenta pode não ter começado ou pode ter sido interrompida; não assuma sucesso nem repita sem verificar.",
                    toolCallId = call.id,
                    name = call.name,
                )
            }
            pending = emptyList()
            results = emptyMap()
        }

        for (message in messages) {
            if (message.role == "tool") {
                val given = message.toolCallId?.takeIf { it.isNotBlank() }
                // Sem id: casa com a 1ª chamada pendente sem resultado (mesmo nome se houver), em vez de sumir em silêncio.
                val target = if (given == null) pending.firstOrNull { it.id !in results && (message.name == null || it.name == message.name) }
                    ?: pending.firstOrNull { it.id !in results }
                else pending.firstOrNull { (it.id == given || it.origId == given) && it.id !in results }
                if (target != null) results = results + (target.id to message.copy(toolCallId = target.id))
                // Tool result órfão ou duplicado é descartado.
                continue
            }

            // Um novo user/assistant/system não pode ultrapassar chamadas anteriores sem resultado.
            flushPending()
            if (message.role != "assistant" || message.toolCallsJson.isNullOrBlank()) {
                output += message
                continue
            }

            val parsed = parseCalls(message.toolCallsJson)
            // Duplicata na MESMA resposta é descartada; id reusado de um turno anterior (ex.: call_0) é reescrito
            // como "id-2", "id-3"… aqui e nos resultados seguintes, em vez de sumir.
            val inThis = HashSet<String>()
            val unique = parsed.filter { inThis.add(it.ref.id) }.map { p ->
                if (globallySeenCallIds.add(p.ref.id)) p else {
                    var n = 2
                    while ("${p.ref.id}-$n" in globallySeenCallIds) n++
                    val newId = "${p.ref.id}-$n"
                    globallySeenCallIds.add(newId)
                    ParsedCall(CallRef(newId, p.ref.name, p.ref.id), withId(p.raw, newId))
                }
            }
            if (unique.isEmpty()) {
                if (!message.content.isNullOrBlank()) output += message.copy(toolCallsJson = null)
                continue
            }
            val sanitizedJson = JsonArray(unique.map { it.raw }).toString()
            output += message.copy(toolCallsJson = sanitizedJson)
            pending = unique.map { it.ref }
        }
        flushPending()
        return output
    }

    /** Redacts typed UI text before assistant tool calls are persisted or sent again to a provider. */
    fun redactSensitiveToolArguments(raw: String?): String? {
        if (raw.isNullOrBlank()) return raw
        return runCatching {
            val calls = json.parseToJsonElement(raw).jsonArray
            calls.mapNotNull { canonicalizeToolCall(it)?.normalizedJson }
                .takeIf { it.isNotEmpty() }?.let { JsonArray(it).toString() }
        }.getOrNull()
    }

    /** Validates nested function arguments and canonicalizes them to the OpenAI-compatible string form. */
    data class CanonicalToolCall(
        val id: String,
        val name: String,
        val argsJson: String,
        val normalizedJson: JsonElement,
    )

    fun canonicalizeToolCall(element: JsonElement): CanonicalToolCall? = runCatching {
        val call = element.jsonObject
        val id = call["id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@runCatching null
        val function = call["function"]?.jsonObject ?: return@runCatching null
        val name = function["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@runCatching null
        val rawArguments = function["arguments"] ?: return@runCatching null
        val arguments = if (rawArguments is JsonPrimitive && rawArguments.isString) {
            runCatching { json.parseToJsonElement(rawArguments.content) }.getOrElse { json.parseToJsonElement(repairArgs(rawArguments.content)) }
        } else rawArguments
        if (arguments !is JsonObject) return@runCatching null
        val argsJson = arguments.toString()
        val normalizedFunction = JsonObject(function.toMutableMap().apply {
            put("arguments", JsonPrimitive(argsJson))
        })
        val normalizedCall = JsonObject(call.toMutableMap().apply { put("function", normalizedFunction) })
        CanonicalToolCall(id, name, argsJson, redactToolCall(normalizedCall))
    }.getOrNull()

    /**
     * Conserta só defeitos de forma que não mudam o significado: vazio, cercas ```json, texto em volta de um objeto completo
     * e vírgula sobrando. JSON cortado NÃO é completado (um comando pela metade poderia ser executado): segue inválido.
     */
    fun repairArgs(raw: String): String {
        var t = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        if (t.isEmpty() || t == "null") return "{}"
        val start = t.indexOf('{'); val end = t.lastIndexOf('}')
        if (start >= 0 && end > start) t = t.substring(start, end + 1)
        return t.replace(Regex(",\\s*([}\\]])"), "$1")
    }

    private fun redactToolCall(element: JsonElement): JsonElement {
        val call = runCatching { element.jsonObject }.getOrNull() ?: return element
        val function = runCatching { call["function"]?.jsonObject }.getOrNull() ?: return element
        val name = runCatching { function["name"]?.jsonPrimitive?.content }.getOrNull()
        if (name != "device_accessibility_type") return element

        val originalArguments = function["arguments"]
        val argumentsAreString = originalArguments is JsonPrimitive && originalArguments.isString
        val parsedArguments = runCatching {
            if (argumentsAreString) json.parseToJsonElement(originalArguments!!.jsonPrimitive.content).jsonObject
            else originalArguments?.jsonObject
        }.getOrNull()
        val safeArguments = JsonObject((parsedArguments?.toMutableMap() ?: mutableMapOf()).apply {
            put("text", JsonPrimitive("[oculto]"))
        })
        val safeFunction = JsonObject(function.toMutableMap().apply {
            put("arguments", if (argumentsAreString || originalArguments == null) JsonPrimitive(safeArguments.toString()) else safeArguments)
        })
        return JsonObject(call.toMutableMap().apply { put("function", safeFunction) })
    }

    private data class ParsedCall(val ref: CallRef, val raw: JsonElement)

    private fun withId(raw: JsonElement, id: String): JsonElement =
        runCatching { JsonObject(raw.jsonObject + ("id" to JsonPrimitive(id))) }.getOrDefault(raw)

    private fun parseCalls(raw: String): List<ParsedCall> = runCatching {
        json.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
            canonicalizeToolCall(element)?.let { call -> ParsedCall(CallRef(call.id, call.name), call.normalizedJson) }
        }
    }.getOrDefault(emptyList())
}
