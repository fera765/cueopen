package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkerMetricsTest {
    @Test fun rotulo() {
        assertEquals("1m 32s · 41k tok · 12 chamadas", WorkerMetrics.label(92_000, 41_500, 12))
        assertEquals("5s", WorkerMetrics.label(5_400, 0, 0))
        assertEquals("1.5M tok", WorkerMetrics.label(0, 1_500_000, 0))
        assertEquals("", WorkerMetrics.label(0, 0, 0))
        assertEquals("2h 3m", WorkerMetrics.duration((2 * 3600 + 3 * 60) * 1000L))
    }

    @Test fun travado() {
        val now = 10_000_000L
        assertTrue(WorkerMetrics.stalled(now - WorkerMetrics.STALL_MS, now, waitingUser = false))
        assertFalse(WorkerMetrics.stalled(now - WorkerMetrics.STALL_MS, now, waitingUser = true))
        assertFalse(WorkerMetrics.stalled(now - 1_000, now, waitingUser = false))
        assertFalse(WorkerMetrics.stalled(0, now, waitingUser = false))
    }

    @Test fun relatorioEstruturado() {
        val r = WorkerMetrics.report(listOf(
            WorkerMetrics.Row("Bolt (Frontend)", "Oferta", true, "1m 0s · 10k tok", "feito"),
            WorkerMetrics.Row("Nova (Builder)", "CTA", false, "", "")), 125_000, 10_000)
        assertEquals("- Bolt (Frontend) · Oferta: ok [1m 0s · 10k tok] — feito\n- Nova (Builder) · CTA: FALHOU\nTotal: 2m 5s · 10k tok", r)
    }

    @Test fun cache() {
        assertEquals(50, WorkerMetrics.cacheRatio(WorkerMetrics.Snapshot(1, 1000, 10, 500, 1)))
        assertEquals(0, WorkerMetrics.cacheRatio(WorkerMetrics.Snapshot(1, 0, 10, 500, 1)))
    }
}
