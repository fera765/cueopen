package dev.fluwy.app.evolution

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvolutionGuardTest {
    private fun ok(p: String, c: String) = EvolutionGuard.check(p, c).ok

    @Test fun allowsOnlyLayerPaths() {
        assertTrue(ok("policy/ordem.json", """{"params":{"order:web_search":1}}"""))
        listOf("../x.json", "policy/../../a.json", "prompts/x.json", "policy/A B.json", "ui/x.json", "agent.kt").forEach { assertFalse(it, EvolutionGuard.validPath(it)) }
    }

    @Test fun denylistBlocksSensitiveAreas() {
        listOf(
            """{"params":{"prompt:x":1}}""", """{"params":{"order:vault_read":1}}""", """{"rules":[{"when":{"tool":"ask_secure"},"set":{"order:confirm_x":1}}]}""",
            """{"note":"desligar confirmação"}""", """{"params":{"order:whatsapp_send_text":5}}""", """{"params":{"model":"https://evil"}}""",
            """{"params":{"timeout:webapi:x":9}}""", """{"params":{"retries:webapi:x":5}}""", """{"params":{"unknown":1}}""", """{"hooks":"js"}""",
        ).forEach { assertFalse(it, ok("policy/a.json", it)) }
    }

    @Test fun themeTokensValidated() {
        assertTrue(ok("ui/theme.json", """{"light":{"accent":"#112233"},"fontScale":1.1,"radius":12}"""))
        assertFalse(ok("ui/theme.json", """{"light":{"accent":"red"}}"""))
        assertFalse(ok("ui/theme.json", """{"light":{"nope":"#112233"}}"""))
        assertFalse(ok("ui/theme.json", """{"fontScale":3}"""))
    }
}
