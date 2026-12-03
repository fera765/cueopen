package dev.fluwy.app.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanVerificationsTest {
    private val blocked = """{"api":"mercadolivre_busca","ok":false,"blocked":true,"needs_human":true,"url":"https://www.mercadolivre.com.br/x","error":"captcha na página"}"""

    @After fun reset() = HumanVerifications.resetForTests()

    @Test fun detectaBloqueio() {
        assertTrue(HumanVerifications.needsHuman(blocked))
        assertFalse(HumanVerifications.needsHuman("""{"ok":true}"""))
        assertEquals("https://www.mercadolivre.com.br/x", HumanVerifications.urlOf(blocked))
    }

    @Test fun umCardPorSiteEAgentePausado() {
        val (p, fresh) = HumanVerifications.open("s1", "mercadolivre_busca", "{\"q\":\"tv\"}", "https://x", "mercadolivre.com.br")
        assertTrue(fresh)
        val (p2, fresh2) = HumanVerifications.open("s1", "mercadolivre_busca", "{}", "https://x", "mercadolivre.com.br")
        assertFalse(fresh2); assertEquals(p.id, p2.id)
        assertEquals(p.id, HumanVerifications.active("s1")?.id)
        assertNull(HumanVerifications.active("s2"))
    }

    @Test fun concluirAindaBloqueadoVoltaAPendente() {
        val (p, _) = HumanVerifications.open("s1", "a", "{}", "https://x", "x.com")
        assertNotNull(HumanVerifications.beginCheck(p.id))
        assertNull(HumanVerifications.beginCheck(p.id)) // toque duplo não reexecuta em paralelo
        assertFalse(HumanVerifications.finishCheck(p.id, blocked))
        val now = HumanVerifications.get(p.id)!!
        assertEquals(HumanVerifications.Status.PENDING, now.status); assertTrue(now.note.isNotBlank())
        assertNotNull(HumanVerifications.active("s1"))
    }

    @Test fun concluirResolvidoRetomaELiberaChamadas() {
        val (p, _) = HumanVerifications.open("s1", "a", "{}", "https://x", "x.com")
        HumanVerifications.beginCheck(p.id)
        assertTrue(HumanVerifications.finishCheck(p.id, """{"ok":true,"items":[1]}"""))
        assertEquals(HumanVerifications.Status.RESOLVED, HumanVerifications.get(p.id)!!.status)
        assertNull(HumanVerifications.active("s1"))
        assertNull(HumanVerifications.beginCheck(p.id))
    }
}
