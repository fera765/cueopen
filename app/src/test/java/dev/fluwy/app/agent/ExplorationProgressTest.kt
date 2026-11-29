package dev.fluwy.app.agent

import dev.fluwy.app.agent.ExplorationProgress.Kind
import dev.fluwy.app.agent.ExplorationProgress.Level
import org.junit.Assert.assertEquals
import org.junit.Test

class ExplorationProgressTest {
    @Test fun revisitWithoutNewInfoEscalatesToStop() {
        val p = ExplorationProgress(revisitLimit = 3)
        fun three() = (1..3).map { p.record("a.com", false) }.last()
        val v1 = three(); assertEquals(Level.NUDGE, v1.level); assertEquals(Kind.REVISIT, v1.kind)
        assertEquals(Level.STRONG, three().level)
        assertEquals(Level.STOP, three().level)
    }

    @Test fun newInfoResetsCounter() {
        val p = ExplorationProgress(revisitLimit = 3)
        p.record("a.com", false); p.record("a.com", false)
        p.record("a.com", true)
        assertEquals(Level.NONE, p.record("a.com", false).level)
        assertEquals(Level.NONE, p.record("a.com", false).level)
    }

    @Test fun pingPongBetweenSitesIsDetected() {
        val p = ExplorationProgress(revisitLimit = 99)
        var last = ExplorationProgress.Verdict(Level.NONE)
        repeat(3) { last = p.record("a.com", false); if (last.level == Level.NONE) last = p.record("b.com", false) }
        assertEquals(Kind.SITE_PING_PONG, last.kind)
        assertEquals(Level.NUDGE, last.level)
    }

    @Test fun differentSitesWithFindingsNeverTrip() {
        val p = ExplorationProgress()
        repeat(20) { assertEquals(Level.NONE, p.record("s$it.com", it % 2 == 0).level) }
    }
}
