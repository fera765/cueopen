package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiLifecycleTest {
    private val a = WebApi(slug = "busca_x", name = "x", urlTemplate = "https://site.com/?q=\${args.q}", code = "return 1")
    private val out = """{"ok":true,"results":[{"title":"A","price":"10","empty":""}]}"""

    @Test fun versionBumpsOnlyWhenDefinitionChanges() {
        val v1 = WebApiLifecycle.onUpsert(null, a)
        assertEquals(1, v1.version)
        assertEquals(1, WebApiLifecycle.onUpsert(v1, v1.copy(runs = 9, lastError = "x")).version)
        assertEquals(2, WebApiLifecycle.onUpsert(v1, a.copy(code = "return 2")).version)
    }

    @Test fun brokenAfterConsecutiveRealFailuresAndRecovers() {
        var x = a
        repeat(2) { x = WebApiLifecycle.afterCall(x, """{"ok":false,"error":"seletor"}""") }
        assertEquals(WebApiLifecycle.ACTIVE, WebApiLifecycle.state(x))
        x = WebApiLifecycle.afterCall(x, """{"ok":false,"needs_human":true}""") // verificação humana não conta
        assertEquals(2, x.failStreak)
        x = WebApiLifecycle.afterCall(x, """{"ok":false,"error":"seletor"}""")
        assertEquals(WebApiLifecycle.BROKEN, x.state)
        x = WebApiLifecycle.afterCall(x, out)
        assertEquals(WebApiLifecycle.ACTIVE, x.state); assertEquals(0, x.failStreak)
    }

    @Test fun contractFromOutputAndVerify() {
        val c = WebApiContract.fromOutput(JsonObject(mapOf("q" to JsonPrimitive("a"), "__dry_run" to JsonPrimitive("true"))), out)
        assertEquals(setOf("q"), c.args.keys); assertEquals(listOf("title", "price"), c.fields); assertEquals(1, c.minResults)
        assertTrue(c.verify(out).isEmpty())
        assertTrue(c.verify("""{"ok":true,"results":[]}""").first().contains("≥ 1"))
        assertTrue(c.verify("""{"ok":true,"results":[{"title":"A"}]}""").first().contains("price"))
        assertNull(WebApiLifecycle.gate(c, out)); assertNotNull(WebApiLifecycle.gate(c, """{"ok":false,"error":"x"}"""))
    }

    @Test fun packageKeepsCompatibilityAndCarriesContract() {
        val c = WebApiContract(JsonObject(mapOf("q" to JsonPrimitive("a"))), 1, listOf("title"))
        val pkg = WebApiPackage.export(a.copy(contract = c, version = 3))
        val p = WebApiPackage.parse(pkg) as WebApiPackage.Parsed.Ok
        assertEquals(c, p.api.contract); assertEquals("a", (p.testArgs["q"] as JsonPrimitive).content)
        val old = """{"format":"fluwy-webapi","version":1,"slug":"busca_x","name":"x","url_template":"https://site.com/?q=${'$'}{args.q}","code":"return [1]"}"""
        val po = WebApiPackage.parse(old)
        assertTrue(po.toString(), po is WebApiPackage.Parsed.Ok)
        assertNull((po as WebApiPackage.Parsed.Ok).api.contract)
    }
}
