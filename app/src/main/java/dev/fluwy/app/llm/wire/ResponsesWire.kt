package dev.fluwy.app.llm.wire

import dev.fluwy.app.data.LlmMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** OpenAI Responses API ↔ formato interno (mensagens + tool_calls no estilo chat/completions). */
object ResponsesWire {
    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0L

    /** [siwc]: Sign in with ChatGPT não aceita max_output_tokens (siwc "Preview limitations"). [cacheKey]: prompt_cache_key estável por sessão. */
    data class Extras(val siwc: Boolean = false, val cacheKey: String? = null)

    fun body(messages: List<LlmMessage>, tools: JsonArray?, model: String, maxTokens: Int?, extras: Extras = Extras()): JsonObject = buildJsonObject {
        put("model", model)
        put("store", false)
        extras.cacheKey?.let { put("prompt_cache_key", it) }
        put("stream", true)
        val system = messages.filter { it.role == "system" }.mapNotNull { it.content }.joinToString("\n\n")
        if (system.isNotBlank()) put("instructions", system)
        put("input", input(messages))
        if (maxTokens != null && !extras.siwc) put("max_output_tokens", maxTokens)
        if (tools != null && tools.isNotEmpty()) {
            put("tools", buildJsonArray { tools.forEach { t -> functionTool(t as JsonObject)?.let { add(it) } } })
            put("tool_choice", "auto")
        }
    }

    /** {type:function, function:{name,description,parameters}} → {type:function, name, description, parameters}. */
    fun functionTool(t: JsonObject): JsonObject? {
        val f = t["function"] as? JsonObject ?: return null
        return buildJsonObject {
            put("type", "function"); put("name", f.s("name"))
            if (f.s("description").isNotBlank()) put("description", f.s("description"))
            f["parameters"]?.let { put("parameters", it) }
        }
    }

    fun input(messages: List<LlmMessage>): JsonArray = buildJsonArray {
        messages.forEach { m ->
            when (m.role) {
                "system" -> Unit
                "user" -> add(buildJsonObject {
                    put("role", "user"); put("content", buildJsonArray { add(buildJsonObject { put("type", "input_text"); put("text", m.content.orEmpty()) }) })
                })
                "assistant" -> {
                    if (!m.content.isNullOrBlank()) add(buildJsonObject {
                        put("role", "assistant"); put("content", buildJsonArray { add(buildJsonObject { put("type", "output_text"); put("text", m.content) }) })
                    })
                    m.toolCallsJson?.let { raw -> (runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonArray)?.forEach { c ->
                        val o = c as? JsonObject ?: return@forEach
                        val f = o["function"] as? JsonObject ?: return@forEach
                        add(buildJsonObject { put("type", "function_call"); put("call_id", o.s("id")); put("name", f.s("name")); put("arguments", f.s("arguments").ifBlank { "{}" }) })
                    } }
                }
                "tool" -> add(buildJsonObject { put("type", "function_call_output"); put("call_id", m.toolCallId.orEmpty()); put("output", m.content.orEmpty()) })
            }
        }
    }

    /** Resultado do stream: HTTP efetivo + corpo já no formato chat/completions (ou erro {error:{code,message}}). */
    data class Result(val code: Int, val body: String)

    /** Consome as linhas SSE. Sucesso só com response.completed (ou incomplete → finish "length"). */
    fun collect(lines: Sequence<String>): Result {
        val text = StringBuilder()
        for (line in lines) {
            if (!line.startsWith("data:")) continue
            val data = line.removePrefix("data:").trim()
            if (data.isEmpty() || data == "[DONE]") continue
            val ev = runCatching { json.parseToJsonElement(data) as JsonObject }.getOrNull() ?: continue
            when (ev.s("type")) {
                "response.output_text.delta" -> text.append(ev.s("delta"))
                "response.completed" -> return Result(200, toChatCompletion(ev["response"] as? JsonObject ?: JsonObject(emptyMap()), text.toString(), false).toString())
                "response.incomplete" -> return Result(200, toChatCompletion(ev["response"] as? JsonObject ?: JsonObject(emptyMap()), text.toString(), true).toString())
                "response.failed", "error" -> {
                    val err = ((ev["response"] as? JsonObject)?.get("error") as? JsonObject) ?: (ev["error"] as? JsonObject) ?: ev
                    val code = err.s("code")
                    val http = when { code.contains("usage_limit") || code.contains("rate_limit") -> 429; code.contains("invalid_user") -> 401; else -> 502 }
                    return Result(http, errorBody(code, err.s("message").ifBlank { code }))
                }
            }
        }
        return Result(502, errorBody("stream_incomplete", "O stream terminou sem response.completed."))
    }

    fun errorBody(code: String, message: String): String = buildJsonObject {
        put("error", buildJsonObject { put("code", code); put("message", humanize(code, message)) })
    }.toString()

    private fun humanize(code: String, message: String) = when (code) {
        "subscription_sharing_usage_limit_exceeded" -> "Limite de uso do seu plano do ChatGPT neste app atingido. Veja em ChatGPT › Configurações › Uso."
        "subscription_sharing_usage_unavailable" -> "Uso do plano do ChatGPT indisponível agora. Tente mais tarde."
        "subscription_sharing_invalid_user" -> "O ChatGPT não aceitou a conta conectada. Entre de novo em Provedores."
        else -> message
    }

    fun toChatCompletion(resp: JsonObject, streamedText: String, incomplete: Boolean): JsonObject {
        val out = (resp["output"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val text = out.filter { it.s("type") == "message" }.flatMap { (it["content"] as? JsonArray).orEmpty() }
            .mapNotNull { it as? JsonObject }.filter { it.s("type") == "output_text" }.joinToString("") { it.s("text") }.ifEmpty { streamedText }
        val calls = out.filter { it.s("type") == "function_call" }
        val usage = resp["usage"] as? JsonObject
        val cached = (usage?.get("input_tokens_details") as? JsonObject)?.n("cached_tokens") ?: 0L
        val reason = (resp["incomplete_details"] as? JsonObject)?.s("reason")
        val finish = when { incomplete && reason != "content_filter" -> "length"; calls.isNotEmpty() -> "tool_calls"; else -> "stop" }
        return buildJsonObject {
            put("choices", buildJsonArray { add(buildJsonObject {
                put("finish_reason", finish)
                put("message", buildJsonObject {
                    put("role", "assistant")
                    if (text.isNotEmpty()) put("content", text) else put("content", null as String?)
                    if (calls.isNotEmpty()) put("tool_calls", buildJsonArray { calls.forEach { c -> add(buildJsonObject {
                        put("id", c.s("call_id").ifBlank { c.s("id") }); put("type", "function")
                        put("function", buildJsonObject { put("name", c.s("name")); put("arguments", c.s("arguments").ifBlank { "{}" }) })
                    }) } })
                })
            }) })
            put("usage", buildJsonObject {
                put("prompt_tokens", usage?.n("input_tokens") ?: 0L); put("completion_tokens", usage?.n("output_tokens") ?: 0L)
                put("prompt_tokens_details", buildJsonObject { put("cached_tokens", cached) })
            })
        }
    }
}
