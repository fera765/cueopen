package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import dev.fluwy.app.data.WebApiHttpSpec
import dev.fluwy.app.data.WebApiParam
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WebApiExecutorTest {
    private var now = 1_000_000L
    private val opts get() = WebApiExecutor.Opts(clock = { now })

    private class Fake(var http: String = "", var browser: String = "") : WebApiExecutor.Engine {
        var httpCalls = 0; var browserCalls = 0; var lastForce: String? = null
        override suspend fun http(a: WebApi, args: JsonObject, secrets: (String) -> String, dryRun: Boolean): String { httpCalls++; return http }
        override suspend fun browser(a: WebApi, args: JsonObject, workspace: java.io.File?, onChunk: ((String) -> Unit)?, forceKey: String?): String { browserCalls++; lastForce = forceKey; return browser }
    }

    private val api = WebApi(slug = "busca_x", name = "x", urlTemplate = "https://www.google.com/search?q=\${enc(args.q)}", code = "return {}",
        params = listOf(WebApiParam("q", required = true), WebApiParam("n", type = "integer", default = "5")))
    private fun args(vararg p: Pair<String, String>) = JsonObject(p.associate { it.first to JsonPrimitive(it.second) })
    private val okOut = """{"api":"busca_x","ok":true,"url":"https://www.google.com/search?q=a","results":[{"title":"A","url":"u"}]}"""

    @Before fun reset() { HostVerificationGate.resetForTests(); WebApiResponseCache.clear(); WebApiTelemetry.clear() }

    @Test fun missingArgsStopsBeforeExecute() = runBlocking {
        val e = Fake(browser = okOut)
        val r = WebApiExecutor.run(api, JsonObject(emptyMap()), opts, e)
        assertFalse(r.ok); assertTrue(r.out.contains("faltam argumentos: q")); assertEquals(0, e.browserCalls)
        assertEquals(WebApiTelemetry.Stage.RESOLVE_ARGS, r.trace.failedAt)
    }

    @Test fun okRunsAllStagesAndCaches() = runBlocking {
        val e = Fake(browser = okOut)
        val r = WebApiExecutor.run(api, args("q" to "a"), opts, e)
        assertTrue(r.ok)
        assertEquals(listOf("RESOLVE_ARGS", "VALIDATE_SCHEMA", "PLAN", "EXECUTE", "DETECT_BLOCK", "EXTRACT", "VALIDATE_OUTPUT", "CACHE_PUT"), r.trace.steps.map { it.stage.name })
        val r2 = WebApiExecutor.run(api, args("q" to "a"), opts, e)
        assertTrue(r2.out.contains("\"cached\":true")); assertEquals(1, e.browserCalls)
        assertTrue(WebApiTelemetry.report().contains("busca_x OK"))
    }

    @Test fun unexpectedFinalHostIsClearError() = runBlocking {
        val e = Fake(browser = okOut.replace("https://www.google.com/search?q=a", "https://reqbin-com.translate.goog/?_x_tr_sl=auto"))
        val r = WebApiExecutor.run(api, args("q" to "a"), opts, e)
        assertFalse(r.ok); assertTrue(r.out, r.out.contains("página de destino inesperada")); assertTrue(r.out.contains("\"unexpected_host\":true"))
        assertEquals(WebApiTelemetry.Stage.EXTRACT, r.trace.failedAt)
    }

    @Test fun hostCheckRules() {
        assertNull(WebApiHostCheck.mismatch("www.google.com", "https://www.google.com.br/search"))
        assertNull(WebApiHostCheck.mismatch("duck.ai", "https://duckduckgo.com/?q=1"))
        assertNull(WebApiHostCheck.mismatch("lista.mercadolivre.com.br", "https://www.mercadolivre.com.br/p/1"))
        assertTrue(WebApiHostCheck.mismatch("google.com", "https://reqbin-com.translate.goog/")!!.contains("proxy"))
        assertTrue(WebApiHostCheck.mismatch("youtube.com", "https://example.org/")!!.contains("example.org"))
        assertEquals("www.google.com", WebApiHostCheck.staticHost("https://www.google.com/search?q=\${args.q}"))
        assertEquals("", WebApiHostCheck.staticHost("https://\${args.host}/x"))
    }

    @Test fun needsHumanHoldsSiteForEveryPathUntilUserCheck() = runBlocking {
        val e = Fake(browser = """{"api":"busca_x","ok":false,"blocked":true,"needs_human":true,"url":"https://www.google.com/sorry/index","tab":"__webapi__"}""")
        val r = WebApiExecutor.run(api, args("q" to "a"), opts, e)
        assertEquals(WebApiTelemetry.Stage.DETECT_BLOCK, r.trace.failedAt)
        val r2 = WebApiExecutor.run(api, args("q" to "b"), opts, e)
        assertTrue(r2.out.contains("pending_verification")); assertEquals(1, e.browserCalls)
        now += HostVerificationGate.CHECK_COOLDOWN_MS + 1
        e.browser = okOut
        val r3 = WebApiExecutor.run(api, args("q" to "a"), opts.copy(userCheck = true, forceKey = "__webapi_1__"), e)
        assertTrue(r3.ok); assertEquals("__webapi_1__", e.lastForce)
        assertFalse(HostVerificationGate.pending(api.urlTemplate, now))
    }

    @Test fun httpStructuralFailureFallsBackToBrowser() = runBlocking {
        val h = api.copy(mode = "http", http = WebApiHttpSpec(url = "https://www.google.com/api?q={{q}}"))
        val e = Fake(http = """{"api":"busca_x","ok":false,"error":"HTTP 404"}""", browser = okOut)
        assertTrue(WebApiExecutor.run(h, args("q" to "a"), opts, e).ok)
        assertEquals(1, e.httpCalls); assertEquals(1, e.browserCalls)
    }

    @Test fun outputSchemaMismatchFails() = runBlocking {
        val e = Fake(browser = okOut)
        val r = WebApiExecutor.run(api.copy(outputSchema = mapOf("price" to "number")), args("q" to "a"), opts, e)
        assertTrue(r.out.contains("schema_mismatch")); assertEquals(WebApiTelemetry.Stage.VALIDATE_OUTPUT, r.trace.failedAt)
    }

    @Test fun draftSkipsGateAndCache() = runBlocking {
        HostVerificationGate.hold(api.urlTemplate, now)
        val e = Fake(browser = okOut)
        WebApiExecutor.run(api, args("q" to "a"), opts.copy(draft = true), e)
        WebApiExecutor.run(api, args("q" to "a"), opts.copy(draft = true), e)
        assertEquals(2, e.browserCalls)
    }
}
