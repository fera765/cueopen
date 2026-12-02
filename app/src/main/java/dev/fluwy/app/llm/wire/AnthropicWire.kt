package dev.fluwy.app.llm.wire

import dev.fluwy.app.data.LlmMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Anthropic Messages API ↔ formato interno. Header: x-api-key + anthropic-version. */
object AnthropicWire {
    const val VERSION = "2023-06-01"
    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0L

    fun body(messages: List<LlmMessage>, tools: JsonArray?, model: String, maxTokens: Int?): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", maxTokens ?: 8192)
        put("temperature", 0.2)
        val system = messages.filter { it.role == "system" }.mapNotNull { it.content }.joinToString("\n\n")
        if (system.isNotBlank()) put("system", system)
        put("messages", messages(messages))
        if (tools != null && tools.isNotEmpty()) put("tools", buildJsonArray { tools.forEach { t ->
            val f = (t as? JsonObject)?.get("function") as? JsonObject ?: return@forEach
            add(buildJsonObject {
                put("name", f.s("name")); if (f.s("description").isNotBlank()) put("description", f.s("description"))
                put("input_schema", f["parameters"] ?: buildJsonObject { put("type", "object") })
            })
        } })
    }

    /** Une turnos consecutivos do mesmo papel (a API exige alternância) e agrupa tool_results numa mensagem user. */
    fun messages(messages: List<LlmMessage>): JsonArray {
        val turns = mutableListOf<Pair<String, MutableList<JsonElement>>>()
        fun push(role: String, block: JsonElement) {
            if (turns.lastOrNull()?.first == role) turns.last().second.add(block) else turns.add(role to mutableListOf(block))
        }
        fun text(t: String) = buildJsonObject { put("type", "text"); put("text", t) }
        messages.forEach { m ->
            when (m.role) {
                "user" -> push("user", text(m.content.orEmpty().ifEmpty { " " }))
                "assistant" -> {
                    if (!m.content.isNullOrBlank()) push("assistant", text(m.content))
                    m.toolCallsJson?.let { raw -> (runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonArray)?.forEach { c ->
                        val o = c as? JsonObject ?: return@forEach
                        val f = o["function"] as? JsonObject ?: return@forEach
                        val input = runCatching { json.parseToJsonElement(f.s("arguments").ifBlank { "{}" }) as JsonObject }.getOrElse { JsonObject(emptyMap()) }
                        push("assistant", buildJsonObject { put("type", "tool_use"); put("id", o.s("id")); put("name", f.s("name")); put("input", input) })
                    } }
                }
                "tool" -> push("user", buildJsonObject { put("type", "tool_result"); put("tool_use_id", m.toolCallId.orEmpty()); put("content", m.content.orEmpty()) })
            }
        }
        return buildJsonArray { turns.forEach { (role, blocks) -> add(buildJsonObject { put("role", role); put("content", JsonArray(blocks)) }) } }
    }

    fun toChatCompletion(body: String): String {
        val o = runCatching { json.parseToJsonElement(body) as JsonObject }.getOrNull() ?: return body
        if (o.s("type") == "error") return body
        val blocks = (o["content"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val text = blocks.filter { it.s("type") == "text" }.joinToString("") { it.s("text") }
        val uses = blocks.filter { it.s("type") == "tool_use" }
        val u = o["usage"] as? JsonObject
        val finish = when (o.s("stop_reason")) { "max_tokens" -> "length"; "tool_use" -> "tool_calls"; else -> "stop" }
        return buildJsonObject {
            put("choices", buildJsonArray { add(buildJsonObject {
                put("finish_reason", finish)
                put("message", buildJsonObject {
                    put("role", "assistant")
                    if (text.isNotEmpty()) put("content", text) else put("content", null as String?)
                    if (uses.isNotEmpty()) put("tool_calls", buildJsonArray { uses.forEach { b -> add(buildJsonObject {
                        put("id", b.s("id")); put("type", "function")
                        put("function", buildJsonObject { put("name", b.s("name")); put("arguments", (b["input"] ?: JsonObject(emptyMap())).toString()) })
                    }) } })
                })
            }) })
            put("usage", buildJsonObject {
                put("prompt_tokens", (u?.n("input_tokens") ?: 0L) + (u?.n("cache_read_input_tokens") ?: 0L))
                put("completion_tokens", u?.n("output_tokens") ?: 0L)
                put("prompt_tokens_details", buildJsonObject { put("cached_tokens", u?.n("cache_read_input_tokens") ?: 0L) })
            })
        }.toString()
    }
}
