package dev.fluwy.app.browser

import dev.fluwy.app.browser.CaptchaDetect.Signals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptchaDetectTest {
    @Test fun detectsEachChallenge() {
        assertTrue(CaptchaDetect.detect(Signals("https://x.com/", markers = listOf("https://www.google.com/recaptcha/api2/anchor?k=1")))!!.startsWith("reCAPTCHA"))
        assertTrue(CaptchaDetect.detect(Signals("https://x.com/", markers = listOf("https://newassets.hcaptcha.com/captcha/v1")))!!.startsWith("hCaptcha"))
        assertTrue(CaptchaDetect.detect(Signals("https://x.com/", markers = listOf("cf-turnstile")))!!.contains("Turnstile"))
        assertEquals("mercado livre: captcha/wall", CaptchaDetect.detect(Signals("https://www.mercadolivre.com.br/gz/captcha/wall?go=x")))
        assertEquals("mercado livre: captcha/wall", CaptchaDetect.detect(Signals("https://lista.mercadolivre.com.br/sec/wall")))
        assertEquals("google: verificação anti-robô", CaptchaDetect.detect(Signals("https://www.google.com/sorry/index?continue=x")))
        assertEquals("cloudflare: verificação", CaptchaDetect.detect(Signals("https://x.com/", "Just a moment...")))
    }

    @Test fun freePageIsNull() {
        assertNull(CaptchaDetect.detect(Signals("https://lista.mercadolivre.com.br/tenis", "Tênis | Mercado Livre", "Resultados 1.234")))
    }

    @Test fun parsesJsOutput() {
        val raw = "\"https://x.com/a\\u0001Título\\u0001texto\\u0001cf-turnstile|g-recaptcha\""
        val s = CaptchaDetect.parse(raw)!!
        assertEquals("https://x.com/a", s.url); assertEquals(listOf("cf-turnstile", "g-recaptcha"), s.markers)
        assertNull(CaptchaDetect.parse("\"\""))
    }
}
