package dev.fluwy.app.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reproduz os args do glm no diag3: prévia completa e depois confirmação curta sem condição (antes: loop). */
class ChatTriggerFlowTest {
    private fun o(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    @Test fun confirmacaoCurtaReaproveitaPrevia() {
        val preview = o("""{"action":"preview","webhook":"whatsapp","condition":"mensagem do número 5511987573572","instruction":"me avise"}""")
        assertEquals("preview", WebhookTriggerArgs.action(preview))
        ChatTriggerPending.put("s1", preview)
        val confirm = o("""{"action":"create","webhook":"whatsapp","confirmed":true}""")
        assertTrue(WebhookTriggerArgs.confirmed(confirm))
        val merged = ChatTriggerPending.merge(ChatTriggerPending.get("s1"), confirm)
        assertEquals("mensagem do número 5511987573572", WebhookTriggerArgs.condition(merged))
        assertEquals("me avise", (merged["instruction"] as JsonPrimitive).content)
        ChatTriggerPending.clear("s1")
    }

    @Test fun confirmacaoEmVariasGrafias() {
        for (v in listOf("true", "\"true\"", "\"sim\"", "1", "\"yes\""))
            assertTrue(v, WebhookTriggerArgs.confirmed(o("""{"confirmed":$v}""")))
        assertTrue(WebhookTriggerArgs.confirmed(o("""{"confirm":true}""")))
        assertFalse(WebhookTriggerArgs.confirmed(o("""{"confirmed":false}""")))
        assertFalse(WebhookTriggerArgs.confirmed(o("""{}""")))
    }

    @Test fun acaoNormalizada() {
        assertEquals("create", WebhookTriggerArgs.action(o("""{"action":"confirm"}""")))
        assertEquals("create", WebhookTriggerArgs.action(o("""{"action":"salvar"}""")))
        assertEquals("preview", WebhookTriggerArgs.action(o("""{"webhook":"whatsapp","condition":"x"}""")))
        assertEquals("create", WebhookTriggerArgs.action(o("""{"webhook":"whatsapp","confirmed":true}""")))
        assertEquals("delete", WebhookTriggerArgs.action(o("""{"action":"remover"}""")))
    }

    @Test fun condicaoImplicita() {
        assertEquals("mensagem do contato 5511999990000", WebhookTriggerArgs.condition(o("""{"phone":"5511999990000"}""")))
        assertEquals("só do João", WebhookTriggerArgs.condition(o("""{"filter":"só do João"}""")))
        assertEquals("", WebhookTriggerArgs.condition(o("""{"filter":{"rules":[]}}""")))
        assertEquals("contém pedido", WebhookTriggerArgs.condition(o("""{"keyword":"pedido"}""")))
    }

    @Test fun cartaoNaoRepete() {
        assertTrue(ChatTriggerPending.markShown("s2", "resumo A"))
        assertFalse(ChatTriggerPending.markShown("s2", "resumo A"))
        assertTrue(ChatTriggerPending.markShown("s2", "resumo B"))
        ChatTriggerPending.clear("s2")
    }

    @Test fun workflowConfirm() {
        assertTrue(WorkflowConfirm.confirmed("true")); assertTrue(WorkflowConfirm.confirmed("sim"))
        assertFalse(WorkflowConfirm.confirmed("")); assertFalse(WorkflowConfirm.confirmed(null))
        val s = WorkflowConfirm.summary("""{"name":"Aviso","nodes":[{"id":"t1","type":"trigger_schedule"},{"id":"n1","type":"notify","label":"Avisar"}]}""")
        assertEquals("Fluxo \"Aviso\": trigger_schedule [trigger_schedule] → Avisar [notify]", s)
    }
}
