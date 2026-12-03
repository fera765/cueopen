package dev.fluwy.app.browser

import dev.fluwy.app.browser.CaptchaDetect.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Falso positivo do Mercado Livre: termos de captcha em scripts/ocultos não bloqueiam quando há dados. */
class CaptchaFalsePositiveTest {
    private fun fixture(n: String) = javaClass.classLoader!!.getResource("webapi/$n")!!.readText()
    /** Texto visível aproximado (sem scripts), como o innerText do browser. */
    private fun visibleText(html: String) = html.replace(Regex("(?s)<script.*?</script>"), " ").replace(Regex("<[^>]+>"), " ")

    @Test fun normalMlPageIsNotBlocked() {
        val html = fixture("ml_normal.html")
        val s = CaptchaDetect.Signals("https://lista.mercadolivre.com.br/notebook_NoIndex_True", "Notebook | MercadoLivre", visibleText(html), markers = emptyList())
        assertNull(CaptchaDetect.detect(s))
        // Mesmo que o sinal antigo dissesse "captcha na página", extração com resultados vence.
        assertEquals(Verdict.WARN, CaptchaDetect.decide("captcha na página", s.url, extractedOk = true, results = 50))
        assertEquals(Verdict.OK, CaptchaDetect.decide("", s.url, true, 50))
    }

    @Test fun wallPageBlocks() {
        val url = "https://www.mercadolivre.com.br/gz/captcha/wall?go=https%3A%2F%2Flista.mercadolivre.com.br%2Fnotebook"
        assertTrue(CaptchaDetect.challengeUrl(url))
        assertEquals(Verdict.BLOCKED, CaptchaDetect.decide("mercado livre: captcha/wall", url, extractedOk = true, results = 3))
        val html = fixture("ml_wall.html")
        val s = CaptchaDetect.Signals("https://lista.mercadolivre.com.br/notebook", "Mercado Livre", visibleText(html), listOf("https://www.google.com/recaptcha/api2/anchor?k=1"))
        assertTrue(CaptchaDetect.detect(s)!!.startsWith("reCAPTCHA"))
        assertEquals(Verdict.BLOCKED, CaptchaDetect.decide("captcha na página", s.url, extractedOk = false, results = 0))
    }
}
