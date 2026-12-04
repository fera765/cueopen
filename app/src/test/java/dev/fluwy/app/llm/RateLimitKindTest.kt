package dev.fluwy.app.llm

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class RateLimitKindTest {
    @After fun clean() { CredentialGate.reset(); ModelFallback.reset() }

    private fun err(code: String) = """{"error":{"code":"$code","message":"x"}}"""

    @Test fun `app cap from SIWC code has no invented reset`() {
        val i = RateLimitKind.classify(429, err("subscription_sharing_usage_limit_exceeded"), emptyMap(), 0)!!
        assertEquals(RateLimitKind.Kind.APP_CAP, i.kind); assertNull(i.resetAtMs)
    }

    @Test fun `burst uses retry-after and x-ratelimit reset`() {
        assertEquals(RateLimitKind.Kind.BURST, RateLimitKind.classify(429, err("rate_limit_exceeded"), mapOf("retry-after" to "7"), 0)!!.kind)
        assertEquals(7_000L, RateLimitKind.classify(429, err("rate_limit_exceeded"), mapOf("retry-after" to "7"), 0)!!.retryAfterMs)
        assertEquals(360_000L, RateLimitKind.retryAfterMs(mapOf("x-ratelimit-reset-tokens" to "6m0s", "x-ratelimit-reset-requests" to "20ms")))
        assertEquals(1_500L, RateLimitKind.retryAfterMs(mapOf("retry-after-ms" to "1500")))
        assertEquals(RateLimitKind.Kind.BURST, RateLimitKind.classify(429, "too many", emptyMap(), 0)!!.kind)
    }

    @Test fun `concurrency quota and unavailable are distinct`() {
        assertEquals(RateLimitKind.Kind.CONCURRENCY, RateLimitKind.classify(429, """{"error":{"message":"Too many concurrent requests"}}""", emptyMap())!!.kind)
        assertEquals(RateLimitKind.Kind.QUOTA, RateLimitKind.classify(429, err("insufficient_quota"), emptyMap())!!.kind)
        assertEquals(RateLimitKind.Kind.UNAVAILABLE, RateLimitKind.classify(503, err("subscription_sharing_usage_unavailable"), emptyMap())!!.kind)
        assertNull(RateLimitKind.classify(500, err("server_error"), emptyMap()))
        assertEquals("subscription_sharing_usage_limit_exceeded", RateLimitKind.errorCode("""{"detail":"subscription_sharing_usage_limit_exceeded"}"""))
    }

    @Test fun `safe headers never keep secrets`() {
        val h = RateLimitKind.safeHeaders(mapOf("authorization" to "Bearer x", "set-cookie" to "a", "x-ratelimit-remaining-requests" to "0", "x-request-id" to "r1", "x-codex-primary-used-percent" to "100"))
        assertEquals(setOf("x-codex-primary-used-percent", "x-ratelimit-remaining-requests", "x-request-id"), h.keys)
    }

    @Test fun `failures map each kind to the right message and retry`() {
        val k = "sk-test"
        val cap = LlmLimitErrors.failure(429, err("subscription_sharing_usage_limit_exceeded"), emptyMap(), k, "m", 1_000)!!
        assertFalse(cap.retryable); assertEquals(CredentialGate.FIRST_PAUSE_MS, cap.retryAfterMillis)
        assertTrue(cap.message!!.contains("HTTP 429"))
        assertNotNull(LlmLimitErrors.pausedFailure(k, 2_000))
        assertNull(LlmLimitErrors.pausedFailure(k, 1_000 + CredentialGate.FIRST_PAUSE_MS + 1))
        val burst = LlmLimitErrors.failure(429, err("rate_limit_exceeded"), mapOf("retry-after" to "3"), "k2", "m", 0)!!
        assertTrue(burst.retryable); assertEquals(3_000L, burst.retryAfterMillis)
        LlmLimitErrors.failure(429, """{"error":{"message":"concurrent"}}""", emptyMap(), "k3", "m", 0)
        assertEquals(3, CredentialGate.gate("k3").concurrency.limit)
        assertFalse(LlmLimitErrors.failure(429, err("insufficient_quota"), emptyMap(), "k4", "m", 0)!!.retryable)
        assertNull(LlmLimitErrors.failure(400, err("x"), emptyMap(), "k5", "m", 0))
    }

    @Test fun `app cap ladder doubles and success resets`() {
        val g = CredentialGate.Gate(2, 0)
        assertEquals(CredentialGate.FIRST_PAUSE_MS, g.onAppCap(0))
        assertEquals(2 * CredentialGate.FIRST_PAUSE_MS, g.onAppCap(0))
        assertEquals(500L, g.onAppCap(0, resetAt = 500))
        g.onSuccess(); assertEquals(0L, g.pausedFor(0))
    }

    @Test fun `global queue limits concurrency and paces starts`() = runBlocking {
        val g = CredentialGate.Gate(2, 0)
        val inFlight = AtomicInteger(0); var peak = 0
        val jobs = (1..8).map { async { g.run { val n = inFlight.incrementAndGet(); synchronized(this@RateLimitKindTest) { peak = maxOf(peak, n) }; delay(20); inFlight.decrementAndGet() } } }
        jobs.forEach { it.await() }
        assertTrue(peak <= 2)
        val paced = CredentialGate.Gate(1, 1_000)
        assertEquals(0L, paced.reserve(10_000)); assertEquals(1_000L, paced.reserve(10_000))
    }

    @Test fun `account cap marks every model of the same credential`() {
        // gpt-6-luna e gpt-5.6-luna na mesma conta do ChatGPT; groq::x é outra credencial.
        assertTrue(ModelFallback.onRateLimit("gpt-6-luna", "gpt-5.6-luna, groq::x", 0, sameCredential = { it.startsWith("gpt") }))
        assertEquals("groq::x", ModelFallback.resolve("gpt-6-luna", "gpt-5.6-luna, groq::x", 1))
        // só modelos da mesma conta: não há para onde ir
        ModelFallback.reset()
        assertFalse(ModelFallback.onRateLimit("a", "b", 0, sameCredential = { true }))
    }

    @Test fun `unavailable model falls back to a listed one`() {
        ModelAvailability.reset()
        assertEquals("x", ModelAvailability.pick("u", "k", "x"))
        ModelAvailability.record("u", "k", listOf("gpt-6-luna"))
        var warned = ""
        assertEquals("gpt-6-luna", ModelAvailability.pick("u", "k", "gpt-5.6-luna") { warned = it })
        assertTrue(warned.contains("gpt-5.6-luna"))
    }

    @Test fun `siwc body omits max_output_tokens and keeps a stable cache key`() {
        val msgs = listOf(dev.fluwy.app.data.LlmMessage("user", "oi"))
        val e = ResponsesExtras.forCall("chatgpt", "sess-1")
        val b = dev.fluwy.app.llm.wire.ResponsesWire.body(msgs, null, "m", 100, e)
        assertNull(b["max_output_tokens"]); assertEquals(e.cacheKey, ResponsesExtras.cacheKey("sess-1"))
        assertTrue(b["prompt_cache_key"].toString().contains("fluwy-"))
        assertNotNull(dev.fluwy.app.llm.wire.ResponsesWire.body(msgs, null, "m", 100, ResponsesExtras.forCall(null, null))["max_output_tokens"])
    }
}
