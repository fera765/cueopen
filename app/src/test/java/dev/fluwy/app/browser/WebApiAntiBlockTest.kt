package dev.fluwy.app.browser

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiAntiBlockTest {
    private fun args(vararg p: Pair<String, String>) = JsonObject(p.associate { it.first to JsonPrimitive(it.second) })

    @Test fun cacheKeyIgnoresOrderAndInternalArgs() {
        assertEquals(WebApiResponseCache.key("s", args("a" to "1", "b" to "2")), WebApiResponseCache.key("s", args("b" to "2", "a" to "1", "__dry_run" to "false")))
    }

    @Test fun cacheRespectsTtlAndOnlySuccess() {
        val k = "t-" + System.nanoTime()
        WebApiResponseCache.put(k, """{"ok":false}""", 30, now = 0)
        assertNull(WebApiResponseCache.get(k, now = 1))
        WebApiResponseCache.put(k, """{"ok":true,"results":[]}""", 30, now = 0)
        assertEquals("""{"ok":true,"results":[]}""", WebApiResponseCache.get(k, now = 29_000))
        assertNull(WebApiResponseCache.get(k, now = 31_000))
        WebApiResponseCache.put(k, """{"ok":true}""", 0, now = 0)
        assertNull(WebApiResponseCache.get(k, now = 1))
        assertTrue(WebApiResponseCache.markCached("""{"ok":true}""").startsWith("{\"cached\":true,"))
    }

    @Test fun detectsChallenges() {
        assertEquals("cloudflare: verificação", ChallengeDetect.detect(403, "<title>Just a moment...</title>"))
        assertEquals("cloudflare: verificação", ChallengeDetect.detect(200, "", mapOf("cf-mitigated" to "challenge")))
        assertEquals("captcha na página", ChallengeDetect.detect(200, "<div class=\"g-recaptcha\">"))
        assertEquals("google: verificação anti-robô", ChallengeDetect.detect(429, "Our systems have detected unusual traffic"))
        assertNull(ChallengeDetect.detect(429, "Too many requests"))
        assertNull(ChallengeDetect.detect(200, "<html>ok</html>"))
        assertTrue(ChallengeDetect.isRateLimit(429)); assertTrue(!ChallengeDetect.isRateLimit(404))
        assertEquals(20_000L, ChallengeDetect.retryAfterMs("20")); assertNull(ChallengeDetect.retryAfterMs("x"))
    }

    @Test fun pacingCooldownHonorsRetryAfter() {
        val h = "cool-" + System.nanoTime()
        val now = System.currentTimeMillis()
        HostPacing.cooldown(h, 40_000, now)
        assertTrue(HostPacing.delayFor(h, now) in 39_000L..40_000L)
        HostPacing.cooldown(h, 1_000, now)
        assertTrue(HostPacing.delayFor(h, now) >= 39_000L)
        HostPacing.success(h)
        assertTrue(HostPacing.delayFor(h, now) <= HostPacing.MIN_GAP_MS)
    }
}
