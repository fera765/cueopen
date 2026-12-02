package dev.fluwy.app.llm.wire

import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.llm.tool
import dev.fluwy.app.llm.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WireMappingTest {
    private val calls = """[{"id":"call_1","type":"function","function":{"name":"web","arguments":"{\"q\":\"x\"}"}}]"""
    private val history = listOf(
        LlmMessage("system", "Seja breve"),
        LlmMessage("user", "oi"),
        LlmMessage("assistant", "vou buscar", toolCallsJson = calls),
        LlmMessage("tool", "resultado", toolCallId = "call_1"),
    )
    private val tools = JsonArray(listOf(tool("web", "busca", buildJsonObject { put("q", str("termo")) }, listOf("q"))))
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun `responses request maps system, tool calls and outputs`() {
        val b = ResponsesWire.body(history, tools, "gpt-x", 100)
        assertEquals("Seja breve", b.s("instructions")); assertEquals("false", b.s("store")); assertEquals("true", b.s("stream"))
        assertEquals("100", b.s("max_output_tokens"))
        val input = b["input"]!!.jsonArray.map { it.jsonObject }
        assertEquals("user", input[0].s("role"))
        assertEquals("input_text", input[0]["content"]!!.jsonArray[0].jsonObject.s("type"))
        assertEquals("assistant", input[1].s("role"))
        assertEquals("function_call", input[2].s("type")); assertEquals("call_1", input[2].s("call_id")); assertEquals("web", input[2].s("name"))
        assertEquals("function_call_output", input[3].s("type")); assertEquals("resultado", input[3].s("output"))
        val t = b["tools"]!!.jsonArray[0].jsonObject
        assertEquals("web", t.s("name")); assertTrue(t.containsKey("parameters")); assertFalse(t.containsKey("function"))
    }

    @Test fun `responses SSE completed maps to chat completion with tool calls and usage`() {
        val completed = "{\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[" +
            "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Olá\"}]}," +
            "{\"type\":\"function_call\",\"call_id\":\"call_9\",\"name\":\"web\",\"arguments\":\"{\\\"q\\\":\\\"y\\\"}\"}]," +
            "\"usage\":{\"input_tokens\":10,\"output_tokens\":5,\"input_tokens_details\":{\"cached_tokens\":3}}}}"
        val sse = listOf("event: response.output_text.delta", "data: {\"type\":\"response.output_text.delta\",\"delta\":\"Ol\"}", "", "data: $completed").joinToString("\n")
        val r = ResponsesWire.collect(sse.lineSequence())
        assertEquals(200, r.code)
        val o = Json.parseToJsonElement(r.body).jsonObject
        val ch = o["choices"]!!.jsonArray[0].jsonObject
        assertEquals("tool_calls", ch.s("finish_reason"))
        val msg = ch["message"]!!.jsonObject
        assertEquals("Olá", msg.s("content"))
        val call = msg["tool_calls"]!!.jsonArray[0].jsonObject
        assertEquals("call_9", call.s("id")); assertEquals("web", call["function"]!!.jsonObject.s("name"))
        assertEquals("10", o["usage"]!!.jsonObject.s("prompt_tokens")); assertEquals("3", o["usage"]!!.jsonObject["prompt_tokens_details"]!!.jsonObject.s("cached_tokens"))
    }

    @Test fun `responses failures map to http codes`() {
        val limit = ResponsesWire.collect(sequenceOf("""data: {"type":"response.failed","response":{"error":{"code":"subscription_sharing_usage_limit_exceeded","message":"x"}}}"""))
        assertEquals(429, limit.code); assertTrue(limit.body.contains("Uso"))
        assertEquals(502, ResponsesWire.collect(sequenceOf("data: {\"type\":\"response.output_text.delta\",\"delta\":\"a\"}")).code)
        val inc = ResponsesWire.collect(sequenceOf("""data: {"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"},"output":[]}}"""))
        assertTrue(inc.body.contains("\"length\""))
    }

    @Test fun `anthropic request merges tool results into user turn and converts tools`() {
        val b = AnthropicWire.body(history + LlmMessage("tool", "r2", toolCallId = "call_2"), tools, "claude-x", null)
        assertEquals("Seja breve", b.s("system")); assertEquals("8192", b.s("max_tokens"))
        val msgs = b["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("user", "assistant", "user"), msgs.map { it.s("role") })
        val asst = msgs[1]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals("tool_use", asst[1].s("type")); assertEquals("x", asst[1]["input"]!!.jsonObject.s("q"))
        assertEquals(2, msgs[2]["content"]!!.jsonArray.size)
        assertTrue(b["tools"]!!.jsonArray[0].jsonObject.containsKey("input_schema"))
    }

    @Test fun `anthropic response maps tool_use and usage`() {
        val body = """{"type":"message","content":[{"type":"text","text":"ok"},{"type":"tool_use","id":"tu_1","name":"web","input":{"q":"z"}}],
            "stop_reason":"tool_use","usage":{"input_tokens":7,"output_tokens":2,"cache_read_input_tokens":1}}"""
        val o = Json.parseToJsonElement(AnthropicWire.toChatCompletion(body)).jsonObject
        val msg = o["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject
        assertEquals("ok", msg.s("content"))
        val f = msg["tool_calls"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject
        assertEquals("""{"q":"z"}""", f.s("arguments"))
        assertEquals("8", o["usage"]!!.jsonObject.s("prompt_tokens"))
    }
}
