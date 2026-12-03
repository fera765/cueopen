package dev.fluwy.app.evolution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class EvolutionRepoTest {
    private fun repo() = EvolutionRepo(Files.createTempDirectory("evo").toFile())
    private val pol = """{"params":{"order:web_search":2}}"""
    private fun m(ts: Long, ok: Boolean, tokens: Long = 100) = EvoMetric(ts, ok, tokens, 1000)

    @Test fun applyRevertReset() {
        val r = repo()
        val res = r.apply("ordem", "web_search falha menos", listOf(EvolutionRepo.Change("policy/ordem.json", pol)), 10)
        assertTrue(res.message, res.ok)
        assertEquals(pol, r.read("policy/ordem.json"))
        val c = r.history().single()
        assertEquals(EvoCommit.CANARIO, c.status)
        assertTrue(c.diff.contains("+++ b/policy/ordem.json") && c.diff.contains("+$pol"))
        assertTrue(r.revert(c.id, "teste", 20).ok)
        assertNull(r.read("policy/ordem.json"))
        assertEquals(EvoCommit.REVERTIDA, r.history().first().status)
        assertEquals(c.id, r.history().last().revertOf)
        r.apply("de novo", "x", listOf(EvolutionRepo.Change("policy/ordem.json", pol)), 30)
        r.reset()
        assertTrue(r.modules().isEmpty() && r.history().isEmpty() && r.metrics().isEmpty())
    }

    @Test fun refusesWholeBatchWhenOneChangeIsDenied() {
        val r = repo()
        val res = r.apply("x", "y", listOf(EvolutionRepo.Change("policy/a.json", pol), EvolutionRepo.Change("policy/b.json", """{"params":{"prompt:x":1}}""")), 1)
        assertFalse(res.ok); assertTrue(r.modules().isEmpty())
    }

    @Test fun canaryPromotesWhenMetricsHold() {
        val r = repo()
        (1..10).forEach { r.recordTask(m(it.toLong(), it % 2 == 0)) } // base 50%
        r.apply("g", "e", listOf(EvolutionRepo.Change("policy/a.json", pol)), 100) { 3 }
        val out = (101..103).flatMap { r.recordTask(m(it.toLong(), true)) }
        assertTrue(out.single().second.promote)
        assertEquals(EvoCommit.PROMOVIDA, r.history().single().status)
        assertEquals(pol, r.read("policy/a.json"))
    }

    @Test fun canaryRevertsWhenSuccessDrops() {
        val r = repo()
        (1..10).forEach { r.recordTask(m(it.toLong(), true)) } // base 100%
        r.apply("g", "e", listOf(EvolutionRepo.Change("policy/a.json", pol)), 100) { 3 }
        val out = (101..103).flatMap { r.recordTask(m(it.toLong(), it == 101)) }
        assertFalse(out.single().second.promote)
        assertEquals(EvoCommit.REVERTIDA, r.history().first().status)
        assertNull(r.read("policy/a.json"))
    }

    @Test fun canaryRevertsWhenTokensBalloon() {
        val d = Canary.decide(EvoStats(10, 0.8, 1000.0, 1.0, 0.0), EvoStats(5, 0.8, 2000.0, 1.0, 0.0))
        assertFalse(d.promote)
        assertTrue(Canary.decide(EvoStats(10, 0.8, 1000.0, 1.0, 0.0), EvoStats(5, 0.9, 1100.0, 1.0, 0.0)).promote)
    }

    @Test fun unifiedDiffHunks() {
        val d = UnifiedDiff.diff("p", "a\nb\nc\nd\ne\nf\ng", "a\nb\nc\nX\ne\nf\ng")
        assertTrue(d, d.contains("@@ -2,5 +2,5 @@") && d.contains("-d") && d.contains("+X"))
    }
}
