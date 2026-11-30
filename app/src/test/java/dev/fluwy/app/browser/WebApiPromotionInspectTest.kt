package dev.fluwy.app.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiPromotionInspectTest {
    private val browser = """{"ok":true,"results":[{"title":"Padaria Central","url":"https://a.com/1"},{"title":"Café Sol","url":"https://a.com/2"}]}"""

    @Test fun promotesOnlyWithSameData() {
        assertTrue(WebApiPromotion.compare(browser, """{"ok":true,"results":[{"name":"Padaria Central","link":"https://a.com/1"},{"name":"Café Sol","link":"https://a.com/2"}]}""").ok)
        assertFalse(WebApiPromotion.compare(browser, """{"ok":true,"results":[{"name":"Outra coisa"},{"name":"Nada a ver"}]}""").ok)
        assertFalse(WebApiPromotion.compare(browser, """{"ok":true,"results":[]}""").ok)
        assertFalse(WebApiPromotion.compare(browser, """{"ok":false,"error":"x"}""").ok)
        assertFalse(WebApiPromotion.compare("""{"ok":true,"results":[]}""", browser).ok)
        assertFalse(WebApiPromotion.compare(browser, """{"ok":true,"results":[{"title":"Padaria Central","url":"https://a.com/1"}]}""").ok)
    }

    @Test fun inspectReusesSamePageAndCompacts() {
        assertTrue(WebApiInspect.sameUrl("https://s.com/a?q=1#x", "https://s.com/a?q=1"))
        assertFalse(WebApiInspect.sameUrl("https://s.com/a?q=1", "https://s.com/a?q=2"))
        assertFalse(WebApiInspect.sameUrl("", "https://s.com/a"))
        val big = "x".repeat(10_000)
        val c = WebApiInspect.compact(big, 100)
        assertTrue(c.length < 200 && c.contains("cortado"))
        assertTrue(WebApiInspect.compact("a    b\n\n\n\nc") == "a b\n\nc")
    }
}
