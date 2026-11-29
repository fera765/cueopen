package dev.fluwy.app.browser

import dev.fluwy.app.browser.MemoryAdmissionPolicy.Decision
import dev.fluwy.app.browser.MemoryAdmissionPolicy.HeavyLease
import dev.fluwy.app.browser.MemoryAdmissionPolicy.MemorySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryAdmissionPolicyTest {
    private val ok = MemorySample(availMb = 1500, totalMb = 3800, lowMemory = false)

    @Test fun heavyDomains() {
        assertTrue(MemoryAdmissionPolicy.isHeavy("https://www.google.com/maps/search/pizza"))
        assertTrue(MemoryAdmissionPolicy.isHeavy("https://www.google.com.br/maps/place/x"))
        assertTrue(MemoryAdmissionPolicy.isHeavy("https://m.youtube.com/watch?v=1"))
        assertFalse(MemoryAdmissionPolicy.isHeavy("https://www.google.com/search?q=maps"))
        assertFalse(MemoryAdmissionPolicy.isHeavy("https://web.whatsapp.com/"))
        assertFalse(MemoryAdmissionPolicy.isHeavy(""))
    }

    @Test fun lightPagesAlwaysAdmitted() {
        assertEquals(Decision.Admit, MemoryAdmissionPolicy.decide(ok.copy(lowMemory = true, availMb = 50), heavy = false))
    }

    @Test fun heavyNeedsFreeMemory() {
        assertEquals(Decision.Admit, MemoryAdmissionPolicy.decide(ok, heavy = true))
        assertTrue(MemoryAdmissionPolicy.decide(ok.copy(availMb = 300), heavy = true) is Decision.Deny)
        assertTrue(MemoryAdmissionPolicy.decide(ok.copy(lowMemory = true), heavy = true) is Decision.Deny)
        assertTrue(MemoryAdmissionPolicy.decide(ok.copy(recentDeaths = 3), heavy = true) is Decision.Deny)
        assertTrue(MemoryAdmissionPolicy.decide(ok.copy(lastTrimLevel = 15, lastTrimAgoMs = 5_000), heavy = true) is Decision.Deny)
        assertEquals(Decision.Admit, MemoryAdmissionPolicy.decide(ok.copy(lastTrimLevel = 15, lastTrimAgoMs = 60_000), heavy = true))
        assertEquals(456, MemoryAdmissionPolicy.minFreeMb(3800))
    }

    @Test fun denyMessageHasRetryTime() {
        val d = MemoryAdmissionPolicy.decide(ok.copy(availMb = 100), heavy = true) as Decision.Deny
        val m = MemoryAdmissionPolicy.denyMessage(d)
        assertTrue(m.contains("memória insuficiente — tente de novo em ${d.retryInSec} s"))
        assertEquals(d.retryInSec, WebApiRetryPolicy.retryAfterSec(m))
    }

    @Test fun oneHeavyAtATime() {
        val l = HeavyLease(staleMs = 120_000)
        assertEquals(HeavyLease.Result.Granted, l.tryAcquire("agent", 0, false))
        assertEquals(HeavyLease.Result.Granted, l.tryAcquire("agent", 10, false))
        assertEquals(HeavyLease.Result.Busy("agent"), l.tryAcquire("__webapi__", 1_000, false))
        // Dono parado há 2 min, mas com chamada em andamento: continua com a vez.
        assertEquals(HeavyLease.Result.Busy("agent"), l.tryAcquire("__webapi__", 200_000, true))
        // Parado e ocioso: perde a vez (a aba dele é estacionada).
        assertEquals(HeavyLease.Result.GrantedEvicting("agent"), l.tryAcquire("__webapi__", 200_000, false))
        l.release("agent") // não é mais o dono: ignora
        assertEquals("__webapi__", l.holder?.owner)
        l.release("__webapi__")
        assertEquals(HeavyLease.Result.Granted, l.tryAcquire("agent", 300_000, false))
    }

    @Test fun touchKeepsLease() {
        val l = HeavyLease(staleMs = 100)
        l.tryAcquire("a", 0, false)
        l.touch("a", 90)
        assertEquals(HeavyLease.Result.Busy("a"), l.tryAcquire("b", 150, false))
    }
}
