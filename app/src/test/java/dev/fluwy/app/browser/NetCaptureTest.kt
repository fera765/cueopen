package dev.fluwy.app.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Correlacionador/agrupador com fixtures do script de captura. */
class NetCaptureTest {
    private fun ev(s: String) = Json.parseToJsonElement(s) as JsonObject
    private val events = listOf(
        ev("""{"id":"f1","phase":"req","method":"get","url":"https://api.loja.com/items/123?q=tenis&page=1","requestHeaders":{"Authorization":"Bearer TKN","x-csrf-token":"C1"}}"""),
        ev("""{"id":"f1","phase":"res","status":200,"contentType":"application/json","responseBody":"{\"items\":[]}","responseHeaders":{"set-cookie":"a=b"}}"""),
        ev("""{"id":"f2","phase":"res","kind":"fetch","method":"GET","url":"https://api.loja.com/items/456?q=bola&page=2","status":200,"requestHeaders":{"x-csrf-token":"C1"}}"""),
        ev("""{"id":"f2","phase":"res","kind":"fetch","method":"GET","url":"https://api.loja.com/items/456?q=bola&page=2","status":200}"""),
        ev("""{"id":"b1","phase":"res","kind":"beacon","method":"POST","url":"https://api.loja.com/collect"}"""),
        ev("""{"id":"s1","phase":"res","kind":"fetch","method":"GET","url":"https://loja.com/app.js"}"""),
    )

    @Test fun correlatesDedupesGroupsAndDetects() {
        val xs = NetCapture.correlate(events)
        val f1 = xs.first { it.id == "f1" }
        assertEquals(200, f1.status); assertEquals("GET", f1.method); assertEquals("Bearer TKN", f1.requestHeaders["Authorization"])
        val useful = NetCapture.useful(xs, "https://www.loja.com/busca")
        assertEquals(listOf("f1", "f2"), useful.map { it.id })
        val g = NetCapture.group(useful, pageHtml = "<meta name=csrf-token content=\"C1\">")
        assertEquals(1, g.size)
        assertEquals("https://api.loja.com/items/{param}?q=&page=", g[0].template); assertEquals(2, g[0].count)
        assertEquals(listOf("page"), g[0].pageParams); assertEquals(listOf("q"), g[0].searchParams)
        assertTrue(g[0].tokens["x-csrf-token"]!!.startsWith("página")); assertTrue(g[0].tokens["authorization"]!!.startsWith("sessão"))
    }

    @Test fun harRedactsSecrets() {
        val har = NetCapture.har(NetCapture.correlate(events))
        assertFalse(har.contains("TKN")); assertFalse(har.contains("a=b")); assertTrue(har.contains("[redacted]"))
        assertTrue(har.contains("\"version\":\"1.2\""))
    }
}
