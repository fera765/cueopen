package dev.fluwy.app.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserInteractJsTest {
    @Test fun cliqueVerificaCoberturaEFazFallback() {
        val js = BrowserInteractJs.click(7)
        assertTrue(js.contains("F(7)")); assertTrue(js.contains("elementFromPoint"))
        assertTrue(js.contains("pointerdown")); assertTrue(js.contains("shadowRoot")); assertTrue(js.contains("contentDocument"))
        assertFalse(js.contains("\$"))
    }

    @Test fun digitarUsaSetterNativoEEventosReais() {
        val js = BrowserInteractJs.type(3, "a'b\"c", submit = true)
        assertTrue(js.contains("getOwnPropertyDescriptor")); assertTrue(js.contains("beforeinput"))
        assertTrue(js.contains("isContentEditable")); assertTrue(js.contains("HTMLSelectElement"))
        assertTrue(js.contains("\"a'b\\\"c\"")); assertTrue(js.contains("requestSubmit"))
        assertFalse(BrowserInteractJs.type(3, "x", submit = false).contains("requestSubmit"))
    }

    @Test fun rolagemCaiParaConteinerInterno() {
        val js = BrowserInteractJs.scroll(down = false)
        assertTrue(js.contains("-1*")); assertTrue(js.contains("ok:container"))
    }
}
