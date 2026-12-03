package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApiHttpRefresh
import dev.fluwy.app.data.WebApiHttpSpec
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiGuidedCreateTest {
    private val page = "https://www.loja.com.br/busca?q=tenis"
    private val args = buildJsonObject { put("query", "tenis") }
    private val cap = listOf(
        WebApiGuidedCreate.Captured("GET", "https://www.loja.com.br/static/app.js", responseBody = "x"),
        WebApiGuidedCreate.Captured("POST", "https://www.google-analytics.com/collect", responseBody = "{}"),
        WebApiGuidedCreate.Captured("POST", "https://api.loja.com.br/graphql/search",
            mapOf("Content-Type" to "application/json", "X-CSRF-Token" to "abc", "Cookie" to "sid=1", "x-app-version" to "7"),
            """{"q":"tenis","page":1}""", 200, """{"data":{"items":[{"t":"a","p":1.5},{"t":"b","p":2}]}}"""),
    )

    @Test fun candidatesAndPostSpecAreParametrizedWithoutSecrets() {
        val c = WebApiGuidedCreate.candidates(cap, page)
        assertEquals(1, c.size)
        val spec = WebApiGuidedCreate.specFor(c[0].first, c[0].second, args, page)
        assertEquals("POST", spec.method); assertEquals("json", spec.bodyType)
        assertEquals("""{"q":"{{query}}","page":1}""", spec.body)
        assertEquals("{{token:csrf}}", spec.headers["X-CSRF-Token"]); assertEquals("7", spec.headers["x-app-version"])
        assertFalse(spec.headers.keys.any { it.equals("cookie", true) })
        assertTrue(spec.useCookies); assertEquals("\$.data.items", spec.resultsPath)
        assertTrue(WebApiGuidedCreate.readLike(spec))
        assertFalse(WebApiGuidedCreate.readLike(spec.copy(url = "https://api.loja.com.br/checkout")))
    }

    @Test fun tokensRefreshFromPage() {
        val spec = WebApiHttpSpec(method = "POST", url = "https://loja.com.br/api", headers = mapOf("X-CSRF-Token" to "{{token:csrf}}"),
            refresh = WebApiHttpRefresh("https://loja.com.br/", mapOf("csrf" to WebApiTokenRefresh.regexFor("csrf"))))
        assertTrue(WebApiTokenRefresh.check(spec).isEmpty())
        val (t, miss) = WebApiTokenRefresh.extract(spec.refresh!!, """<meta name="csrf-token" content="Z9">""")
        assertTrue(miss.isEmpty())
        assertEquals("Z9", WebApiTokenRefresh.apply(spec, t).headers["X-CSRF-Token"])
        assertEquals(1, WebApiTokenRefresh.check(spec.copy(refresh = null)).size)
    }

    @Test fun pickPrefersHttpWithSameDataAndSchemaIsValidated() {
        val ok = """{"ok":true,"results":[{"t":"a","p":1.5,"n":null}]}"""
        val b = WebApiGuidedCreate.Trial("browser", ok); val h = WebApiGuidedCreate.Trial("http", ok)
        assertEquals("http", WebApiGuidedCreate.pick(h, b) { _, _ -> true }!!.kind)
        assertEquals("browser", WebApiGuidedCreate.pick(h, b) { _, _ -> false }!!.kind)
        assertNull(WebApiGuidedCreate.pick(null, WebApiGuidedCreate.Trial("browser", """{"ok":false}""")) { _, _ -> true })
        assertEquals(mapOf("t" to "string", "p" to "number", "n" to "null"), WebApiGuidedCreate.outputSchema(ok))
        assertEquals(listOf("p"), WebApiGuidedCreate.missingFields(mapOf("t" to "string", "p" to "number"), """{"ok":true,"results":[{"t":"x"}]}"""))
        assertTrue(WebApiGuidedCreate.advice(WebApiGuidedCreate.Stage.CAPTURE, "nada").startsWith("[captura]"))
        assertEquals("", JsonPrimitive("").content)
    }
}
