package dev.fluwy.app.agent

import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.data.ToolLedger
import dev.fluwy.app.llm.ReplyToolCalls
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolFailureLoopTest {
    private fun rec(l: ToolLedger, tool: String, args: String, out: String, at: Long = 1_000L) =
        ToolCallLedgerOps.record(l, tool, args, out, ToolFailureClassifier.isError(tool, out), at, ledgerStateful(tool))

    @Test fun classificadorUnico() {
        listOf("ERRO: x", "FALHOU — motivo", "RECUSADO: y", "PAUSADO: 12 testes", "NÃO EXECUTADO: z", "REPETIDO (não executado)",
            "TIMEOUT: 30s", "Erro: a", "[Você já leu exatamente este trecho]", "NEGADO pelo usuário").forEach {
            assertTrue(it, ToolFailureClassifier.isError("webapi_test", it))
        }
        assertTrue(ToolFailureClassifier.isError("webapi_call", "{\"ok\":false,\"error\":\"x\"}"))
        assertTrue(ToolFailureClassifier.isError("shell", "Traceback boom\n[exit 2]"))
        assertFalse(ToolFailureClassifier.isError("shell", "[exit 1]"))
        assertFalse(ToolFailureClassifier.isError("webapi_test", "PASSOU:\n{\"ok\":true}"))
        // Nota informativa vai DEPOIS do erro: o começo continua sendo o ERRO.
        assertTrue(ToolFailureClassifier.isError("webapi_test", "ERRO: falta url_template\n\n(nota: usei code_file=\"ml_api.js\")"))
    }

    @Test fun loopMercadoLivreParaNaSegundaRepeticao() {
        // Caso real: webapi_test sem url_template, args idênticos, 23 vezes.
        val args = """{"code_file":"ml_api.js","args":{"query":"iphone"}}"""
        val err = (WebApiTemplateRules.resolve("webapi_test", null, null,
            "https://lista.mercadolivre.com.br/\${enc(args.query)}", "ml_api.js") as UrlTemplateInherit.Missing).error
        assertTrue(err.startsWith("ERRO: falta url_template"))
        assertTrue(err.contains("lista.mercadolivre.com.br"))
        var l = rec(ToolLedger(), "webapi_test", args, err)
        var executions = 1
        var stoppedAt = -1
        for (rep in 1..5) {
            val (check, upd) = ToolCallLedgerOps.check(l, "webapi_test", args, userTurn = 1, stateful = false)
            l = upd
            when (check) {
                is ToolCallLedgerOps.Check.Allow -> executions++
                is ToolCallLedgerOps.Check.Block -> {
                    assertTrue(check.message.startsWith("ERRO: chamada idêntica à que falhou em"))
                    assertTrue(check.message.contains("Motivo: ERRO: falta url_template"))
                    assertTrue(check.message.contains("Mude: envie o campo url_template"))
                    if (check.stop) { stoppedAt = rep; break }
                }
            }
        }
        assertEquals(1, executions)
        assertEquals(2, stoppedAt)
        // Nova mensagem do usuário: continua bloqueada (persistida), mas a contagem do turno recomeça.
        val (again, _) = ToolCallLedgerOps.check(l, "webapi_test", args, userTurn = 2, stateful = false)
        assertTrue(again is ToolCallLedgerOps.Check.Block && !again.stop)
        // Args mudaram: executa.
        val fixed = """{"url_template":"https://lista.mercadolivre.com.br/x","code_file":"ml_api.js","args":{"query":"iphone"}}"""
        assertTrue(ToolCallLedgerOps.check(l, "webapi_test", fixed, 2, false).first is ToolCallLedgerOps.Check.Allow)
        // Reescrever o arquivo citado libera a mesma chamada.
        l = rec(l, "file_write", """{"path":"ml_api.js","content":"x"}""", "Gravado ml_api.js")
        assertTrue(ToolCallLedgerOps.check(l, "webapi_test", args, 2, false).first is ToolCallLedgerOps.Check.Allow)
    }

    @Test fun herdaUrlTemplateAvisando() {
        val r = WebApiTemplateRules.resolve("webapi_test", "https://a.com/\${enc(args.q)}", null, null, null)
        assertTrue(r is UrlTemplateInherit.Inherited && r.note.contains("último teste que PASSOU"))
        val t = WebApiTemplateRules.resolve("webapi_test", null, "https://b.com/x", null, null)
        assertTrue(t is UrlTemplateInherit.Inherited && (t as UrlTemplateInherit.Inherited).url == "https://b.com/x")
    }

    @Test fun hostBloqueadoNaSessao() {
        var l = rec(ToolLedger(), "web_fetch", """{"url":"https://api.mercadolibre.com/sites/MLB/search?q=a"}""", "ERRO: HTTP 403 Forbidden")
        val (c, _) = ToolCallLedgerOps.check(l, "browser_navigate", """{"url":"https://api.mercadolibre.com/outra"}""", 1, true)
        assertTrue(c is ToolCallLedgerOps.Check.Block && (c as ToolCallLedgerOps.Check.Block).message.startsWith("ERRO: api.mercadolibre.com já respondeu"))
        l = rec(l, "file_read", "{}", "ok")
        assertTrue(ToolCallLedgerOps.check(l, "web_fetch", """{"url":"https://outro.com"}""", 1, false).first is ToolCallLedgerOps.Check.Allow)
    }

    @Test fun releituraContaComoFalha() {
        val a = """{"path":"a.txt"}"""
        val l = rec(ToolLedger(), "file_read", a, "[Você já leu exatamente este trecho nesta tarefa e o arquivo não mudou.]")
        assertTrue(ToolCallLedgerOps.check(l, "file_read", a, 1, false).first is ToolCallLedgerOps.Check.Block)
    }

    @Test fun compactacaoPreservaArgsSemSegredos() {
        var l = rec(ToolLedger(), "webapi_test", """{"url_template":"https://x.com/${'$'}{enc(args.q)}","code_file":"a.js","password":"s3cr3t"}""", "PASSOU:\n{}", 1_000)
        l = rec(l, "webapi_test", """{"code_file":"a.js"}""", "ERRO: falta url_template", 2_000)
        val txt = ToolCallLedgerOps.render(l)
        assertTrue(txt.contains("https://x.com/"))
        assertTrue(txt.contains("FALHOU"))
        assertTrue(txt.contains("Próximo passo"))
        assertFalse(txt.contains("s3cr3t"))
    }

    @Test fun loteParaleloMaiorQueSeisNaoERecolhido() {
        val big = "x".repeat(5_000)
        val calls = (1..8).joinToString(",", "[", "]") { """{"id":"c$it","type":"function","function":{"name":"web_fetch","arguments":"{}"}}""" }
        val llm = listOf(LlmMessage("user", "pede"),
            LlmMessage("assistant", null, toolCallsJson = """[{"id":"old","type":"function","function":{"name":"web_fetch","arguments":"{}"}}]"""),
            LlmMessage("tool", big, toolCallId = "old", name = "web_fetch"),
            LlmMessage("assistant", null, toolCallsJson = calls)) +
            (1..8).map { LlmMessage("tool", big, toolCallId = "c$it", name = "web_fetch") }
        val cleared = ContextPruner.clearOld(llm, keepLast = 4, clearAtLeastChars = 1)
        assertTrue(cleared.drop(4).all { it.content == big })
        assertTrue(cleared[2].content!!.startsWith(ContextPruner.CLEARED))
        val pruned = ContextPruner.prune(llm, llm.size)
        assertTrue(pruned.drop(4).all { it.content == big })
        // Aviso de loop entra no conteúdo do tool_result do lote.
        val noted = appendSystemNoteToToolResult(llm, "[Sistema] pare", "web_fetch")
        assertEquals(llm.size, noted.size)
        assertTrue(noted.last().content!!.endsWith("[Sistema] pare"))
    }

    @Test fun idsReusadosEntreTurnosSaoReescritos() {
        fun a(id: String) = LlmMessage("assistant", null, toolCallsJson = """[{"id":"$id","type":"function","function":{"name":"t","arguments":"{}"}}]""")
        val out = ToolCallHistoryNormalizer.normalize(listOf(
            LlmMessage("user", "1"), a("call_0"), LlmMessage("tool", "r1", toolCallId = "call_0", name = "t"),
            LlmMessage("user", "2"), a("call_0"), LlmMessage("tool", "r2", toolCallId = "call_0", name = "t"),
            a("call_9"), LlmMessage("tool", "sem id", toolCallId = null, name = "t"),
        ))
        val tools = out.filter { it.role == "tool" }
        assertEquals(listOf("r1", "r2", "sem id"), tools.map { it.content })
        assertEquals(listOf("call_0", "call_0-2", "call_9"), tools.map { it.toolCallId })
        val secondIds = Json.parseToJsonElement(out.filter { it.role == "assistant" }[1].toolCallsJson!!).jsonArray
            .map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertEquals(listOf("call_0-2"), secondIds)
        assertEquals(out, ToolCallHistoryNormalizer.normalize(out))
    }

    @Test fun argsCortadosViramErroPorCallId() {
        val tcs = Json.parseToJsonElement("""[
            {"id":"a","type":"function","function":{"name":"file_write","arguments":"{\"path\":\"x.js\",\"content\":\"abc"}},
            {"id":"a","type":"function","function":{"name":"shell","arguments":"{\"command\":\"ls\"}"}}]""").jsonArray
        val parsed = ReplyToolCalls.parse(tcs)
        assertEquals(listOf("a", "a-2"), parsed.map { it.call.id })
        assertTrue(parsed[0].call.argsJson.startsWith(ReplyToolCalls.INVALID_ARGS_PREFIX))
        assertEquals("{}", parsed[0].normalizedJson.jsonObject["function"]!!.jsonObject["arguments"]!!.jsonPrimitive.content)
        assertEquals("""{"command":"ls"}""", parsed[1].call.argsJson)
        val err = ToolArgsValidator.validate("file_write", null, parsed[0].call.argsJson).error
            ?: dev.fluwy.app.prompts.Prompts.render("tool_fail.truncated_args", mapOf("tool" to "file_write"))
        assertTrue(err.startsWith("ERRO: os argumentos de file_write chegaram cortados"))
    }
}
