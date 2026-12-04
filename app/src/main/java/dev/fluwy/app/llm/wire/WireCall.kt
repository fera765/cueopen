package dev.fluwy.app.llm.wire

import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.llm.auth.WireProtocol
import kotlinx.serialization.json.JsonArray
import okhttp3.Request
import okhttp3.Response

/** Pedido/resposta dos fios não chat/completions; a resposta volta convertida para o formato chat/completions. */
object WireCall {
    fun path(wire: WireProtocol) = when (wire) {
        WireProtocol.RESPONSES -> "responses"
        WireProtocol.ANTHROPIC_MESSAGES -> "messages"
        WireProtocol.CHAT_COMPLETIONS -> "chat/completions"
    }

    fun body(wire: WireProtocol, messages: List<LlmMessage>, tools: JsonArray?, model: String, maxTokens: Int?, extras: ResponsesWire.Extras = ResponsesWire.Extras()) = when (wire) {
        WireProtocol.RESPONSES -> ResponsesWire.body(messages, tools, model, maxTokens, extras)
        WireProtocol.ANTHROPIC_MESSAGES -> AnthropicWire.body(messages, tools, model, maxTokens)
        WireProtocol.CHAT_COMPLETIONS -> error("use o caminho chat/completions")
    }

    fun auth(wire: WireProtocol, b: Request.Builder, key: String): Request.Builder = when (wire) {
        WireProtocol.ANTHROPIC_MESSAGES -> b.header("x-api-key", key).header("anthropic-version", AnthropicWire.VERSION)
        WireProtocol.RESPONSES -> b.header("Authorization", "Bearer $key").header("Accept", "text/event-stream")
        WireProtocol.CHAT_COMPLETIONS -> b.header("Authorization", "Bearer $key")
    }

    /** (código, corpo no formato chat/completions quando 2xx). */
    fun read(wire: WireProtocol, r: Response): Pair<Int, String> {
        if (!r.isSuccessful) return r.code to r.body?.string().orEmpty()
        return when (wire) {
            WireProtocol.RESPONSES -> {
                val src = r.body?.source() ?: return 502 to ResponsesWire.errorBody("empty", "Resposta vazia.")
                val res = ResponsesWire.collect(generateSequence { src.readUtf8Line() })
                res.code to res.body
            }
            WireProtocol.ANTHROPIC_MESSAGES -> r.code to AnthropicWire.toChatCompletion(r.body?.string().orEmpty())
            WireProtocol.CHAT_COMPLETIONS -> r.code to r.body?.string().orEmpty()
        }
    }
}
