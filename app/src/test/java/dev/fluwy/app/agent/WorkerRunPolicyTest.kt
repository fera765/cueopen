package dev.fluwy.app.agent

import dev.fluwy.app.data.SessionStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** diag10: workers "DONE" com 0 tokens em ~1 s. Engine simulado com LLM falso. */
class WorkerRunPolicyTest {

    /** Sessão falsa de worker movida por um LLM falso (cada chamada gasta tokens e pode produzir o relatório). */
    private class FakeWorker(val replies: Int, val throwAt: Int = -1, val hang: Boolean = false) {
        var status: SessionStatus = SessionStatus.RUNNING
        var calls = 0; var tokens = 0L; var report = ""
        val budget = 6000L; var usedOut = 0L
        suspend fun run() {
            if (hang) delay(60_000)
            while (true) {
                val limit = WorkerRunPolicy.replyLimit(budget, usedOut) ?: break
                calls++; if (calls == throwAt) error("provedor caiu")
                tokens += 30_000 + 200; usedOut += minOf(200L, limit.toLong())   // entrada grande como no diag
                if (calls >= replies) { report = "Relatório: tarefa feita."; break }
            }
            status = SessionStatus.DONE
        }
        fun snap() = WorkerRunPolicy.Snapshot(status, calls, tokens, report, emptyList())
    }

    @Test fun budgetCountsOutputSoLargePromptStillRuns() {
        // Antes: 6000 de orçamento vs ~30k de entrada => nenhuma chamada. Agora o limite é sobre a saída.
        assertEquals(5872, WorkerRunPolicy.replyLimit(6000, 128))
        assertNull(WorkerRunPolicy.replyLimit(6000, 5900))
    }

    @Test fun parallelWorkersExecuteForReal() = runBlocking {
        val ws = List(3) { FakeWorker(replies = 3) }
        val verdicts = ws.map { w -> async { WorkerRunPolicy.execute(5_000, { w.run() }, { w.snap() }) } }.awaitAll()
        verdicts.forEach { v ->
            assertTrue(v.ok); assertEquals(SessionStatus.DONE, v.status)
            assertTrue(v.tokens > 0); assertTrue(v.report.startsWith("Relatório"))
        }
        assertTrue(ws.all { it.calls == 3 })
    }

    @Test fun zeroTokenDoneIsFailure() {
        val v = WorkerRunPolicy.classify(WorkerRunPolicy.Snapshot(SessionStatus.DONE, 0, 0, "", emptyList()))
        assertFalse(v.ok); assertEquals(SessionStatus.ERROR, v.status); assertEquals("Falhou", v.label)
        assertTrue(v.errors.single().contains("0 tokens"))
    }

    @Test fun doneWithoutReportIsFailure() {
        val v = WorkerRunPolicy.classify(WorkerRunPolicy.Snapshot(SessionStatus.DONE, 2, 500, " ", emptyList()))
        assertFalse(v.ok)
    }

    @Test fun exceptionAndTimeoutBecomeVisibleFailures() = runBlocking {
        val boom = FakeWorker(replies = 5, throwAt = 2)
        val v1 = WorkerRunPolicy.execute(5_000, { boom.run() }, { boom.snap() })
        assertFalse(v1.ok); assertTrue(v1.errors.any { it.contains("provedor caiu") })
        val slow = FakeWorker(replies = 1, hang = true)
        val v2 = WorkerRunPolicy.execute(50, { slow.run() }, { slow.snap() })
        assertFalse(v2.ok); assertEquals(SessionStatus.ERROR, v2.status)
        assertTrue(v2.errors.any { it.contains("Tempo limite") })
    }

    @Test fun completedRequiresTokens() {
        assertFalse(AgentRunner.WorkerOutcome("a", "t", SessionStatus.DONE, "ok", emptyList(), 0).completed)
        assertTrue(AgentRunner.WorkerOutcome("a", "t", SessionStatus.DONE, "ok", emptyList(), 10).completed)
    }
}
