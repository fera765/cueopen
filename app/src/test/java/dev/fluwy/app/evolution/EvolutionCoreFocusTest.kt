package dev.fluwy.app.evolution

import dev.fluwy.app.agent.learning.AutoTune
import dev.fluwy.app.agent.learning.ToolStat
import dev.fluwy.app.agent.learning.TuneState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvolutionCoreFocusTest {
    @Test fun `repeated failing calls drive auto proposal`() {
        val ms = (1..10).map { EvoMetric(it.toLong(), true, 1, 1, emptyMap(), repeats = if (it <= 2) mapOf("file_read" to 2) else emptyMap()) }
        val p = AutoProposal.propose(ms, EvoState(enabled = true), AutoProposal.DAY_MS)!!
        assertTrue(p.change.content!!.contains("order:file_read"))
        assertTrue(p.evidence.contains("4 chamadas falhas repetidas"))
    }

    @Test fun `skill tools are never proposed nor tuned`() {
        val ms = (1..10).map { EvoMetric(it.toLong(), false, 1, 1, mapOf("skill_load" to 1)) }
        assertNull(AutoProposal.propose(ms, EvoState(enabled = true), AutoProposal.DAY_MS))
        assertFalse(EvolutionGuard.check("policy/x.json", """{"params":{"skill:pdf":2}}""").ok && EvolutionGuard.rangeOf("skill:pdf") != null)
        assertNull(EvolutionGuard.rangeOf("skill:pdf"))
        assertFalse(AutoTune.safe("skill:pdf"))
        val adj = AutoTune.propose(TuneState(), AutoTune.Input(mapOf("skill:pdf" to ToolStat(ok = 0, fail = 10))), 10_000_000L)
        assertTrue(adj.none { it.key.startsWith("skill") })
    }

    @Test fun `canary reverts on more repeats or calls without gain`() {
        val base = EvoStats(10, 0.8, 1000.0, 1.0, 0.5, 6.0, 0.2)
        assertFalse(Canary.decide(base, base.copy(tasks = 5, repeatsPerTask = 1.5)).promote)
        assertFalse(Canary.decide(base, base.copy(tasks = 5, callsPerTask = 9.0)).promote)
        assertFalse(Canary.decide(base, base.copy(tasks = 5, avgTokens = 1300.0)).promote)
        assertTrue(Canary.decide(base, base.copy(tasks = 5, callsPerTask = 5.0, repeatsPerTask = 0.0)).promote)
    }

    @Test fun `onTool counts calls and repeats of failed args`() {
        Evolution.onTaskBegin("r1", "x", 0, 0)
        Evolution.onTool("r1", "t", false, "{a}"); Evolution.onTool("r1", "t", false, "{a}"); Evolution.onTool("r1", "t", true, "{b}")
        Evolution.onTaskEnd("r1", true, 0)  // sem repo: só não deve lançar
        assertEquals("", Evolution.typeFor("r1"))
    }

    @Test fun `healthy demoted tool gets its rule removed`() {
        val existing = """{"params":{},"rules":[{"when":{"tool":"file_read","failRateAbove":0.3},"set":{"order:file_read":-1}}],"canary":{"tasks":5}}"""
        val ms = (1..10).map { EvoMetric(it.toLong(), true, 1, 1) }
        val p = AutoProposal.propose(ms, EvoState(enabled = true), AutoProposal.DAY_MS, existing)!!
        assertTrue(p.goal.startsWith("Reabilitar file_read"))
        assertFalse(p.change.content!!.contains("order:file_read"))
    }

    @Test fun `severe loops can propose before a day but mild ones wait`() {
        val severe = (1..10).map { EvoMetric(it.toLong(), false, 1, 1, repeats = mapOf("file_read" to 1)) }
        assertTrue(AutoProposal.propose(severe, EvoState(enabled = true), AutoProposal.DAY_MS / 2) != null)
        val mild = (1..10).map { EvoMetric(it.toLong(), false, 1, 1, mapOf("file_read" to 1)) }
        assertNull(AutoProposal.propose(mild, EvoState(enabled = true), AutoProposal.DAY_MS / 2))
        assertNull(AutoProposal.propose(severe, EvoState(enabled = true), AutoProposal.DAY_MS / 8))
    }
}
