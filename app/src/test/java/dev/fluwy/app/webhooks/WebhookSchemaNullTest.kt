package dev.fluwy.app.webhooks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebhookSchemaNullTest {
    private val fields = listOf(Triple("id", "string", ""), Triple("chat", "string", ""), Triple("sender_name", "string", ""),
        Triple("author", "string", ""), Triple("from_me", "boolean", ""), Triple("lat", "number", ""))
    private val wa = WebhookSchemaHealth.objectSchema(fields, listOf("id", "chat"))
    private fun o(s: String) = Json.parseToJsonElement(s) as JsonObject

    @Test fun nuloEmOpcionalNaoEErro() {
        val p = o("""{"id":"x","chat":"1@g.us","sender_name":null,"author":null,"from_me":false,"extra":1}""")
        assertTrue(WebhookSchema.validate(wa, p).isEmpty())
        val n = WebhookSchema.normalizePayload(wa, p) as JsonObject
        assertFalse("sender_name" in n); assertTrue("extra" in n)
    }

    @Test fun obrigatorioNuloOuAusenteContinuaErro() {
        assertEquals(1, WebhookSchema.validate(wa, o("""{"id":"x","chat":null}""")).size)
        assertEquals(1, WebhookSchema.validate(wa, o("""{"id":"x"}""")).size)
    }

    @Test fun schemaAntigoComStringObrigatoriaFalhaNoNuloEHealthAcusa() {
        val legacy = o("""{"type":"object","properties":{"sender_name":{"type":"string"}},"required":["sender_name"]}""")
        assertEquals(listOf("$.sender_name: nulo (esperado string)"), WebhookSchema.validate(legacy, o("""{"sender_name":null}""")))
        assertTrue(WebhookSchemaHealth.check(legacy, o("""{"sender_name":"a"}"""), listOf(o("""{"sender_name":null}"""))).isNotEmpty())
        assertTrue(WebhookSchemaHealth.check(wa, o("""{"id":"x","chat":"c","sender_name":"a"}"""), listOf(o("""{"id":"y","chat":"c","sender_name":null}"""))).isEmpty())
    }

    @Test fun tiposAnulaveisEInferencia() {
        val s = o("""{"type":"object","properties":{"a":{"type":["string","null"]}},"required":["a"]}""")
        assertTrue(WebhookSchema.validate(s, o("""{"a":null}""")).isEmpty())
        assertEquals("string", WebhookSchema.fields(s).single().second)
        val inf = WebhookSchema.infer(o("""{"a":"x","b":null}"""))
        assertTrue(WebhookSchema.validate(inf, o("""{"a":"y","b":"z"}""")).isEmpty())
        assertTrue(WebhookSchema.validate(inf, o("""{"a":"y"}""")).isEmpty())
    }

    @Test fun erroDeFormatoAntigoReconhecido() {
        assertTrue(WebhookSchemaHealth.isSchemaError("fora do formato: $.sender_name: nulo (esperado string)"))
        assertFalse(WebhookSchemaHealth.isSchemaError("HTTP 500"))
    }
}
