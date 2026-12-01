package dev.fluwy.app.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ToolErrorLoopTest {
    private val schema = Json.parseToJsonElement("""{"type":"function","function":{"name":"webapi_test","parameters":{"type":"object",
        "properties":{"url_template":{"type":"string"},"code":{"type":"string"},"code_file":{"type":"string"},"args":{"type":"string"}},
        "required":["url_template","args"]}}}""").jsonObject

    @Test fun nearMissKeyIsRenamed() {
        val r = ToolArgsValidator.validate("webapi_test", schema, """{"url_template":"https://x","args":"{}","codeFile":"a.js"}""")
        assertNull(r.error)
        assertTrue(r.argsJson.contains("\"code_file\":\"a.js\""))
    }

    @Test fun missingRequiredSaysWhatWasSent() {
        val r = ToolArgsValidator.validate("webapi_test", schema, """{"args":"{}","foo":1}""")
        val e = r.error!!
        assertTrue(e.contains("`url_template`")); assertTrue(e.contains("Você enviou: args, foo")); assertTrue(e.contains("foo"))
    }

    @Test fun brokenJsonIsExplained() = assertNotNull(ToolArgsValidator.validate("webapi_test", schema, """{"args":""").error)

    private fun led() = dev.fluwy.app.data.ToolLedger()
    private fun rec(l: dev.fluwy.app.data.ToolLedger, t: String, a: String, out: String, stateful: Boolean = false) =
        ToolCallLedgerOps.record(l, t, a, out, ToolFailureClassifier.isError(t, out), 1_000L, stateful)

    @Test fun identicalFailedCallIsNotRunAgain() {
        var l = led()
        assertTrue(ToolCallLedgerOps.check(l, "webapi_test", "{\"a\":1}", 1, true).first is ToolCallLedgerOps.Check.Allow)
        l = rec(l, "webapi_test", "{\"a\":1}", "ERRO: webapi_test não foi executada — faltou o código")
        val blocked = ToolCallLedgerOps.check(l, "webapi_test", "{ \"a\" : 1 }", 1, false).first as ToolCallLedgerOps.Check.Block
        assertTrue(blocked.message.startsWith("ERRO: chamada idêntica"))
        assertTrue(blocked.message.contains("faltou o código"))
        assertTrue(ToolCallLedgerOps.check(l, "webapi_test", "{\"a\":2}", 1, false).first is ToolCallLedgerOps.Check.Allow)
    }

    @Test fun stateFailuresMayBeRetriedAfterOtherSuccess() {
        var l = rec(led(), "shell", "{\"command\":\"npm test\"}", "ERRO: 3 testes falharam", stateful = true)
        assertTrue(ToolCallLedgerOps.check(l, "shell", "{\"command\":\"npm test\"}", 1, true).first is ToolCallLedgerOps.Check.Block)
        l = rec(l, "file_edit", "{\"path\":\"a.js\"}", "ok")
        assertTrue(ToolCallLedgerOps.check(l, "shell", "{\"command\":\"npm test\"}", 1, true).first is ToolCallLedgerOps.Check.Allow)
    }

    @Test fun successClearsTheMemory() {
        var l = rec(led(), "t", "{}", "ERRO: argumento inválido")
        l = rec(l, "t", "{}", "OK")
        assertTrue(ToolCallLedgerOps.check(l, "t", "{}", 1, false).first is ToolCallLedgerOps.Check.Allow)
    }

    @Test fun picksTheOnlyRecentJsFile() {
        val ws = java.nio.file.Files.createTempDirectory("ws").toFile()
        try {
            File(ws, "duck_chat.js").writeText("return 1")
            File(ws, "node_modules").mkdirs(); File(ws, "node_modules/x.js").writeText("")
            assertEquals(listOf("duck_chat.js"), WebApiCodeFiles.recentJs(ws, System.currentTimeMillis()).map { it.name })
            assertTrue(WebApiCodeFiles.missingCodeError("webapi_test", listOf("duck_chat.js")).contains("code_file=\"duck_chat.js\""))
        } finally { ws.deleteRecursively() }
    }
}
