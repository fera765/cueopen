package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class RunTraceTest {

    private fun run(
        id: String = "run_1",
        agentId: String = "agente-a",
        state: String = "DONE",
        startedAt: Long = 1_700_000_000_000, // 2023-11-14T22:13:20Z
        tokensIn: Long = 1_000_000,
        tokensOut: Long = 500_000,
        costUsd: Double = 0.0,
        ops: List<ExecutionLedger.Op> = listOf(
            ExecutionLedger.Op(startedAt + 10, "web_search", "h1", ok = true, ms = 120, summary = "segredo do resumo"),
            ExecutionLedger.Op(startedAt + 20, "web_search", "h2", ok = false, ms = 80, summary = "erro com dado sensível"),
            ExecutionLedger.Op(startedAt + 30, "file_read", "h3", ok = true, ms = 5, summary = "ok", reused = true),
        ),
    ) = ExecutionLedger.Run(
        runId = id, sessionId = "sessao-secreta", taskId = "t1",
        goal = "Objetivo confidencial do usuário", state = state,
        startedAt = startedAt, endedAt = startedAt + 60_000,
        result = "Resultado confidencial", ops = ops,
        agentId = agentId, tokensIn = tokensIn, tokensOut = tokensOut, costUsd = costUsd,
    )

    @Test fun trace_sanitiza_conteudo_e_mantem_metadados() {
        val t = RunTrace.fromRun(run())
        assertEquals("run_1", t.runId)
        assertEquals(60_000, t.durationMs)
        assertEquals(2, t.okSteps)
        assertEquals(1, t.errorSteps)
        assertEquals("concluido", t.stopReason)
        assertTrue(t.goalHash.isNotBlank())
        assertEquals("Objetivo confidencial do usuário".length, t.goalChars)
        val json = RunTrace.exportJson(listOf(t), ZoneId.of("UTC"))
        // Nada de conteúdo: nem objetivo, resultado, resumo, nem id da sessão.
        assertFalse(json.contains("confidencial"))
        assertFalse(json.contains("segredo"))
        assertFalse(json.contains("sensível"))
        assertFalse(json.contains("sessao-secreta"))
        assertTrue(json.contains("fluwy.run-trace/1"))
        assertTrue(json.contains("web_search"))
    }

    @Test fun custo_estimado_por_tokens_e_preco() {
        // 1M de entrada a US$ 3/M + 0,5M de saída a US$ 15/M = 3 + 7,5 = 10,5
        assertEquals(10.5, RunTrace.estimateCostUsd(1_000_000, 500_000, 3.0, 15.0), 0.0001)
        assertEquals(0.0, RunTrace.estimateCostUsd(-5, 500_000, -1.0, 0.0), 0.0001)
        val t = RunTrace.fromRun(run(), pricePerMillionIn = 3.0, pricePerMillionOut = 15.0)
        assertEquals(10.5, t.costUsd, 0.0001)
        // Custo já registrado no ledger vence a estimativa.
        val recorded = RunTrace.fromRun(run(costUsd = 2.25), pricePerMillionIn = 3.0, pricePerMillionOut = 15.0)
        assertEquals(2.25, recorded.costUsd, 0.0001)
    }

    @Test fun estimativaUsaPrecoPorModeloQuandoCustoAusente() {
        // Sem custo no ledger (costUsd == 0), a estimativa usa o preço por milhão (que o chamador resolve pelo run.model).
        assertEquals("", run().model) // novo campo Run.model tem default vazio (runs antigos continuam legíveis)
        val semCusto = run(costUsd = 0.0).copy(model = "anthropic/claude")
        assertEquals("anthropic/claude", semCusto.model)
        val estimado = RunTrace.fromRun(semCusto, pricePerMillionIn = 3.0, pricePerMillionOut = 15.0)
        assertEquals(10.5, estimado.costUsd, 0.0001) // 1M×3 + 0,5M×15
        // Com custo já registrado, a estimativa por preço do modelo é ignorada.
        val registrado = RunTrace.fromRun(semCusto.copy(costUsd = 2.25), pricePerMillionIn = 3.0, pricePerMillionOut = 15.0)
        assertEquals(2.25, registrado.costUsd, 0.0001)
        // Sem preço (modelo fora do catálogo): custo estimado fica 0, sem explodir.
        assertEquals(0.0, RunTrace.fromRun(semCusto).costUsd, 0.0001)
    }

    @Test fun motivo_de_parada_por_estado_e_explicito() {
        assertEquals("erro", RunTrace.fromRun(run(state = "ERROR")).stopReason)
        assertEquals("em_andamento", RunTrace.fromRun(run(state = "RUNNING")).stopReason)
        assertEquals("interrompido", RunTrace.fromRun(run(state = "STOPPED")).stopReason)
        val explicit = run().copy(stopReason = "orcamento")
        assertEquals("orcamento", RunTrace.fromRun(explicit).stopReason)
    }

    @Test fun agregacoes_por_dia_agente_e_tool() {
        val day1 = 1_700_000_000_000 // 2023-11-14 UTC
        val day2 = day1 + 86_400_000 // 2023-11-15 UTC
        val traces = listOf(
            RunTrace.fromRun(run("r1", agentId = "a", startedAt = day1, costUsd = 1.0)),
            RunTrace.fromRun(run("r2", agentId = "a", startedAt = day2, costUsd = 2.0)),
            RunTrace.fromRun(run("r3", agentId = "", startedAt = day2, costUsd = 4.0)),
        )
        val byDay = RunTrace.aggregateByDay(traces, ZoneId.of("UTC"))
        assertEquals(listOf("2023-11-14", "2023-11-15"), byDay.keys.toList())
        assertEquals(1, byDay.getValue("2023-11-14").runs)
        assertEquals(6.0, byDay.getValue("2023-11-15").costUsd, 0.0001)

        val byAgent = RunTrace.aggregateByAgent(traces)
        assertEquals(2, byAgent.getValue("a").runs)
        assertEquals(3.0, byAgent.getValue("a").costUsd, 0.0001)
        assertEquals(1, byAgent.getValue("sem_agente").runs)

        val byTool = RunTrace.aggregateByTool(traces)
        assertEquals("web_search", byTool.first().tool)
        assertEquals(6, byTool.first().calls)
        assertEquals(3, byTool.first().errors)
        assertEquals(600, byTool.first().totalMs)
        val fileRead = byTool.first { it.tool == "file_read" }
        assertEquals(3, fileRead.reused)

        val totals = RunTrace.totals(traces)
        assertEquals(3, totals.runs)
        assertEquals(9, totals.steps)
        assertEquals(4_500_000, totals.totalTokens)
        assertEquals(7.0, totals.costUsd, 0.0001)
    }

    @Test fun hash_estavel_e_vazio() {
        assertEquals(RunTrace.hash16("abc"), RunTrace.hash16("abc"))
        assertEquals(16, RunTrace.hash16("abc").length)
        assertEquals("", RunTrace.hash16(""))
    }
}
