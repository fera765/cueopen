package dev.fluwy.app.agent

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** "google search": 2ª consulta reabria "weather in Tokyo"; webapi_save recusado como "política de segurança". */
class WebApiFreshTestTest {
    private val tpl = "https://www.google.com/search?q=\${enc(args.query)}"

    @Test fun literalUrlIsNeverInherited() {
        val lit = WebApiTemplateRules.resolve("webapi_test", "https://www.google.com/search?q=weather%20in%20Tokyo", null, null, null)
        assertTrue(lit is UrlTemplateInherit.Missing)
        val ok = WebApiTemplateRules.resolve("webapi_test", tpl, null, null, null)
        assertEquals(tpl, (ok as UrlTemplateInherit.Inherited).url)
        assertTrue(WebApiTemplateRules.hasPlaceholders("https://x.com/?q={{query}}"))
    }

    @Test fun effectiveUrlMustCarryCurrentArgs() {
        val a1 = buildJsonObject { put("query", "weather in Tokyo") }
        val a2 = buildJsonObject { put("query", "preço do dólar") }
        val u1 = "https://www.google.com/search?q=weather%20in%20Tokyo"
        val u2 = "https://www.google.com/search?q=pre%C3%A7o%20do%20d%C3%B3lar"
        assertNull(WebApiSaveGate.urlMissesArgs(tpl, u1, a1))
        assertNull(WebApiSaveGate.urlMissesArgs(tpl, u2, a2))
        assertTrue(u1 != u2)
        // Página antiga reaproveitada com args novos: falha com o motivo.
        assertNotNull(WebApiSaveGate.urlMissesArgs(tpl, u1, a2))
    }

    @Test fun saveAfterPassingTestIsAcceptedAndRefusalSaysWhy() {
        assertEquals(WebApiSaveGate.key(tpl, "return 1"), WebApiSaveGate.key("$tpl \n", "return 1\n"))
        val why = WebApiSaveGate.untestedReason(tpl, "https://outra.com/?q=\${enc(args.q)}", true)
        assertTrue(why.contains("url_template difere"))
        assertNull(ToolOutcomeAdvisor.classify("webapi_save", why)?.takeIf { it == ToolOutcomeAdvisor.Reason.BLOCKED })
        assertFalse(why.startsWith("RECUSADO"))
    }
}
