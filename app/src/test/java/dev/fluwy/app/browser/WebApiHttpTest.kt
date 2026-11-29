package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import dev.fluwy.app.data.WebApiHttpSpec
import dev.fluwy.app.data.WebApiParam
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class WebApiHttpTest {
    private fun dns(r: List<InetAddress>) = object : okhttp3.Dns { override fun lookup(hostname: String) = r }

    @Test fun urlSecurity() {
        assertNull(WebApiHttpGuard.checkUrl("https://api.site.com/v1?q=1"))
        assertNotNull(WebApiHttpGuard.checkUrl("http://api.site.com/"))
        assertNotNull(WebApiHttpGuard.checkUrl("ftp://site.com/"))
        assertNotNull(WebApiHttpGuard.checkUrl("file:///etc/passwd"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://localhost/"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://127.0.0.1/"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://10.0.0.5/"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://192.168.1.1/"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://169.254.169.254/latest"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://[::1]/"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://[fd00::1]/"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://[::ffff:10.0.0.1]/"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://user:pw@site.com/"))
        assertNotNull(WebApiHttpGuard.checkUrl("https://router.local/"))
        assertNull(WebApiHttpGuard.checkUrl("http://127.0.0.1:8787/webapi/x"))
        assertNotNull(WebApiHttpGuard.checkUrl("http://127.0.0.1:22/"))
        assertNotNull(WebApiHttpGuard.checkUrl("http://localhost:8787/"))
    }

    @Test fun blockedAddresses() {
        assertTrue(WebApiHttpGuard.isBlockedAddress(InetAddress.getByName("100.64.0.1")))
        assertTrue(WebApiHttpGuard.isBlockedAddress(InetAddress.getByName("0.0.0.0")))
        assertFalse(WebApiHttpGuard.isBlockedAddress(InetAddress.getByName("8.8.8.8")))
    }

    @Test fun safeDnsDropsPrivateAnswers() {
        val evil = SafeDns(dns(listOf(InetAddress.getByName("10.1.2.3"))))
        assertTrue(runCatching { evil.lookup("rebind.example") }.isFailure)
        val mixed = SafeDns(dns(listOf(InetAddress.getByName("10.1.2.3"), InetAddress.getByName("93.184.216.34"))))
        assertEquals(listOf(InetAddress.getByName("93.184.216.34")), mixed.lookup("x.example"))
    }

    @Test fun headerAndSpecValidation() {
        assertNotNull(WebApiHttpGuard.checkHeader("Host", "x"))
        assertNotNull(WebApiHttpGuard.checkHeader("Cookie", "a=b"))
        assertNotNull(WebApiHttpGuard.checkHeader("Proxy-Authorization", "x"))
        assertNotNull(WebApiHttpGuard.checkHeader("Sec-Fetch-Mode", "x"))
        assertNotNull(WebApiHttpGuard.checkHeader("X-A", "a\r\nInjected: 1"))
        assertNull(WebApiHttpGuard.checkHeader("Authorization", "Bearer {{secret:token}}"))
        assertTrue(WebApiHttpGuard.checkSpec(WebApiHttpSpec(url = "https://site.com/api?q={{q}}")).isEmpty())
        assertFalse(WebApiHttpGuard.checkSpec(WebApiHttpSpec(url = "https://{{host}}/api")).isEmpty())
        assertFalse(WebApiHttpGuard.checkSpec(WebApiHttpSpec(method = "TRACE", url = "https://site.com/")).isEmpty())
        assertFalse(WebApiHttpGuard.checkSpec(WebApiHttpSpec(url = "https://site.com/", body = "{}")).isEmpty())
    }

    @Test fun buildsRequestFromTemplate() {
        val spec = WebApiHttpSpec(method = "POST", url = "https://site.com/s/{{q}}", headers = mapOf("Authorization" to "Bearer {{secret:tk}}"),
            query = mapOf("page" to "{{page}}", "empty" to "{{nada}}"), body = """{"q":"{{q}}","n":{{page}}}""")
        val b = WebApiHttpTemplate.build(spec, JsonObject(mapOf("q" to JsonPrimitive("tv \"4k\"/&"))), listOf(WebApiParam("page", default = "2")))
        assertEquals("https://site.com/s/tv%20%224k%22%2F%26?page=2", b.url)
        assertEquals("Bearer {{secret:tk}}", b.headers["Authorization"])
        assertEquals("tv \"4k\"/&", Json.parseToJsonElement(b.body!!).jsonObject["q"]!!.jsonPrimitive.content)
        assertTrue(b.contentType!!.startsWith("application/json"))
    }

    @Test fun jsonBodyInjectionDoesNotAddFields() {
        val spec = WebApiHttpSpec(method = "POST", url = "https://site.com/", body = """{"q":"{{q}}"}""")
        val b = WebApiHttpTemplate.build(spec, JsonObject(mapOf("q" to JsonPrimitive("x\",\"admin\":true,\"y\":\""))))
        assertEquals(setOf("q"), Json.parseToJsonElement(b.body!!).jsonObject.keys)
    }

    @Test fun mapsResponse() {
        val root = Json.parseToJsonElement("""{"data":{"items":[{"t":"A","p":{"v":1},"tags":["x","y"]},{"t":"B","p":{"v":2},"tags":[]}]}}""")
        val r = WebApiHttpTemplate.map(root, "$.data.items", mapOf("titulo" to "$.t", "preco" to "p.v", "tag0" to "$.tags[0]"))
        assertEquals(2, r.size)
        assertEquals("A", r[0].jsonObject["titulo"]!!.jsonPrimitive.content)
        assertEquals("2", r[1].jsonObject["preco"]!!.jsonPrimitive.content)
        assertEquals("x", r[0].jsonObject["tag0"]!!.jsonPrimitive.content)
        assertEquals(listOf("A", "B"), WebApiHttpTemplate.select(root, "$.data.items[*].t").map { it.jsonPrimitive.content })
        assertEquals(1, WebApiHttpTemplate.map(root, "$['data']", emptyMap()).size)
    }

    @Test fun modeDecision() {
        assertEquals("http", WebApiModeAdvisor.forEndpoint("https://site.com/api/search?q=tv", 200, "application/json").mode)
        assertEquals("browser", WebApiModeAdvisor.forEndpoint("https://site.com/api/search?q=tv&signature=abc", 200, "application/json").mode)
        assertEquals("browser", WebApiModeAdvisor.forEndpoint("https://site.com/page", 200, "text/html").mode)
        assertEquals("browser", WebApiModeAdvisor.forEndpoint("https://site.com/api", 403, "application/json").mode)
        assertEquals("browser", WebApiModeAdvisor.forEndpoint("https://site.com/api", 200, "application/json", requestHeaders = listOf("X-CSRF-Token")).mode)
        val legacy = WebApi(slug = "abc", name = "a", urlTemplate = "https://x.com", code = "return {}")
        assertEquals("browser", WebApiModeAdvisor.effectiveMode(legacy))
        assertEquals("browser", WebApiModeAdvisor.effectiveMode(legacy.copy(mode = "http")))
        assertEquals("http", WebApiModeAdvisor.effectiveMode(legacy.copy(mode = "http", http = WebApiHttpSpec(url = "https://x.com/api"))))
        assertTrue(WebApiModeAdvisor.annotateProbe("""{"url":"https://x.com/api/a","status":200,"type":"application/json"}""").single().contains("mode=http"))
    }

    @Test fun packageRoundTripKeepsMode() {
        val api = WebApi(slug = "loja_busca", name = "Busca", urlTemplate = "https://x.com/api", code = "", mode = "http",
            http = WebApiHttpSpec(url = "https://x.com/api?q={{q}}", resultsPath = "$.items"))
        val parsed = WebApiPackage.parse(WebApiPackage.export(api)) as WebApiPackage.Parsed.Ok
        assertEquals("http", parsed.api.mode)
        assertEquals("$.items", parsed.api.http!!.resultsPath)
        val del = api.copy(http = api.http!!.copy(method = "DELETE"))
        assertTrue((WebApiPackage.parse(WebApiPackage.export(del)) as WebApiPackage.Parsed.Ok).api.sensitive)
        val bad = WebApiPackage.export(api).replace("https://x.com/api?q=", "https://10.0.0.1/api?q=")
        assertTrue(WebApiPackage.parse(bad) is WebApiPackage.Parsed.Invalid)
        val old = WebApiPackage.export(api.copy(mode = "browser", http = null, code = "return {results:[]}"))
        assertEquals("browser", (WebApiPackage.parse(old) as WebApiPackage.Parsed.Ok).api.mode)
    }
}
