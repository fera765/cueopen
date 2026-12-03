package dev.fluwy.app.browser

import dev.fluwy.app.agent.HumanVerifications
import dev.fluwy.app.agent.HumanVerifications.Status
import dev.fluwy.app.ui.HumanVerifyText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Simulação de estados do card de verificação humana: Resolver → Concluir com desafio → Concluir livre. */
class HumanVerifyFlowTest {
    @Before fun reset() { HumanVerifications.resetForTests(); HostVerificationGate.resetForTests() }

    @Test fun fullCycle() {
        val (p, fresh) = HumanVerifications.open("s1", "ml_busca", "{}", "https://www.mercadolivre.com.br/gz/captcha/wall", "mercadolivre.com.br", id = "v1", tab = "__webapi_1__")
        assertTrue(fresh)
        HostVerificationGate.hold(p.url, 0)
        // Resolver: aba viva → mesma aba; reciclada → Browser do app.
        assertEquals("__webapi_1__", HumanVerifications.screenKey(p, "login", tabAlive = true))
        assertEquals("login", HumanVerifications.screenKey(p, "login", tabAlive = false))
        assertTrue(HumanVerifications.usesFallback(p, false))
        assertTrue(HumanVerifyText.screenHint(p, true).contains("Browser do app"))
        // Concluir com o desafio ainda visível: volta a pendente, com motivo, sem nova chamada.
        assertEquals(Status.CHECKING, HumanVerifications.beginCheck("v1")!!.status)
        assertNull(HumanVerifications.beginCheck("v1")) // toque repetido não reexecuta
        val still = CaptchaDetect.detect(CaptchaDetect.Signals(p.url))!!
        HumanVerifications.stillBlocked("v1", still)
        val p2 = HumanVerifications.get("v1")!!
        assertEquals(Status.PENDING, p2.status); assertTrue(HumanVerifyText.screenHint(p2, false).contains("captcha/wall"))
        // Concluir com a página livre: refaz e resolve.
        HumanVerifications.beginCheck("v1")
        assertNull(CaptchaDetect.detect(CaptchaDetect.Signals("https://lista.mercadolivre.com.br/tenis")))
        assertTrue(HumanVerifications.finishCheck("v1", """{"ok":true,"results":[{"a":1}]}"""))
        HostVerificationGate.release(p.url)
        assertEquals(Status.RESOLVED, HumanVerifications.get("v1")!!.status)
        assertFalse(HostVerificationGate.pending("https://lista.mercadolivre.com.br/x", 1))
        assertNull(HumanVerifications.active("s1"))
    }

    @Test fun retryStillBlockedGoesBackToPending() {
        HumanVerifications.open("s1", "x", "{}", "https://x.com", "x.com", id = "v2")
        HumanVerifications.beginCheck("v2")
        assertFalse(HumanVerifications.finishCheck("v2", """{"ok":false,"needs_human":true}"""))
        assertEquals(Status.PENDING, HumanVerifications.get("v2")!!.status)
    }

    @Test fun poolNeverPicksPinnedTab() {
        val slots = listOf(WebApiPool.Slot("__webapi__", "https://x.com", pinned = true), WebApiPool.Slot("__webapi_1__"))
        assertEquals(1, WebApiPool.choose(slots, "https://x.com"))
        assertEquals(0, WebApiPool.choose(slots, "https://x.com", forced = "__webapi__"))
    }
}
