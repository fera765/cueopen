package dev.fluwy.app.webhooks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** Mensagem real do WhatsApp → condição "mensagem do número X" → roteador → fila → entrega ao chat. */
class WhatsAppWebhookE2ETest {
    private val fields = listOf("event", "id", "chat", "chat_name", "is_group", "author", "sender_name", "from_me", "type", "text", "has_media", "time", "received_at", "ack")
    private fun msg(chat: String) = Json.parseToJsonElement("""{"id":"false_${chat}_3EB0A1B2C3D4E5F6","from_me":false,"chat":"$chat","chat_name":"Fulano","sender_name":"Fulano",
        "type":"chat","text":"Oi, tudo bem?","is_group":false,"time":"2026-11-30T19:02:11Z","has_media":false,"ack":1,"event":"whatsapp.message","received_at":"2026-11-30T19:02:12Z"}""") as JsonObject

    @Test fun numberConditionWakesChatEndToEnd() {
        for (cond in listOf("mensagem do número +55 (11) 99876-5432", "só mensagens do contato 11 98765-4321".replace("98765-4321", "99876-5432"), "numero 5511998765432")) {
            val f = WebhookFilterLogic.parse(cond, fields)
            assertEquals(cond, "phone", f.rules.single().op)
            assertEquals(cond, "chat", f.rules.single().field)
            assertTrue(WebhookFilterLogic.check(f, fields).isEmpty())
            val t = ChatWebhookTrigger(id = "t1", sessionId = "d18680fe", slug = "whatsapp", filter = f)
            // JID moderno, JID sem o 9º dígito e sufixo s.whatsapp.net: todos casam.
            listOf("5511998765432@c.us", "551198765432@c.us", "5511998765432@s.whatsapp.net").forEach { jid ->
                assertEquals(jid, listOf("chat:t1"), WebhookRouter.targets("whatsapp", msg(jid), emptyList(), listOf(t)))
            }
            assertTrue(WebhookRouter.targets("whatsapp", msg("5521911112222@c.us"), emptyList(), listOf(t)).isEmpty())
        }
    }

    @Test fun queueDeliversToChatAndAuditExplains() {
        val f = WebhookFilterLogic.parse("mensagem do número 11 99876-5432", fields)
        val t = ChatWebhookTrigger(id = "t1", sessionId = "d18680fe", slug = "whatsapp", filter = f)
        val q = WebhookQueue(Files.createTempDirectory("wa").toFile())
        q.upsertHook(HubWebhook(slug = "whatsapp", name = "WhatsApp", origin = HubWebhook.ORIGIN_WHATSAPP, eventSchema = "{}"))
        q.upsertChatTrigger(t)
        val m = msg("5511998765432@c.us")
        val targets = WebhookRouter.targets("whatsapp", m, emptyList(), q.state().chatTriggers)
        assertTrue(q.enqueue(WebhookEvent(WebhookRouter.eventId(m), "whatsapp", 1, m.toString(), source = "whatsapp"), targets))
        assertEquals(listOf("chat:t1"), q.due(Long.MAX_VALUE).map { it.target })
        val lines = WebhookAudit.routingLines("whatsapp", "whatsapp", "x", m, emptyList(), listOf(t), targets)
        assertTrue(lines.any { it.contains("CASOU") })
        val other = msg("5521911112222@c.us")
        val miss = WebhookAudit.routingLines("whatsapp", "whatsapp", "y", other, emptyList(), listOf(t), emptyList())
        assertTrue(miss.joinToString(), miss.any { it.contains("não casou") && it.contains("chat") })
        assertFalse(miss.joinToString().contains("wh_"))
    }

    @Test fun phoneMatchIgnoresFormatting() {
        assertTrue(PhoneMatch.same("5511998765432@c.us", "+55 (11) 99876-5432"))
        assertFalse(PhoneMatch.same("5511998765432@c.us", "boleto 12345678"))
        assertFalse(PhoneMatch.same("123", "123"))
    }
}
