package dev.fluwy.app.browser

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiCallCacheTest {
    private var t = 0L
    private val c = WebApiCallCache(ttlMs = 1_000, max = 2, now = { t })
    private val a1 = buildJsonObject { put("q", JsonPrimitive("x")); put("page", JsonPrimitive(1)); put("timeout", JsonPrimitive(30)) }
    private val a2 = buildJsonObject { put("page", JsonPrimitive(1)); put("q", JsonPrimitive("x")) }

    @Test fun canonicalKeyIgnoresOrderAndTimeout() = assertEquals(c.key("ml", a1), c.key("ml", a2))

    @Test fun ttlAndOnlySuccess() {
        val k = c.key("ml", a2)
        c.put(k, """{"ok":false}"""); assertNull(c.get(k))
        c.put(k, """{"ok":true,"needs_human":true}"""); assertNull(c.get(k))
        c.put(k, """{"ok":true,"results":[]}"""); assertNotNull(c.get(k))
        assertTrue(c.mark(c.get(k)!!).startsWith("{\"cached\":true,"))
        t = 1_001; assertNull(c.get(k))
    }

    @Test fun neverCachesDraftOrWrites() {
        assertFalse(c.cacheable("teste", "teste", false, a2))
        assertFalse(c.cacheable("whatsapp_send", "x", false, a2))
        assertFalse(c.cacheable("ml", "ml", true, a2))
        assertFalse(c.cacheable("ml", "ml", false, buildJsonObject { put("no_cache", JsonPrimitive(true)) }))
        assertTrue(c.cacheable("ml", "ml", false, a2))
    }

    @Test fun adaptiveStartAndBackoff() {
        assertEquals(45_000, WebApiRetryPolicy.startTimeoutMs(true, 100_000))
        assertEquals(25_000, WebApiRetryPolicy.startTimeoutMs(false, 100_000))
        assertEquals(16_000, WebApiRetryPolicy.startTimeoutMs(true, 10_000))
        assertEquals(1_500, WebApiRetryPolicy.backoffMs(0)); assertEquals(12_000, WebApiRetryPolicy.backoffMs(9))
        val e = WebApiRetryPolicy.startTimeoutError("timeout: evaluateJavascript não respondeu em 45s")!!
        assertTrue(e.contains("não aceitou o script"))
        assertEquals(WebApiRetryPolicy.Failure.WARMUP, WebApiRetryPolicy.classify("""{"ok":false,"error":"$e"}"""))
        assertNull(WebApiRetryPolicy.startTimeoutError("{\"ok\":true}"))
    }
}
