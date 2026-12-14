package dev.fluwy.app.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserIdentityTest {
    private val wvUa = "Mozilla/5.0 (Linux; Android 14; Pixel 7 Build/UQ1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36"

    @Test fun uaLimpoSemMarcasDeWebView() {
        val ua = BrowserWebConfig.sanitizeUa(wvUa)
        assertFalse(ua.contains("; wv")); assertFalse(ua.contains("Version/4.0"))
        assertTrue(ua.contains("Chrome/131.0.6778.39 Mobile Safari/537.36"))
        assertEquals("Mozilla/5.0 (Linux; Android 14; Pixel 7 Build/UQ1A) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.39 Mobile Safari/537.36", ua)
    }

    @Test fun marcasCoerentesComVersaoDoChrome() {
        val b = BrowserIdentity.brands(BrowserWebConfig.chromeVersion(BrowserWebConfig.sanitizeUa(wvUa)))
        assertTrue(b.any { it.first == "Google Chrome" && it.second == "131" && it.third == "131.0.6778.39" })
        assertFalse(b.any { it.first.contains("WebView") })
        assertTrue(BrowserIdentity.identityJs("131.0.6778.39").contains("brand:'Google Chrome',version:'131'"))
    }

    @Test fun detectaRecusaDoGoogle() {
        assertTrue(BrowserIdentity.isGoogleLoginRejected("https://accounts.google.com/v3/signin/rejected?x=1"))
        assertTrue(BrowserIdentity.isGoogleLoginRejected("https://accounts.google.com/signin/v2", "Não foi possível fazer o login\nEsse navegador ou app pode não ser seguro."))
        assertFalse(BrowserIdentity.isGoogleLoginRejected("https://accounts.google.com/signin/v2", "Fazer login"))
        assertFalse(BrowserIdentity.isGoogleLoginRejected("https://example.com/signin/rejected"))
    }
}
