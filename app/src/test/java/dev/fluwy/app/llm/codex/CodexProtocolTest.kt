package dev.fluwy.app.llm.codex

import dev.fluwy.app.data.LlmMessage
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexProtocolTest {
    private fun obj(s: String) = CodexProtocol.json.parseToJsonElement(s).jsonObject

    @Test fun `parses responses notifications server requests and noise`() {
        val r = CodexProtocol.parse("""{"id":3,"result":{"ok":true}}""") as CodexProtocol.Incoming.Response
        assertEquals(3L, r.id)
        val e = CodexProtocol.parse("""{"id":4,"error":{"code":-32600,"message":"bad"}}""") as CodexProtocol.Incoming.Response
        assertEquals("bad", e.error)
        val n = CodexProtocol.parse("""{"method":"item/agentMessage/delta","params":{"threadId":"t","delta":"oi"}}""")
        assertTrue(n is CodexProtocol.Incoming.Notification)
        val sr = CodexProtocol.parse("""{"method":"item/tool/call","id":9,"params":{"threadId":"t","callId":"c1","tool":"shell","arguments":{"cmd":"ls"}}}""")
        assertEquals("item/tool/call", (sr as CodexProtocol.Incoming.ServerRequest).method)
        assertTrue(CodexProtocol.parse("WARN starting") is CodexProtocol.Incoming.Noise)
    }

    @Test fun `requests carry our own client info and no jsonrpc field`() {
        val init = obj(CodexProtocol.request(1, "initialize", CodexProtocol.initializeParams("1.0")))
        assertEquals("fluwy", init["params"]!!.jsonObject["clientInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertNull(init["jsonrpc"])
        assertEquals("chatgptDeviceCode", CodexProtocol.deviceLoginParams["type"]!!.jsonPrimitive.content)
    }

    @Test fun `thread start maps our tools to dynamicTools`() {
        val tools = kotlinx.serialization.json.JsonArray(listOf(obj("""{"type":"function","function":{"name":"shell","description":"d","parameters":{"type":"object"}}}""")))
        val p = CodexProtocol.threadStartParams("gpt-x", "/w", "sys", tools)
        val t = p["dynamicTools"]!!.jsonArray[0].jsonObject
        assertEquals("shell", t["name"]!!.jsonPrimitive.content)
        assertEquals("object", t["inputSchema"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("read-only", p["sandbox"]!!.jsonPrimitive.content)
        val resp = CodexProtocol.toolResponse("ok", true)
        assertEquals("inputText", resp["contentItems"]!!.jsonArray[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun `device code account and models`() {
        val dc = CodexProtocol.deviceCode(obj("""{"type":"chatgptDeviceCode","loginId":"L","verificationUrl":"https://auth.openai.com/codex/device","userCode":"ABCD-1234"}"""))!!
        assertEquals("ABCD-1234", dc.code)
        assertNull(CodexProtocol.deviceCode(obj("""{"type":"chatgpt","loginId":"L","authUrl":"x"}""")))
        assertEquals("a@b", CodexProtocol.account(obj("""{"account":{"type":"chatgpt","email":"a@b","planType":"plus"},"requiresOpenaiAuth":true}"""))!!.email)
        assertNull(CodexProtocol.account(obj("""{"account":null}""")))
        val ms = CodexProtocol.models(obj("""{"data":[{"id":"1","model":"gpt-6-luna","displayName":"Luna","hidden":false},{"id":"2","model":"x","displayName":"X","hidden":true}]}"""))
        assertEquals(listOf("gpt-6-luna"), ms.map { it.id })
    }

    @Test fun `rate limits read real windows and reset`() {
        val l = CodexProtocol.limits(obj("""{"ordinaryUsageAllowed":null,"rateLimits":{"primary":{"usedPercent":100,"windowDurationMins":300,"resetsAt":1800000000},"secondary":{"usedPercent":40,"windowDurationMins":10080,"resetsAt":1800500000},"rateLimitReachedType":"rateLimitReached"}}"""))!!
        assertTrue(l.reached); assertEquals(1_800_000_000_000L, l.resetAtMs())
        val ok = CodexProtocol.limits(obj("""{"rateLimits":{"primary":{"usedPercent":10,"resetsAt":1800000000}}}"""))!!
        assertFalse(ok.reached)
    }

    @Test fun `turn errors and agent text`() {
        assertEquals("usageLimitExceeded", CodexProtocol.errorInfo(obj("""{"message":"m","codexErrorInfo":"usageLimitExceeded"}""")))
        assertEquals("responseStreamDisconnected", CodexProtocol.errorInfo(obj("""{"message":"m","codexErrorInfo":{"responseStreamDisconnected":{"httpStatusCode":502}}}""")))
        assertEquals("oi", CodexProtocol.agentText(obj("""{"type":"agentMessage","id":"i","text":"oi"}""")))
        assertEquals("oi", CodexProtocol.agentText(obj("""{"payload":{"type":"agentMessage","text":"oi"}}""")))
        assertNull(CodexProtocol.agentText(obj("""{"type":"reasoning"}""")))
        val tr = CodexProtocol.transcript(listOf(LlmMessage("system", "s"), LlmMessage("user", "olá")))
        assertEquals("[usuário]\nolá", tr)
    }

    @Test fun `login state machine`() {
        var s: CodexLoginState = CodexLoginState.LoggedOut
        s = s.on(CodexLoginState.Event.StartRequested); assertEquals(CodexLoginState.Starting, s)
        s = s.on(CodexLoginState.Event.CodeIssued(CodexProtocol.DeviceCode("L", "u", "C")))
        assertTrue(s is CodexLoginState.AwaitingUser)
        assertTrue(s.on(CodexLoginState.Event.Completed("OTHER", true, null)) is CodexLoginState.AwaitingUser)
        assertTrue(s.on(CodexLoginState.Event.Completed("L", false, "negado")) is CodexLoginState.Failed)
        s = s.on(CodexLoginState.Event.Completed("L", true, null)); assertTrue(s is CodexLoginState.LoggedIn)
        assertEquals(CodexLoginState.LoggedOut, CodexLoginState.Starting.on(CodexLoginState.Event.Cancelled))
        assertEquals(CodexLoginState.NotInstalled, CodexLoginState.NotInstalled.on(CodexLoginState.Event.StartRequested))
    }
}
