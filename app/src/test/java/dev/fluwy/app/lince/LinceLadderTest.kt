package dev.fluwy.app.lince

import dev.fluwy.app.lince.LinceLadder.HttpOutcome
import dev.fluwy.app.lince.LinceLadder.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinceLadderTest {
    private fun o(code: Int = 200, html: String = "", chars: Int = 5000, type: String = "text/html") = HttpOutcome(code, type, html, chars)

    @Test fun escalatesOnlyWhenHttpIsNotEnough() {
        assertNull(LinceLadder.httpInsufficient(o()))
        assertNotNull(LinceLadder.httpInsufficient(o(code = 403)))
        assertNotNull(LinceLadder.httpInsufficient(o(code = 429)))
        assertNull("404 é erro real do site", LinceLadder.httpInsufficient(o(code = 404)))
        assertNull("JSON não precisa de navegador", LinceLadder.httpInsufficient(o(type = "application/json", chars = 10)))
        assertNotNull(LinceLadder.httpInsufficient(o(html = "<title>Just a moment...</title>", chars = 40)))
        assertNotNull(LinceLadder.httpInsufficient(o(html = "<div id=\"root\"></div>", chars = 100)))
        assertNotNull(LinceLadder.httpInsufficient(o(chars = 120)))
        assertNull("artigo real com o selo do reCAPTCHA", LinceLadder.httpInsufficient(o(html = "<div class=\"g-recaptcha\"></div>", chars = 8000)))
    }

    @Test fun startTierUsesMemoryUnlessForced() {
        assertEquals(Tier.HTTP, LinceLadder.start("auto", null))
        assertEquals(Tier.RENDER, LinceLadder.start("auto", Tier.RENDER))
        assertEquals(Tier.HTTP, LinceLadder.start("auto", Tier.HUMAN))
        assertEquals(Tier.HTTP, LinceLadder.start("http", Tier.RENDER))
        assertEquals(Tier.RENDER, LinceLadder.start("render", null))
    }

    @Test fun pacingAndJitter() {
        assertTrue(LinceLadder.pacingMs(crawl = true, lastTier = Tier.RENDER) > LinceLadder.pacingMs(crawl = false, lastTier = Tier.HTTP))
        repeat(50) { s -> LinceLadder.jitter(1000, s * 7919).let { assertTrue("$it", it in 650..1350) } }
        assertTrue(LinceLadder.autoPassing("cloudflare: verificação"))
        assertTrue(!LinceLadder.autoPassing("reCAPTCHA na página"))
    }
}
