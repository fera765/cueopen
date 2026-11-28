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

    @Test fun identicalFailedCallIsNotRunAgain() {
        val g = RepeatedToolFailureGuard()
        assertNull(g.blockRepeat("webapi_test", "a", stateful = true))
        g.record("webapi_test", "a", "ERRO: webapi_test não foi executada — faltou o código")
        val blocked = g.blockRepeat("webapi_test", "a", stateful = true)!!
        assertTrue(blocked.startsWith(RepeatedToolFailureGuard.BLOCKED_PREFIX))
        assertTrue(blocked.contains("faltou o código"))
        assertNull(g.blockRepeat("webapi_test", "b", stateful = true))
    }

    @Test fun stateFailuresMayBeRetried() {
        val g = RepeatedToolFailureGuard()
        g.record("shell", "npm test", "ERRO: 3 testes falharam")
        assertNull(g.blockRepeat("shell", "npm test", stateful = true))
        assertNotNull(g.blockRepeat("file_read", "x", stateful = false).let { g.record("file_read", "x", "ERRO: nada"); g.blockRepeat("file_read", "x", stateful = false) })
    }

    @Test fun successClearsTheMemory() {
        val g = RepeatedToolFailureGuard()
        g.record("t", "a", "ERRO: argumento inválido")
        g.record("t", "a", "OK")
        assertNull(g.blockRepeat("t", "a", stateful = false))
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
