package dev.fluwy.app.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** diag10: 9 chamadas ao Mercado Livre em ~6 s com o card de verificação aberto. */
class HostVerificationGateTest {
    private val url = "https://lista.mercadolivre.com.br/{{query}}_NoIndex_True"

    @Before fun reset() = HostVerificationGate.resetForTests()

    @Test fun sameSiteBlockedForEveryPathWhilePending() {
        assertTrue(HostVerificationGate.allow(url, userCheck = false, now = 0))
        HostVerificationGate.hold("https://lista.mercadolivre.com.br/masculino", now = 1_000)
        // agente, worker, fluxo, gatilho, retry: nenhum passa; outro subdomínio do mesmo site também não
        assertFalse(HostVerificationGate.allow(url, false, 2_000))
        assertFalse(HostVerificationGate.allow("https://www.mercadolivre.com.br/x", false, 2_000))
        assertTrue(HostVerificationGate.allow("https://example.com/", false, 2_000))
        val blocked = HostVerificationGate.blockedJson("mercadolivre_busca", url)
        assertTrue(blocked.contains("\"needs_human\":true") && blocked.contains("\"pending_verification\":true"))
    }

    @Test fun repeatedConcluirTapsAreThrottled() {
        HostVerificationGate.hold(url, now = 0)
        val taps = (1..9).map { HostVerificationGate.allow(url, userCheck = true, now = 10_000L + it * 700L) }
        assertEquals(1, taps.count { it })
        assertTrue(HostVerificationGate.allow(url, true, 30_000))
    }

    @Test fun successReleases() {
        HostVerificationGate.hold(url, now = 0)
        HostVerificationGate.release("https://lista.mercadolivre.com.br/abc")
        assertTrue(HostVerificationGate.allow(url, false, 1))
        assertEquals("mercadolivre.com.br", HostVerificationGate.hostKey("https://lista.mercadolivre.com.br/a"))
    }
}
