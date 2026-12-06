package dev.fluwy.app.evolution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaturityTest {
    private fun m(i: Int, ok: Boolean, fails: Int) = EvoMetric(i.toLong(), ok, 100, 1000, if (fails > 0) mapOf("shell" to fails) else emptyMap(), "pesquisa")

    @Test fun `starts as newborn`() {
        val r = Maturity.report(emptyList(), emptyList())
        assertEquals(Maturity.Stage.NEWBORN, r.stage)
        assertTrue(r.selfModel.single().contains("Ainda não"))
    }

    @Test fun `grows and notices improvement when errors fall`() {
        val early = (0 until 60).map { m(it, it % 2 == 0, 3) }
        val late = (60 until 160).map { m(it, true, 0) }
        val r = Maturity.report(early + late, listOf(Experience("shell|x", "shell", "x", seen = 4, resolved = 2, fix = "apk add", recallWins = 2)))
        assertTrue(r.stage.ordinal >= Maturity.Stage.CHILD.ordinal)
        assertTrue(r.errorCurve.first() > r.errorCurve.last())
        assertTrue(r.selfModel.any { it.contains("melhor do que no começo") })
        assertTrue(r.selfModel.any { it.contains("me salvou 2") })
    }
}
