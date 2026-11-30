package dev.fluwy.app.browser

import dev.fluwy.app.browser.InterstitialClassifier.Candidate
import dev.fluwy.app.browser.InterstitialClassifier.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InterstitialClassifierTest {
    private fun k(t: String, aria: String = "", ov: Boolean = true) = InterstitialClassifier.classify(Candidate(0, t, aria, ov))

    @Test fun continueOnWebInThreeLanguages() {
        assertEquals(Kind.CONTINUE_WEB, k("Continuar na Web"))
        assertEquals(Kind.CONTINUE_WEB, k("Keep using web"))
        assertEquals(Kind.CONTINUE_WEB, k("Seguir en la web"))
        assertEquals(Kind.CONTINUE_WEB, k("Agora não"))
    }

    @Test fun neverOpensOrInstallsApp() {
        assertNull(k("Usar o app"))
        assertNull(k("Use the app"))
        assertNull(k("Abrir no app"))
        assertNull(k("Instalar"))
        assertNull(k("Get the app"))
    }

    @Test fun cookiesPickMostRestrictive() {
        assertEquals(Kind.REJECT_COOKIES, k("Rejeitar todos"))
        assertEquals(Kind.REJECT_COOKIES, k("Reject all"))
        assertEquals(Kind.REJECT_COOKIES, k("Rechazar"))
        assertEquals(Kind.ESSENTIAL_ONLY, k("Apenas necessários"))
        assertEquals(Kind.ESSENTIAL_ONLY, k("Only necessary cookies"))
        assertNull(k("Aceitar todos"))
        assertNull(k("Accept all"))
        assertNull(k("Aceptar"))
        val pick = InterstitialClassifier.pick(listOf(Candidate(0, "Aceitar todos", "", true), Candidate(1, "Somente necessários", "", true), Candidate(2, "Rejeitar todos", "", true)))
        assertEquals(2, pick!!.index)
    }

    @Test fun neverBuyLoginOrAgree() {
        listOf("Comprar agora", "Buy now", "Assinar", "Subscribe", "Entrar", "Sign in", "Log in", "Iniciar sesión", "Criar conta",
            "Concordo com os termos", "I agree", "Permitir notificações", "Allow", "Enviar", "Confirmar").forEach { assertNull(it, k(it)) }
    }

    @Test fun optionalLoginDeclineAndCloseOnlyInsideOverlay() {
        assertEquals(Kind.DECLINE_OPTIONAL, k("Não, obrigado"))
        assertEquals(Kind.DECLINE_OPTIONAL, k("No thanks"))
        assertEquals(Kind.DECLINE_OPTIONAL, k("No, gracias"))
        assertNull(k("Não, obrigado", ov = false))
        assertEquals(Kind.CLOSE_OVERLAY, k("", aria = "Fechar"))
        assertEquals(Kind.CLOSE_OVERLAY, k("×"))
        assertNull(k("Fechar", ov = false))
    }

    @Test fun nothingSafeReturnsNull() {
        assertNull(InterstitialClassifier.pick(listOf(Candidate(0, "Aceitar", "", true), Candidate(1, "Produtos", "", false))))
    }
}
