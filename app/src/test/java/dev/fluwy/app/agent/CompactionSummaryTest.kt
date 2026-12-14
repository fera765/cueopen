package dev.fluwy.app.agent

import dev.fluwy.app.data.LlmMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionSummaryTest {
    private val original = "API: Buscar no mercado livre api de produtos, criar uma Web API que devolva título, preço e link"

    /** Sessão longa simulada: pedido, correção e dezenas de rodadas de ferramentas. */
    private fun longSession(): List<LlmMessage> {
        val l = ArrayList<LlmMessage>()
        l += LlmMessage("user", original)
        repeat(30) { i ->
            l += LlmMessage("assistant", null, toolCallsJson = """[{"id":"c$i","function":{"name":"browser_js"}}]""")
            l += LlmMessage("tool", "resultado $i https://lista.mercadolivre.com.br/tenis?_Desde=$i " + "x".repeat(500), name = "browser_js", toolCallId = "c$i")
            if (i == 10) l += LlmMessage("user", "use a página lista.mercadolivre.com.br, a api deu 403")
        }
        l += LlmMessage("tool", "ERRO: o site bloqueou a leitura direta (HTTP 403)", name = "web_fetch", toolCallId = "z")
        return l
    }

    @Test fun fallbackKeepsOriginalGoalAndNextStep() {
        val msgs = longSession()
        val s = CompactionSummary.fallback(CompactionSummary.Facts(messages = msgs, planGoal = "Web API mercado livre",
            planPhases = listOf("achar fonte" to true, "escrever código da Web API" to false), identifiers = listOf("https://lista.mercadolivre.com.br/tenis")))
        assertTrue(s.contains(original))
        assertTrue(s.contains("use a página lista.mercadolivre.com.br"))
        assertTrue(CompactionSummary.section(s, 2).contains("Web API mercado livre"))
        assertTrue(CompactionSummary.section(s, 8).contains("escrever código da Web API"))
        assertTrue(s.contains("HTTP 403"))
        assertTrue(CompactionSummary.isValid(s, original))
    }

    @Test fun resumoComAlgumasSecoesEAceito() {
        // 4 seções numeradas + corpo substancial: antes exigia 6 e caía no determinístico; agora é aceito.
        val s = (1..4).joinToString("\n\n") { n -> "## $n. Seção\n" + "conteúdo real e detalhado da seção $n ".repeat(4) }
        assertTrue(CompactionSummary.isValid(s, null))
    }

    @Test fun identifiersOnlySummaryIsRejected() {
        val bad = "\n\n## Identificadores exatos (copie literalmente)\n- 2b2df5e5-9f47-4f99-9e21-286dd5053012\n- https://x.com/a"
        assertFalse(CompactionSummary.isValid(bad, original))
        assertFalse(CompactionSummary.isValid("", original))
        assertFalse(CompactionSummary.isValid(null, original))
    }

    @Test fun llmSummaryWithoutVerbatimGetsUserBlock() {
        val body = (1..8).joinToString("\n") { "## $it. Seção\nconteúdo relevante da seção $it com detalhes suficientes" }
        assertFalse(CompactionSummary.isValid(body, original))
        val fixed = CompactionSummary.withOriginal(body, longSession(), "")
        assertTrue(CompactionSummary.isValid(fixed, original))
    }

    @Test fun originalSurvivesSecondCompaction() {
        val first = CompactionSummary.fallback(CompactionSummary.Facts(messages = longSession()))
        val second = CompactionSummary.fallback(CompactionSummary.Facts(messages = listOf(LlmMessage("assistant", "seguindo")), prior = first))
        assertEquals(original, CompactionSummary.priorOriginal(first)?.lines()?.first())
        assertTrue(second.contains(original))
    }

    @Test fun cutNeverSplitsToolPairsAndKeepsLastUserTurns() {
        val msgs = longSession()
        val cut = CompactionSummary.safeCut(msgs, minKeep = 6, userTurns = 2)
        assertNotEquals("tool", msgs[cut].role)
        val tail = msgs.subList(cut, msgs.size)
        // cada resultado de ferramenta da cauda tem a chamada correspondente na cauda (ou é o resultado solto final)
        tail.forEachIndexed { i, m -> if (m.role == "tool" && i > 0) assertTrue(tail.subList(0, i).any { it.role == "assistant" } ) }
        assertTrue(cut > 0)
    }

    @Test fun userRequestsClipGiantMessagesButKeepFirst() {
        val msgs = listOf(LlmMessage("user", original)) + (1..20).map { LlmMessage("user", "y".repeat(5_000)) }
        val r = CompactionSummary.userRequests(msgs)
        assertEquals(original, r.first())
        assertTrue(r.sumOf { it.length } <= CompactionSummary.USER_TOTAL_MAX + 200)
    }

    @Test fun budgetLeavesRoomForReply() {
        assertEquals((128_000 * 0.82).toInt() - 16_000, ContextManager.budgetFor(128_000, 32_000))
        assertEquals(8_000, ContextManager.budgetFor(4_000, null))
    }
}
