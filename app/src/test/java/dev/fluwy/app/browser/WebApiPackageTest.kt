package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import dev.fluwy.app.data.WebApiParam
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiPackageTest {
    private val api = WebApi(slug = "duck_chat", name = "Duck.ai Chat", description = "Conversa", urlTemplate = "https://duck.ai/",
        code = "return { ok: true, results: [{ a: 1 }] }", params = listOf(WebApiParam("messages", required = true), WebApiParam("model", default = "gpt")))

    @Test fun exportThenParseRoundTrips() {
        val p = WebApiPackage.parse(WebApiPackage.export(api)) as WebApiPackage.Parsed.Ok
        assertEquals(api.slug, p.api.slug); assertEquals(api.code, p.api.code); assertEquals("upload", p.api.source)
        assertEquals(listOf("messages"), WebApiPackage.missingTestArgs(p.api, p.testArgs))
        assertTrue(WebApiPackage.missingTestArgs(p.api, JsonObject(mapOf("messages" to JsonPrimitive("oi")))).isEmpty())
    }

    @Test fun rejectsInvalidPackages() {
        assertTrue(WebApiPackage.parse("não é json") is WebApiPackage.Parsed.Invalid)
        val bad = WebApiPackage.export(api).replace("\"duck_chat\"", "\"Duck Chat!\"").replace("https://duck.ai/", "http://duck.ai/")
        val r = WebApiPackage.parse(bad) as WebApiPackage.Parsed.Invalid
        assertTrue(r.reasons.any { it.contains("slug") }); assertTrue(r.reasons.any { it.contains("https") })
    }

    @Test fun passRule() {
        assertTrue(WebApiPackage.passed("""{"ok":true,"results":[{"x":1}]}"""))
        assertTrue(!WebApiPackage.passed("""{"ok":true,"results":[]}"""))
    }
}
