package dev.fluwy.app.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WfAiBudgetTest {
    @Test fun `intent-only replies are detected`() {
        assertTrue(WfAiBudget.isIntentOnly("Vou buscar as notícias diretamente nos portais…"))
        assertTrue(WfAiBudget.isIntentOnly("Agora vou abrir o g1 para confirmar."))
        assertTrue(WfAiBudget.isIntentOnly("Let me search for that."))
        assertFalse(WfAiBudget.isIntentOnly("## Notícias do dia\n1. Fuvest divulga lista.\n2. Dólar cai 1%."))
        assertFalse(WfAiBudget.isIntentOnly(""))
    }

    @Test fun `final round is forced for empty, intent and budget stub, not for real answers`() {
        assertTrue(WfAiBudget.needsFinalRound("", sessionOk = true))
        assertTrue(WfAiBudget.needsFinalRound("Vou buscar as notícias diretamente nos portais…", sessionOk = true))
        assertTrue(WfAiBudget.needsFinalRound("Progresso parcial preservado nos arquivos e nas etapas concluídas. Encerrando antes do limite de tokens para evitar estouro.", true))
        assertFalse(WfAiBudget.needsFinalRound("", sessionOk = false))
        val real = "## Resumo do dia\n" + (1..14).joinToString("\n") { "- Manchete $it com detalhes suficientes para o leitor entender o fato." }
        assertFalse(WfAiBudget.needsFinalRound(real, sessionOk = true))
    }

    @Test fun `output uses model max, legacy small maxTokens is ignored`() {
        assertEquals(WfAiBudget.DEFAULT_OUTPUT, WfAiBudget.outputTokens(800, null))
        assertEquals(64_000, WfAiBudget.outputTokens(800, 64_000))
        assertEquals(40_000, WfAiBudget.outputTokens(40_000, null))
        assertEquals(8_192, WfAiBudget.outputTokens(40_000, 8_192))
        // Cabe com a entrada na janela, mas nunca abaixo do mínimo de raciocínio.
        assertEquals(WfAiBudget.MIN_OUTPUT, WfAiBudget.outputTokens(null, 32_000, contextTokens = 64_000, inputChars = 180_000))
    }

    @Test fun `input is never truncated - fits or is split losslessly`() {
        assertTrue(WfAiBudget.fitsContext(5_000_000, null))
        assertTrue(WfAiBudget.fitsContext(100_000, 128_000))
        assertFalse(WfAiBudget.fitsContext(1_000_000, 128_000))
        val text = (1..2_000).joinToString("\n\n") { "Parágrafo $it com algum conteúdo." }
        val parts = WfAiBudget.chunks(text, 5_000)
        assertTrue(parts.size > 1 && parts.all { it.length <= 5_000 })
        assertEquals(text, parts.joinToString(""))
        assertEquals(listOf("curto"), WfAiBudget.chunks("curto", 10))
    }

    @Test fun `agent limits are generous and ignore old small defaults`() {
        assertEquals(WfAiBudget.AGENT_STEPS, WfAiBudget.agentSteps(14))
        assertEquals(WfAiBudget.AGENT_STEPS, WfAiBudget.agentSteps(null))
        assertEquals(150, WfAiBudget.agentSteps(150))
        assertEquals(WfAiBudget.AGENT_BUDGET, WfAiBudget.agentBudget(200_000))
    }
}
