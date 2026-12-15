package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRunBudgetTest {
    private fun snap(
        steps: Int = 0,
        elapsedMs: Long = 0,
        tokens: Long = 0,
        cost: Double? = 0.0,
        progress: Long = 0,
    ) = AgentRunBudget.Snapshot(steps, elapsedMs, tokens, cost, progress)

    @Test fun shouldPersistSoComModoLigadoEOrcamentoOk() {
        assertTrue(AgentRunBudget.shouldPersist(persistent = true, budgetOk = true))
        assertEquals(false, AgentRunBudget.shouldPersist(persistent = false, budgetOk = true))
        assertEquals(false, AgentRunBudget.shouldPersist(persistent = true, budgetOk = false))
        assertEquals(false, AgentRunBudget.shouldPersist(persistent = false, budgetOk = false))
    }

    @Test fun absoluteExceededPorCustoTokensEPassos() {
        assertEquals(false, AgentRunBudget.absoluteExceeded(snap(steps = 10, tokens = 100, cost = 1.0)))
        assertTrue(AgentRunBudget.absoluteExceeded(snap(cost = AgentRunBudget.ABSOLUTE_MAX_COST_USD)))
        assertTrue(AgentRunBudget.absoluteExceeded(snap(steps = AgentRunBudget.ABSOLUTE_MAX_STEPS)))
        // Sem preço conhecido (cost = null): tokens viram o proxy do teto.
        assertTrue(AgentRunBudget.absoluteExceeded(snap(tokens = AgentRunBudget.ABSOLUTE_MAX_TOKENS, cost = null)))
        assertEquals(false, AgentRunBudget.absoluteExceeded(snap(tokens = AgentRunBudget.ABSOLUTE_MAX_TOKENS, cost = 1.0)))
    }

    @Test fun overrideDeWorkerEFluxoERespeitado() {
        assertEquals(1000, AgentRunBudget.effectiveMaxSteps(WorkerLimits.MAX_STEPS))
        assertEquals(40, AgentRunBudget.effectiveMaxSteps(40))
        assertEquals(1, AgentRunBudget.effectiveMaxSteps(0))
        assertEquals(AgentRunBudget.ABSOLUTE_MAX_STEPS, AgentRunBudget.effectiveMaxSteps(null))
    }

    @Test fun abaixoDosLimiaresContinuaSemCheckpoint() {
        val v = AgentRunBudget.evaluate(
            snap(steps = 199, elapsedMs = AgentRunBudget.CHECKPOINT_EVERY_MS - 1, cost = 4.99, progress = 3),
            AgentRunBudget.State.initial(0),
        )
        assertEquals(AgentRunBudget.Decision.CONTINUAR, v.decision)
        assertEquals(AgentRunBudget.Reason.NENHUM, v.reason)
        assertEquals(0, v.state.checkpoints)
    }

    @Test fun limiarDePassosComProgressoViraCheckpointESegue() {
        val v = AgentRunBudget.evaluate(snap(steps = 200, progress = 5), AgentRunBudget.State.initial(0))
        assertEquals(AgentRunBudget.Decision.CHECKPOINT, v.decision)
        assertEquals(AgentRunBudget.Reason.LIMIAR_COM_PROGRESSO, v.reason)
        assertEquals(setOf(AgentRunBudget.Trigger.PASSOS), v.triggers)
        assertEquals(200, v.state.lastSteps)
        assertEquals(1, v.state.checkpoints)
        // Logo depois do checkpoint, a mesma foto não dispara de novo.
        val again = AgentRunBudget.evaluate(snap(steps = 200, progress = 5), v.state)
        assertEquals(AgentRunBudget.Decision.CONTINUAR, again.decision)
    }

    @Test fun limiarSemProgressoPausaPedindoContinue() {
        val v = AgentRunBudget.evaluate(snap(steps = 200, progress = 0), AgentRunBudget.State.initial(0))
        assertEquals(AgentRunBudget.Decision.PAUSAR, v.decision)
        assertEquals(AgentRunBudget.Reason.LIMIAR_SEM_PROGRESSO, v.reason)
        assertTrue(AgentRunBudget.pauseText(snap(steps = 200), v).contains("continue"))
    }

    @Test fun progressoAntigoNaoContaParaOJanelaNova() {
        val first = AgentRunBudget.evaluate(snap(steps = 200, progress = 7), AgentRunBudget.State.initial(0))
        assertEquals(AgentRunBudget.Decision.CHECKPOINT, first.decision)
        // Mais 200 passos sem nenhum progresso novo: pausa, mesmo com progresso lá atrás.
        val second = AgentRunBudget.evaluate(snap(steps = 400, progress = 7), first.state)
        assertEquals(AgentRunBudget.Decision.PAUSAR, second.decision)
        assertEquals(AgentRunBudget.Reason.LIMIAR_SEM_PROGRESSO, second.reason)
    }

    @Test fun limiaresDeTempoECustoDisparamCheckpoint() {
        val byTime = AgentRunBudget.evaluate(
            snap(elapsedMs = AgentRunBudget.CHECKPOINT_EVERY_MS, progress = 1),
            AgentRunBudget.State.initial(0),
        )
        assertEquals(AgentRunBudget.Decision.CHECKPOINT, byTime.decision)
        assertEquals(setOf(AgentRunBudget.Trigger.TEMPO), byTime.triggers)

        val byCost = AgentRunBudget.evaluate(snap(cost = 5.0, progress = 1), AgentRunBudget.State.initial(0))
        assertEquals(AgentRunBudget.Decision.CHECKPOINT, byCost.decision)
        assertEquals(setOf(AgentRunBudget.Trigger.CUSTO), byCost.triggers)
    }

    @Test fun semPrecoTokensSaoOProxyDeGasto() {
        val v = AgentRunBudget.evaluate(
            snap(tokens = AgentRunBudget.CHECKPOINT_EVERY_TOKENS, cost = null, progress = 1),
            AgentRunBudget.State.initial(0),
        )
        assertEquals(AgentRunBudget.Decision.CHECKPOINT, v.decision)
        assertEquals(setOf(AgentRunBudget.Trigger.TOKENS), v.triggers)
        // Com preço conhecido, tokens sozinhos não disparam (custo já cobre o gasto).
        val priced = AgentRunBudget.evaluate(
            snap(tokens = AgentRunBudget.CHECKPOINT_EVERY_TOKENS * 4, cost = 0.10, progress = 1),
            AgentRunBudget.State.initial(0),
        )
        assertEquals(AgentRunBudget.Decision.CONTINUAR, priced.decision)
    }

    @Test fun tetoAbsolutoPausaMesmoComProgresso() {
        val bySteps = AgentRunBudget.evaluate(
            snap(steps = AgentRunBudget.ABSOLUTE_MAX_STEPS, progress = 999),
            AgentRunBudget.State.initial(0),
        )
        assertEquals(AgentRunBudget.Decision.PAUSAR, bySteps.decision)
        assertEquals(AgentRunBudget.Reason.TETO_ABSOLUTO, bySteps.reason)

        val byTime = AgentRunBudget.evaluate(
            snap(elapsedMs = AgentRunBudget.ABSOLUTE_MAX_MS, progress = 999),
            AgentRunBudget.State.initial(0),
        )
        assertEquals(AgentRunBudget.Decision.PAUSAR, byTime.decision)
        assertTrue(byTime.triggers.contains(AgentRunBudget.Trigger.TEMPO))

        val byCost = AgentRunBudget.evaluate(
            snap(cost = AgentRunBudget.ABSOLUTE_MAX_COST_USD, progress = 999),
            AgentRunBudget.State.initial(0),
        )
        assertEquals(AgentRunBudget.Decision.PAUSAR, byCost.decision)
        assertTrue(byCost.triggers.contains(AgentRunBudget.Trigger.CUSTO))

        val byTokens = AgentRunBudget.evaluate(
            snap(tokens = AgentRunBudget.ABSOLUTE_MAX_TOKENS, cost = null, progress = 999),
            AgentRunBudget.State.initial(0),
        )
        assertEquals(AgentRunBudget.Decision.PAUSAR, byTokens.decision)
        assertTrue(byTokens.triggers.contains(AgentRunBudget.Trigger.TOKENS))
    }

    @Test fun tarefaLongaComProgressoNuncaPausaAntesDoTeto() {
        var state = AgentRunBudget.State.initial(0)
        var checkpoints = 0
        for (steps in 200..1800 step 200) {
            val v = AgentRunBudget.evaluate(snap(steps = steps, progress = steps.toLong()), state)
            assertEquals("passos=$steps", AgentRunBudget.Decision.CHECKPOINT, v.decision)
            state = v.state
            checkpoints++
        }
        assertEquals(9, checkpoints)
    }

    @Test fun resumoAgregadoMostraPassosTempoCustoETokens() {
        val line = AgentRunBudget.summaryLine(
            snap(steps = 200, elapsedMs = 90 * 60_000L, tokens = 1_500_000, cost = 1.25),
        )
        assertTrue(line.contains("200 passos"))
        assertTrue(line.contains("1 h 30 min"))
        assertTrue(line.contains("US$ 1,25"))
        assertTrue(line.contains("1,5 M tokens"))
        // Sem preço conhecido, o resumo não inventa custo.
        assertTrue(!AgentRunBudget.summaryLine(snap(cost = null)).contains("US$"))
    }
}
