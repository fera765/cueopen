package dev.fluwy.app.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiRetryPolicyTest {
    private val died = """{"api":"google_maps_scraper","ok":false,"error":"ERROR: o motor do browser foi encerrado (memória)"}"""

    @Test fun classify() {
        assertEquals(WebApiRetryPolicy.Failure.NONE, WebApiRetryPolicy.classify("""{"ok":true}"""))
        assertEquals(WebApiRetryPolicy.Failure.RENDERER_DIED, WebApiRetryPolicy.classify(died))
        assertEquals(WebApiRetryPolicy.Failure.LOW_MEMORY, WebApiRetryPolicy.classify("""{"ok":false,"error":"ERROR: memória insuficiente — tente de novo em 45 s"}"""))
        assertEquals(WebApiRetryPolicy.Failure.OTHER, WebApiRetryPolicy.classify("""{"ok":false,"error":"seletor"}"""))
    }

    @Test fun retriesOnlyIdempotentOnce() {
        assertTrue(WebApiRetryPolicy.shouldRetry(died, 0, "google_maps_scraper", false))
        assertFalse(WebApiRetryPolicy.shouldRetry(died, 1, "google_maps_scraper", false))
        assertFalse(WebApiRetryPolicy.shouldRetry(died, 0, "whatsapp_send", false))
        assertFalse(WebApiRetryPolicy.shouldRetry(died, 0, "google_maps_scraper", true))
        assertTrue(WebApiRetryPolicy.shouldRetry(died, 0, "whatsapp_status", false))
        assertFalse(WebApiRetryPolicy.shouldRetry("""{"ok":false,"error":"x"}""", 0, "a", false))
    }

    @Test fun retryAfter() {
        assertEquals(45, WebApiRetryPolicy.retryAfterSec("memória insuficiente — tente de novo em 45 s"))
        assertEquals(30, WebApiRetryPolicy.retryAfterSec("memória insuficiente"))
        assertNull(WebApiRetryPolicy.retryAfterSec(died))
    }

    @Test fun lightPageBlocksOnlyMedia() {
        assertTrue(LightPagePolicy.shouldBlock("https://lh5.googleusercontent.com/p/abc=w80", "image/webp,*/*", false))
        assertTrue(LightPagePolicy.shouldBlock("https://x.com/a.mp4", null, false))
        assertTrue(LightPagePolicy.shouldBlock("https://fonts.gstatic.com/s/r.woff2", null, false))
        assertFalse(LightPagePolicy.shouldBlock("https://www.google.com/maps/search/x", "text/html", true))
        assertFalse(LightPagePolicy.shouldBlock("https://www.google.com/search?tbm=map&q=x", "*/*", false))
        assertFalse(LightPagePolicy.shouldBlock("https://maps.gstatic.com/x/app.js", "*/*", false))
        assertFalse(LightPagePolicy.shouldBlock("data:image/png;base64,xx", "image/png", false))
    }
}
