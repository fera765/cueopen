package dev.fluwy.app.browser

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserWebConfigTest {
    private val real = "Mozilla/5.0 (Linux; Android 14; SM-S911B Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36"

    @Test fun uaKeepsRealDeviceAndEngine() {
        val ua = BrowserWebConfig.sanitizeUa(real)
        assertFalse(ua.contains("; wv")); assertFalse(ua.contains("Version/4.0"))
        assertTrue(ua.contains("Android 14; SM-S911B")) // coerente com os client hints
        assertTrue(ua.contains("Chrome/131.0.6778.39"))
    }

    @Test fun desktopUaUsesRealChromeMajor() {
        assertTrue(BrowserWebConfig.desktopUa(BrowserWebConfig.sanitizeUa(real)).contains("Chrome/131.0.0.0"))
    }

    @Test fun humanTabsNeverIntercepted() {
        assertFalse(BrowserWebConfig.mayBlock(humanTab = true, url = "https://www.google-analytics.com/collect?v=1", mainFrame = false, wouldBlock = true))
    }

    @Test fun challengeResourcesNeverBlockedInPool() {
        listOf(
            "https://challenges.cloudflare.com/turnstile/v0/api.js",
            "https://www.google.com/recaptcha/api2/anchor?k=x",
            "https://www.gstatic.com/recaptcha/releases/x/recaptcha__pt_br.js",
            "https://newassets.hcaptcha.com/captcha/v1/x",
            "https://site.com/cdn-cgi/challenge-platform/h/b/orchestrate",
            "https://geo.captcha-delivery.com/captcha/?x=1",
        ).forEach { assertFalse(it, BrowserWebConfig.mayBlock(false, it, false, true)) }
        assertTrue(BrowserWebConfig.mayBlock(false, "https://www.google-analytics.com/g/collect", false, true))
        assertFalse(BrowserWebConfig.mayBlock(false, "https://site.com/", true, true))
    }

    @Test fun requiredSettingsAreConsistent() {
        val r = BrowserWebConfig.REQUIRED
        assertTrue(r.javaScript && r.domStorage && r.database && r.acceptCookies && r.thirdPartyCookies)
        assertTrue(r.requestedWithAllowList.isEmpty()); assertFalse(r.blockNetworkLoads)
    }

    @Test fun countItemsAnyShape() {
        fun c(s: String) = WebApiEmptyResult.countItems(Json.parseToJsonElement(s))
        assertEquals(2, c("""[1,2]""")); assertEquals(3, c("""{"items":[1,2,3]}""")); assertEquals(1, c("""{"produtos":[{"a":1}]}"""))
        assertEquals(0, c("""{"results":[]}""")); assertEquals(1, c("""{"title":"x"}""")); assertEquals(0, c("null"))
    }
}
