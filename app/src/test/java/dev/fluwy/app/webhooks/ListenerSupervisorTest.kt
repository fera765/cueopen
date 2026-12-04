package dev.fluwy.app.webhooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ListenerSupervisorTest {
    @Test fun backoffGrowsAndCapsThenResets() {
        var t = 0L
        val s = ListenerSupervisor(baseMs = 1_000, maxMs = 8_000, clock = { t })
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 8_000L), (1..5).map { s.failure() })
        s.success(); assertEquals(1_000L, s.nextDelay())
    }

    /** 24 h simuladas: erros intermitentes, travamentos e rajadas — o laço nunca morre nem fica quente. */
    @Test fun longRunSimulation() {
        var t = 0L
        val s = ListenerSupervisor(baseMs = 3_000, maxMs = 60_000, staleMs = 90_000, clock = { t })
        val rnd = java.util.Random(7)
        var ticks = 0; var hung = 0
        while (t < 24 * 3_600_000L) {
            when {
                rnd.nextInt(500) == 0 -> { t += 120_000; hung++; assertTrue(s.restartIfStale()) } // laço travou
                rnd.nextInt(10) == 0 -> { val d = s.failure(); assertTrue(d in 3_000..60_000); t += d }
                else -> { s.success(); t += s.nextDelay() }
            }
            ticks++
            if (t % 30_000 < 3_000) assertFalse(s.restartIfStale()) // watchdog não reinicia laço vivo
        }
        assertEquals(hung, s.restarts); assertTrue(ticks > 10_000)
    }

    @Test fun dedupeSurvivesProcessDeathAndBursts() {
        val f = File.createTempFile("seen", ".txt").also { it.delete() }
        val a = PersistentIdSet(f, capacity = 100)
        val burst = (1..500).map { "m$it" }
        assertEquals(500, burst.count { a.firstTime(it) })
        assertEquals(0, burst.takeLast(100).count { a.firstTime(it) })
        val b = PersistentIdSet(f, capacity = 100) // "processo reiniciado"
        assertEquals(100, b.size())
        assertFalse(b.firstTime("m500")); assertTrue(b.firstTime("m501"))
        f.delete()
    }
}
