package dev.fluwy.app.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppPausePolicyTest {
    private val min = 60_000L

    @Test fun pausesAfterRepeatedDeathsWithGrowingBackoff() {
        val p = WhatsAppPausePolicy()
        assertFalse(p.onRendererDeath(0))
        assertFalse(p.onRendererDeath(3 * min))
        assertTrue(p.onRendererDeath(6 * min))
        assertTrue(p.paused)
        assertEquals(120, p.secondsLeft(6 * min))
        assertFalse(p.shouldResume(7 * min, memoryOk = true))
        assertTrue(p.shouldResume(8 * min, memoryOk = true))
        assertFalse(p.paused)
        p.onRendererDeath(9 * min); p.onRendererDeath(10 * min)
        assertTrue(p.onRendererDeath(11 * min))
        assertEquals(240, p.secondsLeft(11 * min))
    }

    @Test fun oldDeathsDoNotCount() {
        val p = WhatsAppPausePolicy()
        p.onRendererDeath(0); p.onRendererDeath(1 * min)
        assertFalse(p.onRendererDeath(20 * min))
    }

    @Test fun waitsForMemoryBeforeResuming() {
        val p = WhatsAppPausePolicy()
        p.onRendererDeath(0); p.onRendererDeath(1); p.onRendererDeath(2)
        assertFalse(p.shouldResume(3 * min, memoryOk = false))
        assertTrue(p.paused)
        assertFalse(p.shouldResume(3 * min + 30_000, memoryOk = true))
        assertTrue(p.shouldResume(4 * min, memoryOk = true))
    }

    @Test fun backoffCapsAndResetsWhenCalm() {
        val p = WhatsAppPausePolicy()
        var t = 0L
        repeat(6) {
            p.onRendererDeath(t); p.onRendererDeath(t + 1); p.onRendererDeath(t + 2)
            assertTrue(p.secondsLeft(t + 2) <= 600)
            t += 20 * min; assertTrue(p.shouldResume(t, true))
        }
        t += 31 * min
        p.onRendererDeath(t); p.onRendererDeath(t + 1); p.onRendererDeath(t + 2)
        assertEquals(120, p.secondsLeft(t + 2))
    }

    @Test fun dedupeDeliversOnce() {
        val d = WaEventDedupe(capacity = 2)
        assertTrue(d.firstTime("a")); assertFalse(d.firstTime("a"))
        assertTrue(d.firstTime(null)); assertTrue(d.firstTime(null))
        assertTrue(d.firstTime("b")); assertTrue(d.firstTime("c"))
        assertTrue(d.firstTime("a")) // esquecido pela capacidade
    }
}
