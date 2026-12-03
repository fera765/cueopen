package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiZeroBrowserTest {
    private val args = JsonObject(mapOf("query" to JsonPrimitive("notebook"), "page" to JsonPrimitive("1")))

    @Test fun fallbackOnlyOnStructuralFailures() {
        assertTrue(WebApiHttpFallback.structural("""{"ok":false,"error":"HTTP 404: not found"}"""))
        assertTrue(WebApiHttpFallback.structural("""{"ok":false,"error":"resposta não é JSON (text/html); mapeamento impossível"}"""))
        assertFalse(WebApiHttpFallback.structural("""{"ok":false,"needs_human":true,"error":"verificação humana: captcha"}"""))
        assertFalse(WebApiHttpFallback.structural("""{"ok":false,"error":"o site limitou o ritmo (HTTP 429)","retry_after_s":30}"""))
        assertFalse(WebApiHttpFallback.structural("""{"ok":true,"results":[]}"""))
    }

    @Test fun candidatesKeepSameSiteJsonOnly() {
        val net = """
            fetch 12KB https://api.loja.com.br/search?q=notebook&page=1
            xmlhttprequest 1KB https://www.loja.com.br/static/app.js
            fetch 0KB https://www.loja.com.br/analytics/collect?x=1
            fetch 3KB https://outro.com/api/x
        """.trimIndent()
        assertEquals(listOf("https://api.loja.com.br/search?q=notebook&page=1"), WebApiSpecDiscovery.candidates(net, "https://www.loja.com.br/busca"))
    }

    @Test fun templatizeAndFindResults() {
        assertEquals("https://api.loja.com.br/s/{{query}}?q={{query}}&page=1&x=abc",
            WebApiSpecDiscovery.templatize("https://api.loja.com.br/s/notebook?q=notebook&page=1&x=abc", args))
        val root = Json.parseToJsonElement("""{"meta":{"n":2},"data":{"items":[{"t":"a"},{"t":"b"}],"tags":[{"x":1}]}}""")
        assertEquals("$.data.items", WebApiSpecDiscovery.largestArrayPath(root))
        assertNull(WebApiSpecDiscovery.rootOf("""{"ok":true,"results":[{"text":"<html>"}]}"""))
    }

    @Test fun discoverPromotesOnlyMatchingData() = runBlocking {
        val api = WebApi(slug = "loja_busca", name = "b", urlTemplate = "https://www.loja.com.br/busca/{{query}}", code = "return 1")
        val browserOut = """{"ok":true,"url":"https://www.loja.com.br/busca/notebook","results":[{"title":"Notebook Alpha"},{"title":"Notebook Beta"}]}"""
        val net = "fetch 5KB https://api.loja.com.br/search?q=notebook"
        val spec = WebApiSpecDiscovery.discover(api, args, browserOut, net) { a ->
            if (a.http!!.resultsPath == "$") """{"ok":true,"results":[{"data":[{"title":"Notebook Alpha"},{"title":"Notebook Beta"}]}]}"""
            else """{"ok":true,"results":[{"title":"Notebook Alpha"},{"title":"Notebook Beta"}]}"""
        }
        assertNotNull(spec)
        assertEquals("https://api.loja.com.br/search?q={{query}}", spec!!.url)
        assertEquals("$.data", spec.resultsPath); assertTrue(spec.useCookies)
        val none = WebApiSpecDiscovery.discover(api, args, browserOut, net) { """{"ok":false,"needs_human":true}""" }
        assertNull(none)
    }
}
