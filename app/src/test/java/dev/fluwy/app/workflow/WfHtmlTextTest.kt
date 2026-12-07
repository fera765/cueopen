package dev.fluwy.app.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WfHtmlTextTest {
    @Test fun `html page in prompt becomes visible text`() {
        val p = "Resuma as manchetes:\n<!DOCTYPE html><html><head><title>globo.com</title><script>var x=1;</script><style>a{}</style></head>" +
            "<body><h1>Fuvest 2027</h1><p>Notícia boa</p></body></html>\nFim."
        val out = WfHtmlText.replaceHtml(p)
        assertTrue(out.startsWith("Resuma as manchetes:"))
        assertTrue(out.contains("Fuvest 2027") && out.contains("Notícia boa") && out.contains("globo.com"))
        assertFalse(out.contains("var x") || out.contains("<h1>"))
        assertTrue(out.endsWith("Fim."))
        assertEquals("sem html", WfHtmlText.replaceHtml("sem html"))
    }

    @Test fun `activepieces piece is always hub even if source says app`() {
        assertEquals(WfConnectors.HUB, WfConnectors.kindOf(mapOf("conector" to "@activepieces/piece-gmail", "source" to "app")))
        assertEquals("app", WfConnectors.kindOf(mapOf("conector" to "gmail", "source" to "app")))
    }
}
