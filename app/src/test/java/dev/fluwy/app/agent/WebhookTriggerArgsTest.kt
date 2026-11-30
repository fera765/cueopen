package dev.fluwy.app.agent

import dev.fluwy.app.agent.WebhookTriggerArgs.Pick
import dev.fluwy.app.webhooks.FilterRule
import dev.fluwy.app.webhooks.WebhookFilterLogic
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebhookTriggerArgsTest {
    private fun o(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private val known = listOf("whatsapp", "WhatsApp", "gmail_novos", "Gmail")

    @Test fun aliases() {
        for (k in listOf("webhook", "slug", "webhook_id", "id", "name", "hook", "source", "webhook_slug"))
            assertEquals(k, "whatsapp", WebhookTriggerArgs.webhookKey(o("""{"action":"preview","$k":"whatsapp"}"""), known))
        assertEquals("whatsapp", WebhookTriggerArgs.webhookKey(o("""{"action":"preview","webhook":{"slug":"whatsapp"}}"""), known))
        assertEquals("whatsapp", WebhookTriggerArgs.webhookKey(o("""{"action":"preview","target":{"id":"whatsapp"}}"""), known))
        assertEquals("whatsapp", WebhookTriggerArgs.webhookKey(o("""{"action":"preview","slug":"","webhook":"whatsapp"}"""), known))
        assertEquals("whatsapp", WebhookTriggerArgs.webhookKey(o("""{"action":"preview","escolhido":"WhatsApp"}"""), known).lowercase())
        assertEquals("", WebhookTriggerArgs.webhookKey(o("""{"action":"delete","id":"abc"}"""), known))
    }

    @Test fun condicao() {
        assertEquals("só do João", WebhookTriggerArgs.condition(o("""{"quando":"só do João"}""")))
    }

    @Test fun escolha() {
        val one = listOf("whatsapp" to "WhatsApp")
        val many = one + ("gmail" to "Gmail")
        assertEquals(Pick.Use("whatsapp"), WebhookTriggerArgs.pick("", one, null))
        assertTrue(WebhookTriggerArgs.pick("", many, null) is Pick.Ask)
        assertEquals(Pick.Use("gmail"), WebhookTriggerArgs.pick("gmail", many, "gmail"))
        assertEquals(Pick.None, WebhookTriggerArgs.pick("", emptyList(), null))
        assertTrue(WebhookTriggerArgs.pick("xyz", many, null) is Pick.Unknown)
    }

    @Test fun grupoUsaAutor() {
        val ev = Json.parseToJsonElement("""{"chat":"120363406300532746@g.us","author":"5511998765432@c.us","text":"oi"}""")
        assertTrue(WebhookFilterLogic.ruleMatches(FilterRule("chat", "phone", "+55 11 99876-5432"), ev))
        assertTrue(WebhookFilterLogic.ruleMatches(FilterRule("chat", "contains", "5511998765432"), ev))
        assertFalse(WebhookFilterLogic.ruleMatches(FilterRule("chat", "contains", "5511900000000"), ev))
    }
}
