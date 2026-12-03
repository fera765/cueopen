package dev.fluwy.app.agent

import dev.fluwy.app.browser.WebApiPool
import org.junit.Assert.assertEquals
import org.junit.Test

/** Resolver mostra a MESMA aba do pool que parou no captcha; a aba fica travada; Concluir refaz nela. */
class HumanVerifyTabTest {
    private val out = """{"tab":"__webapi_1__","api":"teste","ok":false,"blocked":true,"needs_human":true,"url":"https://lista.mercadolivre.com.br/notebook"}"""

    @Test fun pendingKeepsPoolTabAndRoutesScreen() {
        HumanVerifications.resetForTests()
        assertEquals("__webapi_1__", HumanVerifications.tabOf(out))
        val (p, fresh) = HumanVerifications.open("s1", "teste", "{}", HumanVerifications.urlOf(out), "mercadolivre.com.br", tab = HumanVerifications.tabOf(out))
        assertEquals(true, fresh)
        assertEquals("__webapi_1__", HumanVerifications.screenKey(p, "__browser_login__"))
        assertEquals("__browser_login__", HumanVerifications.screenKey(p.copy(tab = ""), "__browser_login__"))
    }

    @Test fun pinnedTabIsNotRecycledButForcedRetryUsesIt() {
        val slots = listOf(WebApiPool.Slot("__webapi__", "https://a.com", 1), WebApiPool.Slot("__webapi_1__", "https://lista.mercadolivre.com.br", 0, pinned = true))
        // Mesma origem, mas travada: o pool escolhe outra aba.
        assertEquals(0, WebApiPool.choose(slots, "https://lista.mercadolivre.com.br"))
        // Concluir: refaz exatamente na aba travada.
        assertEquals(1, WebApiPool.choose(slots, "https://lista.mercadolivre.com.br", forced = "__webapi_1__"))
        // Todas travadas: não trava o app.
        assertEquals(1, WebApiPool.choose(slots.map { it.copy(pinned = true) }, "https://x.com"))
    }
}
