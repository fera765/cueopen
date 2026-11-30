package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import dev.fluwy.app.data.WebApiHttpSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiLiteAndPoolTest {
    private val s = WebApiLitePolicy.Settings()

    @Test fun liteBlocksHeavyResourcesButNeverDocumentScriptsOrData() {
        assertTrue(WebApiLitePolicy.shouldBlock("https://x.com/a.png", null, false, s))
        assertTrue(WebApiLitePolicy.shouldBlock("https://x.com/img", "image/webp,*/*", false, s))
        assertTrue(WebApiLitePolicy.shouldBlock("https://x.com/f.woff2", null, false, s))
        assertTrue(WebApiLitePolicy.shouldBlock("https://x.com/v.mp4", null, false, s))
        assertTrue(WebApiLitePolicy.shouldBlock("https://www.google-analytics.com/collect", "*/*", false, s))
        assertFalse(WebApiLitePolicy.shouldBlock("https://x.com/", "text/html", true, s))
        assertFalse(WebApiLitePolicy.shouldBlock("https://x.com/app.js", "application/javascript", false, s))
        assertFalse(WebApiLitePolicy.shouldBlock("https://x.com/api/items", "application/json", false, s))
        assertFalse(WebApiLitePolicy.shouldBlock("https://x.com/s.css", "text/css", false, s))
        assertTrue(WebApiLitePolicy.shouldBlock("https://x.com/s.css", "text/css", false, s.copy(css = true)))
    }

    @Test fun liteSkipsPixelApisAndWhatsApp() {
        assertFalse(WebApiLitePolicy.eligible("return canvas.toDataURL()", "https://x.com"))
        assertFalse(WebApiLitePolicy.eligible("return 1", "https://web.whatsapp.com/"))
        assertTrue(WebApiLitePolicy.eligible("return document.title", "https://x.com/\${args.q}"))
    }

    @Test fun poolSizeFollowsMemoryAndPrefersSameOrigin() {
        assertEquals(1, WebApiPool.sizeFor(128)); assertEquals(2, WebApiPool.sizeFor(256)); assertEquals(3, WebApiPool.sizeFor(512))
        val slots = listOf(WebApiPool.Slot("a", "https://g.com", 10), WebApiPool.Slot("b", "https://y.com", 5))
        assertEquals(1, WebApiPool.choose(slots, "https://y.com"))
        assertEquals(1, WebApiPool.choose(slots, "https://new.com")) // menos usada
        assertEquals(0, WebApiPool.choose(listOf(slots[0], slots[1].copy(busy = true)), "https://y.com"))
        assertTrue(WebApiPool.isPoolKey(WebApiRunner.KEY)); assertTrue(WebApiPool.isPoolKey("__webapi_2__")); assertFalse(WebApiPool.isPoolKey(WebApiRunner.WA_KEY))
        assertEquals("https://a.b.com", WebApiPool.origin("https://a.b.com/x?y=1"))
    }

    @Test fun virtualTabsKeepStatePerOrigin() {
        WebApiPool.saveState("https://v1.com", "{\"k\":\"1\"}")
        WebApiPool.saveState("https://v2.com", "{}")
        assertEquals("{\"k\":\"1\"}", WebApiPool.stateFor("https://v1.com"))
        assertEquals(null, WebApiPool.stateFor("https://v2.com"))
        assertTrue(WebApiPool.restoreJs("{\"k\":\"1\"}").contains("sessionStorage.setItem"))
    }

    @Test fun autoHttpOnlyForReadOnlyApisWithSpec() {
        val a = WebApi(slug = "busca_x", name = "Busca", urlTemplate = "https://x.com", code = "", http = WebApiHttpSpec(url = "https://x.com/api"))
        val ok = "{\"ok\":true,\"results\":[{\"t\":\"a\"}]}"
        assertTrue(WebApiAutoHttp.eligible(a, ok))
        assertFalse(WebApiAutoHttp.eligible(a.copy(http = null), ok))
        assertFalse(WebApiAutoHttp.eligible(a.copy(sensitive = true), ok))
        assertFalse(WebApiAutoHttp.eligible(a, "{\"ok\":false}"))
        assertFalse(WebApiAutoHttp.eligible(a.copy(slug = "whatsapp_status"), ok))
    }
}
